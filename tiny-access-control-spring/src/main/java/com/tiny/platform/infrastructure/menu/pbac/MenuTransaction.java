package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.spring.pbac.CurrentResourceActor;
import com.tiny.platform.accesscontrol.spring.pbac.TinyObjectAuthorizationManager;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCurrentPlatformRoleGrantReader;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCurrentTenantRoleGrantReader;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Package-private transaction owner. Only fixed menu rule operations expose public entrypoints. */
final class MenuTransaction {
    record Context(long actor,Long tenant,String kind,String verb,PolicyRelease release,PolicyBundle bundle,PolicyModel.Scope scope,List<PolicyModel.Grant> grants,
                   Map<PolicyModel.Attribute,PolicyModel.Value> facts,Instant until,OperationRegistry registry,
                   Consumer<PbacExecutionService.AuditRecord> decisionAudit) {
        Context(long actor, Long tenant, String kind, String verb, PolicyRelease release, PolicyBundle bundle,
                PolicyModel.Scope scope, List<PolicyModel.Grant> grants, Map<PolicyModel.Attribute,PolicyModel.Value> facts,
                Instant until, OperationRegistry registry) {
            this(actor, tenant, kind, verb, release, bundle, scope, grants, facts, until, registry, null);
        }
        String action(){return ((registry).requireExecutionPoints(executionPoints(kind,verb)).action());}
        String resource(){return (switch((kind)){case "requirement"->"menu-requirement";case "carrier"->"menu";case "navigation"->("menu-navigation");default->throw new IllegalArgumentException("Unknown menu operation kind");});}
    }
    private static Set<String> executionPoints(String kind,String verb) {
        return switch(kind+"|"+verb) {
            case "navigation|read" -> Set.of("menu.navigation.structural","menu.navigation.tree");
            case "requirement|change" -> Set.of("menu.requirement.change");
            case "requirement|read" -> Set.of("menu.requirement.read");
            case "carrier|view" -> Set.of("menu.carrier.api-dependents");
            case "carrier|list" -> Set.of("menu.carrier.check-name","menu.carrier.check-url","menu.carrier.list","menu.carrier.parent","menu.carrier.tree-all");
            case "carrier|delete" -> Set.of("menu.carrier.batch-delete","menu.carrier.delete");
            case "carrier|edit-read" -> Set.of("menu.carrier.edit-read");
            case "carrier|update" -> Set.of("menu.carrier.sort","menu.carrier.update");
            case "carrier|create" -> Set.of("menu.carrier.create");
            default -> throw new IllegalArgumentException("Unknown execution operation");
        };
    }
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final DataSource dataSource;
    private final ZoneId zone;
    private final JdbcCurrentPlatformRoleGrantReader platformProjectionReader;
    private final JdbcCurrentTenantRoleGrantReader tenantProjectionReader;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcAccountBaselineStore baselines;
    private final com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAccountSelfServiceFence account;
    private final JdbcTenantRoleGrantFence grants;
    private final JdbcPlatformRoleGrantFence platformGrants;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<List<PbacExecutionService.AuditRecord>> navigationAudit;
    MenuTransaction(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit) {
        this(source, manager, releases, registry, clock, zone, recentAge, audit, records -> records.forEach(audit));
    }

    MenuTransaction(DataSource source, PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
            OperationRegistry registry, Clock clock, ZoneId zone, Duration recentAge,
            Consumer<PbacExecutionService.AuditRecord> audit, Consumer<List<PbacExecutionService.AuditRecord>> navigationAudit) {
        this.navigationAudit = Objects.requireNonNull(navigationAudit);
        this.dataSource = source;
        this.jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);this.zone=zone;
        baselines=new JdbcAccountBaselineStore(source,registry);
        this.platformProjectionReader=new JdbcCurrentPlatformRoleGrantReader(source,zone);
        this.tenantProjectionReader=new JdbcCurrentTenantRoleGrantReader(source,zone);
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);
        this.recentAge=Objects.requireNonNull(recentAge);this.audit=Objects.requireNonNull(audit);
        if(recentAge.isZero()||recentAge.isNegative())throw new IllegalArgumentException("Positive authentication age required");
        account=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAccountSelfServiceFence(source,clock,zone);
        grants=new JdbcTenantRoleGrantFence(source,zone,clock);platformGrants=new JdbcPlatformRoleGrantFence(source,zone,clock);transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    <T>T execute(String kind,String verb,Function<Context,T> operation) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Menu operation must own its current transaction");
        return transaction.execute(tx -> "navigation".equals(kind)
            ? JdbcOperationVerificationStore.reuseLockedNavigationReads(dataSource, () -> run(kind, verb, operation))
            : run(kind, verb, operation));
    }

    <T> T readCatalogInTransaction(Function<Context,T> operation) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Catalog labels require an owned transaction");
        return run("carrier","list",operation);
    }

    private <T> T run(String kind, String verb, Function<Context,T> operation) {
        var currentActor=CurrentResourceActor.require("Current exact menu owner scope required");
        var auth=currentActor.authentication();Long actor=currentActor.actor();Long tenant=currentActor.tenant();
        boolean platform=currentActor.platform();var scope=currentActor.scope();
        try{var validated=releases.readValidatedActiveForExecution(registry,Set.of());var release=validated.release();var bundle=validated.bundle();
            if ("navigation".equals(kind)) return navigation(currentActor,release,operation);
            if(platform)return platformGrants.execute(actor,((registry).requireExecutionPoints(executionPoints(kind,verb)).action()),authority->{
                var sources=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),(switch((kind)){case "requirement"->"menu-requirement";case "carrier"->"menu";case "navigation"->("menu-navigation");default->throw new IllegalArgumentException("Unknown menu operation kind");}),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                return current(actor,null,kind,verb,auth,release,bundle,scope,sources,authority.validUntil(),operation);
            });
            return grants.execute(actor,tenant,((registry).requireExecutionPoints(executionPoints(kind,verb)).action()),authority->{
                var sources=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"tenant-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),(switch((kind)){case "requirement"->"menu-requirement";case "carrier"->"menu";case "navigation"->("menu-navigation");default->throw new IllegalArgumentException("Unknown menu operation kind");}),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                return current(actor,tenant,kind,verb,auth,release,bundle,scope,sources,authority.validUntil(),operation);
            });}catch(JdbcTenantRoleGrantFence.SourceRejected|JdbcPlatformRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current menu source required",denied);}
    }
    /** Shares the UI-action projection's transaction and locks, taking a separate menu navigation decision. */
    <T> T readNavigationInTransaction(Function<Context,T> operation) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Menu reference resolution requires a navigation transaction");
        var actor = CurrentResourceActor.require("Current exact menu owner scope required");
        return navigation(actor, releases.readValidatedActiveForExecution(registry, Set.of()).release(), operation);
    }

    private <T> T navigation(CurrentResourceActor actor, PolicyRelease release, Function<Context,T> operation) {
        String action = registry.requireExecutionPoints(executionPoints("navigation","read")).action();
        var scope = actor.scope();
        Instant observed = clock.instant();
        Instant until = account.lock(actor.actor(),scope.kind().name(),actor.tenant());
        if (observed.plusSeconds(5).isBefore(until)) until=observed.plusSeconds(5);
        var configured=baselines.read("NAVIGATION",scope.kind());
        var baseline=configured.effectiveRelease(release,scope,Set.of(action));
        var records = new ArrayList<PbacExecutionService.AuditRecord>();
        T result;
        try {
            result = current(actor.actor(), actor.tenant(), "navigation", "read", actor.authentication(), baseline,
                baseline.compile(registry, Set.of()), scope,
                configured.grants(actor.actor(), scope, Set.of(action), observed, until), until, records::add, operation);
        } catch (RuntimeException | Error failure) {
            // Keep decision evidence even when the navigation transaction rejects the projection.
            try {
                navigationAudit.accept(records);
            } catch (RuntimeException auditFailure) {
                auditFailure.addSuppressed(failure);
                throw auditFailure;
            }
            throw failure;
        }
        navigationAudit.accept(records);
        return result;
    }

    private <T>T current(long actor,Long tenant,String kind,String verb,org.springframework.security.core.Authentication auth,PolicyRelease release,PolicyBundle bundle,PolicyModel.Scope scope,List<PolicyModel.Grant> sources,Instant deadline,Function<Context,T> operation) {
        return current(actor, tenant, kind, verb, auth, release, bundle, scope, sources, deadline, audit, operation);
    }

    private <T> T current(long actor, Long tenant, String kind, String verb,
            org.springframework.security.core.Authentication auth, PolicyRelease release, PolicyBundle bundle,
            PolicyModel.Scope scope, List<PolicyModel.Grant> sources, Instant deadline,
            Consumer<PbacExecutionService.AuditRecord> decisionAudit, Function<Context,T> operation) {
        var proof=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,clock.instant(),recentAge);
        var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));
        var request=new PolicyModel.Request(Long.toString(actor),scope,scope,((registry).requireExecutionPoints(executionPoints(kind,verb)).action()),(switch((kind)){case "requirement"->"menu-requirement";case "carrier"->"menu";case "navigation"->("menu-navigation");default->throw new IllegalArgumentException("Unknown menu operation kind");}),true,facts,clock.instant());
        Instant until=PolicyFactDependencies.constrainDeadline(request,sources,bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),deadline);
        var context=new Context(actor,tenant,kind,verb,release,bundle,scope,sources,facts,until,registry,decisionAudit);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(context);}});
        T result=operation.apply(context);fresh(context);return result;
    }
    <T>T withAction(Context origin,String kind,String verb,Function<Context,T> operation) {
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Menu secondary action requires owned transaction");fresh(origin);
        Function<java.util.List<PolicyModel.Grant>,T> apply=sources->{
            return current(origin.actor(),origin.tenant(),kind,verb,org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication(),origin.release(),origin.bundle(),origin.scope(),sources,origin.until(),operation);
        };
        if(origin.tenant()==null)return platformGrants.execute(origin.actor(),((registry).requireExecutionPoints(executionPoints(kind,verb)).action()),authority->apply.apply(authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),Long.toString(origin.actor()),origin.scope(),g.action(),(switch((kind)){case "requirement"->"menu-requirement";case "carrier"->"menu";case "navigation"->("menu-navigation");default->throw new IllegalArgumentException("Unknown menu operation kind");}),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList()));
        return grants.execute(origin.actor(),origin.tenant(),((registry).requireExecutionPoints(executionPoints(kind,verb)).action()),authority->apply.apply(authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"tenant-assignment:"+g.assignmentId(),Long.toString(origin.actor()),origin.scope(),g.action(),(switch((kind)){case "requirement"->"menu-requirement";case "carrier"->"menu";case "navigation"->("menu-navigation");default->throw new IllegalArgumentException("Unknown menu operation kind");}),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList()));
    }
    record NavigationSources(List<PolicyModel.Grant> grants, Instant validUntil, PolicyBundle bundle) {}
    NavigationSources navigationSources(Context context,Set<String> actions) {
        if (!context.kind().equals("navigation") || !TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Navigation projection requires the owned navigation transaction");
        fresh(context);
        if(actions.size()>256)throw new AccessDeniedException("Registered bounded navigation dependencies required");
        var resources=new HashMap<String,String>();
        for(String action:actions)resources.put(action,navigationOperation(action).resourceType());
        Instant observed=clock.instant();var sources=new ArrayList<PolicyModel.Grant>();
        if(!actions.isEmpty()) {
            if(context.tenant()==null)for(var grant:platformProjectionReader.readActions(context.actor(),actions,observed))
                sources.add(new PolicyModel.Grant("assignment:"+grant.assignmentId()+":role:"+grant.effectiveRoleId()+":permission:"+grant.permissionId(),"platform-assignment:"+grant.assignmentId(),Long.toString(context.actor()),context.scope(),grant.action(),resources.get(grant.action()),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(grant.conditionDocument()),grant.startsAt(),grant.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(grant.authorizationDocument())));
            else for(var grant:tenantProjectionReader.readActions(context.actor(),context.tenant(),actions,observed))
                sources.add(new PolicyModel.Grant("assignment:"+grant.assignmentId()+":role:"+grant.effectiveRoleId()+":permission:"+grant.permissionId(),"tenant-assignment:"+grant.assignmentId(),Long.toString(context.actor()),context.scope(),grant.action(),resources.get(grant.action()),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(grant.conditionDocument()),grant.startsAt(),grant.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(grant.authorizationDocument())));
        }
        // The account is already fenced by the owning NAVIGATION transaction. Dependency hints
        // must use the same explicitly configured self-service source as the final self APIs.
        // Selection and final object authorization remain separate checks.
        var selfService=baselines.read("SELF_SERVICE",context.scope().kind());
        var selfActions=selfService.select(context.scope().kind().name(),actions);
        sources.addAll(selfService.grants(context.actor(),context.scope(),selfActions,observed,context.until()));
        // The owned bundle already includes NAVIGATION rules. Overlay SELF_SERVICE only when it contributes rules.
        var dependencyBundle = selfActions.isEmpty() ? context.bundle()
            : selfService.effectiveRelease(context.release(),context.scope(),selfActions).compile(registry,Set.of());
        Instant deadline=context.until();
        for(var grant:sources)if(grant.endsAt().isBefore(deadline))deadline=grant.endsAt();
        var boundaries=jdbc.queryForList("SELECT start_time,end_time FROM role_assignment WHERE principal_id=? AND BINARY principal_type=BINARY 'USER' AND tenant_id <=> ? AND BINARY scope_type=BINARY ? AND scope_id <=> ? ORDER BY id LIMIT 10001 FOR SHARE",context.actor(),context.tenant(),context.scope().kind().name(),context.tenant());
        if(boundaries.size()>10000)throw new AccessDeniedException("Navigation source boundary budget exceeded");
        for(var row:boundaries)for(var value:row.values())if(value!=null) {
            Instant instant=value instanceof LocalDateTime local?local.atZone(zone).toInstant():((java.sql.Timestamp)value).toLocalDateTime().atZone(zone).toInstant();
            if(instant.isAfter(observed)&&instant.isBefore(deadline))deadline=instant;
        }
        Instant until=deadline;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){requireFresh(context, until);}});
        requireFresh(context, until);
        return new NavigationSources(List.copyOf(sources),until,dependencyBundle);
    }
    OperationRegistry.Operation navigationOperation(String action) {
        if(action==null)throw new AccessDeniedException("Unregistered navigation dependency");
        try { return registry.requireAction(action); }
        catch (IllegalArgumentException missing) { throw new AccessDeniedException("Unregistered navigation dependency", missing); }
    }
    boolean registeredAction(String action){if(action==null)return false;try{registry.requireAction(action);return true;}catch(IllegalArgumentException missing){return false;}}
    SqlPolicyQueryCompiler.Plan plan(Context context,SqlPolicyQueryCompiler.Bindings bindings) {
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(context.scope(),context.action(),context.resource(),context.grants(),context.release().policies()))
            throw new AccessDeniedException("Current menu rule read policy required");
        return new SqlPolicyQueryCompiler().compile(request(context,context.facts()),context.grants(),context.release().policies(),context.release().platformConstraints(),bindings,context.until());
    }
    void queryAudit(Context context,String point,String target) {
        fresh(context);decisionAudit(context).accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(("menu."+(context.kind())+"."+(point)),target),
            Long.toString(context.actor()),context.scope(),new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),context.release().epoch(),clock.instant()));fresh(context);
    }
    OperationRegistry registry(){return registry;}
    boolean structuralDenyFree(Context context,Map<String,Object> row,PolicyBundle bundle){
        fresh(context);var facts=new HashMap<>(context.facts());facts(facts,"",row);
        return StructuralMenuAncestors.noExplicitDeny(request(context,facts),bundle,context.until());
    }
    void structuralAudit(Context context,long ancestorId,long allowedDescendantId){
        fresh(context);decisionAudit(context).accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(("menu."+("navigation")+"."+("structural")),"ancestor:"+ancestorId+":allowed-descendant:"+allowedDescendantId),
            Long.toString(context.actor()),context.scope(),new PolicyModel.Decision(PolicyModel.Outcome.NOT_APPLICABLE,"STRUCTURAL_ANCESTOR_FROM_CURRENT_ALLOWED_DESCENDANT",Set.of(),Set.of(),Set.of()),context.release().epoch(),clock.instant()));fresh(context);
    }
    void authorize(Context context,String point,String target,Map<String,Object> before,Map<String,Object> after) {
        var facts=new HashMap<>(context.facts());facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(target));
        facts(facts,"",before);if(!after.isEmpty())facts(facts,"proposed",after);
        fresh(context);
        new TinyObjectAuthorizationManager(PbacExecutionService.forObjects(registry,
            ignored->new PbacExecutionService.Authority(Long.toString(context.actor()),context.scope(),true,context.grants(),
                context.bundle(),context.release().epoch(),context.until(),Map.of()),
            (invocation,authority)->new PbacExecutionService.Target(target,facts),clock,decisionAudit(context),Map.of(),
                TinyObjectAuthorizationManager.commitFence(clock, () -> expired(context, "Object authorization expired before commit"))))
            .verify(()->org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication(),
                new PbacExecutionService.Invocation("menu."+context.kind()+"."+point,target));
    }
    private Consumer<PbacExecutionService.AuditRecord> decisionAudit(Context context) {
        return context.decisionAudit() == null ? audit : context.decisionAudit();
    }

    private static void facts(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String prefix,Map<String,Object> row) {
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?("exists"):(prefix)+Character.toUpperCase(("exists").charAt(0))+("exists").substring(1))))),new PolicyModel.Flag(row.containsKey("id")));
        var schema = OperationContracts.requireExecutionPoint("menu.carrier.create").attributeSchema().attributes();
        row.forEach((key,value)->{
            var attribute=(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?(key):(prefix)+Character.toUpperCase((key).charAt(0))+(key).substring(1)))));var type=schema.get(attribute);
            if(type==null||value==null)return;
            if(type==AttributeSchema.Type.TEXT&&(value.toString().isBlank()||!value.toString().equals(value.toString().trim())))return;
            PolicyModel.Value fact=switch(type){case TEXT->new PolicyModel.Text(value.toString());case FLAG->{if(!(value instanceof Boolean flag))throw new AccessDeniedException("Invalid menu rule boolean fact");yield new PolicyModel.Flag(flag);}case INTEGER->{if(!(value instanceof Number number))throw new AccessDeniedException("Invalid menu rule integer fact");yield new PolicyModel.IntegerValue(number.longValue());}default->throw new IllegalStateException("Unsupported menu rule fact type");};
            facts.put(attribute,fact);
        });
    }
    private PolicyModel.Request request(Context context,Map<PolicyModel.Attribute,PolicyModel.Value> facts){return new PolicyModel.Request(Long.toString(context.actor()),context.scope(),context.scope(),context.action(),context.resource(),true,facts,clock.instant());}
    void fresh(Context context) {
        requireFresh(context, context.until());
    }
    void requireFresh(Context context, Instant deadline) {
        if (!clock.instant().isBefore(deadline)) throw expired(context, "Menu authorization expired");
    }
    private static AccessDeniedException expired(Context context, String message) {
        if (!"navigation".equals(context.kind())) return new AccessDeniedException(message);
        var decision = new PolicyModel.Decision(PolicyModel.Outcome.DENY, "AUTHORIZATION_SNAPSHOT_STALE",
            Set.of(), Set.of(), Set.of());
        return new AuthorizationDeniedException(message, new TinyObjectAuthorizationManager.Rejected(decision));
    }

    public com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry operationRegistry(){return registry;}
}
