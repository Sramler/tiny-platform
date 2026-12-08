package com.tiny.platform.infrastructure.export.core;
import java.time.LocalDate;
import java.time.Instant;
import java.util.*;
/** Native control contracts. Bulk control freezes every target, source, input and CAS revision before application. */
public interface NativeDemoUsageCommands {
 record FieldView(Set<String> readable,Set<String> writable){public FieldView{readable=Set.copyOf(readable);writable=Set.copyOf(writable);}}
 record Row(String id,String revision,Map<String,Object> definition,FieldView fieldAccess,
            DemoUsageDocument.Status documentStatus,List<DemoUsageDocument.Transition> documentTransitions,
            List<DemoUsageDocument.Event> documentHistory){
  public Row(String id,String revision,Map<String,Object> definition){this(id,revision,definition,null);}
  public Row(String id,String revision,Map<String,Object> definition,FieldView fieldAccess){
   this(id,revision,definition,fieldAccess,DemoUsageDocument.Status.OPEN,List.of(),List.of());
  }
  public Row{
   positive(id);positive(revision);definition=Collections.unmodifiableMap(new LinkedHashMap<>(definition));
   Objects.requireNonNull(documentStatus);
   documentTransitions=List.copyOf(documentTransitions);documentHistory=List.copyOf(documentHistory);
  }
 }
 record Page(long total,List<Row> rows){public Page{if(total<0)throw new IllegalArgumentException();rows=List.copyOf(rows);}}
 record Create(UUID commandId,Map<String,Object> definition){public Create{Objects.requireNonNull(commandId);definition=Collections.unmodifiableMap(new LinkedHashMap<>(definition));}}
 record Update(UUID commandId,String id,String expectedRevision,Map<String,Object> definition){public Update{Objects.requireNonNull(commandId);positive(id);positive(expectedRevision);definition=Collections.unmodifiableMap(new LinkedHashMap<>(definition));}}
 record Delete(UUID commandId,String id,String expectedRevision){public Delete{Objects.requireNonNull(commandId);positive(id);positive(expectedRevision);}}
 record Target(String id,String revision){public Target{positive(id);positive(revision);}}
 record BulkDelete(UUID commandId,List<Target> targets){public BulkDelete{Objects.requireNonNull(commandId);targets=List.copyOf(targets);if(targets.isEmpty()||targets.size()>64||targets.stream().map(Target::id).distinct().count()!=targets.size())throw new IllegalArgumentException("Explicit unique bounded bulk delete targets required");}}
 final class InvalidGenerationInput extends IllegalArgumentException {
  public InvalidGenerationInput(String message) { super(message); }
 }
 /** A positive target overrides days × rowsPerDay. The final day can be partial. */
 record Generate(UUID commandId, LocalDate firstDate, int days, int rowsPerDay, String productCode, int targetRows, boolean clearExisting) {
  public Generate(UUID commandId, LocalDate firstDate, int days, int rowsPerDay, String productCode, int targetRows) {
   this(commandId, firstDate, days, rowsPerDay, productCode, targetRows, false);
  }
  public static final int MAX_TOTAL_ROWS = 100_000;

  public Generate(UUID commandId, LocalDate firstDate, int days, int rowsPerDay, String productCode) {
   this(commandId, firstDate, days, rowsPerDay, productCode, 0);
  }
  public Generate {
   Objects.requireNonNull(commandId);
   Objects.requireNonNull(firstDate);
   if (days < 1 || days > 366 || rowsPerDay < 1 || rowsPerDay > 10_000 || targetRows < 0
       || productCode == null || productCode.isBlank() || productCode.length() > 64) {
    throw new InvalidGenerationInput("Invalid generation parameters");
   }
   long total = targetRows == 0 ? (long) days * rowsPerDay : targetRows;
   if (total > MAX_TOTAL_ROWS) throw new InvalidGenerationInput("Generation exceeds " + MAX_TOTAL_ROWS + " rows");
   firstDate.plusDays((total - 1) / rowsPerDay);
  }
  public int expectedRows() {
   return targetRows > 0 ? targetRows : Math.multiplyExact(days, rowsPerDay);
  }
 }
 record Receipt(String commandId,String resultRevision,List<String> affectedIds){public Receipt{Objects.requireNonNull(commandId);affectedIds=List.copyOf(affectedIds);}}
 record GenerationSubmitted(UUID jobId,String revision,String status,long expectedRows,long stagedRows,Instant authorityUntil,String dispatchState,String dispatchRevision,String dispatchReason,Instant dispatchNextAt,boolean retryEligible,String cleanupState,String cleanupRevision,String cleanupReason,Instant cleanupNextAt,Long privateRowsRemaining){
  public GenerationSubmitted(UUID jobId,String revision,String status,long expectedRows,long stagedRows,Instant authorityUntil){this(jobId,revision,status,expectedRows,stagedRows,authorityUntil,null,null,null,null,false,null,null,null,null,null);}
  public GenerationSubmitted(UUID jobId,String revision,String status,long expectedRows,long stagedRows,Instant authorityUntil,String dispatchState,String dispatchRevision,String dispatchReason,Instant dispatchNextAt,boolean retryEligible){this(jobId,revision,status,expectedRows,stagedRows,authorityUntil,dispatchState,dispatchRevision,dispatchReason,dispatchNextAt,retryEligible,null,null,null,null,null);}
  public GenerationSubmitted{Objects.requireNonNull(jobId);positive(revision);Objects.requireNonNull(authorityUntil);if(!Set.of("PENDING","RUNNING","PUBLISHED","FAILED","EXPIRED").contains(status)||expectedRows<1||expectedRows>Generate.MAX_TOTAL_ROWS||stagedRows<0||stagedRows>expectedRows||privateRowsRemaining!=null&&(!Set.of("FAILED","EXPIRED").contains(status)||privateRowsRemaining<0))throw new IllegalArgumentException("Actual finite generation receipt required");}
 }
 Page editCandidates(Map<String,Object> filters,int page,int size);
 Page listForEdit(Map<String,Object> filters,int page,int size);
 Page list(Map<String,Object> filters,int page,int size);
 Optional<Row> read(String id);
 Optional<DemoUsageApprovalWorkflow.Diagram> approvalDiagram(String id,String instanceId);
 Optional<Row> readForEdit(String id);
 GenerationSubmitted generationStatus(UUID jobId);
 private static void positive(String value){if(value==null||!value.matches("[1-9][0-9]*"))throw new IllegalArgumentException("Canonical positive string identifier required");Long.parseLong(value);}
}
