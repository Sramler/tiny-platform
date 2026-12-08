package com.tiny.platform.migration;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExportTaskOwnerAttributeMigrationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void appendsTrustedOwnerToEachFrozenExportTaskQueryWithoutReplacingOtherFacts() {
        var previous = FrozenOperationConfiguration.registry();
        for (String point : ExportTaskOwnerAttributeMigration.POINTS) {
            var operation = previous.requireExecutionPoint(point);
            var before = JSON.readTree(FrozenOperationConfiguration.attributes(operation));
            var after = JSON.readTree(ExportTaskOwnerAttributeMigration.appendOwnerAttribute(before.toString()));
            assertEquals("export-task", operation.resourceType());
            assertEquals(before.size() + 1, after.size());
            for (int i = 0; i < before.size(); i++) assertEquals(before.get(i), after.get(i));
            assertEquals(JSON.readTree("""
                {"namespace":"RESOURCE","name":"ownerId","type":"TEXT"}
                """), after.get(before.size()));
        }
    }

    @Test
    void rejectsExistingOwnerAndNonCanonicalDefinitions() {
        for (String document : List.of("{}", "[{}]", """
            [{"namespace":"RESOURCE","name":"ownerId","type":"INTEGER"}]
            """, """
            [{"namespace":"RESOURCE","name":"status","type":"TEXT"},
             {"namespace":"RESOURCE","name":"status","type":"TEXT"}]
            """)) {
            assertThrows(IllegalStateException.class, () -> ExportTaskOwnerAttributeMigration.appendOwnerAttribute(document));
        }
    }
}
