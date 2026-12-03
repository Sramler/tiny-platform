package com.tiny.platform.migration;

import java.util.Map;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;

/** Reconciles historical catalog seeds before renaming the live tenant user list action. */
public final class TenantUserListActionMigration implements CustomTaskChange {
    @Override public void execute(Database database) throws CustomChangeException {
        CrudEditActionMigration.executeRename(database, "594-tenant-user-list-identity", "crud-594",
            Map.of("access:user:list", "system:user:list"), TenantUserListActionMigration::retireLegacyDefinitions);
    }

    private static void retireLegacyDefinitions(JdbcTemplate jdbc) {
        var legacy = jdbc.queryForList("SELECT id,tenant_id,enabled FROM permission WHERE permission_code='system:user:list' FOR UPDATE");
        for (var row : legacy) {
            long id = ((Number) row.get("id")).longValue();
            if (Boolean.TRUE.equals(row.get("enabled"))) {
                if (jdbc.queryForObject("""
                    SELECT COUNT(*) FROM permission WHERE id=? AND module_code='system' AND action_code='list'
                      AND NOT built_in_flag AND created_by IS NULL
                    """, Integer.class, id) != 1) {
                    throw new IllegalStateException("Unrecognized active legacy tenant user list permission: " + id);
                }
                prepareHistoricalSeed(jdbc, id, row.get("tenant_id"));
            }
            long references = jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM menu WHERE required_permission_id=?)
                  + (SELECT COUNT(*) FROM menu_permission_requirement WHERE permission_id=?)
                  + (SELECT COUNT(*) FROM api_endpoint WHERE required_permission_id=?)
                  + (SELECT COUNT(*) FROM api_endpoint_permission_requirement WHERE permission_id=?)
                  + (SELECT COUNT(*) FROM ui_action WHERE required_permission_id=?)
                  + (SELECT COUNT(*) FROM ui_action_permission_requirement WHERE permission_id=?)
                  + (SELECT COUNT(*) FROM role_permission WHERE permission_id=?)
                  + (SELECT COUNT(*) FROM standalone_role_action WHERE permission_id=?)
                """, Long.class, id, id, id, id, id, id, id, id);
            if (references != 0) throw new IllegalStateException("Legacy tenant user list permission is still referenced: " + id);
        }

        // The formal FK requirements already carry the intended list and detail actions.
        jdbc.update("""
            UPDATE menu m SET m.permission=NULL
            WHERE m.path='/system/user' AND m.permission='system:user:list'
              AND EXISTS (SELECT 1 FROM menu_permission_requirement r JOIN permission p ON p.id=r.permission_id
                          WHERE r.menu_id=m.id AND NOT r.negated AND p.permission_code='access:user:list')
            """);
        jdbc.update("""
            UPDATE api_endpoint e SET e.permission='system:user:view'
            WHERE e.method='GET' AND e.uri_shape='/sys/users/{}' AND e.permission='system:user:list'
              AND EXISTS (SELECT 1 FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id
                          WHERE r.api_endpoint_id=e.id AND NOT r.negated AND p.permission_code='system:user:view')
            """);
        long remaining = jdbc.queryForObject("""
            SELECT (SELECT COUNT(*) FROM menu WHERE permission='system:user:list')
              + (SELECT COUNT(*) FROM api_endpoint WHERE permission='system:user:list')
              + (SELECT COUNT(*) FROM ui_action WHERE permission='system:user:list')
              + (SELECT COUNT(*) FROM menu_api_dependency WHERE business_action='system:user:list')
              + (SELECT COUNT(*) FROM ui_action_api_dependency WHERE business_action='system:user:list')
              + (SELECT COUNT(*) FROM account_baseline_rule WHERE action='system:user:list')
              + (SELECT COUNT(*) FROM operation_verification_policy WHERE action='system:user:list')
              + (SELECT COUNT(*) FROM pbac_workload_source_grant WHERE action='system:user:list')
            """, Long.class);
        if (remaining != 0) throw new IllegalStateException("Unreviewed tenant user list action references remain");

        int removed = jdbc.update("DELETE FROM permission WHERE permission_code='system:user:list' AND enabled=FALSE");
        if (removed != legacy.size()) throw new IllegalStateException("Legacy tenant user list permission changed");
    }

    private static void prepareHistoricalSeed(JdbcTemplate jdbc, long id, Object tenant) {
        // A live authorization source may not inherit the replacement action through its reused code.
        int blockers = jdbc.queryForObject("""
            SELECT (SELECT COUNT(*) FROM operation_definition WHERE action='system:user:list')
                 + (SELECT COUNT(*) FROM pbac_policy_head h JOIN pbac_policy_release r ON r.epoch=h.epoch
                    WHERE h.id=1 AND LOCATE('system:user:list',r.document)>0)
                 + (SELECT COUNT(*) FROM pbac_source_authorization WHERE action='system:user:list')
                 + (SELECT COUNT(*) FROM role_permission rp JOIN role r ON r.id=rp.role_id
                    WHERE rp.permission_id=? AND (? IS NOT NULL OR rp.tenant_id IS NOT NULL
                      OR rp.created_by IS NOT NULL OR r.tenant_id IS NOT NULL OR r.code<>'ROLE_PLATFORM_ADMIN'
                      OR EXISTS (SELECT 1 FROM pbac_grant_condition c WHERE c.role_permission_id=rp.id)
                      OR EXISTS (SELECT 1 FROM pbac_source_authorization a WHERE a.role_permission_id=rp.id)))
                 + (SELECT COUNT(*) FROM standalone_role_action WHERE permission_id=?)
            """, Integer.class, id, tenant, id);
        if (blockers != 0) {
            throw new IllegalStateException("Legacy tenant user list permission has authorization sources: " + id);
        }

        // A null tenant on a TENANT carrier is its tenant template. Keep both sides in that
        // scope, and preserve the original group, position, and polarity of the requirement.
        jdbc.update("""
            UPDATE menu_permission_requirement q JOIN menu m ON m.id=q.menu_id
            JOIN permission p ON p.tenant_id <=> m.tenant_id AND p.permission_code='access:user:list' AND p.enabled
            SET q.permission_id=p.id,
                m.required_permission_id=IF(m.required_permission_id=?,p.id,m.required_permission_id),
                m.requirements_revision=m.requirements_revision+1
            WHERE q.permission_id=? AND q.tenant_id <=> m.tenant_id AND m.tenant_id <=> ?
              AND m.resource_level='TENANT' AND m.path='/system/user' AND m.name='user' AND m.type=1
              AND NOT q.negated AND (m.required_permission_id IS NULL OR m.required_permission_id=?)
              AND EXISTS (SELECT 1 FROM menu_api_dependency d JOIN api_endpoint e ON e.id=d.api_endpoint_id
                  WHERE d.menu_id=m.id AND e.resource_level='TENANT' AND e.tenant_id <=> m.tenant_id
                    AND e.method='GET' AND e.uri_shape='/sys/users' AND e.enabled AND d.business_action='access:user:list')
            """, id, id, tenant, id);

        jdbc.update("""
            UPDATE api_endpoint_permission_requirement q JOIN api_endpoint e ON e.id=q.api_endpoint_id
            JOIN permission p ON p.tenant_id <=> e.tenant_id AND p.permission_code='system:user:view' AND p.enabled
            JOIN api_resource_binding b ON b.http_method=e.method AND b.scope='TENANT'
              AND BINARY REGEXP_REPLACE(b.route_template,'[{][^}]+[}]','{}')=BINARY e.uri_shape
            JOIN operation_execution_binding x ON x.execution_point=b.tenant_execution_point
              AND x.execution_point='tenant-user.detail' AND x.action='system:user:view'
            JOIN operation_configuration_head h ON h.id=1 AND h.enabled AND h.revision=x.revision
            SET q.permission_id=p.id,e.required_permission_id=p.id,e.permission=p.permission_code
            WHERE q.permission_id=? AND q.tenant_id <=> e.tenant_id AND e.tenant_id <=> ?
              AND e.resource_level='TENANT' AND e.method='GET' AND e.uri_shape='/sys/users/{}'
              AND e.permission='system:user:list' AND e.required_permission_id=? AND NOT q.negated
            """, id, tenant, id);

        retireObsoleteButtons(jdbc, id, tenant);
        jdbc.update("""
            DELETE rp FROM role_permission rp JOIN role r ON r.id=rp.role_id
            WHERE rp.permission_id=? AND ? IS NULL AND rp.tenant_id IS NULL AND rp.created_by IS NULL
              AND r.tenant_id IS NULL AND r.code='ROLE_PLATFORM_ADMIN'
              AND NOT EXISTS (SELECT 1 FROM pbac_grant_condition c WHERE c.role_permission_id=rp.id)
              AND NOT EXISTS (SELECT 1 FROM pbac_source_authorization a WHERE a.role_permission_id=rp.id)
            """, id, tenant);
        jdbc.update("UPDATE permission SET enabled=FALSE WHERE id=? AND enabled", id);
    }

    private static void retireObsoleteButtons(JdbcTemplate jdbc, long permission, Object tenant) {
        var buttons = jdbc.queryForList("""
            SELECT u.id FROM ui_action u JOIN menu m ON m.id=u.parent_menu_id
            WHERE u.required_permission_id=? AND u.tenant_id <=> ? AND u.tenant_id IS NOT NULL
              AND u.resource_level='TENANT' AND m.resource_level='TENANT' AND m.tenant_id=u.tenant_id
              AND u.permission='system:user:list' AND u.page_path=m.path AND u.name=u.action_key
              AND ((u.page_path='/system/user' AND u.action_key='user-view-authority')
                OR (u.page_path='/system' AND u.action_key='system-user-list-authority'))
              AND NOT EXISTS (SELECT 1 FROM role_navigation_grant g WHERE g.carrier_type='UI_ACTION' AND g.carrier_id=u.id)
              AND NOT EXISTS (SELECT 1 FROM ui_action_api_dependency d WHERE d.ui_action_id=u.id)
              AND NOT EXISTS (SELECT 1 FROM ui_action c WHERE c.parent_ui_action_id=u.id)
              AND NOT EXISTS (SELECT 1 FROM ui_action_permission_requirement q WHERE q.ui_action_id=u.id
                  AND (q.permission_id<>? OR q.negated OR NOT (q.tenant_id <=> u.tenant_id)))
            FOR UPDATE
            """, Long.class, permission, tenant, permission);
        for (long button : buttons) {
            jdbc.update("""
                INSERT INTO resource_lineage_repair_receipt(carrier_type,carrier_id,tenant_id,resource_level,
                    original_document,reason,created_at)
                SELECT 'UI_ACTION',u.id,u.tenant_id,u.resource_level,
                    JSON_OBJECT('enabled',u.enabled,'permission',u.permission,'requiredPermissionId',u.required_permission_id,
                        'requirements',COALESCE((SELECT JSON_ARRAYAGG(JSON_OBJECT('group',q.requirement_group,
                            'sort',q.sort_order,'permissionId',q.permission_id,'negated',q.negated))
                            FROM ui_action_permission_requirement q WHERE q.ui_action_id=u.id),JSON_ARRAY())),
                    'retired-legacy-tenant-user-read-authority-594',NOW(6)
                FROM ui_action u WHERE u.id=?
                """, button);
            jdbc.update("DELETE FROM ui_action_permission_requirement WHERE ui_action_id=? AND permission_id=?",
                button, permission);
            jdbc.update("""
                UPDATE ui_action SET enabled=FALSE,permission=NULL,required_permission_id=NULL,
                    requirements_revision=requirements_revision+1 WHERE id=?
                """, button);
        }
    }

    @Override public String getConfirmationMessage() { return "Tenant user list action and reviewed legacy references migrated"; }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor accessor) {}
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
}
