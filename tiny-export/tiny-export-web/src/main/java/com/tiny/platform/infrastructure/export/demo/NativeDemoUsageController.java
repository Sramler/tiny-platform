package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.infrastructure.export.core.NativeDemoUsageCommands;
import com.tiny.platform.infrastructure.export.core.NativeDemoUsageConfirmation;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.servlet.http.HttpServletRequest;
import java.math.*;
import java.time.LocalDate;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Scope and actor belong to the verified server request; JSON contains only immutable native commands. */
@RestController
@RequestMapping("/demo/export-usage")
public final class NativeDemoUsageController {
 private final NativeDemoUsageCommands commands;private final NativeDemoUsageConfirmation confirmations;
 public NativeDemoUsageController(NativeDemoUsageCommands commands,NativeDemoUsageConfirmation confirmations){this.commands=Objects.requireNonNull(commands);this.confirmations=Objects.requireNonNull(confirmations);}
 @ModelAttribute public void privateResponse(jakarta.servlet.http.HttpServletResponse response){response.setHeader("Cache-Control","no-store");response.setHeader("Vary","Cookie, Authorization");}
 public record Prepare(Object commandId,Map<String,Object> input,Object expectedActorId,Object expectedScopeType,Object expectedScopeId){@JsonAnySetter public void unknown(String key,Object value){throw new IllegalArgumentException("Unknown native demo preparation field");}}
 public record Commit(Object commandId,Object previewId){@JsonAnySetter public void unknown(String key,Object value){throw new IllegalArgumentException("Unknown native demo confirmation field");}}
 public record Reserve(Object commandId,Map<String,Object> input,Object expectedActorId,Object expectedScopeType,Object expectedScopeId,java.time.Instant expiresAt){@JsonAnySetter public void unknown(String key,Object value){throw new IllegalArgumentException("Unknown generation reservation field");}}
 public record CancelReservation(Object commandId,Object expectedActorId,Object expectedScopeType,Object expectedScopeId){@JsonAnySetter public void unknown(String key,Object value){throw new IllegalArgumentException("Unknown generation cancellation field");}}
 @GetMapping("/reserve/generate/{commandId}") public NativeDemoUsageConfirmation.GenerationReservation generationReservation(@PathVariable("commandId") String commandId){return confirmations.generationReservation(uuid(commandId));}
 @PostMapping("/reserve/generate") public NativeDemoUsageConfirmation.GenerationReservation reserveGeneration(@RequestBody Reserve body){return confirmations.reserveGeneration(new NativeDemoUsageConfirmation.ReserveGeneration(uuid(body.commandId()),Objects.requireNonNull(body.input()),expected(body.expectedActorId(),body.expectedScopeType(),body.expectedScopeId()),requiredExpiry(body.expiresAt())));}
 @PostMapping("/reservations/generate/{jobId}/cancel") public NativeDemoUsageConfirmation.GenerationReservation cancelReservation(@PathVariable("jobId") String jobId,@RequestBody CancelReservation body){return confirmations.cancelGenerationReservation(new NativeDemoUsageConfirmation.CancelGenerationReservation(uuid(jobId),uuid(body.commandId()),expected(body.expectedActorId(),body.expectedScopeType(),body.expectedScopeId())));}
 private static java.time.Instant requiredExpiry(java.time.Instant value){if(value==null)throw new IllegalArgumentException("Explicit reservation expiry required");return value;}
 private static NativeDemoUsageConfirmation.Expected expected(Object actor,Object type,Object scope){return new NativeDemoUsageConfirmation.Expected(positive(actor),text(type,16),scope==null?null:positive(scope));}
 @PostMapping("/prepare/{verb:create|update|delete|bulk-delete|generate}") public NativeDemoUsageConfirmation.Prepared prepare(@PathVariable("verb") String verb,@RequestBody Prepare body){String type=text(body.expectedScopeType(),16);String scope=body.expectedScopeId()==null?null:positive(body.expectedScopeId());return confirmations.prepare(new NativeDemoUsageConfirmation.Intent(uuid(body.commandId()),verb,Objects.requireNonNull(body.input()),new NativeDemoUsageConfirmation.Expected(positive(body.expectedActorId()),type,scope)));}
 @PostMapping("/commit/{verb:create|update|delete|bulk-delete|generate}") public ResponseEntity<NativeDemoUsageConfirmation.Committed> commit(@PathVariable("verb") String verb,@RequestBody Commit body){var result=confirmations.commit(verb,new NativeDemoUsageConfirmation.Commit(uuid(body.previewId()),uuid(body.commandId())));return result.generation()!=null?ResponseEntity.accepted().body(result):ResponseEntity.ok(result);}
 @GetMapping("/commands/{verb:create|update}/{commandId}/result") public NativeDemoUsageConfirmation.Result result(@PathVariable("verb") String verb,@PathVariable("commandId") String commandId){return confirmations.result(verb,uuid(commandId));}
 @GetMapping public NativeDemoUsageCommands.Page list(HttpServletRequest request){return list(request,false);}
 @GetMapping("/edit-candidates") public NativeDemoUsageCommands.Page editCandidates(HttpServletRequest request){return list(request,true);}
 private NativeDemoUsageCommands.Page list(HttpServletRequest request,boolean editCandidates){
  var parameters=request.getParameterMap();
  var allowed=new HashSet<>(Set.of("page","size","productCode","status","documentStatus","startDate","endDate"));
  if(!editCandidates)allowed.add("purpose");
  if(!allowed.containsAll(parameters.keySet()))throw new InvalidQuery("Unknown native demo query field");
  for(var value:parameters.values())if(value.length!=1)throw new InvalidQuery("Duplicate native demo query field");
  var filters=new LinkedHashMap<String,Object>();
  for(String key:List.of("productCode","status","documentStatus","startDate","endDate")){
   String value=request.getParameter(key);if(value!=null){
    if ("documentStatus".equals(key)) {
     try { com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Status.valueOf(value); }
     catch (IllegalArgumentException invalid) { throw new InvalidQuery("Unknown document status"); }
    }
    filters.put(key,value);
   }
  }
  int page,size;
  try{page=queryInteger(request.getParameter("page"),0,0,100000);size=queryInteger(request.getParameter("size"),10,1,100);}
  catch(IllegalArgumentException invalid){throw new InvalidQuery(invalid.getMessage());}
  if(editCandidates)return commands.editCandidates(filters,page,size);
  String purpose=request.getParameter("purpose");
  if(purpose==null||"view".equals(purpose))return commands.list(filters,page,size);
  if("edit".equals(purpose))return commands.listForEdit(filters,page,size);
  throw new InvalidQuery("Unknown list purpose");
 }
 @ExceptionHandler(NativeDemoUsageCommands.InvalidGenerationInput.class)
 public ResponseEntity<org.springframework.http.ProblemDetail> invalidGeneration(NativeDemoUsageCommands.InvalidGenerationInput invalid){
  return ResponseEntity.badRequest().body(org.springframework.http.ProblemDetail.forStatusAndDetail(
    org.springframework.http.HttpStatus.BAD_REQUEST,invalid.getMessage()));
 }
 @ExceptionHandler(InvalidQuery.class)
 public ResponseEntity<org.springframework.http.ProblemDetail> invalidQuery(InvalidQuery invalid){
  return ResponseEntity.badRequest().body(org.springframework.http.ProblemDetail.forStatusAndDetail(
    org.springframework.http.HttpStatus.BAD_REQUEST,invalid.getMessage()));
 }
 private static final class InvalidQuery extends RuntimeException{
  InvalidQuery(String message){super(message);}
 }
 @GetMapping("/{id:[1-9][0-9]*}") public ResponseEntity<?> read(
     @PathVariable("id") String id, HttpServletRequest request) {
  positive(id);
  String[] instances = request.getParameterValues("approvalInstanceId");
  if (instances == null) return commands.read(id).map(ResponseEntity::ok).orElseGet(()->ResponseEntity.notFound().build());
  if (instances.length != 1 || !instances[0].matches("[A-Za-z0-9_-]{1,64}")) {
   throw new InvalidQuery("Invalid approval instance identifier");
  }
  return commands.approvalDiagram(id,instances[0]).map(ResponseEntity::ok).orElseGet(()->ResponseEntity.notFound().build());
 }
 @GetMapping("/{id:[1-9][0-9]*}/edit") public ResponseEntity<NativeDemoUsageCommands.Row> readForEdit(@PathVariable("id") String id){positive(id);return commands.readForEdit(id).map(ResponseEntity::ok).orElseGet(()->ResponseEntity.notFound().build());}
 @GetMapping("/generate/{jobId}") public NativeDemoUsageCommands.GenerationSubmitted generationStatus(@PathVariable("jobId") String jobId){return commands.generationStatus(uuid(jobId));}
 private static UUID uuid(Object raw){if(!(raw instanceof String value)||!value.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))throw new IllegalArgumentException("Canonical string command UUID required");return UUID.fromString(value);}
 private static String positive(Object raw){if(!(raw instanceof String value)||!value.matches("[1-9][0-9]*")||Long.parseLong(value)<1)throw new IllegalArgumentException("Canonical positive string required");return value;}
 private static String text(Object raw,int maximum){if(!(raw instanceof String value)||value.isBlank()||value.length()>maximum)throw new IllegalArgumentException("Bounded typed native text required");return value;}
 private static LocalDate date(Object raw){String value=text(raw,10);LocalDate date=LocalDate.parse(value);if(!date.toString().equals(value))throw new IllegalArgumentException("Canonical native date required");return date;}
 private static int integer(Object raw,int minimum,int maximum){if(!(raw instanceof Byte||raw instanceof Short||raw instanceof Integer||raw instanceof Long||raw instanceof BigInteger))throw new IllegalArgumentException("Exact native integer required");long value;try{value=new BigInteger(raw.toString()).longValueExact();}catch(ArithmeticException failure){throw new IllegalArgumentException("Bounded native integer required",failure);}if(value<minimum||value>maximum)throw new IllegalArgumentException("Bounded native integer required");return (int)value;}
 private static int queryInteger(String value,int fallback,int minimum,int maximum){if(value==null)return fallback;if(!value.matches("0|[1-9][0-9]*"))throw new IllegalArgumentException("Canonical native page required");return integer(new BigInteger(value),minimum,maximum);}
}
