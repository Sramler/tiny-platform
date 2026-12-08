package com.tiny.platform.core.oauth.security.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;

/** Current user source AND registered workload PDP, under the submitting business transaction. */
public final class JdbcDelegationCurrentAuthority implements DelegationAuthority.CurrentAuthority, DelegatedExecutionFacts {
    private final JdbcTemplate jdbc;
    private final AuthorizationSourceProofReader proofs;
    private final JdbcPlatformRoleGrantFence platformFence;
    private final JdbcTenantRoleGrantFence tenantFence;
    private final TokenSecurityStateService tokens;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final List<DelegationResourceResolver> resolverContributions;
    private final WorkloadCredentialAuthenticator workloads;
    private final JdbcWorkloadSourceStore workloadSources;
    private final ObjectMapper mapper;
    private final com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness;private final Clock clock;
    private final ZoneId zone;
    private final Consumer<List<PbacExecutionService.AuditRecord>> audit;
    private final com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort riskFacts;
    private final PolicyReleaseCodec codec=new PolicyReleaseCodec();
    private static final Duration DEFAULT_EXECUTION_BUDGET = Duration.ofSeconds(1);
    private static final PolicyModel.Attribute RECENT_TOTP = attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp");
    private static final PolicyModel.Attribute TOTP_RECENCY = attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency");
    public record ActionProof(String action,List<AuthorizationSourceProofReader.Proof> sources) {}
    public record Document(int schemaVersion,List<ActionProof> actions,String totpState,Instant totpUntil,String boundWorkload,List<CredentialRealmProof> originalFactors,Map<String,com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.Receipt> operationReceipts,JdbcWorkloadSourceStore.Proof workloadSource) {
        public Document { originalFactors=List.copyOf(originalFactors); actions=List.copyOf(actions);operationReceipts=operationReceipts==null?Map.of():Map.copyOf(operationReceipts);
            if(schemaVersion!=4 || workloadSource==null || !Objects.equals(boundWorkload,workloadSource.principalId()) || originalFactors.isEmpty()||operationReceipts.size()>512)throw denied("Original native credential evidence required");
            var allowed=actions.stream().map(ActionProof::action).collect(java.util.stream.Collectors.toSet());
            for(var entry:operationReceipts.entrySet())if(!allowed.contains(entry.getKey())||!entry.getKey().equals(entry.getValue().action())||!entry.getValue().original().originalFactors().equals(originalFactors))throw denied("Exact original delegated operation receipt required");
        }
    }
    private final com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification verification;

    public JdbcDelegationCurrentAuthority(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source, AuthorizationSourceProofReader proofs,
            TokenSecurityStateService tokens,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            List<DelegationResourceResolver> contributions,WorkloadCredentialAuthenticator workloads,
            ObjectMapper mapper,Clock clock,ZoneId zone,Consumer<List<PbacExecutionService.AuditRecord>> audit) {
        var originalFence=new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcOriginalCredentialTransactionFence(source,clock,zone);
        verification=new com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification(source,new org.springframework.jdbc.datasource.DataSourceTransactionManager(source),(CredentialRealmVerifier)null,(CredentialTotpVerifier)null,originalFence,clock,zone);
        riskFacts=new com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider(freshness,originalFence,clock).withOperationVerification(verification);
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);workloadSources=new JdbcWorkloadSourceStore(source,zone);this.proofs=Objects.requireNonNull(proofs);
        platformFence=new JdbcPlatformRoleGrantFence(source,zone,clock);tenantFence=new JdbcTenantRoleGrantFence(source,zone,clock);
        this.tokens=tokens;this.releases=releases;this.registry=registry;this.workloads=workloads;
        this.mapper=mapper;this.freshness=java.util.Objects.requireNonNull(freshness);this.clock=clock;this.zone=zone;this.audit=audit;
        resolverContributions=List.copyOf(contributions);

    }
    /** Permissions are configurable; retain implementation owners, never a login/startup action index. */
    private Map<String,DelegationResourceResolver> currentResolvers(){
        var collected=new HashMap<String,DelegationResourceResolver>();
        for(var resolver:resolverContributions)for(String action:resolver.actions()){
            registry.requireAction(action);
            var previous=collected.putIfAbsent(action,resolver);
            if(previous!=null&&previous!=resolver)throw denied("Conflicting current delegation resolver ownership");
        }
        return Map.copyOf(collected);
    }
    @Override public DelegationAuthority.Evidence capture(List<DelegationAuthority.Binding> input,String workload){
        return capture(input, workload, true);
    }

    private DelegationAuthority.Evidence capture(List<DelegationAuthority.Binding> input, String workload, boolean interactive) {
        if(workload==null || !workload.matches("[a-z][a-z0-9-]{0,127}"))throw denied("Explicit registered workload required");
        var bindings=DelegationAuthority.checkedBindings(input);requireSubmissionIdentity(bindings.getFirst());
        boolean useAdmittedLifetime = interactive && usesAdmittedCredentialLifetime(bindings, currentResolvers(), workload);
        var admitted = requireOriginalRequestCredential(bindings.getFirst(), useAdmittedLifetime);
        return fenced(bindings,()->{
            var first=bindings.getFirst();var now=clock.instant();
            var serviceSource=workloadSources.readCurrent(workload,now);
            var auth=SecurityContextHolder.getContext().getAuthentication();
            Instant until = admitted.authorityUntil();
            if (!useAdmittedLifetime) {
                Instant recentUntil = recentAuthenticationUntil(auth, now);
                if (recentUntil == null) throw denied("Recent original authentication required for delegation");
                if (recentUntil.isBefore(until)) until = recentUntil;
            }
            var totp=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,freshness.sensitiveTotp());

            var resolved=resolveOwnedBatch(bindings,DelegationAuthority.Stage.DISPATCH);
            var all=readSources(bindings,now,resolved);var selected=new LinkedHashMap<String,Set<String>>();
            evaluate(bindings,all,totp.state().name(),totp.validUntil(),workload,selected,resolved,Map.of(),serviceSource.proof(),until);
            if(serviceSource.proof().authorityBoundary().isBefore(until))until=serviceSource.proof().authorityBoundary();
            var actions=new ArrayList<ActionProof>();
            for(var entry:all.entrySet()){
                var chosen=entry.getValue().stream().filter(p->selected.getOrDefault(entry.getKey(),Set.of()).contains(key(p))).toList();
                if(chosen.isEmpty())throw denied("Original contributing source required");
                for(var p:chosen)if(p.endsAt().isBefore(until))until=p.endsAt();
                actions.add(new ActionProof(entry.getKey(),chosen));
            }
            for(var binding:bindings){var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.valueOf(binding.scopeType()),binding.scopeId()==null?"platform":binding.scopeId().toString());
                until=verification.check(new PolicyModel.Request(Long.toString(binding.subjectId()),scope,scope,binding.action(),binding.resourceType(),true,Map.of(),now),until);
            }
            var state=lockToken(first);requireAuthenticatedTokenState(state, useAdmittedLifetime);
            String document=mapper.writeValueAsString(new Document(4,List.copyOf(actions),totp.state().name(),totp.validUntil(),workload,VerifiedCredentialContext.current().originalFactors(),currentOperationReceipts(all.keySet()),serviceSource.proof()));
            requireBeforeCommit(until);
            return new DelegationAuthority.Evidence(document,state.tokenSecurityVersion(),state.tokenNotBefore().toInstant(ZoneOffset.UTC),admitted.authenticationUntil(),until);
        });
    }
    @Override public DelegationAuthority.Evidence captureSchedule(List<DelegationAuthority.Binding> input,Instant consentUntil,String workload) {
        var bindings=DelegationAuthority.checkedBindings(input);requireSubmissionIdentity(bindings.getFirst());
        requireScheduleOwner(bindings,consentUntil,workload);requireFreshSubmissionAuthentication();
        var original=capture(bindings,workload,false);var document=readDocument(original.sourceProof());
        if(consentUntil.isAfter(document.workloadSource().authorityBoundary()))throw denied("Schedule consent exceeds original workload source validity");
        var sources=new LinkedHashMap<String,List<AuthorizationSourceProofReader.Proof>>();
        for(var action:document.actions()){
            for(var source:action.sources())if(consentUntil.isAfter(source.endsAt()))throw denied("Schedule consent exceeds original source validity");
            sources.put(action.action(),action.sources());
        }
        fenced(bindings,()->{evaluate(bindings,sources,document.totpState(),document.totpUntil(),workload,new HashMap<>(),resolveOwnedBatch(bindings,DelegationAuthority.Stage.DISPATCH),document.operationReceipts(),document.workloadSource(),original.expiresAt());return Boolean.TRUE;});
        String proof=mapper.writeValueAsString(new Document(4,document.actions(),document.totpState(),document.totpUntil(),workload,document.originalFactors(),document.operationReceipts(),document.workloadSource()));
        return new DelegationAuthority.Evidence(proof,original.tokenSecurityVersion(),original.tokenNotBefore(),original.authenticatedUntil(),consentUntil,DelegationAuthority.Purpose.AUTO_SCHEDULE,consentUntil);
    }
    @Override public void validateScheduleSubmission(List<DelegationAuthority.Binding> input,DelegationAuthority.Evidence original,String workload) {
        var bindings=DelegationAuthority.checkedBindings(input);requireSubmissionIdentity(bindings.getFirst());
        if(original.purpose()!=DelegationAuthority.Purpose.AUTO_SCHEDULE)throw denied("Explicit automatic schedule consent required");
        var document=readDocument(original.sourceProof());
        if(document.schemaVersion()!=4 || !Objects.equals(document.boundWorkload(),workload))throw denied("Schedule workload binding changed");
        requireScheduleOwner(bindings,original.consentUntil(),workload);requireFreshSubmissionAuthentication();
        requireOriginalRequestCredential(bindings.getFirst(), false);
        validateCurrent(bindings,original,workload,DelegationAuthority.Stage.DISPATCH);
    }
    private void requireScheduleOwner(List<DelegationAuthority.Binding> bindings,Instant until,String workload) {
        var now=clock.instant();
        if(until==null || !now.isBefore(until) || until.isAfter(now.plus(Duration.ofDays(30))) || workload==null)
            throw denied("Explicit bounded schedule consent required");
        var owners=new HashSet<DelegationResourceResolver>();
        for(var binding:bindings){var owner=currentResolvers().get(binding.action());if(owner==null)throw denied("Schedule owner required");owners.add(owner);}
        if(owners.isEmpty() || owners.stream().anyMatch(owner -> !owner.supportsScheduleConsent(bindings,until,workload)))
            throw denied("Complete native automatic activation consent required");
    }
    private void requireFreshSubmissionAuthentication() {
        Instant until=recentAuthenticationUntil(SecurityContextHolder.getContext().getAuthentication(),clock.instant());
        if(until==null)throw denied("Fresh original interaction required to issue or retry schedule consent");
        requireBeforeCommit(until);
    }
    @Override public void validateSubmission(List<DelegationAuthority.Binding> input,DelegationAuthority.Evidence original,String workload){
        if(original.purpose()!=DelegationAuthority.Purpose.INTERACTIVE)throw denied("Interactive submission cannot replay automatic consent");
        var bindings = DelegationAuthority.checkedBindings(input);
        requireSubmissionIdentity(bindings.getFirst());
        requireOriginalRequestCredential(bindings.getFirst(), usesAdmittedCredentialLifetime(bindings, currentResolvers(), workload));
        validateCurrent(bindings,original,workload,DelegationAuthority.Stage.DISPATCH);
    }
    @Override public boolean coversFixedPlan(List<DelegationAuthority.Binding> bindings, DelegationAuthority.Evidence original, String workload) {
        // Keep the normal interactive credential, original-source, release and workload checks
        // and all their commit fences. A range proof only replaces the additional per-row visits.
        validateSubmission(bindings,original,workload);
        var owners = currentResolvers();
        var owner = owners.get(bindings.getFirst().action());
        if (owner == null || bindings.stream().anyMatch(binding -> owners.get(binding.action()) != owner)) return false;
        var proposed = owner.fixedPlanRange(bindings);
        if (proposed.isEmpty()) return false;
        var range = proposed.get();
        var target = bindings.stream().filter(binding -> binding.action().equals(range.action())).findFirst().orElseThrow();
        var operation = registry.requireAction(range.action());
        if (!operation.resourceType().equals(target.resourceType())) throw denied("Fixed plan target changed");
        operation.attributeSchema().validate(range.proposed());
        var scope = new PolicyModel.Scope(PolicyModel.ScopeKind.valueOf(target.scopeType()),
                target.scopeId() == null ? "platform" : target.scopeId().toString());
        var document = readDocument(original.sourceProof());
        var sources = document.actions().stream().filter(a -> a.action().equals(range.action())).findFirst().orElseThrow().sources();
        String actor = Long.toString(target.subjectId());
        var userGrants = sources.stream().map(p -> new PolicyModel.Grant(key(p),"original-source:" + p.assignmentId(),actor,
                scope,range.action(),target.resourceType(),codec.decodeCondition(p.conditionDocument().getBytes(StandardCharsets.UTF_8)),
                p.startsAt(),p.endsAt(),GrantSourceConditions.authorization(p.authorizationDocument()))).toList();
        var now = clock.instant();
        var service = new WorkloadBatch(workload,now,document.workloadSource());
        var serviceGrants = service.decoded(target.scopeType(),target.scopeId(),target.action(),target.resourceType(),scope);
        var release = releases.readActiveForExecution();
        return coversFixedRows(range,target.resourceType(),scope,release,actor,userGrants,now)
                && coversFixedRows(range,target.resourceType(),scope,release,"workload:" + workload,serviceGrants,now);
    }

    static boolean coversFixedRows(DelegationResourceResolver.SourceRange range, String resource, PolicyModel.Scope scope,
            PolicyRelease release, String subject, List<PolicyModel.Grant> grants, Instant now) {
        var current = grants.stream().filter(g -> subject.equals(g.subjectId()) && !now.isBefore(g.startsAt())
                && now.isBefore(g.endsAt())).toList();
        var limits = GrantRangeLimits.effectiveGrants(scope,range.action(),resource,current,release);
        return GrantConditionContainment.covered(range.proposed(),limits,
                Map.of(attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Text(subject)));
    }

    @Override public void validate(List<DelegationAuthority.Binding> bindings,DelegationAuthority.Evidence original,String workload,DelegationAuthority.Stage stage){
        if(workload==null || stage==null)throw denied("Authenticated workload and execution stage required");
        validateCurrent(bindings,original,workload,stage);
    }
    @Override public void validateDerived(List<DelegationAuthority.Binding> parent,List<DelegationAuthority.Binding> child,DelegationAuthority.Evidence original,String workload){
        parent=DelegationAuthority.checkedBindings(parent);child=DelegationAuthority.checkedBindings(child);
        validate(parent,original,workload,DelegationAuthority.Stage.DISPATCH);
        // Exact immutable claims already received current user+workload decisions above in this SAME held transaction.
        // No historical parent decision is accepted: validate(parent,...) always executes before this strict subset check.
        if(new HashSet<>(parent).containsAll(child))return;
        for(var binding:child){
            var resolver=currentResolvers().get(binding.action());
            boolean existingAction=parent.stream().anyMatch(p->p.subjectId()==binding.subjectId() && p.scopeType().equals(binding.scopeType()) && Objects.equals(p.scopeId(),binding.scopeId()) && p.action().equals(binding.action()) && p.resourceType().equals(binding.resourceType()));
            if(!existingAction || resolver==null || !(parent.contains(binding) || resolver.admitsDerived(parent,binding)))throw denied("Derived object exceeds original delegation");
        }
        validate(child,original,workload,DelegationAuthority.Stage.DISPATCH);
    }
    private void validateCurrent(List<DelegationAuthority.Binding> input,DelegationAuthority.Evidence original,String workload,DelegationAuthority.Stage stage){
        var bindings=DelegationAuthority.checkedBindings(input);
        var first=bindings.getFirst();
        Document document=readDocument(original.sourceProof());
        Instant authorityDeadline=original.purpose()==DelegationAuthority.Purpose.AUTO_SCHEDULE?original.consentUntil():original.authenticatedUntil();
        if(authorityDeadline==null)throw denied("Original authority deadline required");
        Instant effectiveDeadline=original.expiresAt().isBefore(authorityDeadline)?original.expiresAt():authorityDeadline;
        // The persisted authentication anchor is immutable; current database state cannot renew it.
        try(var credential=VerifiedCredentialContext.bind(new VerifiedCredentialContext.Snapshot(first.subjectId(),first.scopeId(),
                first.scopeType(),first.scopeId(),original.tokenSecurityVersion(),original.tokenNotBefore(),original.authenticatedUntil(),effectiveDeadline,document.originalFactors(),VerifiedCredentialContext.Kind.DELEGATION));
            var risk=com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPip.bind(riskFacts)){
        fenced(bindings,()->{
            var now=clock.instant();Instant authorityUntil=original.purpose()==DelegationAuthority.Purpose.AUTO_SCHEDULE?original.consentUntil():original.authenticatedUntil();
            if(authorityUntil==null || !now.isBefore(original.expiresAt()) || !now.isBefore(authorityUntil))throw denied("Delegation expired");
            var state=lockToken(bindings.getFirst());
            if(!state.tokenSecurityVersion().equals(original.tokenSecurityVersion()) || !state.tokenNotBefore().toInstant(ZoneOffset.UTC).equals(original.tokenNotBefore()))throw denied("Delegated identity revoked");
            requireBeforeCommit(original.expiresAt().isBefore(authorityUntil)?original.expiresAt():authorityUntil);
            if(document.schemaVersion()!=4 || document.actions()==null || document.actions().isEmpty()
                || !Objects.equals(document.boundWorkload(),workload))throw denied("Invalid original delegation purpose or workload proof");
            var resolved=resolveOwnedBatch(bindings,stage);
            var current=readSources(bindings,now,resolved);var kept=new LinkedHashMap<String,List<AuthorizationSourceProofReader.Proof>>();
            for(var entry:document.actions()){
                if(!current.containsKey(entry.action()))continue;
                var available=new HashSet<>(current.getOrDefault(entry.action(),List.of()));
                if(entry.sources().isEmpty() || !available.containsAll(entry.sources()))throw denied("Original delegation source revoked");
                if(kept.putIfAbsent(entry.action(),entry.sources())!=null)throw denied("Duplicate delegation source proof");
            }
            if(!kept.keySet().equals(current.keySet()))throw denied("Delegation action binding changed");
            evaluate(bindings,kept,document.totpState(),document.totpUntil(),workload,new HashMap<>(),resolved,document.operationReceipts(),document.workloadSource(),effectiveDeadline);
            return Boolean.TRUE;
        });
        }
    }
    @Override public DelegatedExecutionFacts.Facts validateAndRead(List<DelegationAuthority.Binding> bindings,
            DelegationAuthority.Evidence evidence,String workload,DelegationAuthority.Stage stage) {
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw denied("Execution facts require the caller transaction");
        validate(bindings,evidence,workload,stage);
        var first=DelegationAuthority.checkedBindings(bindings).getFirst();
        var original=readDocument(evidence.sourceProof());
        Instant authority=evidence.purpose()==DelegationAuthority.Purpose.AUTO_SCHEDULE?evidence.consentUntil():evidence.authenticatedUntil();
        if(authority==null)throw denied("Original authority deadline required");
        if(evidence.expiresAt().isBefore(authority))authority=evidence.expiresAt();
        String totp=currentTotpState(original.totpState(),original.totpUntil(),clock.instant());
        return new DelegatedExecutionFacts.Facts(first.subjectId(),first.scopeType(),first.scopeId(),totp,
                evidence.authenticatedUntil(),authority,original.originalFactors());
    }
    private Document readDocument(String value) {
        try { return mapper.readValue(value,Document.class); }
        catch(RuntimeException invalid) { throw denied("Original delegation workload source proof is invalid or legacy"); }
    }
    private static Map<String,com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.Receipt> currentOperationReceipts(Set<String> actions){
        var original=Objects.requireNonNull(VerifiedCredentialContext.current());var result=new HashMap<String,com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.Receipt>();
        for(var action:actions){var value=com.tiny.platform.accesscontrol.application.pbac.OperationVerification.evidence(original.scopeType()+":"+original.scopeId()+":"+action);
            if(value instanceof com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.Receipt receipt&&com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.sameAuthentication(receipt.original(),original)&&action.equals(receipt.action()))result.put(action,receipt);
        }return Map.copyOf(result);
    }
    private Map<String,List<AuthorizationSourceProofReader.Proof>> readSources(List<DelegationAuthority.Binding> bindings,Instant now){return readSources(bindings,now,resolveOwnedBatch(bindings,DelegationAuthority.Stage.DISPATCH));}
    private Map<String,List<AuthorizationSourceProofReader.Proof>> readSources(List<DelegationAuthority.Binding> bindings,Instant now,Map<DelegationAuthority.Binding,DelegationResourceResolver.Resolved> resolved){
        var first=bindings.getFirst();var result=new TreeMap<String,List<AuthorizationSourceProofReader.Proof>>();
        var required=requiredActions(bindings,resolved);var batch=proofs.readBatch(first.subjectId(),first.scopeType(),first.scopeId(),required,now);
        if(batch==null||!batch.keySet().equals(required))throw denied("Exact original source action batch required");
        for(String action:required){
            var sources=batch.get(action);if(sources==null||sources.stream().anyMatch(source->!action.equals(source.action())))throw denied("Original source action differs");
            if(sources.isEmpty())throw denied("Explicit current source predicate required");result.put(action,sources);
        }
        return result;
    }
    private void evaluate(List<DelegationAuthority.Binding> bindings,Map<String,List<AuthorizationSourceProofReader.Proof>> sourceProofs,String originalTotp,Instant totpUntil,String workload,Map<String,Set<String>> selected,Map<DelegationAuthority.Binding,DelegationResourceResolver.Resolved> resolved,Map<String,com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification.Receipt> receipts,JdbcWorkloadSourceStore.Proof workloadProof, Instant authorityUntil){
        var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());var observed=clock.instant();
        var owners=currentResolvers();
        var deadline=executionDeadline(bindings,owners,jdbc.getDataSource(),observed);
        var totp=currentTotpState(originalTotp,totpUntil,observed);
        var recentTotpUntil="RECENT".equals(totp)?totpUntil:null;
        if (!observed.isBefore(authorityUntil)) throw denied("Delegated authentication or source period expired");
        var records=new ArrayList<PbacExecutionService.AuditRecord>();
        var workloadBatch=new WorkloadBatch(workload,observed,workloadProof);
        // Pure decoded source values are reused only inside this one held proof/phase; every object still runs its own PEP.
        var decodedSources=new HashMap<String,List<PolicyModel.Grant>>();
        var rangeLimits=new HashMap<String,List<PolicyModel.Condition>>();
        var localRisk=new com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider(freshness,new JdbcOriginalCredentialTransactionFence(jdbc.getDataSource(),clock,zone),clock).withOperationVerification((request,until)->{
            if(workload!=null&&request.subjectId().equals("workload:"+workload))return until;
            var original=VerifiedCredentialContext.current();return original!=null&&original.kind()==VerifiedCredentialContext.Kind.DELEGATION?verification.checkDelegated(request,until,receipts.get(request.action())):verification.check(request,until);
        });
        try(var heldRisk=com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPip.bind(localRisk)){
            for(var binding:bindings){
                requireExecutionBudget(deadline);
                if(!owners.containsKey(binding.action()))throw denied("Registered delegation resource resolver required");
                var resource=resolved.get(binding).resource();
                if(!binding.resourceId().equals(resource.resourceId()) || !binding.resourceRevision().equals(resource.revision()) || !binding.inputHash().equals(resource.inputHash()))throw denied("Delegated object binding changed");
                var operation=registry.requireExecutionPoint(resource.executionPoint());
                if(!operation.action().equals(binding.action()) || !operation.resourceType().equals(binding.resourceType()))throw denied("Delegated execution point mismatch");
                var scope=new PolicyModel.Scope("PLATFORM".equals(binding.scopeType())?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,binding.scopeId()==null?"platform":binding.scopeId().toString());
                var facts=trustedFacts(resource.facts(),operation.attributeSchema(),Long.toString(binding.subjectId()),totp);
                var grants=decodedSources.computeIfAbsent(binding.action(),ignored->sourceProofs.get(binding.action()).stream().map(p->{var condition=codec.decodeCondition(p.conditionDocument().getBytes(StandardCharsets.UTF_8));operation.attributeSchema().validate(condition);return new PolicyModel.Grant(key(p),"original-source:"+p.assignmentId(),Long.toString(binding.subjectId()),scope,binding.action(),binding.resourceType(),condition,p.startsAt(),p.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(p.authorizationDocument()));}).toList());
                var request=new PolicyModel.Request(Long.toString(binding.subjectId()),scope,scope,binding.action(),binding.resourceType(),true,facts,observed);
                var decisionUntil=guardTotpDeadline(request,grants,bundle,recentTotpUntil,authorityUntil);
                var snapshot=new PbacExecutionService.Snapshot(binding.resourceId(),request,grants,bundle,release.epoch(),observed,decisionUntil);
                var pep=new PbacExecutionService(registry,ignored->snapshot,clock,record->{records.add(record);if(record.decision().outcome()==PolicyModel.Outcome.ALLOW)selected.computeIfAbsent(binding.action(),ignored->new HashSet<>()).addAll(record.decision().grantIds());},Map.of());
                pep.execute(new PbacExecutionService.Invocation(resource.executionPoint(),binding.resourceId()),()->Boolean.TRUE);
                requireExecutionBudget(deadline);
                workloadDecision(binding,resource,scope,facts,workload,bundle,release.epoch(),observed,records,workloadBatch);
                requireExecutionBudget(deadline);
                for(var range:resolved.get(binding).sourceRanges()) {
                    var targetOperation=registry.requireAction(range.action());targetOperation.attributeSchema().validate(range.proposed());
                    if(binding.action().equals(((registry).requireExecutionPoints(Set.of("role.grant-condition.write")).action())))
                        new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantAuthorityLimitsGuard(jdbc,registry).require(snapshot.request(),grants,release,range.action(),range.proposed(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcGrantAuthorityLimitsStore.requiresLimits(range.action(),registry),authorityUntil);
                    var sources=sourceProofs.get(range.action());if(sources==null || sources.isEmpty())throw denied("Original grant range source required");
                    var limits=rangeLimits.computeIfAbsent(range.action(),ignored->{
                        var targetGrants=sources.stream().map(p->new PolicyModel.Grant(key(p),"original-source:"+p.assignmentId(),Long.toString(binding.subjectId()),scope,range.action(),targetOperation.resourceType(),codec.decodeCondition(p.conditionDocument().getBytes(StandardCharsets.UTF_8)),p.startsAt(),p.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(p.authorizationDocument()))).toList();targetGrants.forEach(g->targetOperation.attributeSchema().validate(g.condition()));
                        return GrantRangeLimits.effectiveGrants(scope,range.action(),targetOperation.resourceType(),targetGrants,release);
                    });
                    if(!GrantConditionContainment.covered(range.proposed(),limits,Map.of(attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Text(Long.toString(binding.subjectId())))))
                        throw denied("Delegated grant exceeds original current source and policy range");
                    selected.computeIfAbsent(range.action(),ignored->new HashSet<>()).addAll(sources.stream().map(this::key).toList());
                    workloadRange(binding,range,scope,release,observed,workload,workloadBatch);
                }
            }
            requireExecutionBudget(deadline);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    requireExecutionBudget(deadline);
                }
            });
        }finally{if(!records.isEmpty())audit.accept(List.copyOf(records));}
    }
    static String currentTotpState(String original, Instant until, Instant now) {
        if (!"RECENT".equals(original)) return original;
        if (until == null) throw denied("Original TOTP validity deadline required");
        return now.isBefore(until) ? "RECENT" : "EXPIRED";
    }

    Instant guardTotpDeadline(PolicyModel.Request request, List<PolicyModel.Grant> grants,
                              PolicyBundle bundle, Instant recentUntil, Instant authorityUntil) {
        if (recentUntil == null || !recentUntil.isBefore(authorityUntil)) return authorityUntil;
        var until = PolicyFactDependencies.constrainDeadline(request, grants, bundle,
                Map.of(RECENT_TOTP, recentUntil, TOTP_RECENCY, recentUntil), authorityUntil);
        if (until.isBefore(authorityUntil)) requireBeforeCommit(until);
        return until;
    }

    static Instant executionDeadline(List<DelegationAuthority.Binding> bindings,
            Map<String,DelegationResourceResolver> owners, DataSource source, Instant observed) {
        var fallback = observed.plus(DEFAULT_EXECUTION_BUDGET);
        if (!TransactionSynchronizationManager.isActualTransactionActive() || bindings.isEmpty()
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)
                || !holder.hasTimeout()) return fallback;
        for (var binding : bindings) {
            var owner = owners.get(binding.action());
            if (owner == null || !owner.usesOwningTransactionTimeout()) return fallback;
        }
        // Spring measures the holder with the system clock. Transfer only its remaining time to the policy clock.
        return observed.plusMillis(holder.getTimeToLiveInMillis());
    }

    private void requireExecutionBudget(Instant deadline) {
        if (!clock.instant().isBefore(deadline)) {
            throw new org.springframework.transaction.TransactionTimedOutException("Delegated execution exceeded its transaction budget");
        }
    }
    private void workloadDecision(DelegationAuthority.Binding b,DelegationResourceResolver.Resource resource,PolicyModel.Scope scope,Map<PolicyModel.Attribute,PolicyModel.Value> userFacts,String workload,PolicyBundle bundle,long epoch,Instant observed,List<PbacExecutionService.AuditRecord> records,WorkloadBatch batch){
        Instant principalUntil=batch.principalUntil();
        var service="workload:"+workload;var grants=batch.decoded(b.scopeType(),b.scopeId(),b.action(),b.resourceType(),scope);
        var facts=trustedFacts(userFacts,registry.requireAction(b.action()).attributeSchema(),service,"UNKNOWN");
        Instant sourceUntil = principalUntil;
        for (var grant : grants) if (grant.endsAt().isBefore(sourceUntil)) sourceUntil = grant.endsAt();
        requireBeforeCommit(sourceUntil);
        var snapshot=new PbacExecutionService.Snapshot(b.resourceId(),new PolicyModel.Request(service,scope,scope,b.action(),b.resourceType(),true,facts,observed),grants,bundle,epoch,observed,sourceUntil);
        new PbacExecutionService(registry,ignored->snapshot,clock,records::add,Map.of()).execute(new PbacExecutionService.Invocation(resource.executionPoint(),b.resourceId()),()->Boolean.TRUE);
    }
    /** Invocation-local PIP reads only; every claim still gets its own user and service PDP decision. */
    private final class WorkloadBatch {
        private record Key(String scopeType,Long scopeId,String action,String resourceType) {}
        private final String workload;private final Instant observed;
        private final Map<Key,List<PolicyModel.Grant>> decoded=new HashMap<>();private final Map<Key,List<PolicyModel.Condition>> rangeLimits=new HashMap<>();private Instant until;
        private final JdbcWorkloadSourceStore.Source source;
        WorkloadBatch(String workload,Instant observed,JdbcWorkloadSourceStore.Proof proof){this.workload=workload;this.observed=observed;if(proof==null||workload==null||!workload.equals(proof.principalId()))throw denied("Original workload source binding required");this.source=workloadSources.verify(proof,observed);}
        Instant principalUntil(){
            if(until!=null)return until;
            workloads.authenticate(workload,source.proof().credentialDigest());
            until=source.proof().authorityBoundary();if(!observed.isBefore(until))throw denied("Workload source expired");requireBeforeCommit(until);return until;
        }
        List<PolicyModel.Grant> decoded(String scopeType,Long scopeId,String action,String resourceType,PolicyModel.Scope scope){
            principalUntil();
            if(!registry.requireAction(action).resourceType().equals(resourceType))throw denied("Workload target resource differs");
            var key=new Key(scopeType,scopeId,action,resourceType);
            return decoded.computeIfAbsent(key,ignored->source.authorizedGrants(scope,action,registry));
        }
        List<PolicyModel.Condition> limits(String scopeType,Long scopeId,String action,String resourceType,PolicyModel.Scope scope,PolicyRelease release){
            var key=new Key(scopeType,scopeId,action,resourceType);return rangeLimits.computeIfAbsent(key,ignored->GrantRangeLimits.effectiveGrants(scope,action,resourceType,decoded(scopeType,scopeId,action,resourceType,scope),release));
        }

    }
    static boolean usesAdmittedCredentialLifetime(
            List<DelegationAuthority.Binding> bindings, Map<String, DelegationResourceResolver> owners, String workload) {
        if (workload == null || bindings.isEmpty()) return false;
        var owner = owners.get(bindings.getFirst().action());
        return owner != null && owner.usesAdmittedCredentialLifetime(workload)
                && bindings.stream().allMatch(binding -> owners.get(binding.action()) == owner);
    }

    private Instant recentAuthenticationUntil(org.springframework.security.core.Authentication authentication, Instant now) {
        var password = RecentAuthenticationFacts.evaluate(authentication, MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD, now, freshness.authentication());
        if (password.state() == RecentAuthenticationFacts.State.RECENT) return password.validUntil();
        var oauth = RecentAuthenticationFacts.evaluate(authentication, MultiFactorAuthenticationToken.AuthenticationFactorType.OAUTH2, now, freshness.authentication());
        return oauth.state() == RecentAuthenticationFacts.State.RECENT ? oauth.validUntil() : null;
    }

    static Instant authenticatedAt(RecentAuthenticationFacts.Evidence password, RecentAuthenticationFacts.Evidence oauth,
            boolean useAdmittedLifetime) {
        if (password.state() == RecentAuthenticationFacts.State.RECENT) return password.verifiedAt();
        if (oauth.state() == RecentAuthenticationFacts.State.RECENT) return oauth.verifiedAt();
        if (!useAdmittedLifetime) return null;
        var passwordAt = password.state() == RecentAuthenticationFacts.State.EXPIRED ? password.verifiedAt() : null;
        var oauthAt = oauth.state() == RecentAuthenticationFacts.State.EXPIRED ? oauth.verifiedAt() : null;
        return passwordAt == null || oauthAt != null && oauthAt.isAfter(passwordAt) ? oauthAt : passwordAt;
    }

    private void requireAuthenticatedTokenState(com.tiny.platform.identityaccess.domain.security.TokenSecurityState state, boolean useAdmittedLifetime) {
        var authentication=SecurityContextHolder.getContext().getAuthentication();var now=clock.instant();
        Instant notBefore=state.tokenNotBefore().toInstant(ZoneOffset.UTC);
        var password=RecentAuthenticationFacts.evaluate(authentication,MultiFactorAuthenticationToken.AuthenticationFactorType.PASSWORD,now,freshness.authentication());
        var oauth=RecentAuthenticationFacts.evaluate(authentication,MultiFactorAuthenticationToken.AuthenticationFactorType.OAUTH2,now,freshness.authentication());
        Instant verified = authenticatedAt(password, oauth, useAdmittedLifetime);
        if (verified == null) throw denied(useAdmittedLifetime
                ? "Trusted original authentication required for delegation" : "Recent original authentication required for delegation");
        if (verified.isBefore(notBefore)) throw denied("Authenticated factor predates current strong token state");
        var totp=RecentAuthenticationFacts.evaluate(authentication,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,freshness.sensitiveTotp());
        if(totp.state()==RecentAuthenticationFacts.State.RECENT && totp.verifiedAt().isBefore(notBefore))throw denied("Step-up factor predates current strong token state");
        if(authentication instanceof org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken jwt
            && !Objects.equals(state.tokenSecurityVersion(),jwt.getToken().getClaimAsString("tokenSecurityVersion")))
            throw denied("Authenticated bearer strong token version changed");
        var attributes=org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if(attributes instanceof org.springframework.web.context.request.ServletRequestAttributes servlet){
            var session=servlet.getRequest().getSession(false);
            if(session!=null){var version=SessionTokenSecurityState.readVersion(session,state);
                if(version!=null && !version.equals(state.tokenSecurityVersion()) || version==null && Instant.ofEpochMilli(session.getCreationTime()).isBefore(notBefore))
                    throw denied("Authenticated session strong token version changed");
            }
        }
    }
    /** Request evidence already came from verified admission; never lock strong state before the graph/source fence. */
    private VerifiedCredentialContext.Snapshot requireOriginalRequestCredential(DelegationAuthority.Binding binding, boolean useAdmittedLifetime) {
        var admitted=VerifiedCredentialContext.current();
        if(admitted==null || admitted.kind()!=VerifiedCredentialContext.Kind.REQUEST
                || admitted.subjectId()!=binding.subjectId() || !admitted.scopeType().equals(binding.scopeType())
                || !Objects.equals(admitted.tenantId(),binding.scopeId()) || !Objects.equals(admitted.scopeId(),binding.scopeId())
                || !clock.instant().isBefore(admitted.authorityUntil()))
            throw new VerifiedCredentialContext.Rejected("Original verified request credential required for submission");
        // Compare the original authentication anchor now; the source fence will compare locked current rows later.
        // global/scope counters are not used by authentication verification; this object represents admitted evidence.
        var evidence=new com.tiny.platform.identityaccess.domain.security.TokenSecurityState(binding.subjectId(),binding.scopeId(),
                binding.scopeType(),binding.scopeId(),admitted.tokenSecurityVersion(),
                LocalDateTime.ofInstant(admitted.tokenNotBefore(),ZoneOffset.UTC),0,0);
        requireAuthenticatedTokenState(evidence, useAdmittedLifetime);
        return admitted;
    }

    private com.tiny.platform.identityaccess.domain.security.TokenSecurityState lockToken(DelegationAuthority.Binding binding){
        var state=tokens.resolveEffectiveState(binding.subjectId(),binding.scopeId(),binding.scopeType(),binding.scopeId());
        var rows=jdbc.queryForList("SELECT token_version FROM user_token_security_state WHERE user_id=? AND ((scope_type='GLOBAL' AND normalized_tenant_id=0 AND normalized_scope_id=0) OR (scope_type=? AND normalized_tenant_id=? AND normalized_scope_id=?)) ORDER BY scope_type FOR SHARE",binding.subjectId(),binding.scopeType(),binding.scopeId()==null?0:binding.scopeId(),binding.scopeId()==null?0:binding.scopeId());
        if(rows.size()!=2)throw denied("Strong identity state required");
        return tokens.resolveEffectiveState(binding.subjectId(),binding.scopeId(),binding.scopeType(),binding.scopeId());
    }
    private void requireBeforeCommit(Instant until) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(until))throw denied("Delegated authentication or source period expired before commit");}
        });
    }
    private Map<DelegationAuthority.Binding,DelegationResourceResolver.Resolved> resolveOwnedBatch(List<DelegationAuthority.Binding> bindings,DelegationAuthority.Stage stage) {
        var groups=new LinkedHashMap<DelegationResourceResolver,List<DelegationAuthority.Binding>>();
        var owners=currentResolvers();
        for(var binding:bindings){var owner=owners.get(binding.action());if(owner==null)throw denied("Registered delegation resource resolver required");groups.computeIfAbsent(owner,ignored->new ArrayList<>()).add(binding);}
        var result=new LinkedHashMap<DelegationAuthority.Binding,DelegationResourceResolver.Resolved>();
        for(var group:groups.entrySet()){
            var expected=List.copyOf(group.getValue());var current=group.getKey().resolveBatch(expected,stage);
            if(current==null||!current.keySet().equals(new HashSet<>(expected))||current.values().stream().anyMatch(Objects::isNull))throw denied("Exact complete owned delegation batch required");
            for(var binding:expected){var value=current.get(binding);if(result.putIfAbsent(binding,value)!=null)throw denied("Duplicate delegated batch binding");}
        }
        if(result.size()!=bindings.size())throw denied("Delegated owner batch differs");return Map.copyOf(result);
    }
    private Set<String> requiredActions(List<DelegationAuthority.Binding> bindings) {return requiredActions(bindings,resolveOwnedBatch(bindings,DelegationAuthority.Stage.DISPATCH));}
    private Set<String> requiredActions(List<DelegationAuthority.Binding> bindings,Map<DelegationAuthority.Binding,DelegationResourceResolver.Resolved> resolved) {
        var actions=new TreeSet<String>();
        var owners=currentResolvers();
        for(var binding:bindings){
            actions.add(binding.action());var resolver=owners.get(binding.action());
            if(resolver==null)throw denied("Registered delegation resource resolver required");
            for(var range:resolved.get(binding).sourceRanges()){
                registry.requireAction(range.action()).attributeSchema().validate(range.proposed());actions.add(range.action());
            }
        }
        if(actions.size()>512)throw denied("Delegation source range action budget exceeded");
        return actions;
    }
    private void workloadRange(DelegationAuthority.Binding binding,DelegationResourceResolver.SourceRange range,PolicyModel.Scope scope,
            PolicyRelease release,Instant now,String workload,WorkloadBatch batch) {
        var operation=registry.requireAction(range.action());
        var limits=batch.limits(binding.scopeType(),binding.scopeId(),range.action(),operation.resourceType(),scope,release);
        if(!GrantConditionContainment.covered(range.proposed(),limits,Map.of(attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Text("workload:"+workload))))
            throw denied("Delegated grant exceeds registered workload current range");
    }
    private <T>T fenced(List<DelegationAuthority.Binding> bindings,Supplier<T> body){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Delegation requires the business transaction");
        var first=bindings.getFirst();var actions=requiredActions(bindings);
        try{return first.scopeId()==null?platformFence.executeActions(first.subjectId(),actions,ignored->body.get()):tenantFence.executeActions(first.subjectId(),first.scopeId(),actions,ignored->body.get());}
        catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected rejected){throw denied("Current delegation sources required");}
    }
    private void requireSubmissionIdentity(DelegationAuthority.Binding b){
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        if(auth==null || !auth.isAuthenticated() || !Objects.equals(actor,b.subjectId()) || !b.scopeType().equals(TenantContext.getActiveScopeType()) || !Objects.equals(b.scopeId(),TenantContext.getActiveScopeId()) || !Objects.equals(b.scopeId(),TenantContext.getActiveTenantId()) || !Objects.equals(b.scopeId(),ActiveTenantResponseSupport.resolveActiveTenantId(auth)))throw denied("Exact authenticated delegation submitter required");
    }
    private String key(AuthorizationSourceProofReader.Proof proof){try{return "source:"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(proof)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private Instant instant(Object value){return value instanceof LocalDateTime time?time.atZone(zone).toInstant():((java.sql.Timestamp)value).toLocalDateTime().atZone(zone).toInstant();}
    private static PolicyModel.Attribute attribute(PolicyModel.Namespace namespace,String name){return new PolicyModel.Attribute(namespace,name);}
    private static Map<PolicyModel.Attribute,PolicyModel.Value> trustedFacts(Map<PolicyModel.Attribute,PolicyModel.Value> supplied,AttributeSchema schema,String subject,String totp){
        var facts=new HashMap<>(supplied);var id=attribute(PolicyModel.Namespace.SUBJECT,"id");
        facts.remove(id);if(schema.attributes().containsKey(id))facts.put(id,new PolicyModel.Text(subject));
        for(String name:List.of("recentTotp","totpRecency")){
            var key=attribute(PolicyModel.Namespace.ENVIRONMENT,name);facts.remove(key);
            if(schema.attributes().containsKey(key))facts.put(key,new PolicyModel.Text(totp));
        }
        schema.validateFacts(facts);return facts;
    }
    private static AccessDeniedException denied(String reason){return new AccessDeniedException(reason);}
}
