package com.tiny.platform.boot;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Frozen real-source graph verifies that 498 repairs a relationship without adding an authorization requirement. */
class MembershipEntryDependencyMigrationTest {
    private final JsonMapper mapper = JsonMapper.builder().build();
    @Test void existingEntryAndDestinationRequireExactlyTheSamePermissionAndHaveNoGrantedRoles() throws Exception {
        var source = mapper.readTree(Files.readString(Path.of("../docs/acceptance/authorization-product-review-20261105/all-actions/snapshot.json")));
        var entry = new HashSet<String>(); var destination = new HashSet<String>();
        JsonNode ui = null, api = null;
        for (var row : source) {
            String type = row.path("type").asText();
            if (type.equals("req") && row.path("owner").asInt()==5799 && row.path("kind").asText().equals("UI_ACTION")) entry.add(requirement(row));
            if (type.equals("req") && row.path("owner").asInt()==21405 && row.path("kind").asText().equals("API")) destination.add(requirement(row));
            if (type.equals("ui") && row.path("id").asInt()==5799) ui=row;
            if (type.equals("api") && row.path("id").asInt()==21405) api=row;
            assertFalse(type.equals("grant") && row.path("kind").asText().equals("UI_ACTION") && row.path("id").asInt()==5799,"Review actual granted-role impact if baseline changes");
        }
        assertEquals(java.util.Set.of("0:20994:0"),entry); assertEquals(entry,destination);
        assertNotNull(ui); assertNotNull(api); assertEquals(ui.path("tenant"),api.path("tenant")); assertEquals(ui.path("scope"),api.path("scope"));
        assertEquals("memberships",ui.path("key").asText()); assertEquals("/sys/tenant-memberships",api.path("path").asText());
        String page=Files.readString(Path.of("../tiny-platform-ui/packages/identity-ui/src/pages/user/user.vue"));
        assertTrue(page.contains("hasRuntimeUiAction('memberships')\" to=\"/tenant/memberships\""));
        String target=Files.readString(Path.of("../tiny-platform-ui/packages/identity-ui/src/pages/user/TenantMemberships.vue"));
        assertTrue(target.contains("await listTenantMemberships("));
    }
    @Test void migrationHaltsOnDriftAndOnlyChangesDependencyAndVersion() throws Exception {
        var set=mapper.readTree(Files.readString(Path.of("src/main/resources/db/changelog/498-membership-entry-dependency.yaml"))).path("databaseChangeLog").get(0).path("changeSet");
        assertTrue(set.path("runInTransaction").asBoolean()); assertEquals("HALT",set.path("preConditions").get(0).path("onFail").asText());
        String sql=set.path("changes").get(0).path("sql").path("sql").asText();
        assertTrue(sql.contains("VALUES(5799,21405,'REQUIRED')")); assertTrue(sql.contains("dependency_revision=dependency_revision+1")); assertTrue(sql.contains("version_seq=version_seq+1"));
        for(String forbidden:java.util.List.of("role_permission","role_navigation_grant","INSERT INTO permission","UPDATE permission","INSERT INTO menu","UPDATE user"))assertFalse(sql.contains(forbidden));
        assertTrue(Files.readString(Path.of("src/main/resources/db/changelog/db.changelog-master.yaml")).contains("file: 498-membership-entry-dependency.yaml"));
    }
    private static String requirement(JsonNode row){return row.path("group").asInt()+":"+row.path("permission").asInt()+":"+row.path("negated").asInt();}
}
