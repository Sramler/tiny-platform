package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.infrastructure.export.core.NativeDemoUsageCommands;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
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
    public NativeDemoUsageConfirmation.GenerationReservation reserveHeld(NativeDemoUsageAuthority.Context context,NativeDemoUsageCommands.Generate command,Instant expiresAt){
        validateReservationExpiry(store.now(),expiresAt,context.deadline,Objects.requireNonNull(VerifiedCredentialContext.current()).authenticationUntil());
        store.requireNoPreview(context, command.commandId());
        var previous=store.byCommand(command.commandId());JdbcNativeDemoGenerationStore.State state;
        if(previous.isPresent()){
            state=previous.get();same(context,state);
            var reserved=store.reservation(state).orElseThrow(()->new AccessDeniedException("Historical generation cannot acquire a new reservation"));
            if(!"PREPARING".equals(state.status())||!reserved.expiresAt().equals(expiresAt)||!new NativeDemoGenerationPlan(command,state.plan().rowId(0),mapper).inputHash().equals(state.inputHash()))throw new AccessDeniedException("Original reservation input or fixed expiry changed");
        }else{
            store.reserveCapacity(context.actor);long count=Math.multiplyExact((long)command.days(),command.rowsPerDay());
            if(count>10000)throw new IllegalArgumentException("Bounded reservation required");
            long first=rows.allocate(context,Math.toIntExact(count));var plan=new NativeDemoGenerationPlan(command,first,mapper);UUID id=UUID.randomUUID();
            store.preparing(id,context,command,plan,NativeDemoGenerationPlan.definitionHash(),expiresAt);state=store.lock(id);
        }
        authorizePlan(context,state);context.guard(expiresAt);
        if(previous.isEmpty())audit.accept(new JdbcNativeDemoUsageRows.Mutation(context.actor,context.platformScope?"PLATFORM":"TENANT",context.tenant,"GENERATE_RESERVED",state.command(),List.of(),"ABSENT",state.inputHash(),state.inputHash(),context.sourceHash(),state.id(),0,context.release.epoch()));
        return reservationResponse(state);
    }
    public NativeDemoUsageConfirmation.GenerationReservation reservationHeld(NativeDemoUsageAuthority.Context context,UUID commandId){
        var state=store.byCommand(commandId).orElseThrow(()->new AccessDeniedException("Owned generation reservation unavailable; outcome remains unknown"));same(context,state);store.reservation(state).orElseThrow(()->new AccessDeniedException("Not a non-executable reservation"));authorizePlan(context,state);return reservationResponse(state);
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
        // The reservation discloses the complete fixed range; validate every proposed row, not merely the first.
        for (long position = 0; position < state.plan().expectedRows(); position++) {
            long rowId = state.plan().rowId(position);
            context.decide("create", "generation/" + state.id() + "/row/" + rowId, resolver.plannedFacts(state, false, rowId));
            if ((position + 1) % 256 == 0) context.flushDecisions();
        }
    }
    private void requireReservationCurrent(NativeDemoUsageAuthority.Context context,JdbcNativeDemoGenerationStore.State state){store.reservation(state).ifPresent(value->{if(!store.now().isBefore(value.expiresAt()))throw new AccessDeniedException("Generation reservation expired; original input cannot be revived");context.guard(value.expiresAt());});}
    public Map<String,Object> prepareHeld(NativeDemoUsageAuthority.Context context,NativeDemoUsageCommands.Generate command){
        if(Math.multiplyExact((long)command.days(),command.rowsPerDay())>10000)throw new IllegalArgumentException("maxGeneratedRows=10000; narrow the explicit generation intent");var previous=store.byCommand(command.commandId());
        JdbcNativeDemoGenerationStore.State state;
        if(previous.isPresent()){state=previous.get();same(context,state);var proposed=new NativeDemoGenerationPlan(command,state.plan().rowId(0),mapper);if(!proposed.inputHash().equals(state.inputHash())||!state.status().equals("PREPARING"))throw new IllegalStateException("Original generation preparation changed");}
        else {long count=Math.multiplyExact((long)command.days(),command.rowsPerDay());long first=rows.allocate(context,Math.toIntExact(count));var plan=new NativeDemoGenerationPlan(command,first,mapper);UUID id=UUID.randomUUID();store.preparing(id,context,command,plan,NativeDemoGenerationPlan.definitionHash());state=store.lock(id);}
        requireReservationCurrent(context,state);authorize(context,state);var document=new LinkedHashMap<String,Object>();document.put("verb","generate");document.put("jobId",state.id().toString());document.put("commandId",state.command().toString());document.put("inputHash",state.inputHash());document.put("firstRowId",Long.toString(state.plan().rowId(0)));document.put("lastRowId",Long.toString(state.plan().lastId()));return Map.copyOf(document);
    }
    public com.tiny.platform.infrastructure.export.core.NativeDemoUsageConfirmation.GenerationPlan summaryHeld(NativeDemoUsageAuthority.Context context,Map<String,Object> input){
        var state=store.lock(UUID.fromString((String)input.get("jobId")));same(context,state);
        if(!state.command().toString().equals(input.get("commandId"))||!state.inputHash().equals(input.get("inputHash"))||!"PREPARING".equals(state.status()))throw new IllegalStateException("Exact prepared generation summary required");
        requireReservationCurrent(context,state);authorize(context,state);
        return summary(state);
    }
    public NativeDemoUsageCommands.GenerationSubmitted commitHeld(NativeDemoUsageAuthority.Context context,Map<String,Object> input){
        if(!input.keySet().equals(Set.of("verb","jobId","commandId","inputHash","firstRowId","lastRowId"))||!"generate".equals(input.get("verb")))throw new IllegalArgumentException("Exact immutable generation preparation required");
        var state=store.lock(UUID.fromString((String)input.get("jobId")));same(context,state);
        if(!state.command().toString().equals(input.get("commandId"))||!state.inputHash().equals(input.get("inputHash"))||!Long.toString(state.plan().rowId(0)).equals(input.get("firstRowId"))||!Long.toString(state.plan().lastId()).equals(input.get("lastRowId")))throw new IllegalStateException("Generation preparation input changed");
        if(!state.status().equals("PREPARING")){if(!Set.of("PENDING","RUNNING","PUBLISHED").contains(state.status())||state.delegation()==null)throw new IllegalStateException("Original generation preparation already consumed");delegations.revalidate(state.delegation(),resolver.parent(state),NativeDemoGenerationResolver.WORKLOAD,DelegationAuthority.Stage.FINAL_COMMIT);return state.receipt();}
        requireReservationCurrent(context,state);authorize(context,state);
        var parent=resolver.parent(state);var proof=delegations.capture(parent,state.command(),NativeDemoGenerationResolver.WORKLOAD);
        for(long offset=0;offset<state.plan().expectedRows();offset+=256){int count=(int)Math.min(256,state.plan().expectedRows()-offset);delegations.verifySubmissionCoverage(proof.id(),parent,resolver.plannedBatch(state,offset,count),NativeDemoGenerationResolver.WORKLOAD);}
        store.enqueue(state.id(),proof.id(),proof.evidence().expiresAt());
        var result=store.lock(state.id());audit.accept(new JdbcNativeDemoUsageRows.Mutation(context.actor,context.platformScope?"PLATFORM":"TENANT",context.tenant,"GENERATE_SUBMITTED",state.command(),List.of(),"ABSENT",state.inputHash(),state.inputHash(),context.sourceHash(),state.id(),0,context.release.epoch()));return result.receipt();
    }
    private void authorize(NativeDemoUsageAuthority.Context context,JdbcNativeDemoGenerationStore.State state){for(var binding:resolver.parent(state)){var resource=resolver.resolve(binding,DelegationAuthority.Stage.DISPATCH);context.decide(binding.action().equals(context.action("generate"))?"generate":"create",binding.resourceId(),resource.facts());}}
    private static void same(NativeDemoUsageAuthority.Context context,JdbcNativeDemoGenerationStore.State state){if(context.actor!=state.actor()||!Objects.equals(context.tenant,state.scopeId())||context.platformScope!=state.scope().equals("PLATFORM")||!NativeDemoGenerationPlan.definitionHash().equals(state.definitionHash()))throw new IllegalStateException("Exact original generation actor and scope required");}
}
