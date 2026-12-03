package com.tiny.platform.infrastructure.scheduling.service;

import jakarta.annotation.PreDestroy;
import org.quartz.Scheduler;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Shared-DB infrastructure telemetry, platform-only; never used as execution ownership evidence. */
@Component
@ConditionalOnProperty(prefix="tiny.scheduling", name="enabled", havingValue="true", matchIfMissing=true)
public class SchedulingRuntimeReporter {
    private final String applicationId = "app-" + UUID.randomUUID();
    private final Map<String, String> process = processIdentity();
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TaskWorkerService worker;
    private final TaskScheduleScanner scanner;
    private final TaskExecutorRegistry registry;
    private final ObjectProvider<Scheduler> schedulers;
    private boolean stopped;

    public SchedulingRuntimeReporter(JdbcTemplate jdbc, ObjectMapper mapper, TaskWorkerService worker,
            TaskScheduleScanner scanner, TaskExecutorRegistry registry, ObjectProvider<Scheduler> schedulers) {
        this.jdbc=jdbc; this.mapper=mapper; this.worker=worker; this.scanner=scanner;
        this.registry=registry; this.schedulers=schedulers;
    }

    @Scheduled(fixedDelay=5000, initialDelay=5000)
    public synchronized void report() {
        if (stopped) return;
        var execution = worker.runtimeSnapshot();
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("process", process);
        snapshot.put("worker", execution);
        snapshot.put("scanner", scanner.runtimeSnapshot());
        snapshot.put("capabilities", Boolean.TRUE.equals(execution.get("enabled")) ? registry.routingCapabilities() : Map.of());
        try {
            Scheduler scheduler = schedulers.getIfAvailable();
            snapshot.put("quartz", scheduler == null ? Map.of("state", "UNAVAILABLE") : Map.of(
                    "instanceId", scheduler.getSchedulerInstanceId(), "name", scheduler.getSchedulerName(),
                    "state", scheduler.isShutdown() ? "STOPPED" : scheduler.isInStandbyMode() ? "STANDBY" : scheduler.isStarted() ? "STARTED" : "STOPPED"));
        } catch (org.quartz.SchedulerException e) {
            snapshot.put("quartz", Map.of("state", "UNKNOWN"));
        }
        jdbc.update("""
                INSERT INTO scheduling_runtime_node(application_id,worker_id,snapshot,heartbeat_at)
                VALUES (?,?,?,CURRENT_TIMESTAMP(6)) ON DUPLICATE KEY UPDATE
                snapshot=VALUES(snapshot),heartbeat_at=CURRENT_TIMESTAMP(6)
                """, applicationId, execution.get("workerId"), mapper.writeValueAsString(snapshot));
        // Telemetry has no execution authority; remove only old samples, not Worker registrations/locks.
        jdbc.update("DELETE FROM scheduling_runtime_node WHERE heartbeat_at < TIMESTAMPADD(DAY,-1,CURRENT_TIMESTAMP(6))");
    }

    @PreDestroy
    public synchronized void close() {
        stopped=true;
        jdbc.update("DELETE FROM scheduling_runtime_node WHERE application_id=?",applicationId);
    }

    /** Capture once; PID is meaningful only together with host and JVM start time. */
    static Map<String, String> processIdentity() {
        String host;
        try { host = java.net.InetAddress.getLocalHost().getHostName(); }
        catch (java.net.UnknownHostException e) { host = "未知主机"; }
        return Map.of("hostName", host, "pid", Long.toString(ProcessHandle.current().pid()),
                "startedAt", java.time.Instant.ofEpochMilli(
                        java.lang.management.ManagementFactory.getRuntimeMXBean().getStartTime()).toString());
    }
}
