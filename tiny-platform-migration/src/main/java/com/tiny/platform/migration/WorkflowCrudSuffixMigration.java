package com.tiny.platform.migration;

import java.util.Map;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;

/** Renames verified one-to-one CRUD actions without changing execution points or grant scope. */
public final class WorkflowCrudSuffixMigration implements CustomTaskChange {
    private static final Map<String, String> ACTIONS = Map.of(
        "workflow:definition:read", "workflow:definition:list",
        "workflow:deployment:read", "workflow:deployment:list",
        "workflow:history-instance:read", "workflow:history-instance:list",
        "workflow:history-task:read", "workflow:history-task:list",
        "workflow:instance:read", "workflow:instance:list",
        "workflow:task:read", "workflow:task:list",
        "workflow:model:update", "workflow:model:edit");

    @Override public void execute(Database database) throws CustomChangeException {
        CrudEditActionMigration.executeRename(database, "600-workflow-crud-suffixes", "crud-600", ACTIONS, jdbc -> {
            ACTIONS.forEach((oldCode, newCode) -> {
                jdbc.update("UPDATE menu SET permission=? WHERE BINARY permission=BINARY ?", newCode, oldCode);
                jdbc.update("UPDATE ui_action SET permission=? WHERE BINARY permission=BINARY ?", newCode, oldCode);
            });
        });
    }

    @Override public String getConfirmationMessage() { return "CRUD subresource action identities migrated"; }
    @Override public void setUp() {}
    @Override public void setFileOpener(ResourceAccessor accessor) {}
    @Override public ValidationErrors validate(Database database) { return new ValidationErrors(); }
}
