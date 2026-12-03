package com.tiny.platform.application.idempotent.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;
import com.tiny.platform.core.oauth.security.RecentAuthenticationFacts;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.infrastructure.idempotent.metrics.*;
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

/** Host application PEP: current platform authority encloses the actual aggregate read. */
public final class PbacIdempotentMetricsQueries {
    /** Actual aggregate projections supported by this query implementation. */
    public enum View {
        SUMMARY("summary"), TOP_SCOPES("top-scopes"), MQ("mq");
        private final String key;
        View(String key) { this.key = key; }
        public String key() { return key; }
        public String point() { return "idempotent-metrics." + key; }
    }
    private final JdbcTemplate jdbc;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence grants;
    private final TransactionTemplate transaction;
    private final IdempotentMetricsService metrics;
    private final Clock clock;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    public PbacIdempotentMetricsQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,IdempotentMetricsService metrics,Clock clock,ZoneId zone,Duration recentAge,
            Consumer<PbacExecutionService.AuditRecord> audit) {
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.releases=Objects.requireNonNull(releases);
        this.registry=Objects.requireNonNull(registry);this.metrics=Objects.requireNonNull(metrics);this.clock=Objects.requireNonNull(clock);
        this.recentAge=Objects.requireNonNull(recentAge);this.audit=Objects.requireNonNull(audit);
        if(recentAge.isZero()||recentAge.isNegative())throw new IllegalArgumentException("Positive authentication age required");
        grants=new JdbcPlatformRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    public IdempotentMetricsSnapshot summary(Long tenant){return read(View.SUMMARY,tenant,()->metrics.snapshot(tenant));}
    public IdempotentMetricsSnapshot mq(Long tenant){return read(View.MQ,tenant,()->metrics.snapshot(tenant));}
    public IdempotentMetricsService.TopScopes topScopes(Long tenant,int limit) {
        if(limit<1||limit>100)throw new IllegalArgumentException("Metric limit must be between 1 and 100");
        return read(View.TOP_SCOPES,tenant,()->metrics.topScopesWithWindow(limit,tenant));
    }
    private <T>T read(View view,Long tenant,Supplier<T> query) {
        if(tenant!=null&&tenant<=0)throw new IllegalArgumentException("Positive target tenant required");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Metrics query must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0
            ||!"PLATFORM".equals(TenantContext.getActiveScopeType())||TenantContext.getActiveTenantId()!=null
            ||TenantContext.getActiveScopeId()!=null||ActiveTenantResponseSupport.resolveActiveTenantId(auth)!=null)
            throw new AccessDeniedException("Current platform subject required");
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        try{return transaction.execute(tx->{
            var validated = releases.readValidatedActiveForExecution(registry, Set.of());
            var bundle = validated.bundle();
            String action = registry.requireExecutionPoints(Set.of("idempotent-metrics.mq", "idempotent-metrics.summary",
                "idempotent-metrics.top-scopes")).action();
            return grants.execute(actor, action, authority->{
                String lifecycle="AGGREGATE";
                if(tenant!=null) {
                    var states=jdbc.queryForList("SELECT lifecycle_status FROM tenant WHERE id=? FOR SHARE",String.class,tenant);
                    if(states.size()!=1||states.getFirst()==null||!Set.of("ACTIVE","FROZEN","DECOMMISSIONED").contains(states.getFirst()))throw new AccessDeniedException("Unknown metric owner");
                    lifecycle=states.getFirst();
                }
                var now=clock.instant();var proof=RecentAuthenticationFacts.evaluate(auth,AuthenticationFactorType.TOTP,now,recentAge);
                var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"globalAggregate")),new PolicyModel.Flag(tenant==null));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"view")),new PolicyModel.Text(view.key()));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownerLifecycle")),new PolicyModel.Text(lifecycle));
                if(tenant!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownerTenantId")),new PolicyModel.Text(tenant.toString()));
                var sourceGrants=authority.grants().stream().map(g->new PolicyModel.Grant(
                    "assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),
                    actor.toString(),scope,g.action(),("idempotent-metrics-selection"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                var request = new PolicyModel.Request(actor.toString(), scope, scope, action, "idempotent-metrics-selection", true, facts, now);
                Instant deadline=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,sourceGrants,bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),authority.validUntil());
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(deadline);}});
                String target=tenant==null?"GLOBAL":tenant.toString();
                var snapshot=new PbacExecutionService.Snapshot(target,request,sourceGrants,bundle,validated.release().epoch(),now,deadline);
                return new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of())
                    .execute(new PbacExecutionService.Invocation(view.point(),target),()->{T result=query.get();fresh(deadline);return result;});
            });
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current metric authority required",rejected);}
    }
    private void fresh(Instant until){if(!clock.instant().isBefore(until))throw new AccessDeniedException("Metric authorization expired before return");}
}
