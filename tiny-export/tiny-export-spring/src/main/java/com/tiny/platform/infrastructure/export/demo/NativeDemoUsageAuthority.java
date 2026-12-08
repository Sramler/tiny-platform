package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.infrastructure.export.pbac.VerifiedExportDelegationSources;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** An owned command holds one original request/source set through before/proposed/actual decisions and audit. */
final class NativeDemoUsageAuthority {
    private final TrustedRiskFactsPort riskFacts;
    private final DataSource dataSource;private final ZoneId storedZone;private final com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification verification;
    private final JdbcTenantRoleGrantFence tenant;private final JdbcPlatformRoleGrantFence platform;private final TransactionTemplate tx;
    private final JdbcPolicyReleaseStore releases;private final OperationRegistry registry;private final com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness;private final Clock clock;
    private final Consumer<List<PbacExecutionService.AuditRecord>> audit;
    private final JdbcAuthorizationSourceProofReader sourceProofReader;
    NativeDemoUsageAuthority(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,Clock clock,ZoneId zone,Consumer<List<PbacExecutionService.AuditRecord>> audit,OperationVerification.Gate verification){
        this.dataSource=source;this.storedZone=zone;this.verification=verification instanceof com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification nativeGate?nativeGate:new com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification(source,manager,(com.tiny.platform.identityaccess.application.port.CredentialRealmVerifier)null,(com.tiny.platform.identityaccess.application.port.CredentialTotpVerifier)null,new JdbcOriginalCredentialTransactionFence(source,clock,zone),clock,zone);
        riskFacts=new com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider(freshness,new JdbcOriginalCredentialTransactionFence(source,clock,zone),clock).withOperationVerification(verification);
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.freshness=Objects.requireNonNull(freshness);this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);
        sourceProofReader=new JdbcAuthorizationSourceProofReader(source,zone);
        tenant=new JdbcTenantRoleGrantFence(source,zone,clock);platform=new JdbcPlatformRoleGrantFence(source,zone,clock);
        tx=new TransactionTemplate(Objects.requireNonNull(manager));tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setTimeout(20);
    }
    <T> T withLockedVerificationConfiguration(Supplier<T> work) {
        return JdbcOperationVerificationStore.reuseLockedReads(dataSource, work);
    }

    <T>T execute(Set<String> verbs,Function<Context,T> work){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Native demo request must own its transaction");
        var request=VerifiedCredentialContext.current();var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        if(request==null||request.kind()!=VerifiedCredentialContext.Kind.REQUEST||auth==null||!auth.isAuthenticated()||actor==null||actor!=request.subjectId()
            ||!Objects.equals(request.scopeType(),TenantContext.getActiveScopeType())||!Objects.equals(request.tenantId(),TenantContext.getActiveTenantId())||!Objects.equals(request.scopeId(),TenantContext.getActiveScopeId())
            ||!(request.scopeType().equals("PLATFORM")?request.tenantId()==null&&request.scopeId()==null:request.scopeType().equals("TENANT")&&request.tenantId()!=null&&request.tenantId().equals(request.scopeId())))throw new VerifiedCredentialContext.Rejected("Original native demo request identity and exact scope required");
        boolean isPlatform=request.scopeType().equals("PLATFORM");var scope=new PolicyModel.Scope(isPlatform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,isPlatform?"platform":request.scopeId().toString());
        var actions=verbs.stream().map(v->((registry).requireExecutionPoints(switch(String.valueOf((isPlatform)) + "|" + String.valueOf((v))){case "false|retry" -> Set.of("demo.generation.retry.tenant"); case "true|retry" -> Set.of("demo.generation.retry.platform"); case "false|create.result" -> Set.of("demo.usage.native.tenant.create.result"); case "false|update.result" -> Set.of("demo.usage.native.tenant.update.result"); case "false|list" -> Set.of("demo.usage.native.tenant.list"); case "false|read" -> Set.of("demo.usage.native.tenant.read"); case "false|delete" -> Set.of("demo.usage.native.tenant.delete","demo.usage.native.tenant.delete.commit","demo.usage.native.tenant.delete.prepare"); case "false|generate" -> Set.of("demo.usage.native.tenant.generate","demo.usage.native.tenant.generate.commit","demo.usage.native.tenant.generate.prepare","demo.usage.native.tenant.generate.status"); case "false|update" -> Set.of("demo.usage.native.tenant.update","demo.usage.native.tenant.update.commit","demo.usage.native.tenant.update.prepare"); case "false|create" -> Set.of("demo.usage.native.tenant.create","demo.usage.native.tenant.create.commit","demo.usage.native.tenant.create.prepare"); case "false|clear" -> Set.of("demo.usage.native.tenant.clear","demo.usage.native.tenant.clear.commit","demo.usage.native.tenant.clear.prepare"); case "true|create.result" -> Set.of("demo.usage.native.platform.create.result"); case "true|update.result" -> Set.of("demo.usage.native.platform.update.result"); case "true|list" -> Set.of("demo.usage.native.platform.list"); case "true|read" -> Set.of("demo.usage.native.platform.read"); case "true|delete" -> Set.of("demo.usage.native.platform.delete","demo.usage.native.platform.delete.commit","demo.usage.native.platform.delete.prepare"); case "true|generate" -> Set.of("demo.usage.native.platform.generate","demo.usage.native.platform.generate.commit","demo.usage.native.platform.generate.prepare","demo.usage.native.platform.generate.status"); case "true|update" -> Set.of("demo.usage.native.platform.update","demo.usage.native.platform.update.commit","demo.usage.native.platform.update.prepare"); case "true|create" -> Set.of("demo.usage.native.platform.create","demo.usage.native.platform.create.commit","demo.usage.native.platform.create.prepare"); case "true|clear" -> Set.of("demo.usage.native.platform.clear","demo.usage.native.platform.clear.commit","demo.usage.native.platform.clear.prepare"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action())).collect(java.util.stream.Collectors.toSet());
        try{return tx.execute(status->{var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            if(isPlatform)return platform.executeActions(actor,actions,sources->held(new Context(actor,null,true,scope,release,bundle,sources.grants().stream().map(g->grant(actor,scope,g.action(),g.assignmentId(),g.effectiveRoleId(),g.rolePermissionId(),g.permissionId(),g.conditionDocument(),g.startsAt(),g.endsAt(),g.authorizationDocument())).toList(),min(request.authorityUntil(),sources.validUntil())),work));
            return tenant.executeActions(actor,request.tenantId(),actions,sources->held(new Context(actor,request.tenantId(),false,scope,release,bundle,sources.grants().stream().map(g->grant(actor,scope,g.action(),g.assignmentId(),g.effectiveRoleId(),g.rolePermissionId(),g.permissionId(),g.conditionDocument(),g.startsAt(),g.endsAt(),g.authorizationDocument())).toList(),min(request.authorityUntil(),sources.validUntil())),work));
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected missing){
            throw new AccessDeniedException("Current native demo authorization source required",missing);
        }
    }
    <T>T heldDelegated(com.tiny.platform.identityaccess.application.port.DelegationAuthority store,UUID delegationId,
            List<com.tiny.platform.identityaccess.application.port.DelegationAuthority.Binding> exactBindings,String workload,
            com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage stage,Set<String> verbs,Function<Context,T> work){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Delegated demo execution requires held transaction");
        var verified=Objects.requireNonNull(store).revalidateAndReadFacts(delegationId,exactBindings,workload,stage);
        var facts=verified.facts();var evidence=verified.delegation().evidence();boolean isPlatform=facts.scopeType().equals("PLATFORM");
        var mapper=tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build();
        var originalActions=VerifiedExportDelegationSources.read(mapper,evidence.sourceProof());
        var selected=new HashMap<String,List<com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader.Proof>>();
        for(var action:originalActions)if(selected.putIfAbsent(action.action(),List.copyOf(action.sources()))!=null)throw new AccessDeniedException("Duplicate original action proof");
        var scope=new PolicyModel.Scope(isPlatform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,isPlatform?"platform":facts.scopeId().toString());
        var grants=new ArrayList<PolicyModel.Grant>();
        for(String verb:Set.copyOf(verbs)){String action=((registry).requireExecutionPoints(switch(String.valueOf((isPlatform)) + "|" + String.valueOf((verb))){case "false|retry" -> Set.of("demo.generation.retry.tenant"); case "true|retry" -> Set.of("demo.generation.retry.platform"); case "false|create.result" -> Set.of("demo.usage.native.tenant.create.result"); case "false|update.result" -> Set.of("demo.usage.native.tenant.update.result"); case "false|list" -> Set.of("demo.usage.native.tenant.list"); case "false|read" -> Set.of("demo.usage.native.tenant.read"); case "false|delete" -> Set.of("demo.usage.native.tenant.delete","demo.usage.native.tenant.delete.commit","demo.usage.native.tenant.delete.prepare"); case "false|generate" -> Set.of("demo.usage.native.tenant.generate","demo.usage.native.tenant.generate.commit","demo.usage.native.tenant.generate.prepare","demo.usage.native.tenant.generate.status"); case "false|update" -> Set.of("demo.usage.native.tenant.update","demo.usage.native.tenant.update.commit","demo.usage.native.tenant.update.prepare"); case "false|create" -> Set.of("demo.usage.native.tenant.create","demo.usage.native.tenant.create.commit","demo.usage.native.tenant.create.prepare"); case "false|clear" -> Set.of("demo.usage.native.tenant.clear","demo.usage.native.tenant.clear.commit","demo.usage.native.tenant.clear.prepare"); case "true|create.result" -> Set.of("demo.usage.native.platform.create.result"); case "true|update.result" -> Set.of("demo.usage.native.platform.update.result"); case "true|list" -> Set.of("demo.usage.native.platform.list"); case "true|read" -> Set.of("demo.usage.native.platform.read"); case "true|delete" -> Set.of("demo.usage.native.platform.delete","demo.usage.native.platform.delete.commit","demo.usage.native.platform.delete.prepare"); case "true|generate" -> Set.of("demo.usage.native.platform.generate","demo.usage.native.platform.generate.commit","demo.usage.native.platform.generate.prepare","demo.usage.native.platform.generate.status"); case "true|update" -> Set.of("demo.usage.native.platform.update","demo.usage.native.platform.update.commit","demo.usage.native.platform.update.prepare"); case "true|create" -> Set.of("demo.usage.native.platform.create","demo.usage.native.platform.create.commit","demo.usage.native.platform.create.prepare"); case "true|clear" -> Set.of("demo.usage.native.platform.clear","demo.usage.native.platform.clear.commit","demo.usage.native.platform.clear.prepare"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());var proofs=selected.get(action);
            if(proofs==null||proofs.isEmpty())throw new AccessDeniedException("Original delegated action source required");
            for(var proof:proofs){if(!action.equals(proof.action()))throw new AccessDeniedException("Original source action differs");
                String sourceKey;try{sourceKey="source:"+HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(proof)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
                grants.add(new PolicyModel.Grant(sourceKey,"original-source:"+proof.assignmentId(),Long.toString(facts.subjectId()),scope,action,registry.requireAction(action).resourceType(),GrantSourceConditions.decode(proof.conditionDocument()),proof.startsAt(),proof.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(proof.authorizationDocument())));
            }
        }
        var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
        Instant deadline=delegatedDeadline(facts.authorityUntil(),evidence.expiresAt(),grants);
        var snapshot=new VerifiedCredentialContext.Snapshot(facts.subjectId(),isPlatform?null:facts.scopeId(),facts.scopeType(),facts.scopeId(),evidence.tokenSecurityVersion(),evidence.tokenNotBefore(),facts.authenticationUntil(),facts.authorityUntil(),facts.originalFactors(),VerifiedCredentialContext.Kind.DELEGATION);
        try(var original=VerifiedCredentialContext.bind(snapshot)){
            var context=new Context(facts.subjectId(),isPlatform?null:facts.scopeId(),isPlatform,scope,release,bundle,grants,deadline);
            context.delegatedFacts=facts;context.originalSourceProof=evidence.sourceProof();return held(context,work);
        }
    }
    static Instant delegatedDeadline(Instant authorityUntil, Instant delegationUntil, List<PolicyModel.Grant> grants) {
        // Revalidation has fenced the original credential and exact workload source.
        // Only their real deadlines and original user sources bound this transaction.
        Instant until=min(authorityUntil,delegationUntil);
        for(var grant:grants)until=min(until,grant.endsAt());
        return until;
    }
    private <T>T held(Context context,Function<Context,T> work){var provider=context.delegatedFacts==null?riskFacts:new com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider(freshness,new JdbcOriginalCredentialTransactionFence(dataSource,clock,storedZone),clock).withOperationVerification((request,until)->requireDelegatedVerification(request,until,context.originalSourceProof));try(var risk=TrustedRiskFactsPip.bind(provider)){context.captureSourceHash();T result=work.apply(context);context.flushDecisions();return result;}}
    private Instant requireDelegatedVerification(PolicyModel.Request request,Instant until,String document){
        var mapper=tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build();
        var proof=mapper.readValue(document,com.tiny.platform.core.oauth.security.pbac.JdbcDelegationCurrentAuthority.Document.class);
        return verification.checkDelegated(request,until,proof.operationReceipts().get(request.action()));
    }
    private PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,String action,long assignment,long role,long relation,long permission,String condition,Instant start,Instant end,String authorizationDocument){var operation=registry.requireAction(action);return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":relation:"+relation+":permission:"+permission,"assignment:"+assignment+":role:"+role+":relation:"+relation,Long.toString(actor),scope,action,operation.resourceType(),GrantSourceConditions.decode(condition),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    final class Context {
        String action(String verb){return ((registry).requireExecutionPoints(switch(String.valueOf((platformScope)) + "|" + String.valueOf((verb))){case "false|retry" -> Set.of("demo.generation.retry.tenant"); case "true|retry" -> Set.of("demo.generation.retry.platform"); case "false|create.result" -> Set.of("demo.usage.native.tenant.create.result"); case "false|update.result" -> Set.of("demo.usage.native.tenant.update.result"); case "false|list" -> Set.of("demo.usage.native.tenant.list"); case "false|read" -> Set.of("demo.usage.native.tenant.read"); case "false|delete" -> Set.of("demo.usage.native.tenant.delete","demo.usage.native.tenant.delete.commit","demo.usage.native.tenant.delete.prepare"); case "false|generate" -> Set.of("demo.usage.native.tenant.generate","demo.usage.native.tenant.generate.commit","demo.usage.native.tenant.generate.prepare","demo.usage.native.tenant.generate.status"); case "false|update" -> Set.of("demo.usage.native.tenant.update","demo.usage.native.tenant.update.commit","demo.usage.native.tenant.update.prepare"); case "false|create" -> Set.of("demo.usage.native.tenant.create","demo.usage.native.tenant.create.commit","demo.usage.native.tenant.create.prepare"); case "false|clear" -> Set.of("demo.usage.native.tenant.clear","demo.usage.native.tenant.clear.commit","demo.usage.native.tenant.clear.prepare"); case "true|create.result" -> Set.of("demo.usage.native.platform.create.result"); case "true|update.result" -> Set.of("demo.usage.native.platform.update.result"); case "true|list" -> Set.of("demo.usage.native.platform.list"); case "true|read" -> Set.of("demo.usage.native.platform.read"); case "true|delete" -> Set.of("demo.usage.native.platform.delete","demo.usage.native.platform.delete.commit","demo.usage.native.platform.delete.prepare"); case "true|generate" -> Set.of("demo.usage.native.platform.generate","demo.usage.native.platform.generate.commit","demo.usage.native.platform.generate.prepare","demo.usage.native.platform.generate.status"); case "true|update" -> Set.of("demo.usage.native.platform.update","demo.usage.native.platform.update.commit","demo.usage.native.platform.update.prepare"); case "true|create" -> Set.of("demo.usage.native.platform.create","demo.usage.native.platform.create.commit","demo.usage.native.platform.create.prepare"); case "true|clear" -> Set.of("demo.usage.native.platform.clear","demo.usage.native.platform.clear.commit","demo.usage.native.platform.clear.prepare"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()); }
        final long actor;final Long tenant;final boolean platformScope;final PolicyModel.Scope scope;final PolicyRelease release;final PolicyBundle bundle;final List<PolicyModel.Grant> grants;final Instant deadline;
        com.tiny.platform.identityaccess.application.port.DelegatedExecutionFacts.Facts delegatedFacts;String originalSourceProof;private String receiptSourceHash;
        final List<PbacExecutionService.AuditRecord> decisions=new ArrayList<>();
        void flushDecisions() {
            if (decisions.isEmpty()) return;
            audit.accept(List.copyOf(decisions));
            decisions.clear();
        }
        Context(long actor,Long tenant,boolean platformScope,PolicyModel.Scope scope,PolicyRelease release,PolicyBundle bundle,List<PolicyModel.Grant> grants,Instant deadline){this.actor=actor;this.tenant=tenant;this.platformScope=platformScope;this.scope=scope;this.release=release;this.bundle=bundle;this.grants=List.copyOf(grants);this.deadline=deadline;guard(deadline);}
        String sourceHash(){if(receiptSourceHash==null)throw new IllegalStateException("Held original source receipt required");return receiptSourceHash;}
        private void captureSourceHash(){
            var mapper=tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build();
            var original=Objects.requireNonNull(VerifiedCredentialContext.current());
            var root=new TreeMap<String,Object>();root.put("subject",actor);root.put("scope",scope.toString());
            root.put("tokenVersion",original.tokenSecurityVersion());root.put("tokenNotBefore",original.tokenNotBefore());
            root.put("factors",original.originalFactors().stream().sorted(Comparator.comparingLong(com.tiny.platform.identityaccess.application.model.CredentialRealmProof::credentialId)).map(f->{var fields=new TreeMap<String,Object>();fields.put("credential",f.credentialId());fields.put("generation",f.credentialGeneration());fields.put("realm",f.realm());fields.put("authority",f.factorAuthority());fields.put("origin",f.verificationOrigin());return fields;}).toList());
            if(delegatedFacts!=null){var originalActions=VerifiedExportDelegationSources.read(mapper,originalSourceProof);var actions=new TreeMap<String,List<String>>();for(var action:originalActions)actions.put(action.action(),action.sources().stream().map(mapper::writeValueAsString).sorted().toList());root.put("sources",actions);}
            else {var actions=new TreeMap<String,List<String>>();for(String action:grants.stream().map(PolicyModel.Grant::action).distinct().sorted().toList()){
                var sources=sourceProofReader.read(actor,platformScope?"PLATFORM":"TENANT",tenant,action,clock.instant());
                if(sources.isEmpty())throw new AccessDeniedException("Held original source required for receipt");
                actions.put(action,sources.stream().map(mapper::writeValueAsString).sorted().toList());
            }root.put("sources",actions);}
            try{receiptSourceHash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(root)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
        }
        private String delegatedTotpState(){if(!"RECENT".equals(delegatedFacts.totpState()))return delegatedFacts.totpState();Instant now=clock.instant();boolean genuine=delegatedFacts.originalFactors().stream().anyMatch(proof->proof.factorAuthority().equals("FACTOR_TOTP")&&!proof.verifiedAt().isAfter(now)&&now.isBefore(proof.verifiedAt().plus(freshness.sensitiveTotp())));return genuine?"RECENT":"EXPIRED";}
        Map<PolicyModel.Attribute,PolicyModel.Value> trusted(){if(delegatedFacts!=null)return Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(delegatedTotpState()));var totp=RecentAuthenticationFacts.evaluate(SecurityContextHolder.getContext().getAuthentication(),MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,clock.instant(),freshness.sensitiveTotp());return Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(totp.state().name()));}
        void decide(String verb,String id,Map<PolicyModel.Attribute,PolicyModel.Value> current){var action=((registry).requireExecutionPoints(switch(String.valueOf((platformScope)) + "|" + String.valueOf((verb))){case "false|retry" -> Set.of("demo.generation.retry.tenant"); case "true|retry" -> Set.of("demo.generation.retry.platform"); case "false|create.result" -> Set.of("demo.usage.native.tenant.create.result"); case "false|update.result" -> Set.of("demo.usage.native.tenant.update.result"); case "false|list" -> Set.of("demo.usage.native.tenant.list"); case "false|read" -> Set.of("demo.usage.native.tenant.read"); case "false|delete" -> Set.of("demo.usage.native.tenant.delete","demo.usage.native.tenant.delete.commit","demo.usage.native.tenant.delete.prepare"); case "false|generate" -> Set.of("demo.usage.native.tenant.generate","demo.usage.native.tenant.generate.commit","demo.usage.native.tenant.generate.prepare","demo.usage.native.tenant.generate.status"); case "false|update" -> Set.of("demo.usage.native.tenant.update","demo.usage.native.tenant.update.commit","demo.usage.native.tenant.update.prepare"); case "false|create" -> Set.of("demo.usage.native.tenant.create","demo.usage.native.tenant.create.commit","demo.usage.native.tenant.create.prepare"); case "false|clear" -> Set.of("demo.usage.native.tenant.clear","demo.usage.native.tenant.clear.commit","demo.usage.native.tenant.clear.prepare"); case "true|create.result" -> Set.of("demo.usage.native.platform.create.result"); case "true|update.result" -> Set.of("demo.usage.native.platform.update.result"); case "true|list" -> Set.of("demo.usage.native.platform.list"); case "true|read" -> Set.of("demo.usage.native.platform.read"); case "true|delete" -> Set.of("demo.usage.native.platform.delete","demo.usage.native.platform.delete.commit","demo.usage.native.platform.delete.prepare"); case "true|generate" -> Set.of("demo.usage.native.platform.generate","demo.usage.native.platform.generate.commit","demo.usage.native.platform.generate.prepare","demo.usage.native.platform.generate.status"); case "true|update" -> Set.of("demo.usage.native.platform.update","demo.usage.native.platform.update.commit","demo.usage.native.platform.update.prepare"); case "true|create" -> Set.of("demo.usage.native.platform.create","demo.usage.native.platform.create.commit","demo.usage.native.platform.create.prepare"); case "true|clear" -> Set.of("demo.usage.native.platform.clear","demo.usage.native.platform.clear.commit","demo.usage.native.platform.clear.prepare"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());var operation=registry.requireAction(action);var facts=new HashMap<>(current);facts.putAll(trusted());Instant observed=clock.instant();var snapshot=new PbacExecutionService.Snapshot(id,new PolicyModel.Request(Long.toString(actor),scope,scope,action,operation.resourceType(),true,facts,observed),grants,bundle,release.epoch(),observed,deadline);
            new PbacExecutionService(registry,ignored->snapshot,clock,record->{if(decisions.size()>=512)throw new AccessDeniedException("Native demo decision budget exceeded");decisions.add(record);},Map.of()).execute(new PbacExecutionService.Invocation((verb.equals("retry")?"demo.generation.retry."+(platformScope?"platform":"tenant"):"demo.usage.native."+((platformScope)?"platform":"tenant")+"."+(verb)),id),()->Boolean.TRUE);}
        FieldAccess.Effective fields(String verb,List<Map<PolicyModel.Attribute,PolicyModel.Value>> phases){
            var operation=registry.requireExecutionPoint("demo.usage.native."+(platformScope?"platform":"tenant")+"."+verb);
            if(operation.fieldCapabilities()==null)throw new AccessDeniedException("Executable demo field configuration required");
            var requests=new ArrayList<PolicyModel.Request>();
            for(var phase:phases){var facts=new HashMap<>(phase);facts.putAll(trusted());
                var request=new PolicyModel.Request(Long.toString(actor),scope,scope,operation.action(),operation.resourceType(),true,facts,clock.instant());
                var risk=TrustedRiskFactsPip.enrich(request,deadline,TrustedRiskDependencies.applicable(request,grants,release.policies(),release.platformConstraints()));
                guard(risk.validUntil());requests.add(risk.request());
            }
            try{return FieldAccess.resolve(operation.fieldCapabilities(),requests,grants,release.policies(),release.platformConstraints());}
            catch(FieldAccess.Denied denied){throw new AccessDeniedException(denied.getMessage(),denied);}
        }
        /** One held risk snapshot, reused only inside this publication transaction for current rows. */
        Consumer<List<Map<PolicyModel.Attribute,PolicyModel.Value>>> generationFieldCheck(){
            if(delegatedFacts==null||originalSourceProof==null||!TransactionSynchronizationManager.isActualTransactionActive())
                throw new AccessDeniedException("Held original generation authority required for fields");
            var operation=registry.requireExecutionPoint("demo.usage.native."+(platformScope?"platform":"tenant")+".create");
            if(operation.fieldCapabilities()==null)throw new AccessDeniedException("Executable generation field configuration required");
            var request=new PolicyModel.Request(Long.toString(actor),scope,scope,operation.action(),operation.resourceType(),true,trusted(),clock.instant());
            var risk=TrustedRiskFactsPip.enrich(request,deadline,TrustedRiskDependencies.applicable(request,grants,release.policies(),release.platformConstraints()));
            var transitions=new HashMap<PolicyModel.Attribute,Instant>();
            if("RECENT".equals(delegatedTotpState()))delegatedFacts.originalFactors().stream()
                .filter(factor->"FACTOR_TOTP".equals(factor.factorAuthority())).map(factor->factor.verifiedAt().plus(freshness.sensitiveTotp()))
                .max(Comparator.naturalOrder()).ifPresent(until->transitions.put(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp"),until));
            Instant fieldUntil=PolicyFactDependencies.constrainDeadline(risk.request(),grants,release.policies(),release.platformConstraints(),transitions,risk.validUntil());
            guard(fieldUntil);
            var marker=new TransactionSynchronization(){};
            TransactionSynchronizationManager.registerSynchronization(marker);
            return phases->{
                if(!TransactionSynchronizationManager.isActualTransactionActive()||!TransactionSynchronizationManager.isSynchronizationActive()
                        ||!TransactionSynchronizationManager.getSynchronizations().contains(marker)
                        ||clock.instant().isBefore(risk.request().now())||!clock.instant().isBefore(fieldUntil))
                    throw new AccessDeniedException("Generation field snapshot is no longer current");
                if(phases.size()!=2)throw new IllegalArgumentException("Proposed and actual generation facts required");
                var requests=phases.stream().map(phase->{var facts=new HashMap<>(phase);facts.putAll(risk.request().facts());
                    return new PolicyModel.Request(request.subjectId(),scope,scope,request.action(),request.resourceType(),true,facts,risk.request().now());
                }).toList();
                // The generator supplies all definition keys, including explicit nulls. Each
                // field may come from a different source, but that source must allow both phases.
                try{FieldAccess.resolve(operation.fieldCapabilities(),requests,grants,release.policies(),release.platformConstraints())
                    .requireWritableFields(NativeDemoUsageDefinition.fields());}
                catch(FieldAccess.Denied denied){throw new AccessDeniedException(denied.getMessage(),denied);}
            };
        }
        SqlPolicyQueryCompiler.Plan generationCreatePlan(Map<PolicyModel.Attribute,String> columns, boolean actual) {
            if (delegatedFacts == null || originalSourceProof == null)
                throw new AccessDeniedException("Held original delegated generation required");
            var operation = registry.requireExecutionPoint("demo.usage.native." + (platformScope ? "platform" : "tenant") + ".create");
            var mappings = new HashMap<>(columns);
            mappings.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "revision"),
                actual ? "d.pbac_revision" : "d.generation_initial_revision");
            var request = new PolicyModel.Request(Long.toString(actor), scope, scope, operation.action(),
                operation.resourceType(), true, trusted(), clock.instant());
            var bindings = new SqlPolicyQueryCompiler.Bindings("d.tenant_id", mappings, operation.attributeSchema());
            return new SqlPolicyQueryCompiler().compile(request, grants, release.policies(), release.platformConstraints(), bindings, deadline);
        }
        SqlPolicyQueryCompiler.Plan rowPlan(String verb,Map<PolicyModel.Attribute,String> columns,Set<String> filterFields){
            var operation=registry.requireAction(action(verb));
            if(operation.fieldCapabilities()==null||!operation.fieldCapabilities().readable().containsAll(filterFields))throw new AccessDeniedException("Readable filter fields required");
            // A source may filter only fields it can read, preserving its own row predicate.
            var eligible=grants.stream().filter(g->filterFields.isEmpty()||g.fieldRules()!=null&&g.fieldRules().readable().containsAll(filterFields)).toList();
            return new SqlPolicyQueryCompiler().compile(new PolicyModel.Request(Long.toString(actor),scope,scope,operation.action(),operation.resourceType(),true,trusted(),clock.instant()),eligible,release.policies(),release.platformConstraints(),new SqlPolicyQueryCompiler.Bindings("d.tenant_id",columns,operation.attributeSchema()),deadline);
        }
        void guard(Instant until){if(!clock.instant().isBefore(until))throw new AccessDeniedException("Native demo authority expired");TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(until))throw new AccessDeniedException("Native demo authority expired before commit");}});}
    }
    private static Instant min(Instant left,Instant right){return left.isBefore(right)?left:right;}

    public com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry operationRegistry(){return registry;}
}
