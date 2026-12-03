package com.tiny.platform.identityaccess.domain.membership;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Immutable approval evidence for the first membership and its exact cleanup. */
public record TenantMembershipDelegation(
        Intent intent, long proposerId, long approverId, UUID receiptId, Instant approvedAt,
        long operatorMembershipId, long assignmentId, long assignmentGeneration) {

    public record Intent(long tenantId, long operatorId, long targetUserId, Instant expiresAt) {
        public Intent {
            if (tenantId <= 0 || operatorId <= 0 || targetUserId <= 0 || operatorId == targetUserId) {
                throw new IllegalArgumentException("Exact tenant and distinct identities required");
            }
            Objects.requireNonNull(expiresAt);
        }
    }

    public enum Action { JOIN, REMOVE }

    public TenantMembershipDelegation {
        Objects.requireNonNull(intent);
        Objects.requireNonNull(receiptId);
        Objects.requireNonNull(approvedAt);
        if (proposerId <= 0 || approverId <= 0 || proposerId == approverId
                || proposerId == intent.operatorId || approverId == intent.operatorId
                || proposerId == intent.targetUserId || approverId == intent.targetUserId) {
            throw new IllegalArgumentException("Independent proposer and approver required");
        }
        if (!approvedAt.isBefore(intent.expiresAt) || operatorMembershipId <= 0
                || assignmentId <= 0 || assignmentGeneration <= 0) {
            throw new IllegalArgumentException("Unexpired intent and exact issued source required");
        }
    }

    public boolean permits(long tenantId, long actorId, long targetUserId, Action action, Instant now) {
        return action != null && !now.isBefore(approvedAt) && now.isBefore(intent.expiresAt)
                && intent.tenantId == tenantId && intent.operatorId == actorId && intent.targetUserId == targetUserId;
    }

    /** Check the original source tuple, including after expiry. */
    public boolean matchesRevocation(UUID reviewedReceipt, long tenantId, long operatorId,
            long membershipId, long sourceId, long sourceGeneration) {
        return receiptId.equals(reviewedReceipt) && intent.tenantId == tenantId && intent.operatorId == operatorId
                && operatorMembershipId == membershipId && assignmentId == sourceId
                && assignmentGeneration == sourceGeneration;
    }
}
