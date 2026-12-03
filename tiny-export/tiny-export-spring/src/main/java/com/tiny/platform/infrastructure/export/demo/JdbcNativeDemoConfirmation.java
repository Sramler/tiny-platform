package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.infrastructure.export.core.*;
import java.time.*;
import java.util.*;
import org.springframework.security.access.AccessDeniedException;

/** Every HTTP write consumes a server-fixed command inside the same original-request final-PDP transaction. */
public final class JdbcNativeDemoConfirmation implements NativeDemoUsageConfirmation {
    public interface Generation {
        GenerationReservation reserveHeld(NativeDemoUsageAuthority.Context context,NativeDemoUsageCommands.Generate command,Instant expiresAt);
        GenerationReservation reservationHeld(NativeDemoUsageAuthority.Context context,UUID commandId);
        GenerationReservation cancelReservationHeld(NativeDemoUsageAuthority.Context context,UUID jobId,UUID commandId);
        Instant reservationDeadlineHeld(NativeDemoUsageAuthority.Context context,Map<String,Object> input);
        Map<String,Object> prepareHeld(NativeDemoUsageAuthority.Context context,NativeDemoUsageCommands.Generate command);
        GenerationPlan summaryHeld(NativeDemoUsageAuthority.Context context,Map<String,Object> input);
        NativeDemoUsageCommands.GenerationSubmitted commitHeld(NativeDemoUsageAuthority.Context context,Map<String,Object> input);
    }
    private final NativeDemoUsageAuthority authority;private final JdbcNativeDemoUsageRows rows;private final JdbcNativeDemoPreparedCommands preparations;private final Generation generation;
    JdbcNativeDemoConfirmation(NativeDemoUsageAuthority authority,JdbcNativeDemoUsageRows rows,JdbcNativeDemoPreparedCommands preparations,Generation generation){this.authority=Objects.requireNonNull(authority);this.rows=Objects.requireNonNull(rows);this.preparations=Objects.requireNonNull(preparations);this.generation=Objects.requireNonNull(generation);}
    public Prepared prepare(Intent intent) {
        Objects.requireNonNull(intent);
        return authority.execute(verbs(intent.verb()), context -> {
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
    public GenerationReservation reserveGeneration(ReserveGeneration command){Objects.requireNonNull(command);return authority.execute(Set.of("generate","create"),context->{assertExpected(context,command.expected());return generation.reserveHeld(context,generate(command.commandId(),command.input()),command.expiresAt());});}
    public GenerationReservation generationReservation(UUID command){Objects.requireNonNull(command);return authority.execute(Set.of("generate","create"),context->{
        var original = preparations.resultHeld(context, "generate", command);
        var plan=generation.reservationHeld(context,command);var prepared=preparations.originalGenerationPreparation(original,plan.plan());
        return new GenerationReservation(plan.plan(),plan.status(),plan.expiresAt(),plan.sourceHash(),plan.releaseEpoch(),prepared.orElse(null));
    });}
    public GenerationReservation cancelGenerationReservation(CancelGenerationReservation command){Objects.requireNonNull(command);return authority.execute(Set.of("generate","create"),context->{assertExpected(context,command.expected());return generation.cancelReservationHeld(context,command.jobId(),command.commandId());});}
    public Committed commit(String expectedVerb,Commit command){Objects.requireNonNull(command);
        // Verb lookup is a scope/actor-filtered hint; the locked immutable preparation is the actual authority input.
        String verb=preparations.verbHint(command);if(!verb.equals(expectedVerb))throw new AccessDeniedException("Prepared route verb differs");
        return authority.execute(verbs(verb),context->{var held=preparations.load(context,command);if(!verb.equals(held.verb()))throw new AccessDeniedException("Prepared verb changed");var input=held.input();Committed result;
            switch(verb){
                case "create" -> result=new Committed(rows.createPreparedHeld(context,new NativeDemoUsageCommands.Create(command.commandId(),definition(input)),positive(text(input,"reservedId"))),null);
                case "update" -> result=new Committed(rows.updateHeld(context,new NativeDemoUsageCommands.Update(command.commandId(),text(input,"id"),text(input,"expectedRevision"),definition(input))),null);
                case "delete","clear" -> result=new Committed(rows.removeHeld(context,command.commandId(),targets(input),verb.equals("clear")),null);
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
            case "update" -> {keys(input,"id","expectedRevision","definition");String id=text(input,"id"),revision=text(input,"expectedRevision");var before=rows.lock(context,positive(id),true).orElseThrow(()->new AccessDeniedException("Current owned published target required"));var supplied=definition(input);rows.verifySuppliedFields(context,before,supplied);var definition=rows.mergeDefinition(before,supplied);if(before.revision()!=positive(revision))throw new AccessDeniedException("Prepared target revision changed");context.decide("update",id,rows.facts(context,before,null));context.decide("update",id,rows.facts(context,before,definition));rows.verifyFieldUpdate(context,before,definition);result.put("id",id);result.put("expectedRevision",revision);var partial=new LinkedHashMap<String,Object>();var normalized=JdbcNativeDemoUsageRows.serial(definition.values());supplied.keySet().forEach(field->partial.put(field,normalized.get(field)));result.put("definition",partial);}
            case "delete","clear" -> {keys(input,"targets");var targets=targets(input);if(intent.verb().equals("delete")&&targets.size()!=1)throw new IllegalArgumentException("Exact deletion target required");if(intent.verb().equals("clear"))context.decide("clear","dataset",rows.datasetFacts(context,targets.size()));for(var target:targets){var before=rows.lock(context,positive(target.id()),true).orElseThrow(()->new AccessDeniedException("Current owned published target required"));if(before.revision()!=positive(target.revision()))throw new AccessDeniedException("Prepared target revision changed");context.decide("delete",target.id(),rows.facts(context,before,null));context.decide("delete",target.id(),rows.absentFacts(context,before));}result.put("targets",targets.stream().map(target->Map.of("id",target.id(),"revision",target.revision())).toList());}
            case "generate" -> {var command=generate(intent.commandId(),input);result.putAll(generation.prepareHeld(context,command));if(!"generate".equals(result.get("verb")))throw new IllegalStateException("Generation preparation verb changed");}
            default -> throw new IllegalArgumentException("Unknown native prepared verb");
        }return Collections.unmodifiableMap(result);
    }
    private static NativeDemoUsageCommands.Generate generate(UUID commandId,Map<String,Object> input){keys(input,"firstDate","days","rowsPerDay","productCode");String first=text(input,"firstDate");LocalDate day=LocalDate.parse(first);if(!day.toString().equals(first))throw new IllegalArgumentException("Canonical generation date required");return new NativeDemoUsageCommands.Generate(commandId,day,integer(input,"days"),integer(input,"rowsPerDay"),text(input,"productCode"));}
    private static void assertExpected(NativeDemoUsageAuthority.Context context,Expected expected){if(!expected.expectedActorId().equals(Long.toString(context.actor))||!expected.expectedScopeType().equals(context.platformScope?"PLATFORM":"TENANT")||!Objects.equals(expected.expectedScopeId(),context.tenant==null?null:context.tenant.toString()))throw new AccessDeniedException("Browser identity or scope changed");}
    private static Set<String> verbs(String verb){return switch(verb){case "create","update","delete"->Set.of(verb);case "clear"->Set.of("clear","delete");case "generate"->Set.of("generate","create");default->throw new IllegalArgumentException("Native prepared verb required");};}
    private static void keys(Map<String,Object> input,String...keys){if(!input.keySet().equals(Set.of(keys)))throw new IllegalArgumentException("Exact native preparation fields required");}
    private static String text(Map<String,Object> input,String name){if(!(input.get(name) instanceof String value)||value.isBlank())throw new IllegalArgumentException("Typed preparation text required: "+name);return value;}
    private static long positive(String value){if(!value.matches("[1-9][0-9]*"))throw new IllegalArgumentException("Canonical string ID/revision required");return Long.parseLong(value);}
    private static int integer(Map<String,Object> input,String name){Object value=input.get(name);if(!(value instanceof Number number))throw new IllegalArgumentException("Integral bounded preparation value required");try{int exact=new java.math.BigDecimal(number.toString()).intValueExact();if(exact<1)throw new ArithmeticException();return exact;}catch(NumberFormatException|ArithmeticException invalid){throw new IllegalArgumentException("Integral bounded preparation value required");}}
    @SuppressWarnings("unchecked") private static Map<String,Object> definition(Map<String,Object> input){if(!(input.get("definition") instanceof Map<?,?> value))throw new IllegalArgumentException("Complete typed definition required");return (Map<String,Object>)value;}
    private static List<NativeDemoUsageCommands.Target> targets(Map<String,Object> input){if(!(input.get("targets") instanceof List<?> values)||values.isEmpty()||values.size()>64)throw new IllegalArgumentException("Explicit bounded targets required");var targets=new ArrayList<NativeDemoUsageCommands.Target>();for(var value:values){if(!(value instanceof Map<?,?> raw)||!raw.keySet().equals(Set.of("id","revision"))||!(raw.get("id") instanceof String id)||!(raw.get("revision") instanceof String revision))throw new IllegalArgumentException("Exact target strings required");targets.add(new NativeDemoUsageCommands.Target(id,revision));}if(targets.stream().map(NativeDemoUsageCommands.Target::id).distinct().count()!=targets.size())throw new IllegalArgumentException("Unique targets required");targets.sort(Comparator.comparingLong(target->positive(target.id())));return List.copyOf(targets);}
}
