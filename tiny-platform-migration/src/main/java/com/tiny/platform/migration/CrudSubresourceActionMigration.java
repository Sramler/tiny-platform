package com.tiny.platform.migration;

import java.util.Map;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;

/** Renames verified one-to-one CRUD actions without changing execution points or grant scope. */
public final class CrudSubresourceActionMigration implements CustomTaskChange {
    private static final Map<String, String> ACTIONS = Map.of(
        "access:menu:requirements:read", "access:menu:requirements:view",
        "access:role:permissions:read", "access:role:permissions:list",
        "access:role:members:read", "access:role:members:list",
        "access:grant-condition:read", "access:grant-condition:view",
        "platform:identity:read", "platform:identity:view",
        "platform:user:roles:read", "platform:user:roles:list",
        "system:user:read", "system:user:view",
        "system:user:profile:read", "system:user:profile:view",
        "system:user:profile:update", "system:user:profile:edit");

    @Override public void execute(Database database) throws CustomChangeException {
        CrudEditActionMigration.executeRename(database, "593-crud-subresource-action-identities", "crud-593", ACTIONS);
    }

    @Override public String getConfirmationMessage() { return "CRUD subresource action identities migrated"; }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor accessor) {}
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
}
