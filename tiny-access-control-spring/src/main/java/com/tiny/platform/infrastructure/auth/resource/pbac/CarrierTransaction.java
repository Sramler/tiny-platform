package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.spring.pbac.CurrentResourceActor;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Package-private transaction owner. Only fixed leaf carrier operations expose public entrypoints. */
final class CarrierTransaction {
    record Context(OperationRegistry registry,long actor,Long tenant,com.tiny.platform.accesscontrol.domain.model.CarrierKind kind,boolean requirements,String verb,PolicyRelease release,PolicyBundle bundle,PolicyModel.Scope scope,List<PolicyModel.Grant> grants,
                   Map<PolicyModel.Attribute,PolicyModel.Value> facts,Instant until) {
        String action(){return requirements?kind.requirementAction(registry,verb):kind.action(registry,verb);}
        String resource(){return kind.resource(requirements);}
    }
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcTenantRoleGrantFence grants;
    private final JdbcPlatformRoleGrantFence platformGrants;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Duration recentAge;
    record SourceRejection(long actor,PolicyModel.Scope scope,String action,long policyEpoch,Instant occurredAt) {}
    private final Consumer<SourceRejection> sourceAudit;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    CarrierTransaction(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit) {
        this(source,manager,releases,registry,clock,zone,recentAge,audit,event->{throw new IllegalStateException("Source audit sink required");});
    }
    CarrierTransaction(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<SourceRejection> sourceAudit) {
        this.sourceAudit=Objects.requireNonNull(sourceAudit);
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);
        this.recentAge=Objects.requireNonNull(recentAge);this.audit=Objects.requireNonNull(audit);
        if(recentAge.isZero()||recentAge.isNegative())throw new IllegalArgumentException("Positive authentication age required");
        grants=new JdbcTenantRoleGrantFence(source,zone,clock);platformGrants=new JdbcPlatformRoleGrantFence(source,zone,clock);transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    <T>T execute(com.tiny.platform.accesscontrol.domain.model.CarrierKind kind,boolean requirements,String verb,Function<Context,T> operation) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Carrier operation must own its current transaction");
        return run(kind, requirements, verb, operation);
    }
    <T>T joined(com.tiny.platform.accesscontrol.domain.model.CarrierKind kind, String verb, Function<Context,T> operation) {
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Dependency validation requires an owned transaction");
        return run(kind, false, verb, operation);
    }
    private <T>T run(com.tiny.platform.accesscontrol.domain.model.CarrierKind kind, boolean requirements, String verb, Function<Context,T> operation) {
        var currentActor=CurrentResourceActor.require("Current exact carrier owner scope required");
        var auth=currentActor.authentication();Long actor=currentActor.actor();Long tenant=currentActor.tenant();
        boolean platform=currentActor.platform();var scope=currentActor.scope();
        long[] observedEpoch={0};
        try{return transaction.execute(tx->{var validated=releases.readValidatedActiveForExecution(registry,Set.of());var release=validated.release();var bundle=validated.bundle();observedEpoch[0]=release.epoch();
            if(platform)return platformGrants.execute(actor,requirements?kind.requirementAction(registry,verb):kind.action(registry,verb),authority->{
                var sources=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),kind.resource(requirements),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                return current(actor,null,kind,requirements,verb,auth,release,bundle,scope,sources,authority.validUntil(),operation);
            });
            return grants.execute(actor,tenant,requirements?kind.requirementAction(registry,verb):kind.action(registry,verb),authority->{
                var sources=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"tenant-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),kind.resource(requirements),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                return current(actor,tenant,kind,requirements,verb,auth,release,bundle,scope,sources,authority.validUntil(),operation);
            });});}catch(JdbcTenantRoleGrantFence.SourceRejected|JdbcPlatformRoleGrantFence.SourceRejected denied){
            // Source rejection precedes object facts/PEP. Audit after rollback using authenticated context,
            // never invent an object decision, grant IDs or matching policy IDs.
            String action=requirements?kind.requirementAction(registry,verb):kind.action(registry,verb);
            sourceAudit.accept(new SourceRejection(actor,scope,action,observedEpoch[0],clock.instant()));
            throw new AccessDeniedException("Current carrier source required",denied);
        }
    }
    private <T>T current(long actor,Long tenant,com.tiny.platform.accesscontrol.domain.model.CarrierKind kind,boolean requirements,String verb,org.springframework.security.core.Authentication auth,PolicyRelease release,PolicyBundle bundle,PolicyModel.Scope scope,List<PolicyModel.Grant> sources,Instant deadline,Function<Context,T> operation) {
        var proof=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,clock.instant(),recentAge);
        var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));
        var request=new PolicyModel.Request(Long.toString(actor),scope,scope,requirements?kind.requirementAction(registry,verb):kind.action(registry,verb),kind.resource(requirements),true,facts,clock.instant());
        Instant until=PolicyFactDependencies.constrainDeadline(request,sources,bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),deadline);
        var context=new Context(registry,actor,tenant,kind,requirements,verb,release,bundle,scope,sources,facts,until);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(context);}});
        T result=operation.apply(context);fresh(context);return result;
    }
    <T>T withAction(Context origin,com.tiny.platform.accesscontrol.domain.model.CarrierKind kind,boolean requirements,String verb,Function<Context,T> operation) {
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Carrier secondary action requires owned transaction");fresh(origin);
        Function<java.util.List<PolicyModel.Grant>,T> apply=sources->{
            return current(origin.actor(),origin.tenant(),kind,requirements,verb,org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication(),origin.release(),origin.bundle(),origin.scope(),sources,origin.until(),operation);
        };
        if(origin.tenant()==null)return platformGrants.execute(origin.actor(),requirements?kind.requirementAction(registry,verb):kind.action(registry,verb),authority->apply.apply(authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),Long.toString(origin.actor()),origin.scope(),g.action(),kind.resource(requirements),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList()));
        return grants.execute(origin.actor(),origin.tenant(),requirements?kind.requirementAction(registry,verb):kind.action(registry,verb),authority->apply.apply(authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"tenant-assignment:"+g.assignmentId(),Long.toString(origin.actor()),origin.scope(),g.action(),kind.resource(requirements),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList()));
    }
    /** The name branch is independently readable when the requirements authority is absent. */
    Optional<Context> requirementsReadForSearch(Context origin) {
        try {
            return withAction(origin,origin.kind(),true,"view",Optional::of);
        } catch (JdbcTenantRoleGrantFence.SourceRejected | JdbcPlatformRoleGrantFence.SourceRejected denied) {
            sourceAudit.accept(new SourceRejection(origin.actor(),origin.scope(),
                origin.kind().requirementAction(registry,"view"),origin.release().epoch(),clock.instant()));
            return Optional.empty();
        }
    }
    Optional<Context> optionalReferenceList(Context origin) {
        try {
            return withAction(origin,origin.kind(),false,"list",Optional::of);
        } catch (JdbcTenantRoleGrantFence.SourceRejected | JdbcPlatformRoleGrantFence.SourceRejected hidden) {
            return Optional.empty();
        }
    }
    Set<String> executionPoints(String action){return registry.requireAction(action).executionPoints();}
    boolean registeredAction(String action){return registry.operations().stream().anyMatch(operation->operation.action().equals(action));}
    SqlPolicyQueryCompiler.Plan plan(Context context,SqlPolicyQueryCompiler.Bindings bindings) {
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(context.scope(),context.action(),context.resource(),context.grants(),context.release().policies()))
            throw new AccessDeniedException("Current carrier read policy required");
        return new SqlPolicyQueryCompiler().compile(request(context,context.facts()),context.grants(),context.release().policies(),context.release().platformConstraints(),bindings,context.until());
    }
    void queryAudit(Context context,String point,String target) {
        fresh(context);audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(context.kind().point((context.requirements()?"requirements.":"")+point),target),
            Long.toString(context.actor()),context.scope(),new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),context.release().epoch(),clock.instant()));fresh(context);
    }
    void authorize(Context context,String point,String target,Map<String,Object> before,Map<String,Object> after) {
        fresh(context);var facts=new HashMap<>(context.facts());facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(target));
        facts(facts,"",before);if(!after.isEmpty())facts(facts,"proposed",after);
        new com.tiny.platform.accesscontrol.spring.pbac.TinyObjectAuthorizationManager(PbacExecutionService.forObjects(registry,
            ignored->new PbacExecutionService.Authority(Long.toString(context.actor()),context.scope(),true,context.grants(),
                context.bundle(),context.release().epoch(),context.until(),Map.of()),
            (invocation,authority)->new PbacExecutionService.Target(target,facts),clock,audit,Map.of(),
                com.tiny.platform.accesscontrol.spring.pbac.TinyObjectAuthorizationManager.commitFence(clock)))
            .verify(()->org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication(),
                new PbacExecutionService.Invocation(context.kind().point((context.requirements()?"requirements.":"")+point),target));
    }
    private static void facts(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String prefix,Map<String,Object> row) {
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?("exists"):(prefix)+Character.toUpperCase(("exists").charAt(0))+("exists").substring(1))))),new PolicyModel.Flag(row.containsKey("id")));
        row.forEach((key,value)->{
            var attribute=(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?(key):(prefix)+Character.toUpperCase((key).charAt(0))+(key).substring(1)))));var type=com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("api-endpoint.create").attributeSchema().attributes().get(attribute);
            if(type==null||value==null)return;
            if(type==AttributeSchema.Type.TEXT&&(value.toString().isBlank()||!value.toString().equals(value.toString().trim())))return;
            PolicyModel.Value fact=switch(type){case TEXT->new PolicyModel.Text(value.toString());case FLAG->{if(!(value instanceof Boolean flag))throw new AccessDeniedException("Invalid carrier boolean fact");yield new PolicyModel.Flag(flag);}case INTEGER->{if(!(value instanceof Number number))throw new AccessDeniedException("Invalid carrier integer fact");yield new PolicyModel.IntegerValue(number.longValue());}default->throw new IllegalStateException("Unsupported carrier fact type");};
            facts.put(attribute,fact);
        });
    }
    private PolicyModel.Request request(Context context,Map<PolicyModel.Attribute,PolicyModel.Value> facts){return new PolicyModel.Request(Long.toString(context.actor()),context.scope(),context.scope(),context.action(),context.resource(),true,facts,clock.instant());}
    void fresh(Context context){if(!clock.instant().isBefore(context.until()))throw new AccessDeniedException("Carrier authorization expired");}
}
