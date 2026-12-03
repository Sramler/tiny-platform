package com.tiny.platform.boot.pbac;

import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement;
import com.tiny.platform.accesscontrol.domain.pbac.OperationContracts;
import com.tiny.platform.accesscontrol.infrastructure.jpa.navigation.JdbcApiExecutionRequirements;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import com.tiny.platform.core.oauth.config.DefaultSecurityConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Opt-in deployment consistency probe: SELECT only; never seed, grant, repair or accept an unknown contract. */
class ApiExecutionContractReadOnlyMySqlIT {
    @Test void reviewedEntriesMatchActualRequirementsAndUnreviewedEntriesRemainExplicit() throws Exception {
        if (!"1".equals(System.getenv("RUN_API_CONTRACT_READ_ONLY_MYSQL_IT"))
                || !"tiny_web".equals(System.getenv("DB_NAME"))) {
            throw new IllegalStateException("Explicit read-only tiny_web API contract verification required");
        }
        String expectedServer = required("DB_SERVER_UUID");
        String url = "jdbc:mysql://" + env("DB_HOST", "127.0.0.1") + ":" + env("DB_PORT", "3306")
            + "/tiny_web?allowPublicKeyRetrieval=true&useSSL=false&connectTimeout=5000&socketTimeout=30000";
        try (var connection = DriverManager.getConnection(url, env("DB_USER", "root"), required("DB_PASSWORD"))) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(java.sql.Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try {
                var source = new SingleConnectionDataSource(connection, true);
                var jdbc = new JdbcTemplate(source);
                jdbc.setQueryTimeout(20);
                assertTrue(connection.isReadOnly());
                assertEquals("tiny_web", jdbc.queryForObject("SELECT DATABASE()", String.class));
                assertEquals(expectedServer, jdbc.queryForObject("SELECT @@server_uuid", String.class));
                var registry = new JdbcOperationConfiguration(source).readInExistingJdbcTransaction();
                var validator = new JdbcApiExecutionRequirements(jdbc, registry);
                var modules = OperationContracts.modules();
                var moduleByPoint = new TreeMap<String, String>();
                var reviewed = new TreeSet<String>();
                modules.forEach(module -> module.operations().forEach(contract -> {
                    contract.executionPoints().forEach(point -> moduleByPoint.put(point, module.id()));
                    reviewed.addAll(contract.entryChecks().keySet());
                }));
                var endpoints = jdbc.queryForList("SELECT id,tenant_id,resource_level,method,uri FROM api_endpoint WHERE enabled=TRUE ORDER BY id");
                var details = new ArrayList<Map<String, Object>>();
                var failures = new ArrayList<Map<String, Object>>();
                for (var endpoint : endpoints) {
                    long id = ((Number) endpoint.get("id")).longValue();
                    Long tenant = endpoint.get("tenant_id") == null ? null : ((Number) endpoint.get("tenant_id")).longValue();
                    String scope = Objects.toString(endpoint.get("resource_level"));
                    var row = new LinkedHashMap<String, Object>();
                    row.put("id", id); row.put("tenant", tenant); row.put("scope", scope);
                    row.put("method", endpoint.get("method")); row.put("uri", endpoint.get("uri"));
                    // Tenant-null TENANT carriers are historical templates, not PLATFORM endpoints.
                    // Authentication routes use the existing security-chain classifier, not an ad hoc allowlist.
                    var protocol = DefaultSecurityConfig.classifyAuthenticationProtocol(new MockHttpServletRequest(
                        Objects.toString(endpoint.get("method")), Objects.toString(endpoint.get("uri"))));
                    if ("TENANT".equals(scope) && tenant == null || protocol.isPresent()) {
                        row.put("points", List.of()); row.put("unreviewedPoints", List.of());
                        row.put("status", protocol.isPresent() ? "AUTHENTICATION_PROTOCOL" : "TEMPLATE_NOT_RUNTIME");
                        protocol.ifPresent(value -> row.put("protocol", value));
                        details.add(row);
                        continue;
                    }
                    String column = "PLATFORM".equals(scope) ? "platform_execution_point" : "tenant_execution_point";
                    var binding = jdbc.queryForList("SELECT b.id binding_id,CASE WHEN x.binding_row_id IS NULL THEN b."
                        + column + " ELSE x." + column + " END execution_point FROM api_endpoint a "
                        + "JOIN api_resource_binding b ON BINARY b.http_method=BINARY a.method "
                        + "AND BINARY REGEXP_REPLACE(b.route_template,'[{][^}]+[}]','{}')=BINARY a.uri_shape "
                        + "LEFT JOIN api_resource_execution x ON x.binding_row_id=b.id "
                        + "WHERE a.id=? AND b.scope IN (?,'PLATFORM_OR_TENANT') ORDER BY b.id,x.command_key", id, scope);
                    var points = binding.stream().map(item -> Objects.toString(item.get("execution_point"), "")).distinct().sorted().toList();
                    var unknown = points.stream().filter(point -> !reviewed.contains(point)).toList();
                    row.put("points", points); row.put("unreviewedPoints", unknown);
                    var branches = new TreeMap<String, Object>();
                    for (String point : points) if (reviewed.contains(point)) {
                        var checks = OperationContracts.conditionalChecks(point, registry);
                        if (!checks.isEmpty()) branches.put(point, checks);
                    }
                    row.put("conditionalChecks", branches);
                    row.put("status", unknown.isEmpty() ? "REVIEWED" : "UNREVIEWED");
                    var requirements = jdbc.query("SELECT requirement_group,permission_id,negated "
                        + "FROM api_endpoint_permission_requirement WHERE api_endpoint_id=? AND tenant_id <=> ? ORDER BY requirement_group,id",
                        (rs, index) -> new Requirement(rs.getInt(1), rs.getLong(2), rs.getBoolean(3)), id, tenant);
                    try {
                        // Reuse the production SQL and expression comparison; this method never writes.
                        validator.validateChange(id, tenant, requirements);
                    } catch (RuntimeException failure) {
                        row.put("status", "INVALID"); row.put("reason", failure.getMessage());
                        failures.add(row);
                    }
                    details.add(row);
                }
                var report = new LinkedHashMap<String, Object>();
                report.put("capturedAt", Instant.now().toString()); report.put("mode", "read-only; rollback");
                report.put("database", "tiny_web"); report.put("serverUuid", expectedServer);
                report.put("configurationFingerprint", registry.configurationVersion());
                report.put("installedPoints", moduleByPoint.size()); report.put("reviewedPoints", reviewed.size());
                report.put("endpointCount", endpoints.size()); report.put("invalidCount", failures.size());
                report.put("classificationCounts", details.stream().collect(java.util.stream.Collectors.groupingBy(
                    row -> row.get("status").toString(), TreeMap::new, java.util.stream.Collectors.counting())));
                report.put("unreviewedEndpointCount", details.stream().filter(row -> !((List<?>) row.get("unreviewedPoints")).isEmpty()).count());
                report.put("coverageMeaning", "Code-reviewed unconditional and server-selected conditional checks; not proof of live execution or a grant");
                report.put("entryModules", moduleByPoint); report.put("entries", details);
                String output = System.getenv("API_CONTRACT_READ_ONLY_REPORT");
                if (output != null && !output.isBlank()) Files.writeString(Path.of(output), JsonMapper.builder().build()
                    .writerWithDefaultPrettyPrinter().writeValueAsString(report) + "\n");
                assertFalse(endpoints.isEmpty(), "Live inventory must not silently be empty");
                assertFalse(reviewed.isEmpty(), "Reviewed coverage must not silently be empty");
                assertEquals(List.of(), failures, "Reviewed API requirements disagree with actual execution checks");
                assertEquals(0L, details.stream().filter(row -> !((List<?>) row.get("unreviewedPoints")).isEmpty()).count(),
                    "Runtime API entries must not silently remain unreviewed");
            } finally {
                connection.rollback();
            }
        }
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalStateException(key + " required");
        return value;
    }
    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
