package com.tiny.platform.numbering.core;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DocumentNumberRenderer {

    private static final Pattern TOKEN = Pattern.compile("\\{([^{}]+)}");
    private static final Pattern DATE = Pattern.compile("date:([A-Za-z0-9._-]+)");
    private static final Pattern SEQUENCE = Pattern.compile("seq:([1-9][0-9]?)");
    private static final Pattern CHARACTER_SEQUENCE = Pattern.compile(
            "cseq:([1-9][0-9]?):([A-Za-z0-9]{1,18}):([A-Za-z0-9]{2,64}):(FIXED|AUTO_EXPAND):(NONE|LEFT):([0-9]{1,3})");
    private static final Pattern LEGACY_CHARACTER_SEQUENCE = Pattern.compile("cseq:([1-9][0-9]?)");
    private static final Pattern GENERATED_ID = Pattern.compile("gid:(SNOWFLAKE|UUID_V7|ULID|UUID_V4)");
    private static final Pattern ATTRIBUTE = Pattern.compile(
            "attr:([A-Za-z][A-Za-z0-9_.-]{0,63}):([1-9][0-9]?):(REJECT|TRUNCATE_LEFT|TRUNCATE_RIGHT):(NONE|LEFT|RIGHT):([0-9]{1,5})");
    private static final SecureRandom RANDOM = new SecureRandom();

    public String render(
            DocumentNumberRule rule,
            Map<String, String> variables,
            long sequence,
            Instant now) {
        Matcher matcher = TOKEN.matcher(rule.pattern());
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(result, Matcher.quoteReplacement(resolve(
                    matcher.group(1), rule, variables, sequence, now)));
        }
        matcher.appendTail(result);
        if (result.length() > 128) {
            throw new IllegalArgumentException("document number exceeds 128 characters");
        }
        return result.toString();
    }

    private String resolve(
            String token,
            DocumentNumberRule rule,
            Map<String, String> variables,
            long sequence,
            Instant now) {
        Matcher sequenceMatcher = SEQUENCE.matcher(token);
        if (sequenceMatcher.matches()) {
            int width = Integer.parseInt(sequenceMatcher.group(1));
            String value = Long.toString(sequence);
            if (value.length() > width) {
                throw new IllegalStateException("sequence exceeds configured width");
            }
            return "0".repeat(width - value.length()) + value;
        }
        Matcher dateMatcher = DATE.matcher(token);
        if (dateMatcher.matches()) {
            return DateTimeFormatter.ofPattern(dateMatcher.group(1))
                    .withZone(rule.zoneId())
                    .format(now);
        }
        Matcher characterSequenceMatcher = CHARACTER_SEQUENCE.matcher(token);
        if (characterSequenceMatcher.matches()) {
            int width = Integer.parseInt(characterSequenceMatcher.group(1));
            String initial = characterSequenceMatcher.group(2);
            String charset = characterSequenceMatcher.group(3);
            String advancement = characterSequenceMatcher.group(4);
            String padding = characterSequenceMatcher.group(5);
            char paddingChar = (char) Integer.parseInt(characterSequenceMatcher.group(6));
            long offset = Math.subtractExact(sequence, rule.initialValue());
            long ordinal = Math.addExact(characterSequenceOrdinal(initial, charset), offset);
            String value = encodeCharacterSequence(ordinal, charset);
            if ("FIXED".equals(advancement) && value.length() > width) {
                throw new IllegalStateException("character sequence exceeds configured width");
            }
            if (value.length() >= width || "NONE".equals(padding)) {
                return value;
            }
            return String.valueOf(paddingChar).repeat(width - value.length()) + value;
        }
        Matcher legacyCharacterSequenceMatcher = LEGACY_CHARACTER_SEQUENCE.matcher(token);
        if (legacyCharacterSequenceMatcher.matches()) {
            int width = Integer.parseInt(legacyCharacterSequenceMatcher.group(1));
            String value = encodeCharacterSequence(sequence, "ABCDEFGHIJKLMNOPQRSTUVWXYZ");
            if (value.length() > width) {
                throw new IllegalStateException("character sequence exceeds configured width");
            }
            return value;
        }
        Matcher generatedIdMatcher = GENERATED_ID.matcher(token);
        if (generatedIdMatcher.matches()) {
            return generatedId(generatedIdMatcher.group(1), sequence, now);
        }
        Matcher attributeMatcher = ATTRIBUTE.matcher(token);
        if (attributeMatcher.matches()) {
            return formattedAttribute(attributeMatcher, rule, variables);
        }
        if (!rule.allowedVariables().contains(token)) {
            throw new IllegalArgumentException("variable is not allowed: " + token);
        }
        String value = variables.get(token);
        if (value == null || !value.matches("[A-Za-z0-9_-]{1,32}")) {
            throw new IllegalArgumentException("invalid variable: " + token);
        }
        return value;
    }

    private static long characterSequenceOrdinal(String value, String charset) {
        long ordinal = 0;
        for (int index = 0; index < value.length(); index++) {
            int digit = charset.indexOf(value.charAt(index)) + 1;
            ordinal = Math.addExact(Math.multiplyExact(ordinal, charset.length()), digit);
        }
        return ordinal;
    }

    private static String encodeCharacterSequence(long sequence, String charset) {
        if (sequence < 1) {
            throw new IllegalArgumentException("character sequence must start at one");
        }
        StringBuilder encoded = new StringBuilder();
        long remaining = sequence;
        while (remaining > 0) {
            remaining--;
            encoded.append(charset.charAt((int) (remaining % charset.length())));
            remaining /= charset.length();
        }
        return encoded.reverse().toString();
    }

    private static String generatedId(String strategy, long sequence, Instant now) {
        return switch (strategy) {
            case "SNOWFLAKE" -> Long.toUnsignedString(
                    ((now.toEpochMilli() - 1704067200000L) & ((1L << 41) - 1)) << 22
                            | sequence & ((1L << 22) - 1));
            case "UUID_V7" -> uuidV7(now).toString();
            case "ULID" -> ulid(uuidV7(now));
            case "UUID_V4" -> UUID.randomUUID().toString();
            default -> throw new IllegalArgumentException("unsupported generated id strategy");
        };
    }

    private static String formattedAttribute(
            Matcher matcher, DocumentNumberRule rule, Map<String, String> variables) {
        String source = matcher.group(1);
        if (!rule.allowedVariables().contains(source)) {
            throw new IllegalArgumentException("variable is not allowed: " + source);
        }
        String value = variables.get(source);
        if (value == null || !value.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new IllegalArgumentException("invalid variable: " + source);
        }
        int length = Integer.parseInt(matcher.group(2));
        String overflow = matcher.group(3);
        if (value.length() > length) {
            value = switch (overflow) {
                case "TRUNCATE_LEFT" -> value.substring(value.length() - length);
                case "TRUNCATE_RIGHT" -> value.substring(0, length);
                default -> throw new IllegalStateException("attribute exceeds configured length");
            };
        }
        String padding = matcher.group(4);
        char paddingChar = (char) Integer.parseInt(matcher.group(5));
        String fill = String.valueOf(paddingChar).repeat(length - value.length());
        return switch (padding) {
            case "LEFT" -> fill + value;
            case "RIGHT" -> value + fill;
            default -> value;
        };
    }

    private static UUID uuidV7(Instant now) {
        long most = (now.toEpochMilli() & 0xFFFFFFFFFFFFL) << 16
                | 0x7000L | RANDOM.nextInt(1 << 12);
        long least = 0x8000000000000000L | RANDOM.nextLong() & 0x3FFFFFFFFFFFFFFFL;
        return new UUID(most, least);
    }

    private static String ulid(UUID uuid) {
        byte[] bytes = ByteBuffer.allocate(16).putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits()).array();
        BigInteger value = new BigInteger(1, bytes);
        String alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
        char[] result = new char[26];
        for (int index = result.length - 1; index >= 0; index--) {
            BigInteger[] division = value.divideAndRemainder(BigInteger.valueOf(32));
            result[index] = alphabet.charAt(division[1].intValue());
            value = division[0];
        }
        return new String(result);
    }
}
