package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.tracing.TaskTrace;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

/** Polls only proof-bearing native work. Recovery keeps original deadlines and fenced monotonically increasing leases. */
final class NativeExportLifecycle {
    record PendingJob(UUID id, String originTraceparent) {}

    private static final int DISPATCH_BATCH_SIZE = 2;
    @Autowired(required = false)
    private Tracer tracer;
    private final JdbcTemplate jdbc;private final NativeExportWorker worker;private final NativeExportRetention retention;
    private final NativeExportFiles files;private final Executor executor;private final Clock clock;private final ZoneId zone;
    private final Set<UUID> inFlight=ConcurrentHashMap.newKeySet();
    NativeExportLifecycle(DataSource source,NativeExportWorker worker,NativeExportRetention retention,NativeExportFiles files,Executor executor,Clock clock,ZoneId zone){this.files=files;this.jdbc=new JdbcTemplate(source);this.worker=worker;this.retention=retention;this.executor=executor;this.clock=clock;this.zone=zone;}
    @Scheduled(fixedDelayString="${tiny.export.native.poll-delay-ms:2000}")
    public void poll(){
        LocalDateTime now=LocalDateTime.ofInstant(clock.instant(),zone);
        // A task accepted by the local executor can still be PENDING until it claims its lease.
        // Leave room to scan past those rows without increasing the per-poll dispatch budget.
        int scanLimit = DISPATCH_BATCH_SIZE + inFlight.size();
        var jobs = jdbc.query("SELECT id,origin_traceparent FROM pbac_export_job WHERE delegation_id IS NOT NULL AND authority_until>? AND expires_at>? AND status='PENDING' AND JSON_UNQUOTE(JSON_EXTRACT(execution_document,'$.mode'))='ASYNC' AND "
                + NativeExportPhaseDiagnostics.Phase.DISPATCH.due() + " ORDER BY expires_at,id LIMIT ?",
            (rs, n) -> new PendingJob(UUID.fromString(rs.getString(1)), rs.getString(2)), now, now, now, scanLimit);
        int dispatched = 0;
        for (PendingJob job : jobs) {
            if (!inFlight.add(job.id())) continue;
            try {
                executor.execute(() -> execute(job));
            } catch (RejectedExecutionException busy) {
                inFlight.remove(job.id());
                return;
            }
            if (++dispatched == DISPATCH_BATCH_SIZE) return;
        }
    }
    private void execute(PendingJob job) {
        Span span = null;
        try {
            if (tracer != null) {
                span = TaskTrace.execution(tracer, job.originTraceparent())
                        .name("export.job.execute").tag("export.job.id", job.id().toString()).start();
            }
            try (var scope = span == null ? null : tracer.withSpan(span)) {
                worker.executeDispatched(job.id());
            }
        } catch (Exception failure) {
            if (span != null) span.error(failure);
            // Worker records failures against the original delegation and lease.
        } finally {
            inFlight.remove(job.id());
            if (span != null) span.end();
        }
    }

    @Scheduled(fixedDelayString="${tiny.export.native.retention-delay-ms:60000}")
    public void expire(){retention.expire();try{files.reapStale(clock);}catch(java.io.IOException rejected){throw new IllegalStateException("Controlled native private staging cleanup rejected",rejected);}}
}
