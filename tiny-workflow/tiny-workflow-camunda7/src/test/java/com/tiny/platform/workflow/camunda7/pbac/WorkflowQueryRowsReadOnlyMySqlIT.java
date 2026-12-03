package com.tiny.platform.workflow.camunda7.pbac;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Explicit shared-dev, read-only SQL/lock smoke. No fixtures, DDL, business writes or endpoints.
 * RUN_WORKFLOW_QUERY_READ_ONLY_MYSQL_IT=1, DB_NAME=tiny_web, DB_SERVER_UUID and DB_PASSWORD
 * are mandatory; DB_HOST/DB_PORT/DB_USER default to 127.0.0.1/3306/root.
 * Each case owns a repeatable-read transaction and always rolls it back. Empty scopes pass
 * only syntax/count/zero-lock checks; their reports explicitly mark row-lock evidence absent.
 * This is not an endpoint authorization or UI acceptance test (technical predicate is TRUE).
 */
@EnabledIfEnvironmentVariable(named = "RUN_WORKFLOW_QUERY_READ_ONLY_MYSQL_IT", matches = "1")
class WorkflowQueryRowsReadOnlyMySqlIT {
    private record Declaration(String name, Class<?> executor, String field) {
        WorkflowQueryRows.Source source() throws ReflectiveOperationException {
            var declaration = executor.getDeclaredField(field);
            declaration.setAccessible(true);
            return (WorkflowQueryRows.Source) declaration.get(null);
        }
    }

    static Stream<Arguments> sources() {
        return Stream.of(
            new Declaration("task", WorkflowTaskQueryExecutor.class, "TABLE"),
            new Declaration("definition", WorkflowDefinitionQueryExecutor.class, "TABLE"),
            new Declaration("deployment", WorkflowDeploymentQueryExecutor.class, "TABLE"),
            new Declaration("instance", WorkflowInstanceQueryExecutor.class, "TABLE"),
            new Declaration("history-instance", WorkflowHistoryQueryExecutor.class, "INSTANCE_TABLE"),
            new Declaration("history-task", WorkflowHistoryQueryExecutor.class, "TASK_TABLE"))
            .flatMap(declaration -> Stream.of(Arguments.of(declaration, "TENANT", "1"),
                Arguments.of(declaration, "PLATFORM", null)));
    }

    @ParameterizedTest(name = "{0} / {1}") @MethodSource("sources")
    void productionSourceUsesCurrentPrimaryKeyLocksWithoutWritingData(Declaration declaration, String scope, String engineTenant)
            throws Exception {
        assertEquals("tiny_web", required("DB_NAME"), "This smoke is restricted to the explicitly selected local dev database");
        String expectedServer = required("DB_SERVER_UUID");
        String host = environment("DB_HOST", "127.0.0.1");
        assertTrue(Set.of("127.0.0.1", "localhost", "::1").contains(host), "Local dev host required");
        String port = environment("DB_PORT", "3306");
        assertTrue(port.matches("[0-9]{1,5}"));
        String address = host.equals("::1") ? "[::1]" : host;
        var dataSource = new DriverManagerDataSource("jdbc:mysql://" + address + ":" + port
            + "/tiny_web?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC",
            environment("DB_USER", "root"), required("DB_PASSWORD"));
        var jdbc = new NamedParameterJdbcTemplate(dataSource);
        jdbc.getJdbcTemplate().setQueryTimeout(5);
        var target = jdbc.queryForMap("SELECT DATABASE() AS database_name,@@server_uuid AS server_uuid", Map.of());
        assertEquals("tiny_web", target.get("database_name"));
        assertEquals(expectedServer, target.get("server_uuid"), "Database server identity drift");

        var transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setTimeout(15);
        var source = declaration.source();
        var report = new ArrayList<String>();
        report.add("source=" + declaration.name() + ", scope=" + scope + ", database=tiny_web, server=" + expectedServer);
        report.add("technical SQL/lock smoke only; policy predicate TRUE; all transactions rollback; no fixture writes");
        if (declaration.name().equals("definition")) {
            report.add("latest_definition is a snapshot-only action hint; no newer-definition locks are expected; start command revalidates current versions");
        }
        Long count;
        try {
            count = transaction.execute(status -> {
                try {
                    var values = new HashMap<String, Object>();
                    values.put("queryTenant", engineTenant);
                    var page = WorkflowQueryRows.read(jdbc, source, "TRUE", values, "w.ID_ ASC", 0, 1,
                        "w.ID_", (rs, row) -> rs.getString(1));
                    report.add("snapshot count=" + page.total() + ", returned=" + page.rows().size());
                    assertTrue(page.rows().size() <= 1);
                    assertEquals(page.total() == 0, page.rows().isEmpty());
                    // Inspect only this connection's locks; the query adds no business locks.
                    var locks = jdbc.queryForList("SELECT l.OBJECT_NAME,l.INDEX_NAME,l.LOCK_TYPE,l.LOCK_MODE,COUNT(*) AS lock_count "
                        + "FROM performance_schema.data_locks l JOIN performance_schema.threads th ON th.THREAD_ID=l.THREAD_ID "
                        + "WHERE th.PROCESSLIST_ID=CONNECTION_ID() AND l.OBJECT_SCHEMA=DATABASE() "
                        + "GROUP BY l.OBJECT_NAME,l.INDEX_NAME,l.LOCK_TYPE,l.LOCK_MODE", Map.of());
                    report.add("current connection lock footprint (no object IDs):");
                    locks.forEach(row -> report.add(row.toString()));
                    long recordLocks = locks.stream().filter(row -> "RECORD".equals(row.get("LOCK_TYPE")))
                        .mapToLong(row -> ((Number) row.get("lock_count")).longValue()).sum();
                    if (page.rows().isEmpty()) assertEquals(0, recordLocks, "Empty page must not lock business records");
                    else {
                        assertTrue(recordLocks > 0, "Current output must be protected by record locks");
                        assertTrue(recordLocks <= (source.joins().isEmpty() ? 1 : 2), "Unexpected locks outside selected row and its single related object: " + locks);
                        locks.stream().filter(row -> "RECORD".equals(row.get("LOCK_TYPE")))
                            .forEach(row -> assertEquals("PRIMARY", row.get("INDEX_NAME"), row.toString()));
                    }
                    values.put("workflowPageIds", page.rows().isEmpty()
                        ? List.of("workflow-readonly-mysql-absent-probe") : page.rows());
                    String sql = "SELECT w.ID_,w.*" + source.locked() + "TRUE ORDER BY w.ID_ ASC";
                    var plan = jdbc.queryForList("EXPLAIN FORMAT=TRADITIONAL " + sql, values);
                    report.add("EXPLAIN FORMAT=TRADITIONAL " + sql);
                    plan.forEach(row -> report.add(row.toString()));
                    if (page.rows().isEmpty()) {
                        report.add("EMPTY: current-row lock and mapper assertions NOT EXERCISED; syntax and plan only");
                    } else {
                        var base = plan.stream().filter(row -> source.alias().equals(row.get("table"))).toList();
                        assertFalse(base.isEmpty(), "Expected selected base table in EXPLAIN");
                        base.forEach(row -> {
                            assertEquals("PRIMARY", row.get("key"), row.toString());
                            assertTrue(Set.of("const", "eq_ref", "ref", "range").contains(row.get("type")), row.toString());
                        });
                    }
                    return page.total();
                } finally {
                    status.setRollbackOnly();
                }
            });
        } finally {
            Path directory = Path.of("target", "surefire-reports");
            Files.createDirectories(directory);
            Files.write(directory.resolve("workflow-query-readonly-" + declaration.name() + "-" + scope + ".txt"), report);
        }
        assertNotNull(count, "Transaction must return the observed snapshot count");
    }

    private static String required(String name) {
        String value = System.getenv(name);
        assertNotNull(value, name + " must be explicitly supplied");
        assertFalse(value.isBlank(), name + " must be explicitly supplied");
        return value;
    }

    private static String environment(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
