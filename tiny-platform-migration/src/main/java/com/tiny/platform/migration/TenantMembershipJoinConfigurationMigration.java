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

/** Registers admission of existing identities without assigning the new permission to any role. */
public final class TenantMembershipJoinConfigurationMigration implements CustomTaskChange {
    private static final String ID = "534-tenant-membership-join";
    private static final String ACTION = "identity:membership:join";
    private static final String POINT = "tenant-membership.join";
    private static final String ROUTE = "/sys/tenant-memberships/join";

    @Override
    public void execute(Database database) throws CustomChangeException {
        try {
            var connection = ((JdbcConnection) database.getConnection()).getUnderlyingConnection();
            require(!connection.getAutoCommit(), "Transactional migration required");
            migrate(new JdbcTemplate(new SingleConnectionDataSource(connection, true)));
        } catch (Exception failure) {
            throw new CustomChangeException("Tenant membership join registration failed", failure);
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
        require(jdbc.update("""
            INSERT INTO operation_definition(action,resource_type,attribute_document,tenant_template_allowed,revision)
            SELECT ?,d.resource_type,d.attribute_document,FALSE,? FROM operation_definition d
              JOIN operation_execution_binding b ON b.action=d.action
            WHERE b.execution_point='tenant-membership.resume' AND d.resource_type='tenant-membership'
              AND d.field_capabilities_document IS NULL
            """, ACTION, next) == 1, "Membership attribute contract required");
        jdbc.update("INSERT INTO operation_execution_binding(execution_point,action,revision) VALUES(?,?,?)", POINT, ACTION, next);

        long bindingId = jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM api_resource_binding FOR UPDATE", Long.class);
        jdbc.update("""
            INSERT INTO api_resource_binding(id,binding_id,http_method,route_template,variable_types,
                tenant_execution_point,platform_execution_point,resource_expression,scope,credential_admission)
            VALUES (?,'TenantMembership','POST',?,'{}',?,?,'join','TENANT','HTTP_AND_FINAL_PEP')
            """, bindingId, ROUTE, POINT, POINT);
        int permissions = jdbc.update("""
            INSERT INTO permission(permission_code,permission_name,module_code,action_code,permission_type,enabled,built_in_flag,tenant_id)
            SELECT ?,'加入已有账号','identity','join','OTHER',TRUE,TRUE,id
            FROM tenant WHERE deleted_at IS NULL
            """, ACTION);
        int endpoints = jdbc.update("""
            INSERT INTO api_endpoint(tenant_id,resource_level,name,title,uri,uri_shape,method,
                required_permission_id,requirements_revision,enabled)
            SELECT p.tenant_id,'TENANT','tenant-membership-join','加入已有账号',?,?,'POST',p.id,1,TRUE
            FROM permission p WHERE p.permission_code=? AND p.tenant_id IS NOT NULL
            """, ROUTE, ROUTE, ACTION);
        int requirements = jdbc.update("""
            INSERT INTO api_endpoint_permission_requirement(tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated)
            SELECT tenant_id,id,0,0,required_permission_id,FALSE FROM api_endpoint
            WHERE resource_level='TENANT' AND name='tenant-membership-join' AND method='POST' AND uri=?
            """, ROUTE);
        require(permissions == endpoints && endpoints == requirements, "Membership carrier scope mismatch");
        jdbc.update("UPDATE operation_definition SET revision=?", next);
        jdbc.update("UPDATE operation_execution_binding SET revision=?", next);
        String digest = SchedulingResultDiscardConfigurationMigration.digest(
                jdbc.queryForList("SELECT * FROM operation_definition ORDER BY action FOR UPDATE"),
                jdbc.queryForList("SELECT * FROM operation_execution_binding ORDER BY execution_point FOR UPDATE"), next);
        require(jdbc.update("UPDATE operation_configuration_head SET revision=?,digest=? WHERE id=1 AND revision=? AND digest=?",
                next, digest, revision, head.get("digest")) == 1, "Operation head changed");
        String receipt = JsonMapper.builder().build().writeValueAsString(Map.of(
                "beforeHead", head, "revision", next, "digest", digest, "bindingId", bindingId,
                "carriers", endpoints, "grantsCreated", 0));
        jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)",
                ID, receipt, JdbcOperationConfiguration.sha(receipt));
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }

    @Override public String getConfirmationMessage() { return "Tenant membership join registered without grants"; }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor accessor) {}
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
}
