package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import java.util.Map;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;

/** Registers platform membership commands without assigning the new permission to any role. */
public final class PlatformTenantMembershipConfigurationMigration implements CustomTaskChange {
    private static final String ID = "538-platform-tenant-membership";
    @Override
    public void execute(Database database) throws CustomChangeException {
        try {
            var connection = ((JdbcConnection) database.getConnection()).getUnderlyingConnection();
            require(!connection.getAutoCommit(), "Transactional migration required");
            migrate(new JdbcTemplate(new SingleConnectionDataSource(connection, true)));
        } catch (Exception failure) {
            throw new CustomChangeException("Platform tenant membership registration failed", failure);
        }
    }

    static void migrate(JdbcTemplate jdbc) {
        jdbc.queryForMap("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE");
        var head = jdbc.queryForMap("SELECT revision,digest FROM operation_configuration_head WHERE id=1 AND enabled=TRUE FOR UPDATE");
        long revision = ((Number) head.get("revision")).longValue();
        long next = Math.addExact(revision, 1);
        var definitions = jdbc.queryForList("SELECT * FROM operation_definition ORDER BY action FOR UPDATE");
        var bindings = jdbc.queryForList("SELECT * FROM operation_execution_binding ORDER BY execution_point FOR UPDATE");
        require(head.get("digest").equals(SchedulingResultDiscardConfigurationMigration.digest(definitions, bindings, revision)),
                "Operation configuration digest differs");
        long firstBindingId = jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM api_resource_binding FOR UPDATE", Long.class);
        register(jdbc, next, firstBindingId, "join", "/platform/tenants/{tenantId}/memberships/join",
                "{\"tenantId\":\"POSITIVE_LONG\"}", "{tenantId}:join", "代管加入已有账号");
        register(jdbc, next, Math.addExact(firstBindingId, 1), "remove",
                "/platform/tenants/{tenantId}/memberships/{membershipId}/remove",
                "{\"tenantId\":\"POSITIVE_LONG\",\"membershipId\":\"POSITIVE_LONG\"}",
                "{tenantId}:{membershipId}", "代管移出租户成员");
        jdbc.update("UPDATE operation_definition SET revision=?", next);
        jdbc.update("UPDATE operation_execution_binding SET revision=?", next);
        String digest = SchedulingResultDiscardConfigurationMigration.digest(
                jdbc.queryForList("SELECT * FROM operation_definition ORDER BY action FOR UPDATE"),
                jdbc.queryForList("SELECT * FROM operation_execution_binding ORDER BY execution_point FOR UPDATE"), next);
        require(jdbc.update("UPDATE operation_configuration_head SET revision=?,digest=? WHERE id=1 AND revision=? AND digest=?",
                next, digest, revision, head.get("digest")) == 1, "Operation head changed");
        String receipt = JsonMapper.builder().build().writeValueAsString(Map.of(
                "beforeHead", head, "revision", next, "digest", digest, "firstBindingId", firstBindingId,
                "carriers", 2, "grantsCreated", 0));
        jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)",
                ID, receipt, JdbcOperationConfiguration.sha(receipt));
    }

    private static void register(JdbcTemplate jdbc, long revision, long id, String verb, String route,
            String variables, String expression, String title) {
        String action = "platform:tenant:membership:" + verb;
        String point = "platform-tenant-membership." + verb;
        String name = "platform-tenant-membership-" + verb;
        require(jdbc.update("""
            INSERT INTO operation_definition(action,resource_type,attribute_document,tenant_template_allowed,revision)
            SELECT ?,d.resource_type,d.attribute_document,FALSE,? FROM operation_definition d
              JOIN operation_execution_binding b ON b.action=d.action
            WHERE b.execution_point=? AND d.resource_type='tenant-membership' AND d.field_capabilities_document IS NULL
            """, action, revision, "tenant-membership." + verb) == 1, "Membership attribute contract required");
        jdbc.update("INSERT INTO operation_execution_binding(execution_point,action,revision) VALUES(?,?,?)", point, action, revision);
        jdbc.update("""
            INSERT INTO api_resource_binding(id,binding_id,http_method,route_template,variable_types,
              tenant_execution_point,platform_execution_point,resource_expression,scope,credential_admission)
            VALUES (?,'PlatformTenantMembership','POST',?,?,?,?,?,'PLATFORM','HTTP_AND_FINAL_PEP')
            """, id, route, variables, point, point, expression);
        jdbc.update("""
            INSERT INTO permission(permission_code,permission_name,module_code,action_code,permission_type,enabled,built_in_flag,tenant_id)
            VALUES (?,?,'identity',?,'OTHER',TRUE,TRUE,NULL)
            """, action, title, verb);
        long permission = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbc.update("""
            INSERT INTO api_endpoint(tenant_id,resource_level,name,title,uri,uri_shape,method,
                required_permission_id,requirements_revision,enabled)
            VALUES (NULL,'PLATFORM',?,?,?,?,'POST',?,1,TRUE)
            """, name, title, route, route.replace("{tenantId}", "{}").replace("{membershipId}", "{}"), permission);
        long api = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        jdbc.update("""
            INSERT INTO api_endpoint_permission_requirement(tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated)
            VALUES (NULL,?,0,0,?,FALSE)
            """, api, permission);
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }

    @Override public String getConfirmationMessage() { return "Platform tenant membership actions registered without grants"; }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor accessor) {}
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
}
