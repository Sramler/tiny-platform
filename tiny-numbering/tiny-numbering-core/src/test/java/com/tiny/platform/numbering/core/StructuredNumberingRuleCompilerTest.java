package com.tiny.platform.numbering.core;

import com.tiny.platform.numbering.api.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StructuredNumberingRuleCompilerTest {

    private final StructuredNumberingRuleCompiler compiler = new StructuredNumberingRuleCompiler();

    @Test
    void compilesOrderedElementsIntoControlledRuntimePattern() {
        CompiledNumberingRule compiled = compiler.compile(command(true, DuplicatePolicy.REJECT, List.of(
                element("seq", 3, NumberingElementType.SEQUENCE, null, null, null, 6, "-", null),
                element("prefix", 0, NumberingElementType.CONSTANT, "SO", null, null, null, null, "-"),
                element("date", 1, NumberingElementType.DATE_TIME, null, null, "yyyyMMdd", null, null, "-"),
                element("org", 2, NumberingElementType.ATTRIBUTE, null, "organization.code", null, null, null, null))));

        assertEquals("SO-{date:yyyyMMdd}-{organization.code}-{seq:6}", compiled.pattern());
        assertEquals(java.util.Set.of("organization.code"), compiled.allowedVariables());
    }

    @Test
    void rejectsDuplicatePolicyForFormalIdentifier() {
        assertThrows(IllegalArgumentException.class, () -> compiler.compile(
                command(true, DuplicatePolicy.ALLOW_WITHIN_SCOPE, List.of(
                        element("value", 0, NumberingElementType.ATTRIBUTE,
                                null, "external.code", null, null, null, null)))));
    }

    @Test
    void rejectsUnsafeSequenceTruncation() {
        NumberingElementDefinition sequence = new NumberingElementDefinition(
                "seq", 0, NumberingElementType.SEQUENCE, null, null, null, 6,
                null, null, PaddingDirection.LEFT, '0', OverflowPolicy.TRUNCATE_LEFT,
                null, false);
        assertThrows(IllegalArgumentException.class, () -> compiler.compile(
                command(true, DuplicatePolicy.REJECT, List.of(sequence))));
    }

    @Test
    void compilesGeneratedIdAndRejectsMultipleGenerators() {
        NumberingElementDefinition generated = element(
                "gid", 0, NumberingElementType.GENERATED_ID, null, null,
                "UUID_V7", null, null, null);
        assertEquals("{gid:UUID_V7}", compiler.compile(
                command(true, DuplicatePolicy.REJECT, List.of(generated))).pattern());

        assertThrows(IllegalArgumentException.class, () -> compiler.compile(
                command(true, DuplicatePolicy.REJECT, List.of(generated,
                        element("seq", 1, NumberingElementType.SEQUENCE,
                                null, null, null, 6, null, null)))));

        assertThrows(IllegalArgumentException.class, () -> compiler.compile(
                command(true, DuplicatePolicy.REJECT, List.of(
                        element("seq1", 0, NumberingElementType.SEQUENCE,
                                null, null, null, 6, null, null),
                        element("seq2", 1, NumberingElementType.SEQUENCE,
                                null, null, null, 6, null, null)))));

        assertThrows(IllegalArgumentException.class, () -> compiler.compile(
                command(true, DuplicatePolicy.REJECT, List.of(
                        element("charSeq1", 0, NumberingElementType.CHAR_SEQUENCE,
                                null, null, null, 6, null, null),
                        element("charSeq2", 1, NumberingElementType.CHAR_SEQUENCE,
                                null, null, null, 6, null, null)))));
    }

    @Test
    void compilesAttributeLengthTransformation() {
        NumberingElementDefinition attribute = new NumberingElementDefinition(
                "org", 0, NumberingElementType.ATTRIBUTE, null, "organizationCode", null, 6,
                null, null, PaddingDirection.LEFT, '0', OverflowPolicy.TRUNCATE_RIGHT,
                null, false);
        assertEquals("{attr:organizationCode:6:TRUNCATE_RIGHT:LEFT:48}", compiler.compile(
                command(true, DuplicatePolicy.REJECT, List.of(attribute))).pattern());
    }

    @Test
    void compilesConfiguredCharacterSequence() {
        NumberingElementDefinition characterSequence = new NumberingElementDefinition(
                "chars", 0, NumberingElementType.CHAR_SEQUENCE, "H", "ABCDEFGHJKLMNPQRSTUVWXYZ",
                "CUSTOM", 4, null, null, PaddingDirection.LEFT, '0', OverflowPolicy.REJECT,
                "AUTO_EXPAND", false);

        assertEquals("{cseq:4:H:ABCDEFGHJKLMNPQRSTUVWXYZ:AUTO_EXPAND:LEFT:48}", compiler.compile(
                command(true, DuplicatePolicy.REJECT, List.of(characterSequence))).pattern());
    }

    @Test
    void rejectsInvalidCharacterSequenceConfiguration() {
        NumberingElementDefinition duplicateCharset = new NumberingElementDefinition(
                "chars", 0, NumberingElementType.CHAR_SEQUENCE, "A", "AABC",
                "CUSTOM", 4, null, null, PaddingDirection.LEFT, 'A', OverflowPolicy.REJECT,
                "FIXED", false);
        assertThrows(IllegalArgumentException.class, () -> compiler.compile(
                command(true, DuplicatePolicy.REJECT, List.of(duplicateCharset))));
    }

    @Test
    void rejectsUnstableNameAttribute() {
        assertThrows(IllegalArgumentException.class, () -> compiler.compile(
                command(true, DuplicatePolicy.REJECT, List.of(
                        element("orgName", 0, NumberingElementType.ATTRIBUTE,
                                null, "organizationName", null, null, null, null)))));
    }

    private static SaveStructuredNumberingRuleDraftCommand command(
            boolean identifier, DuplicatePolicy duplicatePolicy, List<NumberingElementDefinition> elements) {
        return new SaveStructuredNumberingRuleDraftCommand(
                "sales-order", EncodingMode.AUTO, duplicatePolicy,
                GapPolicy.ALLOW_WITH_AUDIT, NumberSynchronizationPolicy.SNAPSHOT_ON_GENERATE,
                identifier, "DAILY", "Asia/Shanghai", 1, 1, null, elements);
    }

    private static NumberingElementDefinition element(
            String id, int order, NumberingElementType type, String literal,
            String source, String format, Integer length, String before, String after) {
        return new NumberingElementDefinition(
                id, order, type, literal, source, format, length, before, after,
                type == NumberingElementType.SEQUENCE ? PaddingDirection.LEFT : null,
                type == NumberingElementType.SEQUENCE ? '0' : null,
                OverflowPolicy.REJECT, null, false);
    }
}
