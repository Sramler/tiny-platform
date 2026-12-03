package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import com.tiny.platform.migration.NativeDemoCommandResultConfigurationMigration.Target;
import java.nio.file.*;
import java.sql.Connection;
import java.util.*;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NativeDemoCommandResultConfigurationMigrationTest {
    @Test void resultQueriesReuseOnlyTheirExistingActionAndPreserveEveryOldExpression() throws Exception {
        var jdbc = new Rows();
        var definitionsBefore = copy(jdbc.definitions); var bindingsBefore = copy(jdbc.bindings); var httpBefore = copy(jdbc.http);
        NativeDemoCommandResultConfigurationMigration.migrate(jdbc);
        assertEquals(411, jdbc.definitions.size()); assertEquals(529, jdbc.bindings.size());
        assertTrue(NativeDemoCommandResultConfigurationMigration.preservedConfiguration(definitionsBefore, bindingsBefore, jdbc.definitions, jdbc.bindings));
        assertEquals(httpBefore.size() + 2, jdbc.http.size()); assertTrue(jdbc.http.containsAll(httpBefore));
        assertEquals(4, jdbc.writes.stream().filter(s -> s.startsWith("INSERT INTO api_endpoint(")).count());
        assertEquals(4, jdbc.writes.stream().filter(s -> s.startsWith("INSERT INTO ui_action_api_dependency")).count());
        assertEquals(2, jdbc.writes.stream().filter(s -> s.startsWith("INSERT INTO runtime_version_signal")).count());
        assertTrue(jdbc.writes.stream().noneMatch(s -> s.startsWith("DELETE") || s.contains("INSERT INTO permission")
            || s.contains("role_") || s.contains("pbac_source") || s.contains("UPDATE user") || s.contains("UPDATE pbac_policy")
            || s.contains("UPDATE api_endpoint") || s.contains("UPDATE api_endpoint_permission_requirement")
            || s.contains("UPDATE ui_action_permission_requirement") || s.contains("INSERT INTO operation_definition")));
        var receipt = JsonMapper.builder().build().readTree(jdbc.receipt);
        assertEquals(6, receipt.path("beforeHead").path("revision").asInt()); assertEquals(7, receipt.path("revision").asInt());
        assertEquals(NativeDemoCommandResultConfigurationMigration.AFTER_DIGEST, receipt.path("digest").asText());
        assertEquals(4, receipt.path("carriers").size());
        for (String key : List.of("permissionsCreated", "grantsCreated", "sourcesActivated")) assertEquals(0, receipt.path(key).asInt());
        for (var carrier : receipt.path("carriers")) {
            var before = carrier.path("dependenciesBefore"); var after = carrier.path("dependenciesAfter");
            assertEquals(before.size() + 1, after.size());
            for (var row : before) assertTrue(java.util.stream.StreamSupport.stream(after.spliterator(), false).anyMatch(row::equals));
            assertEquals("GET", carrier.path("resultCarrier").path("method").asText());
            assertEquals(1, carrier.path("resultRequirements").size());
        }
        for (var target : NativeDemoCommandResultConfigurationMigration.TARGETS) {
            var relation = jdbc.dependencies.get(target.owner()).stream().filter(r -> target.point().equals(r.get("execution_point"))).findFirst().orElseThrow();
            assertEquals("AUXILIARY_READ", relation.get("dependency_purpose")); assertEquals("CURRENT_ACTION", relation.get("authorization_relation"));
            assertEquals(target.action(), relation.get("business_action"));
        }
        assertEquals(JdbcOperationConfiguration.sha(jdbc.receipt), jdbc.receiptSha);
    }

    @Test void allScopesAndOwnerRequirementsAreValidatedBeforeAnyMutation() throws Exception {
        for (String fault : List.of("database", "server", "head", "digest", "receipt", "http-binding", "http-collision",
                "carrier-count", "carrier-scope", "carrier-primary", "negation", "group", "permission-scope", "api-collision",
                "owner-scope", "owner-action", "owner-requirement", "dependency")) {
            var jdbc = new Rows(); jdbc.fault = fault;
            assertThrows(IllegalStateException.class, () -> NativeDemoCommandResultConfigurationMigration.migrate(jdbc), fault);
            assertTrue(jdbc.writes.isEmpty(), "Full preflight must precede mutations: " + fault);
        }
    }

    @Test void lateDriftOrWriteFailureNeverPublishesCompletionEvidence() throws Exception {
        for (String fault : List.of("insert-failure", "owner-cas", "after-dependency", "after-requirement", "after-old-mapping", "after-http", "head-cas", "receipt-insert")) {
            var jdbc = new Rows(); jdbc.fault = fault;
            assertThrows(IllegalStateException.class, () -> NativeDemoCommandResultConfigurationMigration.migrate(jdbc), fault);
            assertFalse(jdbc.writes.isEmpty(), "Exercise actual mutation path: " + fault);
            assertNull(jdbc.receipt, "Owning Liquibase transaction must roll back; no success receipt: " + fault);
        }
    }

    @Test void autocommitIsRejectedWithoutOwningTheCallersCommitOrRollback() throws Exception {
        var connection = mock(Connection.class); when(connection.getAutoCommit()).thenReturn(true);
        var database = mock(Database.class); when(database.getConnection()).thenReturn(new JdbcConnection(connection));
        assertThrows(CustomChangeException.class, () -> new NativeDemoCommandResultConfigurationMigration().execute(database));
        verify(connection, never()).commit(); verify(connection, never()).rollback();
        verify(connection, never()).prepareStatement(anyString()); verify(connection, never()).createStatement();
    }

    @Test void negativeOrCrossScopeRequirementsCannotBeTreatedAsTheSameAction() throws Exception {
        var jdbc = new Rows(); var target = NativeDemoCommandResultConfigurationMigration.TARGETS.getFirst();
        assertTrue(NativeDemoCommandResultConfigurationMigration.exactPrimaryRequirement(jdbc.apiRequirements.get(target.commitApi()), target));
        for (Object value : Arrays.asList(null, true, -1, 2, "false", "0")) {
            var rows = copy(jdbc.apiRequirements.get(target.commitApi())); rows.getFirst().put("negated", value);
            assertFalse(NativeDemoCommandResultConfigurationMigration.exactPrimaryRequirement(rows, target));
        }
        var rows = copy(jdbc.apiRequirements.get(target.commitApi())); rows.getFirst().put("permission_tenant", 1L);
        assertFalse(NativeDemoCommandResultConfigurationMigration.exactPrimaryRequirement(rows, target));
    }

    @Test void masterAndTestFixturesRegisterTheExactTwoRoutesAndFourExistingActions() throws Exception {
        Path root = root();
        String master = Files.readString(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/db.changelog-master.yaml"));
        String file = "517-native-demo-command-result-configuration.yaml";
        assertEquals(1, master.split(java.util.regex.Pattern.quote(file), -1).length - 1);
        assertTrue(master.indexOf(file) > master.indexOf("516-scheduling-dispatch-diagnostics.yaml"));
        String migration = Files.readString(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/" + file));
        assertTrue(migration.contains("runInTransaction: true")); assertTrue(migration.contains(NativeDemoCommandResultConfigurationMigration.class.getName()));
        var registry = com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        for (var target : NativeDemoCommandResultConfigurationMigration.TARGETS)
            assertEquals(target.action(), registry.requireExecutionPoints(Set.of(target.point())).action());
        var routes = Files.readAllLines(root.resolve("docs/acceptance/configured-action-authorization-20261109/test-http-bindings.tsv"))
            .stream().filter(s -> s.contains("/demo/export-usage/commands/")).toList();
        assertEquals(2, routes.size());
        for (String verb : List.of("create", "update")) assertTrue(routes.contains("NativeDemoUsage\tGET\t" + NativeDemoCommandResultConfigurationMigration.resultRoute(verb)
            + "\t{commandId=UUID}\tdemo.usage.native.tenant." + verb + ".result\tdemo.usage.native.platform." + verb
            + ".result\t{commandId}\tPLATFORM_OR_TENANT\tHTTP_AND_FINAL_PEP"));
    }

    private static Path root() { Path root = Path.of("").toAbsolutePath(); while (!Files.isDirectory(root.resolve(".agent"))) root = root.getParent(); return root; }
    private static List<Map<String,Object>> copy(List<Map<String,Object>> rows) { return rows.stream().map(r -> (Map<String,Object>) new LinkedHashMap<>(r)).collect(java.util.stream.Collectors.toCollection(ArrayList::new)); }
    private static Map<String,Object> row(Object... values) { var result = new LinkedHashMap<String,Object>(); for (int i = 0; i < values.length; i += 2) result.put((String) values[i], values[i + 1]); return result; }
    private static final class Rows extends JdbcTemplate {
        final List<Map<String,Object>> definitions = new ArrayList<>(), bindings = new ArrayList<>(), http = new ArrayList<>();
        final Map<Long,Map<String,Object>> endpoints = new LinkedHashMap<>(), owners = new HashMap<>();
        final Map<Long,List<Map<String,Object>>> apiRequirements = new HashMap<>(), ownerRequirements = new HashMap<>(), dependencies = new HashMap<>();
        final List<String> writes = new ArrayList<>(); String fault = "", receipt, receiptSha; long lastId = 30000;
        Rows() throws Exception {
            var current = Migration517OperationFixture.load();
            var added = NativeDemoCommandResultConfigurationMigration.TARGETS.stream().map(Target::point).collect(java.util.stream.Collectors.toSet());
            for (var operation : current.operations()) {
                definitions.add(row("action", operation.action(), "resource_type", operation.resourceType(), "attribute_document", FrozenOperationConfiguration.attributes(operation),
                    "tenant_template_allowed", current.allowsTenantTemplate(operation.action()), "revision", 6L, "field_capabilities_document", JdbcOperationConfiguration.fields(operation.fieldCapabilities())));
                for (String point : operation.executionPoints()) if (!added.contains(point)) bindings.add(row("execution_point", point, "action", operation.action(), "revision", 6L));
            }
            assertEquals(NativeDemoCommandResultConfigurationMigration.BEFORE_DIGEST, NativeDemoCommandResultConfigurationMigration.digest(definitions, bindings, 6));
            for (String verb : List.of("create", "update")) http.add(row("id", verb.equals("create") ? 93L : 94L, "binding_id", "NativeDemoUsage", "http_method", "POST",
                "route_template", "/demo/export-usage/commit/" + verb, "variable_types", "{}", "resource_expression", "native-command", "scope", "PLATFORM_OR_TENANT", "credential_admission", "HTTP_AND_FINAL_PEP",
                "tenant_execution_point", "demo.usage.native.tenant." + verb + ".commit", "platform_execution_point", "demo.usage.native.platform." + verb + ".commit"));
            for (var target : NativeDemoCommandResultConfigurationMigration.TARGETS) {
                String path = "/demo/export-usage/commit/" + target.verb();
                endpoints.put(target.commitApi(), row("id", target.commitApi(), "tenant_id", target.tenant(), "resource_level", target.scope(), "name", "native-demo-" + target.verb() + "-commit",
                    "enabled", true, "method", "POST", "uri", path, "uri_shape", path, "required_permission_id", target.permission(), "requirements_revision", 0L));
                apiRequirements.put(target.commitApi(), new ArrayList<>(List.of(requirement(target, "api_endpoint", target.commitApi()))));
                owners.put(target.owner(), row("id", target.owner(), "tenant_id", target.tenant(), "resource_level", target.scope(), "enabled", true, "action_key", "demo-usage-" + target.verb(), "dependency_revision", 2L));
                ownerRequirements.put(target.owner(), new ArrayList<>(List.of(requirement(target, "ui_action", target.owner()))));
                // A separate existing dependency must survive; the result query never replaces it.
                dependencies.put(target.owner(), new ArrayList<>(List.of(dependency(target, target.commitApi(), "EXECUTE", null), dependency(target, 900L, "VALIDATION", target.point().replace(".result", ".prepare")))));
            }
        }
        private static Map<String,Object> requirement(Target target, String kind, long id) { return row("id", id * 10, kind + "_id", id, "tenant_id", target.tenant(), "permission_id", target.permission(), "permission_tenant", target.tenant(), "permission_enabled", true, "requirement_group", 0, "sort_order", 0, "negated", false, "permission_code", target.action()); }
        private static Map<String,Object> dependency(Target target, long api, String purpose, String point) { return row("ui_action_id", target.owner(), "api_endpoint_id", api, "dependency_usage", "REQUIRED", "dependency_purpose", purpose, "authorization_relation", "CURRENT_ACTION", "business_action", target.action(), "execution_point", point); }
        @Override public Map<String,Object> queryForMap(String sql) { return row("databaseName", fault.equals("database") ? "wrong" : "tiny_web", "serverUuid", fault.equals("server") ? "wrong" : NativeDemoCommandResultConfigurationMigration.SERVER_UUID); }
        @Override public List<Map<String,Object>> queryForList(String sql) { return queryForList(sql, new Object[0]); }
        @Override public List<Map<String,Object>> queryForList(String sql, Object... args) {
            if (sql.startsWith("SELECT epoch")) return List.of(row("epoch", 17L));
            if (sql.startsWith("SELECT revision,digest")) return List.of(row("revision", fault.equals("head") ? 5L : 6L, "digest", NativeDemoCommandResultConfigurationMigration.BEFORE_DIGEST));
            if (sql.contains("FROM operation_definition")) { var rows = copy(definitions); if (fault.equals("digest")) rows.getFirst().put("resource_type", "changed"); return rows; }
            if (sql.contains("FROM operation_execution_binding")) { var rows = copy(bindings); if (fault.equals("after-old-mapping") && !writes.isEmpty()) rows.getFirst().put("action", "changed"); return rows; }
            if (sql.contains("FROM api_resource_binding")) {
                var rows = copy(http); if (fault.equals("http-binding")) rows.getLast().put("credential_admission", "SCOPE_ONLY");
                if (fault.equals("http-collision")) rows.add(row("id", 400L, "http_method", "GET", "route_template", "/demo/export-usage/commands/create/{different}/result"));
                if (fault.equals("after-http") && !writes.isEmpty()) rows.getFirst().put("resource_expression", "changed"); return rows;
            }
            if (sql.contains("FROM api_endpoint WHERE method='POST'")) {
                var rows = copy(endpoints.values().stream().filter(r -> "POST".equals(r.get("method"))).toList());
                if (fault.equals("carrier-count")) rows.removeLast(); if (fault.equals("carrier-scope")) rows.getLast().put("tenant_id", 3L);
                if (fault.equals("carrier-primary")) rows.getLast().put("required_permission_id", 1L); return rows;
            }
            if (sql.startsWith("SELECT id FROM api_endpoint")) return fault.equals("api-collision") && Objects.equals(args[0], 1L) ? List.of(row("id", 999L)) : List.of();
            if (sql.contains("FROM api_endpoint WHERE id")) return List.of(new LinkedHashMap<>(endpoints.get(((Number) args[0]).longValue())));
            if (sql.contains("FROM api_endpoint_permission_requirement")) {
                long id = ((Number) args[0]).longValue(); var rows = copy(apiRequirements.get(id));
                if (id == 22168) switch (fault) { case "negation" -> rows.getFirst().put("negated", true); case "group" -> rows.getFirst().put("requirement_group", 2); case "permission-scope" -> rows.getFirst().put("permission_tenant", 3L); }
                if (fault.equals("after-requirement") && !writes.isEmpty() && id > 30000) rows.getFirst().put("negated", true); return rows;
            }
            if (sql.contains("FROM ui_action_permission_requirement")) { var rows = copy(ownerRequirements.get(((Number) args[0]).longValue())); if (fault.equals("owner-requirement") && ((Number) args[0]).longValue() == 9587) rows.getFirst().put("negated", true); return rows; }
            if (sql.contains("FROM ui_action_api_dependency")) {
                long owner = ((Number) args[0]).longValue(); var rows = copy(dependencies.get(owner));
                if (fault.equals("dependency") && owner == 9587) rows.getFirst().put("authorization_relation", "INDEPENDENT_ACTION");
                if (fault.equals("after-dependency") && !writes.isEmpty()) rows.removeFirst(); return rows;
            }
            if (sql.contains("FROM ui_action WHERE id")) {
                long id = ((Number) args[0]).longValue(); var result = new LinkedHashMap<>(owners.get(id));
                if (id == 9587 && fault.equals("owner-scope")) result.put("tenant_id", null);
                if (id == 9587 && fault.equals("owner-action")) result.put("action_key", "demo-usage-read"); return List.of(result);
            }
            throw new AssertionError(sql);
        }
        @Override public <T> T queryForObject(String sql, Class<T> type) { return queryForObject(sql, type, new Object[0]); }
        @Override public <T> T queryForObject(String sql, Class<T> type, Object... args) {
            long value;
            if (sql.contains("LAST_INSERT_ID")) value = lastId;
            else if (sql.contains("operation_configuration_migration_receipt")) value = fault.equals("receipt") ? 1 : 0;
            else throw new AssertionError(sql);
            return type.cast(value);
        }
        @Override public int update(String sql, Object... args) {
            writes.add(sql);
            if (sql.startsWith("INSERT INTO operation_execution_binding")) { if (fault.equals("insert-failure")) throw new IllegalStateException("Injected write failure"); bindings.add(row("execution_point", args[0], "action", args[1], "revision", 6L)); }
            else if (sql.startsWith("INSERT INTO api_resource_binding")) http.add(row("id", args[0], "binding_id", "NativeDemoUsage", "http_method", "GET", "route_template", args[1], "variable_types", "{\"commandId\":\"UUID\"}", "tenant_execution_point", args[2], "platform_execution_point", args[3], "resource_expression", "{commandId}", "scope", "PLATFORM_OR_TENANT", "credential_admission", "HTTP_AND_FINAL_PEP"));
            else if (sql.startsWith("INSERT INTO api_endpoint(")) { lastId++; endpoints.put(lastId, row("id", lastId, "tenant_id", args[0], "resource_level", args[1], "name", args[2], "title", args[3], "uri", args[4], "uri_shape", args[5], "required_permission_id", args[6], "method", "GET", "enabled", true, "requirements_revision", 1L)); }
            else if (sql.startsWith("INSERT INTO api_endpoint_permission_requirement")) {
                long permission = ((Number) args[2]).longValue(), api = ((Number) args[1]).longValue(); var target = NativeDemoCommandResultConfigurationMigration.TARGETS.stream().filter(t -> t.permission() == permission).findFirst().orElseThrow();
                apiRequirements.put(api, new ArrayList<>(List.of(requirement(target, "api_endpoint", api))));
            } else if (sql.startsWith("INSERT INTO ui_action_api_dependency")) {
                long owner = ((Number) args[0]).longValue(), api = ((Number) args[1]).longValue(); var target = NativeDemoCommandResultConfigurationMigration.TARGETS.stream().filter(t -> t.owner() == owner).findFirst().orElseThrow();
                dependencies.get(owner).add(dependency(target, api, "AUXILIARY_READ", args[3].toString()));
            } else if (sql.startsWith("UPDATE ui_action")) { if (fault.equals("owner-cas")) return 0; var owner = owners.get(((Number) args[0]).longValue()); owner.put("dependency_revision", ((Number) owner.get("dependency_revision")).longValue() + 1); }
            else if (sql.startsWith("UPDATE operation_definition")) { definitions.forEach(r -> r.put("revision", 7L)); return definitions.size(); }
            else if (sql.startsWith("UPDATE operation_execution_binding")) { bindings.forEach(r -> r.put("revision", 7L)); return bindings.size(); }
            else if (sql.startsWith("UPDATE operation_configuration_head")) { if (fault.equals("head-cas")) return 0; }
            else if (sql.startsWith("INSERT INTO runtime_version_signal")) { }
            else if (sql.startsWith("INSERT INTO operation_configuration_migration_receipt")) { if (fault.equals("receipt-insert")) return 0; receipt = args[1].toString(); receiptSha = args[2].toString(); }
            else throw new AssertionError(sql);
            return 1;
        }
    }
}
