package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Exact role deltas need both target change authority and per-role delegation, in one transaction. */
public final class JdbcPlatformRoleChanges {
    public record Mutation(long target,long epoch,PlatformRoleDelta intent,List<Map<String,Object>> before,List<Map<String,Object>> after) {}
    private final JdbcTemplate jdbc;
    private final JdbcPolicyReleaseStore releases;
    private final JdbcPlatformRoleGrantFence sources;
    private final OperationRegistry registry;
    private final Clock clock;
    private final ZoneId zone;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<Mutation> mutations;
    private final TransactionTemplate transaction;
    public JdbcPlatformRoleChanges(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations) {
        this.zone=Objects.requireNonNull(zone);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock);this.recentAge=Objects.requireNonNull(recentAge);this.audit=Objects.requireNonNull(audit);this.mutations=Objects.requireNonNull(mutations);
        if(recentAge.isNegative() || recentAge.isZero())throw new IllegalArgumentException("Positive recent authentication age required");
        sources=new JdbcPlatformRoleGrantFence(source,zone,clock);transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    public void execute(long target,PlatformRoleDelta delta,boolean precheck,Consumer<LocalDateTime> operation) {
        Objects.requireNonNull(delta);Objects.requireNonNull(operation);
        if(target<=0)throw new IllegalArgumentException("Positive platform target required");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Role delta must own its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth);
        if(auth==null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken || actor==null || actor<=0
                || !"PLATFORM".equals(TenantContext.getActiveScopeType()) || TenantContext.getActiveScopeId()!=null || TenantContext.getActiveTenantId()!=null
                || CurrentActorResolver.resolveActiveTenantId(auth)!=null)throw new AccessDeniedException("Authenticated platform scope required");
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        try { transaction.executeWithoutResult(status->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            sources.execute(actor,((registry).requireExecutionPoints(Set.of("platform-user.roles.change","platform-user.roles.precheck")).action()),current->{
                var targets=jdbc.queryForList("SELECT CAST(u.enabled AS SIGNED) enabled,CAST(u.account_non_expired AS SIGNED) account_non_expired,CAST(u.account_non_locked AS SIGNED) account_non_locked,CAST(u.credentials_non_expired AS SIGNED) credentials_non_expired,p.status FROM `user` u JOIN platform_user_profile p ON p.user_id=u.id WHERE u.id=? FOR UPDATE",target);
                if(targets.size()!=1 || !Set.of("ACTIVE","DISABLED").contains(targets.getFirst().get("status")))throw new AccessDeniedException("Platform target unavailable");
                var targetRow=targets.getFirst();String targetStatus=(String)targetRow.get("status");
                boolean enabled="ACTIVE".equals(targetStatus) && flag(targetRow,"enabled") && flag(targetRow,"account_non_expired") && flag(targetRow,"account_non_locked") && flag(targetRow,"credentials_non_expired");
                if(!delta.addRoleIds().isEmpty() && !enabled)throw new AccessDeniedException("Stopped target cannot receive roles");
                var before=assignmentRows(target);
                var now=clock.instant();var topFacts=Map.<PolicyModel.Attribute,PolicyModel.Value>of(
                    (new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text(Long.toString(target)),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"platformStatus")),new PolicyModel.Text(targetStatus),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"addRoleIdsSha256")),new PolicyModel.Text(digest(delta.addRoleIds())),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"removeRoleIdsSha256")),new PolicyModel.Text(digest(delta.removeRoleIds())));
                var topRequest=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("platform-user.roles.change","platform-user.roles.precheck")).action()),("platform-user"),true,topFacts,now);
                var topSnapshot=new PbacExecutionService.Snapshot(Long.toString(target),topRequest,grants(current,actor,scope,("platform-user")),bundle,release.epoch(),now,current.validUntil());
                new PbacExecutionService(registry,ignored->topSnapshot,clock,audit,Map.of()).execute(
                    new PbacExecutionService.Invocation(precheck?("platform-user.roles.precheck"):("platform-user.roles.change"),Long.toString(target)),()->{
                        authorizeRoles(delta.addRoleIds(),"grant",target,actor,enabled,scope,release,bundle);
                        authorizeRoles(delta.removeRoleIds(),"revoke",target,actor,enabled,scope,release,bundle);
                        if(!delta.addRoleIds().isEmpty()) {
                            reviewAssignments(release,target,scope,delta);
                        }
                        operation.accept(LocalDateTime.ofInstant(now,zone));
                        if(precheck && !before.equals(assignmentRows(target)))throw new IllegalStateException("Precheck mutated role assignments");
                        if(!precheck){mutations.accept(new Mutation(target,release.epoch(),delta,before,assignmentRows(target)));}
                        return null;
                    });
                return null;
            });
        }); } catch(JdbcPlatformRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current role change and delegation sources required",denied);}
    }
    void reviewAssignments(PolicyRelease release,long target,PolicyModel.Scope scope,PlatformRoleDelta delta) {
        if(delta.addRoleIds().isEmpty())return;
        RoleAssignmentEffects.requireConfirmed(com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcRoleAssignmentEffects.assess(
            jdbc,registry,release,target,scope,delta.addRoleIds()),delta.activationReviewDigest());
    }
    private void authorizeRoles(List<Long> roles,String verb,long target,long actor,boolean targetEnabled,PolicyModel.Scope scope,PolicyRelease release,PolicyBundle bundle) {
        if(roles.isEmpty())return;
        String action=registry.requireExecutionPoint("role-delegation."+verb).action();
        sources.execute(actor,action,current->{
            for(Long id:roles) {
                ManagedGovernanceRoles.rejectOrdinaryMutation(jdbc,id);
                var rows=jdbc.queryForList("SELECT tenant_id,role_level,CAST(enabled AS SIGNED) enabled,approval_mode FROM role WHERE id=? FOR SHARE",id);
                if(rows.size()!=1)throw new AccessDeniedException("Requested role unavailable");
                var role=rows.getFirst();boolean enabled=flag(role,"enabled");
                if(role.get("tenant_id")!=null || !"PLATFORM".equals(role.get("role_level")) || !"NONE".equals(role.get("approval_mode")))
                    throw new AccessDeniedException("Role change requires its approval workflow");
                if("grant".equals(verb) && !enabled)throw new AccessDeniedException("Disabled role cannot be granted");
                var now=clock.instant();var recency=RecentAuthenticationFacts.evaluate(SecurityContextHolder.getContext().getAuthentication(),MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,recentAge);
                var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")),new PolicyModel.Text(Long.toString(actor)),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"reviewedBy")),new PolicyModel.Text(Long.toString(actor)),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId")),new PolicyModel.Text(Long.toString(target)),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")),new PolicyModel.Text("DIRECT"),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text(id.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")),new PolicyModel.Flag(enabled),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled")),new PolicyModel.Flag(targetEnabled),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentAction")),new PolicyModel.Text(verb.toUpperCase(Locale.ROOT)),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(recency.state().name()));
                var request=new PolicyModel.Request(Long.toString(actor),scope,scope,action,"role",true,facts,now);
                var sourceGrants=grants(current,actor,scope,"role");
                Instant deadline=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,sourceGrants,bundle,recency.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),recency.validUntil()):Map.of(),current.validUntil());
                var snapshot=new PbacExecutionService.Snapshot(id.toString(),request,sourceGrants,bundle,release.epoch(),now,deadline);
                Instant expires=deadline;
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(expires))throw new AccessDeniedException("Delegation expired before commit");}});
                new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation("role-delegation."+verb,id.toString()),()->null);
            }
            return null;
        });
    }
    private List<Map<String,Object>> assignmentRows(long target) {
        var rows=jdbc.queryForList("SELECT id,role_id,status,start_time,end_time FROM role_assignment WHERE principal_id=? AND BINARY principal_type=BINARY 'USER' AND BINARY scope_type=BINARY 'PLATFORM' AND scope_id IS NULL AND tenant_id IS NULL ORDER BY id LIMIT 10001 FOR UPDATE",target);
        if(rows.size()>10000)throw new IllegalStateException("Target assignment evidence exceeds budget");return rows;
    }
    private static List<PolicyModel.Grant> grants(JdbcPlatformRoleGrantFence.Sources current,long actor,PolicyModel.Scope scope,String resource){
        return current.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),Long.toString(actor),scope,g.action(),resource,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
    }
    private static boolean flag(Map<String,Object> row,String key){var value=row.get(key);if(!(value instanceof Number n) || (n.longValue()!=0 && n.longValue()!=1))throw new AccessDeniedException("Invalid role change security fact");return n.longValue()==1;}
    private static String digest(List<Long> ids){try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(ids.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
