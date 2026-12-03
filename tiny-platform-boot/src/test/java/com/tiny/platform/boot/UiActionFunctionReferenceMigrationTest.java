package com.tiny.platform.boot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UiActionFunctionReferenceMigrationTest {

    @Test
    void bothEndsReferenceAnExistingResourceInTheSameScope() throws IOException {
        String schema = changelog("609-ui-action-function-reference.yaml");
        assertTrue(changelog("db.changelog-master.yaml").contains("file: 609-ui-action-function-reference.yaml"));
        assertTrue(schema.contains("PRIMARY KEY (source_ui_action_id)"));
        assertTrue(schema.contains("CHECK (source_ui_action_id<>target_ui_action_id)"));
        for (String end : List.of("source", "target")) {
            assertTrue(Pattern.compile(
                "FOREIGN KEY \\(" + end + "_ui_action_id,owner_scope_id\\)\\s+REFERENCES ui_action \\(id,function_reference_scope_id\\)"
            ).matcher(schema).find());
        }
    }

    @Test
    void onlyTheRelationshipCanBeWrittenByTheSeed() throws IOException {
        String sql = changelog("sql/609-platform-user-role-application-reference.sql")
            .replaceAll("(?m)^--.*$", "").strip();
        assertEquals(1, sql.split(";").length);
        assertTrue(sql.startsWith("INSERT INTO ui_action_function_reference (source_ui_action_id,target_ui_action_id,owner_scope_id)"));
        assertFalse(Pattern.compile("\\b(UPDATE|DELETE|REPLACE|UPSERT|CALL)\\b", Pattern.CASE_INSENSITIVE).matcher(sql).find());
        assertTrue(sql.contains("HAVING SUM(is_source)>0"));
        assertTrue(sql.contains("SUM(is_source)=1"));
        assertTrue(sql.contains("SUM(NOT is_source)=1"));
        assertTrue(sql.contains("'platform-users-submit'"));
        assertTrue(sql.contains("'/platform/users/governance'"));
        assertTrue(sql.contains("'/platform/role-assignment-requests'"));
        assertTrue(sql.contains("'platform:role:approval:submit'"));
        assertTrue(sql.contains("'role-approval.submit'"));
    }

    private static String changelog(String name) throws IOException {
        try (var stream = UiActionFunctionReferenceMigrationTest.class.getResourceAsStream("/db/changelog/" + name)) {
            assertNotNull(stream, name);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
