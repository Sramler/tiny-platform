package com.tiny.platform.core.dict.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Package-private transaction owner. Only fixed dictionary operations expose public entrypoints. */
final class TenantDictionaryTransaction {
    record Context(OperationRegistry registry,long actor,long tenant,String kind,String verb,PolicyRelease release,PolicyModel.Scope scope,List<PolicyModel.Grant> grants,
                   Map<PolicyModel.Attribute,PolicyModel.Value> facts,Instant until) {
        String action(){return ((registry).requireExecutionPoints(switch(String.valueOf((kind)) + "|" + String.valueOf((verb))){case "overlay|delete" -> Set.of("tenant-dict.overlay.delete"); case "overlay|update" -> Set.of("tenant-dict.overlay.update"); case "overlay|create" -> Set.of("tenant-dict.overlay.create"); case "type|read" -> Set.of("tenant-dict.type.code","tenant-dict.type.current","tenant-dict.type.detail","tenant-dict.type.list"); case "type|delete" -> Set.of("tenant-dict.type.batch-delete","tenant-dict.type.delete"); case "type|update" -> Set.of("tenant-dict.type.update"); case "type|create" -> Set.of("tenant-dict.type.create"); case "item|read" -> Set.of("tenant-dict.item.code","tenant-dict.item.detail","tenant-dict.item.label","tenant-dict.item.list","tenant-dict.item.map","tenant-dict.item.overlay-candidates","tenant-dict.item.overlay-detail","tenant-dict.item.type"); case "item|delete" -> Set.of("tenant-dict.item.batch-delete","tenant-dict.item.delete"); case "item|update" -> Set.of("tenant-dict.item.update"); case "item|create" -> Set.of("tenant-dict.item.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());}
        String resource(){return ("tenant-dict-"+(kind));}
    }
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcTenantRoleGrantFence grants;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    TenantDictionaryTransaction(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit) {
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);
        this.recentAge=Objects.requireNonNull(recentAge);this.audit=Objects.requireNonNull(audit);
        if(recentAge.isZero()||recentAge.isNegative())throw new IllegalArgumentException("Positive authentication age required");
        grants=new JdbcTenantRoleGrantFence(source,zone,clock);transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    <T>T execute(String kind,String verb,Function<Context,T> operation) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Dictionary operation must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        Long tenant=TenantContext.getActiveTenantId();
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||tenant==null||tenant<=0
            ||!"TENANT".equals(TenantContext.getActiveScopeType())||!tenant.equals(TenantContext.getActiveScopeId())
            ||!tenant.equals(ActiveTenantResponseSupport.resolveActiveTenantId(auth)))throw new AccessDeniedException("Exact current tenant subject required");
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,tenant.toString());
        try{return transaction.execute(tx->{var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            return grants.execute(actor,tenant,((registry).requireExecutionPoints(switch(String.valueOf((kind)) + "|" + String.valueOf((verb))){case "overlay|delete" -> Set.of("tenant-dict.overlay.delete"); case "overlay|update" -> Set.of("tenant-dict.overlay.update"); case "overlay|create" -> Set.of("tenant-dict.overlay.create"); case "type|read" -> Set.of("tenant-dict.type.code","tenant-dict.type.current","tenant-dict.type.detail","tenant-dict.type.list"); case "type|delete" -> Set.of("tenant-dict.type.batch-delete","tenant-dict.type.delete"); case "type|update" -> Set.of("tenant-dict.type.update"); case "type|create" -> Set.of("tenant-dict.type.create"); case "item|read" -> Set.of("tenant-dict.item.code","tenant-dict.item.detail","tenant-dict.item.label","tenant-dict.item.list","tenant-dict.item.map","tenant-dict.item.overlay-candidates","tenant-dict.item.overlay-detail","tenant-dict.item.type"); case "item|delete" -> Set.of("tenant-dict.item.batch-delete","tenant-dict.item.delete"); case "item|update" -> Set.of("tenant-dict.item.update"); case "item|create" -> Set.of("tenant-dict.item.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),authority->{
                var proof=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,clock.instant(),recentAge);
                var sources=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                    "tenant-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("tenant-dict-"+(kind)),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));
                Instant until=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(switch(String.valueOf((kind)) + "|" + String.valueOf((verb))){case "overlay|delete" -> Set.of("tenant-dict.overlay.delete"); case "overlay|update" -> Set.of("tenant-dict.overlay.update"); case "overlay|create" -> Set.of("tenant-dict.overlay.create"); case "type|read" -> Set.of("tenant-dict.type.code","tenant-dict.type.current","tenant-dict.type.detail","tenant-dict.type.list"); case "type|delete" -> Set.of("tenant-dict.type.batch-delete","tenant-dict.type.delete"); case "type|update" -> Set.of("tenant-dict.type.update"); case "type|create" -> Set.of("tenant-dict.type.create"); case "item|read" -> Set.of("tenant-dict.item.code","tenant-dict.item.detail","tenant-dict.item.label","tenant-dict.item.list","tenant-dict.item.map","tenant-dict.item.overlay-candidates","tenant-dict.item.overlay-detail","tenant-dict.item.type"); case "item|delete" -> Set.of("tenant-dict.item.batch-delete","tenant-dict.item.delete"); case "item|update" -> Set.of("tenant-dict.item.update"); case "item|create" -> Set.of("tenant-dict.item.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("tenant-dict-"+(kind)),true,facts,clock.instant()),sources,release.policies(),release.platformConstraints(),proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),authority.validUntil());
                var context=new Context(registry,actor,tenant,kind,verb,release,scope,sources,facts,until);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(context);}});
                T result=operation.apply(context);fresh(context);return result;
            });});}catch(JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current tenant dictionary source required",denied);}
    }
    SqlPolicyQueryCompiler.Plan plan(Context context,SqlPolicyQueryCompiler.Bindings bindings) {
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(context.scope(),context.action(),context.resource(),context.grants(),context.release().policies()))
            throw new AccessDeniedException("Current dictionary read policy required");
        Instant until=verifyReadConfiguration(context);
        return new SqlPolicyQueryCompiler().compile(request(context,context.facts()),context.grants(),context.release().policies(),context.release().platformConstraints(),bindings,until);
    }
    Instant verifyReadConfiguration(Context context) {
        // Authentication for the action, not a fabricated object ALLOW. Applies even to an empty result.
        Instant until=TrustedRiskFactsPip.verifyOperation(request(context,context.facts()),context.until());
        if(!clock.instant().isBefore(until))throw new AccessDeniedException("Dictionary verification expired");
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(until))throw new AccessDeniedException("Dictionary verification expired before output");}});
        return until;
    }
    void authorizeRead(Context context,String point,String target,Map<PolicyModel.Attribute,PolicyModel.Value> objectFacts) {
        var facts=new HashMap<>(context.facts());facts.putAll(objectFacts);
        var snapshot=new PbacExecutionService.Snapshot(target,request(context,facts),context.grants(),context.release().compile(registry,Set.of()),context.release().epoch(),clock.instant(),context.until());
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation("tenant-dict."+context.kind()+"."+point,target),()->null);
    }
    void authorize(Context context,String point,String target,Map<String,Object> before,Map<String,Object> after) {
        var facts=new HashMap<>(context.facts());facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(target));
        facts(facts,"",before);facts(facts,"proposed",after);
        var snapshot=new PbacExecutionService.Snapshot(target,request(context,facts),context.grants(),context.release().compile(registry,Set.of()),context.release().epoch(),clock.instant(),context.until());
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(("tenant-dict."+(context.kind())+"."+(point)),target),()->null);
    }
    private static void facts(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String prefix,Map<String,Object> row) {
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?("exists"):(prefix)+Character.toUpperCase(("exists").charAt(0))+("exists").substring(1))))),new PolicyModel.Flag(row.containsKey("id")));
        row.forEach((key,value)->{
            var attribute=(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?(key):(prefix)+Character.toUpperCase((key).charAt(0))+(key).substring(1)))));var type=com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("tenant-dict.item.create").attributeSchema().attributes().get(attribute);
            if(type==null||value==null)return;
            PolicyModel.Value fact=switch(type){case TEXT->new PolicyModel.Text(value.toString());case FLAG->{if(!(value instanceof Boolean flag))throw new AccessDeniedException("Invalid dictionary boolean fact");yield new PolicyModel.Flag(flag);}case INTEGER->{if(!(value instanceof Number number))throw new AccessDeniedException("Invalid dictionary integer fact");yield new PolicyModel.IntegerValue(number.longValue());}default->throw new IllegalStateException("Unsupported dictionary fact type");};
            facts.put(attribute,fact);
        });
    }
    private PolicyModel.Request request(Context context,Map<PolicyModel.Attribute,PolicyModel.Value> facts){return new PolicyModel.Request(Long.toString(context.actor()),context.scope(),context.scope(),context.action(),context.resource(),true,facts,clock.instant());}
    void fresh(Context context){if(!clock.instant().isBefore(context.until()))throw new AccessDeniedException("Dictionary authorization expired");}

    public com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry operationRegistry(){return registry;}
}
