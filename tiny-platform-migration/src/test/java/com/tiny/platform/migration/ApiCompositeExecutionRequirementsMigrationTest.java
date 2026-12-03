package com.tiny.platform.migration;

import com.tiny.platform.migration.ApiCompositeExecutionRequirementsMigration.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class ApiCompositeExecutionRequirementsMigrationTest {
    @Test void frozenInventoryAddsOnlyReviewedUnconditionalChecksAndPreservesPrimaryReferences() {
        var manifest = ApiCompositeExecutionRequirementsMigration.manifest();
        assertEquals(72, manifest.entries().size());
        assertEquals(120, manifest.entries().stream().mapToInt(e -> e.additions().size()).sum());
        assertEquals(Set.of(74L, 565L), manifest.entries().stream().filter(e -> e.point().equals("workflow-business.platform_tenant_onboarding.start")).map(Entry::id).collect(java.util.stream.Collectors.toSet()));
        assertTrue(manifest.entries().stream().flatMap(e -> e.additions().stream()).noneMatch(a ->
            a.point().endsWith("user-row") || a.point().endsWith("usage-row") || a.point().endsWith(".download")));
        var jdbc = new Rows(manifest);
        ApiCompositeExecutionRequirementsMigration.migrate(jdbc, manifest);
        assertEquals(120, jdbc.writes.stream().filter(sql -> sql.startsWith("INSERT INTO api_endpoint_permission_requirement")).count());
        assertEquals(72, jdbc.writes.stream().filter(sql -> sql.startsWith("UPDATE api_endpoint")).count());
        assertEquals(6, jdbc.writes.stream().filter(sql -> sql.startsWith("INSERT INTO runtime_version_signal")).count());
        assertEquals(1, jdbc.writes.stream().filter(sql -> sql.startsWith("INSERT INTO operation_configuration_migration_receipt")).count());
        assertTrue(jdbc.writes.stream().noneMatch(sql -> sql.contains("DELETE") || sql.contains("role_permission") || sql.contains("pbac_source")
            || sql.contains("UPDATE user") || sql.contains("SET required_permission_id") || sql.contains("UPDATE operation_")));
        var receipt = JsonMapper.builder().build().readTree(jdbc.receipt);
        assertEquals(72, receipt.path("changes").size());
        assertEquals(120, receipt.path("addedRequirementCount").asInt());
        for (var change : receipt.path("changes")) {
            assertEquals(change.path("endpointBefore").path("required_permission_id"), change.path("endpointAfter").path("required_permission_id"));
            var original = change.path("requirementsBefore").get(0);
            assertTrue(java.util.stream.StreamSupport.stream(change.path("requirementsAfter").spliterator(), false).anyMatch(original::equals));
        }
    }

    @Test void everyLateInventoryDriftRefusesBeforeAnyWrite() {
        for (String drift : List.of("deployment", "configuration", "receipt", "endpoint", "revision", "primary", "scope", "binding", "branches", "mapping", "permission", "requirement-id", "negation", "group", "extra")) {
            var manifest = ApiCompositeExecutionRequirementsMigration.manifest(); var jdbc = new Rows(manifest); jdbc.drift = drift;
            assertThrows(IllegalStateException.class, () -> ApiCompositeExecutionRequirementsMigration.migrate(jdbc, manifest), drift);
            assertTrue(jdbc.writes.isEmpty(), "Drift must reject the whole inventory before mutation: " + drift);
        }
    }

    @Test void nonBooleanNegationCannotBeReinterpretedAndAfterReadbackMustMatch() {
        var entry = ApiCompositeExecutionRequirementsMigration.manifest().entries().getFirst();
        for (Object value : Arrays.asList(null, 2, -1, "false", "0", Boolean.TRUE)) {
            var row = requirement(entry); row.put("negated", value);
            assertFalse(ApiCompositeExecutionRequirementsMigration.exactPrimary(List.of(row), entry));
        }
        var manifest = ApiCompositeExecutionRequirementsMigration.manifest(); var jdbc = new Rows(manifest); jdbc.drift = "after";
        assertThrows(IllegalStateException.class, () -> ApiCompositeExecutionRequirementsMigration.migrate(jdbc, manifest));
        assertNull(jdbc.receipt, "A failed readback must not create completion evidence; Liquibase rolls back the owning transaction");
    }

    private static Map<String,Object> endpoint(Entry e) {
        var row = new LinkedHashMap<String,Object>();
        row.put("id", e.id()); row.put("tenant_id", e.tenant()); row.put("resource_level", e.scope()); row.put("name", e.name());
        row.put("method", e.method()); row.put("uri", e.uri()); row.put("uri_shape", e.shape()); row.put("enabled", true);
        row.put("requirements_revision", e.revision()); row.put("required_permission_id", e.primaryPermissionId()); return row;
    }
    private static Map<String,Object> requirement(Entry e) {
        var row = new LinkedHashMap<String,Object>(); var r = e.before();
        row.put("id", r.id()); row.put("tenant_id", r.tenant()); row.put("api_endpoint_id", e.id()); row.put("permission_id", r.permissionId());
        row.put("requirement_group", r.group()); row.put("sort_order", r.sort()); row.put("negated", false); row.put("permission_code", r.action()); return row;
    }
    private static final class Rows extends JdbcTemplate {
        final Manifest manifest; final Map<Long,Entry> entries = new LinkedHashMap<>();
        final Map<Long,Map<String,Object>> endpoints = new HashMap<>(); final Map<Long,List<Map<String,Object>>> requirements = new HashMap<>();
        final List<String> writes = new ArrayList<>(); String drift = "", receipt; long current;
        Rows(Manifest manifest) {
            this.manifest = manifest;
            for (var entry : manifest.entries()) { entries.put(entry.id(), entry); endpoints.put(entry.id(), endpoint(entry)); requirements.put(entry.id(), new ArrayList<>(List.of(requirement(entry)))); }
        }
        private boolean late() { return current == manifest.entries().getLast().id(); }
        @Override public Map<String,Object> queryForMap(String sql) {
            assertTrue(sql.startsWith("SELECT DATABASE()"));
            return Map.of("databaseName", manifest.deployment().database(), "serverUuid", drift.equals("deployment") ? "different-server" : manifest.deployment().serverUuid());
        }
        @Override public List<Map<String,Object>> queryForList(String sql) { return queryForList(sql, new Object[0]); }
        @Override public List<Map<String,Object>> queryForList(String sql, Object... args) {
            if (sql.startsWith("SELECT epoch")) return List.of(Map.of("epoch", 17L));
            if (sql.startsWith("SELECT revision,digest")) return List.of(Map.of("revision", manifest.configuration().revision(), "digest", drift.equals("configuration") ? "changed" : manifest.configuration().digest()));
            if (sql.startsWith("SELECT * FROM api_endpoint")) {
                current = ((Number) args[0]).longValue(); var row = new LinkedHashMap<>(endpoints.get(current));
                if (late()) switch (drift) {
                    case "endpoint" -> row.put("uri", "/different"); case "revision" -> row.put("requirements_revision", 9L);
                    case "primary" -> row.put("required_permission_id", 999L); case "scope" -> row.put("tenant_id", 999L);
                }
                return List.of(row);
            }
            if (sql.contains("FROM api_resource_binding")) return List.of(Map.of("id", current, "execution_point", late() && drift.equals("binding") ? "different.point" : entries.get(current).point()));
            if (sql.startsWith("SELECT id FROM permission")) {
                var e = entries.get(current); long id = e.before().action().equals(args[1]) ? e.before().permissionId()
                    : e.additions().stream().filter(a -> a.action().equals(args[1])).findFirst().orElseThrow().permissionId();
                return List.of(Map.of("id", late() && drift.equals("permission") ? 999L : id));
            }
            if (sql.contains("FROM api_endpoint_permission_requirement")) {
                var result = requirements.get(((Number) args[0]).longValue()).stream().map(LinkedHashMap<String,Object>::new).map(r -> (Map<String,Object>) r).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
                if (late()) switch (drift) {
                    case "requirement-id" -> result.getFirst().put("id", 999L); case "negation" -> result.getFirst().put("negated", true);
                    case "group" -> result.getFirst().put("requirement_group", 1); case "extra" -> result.add(new LinkedHashMap<>(result.getFirst()));
                }
                if (drift.equals("after") && !writes.isEmpty()) result.getFirst().put("negated", true);
                return result;
            }
            throw new AssertionError("Unexpected query: " + sql);
        }
        @Override public <T> T queryForObject(String sql, Class<T> type, Object... args) {
            long value;
            if (sql.contains("operation_configuration_migration_receipt")) value = drift.equals("receipt") ? 1 : 0;
            else if (sql.contains("api_resource_execution")) value = late() && drift.equals("branches") ? 1 : 0;
            else if (sql.contains("operation_execution_binding")) value = late() && drift.equals("mapping") ? 0 : 1;
            else throw new AssertionError("Unexpected scalar: " + sql);
            return type.cast(value);
        }
        @Override public int update(String sql, Object... args) {
            writes.add(sql);
            if (sql.startsWith("INSERT INTO api_endpoint_permission_requirement")) {
                long endpoint = ((Number) args[1]).longValue(); var entry = entries.get(endpoint); long permission = ((Number) args[3]).longValue();
                var row = requirement(entry); row.put("id", 100000L + writes.size()); row.put("permission_id", permission); row.put("sort_order", args[2]);
                row.put("permission_code", entry.additions().stream().filter(a -> a.permissionId() == permission).findFirst().orElseThrow().action()); requirements.get(endpoint).add(row);
            } else if (sql.startsWith("UPDATE api_endpoint")) endpoints.get(((Number) args[0]).longValue()).put("requirements_revision", ((Number) args[2]).longValue() + 1);
            else if (sql.startsWith("INSERT INTO operation_configuration_migration_receipt")) receipt = (String) args[1];
            else assertTrue(sql.startsWith("INSERT INTO runtime_version_signal"));
            return 1;
        }
    }
}
