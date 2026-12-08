package com.tiny.platform.infrastructure.export.web;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import com.tiny.platform.infrastructure.export.core.NativeExportCommands;
import com.tiny.platform.infrastructure.export.core.NativeExportCapacityExceeded;
import com.tiny.platform.infrastructure.export.core.NativeExportRequest;
import com.tiny.platform.infrastructure.export.core.NativeExportRetentionCapacityExceeded;
import com.tiny.platform.infrastructure.export.core.NativeExportConfirmation;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** Native submission and durable response evidence. Authentication/scope admission is connected in the real security chain. */
@RestController
@RequestMapping("/export")
public final class ExportController {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(ExportController.class);

    private static final tools.jackson.databind.ObjectWriter PROBLEM_WRITER =
            tools.jackson.databind.json.JsonMapper.builder().build().writerFor(Map.class);

    private static Map<String, Object> capacityProblem(NativeExportCapacityExceeded failure) {
        String detail = String.format(Locale.ROOT,
                "本次导出最多支持 %,d 行、%,d 个数据单元格，请缩小导出范围后重试。",
                failure.maxRows(), failure.maxValueCells());
        return Map.of("type", "about:blank", "title", "Unprocessable Content", "status", 422,
                "detail", detail, "error", "export_capacity_exceeded",
                "maxTotalRows", failure.maxRows(), "maxValueCells", failure.maxValueCells());
    }

    @ExceptionHandler(NativeExportCapacityExceeded.class)
    public ResponseEntity<Map<String, Object>> capacityExceeded(NativeExportCapacityExceeded failure) {
        return ResponseEntity.status(422).cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(capacityProblem(failure));
    }
    private static Map<String, Object> retentionCapacityProblem(NativeExportRetentionCapacityExceeded failure) {
        return Map.of("type", "about:blank", "title", "Too Many Requests", "status", 429,
                "detail", failure.getMessage(), "error", "export_retention_capacity_exhausted");
    }

    @ExceptionHandler(NativeExportRetentionCapacityExceeded.class)
    public ResponseEntity<Map<String, Object>> retentionCapacityExceeded(NativeExportRetentionCapacityExceeded failure) {
        return ResponseEntity.status(429).cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(retentionCapacityProblem(failure));
    }

    @ExceptionHandler(DelegationAuthority.ProofBudgetExceeded.class)
    public ResponseEntity<ProblemDetail> proofBudgetExceeded(DelegationAuthority.ProofBudgetExceeded failure) {
        LoggerFactory.getLogger(ExportController.class).warn(failure.getMessage());
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "导出授权凭证超出系统容量，请联系管理员处理。");
        problem.setProperty("error", "export_delegation_proof_too_large");
        String traceId = MDC.get("traceId");
        if (traceId != null && !traceId.isBlank()) {
            problem.setProperty("traceId", traceId);
        }
        return ResponseEntity.internalServerError().cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem);
    }

    private final NativeExportConfirmation confirmation;private final NativeExportCommands commands;private final Executor responses;private final ScheduledExecutorService timers;private final Clock clock;
    public ExportController(NativeExportConfirmation confirmation,NativeExportCommands commands,@Qualifier("nativeExportResponseExecutor")Executor responses,@Qualifier("nativeExportOutputTimers")ScheduledExecutorService timers,@Qualifier("nativeCredentialClock")Clock clock){this.confirmation=Objects.requireNonNull(confirmation);this.commands=Objects.requireNonNull(commands);this.responses=Objects.requireNonNull(responses);this.timers=Objects.requireNonNull(timers);this.clock=Objects.requireNonNull(clock);}
    @PostMapping("/prepare/sync")
    public ResponseEntity<Map<String,Object>> prepareSync(@RequestBody Map<String,Object> document){
        return preparedResponse(confirmation.prepare(intent(document, NativeExportCommands.Mode.SYNC)));
    }
    @PostMapping("/prepare/async")
    public ResponseEntity<Map<String,Object>> prepareAsync(@RequestBody Map<String,Object> document){
        if (document.containsKey("delivery")) {
            if (!"AUTO".equals(document.get("delivery"))) {
                throw BusinessException.validationError("delivery 仅支持 AUTO");
            }
            var envelope = new LinkedHashMap<>(document);
            envelope.remove("delivery");
            return preparedResponse(confirmation.prepareAuto(intent(envelope, NativeExportCommands.Mode.ASYNC)));
        }
        return preparedResponse(confirmation.prepare(intent(document, NativeExportCommands.Mode.ASYNC)));
    }
    private ResponseEntity<Map<String,Object>> preparedResponse(NativeExportConfirmation.Prepared prepared){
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
    public void download(@PathVariable("taskId") String taskId, HttpServletRequest request, HttpServletResponse response) {
        UUID id = UUID.fromString(taskId);
        if (!id.toString().equals(taskId)) throw new IllegalArgumentException("Canonical native task identity required");
        var certificate = commands.prepareDownload(id);
        var delivery = new Delivery(id, certificate, false);
        long remaining = Duration.between(clock.instant(), certificate.authorityUntil()).toMillis();
        startDelivery(request, response, delivery, Math.min(remaining, 60_000));
    }

    private void immediate(Map<String,Object> document, NativeExportCommands.Mode mode,
                           HttpServletRequest request, HttpServletResponse response) {
        // Capture the immutable actor/factors/scope before the asynchronous handoff.
        var submitted = confirmation.commit(mode, commit(document));
        var delivery = new Delivery(submitted.jobId(), null, true);
        startDelivery(request, response, delivery, Duration.between(clock.instant(), submitted.authorityUntil()).toMillis());
    }

    private void startDelivery(HttpServletRequest request, HttpServletResponse response, Delivery delivery, long timeout) {
        if (timeout <= 0) {
            response.setStatus(403);
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            delivery.settle(false);
            return;
        }
        AsyncContext async;
        try {
            async = request.startAsync();
        } catch (RuntimeException failure) {
            delivery.settle(false);
            throw failure;
        }
        delivery.work = new FutureTask<>(() -> {
            try {
                if (delivery.settled.get()) return null;
                if (delivery.synchronous) {
                    commands.execute(delivery.jobId);
                    if (delivery.settled.get()) return null;
                    delivery.certificate = commands.prepareSubmittedDownload(delivery.jobId);
                }
                if (!delivery.settled.get()) transfer(async, response, delivery);
            } catch (Exception failure) {
                if (delivery.settle(false)) reject(async, response, failure);
            }
            return null;
        });
        try {
            async.setTimeout(timeout);
            async.addListener(delivery);
            responses.execute(delivery.work);
        } catch (RuntimeException launchFailure) {
            delivery.work.cancel(false);
            if (delivery.settle(false)) reject(async, response, launchFailure);
        }
    }

    private void transfer(AsyncContext async, HttpServletResponse response, Delivery delivery) throws Exception {
        var certificate = delivery.certificate;
        if (!clock.instant().isBefore(certificate.authorityUntil())) throw new IllegalStateException("Original output certificate expired");
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setContentLengthLong(certificate.bytes());
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(certificate.fileName(), StandardCharsets.UTF_8).build().toString());
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        var output = new ServletNativeExportOutput(async, response.getOutputStream(), clock, certificate.authorityUntil(),
                timers, () -> delivery.verifiedFinish = true);
        long started = System.nanoTime();
        try {
            commands.transfer(certificate, output);
            LOG.info("Native export response completed job={} bytes={} durationMs={}",
                    certificate.jobId(), output.writtenBytes(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        } catch (Exception failure) {
            LOG.warn("Native export response interrupted job={} bytes={} expectedBytes={} committed={} durationMs={} error={} cause={}",
                    certificate.jobId(), output.writtenBytes(), certificate.bytes(), response.isCommitted(),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), failure.getClass().getSimpleName(),
                    failure.getCause() == null ? "-" : failure.getCause().getClass().getSimpleName());
            throw failure;
        }
    }

    private final class Delivery implements AsyncListener {
        private final UUID jobId;
        private final boolean synchronous;
        private final AtomicBoolean settled = new AtomicBoolean();
        private volatile NativeExportCommands.Download certificate;
        private volatile boolean verifiedFinish;
        private FutureTask<Void> work;

        private Delivery(UUID jobId, NativeExportCommands.Download certificate, boolean synchronous) {
            this.jobId = jobId;
            this.certificate = certificate;
            this.synchronous = synchronous;
        }

        private boolean settle(boolean delivered) {
            if (!settled.compareAndSet(false, true)) return false;
            recordOutcome(delivered);
            return true;
        }

        private void recordOutcome(boolean delivered) {
            var current = certificate;
            try {
                commands.finishDelivery(jobId, current == null ? null : current.certificateId(), synchronous, delivered);
            } catch (RuntimeException failure) {
                LOG.warn("Native export delivery outcome persistence failed job={} delivered={}", jobId, delivered, failure);
            }
        }

        private void stop() {
            if (settled.compareAndSet(false, true)) {
                work.cancel(true);
                recordOutcome(false);
            }
        }

        @Override public void onComplete(AsyncEvent event) { settle(verifiedFinish); }
        @Override public void onTimeout(AsyncEvent event) {
            stop();
            try { event.getAsyncContext().complete(); } catch (IllegalStateException ignored) { }
        }
        @Override public void onError(AsyncEvent event) { stop(); }
        @Override public void onStartAsync(AsyncEvent event) { stop(); }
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
    private static void reject(AsyncContext async, HttpServletResponse response, Exception failure) {
        try {
            if (response.isCommitted()) return;
            response.reset();
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            if (failure instanceof NativeExportCapacityExceeded capacity) {
                response.setStatus(422);
                response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                response.getOutputStream().write(PROBLEM_WRITER.writeValueAsBytes(capacityProblem(capacity)));
            } else if (failure instanceof NativeExportRetentionCapacityExceeded capacity) {
                response.setStatus(429);
                response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                response.getOutputStream().write(PROBLEM_WRITER.writeValueAsBytes(retentionCapacityProblem(capacity)));
            } else {
                response.setStatus(failure instanceof RejectedExecutionException ? 429
                        : failure instanceof com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected ? 401
                        : failure instanceof org.springframework.security.access.AccessDeniedException
                          || failure instanceof com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected ? 403 : 500);
            }
        } catch (java.io.IOException disconnected) {
            // The response destination is no longer writable.
        } finally {
            try { async.complete(); } catch (IllegalStateException alreadyCompleted) { }
        }
    }
}
