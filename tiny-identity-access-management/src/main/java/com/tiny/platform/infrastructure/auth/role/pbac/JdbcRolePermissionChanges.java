package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.security.RecentAuthenticationFacts;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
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

/** Atomic explicit deltas, with independent current delegation authority for every permission. */
public final class JdbcRolePermissionChanges implements com.tiny.platform.identityaccess.application.service.RolePermissionChanges {
    public record Mutation(long roleId, Long tenantId, long epoch, List<Long> before, List<Long> after) {}
    private record Authority(List<PolicyModel.Grant> grants, Instant until) {}
    private final JdbcTemplate jdbc;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence platform;
    private final JdbcTenantRoleGrantFence tenant;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final ZoneId zone;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<Mutation> mutations;
    public JdbcRolePermissionChanges(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations) {
        this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);this.recentAge=Objects.requireNonNull(recentAge);
        if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Positive authentication freshness required");
        this.audit=Objects.requireNonNull(audit);this.mutations=Objects.requireNonNull(mutations);
        platform=new JdbcPlatformRoleGrantFence(source,zone,clock);tenant=new JdbcTenantRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    public void change(long roleId,RolePermissionDelta delta) {
        Objects.requireNonNull(delta);
        execute(roleId,delta.addPermissionIds(),delta.removePermissionIds(),true);
    }
    @Override public void authorizeNavigation(long roleId,List<Long> add,List<Long> remove) {
        Objects.requireNonNull(add);Objects.requireNonNull(remove);
        if(add.size()+remove.size()>10000 || java.util.stream.Stream.concat(add.stream(),remove.stream()).anyMatch(id->id==null||id<=0))
            throw new IllegalArgumentException("Invalid navigation permission proof");
        execute(roleId,List.copyOf(new TreeSet<>(add)),List.copyOf(new TreeSet<>(remove)),false);
    }
    private void execute(long roleId,List<Long> add,List<Long> remove,boolean mutate) {
        if(roleId<=0)throw new IllegalArgumentException("Positive role required");
        // Composition is allowed only in the same writable RR unit of work. No independent commit.
        if(TransactionSynchronizationManager.isActualTransactionActive() && (TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())))
            throw new IllegalStateException("Role permission mutation requires writable repeatable-read transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current subject required");
        Long tenantId=TenantContext.getActiveTenantId();boolean isPlatform="PLATFORM".equals(TenantContext.getActiveScopeType());
        if(isPlatform?tenantId!=null||TenantContext.getActiveScopeId()!=null||CurrentActorResolver.resolveActiveTenantId(auth)!=null:
            !"TENANT".equals(TenantContext.getActiveScopeType())||tenantId==null||tenantId<=0||!tenantId.equals(TenantContext.getActiveScopeId())||!tenantId.equals(CurrentActorResolver.resolveActiveTenantId(auth)))
            throw new AccessDeniedException("Exact managed scope required");
        var scope=new PolicyModel.Scope(isPlatform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,isPlatform?"platform":tenantId.toString());
        try { transaction.executeWithoutResult(tx->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            withAuthority(actor,tenantId,scope,((registry).requireExecutionPoints(Set.of("role.permissions.change")).action()),"managed-role",authority->{
                ManagedGovernanceRoles.rejectOrdinaryMutation(jdbc,roleId);
                var roles=jdbc.queryForList("SELECT id,CAST(enabled AS SIGNED) enabled,CAST(builtin AS SIGNED) builtin,risk_level,approval_mode FROM role WHERE id=? AND tenant_id <=> ? AND BINARY role_level=BINARY ? FOR UPDATE",roleId,tenantId,isPlatform?"PLATFORM":"TENANT");
                if(roles.size()!=1)throw new AccessDeniedException("Managed role unavailable");var role=roles.getFirst();
                var now=clock.instant();var proof=RecentAuthenticationFacts.evaluate(auth,AuthenticationFactorType.TOTP,now,recentAge);
                // Navigation and business permission changes share the published policy contract.
                // Report the real factor state; enrollment absence must neither invent proof nor
                // impose an additional TOTP requirement outside that policy.
                Instant deadline=authority.until();
                Map<PolicyModel.Attribute,Instant> factDeadlines=proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of();
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(deadline))throw new AccessDeniedException("Permission delegation expired before commit");}});
                var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text(Long.toString(roleId)));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")),new PolicyModel.Flag(flag(role.get("enabled"))));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleBuiltin")),new PolicyModel.Flag(flag(role.get("builtin"))));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"riskLevel")),new PolicyModel.Text((String)role.get("risk_level")));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"approvalMode")),new PolicyModel.Text((String)role.get("approval_mode")));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"addPermissionIdsSha256")),new PolicyModel.Text(digest(add)));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"removePermissionIdsSha256")),new PolicyModel.Text(digest(remove)));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));
                decide(actor,scope,((registry).requireExecutionPoints(Set.of("role.permissions.change")).action()),"managed-role","role.permissions.change",Long.toString(roleId),facts,authority,release,bundle,deadline,factDeadlines);
                var before=bindings(roleId,tenantId);
                if(add.stream().anyMatch(permission -> !before.contains(permission)))
                    throw new AccessDeniedException("New grants require the explicit native predicate command");
                for(boolean adding:List.of(true,false)) {
                    var ids=adding?add:remove;if(ids.isEmpty())continue;
                    String action=adding?((registry).requireExecutionPoints(Set.of("role.permission.grant")).action()):((registry).requireExecutionPoints(Set.of("role.permission.revoke")).action());
                    // Reuse only the same-action source snapshot; each permission still gets its own PDP.
                    withAuthority(actor,tenantId,scope,action,"permission",delegation->{
                        for(Long permission:ids) {
                            var rows=jdbc.queryForList("SELECT permission_code,CAST(enabled AS SIGNED) enabled FROM permission WHERE id=? AND normalized_tenant_id=? FOR SHARE",permission,tenantId==null?0:tenantId);
                            if(rows.size()!=1)throw new AccessDeniedException("Permission outside managed scope");var item=rows.getFirst();
                            if(adding && (!flag(role.get("enabled"))||!flag(item.get("enabled"))))throw new AccessDeniedException("Disabled role or permission cannot receive grants");
                            var permissionFacts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),
                                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text(Long.toString(roleId)),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionId")),new PolicyModel.Text(permission.toString()),
                                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionCode")),new PolicyModel.Text((String)item.get("permission_code")),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionEnabled")),new PolicyModel.Flag(flag(item.get("enabled"))),
                                (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));
                            decide(actor,scope,action,"permission",adding?"role.permission.grant":"role.permission.revoke",permission.toString(),permissionFacts,delegation,release,bundle,deadline,factDeadlines);
                        }
                        return null;
                    });
                }
                if(mutate) for(Long permission:remove)jdbc.update("DELETE FROM role_permission WHERE role_id=? AND permission_id=? AND normalized_tenant_id=?",roleId,permission,tenantId==null?0:tenantId);

                if(mutate) mutations.accept(new Mutation(roleId,tenantId,release.epoch(),before,bindings(roleId,tenantId)));
                if(!clock.instant().isBefore(deadline))throw new AccessDeniedException("Permission delegation expired");return null;
            });
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current permission delegation required",rejected);}
    }
    // The target role is already locked FOR UPDATE. Reading its binding inventory must
    // not exclusively lock unrelated authority sources: the independent committed
    // delegation reader needs shared locks on them, including for self-role changes.
    // Actual removals acquire their own exclusive row locks below.
    List<Long> bindings(long roleId,Long tenantId){var values=jdbc.queryForList("SELECT permission_id FROM role_permission WHERE role_id=? AND normalized_tenant_id=? ORDER BY permission_id LIMIT 10001 FOR SHARE",Long.class,roleId,tenantId==null?0:tenantId);if(values.size()>10000)throw new IllegalStateException("Role binding audit budget exceeded");return List.copyOf(values);}
    private <T>T withAuthority(long actor,Long tenantId,PolicyModel.Scope scope,String action,String resource,Function<Authority,T> operation) {
        if(tenantId==null)return platform.execute(actor,action,s->operation.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,resource,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));
        return tenant.execute(actor,tenantId,action,s->operation.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,resource,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));
    }
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,String resource,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,resource,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private void decide(long actor,PolicyModel.Scope scope,String action,String resource,String point,String target,Map<PolicyModel.Attribute,PolicyModel.Value> facts,Authority authority,PolicyRelease release,PolicyBundle bundle,Instant deadline,Map<PolicyModel.Attribute,Instant> factDeadlines) {
        var now=clock.instant();var request=new PolicyModel.Request(Long.toString(actor),scope,scope,action,resource,true,facts,now);
        var sourceUntil=deadline.isBefore(authority.until())?deadline:authority.until();
        var policyUntil=PolicyFactDependencies.constrainDeadline(request,authority.grants(),bundle,factDeadlines,sourceUntil);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(policyUntil))throw new AccessDeniedException("Permission policy facts expired before commit");}});
        var snapshot=new PbacExecutionService.Snapshot(target,request,authority.grants(),bundle,release.epoch(),now,policyUntil);
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,target),()->null);
    }
    private static boolean flag(Object value){if(value instanceof Number n && (n.longValue()==0||n.longValue()==1))return n.longValue()==1;throw new AccessDeniedException("Invalid boolean fact");}
    private static String digest(List<Long> values){try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(values.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
