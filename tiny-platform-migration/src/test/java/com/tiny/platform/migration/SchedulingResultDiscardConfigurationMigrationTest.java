package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import com.tiny.platform.migration.SchedulingResultDiscardConfigurationMigration.*;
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

class SchedulingResultDiscardConfigurationMigrationTest {
    @Test void newAdministrativeBranchPreservesAllOriginalMappingsAndAddsNoAuthority() throws Exception {
        var jdbc = new Rows();
        SchedulingResultDiscardConfigurationMigration.migrate(jdbc);
        assertEquals(411, jdbc.definitions.size()); assertEquals(525, jdbc.bindings.size());
        assertEquals(4, jdbc.commands.size());
        assertEquals(6, jdbc.writes.stream().filter(s -> s.startsWith("INSERT INTO permission(")).count());
        assertEquals(2, jdbc.writes.stream().filter(s -> s.startsWith("INSERT INTO ui_action(")).count());
        assertEquals(6, jdbc.writes.stream().filter(s -> s.startsWith("UPDATE api_endpoint")).count());
        assertTrue(jdbc.writes.stream().noneMatch(s -> s.contains("role_") || s.contains("pbac_source")
            || s.startsWith("DELETE") || s.contains("UPDATE user") || s.contains("UPDATE pbac_policy") || s.contains("SET required_permission_id")));
        var document = JsonMapper.builder().build().readTree(jdbc.receipt);
        assertEquals(5, document.path("beforeHead").path("revision").asInt());
        assertEquals(6, document.path("revision").asInt());
        assertEquals(6, document.path("carriers").size()); assertEquals(2, document.path("newGestures").size());
        assertEquals(0, document.path("grantsCreated").asInt()); assertFalse(document.path("tenantTemplateAllowed").asBoolean());
        for (var carrier : document.path("carriers")) {
            assertEquals(3, carrier.path("requirementsBefore").size()); assertEquals(4, carrier.path("requirementsAfter").size());
            for (var before : carrier.path("requirementsBefore")) assertTrue(java.util.stream.StreamSupport.stream(carrier.path("requirementsAfter").spliterator(),false).anyMatch(before::equals));
        }
        for (var row : jdbc.definitions) if (row.get("action").toString().endsWith("scheduling:result:discard")) {
            assertEquals(false, row.get("tenant_template_allowed")); assertNull(row.get("field_capabilities_document"));
        }
        assertEquals(2, jdbc.dependencies.stream().filter(a -> a[2].toString().endsWith("scheduling:result:discard") && a[3].toString().endsWith(".execution.discard-result")).count());
        assertEquals(2, jdbc.dependencies.stream().filter(a -> a[2].toString().endsWith("scheduling:log:read") && a[3].toString().endsWith(".scheduling.log.read")).count());
    }

    @Test void allPreconditionsIncludingLastScopeAndParentDriftRejectBeforeAnyMutation() throws Exception {
        for (String fault : List.of("database", "server", "head", "digest", "receipt", "route", "commands", "endpoint-count", "scope", "negation", "group", "permission", "collision", "lineage", "parent", "read-action", "gesture-collision")) {
            var jdbc = new Rows(); jdbc.fault = fault;
            assertThrows(IllegalStateException.class, () -> SchedulingResultDiscardConfigurationMigration.migrate(jdbc), fault);
            assertTrue(jdbc.writes.isEmpty(), "No writes before entire preflight passed: " + fault);
        }
    }

    @Test void lateFailureCannotPublishACompletionReceiptOrCommitTheOwningTransaction() throws Exception {
        for (String fault : List.of("write-failure", "after-requirements", "after-old-mapping", "head-cas", "receipt-insert")) {
            var jdbc = new Rows(); jdbc.fault = fault;
            assertThrows(IllegalStateException.class, () -> SchedulingResultDiscardConfigurationMigration.migrate(jdbc), fault);
            assertNull(jdbc.receipt, "The Liquibase owner must roll back failed mutations; no completion receipt: " + fault);
        }
        var connection = mock(Connection.class); when(connection.getAutoCommit()).thenReturn(true);
        var database = mock(Database.class); when(database.getConnection()).thenReturn(new JdbcConnection(connection));
        assertThrows(CustomChangeException.class, () -> new SchedulingResultDiscardConfigurationMigration().execute(database));
        verify(connection, never()).commit(); verify(connection, never()).rollback();
        verify(connection, never()).prepareStatement(anyString());
    }

    @Test void physicalCommandAndConditionChangesCannotBeReinterpretedAsAdministrativeAuthority() throws Exception {
        var jdbc = new Rows(); var plan = SchedulingResultDiscardConfigurationMigration.ENDPOINTS.getFirst();
        assertTrue(SchedulingResultDiscardConfigurationMigration.exactPhysicalCommands(jdbc.commands));
        jdbc.commands.getFirst().put("platform_execution_point", "platform.scheduling.execution.discard-result");
        assertFalse(SchedulingResultDiscardConfigurationMigration.exactPhysicalCommands(jdbc.commands));
        for (Object bad : Arrays.asList(null, 2, -1, "false", "0", true)) {
            var rows = copy(jdbc.requirements.get(plan.id())); rows.getFirst().put("negated", bad);
            assertFalse(SchedulingResultDiscardConfigurationMigration.exactPhysicalRequirements(rows, plan));
        }
        var rows = copy(jdbc.requirements.get(plan.id())); rows.getLast().put("permission_tenant", 3L);
        assertFalse(SchedulingResultDiscardConfigurationMigration.exactPhysicalRequirements(rows, plan));
    }

    private static List<Map<String,Object>> copy(List<Map<String,Object>> rows) { return rows.stream().map(r -> (Map<String,Object>) new LinkedHashMap<>(r)).collect(java.util.stream.Collectors.toCollection(ArrayList::new)); }
    private static Map<String,Object> row(Object... values) { var result = new LinkedHashMap<String,Object>(); for (int i=0;i<values.length;i+=2) result.put((String)values[i],values[i+1]); return result; }
    private static final class Rows extends JdbcTemplate {
        final List<Map<String,Object>> definitions = new ArrayList<>(), bindings = new ArrayList<>(), commands = new ArrayList<>();
        final List<Map<String,Object>> endpoints = new ArrayList<>(); final Map<Long,List<Map<String,Object>>> requirements = new HashMap<>();
        final List<String> writes = new ArrayList<>(); final List<Object[]> dependencies = new ArrayList<>();
        final Map<Long,Map<String,Object>> ui = new HashMap<>(), menus = new HashMap<>();
        final Map<Long,String> newActions = new HashMap<>(); final Map<Long,Object> newTenants = new HashMap<>();
        String fault = "", receipt; long lastId = 30000;
        Rows() throws Exception {
            var frozen = FrozenOperationConfiguration.registry();
            var current = com.tiny.platform.testsupport.OperationConfigurationFixture.load();
            for (var operation : frozen.operations()) {
                if (Set.of("system:user:credential:read", "system:user:credential:replace").contains(operation.action())) continue;
                var fields = current.requireAction(operation.action()).fieldCapabilities();
                definitions.add(row("action",operation.action(),"resource_type",operation.resourceType(),"attribute_document",FrozenOperationConfiguration.attributes(operation),
                    "tenant_template_allowed",frozen.allowsTenantTemplate(operation.action()),"revision",5L,"field_capabilities_document",JdbcOperationConfiguration.fields(fields)));
                for (String point : operation.executionPoints()) bindings.add(row("execution_point",point,"action",operation.action(),"revision",5L));
            }
            Path root = Path.of("").toAbsolutePath(); while (!Files.isDirectory(root.resolve(".agent"))) root = root.getParent();
            for (String line : Files.readAllLines(root.resolve("docs/acceptance/configured-action-authorization-20261109/test-execution-bindings.tsv")).subList(1,6)) {
                var parts = line.split("\t"); bindings.add(row("execution_point",parts[0],"action",parts[1],"revision",5L));
            }
            assertEquals(SchedulingResultDiscardConfigurationMigration.BEFORE_DIGEST, SchedulingResultDiscardConfigurationMigration.digest(definitions,bindings,5));
            for (String action : List.of("PAUSE","RESUME","TERMINATE")) commands.add(row("binding_row_id",184L,"command_key",action,"tenant_execution_point","tenant.scheduling.execution."+action.toLowerCase(Locale.ROOT),"platform_execution_point","platform.scheduling.execution."+action.toLowerCase(Locale.ROOT)));
            for (var plan : SchedulingResultDiscardConfigurationMigration.ENDPOINTS) {
                endpoints.add(row("id",plan.id(),"tenant_id",plan.tenant(),"resource_level",plan.scope(),"enabled",true,"method","POST","uri_shape",SchedulingResultDiscardConfigurationMigration.ROUTE,"uri","/scheduling/execution-log/{instanceId}/control","requirements_revision",1L,"required_permission_id",plan.pause()));
                var required = new ArrayList<Map<String,Object>>(); var ids = List.of(plan.pause(),plan.resume(),plan.terminate());
                for (int group=0;group<3;group++) required.add(requirement(plan,ids.get(group),group,plan.prefix()+"scheduling:execution:"+List.of("pause","resume","terminate").get(group)));
                requirements.put(plan.id(), required);
            }
            for (var gesture : SchedulingResultDiscardConfigurationMigration.GESTURES) {
                var plan = gesture.endpoint();
                ui.put(gesture.existing(), row("id",gesture.existing(),"tenant_id",plan.tenant(),"resource_level",plan.scope(),"enabled",true,"action_key","scheduling-execution-terminate","page_path",gesture.path(),"parent_menu_id",gesture.page(),"parent_ui_action_id",gesture.parent()));
                if (gesture.parent()!=null) ui.put(gesture.parent(), row("id",gesture.parent(),"tenant_id",plan.tenant(),"resource_level",plan.scope(),"enabled",true,"action_key","scheduling-logs","page_path",gesture.path(),"parent_menu_id",gesture.page(),"parent_ui_action_id",null,"presentation_kind","TAB"));
                menus.put(gesture.page(), row("id",gesture.page(),"tenant_id",plan.tenant(),"resource_level",plan.scope(),"enabled",true,"type",1L,"path",gesture.path(),"parent_id",null));
                requirements.put(gesture.readApi(), new ArrayList<>(List.of(row("api_endpoint_id",gesture.readApi(),"tenant_id",plan.tenant(),"permission_tenant",plan.tenant(),"permission_enabled",true,"negated",false,"permission_code",plan.prefix()+"scheduling:log:read"))));
            }
        }
        private static Map<String,Object> requirement(Endpoint plan,long permission,int group,String action) {
            return row("id",plan.id()*10+group,"api_endpoint_id",plan.id(),"tenant_id",plan.tenant(),"permission_id",permission,"permission_tenant",plan.tenant(),"permission_enabled",true,"requirement_group",group,"sort_order",1,"negated",false,"permission_code",action);
        }
        @Override public Map<String,Object> queryForMap(String sql) { return row("databaseName",fault.equals("database")?"wrong":"tiny_web","serverUuid",fault.equals("server")?"wrong":SchedulingResultDiscardConfigurationMigration.SERVER_UUID); }
        @Override public List<Map<String,Object>> queryForList(String sql) { return queryForList(sql,new Object[0]); }
        @Override public List<Map<String,Object>> queryForList(String sql,Object... args) {
            if (sql.startsWith("SELECT epoch")) return List.of(row("epoch",17L));
            if (sql.startsWith("SELECT revision,digest")) return List.of(row("revision",fault.equals("head")?4L:5L,"digest",SchedulingResultDiscardConfigurationMigration.BEFORE_DIGEST));
            if (sql.contains("FROM operation_definition")) { var rows=copy(definitions); if(fault.equals("digest"))rows.getFirst().put("resource_type","different"); return rows; }
            if (sql.contains("FROM operation_execution_binding")) { var rows=copy(bindings); if(fault.equals("after-old-mapping")&&!writes.isEmpty()) rows.getFirst().put("action","changed"); return rows; }
            if (sql.contains("FROM api_resource_binding")) return List.of(row("id",184L,"http_method",fault.equals("route")?"GET":"POST","route_template","/scheduling/execution-log/{log}/control","scope","PLATFORM_OR_TENANT","resource_expression","{log}","credential_admission","SCOPE_ONLY","tenant_execution_point","tenant.scheduling.execution.pause","platform_execution_point","platform.scheduling.execution.pause"));
            if (sql.contains("FROM api_resource_execution")) { var rows=copy(commands); if(fault.equals("commands"))rows.removeFirst(); return rows; }
            if (sql.contains("FROM api_endpoint WHERE method")) { var rows=copy(endpoints); if(fault.equals("endpoint-count"))rows.removeLast(); if(fault.equals("scope"))rows.getLast().put("tenant_id",999L); return rows; }
            if (sql.contains("FROM api_endpoint_permission_requirement")) {
                long id=((Number)args[0]).longValue(); var rows=copy(requirements.get(id));
                if(id==21762) switch(fault) {case "negation" -> rows.getFirst().put("negated",true); case "group" -> rows.getFirst().put("requirement_group",9); case "permission" -> rows.getLast().put("permission_enabled",false);}
                if(fault.equals("after-requirements")&&!writes.isEmpty())rows.removeFirst();
                if(fault.equals("read-action")&&id==20591)rows.getFirst().put("permission_code","wrong"); return rows;
            }
            if (sql.contains("FROM ui_action WHERE id")) { var result=new LinkedHashMap<>(ui.get(((Number)args[0]).longValue())); if(fault.equals("lineage"))result.put("parent_menu_id",999L); return List.of(result); }
            if (sql.contains("FROM menu WHERE id")) { var result=new LinkedHashMap<>(menus.get(((Number)args[0]).longValue())); if(fault.equals("parent"))result.put("enabled",false); return List.of(result); }
            if (sql.contains("FROM api_endpoint WHERE id")) {
                var gesture=SchedulingResultDiscardConfigurationMigration.GESTURES.stream().filter(g->g.readApi()==((Number)args[0]).longValue()).findFirst().orElseThrow(); var plan=gesture.endpoint();
                return List.of(row("tenant_id",plan.tenant(),"resource_level",plan.scope(),"enabled",true,"method","GET","uri_shape",SchedulingResultDiscardConfigurationMigration.ROUTE));
            }
            throw new AssertionError(sql);
        }
        @Override public <T> T queryForObject(String sql,Class<T> type) { return queryForObject(sql,type,new Object[0]); }
        @Override public <T> T queryForObject(String sql,Class<T> type,Object... args) {
            long value=0;
            if(sql.contains("LAST_INSERT_ID"))value=lastId;
            else if(sql.contains("operation_configuration_migration_receipt"))value=fault.equals("receipt")?1:0;
            else if(sql.contains("FROM permission"))value=fault.equals("collision")&&Objects.equals(args[1],7L)?1:0;
            else if(sql.contains("FROM ui_action"))value=fault.equals("gesture-collision")?1:0;
            else throw new AssertionError(sql);
            return type.cast(value);
        }
        @Override public int update(String sql) { return update(sql,new Object[0]); }
        @Override public int update(String sql,Object... args) {
            writes.add(sql);
            if(sql.startsWith("INSERT INTO operation_definition"))definitions.add(row("action",args[0],"resource_type","scheduling-handler-control","attribute_document",args[1],"tenant_template_allowed",false,"revision",5L,"field_capabilities_document",null));
            else if(sql.startsWith("INSERT INTO operation_execution_binding"))bindings.add(row("execution_point",args[0],"action",args[1],"revision",5L));
            else if(sql.startsWith("INSERT INTO api_resource_execution"))commands.add(row("binding_row_id",184L,"command_key","DISCARD_RESULT","tenant_execution_point","tenant.scheduling.execution.discard-result","platform_execution_point","platform.scheduling.execution.discard-result"));
            else if(sql.startsWith("INSERT INTO permission(")) { lastId++; newActions.put(lastId,args[0].toString()); newTenants.put(lastId,args[1]); if(fault.equals("write-failure"))throw new IllegalStateException("Injected write failure"); }
            else if(sql.startsWith("INSERT INTO api_endpoint_permission_requirement")) {
                long endpoint=((Number)args[1]).longValue(),permission=((Number)args[2]).longValue();
                var plan=SchedulingResultDiscardConfigurationMigration.ENDPOINTS.stream().filter(e->e.id()==endpoint).findFirst().orElseThrow();
                requirements.get(endpoint).add(requirement(plan,permission,3,newActions.get(permission)));
            } else if(sql.startsWith("UPDATE api_endpoint")) { /* CAS SQL is asserted below; old primary is never assigned. */ assertFalse(sql.contains("SET required_permission_id")); }
            else if(sql.startsWith("INSERT INTO ui_action("))lastId++;
            else if(sql.startsWith("INSERT INTO ui_action_permission_requirement")) { }
            else if(sql.startsWith("INSERT INTO ui_action_api_dependency"))dependencies.add(args);
            else if(sql.startsWith("UPDATE operation_definition"))definitions.forEach(r->r.put("revision",6L));
            else if(sql.startsWith("UPDATE operation_execution_binding"))bindings.forEach(r->r.put("revision",6L));
            else if(sql.startsWith("UPDATE operation_configuration_head")) { if(fault.equals("head-cas"))return 0; }
            else if(sql.startsWith("INSERT INTO runtime_version_signal")) { }
            else if(sql.startsWith("INSERT INTO operation_configuration_migration_receipt")) { if(fault.equals("receipt-insert"))return 0; receipt=(String)args[1]; }
            else throw new AssertionError(sql);
            return 1;
        }
    }
}
