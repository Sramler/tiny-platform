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

/**
 * Registers the independent task-release action after the frozen fresh-install snapshot.
 * The new definition borrows the exact trusted fact schema of the claim action, so the
 * executable contract and the configured object type cannot drift. No grant, ALLOW policy
 * or role permission is created here: release authority must be assigned through the
 * ordinary role governance rail.
 */
public final class WorkflowTaskReleaseConfigurationMigration implements CustomTaskChange {
    private static final String ID = "632-workflow-task-release-configuration";
    private static final String ACTION = "workflow:task:release";
    private static final String POINT = "workflow-task.release";
    private static final String SOURCE_ACTION = "workflow:task:claim";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Override
    public void execute(Database database) throws CustomChangeException {
        try {
            var connection = ((JdbcConnection) database.getConnection()).getUnderlyingConnection();
            require(!connection.getAutoCommit(), "Transactional configuration migration required");
            var source = new SingleConnectionDataSource(connection, true);
            migrate(new JdbcTemplate(source));
        } catch (Exception failure) {
            throw new CustomChangeException("Workflow task release configuration refused. The transaction must roll back.", failure);
        }
    }

    private static void migrate(JdbcTemplate jdbc) {
        jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE", Long.class);
        var head = jdbc.queryForMap("SELECT revision,digest FROM operation_configuration_head WHERE id=1 AND enabled=TRUE FOR UPDATE");
        long revision = ((Number) head.get("revision")).longValue();
        String beforeDigest = ConfiguredActionAuthorizationMigration.digest(jdbc, revision);
        require(beforeDigest.equals(head.get("digest")), "Operation configuration digest mismatch");

        require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_execution_binding WHERE execution_point=?",
            Long.class, POINT) == 0, "Release execution point already configured");
        require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_definition WHERE action=?",
            Long.class, ACTION) == 0, "Release action already configured");

        var claim = jdbc.queryForMap("""
            SELECT attribute_document,tenant_template_allowed,field_capabilities_document
            FROM operation_definition WHERE action=? AND revision=? FOR UPDATE
            """, SOURCE_ACTION, revision);
        require("workflow-task".equals(jdbc.queryForObject(
            "SELECT resource_type FROM operation_definition WHERE action=? AND revision=?", String.class,
            SOURCE_ACTION, revision)), "Claim action resource type drifted");
        // The claim definition already carries the 628 taskId fact; copying it keeps the new
        // action's attribute schema byte-identical to WorkflowOperationContracts.schema10.
        require(jdbc.update("""
            INSERT INTO operation_definition(action,resource_type,attribute_document,
              tenant_template_allowed,revision,field_capabilities_document) VALUES(?,?,?,?,?,?)
            """, ACTION, "workflow-task", claim.get("attribute_document"),
            claim.get("tenant_template_allowed"), revision, claim.get("field_capabilities_document")) == 1,
            "Release definition insert failed");
        require(jdbc.update("INSERT INTO operation_execution_binding(execution_point,action,revision) VALUES(?,?,?)",
            POINT, ACTION, revision) == 1, "Release binding insert failed");

        long next = Math.addExact(revision, 1);
        jdbc.update("UPDATE operation_definition SET revision=?", next);
        jdbc.update("UPDATE operation_execution_binding SET revision=?", next);
        String digest = ConfiguredActionAuthorizationMigration.digest(jdbc, next);
        require(jdbc.update("UPDATE operation_configuration_head SET revision=?,digest=? WHERE id=1 AND revision=? AND digest=?",
            next, digest, revision, beforeDigest) == 1, "Operation configuration head changed");
        String receipt = JSON.writeValueAsString(Map.of(
            "migrationId", ID, "action", ACTION, "executionPoint", POINT,
            "schemaSource", SOURCE_ACTION, "beforeRevision", revision, "beforeDigest", beforeDigest,
            "revision", next, "digest", digest));
        jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)",
            ID, receipt, JdbcOperationConfiguration.sha(receipt));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    @Override public String getConfirmationMessage() { return "Independent workflow task release action configured"; }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor accessor) {}
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
}
