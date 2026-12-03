package com.tiny.platform.migration;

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
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;

/** Registers receipt queries under existing create/update authority; grants and sources are untouched. */
public final class NativeDemoCommandResultConfigurationMigration implements CustomTaskChange {
    static final String ID = "517-native-demo-command-result-configuration";
    static final String SERVER_UUID = "dc67ad14-9914-11f0-8286-9863279b9310";
    static final String BEFORE_DIGEST = "72165a302e917ec45bc0ca1d8ccde681835f45e3adb8cdf130f266e84da38181";
    static final String AFTER_DIGEST = "8583a8b3e467f0ff933c1c19f12bce900b8da23c2b9c6962fd0604000ecad0b2";
    static final long BEFORE_REVISION = 6, AFTER_REVISION = 7;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    record Target(long commitApi, Long tenant, String verb, long permission, long owner) {
        String scope() { return tenant == null ? "PLATFORM" : "TENANT"; }
        String action() { return (tenant == null ? "platform" : "tenant") + ":demo:usage:" + verb; }
        String point() { return "demo.usage.native." + (tenant == null ? "platform" : "tenant") + "." + verb + ".result"; }
        String route() { return resultRoute(verb); }
        String name() { return "native-demo-" + verb + "-result"; }
    }
    static final List<Target> TARGETS = List.of(new Target(22163, null, "create", 22025, 9572),
        new Target(22164, 1L, "create", 22026, 9586), new Target(22167, null, "update", 22027, 9573),
        new Target(22168, 1L, "update", 22028, 9587));
    private record Held(Target target, Map<String,Object> endpoint, List<Map<String,Object>> requirements,
                        Map<String,Object> owner, List<Map<String,Object>> ownerRequirements,
                        List<Map<String,Object>> dependencies) {}

    @Override public void execute(Database database) throws CustomChangeException {
        try {
            Connection connection = ((JdbcConnection) database.getConnection()).getUnderlyingConnection();
            require(!connection.getAutoCommit(), "Transactional migration required");
            migrate(new JdbcTemplate(new SingleConnectionDataSource(connection, true)));
        } catch (Exception failure) {
            throw new CustomChangeException("Native result query registration refused; owning Liquibase transaction must roll back", failure);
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
        require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_configuration_migration_receipt WHERE migration_id=?", Long.class, ID) == 0, "Migration receipt already exists");
        var httpBefore = httpBindings(jdbc);
        long nextHttpId = Math.addExact(httpBefore.stream().mapToLong(r -> number(r,"id")).max().orElseThrow(), 1);
        for (String verb : List.of("create", "update")) {
            var route = one(httpBefore.stream().filter(r -> number(r,"id") == (verb.equals("create") ? 93 : 94)).toList());
            require("NativeDemoUsage".equals(route.get("binding_id")) && "POST".equals(route.get("http_method"))
                && ("/demo/export-usage/commit/" + verb).equals(route.get("route_template"))
                && "{}".equals(route.get("variable_types")) && "native-command".equals(route.get("resource_expression"))
                && "PLATFORM_OR_TENANT".equals(route.get("scope")) && "HTTP_AND_FINAL_PEP".equals(route.get("credential_admission"))
                && ("demo.usage.native.tenant." + verb + ".commit").equals(route.get("tenant_execution_point"))
                && ("demo.usage.native.platform." + verb + ".commit").equals(route.get("platform_execution_point")), "Existing commit HTTP binding changed");
            require(httpBefore.stream().noneMatch(r -> "GET".equals(r.get("http_method")) && shape(resultRoute(verb)).equals(shape(Objects.toString(r.get("route_template"), "")))), "Result HTTP route collision");
        }
        for (var target : TARGETS) {
            var definition = one(definitions.stream().filter(r -> target.action().equals(r.get("action"))).toList());
            require("native-demo-usage-row".equals(definition.get("resource_type")), "Existing result action resource differs");
            var commit = one(bindings.stream().filter(r -> target.point().replace(".result", ".commit").equals(r.get("execution_point"))).toList());
            require(target.action().equals(commit.get("action")) && bindings.stream().noneMatch(r -> target.point().equals(r.get("execution_point"))), "Result execution mapping collision or commit mapping drift");
        }

        var carriers = jdbc.queryForList("SELECT * FROM api_endpoint WHERE method='POST' AND uri IN('/demo/export-usage/commit/create','/demo/export-usage/commit/update') ORDER BY id FOR UPDATE");
        require(carriers.size() == TARGETS.size(), "Reviewed commit carrier inventory differs");
        var held = new ArrayList<Held>();
        // Validate the final scope and owner before the first mutation. Never repair client configuration implicitly.
        for (var target : TARGETS) {
            var endpoint = one(carriers.stream().filter(r -> number(r,"id") == target.commitApi()).toList());
            sameScope(endpoint, target);
            String commitPath = "/demo/export-usage/commit/" + target.verb();
            require(truth(endpoint.get("enabled")) && "POST".equals(endpoint.get("method"))
                && commitPath.equals(endpoint.get("uri")) && commitPath.equals(endpoint.get("uri_shape"))
                && ("native-demo-" + target.verb() + "-commit").equals(endpoint.get("name"))
                && number(endpoint,"required_permission_id") == target.permission(), "Reviewed commit carrier changed");
            var requirements = requirements(jdbc, "api_endpoint", target.commitApi());
            require(exactPrimaryRequirement(requirements, target), "Existing commit requirements are not the reviewed single positive action");
            require(jdbc.queryForList("SELECT id FROM api_endpoint WHERE tenant_id <=> ? AND (name=? OR (method='GET' AND BINARY uri_shape=BINARY ?)) FOR UPDATE", target.tenant(), target.name(), shape(target.route())).isEmpty(), "Result API carrier collision");
            var owner = one(jdbc.queryForList("SELECT * FROM ui_action WHERE id=? FOR UPDATE", target.owner()));
            sameScope(owner, target);
            require(truth(owner.get("enabled")) && ("demo-usage-" + target.verb()).equals(owner.get("action_key")), "Reviewed owner changed");
            var ownerRequirements = requirements(jdbc, "ui_action", target.owner());
            require(ownerRequirements.stream().allMatch(r -> validPermissionScope(r, target))
                && ApiDependencySemanticsMigration.mandatoryPositiveActions(ownerRequirements).contains(target.action()), "Current action is not mandatory in every owner alternative");
            var dependencies = dependencies(jdbc, target.owner());
            var commitDependency = one(dependencies.stream().filter(r -> number(r,"api_endpoint_id") == target.commitApi()).toList());
            require("REQUIRED".equals(commitDependency.get("dependency_usage")) && "EXECUTE".equals(commitDependency.get("dependency_purpose"))
                && "CURRENT_ACTION".equals(commitDependency.get("authorization_relation")) && target.action().equals(commitDependency.get("business_action"))
                && commitDependency.get("execution_point") == null, "Reviewed commit dependency changed");
            held.add(new Held(target, endpoint, requirements, owner, ownerRequirements, dependencies));
        }

        for (var target : TARGETS) changed(jdbc.update("INSERT INTO operation_execution_binding(execution_point,action,revision) VALUES(?,?,?)", target.point(), target.action(), BEFORE_REVISION));
        var httpAdded = new ArrayList<Map<String,Object>>();
        for (String verb : List.of("create", "update")) {
            long id = nextHttpId++;
            changed(jdbc.update("INSERT INTO api_resource_binding(id,binding_id,http_method,route_template,variable_types,tenant_execution_point,platform_execution_point,resource_expression,scope,credential_admission) VALUES(?,'NativeDemoUsage','GET',?,'{\"commandId\":\"UUID\"}',?,?,'{commandId}','PLATFORM_OR_TENANT','HTTP_AND_FINAL_PEP')", id, resultRoute(verb), "demo.usage.native.tenant." + verb + ".result", "demo.usage.native.platform." + verb + ".result"));
            httpAdded.add(Map.of("id", id, "verb", verb, "route", resultRoute(verb)));
        }
        var changes = new ArrayList<Map<String,Object>>();
        for (var item : held) {
            var target = item.target();
            changed(jdbc.update("INSERT INTO api_endpoint(tenant_id,resource_level,name,title,uri,uri_shape,method,required_permission_id,requirements_revision,enabled) VALUES(?,?,?,?,?,?,'GET',?,1,TRUE)", target.tenant(), target.scope(), target.name(), target.verb().equals("create") ? "查询示例数据新增提交结果" : "查询示例数据修改提交结果", target.route(), shape(target.route()), target.permission()));
            long api = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
            changed(jdbc.update("INSERT INTO api_endpoint_permission_requirement(tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated) VALUES(?,?,0,0,?,FALSE)", target.tenant(), api, target.permission()));
            changed(jdbc.update("INSERT INTO ui_action_api_dependency(ui_action_id,api_endpoint_id,dependency_usage,dependency_purpose,authorization_relation,business_action,execution_point) VALUES(?,?,'REQUIRED','AUXILIARY_READ','CURRENT_ACTION',?,?)", target.owner(), api, target.action(), target.point()));
            changed(jdbc.update("UPDATE ui_action SET dependency_revision=dependency_revision+1 WHERE id=? AND dependency_revision=?", target.owner(), item.owner().get("dependency_revision")));
            var after = dependencies(jdbc, target.owner());
            require(after.size() == item.dependencies().size() + 1 && after.containsAll(item.dependencies()), "Existing owner dependencies changed");
            var added = one(after.stream().filter(r -> number(r,"api_endpoint_id") == api).toList());
            require("REQUIRED".equals(added.get("dependency_usage")) && "AUXILIARY_READ".equals(added.get("dependency_purpose"))
                && "CURRENT_ACTION".equals(added.get("authorization_relation")) && target.action().equals(added.get("business_action"))
                && target.point().equals(added.get("execution_point")), "Result query relation differs");
            var actual = one(jdbc.queryForList("SELECT * FROM api_endpoint WHERE id=? FOR UPDATE", api)); sameScope(actual, target);
            require(target.name().equals(actual.get("name")) && target.route().equals(actual.get("uri")) && shape(target.route()).equals(actual.get("uri_shape"))
                && "GET".equals(actual.get("method")) && truth(actual.get("enabled")) && number(actual,"required_permission_id") == target.permission(), "New result carrier differs");
            var actualRequirements = requirements(jdbc, "api_endpoint", api);
            require(exactPrimaryRequirement(actualRequirements, target), "New result requirements differ");
            require(item.requirements().equals(requirements(jdbc, "api_endpoint", target.commitApi()))
                && item.ownerRequirements().equals(requirements(jdbc, "ui_action", target.owner())), "Existing requirement expression changed");
            var change = new LinkedHashMap<String,Object>();
            change.put("commitCarrierBefore", item.endpoint()); change.put("commitRequirementsBefore", item.requirements());
            change.put("ownerBefore", item.owner()); change.put("ownerRequirementsBefore", item.ownerRequirements());
            change.put("dependenciesBefore", item.dependencies()); change.put("dependenciesAfter", after);
            change.put("resultCarrier", actual); change.put("resultRequirements", actualRequirements); changes.add(change);
        }
        require(jdbc.update("UPDATE operation_definition SET revision=?", AFTER_REVISION) == definitions.size(), "Definition revision update incomplete");
        require(jdbc.update("UPDATE operation_execution_binding SET revision=?", AFTER_REVISION) == bindings.size() + TARGETS.size(), "Binding revision update incomplete");
        var afterDefinitions = definitions(jdbc); var afterBindings = bindings(jdbc);
        require(preservedConfiguration(definitions, bindings, afterDefinitions, afterBindings), "Existing operation configuration changed");
        for (var target : TARGETS) require(target.action().equals(one(afterBindings.stream().filter(r -> target.point().equals(r.get("execution_point"))).toList()).get("action")), "Result action mapping differs");
        String afterDigest = digest(afterDefinitions, afterBindings, AFTER_REVISION);
        require(AFTER_DIGEST.equals(afterDigest), "Reviewed result configuration digest differs");
        changed(jdbc.update("UPDATE operation_configuration_head SET revision=?,digest=? WHERE id=1 AND revision=? AND digest=?", AFTER_REVISION, afterDigest, BEFORE_REVISION, BEFORE_DIGEST));
        var httpAfter = httpBindings(jdbc);
        require(httpAfter.size() == httpBefore.size() + 2 && httpAfter.containsAll(httpBefore), "Existing HTTP bindings changed");
        for (var added : httpAdded) {
            var row = one(httpAfter.stream().filter(r -> number(r,"id") == number(added,"id")).toList()); String verb = added.get("verb").toString();
            require("NativeDemoUsage".equals(row.get("binding_id")) && "GET".equals(row.get("http_method")) && resultRoute(verb).equals(row.get("route_template"))
                && "{\"commandId\":\"UUID\"}".equals(row.get("variable_types")) && "{commandId}".equals(row.get("resource_expression"))
                && "PLATFORM_OR_TENANT".equals(row.get("scope")) && "HTTP_AND_FINAL_PEP".equals(row.get("credential_admission"))
                && ("demo.usage.native.tenant." + verb + ".result").equals(row.get("tenant_execution_point"))
                && ("demo.usage.native.platform." + verb + ".result").equals(row.get("platform_execution_point")), "Result HTTP binding differs");
        }
        for (Long tenant : Arrays.asList(null, 1L)) jdbc.update("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) VALUES('MENU_CONFIG',?,?,?,UUID(),1,?,NOW(),NOW()) ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason=VALUES(reason),updated_at=NOW()", tenant, tenant == null ? "PLATFORM" : "TENANT", tenant, ID);
        var receipt = new LinkedHashMap<String,Object>(); receipt.put("migration", ID); receipt.put("deployment", deployment); receipt.put("policyHead", policy);
        receipt.put("beforeHead", head); receipt.put("revision", AFTER_REVISION); receipt.put("digest", afterDigest);
        receipt.put("definitionsBefore", definitions); receipt.put("definitionsAfter", afterDefinitions);
        receipt.put("bindingsBefore", bindings); receipt.put("bindingsAfter", afterBindings);
        receipt.put("httpBindingsBefore", httpBefore); receipt.put("httpBindingsAfter", httpAfter); receipt.put("carriers", changes);
        receipt.put("permissionsCreated", 0); receipt.put("grantsCreated", 0); receipt.put("sourcesActivated", 0);
        String document = JSON.writeValueAsString(receipt);
        changed(jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)", ID, document, JdbcOperationConfiguration.sha(document)));
    }

    static boolean exactPrimaryRequirement(List<Map<String,Object>> rows, Target target) {
        if (rows.size() != 1) return false; var row = rows.getFirst();
        return validPermissionScope(row, target) && number(row,"permission_id") == target.permission()
            && target.action().equals(row.get("permission_code")) && number(row,"requirement_group") == 0
            && number(row,"sort_order") == 0 && falsity(row.get("negated"));
    }
    private static boolean validPermissionScope(Map<String,Object> row, Target target) {
        return sameNumber(row.get("tenant_id"), target.tenant()) && sameNumber(row.get("permission_tenant"), target.tenant()) && truth(row.get("permission_enabled"));
    }
    static boolean preservedConfiguration(List<Map<String,Object>> beforeDefinitions, List<Map<String,Object>> beforeBindings,
                                          List<Map<String,Object>> afterDefinitions, List<Map<String,Object>> afterBindings) {
        return afterDefinitions.size() == beforeDefinitions.size() && afterBindings.size() == beforeBindings.size() + 4
            && preservedRows(beforeDefinitions, afterDefinitions) && preservedRows(beforeBindings, afterBindings);
    }
    private static boolean preservedRows(List<Map<String,Object>> before, List<Map<String,Object>> after) {
        for (var row : before) { var expected = new LinkedHashMap<>(row); expected.put("revision", AFTER_REVISION); if (!after.contains(expected)) return false; } return true;
    }
    static String digest(List<Map<String,Object>> definitions, List<Map<String,Object>> bindings, long revision) { return SchedulingResultDiscardConfigurationMigration.digest(definitions, bindings, revision); }
    static String resultRoute(String verb) { return "/demo/export-usage/commands/" + verb + "/{commandId}/result"; }
    private static String shape(String path) { return path.replaceAll("\\{[^}]+}", "{}"); }
    private static List<Map<String,Object>> definitions(JdbcTemplate jdbc) { return jdbc.queryForList("SELECT * FROM operation_definition ORDER BY action FOR UPDATE"); }
    private static List<Map<String,Object>> bindings(JdbcTemplate jdbc) { return jdbc.queryForList("SELECT * FROM operation_execution_binding ORDER BY execution_point FOR UPDATE"); }
    private static List<Map<String,Object>> httpBindings(JdbcTemplate jdbc) { return jdbc.queryForList("SELECT * FROM api_resource_binding ORDER BY id FOR UPDATE"); }
    private static List<Map<String,Object>> dependencies(JdbcTemplate jdbc, long owner) { return jdbc.queryForList("SELECT * FROM ui_action_api_dependency WHERE ui_action_id=? ORDER BY api_endpoint_id FOR UPDATE", owner); }
    private static List<Map<String,Object>> requirements(JdbcTemplate jdbc, String kind, long id) { return jdbc.queryForList("SELECT r.*,p.permission_code,p.tenant_id permission_tenant,p.enabled permission_enabled FROM " + kind + "_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r." + kind + "_id=? ORDER BY r.id FOR UPDATE", id); }
    private static void sameScope(Map<String,Object> row, Target target) { require(target.scope().equals(row.get("resource_level")) && sameNumber(row.get("tenant_id"), target.tenant()), "Carrier scope differs"); }
    private static boolean sameNumber(Object actual, Number expected) { return actual == null ? expected == null : expected != null && actual instanceof Number n && n.longValue() == expected.longValue(); }
    private static boolean truth(Object value) { return Boolean.TRUE.equals(value) || value instanceof Number n && n.longValue() == 1; }
    private static boolean falsity(Object value) { return Boolean.FALSE.equals(value) || value instanceof Number n && n.longValue() == 0; }
    private static long number(Map<String,Object> row, String key) { return ((Number) row.get(key)).longValue(); }
    private static Map<String,Object> one(List<Map<String,Object>> rows) { require(rows.size() == 1, "Exact unique reviewed row required"); return rows.getFirst(); }
    private static void changed(int count) { require(count == 1, "Expected one changed row"); }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
    @Override public String getConfirmationMessage() { return "Native command result queries registered using existing actions without grants or source activation"; }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor accessor) {}
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
}
