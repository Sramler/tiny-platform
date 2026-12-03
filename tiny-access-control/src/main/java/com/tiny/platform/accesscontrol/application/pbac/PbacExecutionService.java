package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Attribute;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Namespace;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Text;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Value;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Decision;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Grant;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Request;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Scope;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Application PEP. No old authority fallback, caller-supplied identity, or cached allow decision. */
public final class PbacExecutionService {
    /** Current authority supplied by a trusted, transaction-fenced adapter, never a request DTO. */
    public record Authority(String subjectId, Scope scope, boolean enabled, List<Grant> grants,
                            PolicyBundle bundle, long activeEpoch, Instant validUntil,
                            Map<Attribute, Instant> factDeadlines) {
        public Authority {
            requireText(subjectId); Objects.requireNonNull(scope); Objects.requireNonNull(bundle);
            grants=List.copyOf(grants); factDeadlines=Map.copyOf(factDeadlines);
            Objects.requireNonNull(validUntil);
            if(activeEpoch<1)throw new IllegalArgumentException("Current authority version required");
        }
    }
    public record Target(String resourceId, Map<Attribute, Value> facts) {
        public Target { requireText(resourceId); facts=Map.copyOf(facts); }
    }
    @FunctionalInterface public interface AuthoritySource { Authority load(Invocation invocation); }
    @FunctionalInterface public interface TargetSource { Target load(Invocation invocation, Authority authority); }

    /** One object entry: derive action/type/time from authoritative inputs and retain every final PEP check.
     * Both ports are invoked again after an external precondition; no decision or principal is cached.
     * The caller still owns object locking, source fencing and commit-time revocation checks.
     */
    public static PbacExecutionService forObjects(OperationRegistry registry, AuthoritySource authorities,
            TargetSource targets, Clock clock, Consumer<AuditRecord> audit, Map<String,Consumer<Invocation>> preconditions,
            Consumer<Instant> commitFence) {
        Objects.requireNonNull(authorities); Objects.requireNonNull(targets); Objects.requireNonNull(commitFence);
        return new PbacExecutionService(registry, invocation -> {
            var authority=Objects.requireNonNull(authorities.load(invocation));
            var target=Objects.requireNonNull(targets.load(invocation,authority));
            if(!target.resourceId().equals(invocation.resourceId()))throw new IllegalArgumentException("Object identity mismatch");
            var operation=registry.requireExecutionPoint(invocation.executionPoint());
            var facts=new java.util.HashMap<>(target.facts());
            var subject=new Attribute(
                Namespace.SUBJECT,"id");
            var identity=new Text(authority.subjectId());
            if(facts.containsKey(subject)&&!identity.equals(facts.get(subject)))throw new IllegalArgumentException("Object facts cannot override subject");
            facts.put(subject,identity);
            var now=clock.instant();
            var request=new Request(authority.subjectId(),authority.scope(),authority.scope(),operation.action(),
                operation.resourceType(),authority.enabled(),facts,now);
            var until=authority.factDeadlines().isEmpty() ? authority.validUntil() : PolicyFactDependencies.constrainDeadline(request,authority.grants(),authority.bundle(),
                authority.factDeadlines(),authority.validUntil());
            if (!now.isBefore(until)) {
                var decision = denied("AUTHORIZATION_SNAPSHOT_STALE");
                audit.accept(new AuditRecord(invocation, authority.subjectId(), authority.scope(), decision,
                    authority.bundle().epoch(), now));
                throw new AuthorizationRejected(decision);
            }
            commitFence.accept(until);
            return new Snapshot(target.resourceId(),request,authority.grants(),authority.bundle(),authority.activeEpoch(),now,until);
        },clock,audit,preconditions);
    }
    /** Code-owned execution point plus resource identity; principal/scope/facts come from the trusted port. */
    public record Invocation(String executionPoint, String resourceId) {
        public Invocation {
            requireText(executionPoint); requireText(resourceId);
        }
    }

    /**
     * Complete snapshot from a trusted adapter, including the platform-owned policy portion.
     * activeEpoch must come from authority, not a client or the cached bundle itself.
     * The adapter must resolve resourceId and request facts from the same resource.
     */
    public record Snapshot(String resourceId, Request request, List<Grant> grants, PolicyBundle bundle,
                           long activeEpoch, Instant observedAt, Instant validUntil) {
        public Snapshot {
            requireText(resourceId); Objects.requireNonNull(request, "request");
            grants = List.copyOf(grants); Objects.requireNonNull(bundle, "bundle");
            Objects.requireNonNull(observedAt, "observedAt");
            Objects.requireNonNull(validUntil, "validUntil");
            if (activeEpoch < 1 || !observedAt.isBefore(validUntil)) {
                throw new IllegalArgumentException("Invalid snapshot freshness contract");
            }
        }
    }

    @FunctionalInterface
    public interface SnapshotSource {
        /** Resolve current authenticated principal and trusted facts; failure must throw, never fall back. */
        Snapshot load(Invocation invocation);
    }

    public record AuditRecord(Invocation invocation, String subjectId, Scope scope, Decision decision,
                              long policyEpoch, Instant at) {}

    public static final class AuthorizationRejected extends RuntimeException {
        private final Decision decision;
        public AuthorizationRejected(Decision decision) {
            super(decision.reason());
            this.decision = decision;
        }
        public Decision decision() { return decision; }
    }

    private final OperationRegistry registry;
    private final SnapshotSource source;
    private final Clock clock;
    private final Consumer<AuditRecord> audit;
    private final Map<String, Consumer<Invocation>> preconditions;
    private final PolicyDecisionPoint evaluator = new PolicyDecisionPoint();

    /**
     * preconditions are trusted synchronous gates (e.g. a required approval check), not post-processing
     * obligations. Field masking/query/write transformations require a dedicated executor and must not
     * be registered here. Audit/precondition failure propagates before the business callback.
     */
    public PbacExecutionService(OperationRegistry registry, SnapshotSource source, Clock clock,
                                Consumer<AuditRecord> audit,
                                Map<String, Consumer<Invocation>> preconditions) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.source = Objects.requireNonNull(source, "source");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.preconditions = Map.copyOf(preconditions);
        this.preconditions.keySet().forEach(PbacExecutionService::requireText);
    }

    /**
     * The callback is invoked only after final authorization and preconditions. The owning application
     * must bind this to its actual operation/resource and enforce transaction ordering or fencing for
     * commit-time revocation. This method alone promises no distributed commit linearizability.
     */
    public <T> T execute(Invocation invocation, Supplier<T> operation) {
        Objects.requireNonNull(invocation, "invocation"); Objects.requireNonNull(operation, "operation");
        String configurationVersion = registry.configurationVersion();
        OperationRegistry.Operation metadata = registry.requireExecutionPoint(invocation.executionPoint());
        Snapshot snapshot = Objects.requireNonNull(source.load(invocation), "snapshot");
        Decision decision = decide(invocation, metadata, snapshot);
        if (decision.outcome() != Outcome.ALLOW) {
            audit.accept(new AuditRecord(invocation, snapshot.request().subjectId(), snapshot.request().subjectScope(),
                decision, snapshot.bundle().epoch(), clock.instant()));
            throw new AuthorizationRejected(decision);
        }
        for (String id : decision.obligations().stream().sorted().toList()) {
            preconditions.get(id).accept(invocation);
        }
        // A completed step-up/approval is not an authorization token. Reload current authority
        // after the external gate; identity changes or newly introduced obligations require a retry.
        Set<String> completed = decision.obligations();
        boolean identityChanged = false;
        if (!completed.isEmpty()) {
            Snapshot refreshed = Objects.requireNonNull(source.load(invocation), "snapshot");
            identityChanged = !snapshot.request().subjectId().equals(refreshed.request().subjectId())
                || !snapshot.request().subjectScope().equals(refreshed.request().subjectScope());
            snapshot = refreshed;
        }
        decision = identityChanged ? denied("SUBJECT_CHANGED_DURING_PRECONDITION")
            : decide(invocation, metadata, snapshot);
        if (decision.outcome() == Outcome.ALLOW && !completed.containsAll(decision.obligations())) {
            decision = denied("OBLIGATIONS_CHANGED_DURING_PRECONDITION");
        }
        audit.accept(new AuditRecord(invocation, snapshot.request().subjectId(), snapshot.request().subjectScope(),
                decision, snapshot.bundle().epoch(), clock.instant()));
        if (decision.outcome() != Outcome.ALLOW) { throw new AuthorizationRejected(decision); }
        // Audit can also block; recheck time before crossing the business boundary.
        decision = decide(invocation, metadata, snapshot);
        if (!configurationVersion.equals(registry.configurationVersion())) {
            decision = denied("OPERATION_CONFIGURATION_CHANGED");
        }
        if (decision.outcome() != Outcome.ALLOW) {
            audit.accept(new AuditRecord(invocation, snapshot.request().subjectId(), snapshot.request().subjectScope(),
                decision, snapshot.bundle().epoch(), clock.instant()));
            throw new AuthorizationRejected(decision);
        }
        return operation.get();
    }

    /** Read-only form eligibility. Never invokes a verification gate, runs a command or authorizes a later write. */
    public boolean canInitiate(Invocation invocation) {
        var metadata = registry.requireExecutionPoint(invocation.executionPoint());
        var snapshot = Objects.requireNonNull(source.load(invocation), "snapshot");
        return evaluate(invocation, metadata, snapshot, false).outcome() == Outcome.ALLOW;
    }

    private Decision decide(Invocation invocation, OperationRegistry.Operation metadata, Snapshot snapshot) {
        return evaluate(invocation, metadata, snapshot, true);
    }

    private Decision evaluate(Invocation invocation, OperationRegistry.Operation metadata, Snapshot snapshot,
                              boolean verifyOperation) {
        Instant now = clock.instant();
        if (!invocation.resourceId().equals(snapshot.resourceId())
            || !metadata.action().equals(snapshot.request().action())
            || !metadata.resourceType().equals(snapshot.request().resourceType())) {
            return denied("EXECUTION_BINDING_MISMATCH");
        }
        if (snapshot.bundle().epoch() != snapshot.activeEpoch()
            || now.isBefore(snapshot.observedAt()) || !now.isBefore(snapshot.validUntil())) {
            return denied("AUTHORIZATION_SNAPSHOT_STALE");
        }
        try {
            metadata.attributeSchema().validateFacts(snapshot.request().facts());
            for (Grant grant : snapshot.grants()) {
                registry.requireAction(grant.action()).attributeSchema().validate(grant.condition());
                if (grant.authorization() != null) for (var restriction : grant.authorization().allowPolicies())
                    registry.requireAction(grant.action()).attributeSchema().validate(restriction.condition());
            }
        } catch (IllegalArgumentException invalid) {
            return denied("ATTRIBUTE_SCHEMA_MISMATCH");
        }
        Request old = snapshot.request();
        Request current = new Request(old.subjectId(), old.subjectScope(), old.resourceScope(), old.action(),
            old.resourceType(), old.subjectEnabled(), old.facts(), now);
        var policies = snapshot.bundle().candidates(current);
        var dependencies = TrustedRiskDependencies.applicable(current,snapshot.grants(),policies,snapshot.bundle().platformConstraints());
        var risk = TrustedRiskFactsPip.enrich(current,snapshot.validUntil(),dependencies);
        metadata.attributeSchema().validateFacts(risk.request().facts());
        if(!now.isBefore(risk.validUntil()))return denied("TRUSTED_RISK_PHASE_EXPIRED");
        var decision=evaluator.evaluate(risk.request(), snapshot.grants(), policies,
            snapshot.bundle().platformConstraints(), preconditions.keySet());
        if(verifyOperation && decision.outcome()==Outcome.ALLOW)TrustedRiskFactsPip.verifyOperation(risk.request(),risk.validUntil());
        return decision;
    }

    private static Decision denied(String reason) {
        return new Decision(Outcome.DENY, reason, Set.of(), Set.of(), Set.of());
    }
    private static void requireText(String text) {
        if (text == null || text.isBlank() || !text.equals(text.trim())) {
            throw new IllegalArgumentException("Expected nonblank canonical identifier");
        }
    }
}
