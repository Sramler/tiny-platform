package com.tiny.platform.examples.mysql.infrastructure;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** SQL adapter for the synthetic business. All writes lock the scoped dataset first. */
public final class ExampleStore {
    public enum Fixture { CHANGED, UNCHANGED, EMPTY }
    private static final List<String> OWNED_TABLES = List.of(
            "example_received_row", "example_receipt", "example_callback_outbox", "example_remote_job",
            "example_export_increment", "example_export_full", "example_export_batch",
            "example_increment", "example_full", "example_change", "example_business", "example_dataset");
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    public ExampleStore(DataSource source) {
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(30);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.setTimeout(60);
    }

    public void seed(DatasetIdentity scope) {
        seed(scope, Fixture.CHANGED);
    }

    public void seed(DatasetIdentity scope, Fixture fixture) {
        java.util.Objects.requireNonNull(fixture, "fixture");
        transaction.executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO `example_dataset` (`tenant_id`,`dataset_key`,`business_date`,`previous_date`,`revision`,`state`)
                    VALUES (?,?,'2099-09-11','2099-09-10',1,'SEALED')
                    """, scope.tenantId(), scope.key());
            if (fixture == Fixture.EMPTY) {
                return;
            }
            List<Object[]> baseline = new ArrayList<>();
            for (int id = 1; id <= 100; id++) {
                baseline.add(new Object[]{scope.tenantId(), scope.key(), id, 1000, text(id)});
            }
            jdbc.batchUpdate("""
                    INSERT INTO `example_business` (`tenant_id`,`dataset_key`,`business_id`,`amount_cent`,`text_value`)
                    VALUES (?,?,?,?,?)
                    """, baseline);
            if (fixture == Fixture.UNCHANGED) {
                return;
            }
            List<Object[]> events = new ArrayList<>();
            for (int id = 1; id <= 10; id++) {
                addEvent(events, scope, id, "UPDATE", 1500);
            }
            for (int id = 11; id <= 15; id++) {
                addEvent(events, scope, id, "DELETE", 1000);
            }
            for (int id = 101; id <= 105; id++) {
                addEvent(events, scope, id, "INSERT", 2000);
            }
            for (int id = 201; id <= 202; id++) {
                addEvent(events, scope, id, "INSERT", 1000);
                addEvent(events, scope, id, "DELETE", 1000);
            }
            jdbc.batchUpdate("""
                    INSERT INTO `example_change`
                    (`tenant_id`,`dataset_key`,`sequence_no`,`business_id`,`operation`,`amount_cent`,`text_value`)
                    VALUES (?,?,?,?,?,?,?)
                    """, events);
        });
    }

    private static String text(int id) {
        return id == 1 ? "中文\u0001换行\n反斜杠\\N" : id == 2 ? null : "item-" + id;
    }

    private static void addEvent(List<Object[]> events, DatasetIdentity scope, int id, String operation, int amount) {
        events.add(new Object[]{scope.tenantId(), scope.key(), events.size() + 1, id, operation, amount, text(id)});
    }

    private void lock(DatasetIdentity scope) {
        List<String> states = jdbc.queryForList("""
                SELECT `state` FROM `example_dataset` WHERE `tenant_id` <=> ? AND `dataset_key`=? FOR UPDATE
                """, String.class, scope.tenantId(), scope.key());
        if (states.size() != 1 || !"SEALED".equals(states.getFirst())) {
            throw new IllegalStateException("Dataset missing, wrong scope or not sealed");
        }
    }

    public Map<String, Object> prepare(DatasetIdentity scope) {
        return transaction.execute(tx -> {
            lock(scope);
            for (String kind : List.of("INCREMENT", "FULL")) {
                jdbc.update("""
                        INSERT INTO `example_export_batch` (`tenant_id`,`dataset_key`,`batch_key`,`revision`,`kind`,`state`)
                        VALUES (?,?,?,1,?,'PREPARED') ON DUPLICATE KEY UPDATE `id`=`id`
                        """, scope.tenantId(), scope.key(), scope.key(), kind);
            }
            return Map.of("batchId", scope.key(), "sourceRevision", 1,
                    "baselineRows", count("example_business", scope), "sourceEvents", count("example_change", scope));
        });
    }

    public Map<String, Object> increment(DatasetIdentity scope) {
        return transaction.execute(tx -> {
            lock(scope);
            requireBatch(scope, "INCREMENT");
            jdbc.update("""
                    INSERT INTO `example_increment`
                      (`tenant_id`,`dataset_key`,`batch_key`,`business_id`,`amount_cent`,`text_value`,`operation`,`source_sequence`)
                    SELECT e.`tenant_id`,e.`dataset_key`,?,e.`business_id`,e.`amount_cent`,e.`text_value`,
                      CASE WHEN e.`operation`='DELETE' THEN 'DELETE' WHEN b.`id` IS NULL THEN 'INSERT' ELSE 'UPDATE' END,
                      e.`sequence_no`
                    FROM `example_change` e
                    LEFT JOIN `example_business` b ON b.`tenant_id` <=> e.`tenant_id`
                      AND b.`dataset_key`=e.`dataset_key` AND b.`business_id`=e.`business_id`
                    WHERE e.`tenant_id` <=> ? AND e.`dataset_key`=?
                      AND NOT EXISTS (SELECT 1 FROM `example_change` newer WHERE newer.`tenant_id` <=> e.`tenant_id`
                        AND newer.`dataset_key`=e.`dataset_key` AND newer.`business_id`=e.`business_id`
                        AND newer.`sequence_no`>e.`sequence_no`)
                      AND (e.`operation`<>'DELETE' OR b.`id` IS NOT NULL)
                    ON DUPLICATE KEY UPDATE `id`=`example_increment`.`id`
                    """, scope.key(), scope.tenantId(), scope.key());
            jdbc.update("""
                    UPDATE `example_export_batch` SET `state`='SNAPSHOT_READY'
                    WHERE `tenant_id` <=> ? AND `dataset_key`=? AND `kind`='INCREMENT' AND `state`='PREPARED'
                    """, scope.tenantId(), scope.key());
            return Map.of("incrementSnapshotId", scope.key(), "rows", count("example_increment", scope));
        });
    }

    public Map<String, Object> full(DatasetIdentity scope) {
        return transaction.execute(tx -> {
            lock(scope);
            requireBatch(scope, "FULL");
            String incrementState = jdbc.queryForObject("""
                    SELECT `state` FROM `example_export_batch`
                    WHERE `tenant_id` <=> ? AND `dataset_key`=? AND `kind`='INCREMENT'
                    """, String.class, scope.tenantId(), scope.key());
            if ("PREPARED".equals(incrementState)) {
                throw new IllegalStateException("Increment snapshot not ready");
            }
            jdbc.update("""
                    INSERT INTO `example_full`
                      (`tenant_id`,`dataset_key`,`batch_key`,`business_id`,`amount_cent`,`text_value`,`operation`,`source_sequence`)
                    SELECT b.`tenant_id`,b.`dataset_key`,?,b.`business_id`,b.`amount_cent`,b.`text_value`,'FULL',NULL
                    FROM `example_business` b WHERE b.`tenant_id` <=> ? AND b.`dataset_key`=?
                      AND NOT EXISTS (SELECT 1 FROM `example_increment` e WHERE e.`tenant_id` <=> b.`tenant_id`
                        AND e.`dataset_key`=b.`dataset_key` AND e.`business_id`=b.`business_id`)
                    UNION ALL
                    SELECT e.`tenant_id`,e.`dataset_key`,?,e.`business_id`,e.`amount_cent`,e.`text_value`,'FULL',e.`source_sequence`
                    FROM `example_increment` e WHERE e.`tenant_id` <=> ? AND e.`dataset_key`=? AND e.`operation`<>'DELETE'
                    ON DUPLICATE KEY UPDATE `id`=`example_full`.`id`
                    """, scope.key(), scope.tenantId(), scope.key(), scope.key(), scope.tenantId(), scope.key());
            jdbc.update("""
                    UPDATE `example_export_batch` SET `state`='SNAPSHOT_READY'
                    WHERE `tenant_id` <=> ? AND `dataset_key`=? AND `kind`='FULL' AND `state`='PREPARED'
                    """, scope.tenantId(), scope.key());
            Long sum = jdbc.queryForObject("""
                    SELECT COALESCE(SUM(`amount_cent`),0) FROM `example_full` WHERE `tenant_id` <=> ? AND `dataset_key`=?
                    """, Long.class, scope.tenantId(), scope.key());
            return Map.of("fullSnapshotId", scope.key(), "rows", count("example_full", scope), "amountCent", sum);
        });
    }

    private void requireBatch(DatasetIdentity scope, String kind) {
        Integer found = jdbc.queryForObject("""
                SELECT COUNT(*) FROM `example_export_batch` WHERE `tenant_id` <=> ? AND `dataset_key`=? AND `kind`=?
                """, Integer.class, scope.tenantId(), scope.key(), kind);
        if (found == null || found != 1) {
            throw new IllegalStateException("Batch not prepared");
        }
    }

    public long count(String table, DatasetIdentity scope) {
        if (!OWNED_TABLES.contains(table)) {
            throw new IllegalArgumentException("Unknown example table");
        }
        return jdbc.queryForObject("SELECT COUNT(*) FROM `" + table + "` WHERE `tenant_id` <=> ? AND `dataset_key`=?",
                Long.class, scope.tenantId(), scope.key());
    }

    /** Explicit per-dataset teardown; never deletes unknown/in-flight remote jobs. */
    public void cleanup(DatasetIdentity scope) {
        transaction.executeWithoutResult(tx -> {
            lock(scope);
            Long active = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM `example_remote_job` WHERE `tenant_id` <=> ? AND `dataset_key`=?
                    AND `phase` NOT IN ('SUCCESS','FAILED','CANCELLED')
                    """, Long.class, scope.tenantId(), scope.key());
            if (active == null || active != 0) {
                throw new IllegalStateException("Unconfirmed remote work prevents cleanup");
            }
            Long pending = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM `example_callback_outbox` WHERE `tenant_id` <=> ? AND `dataset_key`=? AND `state`<>'ACKNOWLEDGED'
                    """, Long.class, scope.tenantId(), scope.key());
            if (pending == null || pending != 0) throw new IllegalStateException("Unacknowledged callbacks prevent cleanup");
            Long exporting = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM `example_export_batch` WHERE `tenant_id` <=> ? AND `dataset_key`=? AND `state`='EXPORTING'
                    """, Long.class, scope.tenantId(), scope.key());
            if (exporting == null || exporting != 0) throw new IllegalStateException("Unconfirmed export prevents cleanup");
            for (String table : OWNED_TABLES) {
                jdbc.update("DELETE FROM `" + table + "` WHERE `tenant_id` <=> ? AND `dataset_key`=?",
                        scope.tenantId(), scope.key());
            }
        });
    }
}
