package com.tiny.platform.migration;

import java.util.Map;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;

/** Retains the permission catalog's execution points while standardizing its CRUD action suffixes. */
public final class PermissionCatalogCrudMigration implements CustomTaskChange {
    private static final String ID = "598-permission-catalog-crud";

    @Override
    public void execute(Database database) throws CustomChangeException {
        new CrudReadActionMigration(ID, "598", Map.of("access:permission:read", "permission.detail")).execute(database);
        CrudEditActionMigration.executeRename(database, ID + "-renames", "crud-598", Map.of(
            "access:permission:roles:read", "access:permission:roles:list",
            "access:permission:update", "access:permission:edit"));
    }

    @Override public String getConfirmationMessage() { return "Permission catalog CRUD actions migrated"; }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor accessor) {}
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
}
