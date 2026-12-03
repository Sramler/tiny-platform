package com.tiny.platform.examples.mysql.infrastructure;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Atomic simulated receiver import and immutable receipt, scoped to a provisioned acceptance dataset. */
public final class ExampleReceiptStore {
    private final tools.jackson.databind.ObjectMapper json = new tools.jackson.databind.ObjectMapper();
    private final String owner = java.util.UUID.randomUUID().toString();
    public record Receipt(String receiptId, String sha256, long rows) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ExportArtifactValidator validator = new ExportArtifactValidator();
    public ExampleReceiptStore(DataSource source) {
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(30);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
        transactions.setTimeout(45);
    }
    public Receipt receive(DatasetIdentity identity, String kind, byte[] content, byte[] manifest) {
        var artifact = validator.validate(identity, kind, content, manifest);
        String batch = hash(identity.key() + ":" + kind + ":" + artifact.date());
        return transactions.execute(tx -> {
            // Stable scoped lock serializes duplicate arrivals without depending on JVM-local locks.
            var dates = jdbc.queryForList("SELECT business_date FROM example_dataset WHERE tenant_id <=> ? AND dataset_key=? AND state='SEALED' FOR UPDATE",
                    java.sql.Date.class, identity.tenantId(), identity.key());
            if (dates.size() != 1 || !dates.getFirst().toLocalDate().equals(artifact.date()))
                throw new SecurityException("Receiver dataset/date not provisioned");
            List<Receipt> existing = jdbc.query("SELECT receipt_key,sha256,row_count FROM example_receipt WHERE tenant_id <=> ? AND dataset_key=? AND batch_key=?",
                    (row, index) -> new Receipt(row.getString(1), row.getString(2), row.getLong(3)), identity.tenantId(), identity.key(), batch);
            if (!existing.isEmpty()) {
                if (!existing.getFirst().sha256().equals(artifact.sha256())) throw new IllegalArgumentException("Delivery batch digest conflict");
                return existing.getFirst();
            }
            String receipt = hash((identity.tenantId() == null ? "PLATFORM" : identity.tenantId().toString()) + ":" + batch);
            jdbc.update("INSERT INTO example_receipt (tenant_id,dataset_key,receipt_key,batch_key,sha256,row_count) VALUES (?,?,?,?,?,?)",
                    identity.tenantId(), identity.key(), receipt, batch, artifact.sha256(), artifact.rows().size());
            jdbc.batchUpdate("INSERT INTO example_received_row (tenant_id,dataset_key,receipt_key,business_id,amount_cent,text_value,operation) VALUES (?,?,?,?,?,?,?)",
                    artifact.rows().stream().map(row -> new Object[]{identity.tenantId(), identity.key(), receipt, row.businessId(), row.amountCent(), row.text(), row.operation()}).toList());
            return new Receipt(receipt, artifact.sha256(), artifact.rows().size());
        });
    }
    public static String jobKey(long instance, int attempt) {
        return "delivery_" + ExampleJobStore.key(instance, attempt);
    }
    public com.tiny.platform.infrastructure.scheduling.service.JobHandler.Observation accept(
            Long tenant, long instance, int attempt, ExampleReceiptHttp.Upload upload) {
        return accept(tenant, instance, attempt, upload, null, null);
    }
    public com.tiny.platform.infrastructure.scheduling.service.JobHandler.Observation accept(
            Long tenant, long instance, int attempt, ExampleReceiptHttp.Upload upload, String token, CallbackCipher cipher) {
        if (token != null && (token.isBlank() || cipher == null)) throw new IllegalArgumentException("Callback not configured");
        if (upload == null) throw new IllegalArgumentException("Upload required");
        var scope = new DatasetIdentity(tenant, upload.dataset());
        var artifact = validator.validate(scope, upload.kind(), upload.content(), upload.manifest());
        String key = jobKey(instance, attempt);
        String request = json.writeValueAsString(upload);
        String digest = hash(request + (token == null ? ":POLL" : ":CALLBACK"));
        return transactions.execute(tx -> {
            var dates = jdbc.queryForList("SELECT business_date FROM example_dataset WHERE tenant_id <=> ? AND dataset_key=? AND state='SEALED' FOR UPDATE",
                    java.sql.Date.class, tenant, scope.key());
            if (dates.size() != 1 || !dates.getFirst().toLocalDate().equals(artifact.date())) throw new SecurityException("Delivery scope unavailable");
            jdbc.update("""
                    INSERT INTO example_remote_job (tenant_id,dataset_key,job_key,operation_key,request_hash,phase,request_json)
                    VALUES (?,?,?,?,?,'ACCEPTED',?) ON DUPLICATE KEY UPDATE id=id
                    """, tenant, scope.key(), key, key, digest, request);
            String stored = jdbc.queryForObject("SELECT request_hash FROM example_remote_job WHERE tenant_id <=> ? AND job_key=?", String.class, tenant, key);
            if (!digest.equals(stored)) throw new IllegalArgumentException("Delivery execution payload conflict");
            if (token != null) {
                String binding = callbackIdentity(tenant, key);
                jdbc.update("""
                        INSERT INTO example_callback_outbox
                        (tenant_id,dataset_key,job_key,event_key,state,payload,instance_id,attempt,transport,token_cipher,next_attempt_at)
                        VALUES (?,?,?,?,'PENDING','{}',?,?,'HTTP',?,CURRENT_TIMESTAMP) ON DUPLICATE KEY UPDATE id=id
                        """, tenant, scope.key(), key, key, instance, attempt, cipher.encrypt(token, binding));
                String storedToken = jdbc.queryForObject("SELECT token_cipher FROM example_callback_outbox WHERE tenant_id <=> ? AND dataset_key=? AND event_key=?",
                        String.class, tenant, scope.key(), key);
                if (!token.equals(cipher.decrypt(storedToken, binding))) throw new IllegalArgumentException("Delivery callback binding conflict");
            }
            return query(tenant, instance, attempt);
        });
    }
    public static String callbackIdentity(Long tenant, String key) { return (tenant == null ? "PLATFORM" : "TENANT:" + tenant) + ":" + key; }
    public java.util.Map<String,Object> claimCallback(Long tenant) {
        return transactions.execute(tx -> {
            jdbc.update("""
                    UPDATE example_callback_outbox SET state='DEAD' WHERE tenant_id <=> ? AND LEFT(job_key,9)='delivery_'
                    AND state='PENDING' AND delivery_count>=10 AND next_attempt_at<=CURRENT_TIMESTAMP
                    """, tenant);
            var events = jdbc.queryForList("""
                    SELECT o.id,o.job_key,o.instance_id,o.attempt,o.token_cipher FROM example_callback_outbox o
                    JOIN example_remote_job j ON j.tenant_id <=> o.tenant_id AND j.job_key=o.job_key
                    WHERE o.tenant_id <=> ? AND LEFT(o.job_key,9)='delivery_' AND o.state='PENDING'
                    AND o.delivery_count<10 AND o.next_attempt_at<=CURRENT_TIMESTAMP AND j.phase IN ('SUCCESS','FAILED','CANCELLED')
                    ORDER BY o.id LIMIT 1 FOR UPDATE SKIP LOCKED
                    """, tenant);
            if (events.isEmpty()) return null;
            var event = events.getFirst();
            jdbc.update("UPDATE example_callback_outbox SET delivery_count=delivery_count+1,next_attempt_at=DATE_ADD(CURRENT_TIMESTAMP,INTERVAL 60 SECOND) WHERE id=? AND tenant_id <=> ?",
                    event.get("id"), tenant);
            return event;
        });
    }
    public void finishCallback(Long tenant, long id, boolean acknowledged) {
        jdbc.update("""
                UPDATE example_callback_outbox SET state=CASE WHEN ? THEN 'ACKNOWLEDGED' WHEN delivery_count>=10 THEN 'DEAD' ELSE 'PENDING' END,
                next_attempt_at=DATE_ADD(CURRENT_TIMESTAMP,INTERVAL 5 SECOND)
                WHERE tenant_id <=> ? AND id=? AND LEFT(job_key,9)='delivery_' AND state='PENDING'
                """, acknowledged, tenant, id);
    }
    public com.tiny.platform.infrastructure.scheduling.service.JobHandler.Observation query(Long tenant, long instance, int attempt) {
        String key = jobKey(instance, attempt);
        var rows = jdbc.queryForList("SELECT phase,result_json,error_code FROM example_remote_job WHERE tenant_id <=> ? AND job_key=?", tenant, key);
        if (rows.size() != 1) throw new SecurityException("Delivery job unavailable");
        var row = rows.getFirst();
        return new com.tiny.platform.infrastructure.scheduling.service.JobHandler.Observation(
                com.tiny.platform.infrastructure.scheduling.service.JobHandler.Phase.valueOf((String) row.get("phase")), key,
                row.get("result_json") == null ? null : json.readValue((String) row.get("result_json"), java.util.Map.class), (String) row.get("error_code"));
    }
    public void execute(Long tenant, long instance, int attempt) {
        String key = jobKey(instance, attempt);
        if (jdbc.update("UPDATE example_remote_job SET phase='RUNNING',owner_id=? WHERE tenant_id <=> ? AND job_key=? AND phase='ACCEPTED'", owner, tenant, key) != 1) return;
        try {
            transactions.executeWithoutResult(tx -> {
                String request = jdbc.queryForObject("SELECT request_json FROM example_remote_job WHERE tenant_id <=> ? AND job_key=? AND owner_id=? AND phase='RUNNING'",
                        String.class, tenant, key, owner);
                var upload = json.readValue(request, ExampleReceiptHttp.Upload.class);
                // receive joins this datasource transaction: receipt, rows and SUCCESS commit atomically.
                var receipt = receive(new DatasetIdentity(tenant, upload.dataset()), upload.kind(), upload.content(), upload.manifest());
                jdbc.update("UPDATE example_remote_job SET phase='SUCCESS',result_json=? WHERE tenant_id <=> ? AND job_key=? AND owner_id=? AND phase='RUNNING'",
                        json.writeValueAsString(receipt), tenant, key, owner);
            });
        } catch (IllegalArgumentException | SecurityException rejected) {
            jdbc.update("UPDATE example_remote_job SET phase='FAILED',error_code='DELIVERY_REJECTED' WHERE tenant_id <=> ? AND job_key=? AND owner_id=? AND phase='RUNNING'", tenant, key, owner);
        }
        // Unknown database failures preserve RUNNING; do not steal or launch an unconfirmed job.
    }
    private static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }
}
