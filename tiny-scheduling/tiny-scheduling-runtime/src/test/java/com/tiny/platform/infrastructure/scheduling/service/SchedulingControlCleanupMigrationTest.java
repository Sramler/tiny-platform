package com.tiny.platform.infrastructure.scheduling.service;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Schema contract only; startup and actual MySQL trigger behavior require separate verification. */
class SchedulingControlCleanupMigrationTest {
    @Test void cleanupGenerationUsesOnlyStatusTransitionsAndLeavesOptimisticLockingAndExistingDiagnosticsIntact()throws Exception{
        String ddl=ddl();
        assertTrue(ddl.contains("BEFORE UPDATE ON scheduling_chain_run"));
        assertTrue(ddl.contains("WHEN NOT (OLD.status <=> NEW.status) THEN OLD.control_state_revision + 1"));
        assertTrue(ddl.contains("ELSE OLD.control_state_revision"));
        assertFalse(ddl.contains("NEW.lock_version"));assertFalse(ddl.contains("UPDATE scheduling_task_instance"));
        assertFalse(ddl.contains("INSERT INTO"));assertFalse(ddl.contains("DELETE FROM"));
        assertTrue(ddl.contains("DEFAULT 0"));assertFalse(ddl.contains("DROP TABLE"));
    }
    @Test void cleanupHistoryIsIsolatedByInstanceAndStableParentStateGeneration()throws Exception{
        String ddl=ddl();assertTrue(ddl.contains("PRIMARY KEY(instance_id,parent_state_revision)"));
        assertTrue(ddl.contains("CHECK (state IN ('READY','RETRY','BLOCKED','DONE'))"));
        assertTrue(ddl.contains("parent_run_id BIGINT NOT NULL"));assertTrue(ddl.contains("child_run_id BIGINT NOT NULL"));
        assertTrue(ddl.contains("next_at DATETIME(6)"));assertFalse(ddl.contains("role_permission"));
    }
    private static String ddl()throws Exception{try(var input=SchedulingControlCleanupMigrationTest.class.getResourceAsStream("/db/changelog/518-scheduling-control-cleanup-diagnostics.yaml")){assertNotNull(input);return new String(input.readAllBytes(),StandardCharsets.UTF_8);}}
}
