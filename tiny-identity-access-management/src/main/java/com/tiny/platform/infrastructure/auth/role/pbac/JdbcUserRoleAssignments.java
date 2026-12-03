package com.tiny.platform.infrastructure.auth.role.pbac;
import static com.tiny.platform.infrastructure.auth.role.pbac.TenantRoleAssignments.*;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.UserRoleDelta;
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

/** User-centric direct tenant deltas; grant/revoke decisions share the role-member relationship contract. */
public final class JdbcUserRoleAssignments implements UserRoleAssignments {
    public record Mutation(long tenant,long user,long epoch,UserRoleDelta intent,List<Map<String,Object>> before,List<Map<String,Object>> after) {}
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
    private final JdbcUserRoleQueries queries;
    public JdbcUserRoleAssignments(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,RoleConstraintService constraints,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations) {
        this.zone=Objects.requireNonNull(zone);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock);this.recentAge=Objects.requireNonNull(recentAge);this.audit=Objects.requireNonNull(audit);this.mutations=Objects.requireNonNull(mutations);this.constraints=Objects.requireNonNull(constraints);
        if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Positive authentication freshness required");
        sources=new JdbcTenantRoleGrantFence(source,zone,clock);transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
        queries=new JdbcUserRoleQueries(source,manager,releases,registry,clock,zone,recentAge,audit);
    }
    @Override public List<Assignment> visibleAssignments(long userId){return queries.visibleAssignments(userId);}
    @Override public List<Candidate> candidates(long userId,String roleCode,int limit){return queries.candidates(userId,roleCode,limit);}
    @Override public void change(long userId,UserRoleDelta delta) {
        Objects.requireNonNull(delta);if(userId<=0)throw new IllegalArgumentException("Positive user ID required");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("User role delta must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth),tenant=TenantContext.getActiveTenantId();
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||tenant==null||tenant<=0
            ||!"TENANT".equals(TenantContext.getActiveScopeType())||!tenant.equals(TenantContext.getActiveScopeId())||!tenant.equals(CurrentActorResolver.resolveActiveTenantId(auth)))
            throw new AccessDeniedException("Exact current tenant subject required");
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,tenant.toString());
        try {transaction.executeWithoutResult(tx->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            sources.execute(actor,tenant,((registry).requireExecutionPoints(Set.of("user.roles.change")).action()),current->{
                var people=jdbc.queryForList("SELECT u.username,CAST(u.enabled AND u.account_non_expired AND u.account_non_locked AND u.credentials_non_expired AS SIGNED) enabled,m.status,m.joined_at,m.left_at FROM `user` u JOIN tenant_user m ON m.user_id=u.id AND m.tenant_id=? WHERE u.id=? FOR UPDATE",tenant,userId);
                if(people.size()!=1)throw new AccessDeniedException("Target tenant membership unavailable");var person=people.getFirst();
                var now=clock.instant();var observed=LocalDateTime.ofInstant(now,zone);
                if(!delta.addRoleIds().isEmpty()&&(!flag(person,"enabled")||!"ACTIVE".equals(person.get("status"))||person.get("left_at")!=null||person.get("joined_at")==null||time(person.get("joined_at")).isAfter(observed)))
                    throw new AccessDeniedException("Inactive membership cannot receive roles");
                var grants=current.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("user-role-command"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                var request=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("user.roles.change")).action()),("user-role-command"),true,Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text(Long.toString(userId)),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"addRoleIdsSha256")),new PolicyModel.Text(digest(delta.addRoleIds())),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"removeAssignmentIdsSha256")),new PolicyModel.Text(digest(delta.removeAssignmentIds()))),now);
                var snapshot=new PbacExecutionService.Snapshot(Long.toString(userId),request,grants,bundle,release.epoch(),now,current.validUntil());
                return new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(("user.roles.change"),Long.toString(userId)),()->{
                    var before=assignments(userId,tenant);var removals=new LinkedHashMap<Long,Map<String,Object>>();var roleIds=new TreeSet<>(delta.addRoleIds());
                    for(Long id:delta.removeAssignmentIds()) {
                        var row=before.stream().filter(r->((Number)r.get("id")).longValue()==id).findFirst().orElseThrow(()->new AccessDeniedException("Assignment is outside target tenant user"));
                        long role=((Number)row.get("role_id")).longValue();if(delta.addRoleIds().contains(role))throw new IllegalArgumentException("Same role cannot be added and revoked");
                        removals.put(id,row);roleIds.add(role);
                    }
                    for(Long role:delta.addRoleIds())if(before.stream().anyMatch(row->((Number)row.get("role_id")).longValue()==role))throw new IllegalArgumentException("Existing assignment must be addressed explicitly");
                    var roles=new LinkedHashMap<Long,Map<String,Object>>();
                    for(Long role:roleIds) {
                        var rows=jdbc.queryForList("SELECT id,CAST(enabled AS SIGNED) enabled,CAST(builtin AS SIGNED) builtin,risk_level,approval_mode FROM role WHERE id=? AND tenant_id=? AND BINARY role_level=BINARY 'TENANT' FOR UPDATE",role,tenant);
                        if(rows.size()!=1)throw new AccessDeniedException("Current tenant role unavailable");
                        // Assignment approval governs additions, never the independent revoke decision.
                        if(delta.addRoleIds().contains(role)&&!"NONE".equals(rows.getFirst().get("approval_mode")))throw new AccessDeniedException("Role requires its exact tenant approval workflow");
                        if(delta.addRoleIds().contains(role)&&!flag(rows.getFirst(),"enabled"))throw new AccessDeniedException("Disabled role cannot be granted");roles.put(role,rows.getFirst());
                    }
                    for(var entry:removals.entrySet()) {long role=((Number)entry.getValue().get("role_id")).longValue();authorize(actor,tenant,scope,role,roles.get(role),userId,person,entry.getKey().toString(),String.valueOf(entry.getValue().get("status")),"role.members.revoke",release,bundle);}
                    for(Long role:delta.addRoleIds())authorize(actor,tenant,scope,role,roles.get(role),userId,person,"new","ACTIVE","role.members.grant",release,bundle);
                    for(var entry:removals.entrySet())TenantRoleAssignments.revoke(jdbc,tenant,((Number)entry.getValue().get("role_id")).longValue(),userId,entry.getKey());
                    var desired=TenantRoleAssignments.currentRoles(jdbc,tenant,userId,observed);
                    desired.addAll(delta.addRoleIds());constraints.validateCurrentAssignments("USER",userId,tenant,"TENANT",tenant,new ArrayList<>(desired),observed);
                    insertConfirmedAssignments(userId,tenant,actor,delta,release,scope,observed);
                    mutations.accept(new Mutation(tenant,userId,release.epoch(),delta,before,assignments(userId,tenant)));return null;
                });
            });
        });}catch(JdbcTenantRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current user role source required",rejected);}
    }
    /** Final write phase; called only after target authorization and role constraints in the owning transaction. */
    void insertConfirmedAssignments(long userId,long tenant,long actor,UserRoleDelta delta,PolicyRelease release,PolicyModel.Scope scope,LocalDateTime observed) {
        var additions=delta.addRoleIds().isEmpty()?Map.<Long,List<Long>>of():Map.of(userId,List.copyOf(delta.addRoleIds()));
        TenantRoleAssignments.insertConfirmed(jdbc,registry,tenant,actor,additions,delta.activationReviewDigest(),release,scope,observed,false);
    }
    private void authorize(long actor,long tenant,PolicyModel.Scope scope,long roleId,Map<String,Object> role,long user,Map<String,Object> person,String assignment,String status,String action,PolicyRelease release,PolicyBundle bundle) {
        new TenantRoleAssignments(registry,sources,clock,recentAge,audit).authorize(actor,tenant,scope,roleId,role,user,person,
            assignment,status,action,release,bundle);
    }
    private List<Map<String,Object>> assignments(long user,long tenant) {
        return TenantRoleAssignments.records(jdbc,tenant,user,false);
    }
}
