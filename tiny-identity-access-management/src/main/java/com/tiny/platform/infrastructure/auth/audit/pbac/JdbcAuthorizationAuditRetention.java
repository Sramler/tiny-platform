package com.tiny.platform.infrastructure.auth.audit.pbac;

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

/** Current-scope retention with a bounded locked set and atomic mutation evidence. */
public final class JdbcAuthorizationAuditRetention implements com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditRetention {
    public record Mutation(Long tenantId,int retentionDays,LocalDateTime cutoff,int deleted,long epoch) {}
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
    public JdbcAuthorizationAuditRetention(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations) {
        this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);this.recentAge=Objects.requireNonNull(recentAge);
        if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Positive authentication freshness required");
        this.audit=Objects.requireNonNull(audit);this.mutations=Objects.requireNonNull(mutations);
        platform=new JdbcPlatformRoleGrantFence(source,zone,clock);tenant=new JdbcTenantRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    @Override public int purge(int retentionDays) {
        if(retentionDays<1||retentionDays>3650)throw new IllegalArgumentException("Retention days must be 1..3650");
        if(TransactionSynchronizationManager.isActualTransactionActive() && (TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())))
            throw new IllegalStateException("Audit retention requires writable repeatable-read transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current subject required");
        Long tenantId=TenantContext.getActiveTenantId();boolean isPlatform="PLATFORM".equals(TenantContext.getActiveScopeType());
        if(isPlatform?tenantId!=null||TenantContext.getActiveScopeId()!=null||CurrentActorResolver.resolveActiveTenantId(auth)!=null:
            !"TENANT".equals(TenantContext.getActiveScopeType())||tenantId==null||tenantId<=0||!tenantId.equals(TenantContext.getActiveScopeId())||!tenantId.equals(CurrentActorResolver.resolveActiveTenantId(auth)))
            throw new AccessDeniedException("Exact audit retention scope required");
        var scope=new PolicyModel.Scope(isPlatform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,isPlatform?"platform":tenantId.toString());
        try {return transaction.execute(tx->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            return withAuthority(actor,tenantId,scope,((registry).requireExecutionPoints(Set.of("authorization-audit.purge")).action()),("authorization-audit-retention"),authority->{
                var now=clock.instant();var cutoff=LocalDateTime.ofInstant(now,zone).minusDays(retentionDays);
                var proof=RecentAuthenticationFacts.evaluate(auth,AuthenticationFactorType.TOTP,now,recentAge);
                Instant deadline=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("authorization-audit.purge")).action()),("authorization-audit-retention"),true,Map.of(),now),authority.grants(),bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),authority.until());
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(deadline);}});
                var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of(
                    (new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"retentionDays")),new PolicyModel.IntegerValue(retentionDays),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"cutoff")),new PolicyModel.Text(cutoff.toString()),
                    (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));
                // Persist the independent decision before locking audit rows: its insert must not wait on our gaps.
                decide(actor,scope,((registry).requireExecutionPoints(Set.of("authorization-audit.purge")).action()),("authorization-audit-retention"),
                    "authorization-audit.purge",scope.id(),facts,authority,release,bundle,deadline);
                var ids=jdbc.queryForList("SELECT id FROM authorization_audit_log FORCE INDEX (idx_aal_scope_retention) WHERE tenant_id <=> ? AND created_at < ? ORDER BY created_at,id LIMIT 10001 FOR UPDATE",Long.class,tenantId,cutoff);
                if(ids.size()>10000)throw new IllegalStateException("Audit retention exceeds 10000-row transaction budget");
                int deleted=0;
                var named=new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(jdbc);
                for(int offset=0;offset<ids.size();offset+=500) {
                    var params=new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                        .addValue("ids",ids.subList(offset,Math.min(ids.size(),offset+500))).addValue("tenant",tenantId).addValue("cutoff",cutoff);
                    deleted+=named.update("DELETE FROM authorization_audit_log WHERE id IN (:ids) AND tenant_id <=> :tenant AND created_at < :cutoff",params);
                }
                if(deleted!=ids.size())throw new IllegalStateException("Audit retention locked-set mismatch");
                mutations.accept(new Mutation(tenantId,retentionDays,cutoff,deleted,release.epoch()));fresh(deadline);return deleted;
            });
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current audit retention authority required",rejected);}
    }
    private void fresh(Instant until){if(!clock.instant().isBefore(until))throw new AccessDeniedException("Audit retention authorization expired before commit");}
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
}
