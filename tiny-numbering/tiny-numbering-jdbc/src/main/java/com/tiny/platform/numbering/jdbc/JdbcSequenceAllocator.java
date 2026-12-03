package com.tiny.platform.numbering.jdbc;

import com.tiny.platform.numbering.core.SequenceAllocation;
import com.tiny.platform.numbering.core.SequenceAllocator;
import com.tiny.platform.numbering.core.SequenceScope;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;

public final class JdbcSequenceAllocator implements SequenceAllocator {

    private final JdbcClient jdbc;
    private final TransactionTemplate transactionTemplate;

    public JdbcSequenceAllocator(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public SequenceAllocation next(
            SequenceScope scope,
            String requestId,
            long initialValue,
            int step,
            Long maxValue) {
        SequenceAllocation result = transactionTemplate.execute(status -> allocate(
                scope, requestId, initialValue, step, maxValue));
        if (result == null) {
            throw new IllegalStateException("sequence transaction returned no result");
        }
        return result;
    }

    private SequenceAllocation allocate(
            SequenceScope scope,
            String requestId,
            long initialValue,
            int step,
            Long maxValue) {
        var replay = jdbc.sql("""
                        SELECT sequence_value FROM sequence_allocation
                        WHERE tenant_id = :tenantId AND namespace = :namespace
                          AND sequence_key = :sequenceKey AND request_id = :requestId
                        """)
                .params(common(scope))
                .param("requestId", requestId)
                .query(Long.class)
                .optional();
        if (replay.isPresent()) {
            return new SequenceAllocation(replay.get(), true);
        }

        ensureState(scope, initialValue);
        long current = lockCurrent(scope);
        long next = current < initialValue ? initialValue : Math.addExact(current, step);
        if (maxValue != null && next > maxValue) {
            throw new IllegalStateException("sequence exhausted");
        }
        jdbc.sql("""
                        UPDATE sequence_state
                        SET current_value = :nextValue, version = version + 1,
                            updated_at = CURRENT_TIMESTAMP(6)
                        WHERE tenant_id = :tenantId AND namespace = :namespace
                          AND sequence_key = :sequenceKey AND period_key = :periodKey
                          AND partition_key = :partitionKey
                        """)
                .params(scopeParams(scope))
                .param("nextValue", next)
                .update();
        jdbc.sql("""
                        INSERT INTO sequence_allocation
                          (tenant_id, namespace, sequence_key, request_id, sequence_value,
                           period_key, partition_key, created_at)
                        VALUES
                          (:tenantId, :namespace, :sequenceKey, :requestId, :value,
                           :periodKey, :partitionKey, CURRENT_TIMESTAMP(6))
                        """)
                .params(scopeParams(scope))
                .param("requestId", requestId)
                .param("value", next)
                .update();
        return new SequenceAllocation(next, false);
    }

    private void ensureState(SequenceScope scope, long initialValue) {
        try {
            jdbc.sql("""
                            INSERT INTO sequence_state
                              (tenant_id, namespace, sequence_key, period_key, partition_key,
                               current_value, version, created_at, updated_at)
                            VALUES
                              (:tenantId, :namespace, :sequenceKey, :periodKey, :partitionKey,
                               :beforeInitial, 0, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
                            """)
                    .params(scopeParams(scope))
                    .param("beforeInitial", initialValue - 1)
                    .update();
        } catch (DuplicateKeyException ignored) {
            // Another node initialized the same sequence scope first.
        }
    }

    private long lockCurrent(SequenceScope scope) {
        return jdbc.sql("""
                        SELECT current_value FROM sequence_state
                        WHERE tenant_id = :tenantId AND namespace = :namespace
                          AND sequence_key = :sequenceKey AND period_key = :periodKey
                          AND partition_key = :partitionKey
                        FOR UPDATE
                        """)
                .params(scopeParams(scope))
                .query(Long.class)
                .single();
    }

    private static Map<String, Object> common(SequenceScope scope) {
        return Map.of(
                "tenantId", scope.tenantId(),
                "namespace", scope.namespace(),
                "sequenceKey", scope.sequenceKey());
    }

    private static Map<String, Object> scopeParams(SequenceScope scope) {
        return Map.of(
                "tenantId", scope.tenantId(),
                "namespace", scope.namespace(),
                "sequenceKey", scope.sequenceKey(),
                "periodKey", scope.periodKey(),
                "partitionKey", scope.partitionKey());
    }
}
