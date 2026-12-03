package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import com.tiny.platform.migration.ApiCompositeExecutionRequirementsMigration.Entry;
import com.tiny.platform.migration.ApiCompositeExecutionRequirementsMigration.Manifest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Opt-in, offline local acceptance against the reviewed tiny_web deployment. The caller stops and
 * drains the normal dev backend first. Runs DML in one transaction, always rolls back, then verifies
 * the persisted baseline from a fresh connection. Never creates a database, starts a service or runs DDL.
 */
class ApiCompositeRequirementsRollbackMySqlIT {
    private static final String ID = ApiCompositeExecutionRequirementsMigration.ID;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> PROTECTED = List.of(
        "pbac_grant_condition", "pbac_source_authorization", "pbac_source_authorization_receipt",
        "permission", "role", "role_assignment", "role_navigation_grant", "role_permission", "user",
        "pbac_policy_head", "pbac_policy_release", "operation_configuration_head", "operation_definition",
        "operation_execution_binding", "account_baseline_head", "account_baseline_rule",
        "api_resource_binding", "api_resource_execution", "menu", "menu_permission_requirement",
        "menu_api_dependency", "ui_action", "ui_action_permission_requirement", "ui_action_api_dependency");
    private static final List<String> MUTABLE = List.of("api_endpoint", "api_endpoint_permission_requirement",
        "runtime_version_signal", "operation_configuration_migration_receipt");
    record Fingerprint(long rowCount, String sha256) {}

    @Test void exactReviewedRepairRollsBackAndFreshConnectionProvesTheOriginalPersistentState() throws Exception {
        assertEquals("1", required("RUN_API_COMPOSITE_REQUIREMENTS_ROLLBACK_MYSQL_IT"), "Explicit rollback acceptance required");
        assertEquals("tiny_web", required("DB_NAME"));
        var manifest = ApiCompositeExecutionRequirementsMigration.manifest();
        assertEquals(manifest.deployment().serverUuid(), required("DB_SERVER_UUID"));
        Map<String,Fingerprint> before = null;
        Map<String,Fingerprint> inside = null;
        Throwable attemptFailure = null;
        var report = new LinkedHashMap<String,Object>();
        report.put("capturedAt", Instant.now().toString()); report.put("mode", "offline DML transaction; mandatory rollback; fresh-connection readback");
        report.put("database", manifest.deployment().database()); report.put("serverUuid", manifest.deployment().serverUuid());
        report.put("reviewedEndpointCount", 72); report.put("reviewedAddedRequirementCount", 120);
        try (var connection = connect()) {
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            var jdbc = jdbc(connection);
            try {
                identity(jdbc, manifest);
                assertEquals(0L, countReceipt(jdbc));
                assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM DATABASECHANGELOG WHERE ID=?", Long.class, ID), "Run rollback validation before formal Liquibase application");
                for (var entry : manifest.entries()) {
                    assertTrue(ApiCompositeExecutionRequirementsMigration.exactEndpoint(endpoint(jdbc, entry), entry), "Original endpoint drift: " + entry.id());
                    assertTrue(ApiCompositeExecutionRequirementsMigration.exactPrimary(requirements(jdbc, entry), entry), "Original requirements drift: " + entry.id());
                }
                before = snapshot(jdbc);
                var untouched = untouched(jdbc, manifest);
                var signals = signals(jdbc, manifest);
                assertEquals(6, signals.size());
                report.put("scopeVersionsBefore", signals);

                ApiCompositeExecutionRequirementsMigration.migrate(jdbc, manifest);

                for (var entry : manifest.entries()) {
                    assertTrue(ApiCompositeExecutionRequirementsMigration.exactAfter(requirements(jdbc, entry), entry), "Transactional closure mismatch: " + entry.id());
                    var actual = endpoint(jdbc, entry);
                    assertEquals(entry.revision() + 1, ((Number) actual.get("requirements_revision")).longValue());
                    assertEquals(entry.primaryPermissionId(), actual.get("required_permission_id") == null ? null : ((Number) actual.get("required_permission_id")).longValue());
                }
                var changedSignals = signals(jdbc, manifest);
                for (var scope : signals.keySet()) {
                    var old = signals.get(scope); var current = changedSignals.get(scope);
                    assertEquals(((Number) old.get("version_seq")).longValue() + 1, ((Number) current.get("version_seq")).longValue(), scope);
                    assertNotEquals(old.get("version_value"), current.get("version_value"), scope);
                    assertEquals(ID, current.get("reason"), scope);
                }
                assertEquals(untouched, untouched(jdbc, manifest), "Unreviewed APIs, requirements, scopes and existing receipts must be untouched");
                inside = snapshot(jdbc);
                for (String table : PROTECTED) assertEquals(before.get(table), inside.get(table), "Protected table changed: " + table);
                assertEquals(before.get("api_endpoint").rowCount(), inside.get("api_endpoint").rowCount());
                assertEquals(before.get("api_endpoint_permission_requirement").rowCount() + 120, inside.get("api_endpoint_permission_requirement").rowCount());
                assertEquals(before.get("runtime_version_signal").rowCount(), inside.get("runtime_version_signal").rowCount());
                assertEquals(before.get("operation_configuration_migration_receipt").rowCount() + 1, inside.get("operation_configuration_migration_receipt").rowCount());
                var receipt = jdbc.queryForMap("SELECT document,document_sha256 FROM operation_configuration_migration_receipt WHERE migration_id=?", ID);
                String document = receipt.get("document").toString();
                assertEquals(JdbcOperationConfiguration.sha(document), receipt.get("document_sha256"));
                var contents = JSON.readTree(document);
                assertEquals(72, contents.path("endpointCount").asInt()); assertEquals(120, contents.path("addedRequirementCount").asInt());
                assertEquals(72, contents.path("changes").size());
                report.put("transactionReceiptSha256", receipt.get("document_sha256"));
                report.put("scopeVersionsInTransaction", changedSignals);
            } catch (Throwable failure) {
                attemptFailure = failure;
            } finally {
                // MySQL may reserve auto-increment values during rolled-back inserts; do not reset counters.
                connection.rollback();
            }
        }

        // This independent connection cannot reuse the first transaction's repeatable-read snapshot.
        try (var connection = connect()) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try {
                var jdbc = jdbc(connection); identity(jdbc, manifest);
                assertEquals(0L, countReceipt(jdbc), "Rolled-back migration receipt must not persist");
                assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM DATABASECHANGELOG WHERE ID=?", Long.class, ID), "Rollback acceptance must not apply a Liquibase changeSet");
                assertNotNull(before, "Original baseline capture must complete before mutation");
                var persisted = snapshot(jdbc);
                assertEquals(before, persisted, "Fresh connection must see the exact original rows, versions, receipts and protected tables");
                for (var entry : manifest.entries()) {
                    assertTrue(ApiCompositeExecutionRequirementsMigration.exactEndpoint(endpoint(jdbc, entry), entry), "Persisted endpoint changed: " + entry.id());
                    assertTrue(ApiCompositeExecutionRequirementsMigration.exactPrimary(requirements(jdbc, entry), entry), "Persisted requirements changed: " + entry.id());
                }
                report.put("baselineFingerprints", before); report.put("transactionFingerprints", inside);
                report.put("persistedFingerprintsAfterRollback", persisted); report.put("rollbackVerified", true);
                report.put("transactionVerified", attemptFailure == null);
                report.put("scopeVersionsAfterRollback", signals(jdbc, manifest));
                report.put("scope", "Persisted rows only; InnoDB auto-increment reservations may leave harmless gaps and are never reset");
            } finally { connection.rollback(); }
        }
        String output = System.getenv("API_COMPOSITE_REQUIREMENTS_ROLLBACK_REPORT");
        if (output != null && !output.isBlank()) Files.writeString(Path.of(output), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report) + "\n");
        if (attemptFailure != null) throw new AssertionError("Migration attempt failed; fresh connection verified the rollback baseline", attemptFailure);
    }

    private static Connection connect() throws Exception {
        String url = "jdbc:mysql://" + env("DB_HOST", "127.0.0.1") + ":" + env("DB_PORT", "3306")
            + "/tiny_web?allowPublicKeyRetrieval=true&useSSL=false&connectTimeout=5000&socketTimeout=120000";
        return DriverManager.getConnection(url, env("DB_USER", "root"), required("DB_PASSWORD"));
    }
    private static JdbcTemplate jdbc(Connection connection) { var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true)); jdbc.setQueryTimeout(60); return jdbc; }
    private static void identity(JdbcTemplate jdbc, Manifest manifest) {
        assertEquals(manifest.deployment().database(), jdbc.queryForObject("SELECT DATABASE()", String.class));
        assertEquals(manifest.deployment().serverUuid(), jdbc.queryForObject("SELECT @@server_uuid", String.class));
    }
    private static long countReceipt(JdbcTemplate jdbc) { return Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM operation_configuration_migration_receipt WHERE migration_id=?", Long.class, ID)); }
    private static Map<String,Object> endpoint(JdbcTemplate jdbc, Entry entry) { return jdbc.queryForMap("SELECT * FROM api_endpoint WHERE id=?", entry.id()); }
    private static List<Map<String,Object>> requirements(JdbcTemplate jdbc, Entry entry) {
        return jdbc.queryForList("SELECT r.*,p.permission_code FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.api_endpoint_id=? ORDER BY r.id", entry.id());
    }
    private static Map<String,Map<String,Object>> signals(JdbcTemplate jdbc, Manifest manifest) {
        var result = new TreeMap<String,Map<String,Object>>();
        for (var entry : manifest.entries()) {
            String key = entry.scope() + ":" + entry.tenant();
            if (result.containsKey(key)) continue;
            var rows = jdbc.queryForList("SELECT version_seq,version_value,reason FROM runtime_version_signal WHERE version_domain='MENU_CONFIG' AND scope_type=? AND scope_id <=> ? AND tenant_id <=> ?", entry.scope(), entry.tenant(), entry.tenant());
            assertEquals(1, rows.size(), "Reviewed existing MENU_CONFIG scope required: " + key);
            result.put(key, rows.getFirst());
        }
        return result;
    }
    private static Map<String,Fingerprint> snapshot(JdbcTemplate jdbc) throws Exception {
        var result = new TreeMap<String,Fingerprint>();
        for (String table : PROTECTED) result.put(table, fingerprint(jdbc, table, ""));
        for (String table : MUTABLE) result.put(table, fingerprint(jdbc, table, ""));
        return result;
    }
    private static Map<String,Fingerprint> untouched(JdbcTemplate jdbc, Manifest manifest) throws Exception {
        String ids = String.join(",", manifest.entries().stream().map(e -> Long.toString(e.id())).toList());
        String scopes = String.join(" OR ", manifest.entries().stream().map(e -> "(scope_type='" + e.scope() + "' AND scope_id <=> " + e.tenant() + ")").distinct().toList());
        var result = new TreeMap<String,Fingerprint>();
        result.put("unreviewedEndpoints", fingerprint(jdbc, "api_endpoint", " WHERE id NOT IN (" + ids + ")"));
        result.put("unreviewedRequirements", fingerprint(jdbc, "api_endpoint_permission_requirement", " WHERE api_endpoint_id NOT IN (" + ids + ")"));
        result.put("unreviewedVersions", fingerprint(jdbc, "runtime_version_signal", " WHERE NOT (version_domain='MENU_CONFIG' AND (" + scopes + "))"));
        result.put("priorReceipts", fingerprint(jdbc, "operation_configuration_migration_receipt", " WHERE migration_id<>'" + ID + "'"));
        return result;
    }
    /** Hash length-delimited cells in primary-key order; never return account/credential values. */
    private static Fingerprint fingerprint(JdbcTemplate jdbc, String table, String where) throws Exception {
        assertTrue(PROTECTED.contains(table) || MUTABLE.contains(table));
        var keys = jdbc.queryForList("SELECT COLUMN_NAME FROM information_schema.statistics WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=? AND INDEX_NAME='PRIMARY' ORDER BY SEQ_IN_INDEX", String.class, table);
        assertFalse(keys.isEmpty(), "Stable table primary key required: " + table);
        String order = String.join(",", keys.stream().map(k -> "`" + k.replace("`", "``") + "`").toList());
        var digest = MessageDigest.getInstance("SHA-256");
        return jdbc.query("SELECT * FROM `" + table + "`" + where + " ORDER BY " + order, rs -> {
            long count = 0; int columns = rs.getMetaData().getColumnCount();
            for (int column = 1; column <= columns; column++) cell(digest, rs.getMetaData().getColumnName(column).getBytes(StandardCharsets.UTF_8));
            while (rs.next()) { count++; for (int column = 1; column <= columns; column++) cell(digest, rs.getBytes(column)); }
            return new Fingerprint(count, HexFormat.of().formatHex(digest.digest()));
        });
    }
    private static void cell(MessageDigest digest, byte[] bytes) { digest.update(ByteBuffer.allocate(4).putInt(bytes == null ? -1 : bytes.length).array()); if (bytes != null) digest.update(bytes); }
    private static String required(String key) { String value = System.getenv(key); if (value == null || value.isBlank()) throw new IllegalStateException(key + " required"); return value; }
    private static String env(String key, String fallback) { String value = System.getenv(key); return value == null || value.isBlank() ? fallback : value; }
}
