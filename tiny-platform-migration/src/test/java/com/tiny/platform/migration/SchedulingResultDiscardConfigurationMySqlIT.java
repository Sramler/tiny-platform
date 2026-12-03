package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import java.sql.DriverManager;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit tiny_web rehearsal: production DML only, no fixtures/DDL/commits, mandatory rollback and readback. */
@EnabledIfEnvironmentVariable(named="RUN_RESULT_DISCARD_MIGRATION_MYSQL_IT", matches="1")
class SchedulingResultDiscardConfigurationMySqlIT {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String,String> TABLES = Map.ofEntries(
        Map.entry("operation_configuration_head","id"), Map.entry("operation_definition","action"),
        Map.entry("operation_execution_binding","execution_point"), Map.entry("operation_configuration_migration_receipt","migration_id"),
        Map.entry("api_resource_binding","id"), Map.entry("api_resource_execution","binding_row_id,command_key"),
        Map.entry("api_endpoint","id"), Map.entry("api_endpoint_permission_requirement","id"), Map.entry("permission","id"),
        Map.entry("menu","id"), Map.entry("ui_action","id"), Map.entry("ui_action_permission_requirement","id"),
        Map.entry("ui_action_api_dependency","ui_action_id,api_endpoint_id"), Map.entry("runtime_version_signal","id"),
        Map.entry("role","id"), Map.entry("role_assignment","id"), Map.entry("role_permission","id"),
        Map.entry("role_navigation_grant","role_id,carrier_type,carrier_id"), Map.entry("pbac_grant_condition","role_permission_id"),
        Map.entry("pbac_source_authorization","role_permission_id"), Map.entry("pbac_source_authorization_receipt","receipt_id"),
        Map.entry("pbac_policy_head","id"), Map.entry("pbac_policy_release","epoch"));
    private static final Set<String> PROTECTED = Set.of("role","role_assignment","role_permission","role_navigation_grant",
        "pbac_grant_condition","pbac_source_authorization","pbac_source_authorization_receipt","pbac_policy_head","pbac_policy_release");

    @Test void exactProductionMigrationPreservesOldAuthorityAndRollsBackRows() throws Exception {
        assertEquals("tiny_web", required("DB_NAME"));
        assertEquals(SchedulingResultDiscardConfigurationMigration.SERVER_UUID, required("DB_SERVER_UUID"));
        String host = optional("DB_HOST", "127.0.0.1"), port = optional("DB_PORT", "3306");
        assertTrue(host.matches("[A-Za-z0-9.:-]+") && port.matches("[0-9]{1,5}"), "Explicit local database coordinates required");
        Class.forName("com.mysql.cj.jdbc.Driver");
        try (var connection = DriverManager.getConnection("jdbc:mysql://"+host+":"+port+"/tiny_web?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai", optional("DB_USER","root"), required("DB_PASSWORD"))) {
            var source = new SingleConnectionDataSource(connection,true); var jdbc = new JdbcTemplate(source);
            var target = jdbc.queryForMap("SELECT DATABASE() databaseName,@@server_uuid serverUuid");
            assertEquals("tiny_web",target.get("databaseName")); assertEquals(SchedulingResultDiscardConfigurationMigration.SERVER_UUID,target.get("serverUuid"));
            assertEquals(5L,jdbc.queryForObject("SELECT revision FROM operation_configuration_head WHERE id=1",Long.class));
            connection.setTransactionIsolation(java.sql.Connection.TRANSACTION_REPEATABLE_READ); connection.setAutoCommit(false);
            var before = snapshot(jdbc);
            try {
                SchedulingResultDiscardConfigurationMigration.migrate(jdbc);
                    assertEquals(6L,jdbc.queryForObject("SELECT revision FROM operation_configuration_head WHERE id=1",Long.class));
                    var document=JSON.readTree(jdbc.queryForObject("SELECT document FROM operation_configuration_migration_receipt WHERE migration_id=?",String.class,SchedulingResultDiscardConfigurationMigration.ID));
                    assertEquals(6,document.path("carriers").size()); assertEquals(2,document.path("newGestures").size());
                    assertEquals(4,document.path("commandsAfter").size());
                    for(var old:document.path("commandsBefore")) assertTrue(java.util.stream.StreamSupport.stream(document.path("commandsAfter").spliterator(),false).anyMatch(old::equals));
                    assertEquals(6L,jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE permission_code IN ('platform:scheduling:result:discard','scheduling:result:discard')",Long.class));
                    assertEquals(0L,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission r JOIN permission p ON p.id=r.permission_id WHERE p.permission_code IN ('platform:scheduling:result:discard','scheduling:result:discard')",Long.class));
                var changed = snapshot(jdbc);
                for(String table:PROTECTED)assertEquals(before.get(table),changed.get(table),"Protected authority changed: "+table);
            } finally {
                connection.rollback(); connection.setAutoCommit(true);
                assertEquals(before,snapshot(jdbc),"Rollback must restore all sampled configuration, carriers and protected authority");
            }
            System.out.println("513 rehearsal serverUuid="+target.get("serverUuid")+", sampledTables="+TABLES.size()+", rollbackReadbackMatched=true");
        }
    }
    private static Map<String,String> snapshot(JdbcTemplate jdbc) {
        var snapshot = new TreeMap<String,String>();
        for(var table:TABLES.entrySet()) snapshot.put(table.getKey(),JdbcOperationConfiguration.sha(JSON.writeValueAsString(jdbc.queryForList("SELECT * FROM `"+table.getKey()+"` ORDER BY "+table.getValue()))));
        return snapshot;
    }
    private static String required(String name) { String value=System.getenv(name); if(value==null||value.isBlank())throw new IllegalStateException("Missing required environment variable: "+name); return value; }
    private static String optional(String name,String fallback) { String value=System.getenv(name); return value==null||value.isBlank()?fallback:value; }
}
