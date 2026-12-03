package com.tiny.platform.accesscontrol.domain.pbac;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import static org.junit.jupiter.api.Assertions.*;

class PolicyBatchDecisionTest {
    private static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");
    private static final Scope TENANT = new Scope(ScopeKind.TENANT, "1");
    private static final Attribute OWNER = new Attribute(Namespace.RESOURCE, "owner");
    private final PolicyDecisionPoint pdp = new PolicyDecisionPoint();
    private final List<Grant> grants = List.of(new Grant("read", "source", "alice", TENANT,
        "example:record:read", "record", new Equal(OWNER, new Text("alice")), NOW.minusSeconds(1), NOW.plusSeconds(30)));
    private final List<Policy> policies = List.of(new Policy("allow", TENANT, "example:record:read", "record",
        Effect.ALLOW, new Constant(true), Set.of()));

    @Test void batchIsExactlyTheObjectKernelIncludingUnknownAndCrossTenantRows() {
        var requests = List.of(request(TENANT, Map.of(OWNER, new Text("alice"))), request(TENANT, Map.of()),
            request(new Scope(ScopeKind.TENANT, "2"), Map.of(OWNER, new Text("alice"))));
        var batch = pdp.evaluateBatch(requests, grants, policies, List.of(), Set.of());
        assertEquals(requests.stream().map(r -> pdp.evaluate(r, grants, policies, List.of(), Set.of())).toList(), batch);
        assertEquals(List.of(Outcome.ALLOW, Outcome.INDETERMINATE, Outcome.DENY), batch.stream().map(Decision::outcome).toList());
    }
    @Test void snapshotsAndBatchSizeCannotBeMixedOrUnbounded() {
        var request = request(TENANT, Map.of());
        var other = new Request("bob", TENANT, TENANT, request.action(), request.resourceType(), true, Map.of(), NOW);
        assertThrows(IllegalArgumentException.class, () -> pdp.evaluateBatch(List.of(request, other), grants, policies, List.of(), Set.of()));
        assertThrows(IllegalArgumentException.class, () -> pdp.evaluateBatch(java.util.Collections.nCopies(201, request), grants, policies, List.of(), Set.of()));
        var changedEnvironment = request(TENANT, Map.of(new Attribute(Namespace.ENVIRONMENT, "mfa"), new Flag(true)));
        assertThrows(IllegalArgumentException.class, () -> pdp.evaluateBatch(List.of(request, changedEnvironment), grants, policies, List.of(), Set.of()));
        assertEquals(List.of(), pdp.evaluateBatch(List.of(), grants, policies, List.of(), Set.of()));
    }
    private Request request(Scope scope, Map<Attribute, Value> facts) {
        return new Request("alice", TENANT, scope, "example:record:read", "record", true, facts, NOW);
    }
}
