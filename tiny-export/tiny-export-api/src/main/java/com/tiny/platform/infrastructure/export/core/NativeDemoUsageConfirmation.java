package com.tiny.platform.infrastructure.export.core;
import java.time.Instant;
import java.util.*;
/** Browser assertions and an opaque server preparation; neither supplies execution authority. */
public interface NativeDemoUsageConfirmation {
    record Expected(String expectedActorId,String expectedScopeType,String expectedScopeId){
        public Expected{positive(expectedActorId);if("PLATFORM".equals(expectedScopeType)){if(expectedScopeId!=null)throw new IllegalArgumentException("Platform confirmation has no tenant ID");}else if("TENANT".equals(expectedScopeType))positive(expectedScopeId);else throw new IllegalArgumentException("Exact scope confirmation required");}
    }
    record Intent(UUID commandId,String verb,Map<String,Object> input,Expected expected){
        public Intent{Objects.requireNonNull(commandId);Objects.requireNonNull(expected);if(!Set.of("create","update","delete","bulk-delete","generate").contains(verb))throw new IllegalArgumentException("Native prepared verb required");input=Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(input)));}
    }
    /** Read-only server plan; these values are never accepted as execution authority. */
    record GenerationPlan(UUID jobId,UUID commandId,String productCode,long expectedRows,String firstRowId,String lastRowId,String inputHash,String definitionHash){
        public GenerationPlan{Objects.requireNonNull(jobId);Objects.requireNonNull(commandId);if(productCode==null||productCode.isBlank()||expectedRows<1||expectedRows>NativeDemoUsageCommands.Generate.MAX_TOTAL_ROWS)throw new IllegalArgumentException("Bounded generation plan required");positive(firstRowId);positive(lastRowId);if(Math.subtractExact(Long.parseLong(lastRowId),Long.parseLong(firstRowId))!=expectedRows-1)throw new IllegalArgumentException("Exact reserved generation range required");digest(inputHash);digest(definitionHash);}
    }
    record Prepared(UUID previewId,UUID commandId,String verb,String inputHash,String sourceHash,String releaseEpoch,Instant expiresAt,GenerationPlan generationPlan){
        public Prepared(UUID previewId,UUID commandId,String verb,String inputHash,String sourceHash,String releaseEpoch,Instant expiresAt){this(previewId,commandId,verb,inputHash,sourceHash,releaseEpoch,expiresAt,null);}
        public Prepared{Objects.requireNonNull(previewId);Objects.requireNonNull(commandId);Objects.requireNonNull(verb);digest(inputHash);digest(sourceHash);positive(releaseEpoch);Objects.requireNonNull(expiresAt);if(generationPlan!=null&&(!"generate".equals(verb)||!commandId.equals(generationPlan.commandId())))throw new IllegalArgumentException("Plan belongs to exact generate preparation only");}
    }
    /** Reservation is immutable input only; it is never an execution or authentication proof. */
    record ReserveGeneration(UUID commandId,Map<String,Object> input,Expected expected,Instant expiresAt){
        public ReserveGeneration{Objects.requireNonNull(commandId);input=Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(input)));Objects.requireNonNull(expected);Objects.requireNonNull(expiresAt);}
    }
    record CancelGenerationReservation(UUID jobId,UUID commandId,Expected expected){public CancelGenerationReservation{Objects.requireNonNull(jobId);Objects.requireNonNull(commandId);Objects.requireNonNull(expected);}}
    record GenerationReservation(GenerationPlan plan,String status,Instant expiresAt,String sourceHash,String releaseEpoch,Prepared preparation){
        public GenerationReservation(GenerationPlan plan,String status,Instant expiresAt,String sourceHash,String releaseEpoch){this(plan,status,expiresAt,sourceHash,releaseEpoch,null);}
        public GenerationReservation{Objects.requireNonNull(plan);Objects.requireNonNull(expiresAt);digest(sourceHash);positive(releaseEpoch);if(!Set.of("RESERVED","EXPIRED","CANCELLED","SUBMITTED").contains(status))throw new IllegalArgumentException("Reservation state required");if(preparation!=null&&!plan.commandId().equals(preparation.commandId()))throw new IllegalArgumentException("Original reservation command required");}
    }
    GenerationReservation reserveGeneration(ReserveGeneration command);
    GenerationReservation generationReservation(UUID commandId);
    GenerationReservation cancelGenerationReservation(CancelGenerationReservation command);
    record Commit(UUID previewId,UUID commandId){public Commit{Objects.requireNonNull(previewId);Objects.requireNonNull(commandId);}}
    record Committed(NativeDemoUsageCommands.Receipt mutation,NativeDemoUsageCommands.GenerationSubmitted generation){public Committed{if((mutation==null)==(generation==null))throw new IllegalArgumentException("Exactly one typed native result required");}}
    enum ResultStatus { APPLIED, NOT_APPLIED_FINAL, UNKNOWN }
    /** Historical receipt only: resultRevision is never a current object revision for a later write. */
    record Result(UUID commandId,String verb,ResultStatus status,NativeDemoUsageCommands.Receipt mutation){
        public Result{Objects.requireNonNull(commandId);Objects.requireNonNull(status);if(!Set.of("create","update").contains(verb)||(status==ResultStatus.APPLIED)!=(mutation!=null))throw new IllegalArgumentException("Exact native result required");if(mutation!=null&&!commandId.toString().equals(mutation.commandId()))throw new IllegalArgumentException("Result command differs");}
    }
    Result result(String verb,UUID commandId);
    Prepared prepare(Intent intent);
    Committed commit(String verb,Commit command);
    private static void positive(String value){if(value==null||!value.matches("[1-9][0-9]*"))throw new IllegalArgumentException("Canonical positive string required");Long.parseLong(value);}
    private static void digest(String value){if(value==null||!value.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Canonical server digest required");}
}
