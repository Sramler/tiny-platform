package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.*;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.*;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;

/** Frozen, reviewed deployment repair. Adds declarations of existing checks; never creates authority. */
public final class ApiCompositeExecutionRequirementsMigration implements CustomTaskChange {
    static final String ID = "512-api-composite-execution-requirements";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    record Deployment(String database, String serverUuid) {}
    record Configuration(long revision, String digest) {}
    record Requirement(long id, Long tenant, long endpoint, int group, int sort, long permissionId,
                       int negated, String action, int enabled) {}
    record Addition(String point, String action, long permissionId) {}
    record Entry(long id, Long tenant, String scope, String name, String method, String uri, String shape,
                 Long primaryPermissionId, long revision, int enabled, String point,
                 Requirement before, List<Addition> additions) {}
    record Manifest(String migration, Deployment deployment, Configuration configuration, List<Entry> entries) {}
    private record Held(Entry entry, Map<String,Object> endpoint, List<Map<String,Object>> requirements) {}

    @Override public void execute(Database database) throws CustomChangeException {
        try {
            Connection connection = ((JdbcConnection) database.getConnection()).getUnderlyingConnection();
            require(!connection.getAutoCommit(), "Transactional migration required");
            migrate(new JdbcTemplate(new SingleConnectionDataSource(connection, true)), manifest());
        } catch (Exception failure) {
            throw new CustomChangeException("Reviewed API composite requirements repair refused; transaction must roll back", failure);
        }
    }

    static Manifest manifest() {
        try (var source = ApiCompositeExecutionRequirementsMigration.class.getResourceAsStream(ID + ".json")) {
            require(source != null, "Frozen reviewed manifest required");
            var result = JSON.readValue(new String(source.readAllBytes(), StandardCharsets.UTF_8), Manifest.class);
            require(ID.equals(result.migration()) && result.entries().size() == 72, "Exact reviewed 72-entry manifest required");
            require(result.entries().stream().map(Entry::id).distinct().count() == 72, "Unique reviewed endpoint IDs required");
            require(result.entries().stream().mapToInt(e -> e.additions().size()).sum() == 120, "Exact reviewed 120 additions required");
            return result;
        } catch (java.io.IOException failure) { throw new IllegalStateException("Frozen reviewed manifest unavailable", failure); }
    }

    static void migrate(JdbcTemplate jdbc, Manifest manifest) {
        var deployment = jdbc.queryForMap("SELECT DATABASE() databaseName,@@server_uuid serverUuid");
        require(manifest.deployment().database().equals(deployment.get("databaseName"))
            && manifest.deployment().serverUuid().equals(deployment.get("serverUuid")), "Reviewed deployment identity differs; collect and review a new inventory");
        var policy = one(jdbc.queryForList("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE"));
        var configuration = one(jdbc.queryForList("SELECT revision,digest FROM operation_configuration_head WHERE id=1 AND enabled=TRUE FOR UPDATE"));
        require(number(configuration, "revision") == manifest.configuration().revision()
            && manifest.configuration().digest().equals(configuration.get("digest")), "Reviewed operation configuration changed");
        require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_configuration_migration_receipt WHERE migration_id=?", Long.class, ID) == 0,
            "Migration receipt already exists");

        var held = new ArrayList<Held>();
        // Validate the entire bounded inventory under locks before the first mutation.
        for (var entry : manifest.entries().stream().sorted(Comparator.comparingLong(Entry::id)).toList()) {
            require(entry.before().endpoint() == entry.id() && entry.before().group() == 0 && entry.before().negated() == 0
                && entry.enabled() == 1 && entry.before().enabled() == 1 && !entry.additions().isEmpty(), "Reviewed primary-only manifest required");
            var endpoint = one(jdbc.queryForList("SELECT * FROM api_endpoint WHERE id=? FOR UPDATE", entry.id()));
            require(exactEndpoint(endpoint, entry), "Reviewed endpoint changed: " + entry.id());
            String column = "PLATFORM".equals(entry.scope()) ? "platform_execution_point" : "tenant_execution_point";
            require("PLATFORM".equals(entry.scope()) && entry.tenant() == null || "TENANT".equals(entry.scope()) && entry.tenant() != null,
                "Runtime scope required");
            var binding = one(jdbc.queryForList("SELECT id," + column + " execution_point FROM api_resource_binding "
                + "WHERE BINARY http_method=BINARY ? AND BINARY REGEXP_REPLACE(route_template,'[{][^}]+[}]','{}')=BINARY ? "
                + "AND scope IN (?,'PLATFORM_OR_TENANT') FOR SHARE", entry.method(), entry.shape(), entry.scope()));
            require(entry.point().equals(binding.get("execution_point")), "Reviewed HTTP execution mapping changed: " + entry.id());
            require(jdbc.queryForObject("SELECT COUNT(*) FROM api_resource_execution WHERE binding_row_id=?", Long.class, binding.get("id")) == 0,
                "Unexpected command branches: " + entry.id());
            mapping(jdbc, entry.point(), entry.before().action(), manifest.configuration().revision());
            permission(jdbc, entry.before().permissionId(), entry.tenant(), entry.before().action());
            var before = requirements(jdbc, entry.id());
            require(exactPrimary(before, entry), "Only the reviewed primary-only declaration may be converted: " + entry.id());
            var addedIds = new HashSet<Long>();
            for (var addition : entry.additions()) {
                require(addedIds.add(addition.permissionId()) && addition.permissionId() != entry.before().permissionId(), "Distinct supplemental permissions required");
                mapping(jdbc, addition.point(), addition.action(), manifest.configuration().revision());
                permission(jdbc, addition.permissionId(), entry.tenant(), addition.action());
            }
            held.add(new Held(entry, endpoint, before));
        }

        var changes = new ArrayList<Map<String,Object>>();
        var scopes = new LinkedHashMap<String,Entry>();
        for (var item : held) {
            var entry = item.entry();
            int sort = entry.before().sort();
            for (var addition : entry.additions()) {
                sort = Math.incrementExact(sort);
                require(jdbc.update("INSERT INTO api_endpoint_permission_requirement(tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated) VALUES(?,?,0,?,?,FALSE)",
                    entry.tenant(), entry.id(), sort, addition.permissionId()) == 1, "Supplemental prerequisite insert failed");
            }
            // Preserve the legacy primary reference, original requirement ID, grouping and negation.
            require(jdbc.update("UPDATE api_endpoint SET requirements_revision=requirements_revision+1 WHERE id=? AND tenant_id <=> ? AND requirements_revision=? AND required_permission_id <=> ?",
                entry.id(), entry.tenant(), entry.revision(), entry.primaryPermissionId()) == 1, "Requirements revision changed");
            var after = requirements(jdbc, entry.id());
            require(exactAfter(after, entry), "Persisted supplemental closure differs from reviewed plan: " + entry.id());
            var endpointAfter = one(jdbc.queryForList("SELECT * FROM api_endpoint WHERE id=? FOR UPDATE", entry.id()));
            require(number(endpointAfter, "requirements_revision") == Math.addExact(entry.revision(), 1)
                && sameNumber(endpointAfter.get("required_permission_id"), entry.primaryPermissionId()), "Primary reference or revision changed");
            var change = new LinkedHashMap<String,Object>();
            change.put("endpointBefore", item.endpoint()); change.put("requirementsBefore", item.requirements());
            change.put("endpointAfter", endpointAfter); change.put("requirementsAfter", after); change.put("reviewedAdditions", entry.additions());
            changes.add(change); scopes.put(entry.scope() + ":" + entry.tenant(), entry);
        }
        for (var scope : scopes.values()) jdbc.update("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) VALUES('MENU_CONFIG',?,?,?,UUID(),1,?,NOW(),NOW()) ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason=VALUES(reason),updated_at=NOW()",
            scope.tenant(), scope.scope(), scope.tenant(), ID);
        var receipt = new LinkedHashMap<String,Object>();
        receipt.put("migration", ID); receipt.put("deployment", deployment); receipt.put("policyHead", policy); receipt.put("configurationHead", configuration);
        receipt.put("reviewedManifestSha256", JdbcOperationConfiguration.sha(JSON.writeValueAsString(manifest)));
        receipt.put("changes", changes); receipt.put("endpointCount", held.size());
        receipt.put("addedRequirementCount", held.stream().mapToInt(h -> h.entry().additions().size()).sum());
        String document = JSON.writeValueAsString(receipt);
        require(jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)",
            ID, document, JdbcOperationConfiguration.sha(document)) == 1, "Immutable migration receipt insert failed");
    }

    private static void mapping(JdbcTemplate jdbc, String point, String action, long revision) {
        require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_execution_binding WHERE execution_point=? AND BINARY action=BINARY ? AND revision=?",
            Long.class, point, action, revision) == 1, "Reviewed operation mapping changed: " + point);
    }
    private static void permission(JdbcTemplate jdbc, long id, Long tenant, String action) {
        var row = one(jdbc.queryForList("SELECT id FROM permission WHERE tenant_id <=> ? AND enabled=TRUE AND BINARY permission_code=BINARY ? FOR SHARE", tenant, action));
        require(number(row, "id") == id, "Reviewed stable permission ID changed: " + action);
    }
    private static List<Map<String,Object>> requirements(JdbcTemplate jdbc, long id) {
        return jdbc.queryForList("SELECT r.*,p.permission_code FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.api_endpoint_id=? ORDER BY r.id FOR UPDATE", id);
    }
    static boolean exactEndpoint(Map<String,Object> row, Entry entry) {
        return number(row, "id") == entry.id() && sameNumber(row.get("tenant_id"), entry.tenant())
            && entry.scope().equals(row.get("resource_level")) && entry.name().equals(row.get("name"))
            && entry.method().equals(row.get("method")) && entry.uri().equals(row.get("uri")) && entry.shape().equals(row.get("uri_shape"))
            && explicitTrue(row.get("enabled")) && number(row, "requirements_revision") == entry.revision()
            && sameNumber(row.get("required_permission_id"), entry.primaryPermissionId());
    }
    static boolean exactPrimary(List<Map<String,Object>> rows, Entry entry) {
        if (rows.size() != 1) return false;
        var row = rows.getFirst(); var expected = entry.before();
        return number(row, "id") == expected.id() && number(row, "api_endpoint_id") == entry.id()
            && sameNumber(row.get("tenant_id"), entry.tenant()) && number(row, "permission_id") == expected.permissionId()
            && number(row, "requirement_group") == expected.group() && number(row, "sort_order") == expected.sort()
            && explicitFalse(row.get("negated")) && expected.action().equals(row.get("permission_code"));
    }
    static boolean exactAfter(List<Map<String,Object>> rows, Entry entry) {
        if (rows.size() != entry.additions().size() + 1) return false;
        var original = rows.stream().filter(row -> number(row, "id") == entry.before().id()).toList();
        if (!exactPrimary(original, entry)) return false;
        for (int index = 0; index < entry.additions().size(); index++) {
            var addition = entry.additions().get(index);
            var matching = rows.stream().filter(row -> number(row, "permission_id") == addition.permissionId()).toList();
            if (matching.size() != 1) return false;
            var row = matching.getFirst();
            if (number(row, "api_endpoint_id") != entry.id() || !sameNumber(row.get("tenant_id"), entry.tenant())
                || number(row, "requirement_group") != 0 || number(row, "sort_order") != Math.addExact(entry.before().sort(), index + 1)
                || !explicitFalse(row.get("negated")) || !addition.action().equals(row.get("permission_code"))) return false;
        }
        return true;
    }
    private static boolean sameNumber(Object actual, Number expected) { return actual == null ? expected == null : expected != null && actual instanceof Number n && n.longValue() == expected.longValue(); }
    private static boolean explicitTrue(Object value) { return Boolean.TRUE.equals(value) || value instanceof Number n && n.longValue() == 1; }
    private static boolean explicitFalse(Object value) { return Boolean.FALSE.equals(value) || value instanceof Number n && n.longValue() == 0; }
    private static long number(Map<String,Object> row, String field) { return ((Number) row.get(field)).longValue(); }
    private static Map<String,Object> one(List<Map<String,Object>> rows) { require(rows.size() == 1, "Exact unique reviewed row required"); return rows.getFirst(); }
    private static void require(boolean value, String message) { if (!value) throw new IllegalStateException(message); }
    @Override public String getConfirmationMessage() { return "Recorded 72 reviewed composite API closures and 120 supplemental requirements without grant changes"; }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor accessor) {}
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
}
