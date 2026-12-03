package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.core.oauth.security.RecentAuthenticationFacts;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RoleApprovalDeadlineTest {
    private static final Instant NOW = Instant.parse("2026-11-16T17:02:11Z");
    private static final Scope SCOPE = new Scope(ScopeKind.PLATFORM, "platform");
    private static final String ACTION = "platform:role-assignment:propose";
    private static final String RESOURCE = "role-assignment-request";
    private static final Attribute TOTP = new Attribute(Namespace.ENVIRONMENT, "totpRecency");

    private Grant grant(String id, Instant until) {
        return new Grant(id, id, "1481", SCOPE, ACTION, RESOURCE, new Constant(true), NOW.minusSeconds(60), until);
    }
    private Instant deadline(RecentAuthenticationFacts.Evidence evidence, List<Grant> grants, List<Policy> policies) {
        return JdbcPlatformRoleApprovalExecutor.freshnessExpiry(NOW, evidence, "1481", ACTION, RESOURCE,
            grants, new PolicyRelease(1, policies, List.of()));
    }
    @Test void passwordOnlyRequestCanFinishAfterOneSecondWhileOriginalSourceRemainsValid() {
        Instant until = NOW.plusSeconds(1200);
        var result = deadline(new RecentAuthenticationFacts.Evidence(RecentAuthenticationFacts.State.UNKNOWN, null, null),
            List.of(grant("source", until)), List.of());
        assertEquals(until, result);
        assertTrue(NOW.plusMillis(3577).isBefore(result));
        assertFalse(until.isBefore(result));
    }
    @Test void unrelatedRecentTotpDoesNotShortenTransaction() {
        Instant until = NOW.plusSeconds(1200);
        assertEquals(until, deadline(new RecentAuthenticationFacts.Evidence(RecentAuthenticationFacts.State.RECENT,
            NOW.minusSeconds(299), NOW.plusSeconds(1)), List.of(grant("source", until)), List.of()));
    }
    @Test void applicableAuthenticationConditionRetainsItsRealExpiry() {
        var policy = new Policy("requires-recent", SCOPE, ACTION, RESOURCE, Effect.ALLOW,
            new Equal(TOTP, new Text("RECENT")), Set.of());
        assertEquals(NOW.plusSeconds(1), deadline(new RecentAuthenticationFacts.Evidence(RecentAuthenticationFacts.State.RECENT,
            NOW.minusSeconds(299), NOW.plusSeconds(1)), List.of(grant("source", NOW.plusSeconds(1200))), List.of(policy)));
    }
    @Test void earliestSourceExpiryAndMissingSourceRemainFailClosed() {
        var unknown = new RecentAuthenticationFacts.Evidence(RecentAuthenticationFacts.State.UNKNOWN, null, null);
        assertEquals(NOW.plusSeconds(2), deadline(unknown,
            List.of(grant("long", NOW.plusSeconds(1200)), grant("short", NOW.plusSeconds(2))), List.of()));
        assertEquals(NOW, deadline(unknown, List.of(), List.of()));
    }
}
