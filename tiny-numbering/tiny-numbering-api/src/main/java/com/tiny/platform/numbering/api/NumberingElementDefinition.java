package com.tiny.platform.numbering.api;

public record NumberingElementDefinition(
        String elementId, int order, NumberingElementType type, String literal,
        String sourceRef, String format, Integer length, String separatorBefore,
        String separatorAfter, PaddingDirection paddingDirection, Character paddingChar,
        OverflowPolicy overflowPolicy, String defaultValue,
        boolean includedInSequencePartition) {
}
