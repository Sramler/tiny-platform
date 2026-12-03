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
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;

/** Splits existing read authority without deriving new authority from presentation metadata. */
public final class CrudReadActionMigration implements CustomTaskChange {
    private static final String ID = "591-crud-read-action-split";
    private static final PolicyReleaseCodec CODEC = new PolicyReleaseCodec();
    private static final Map<String, String> VIEW_POINTS = Map.of(
        "access:role:read", "role.detail",
        "access:menu:read", "menu.carrier.api-dependents",
        "platform:user:read", "platform-user.detail");

    private final String migrationId;
    private final String migrationNumber;
    private final Map<String, String> viewPoints;

    public CrudReadActionMigration() {
        this(ID, "591", VIEW_POINTS);
    }

    CrudReadActionMigration(String migrationId, String migrationNumber, Map<String, String> viewPoints) {
        this.migrationId = migrationId;
        this.migrationNumber = migrationNumber;
        this.viewPoints = Map.copyOf(viewPoints);
    }

    @Override
    public void execute(Database database) throws CustomChangeException {
        try {
            var connection = ((JdbcConnection) database.getConnection()).getUnderlyingConnection();
            require(!connection.getAutoCommit(), "Transactional migration required");
            var source = new SingleConnectionDataSource(connection, true);
            migrate(new JdbcTemplate(source), new JdbcOperationConfiguration(source));
        } catch (Exception failure) {
            throw new CustomChangeException("CRUD read split refused. The transaction must roll back.", failure);
        }
    }

    private void migrate(JdbcTemplate jdbc, JdbcOperationConfiguration configuration) {
        long epoch = jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE", Long.class);
        var head = jdbc.queryForMap("SELECT revision,digest FROM operation_configuration_head WHERE id=1 AND enabled=TRUE FOR UPDATE");
        long revision = ((Number) head.get("revision")).longValue();
        require(ConfiguredActionAuthorizationMigration.digest(jdbc, revision).equals(head.get("digest")), "Invalid prior operation digest");
        var receipts = new ArrayList<Map<String, Object>>();
        for (String old : viewPoints.keySet().stream().sorted().toList()) {
            rejectUnsupportedReferences(jdbc, old);
            String list = branch(old, "list"), view = branch(old, "view");
            String resource = jdbc.queryForObject("SELECT resource_type FROM operation_definition WHERE action=?", String.class, old);
            for (String action : List.of(list, view)) {
                require(jdbc.update("""
                    INSERT INTO operation_definition(action,resource_type,attribute_document,tenant_template_allowed,revision,field_capabilities_document)
                    SELECT ?,resource_type,attribute_document,tenant_template_allowed,revision,field_capabilities_document
                    FROM operation_definition WHERE action=?
                    """, action, old) == 1, "Operation definition missing: " + old);
            }
            String point = viewPoints.get(old);
            require(jdbc.update("UPDATE operation_execution_binding SET action=? WHERE action=? AND execution_point=?", view, old, point) == 1,
                "Object execution point missing: " + point);
            require(jdbc.update("UPDATE operation_execution_binding SET action=? WHERE action=?", list, old) > 0, "List execution points missing");
            jdbc.update("DELETE FROM operation_definition WHERE action=?", old);
            if (old.equals("access:menu:read")) {
                require(jdbc.update("""
                    UPDATE api_resource_binding SET tenant_execution_point=?,platform_execution_point=?
                    WHERE http_method='GET' AND route_template IN ('/sys/menus/{id}/api-dependencies','/sys/menus/{id}/usage-references')
                      AND tenant_execution_point='menu.carrier.list' AND platform_execution_point='menu.carrier.list'
                    """, point, point) == 2, "Menu object HTTP bindings drifted");
                require(jdbc.update("""
                    INSERT INTO api_resource_binding(id,binding_id,http_method,route_template,variable_types,
                        tenant_execution_point,platform_execution_point,resource_expression,scope,credential_admission)
                    SELECT (SELECT MAX(id)+1 FROM api_resource_binding),'MenuDetail','GET','/sys/menus/{id}',variable_types,
                        ?,?,resource_expression,scope,credential_admission
                    FROM api_resource_binding WHERE http_method='GET' AND route_template='/sys/menus/{id}/edit'
                    """, point, point) == 1, "Menu detail HTTP binding could not be registered");
                jdbc.update("""
                    INSERT INTO api_endpoint(tenant_id,resource_level,name,title,uri,method,permission,required_permission_id,enabled)
                    SELECT tenant_id,IF(tenant_id IS NULL,'PLATFORM','TENANT'),'menu-carrier-detail','查看目录与页面','/sys/menus/{id}','GET',?,id,enabled
                    FROM permission WHERE permission_code=?
                    """, old, old);
            }
            for (var permission : jdbc.queryForList("SELECT id,tenant_id FROM permission WHERE permission_code=? ORDER BY id FOR UPDATE", old)) {
                long oldId = ((Number) permission.get("id")).longValue();
                long viewId = permission(jdbc, oldId, permission.get("tenant_id"), view, "view");
                long listId = permission(jdbc, oldId, permission.get("tenant_id"), list, "list");
                migrateBindings(jdbc, oldId, listId, viewId, old, resource, receipts);
                migratePresentation(jdbc, oldId, listId, viewId);
                jdbc.update("UPDATE permission SET enabled=FALSE,updated_at=NOW() WHERE id=?", oldId);
            }
            migrateEndpoints(jdbc, old);
            jdbc.update("""
                INSERT INTO operation_verification_policy(action,scope_owner_id,verification_required,accepted_methods,max_age_seconds,revision,updated_by,updated_at)
                SELECT ?,scope_owner_id,verification_required,accepted_methods,max_age_seconds,revision,updated_by,updated_at+1
                FROM operation_verification_policy WHERE action=?
                """, view, old);
            jdbc.update("UPDATE operation_verification_policy SET action=?,revision=revision+1 WHERE action=?", list, old);
        }
        long next = Math.addExact(revision, 1);
        jdbc.update("UPDATE operation_definition SET revision=?", next);
        jdbc.update("UPDATE operation_execution_binding SET revision=?", next);
        String digest = ConfiguredActionAuthorizationMigration.digest(jdbc, next);
        require(jdbc.update("UPDATE operation_configuration_head SET revision=?,digest=? WHERE id=1 AND revision=? AND digest=?",
            next, digest, revision, head.get("digest")) == 1, "Operation head changed");
        var registry = configuration.readInExistingJdbcTransaction();
        long successorEpoch = epoch;
        if (epoch != 0) {
            var row = jdbc.queryForMap("SELECT document,digest FROM pbac_policy_release WHERE epoch=? FOR SHARE", epoch);
            byte[] original = (byte[]) row.get("document");
            require(hash(original).equals(row.get("digest")), "Invalid prior policy digest");
            var release = CODEC.decode(original);
            require(release.epoch() == epoch, "Policy epoch mismatch");
            successorEpoch = Math.addExact(epoch, 1);
            var successor = new PolicyRelease(successorEpoch,
                release.policies().stream().flatMap(policy -> branches(policy.action()).stream().map(a -> policy(policy, a))).toList(),
                release.platformConstraints().stream().flatMap(c -> branches(c.action()).stream().map(a ->
                    new PolicyModel.PlatformConstraint(policyId(c.id(), c.action(), a), a, c.resourceType(), c.condition()))).toList());
            successor.compile(registry, Set.of());
            byte[] bytes = CODEC.encode(successor);
            jdbc.update("INSERT INTO pbac_policy_release(epoch,document,digest,actor_id) VALUES(?,?,?,?)",
                successorEpoch, bytes, hash(bytes), "migration:" + migrationId);
            require(jdbc.update("UPDATE pbac_policy_head SET epoch=? WHERE id=1 AND epoch=?", successorEpoch, epoch) == 1, "Policy head changed");
        }
        jdbc.update("""
            UPDATE runtime_version_signal SET version_seq=version_seq+1,version_value=UUID(),reason=?,updated_at=NOW()
            WHERE version_domain IN ('MENU_CONFIG','AUTHORIZATION')
            """, migrationId);
        String document = JsonMapper.builder().build().writeValueAsString(Map.of(
            "viewPoints", viewPoints, "beforeRevision", revision, "afterRevision", next,
            "beforeEpoch", epoch, "afterEpoch", successorEpoch, "sources", receipts));
        jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)",
            migrationId, document, JdbcOperationConfiguration.sha(document));
    }

    private static long permission(JdbcTemplate jdbc, long oldId, Object tenant, String action, String verb) {
        var existing = jdbc.queryForList("SELECT id,enabled FROM permission WHERE permission_code=? AND tenant_id <=> ? FOR UPDATE", action, tenant);
        if (!existing.isEmpty()) {
            require(existing.size() == 1 && !Boolean.TRUE.equals(existing.getFirst().get("enabled")), "Active target permission exists: " + action);
            long id = ((Number) existing.getFirst().get("id")).longValue();
            require(jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM role_permission WHERE permission_id=?)
                     + (SELECT COUNT(*) FROM menu_permission_requirement WHERE permission_id=?)
                     + (SELECT COUNT(*) FROM ui_action_permission_requirement WHERE permission_id=?)
                     + (SELECT COUNT(*) FROM api_endpoint_permission_requirement WHERE permission_id=?)
                     + (SELECT COUNT(*) FROM api_endpoint WHERE required_permission_id=?)
                """, Long.class, id, id, id, id, id) == 0, "Dormant target has existing references: " + action);
            // Keep the retired single-ID navigation reference closed when reusing a dormant code.
            jdbc.update("UPDATE menu SET required_permission_id=? WHERE required_permission_id=?", oldId, id);
            jdbc.update("UPDATE permission p JOIN permission old ON old.id=? SET p.enabled=old.enabled,p.updated_at=NOW() WHERE p.id=?", oldId, id);
            return id;
        }
        jdbc.update("""
            INSERT INTO permission(permission_code,permission_name,module_code,action_code,permission_type,description,enabled,
                built_in_flag,tenant_id,created_by,updated_by)
            SELECT ?,CONCAT(CASE module_code WHEN 'role' THEN '角色' ELSE
                CASE WHEN permission_code='access:role:read' THEN '角色' WHEN permission_code='access:menu:read' THEN '目录与页面'
                     WHEN permission_code='access:permission:read' THEN '权限主数据' ELSE '平台用户' END END,?),
                module_code,?,permission_type,description,enabled,built_in_flag,tenant_id,created_by,updated_by
            FROM permission WHERE id=?
            """, action, verb.equals("list") ? "列表" : "详情", verb, oldId);
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private void migrateBindings(JdbcTemplate jdbc, long permission, long list, long view, String old, String resource,
            List<Map<String, Object>> receipts) {
        for (var row : jdbc.queryForList("""
            SELECT rp.id,a.receipt_id,a.scope_kind,a.scope_id FROM role_permission rp
            LEFT JOIN pbac_source_authorization a ON a.role_permission_id=rp.id WHERE rp.permission_id=? ORDER BY rp.id FOR UPDATE
            """, permission)) {
            long binding = ((Number) row.get("id")).longValue();
            var scope = row.get("receipt_id") == null ? null :
                new PolicyModel.Scope(PolicyModel.ScopeKind.valueOf((String) row.get("scope_kind")), (String) row.get("scope_id"));
            var prior = scope == null ? null : JdbcSourceAuthorizationStore.current(jdbc, binding, scope, old, resource);
            for (long successorPermission : new long[] {list, view}) {
                jdbc.update("""
                    INSERT INTO role_permission(role_id,permission_id,tenant_id,created_by,created_at)
                    SELECT role_id,?,tenant_id,created_by,created_at FROM role_permission WHERE id=?
                    """, successorPermission, binding);
                long successorBinding = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
                jdbc.update("""
                    INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision)
                    SELECT ?,condition_document,revision FROM pbac_grant_condition WHERE role_permission_id=?
                    """, successorBinding, binding);
                if (prior == null) continue;
                String action = branch(old, successorPermission == list ? "list" : "view");
                String id = "crud-read-" + migrationNumber + ":" + successorBinding;
                var original = prior.authorization();
                var successor = new PolicyModel.SourceAuthorization(id, scope, action, resource,
                    original.allowPolicies().stream().map(p -> policy(p, action)).toList(), original.fieldRules());
                byte[] bytes = CODEC.encodeSourceAuthorization(successor);
                jdbc.update("""
                    INSERT INTO pbac_source_authorization_receipt(receipt_id,role_permission_id,binding_generation,condition_generation,
                        condition_revision,condition_sha256,scope_kind,scope_id,action,resource_type,authorization_document,
                        authorization_sha256,activated_epoch,provenance_kind,provenance_id,created_at)
                    SELECT ?,?,b.generation,g.generation,a.condition_revision,a.condition_sha256,a.scope_kind,a.scope_id,?,
                        a.resource_type,?,?,a.activated_epoch,a.provenance_kind,a.provenance_id,NOW(6)
                    FROM pbac_source_authorization a
                    JOIN pbac_authorization_source_revision b ON b.source_kind='ROLE_PERMISSION' AND b.source_id=?
                    JOIN pbac_authorization_source_revision g ON g.source_kind='CONDITION' AND g.source_id=?
                    WHERE a.role_permission_id=?
                    """, id, successorBinding, action, new String(bytes, StandardCharsets.UTF_8), hash(bytes),
                    successorBinding, successorBinding, binding);
                jdbc.update("""
                    INSERT INTO pbac_source_authorization(role_permission_id,receipt_id,binding_generation,condition_generation,
                        condition_revision,condition_sha256,scope_kind,scope_id,action,resource_type,authorization_document,
                        authorization_sha256,activated_epoch,provenance_kind,provenance_id,created_at)
                    SELECT role_permission_id,receipt_id,binding_generation,condition_generation,condition_revision,condition_sha256,
                        scope_kind,scope_id,action,resource_type,authorization_document,authorization_sha256,activated_epoch,
                        provenance_kind,provenance_id,created_at FROM pbac_source_authorization_receipt WHERE receipt_id=?
                    """, id);
                JdbcSourceAuthorizationStore.current(jdbc, successorBinding, scope, action, resource);
                receipts.add(Map.of("oldBinding", binding, "newBinding", successorBinding, "action", action,
                    "priorReceipt", prior.receiptId(), "successorReceipt", id));
            }
            jdbc.update("DELETE FROM pbac_source_authorization WHERE role_permission_id=?", binding);
            jdbc.update("DELETE FROM role_permission WHERE id=?", binding);
        }
    }

    private static void migratePresentation(JdbcTemplate jdbc, long old, long list, long view) {
        jdbc.update("UPDATE menu_permission_requirement SET permission_id=? WHERE permission_id=?", list, old);
        jdbc.update("""
            UPDATE ui_action_permission_requirement r JOIN ui_action u ON u.id=r.ui_action_id
            SET r.permission_id=CASE WHEN u.action_key IN ('platform-users-view','menu-api-dependencies-read','menu-api-dependencies-change')
                OR u.name IN ('platform-users-view','explicit-role-edit') THEN ? ELSE ? END
            WHERE r.permission_id=?
            """, view, list, old);
    }

    private void migrateEndpoints(JdbcTemplate jdbc, String old) {
        for (var endpoint : jdbc.queryForList("""
            SELECT a.id, e.action AS target_action FROM api_endpoint a
            JOIN api_resource_binding b ON BINARY b.http_method=BINARY a.method
                AND BINARY REGEXP_REPLACE(b.route_template,'[{][^}]+[}]','{}')=BINARY a.uri_shape
                AND b.scope IN(a.resource_level,'PLATFORM_OR_TENANT')
            JOIN operation_execution_binding e
                ON e.execution_point=CASE WHEN a.resource_level='PLATFORM' THEN b.platform_execution_point ELSE b.tenant_execution_point END
            WHERE a.permission=?
            """, old)) {
            long endpointId = ((Number) endpoint.get("id")).longValue();
            String target = (String) endpoint.get("target_action");
            require(branches(old).contains(target), "Unexpected endpoint action for " + endpointId);
            jdbc.update("""
                UPDATE api_endpoint a LEFT JOIN permission old ON old.id=a.required_permission_id AND old.permission_code=?
                LEFT JOIN permission p ON p.tenant_id <=> old.tenant_id AND p.permission_code=?
                SET a.permission=?,a.required_permission_id=IF(old.id IS NULL,a.required_permission_id,p.id),a.updated_at=NOW()
                WHERE a.id=?
                """, old, target, target, endpointId);
            jdbc.update("""
                UPDATE api_endpoint_permission_requirement r JOIN permission old ON old.id=r.permission_id AND old.permission_code=?
                JOIN permission p ON p.tenant_id <=> old.tenant_id AND p.permission_code=?
                SET r.permission_id=p.id WHERE r.api_endpoint_id=?
                """, old, target, endpointId);
            jdbc.update("""
                UPDATE ui_action_api_dependency d JOIN ui_action u ON u.id=d.ui_action_id
                SET d.business_action=?,u.dependency_revision=u.dependency_revision+1
                WHERE d.api_endpoint_id=? AND d.business_action=?
                """, target, endpointId, old);
            jdbc.update("""
                UPDATE menu_api_dependency d JOIN menu m ON m.id=d.menu_id
                SET d.business_action=?,m.dependency_revision=m.dependency_revision+1
                WHERE d.api_endpoint_id=? AND d.business_action=?
                """, target, endpointId, old);
        }
        require(jdbc.queryForObject("""
            SELECT (SELECT COUNT(*) FROM api_endpoint WHERE permission=?)
                 + (SELECT COUNT(*) FROM ui_action_api_dependency WHERE business_action=?)
                 + (SELECT COUNT(*) FROM menu_api_dependency WHERE business_action=?)
            """, Long.class, old, old, old) == 0, "Unclassified route or dependency: " + old);
    }

    private static void rejectUnsupportedReferences(JdbcTemplate jdbc, String action) {
        require(jdbc.queryForObject("""
            SELECT (SELECT COUNT(*) FROM account_baseline_rule WHERE action=?)
                 + (SELECT COUNT(*) FROM pbac_workload_source_grant WHERE action=?)
                 + (SELECT COUNT(*) FROM pbac_workload_grant g JOIN pbac_workload_principal p ON p.principal_id=g.principal_id
                     WHERE g.action=? AND p.enabled AND p.expires_at>CURRENT_TIMESTAMP AND g.ends_at>CURRENT_TIMESTAMP)
                 + (SELECT COUNT(*) FROM pbac_grant_limit_receipt l JOIN pbac_source_authorization a ON a.receipt_id=l.receipt_id
                     WHERE LOCATE(?,CONVERT(l.document USING utf8mb4))>0)
            """, Long.class, action, action, action, "\"" + action + "\"") == 0, "Unreviewed authority reference: " + action);
    }

    private List<String> branches(String action) {
        return viewPoints.containsKey(action) ? List.of(branch(action, "list"), branch(action, "view")) : List.of(action);
    }

    private static String branch(String action, String verb) {
        return action.substring(0, action.lastIndexOf(':') + 1) + verb;
    }

    private String policyId(String id, String old, String action) {
        return !old.equals(action) && action.endsWith(":view") ? id + "-view-" + migrationNumber : id;
    }

    private PolicyModel.Policy policy(PolicyModel.Policy source, String action) {
        return new PolicyModel.Policy(policyId(source.id(), source.action(), action), source.scope(), action,
            source.resourceType(), source.effect(), source.condition(), source.obligations());
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static String hash(byte[] document) {
        return JdbcOperationConfiguration.sha(new String(document, StandardCharsets.UTF_8));
    }

    @Override public String getConfirmationMessage() { return "CRUD list and view actions migrated with successor receipts"; }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor accessor) {}
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
}
