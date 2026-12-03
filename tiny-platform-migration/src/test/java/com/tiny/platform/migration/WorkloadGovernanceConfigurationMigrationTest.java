package com.tiny.platform.migration;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorkloadGovernanceConfigurationMigrationTest {
    private Path root(){var p=Path.of("").toAbsolutePath();while(p!=null&&!Files.exists(p.resolve("tiny-platform-boot")))p=p.getParent();return Objects.requireNonNull(p);}
    @Test void everyHttpRouteHasOneOfTheFourIndependentGovernanceOperations(){
        assertEquals(Set.of("read","propose","approve","revoke"),Set.copyOf(WorkloadGovernanceConfigurationMigration.OPERATIONS));
        var routes=new HashSet<String>();
        for(var api:WorkloadGovernanceConfigurationMigration.APIS){
            assertTrue(routes.add(api.method()+api.suffix()));
            assertTrue(WorkloadGovernanceConfigurationMigration.OPERATIONS.contains(api.operation()));
            assertEquals(api.operation().equals("read")?"GET":"POST",api.method());
        }
        assertEquals(6,routes.size());assertTrue(routes.contains("GET/workloads"));
        assertTrue(routes.contains("POST/proposals/{id}/approve"));
    }
    @Test void registrationCannotGrantRolesOrReviveWorkloadSources()throws Exception{
        String code=Files.readString(root().resolve("tiny-platform-migration/src/main/java/com/tiny/platform/migration/WorkloadGovernanceConfigurationMigration.java"));
        for(String table:List.of("role_permission","role_assignment","role_menu","role_ui_action","pbac_workload_principal","pbac_workload_grant","pbac_workload_source","user"))
            assertFalse(java.util.regex.Pattern.compile("(?i)(INSERT INTO|UPDATE|DELETE FROM)\\s+"+table+"(?:\\s|\\()").matcher(code).find(),table);
        assertTrue(code.contains("Operation configuration digest drift"));
        assertTrue(code.contains("Configuration head conflict"));
        assertTrue(code.contains("operation_configuration_migration_receipt"));
        assertTrue(code.contains("'PLATFORM','SCOPE_ONLY'"));
    }
    @Test void migrationUsesTransactionalCustomChange()throws Exception{
        String yaml=Files.readString(root().resolve("tiny-platform-boot/src/main/resources/db/changelog/521-workload-governance-configuration.yaml"));
        assertTrue(yaml.contains("runInTransaction: true"));
        assertTrue(yaml.contains("WorkloadGovernanceConfigurationMigration"));
        assertTrue(yaml.contains("SIGNAL SQLSTATE '45000'"));
    }
}
