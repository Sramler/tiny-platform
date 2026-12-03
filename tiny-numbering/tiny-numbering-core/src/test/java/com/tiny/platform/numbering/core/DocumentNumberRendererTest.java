package com.tiny.platform.numbering.core;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DocumentNumberRendererTest {

    @Test
    void rendersExcelStyleCharacterSequence() {
        DocumentNumberRule rule = new DocumentNumberRule(
                "tenant-1", "CHAR", 1, "X-{cseq:3}", ResetCycle.NEVER,
                java.time.ZoneId.of("UTC"), 1, 1, null, java.util.Set.of(), true);

        assertEquals("X-A", new DocumentNumberRenderer().render(
                rule, java.util.Map.of(), 1, java.time.Instant.EPOCH));
        assertEquals("X-AA", new DocumentNumberRenderer().render(
                rule, java.util.Map.of(), 27, java.time.Instant.EPOCH));
    }

    @Test
    void rendersConfiguredCharacterSequenceFromInitialValueWithPaddingAndStepOffset() {
        DocumentNumberRule rule = new DocumentNumberRule(
                "tenant-1", "CHAR", 1,
                "X-{cseq:4:Y:ABCDEFGHIJKLMNOPQRSTUVWXYZ:FIXED:LEFT:48}", ResetCycle.NEVER,
                ZoneId.of("UTC"), 10, 2, null, Set.of(), true);

        assertEquals("X-000Y", renderer.render(rule, Map.of(), 10, Instant.EPOCH));
        assertEquals("X-00AA", renderer.render(rule, Map.of(), 12, Instant.EPOCH));
    }

    @Test
    void supportsCustomCharsetAndAutomaticExpansion() {
        DocumentNumberRule rule = new DocumentNumberRule(
                "tenant-1", "CHAR", 1,
                "{cseq:1:9:0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ:AUTO_EXPAND:NONE:48}", ResetCycle.NEVER,
                ZoneId.of("UTC"), 1, 1, null, Set.of(), true);

        assertEquals("9", renderer.render(rule, Map.of(), 1, Instant.EPOCH));
        assertEquals("A", renderer.render(rule, Map.of(), 2, Instant.EPOCH));
    }

    private final DocumentNumberRenderer renderer = new DocumentNumberRenderer();

    @Test
    void rendersControlledDateVariableAndSequence() {
        var rule = rule("PO-{org.code}-{date:yyyyMMdd}-{seq:6}");
        String value = renderer.render(
                rule,
                Map.of("org.code", "SH"),
                23,
                Instant.parse("2026-08-27T01:00:00Z"));
        assertEquals("PO-SH-20260827-000023", value);
    }

    @Test
    void rejectsUndeclaredVariable() {
        var rule = rule("PO-{warehouse.code}-{seq:6}");
        assertThrows(IllegalArgumentException.class, () -> renderer.render(
                rule,
                Map.of("warehouse.code", "W01"),
                1,
                Instant.parse("2026-08-27T01:00:00Z")));
    }

    @Test
    void rendersSupportedGeneratedIdentifiers() {
        Instant at = Instant.parse("2026-08-27T01:00:00Z");
        String uuid7 = renderer.render(rule("{gid:UUID_V7}"), Map.of(), 23, at);
        String ulid = renderer.render(rule("{gid:ULID}"), Map.of(), 23, at);
        String snowflake = renderer.render(rule("{gid:SNOWFLAKE}"), Map.of(), 23, at);
        String uuid4 = renderer.render(rule("{gid:UUID_V4}"), Map.of(), 23, at);

        assertEquals('7', uuid7.charAt(14));
        assertEquals(26, ulid.length());
        assertTrue(snowflake.matches("[0-9]+"));
        assertEquals('4', uuid4.charAt(14));
    }

    @Test
    void truncatesAndPadsConfiguredAttribute() {
        DocumentNumberRule configured = new DocumentNumberRule(
                "tenant-a", "attribute", 1,
                "{attr:org.code:6:TRUNCATE_RIGHT:LEFT:48}", ResetCycle.NEVER,
                ZoneId.of("UTC"), 1, 1, null, Set.of("org.code"), true);
        assertEquals("0000SH", renderer.render(configured, Map.of("org.code", "SH"), 1, Instant.EPOCH));
        assertEquals("SHANGH", renderer.render(configured, Map.of("org.code", "SHANGHAI"), 1, Instant.EPOCH));
    }

    private static DocumentNumberRule rule(String pattern) {
        return new DocumentNumberRule(
                "tenant-a", "purchase_order", 1, pattern, ResetCycle.DAY,
                ZoneId.of("Asia/Shanghai"), 1, 1, null, Set.of("org.code"), true);
    }
}
