package com.tiny.platform.migration;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Structural safety gate; actual MySQL trigger behavior still requires real startup acceptance. */
class WorkloadIndependentSourceMigrationTest {
    private Path root(){var p=Path.of("").toAbsolutePath();while(p!=null&&!Files.exists(p.resolve("tiny-platform-boot")))p=p.getParent();return Objects.requireNonNull(p);}
    private String migration()throws Exception{return Files.readString(root().resolve("tiny-platform-boot/src/main/resources/db/changelog/519-workload-independent-source.yaml"));}
    @Test void installsEmptyIndependentSourcesWithoutRewritingOrActivatingLegacyAuthority()throws Exception{
        String ddl=migration();
        assertEquals(3,ddl.split("CREATE TABLE ",-1).length-1);
        assertFalse(java.util.regex.Pattern.compile("(?im)^\\s*(INSERT\\s+INTO|UPDATE\\s+pbac_|DELETE\\s+FROM|ALTER\\s+TABLE)").matcher(ddl).find());
        assertFalse(ddl.contains("DROP TABLE"));assertFalse(ddl.contains("UPDATE user"));
        assertTrue(ddl.contains("REFERENCES pbac_workload_principal(principal_id)"));
        assertTrue(ddl.contains("FOREIGN KEY (principal_id,current_source_id,current_generation)"));
    }
    @Test void terminalSourcesAndGrantDefinitionsCannotBeRewrittenOrDeleted()throws Exception{
        String ddl=migration();
        for(String table:List.of("pbac_workload_source","pbac_workload_source_grant","pbac_workload_source_head"))assertTrue(ddl.contains("BEFORE DELETE ON "+table));
        assertTrue(ddl.contains("OLD.status='ACTIVE' AND NEW.status='REVOKED'"));
        assertTrue(ddl.contains("h.current_generation>=s.generation"));
        assertTrue(ddl.contains("NEW.current_generation<>OLD.current_generation+1"));
        assertTrue(ddl.contains("NEW.credential_digest=OLD.credential_digest"));
        assertTrue(ddl.contains("NEW.ends_at=OLD.ends_at"));
    }
    @Test void migrationIsIncludedExactlyOnceAfterCurrentProductionChanges()throws Exception{
        String master=Files.readString(root().resolve("tiny-platform-boot/src/main/resources/db/changelog/db.changelog-master.yaml"));
        assertEquals(1,master.split("519-workload-independent-source.yaml",-1).length-1);
        assertTrue(master.indexOf("519-workload-independent-source.yaml")>master.indexOf("518-scheduling-control-cleanup-diagnostics.yaml"));
    }
}
