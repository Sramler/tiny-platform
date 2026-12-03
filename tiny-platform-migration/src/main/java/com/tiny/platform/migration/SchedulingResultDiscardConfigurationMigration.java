package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.domain.pbac.FieldAccess;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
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

/** Reviewed configuration only: no role, assignment, source, policy or account authority is created. */
public final class SchedulingResultDiscardConfigurationMigration implements CustomTaskChange {
    static final String ID = "513-scheduling-result-discard-configuration";
    static final String BEFORE_DIGEST = "81bbf7a09ff32aa6b199ff865fdc6a978f952b4d0f372d7549098bc57996a886";
    static final String SERVER_UUID = "dc67ad14-9914-11f0-8286-9863279b9310";
    static final String ROUTE = "/scheduling/execution-log/{}/control";
    static final String GESTURE = "scheduling-execution-discard-result";
    static final long BEFORE_REVISION = 5, AFTER_REVISION = 6;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    record Endpoint(long id, Long tenant, long pause, long resume, long terminate) {
        String scope() { return tenant == null ? "PLATFORM" : "TENANT"; }
        String prefix() { return tenant == null ? "platform:" : ""; }
        String action() { return prefix() + "scheduling:result:discard"; }
        String point() { return (tenant == null ? "platform" : "tenant") + ".scheduling.execution.discard-result"; }
    }
    record Gesture(long existing, long page, Long parent, long readApi, String path, Endpoint endpoint) {}
    static final List<Endpoint> ENDPOINTS = List.of(
        new Endpoint(20597, 1L, 21442, 21449, 20122), new Endpoint(20598, null, 21459, 21460, 21461),
        new Endpoint(20599, 3L, 21443, 21450, 20124), new Endpoint(21760, 5L, 21444, 21451, 21456),
        new Endpoint(21761, 6L, 21445, 21452, 21457), new Endpoint(21762, 7L, 21446, 21453, 21458));
    static final List<Gesture> GESTURES = List.of(
        new Gesture(9753, 320, 9489L, 20592, "/platform/scheduling", ENDPOINTS.get(1)),
        new Gesture(9889, 39, null, 20591, "/scheduling/task", ENDPOINTS.getFirst()));
    private record Held(Endpoint plan, Map<String,Object> endpoint, List<Map<String,Object>> requirements) {}

    @Override public void execute(Database database) throws CustomChangeException {
        try {
            Connection connection = ((JdbcConnection) database.getConnection()).getUnderlyingConnection();
            require(!connection.getAutoCommit(), "Transactional migration required");
            migrate(new JdbcTemplate(new SingleConnectionDataSource(connection, true)));
        } catch (Exception failure) {
            throw new CustomChangeException("Result discard configuration refused; Liquibase transaction must roll back", failure);
        }
    }

    static void migrate(JdbcTemplate jdbc) {
        var deployment = jdbc.queryForMap("SELECT DATABASE() databaseName,@@server_uuid serverUuid");
        require(ReviewedMigrationDeployment.matches(ID, SERVER_UUID, BEFORE_DIGEST, deployment), "Reviewed deployment differs");
        var policy = one(jdbc.queryForList("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE"));
        var head = one(jdbc.queryForList("SELECT revision,digest FROM operation_configuration_head WHERE id=1 AND enabled=TRUE FOR UPDATE"));
        require(number(head,"revision") == BEFORE_REVISION && BEFORE_DIGEST.equals(head.get("digest")), "Reviewed configuration head changed");
        var definitions = definitions(jdbc); var bindings = bindings(jdbc);
        require(BEFORE_DIGEST.equals(digest(definitions, bindings, BEFORE_REVISION)), "Full configuration digest differs");
        require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_configuration_migration_receipt WHERE migration_id=?", Long.class, ID) == 0, "Receipt already exists");
        var route = one(jdbc.queryForList("SELECT * FROM api_resource_binding WHERE id=184 FOR UPDATE"));
        require("POST".equals(route.get("http_method")) && "/scheduling/execution-log/{log}/control".equals(route.get("route_template"))
            && "PLATFORM_OR_TENANT".equals(route.get("scope")) && "{log}".equals(route.get("resource_expression"))
            && "SCOPE_ONLY".equals(route.get("credential_admission"))
            && "tenant.scheduling.execution.pause".equals(route.get("tenant_execution_point"))
            && "platform.scheduling.execution.pause".equals(route.get("platform_execution_point")), "Shared route identity changed");
        var commands = commands(jdbc);
        require(exactPhysicalCommands(commands), "Physical command branches changed");
        var endpointRows = jdbc.queryForList("SELECT * FROM api_endpoint WHERE method='POST' AND BINARY uri_shape=BINARY ? ORDER BY id FOR UPDATE", ROUTE);
        require(endpointRows.size() == ENDPOINTS.size(), "Shared route carrier inventory changed");
        var held = new ArrayList<Held>();
        // Finish all scope, expression, collision and parent-chain checks before the first write.
        for (var plan : ENDPOINTS) {
            var endpoint = one(endpointRows.stream().filter(r -> number(r,"id") == plan.id()).toList());
            scope(endpoint, plan);
            require(truth(endpoint.get("enabled")) && "POST".equals(endpoint.get("method")) && ROUTE.equals(endpoint.get("uri_shape"))
                && "/scheduling/execution-log/{instanceId}/control".equals(endpoint.get("uri")), "Carrier route changed");
            var requirements = requirements(jdbc, plan.id());
            require(exactPhysicalRequirements(requirements, plan), "Existing command expression changed");
            require(jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE BINARY permission_code=BINARY ? AND tenant_id <=> ?", Long.class, plan.action(), plan.tenant()) == 0, "New permission collision");
            held.add(new Held(plan, endpoint, requirements));
        }
        var parents = new ArrayList<Map<String,Object>>();
        for (var gesture : GESTURES) validateGesture(jdbc, gesture, parents);
        for (boolean platform : List.of(false, true)) {
            String prefix = platform ? "platform:" : "";
            var original = one(definitions.stream().filter(d -> (prefix + "scheduling:execution:terminate").equals(d.get("action"))).toList());
            require("scheduling-handler-control".equals(original.get("resource_type")) && original.get("field_capabilities_document") == null, "Handler schema changed");
            require(definitions.stream().noneMatch(d -> (prefix + "scheduling:result:discard").equals(d.get("action"))), "New operation collision");
            require(bindings.stream().noneMatch(b -> ((platform ? "platform" : "tenant") + ".scheduling.execution.discard-result").equals(b.get("execution_point"))), "New execution point collision");
        }

        for (boolean platform : List.of(false, true)) {
            String prefix = platform ? "platform:" : "";
            var schema = one(definitions.stream().filter(d -> (prefix + "scheduling:execution:terminate").equals(d.get("action"))).toList());
            // Reuse only the verified fact types, never a grant, condition or positive policy.
            changed(jdbc.update("INSERT INTO operation_definition(action,resource_type,attribute_document,tenant_template_allowed,revision,field_capabilities_document) VALUES(?,'scheduling-handler-control',?,FALSE,?,NULL)", prefix + "scheduling:result:discard", schema.get("attribute_document"), BEFORE_REVISION));
            changed(jdbc.update("INSERT INTO operation_execution_binding(execution_point,action,revision) VALUES(?,?,?)", (platform ? "platform" : "tenant") + ".scheduling.execution.discard-result", prefix + "scheduling:result:discard", BEFORE_REVISION));
        }
        changed(jdbc.update("INSERT INTO api_resource_execution(binding_row_id,command_key,tenant_execution_point,platform_execution_point) VALUES(184,'DISCARD_RESULT','tenant.scheduling.execution.discard-result','platform.scheduling.execution.discard-result')"));
        var changes = new ArrayList<Map<String,Object>>(); var permissions = new HashMap<Long,Long>();
        for (var item : held) {
            var plan = item.plan();
            changed(jdbc.update("INSERT INTO permission(permission_code,permission_name,module_code,action_code,permission_type,enabled,built_in_flag,tenant_id) VALUES(?,'放弃未接受结果并保留占用','scheduling','discard','OTHER',TRUE,TRUE,?)", plan.action(), plan.tenant()));
            long permission = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class); permissions.put(plan.id(), permission);
            changed(jdbc.update("INSERT INTO api_endpoint_permission_requirement(tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated) VALUES(?,?,3,1,?,FALSE)", plan.tenant(), plan.id(), permission));
            changed(jdbc.update("UPDATE api_endpoint SET requirements_revision=requirements_revision+1 WHERE id=? AND requirements_revision=? AND required_permission_id <=> ?", plan.id(), item.endpoint().get("requirements_revision"), item.endpoint().get("required_permission_id")));
            var after = requirements(jdbc, plan.id());
            require(after.size() == 4 && after.containsAll(item.requirements()), "Existing requirements not preserved");
            var added = one(after.stream().filter(r -> number(r,"permission_id") == permission).toList());
            require(number(added,"requirement_group") == 3 && number(added,"sort_order") == 1 && falsity(added.get("negated"))
                && plan.action().equals(added.get("permission_code")) && sameNumber(added.get("tenant_id"), plan.tenant()), "New command alternative differs");
            var change = new LinkedHashMap<String,Object>(); change.put("endpointBefore", item.endpoint());
            change.put("requirementsBefore", item.requirements()); change.put("requirementsAfter", after); change.put("permissionId", permission); change.put("executionPoint", plan.point()); changes.add(change);
        }
        var gestures = new ArrayList<Map<String,Object>>();
        for (var gesture : GESTURES) {
            var plan = gesture.endpoint(); long permission = permissions.get(plan.id());
            changed(jdbc.update("INSERT INTO ui_action(tenant_id,resource_level,name,title,action_key,page_path,parent_menu_id,parent_ui_action_id,sort,enabled,presentation_kind,dependency_revision,dependency_declared,requirements_revision,required_permission_id,created_at,updated_at) VALUES(?,?,?,'放弃结果并保留占用',?,?,?,?,100,TRUE,'UI_ACTION',1,TRUE,1,?,NOW(),NOW())", plan.tenant(), plan.scope(), GESTURE, GESTURE, gesture.path(), gesture.page(), gesture.parent(), permission));
            long ui = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
            changed(jdbc.update("INSERT INTO ui_action_permission_requirement(tenant_id,ui_action_id,requirement_group,sort_order,permission_id,negated) VALUES(?,?,0,0,?,FALSE)", plan.tenant(), ui, permission));
            changed(jdbc.update("INSERT INTO ui_action_api_dependency(ui_action_id,api_endpoint_id,dependency_usage,dependency_purpose,authorization_relation,business_action,execution_point) VALUES(?,?,'REQUIRED','EXECUTE','CURRENT_ACTION',?,?)", ui, plan.id(), plan.action(), plan.point()));
            changed(jdbc.update("INSERT INTO ui_action_api_dependency(ui_action_id,api_endpoint_id,dependency_usage,dependency_purpose,authorization_relation,business_action,execution_point) VALUES(?,?,'REQUIRED','AUXILIARY_READ','INDEPENDENT_ACTION',?,?)", ui, gesture.readApi(), plan.prefix() + "scheduling:log:read", (plan.tenant() == null ? "platform" : "tenant") + ".scheduling.log.read"));
            gestures.add(Map.of("id", ui, "plan", gesture, "permissionId", permission));
        }
        // Existing declaration bodies and all old execution mappings remain byte-for-byte equivalent except revision.
        jdbc.update("UPDATE operation_definition SET revision=?", AFTER_REVISION);
        jdbc.update("UPDATE operation_execution_binding SET revision=?", AFTER_REVISION);
        var afterDefinitions = definitions(jdbc); var afterBindings = bindings(jdbc);
        require(preservedConfiguration(definitions, bindings, afterDefinitions, afterBindings), "Original operation configuration changed");
        for (boolean platform : List.of(false, true)) {
            String prefix = platform ? "platform:" : "", action = prefix + "scheduling:result:discard";
            String point = (platform ? "platform" : "tenant") + ".scheduling.execution.discard-result";
            var original = one(definitions.stream().filter(d -> (prefix + "scheduling:execution:terminate").equals(d.get("action"))).toList());
            var added = one(afterDefinitions.stream().filter(d -> action.equals(d.get("action"))).toList());
            require("scheduling-handler-control".equals(added.get("resource_type")) && falsity(added.get("tenant_template_allowed"))
                && Objects.equals(original.get("attribute_document"), added.get("attribute_document")) && added.get("field_capabilities_document") == null,
                "New operation types or template eligibility changed");
            var mapped = one(afterBindings.stream().filter(b -> point.equals(b.get("execution_point"))).toList());
            require(action.equals(mapped.get("action")), "New administrative mapping changed");
        }
        String digest = digest(afterDefinitions, afterBindings, AFTER_REVISION);
        changed(jdbc.update("UPDATE operation_configuration_head SET revision=?,digest=? WHERE id=1 AND revision=? AND digest=?", AFTER_REVISION, digest, BEFORE_REVISION, BEFORE_DIGEST));
        var commandsAfter = commands(jdbc);
        require(commandsAfter.size() == 4 && commandsAfter.containsAll(commands), "Original physical commands changed");
        var administrative = one(commandsAfter.stream().filter(c -> "DISCARD_RESULT".equals(c.get("command_key"))).toList());
        require(number(administrative,"binding_row_id") == 184
            && "tenant.scheduling.execution.discard-result".equals(administrative.get("tenant_execution_point"))
            && "platform.scheduling.execution.discard-result".equals(administrative.get("platform_execution_point")), "Administrative command branch changed");
        for (var plan : ENDPOINTS) jdbc.update("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) VALUES('MENU_CONFIG',?,?,?,UUID(),1,?,NOW(),NOW()) ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason=VALUES(reason),updated_at=NOW()", plan.tenant(), plan.scope(), plan.tenant(), ID);
        var receipt = new LinkedHashMap<String,Object>();
        receipt.put("migration", ID); receipt.put("deployment", deployment); receipt.put("policyHead", policy);
        receipt.put("beforeHead", head); receipt.put("revision", AFTER_REVISION); receipt.put("digest", digest);
        receipt.put("definitionsBefore", definitions); receipt.put("bindingsBefore", bindings);
        receipt.put("definitionsAfter", afterDefinitions); receipt.put("bindingsAfter", afterBindings);
        receipt.put("httpBindingBefore", route); receipt.put("commandsBefore", commands); receipt.put("commandsAfter", commandsAfter);
        receipt.put("carriers", changes); receipt.put("parentChainBefore", parents); receipt.put("newGestures", gestures);
        receipt.put("grantsCreated", 0); receipt.put("sourcesActivated", 0); receipt.put("tenantTemplateAllowed", false);
        String document = JSON.writeValueAsString(receipt);
        changed(jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)", ID, document, JdbcOperationConfiguration.sha(document)));
    }

    private static void validateGesture(JdbcTemplate jdbc, Gesture gesture, List<Map<String,Object>> parents) {
        var plan = gesture.endpoint();
        var existing = one(jdbc.queryForList("SELECT * FROM ui_action WHERE id=? FOR UPDATE", gesture.existing()));
        scope(existing, plan);
        require(truth(existing.get("enabled")) && "scheduling-execution-terminate".equals(existing.get("action_key"))
            && gesture.path().equals(existing.get("page_path")) && number(existing,"parent_menu_id") == gesture.page()
            && sameNumber(existing.get("parent_ui_action_id"), gesture.parent()), "Reviewed gesture lineage changed");
        parents.add(existing);
        if (gesture.parent() != null) {
            var tab = one(jdbc.queryForList("SELECT * FROM ui_action WHERE id=? FOR UPDATE", gesture.parent())); scope(tab, plan);
            require(truth(tab.get("enabled")) && "TAB".equals(tab.get("presentation_kind")) && "scheduling-logs".equals(tab.get("action_key"))
                && gesture.path().equals(tab.get("page_path")) && number(tab,"parent_menu_id") == gesture.page() && tab.get("parent_ui_action_id") == null, "Reviewed tab parent changed"); parents.add(tab);
        }
        Long id = gesture.page(); var seen = new HashSet<Long>();
        while (id != null && id != 0) {
            require(seen.add(id) && seen.size() <= 32, "Invalid menu ancestry");
            var menu = one(jdbc.queryForList("SELECT * FROM menu WHERE id=? FOR UPDATE", id)); scope(menu, plan);
            require(truth(menu.get("enabled")) && (number(menu,"type") == 0 || number(menu,"type") == 1), "Invalid menu parent");
            if (id == gesture.page()) require(number(menu,"type") == 1 && gesture.path().equals(menu.get("path")), "Reviewed page changed");
            parents.add(menu); id = menu.get("parent_id") == null ? null : number(menu,"parent_id");
        }
        var read = one(jdbc.queryForList("SELECT * FROM api_endpoint WHERE id=? FOR UPDATE", gesture.readApi())); scope(read, plan);
        require(truth(read.get("enabled")) && "GET".equals(read.get("method")) && ROUTE.equals(read.get("uri_shape")), "Status read carrier changed");
        var readRequirements = requirements(jdbc, gesture.readApi());
        require(readRequirements.size() == 1 && falsity(readRequirements.getFirst().get("negated"))
            && number(readRequirements.getFirst(),"api_endpoint_id") == gesture.readApi()
            && sameNumber(readRequirements.getFirst().get("tenant_id"), plan.tenant())
            && sameNumber(readRequirements.getFirst().get("permission_tenant"), plan.tenant())
            && truth(readRequirements.getFirst().get("permission_enabled"))
            && (plan.prefix() + "scheduling:log:read").equals(readRequirements.getFirst().get("permission_code")), "Status read action changed");
        require(jdbc.queryForObject("SELECT COUNT(*) FROM ui_action WHERE tenant_id <=> ? AND (name=? OR (page_path=? AND action_key=?))", Long.class, plan.tenant(), GESTURE, gesture.path(), GESTURE) == 0, "New gesture collision");
    }
    static boolean exactPhysicalCommands(List<Map<String,Object>> rows) {
        if (rows.size() != 3) return false;
        for (String command : List.of("PAUSE", "RESUME", "TERMINATE")) {
            var found = rows.stream().filter(r -> command.equals(r.get("command_key"))).toList(); if (found.size() != 1) return false;
            var row = found.getFirst(); String suffix = command.toLowerCase(Locale.ROOT);
            if (number(row,"binding_row_id") != 184 || !("tenant.scheduling.execution." + suffix).equals(row.get("tenant_execution_point"))
                || !("platform.scheduling.execution." + suffix).equals(row.get("platform_execution_point"))) return false;
        } return true;
    }
    static boolean exactPhysicalRequirements(List<Map<String,Object>> rows, Endpoint plan) {
        if (rows.size() != 3) return false;
        var actions = List.of("pause", "resume", "terminate"); var ids = List.of(plan.pause(), plan.resume(), plan.terminate());
        for (int group = 0; group < 3; group++) {
            int expected = group; var found = rows.stream().filter(r -> number(r,"requirement_group") == expected).toList();
            if (found.size() != 1) return false; var row = found.getFirst();
            if (number(row,"api_endpoint_id") != plan.id() || !sameNumber(row.get("tenant_id"), plan.tenant()) || number(row,"permission_id") != ids.get(group)
                || !sameNumber(row.get("permission_tenant"), plan.tenant()) || !truth(row.get("permission_enabled"))
                || !falsity(row.get("negated")) || number(row,"sort_order") != 1 || !(plan.prefix() + "scheduling:execution:" + actions.get(group)).equals(row.get("permission_code"))) return false;
        } return true;
    }
    static boolean preservedConfiguration(List<Map<String,Object>> beforeDefinitions, List<Map<String,Object>> beforeBindings,
                                          List<Map<String,Object>> afterDefinitions, List<Map<String,Object>> afterBindings) {
        return afterDefinitions.size() == beforeDefinitions.size() + 2 && afterBindings.size() == beforeBindings.size() + 2
            && preservedRows(beforeDefinitions, afterDefinitions) && preservedRows(beforeBindings, afterBindings);
    }
    private static boolean preservedRows(List<Map<String,Object>> before, List<Map<String,Object>> after) {
        for (var row : before) { var expected = new LinkedHashMap<>(row); expected.put("revision", AFTER_REVISION); if (!after.contains(expected)) return false; } return true;
    }
    static String digest(List<Map<String,Object>> definitions, List<Map<String,Object>> bindings, long revision) {
        var canonical = new StringBuilder();
        for (var row : definitions.stream().sorted(Comparator.comparing(r -> r.get("action").toString())).toList()) {
            require(number(row,"revision") == revision, "Definition revision differs");
            var attributes = new TreeMap<String,Map<String,String>>();
            for (var attribute : JSON.readTree(row.get("attribute_document").toString())) {
                var value = new LinkedHashMap<String,String>(); for (String key : List.of("namespace", "name", "type")) value.put(key, attribute.path(key).asText());
                require(attributes.put(value.get("namespace") + "." + value.get("name"), value) == null, "Duplicate fact type");
            }
            canonical.append(row.get("action")).append('\t').append(row.get("resource_type")).append('\t').append(revision).append('\t')
                .append(truth(row.get("tenant_template_allowed"))).append('\t').append(JSON.writeValueAsString(attributes.values()));
            if (row.get("field_capabilities_document") != null) canonical.append('\t').append(JdbcOperationConfiguration.fields(JSON.readValue(row.get("field_capabilities_document").toString(), FieldAccess.Capabilities.class)));
            canonical.append('\n');
        }
        for (var row : bindings.stream().sorted(Comparator.comparing(r -> r.get("execution_point").toString())).toList()) {
            require(number(row,"revision") == revision, "Binding revision differs");
            canonical.append(row.get("execution_point")).append('\t').append(row.get("action")).append('\t').append(revision).append('\n');
        }
        return JdbcOperationConfiguration.sha(canonical.toString());
    }
    private static List<Map<String,Object>> definitions(JdbcTemplate jdbc) { return jdbc.queryForList("SELECT * FROM operation_definition ORDER BY action FOR UPDATE"); }
    private static List<Map<String,Object>> bindings(JdbcTemplate jdbc) { return jdbc.queryForList("SELECT * FROM operation_execution_binding ORDER BY execution_point FOR UPDATE"); }
    private static List<Map<String,Object>> commands(JdbcTemplate jdbc) { return jdbc.queryForList("SELECT * FROM api_resource_execution WHERE binding_row_id=184 ORDER BY command_key FOR UPDATE"); }
    private static List<Map<String,Object>> requirements(JdbcTemplate jdbc, long id) { return jdbc.queryForList("SELECT r.*,p.permission_code,p.tenant_id permission_tenant,p.enabled permission_enabled FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.api_endpoint_id=? ORDER BY r.id FOR UPDATE", id); }
    private static void scope(Map<String,Object> row, Endpoint plan) { require(plan.scope().equals(row.get("resource_level")) && sameNumber(row.get("tenant_id"), plan.tenant()), "Carrier scope differs"); }
    private static boolean sameNumber(Object actual, Number expected) { return actual == null ? expected == null : expected != null && actual instanceof Number n && n.longValue() == expected.longValue(); }
    private static boolean truth(Object value) { return Boolean.TRUE.equals(value) || value instanceof Number n && n.longValue() == 1; }
    private static boolean falsity(Object value) { return Boolean.FALSE.equals(value) || value instanceof Number n && n.longValue() == 0; }
    private static long number(Map<String,Object> row, String key) { return ((Number) row.get(key)).longValue(); }
    private static Map<String,Object> one(List<Map<String,Object>> rows) { require(rows.size() == 1, "Exact unique reviewed row required"); return rows.getFirst(); }
    private static void changed(int count) { require(count == 1, "Expected one changed row"); }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
    @Override public String getConfirmationMessage() { return "Independent result discard actions and presentation registered without grants or source activation"; }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor accessor) {}
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
}
