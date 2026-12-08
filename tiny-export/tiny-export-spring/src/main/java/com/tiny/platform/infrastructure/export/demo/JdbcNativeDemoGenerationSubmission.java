package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.infrastructure.export.core.NativeDemoUsageCommands;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.accesscontrol.domain.pbac.GrantConditionContainment;
import com.tiny.platform.accesscontrol.domain.pbac.GrantRangeLimits;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.util.*;
import java.time.Instant;
import com.tiny.platform.infrastructure.export.core.NativeDemoUsageConfirmation;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import org.springframework.security.access.AccessDeniedException;
import java.util.function.Consumer;
import tools.jackson.databind.ObjectMapper;

/** Server preparation fixes IDs and input; consumption captures only the actual original request. */
final class JdbcNativeDemoGenerationSubmission implements JdbcNativeDemoConfirmation.Generation {
    private final JdbcNativeDemoGenerationStore store;private final JdbcNativeDemoUsageRows rows;
    private final NativeDemoGenerationResolver resolver;private final DelegationAuthority delegations;
    private final ObjectMapper mapper;private final Consumer<JdbcNativeDemoUsageRows.Mutation> audit;
    JdbcNativeDemoGenerationSubmission(JdbcNativeDemoGenerationStore store,JdbcNativeDemoUsageRows rows,NativeDemoGenerationResolver resolver,DelegationAuthority delegations,ObjectMapper mapper,Consumer<JdbcNativeDemoUsageRows.Mutation> audit){this.store=Objects.requireNonNull(store);this.rows=Objects.requireNonNull(rows);this.resolver=Objects.requireNonNull(resolver);this.delegations=Objects.requireNonNull(delegations);this.mapper=Objects.requireNonNull(mapper);this.audit=Objects.requireNonNull(audit);}
    @Override public Optional<Boolean> generationModeHint(long actor, UUID command) {
        return store.generationModeHint(actor,command);
    }
    private static String definitionHash(NativeDemoUsageAuthority.Context context, NativeDemoGenerationPlan plan) {
        if (plan.clearExisting() && (!context.platformScope || !plan.usesServerProductCode())) {
            throw new NativeDemoUsageCommands.InvalidGenerationInput("Historical sample replacement requires platform generation");
        }
        return context.platformScope && plan.usesServerProductCode()
                ? NativeDemoGenerationPlan.GENERATE_ONLY_DEFINITION_HASH : NativeDemoGenerationPlan.definitionHash();
    }
    public NativeDemoUsageConfirmation.GenerationReservation reserveHeld(NativeDemoUsageAuthority.Context context,NativeDemoUsageCommands.Generate command,Instant expiresAt){
        validateReservationExpiry(store.now(),expiresAt,context.deadline,Objects.requireNonNull(VerifiedCredentialContext.current()).authenticationUntil());
        store.requireNoPreview(context, command.commandId());
        var previous=store.byCommand(command.commandId());JdbcNativeDemoGenerationStore.State state;
        if(previous.isPresent()){
            state=previous.get();same(context,state);
            var reserved=store.reservation(state).orElseThrow(()->new AccessDeniedException("Historical generation cannot acquire a new reservation"));
            if(!"PREPARING".equals(state.status())||!reserved.expiresAt().equals(expiresAt)||!new NativeDemoGenerationPlan(command,state.plan().rowId(0),mapper).inputHash().equals(state.inputHash()))throw new AccessDeniedException("Original reservation input or fixed expiry changed");
        }else{
            store.reserveCapacity(context.actor);
            long first=rows.allocate(context,command.expectedRows());var plan=new NativeDemoGenerationPlan(command,first,mapper);UUID id=UUID.randomUUID();
            store.preparing(id,context,command,plan,definitionHash(context,plan),expiresAt);state=store.lock(id);
        }
        authorizePlan(context,state);context.guard(expiresAt);
        if(previous.isEmpty())audit.accept(new JdbcNativeDemoUsageRows.Mutation(context.actor,context.platformScope?"PLATFORM":"TENANT",context.tenant,"GENERATE_RESERVED",state.command(),List.of(),"ABSENT",state.inputHash(),state.inputHash(),context.sourceHash(),state.id(),0,context.release.epoch()));
        return reservationResponse(state);
    }
    public NativeDemoUsageConfirmation.GenerationReservation reservationHeld(NativeDemoUsageAuthority.Context context, UUID commandId,
            java.util.function.Function<NativeDemoUsageConfirmation.GenerationPlan,Optional<NativeDemoUsageConfirmation.Prepared>> originalPreparation) {
        var state = store.byCommand(commandId).orElseThrow(() -> new AccessDeniedException("Original generation outcome unknown"));
        same(context,state);
        if (store.reservation(state).isPresent()) {
            authorizePlan(context,state);
            var reserved = reservationResponse(state);
            return new NativeDemoUsageConfirmation.GenerationReservation(reserved.plan(), reserved.status(), reserved.expiresAt(),
                reserved.sourceHash(), reserved.releaseEpoch(), originalPreparation.apply(reserved.plan()).orElse(null));
        }
        var plan = summary(state);
        var prepared = originalPreparation.apply(plan).orElseThrow(() -> new AccessDeniedException("Original preparation unavailable"));
        // Direct preparation discloses exactly these two parent bindings. Read them again with live authority,
        // including after the worker finishes, without issuing or refreshing any preparation or delegation.
        authorizePlan(context,state);
        String status = !"PREPARING".equals(state.status()) ? "SUBMITTED"
            : store.now().isBefore(prepared.expiresAt()) ? "RESERVED" : "EXPIRED";
        return new NativeDemoUsageConfirmation.GenerationReservation(plan,status,prepared.expiresAt(),
            prepared.sourceHash(),prepared.releaseEpoch(),prepared);
    }
    public NativeDemoUsageConfirmation.GenerationReservation cancelReservationHeld(NativeDemoUsageAuthority.Context context,UUID jobId,UUID commandId){
        var state=store.lock(jobId);same(context,state);if(!state.command().equals(commandId))throw new AccessDeniedException("Original reservation command required");store.reservation(state).orElseThrow(()->new AccessDeniedException("Not a cancellable reservation"));
        authorizePlan(context,state);
        if(!"CANCELLED".equals(state.status())){
            store.cancelReservation(state);
            audit.accept(new JdbcNativeDemoUsageRows.Mutation(context.actor,context.platformScope?"PLATFORM":"TENANT",context.tenant,"GENERATE_RESERVATION_CANCELLED",commandId,List.of(),state.inputHash(),state.inputHash(),state.inputHash(),context.sourceHash(),state.id(),0,context.release.epoch()));
        }
        return reservationResponse(store.lock(jobId));
    }
    public Instant reservationDeadlineHeld(NativeDemoUsageAuthority.Context context,Map<String,Object> input){var state=store.lock(UUID.fromString((String)input.get("jobId")));same(context,state);return store.reservation(state).map(JdbcNativeDemoGenerationStore.Reservation::expiresAt).orElse(null);}
    static void validateReservationExpiry(Instant now,Instant requested,Instant sourceDeadline,Instant authenticationUntil){
        if(requested==null||requested.getNano()%1000!=0||!now.isBefore(requested)||requested.isAfter(sourceDeadline)||requested.isAfter(authenticationUntil))throw new AccessDeniedException("Reservation expiry must be explicit and within current original authority");
    }
    private NativeDemoUsageConfirmation.GenerationReservation reservationResponse(JdbcNativeDemoGenerationStore.State state){
        var provenance=store.reservation(state).orElseThrow(()->new AccessDeniedException("Reservation provenance required"));
        String status="CANCELLED".equals(state.status())?"CANCELLED":!"PREPARING".equals(state.status())?"SUBMITTED":!store.now().isBefore(provenance.expiresAt())?"EXPIRED":"RESERVED";
        return new NativeDemoUsageConfirmation.GenerationReservation(summary(state),status,provenance.expiresAt(),provenance.sourceHash(),Long.toString(provenance.releaseEpoch()),null);
    }
    private NativeDemoUsageConfirmation.GenerationPlan summary(JdbcNativeDemoGenerationStore.State state){return new NativeDemoUsageConfirmation.GenerationPlan(state.id(),state.command(),state.plan().definition(0).values().get("productCode").toString(),state.plan().expectedRows(),Long.toString(state.plan().rowId(0)),Long.toString(state.plan().lastId()),state.inputHash(),state.definitionHash());}
    private void authorizePlan(NativeDemoUsageAuthority.Context context,JdbcNativeDemoGenerationStore.State state){
        context.decide("generate","generation/"+state.id(),resolver.plannedFacts(state,true,state.plan().rowId(0)));
        if (state.generateOnly()) return;
        if (state.plan().expectedRows() > 256) {
            var action = context.action("create");
            var range = resolver.rowRange(state,action);
            var now = store.now();
            var current = context.grants.stream().filter(g -> !now.isBefore(g.startsAt()) && now.isBefore(g.endsAt())).toList();
            var limits = GrantRangeLimits.effectiveGrants(context.scope,action,"native-demo-usage-row",current,context.release);
            if (GrantConditionContainment.covered(range.proposed(),limits,
                    Map.of(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Text(Long.toString(context.actor))))) {
                long first = state.plan().rowId(0);
                context.decide("create","generation/" + state.id() + "/row/" + first,resolver.plannedFacts(state,false,first));
                return;
            }
        }
        // An individual row dependency that the common predicate cannot prove gets a full PDP visit.
        for (long position = 0; position < state.plan().expectedRows(); position++) {
            long rowId = state.plan().rowId(position);
            context.decide("create", "generation/" + state.id() + "/row/" + rowId, resolver.plannedFacts(state, false, rowId));
            if ((position + 1) % 256 == 0) context.flushDecisions();
        }
    }
    private void requireReservationCurrent(NativeDemoUsageAuthority.Context context,JdbcNativeDemoGenerationStore.State state){store.reservation(state).ifPresent(value->{if(!store.now().isBefore(value.expiresAt()))throw new AccessDeniedException("Generation reservation expired; original input cannot be revived");context.guard(value.expiresAt());});}
    public Map<String,Object> prepareHeld(NativeDemoUsageAuthority.Context context,NativeDemoUsageCommands.Generate command){
        var previous=store.byCommand(command.commandId());
        JdbcNativeDemoGenerationStore.State state;
        if(previous.isPresent()){state=previous.get();same(context,state);var proposed=new NativeDemoGenerationPlan(command,state.plan().rowId(0),mapper);if(!proposed.inputHash().equals(state.inputHash())||!state.status().equals("PREPARING"))throw new IllegalStateException("Original generation preparation changed");}
        else {
            store.reserveCapacity(context.actor);
            var until = JdbcNativeDemoPreparedCommands.expiresAt(store.now(),Objects.requireNonNull(VerifiedCredentialContext.current()),
                    context.grants,context.deadline).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            long first = rows.allocate(context,command.expectedRows());
            var plan = new NativeDemoGenerationPlan(command,first,mapper);
            UUID id = UUID.randomUUID();
            store.preparing(id,context,command,plan,definitionHash(context,plan),until);
            state = store.lock(id);
        }
        requireReservationCurrent(context,state);authorize(context,state);var document=new LinkedHashMap<String,Object>();document.put("verb","generate");document.put("jobId",state.id().toString());document.put("commandId",state.command().toString());document.put("inputHash",state.inputHash());document.put("firstRowId",Long.toString(state.plan().rowId(0)));document.put("lastRowId",Long.toString(state.plan().lastId()));return Map.copyOf(document);
    }
    public com.tiny.platform.infrastructure.export.core.NativeDemoUsageConfirmation.GenerationPlan summaryHeld(NativeDemoUsageAuthority.Context context,Map<String,Object> input){
        var state=store.lock(UUID.fromString((String)input.get("jobId")));same(context,state);
        if(!state.command().toString().equals(input.get("commandId"))||!state.inputHash().equals(input.get("inputHash"))||!"PREPARING".equals(state.status()))throw new IllegalStateException("Exact prepared generation summary required");
        requireReservationCurrent(context,state);authorizePlan(context,state);
        return summary(state);
    }
    public NativeDemoUsageCommands.GenerationSubmitted commitHeld(NativeDemoUsageAuthority.Context context,Map<String,Object> input){
        if(!input.keySet().equals(Set.of("verb","jobId","commandId","inputHash","firstRowId","lastRowId"))||!"generate".equals(input.get("verb")))throw new IllegalArgumentException("Exact immutable generation preparation required");
        var state=store.lock(UUID.fromString((String)input.get("jobId")));same(context,state);
        if(!state.command().toString().equals(input.get("commandId"))||!state.inputHash().equals(input.get("inputHash"))||!Long.toString(state.plan().rowId(0)).equals(input.get("firstRowId"))||!Long.toString(state.plan().lastId()).equals(input.get("lastRowId")))throw new IllegalStateException("Generation preparation input changed");
        if(!state.status().equals("PREPARING")){if(!Set.of("PENDING","RUNNING","PUBLISHED").contains(state.status())||state.delegation()==null)throw new IllegalStateException("Original generation preparation already consumed");delegations.revalidate(state.delegation(),resolver.parent(state),NativeDemoGenerationResolver.WORKLOAD,DelegationAuthority.Stage.FINAL_COMMIT);return state.receipt();}
        requireReservationCurrent(context,state);authorize(context,state);
        var parent=resolver.parent(state);var proof=delegations.capture(parent,state.command(),NativeDemoGenerationResolver.WORKLOAD);
        // Most policies cover all rows with a common product/scope predicate. If either principal
        // needs individual row facts, keep the exhaustive fixed-plan checks inside this transaction.
        boolean rangeProved = !state.generateOnly() && state.plan().expectedRows() > 256
                && delegations.verifyFixedPlanRange(proof.id(),parent,NativeDemoGenerationResolver.WORKLOAD);
        if (!state.generateOnly() && !rangeProved) {
            for (long offset = 0; offset < state.plan().expectedRows(); offset += 256) {
                int count = (int) Math.min(256,state.plan().expectedRows() - offset);
                delegations.verifySubmissionCoverage(proof.id(),parent,resolver.plannedBatch(state,offset,count),NativeDemoGenerationResolver.WORKLOAD);
            }
        }
        store.enqueue(state.id(),proof.id(),proof.evidence().expiresAt());
        var result = store.lock(state.id());
        var coverage = new JdbcNativeDemoUsageRows.SubmissionCoverage(state.generateOnly() ? "SERVER_PLAN" : (rangeProved ? "FIXED_RANGE" : "EVERY_ROW"),proof.id(),
                state.plan().expectedRows(),state.plan().rowId(0),state.plan().lastId());
        audit.accept(new JdbcNativeDemoUsageRows.Mutation(context.actor,context.platformScope?"PLATFORM":"TENANT",context.tenant,
                "GENERATE_SUBMITTED",state.command(),List.of(),"ABSENT",state.inputHash(),state.inputHash(),context.sourceHash(),
                state.id(),0,context.release.epoch(),coverage));
        return result.receipt();
    }
    private void authorize(NativeDemoUsageAuthority.Context context,JdbcNativeDemoGenerationStore.State state){for(var binding:resolver.parent(state)){var resource=resolver.resolve(binding,DelegationAuthority.Stage.DISPATCH);context.decide(binding.action().equals(context.action("generate"))?"generate":"create",binding.resourceId(),resource.facts());}}
    private static void same(NativeDemoUsageAuthority.Context context,JdbcNativeDemoGenerationStore.State state){if(context.actor!=state.actor()||!Objects.equals(context.tenant,state.scopeId())||context.platformScope!=state.scope().equals("PLATFORM")||!state.knownDefinition())throw new IllegalStateException("Exact original generation actor and scope required");}
}
