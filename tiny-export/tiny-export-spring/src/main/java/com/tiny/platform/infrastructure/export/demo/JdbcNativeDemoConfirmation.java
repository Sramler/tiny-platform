package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.infrastructure.export.core.*;
import java.time.*;
import java.util.*;
import org.springframework.security.access.AccessDeniedException;

/** Every HTTP write consumes a server-fixed command inside the same original-request final-PDP transaction. */
public final class JdbcNativeDemoConfirmation implements NativeDemoUsageConfirmation {
    public interface Generation {
        default Optional<Boolean> generationModeHint(long actor,UUID command) { return Optional.empty(); }
        GenerationReservation reserveHeld(NativeDemoUsageAuthority.Context context,NativeDemoUsageCommands.Generate command,Instant expiresAt);
        GenerationReservation reservationHeld(NativeDemoUsageAuthority.Context context, UUID commandId,
            java.util.function.Function<GenerationPlan,Optional<Prepared>> originalPreparation);
        GenerationReservation cancelReservationHeld(NativeDemoUsageAuthority.Context context,UUID jobId,UUID commandId);
        Instant reservationDeadlineHeld(NativeDemoUsageAuthority.Context context,Map<String,Object> input);
        Map<String,Object> prepareHeld(NativeDemoUsageAuthority.Context context,NativeDemoUsageCommands.Generate command);
        GenerationPlan summaryHeld(NativeDemoUsageAuthority.Context context,Map<String,Object> input);
        NativeDemoUsageCommands.GenerationSubmitted commitHeld(NativeDemoUsageAuthority.Context context,Map<String,Object> input);
    }
    private final NativeDemoUsageAuthority authority;
    private final JdbcNativeDemoUsageRows rows;
    private final JdbcNativeDemoPreparedCommands preparations;
    private final Generation generation;
    private final DemoUsageApprovalWorkflow workflow;

    JdbcNativeDemoConfirmation(NativeDemoUsageAuthority authority,JdbcNativeDemoUsageRows rows,
                               JdbcNativeDemoPreparedCommands preparations,Generation generation) {
        this(authority,rows,preparations,generation,command -> {
            throw new AccessDeniedException("Document approval workflow is unavailable");
        });
    }

    JdbcNativeDemoConfirmation(NativeDemoUsageAuthority authority,JdbcNativeDemoUsageRows rows,
                               JdbcNativeDemoPreparedCommands preparations,Generation generation,
                               DemoUsageApprovalWorkflow workflow) {
        this.authority=Objects.requireNonNull(authority);
        this.rows=Objects.requireNonNull(rows);
        this.preparations=Objects.requireNonNull(preparations);
        this.generation=Objects.requireNonNull(generation);
        this.workflow=Objects.requireNonNull(workflow);
    }
    public Prepared prepare(Intent intent) {
        Objects.requireNonNull(intent);
        return authority.execute(verbs(intent.verb(), intent.commandId(), !intent.input().containsKey("productCode")), context -> {
            assertExpected(context, intent.expected());
            boolean generating = "generate".equals(intent.verb());
            var prepared = preparations.prepare(context, intent, existing -> canonical(context, intent, existing),
                input -> generating ? generation.reservationDeadlineHeld(context, input) : null);
            if (!generating) return prepared.receipt();
            var plan = Objects.requireNonNull(generation.summaryHeld(context, prepared.input()), "Server generation summary required");
            var receipt = prepared.receipt();
            return new Prepared(receipt.previewId(), receipt.commandId(), receipt.verb(), receipt.inputHash(),
                receipt.sourceHash(), receipt.releaseEpoch(), receipt.expiresAt(), plan);
        });
    }
    public GenerationReservation reserveGeneration(ReserveGeneration command){Objects.requireNonNull(command);return authority.execute(verbs("generate",command.commandId(),!command.input().containsKey("productCode")),context->{assertExpected(context,command.expected());return generation.reserveHeld(context,generate(command.commandId(),command.input()),command.expiresAt());});}
    public GenerationReservation generationReservation(UUID command){Objects.requireNonNull(command);return authority.execute(verbs("generate",command,false),context->{
        var original = preparations.resultHeld(context, "generate", command);
        return generation.reservationHeld(context,command,plan -> preparations.originalGenerationPreparation(original,plan));
    });}
    public GenerationReservation cancelGenerationReservation(CancelGenerationReservation command){Objects.requireNonNull(command);return authority.execute(verbs("generate",command.commandId(),false),context->{assertExpected(context,command.expected());return generation.cancelReservationHeld(context,command.jobId(),command.commandId());});}
    public Committed commit(String expectedVerb,Commit command){Objects.requireNonNull(command);
        // Verb lookup is a scope/actor-filtered hint; the locked immutable preparation is the actual authority input.
        String verb=preparations.verbHint(command);if(!verb.equals(expectedVerb))throw new AccessDeniedException("Prepared route verb differs");
        return authority.execute(verbs(verb, command.commandId(), false),context->{var held=preparations.load(context,command);if(!verb.equals(held.verb()))throw new AccessDeniedException("Prepared verb changed");var input=held.input();Committed result;
            switch(verb){
                case "create" -> result=new Committed(rows.createPreparedHeld(context,new NativeDemoUsageCommands.Create(command.commandId(),definition(input)),positive(text(input,"reservedId"))),null);
                case "update" -> {
                    String id=text(input,"id"),revision=text(input,"expectedRevision");
                    var receipt=input.containsKey("transition")
                        ? rows.transitionHeld(context,command.commandId(),id,revision,transition(input),(String)input.get("reason"),workflow)
                        : rows.updateHeld(context,new NativeDemoUsageCommands.Update(command.commandId(),id,revision,definition(input)));
                    result=new Committed(receipt,null);
                }
                case "delete","bulk-delete" -> result=new Committed(rows.removeHeld(context,command.commandId(),targets(input),verb.equals("bulk-delete")),null);
                case "generate" -> result=new Committed(null,generation.commitHeld(context,input));
                default -> throw new IllegalArgumentException("Unknown native prepared verb");
            }
            if(!held.consumed())preparations.consume(context,held,result);return result;
        });
    }
    public Result result(String verb,UUID command){
        Objects.requireNonNull(command);if(!Set.of("create","update").contains(verb))throw new IllegalArgumentException("Native draft result verb required");
        return authority.execute(Set.of(verb+".result"),context->{
            // A missing preparation cannot establish a terminal outcome, nor supply trustworthy object facts.
            var original=preparations.resultHeld(context,verb,command).orElseThrow(()->new AccessDeniedException("Original owned command unavailable; outcome remains unknown"));
            var prepared=original.prepared();var input=prepared.input();
            var receipt=rows.commandResultHeld(context,command,verb,original.sourceHash());
            long id=positive(text(input,verb.equals("create")?"reservedId":"id"));
            var current=rows.lockPublishedResult(context,id);
            if(receipt.isPresent()){
                var row=current.orElseThrow(()->new AccessDeniedException("Current owned result object required"));
                context.decide(verb+".result",Long.toString(id),rows.facts(context,row,null));
                if(!prepared.consumed())return new Result(command,verb,ResultStatus.UNKNOWN,null);
                var consumed=preparations.consumedResult(original);var actual=receipt.orElseThrow();
                long revision = verb.equals("create") ? 1 : Math.addExact(positive(text(input, "expectedRevision")), 1);
                if (consumed.generation() != null || !actual.equals(consumed.mutation())
                        || !actual.affectedIds().equals(List.of(Long.toString(id)))
                        || !actual.resultRevision().equals(Long.toString(revision)) || row.revision() < revision)
                    throw new AccessDeniedException("Original native result records differ; outcome remains unknown");
                return new Result(command,verb,ResultStatus.APPLIED,actual);
            }
            // Current policies still decide access to the actual update target or original proposed create target.
            if(verb.equals("update")){
                var row=current.orElseThrow(()->new AccessDeniedException("Current owned result object required"));
                context.decide(verb+".result",Long.toString(id),rows.facts(context,row,null));
            }else if(current.isPresent())context.decide(verb+".result",Long.toString(id),rows.facts(context,current.orElseThrow(),null));
            else context.decide(verb+".result",Long.toString(id),rows.facts(context,null,rows.createDefinition(definition(input)),id));
            // The same prepared lock serializes commits. Its immutable expiry is checked by load, consume and beforeCommit.
            var status=!prepared.consumed()&&prepared.result()==null&&preparations.executionExpired(original)?ResultStatus.NOT_APPLIED_FINAL:ResultStatus.UNKNOWN;
            return new Result(command,verb,status,null);
        });
    }
    private Map<String,Object> canonical(NativeDemoUsageAuthority.Context context,Intent intent,JdbcNativeDemoPreparedCommands.Held existing){var input=intent.input();var result=new LinkedHashMap<String,Object>();result.put("verb",intent.verb());
        switch(intent.verb()){
            case "create" -> {keys(input,"definition");var supplied=definition(input);var definition=rows.createDefinition(supplied);long id=existing==null?rows.allocate(context,1):positive(text(existing.input(),"reservedId"));context.decide("create",Long.toString(id),rows.facts(context,null,definition,id));rows.verifyFieldCreate(context,id,definition,supplied.keySet(),null);result.put("reservedId",Long.toString(id));var partial=new LinkedHashMap<String,Object>();var normalized=JdbcNativeDemoUsageRows.serial(definition.values());supplied.keySet().forEach(field->partial.put(field,normalized.get(field)));result.put("definition",partial);}
            case "update" -> {
                if (input.containsKey("transition")) {
                    var transition = transition(input);
                    if (transition == DemoUsageDocument.Transition.APPROVE || transition == DemoUsageDocument.Transition.RETURN) {
                        throw new AccessDeniedException("Review must use the workflow task");
                    }
                    keys(input,"id","expectedRevision","transition");
                    String id = text(input,"id"), revision = text(input,"expectedRevision");
                    rows.authorizeTransition(context,id,revision,transition);
                    result.put("id",id);
                    result.put("expectedRevision",revision);
                    result.put("transition",transition.name());
                    break;
                }
                keys(input,"id","expectedRevision","definition");String id=text(input,"id"),revision=text(input,"expectedRevision");var before=rows.lock(context,positive(id),true).orElseThrow(()->new AccessDeniedException("Current owned published target required"));JdbcNativeDemoUsageRows.requireEditable(before,context.actor);var supplied=definition(input);rows.verifySuppliedFields(context,before,supplied);var definition=rows.mergeDefinition(before,supplied);if(before.revision()!=positive(revision))throw new AccessDeniedException("Prepared target revision changed");context.decide("update",id,rows.facts(context,before,null));context.decide("update",id,rows.facts(context,before,definition));rows.verifyFieldUpdate(context,before,definition);result.put("id",id);result.put("expectedRevision",revision);var partial=new LinkedHashMap<String,Object>();var normalized=JdbcNativeDemoUsageRows.serial(definition.values());supplied.keySet().forEach(field->partial.put(field,normalized.get(field)));result.put("definition",partial);}
            case "delete", "bulk-delete" -> {
                keys(input, "targets");
                var targets = targets(input);
                if (intent.verb().equals("delete") && targets.size() != 1) {
                    throw new IllegalArgumentException("Exact deletion target required");
                }
                if (intent.verb().equals("bulk-delete")) {
                    context.decide("clear", "dataset", rows.datasetFacts(context, targets.size()));
                }
                for (var target : targets) {
                    rows.authorizeRemovalTarget(context, target,
                            () -> new AccessDeniedException("Prepared target revision changed"));
                }
                result.put("targets", targets.stream()
                        .map(target -> Map.of("id", target.id(), "revision", target.revision())).toList());
            }
            case "generate" -> {var command=generate(intent.commandId(),input);result.putAll(generation.prepareHeld(context,command));if(!"generate".equals(result.get("verb")))throw new IllegalStateException("Generation preparation verb changed");}
            default -> throw new IllegalArgumentException("Unknown native prepared verb");
        }return Collections.unmodifiableMap(result);
    }
    private static NativeDemoUsageCommands.Generate generate(UUID commandId, Map<String,Object> input) {
        try {
            boolean hasTarget = input.containsKey("targetRows");
            boolean hasLegacyProductCode = input.containsKey("productCode");
            var expectedFields = new HashSet<>(Set.of("firstDate", "days", "rowsPerDay"));
            if (hasTarget) expectedFields.add("targetRows");
            Object clearExisting = input.get("clearExisting");
            if (input.containsKey("clearExisting")) {
                if (!(clearExisting instanceof Boolean) || hasLegacyProductCode) {
                    throw new IllegalArgumentException("Invalid clearExisting option");
                }
                expectedFields.add("clearExisting");
            }
            if (hasLegacyProductCode) expectedFields.add("productCode");
            if (!input.keySet().equals(expectedFields)) throw new IllegalArgumentException("Exact generation inputs required");
            String first = text(input,"firstDate");
            LocalDate day = LocalDate.parse(first);
            if (!day.toString().equals(first)) throw new IllegalArgumentException("Canonical generation date required");
            return new NativeDemoUsageCommands.Generate(commandId, day, integer(input,"days"), integer(input,"rowsPerDay"),
                hasLegacyProductCode ? text(input,"productCode") : NativeDemoGenerationPlan.serverProductCode(commandId),
                hasTarget ? integer(input,"targetRows") : 0, Boolean.TRUE.equals(clearExisting));
        } catch (NativeDemoUsageCommands.InvalidGenerationInput invalid) {
            throw invalid;
        } catch (IllegalArgumentException | DateTimeException invalid) {
            throw new NativeDemoUsageCommands.InvalidGenerationInput("Invalid generation inputs");
        }
    }
    private static void assertExpected(NativeDemoUsageAuthority.Context context,Expected expected){if(!expected.expectedActorId().equals(Long.toString(context.actor))||!expected.expectedScopeType().equals(context.platformScope?"PLATFORM":"TENANT")||!Objects.equals(expected.expectedScopeId(),context.tenant==null?null:context.tenant.toString()))throw new AccessDeniedException("Browser identity or scope changed");}
    private Set<String> verbs(String verb, UUID commandId, boolean serverProductCode) {
        return switch(verb) {
            case "create","update","delete" -> Set.of(verb);
            case "bulk-delete" -> Set.of("clear","delete");
            case "generate" -> {
                var request = com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current();
                boolean platform = request != null && "PLATFORM".equals(request.scopeType());
                boolean independent = platform && generation.generationModeHint(request.subjectId(), commandId).orElse(serverProductCode);
                yield independent ? Set.of("generate") : Set.of("generate","create");
            }
            default -> throw new IllegalArgumentException("Native prepared verb required");
        };
    }
    private static DemoUsageDocument.Transition transition(Map<String,Object> input) {
        return DemoUsageDocument.Transition.valueOf(text(input,"transition"));
    }
    private static void keys(Map<String,Object> input,String...keys){if(!input.keySet().equals(Set.of(keys)))throw new IllegalArgumentException("Exact native preparation fields required");}
    private static String text(Map<String,Object> input,String name){if(!(input.get(name) instanceof String value)||value.isBlank())throw new IllegalArgumentException("Typed preparation text required: "+name);return value;}
    private static long positive(String value){if(!value.matches("[1-9][0-9]*"))throw new IllegalArgumentException("Canonical string ID/revision required");return Long.parseLong(value);}
    private static int integer(Map<String,Object> input,String name){Object value=input.get(name);if(!(value instanceof Number number))throw new IllegalArgumentException("Integral bounded preparation value required");try{int exact=new java.math.BigDecimal(number.toString()).intValueExact();if(exact<0)throw new ArithmeticException();return exact;}catch(NumberFormatException|ArithmeticException invalid){throw new IllegalArgumentException("Integral bounded preparation value required");}}
    @SuppressWarnings("unchecked") private static Map<String,Object> definition(Map<String,Object> input){if(!(input.get("definition") instanceof Map<?,?> value))throw new IllegalArgumentException("Complete typed definition required");return (Map<String,Object>)value;}
    private static List<NativeDemoUsageCommands.Target> targets(Map<String,Object> input){if(!(input.get("targets") instanceof List<?> values)||values.isEmpty()||values.size()>64)throw new IllegalArgumentException("Explicit bounded targets required");var targets=new ArrayList<NativeDemoUsageCommands.Target>();for(var value:values){if(!(value instanceof Map<?,?> raw)||!raw.keySet().equals(Set.of("id","revision"))||!(raw.get("id") instanceof String id)||!(raw.get("revision") instanceof String revision))throw new IllegalArgumentException("Exact target strings required");targets.add(new NativeDemoUsageCommands.Target(id,revision));}if(targets.stream().map(NativeDemoUsageCommands.Target::id).distinct().count()!=targets.size())throw new IllegalArgumentException("Unique targets required");targets.sort(Comparator.comparingLong(target->positive(target.id())));return List.copyOf(targets);}
}
