package com.tiny.platform.numbering.api;

public record NumberingElementPreview(
        String elementId,
        NumberingElementType type,
        String sourceValue,
        String renderedValue,
        int startInclusive,
        int endExclusive) {
}
