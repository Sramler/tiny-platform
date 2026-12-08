package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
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
import tools.jackson.databind.node.ArrayNode;

/** Registers the trusted owner fact for task queries without changing any authorization source. */
public final class ExportTaskOwnerAttributeMigration implements CustomTaskChange {
    private static final String ID = "622-export-task-owner-attribute";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final List<String> POINTS = List.of("platform.export.task.list", "platform.export.task.read",
        "tenant.export.task.list", "tenant.export.task.read");

    @Override
    public void execute(Database database) throws CustomChangeException {
        try {
            var connection = ((JdbcConnection) database.getConnection()).getUnderlyingConnection();
            require(!connection.getAutoCommit(), "Transactional configuration migration required");
            var source = new SingleConnectionDataSource(connection, true);
            migrate(new JdbcTemplate(source));
        } catch (Exception failure) {
            throw new CustomChangeException("Export task owner attribute migration refused. The transaction must roll back.", failure);
        }
    }

    private static void migrate(JdbcTemplate jdbc) {
        jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE", Long.class);
        var head = jdbc.queryForMap("SELECT revision,digest FROM operation_configuration_head WHERE id=1 AND enabled=TRUE FOR UPDATE");
        long revision = ((Number) head.get("revision")).longValue();
        String beforeDigest = ConfiguredActionAuthorizationMigration.digest(jdbc, revision);
        require(beforeDigest.equals(head.get("digest")), "Operation configuration digest mismatch");

        var actions = new ArrayList<String>();
        for (String point : POINTS) {
            var operation = jdbc.queryForMap("""
                SELECT d.action,d.resource_type,d.attribute_document
                FROM operation_execution_binding b JOIN operation_definition d ON d.action=b.action
                WHERE b.execution_point=? AND b.revision=? AND d.revision=? FOR UPDATE
                """, point, revision, revision);
            String action = (String) operation.get("action");
            require("export-task".equals(operation.get("resource_type")), "Unexpected export task resource: " + point);
            require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_execution_binding WHERE action=?", Long.class, action) == 1,
                "Export task query shares an unreviewed execution point: " + point);
            String document = appendOwnerAttribute((String) operation.get("attribute_document"));
            require(jdbc.update("UPDATE operation_definition SET attribute_document=? WHERE action=? AND revision=?",
                document, action, revision) == 1, "Export task query definition changed: " + point);
            actions.add(action);
        }

        long next = Math.addExact(revision, 1);
        jdbc.update("UPDATE operation_definition SET revision=?", next);
        jdbc.update("UPDATE operation_execution_binding SET revision=?", next);
        String digest = ConfiguredActionAuthorizationMigration.digest(jdbc, next);
        require(jdbc.update("UPDATE operation_configuration_head SET revision=?,digest=? WHERE id=1 AND revision=? AND digest=?",
            next, digest, revision, beforeDigest) == 1, "Operation configuration head changed");
        String receipt = JSON.writeValueAsString(Map.of("actions", actions, "executionPoints", POINTS,
            "beforeRevision", revision, "beforeDigest", beforeDigest, "revision", next, "digest", digest));
        jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)",
            ID, receipt, JdbcOperationConfiguration.sha(receipt));
    }

    static String appendOwnerAttribute(String document) {
        if (!(JSON.readTree(document) instanceof ArrayNode attributes)) {
            throw new IllegalStateException("Operation attribute array required");
        }
        var names = new HashSet<List<String>>();
        for (var attribute : attributes) {
            require(attribute.size() == 3 && attribute.path("namespace").isTextual()
                    && attribute.path("name").isTextual() && attribute.path("type").isTextual(),
                "Canonical operation attribute required");
            require(names.add(List.of(attribute.get("namespace").asText(), attribute.get("name").asText())),
                "Duplicate operation attribute");
        }
        require(!names.contains(List.of("RESOURCE", "ownerId")), "Export task owner attribute already configured");
        attributes.addObject().put("namespace", "RESOURCE").put("name", "ownerId").put("type", "TEXT");
        return JSON.writeValueAsString(attributes);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    @Override public String getConfirmationMessage() { return "Trusted export task owner attribute configured for four task queries"; }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor accessor) {}
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
}
