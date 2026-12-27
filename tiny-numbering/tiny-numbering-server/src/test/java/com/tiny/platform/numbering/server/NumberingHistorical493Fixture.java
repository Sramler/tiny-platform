package com.tiny.platform.numbering.server;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Replays archived 493 inputs into an owned test database using synthetic identities. */
final class NumberingHistorical493Fixture {
    private static final long ROLE = 21;
    private static final LocalDateTime FIXTURE_TIME = LocalDateTime.of(2000, 1, 1, 0, 0);
    private static final Set<Long> BINDINGS = Set.of(37L, 39L, 41L, 43L, 51157L, 51159L);
    private static final String SOURCE_COLUMNS = """
        receipt_id,role_permission_id,binding_generation,condition_generation,condition_revision,
        condition_sha256,scope_kind,scope_id,action,resource_type,authorization_document,
        authorization_sha256,activated_epoch,provenance_kind,provenance_id,created_at
        """;

    private final JdbcTemplate jdbc;
    private final Path archive;
    private final ObjectMapper json = new ObjectMapper();

    private NumberingHistorical493Fixture(JdbcTemplate jdbc, Path root) {
        this.jdbc = jdbc;
        archive = root.resolve("docs/acceptance/builtin-role-audit");
    }

    static void seed(JdbcTemplate jdbc, Path repositoryRoot) {
        String database = jdbc.queryForObject("SELECT DATABASE()", String.class);
        require(database != null && database.matches("tp_pbac_[a-f0-9]{32}"), "Owned 493 fixture required");
        new NumberingHistorical493Fixture(jdbc, repositoryRoot).replay();
    }

    static void seedMembershipPrerequisites(JdbcTemplate jdbc, Path repositoryRoot) {
        String database=jdbc.queryForObject("SELECT DATABASE()",String.class);
        require(database!=null && database.matches("tp_pbac_[a-f0-9]{32}"),"Owned 498 fixture required");
        var fixture=new NumberingHistorical493Fixture(jdbc,repositoryRoot);
        fixture.seedMenu(8,"user","Users","/system/user",2L,1,"PAGE");
        fixture.seedPermission(20994,"identity:membership:list","Tenant memberships");
        var action=fixture.json.createObjectNode().put("id",5799).put("name","fixture-memberships")
            .put("title","Memberships").put("key","memberships").put("path","/system/user").put("kind","UI_ACTION")
            .put("page",8).put("enabled",1).put("declared",1).put("revision",0);
        fixture.seedAction(action);
        jdbc.update("UPDATE ui_action SET parent_menu_id=8,dependency_declared=TRUE WHERE id=5799");
        fixture.seedActionRequirement(5799,20994,0);
        fixture.seedApi(21405,"GET","/sys/tenant-memberships",20994);
    }

    static void seedMembershipCataloguePrerequisites(JdbcTemplate jdbc, Path repositoryRoot) {
        String database=jdbc.queryForObject("SELECT DATABASE()",String.class);
        require(database!=null && database.matches("tp_pbac_[a-f0-9]{32}"),"Owned 499 fixture required");
        var fixture=new NumberingHistorical493Fixture(jdbc,repositoryRoot);
        long[] tenants={1,3,5,6,7};
        for(int offset=0;offset<tenants.length;offset++) {
            long tenant=tenants[offset];
            if(tenant!=1) {
                long parent=4530+offset;
                fixture.seedMenu(tenant,parent,"system","System","/system",null,0,"PAGE");
                fixture.seedMenu(tenant,4537+offset,"user","Users","/system/user",parent,1,"PAGE");
            }
            long listPermission=20994+offset;
            fixture.seedPermission(tenant,listPermission,"identity:membership:list","Tenant memberships");
            fixture.seedApi(tenant,21405+offset,"GET","/sys/tenant-memberships",listPermission);
            var operations=List.of("suspend","resume","remove");
            for(int operation=0;operation<operations.size();operation++) {
                String action=operations.get(operation);
                long permission=20973+operation*7+offset;
                fixture.seedPermission(tenant,permission,"identity:membership:"+action,"Tenant membership "+action);
                fixture.seedApi(tenant,21384+operation*7+offset,"POST","/sys/tenant-memberships/{id}/"+action,permission);
                fixture.seedApi(tenant,21412+operation*7+offset,"POST","/sys/tenant-memberships/batch/"+action,permission);
            }
        }
    }

    static void seedViewportPrerequisites(JdbcTemplate jdbc, Path repositoryRoot) {
        String database=jdbc.queryForObject("SELECT DATABASE()",String.class);
        require(database!=null && database.matches("tp_pbac_[a-f0-9]{32}"),"Owned 502 fixture required");
        var fixture=new NumberingHistorical493Fixture(jdbc,repositoryRoot);
        fixture.seedMenu(17,"monitor","Monitor","/monitor",null,0,"PAGE");
        fixture.seedMenu(25,"scheduling","Scheduling","/scheduling",17L,0,"PAGE");
        fixture.seedMenu(38,"chain","Chain","/scheduling/chain",25L,1,"PAGE");
        var action=fixture.json.createObjectNode().put("id",9504).put("name","fixture-scheduling-chain-editor")
            .put("title","Chain editor").put("key","scheduling-chain-editor").put("path","/scheduling/chain").put("kind","UI_ACTION")
            .put("page",38).put("enabled",1).put("declared",1).put("revision",0);
        fixture.seedAction(action);
        jdbc.update("UPDATE ui_action SET parent_menu_id=38,dependency_declared=TRUE WHERE id=9504");
        fixture.seedPermission(21304,"scheduling:chain-viewport:update","Chain viewport update");
        fixture.seedApi(21666,"PUT","/sys/scheduling/chains/{chainId}/versions/{versionId}/viewport",21304);
    }

    static void seedTenantDetailPrerequisites(JdbcTemplate jdbc,Path repositoryRoot) {
        String database=jdbc.queryForObject("SELECT DATABASE()",String.class);
        require(database!=null && database.matches("tp_pbac_[a-f0-9]{32}"),"Owned 503 fixture required");
        var fixture=new NumberingHistorical493Fixture(jdbc,repositoryRoot);
        fixture.seedMenu(null,312,"system","System","/system",null,0,"PAGE");
        fixture.seedMenu(null,646,"tenant","Tenants","/system/tenant",312L,1,"PAGE");
        fixture.seedPermission(null,20820,"platform:tenant:authorization:summary","Tenant authorization summary");
        fixture.seedPermission(null,21441,"platform:tenant:baseline-diff","Tenant baseline diff");
        fixture.seedApi(null,20,"GET","/sys/tenants/{id}/permission-summary",20820);
        fixture.seedApi(null,24,"GET","/sys/tenants/{id}/platform-template/diff",21441);
    }

    static void seedExecutionControlPrerequisites(JdbcTemplate jdbc,Path repositoryRoot) {
        String database=jdbc.queryForObject("SELECT DATABASE()",String.class);
        require(database!=null && database.matches("tp_pbac_[a-f0-9]{32}"),"Owned 504 fixture required");
        var fixture=new NumberingHistorical493Fixture(jdbc,repositoryRoot);
        fixture.seedMenu(39,"task","Tasks","/scheduling/task",25L,1,"PAGE");
        fixture.seedPermission(21397,"scheduling:log:read","Execution log read");
        fixture.seedPermission(21442,"scheduling:execution:pause","Pause execution");
        fixture.seedPermission(21449,"scheduling:execution:resume","Resume execution");
        fixture.seedPermission(20122,"scheduling:execution:terminate","Terminate execution");
        String path="/scheduling/execution-log/{instanceId}/control";
        fixture.seedApi(20591,"GET",path,21397);
        fixture.seedApi(20597,"POST",path,21442);
        for(var binding:Map.of(21442L,0,21449L,1,20122L,2).entrySet()) {
            jdbc.update("""
                INSERT INTO api_endpoint_permission_requirement(tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated,created_at,updated_at)
                SELECT 1,20597,?,0,?,FALSE,?,?
                WHERE NOT EXISTS (SELECT 1 FROM api_endpoint_permission_requirement WHERE api_endpoint_id=20597 AND permission_id=?)
                """,binding.getValue(),binding.getKey(),FIXTURE_TIME,FIXTURE_TIME,binding.getKey());
        }
    }

    static void seedResultDiscardPrerequisites(JdbcTemplate jdbc, Path repositoryRoot) {
        String database = jdbc.queryForObject("SELECT DATABASE()", String.class);
        require(database != null && database.matches("tp_pbac_[a-f0-9]{32}"), "Owned 513 fixture required");
        var fixture = new NumberingHistorical493Fixture(jdbc, repositoryRoot);
        // Original scoped carrier and permission IDs from the reviewed 513 plan.
        record Carrier(long endpoint, Long tenant, List<Long> permissions) {}
        var carriers = List.of(
            new Carrier(20597, 1L, List.of(21442L, 21449L, 20122L)),
            new Carrier(20598, null, List.of(21459L, 21460L, 21461L)),
            new Carrier(20599, 3L, List.of(21443L, 21450L, 20124L)),
            new Carrier(21760, 5L, List.of(21444L, 21451L, 21456L)),
            new Carrier(21761, 6L, List.of(21445L, 21452L, 21457L)),
            new Carrier(21762, 7L, List.of(21446L, 21453L, 21458L)));
        var commands = List.of("pause", "resume", "terminate");
        String route = "/scheduling/execution-log/{instanceId}/control";
        for (var carrier : carriers) {
            for (int group = 0; group < commands.size(); group++) {
                String action = (carrier.tenant() == null ? "platform:" : "") + "scheduling:execution:" + commands.get(group);
                fixture.seedPermission(carrier.tenant(), carrier.permissions().get(group), action, action);
            }
            fixture.seedApi(carrier.tenant(), carrier.endpoint(), "POST", route, carrier.permissions().getFirst());
            jdbc.update("UPDATE api_endpoint SET uri_shape=? WHERE id=?", "/scheduling/execution-log/{}/control", carrier.endpoint());
            for (int group = 0; group < commands.size(); group++) {
                long permission = carrier.permissions().get(group);
                jdbc.update("""
                    INSERT INTO api_endpoint_permission_requirement(tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated)
                    SELECT ?,?,?,1,?,FALSE
                    WHERE NOT EXISTS (SELECT 1 FROM api_endpoint_permission_requirement WHERE api_endpoint_id=? AND permission_id=?)
                    """, carrier.tenant(), carrier.endpoint(), group, permission, carrier.endpoint(), permission);
                jdbc.update("""
                    UPDATE api_endpoint_permission_requirement SET requirement_group=?,sort_order=1
                    WHERE api_endpoint_id=? AND permission_id=? AND NOT negated
                    """, group, carrier.endpoint(), permission);
            }
        }
        fixture.seedMenu(null, 322, "monitor", "Advanced tools", "/monitor", null, 0, "PAGE");
        fixture.seedMenu(null, 320, "scheduling", "Platform scheduling", "/platform/scheduling", 322L, 1, "PAGE");
        fixture.seedReviewedGesture(null, 9489, 320, null, "/platform/scheduling", "scheduling-logs", "TAB");
        fixture.seedReviewedGesture(null, 9753, 320, 9489L, "/platform/scheduling", "scheduling-execution-terminate", "UI_ACTION");
        fixture.seedReviewedGesture(1L, 9889, 39, null, "/scheduling/task", "scheduling-execution-terminate", "UI_ACTION");
        fixture.seedPermission(null, 21404, "platform:scheduling:log:read", "Execution log read");
        fixture.seedApi(null, 20592, "GET", route, 21404);
        jdbc.update("UPDATE api_endpoint SET uri_shape=? WHERE id IN (20591,20592)", "/scheduling/execution-log/{}/control");
    }

    private void seedReviewedGesture(Long tenant, long id, long menu, Long parent, String path, String key, String kind) {
        String scope = tenant == null ? "PLATFORM" : "TENANT";
        var candidates = jdbc.queryForList("""
            SELECT id FROM ui_action WHERE tenant_id <=> ? AND resource_level=? AND page_path=? AND action_key=? AND enabled
            """, Long.class, tenant, scope, path, key);
        if (!alignCarrierId("ui_action", id, candidates)) {
            jdbc.update("""
                INSERT INTO ui_action(id,tenant_id,resource_level,name,title,action_key,page_path,presentation_kind,
                                      parent_menu_id,parent_ui_action_id,enabled)
                VALUES(?,?,?,?,?,?,?,?,?,?,TRUE)
                """, id, tenant, scope, "fixture-ui-" + id, key, key, path, kind, menu, parent);
        }
    }

    static void seedDemoResultPrerequisites(JdbcTemplate jdbc, Path repositoryRoot) {
        String database = jdbc.queryForObject("SELECT DATABASE()", String.class);
        require(database != null && database.matches("tp_pbac_[a-f0-9]{32}"), "Owned 517 fixture required");
        var fixture = new NumberingHistorical493Fixture(jdbc, repositoryRoot);
        record Commit(long endpoint, Long tenant, String verb, long permission, long owner) {}
        for (var target : List.of(new Commit(22163, null, "create", 22025, 9572),
            new Commit(22164, 1L, "create", 22026, 9586), new Commit(22167, null, "update", 22027, 9573),
            new Commit(22168, 1L, "update", 22028, 9587))) {
            String scope = target.tenant() == null ? "PLATFORM" : "TENANT";
            String action = scope.toLowerCase(java.util.Locale.ROOT) + ":demo:usage:" + target.verb();
            String path = "/demo/export-usage/commit/" + target.verb();
            String key = "demo-usage-" + target.verb();
            fixture.seedPermission(target.tenant(), target.permission(), action, action);
            fixture.seedApi(target.tenant(), target.endpoint(), "POST", path, target.permission());
            jdbc.update("""
                UPDATE api_endpoint SET name=?,uri_shape=?,required_permission_id=?
                WHERE id=? AND (required_permission_id IS NULL OR required_permission_id=?)
                """, "native-demo-" + target.verb() + "-commit", path, target.permission(), target.endpoint(), target.permission());
            var owners = jdbc.queryForList("""
                SELECT id FROM ui_action WHERE tenant_id <=> ? AND resource_level=? AND enabled
                  AND action_key=? AND page_path='/export/testData'
                """, Long.class, target.tenant(), scope, key);
            require(fixture.alignCarrierId("ui_action", target.owner(), owners), "Missing archived 517 owner " + target.owner());
            jdbc.update("""
                INSERT INTO ui_action_permission_requirement(tenant_id,ui_action_id,requirement_group,sort_order,permission_id,negated)
                SELECT ?,?,0,0,?,FALSE
                WHERE NOT EXISTS (SELECT 1 FROM ui_action_permission_requirement WHERE ui_action_id=?)
                """, target.tenant(), target.owner(), target.permission(), target.owner());
            jdbc.update("""
                INSERT INTO ui_action_api_dependency(ui_action_id,api_endpoint_id,dependency_usage,dependency_purpose,authorization_relation,business_action)
                SELECT ?,?,'REQUIRED','EXECUTE','CURRENT_ACTION',?
                WHERE NOT EXISTS (SELECT 1 FROM ui_action_api_dependency WHERE ui_action_id=? AND api_endpoint_id=?)
                """, target.owner(), target.endpoint(), action, target.owner(), target.endpoint());
            jdbc.update("""
                UPDATE ui_action_api_dependency SET dependency_purpose='EXECUTE',authorization_relation='CURRENT_ACTION',
                    business_action=?,execution_point=NULL
                WHERE ui_action_id=? AND api_endpoint_id=? AND dependency_usage='REQUIRED'
                """, action, target.owner(), target.endpoint());
        }
    }

    static void seedPolicyContainerPrerequisites(JdbcTemplate jdbc, Path repositoryRoot) {
        String database = jdbc.queryForObject("SELECT DATABASE()", String.class);
        require(database != null && database.matches("tp_pbac_[a-f0-9]{32}"), "Owned 523 fixture required");
        var fixture = new NumberingHistorical493Fixture(jdbc, repositoryRoot);
        fixture.seedMenu(null, 312, "system", "系统管理", "/system", null, 0, "PAGE");
        fixture.seedMenu(null, 4411, "platform-policy-proposals", "策略发布", "/platform/policies", 312L, 1, "PAGE");
        fixture.seedPermission(null, 20218, "platform:policy:read", "查询策略发布");
        fixture.seedApi(null, 20706, "GET", "/platform/policies/proposals", 20218);
        fixture.seedApi(null, 20707, "GET", "/platform/policies/proposals/{id}", 20218);
        jdbc.update("UPDATE api_endpoint SET required_permission_id=20218,uri_shape=uri WHERE id=20706");
        jdbc.update("UPDATE api_endpoint SET uri_shape='/platform/policies/proposals/{}' WHERE id=20707");
        fixture.seedReviewedGesture(null, 9428, 4411, null, "/platform/policies", "view", "UI_ACTION");
        jdbc.update("""
            INSERT INTO menu_permission_requirement(tenant_id,menu_id,requirement_group,sort_order,permission_id,negated)
            SELECT NULL,4411,0,0,20218,FALSE
            WHERE NOT EXISTS (SELECT 1 FROM menu_permission_requirement WHERE menu_id=4411 AND permission_id=20218)
            """);
        jdbc.update("""
            INSERT INTO ui_action_permission_requirement(tenant_id,ui_action_id,requirement_group,sort_order,permission_id,negated)
            SELECT NULL,9428,0,0,20218,FALSE
            WHERE NOT EXISTS (SELECT 1 FROM ui_action_permission_requirement WHERE ui_action_id=9428 AND permission_id=20218)
            """);
        jdbc.update("""
            INSERT INTO menu_api_dependency(menu_id,api_endpoint_id,dependency_purpose,authorization_relation,business_action,execution_point)
            SELECT 4411,20706,'AUXILIARY_READ','CURRENT_ACTION','platform:policy:read','policy-release.read'
            WHERE NOT EXISTS (SELECT 1 FROM menu_api_dependency WHERE menu_id=4411 AND api_endpoint_id=20706)
            """);
        jdbc.update("""
            UPDATE menu_api_dependency SET dependency_purpose='AUXILIARY_READ',authorization_relation='CURRENT_ACTION',
                business_action='platform:policy:read',execution_point='policy-release.read'
            WHERE menu_id=4411 AND api_endpoint_id=20706
            """);
        require(fixture.count("SELECT COUNT(*) FROM menu_api_dependency WHERE menu_id=4411") == 1,
            "Unexpected historical policy page dependency inventory");

        jdbc.update("""
            INSERT INTO ui_action_api_dependency(ui_action_id,api_endpoint_id,dependency_usage,dependency_purpose,authorization_relation,business_action)
            SELECT 9428,20707,'REQUIRED','AUXILIARY_READ','CURRENT_ACTION','platform:policy:read'
            WHERE NOT EXISTS (SELECT 1 FROM ui_action_api_dependency WHERE ui_action_id=9428 AND api_endpoint_id=20707)
            """);
    }

    static void seedDemoEditCandidatesPrerequisites(JdbcTemplate jdbc, Path repositoryRoot) {
        String database = jdbc.queryForObject("SELECT DATABASE()", String.class);
        require(database != null && database.matches("tp_pbac_[a-f0-9]{32}"), "Owned 533 fixture required");
        var fixture = new NumberingHistorical493Fixture(jdbc, repositoryRoot);
        record Page(Long tenant, long menu, long parent, long edit, long list, long view, long update, long listPermission) {}
        for (var page : List.of(new Page(null, 306, 322, 22238, 20055, 9577, 22027, 21721),
                               new Page(1L, 31, 17, 22237, 1009, 9591, 22028, 21719))) {
            fixture.seedMenu(page.tenant(), page.menu(), "export-test-data", "导出测试数据", "/export/testData", page.parent(), 1, "PAGE");
            fixture.seedReviewedGesture(page.tenant(), page.view(), page.menu(), null, "/export/testData", "demo-usage-view", "UI_ACTION");
            fixture.seedApi(page.tenant(), page.edit(), "GET", "/demo/export-usage/{id}/edit", page.update());
            jdbc.update("UPDATE api_endpoint SET uri_shape='/demo/export-usage/{}/edit',required_permission_id=? WHERE id=?", page.update(), page.edit());
            String action = (page.tenant() == null ? "platform" : "tenant") + ":demo:usage:list";
            fixture.seedPermission(page.tenant(), page.listPermission(), action, "查询示例数据");
            fixture.seedApi(page.tenant(), page.list(), "GET", "/demo/export-usage", page.listPermission());
            jdbc.update("""
                INSERT INTO menu_permission_requirement(tenant_id,menu_id,requirement_group,sort_order,permission_id,negated,fixed_grant_condition)
                SELECT ?,?,1,0,?,FALSE,'{"kind":"equal","attribute":{"namespace":"RESOURCE","name":"id"},"expected":{"kind":"text","value":"dataset"}}'
                WHERE NOT EXISTS (SELECT 1 FROM menu_permission_requirement WHERE menu_id=?)
                """, page.tenant(), page.menu(), page.listPermission(), page.menu());
            jdbc.update("""
                INSERT INTO menu_api_dependency(menu_id,api_endpoint_id,dependency_purpose,authorization_relation,business_action)
                SELECT ?,?,'EXECUTE','CURRENT_ACTION',?
                WHERE NOT EXISTS (SELECT 1 FROM menu_api_dependency WHERE menu_id=? AND api_endpoint_id=?)
                """, page.menu(), page.list(), action, page.menu(), page.list());
            jdbc.update("""
                UPDATE menu_api_dependency SET dependency_purpose='EXECUTE',authorization_relation='CURRENT_ACTION',business_action=?
                WHERE menu_id=? AND api_endpoint_id=?
                """, action, page.menu(), page.list());
        }
    }

    static void restoreV614ClientKey(JdbcTemplate jdbc) {
        String database = jdbc.queryForObject("SELECT DATABASE()", String.class);
        require(database != null && database.matches("tp_pbac_[a-f0-9]{32}"), "Owned 614 fixture required");
        // 025b created this column using unicode_ci. The reviewed v614 schema already
        // had general_ci on the registration PK referenced by the consent FK in 616.
        jdbc.execute("""
            ALTER TABLE oauth2_registered_client
            MODIFY id VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL
            """);
    }

    static void seedSchedulingAndWorkflowPrerequisites(JdbcTemplate jdbc) {
        String database = jdbc.queryForObject("SELECT DATABASE()", String.class);
        require(database != null && database.matches("tp_pbac_[a-f0-9]{32}"), "Owned 623 fixture required");
        // 465 created the tabs. The predecessor of 623 also had their six role links,
        // without selecting the tabs or activating any authorization source in this replay.
        require(jdbc.update("""
            INSERT INTO role_permission(role_id,permission_id,tenant_id)
            SELECT r.id,p.id,NULL FROM role r
            JOIN menu m ON m.id=320 AND m.path='/platform/scheduling' AND m.enabled
              AND m.tenant_id IS NULL AND m.resource_level='PLATFORM'
            JOIN ui_action a ON a.parent_menu_id=m.id AND a.page_path=m.path AND a.enabled
              AND a.tenant_id IS NULL AND a.resource_level='PLATFORM'
              AND a.presentation_kind='TAB' AND a.parent_ui_action_id IS NULL
            JOIN ui_action_permission_requirement q ON q.ui_action_id=a.id AND q.tenant_id IS NULL
              AND q.requirement_group=0 AND NOT q.negated
            JOIN permission p ON p.id=q.permission_id AND p.tenant_id IS NULL AND p.enabled
            WHERE r.id=3 AND r.tenant_id IS NULL AND r.role_level='PLATFORM'
              AND r.code='ROLE_SUPER_ADMIN' AND r.enabled AND r.builtin
              AND (a.action_key,p.permission_code) IN (
                ('scheduling-chain','platform:scheduling:chain:list'),
                ('scheduling-task','platform:scheduling:task:list'),
                ('scheduling-logs','platform:scheduling:instance:list'),
                ('scheduling-history','platform:scheduling:run:list'),
                ('scheduling-audit','platform:scheduling:audit:list'),
                ('scheduling-cluster','platform:scheduling:cluster:read'))
              AND NOT EXISTS (SELECT 1 FROM role_permission rp WHERE rp.role_id=r.id AND rp.permission_id=p.id)
            ORDER BY p.id
            """) == 6, "Unexpected platform scheduling predecessor for 623");
        jdbc.update("INSERT INTO role_navigation_grant(role_id,carrier_type,carrier_id,created_at) VALUES(3,'MENU',320,NOW(6))");
        // 629 adds group 2 to the existing definition-list entry. It owns the task-list group.
        require(jdbc.update("""
            INSERT INTO menu_permission_requirement(tenant_id,menu_id,requirement_group,sort_order,permission_id,negated)
            SELECT NULL,m.id,1,0,p.id,FALSE FROM menu m
            JOIN permission p ON p.tenant_id IS NULL AND p.enabled AND p.permission_code='workflow:definition:list'
            WHERE m.id=139 AND m.tenant_id IS NULL AND m.resource_level='PLATFORM'
              AND m.path='/platform/process' AND m.enabled
              AND NOT EXISTS (SELECT 1 FROM menu_permission_requirement q WHERE q.menu_id=m.id)
            """) == 1, "Unexpected platform workflow predecessor for 629");
    }

    private void replay() {
        JsonNode receipt = read("migration-493-receipt.json");
        require(receipt.path("roleId").asLong() == ROLE && receipt.path("priorRevision").asLong() == 15,
            "Archived 493 revision does not match");
        var sources = read("inventory-snapshot.json").path("bindings").valueStream()
            .filter(binding -> binding.path("role_id").asLong() == ROLE && BINDINGS.contains(binding.path("id").asLong()))
            .toList();
        require(sources.size() == BINDINGS.size(), "Archived 493 source set incomplete");
        seedRole();
        var definitions = read("dictionary-replacement-evidence.json");
        seedMenus(definitions.path("pairs").get(0).path("newParent"));
        for (JsonNode source : sources) seedSource(source);
        seedDictionary(definitions);
        seedSelection(receipt.path("original").path("selected"));
    }

    private JsonNode read(String file) {
        return json.readTree(archive.resolve(file).toFile());
    }

    private void seedRole() {
        require(count("SELECT COUNT(*) FROM tenant WHERE id=1 AND enabled=TRUE AND lifecycle_status='ACTIVE'") == 1,
            "Historical default test tenant missing");
        if (count("SELECT COUNT(*) FROM role WHERE id=?", ROLE) == 0) {
            jdbc.update("""
                INSERT INTO role(id,tenant_id,role_level,code,name,enabled,builtin,risk_level,approval_mode,created_at)
                VALUES(?,1,'TENANT','FIXTURE_493','Historical migration fixture',TRUE,TRUE,'NORMAL','NONE',?)
                """, ROLE, FIXTURE_TIME);
        }
        for (long id : List.of(1L, 1302L)) {
            String identity = "fixture-493-" + id;
            if (count("SELECT COUNT(*) FROM `user` WHERE id=?", id) == 0) {
                jdbc.update("""
                    INSERT INTO `user`(id,user_code,username,builtin,enabled,account_non_expired,account_non_locked,
                        credentials_non_expired,failed_login_count)
                    VALUES(?,?,?,FALSE,TRUE,TRUE,TRUE,TRUE,0)
                    """, id, identity, identity);
            }
            jdbc.update("""
                INSERT INTO tenant_user(tenant_id,user_id,status,joined_at)
                SELECT 1,?,'ACTIVE',?
                WHERE NOT EXISTS (SELECT 1 FROM tenant_user WHERE tenant_id=1 AND user_id=?)
                """, id, FIXTURE_TIME, id);
            jdbc.update("""
                INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,granted_at,updated_at)
                SELECT 'USER',?,21,1,'TENANT',1,'ACTIVE',?,?,?
                WHERE NOT EXISTS (SELECT 1 FROM role_assignment WHERE role_id=21 AND principal_type='USER' AND principal_id=?)
                """, id, FIXTURE_TIME, FIXTURE_TIME, FIXTURE_TIME, id);
        }
    }

    private void seedMenus(JsonNode dictionary) {
        seedMenu(2, "system", "System", "/system", null, 0, "PAGE");
        seedMenu(dictionary.path("id").asLong(), dictionary.path("name").asText(), dictionary.path("title").asText(),
            dictionary.path("path").asText(), 2L, 1, dictionary.path("presentation").asText());
    }

    private void seedMenu(long id, String name, String title, String path, Long parent, int type, String presentation) {
        seedMenu(1L,id,name,title,path,parent,type,presentation);
    }

    private void seedMenu(Long tenant,long id, String name, String title, String path, Long parent, int type, String presentation) {
        String scope=tenant==null?"PLATFORM":"TENANT";
        var candidates = jdbc.queryForList("""
            SELECT id FROM menu WHERE tenant_id <=> ? AND resource_level=? AND path=? AND enabled
            """, Long.class, tenant,scope,path);
        require(candidates.size()<=1,"Ambiguous historical test menu path "+path);
        Long current=candidates.isEmpty()?null:candidates.getFirst();
        if (current==null || current!=id) {
            if (count("SELECT COUNT(*) FROM menu WHERE id=?", id) != 0) {
                long free=Objects.requireNonNull(jdbc.queryForObject("SELECT GREATEST(10000,MAX(id)+1) FROM menu",Long.class));
                relocateMenu(id,free);
            }
            if(current!=null) relocateMenu(current,id);
        }
        if (current==null) {
            jdbc.update("""
                INSERT INTO menu(id,tenant_id,resource_level,name,title,path,parent_id,type,enabled,presentation)
                VALUES(?,?,?,?,?,?,?,?,TRUE,?)
                """, id, tenant,scope,name, title, path, parent, type, presentation);
        }
        jdbc.update("UPDATE menu SET parent_id=? WHERE id=? AND tenant_id <=> ? AND resource_level=? AND path=?",parent,id,tenant,scope,path);
        require(count("SELECT COUNT(*) FROM menu WHERE id=? AND tenant_id <=> ? AND resource_level=? AND path=? AND parent_id <=> ? AND enabled", id, tenant,scope,path, parent) == 1,
            "Unexpected historical menu " + id);
    }

    private void relocateMenu(long from,long to){
        relocateRow("menu",from,to,null);
        jdbc.update("UPDATE menu SET parent_id=? WHERE parent_id=?",to,from);
        jdbc.update("UPDATE ui_action SET parent_menu_id=? WHERE parent_menu_id=?",to,from);
        jdbc.update("UPDATE menu_permission_requirement SET menu_id=? WHERE menu_id=?",to,from);
        jdbc.update("UPDATE menu_api_dependency SET menu_id=? WHERE menu_id=?",to,from);
        jdbc.update("UPDATE menu_usage_reference SET source_menu_id=? WHERE source_menu_id=?",to,from);
        jdbc.update("UPDATE menu_usage_reference SET target_menu_id=? WHERE target_menu_id=?",to,from);
        jdbc.update("""
            DELETE original FROM role_navigation_grant original JOIN role_navigation_grant target
              ON target.role_id=original.role_id AND target.carrier_type=original.carrier_type AND target.carrier_id=?
            WHERE original.carrier_type='MENU' AND original.carrier_id=?
            """,to,from);
        jdbc.update("UPDATE role_navigation_grant SET carrier_id=? WHERE carrier_type='MENU' AND carrier_id=?",to,from);
        require(jdbc.update("DELETE FROM menu WHERE id=?",from)==1,"Historical fixture old menu missing");
    }

    private void relocateRow(String table,long from,long to,String permissionCode) {
        require(Set.of("menu","permission","api_endpoint","ui_action").contains(table),"Unexpected fixture relocation table");
        var columns=jdbc.queryForList("""
            SELECT column_name FROM information_schema.columns
            WHERE table_schema=DATABASE() AND table_name=? AND column_name<>'id' AND generation_expression=''
            ORDER BY ordinal_position
            """,String.class,table);
        require(!columns.isEmpty() && columns.stream().allMatch(column->column.matches("[a-z_]+")),"Unexpected fixture schema: "+table);
        String fields="`"+String.join("`,`",columns)+"`";
        String projection=permissionCode==null?fields:fields.replace("`permission_code`","?");
        Object[] values=permissionCode==null?new Object[]{to,from}:new Object[]{to,permissionCode,from};
        require(jdbc.update("INSERT INTO "+table+"(id,"+fields+") SELECT ?,"+projection+" FROM "+table+" WHERE id=?",values)==1,
            "Historical fixture relocation failed: "+table);
    }

    private void seedSource(JsonNode binding) {
        long id = binding.path("id").asLong();
        long permission = binding.path("permission_id").asLong();
        var source = binding.path("source");
        var receipt = binding.path("receipt");
        String action = binding.path("action").asText();
        String condition = binding.path("condition").asText();
        String document = source.path("authorization_document").asText();
        require(source.equals(receipt) && source.path("role_permission_id").asLong() == id
            && action.equals(source.path("action").asText())
            && sameDigest(source.path("authorization_sha256"), document)
            && sameDigest(source.path("condition_sha256"), condition), "Archived 493 source integrity failure for " + id);
        seedPermission(permission,action,binding.path("permission_name").asText());
        var matching=jdbc.queryForList("SELECT id FROM role_permission WHERE role_id=21 AND permission_id=? AND tenant_id=1",Long.class,permission);
        require(matching.size()<=1,"Ambiguous historical fixture binding " + id);
        if(!matching.contains(id) && count("SELECT COUNT(*) FROM role_permission WHERE id=?",id)!=0) {
            long free=Objects.requireNonNull(jdbc.queryForObject("SELECT GREATEST(200000,MAX(id)+1) FROM role_permission",Long.class));
            relocateBinding(id,free);
        }
        if(!matching.contains(id) && !matching.isEmpty()) relocateBinding(matching.getFirst(),id);
        if(count("SELECT COUNT(*) FROM role_permission WHERE id=?", id) == 0) {
            jdbc.update("INSERT INTO role_permission(id,role_id,permission_id,tenant_id) VALUES(?,21,?,1)", id, permission);
        }
        require(count("SELECT COUNT(*) FROM role_permission WHERE id=? AND role_id=21 AND permission_id=? AND tenant_id=1", id, permission) == 1,
            "Unexpected historical binding " + id);
        jdbc.update("""
            INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision)
            SELECT ?,?,? WHERE NOT EXISTS (SELECT 1 FROM pbac_grant_condition WHERE role_permission_id=?)
            """, id, condition, source.path("condition_revision").asLong(), id);
        requireUnactivatedBinding(id);
        jdbc.update("""
            INSERT INTO pbac_authorization_source_revision(source_kind,source_id,generation) VALUES ('ROLE_PERMISSION',?,?),('CONDITION',?,?)
            ON DUPLICATE KEY UPDATE generation=VALUES(generation)
            """,id,source.path("binding_generation").asLong(),id,source.path("condition_generation").asLong());
        var values = new Object[]{source.path("receipt_id").asText(), id, source.path("binding_generation").asLong(),
            source.path("condition_generation").asLong(), source.path("condition_revision").asLong(),
            source.path("condition_sha256").asText(), source.path("scope_kind").asText(), source.path("scope_id").asText(),
            action, source.path("resource_type").asText(), document, source.path("authorization_sha256").asText(),
            source.path("activated_epoch").asLong(), source.path("provenance_kind").asText(), source.path("provenance_id").asText(), FIXTURE_TIME};
        jdbc.update("INSERT INTO pbac_source_authorization_receipt("+SOURCE_COLUMNS+") VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", values);
        jdbc.update("INSERT INTO pbac_source_authorization("+SOURCE_COLUMNS+") VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", values);
    }

    private void seedPermission(long permission,String action,String title) {
        seedPermission(1L,permission,action,title);
    }

    private void seedPermission(Long tenant,long permission,String action,String title) {
        var found = jdbc.queryForList("SELECT id FROM permission WHERE tenant_id <=> ? AND BINARY permission_code=BINARY ? AND enabled",Long.class,tenant,action);
        require(found.size() <= 1, "Ambiguous 493 permission " + action);
        Long current = found.isEmpty() ? null : found.getFirst();
        if (current==null || current!=permission) {
            if (count("SELECT COUNT(*) FROM permission WHERE id=?",permission)!=0) {
                long free=Objects.requireNonNull(jdbc.queryForObject("SELECT GREATEST(100000,MAX(id)+1) FROM permission",Long.class));
                relocatePermission(permission,free);
            }
            if(current!=null) relocatePermission(current,permission);
        }
        if (current==null) {
            jdbc.update("INSERT INTO permission(id,tenant_id,permission_code,permission_name,enabled) VALUES(?,?,?,?,TRUE)",
                permission, tenant,action, title);
        }
        require(count("SELECT COUNT(*) FROM permission WHERE id=? AND tenant_id <=> ? AND permission_code=? AND enabled", permission, tenant,action) == 1,
            "Unexpected historical permission " + permission);
    }

    private void requireUnactivatedBinding(long id) {
        require(count("SELECT COUNT(*) FROM pbac_source_authorization_receipt WHERE role_permission_id=?",id)==0
            && count("SELECT COUNT(*) FROM pbac_source_authorization WHERE role_permission_id=?",id)==0,
            "Cannot relocate or replace an activated fixture binding " + id);
    }

    private void relocateBinding(long from,long to) {
        requireUnactivatedBinding(from);
        long original=Objects.requireNonNull(jdbc.queryForObject("SELECT permission_id FROM role_permission WHERE id=?",Long.class,from));
        long temporary=Objects.requireNonNull(jdbc.queryForObject("SELECT GREATEST(200000,MAX(id)+1) FROM permission",Long.class));
        jdbc.update("""
            INSERT INTO permission(id,tenant_id,permission_code,permission_name,enabled)
            SELECT ?,tenant_id,?,'Temporary fixture relocation',FALSE FROM permission WHERE id=?
            """,temporary,"fixture:493:binding:"+from,original);
        jdbc.update("UPDATE role_permission SET permission_id=? WHERE id=?",temporary,from);
        require(jdbc.update("""
            INSERT INTO role_permission(id,role_id,permission_id,tenant_id,created_at,created_by)
            SELECT ?,role_id,?,tenant_id,created_at,created_by FROM role_permission WHERE id=?
            """,to,original,from)==1,"Historical fixture binding relocation failed");
        transferForeignKeys("role_permission",from,to);
        require(jdbc.update("DELETE FROM role_permission WHERE id=?",from)==1,"Historical fixture old binding missing");
        require(jdbc.update("DELETE FROM permission WHERE id=?",temporary)==1,"Historical fixture temporary permission missing");
    }

    private void relocatePermission(long from,long to) {
        require(count("""
            SELECT COUNT(*) FROM pbac_source_authorization a JOIN role_permission rp ON rp.id=a.role_permission_id
            WHERE rp.permission_id=?
            """,from)==0,"Cannot relocate an already activated fixture permission "+from);
        String original=jdbc.queryForObject("SELECT permission_code FROM permission WHERE id=?",String.class,from);
        jdbc.update("UPDATE permission SET permission_code=? WHERE id=?","fixture:493:relocation:"+from,from);
        relocateRow("permission",from,to,original);
        transferForeignKeys("permission",from,to);
        require(jdbc.update("DELETE FROM permission WHERE id=?",from)==1,"Historical fixture old permission missing");
    }

    private void transferForeignKeys(String referencedTable,long from,long to) {
        for (var reference:jdbc.queryForList("""
            SELECT DISTINCT table_name,column_name FROM information_schema.key_column_usage
            WHERE table_schema=DATABASE() AND referenced_table_schema=DATABASE()
                AND referenced_table_name=? AND referenced_column_name='id'
            """,referencedTable)) {
            String table=(String)reference.get("TABLE_NAME");
            String column=(String)reference.get("COLUMN_NAME");
            require(table.matches("[a-z_]+") && column.matches("[a-z_]+"),"Unexpected 493 fixture reference");
            jdbc.update("UPDATE `"+table+"` SET `"+column+"`=? WHERE `"+column+"`=?",to,from);
        }
    }

    private void seedDictionary(JsonNode definitions) {
        var requirements = Map.of(990L,51L,991L,53L,993L,20546L,997L,47L,998L,49L,1000L,20584L,21115L,20584L);
        for (JsonNode pair : definitions.path("pairs")) {
            JsonNode retired = pair.path("old");
            JsonNode replacement = pair.path("replacement");
            seedAction(retired);
            seedAction(replacement);
            for (JsonNode requirement : pair.path("requirements")) {
                seedActionRequirement(retired.path("id").asLong(), requirement.path("permission").asLong(), 1);
                seedActionRequirement(replacement.path("id").asLong(), requirement.path("permission").asLong(), 1);
            }
            for (JsonNode edge : pair.path("newApiEdges")) {
                JsonNode api = edge.path("apiDefinition");
                long id = api.path("id").asLong();
                seedApi(id, api.path("method").asText(), api.path("path").asText(), requirements.get(id));
                seedEdge(replacement.path("id").asLong(), id);
            }
            long id = retired.path("id").asLong();
            // The archive preserves the retired definition and lineage marker, without the original receipt bytes.
            jdbc.update("""
                INSERT INTO resource_lineage_repair_receipt(carrier_type,carrier_id,tenant_id,resource_level,original_document,reason,created_at)
                SELECT 'UI_ACTION',?,1,'TENANT',?,'explicit-presentation-lineage-repair-462',?
                WHERE NOT EXISTS (SELECT 1 FROM resource_lineage_repair_receipt WHERE carrier_type='UI_ACTION' AND carrier_id=?)
                """, id, retired.toString(), FIXTURE_TIME, id);
        }
        seedApi(21115, "GET", "/dict/types/current", 20584);
        for (JsonNode tab : definitions.path("tabContainers")) seedAction(tab);
        seedActionRequirement(9438, 20584, 0);
        seedActionRequirement(9439, 20546, 0);
        seedEdge(9438, 1000);
        seedEdge(9439, 993);
        seedEdge(9439, 21115);
    }

    private void seedAction(JsonNode action) {
        long id = action.path("id").asLong();
        var candidates=jdbc.queryForList("""
            SELECT id FROM ui_action WHERE tenant_id=1 AND resource_level='TENANT' AND BINARY action_key=BINARY ?
                AND page_path=? AND presentation_kind=? AND enabled=?
            """,Long.class,action.path("key").asText(),action.path("path").asText(),action.path("kind").asText(),action.path("enabled").asInt());
        if (!alignCarrierId("ui_action",id,candidates)) {
            jdbc.update("""
                INSERT INTO ui_action(id,tenant_id,resource_level,name,title,action_key,page_path,presentation_kind,parent_menu_id,
                    enabled,dependency_declared,dependency_revision)
                VALUES(?,1,'TENANT',?,?,?,?,?,?,?,?,?)
                """, id, action.path("name").asText(), action.path("title").asText(), action.path("key").asText(),
                action.path("path").asText(), action.path("kind").asText(), action.path("page").asLong(),
                action.path("enabled").asInt(), action.path("declared").asInt(), action.path("revision").asLong());
        }
        require(count("SELECT COUNT(*) FROM ui_action WHERE id=? AND tenant_id=1 AND resource_level='TENANT' AND action_key=? AND page_path=?",
            id, action.path("key").asText(), action.path("path").asText()) == 1, "Unexpected historical ui action " + id);
    }

    private void seedActionRequirement(long action, long permission, int sort) {
        jdbc.update("""
            INSERT INTO ui_action_permission_requirement(tenant_id,ui_action_id,requirement_group,sort_order,permission_id,negated,created_at,updated_at)
            SELECT 1,?,0,?,?,FALSE,?,?
            WHERE NOT EXISTS (SELECT 1 FROM ui_action_permission_requirement WHERE ui_action_id=? AND permission_id=?)
            """, action, sort, permission, FIXTURE_TIME, FIXTURE_TIME, action, permission);
    }

    private void seedApi(long id, String method, String uri, long permission) {
        seedApi(1L,id,method,uri,permission);
    }

    private void seedApi(Long tenant,long id, String method, String uri, long permission) {
        String scope=tenant==null?"PLATFORM":"TENANT";
        var candidates=jdbc.queryForList("""
            SELECT id FROM api_endpoint WHERE tenant_id <=> ? AND resource_level=? AND enabled AND method=? AND BINARY uri=BINARY ?
            """,Long.class,tenant,scope,method,uri);
        if (!alignCarrierId("api_endpoint",id,candidates)) {
            jdbc.update("""
                INSERT INTO api_endpoint(id,tenant_id,resource_level,name,title,uri,method,enabled)
                VALUES(?,?,?,?,?,?, ?,TRUE)
                """, id, tenant,scope,"fixture-api-" + id, "Historical dictionary API", uri, method);
        }
        require(count("SELECT COUNT(*) FROM api_endpoint WHERE id=? AND tenant_id <=> ? AND resource_level=? AND enabled AND method=? AND uri=?",
            id, tenant,scope,method, uri) == 1, "Unexpected historical API " + id);
        jdbc.update("""
            INSERT INTO api_endpoint_permission_requirement(tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated,created_at,updated_at)
            SELECT ?,?,0,0,?,FALSE,?,?
            WHERE NOT EXISTS (SELECT 1 FROM api_endpoint_permission_requirement WHERE api_endpoint_id=? AND permission_id=?)
            """, tenant,id, permission, FIXTURE_TIME, FIXTURE_TIME, id, permission);
    }

    private boolean alignCarrierId(String table,long id,List<Long> candidates) {
        require(Set.of("api_endpoint","ui_action").contains(table),"Unexpected 493 carrier namespace");
        require(candidates.size()<=1,"Ambiguous historical carrier for "+id);
        if(candidates.contains(id)) return true;
        if(count("SELECT COUNT(*) FROM "+table+" WHERE id=?",id)!=0) {
            long free=Objects.requireNonNull(jdbc.queryForObject("SELECT GREATEST(100000,MAX(id)+1) FROM "+table,Long.class));
            relocateCarrier(table,id,free);
        }
        if(candidates.isEmpty()) return false;
        relocateCarrier(table,candidates.getFirst(),id);
        return true;
    }

    private void relocateCarrier(String table,long from,long to) {
        relocateRow(table,from,to,null);
        transferForeignKeys(table,from,to);
        if("ui_action".equals(table)) {
            jdbc.update("UPDATE role_navigation_grant SET carrier_id=? WHERE carrier_type='UI_ACTION' AND carrier_id=?",to,from);
        }
        require(jdbc.update("DELETE FROM "+table+" WHERE id=?",from)==1,"Historical fixture old carrier missing");
    }

    private void seedEdge(long action, long api) {
        jdbc.update("""
            INSERT INTO ui_action_api_dependency(ui_action_id,api_endpoint_id,dependency_usage)
            SELECT ?,?,'REQUIRED'
            WHERE NOT EXISTS (SELECT 1 FROM ui_action_api_dependency WHERE ui_action_id=? AND api_endpoint_id=?)
            """, action, api, action, api);
    }

    private void seedSelection(JsonNode selected) {
        require(selected.size() == 46, "Archived 493 selections incomplete");
        for (JsonNode entry : selected) {
            String carrier = entry.path("carrierType").asText();
            long id = entry.path("carrierId").asLong();
            jdbc.update("""
                INSERT INTO role_navigation_grant(role_id,carrier_type,carrier_id,created_at,created_by)
                SELECT 21,?,?,?,?
                WHERE NOT EXISTS (SELECT 1 FROM role_navigation_grant WHERE role_id=21 AND carrier_type=? AND carrier_id=?)
                """, carrier, id, entry.path("createdAt").asText(),
                entry.path("createdBy").isNull() ? null : entry.path("createdBy").asLong(), carrier, id);
        }
        jdbc.update("INSERT INTO role_navigation_revision(role_id,revision) VALUES(21,15) ON DUPLICATE KEY UPDATE revision=15");
    }

    private int count(String query, Object... args) {
        return Objects.requireNonNull(jdbc.queryForObject(query, Integer.class, args));
    }

    private static boolean sameDigest(JsonNode expected, String document) {
        try {
            return expected.asText().equals(HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(document.getBytes(StandardCharsets.UTF_8))));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }
}
