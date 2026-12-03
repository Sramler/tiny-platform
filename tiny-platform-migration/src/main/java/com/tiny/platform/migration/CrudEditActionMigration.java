package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcSourceAuthorizationStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;

/** Converts synonymous action identities while retaining existing authorization evidence. */
public final class CrudEditActionMigration implements CustomTaskChange {
    private static final String ID = "590-crud-edit-action-identities";
    private static final PolicyReleaseCodec CODEC = new PolicyReleaseCodec();
    private static final Map<String, String> ACTIONS = Map.of(
        "access:role:update", "access:role:edit",
        "access:menu:update", "access:menu:edit",
        "platform:identity:update", "platform:identity:edit");

    @Override
    public void execute(Database database) throws CustomChangeException {
        executeRename(database, ID, "crud-edit-590", ACTIONS);
    }

    static void executeRename(Database database, String migrationId, String receiptPrefix,
            Map<String, String> actions) throws CustomChangeException {
        executeRename(database, migrationId, receiptPrefix, actions, jdbc -> {});
    }

    static void executeRename(Database database, String migrationId, String receiptPrefix,
            Map<String, String> actions, Consumer<JdbcTemplate> prepare) throws CustomChangeException {
        executeRename(database, migrationId, receiptPrefix, actions, prepare, (jdbc, action) -> {});
    }

    static void executeRename(Database database, String migrationId, String receiptPrefix, Map<String, String> actions,
            Consumer<JdbcTemplate> prepare, java.util.function.BiConsumer<JdbcTemplate,String> migrateBaseline) throws CustomChangeException {
        try {
            var connection = ((JdbcConnection) database.getConnection()).getUnderlyingConnection();
            require(!connection.getAutoCommit(), "Transactional migration required");
            var source = new SingleConnectionDataSource(connection, true);
            migrate(new JdbcTemplate(source), new JdbcOperationConfiguration(source), migrationId, receiptPrefix, actions, prepare, migrateBaseline);
        } catch (Exception failure) {
            throw new CustomChangeException("CRUD action migration refused. The transaction must roll back.", failure);
        }
    }

    private static void migrate(JdbcTemplate jdbc, JdbcOperationConfiguration configuration, String migrationId,
            String receiptPrefix, Map<String, String> actions, Consumer<JdbcTemplate> prepare, java.util.function.BiConsumer<JdbcTemplate,String> migrateBaseline) {
        long epoch = jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE", Long.class);
        var head = jdbc.queryForMap("SELECT revision,digest FROM operation_configuration_head WHERE id=1 AND enabled=TRUE FOR UPDATE");
        long revision = ((Number) head.get("revision")).longValue();
        var originalRegistry = configuration.readInExistingJdbcTransaction();
        var releases = jdbc.queryForList("SELECT document,digest FROM pbac_policy_release WHERE epoch=? FOR SHARE", epoch);
        PolicyRelease original = null;
        if (epoch != 0) {
            require(releases.size() == 1, "Published policy release is missing");
            var row = releases.getFirst();
            byte[] bytes = (byte[]) row.get("document");
            require(hash(bytes).equals(row.get("digest")), "Published policy digest mismatch");
            original = CODEC.decode(bytes);
            require(original.epoch() == epoch, "Published policy epoch mismatch");
            original.compile(originalRegistry, Set.of());
        }

        prepare.accept(jdbc);
        var receipts = new ArrayList<Map<String, Object>>();
        for (String oldAction : actions.keySet().stream().sorted().toList()) {
            String newAction = actions.get(oldAction);
            var operation = originalRegistry.requireAction(oldAction);
            require(jdbc.queryForObject("SELECT COUNT(*) FROM permission WHERE permission_code=?", Long.class, newAction) == 0,
                "Target permission already exists: " + newAction);
            require(jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM pbac_workload_source_grant WHERE BINARY action=BINARY ?)
                     + (SELECT COUNT(*) FROM pbac_workload_grant g
                          JOIN pbac_workload_principal p ON p.principal_id=g.principal_id
                          WHERE BINARY g.action=BINARY ? AND p.enabled AND p.expires_at>CURRENT_TIMESTAMP
                            AND g.ends_at>CURRENT_TIMESTAMP)
                     + (SELECT COUNT(*) FROM pbac_grant_limit_receipt l
                          JOIN pbac_source_authorization a ON a.receipt_id=l.receipt_id
                          WHERE LOCATE(?,CONVERT(l.document USING utf8mb4))>0)
                """, Long.class, oldAction, oldAction, "\"" + oldAction + "\"") == 0,
                "Unreviewed active baseline, workload, or grant ceiling references " + oldAction);
            migrateSources(jdbc, oldAction, newAction, operation.resourceType(), receipts, receiptPrefix, actions);
            require(jdbc.update("""
                INSERT INTO operation_definition(action,resource_type,attribute_document,tenant_template_allowed,revision,field_capabilities_document)
                SELECT ?,resource_type,attribute_document,tenant_template_allowed,revision,field_capabilities_document
                FROM operation_definition WHERE action=?
                """, newAction, oldAction) == 1, "Missing operation definition: " + oldAction);
            require(jdbc.update("UPDATE operation_execution_binding SET action=? WHERE action=?", newAction, oldAction)
                == operation.executionPoints().size(), "Execution binding drift: " + oldAction);
            migrateBaseline.accept(jdbc, oldAction);
            require(jdbc.queryForObject("SELECT COUNT(*) FROM account_baseline_rule WHERE BINARY action=BINARY ?",
                Long.class, oldAction) == 0, "Unmigrated baseline reference: " + oldAction);
            require(jdbc.update("DELETE FROM operation_definition WHERE action=?", oldAction) == 1, "Old definition missing");
            jdbc.update("UPDATE permission SET permission_code=?,action_code=?,updated_at=NOW() WHERE BINARY permission_code=BINARY ?", newAction, newAction.substring(newAction.lastIndexOf(':') + 1), oldAction);
            jdbc.update("UPDATE api_endpoint SET permission=?,updated_at=NOW() WHERE BINARY permission=BINARY ?", newAction, oldAction);
            jdbc.update("""
                UPDATE menu_api_dependency d JOIN menu m ON m.id=d.menu_id
                SET d.business_action=?,m.dependency_revision=m.dependency_revision+1,m.updated_at=NOW()
                WHERE BINARY d.business_action=BINARY ?
                """, newAction, oldAction);
            jdbc.update("""
                UPDATE ui_action_api_dependency d JOIN ui_action u ON u.id=d.ui_action_id
                SET d.business_action=?,u.dependency_revision=u.dependency_revision+1,u.updated_at=NOW()
                WHERE BINARY d.business_action=BINARY ?
                """, newAction, oldAction);
            jdbc.update("UPDATE operation_verification_policy SET action=?,revision=revision+1 WHERE BINARY action=BINARY ?", newAction, oldAction);
        }

        long next = Math.addExact(revision, 1);
        jdbc.update("UPDATE operation_definition SET revision=?", next);
        jdbc.update("UPDATE operation_execution_binding SET revision=?", next);
        String digest = ConfiguredActionAuthorizationMigration.digest(jdbc, next);
        require(jdbc.update("UPDATE operation_configuration_head SET revision=?,digest=? WHERE id=1 AND revision=? AND digest=?",
            next, digest, revision, head.get("digest")) == 1, "Operation head changed");
        var registry = configuration.readInExistingJdbcTransaction();
        long successorEpoch = epoch;
        if (original != null) {
            var successor = new PolicyRelease(Math.addExact(epoch, 1), original.policies().stream().map(policy -> rename(policy, actions)).toList(),
                original.platformConstraints().stream().map(constraint -> new PolicyModel.PlatformConstraint(
                    constraint.id(), actions.getOrDefault(constraint.action(), constraint.action()), constraint.resourceType(), constraint.condition())).toList());
            successor.compile(registry, Set.of());
            byte[] bytes = CODEC.encode(successor);
            successorEpoch = successor.epoch();
            jdbc.update("INSERT INTO pbac_policy_release(epoch,document,digest,actor_id) VALUES(?,?,?,?)",
                successorEpoch, bytes, hash(bytes), "migration:" + migrationId);
            require(jdbc.update("UPDATE pbac_policy_head SET epoch=? WHERE id=1 AND epoch=?", successorEpoch, epoch) == 1,
                "Policy head changed");
        }
        for (var receipt : receipts) {
            JdbcSourceAuthorizationStore.current(jdbc, (long) receipt.get("binding"),
                (PolicyModel.Scope) receipt.get("scope"), (String) receipt.get("action"), (String) receipt.get("resource"));
        }
        jdbc.update("""
            UPDATE runtime_version_signal SET version_seq=version_seq+1,version_value=UUID(),reason=?,updated_at=NOW()
            WHERE version_domain IN ('MENU_CONFIG','AUTHORIZATION')
            """, migrationId);
        String document = JsonMapper.builder().build().writeValueAsString(Map.of(
            "actions", actions, "beforeRevision", revision, "afterRevision", next, "beforeEpoch", epoch,
            "afterEpoch", successorEpoch, "sources", receipts));
        jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)",
            migrationId, document, JdbcOperationConfiguration.sha(document));
    }

    private static void migrateSources(JdbcTemplate jdbc, String oldAction, String newAction, String resource,
            List<Map<String, Object>> receipts, String receiptPrefix, Map<String, String> actions) {
        for (var row : jdbc.queryForList("""
            SELECT a.role_permission_id,a.scope_kind,a.scope_id,p.permission_code
            FROM pbac_source_authorization a
            JOIN role_permission rp ON rp.id=a.role_permission_id
            JOIN permission p ON p.id=rp.permission_id
            WHERE BINARY a.action=BINARY ? ORDER BY a.role_permission_id FOR UPDATE
            """, oldAction)) {
            require(oldAction.equals(row.get("permission_code")), "Source permission identity drift");
            long binding = ((Number) row.get("role_permission_id")).longValue();
            var scope = new PolicyModel.Scope(PolicyModel.ScopeKind.valueOf((String) row.get("scope_kind")), (String) row.get("scope_id"));
            var prior = JdbcSourceAuthorizationStore.current(jdbc, binding, scope, oldAction, resource);
            String id = receiptPrefix + ":" + binding + ":" + JdbcOperationConfiguration.sha(prior.receiptId()).substring(0, 16);
            var successor = successor(prior.authorization(), id, newAction, actions);
            String document = new String(CODEC.encodeSourceAuthorization(successor), StandardCharsets.UTF_8);
            String digest = JdbcOperationConfiguration.sha(document);
            require(jdbc.update("""
                INSERT INTO pbac_source_authorization_receipt(receipt_id,role_permission_id,binding_generation,condition_generation,
                  condition_revision,condition_sha256,scope_kind,scope_id,action,resource_type,authorization_document,
                  authorization_sha256,activated_epoch,provenance_kind,provenance_id,created_at)
                SELECT ?,role_permission_id,binding_generation,condition_generation,condition_revision,condition_sha256,scope_kind,
                  scope_id,?,resource_type,?,?,activated_epoch,provenance_kind,provenance_id,NOW(6)
                FROM pbac_source_authorization WHERE role_permission_id=? AND receipt_id=?
                """, id, newAction, document, digest, binding, prior.receiptId()) == 1, "Could not append successor receipt");
            require(jdbc.update("""
                UPDATE pbac_source_authorization SET receipt_id=?,action=?,authorization_document=?,authorization_sha256=?
                WHERE role_permission_id=? AND receipt_id=?
                """, id, newAction, document, digest, binding, prior.receiptId()) == 1, "Current source changed");
            receipts.add(Map.of("binding", binding, "scope", scope, "action", newAction, "resource", resource,
                "priorReceipt", prior.receiptId(), "successorReceipt", id));
        }
    }

    static PolicyModel.SourceAuthorization successor(PolicyModel.SourceAuthorization original, String id, String newAction) {
        return successor(original, id, newAction, ACTIONS);
    }

    private static PolicyModel.SourceAuthorization successor(PolicyModel.SourceAuthorization original, String id,
            String newAction, Map<String, String> actions) {
        require(newAction.equals(actions.get(original.action())), "Unreviewed action conversion");
        return new PolicyModel.SourceAuthorization(id, original.scope(), newAction, original.resourceType(),
            original.allowPolicies().stream().map(policy -> rename(policy, actions)).toList(), original.fieldRules());
    }

    private static PolicyModel.Policy rename(PolicyModel.Policy policy, Map<String, String> actions) {
        return new PolicyModel.Policy(policy.id(), policy.scope(), actions.getOrDefault(policy.action(), policy.action()),
            policy.resourceType(), policy.effect(), policy.condition(), policy.obligations());
    }

    private static String hash(byte[] document) {
        return JdbcOperationConfiguration.sha(new String(document, StandardCharsets.UTF_8));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    @Override public String getConfirmationMessage() { return "Three CRUD edit actions migrated with successor authorization receipts"; }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor accessor) {}
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
}
