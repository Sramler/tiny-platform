package com.tiny.platform.migration;

import java.util.Map;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;

/** Renames verified one-to-one CRUD actions without changing execution points or grant scope. */
public final class ConfigurationEditSuffixMigration implements CustomTaskChange {
    private static final Map<String, String> ACTIONS = Map.of(
        "workforce:organization:update", "workforce:organization:edit",
        "platform:idempotent:rule:update", "platform:idempotent:rule:edit",
        "numbering:rule:update", "numbering:rule:edit");

    @Override public void execute(Database database) throws CustomChangeException {
        CrudEditActionMigration.executeRename(database, "604-configuration-edit-suffixes", "crud-604", ACTIONS, jdbc -> {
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
