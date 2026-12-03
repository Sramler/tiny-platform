package com.tiny.platform.infrastructure.scheduling.service;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Final application PEP encloses the actual infrastructure sample. */
public final class PbacSchedulingClusterQueries {
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence grants;
    private final TransactionTemplate transaction;
    private final com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness;private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Supplier<Map<String,Object>> sample;
    public PbacSchedulingClusterQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,Clock clock,ZoneId zone,Consumer<PbacExecutionService.AuditRecord> audit,Supplier<Map<String,Object>> sample) {
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);
        this.freshness=Objects.requireNonNull(freshness);this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);this.sample=Objects.requireNonNull(sample);
        grants=new JdbcPlatformRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    public Map<String,Object> read() {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Cluster query must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0
            ||!"PLATFORM".equals(TenantContext.getActiveScopeType())||TenantContext.getActiveTenantId()!=null
            ||TenantContext.getActiveScopeId()!=null||ActiveTenantResponseSupport.resolveActiveTenantId(auth)!=null)
            throw new AccessDeniedException("Current platform subject required");
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        try{return transaction.execute(tx->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            return grants.execute(actor,((registry).requireExecutionPoints(Set.of("platform.scheduling.cluster.read")).action()),authority->{
                var now=clock.instant();var proof=RecentAuthenticationFacts.evaluate(auth,AuthenticationFactorType.TOTP,now,freshness.sensitiveTotp());
                var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(proof.state().name()));
                var sources=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("scheduling-cluster"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                var request=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("platform.scheduling.cluster.read")).action()),("scheduling-cluster"),true,facts,now);
                Instant deadline=PolicyFactDependencies.constrainDeadline(request,sources,bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),proof.validUntil()):Map.of(),authority.validUntil());
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(deadline);}});
                var snapshot=new PbacExecutionService.Snapshot("infrastructure",request,sources,bundle,release.epoch(),now,deadline);
                return new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(("platform.scheduling.cluster.read"),"infrastructure"),()->{var result=sample.get();fresh(deadline);return result;});
            });
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current cluster authority required",rejected);}
    }
    private void fresh(Instant until){if(!clock.instant().isBefore(until))throw new AccessDeniedException("Cluster authorization expired before return");}
}
