package com.tiny.platform.numbering.core;

import com.tiny.platform.numbering.api.*;

import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class StructuredNumberingRuleCompiler {

    private static final Set<String> UNSUPPORTED_NAME_ATTRIBUTES = Set.of(
            "organizationName", "departmentName", "companyName", "businessUnitName",
            "tenantName", "username");

    public CompiledNumberingRule compile(SaveStructuredNumberingRuleDraftCommand command) {
        if (command.encodingMode() == null || command.duplicatePolicy() == null
                || command.gapPolicy() == null || command.synchronizationPolicy() == null) {
            throw new IllegalArgumentException("structured rule policies are required");
        }
        if (command.identifier() && command.duplicatePolicy() == DuplicatePolicy.ALLOW_WITHIN_SCOPE) {
            throw new IllegalArgumentException("identifier rules cannot allow duplicate numbers");
        }
        List<NumberingElementDefinition> elements = command.elements().stream()
                .sorted(Comparator.comparingInt(NumberingElementDefinition::order)).toList();
        if (elements.isEmpty() && command.encodingMode() != EncodingMode.MANUAL) {
            throw new IllegalArgumentException("automatic numbering requires elements");
        }
        Set<String> ids = new HashSet<>();
        Set<Integer> orders = new HashSet<>();
        Set<String> variables = new HashSet<>();
        StringBuilder pattern = new StringBuilder();
        boolean hasSequence = false;
        int generatorCount = 0;
        for (NumberingElementDefinition element : elements) {
            validateIdentity(element, ids, orders);
            pattern.append(safeSeparator(element.separatorBefore()));
            switch (element.type()) {
                case CONSTANT -> pattern.append(constant(element));
                case DATE_TIME -> pattern.append(date(element));
                case ATTRIBUTE -> pattern.append(attribute(element, variables));
                case SEQUENCE -> {
                    pattern.append(sequence(element));
                    hasSequence = true;
                    generatorCount++;
                }
                case CHAR_SEQUENCE -> {
                    pattern.append(characterSequence(element));
                    hasSequence = true;
                    generatorCount++;
                }
                case GENERATED_ID -> {
                    pattern.append(generatedId(element));
                    hasSequence = true;
                    generatorCount++;
                }
            }
            pattern.append(safeSeparator(element.separatorAfter()));
        }
        if (generatorCount > 1) {
            throw new IllegalArgumentException("a rule can contain only one sequence or generated id element");
        }
        if (command.encodingMode() == EncodingMode.AUTO && !hasSequence
                && command.identifier() && command.duplicatePolicy() != DuplicatePolicy.REJECT) {
            throw new IllegalArgumentException("automatic identifier without sequence must reject duplicates");
        }
        if (pattern.length() > 256) {
            throw new IllegalArgumentException("compiled pattern is too long");
        }
        return new CompiledNumberingRule(pattern.toString(), variables);
    }

    private static void validateIdentity(NumberingElementDefinition element, Set<String> ids, Set<Integer> orders) {
        if (element == null || element.type() == null || element.elementId() == null
                || !element.elementId().matches("[A-Za-z][A-Za-z0-9_-]{0,63}")) {
            throw new IllegalArgumentException("invalid numbering element identity");
        }
        if (element.order() < 0 || !ids.add(element.elementId()) || !orders.add(element.order())) {
            throw new IllegalArgumentException("duplicate or invalid numbering element order");
        }
    }

    private static String constant(NumberingElementDefinition element) {
        String value = element.literal();
        if (value == null || value.isEmpty() || value.length() > 64 || value.contains("{") || value.contains("}")) {
            throw new IllegalArgumentException("invalid constant element");
        }
        return value;
    }

    private static String date(NumberingElementDefinition element) {
        String format = element.format();
        if (format == null || format.isBlank() || format.length() > 32) {
            throw new IllegalArgumentException("invalid date format");
        }
        try {
            DateTimeFormatter.ofPattern(format);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("invalid date format", exception);
        }
        return "{date:" + format + "}";
    }

    private static String attribute(NumberingElementDefinition element, Set<String> variables) {
        String source = element.sourceRef();
        if (source == null || !source.matches("[A-Za-z][A-Za-z0-9_.-]{0,63}")) {
            throw new IllegalArgumentException("invalid attribute source");
        }
        if (UNSUPPORTED_NAME_ATTRIBUTES.contains(source)) {
            throw new IllegalArgumentException("name attributes are not supported in numbering rules");
        }
        variables.add(source);
        if (element.length() == null) {
            return "{" + source + "}";
        }
        if (element.length() < 1 || element.length() > 64) {
            throw new IllegalArgumentException("attribute length must be between 1 and 64");
        }
        OverflowPolicy overflow = element.overflowPolicy() == null
                ? OverflowPolicy.REJECT : element.overflowPolicy();
        PaddingDirection padding = element.paddingDirection() == null
                ? PaddingDirection.NONE : element.paddingDirection();
        char paddingChar = element.paddingChar() == null ? '0' : element.paddingChar();
        if (padding != PaddingDirection.NONE && !String.valueOf(paddingChar).matches("[A-Za-z0-9_-]")) {
            throw new IllegalArgumentException("invalid attribute padding character");
        }
        return "{attr:" + source + ":" + element.length() + ":" + overflow
                + ":" + padding + ":" + (int) paddingChar + "}";
    }

    private static String sequence(NumberingElementDefinition element) {
        int width = requiredWidth(element);
        if (element.overflowPolicy() != null && element.overflowPolicy() != OverflowPolicy.REJECT) {
            throw new IllegalArgumentException("numeric sequence overflow must be rejected");
        }
        if (element.paddingDirection() != null && element.paddingDirection() != PaddingDirection.LEFT
                && element.paddingDirection() != PaddingDirection.NONE) {
            throw new IllegalArgumentException("numeric sequence only supports left padding");
        }
        if (element.paddingChar() != null && element.paddingChar() != '0') {
            throw new IllegalArgumentException("numeric sequence padding character must be zero");
        }
        return "{seq:" + width + "}";
    }

    private static String characterSequence(NumberingElementDefinition element) {
        int width = requiredWidth(element);
        if (element.overflowPolicy() != null && element.overflowPolicy() != OverflowPolicy.REJECT) {
            throw new IllegalArgumentException("character sequence overflow must be rejected");
        }
        String charset = switch (element.format() == null ? "UPPER" : element.format()) {
            case "UPPER" -> "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
            case "LOWER" -> "abcdefghijklmnopqrstuvwxyz";
            case "ALNUM" -> "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
            case "UPPER_NUMERIC" -> "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
            case "CUSTOM" -> element.sourceRef();
            default -> throw new IllegalArgumentException("invalid character sequence charset type");
        };
        if (charset == null || !charset.matches("[A-Za-z0-9]{2,64}")
                || charset.chars().distinct().count() != charset.length()) {
            throw new IllegalArgumentException("character sequence charset must contain 2-64 unique letters or digits");
        }
        String initial = element.literal() == null ? String.valueOf(charset.charAt(0)) : element.literal();
        if (initial.isEmpty() || initial.length() > width
                || initial.chars().anyMatch(value -> charset.indexOf(value) < 0)) {
            throw new IllegalArgumentException("invalid character sequence initial value");
        }
        String advancement = element.defaultValue() == null ? "FIXED" : element.defaultValue();
        if (!Set.of("FIXED", "AUTO_EXPAND").contains(advancement)) {
            throw new IllegalArgumentException("invalid character sequence advancement mode");
        }
        PaddingDirection padding = element.paddingDirection() == null
                ? PaddingDirection.LEFT : element.paddingDirection();
        if (padding == PaddingDirection.RIGHT) {
            throw new IllegalArgumentException("character sequence does not support right padding");
        }
        char paddingChar = element.paddingChar() == null
                ? (charset.indexOf('0') < 0 ? '0' : '_') : element.paddingChar();
        if (padding != PaddingDirection.NONE
                && (!String.valueOf(paddingChar).matches("[A-Za-z0-9_-]") || charset.indexOf(paddingChar) >= 0)) {
            throw new IllegalArgumentException("character sequence padding character must not belong to its charset");
        }
        return "{cseq:" + width + ":" + initial + ":" + charset + ":" + advancement
                + ":" + padding + ":" + (int) paddingChar + "}";
    }

    private static String generatedId(NumberingElementDefinition element) {
        String strategy = element.format();
        if (strategy == null || !Set.of("SNOWFLAKE", "UUID_V7", "ULID", "UUID_V4").contains(strategy)) {
            throw new IllegalArgumentException("invalid generated id strategy");
        }
        if (element.length() != null || element.paddingDirection() != null
                && element.paddingDirection() != PaddingDirection.NONE
                || element.paddingChar() != null || element.overflowPolicy() != null
                && element.overflowPolicy() != OverflowPolicy.REJECT) {
            throw new IllegalArgumentException("generated ids cannot be padded, truncated or resized");
        }
        return "{gid:" + strategy + "}";
    }

    private static int requiredWidth(NumberingElementDefinition element) {
        if (element.length() == null || element.length() < 1 || element.length() > 18) {
            throw new IllegalArgumentException("sequence length must be between 1 and 18");
        }
        return element.length();
    }

    private static String safeSeparator(String value) {
        if (value == null) {
            return "";
        }
        if (value.length() > 8 || !value.matches("[-_/.:]*")) {
            throw new IllegalArgumentException("invalid separator");
        }
        return value;
    }
}
