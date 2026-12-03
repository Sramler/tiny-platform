package com.tiny.platform.identityaccess.domain.membership;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TenantMembershipDelegationTest {
    private final Instant start = Instant.parse("2026-11-19T10:00:00Z");
    private final UUID receipt = UUID.randomUUID();
    private final TenantMembershipDelegation.Intent intent =
            new TenantMembershipDelegation.Intent(3, 31, 32, start.plusSeconds(300));

    @Test
    void rejectedWhenApprovalIsNotIndependentOrIssuanceIsExpired() {
        assertThrows(IllegalArgumentException.class, () -> issue(11, 11, start));
        assertThrows(IllegalArgumentException.class, () -> issue(11, 31, start));
        assertThrows(IllegalArgumentException.class, () -> issue(32, 12, start));
        assertThrows(IllegalArgumentException.class, () -> issue(11, 12, intent.expiresAt()));
    }

    @Test
    void operationRequiresTheExactTenantActorTargetAndTime() {
        var grant = issue(11, 12, start);
        var join = TenantMembershipDelegation.Action.JOIN;
        assertTrue(grant.permits(3, 31, 32, join, start));
        assertTrue(grant.permits(3, 31, 32, TenantMembershipDelegation.Action.REMOVE, start));
        assertFalse(grant.permits(1, 31, 32, join, start));
        assertFalse(grant.permits(3, 32, 32, join, start));
        assertFalse(grant.permits(3, 31, 33, join, start));
        assertFalse(grant.permits(3, 31, 32, join, start.minusNanos(1)));
        assertFalse(grant.permits(3, 31, 32, join, intent.expiresAt()));
    }

    @Test
    void exactRevocationDoesNotMatchSubsequentRegrant() {
        var grant = issue(11, 12, start);
        assertTrue(grant.matchesRevocation(receipt, 3, 31, 41, 51, 1));
        assertFalse(grant.matchesRevocation(receipt, 3, 31, 41, 51, 2));
        assertFalse(grant.matchesRevocation(receipt, 3, 31, 41, 52, 1));
        assertFalse(grant.matchesRevocation(UUID.randomUUID(), 3, 31, 41, 51, 1));
    }

    private TenantMembershipDelegation issue(long proposer, long approver, Instant at) {
        return new TenantMembershipDelegation(intent, proposer, approver, receipt, at, 41, 51, 1);
    }
}
