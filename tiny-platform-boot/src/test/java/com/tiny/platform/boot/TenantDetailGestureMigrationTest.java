package com.tiny.platform.boot;

import java.nio.file.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class TenantDetailGestureMigrationTest {
    @Test void optionalFeaturesAreIndependentGesturesWithoutRoleOrPageExpansion() throws Exception {
        var migration = JsonMapper.builder().build().readTree(Files.readString(Path.of("src/main/resources/db/changelog/503-tenant-detail-gestures.yaml")))
                .path("databaseChangeLog").get(0).path("changeSet");
        String sql = migration.path("changes").get(0).path("sql").path("sql").asText();
        for (String forbidden : List.of("role_navigation_grant", "role_permission", "source_authorization", "INSERT INTO permission", "menu_api_dependency", "UPDATE user")) assertFalse(sql.contains(forbidden), forbidden);
        assertEquals(2, sql.split("INSERT INTO ui_action\\(", -1).length - 1);
        assertTrue(sql.contains("id,20,'REQUIRED'"));
        assertTrue(sql.contains("id,24,'REQUIRED'"));
        assertTrue(sql.contains("version_seq=version_seq+1"));
        String checks = migration.path("preConditions").toString();
        for (String evidence : List.of("id=312", "parent_id IS NULL", "id=646", "parent_id=312", "permission_id=20820", "permission_id=21441", "requirement_group=0", "platform_execution_point", "platform-tenant.authorization.summary", "tenant.baseline.diff")) assertTrue(checks.contains(evidence), evidence);
        assertEquals("HALT", migration.path("preConditions").get(0).path("onFail").asText());
    }
}
