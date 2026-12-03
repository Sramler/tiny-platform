package com.tiny.platform.migration;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Structure guard only. Actual 515 DDL still requires the normal SpringLiquibase startup. */
class PlatformRoleAssignmentExactRevocationMigrationTest {
    @Test void newIntentIsPairedRevokeOnlyImmutableAndDoesNotRewriteExistingAuthority() throws Exception {
        Path root=Path.of("").toAbsolutePath();
        while(root!=null && !Files.isRegularFile(root.resolve("AGENTS.md")))root=root.getParent();
        assertNotNull(root);
        String migration=Files.readString(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/515-platform-role-assignment-exact-revocation.yaml"));
        assertTrue(migration.contains("target_assignment_id IS NULL AND target_assignment_revision IS NULL"));
        assertTrue(migration.contains("target_assignment_id IS NOT NULL AND target_assignment_revision IS NOT NULL"));
        assertTrue(migration.contains("action_type = 'REVOKE' AND requested_end_time IS NULL"));
        for(String field:java.util.List.of("target_assignment_id","target_assignment_revision"))
            assertTrue(migration.contains("NOT (NEW."+field+" <=> OLD."+field+")"));
        assertTrue(migration.contains("SIGNAL SQLSTATE '45000'"));
        for(String write:java.util.List.of("INSERT INTO","UPDATE role_assignment","DELETE FROM","ALTER TABLE role_assignment ","role_permission","pbac_source_authorization"))
            assertFalse(migration.contains(write),write);
    }
}
