package com.tiny.platform.boot;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlatformProcessTabSelectionMigrationTest {
    private static final String CHANGE = "624-platform-process-tab-selection";
    private static final Pattern WRITE = Pattern.compile(
        "^(insert into|update|delete from|replace into|alter table|truncate table|drop table|create table)\\s+(\\w+)");

    @Test
    void restoresOnlyTheSixExistingPlatformTabSelections() throws Exception {
        assertTrue(resource("db.changelog-master.yaml").contains("file: " + CHANGE + ".yaml"));
        var migration = resource(CHANGE + ".yaml");
        var forward = migration.substring(0, migration.indexOf("      rollback:"));
        assertTrue(forward.contains("runInTransaction: true"));
        for (var condition : List.of("BINARY r.code=BINARY 'ROLE_SUPER_ADMIN'", "r.enabled=1 AND r.builtin=1",
                "BINARY root.path=BINARY '/monitor'", "page.parent_id=root.id", "page_grant.carrier_id=page.id",
                "BINARY existing.presentation_kind=BINARY 'TAB'", "tab.parent_ui_action_id <=> IF(expected.nested=1,modeling.id,NULL)",
                "requirement.requirement_group=0 AND requirement.negated=0", "proof.role_permission_id=rp.id",
                "condition_version.generation=source.condition_generation", "WHERE BINARY operation.action=BINARY p.permission_code")) {
            assertTrue(forward.contains(condition), condition);
        }
        var intendedTabs = Set.of("process-modeling", "process-definition", "process-instance", "process-task",
            "process-model-drafts", "process-model-design");
        var cases = forward.substring(forward.indexOf("CROSS JOIN ("), forward.indexOf(") expected"));
        var observedTabs = Pattern.compile("'(?<key>process-[a-z-]+)'").matcher(cases).results()
            .map(result -> result.group(1)).collect(java.util.stream.Collectors.toSet());
        assertEquals(intendedTabs, observedTabs);
        assertEquals(Set.of("role_navigation_grant", "role_navigation_lineage_receipt", "role_navigation_revision",
            "runtime_version_signal"), writeTargets(forward));
    }

    @Test
    void rollbackUsesRecordedIdsAndRejectsAChangedSelectionRevision() throws Exception {
        var migration = resource(CHANGE + ".yaml");
        var rollback = migration.substring(migration.indexOf("      rollback:"));
        assertTrue(rollback.contains("v.revision=x.result_revision"));
        assertTrue(rollback.contains("JSON_TABLE(x.replacement_document,'$.addedTabIds[*]'"));
        assertTrue(rollback.contains("g.carrier_id=ids.tab_id"));
        assertTrue(rollback.contains("SET v.revision=x.prior_revision"));
    }

    private static Set<String> writeTargets(String source) {
        var targets = new TreeSet<String>();
        for (var line : source.lines().toList()) {
            var matcher = WRITE.matcher(line.strip().toLowerCase(Locale.ROOT));
            if (matcher.find() && !matcher.group(2).startsWith("process_tabs_624_")) {
                targets.add(matcher.group(2));
            }
        }
        return targets;
    }

    private static String resource(String name) throws Exception {
        try (var stream = PlatformProcessTabSelectionMigrationTest.class.getResourceAsStream("/db/changelog/" + name)) {
            assertNotNull(stream, name);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
