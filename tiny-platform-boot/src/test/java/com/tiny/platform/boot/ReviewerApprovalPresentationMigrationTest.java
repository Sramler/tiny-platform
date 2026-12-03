package com.tiny.platform.boot;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReviewerApprovalPresentationMigrationTest {
    private static final String CHANGE = "608-managed-reviewer-approve-presentation";
    private static final Pattern DESTINATION = Pattern.compile(
        "^(?:insert into|update|delete from|replace into|alter table|truncate table|drop table|create table)\\s+(\\w+)");

    private static String resource(String name) throws Exception {
        try (var in = ReviewerApprovalPresentationMigrationTest.class.getResourceAsStream("/db/changelog/" + name)) {
            assertNotNull(in, name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test void singleTransactionalMigrationCanOnlyWritePresentationAndItsReceipt() throws Exception {
        assertTrue(resource("db.changelog-master.yaml").contains("file: " + CHANGE + ".yaml"));
        var changelog = resource(CHANGE + ".yaml");
        assertTrue(changelog.contains("runInTransaction: true"));
        assertTrue(changelog.contains("path: sql/" + CHANGE + ".sql"));

        var sql = resource("sql/" + CHANGE + ".sql").replaceAll("(?m)^\\s*--[^\\n]*", "");
        var writes = new TreeSet<String>();
        for (var statement : sql.split(";")) {
            var normalized = statement.strip().toLowerCase(Locale.ROOT);
            if (normalized.isEmpty() || normalized.startsWith("create temporary table reviewer608_")
                || normalized.startsWith("drop temporary table reviewer608_")) continue;
            var destination = DESTINATION.matcher(normalized);
            assertTrue(destination.find(), () -> "Unexpected SQL statement: " + normalized);
            if (!destination.group(1).startsWith("reviewer608_")) {
                writes.add(destination.group());
            }
        }
        assertEquals(Set.of("insert into role_navigation_grant", "insert into role_navigation_lineage_receipt",
            "update role_navigation_revision", "insert into runtime_version_signal"), writes);
    }

    @Test void entryIsBoundToTheExistingReviewedSourceAndTheActualApprovalControl() throws Exception {
        var sql = resource("sql/" + CHANGE + ".sql");
        var inserts = Arrays.stream(sql.split(";")).map(String::strip)
            .filter(s -> s.startsWith("INSERT INTO reviewer608_")).collect(Collectors.toList());
        var source = inserts.stream().filter(s -> s.startsWith("INSERT INTO reviewer608_source")).findFirst().orElseThrow();
        for (var required : List.of("pbac_role_reviewer_initialization", "pbac_source_authorization_receipt",
                "proof.role_permission_id=rp.id", "bg.generation=a.binding_generation",
                "cg.generation=a.condition_generation", "SHA2(c.condition_document,256)",
                "SHA2(a.authorization_document,256)", "ROLE_PLATFORM_GOVERNANCE_REVIEWER", "platform:role:approval:approve")) {
            assertTrue(source.contains(required), required);
        }
        var carrier = inserts.stream().filter(s -> s.startsWith("INSERT INTO reviewer608_carrier")).findFirst().orElseThrow();
        for (var required : List.of("page.parent_id=root.id", "u.parent_menu_id=page.id", "u.parent_ui_action_id IS NULL",
                "u.action_key=BINARY 'approve'", "q.permission_id=s.permission_id", "q.negated=0",
                "d.authorization_relation='CURRENT_ACTION'", "d.dependency_usage='REQUIRED'", "ep.method='POST'",
                "/platform/role-assignment-requests/{id}/approve", "role-approval.approve")) {
            assertTrue(carrier.contains(required), required);
        }
        var delta = inserts.stream().filter(s -> s.startsWith("INSERT INTO reviewer608_delta")).findFirst().orElseThrow();
        assertTrue(delta.contains("root.carrier_id=c.directory_id"));
        assertTrue(delta.contains("page.carrier_id=c.page_id"));
        assertTrue(delta.contains("NOT EXISTS (SELECT 1 FROM role_navigation_grant"));
        assertTrue(delta.contains("NOT EXISTS (SELECT 1 FROM role_navigation_lineage_receipt"));
    }
}
