package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.security.SchedulingErrorSanitizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import java.util.*;

/** Structured, bounded, tenant-bound log channel; never reads arbitrary filesystem paths. */
@Service
@ConditionalOnProperty(prefix="tiny.scheduling", name="enabled", havingValue="true", matchIfMissing=true)
public class SchedulingExecutionLogStore {
    private final JdbcTemplate jdbc;
    @Autowired(required = false)
    private Tracer tracer;
    public SchedulingExecutionLogStore(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    public static String sanitize(String message) {
        if(message==null) return "";
        String safe=message.replaceAll("(?i)([\\\"']?(?:callback[_-]?token|access[_-]?token|refresh[_-]?token|client[_-]?secret|api[_-]?key|token|secret|password|authorization|cookie)[\\\"']?\\s*[:=]\\s*)(\\\"[^\\\"]*\\\"|'[^']*'|[^\\r\\n,}]+)", "$1[REDACTED]")
                .replaceAll("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]+", "Bearer [REDACTED]");
        return SchedulingErrorSanitizer.sanitizeForLogResponse(safe);
    }
    public void append(Long instance, int attempt, Long tenant, String event, String message) {
        if (message == null || !event.matches("[A-Z_]{1,40}")) return;
        String safe=sanitize(message);
        if (safe == null) return;
        if (safe.length()>4000) safe=safe.substring(0,4000)+" [TRUNCATED]";
        // Diagnostic output must not change the business outcome. Missing/failed storage is logged, never credentials.
        try {
            jdbc.update("""
                INSERT INTO scheduling_execution_log(tenant_id,instance_id,attempt_no,event_code,message,trace_id)
                SELECT ?,?,?,?,?,? FROM DUAL WHERE EXISTS
                  (SELECT 1 FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ?)
                AND (SELECT COUNT(*) FROM scheduling_execution_log WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ?)< ?
                """,tenant,instance,attempt,event,safe,currentTraceId(),instance,tenant,instance,attempt,tenant,"OUTPUT".equals(event)?900:1000);
        } catch (RuntimeException failure) {
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("Execution log storage unavailable: instance={}, attempt={}, errorType={}",instance,attempt,failure.getClass().getSimpleName());
        }
    }
    private String currentTraceId() {
        var span = tracer == null ? null : tracer.currentSpan();
        return span == null ? null : span.context().traceId();
    }
    public List<Map<String,Object>> read(Long instance,int attempt,Long tenant,long after) {
        return jdbc.queryForList("""
            SELECT CAST(id AS CHAR) id, attempt_no attempt, event_code event, message, trace_id traceId, DATE_FORMAT(created_at,'%Y-%m-%dT%H:%i:%s.%f') time
            FROM scheduling_execution_log WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ? AND id>?
            ORDER BY id LIMIT 200
            """,instance,attempt,tenant,after);
    }

    /** 仅在上层完成任务实例的数据域校验后调用；按实例、尝试和租户再次限定执行账本。 */
    public Map<String,Object> handlerStatus(Long instance,int attempt,Long tenant) {
        var rows=jdbc.queryForList("""
            SELECT phase, error_code AS errorCode, remote_id AS remoteId
            FROM scheduling_handler_execution
            WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ?
            """,instance,attempt,tenant);
        if (rows.isEmpty()) return Map.of();
        var row=rows.getFirst();
        Map<String,Object> status=new LinkedHashMap<>();
        status.put("phase",row.get("phase"));
        status.put("errorCode",sanitize((String)row.get("errorCode")));
        status.put("remoteId",sanitize((String)row.get("remoteId")));
        return status;
    }
}
