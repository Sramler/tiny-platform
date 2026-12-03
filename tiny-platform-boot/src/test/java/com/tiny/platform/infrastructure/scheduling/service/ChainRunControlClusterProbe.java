package com.tiny.platform.infrastructure.scheduling.service;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import liquibase.integration.spring.SpringLiquibase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/** Executable isolated-cluster probe. Credentials are injected into dedicated short-lived Pods. */
public final class ChainRunControlClusterProbe {
    private ChainRunControlClusterProbe() { }

    public static void main(String[] args) throws Exception {
        var source = new DriverManagerDataSource(System.getenv("PROBE_URL"),
                System.getenv("PROBE_USER"), System.getenv("PROBE_PASSWORD"));
        var jdbc = new JdbcTemplate(source);
        var manager = new DataSourceTransactionManager(source);
        var tx = new TransactionTemplate(manager);
        var service = new ChainRunControlService(jdbc, manager);
        String operation = args[0];
        switch (operation) {
            case "migrate" -> {
                var liquibase = new SpringLiquibase();
                liquibase.setDataSource(source);
                liquibase.setChangeLog("classpath:db/changelog/db.changelog-master.yaml");
                liquibase.afterPropertiesSet();
                check(jdbc.queryForObject("SELECT COUNT(*) FROM menu WHERE component IN ('/views/scheduling/Dag.vue','/views/scheduling/DagHistory.vue','/views/scheduling/DagDetail.vue')", Long.class) == 0,
                        "persisted menu components must use canonical Chain pages");
            }
            case "fixture" -> {
                jdbc.update("INSERT INTO scheduling_chain_run(id,chain_id,chain_version_id,run_no,tenant_id,status) VALUES(9000001,9000001,9000001,'control-probe',NULL,'RUNNING')");
                jdbc.update("INSERT INTO scheduling_task_instance(id,task_id,chain_run_id,chain_id,chain_version_id,tenant_id,node_code,node_type,status,attempt_no,execution_active) VALUES(9000001,9000001,9000001,9000001,9000001,NULL,'a','TASK','RUNNING',1,TRUE)");
            }
            case "pause" -> tx.executeWithoutResult(status -> {
                var accepted = service.command(9000001L, null,
                        new ChainRunControlService.Request(UUID.fromString("b3dfc4f3-655d-40b4-aaf2-d6302b82aee2"),
                                ChainRunControlService.Action.PAUSE, 0, "cluster drain probe"), "probe");
                check("PAUSING".equals(accepted.phase()), "must wait for running task");
            });
            case "blocked" -> tx.executeWithoutResult(status -> {
                check(!service.lockAndAllowDispatch(9000001L, null), "other node must see barrier");
                check(service.lockAndAllowDispatch(null, null), "standalone work unaffected");
            });
            case "exit" -> {
                jdbc.update("UPDATE scheduling_task_instance SET execution_active=FALSE,status='SUCCESS' WHERE id=9000001");
                service.confirmDrainedRuns();
                check("PAUSED".equals(service.status(9000001L, null).phase()), "must confirm drained");
            }
            case "resume" -> tx.executeWithoutResult(status -> {
                var current = service.status(9000001L, null);
                service.command(9000001L, null, new ChainRunControlService.Request(UUID.randomUUID(),
                        ChainRunControlService.Action.RESUME, current.version(), "resume probe"), "probe");
                check(service.lockAndAllowDispatch(9000001L, null), "dispatch resumes");
                check("SUCCESS".equals(jdbc.queryForObject("SELECT status FROM scheduling_task_instance WHERE id=9000001", String.class)),
                        "successful node must not rerun");
            });
            case "tenant-deny" -> {
                boolean rejected = false;
                try {
                    service.status(9000001L, 999L);
                } catch (com.tiny.platform.infrastructure.scheduling.exception.SchedulingException expected) {
                    rejected = true;
                }
                check(rejected, "cross tenant read rejected");
            }
            case "stale-snapshot" -> tx.executeWithoutResult(status -> {
                // Open a REPEATABLE READ snapshot before another connection commits PAUSE.
                var before = service.status(9000001L, null);
                CompletableFuture.runAsync(() -> new TransactionTemplate(manager).executeWithoutResult(other ->
                        service.command(9000001L, null, new ChainRunControlService.Request(UUID.randomUUID(),
                                ChainRunControlService.Action.PAUSE, before.version(), "snapshot race"), "probe"))).join();
                check(!service.lockAndAllowDispatch(9000001L, null), "old transaction snapshot must not bypass pause");
            });
            default -> throw new IllegalArgumentException("Unknown probe operation");
        }
        System.out.println("PASS " + operation);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
