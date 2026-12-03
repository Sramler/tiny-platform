package com.tiny.platform.examples.mysql;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.examples.mysql.infrastructure.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** Isolated real HTTP/MySQL receiver test, not scheduler or callback E2E. */
public final class ExampleReceiptProbe {
    public static void main(String[] args) throws Exception {
        var source = ExampleDatabase.connect(System.getenv("PROBE_URL"), System.getenv("PROBE_USER"), System.getenv("PROBE_PASSWORD"));
        var fixture = new ExampleStore(source);
        var identity = new DatasetIdentity(null, "e2e_unload_99112233");
        var jdbc = new JdbcTemplate(source);
        fixture.seed(identity);
        String secret = java.util.UUID.randomUUID().toString();
        ObjectMapper json = new ObjectMapper();
        StringBuilder content = new StringBuilder("business_id\1amount_cent\1text_value\1operation\n");
        for (int i = 1; i <= 100; i++) content.append(i).append('\1').append("1100\1中文\\nline\1FULL\n");
        byte[] bytes = content.toString().getBytes(StandardCharsets.UTF_8);
        try {
            String first;
            try (var receiver = new ExampleReceiptHttp(new ExampleReceiptStore(source), null, secret)) {
                var accepted = post(receiver, secret, json.writeValueAsBytes(upload(identity, bytes)));
                require(accepted.statusCode() == 200, "HTTP import failed");
                first = accepted.body();
                require(post(receiver, "wrong", json.writeValueAsBytes(upload(identity, bytes))).statusCode() == 403, "Credential denial failed");
                byte[] changed = content.toString().replace("1100", "1200").getBytes(StandardCharsets.UTF_8);
                require(post(receiver, secret, json.writeValueAsBytes(upload(identity, changed))).statusCode() == 400, "Digest conflict accepted");
                byte[] malformed = "broken".getBytes(StandardCharsets.UTF_8);
                require(post(receiver, secret, json.writeValueAsBytes(upload(identity, malformed))).statusCode() == 400, "Invalid artifact accepted");
            }
            // New receiver and transaction manager: correctness must not depend on in-memory deduplication.
            try (var receiver = new ExampleReceiptHttp(new ExampleReceiptStore(source), null, secret)) {
                var repeated = post(receiver, secret, json.writeValueAsBytes(upload(identity, bytes)));
                require(repeated.statusCode() == 200 && repeated.body().equals(first), "Restart duplicate changed receipt");
            }
            try (var receiver = new ExampleReceiptHttp(new ExampleReceiptStore(source), 987654L, secret)) {
                require(post(receiver, secret, json.writeValueAsBytes(upload(identity, bytes))).statusCode() == 403, "Cross-scope import accepted");
            }
            require(fixture.count("example_receipt", identity) == 1, "Duplicate receipt");
            require(fixture.count("example_received_row", identity) == 100, "Duplicate/missing rows");
            Long total = jdbc.queryForObject("SELECT SUM(amount_cent) FROM example_received_row WHERE tenant_id IS NULL AND dataset_key=?", Long.class, identity.key());
            require(total != null && total == 110000, "Wrong received amount");
            Integer correct = jdbc.queryForObject("SELECT COUNT(*) FROM example_received_row WHERE tenant_id IS NULL AND dataset_key=? AND business_id BETWEEN 1 AND 100 AND amount_cent=1100 AND text_value=? AND operation='FULL'",
                    Integer.class, identity.key(), "中文\nline");
            require(correct != null && correct == 100, "Incorrect decoded rows");
            System.out.println("PASS real HTTP receiver/MySQL: rows=100 amount=110000, immutable receipt after restart, digest/auth/scope/format denials");
        } finally { fixture.cleanup(identity); }
    }
    private static ExampleReceiptHttp.Upload upload(DatasetIdentity identity, byte[] content) throws Exception {
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        String manifest = "file=business_data_full.txt\nbatch_id=" + identity.key() + "\ndata_date=20990911\nrows=100\nbytes=" + content.length
                + "\nsha256=" + digest + "\nformat_version=1\n";
        return new ExampleReceiptHttp.Upload(identity.key(), "FULL", content, manifest.getBytes(StandardCharsets.UTF_8));
    }
    private static HttpResponse<String> post(ExampleReceiptHttp receiver, String secret, byte[] upload) throws Exception {
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
            return client.send(HttpRequest.newBuilder(receiver.endpoint()).timeout(Duration.ofSeconds(20))
                    .header("X-Example-Credential", secret).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(upload)).build(), HttpResponse.BodyHandlers.ofString());
        }
    }
    private static void require(boolean valid, String message) { if (!valid) throw new AssertionError(message); }
}
