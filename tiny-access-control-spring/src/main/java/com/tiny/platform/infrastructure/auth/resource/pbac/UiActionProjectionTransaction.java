package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCurrentPlatformRoleGrantReader;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCurrentTenantRoleGrantReader;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Package-private transaction owner. Only UI presentation projections expose public entrypoints. */
final class UiActionProjectionTransaction {
    record Context(long actor,Long tenant,String kind,String verb,PolicyRelease release,PolicyModel.Scope scope,List<PolicyModel.Grant> grants,
                   Map<PolicyModel.Attribute,PolicyModel.Value> facts,Instant until,OperationRegistry registry) {
        String action(){return ((registry).requireExecutionPoints(switch(String.valueOf((kind)) + "|" + String.valueOf((verb))){case "navigation|read" -> Set.of("ui-action.navigation.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());}
        String resource(){return (switch (kind) { case "navigation" -> "ui-action-navigation"; default -> throw new IllegalArgumentException("Unknown UI projection kind"); });}
    }
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final ZoneId zone;
    private final JdbcCurrentPlatformRoleGrantReader platformProjectionReader;
    private final JdbcCurrentTenantRoleGrantReader tenantProjectionReader;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcAccountBaselineStore baselines;
    private final com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAccountSelfServiceFence account;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    UiActionProjectionTransaction(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit) {
        this.jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);this.zone=zone;
        baselines=new JdbcAccountBaselineStore(source,registry);
        this.platformProjectionReader=new JdbcCurrentPlatformRoleGrantReader(source,zone);
        this.tenantProjectionReader=new JdbcCurrentTenantRoleGrantReader(source,zone);
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);
        this.recentAge=Objects.requireNonNull(recentAge);this.audit=Objects.requireNonNull(audit);
        if(recentAge.isZero()||recentAge.isNegative())throw new IllegalArgumentException("Positive authentication age required");
        account=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAccountSelfServiceFence(source,clock,zone);transaction=new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    <T>T execute(String kind,String verb,Function<Context,T> operation) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("UI projection must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);Long tenant=TenantContext.getActiveTenantId();
        boolean platform="PLATFORM".equals(TenantContext.getActiveScopeType())&&tenant==null&&TenantContext.getActiveScopeId()==null&&ActiveTenantResponseSupport.resolveActiveTenantId(auth)==null;
        boolean scoped="TENANT".equals(TenantContext.getActiveScopeType())&&tenant!=null&&tenant>0&&tenant.equals(TenantContext.getActiveScopeId())&&tenant.equals(ActiveTenantResponseSupport.resolveActiveTenantId(auth));
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||(!platform&&!scoped))throw new AccessDeniedException("Current exact UI projection owner scope required");
        var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":tenant.toString());
        return transaction.execute(tx->{
            String action=((registry).requireExecutionPoints(switch(String.valueOf((kind)) + "|" + String.valueOf((verb))){case "navigation|read" -> Set.of("ui-action.navigation.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
            var published=releases.readActiveForExecution();
            var configured=baselines.read("NAVIGATION",scope.kind());
            var release=configured.effectiveRelease(published,scope,Set.of(action));
            release.compile(registry,Set.of());
            Instant observed=clock.instant(),until=account.lock(actor,scope.kind().name(),tenant);
            // Presentation expires at the actual authority/condition boundary; runtime version
            // checks and change events invalidate it earlier. Each business command retains its PEP.
            return current(actor,tenant,kind,verb,auth,release,scope,
                configured.grants(actor,scope,Set.of(action),observed,until),until,operation);
        });
    }

    private <T>T current(long actor,Long tenant,String kind,String verb,org.springframework.security.core.Authentication auth,PolicyRelease release,PolicyModel.Scope scope,List<PolicyModel.Grant> sources,Instant deadline,Function<Context,T> operation) {
        var proof=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,clock.instant(),recentAge);
        var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));
        var request=new PolicyModel.Request(Long.toString(actor),scope,scope,((registry).requireExecutionPoints(switch(String.valueOf((kind)) + "|" + String.valueOf((verb))){case "navigation|read" -> Set.of("ui-action.navigation.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),(switch (kind) { case "navigation" -> "ui-action-navigation"; default -> throw new IllegalArgumentException("Unknown UI projection kind"); }),true,facts,clock.instant());
        Instant until=PolicyFactDependencies.constrainDeadline(request,sources,release.policies(),release.platformConstraints(),proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),deadline);
        var context=new Context(actor,tenant,kind,verb,release,scope,sources,facts,until,registry);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(context);}});
        T result=operation.apply(context);fresh(context);return result;
    }
    record NavigationSources(List<PolicyModel.Grant> grants, Instant validUntil) {}
    NavigationSources navigationSources(Context context,Set<String> actions) {
        if (!context.kind().equals("navigation") || !TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Navigation projection requires the owned navigation transaction");
        fresh(context);
        var resources=new HashMap<String,String>();registry.operations().forEach(operation->resources.put(operation.action(),operation.resourceType()));
        if(actions.size()>256||!resources.keySet().containsAll(actions))throw new AccessDeniedException("Registered bounded navigation dependencies required");
        Instant observed=clock.instant();var sources=new ArrayList<PolicyModel.Grant>();
        if(!actions.isEmpty()) {
            if(context.tenant()==null)for(var grant:platformProjectionReader.readActions(context.actor(),actions,observed))
                sources.add(new PolicyModel.Grant("assignment:"+grant.assignmentId()+":role:"+grant.effectiveRoleId()+":permission:"+grant.permissionId(),"platform-assignment:"+grant.assignmentId(),Long.toString(context.actor()),context.scope(),grant.action(),resources.get(grant.action()),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(grant.conditionDocument()),grant.startsAt(),grant.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(grant.authorizationDocument())));
            else for(var grant:tenantProjectionReader.readActions(context.actor(),context.tenant(),actions,observed))
                sources.add(new PolicyModel.Grant("assignment:"+grant.assignmentId()+":role:"+grant.effectiveRoleId()+":permission:"+grant.permissionId(),"tenant-assignment:"+grant.assignmentId(),Long.toString(context.actor()),context.scope(),grant.action(),resources.get(grant.action()),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(grant.conditionDocument()),grant.startsAt(),grant.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(grant.authorizationDocument())));
        }
        Instant deadline=context.until();
        for(var grant:sources)if(grant.endsAt().isBefore(deadline))deadline=grant.endsAt();
        var boundaries=jdbc.queryForList("SELECT start_time,end_time FROM role_assignment WHERE principal_id=? AND BINARY principal_type=BINARY 'USER' AND tenant_id <=> ? AND BINARY scope_type=BINARY ? AND scope_id <=> ? ORDER BY id LIMIT 10001 FOR SHARE",context.actor(),context.tenant(),context.scope().kind().name(),context.tenant());
        if(boundaries.size()>10000)throw new AccessDeniedException("Navigation source boundary budget exceeded");
        for(var row:boundaries)for(var value:row.values())if(value!=null) {
            Instant instant=value instanceof LocalDateTime local?local.atZone(zone).toInstant():((java.sql.Timestamp)value).toLocalDateTime().atZone(zone).toInstant();
            if(instant.isAfter(observed)&&instant.isBefore(deadline))deadline=instant;
        }
        Instant until=deadline;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(until))throw new AccessDeniedException("Navigation dependency boundary expired");}});
        fresh(context);if(!clock.instant().isBefore(until))throw new AccessDeniedException("Navigation dependencies expired");
        return new NavigationSources(List.copyOf(sources),until);
    }
    OperationRegistry.Operation navigationOperation(String action) {
        return registry.operations().stream().filter(operation->operation.action().equals(action)).findFirst().orElseThrow(()->new AccessDeniedException("Unregistered navigation dependency"));
    }
    boolean registeredAction(String action){return registry.operations().stream().anyMatch(operation->operation.action().equals(action));}
    SqlPolicyQueryCompiler.Plan plan(Context context,SqlPolicyQueryCompiler.Bindings bindings) {
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(context.scope(),context.action(),context.resource(),context.grants(),context.release().policies()))
            throw new AccessDeniedException("Current UI projection read policy required");
        return new SqlPolicyQueryCompiler().compile(request(context,context.facts()),context.grants(),context.release().policies(),context.release().platformConstraints(),bindings,context.until());
    }
    boolean menuDenyFree(Context context,Map<String,Object> row) {
        fresh(context);var facts=new HashMap<>(context.facts());
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("exists"))),new PolicyModel.Flag(true));
        row.forEach((key,value)->{
            var attribute=(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key)));var type=com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("menu.carrier.create").attributeSchema().attributes().get(attribute);
            if(type==null||value==null)return;
            if(type==AttributeSchema.Type.TEXT && (value.toString().isBlank()||!value.toString().equals(value.toString().trim())))return;
            PolicyModel.Value fact=switch(type){case TEXT->new PolicyModel.Text(value.toString());case FLAG->{if(!(value instanceof Boolean flag))throw new AccessDeniedException("Invalid parent menu flag");yield new PolicyModel.Flag(flag);}case INTEGER->{if(!(value instanceof Number number))throw new AccessDeniedException("Invalid parent menu number");yield new PolicyModel.IntegerValue(number.longValue());}default->throw new IllegalStateException("Unsupported parent menu fact");};
            facts.put(attribute,fact);
        });
        var request=new PolicyModel.Request(Long.toString(context.actor()),context.scope(),context.scope(),((registry).requireExecutionPoints(Set.of("menu.navigation.structural","menu.navigation.tree")).action()),("menu-navigation"),true,facts,clock.instant());
        boolean result=menuDenyFree(request,context.release(),context.until());fresh(context);return result;
    }
    static boolean menuDenyFree(PolicyModel.Request request,PolicyRelease release,Instant until) {
        var denies=release.policies().stream().filter(p->p.effect()==PolicyModel.Effect.DENY).toList();
        return TrustedRiskDecisions.evaluate(request,List.of(),denies,release.platformConstraints(),Set.of(),until).outcome()==PolicyModel.Outcome.NOT_APPLICABLE;
    }
    void queryAudit(Context context,String point,String target) {
        fresh(context);audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation((("ui-action.navigation.read")),target),
            Long.toString(context.actor()),context.scope(),new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),context.release().epoch(),clock.instant()));fresh(context);
    }
    void authorize(Context context,String point,String target,Map<String,Object> before,Map<String,Object> after) {
        var facts=new HashMap<>(context.facts());facts.put(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(("id"))))),new PolicyModel.Text(target));
        facts(facts,"",before);facts(facts,"proposed",after);
        var snapshot=new PbacExecutionService.Snapshot(target,request(context,facts),context.grants(),context.release().compile(registry,Set.of()),context.release().epoch(),clock.instant(),context.until());
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation((("ui-action.navigation.read")),target),()->null);
    }
    private static void facts(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String prefix,Map<String,Object> row) {
        facts.put(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,((((((prefix)).isEmpty()?(("exists")):((prefix))+Character.toUpperCase((("exists")).charAt(0))+(("exists")).substring(1)))))))),new PolicyModel.Flag(row.containsKey("id")));
        row.forEach((key,value)->{
            var attribute=((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,((((((prefix)).isEmpty()?((key)):((prefix))+Character.toUpperCase(((key)).charAt(0))+((key)).substring(1))))))));var type=com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("ui-action.navigation.read").attributeSchema().attributes().get(attribute);
            if(type==null||value==null)return;
            if(type==AttributeSchema.Type.TEXT&&(value.toString().isBlank()||!value.toString().equals(value.toString().trim())))return;
            PolicyModel.Value fact=switch(type){case TEXT->new PolicyModel.Text(value.toString());case FLAG->{if(!(value instanceof Boolean flag))throw new AccessDeniedException("Invalid UI projection boolean fact");yield new PolicyModel.Flag(flag);}case INTEGER->{if(!(value instanceof Number number))throw new AccessDeniedException("Invalid UI projection integer fact");yield new PolicyModel.IntegerValue(number.longValue());}default->throw new IllegalStateException("Unsupported UI projection fact type");};
            facts.put(attribute,fact);
        });
    }
    private PolicyModel.Request request(Context context,Map<PolicyModel.Attribute,PolicyModel.Value> facts){return new PolicyModel.Request(Long.toString(context.actor()),context.scope(),context.scope(),context.action(),context.resource(),true,facts,clock.instant());}
    void fresh(Context context){if(!clock.instant().isBefore(context.until()))throw new AccessDeniedException("UI projection authorization expired");}
}
