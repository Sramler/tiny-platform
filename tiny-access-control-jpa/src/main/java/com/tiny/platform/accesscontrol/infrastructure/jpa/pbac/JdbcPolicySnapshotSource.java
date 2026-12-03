package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.application.pbac.AuthorizationFacts;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Joins the authoritative policy release to trusted business facts, with a bounded validity window.
 * It is not a substitute for transaction fencing or immediate grant/identity revocation checks.
 */
public final class JdbcPolicySnapshotSource implements PbacExecutionService.SnapshotSource {
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final Set<String> capabilities;
    private final Function<PbacExecutionService.Invocation, AuthorizationFacts> facts;
    private final Clock clock;
    private final Duration maxAge;

    public JdbcPolicySnapshotSource(JdbcPolicyReleaseStore releases, OperationRegistry registry,
                                    Set<String> capabilities,
                                    Function<PbacExecutionService.Invocation, AuthorizationFacts> facts,
                                    Clock clock, Duration maxAge) {
        this.releases = Objects.requireNonNull(releases, "releases");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.capabilities = Set.copyOf(capabilities);
        this.facts = Objects.requireNonNull(facts, "facts");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.maxAge = Objects.requireNonNull(maxAge, "maxAge");
        if (maxAge.isNegative() || maxAge.isZero()) { throw new IllegalArgumentException("Positive maxAge required"); }
    }

    @Override
    public PbacExecutionService.Snapshot load(PbacExecutionService.Invocation invocation) {
        registry.requireExecutionPoint(invocation.executionPoint());
        Instant observedAt = clock.instant();
        PolicyRelease release = releases.readActive();
        AuthorizationFacts context = Objects.requireNonNull(facts.apply(invocation), "trusted facts");
        // A release changed while loading facts: reject rather than combine two publication states.
        if (releases.readActive().epoch() != release.epoch()) {
            throw new IllegalStateException("PBAC release changed during fact resolution");
        }
        Instant validUntil = observedAt.plus(maxAge);
        if (context.validUntil().isBefore(validUntil)) { validUntil = context.validUntil(); }
        if (!clock.instant().isBefore(validUntil)) {
            throw new IllegalStateException("PBAC facts expired during resolution");
        }
        return new PbacExecutionService.Snapshot(context.resourceId(), context.request(), context.grants(),
            release.compile(registry, capabilities), release.epoch(), observedAt, validUntil);
    }
}
