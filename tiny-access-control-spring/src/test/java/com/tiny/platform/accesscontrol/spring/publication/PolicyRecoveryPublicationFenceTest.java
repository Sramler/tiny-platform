package com.tiny.platform.accesscontrol.spring.publication;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
class PolicyRecoveryPublicationFenceTest {
    private final Instant now=Instant.parse("2026-10-20T09:00:00Z");
    @Test void acceptsOnlyReviewedCandidateInsideFiniteWindow() {
        assertDoesNotThrow(()->PolicyRecoveryPublicationFence.requireCandidate(8,"a".repeat(64),now,8,"a".repeat(64),now.plusSeconds(60)));
        assertThrows(AccessDeniedException.class,()->PolicyRecoveryPublicationFence.requireCandidate(9,"a".repeat(64),now,8,"a".repeat(64),now.plusSeconds(60)));
        assertThrows(AccessDeniedException.class,()->PolicyRecoveryPublicationFence.requireCandidate(8,"b".repeat(64),now,8,"a".repeat(64),now.plusSeconds(60)));
    }
    @Test void expirationEqualityAndExpiredRecoveryDeny() {
        for(var expires:java.util.List.of(now,now.minusSeconds(1)))
            assertThrows(AccessDeniedException.class,()->PolicyRecoveryPublicationFence.requireCandidate(8,"a".repeat(64),now,8,"a".repeat(64),expires));
    }
}
