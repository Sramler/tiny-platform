package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Current source/policy fences enclose scope-filtered discovery and every returned descriptor. */
public final class PbacSchedulingExecutorQueries {
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence platform;
    private final JdbcTenantRoleGrantFence tenant;
    private final TransactionTemplate transaction;
    private final com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness;private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Function<Long,List<Map<String,Object>>> catalogue;
    public PbacSchedulingExecutorQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,Clock clock,ZoneId zone,Consumer<PbacExecutionService.AuditRecord> audit,
            Function<Long,List<Map<String,Object>>> catalogue) {
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);
        this.freshness=Objects.requireNonNull(freshness);this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);this.catalogue=Objects.requireNonNull(catalogue);
        platform=new JdbcPlatformRoleGrantFence(source,zone,clock);tenant=new JdbcTenantRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    public List<Map<String,Object>> list(boolean platformDomain) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Executor query must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        Long tenantId=TenantContext.getActiveTenantId();
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)
            throw new AccessDeniedException("Current executor catalogue subject required");
        if(platformDomain?!"PLATFORM".equals(TenantContext.getActiveScopeType())||tenantId!=null||TenantContext.getActiveScopeId()!=null||ActiveTenantResponseSupport.resolveActiveTenantId(auth)!=null:
            !"TENANT".equals(TenantContext.getActiveScopeType())||tenantId==null||tenantId<=0||!tenantId.equals(TenantContext.getActiveScopeId())||!tenantId.equals(ActiveTenantResponseSupport.resolveActiveTenantId(auth)))
            throw new AccessDeniedException("Exact catalogue owner scope required");
        var scope=new PolicyModel.Scope(platformDomain?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platformDomain?"platform":tenantId.toString());
        String action=((registry).requireExecutionPoints(switch(String.valueOf((platformDomain))){case "false" -> Set.of("tenant.scheduling.executor.list"); case "true" -> Set.of("platform.scheduling.executor.list"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
        var proof=RecentAuthenticationFacts.evaluate(auth,AuthenticationFactorType.TOTP,clock.instant(),freshness.sensitiveTotp());
        try{return transaction.execute(tx->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            if(platformDomain)return platform.execute(actor,action,current->select(actor,tenantId,scope,platformDomain,bundle,proof,current.validUntil(),current.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),g.conditionDocument(),g.authorizationDocument())).toList()));
            return tenant.execute(actor,tenantId,action,current->select(actor,tenantId,scope,platformDomain,bundle,proof,current.validUntil(),current.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),g.conditionDocument(),g.authorizationDocument())).toList()));
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current catalogue authority required",rejected);}
    }
    private List<Map<String,Object>> select(long actor,Long tenantId,PolicyModel.Scope scope,boolean platformDomain,PolicyBundle bundle,
            RecentAuthenticationFacts.Evidence proof,Instant sourceDeadline,List<PolicyModel.Grant> grants) {
        var policyRequest=new PolicyModel.Request(Long.toString(actor),scope,scope,((registry).requireExecutionPoints(switch(String.valueOf((platformDomain))){case "false" -> Set.of("tenant.scheduling.executor.list"); case "true" -> Set.of("platform.scheduling.executor.list"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-executor"),true,Map.of(),clock.instant());
        Instant deadline=PolicyFactDependencies.constrainDeadline(policyRequest,grants,bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),proof.validUntil()):Map.of(),sourceDeadline);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(deadline);}});
        var candidates=catalogue.apply(tenantId);
        if(candidates==null||candidates.size()>128)throw new AccessDeniedException("Executor catalogue exceeds evaluation budget");
        var identifiers=new HashSet<String>();var result=new ArrayList<Map<String,Object>>();
        for(var candidate:candidates) {
            if(candidate==null||!candidate.keySet().equals(Set.of("id","mode","resultMode","queryable","cancellable")))throw new AccessDeniedException("Invalid executor descriptor");
            var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(proof.state().name()));
            for(String key:List.of("id","mode","resultMode")) {
                if(!(candidate.get(key) instanceof String value)||value.isBlank()||value.length()>256)throw new AccessDeniedException("Invalid executor fact");
                facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Text(value));
            }
            for(String key:List.of("queryable","cancellable")) {
                if(!(candidate.get(key) instanceof Boolean value))throw new AccessDeniedException("Invalid executor capability fact");
                facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Flag(value));
            }
            String id=(String)candidate.get("id");if(!identifiers.add(id))throw new AccessDeniedException("Ambiguous executor descriptor");
            Instant now=clock.instant();fresh(deadline);
            var request=new PolicyModel.Request(Long.toString(actor),scope,scope,((registry).requireExecutionPoints(switch(String.valueOf((platformDomain))){case "false" -> Set.of("tenant.scheduling.executor.list"); case "true" -> Set.of("platform.scheduling.executor.list"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-executor"),true,facts,now);
            var snapshot=new PbacExecutionService.Snapshot(id,request,grants,bundle,bundle.epoch(),now,deadline);
            try {
                result.add(new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(
                    new PbacExecutionService.Invocation((((platformDomain)?"platform":"tenant")+".scheduling.executor.list"),id),()->Map.copyOf(candidate)));
            } catch(PbacExecutionService.AuthorizationRejected rejected) {
                // A denied object is omitted. Invalid obligations/schema or missing facts must fail the query.
                if(rejected.decision().outcome()==PolicyModel.Outcome.INDETERMINATE||"ATTRIBUTE_SCHEMA_MISMATCH".equals(rejected.decision().reason()))throw rejected;
            }
        }
        fresh(deadline);return List.copyOf(result);
    }
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,long assignment,long role,long permission,String action,Instant start,Instant end,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,"assignment:"+assignment,Long.toString(actor),scope,action,("scheduling-executor"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private void fresh(Instant until){if(!clock.instant().isBefore(until))throw new AccessDeniedException("Executor authorization expired before return");}
}
