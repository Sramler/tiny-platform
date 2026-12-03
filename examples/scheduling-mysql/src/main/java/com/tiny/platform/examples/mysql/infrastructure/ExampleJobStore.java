package com.tiny.platform.examples.mysql.infrastructure;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Durable attempt ledger. No expired-lease stealing: an unknown owner is not proof of termination. */
public final class ExampleJobStore {
    public enum Operation { PREPARE, INCREMENT, FULL }
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ExampleStore business;
    private final ObjectMapper json = new ObjectMapper();
    private final String owner = UUID.randomUUID().toString();

    public ExampleJobStore(DataSource source) {
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(30);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.setTimeout(60);
        business = new ExampleStore(source);
    }

    public static String key(long instance, int attempt) {
        if (instance <= 0 || attempt < 1) throw new IllegalArgumentException("Invalid execution identity");
        return "job_" + instance + "_" + attempt;
    }

    public JobHandler.Observation accept(DatasetIdentity scope, String key, Operation operation) {
        return accept(scope, key, operation, null, null, 0, 0, null, null);
    }

    public JobHandler.Observation accept(DatasetIdentity scope, String key, Operation operation, String token,
            JobHandler.Mode mode, long instance, int attempt, CallbackCipher cipher, String identity) {
        return tx.execute(status -> {
            lockDataset(scope);
            String request = json.writeValueAsString(new java.util.TreeMap<>(Map.of("operation", operation.name(), "dataset", scope.key())));
            String hash;
            try {
                hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(request.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
            jdbc.update("""
                    INSERT INTO `example_remote_job`
                    (`tenant_id`,`dataset_key`,`job_key`,`operation_key`,`request_hash`,`phase`,`request_json`)
                    VALUES (?,?,?,?,?,'ACCEPTED',?) ON DUPLICATE KEY UPDATE `id`=`id`
                    """, scope.tenantId(), scope.key(), key, key, hash, request);
            var row = row(scope.tenantId(), key);
            if (!hash.equals(row.get("request_hash"))) throw new IllegalArgumentException("Execution payload conflict");
            if (token != null) {
                jdbc.update("""
                        INSERT INTO `example_callback_outbox`
                        (`tenant_id`,`dataset_key`,`job_key`,`event_key`,`state`,`payload`,`instance_id`,`attempt`,`transport`,`token_cipher`,`next_attempt_at`)
                        VALUES (?,?,?,?,'PENDING','{}',?,?,?,?,CURRENT_TIMESTAMP)
                        ON DUPLICATE KEY UPDATE `id`=`id`
                        """, scope.tenantId(), scope.key(), key, key, instance, attempt, mode.name(), cipher.encrypt(token, identity));
                var binding = jdbc.queryForMap("""
                        SELECT `token_cipher`,`transport` FROM `example_callback_outbox`
                        WHERE `tenant_id` <=> ? AND `dataset_key`=? AND `event_key`=?
                        """, scope.tenantId(), scope.key(), key);
                if (!token.equals(cipher.decrypt((String) binding.get("token_cipher"), identity)) || !mode.name().equals(binding.get("transport")))
                    throw new IllegalArgumentException("Callback binding conflict");
            }
            return observation(row);
        });
    }

    /** Claim only terminal immutable observations; acceptance and intent are committed together. */
    public Map<String,Object> claimCallback(Long tenant) {
        return tx.execute(status -> {
            jdbc.update("""
                    UPDATE `example_callback_outbox` SET `state`='DEAD'
                    WHERE `tenant_id` <=> ? AND LEFT(`job_key`,4)='job_' AND `state`='PENDING' AND `delivery_count`>=10
                      AND `next_attempt_at`<=CURRENT_TIMESTAMP
                    """, tenant);
            var rows = jdbc.queryForList("""
                    SELECT o.`id`,o.`job_key`,o.`instance_id`,o.`attempt`,o.`transport`,o.`token_cipher`
                    FROM `example_callback_outbox` o JOIN `example_remote_job` j
                      ON j.`tenant_id` <=> o.`tenant_id` AND j.`job_key`=o.`job_key`
                    WHERE o.`tenant_id` <=> ? AND LEFT(o.`job_key`,4)='job_' AND o.`state`='PENDING' AND o.`next_attempt_at`<=CURRENT_TIMESTAMP
                      AND o.`delivery_count`<10
                      AND j.`phase` IN ('SUCCESS','FAILED','CANCELLED') AND o.`token_cipher` IS NOT NULL
                    ORDER BY o.`id` LIMIT 1 FOR UPDATE SKIP LOCKED
                    """, tenant);
            if (rows.isEmpty()) return null;
            var row = rows.getFirst();
            jdbc.update("""
                    UPDATE `example_callback_outbox` SET `next_attempt_at`=DATE_ADD(CURRENT_TIMESTAMP,INTERVAL 60 SECOND),
                    `delivery_count`=`delivery_count`+1 WHERE `tenant_id` <=> ? AND `id`=?
                    """, tenant, row.get("id"));
            return row;
        });
    }

    public void finishCallback(Long tenant, long id, boolean acknowledged) {
        jdbc.update("""
                UPDATE `example_callback_outbox` SET `state`=CASE WHEN ? THEN 'ACKNOWLEDGED'
                  WHEN `delivery_count`>=10 THEN 'DEAD' ELSE 'PENDING' END,
                  `next_attempt_at`=DATE_ADD(CURRENT_TIMESTAMP,INTERVAL 5 SECOND)
                WHERE `tenant_id` <=> ? AND `id`=? AND `state`='PENDING'
                """, acknowledged, tenant, id);
    }

    public JobHandler.Observation query(Long tenant, String key) {
        return observation(row(tenant, key));
    }

    public void execute(Long tenant, String key) {
        // Claim commits before the business transaction, making RUNNING observable.
        int claimed = jdbc.update("""
                UPDATE `example_remote_job` SET `phase`='RUNNING',`owner_id`=?
                WHERE `tenant_id` <=> ? AND `job_key`=? AND `phase`='ACCEPTED'
                """, owner, tenant, key);
        if (claimed == 0) return;
        try {
            tx.executeWithoutResult(status -> {
                var initial = row(tenant, key);
                DatasetIdentity scope = new DatasetIdentity(tenant, (String) initial.get("dataset_key"));
                lockDataset(scope);
                var locked = jdbc.queryForMap("""
                        SELECT `phase`,`owner_id`,`request_json` FROM `example_remote_job`
                        WHERE `tenant_id` <=> ? AND `job_key`=? FOR UPDATE
                        """, tenant, key);
                if (!"RUNNING".equals(locked.get("phase")) || !owner.equals(locked.get("owner_id")))
                    throw new IllegalStateException("Owner mismatch");
                var request = json.readTree((String) locked.get("request_json"));
                Map<String, Object> result = switch (Operation.valueOf(request.get("operation").asText())) {
                    case PREPARE -> business.prepare(scope);
                    case INCREMENT -> business.increment(scope);
                    case FULL -> business.full(scope);
                };
                // Side effects and terminal result share one transaction and datasource.
                jdbc.update("""
                        UPDATE `example_remote_job` SET `phase`='SUCCESS',`result_json`=?
                        WHERE `tenant_id` <=> ? AND `job_key`=? AND `owner_id`=? AND `phase`='RUNNING'
                        """, json.writeValueAsString(result), tenant, key, owner);
            });
        } catch (IllegalStateException businessFailure) {
            jdbc.update("""
                    UPDATE `example_remote_job` SET `phase`='FAILED',`error_code`='BUSINESS_PRECONDITION'
                    WHERE `tenant_id` <=> ? AND `job_key`=? AND `owner_id`=? AND `phase`='RUNNING'
                    """, tenant, key, owner);
        }
        // Database/transport failures remain RUNNING/unknown; never fabricate FAILED or rerun an unknown owner.
    }

    private void lockDataset(DatasetIdentity scope) {
        var values = jdbc.queryForList("""
                SELECT `state` FROM `example_dataset` WHERE `tenant_id` <=> ? AND `dataset_key`=? FOR UPDATE
                """, String.class, scope.tenantId(), scope.key());
        if (values.size() != 1 || !"SEALED".equals(values.getFirst())) throw new IllegalStateException("Dataset unavailable");
    }

    private Map<String, Object> row(Long tenant, String key) {
        var rows = jdbc.queryForList("""
                SELECT `dataset_key`,`request_hash`,`request_json`,`phase`,`job_key`,`result_json`,`error_code`
                FROM `example_remote_job` WHERE `tenant_id` <=> ? AND `job_key`=?
                """, tenant, key);
        if (rows.size() != 1) throw new SecurityException("Job unavailable in this scope");
        return rows.getFirst();
    }

    private JobHandler.Observation observation(Map<String, Object> row) {
        Object result = row.get("result_json") == null ? null : json.readValue((String) row.get("result_json"), Map.class);
        return new JobHandler.Observation(JobHandler.Phase.valueOf((String) row.get("phase")),
                (String) row.get("job_key"), result, (String) row.get("error_code"));
    }
}
