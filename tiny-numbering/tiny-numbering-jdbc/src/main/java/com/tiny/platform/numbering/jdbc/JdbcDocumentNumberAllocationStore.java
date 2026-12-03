package com.tiny.platform.numbering.jdbc;

import com.tiny.platform.numbering.api.GeneratedNumber;
import com.tiny.platform.numbering.api.NumberingFacade.Invocation;
import com.tiny.platform.numbering.api.DuplicatePolicy;
import com.tiny.platform.numbering.core.AllocationStatus;
import com.tiny.platform.numbering.core.DocumentNumberAllocationStore;
import com.tiny.platform.numbering.core.DuplicateNumberException;
import com.tiny.platform.numbering.core.ReplacementSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

public class JdbcDocumentNumberAllocationStore implements DocumentNumberAllocationStore {

    private final JdbcClient jdbc;

    public JdbcDocumentNumberAllocationStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<GeneratedNumber> findByRequest(
            String tenantId, String ruleCode, String requestId, String requestFingerprint) {
        return jdbc.sql("""
                        SELECT id, document_number, sequence_value, period_key, partition_key,
                               rule_version, request_fingerprint
                        FROM document_number_allocation
                        WHERE tenant_id = :tenantId AND rule_code = :ruleCode
                          AND request_id = :requestId
                        """)
                .param("tenantId", tenantId).param("ruleCode", ruleCode).param("requestId", requestId)
                .query((rs, rowNum) -> {
                    if (!requestFingerprint.equals(rs.getString("request_fingerprint"))) {
                        throw new IllegalStateException("idempotency request fingerprint conflict");
                    }
                    return map(rs);
                }).optional();
    }

    @Override
    @Transactional
    public GeneratedNumber save(
            String tenantId, String ruleCode, String requestId, String requestFingerprint,
            String businessType, String businessId, GeneratedNumber generated,
            Invocation invocation,
            DuplicatePolicy duplicatePolicy,
            AllocationStatus status, Instant expiresAt, Instant now) {
        try {
            jdbc.sql("""
                            INSERT INTO document_number_allocation
                              (tenant_id, rule_code, rule_version, request_id, request_fingerprint,
                               business_type, business_id, document_number, sequence_value,
                               period_key, partition_key, call_entry, actor_id, correlation_id,
                               node_id, duplicate_policy, status, expires_at, created_at, bound_at)
                            VALUES
                              (:tenantId, :ruleCode, :ruleVersion, :requestId, :fingerprint,
                               :businessType, :businessId, :number, :sequenceValue,
                               :periodKey, :partitionKey, :callEntry, :actorId, :correlationId,
                               :nodeId, :duplicatePolicy, :status, :expiresAt,
                               CURRENT_TIMESTAMP(6), :boundAt)
                            """)
                    .param("tenantId", tenantId).param("ruleCode", ruleCode)
                    .param("ruleVersion", generated.ruleVersion()).param("requestId", requestId)
                    .param("fingerprint", requestFingerprint).param("businessType", businessType)
                    .param("businessId", businessId).param("number", generated.value())
                    .param("sequenceValue", generated.sequence()).param("periodKey", generated.periodKey())
                    .param("partitionKey", generated.partitionKey()).param("status", status.name())
                    .param("callEntry", invocation.entryPoint()).param("actorId", invocation.actorId())
                    .param("correlationId", invocation.correlationId()).param("nodeId", nodeId())
                    .param("duplicatePolicy", duplicatePolicy.name())
                    .param("expiresAt", expiresAt)
                    .param("boundAt", status == AllocationStatus.BOUND ? now : null)
                    .update();
        } catch (DuplicateKeyException exception) {
            var replay = findByRequest(tenantId, ruleCode, requestId, requestFingerprint);
            if (replay.isPresent()) return replay.get();
            throw new DuplicateNumberException("document number or active business already exists", exception);
        }
        GeneratedNumber saved = findByRequest(
                tenantId, ruleCode, requestId, requestFingerprint).orElseThrow();
        insertHistory(tenantId, saved.allocationId(), null, status, requestId,
                requestFingerprint, "allocation created");
        return saved;
    }

    @Override
    @Transactional
    public GeneratedNumber saveManual(
            String tenantId, String ruleCode, String requestId, String requestFingerprint,
            String businessType, String businessId, String number, int ruleVersion,
            String reason, Invocation invocation,
            DuplicatePolicy duplicatePolicy, Instant now) {
        try {
            jdbc.sql("""
                            INSERT INTO document_number_allocation
                              (tenant_id, rule_code, rule_version, request_id, request_fingerprint,
                               business_type, business_id, document_number, sequence_value,
                               period_key, partition_key, source_type, call_entry, actor_id,
                               correlation_id, node_id, duplicate_policy, status,
                               created_at, bound_at)
                            VALUES
                              (:tenantId, :ruleCode, :ruleVersion, :requestId, :fingerprint,
                               :businessType, :businessId, :number, 0,
                               'MANUAL', '', 'MANUAL', :callEntry, :actorId,
                               :correlationId, :nodeId, :duplicatePolicy, 'BOUND', :now, :now)
                            """)
                    .param("tenantId", tenantId).param("ruleCode", ruleCode)
                    .param("ruleVersion", ruleVersion).param("requestId", requestId)
                    .param("fingerprint", requestFingerprint).param("businessType", businessType)
                    .param("businessId", businessId).param("number", number)
                    .param("callEntry", invocation.entryPoint()).param("actorId", invocation.actorId())
                    .param("correlationId", invocation.correlationId()).param("nodeId", nodeId())
                    .param("duplicatePolicy", duplicatePolicy.name())
                    .param("now", now).update();
        } catch (DuplicateKeyException exception) {
            var replay = findByRequest(tenantId, ruleCode, requestId, requestFingerprint);
            if (replay.isPresent()) return replay.get();
            throw new DuplicateNumberException("manual number or active business already exists", exception);
        }
        GeneratedNumber saved = findByRequest(
                tenantId, ruleCode, requestId, requestFingerprint).orElseThrow();
        insertHistory(tenantId, saved.allocationId(), null, AllocationStatus.BOUND,
                requestId, requestFingerprint, "manual number registered: " + reason);
        return saved;
    }

    @Override
    public Optional<GeneratedNumber> findByNumberForBusiness(
            String tenantId, String documentNumber, String businessType, String businessId) {
        return jdbc.sql("""
                        SELECT id, document_number, sequence_value, period_key,
                               partition_key, rule_version
                        FROM document_number_allocation
                        WHERE tenant_id = :tenantId AND document_number = :number
                          AND business_type = :businessType AND business_id = :businessId
                          AND status IN ('RESERVED', 'BOUND')
                        ORDER BY id LIMIT 1
                        """).param("tenantId", tenantId).param("number", documentNumber)
                .param("businessType", businessType).param("businessId", businessId)
                .query((rs, rowNum) -> map(rs)).optional();
    }

    @Override
    @Transactional
    public GeneratedNumber bind(
            String tenantId, long allocationId, String businessType, String businessId,
            String requestId, String requestFingerprint, Instant now) {
        lockAllocation(tenantId, allocationId);
        if (isHistoryReplay(tenantId, allocationId, requestId, requestFingerprint,
                AllocationStatus.BOUND)) {
            return findById(tenantId, allocationId);
        }
        int updated = jdbc.sql("""
                        UPDATE document_number_allocation
                        SET status = 'BOUND', business_type = :businessType,
                            business_id = :businessId, bound_at = :now
                        WHERE tenant_id = :tenantId AND id = :id AND status = 'RESERVED'
                          AND (expires_at IS NULL OR expires_at > :now)
                        """)
                .param("tenantId", tenantId).param("id", allocationId)
                .param("businessType", businessType).param("businessId", businessId)
                .param("now", now).update();
        if (updated != 1) {
            throw new IllegalStateException("reservation is missing, expired, or not bindable");
        }
        insertHistory(tenantId, allocationId, AllocationStatus.RESERVED,
                AllocationStatus.BOUND, requestId, requestFingerprint, "reservation bound");
        return findById(tenantId, allocationId);
    }

    @Override
    @Transactional
    public void transition(
            String tenantId, long allocationId, AllocationStatus expected, AllocationStatus target,
            String reason, String requestId, String requestFingerprint, Instant now) {
        lockAllocation(tenantId, allocationId);
        if (isHistoryReplay(tenantId, allocationId, requestId, requestFingerprint, target)) {
            return;
        }
        int updated = jdbc.sql("""
                        UPDATE document_number_allocation
                        SET status = :target, terminal_reason = :reason, terminal_at = :now
                        WHERE tenant_id = :tenantId AND id = :id AND status = :expected
                        """)
                .param("target", target.name()).param("reason", reason).param("now", now)
                .param("tenantId", tenantId).param("id", allocationId)
                .param("expected", expected.name()).update();
        if (updated != 1) {
            throw new IllegalStateException("allocation state transition conflict");
        }
        insertHistory(tenantId, allocationId, expected, target, requestId, requestFingerprint, reason);
    }

    @Override
    @Transactional
    public int expireDueReservations(String tenantId, Instant now, int batchSize) {
        List<Long> allocationIds = jdbc.sql("""
                        SELECT id
                        FROM document_number_allocation
                        WHERE tenant_id = :tenantId AND status = 'RESERVED'
                          AND expires_at IS NOT NULL AND expires_at <= :now
                        ORDER BY expires_at, id
                        LIMIT :batchSize
                        FOR UPDATE
                        """)
                .param("tenantId", tenantId).param("now", now).param("batchSize", batchSize)
                .query(Long.class).list();
        int expired = 0;
        for (Long allocationId : allocationIds) {
            int updated = jdbc.sql("""
                            UPDATE document_number_allocation
                            SET status = 'EXPIRED', terminal_reason = 'reservation expired',
                                terminal_at = :now
                            WHERE tenant_id = :tenantId AND id = :id AND status = 'RESERVED'
                              AND expires_at IS NOT NULL AND expires_at <= :now
                            """)
                    .param("tenantId", tenantId).param("id", allocationId).param("now", now)
                    .update();
            if (updated == 1) {
                insertHistory(tenantId, allocationId, AllocationStatus.RESERVED,
                        AllocationStatus.EXPIRED, "expire:" + allocationId,
                        sha256("expire:" + allocationId), "reservation expired");
                expired++;
            }
        }
        return expired;
    }

    @Override
    @Transactional
    public Optional<GeneratedNumber> claimReleased(
            String tenantId, String ruleCode, String periodKey, String partitionKey,
            String requestId, String requestFingerprint, String businessType,
            String businessId, Invocation invocation, Instant now) {
        var candidate = jdbc.sql("""
                        SELECT id FROM document_number_allocation
                        WHERE tenant_id = :tenantId AND rule_code = :ruleCode
                          AND period_key = :periodKey AND partition_key = :partitionKey
                          AND status IN ('RELEASED', 'EXPIRED') AND bound_at IS NULL
                        ORDER BY sequence_value, id LIMIT 1 FOR UPDATE SKIP LOCKED
                        """)
                .param("tenantId", tenantId).param("ruleCode", ruleCode)
                .param("periodKey", periodKey).param("partitionKey", partitionKey)
                .query(Long.class).optional();
        if (candidate.isEmpty()) return Optional.empty();
        long allocationId = candidate.get();
        String sourceStatus = jdbc.sql("""
                        SELECT status FROM document_number_allocation
                        WHERE tenant_id = :tenantId AND id = :id
                        """).param("tenantId", tenantId).param("id", allocationId)
                .query(String.class).single();
        int updated = jdbc.sql("""
                        UPDATE document_number_allocation
                        SET request_id = :requestId, request_fingerprint = :fingerprint,
                            business_type = :businessType, business_id = :businessId,
                            status = 'BOUND', bound_at = :now, expires_at = NULL,
                            terminal_at = NULL, terminal_reason = NULL, source_type = 'RECYCLED'
                            , call_entry = :callEntry, actor_id = :actorId,
                              correlation_id = :correlationId, node_id = :nodeId
                        WHERE tenant_id = :tenantId AND id = :id
                          AND status IN ('RELEASED', 'EXPIRED') AND bound_at IS NULL
                        """)
                .param("requestId", requestId).param("fingerprint", requestFingerprint)
                .param("businessType", businessType).param("businessId", businessId)
                .param("callEntry", invocation.entryPoint()).param("actorId", invocation.actorId())
                .param("correlationId", invocation.correlationId()).param("nodeId", nodeId())
                .param("now", now).param("tenantId", tenantId).param("id", allocationId).update();
        if (updated != 1) return Optional.empty();
        insertHistory(tenantId, allocationId, AllocationStatus.valueOf(sourceStatus),
                AllocationStatus.BOUND, requestId, requestFingerprint, "released number recycled");
        return Optional.of(findById(tenantId, allocationId));
    }

    @Override
    public Optional<GeneratedNumber> findReplacementByRequest(
            String tenantId, long originalAllocationId, String requestId,
            String requestFingerprint) {
        return jdbc.sql("""
                        SELECT a.id, a.document_number, a.sequence_value, a.period_key,
                               a.partition_key, a.rule_version, r.request_fingerprint
                        FROM document_number_replacement r
                        JOIN document_number_allocation a
                          ON a.tenant_id = r.tenant_id
                         AND a.id = r.replacement_allocation_id
                        WHERE r.tenant_id = :tenantId
                          AND r.original_allocation_id = :originalAllocationId
                          AND r.request_id = :requestId
                        """)
                .param("tenantId", tenantId).param("originalAllocationId", originalAllocationId)
                .param("requestId", requestId)
                .query((rs, rowNum) -> {
                    if (!requestFingerprint.equals(rs.getString("request_fingerprint"))) {
                        throw new IllegalStateException("idempotency request fingerprint conflict");
                    }
                    return map(rs);
                }).optional();
    }

    @Override
    @Transactional
    public ReplacementSource voidForReplacement(
            String tenantId, long originalAllocationId, String reason, String requestId,
            String requestFingerprint, Instant now) {
        lockAllocation(tenantId, originalAllocationId);
        ReplacementSource source = jdbc.sql("""
                        SELECT business_type, business_id
                        FROM document_number_allocation
                        WHERE tenant_id = :tenantId AND id = :id AND status = 'BOUND'
                        """)
                .param("tenantId", tenantId).param("id", originalAllocationId)
                .query((rs, rowNum) -> new ReplacementSource(
                        rs.getString("business_type"), rs.getString("business_id")))
                .optional()
                .orElseThrow(() -> new IllegalStateException(
                        "original allocation is missing or not replaceable"));
        int updated = jdbc.sql("""
                        UPDATE document_number_allocation
                        SET status = 'VOIDED', terminal_reason = :reason, terminal_at = :now
                        WHERE tenant_id = :tenantId AND id = :id AND status = 'BOUND'
                        """)
                .param("reason", reason).param("now", now).param("tenantId", tenantId)
                .param("id", originalAllocationId).update();
        if (updated != 1) {
            throw new IllegalStateException("original allocation state transition conflict");
        }
        insertHistory(tenantId, originalAllocationId, AllocationStatus.BOUND,
                AllocationStatus.VOIDED, requestId, requestFingerprint, reason);
        return source;
    }

    @Override
    @Transactional
    public void linkReplacement(
            String tenantId, long originalAllocationId, long replacementAllocationId,
            String reason, String requestId, String requestFingerprint, Instant now) {
        jdbc.sql("""
                        INSERT INTO document_number_replacement
                          (tenant_id, original_allocation_id, replacement_allocation_id,
                           request_id, request_fingerprint, reason, created_at)
                        VALUES
                          (:tenantId, :originalAllocationId, :replacementAllocationId,
                           :requestId, :fingerprint, :reason, :now)
                        """)
                .param("tenantId", tenantId).param("originalAllocationId", originalAllocationId)
                .param("replacementAllocationId", replacementAllocationId)
                .param("requestId", requestId).param("fingerprint", requestFingerprint)
                .param("reason", reason).param("now", now).update();
    }

    private GeneratedNumber findById(String tenantId, long allocationId) {
        return jdbc.sql("""
                        SELECT id, document_number, sequence_value, period_key,
                               partition_key, rule_version
                        FROM document_number_allocation
                        WHERE tenant_id = :tenantId AND id = :id
                        """)
                .param("tenantId", tenantId).param("id", allocationId)
                .query((rs, rowNum) -> map(rs)).single();
    }

    private void lockAllocation(String tenantId, long allocationId) {
        jdbc.sql("""
                        SELECT id FROM document_number_allocation
                        WHERE tenant_id = :tenantId AND id = :id
                        FOR UPDATE
                        """)
                .param("tenantId", tenantId).param("id", allocationId)
                .query(Long.class).optional()
                .orElseThrow(() -> new IllegalStateException("allocation not found"));
    }

    private void insertHistory(
            String tenantId, long allocationId, AllocationStatus source, AllocationStatus target,
            String requestId, String requestFingerprint, String reason) {
        jdbc.sql("""
                        INSERT INTO document_number_allocation_history
                          (tenant_id, allocation_id, source_status, target_status,
                           request_id, request_fingerprint, reason, created_at)
                        VALUES
                          (:tenantId, :allocationId, :source, :target,
                           :requestId, :fingerprint, :reason, CURRENT_TIMESTAMP(6))
                        """)
                .param("tenantId", tenantId).param("allocationId", allocationId)
                .param("source", source == null ? null : source.name()).param("target", target.name())
                .param("requestId", requestId).param("fingerprint", requestFingerprint)
                .param("reason", reason).update();
    }

    private boolean isHistoryReplay(
            String tenantId, long allocationId, String requestId, String requestFingerprint,
            AllocationStatus target) {
        return jdbc.sql("""
                        SELECT request_fingerprint, target_status
                        FROM document_number_allocation_history
                        WHERE tenant_id = :tenantId AND allocation_id = :allocationId
                          AND request_id = :requestId
                        """)
                .param("tenantId", tenantId).param("allocationId", allocationId)
                .param("requestId", requestId)
                .query((rs, rowNum) -> {
                    if (!requestFingerprint.equals(rs.getString("request_fingerprint"))
                            || !target.name().equals(rs.getString("target_status"))) {
                        throw new IllegalStateException("idempotency request fingerprint conflict");
                    }
                    return true;
                }).optional().orElse(false);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static GeneratedNumber map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new GeneratedNumber(
                rs.getLong("id"), rs.getString("document_number"), rs.getLong("sequence_value"),
                rs.getString("period_key"), rs.getString("partition_key"), rs.getInt("rule_version"));
    }

    private static String nodeId() {
        String value = System.getenv("HOSTNAME");
        if (value == null || value.isBlank()) value = System.getProperty("tiny.numbering.node-id", "local");
        return value.substring(0, Math.min(value.length(), 128));
    }
}
