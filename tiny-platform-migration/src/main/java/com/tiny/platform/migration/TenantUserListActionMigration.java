package com.tiny.platform.migration;

import java.util.Map;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;

/** Retires unused legacy catalog rows before renaming the live tenant user list action. */
public final class TenantUserListActionMigration implements CustomTaskChange {
    @Override public void execute(Database database) throws CustomChangeException {
        CrudEditActionMigration.executeRename(database, "594-tenant-user-list-identity", "crud-594",
            Map.of("access:user:list", "system:user:list"), TenantUserListActionMigration::retireLegacyDefinitions);
    }

    private static void retireLegacyDefinitions(JdbcTemplate jdbc) {
        var legacy = jdbc.queryForList("SELECT id,enabled FROM permission WHERE permission_code='system:user:list' FOR UPDATE");
        for (var row : legacy) {
            if (!Boolean.FALSE.equals(row.get("enabled"))) throw new IllegalStateException("Legacy tenant user list permission is enabled");
            long id = ((Number) row.get("id")).longValue();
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

    @Override public String getConfirmationMessage() { return "Tenant user list action and reviewed legacy references migrated"; }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor accessor) {}
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
}
