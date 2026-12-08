package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.pbac.JdbcDelegationCurrentAuthority;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** All row reads join the same original source, credential, policy and worker fence as their native job. */
final class NativeExportRowAuthority {
    static final String WORKLOAD="export-worker";
    private static final PolicyModel.Attribute RECENT_TOTP =
            new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT, "recentTotp");
    private final TrustedRiskFactsPort riskFacts;
    private final com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness;
    private final DataSource source;private final ZoneId storedZone;
    private final com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification verification;
    private final JdbcPlatformRoleGrantFence platform;
    private final JdbcTenantRoleGrantFence tenant;
    private final DelegationAuthority delegations;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final Clock clock;
    private final tools.jackson.databind.ObjectMapper evidenceMapper=tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build();
    private final Consumer<List<PbacExecutionService.AuditRecord>> audit;
    record Scope(long actor,boolean platform,Long tenantId,PolicyModel.Scope policyScope) {
        Scope {if(actor<1 || platform&&tenantId!=null || !platform&&(tenantId==null || tenantId<1))throw new IllegalArgumentException("Exact native export identity required");
            var expected=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":tenantId.toString());
            if(!expected.equals(policyScope))throw new IllegalArgumentException("Native export policy scope mismatch");}
    }
    record ReadContext(Scope scope,String action,NativeExportDatasetCatalog.Definition dataset,PolicyRelease release,
            List<PolicyModel.Grant> grants,Map<PolicyModel.Attribute,PolicyModel.Value> trustedFacts,
            Instant observed,Instant until,SqlPolicyQueryCompiler.Plan plan,TransactionSynchronization transactionMarker) {}
    NativeExportRowAuthority(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source,ZoneId storedZone,DelegationAuthority delegations,
            JdbcPolicyReleaseStore releases,OperationRegistry registry,Clock clock,Consumer<List<PbacExecutionService.AuditRecord>> audit){
        this.freshness=freshness;this.source=source;this.storedZone=storedZone;
        verification=new com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification(source,new org.springframework.jdbc.datasource.DataSourceTransactionManager(source),(CredentialRealmVerifier)null,(CredentialTotpVerifier)null,new JdbcOriginalCredentialTransactionFence(source,clock,storedZone),clock,storedZone);
        riskFacts=new com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider(freshness,new JdbcOriginalCredentialTransactionFence(source,clock,storedZone),clock).withOperationVerification(verification);
        platform=new JdbcPlatformRoleGrantFence(source,storedZone,clock);tenant=new JdbcTenantRoleGrantFence(source,storedZone,clock);
        this.delegations=delegations;this.releases=releases;this.registry=registry;this.clock=clock;this.audit=audit;
    }
    PolicyModel.Condition initialRange(Scope scope,NativeExportDatasetCatalog.Definition dataset,Map<PolicyModel.Attribute,PolicyModel.Value> trustedRequestFacts){
        transaction();String action=rowAction(scope.platform(),dataset.key());
        var release=releases.readActiveForExecution();release.compile(registry,Set.of());
        return currentSources(scope,action,dataset.resource(),(grants,until)->{
            var limits=GrantRangeLimits.effectiveGrants(scope.policyScope(),action,dataset.resource(),grants,release);
            if(limits.isEmpty())throw new AccessDeniedException("Current independent dataset export policy required");
            var bound=ExportRangeSnapshot.bind(new PolicyModel.Any(limits),trustedRequestFacts);dataset.schema().validate(bound);
            if(bound instanceof PolicyModel.Constant constant && !constant.value())throw new AccessDeniedException("No authorized dataset export range");
            return bound;
        });
    }
    PolicyModel.Condition initialSubmissionRange(Scope scope, NativeExportDatasetCatalog.Definition dataset,
            Map<PolicyModel.Attribute,PolicyModel.Value> trustedRequestFacts) {
        var original = initialRange(scope, dataset, trustedRequestFacts);
        var service = new JdbcWorkloadSourceStore(source, storedZone).readCurrent(WORKLOAD, clock.instant());
        var action = rowAction(scope.platform(), dataset.key());
        var grants = service.authorizedGrants(scope.policyScope(), action, registry);
        var limits = GrantRangeLimits.effectiveGrants(scope.policyScope(), action, dataset.resource(), grants,
                releases.readActiveForExecution());
        if (limits.size() != 1) return original;
        var subject = Map.<PolicyModel.Attribute,PolicyModel.Value>of(
                new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT, "id"), new PolicyModel.Text("workload:" + WORKLOAD));
        if (GrantConditionContainment.covered(original, limits, subject)) return original;
        var bounded = ExportRangeSnapshot.bind(limits.getFirst(), subject);
        dataset.schema().validate(bounded);
        return new PolicyModel.All(List.of(original, bounded));
    }

    Map<PolicyModel.Attribute,PolicyModel.Value> trustedRequestFacts(VerifiedCredentialContext.Snapshot original){
        var totp=com.tiny.platform.core.oauth.security.RecentAuthenticationFacts.evaluateVerifiedAt(original.originalFactors().stream().filter(f->f.factorAuthority().equals("FACTOR_TOTP")).map(com.tiny.platform.identityaccess.application.model.CredentialRealmProof::verifiedAt).max(Comparator.naturalOrder()).orElse(null),clock.instant(),freshness.sensitiveTotp());
        return Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(original.subjectId())),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(totp.state().name()));
    }
    record SheetPolicy(NativeExportDatasetCatalog.Definition dataset,PolicyModel.Condition originalRange){
        SheetPolicy{Objects.requireNonNull(dataset);Objects.requireNonNull(originalRange);}
    }
    <T>T execute(UUID delegationId,List<DelegationAuthority.Binding> bindings,DelegationAuthority.Stage stage,
            NativeExportDatasetCatalog.Definition dataset,PolicyModel.Condition originalRange,Function<ReadContext,T> work){
        return executePlans(delegationId,bindings,stage,List.of(new SheetPolicy(dataset,originalRange)),contexts->work.apply(contexts.getFirst()));
    }
    /** Build each sheet policy from original sources revalidated in the current transaction. */
    <T>T executePlans(UUID delegationId,List<DelegationAuthority.Binding> bindings,DelegationAuthority.Stage stage,
            List<SheetPolicy> sheets,Function<List<ReadContext>,T> work){
        transaction();if(sheets.isEmpty()||sheets.size()>32)throw new IllegalArgumentException("Bounded sheet policies required");
        var verified=delegations.revalidateAndReadFacts(delegationId,bindings,WORKLOAD,stage);
        var delegated=verified.delegation();var facts=verified.facts();var first=delegated.bindings().getFirst();
        if(facts.subjectId()!=first.subjectId()||!facts.scopeType().equals(first.scopeType())||!Objects.equals(facts.scopeId(),first.scopeId()))throw new AccessDeniedException("Delegated row identity mismatch");
        boolean isPlatform="PLATFORM".equals(facts.scopeType());var scope=new Scope(facts.subjectId(),isPlatform,facts.scopeId(),new PolicyModel.Scope(isPlatform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,isPlatform?"platform":facts.scopeId().toString()));
        var trusted=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(facts.subjectId())),RECENT_TOTP,new PolicyModel.Text(facts.totpState()));
        var document = evidenceMapper.readValue(delegated.evidence().sourceProof(), JdbcDelegationCurrentAuthority.Document.class);
        Map<PolicyModel.Attribute, Instant> factDeadlines = "RECENT".equals(facts.totpState())
                ? Map.of(RECENT_TOTP, Objects.requireNonNullElse(document.totpUntil(), Instant.MIN)) : Map.of();
        try(var credential=VerifiedCredentialContext.bind(new VerifiedCredentialContext.Snapshot(facts.subjectId(),facts.scopeId(),facts.scopeType(),facts.scopeId(),delegated.evidence().tokenSecurityVersion(),delegated.evidence().tokenNotBefore(),facts.authenticationUntil(),facts.authorityUntil(),facts.originalFactors(),VerifiedCredentialContext.Kind.DELEGATION));var risk=TrustedRiskFactsPip.bind(new com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider(freshness,new JdbcOriginalCredentialTransactionFence(source,clock,storedZone),clock).withOperationVerification((request,until)->verification.checkDelegated(request,until,document.operationReceipts().get(request.action()))))){
            var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            List<NativeExportDatasetCatalog.Definition> datasets=sheets.stream().map(SheetPolicy::dataset).collect(java.util.stream.Collectors.toMap(NativeExportDatasetCatalog.Definition::key,Function.identity(),(left,right)->{if(!left.equals(right))throw new IllegalArgumentException("Dataset definition drift");return left;},LinkedHashMap::new)).values().stream().toList();
            var originalActions=VerifiedExportDelegationSources.read(document);
            var selected=new HashMap<String,List<AuthorizationSourceProofReader.Proof>>();
            for(var action:originalActions)if(selected.putIfAbsent(action.action(),List.copyOf(action.sources()))!=null)throw new AccessDeniedException("Duplicate original dataset source action");
            var originalSources=new HashMap<String,LockedSource>();
            Instant deadline=min(facts.authorityUntil(),delegated.evidence().expiresAt());
            for(var dataset:datasets){String action=rowAction(scope.platform(),dataset.key());var proofs=selected.get(action);
                if(proofs==null||proofs.isEmpty())throw new AccessDeniedException("Original verified dataset source required");
                var grants=new ArrayList<PolicyModel.Grant>();Instant until=deadline;
                for(var proof:proofs){if(!action.equals(proof.action()))throw new AccessDeniedException("Original dataset action differs");
                    String key;try{key="source:"+HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(evidenceMapper.writeValueAsBytes(proof)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
                    grants.add(new PolicyModel.Grant(key,"original-source:"+proof.assignmentId(),Long.toString(scope.actor()),scope.policyScope(),action,dataset.resource(),GrantSourceConditions.decode(proof.conditionDocument()),proof.startsAt(),proof.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(proof.authorizationDocument())));until=min(until,proof.endsAt());
                }
                originalSources.put(dataset.key(),new LockedSource(List.copyOf(grants),until));
            }
            return executeOriginalPlans(originalSources,scope,sheets,release,trusted,factDeadlines,work);
        }
    }
    private record LockedSource(List<PolicyModel.Grant> grants,Instant until){}
    private <T>T executeOriginalPlans(Map<String,LockedSource> sources, Scope scope, List<SheetPolicy> sheets,
            PolicyRelease release, Map<PolicyModel.Attribute,PolicyModel.Value> trusted, Map<PolicyModel.Attribute, Instant> factDeadlines,
            Function<List<ReadContext>,T> work) {
        var contexts=new ArrayList<ReadContext>();
        for(var sheet:sheets){
            var dataset=sheet.dataset();var source=sources.get(dataset.key());String action=rowAction(scope.platform(),dataset.key());
            Instant now=clock.instant();
            var constrained=source.grants().stream().map(g->new PolicyModel.Grant(g.id(),g.sourceId(),g.subjectId(),g.scope(),g.action(),g.resourceType(),new PolicyModel.All(List.of(g.condition(),sheet.originalRange())),g.startsAt(),g.endsAt(),g.authorization())).toList();
            var request=new PolicyModel.Request(Long.toString(scope.actor()),scope.policyScope(),scope.policyScope(),action,dataset.resource(),true,trusted,now);
            Instant until = factDeadlines.isEmpty() ? source.until() : PolicyFactDependencies.constrainDeadline(
                    request, constrained, release.policies(), release.platformConstraints(), factDeadlines, source.until());
            if(!now.isBefore(until))throw new AccessDeniedException("Original export authority expired");
            var plan=new SqlPolicyQueryCompiler().compile(request,constrained,release.policies(),release.platformConstraints(),new SqlPolicyQueryCompiler.Bindings(dataset.scopeColumn(),dataset.factColumns(),dataset.schema()),until);
            var marker=new TransactionSynchronization(){};TransactionSynchronizationManager.registerSynchronization(marker);
            var context=new ReadContext(scope,action,dataset,release,constrained,trusted,now,min(until,plan.validUntil()),plan,marker);contexts.add(context);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(context);}});
        }
        T result=work.apply(List.copyOf(contexts));contexts.forEach(this::fresh);return result;
    }
    List<JdbcNativeExportRows.Row> verifyRows(ReadContext context,List<JdbcNativeExportRows.Row> rows){
        fresh(context);
        var bundle=context.release().compile(registry,Set.of());var records=new ArrayList<PbacExecutionService.AuditRecord>();
        try{
            var result=new ArrayList<JdbcNativeExportRows.Row>();
            String verb=context.dataset().key().equals("user")?"user-row":"usage-row";
            for(var row:rows){
                if(!clock.instant().isBefore(row.validUntil()))throw new AccessDeniedException("Current export row time boundary reached");
                if(!row.validUntil().equals(Instant.MAX))TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(row.validUntil()))throw new AccessDeniedException("Export row time boundary reached before commit");}});
                if(row.facts().keySet().stream().anyMatch(a->a.namespace()!=PolicyModel.Namespace.RESOURCE))throw new AccessDeniedException("Dataset cannot replace trusted original subject or environment facts");
                var facts=new HashMap<>(context.trustedFacts());facts.putAll(row.facts());
                var snapshot=new PbacExecutionService.Snapshot(Long.toString(row.id()),new PolicyModel.Request(Long.toString(context.scope().actor()),context.scope().policyScope(),context.scope().policyScope(),context.action(),context.dataset().resource(),true,facts,context.observed()),context.grants(),bundle,context.release().epoch(),context.observed(),context.until());
                result.add(new PbacExecutionService(registry,ignored->snapshot,clock,records::add,Map.of()).execute(new PbacExecutionService.Invocation(("export.native."+((context.scope().platform())?"platform":"tenant")+"."+(verb)),Long.toString(row.id())),()->row));
            }
            fresh(context);return List.copyOf(result);
        }finally{if(!records.isEmpty())audit.accept(List.copyOf(records));}
    }
    void requireBeforeCommit(Instant until){
        transaction();if(!clock.instant().isBefore(until))throw new AccessDeniedException("Captured export authority boundary reached");
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(until))throw new AccessDeniedException("Captured export authority boundary reached before commit");}});
    }
    private interface Sources<T>{T execute(List<PolicyModel.Grant> grants,Instant until);}
    private <T>T currentSources(Scope scope,String action,String resource,Sources<T> callback){
        try{
            if(scope.platform())return platform.execute(scope.actor(),action,s->callback.execute(s.grants().stream().map(g->grant(scope,resource,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.conditionDocument(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.authorizationDocument())).toList(),s.validUntil()));
            return tenant.execute(scope.actor(),scope.tenantId(),action,s->callback.execute(s.grants().stream().map(g->grant(scope,resource,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.conditionDocument(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.authorizationDocument())).toList(),s.validUntil()));
        }catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected missing){throw new AccessDeniedException("Current independent dataset export source required",missing);}
    }
    private static PolicyModel.Grant grant(Scope scope,String resource,long assignment,long role,long permission,String action,String condition,Instant start,Instant end,String source,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(scope.actor()),scope.policyScope(),action,resource,GrantSourceConditions.decode(condition),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    String rowAction(boolean platform,String dataset){return ((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((dataset.equals("user")?"user-row":"usage-row"))){case "false|user-row" -> Set.of("export.native.tenant.user-row"); case "false|publish" -> Set.of("export.native.tenant.publish"); case "false|field" -> Set.of("export.native.tenant.field"); case "false|download" -> Set.of("export.native.tenant.download"); case "false|usage-row" -> Set.of("export.native.tenant.usage-row"); case "false|execute" -> Set.of("export.native.tenant.execute"); case "false|submit" -> Set.of("export.native.tenant.submit","export.native.tenant.submit.commit","export.native.tenant.submit.prepare"); case "true|user-row" -> Set.of("export.native.platform.user-row"); case "true|publish" -> Set.of("export.native.platform.publish"); case "true|field" -> Set.of("export.native.platform.field"); case "true|download" -> Set.of("export.native.platform.download"); case "true|usage-row" -> Set.of("export.native.platform.usage-row"); case "true|execute" -> Set.of("export.native.platform.execute"); case "true|submit" -> Set.of("export.native.platform.submit","export.native.platform.submit.commit","export.native.platform.submit.prepare"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());}
    private static Instant min(Instant a,Instant b){return a.isBefore(b)?a:b;}
    private void fresh(ReadContext context){if(!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.isSynchronizationActive()||!TransactionSynchronizationManager.getSynchronizations().contains(context.transactionMarker()))throw new AccessDeniedException("Original dataset context belongs to another transaction");if(clock.instant().isBefore(context.observed()) || !clock.instant().isBefore(context.until()))throw new AccessDeniedException("Export row authority expired");}
    private static void transaction(){if(!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly() || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),TransactionDefinition.ISOLATION_REPEATABLE_READ))throw new IllegalStateException("Native export authority requires owning fenced repeatable-read transaction");}
}
