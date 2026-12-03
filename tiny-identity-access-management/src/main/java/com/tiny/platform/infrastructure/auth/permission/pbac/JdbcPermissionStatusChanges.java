package com.tiny.platform.infrastructure.auth.permission.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.security.RecentAuthenticationFacts;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType;
import com.tiny.platform.core.oauth.tenant.TenantContext;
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

/** Current permission status mutation, independent from permission browsing and delegation. */
public final class JdbcPermissionStatusChanges implements com.tiny.platform.accesscontrol.application.service.PermissionStatusChanges {
    public record Mutation(long permissionId,Long tenantId,String code,boolean before,boolean after,long epoch) {}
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
    public JdbcPermissionStatusChanges(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations) {
        this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);this.recentAge=Objects.requireNonNull(recentAge);
        if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Positive authentication freshness required");
        this.audit=Objects.requireNonNull(audit);this.mutations=Objects.requireNonNull(mutations);
        platform=new JdbcPlatformRoleGrantFence(source,zone,clock);tenant=new JdbcTenantRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    @Override public void update(long permissionId,boolean enabled) {
        if(permissionId<=0)throw new IllegalArgumentException("Positive permission ID required");
        if(TransactionSynchronizationManager.isActualTransactionActive() && (TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())))
            throw new IllegalStateException("Permission status requires writable repeatable-read transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current subject required");
        Long tenantId=TenantContext.getActiveTenantId();boolean isPlatform="PLATFORM".equals(TenantContext.getActiveScopeType());
        if(isPlatform?tenantId!=null||TenantContext.getActiveScopeId()!=null||CurrentActorResolver.resolveActiveTenantId(auth)!=null:
            !"TENANT".equals(TenantContext.getActiveScopeType())||tenantId==null||tenantId<=0||!tenantId.equals(TenantContext.getActiveScopeId())||!tenantId.equals(CurrentActorResolver.resolveActiveTenantId(auth)))
            throw new AccessDeniedException("Exact permission management scope required");
        var scope=new PolicyModel.Scope(isPlatform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,isPlatform?"platform":tenantId.toString());
        try {transaction.executeWithoutResult(tx->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            withAuthority(actor,tenantId,scope,((registry).requireExecutionPoints(Set.of("permission.status.update")).action()),("permission"),authority->{
                var rows=jdbc.queryForList("SELECT permission_code,module_code,CAST(enabled AS SIGNED) enabled,CAST(built_in_flag AS SIGNED) builtin FROM permission WHERE id=? AND tenant_id <=> ? FOR UPDATE",permissionId,tenantId);
                if(rows.size()!=1)throw new AccessDeniedException("Managed permission unavailable");
                var row=rows.getFirst();boolean before=flag(row.get("enabled")),builtin=flag(row.get("builtin"));
                String code=(String)row.get("permission_code"),module=(String)row.get("module_code");
                var now=clock.instant();var proof=RecentAuthenticationFacts.evaluate(auth,AuthenticationFactorType.TOTP,now,recentAge);
                Instant deadline=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("permission.status.update")).action()),("permission"),true,Map.of(),now),authority.grants(),bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),authority.until());
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(deadline);}});
                var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionId")),new PolicyModel.Text(Long.toString(permissionId)));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionCode")),new PolicyModel.Text(code));
                if(module!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"moduleCode")),new PolicyModel.Text(module));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionEnabled")),new PolicyModel.Flag(before));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedEnabled")),new PolicyModel.Flag(enabled));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionBuiltin")),new PolicyModel.Flag(builtin));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));
                decide(actor,scope,((registry).requireExecutionPoints(Set.of("permission.status.update")).action()),("permission"),"permission.status.update",Long.toString(permissionId),facts,authority,release,bundle,deadline);
                jdbc.update("UPDATE permission SET enabled=?,updated_at=? WHERE id=? AND tenant_id <=> ?",enabled,LocalDateTime.ofInstant(now,zone),permissionId,tenantId);
                mutations.accept(new Mutation(permissionId,tenantId,code,before,enabled,release.epoch()));fresh(deadline);return null;
            });
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current permission status authority required",rejected);}
    }
    private void fresh(Instant until){if(!clock.instant().isBefore(until))throw new AccessDeniedException("Permission status authorization expired before commit");}
    private <T>T withAuthority(long actor,Long tenantId,PolicyModel.Scope scope,String action,String resource,Function<Authority,T> operation) {
        if(tenantId==null)return platform.execute(actor,action,s->operation.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,resource,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));
        return tenant.execute(actor,tenantId,action,s->operation.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,resource,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));
    }
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,String resource,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,resource,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private void decide(long actor,PolicyModel.Scope scope,String action,String resource,String point,String target,Map<PolicyModel.Attribute,PolicyModel.Value> facts,Authority authority,PolicyRelease release,PolicyBundle bundle,Instant deadline) {
        var now=clock.instant();var request=new PolicyModel.Request(Long.toString(actor),scope,scope,action,resource,true,facts,now);
        var snapshot=new PbacExecutionService.Snapshot(target,request,authority.grants(),bundle,release.epoch(),now,deadline.isBefore(authority.until())?deadline:authority.until());
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,target),()->null);
    }
    private static boolean flag(Object value){if(value instanceof Number n && (n.longValue()==0||n.longValue()==1))return n.longValue()==1;throw new AccessDeniedException("Invalid boolean fact");}
}
