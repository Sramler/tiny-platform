package com.tiny.platform.migration;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Structural guard; actual resource closure and UI evidence are separate acceptance gates. */
class WorkloadGovernanceContainerMigrationTest {
    private Path root(){var p=Path.of("").toAbsolutePath();while(p!=null&&!Files.exists(p.resolve("tiny-platform-boot")))p=p.getParent();return Objects.requireNonNull(p);}
    @Test void movesOnlyPolicyReadDependencyAndKeepsAuthorityIndependent()throws Exception{
        String code=Files.readString(root().resolve("tiny-platform-migration/src/main/java/com/tiny/platform/migration/WorkloadGovernanceContainerMigration.java"));
        assertTrue(code.contains("VALUES(NULL,4411,1,0,?,FALSE)"));
        assertTrue(code.contains("DELETE FROM menu_api_dependency WHERE menu_id=4411 AND api_endpoint_id=20706"));
        assertTrue(code.contains("VALUES(9428,20706,'REQUIRED','AUXILIARY_READ','CURRENT_ACTION','platform:policy:read','policy-release.read')"));
        for(String table:List.of("role_navigation_grant","role_permission","role_assignment","permission","api_endpoint","api_endpoint_permission_requirement","pbac_workload_source","user"))
            assertFalse(java.util.regex.Pattern.compile("(?i)(INSERT INTO|UPDATE|DELETE FROM)\\s+"+table+"(?:\\s|\\()").matcher(code).find(),table);
        assertTrue(code.contains("requirements_revision=requirements_revision+1"));
        assertTrue(code.contains("MENU_CONFIG"));assertTrue(code.contains("operation_configuration_migration_receipt"));
    }
    @Test void includesForwardOnlyTransactionalMigrationAfterCanonicalRepair()throws Exception{
        String yaml=Files.readString(root().resolve("tiny-platform-boot/src/main/resources/db/changelog/523-workload-governance-container.yaml"));
        assertTrue(yaml.contains("runInTransaction: true"));assertTrue(yaml.contains("WorkloadGovernanceContainerMigration"));
        String master=Files.readString(root().resolve("tiny-platform-boot/src/main/resources/db/changelog/db.changelog-master.yaml"));
        assertEquals(1,master.split("523-workload-governance-container.yaml",-1).length-1);assertTrue(master.indexOf("523-workload-governance-container.yaml")>master.indexOf("522-workload-governance-canonical-repair.yaml"));
    }
}
