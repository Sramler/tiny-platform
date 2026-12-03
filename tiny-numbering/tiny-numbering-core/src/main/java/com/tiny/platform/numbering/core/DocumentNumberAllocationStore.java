package com.tiny.platform.numbering.core;

import com.tiny.platform.numbering.api.GeneratedNumber;
import com.tiny.platform.numbering.api.NumberingFacade.Invocation;
import com.tiny.platform.numbering.api.DuplicatePolicy;

import java.util.Optional;

public interface DocumentNumberAllocationStore {

    Optional<GeneratedNumber> findByRequest(
            String tenantId,
            String ruleCode,
            String requestId,
            String requestFingerprint);

    GeneratedNumber save(
            String tenantId,
            String ruleCode,
            String requestId,
            String requestFingerprint,
            String businessType,
            String businessId,
            GeneratedNumber generated,
            Invocation invocation,
            DuplicatePolicy duplicatePolicy,
            AllocationStatus status,
            java.time.Instant expiresAt,
            java.time.Instant now);

    default GeneratedNumber saveManual(
            String tenantId, String ruleCode, String requestId, String requestFingerprint,
            String businessType, String businessId, String number, int ruleVersion,
            String reason, Invocation invocation,
            DuplicatePolicy duplicatePolicy, java.time.Instant now) {
        throw new UnsupportedOperationException("manual numbering is not configured");
    }

    default Optional<GeneratedNumber> findByNumberForBusiness(
            String tenantId, String documentNumber, String businessType, String businessId) {
        return Optional.empty();
    }

    GeneratedNumber bind(
            String tenantId,
            long allocationId,
            String businessType,
            String businessId,
            String requestId,
            String requestFingerprint,
            java.time.Instant now);

    void transition(
            String tenantId,
            long allocationId,
            AllocationStatus expected,
            AllocationStatus target,
            String reason,
            String requestId,
            String requestFingerprint,
            java.time.Instant now);

    int expireDueReservations(
            String tenantId,
            java.time.Instant now,
            int batchSize);

    default Optional<GeneratedNumber> claimReleased(
            String tenantId, String ruleCode, String periodKey, String partitionKey,
            String requestId, String requestFingerprint, String businessType,
            String businessId, Invocation invocation, java.time.Instant now) {
        return Optional.empty();
    }

    Optional<GeneratedNumber> findReplacementByRequest(
            String tenantId,
            long originalAllocationId,
            String requestId,
            String requestFingerprint);

    ReplacementSource voidForReplacement(
            String tenantId,
            long originalAllocationId,
            String reason,
            String requestId,
            String requestFingerprint,
            java.time.Instant now);

    void linkReplacement(
            String tenantId,
            long originalAllocationId,
            long replacementAllocationId,
            String reason,
            String requestId,
            String requestFingerprint,
            java.time.Instant now);
}
