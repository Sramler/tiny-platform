package com.tiny.platform.infrastructure.auth.role.pbac;
import static com.tiny.platform.infrastructure.auth.role.pbac.TenantRoleAssignments.*;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.RoleMemberDelta;
import com.tiny.platform.identityaccess.application.service.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Direct tenant assignments only. Every requested member needs its own current grant or revoke decision. */
public final class JdbcRoleMemberChanges implements RoleMemberChanges {
    public record Mutation(long tenant,long role,long epoch,RoleMemberDelta intent,List<Map<String,Object>> before,List<Map<String,Object>> after) {}
    private final JdbcTemplate jdbc;
    private final JdbcPolicyReleaseStore releases;
    private final JdbcTenantRoleGrantFence sources;
    private final OperationRegistry registry;
    private final Clock clock;
    private final ZoneId zone;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<Mutation> mutations;
    private final RoleConstraintService constraints;
    private final TransactionTemplate transaction;
    public JdbcRoleMemberChanges(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,RoleConstraintService constraints,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations) {
        this.zone=Objects.requireNonNull(zone);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock);this.recentAge=Objects.requireNonNull(recentAge);this.audit=Objects.requireNonNull(audit);this.mutations=Objects.requireNonNull(mutations);this.constraints=Objects.requireNonNull(constraints);
        if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Positive authentication freshness required");
        sources=new JdbcTenantRoleGrantFence(source,zone,clock);transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    @Override public void change(long roleId,RoleMemberDelta delta) {
        Objects.requireNonNull(delta);if(roleId<=0)throw new IllegalArgumentException("Positive role ID required");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Member delta must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth),tenant=TenantContext.getActiveTenantId();
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||tenant==null||tenant<=0
            ||!"TENANT".equals(TenantContext.getActiveScopeType())||!tenant.equals(TenantContext.getActiveScopeId())||!tenant.equals(CurrentActorResolver.resolveActiveTenantId(auth)))
            throw new AccessDeniedException("Exact current tenant subject required");
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,tenant.toString());
        try {transaction.executeWithoutResult(tx->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            // Source fencing precedes object locks. All checks and mutations use this same datasource transaction.
            String first=((registry).requireExecutionPoints(Set.of("role.members.change")).action());
            sources.execute(actor,tenant,first,current->{
                var roles=jdbc.queryForList("SELECT id,CAST(enabled AS SIGNED) enabled,CAST(builtin AS SIGNED) builtin,risk_level,approval_mode FROM role WHERE id=? AND tenant_id=? AND BINARY role_level=BINARY 'TENANT' FOR UPDATE",roleId,tenant);
                if(roles.size()!=1)throw new AccessDeniedException("Current tenant role unavailable");var role=roles.getFirst();
                // Keep mixed commands atomic: any addition still requires its approval workflow.
                if(!delta.addUserIds().isEmpty()&&!"NONE".equals(role.get("approval_mode")))throw new AccessDeniedException("Role requires an approval workflow");
                if(!delta.addUserIds().isEmpty()&&!flag(role,"enabled"))throw new AccessDeniedException("Disabled role cannot receive members");
                var now=clock.instant();
                var commandGrants=current.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("role-member-command"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                var commandRequest=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("role.members.change")).action()),("role-member-command"),true,
                    Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text(Long.toString(roleId)),
                        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"addUserIdsSha256")),new PolicyModel.Text(digest(delta.addUserIds())),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"removeAssignmentIdsSha256")),new PolicyModel.Text(digest(delta.removeAssignmentIds()))),now);
                var commandSnapshot=new PbacExecutionService.Snapshot(Long.toString(roleId),commandRequest,commandGrants,bundle,release.epoch(),now,current.validUntil());
                return new PbacExecutionService(registry,ignored->commandSnapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation("role.members.change",Long.toString(roleId)),()->{
                var before=assignments(roleId,tenant);var removals=new LinkedHashMap<Long,Map<String,Object>>();var targets=new TreeSet<>(delta.addUserIds());
                for(Long id:delta.removeAssignmentIds()) {
                    var row=before.stream().filter(r->((Number)r.get("id")).longValue()==id).findFirst().orElseThrow(()->new AccessDeniedException("Requested assignment is outside the direct tenant role"));
                    long target=((Number)row.get("principal_id")).longValue();
                    if(delta.addUserIds().contains(target))throw new IllegalArgumentException("Same member cannot be added and revoked");
                    removals.put(id,row);targets.add(target);
                }
                // Constraint rows cannot change during invariant evaluation; source fence already locks roles/assignments/hierarchy.
                var people=new LinkedHashMap<Long,Map<String,Object>>();
                for(Long target:targets) {
                    var rows=jdbc.queryForList("SELECT u.username,CAST(u.enabled AND u.account_non_expired AND u.account_non_locked AND u.credentials_non_expired AS SIGNED) enabled,m.status,m.joined_at,m.left_at FROM `user` u JOIN tenant_user m ON m.user_id=u.id AND m.tenant_id=? WHERE u.id=? FOR UPDATE",tenant,target);
                    if(rows.size()!=1)throw new AccessDeniedException("Target tenant membership unavailable");people.put(target,rows.getFirst());
                }
                for(var entry:removals.entrySet()) {
                    long target=((Number)entry.getValue().get("principal_id")).longValue();
                    authorize(actor,tenant,scope,roleId,role,target,people.get(target),entry.getKey().toString(),String.valueOf(entry.getValue().get("status")),"role.members.revoke",release,bundle);
                }
                var observed=LocalDateTime.ofInstant(clock.instant(),zone);
                for(Long target:delta.addUserIds()) {
                    var person=people.get(target);
                    if(!flag(person,"enabled")||!"ACTIVE".equals(person.get("status"))||person.get("left_at")!=null
                        ||person.get("joined_at")==null||time(person.get("joined_at")).isAfter(observed))throw new AccessDeniedException("Inactive membership cannot receive a role");
                    if(before.stream().anyMatch(row->((Number)row.get("principal_id")).longValue()==target))
                        throw new IllegalArgumentException("Existing assignment must be addressed explicitly; grant cannot rewrite its source or validity");
                    authorize(actor,tenant,scope,roleId,role,target,person,"new","ACTIVE","role.members.grant",release,bundle);
                }
                // Validate and apply explicit changes; any later rejection rolls back the entire batch.
                for(var entry:removals.entrySet())TenantRoleAssignments.revoke(jdbc,tenant,roleId,((Number)entry.getValue().get("principal_id")).longValue(),entry.getKey());
                for(Long target:targets) {
                    var desired=TenantRoleAssignments.currentRoles(jdbc,tenant,target,observed);
                    if(delta.addUserIds().contains(target))desired.add(roleId);
                    constraints.validateCurrentAssignments("USER",target,tenant,"TENANT",tenant,new ArrayList<>(desired),observed);

                }
                insertConfirmedAssignments(roleId,tenant,actor,delta,release,scope,observed);
                mutations.accept(new Mutation(tenant,roleId,release.epoch(),delta,before,assignments(roleId,tenant)));
                return null;
                });
            });
        });}catch(JdbcTenantRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current member delegation source required",rejected);}
    }
    /** Reviews the complete recipient batch before the first insert; no partially inserted member batch. */
    void insertConfirmedAssignments(long roleId,long tenant,long actor,RoleMemberDelta delta,PolicyRelease release,PolicyModel.Scope scope,LocalDateTime observed) {
        var additions=new TreeMap<Long,List<Long>>();
        for(Long user:delta.addUserIds())additions.put(user,List.of(roleId));
        TenantRoleAssignments.insertConfirmed(jdbc,registry,tenant,actor,additions,delta.activationReviewDigest(),release,scope,observed,true);
    }
    private void authorize(long actor,long tenant,PolicyModel.Scope scope,long roleId,Map<String,Object> role,long user,Map<String,Object> person,String assignment,String status,String action,PolicyRelease release,PolicyBundle bundle) {
        new TenantRoleAssignments(registry,sources,clock,recentAge,audit).authorize(actor,tenant,scope,roleId,role,user,person,
            assignment,status,action,release,bundle);
    }
    private List<Map<String,Object>> assignments(long role,long tenant) {
        return TenantRoleAssignments.records(jdbc,tenant,role,true);
    }
}
