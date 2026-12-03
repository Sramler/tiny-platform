package com.tiny.platform.examples.mysql;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.examples.mysql.infrastructure.*;
import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** Real child-process loss with a MySQL lock barrier; no fabricated execution-state writes. */
public final class ExampleDeliveryRecoveryProbe {
    private static final String DATASET = "e2e_unload_55221199";
    private static final long INSTANCE = 501L;
    public static void main(String[] args) throws Exception {
        DataSource source = ExampleDatabase.connect(System.getenv("PROBE_URL"), System.getenv("PROBE_USER"), System.getenv("PROBE_PASSWORD"));
        var store = new ExampleReceiptStore(source);
        if (args.length > 0) {
            if (args[0].equals("accept-crash")) {
                store.accept(null, INSTANCE, 1, upload());
                Runtime.getRuntime().halt(23); // Durable acceptance, no worker admission or graceful shutdown.
            } else if (args[0].equals("execute")) store.execute(null, INSTANCE, 2);
            else throw new IllegalArgumentException("Unknown child action");
            return;
        }
        var fixture = new ExampleStore(source);
        var scope = new DatasetIdentity(null, DATASET);
        var jdbc = new JdbcTemplate(source);
        fixture.seed(scope, ExampleStore.Fixture.EMPTY);
        Process child = null;
        try {
            child = child("accept-crash");
            require(child.waitFor(20, TimeUnit.SECONDS) && child.exitValue() == 23, "Accept crash not observed");
            require(store.query(null, INSTANCE, 1).phase() == JobHandler.Phase.ACCEPTED, "Acceptance not durable");
            String secret = java.util.UUID.randomUUID().toString();
            try (var receiver = new ExampleReceiptHttp(new ExampleReceiptStore(source), null, secret)) {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
                JobHandler.Observation result;
                do {
                    result = query(receiver, secret, 1);
                    if (result.phase().terminal()) break;
                    Thread.sleep(100);
                } while (System.nanoTime() < deadline);
                require(result.phase() == JobHandler.Phase.SUCCESS, "Accepted work not recovered by poll");
            }
            require(fixture.count("example_receipt", scope) == 1 && fixture.count("example_received_row", scope) == 1,
                    "Recovery duplicated/lost receipt rows");

            store.accept(null, INSTANCE, 2, upload());
            try (Connection barrier = source.getConnection()) {
                barrier.setAutoCommit(false);
                try (var statement = barrier.prepareStatement("SELECT id FROM example_dataset WHERE tenant_id IS NULL AND dataset_key=? FOR UPDATE")) {
                    statement.setString(1, DATASET);
                    try (var rows = statement.executeQuery()) { require(rows.next(), "Lock barrier missing"); }
                }
                child = child("execute");
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
                while (store.query(null, INSTANCE, 2).phase() != JobHandler.Phase.RUNNING && System.nanoTime() < deadline) Thread.sleep(100);
                require(store.query(null, INSTANCE, 2).phase() == JobHandler.Phase.RUNNING, "Child never claimed job");
                // The receiver transaction is blocked on the dataset row, so no receipt write can commit.
                child.destroyForcibly();
                require(child.waitFor(10, TimeUnit.SECONDS), "Child exit unconfirmed");
                barrier.rollback();
            }
            var restarted = new ExampleReceiptStore(source);
            restarted.execute(null, INSTANCE, 2);
            try (var receiver = new ExampleReceiptHttp(restarted, null, secret)) {
                require(query(receiver, secret, 2).phase() == JobHandler.Phase.RUNNING, "Unknown owner was stolen or marked terminal");
            }
            require(fixture.count("example_receipt", scope) == 1 && fixture.count("example_received_row", scope) == 1,
                    "Unknown work caused duplicate side effects");
            try { fixture.cleanup(scope); throw new AssertionError("Unknown work cleanup allowed"); }
            catch (IllegalStateException expected) { }
            System.out.println("PASS actual process loss: ACCEPTED crash recovered by HTTP poll; RUNNING child killed at DB barrier remains unconfirmed, no steal/duplicate, cleanup blocked");
        } finally {
            if (child != null && child.isAlive()) {
                child.destroyForcibly();
                if (!child.waitFor(10, TimeUnit.SECONDS)) throw new IllegalStateException("Cannot confirm test child exit");
            }
            // Only this probe's isolated fixture, after child exit is confirmed. Never repair phases with SQL.
            jdbc.update("DELETE FROM example_remote_job WHERE tenant_id IS NULL AND dataset_key=? AND job_key IN (?,?)",
                    DATASET, ExampleReceiptStore.jobKey(INSTANCE, 1), ExampleReceiptStore.jobKey(INSTANCE, 2));
            fixture.cleanup(scope);
        }
    }
    private static Process child(String action) throws Exception {
        return new ProcessBuilder(System.getProperty("java.home") + "/bin/java", "-Xmx96m", "-cp", System.getProperty("java.class.path"),
                ExampleDeliveryRecoveryProbe.class.getName(), action).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.INHERIT).start();
    }
    private static ExampleReceiptHttp.Upload upload() throws Exception {
        byte[] content = "business_id\1amount_cent\1text_value\1operation\n1\1-1\1recovery\1FULL\n".getBytes(StandardCharsets.UTF_8);
        String manifest = "file=business_data_full.txt\nbatch_id=" + DATASET + "\ndata_date=20990911\nrows=1\nbytes=" + content.length
                + "\nsha256=" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)) + "\nformat_version=1\n";
        return new ExampleReceiptHttp.Upload(DATASET, "FULL", content, manifest.getBytes(StandardCharsets.UTF_8));
    }
    private static JobHandler.Observation query(ExampleReceiptHttp receiver, String secret, int attempt) throws Exception {
        var json = new ObjectMapper();
        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(HttpRequest.newBuilder(receiver.deliveryEndpoint()).timeout(Duration.ofSeconds(10))
                    .header("X-Example-Credential", secret).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(new ExampleReceiptHttp.Delivery("query", INSTANCE, attempt, null)))).build(),
                    HttpResponse.BodyHandlers.ofString());
            require(response.statusCode() == 200 || response.statusCode() == 202, "HTTP recovery query rejected");
            return json.readValue(response.body(), JobHandler.Observation.class);
        }
    }
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
