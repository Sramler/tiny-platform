package com.tiny.platform.migration;

import java.util.Map;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;

/** Renames verified one-to-one CRUD actions without changing execution points or grant scope. */
public final class SchedulingEditSuffixMigration implements CustomTaskChange {
    private static final Map<String, String> ACTIONS = Map.ofEntries(
        Map.entry("scheduling:task:update", "scheduling:task:edit"),
        Map.entry("scheduling:task-type:update", "scheduling:task-type:edit"),
        Map.entry("scheduling:chain:update", "scheduling:chain:edit"),
        Map.entry("scheduling:chain-version:update", "scheduling:chain-version:edit"),
        Map.entry("scheduling:chain-node:update", "scheduling:chain-node:edit"),
        Map.entry("scheduling:chain-edge:update", "scheduling:chain-edge:edit"),
        Map.entry("scheduling:chain-viewport:update", "scheduling:chain-viewport:edit"),
        Map.entry("platform:scheduling:task:update", "platform:scheduling:task:edit"),
        Map.entry("platform:scheduling:task-type:update", "platform:scheduling:task-type:edit"),
        Map.entry("platform:scheduling:chain:update", "platform:scheduling:chain:edit"),
        Map.entry("platform:scheduling:chain-version:update", "platform:scheduling:chain-version:edit"),
        Map.entry("platform:scheduling:chain-node:update", "platform:scheduling:chain-node:edit"),
        Map.entry("platform:scheduling:chain-edge:update", "platform:scheduling:chain-edge:edit"),
        Map.entry("platform:scheduling:chain-viewport:update", "platform:scheduling:chain-viewport:edit"));

    @Override public void execute(Database database) throws CustomChangeException {
        CrudEditActionMigration.executeRename(database, "603-scheduling-edit-suffixes", "crud-603", ACTIONS, jdbc -> {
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
