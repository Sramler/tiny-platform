package com.tiny.platform.examples.mysql.infrastructure;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Receiver-side validation of the Perl TXT/OK protocol, before any receipt or business write. */
public final class ExportArtifactValidator {
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final Set<String> FIELDS = Set.of("file", "batch_id", "data_date", "rows", "bytes", "sha256", "format_version");
    public record Row(long businessId, long amountCent, String text, String operation) {}
    public record Validated(String batchId, String kind, LocalDate date, String sha256, List<Row> rows) {}

    public Validated validate(DatasetIdentity identity, String kind, byte[] content, byte[] manifest) {
        if (!Set.of("FULL", "INCREMENT").contains(kind) || content == null || manifest == null
                || content.length > MAX_BYTES || manifest.length > 4096) throw invalid();
        String metadata = utf8(manifest);
        if (!metadata.endsWith("\n")) throw invalid();
        Map<String, String> values = new HashMap<>();
        for (String line : metadata.substring(0, metadata.length() - 1).split("\n", -1)) {
            int delimiter = line.indexOf('=');
            if (delimiter <= 0 || values.putIfAbsent(line.substring(0, delimiter), line.substring(delimiter + 1)) != null) throw invalid();
        }
        if (!values.keySet().equals(FIELDS) || !"1".equals(values.get("format_version"))
                || !identity.key().equals(values.get("batch_id"))
                || !("business_data_" + kind.toLowerCase(Locale.ROOT) + ".txt").equals(values.get("file"))) throw invalid();
        LocalDate date;
        try { date = LocalDate.parse(values.get("data_date"), DateTimeFormatter.BASIC_ISO_DATE); }
        catch (RuntimeException error) { throw invalid(); }
        long expectedRows = unsigned(values.get("rows"));
        if (unsigned(values.get("bytes")) != content.length) throw invalid();
        String digest;
        try { digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)); }
        catch (java.security.NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
        if (!digest.equals(values.get("sha256"))) throw invalid();
        List<Row> rows = new ArrayList<>();
        String text = utf8(content);
        if (!text.isEmpty()) {
            if (!text.endsWith("\n")) throw invalid();
            String[] lines = text.substring(0, text.length() - 1).split("\n", -1);
            if (!lines[0].equals("business_id\u0001amount_cent\u0001text_value\u0001operation")) throw invalid();
            Set<Long> ids = new HashSet<>();
            for (int i = 1; i < lines.length; i++) {
                String[] fields = lines[i].split("\u0001", -1);
                if (fields.length != 4) throw invalid();
                long id = unsigned(fields[0]);
                long amount;
                try {
                    if (!fields[1].matches("-?(0|[1-9][0-9]*)")) throw invalid();
                    amount = Long.parseLong(fields[1]);
                } catch (NumberFormatException error) { throw invalid(); }
                Set<String> operations = kind.equals("FULL") ? Set.of("FULL") : Set.of("INSERT", "UPDATE", "DELETE");
                if (id == 0 || !ids.add(id) || !operations.contains(fields[3])) throw invalid();
                rows.add(new Row(id, amount, decode(fields[2]), fields[3]));
            }
            if (rows.isEmpty()) throw invalid(); // Empty exports have no header.
        }
        if (rows.size() != expectedRows) throw invalid();
        return new Validated(identity.key(), kind, date, digest, List.copyOf(rows));
    }

    private static String decode(String value) {
        if (value.equals("\\N")) return null;
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\r' || c == '\n' || c == '\u0001') throw invalid();
            if (c == '\\') {
                if (++i == value.length()) throw invalid();
                c = switch (value.charAt(i)) {
                    case '\\' -> '\\'; case '1' -> '\u0001'; case 'n' -> '\n'; case 'r' -> '\r';
                    default -> throw invalid();
                };
            }
            result.append(c);
        }
        return result.toString();
    }
    private static long unsigned(String value) {
        if (value == null || !value.matches("0|[1-9][0-9]*")) throw invalid();
        try { return Long.parseLong(value); } catch (NumberFormatException error) { throw invalid(); }
    }
    private static String utf8(byte[] bytes) {
        try { return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(); }
        catch (CharacterCodingException error) { throw invalid(); }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid export artifact"); }
}
