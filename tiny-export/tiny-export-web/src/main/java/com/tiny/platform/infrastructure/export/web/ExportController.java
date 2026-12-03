package com.tiny.platform.infrastructure.export.web;

import com.tiny.platform.infrastructure.export.core.NativeExportCommands;
import com.tiny.platform.infrastructure.export.core.NativeExportRequest;
import com.tiny.platform.infrastructure.export.core.NativeExportConfirmation;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** Native submission and durable response evidence. Authentication/scope admission is connected in the real security chain. */
@RestController
@RequestMapping("/export")
public final class ExportController {
    private final NativeExportConfirmation confirmation;private final NativeExportCommands commands;private final Executor responses;private final ScheduledExecutorService timers;private final Clock clock;
    public ExportController(NativeExportConfirmation confirmation,NativeExportCommands commands,@Qualifier("nativeExportResponseExecutor")Executor responses,@Qualifier("nativeExportOutputTimers")ScheduledExecutorService timers,@Qualifier("nativeCredentialClock")Clock clock){this.confirmation=Objects.requireNonNull(confirmation);this.commands=Objects.requireNonNull(commands);this.responses=Objects.requireNonNull(responses);this.timers=Objects.requireNonNull(timers);this.clock=Objects.requireNonNull(clock);}
    @PostMapping("/prepare/sync")
    public ResponseEntity<Map<String,Object>> prepareSync(@RequestBody Map<String,Object> document){return prepare(document,NativeExportCommands.Mode.SYNC);}
    @PostMapping("/prepare/async")
    public ResponseEntity<Map<String,Object>> prepareAsync(@RequestBody Map<String,Object> document){return prepare(document,NativeExportCommands.Mode.ASYNC);}
    private ResponseEntity<Map<String,Object>> prepare(Map<String,Object> document,NativeExportCommands.Mode mode){
        var prepared=confirmation.prepare(intent(document,mode));
        var body=new LinkedHashMap<String,Object>();body.put("previewId",prepared.previewId().toString());body.put("commandId",prepared.commandId().toString());body.put("mode",prepared.mode().name());body.put("inputHash",prepared.inputHash());body.put("sourceHash",prepared.sourceHash());body.put("releaseEpoch",prepared.releaseEpoch());body.put("expiresAt",prepared.expiresAt().toString());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
    @PostMapping("/sync")
    public void sync(@RequestBody Map<String,Object> document,HttpServletRequest request,HttpServletResponse response){immediate(document,NativeExportCommands.Mode.SYNC,request,response);}
    @PostMapping("/async")
    public ResponseEntity<Map<String,Object>> async(@RequestBody Map<String,Object> document){
        var submitted=confirmation.commit(NativeExportCommands.Mode.ASYNC,commit(document));
        String route=submitted.scopeType().equals("PLATFORM")?"/platform/export/tasks/":"/sys/export/tasks/";
        var body=new LinkedHashMap<String,Object>();body.put("taskId",submitted.jobId().toString());body.put("scopeType",submitted.scopeType());body.put("scopeId",submitted.scopeId()==null?null:submitted.scopeId().toString());body.put("subjectId",Long.toString(submitted.subjectId()));body.put("status",submitted.status());body.put("authorityUntil",submitted.authorityUntil().toString());
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).location(URI.create(route+submitted.jobId())).body(body);
    }
    @GetMapping("/task/{taskId}/download")
    public void download(@PathVariable("taskId") String taskId,HttpServletRequest request,HttpServletResponse response){
        UUID id=UUID.fromString(taskId);if(!id.toString().equals(taskId))throw new IllegalArgumentException("Canonical native task identity required");
        var certificate=commands.prepareDownload(id);AsyncContext async=request.startAsync();scheduleResponse(async,response,certificate);
    }
    private void immediate(Map<String,Object> document,NativeExportCommands.Mode mode,HttpServletRequest request,HttpServletResponse response){
        // Request-thread capture commits the immutable original actor/factors/scope before asynchronous handoff.
        var submitted=confirmation.commit(mode,commit(document));AsyncContext async=request.startAsync();
        long until=Duration.between(clock.instant(),submitted.authorityUntil()).toMillis();if(until<=0){response.setStatus(403);async.complete();return;}async.setTimeout(until);
        AtomicBoolean finished=new AtomicBoolean();
        FutureTask<Void> work=new FutureTask<>(()->{
            try{if(finished.get())return;commands.execute(submitted.jobId());if(finished.get())return;var certificate=commands.prepareSubmittedDownload(submitted.jobId());transfer(async,response,certificate);}
            catch(Exception failure){reject(async,response,finished,failure);}
        },null);async.addListener(failureListener(finished,work));
        try{responses.execute(work);}catch(RejectedExecutionException overloaded){work.cancel(false);reject(async,response,finished,overloaded);}
    }
    private void scheduleResponse(AsyncContext async,HttpServletResponse response,NativeExportCommands.Download certificate){
        long until=Duration.between(clock.instant(),certificate.authorityUntil()).toMillis();if(until<=0){response.setStatus(403);response.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");async.complete();return;}async.setTimeout(Math.min(until,60_000));
        AtomicBoolean finished=new AtomicBoolean();FutureTask<Void> work=new FutureTask<>(()->{try{if(!finished.get())transfer(async,response,certificate);}catch(Exception failure){reject(async,response,finished,failure);}},null);async.addListener(failureListener(finished,work));
        try{responses.execute(work);}catch(RejectedExecutionException overloaded){work.cancel(false);reject(async,response,finished,overloaded);}
    }
    private void transfer(AsyncContext async,HttpServletResponse response,NativeExportCommands.Download certificate)throws Exception {
        if(!clock.instant().isBefore(certificate.authorityUntil()))throw new IllegalStateException("Original output certificate expired");
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");response.setContentLengthLong(certificate.bytes());
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(certificate.fileName(),StandardCharsets.UTF_8).build().toString());response.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");response.setHeader("X-Content-Type-Options","nosniff");
        var output=new ServletNativeExportOutput(async,response.getOutputStream(),clock,certificate.authorityUntil(),timers);commands.transfer(certificate,output);
    }
    private static NativeExportConfirmation.Intent intent(Map<String,Object> document,NativeExportCommands.Mode mode){
        if(document==null||!document.keySet().equals(Set.of("commandId","request","expectedActorId","expectedScopeType","expectedScopeId"))||!(document.get("request") instanceof Map<?,?> raw)||!(document.get("expectedActorId") instanceof String actor)||!(document.get("expectedScopeType") instanceof String scope)||document.get("expectedScopeId")!=null&&!(document.get("expectedScopeId") instanceof String))throw new IllegalArgumentException("Exact native export preparation envelope required");
        if(raw.keySet().stream().anyMatch(key->!(key instanceof String)))throw new IllegalArgumentException("Exact export request keys required");
        var request=new LinkedHashMap<String,Object>();for(var entry:raw.entrySet())request.put((String)entry.getKey(),entry.getValue());
        return new NativeExportConfirmation.Intent(uuid(document.get("commandId")),mode,NativeExportRequest.fromDocument(request),new NativeExportConfirmation.Expected(actor,scope,(String)document.get("expectedScopeId")));
    }
    private static NativeExportConfirmation.Commit commit(Map<String,Object> document){
        if(document==null||!document.keySet().equals(Set.of("previewId","commandId")))throw new IllegalArgumentException("Only immutable preview and command identities may be committed");
        return new NativeExportConfirmation.Commit(uuid(document.get("previewId")),uuid(document.get("commandId")));
    }
    private static UUID uuid(Object value){if(!(value instanceof String text))throw new IllegalArgumentException("Canonical command identity required");UUID id=UUID.fromString(text);if(!id.toString().equals(text))throw new IllegalArgumentException("Canonical command identity required");return id;}
    private static AsyncListener failureListener(AtomicBoolean finished,Future<?> work){return new AsyncListener(){
        private void stop(){finished.set(true);work.cancel(true);}
        public void onComplete(AsyncEvent event){stop();}
        public void onTimeout(AsyncEvent event){stop();try{event.getAsyncContext().complete();}catch(IllegalStateException ignored){}}
        public void onError(AsyncEvent event){stop();}
        public void onStartAsync(AsyncEvent event){stop();}
    };}
    private static void reject(AsyncContext async,HttpServletResponse response,AtomicBoolean finished,Exception failure){if(finished.compareAndSet(false,true)){if(!response.isCommitted()){response.reset();response.setStatus(failure instanceof RejectedExecutionException?429:failure instanceof com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected?401:failure instanceof org.springframework.security.access.AccessDeniedException||failure instanceof com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected?403:500);response.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");}try{async.complete();}catch(IllegalStateException ignored){}}}
}
