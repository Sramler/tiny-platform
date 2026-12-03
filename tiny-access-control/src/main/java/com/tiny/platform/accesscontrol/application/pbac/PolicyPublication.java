package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.time.Instant;
import java.util.*;

/** Trusted publication evidence, never a web request DTO. */
public final class PolicyPublication {
    private PolicyPublication() {}
    public static String PROPOSE(OperationRegistry registry) { return registry.requireExecutionPoint("policy-release.propose").action(); }
    public static String APPROVE(OperationRegistry registry) { return registry.requireExecutionPoint("policy-release.approve").action(); }
    public static String READ(OperationRegistry registry) { return registry.requireExecutionPoint("policy-release.read").action(); }
    public static final String RESOURCE = "policy-release";
    public static final Scope PLATFORM = new Scope(ScopeKind.PLATFORM, "platform");
    public static Set<String> ACTIONS(OperationRegistry registry) { return Set.of(PROPOSE(registry), APPROVE(registry), READ(registry)); }
    public static final ExecutionContract.Registry OPERATIONS = new ExecutionContract.Registry(List.of(
        new ExecutionContract(RESOURCE, Set.of("policy-release.propose"), new AttributeSchema(Map.of(new Attribute(Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT))).withPrimaryChecks(),
        new ExecutionContract(RESOURCE, Set.of("policy-release.approve"), new AttributeSchema(Map.of(new Attribute(Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT))).withEntryChecks("policy-release.approve", List.of(Set.of("policy-release.approve", "policy-release.read"))),
        new ExecutionContract(RESOURCE, Set.of("policy-release.read"), new AttributeSchema(Map.of(new Attribute(Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT))).withPrimaryChecks()));

    public static OperationRegistry operations(OperationRegistry registry) { return ExecutionContract.materialize(OPERATIONS, registry); }

    /** Proposal creation uses current authority and cannot stage a self-authorizing control policy. */
    public static Decision authorizeProposal(PolicyRelease active, PolicyRelease candidate, Actor proposer,
                                         OperationRegistry registry, Instant now) {
        if (active.epoch() == Long.MAX_VALUE || candidate.epoch() != active.epoch() + 1) {
            throw new SecurityException("Proposal must target the next policy epoch");
        }
        requireUnchangedControlPolicy(active, candidate, registry);
        return authorizeControlOperation(active, proposer, PROPOSE(registry), registry, now);
    }

    /** Independent read authority is required even for policy proposal metadata and documents. */
    public static Decision authorizeControlOperation(PolicyRelease active, Actor actor, String action,
                                                 OperationRegistry registry, Instant now) {
        if (!ACTIONS(registry).contains(action)) { throw new IllegalArgumentException("Unknown policy control operation"); }
        PolicyBundle bundle = new PolicyRelease(active.epoch(), List.copyOf(controlPolicies(active, registry)),
            List.copyOf(controlConstraints(active, registry))).compile(registry, Set.of());
        return authorizeActor(actor, action, bundle, registry, now);
    }

    private static void requireUnchangedControlPolicy(PolicyRelease active, PolicyRelease candidate, OperationRegistry registry) {
        candidate.policies().forEach(policy->OperationVerification.requireResourceConfiguration(policy.condition()));
        candidate.platformConstraints().forEach(constraint->OperationVerification.requireResourceConfiguration(constraint.condition()));
        if (!controlPolicies(active, registry).equals(controlPolicies(candidate, registry))
            || !controlConstraints(active, registry).equals(controlConstraints(candidate, registry))) {
            throw new SecurityException("Runtime publication cannot alter its own authorization policy");
        }
    }

    public record Actor(Request request, List<Grant> grants, TrustedRiskFactsPort independentRiskProvider) {
        public Actor(Request request,List<Grant> grants){this(request,grants,null);}
        public Actor { Objects.requireNonNull(request); grants = List.copyOf(grants); }
    }
    public record Evidence(String approvedDigest, long approvedBaseEpoch, Actor proposer, Actor approver,
                           Instant observedAt, Instant validUntil) {
        public Evidence {
            Objects.requireNonNull(approvedDigest); Objects.requireNonNull(proposer); Objects.requireNonNull(approver);
            Objects.requireNonNull(observedAt); Objects.requireNonNull(validUntil);
            if (!approvedDigest.matches("[a-f0-9]{64}") || approvedBaseEpoch < 1 || !observedAt.isBefore(validUntil)) {
                throw new IllegalArgumentException("Invalid publication evidence");
            }
        }
    }

    /** Checks the CURRENT release, never the candidate. Control-plane policy changes require offline governance. */
    public static void authorize(PolicyRelease active, PolicyRelease candidate, String digest,
                                 Evidence evidence, OperationRegistry registry, Instant now) {
        if (active.epoch() != evidence.approvedBaseEpoch() || candidate.epoch() != active.epoch() + 1
            || !digest.equals(evidence.approvedDigest()) || now.isBefore(evidence.observedAt())
            || !now.isBefore(evidence.validUntil())) {
            throw new SecurityException("Publication approval is stale or bound to a different candidate");
        }
        if (evidence.proposer().request().subjectId().equals(evidence.approver().request().subjectId())) {
            throw new SecurityException("Publication requires independent proposer and approver");
        }
        requireUnchangedControlPolicy(active, candidate, registry);
        PolicyBundle bundle = new PolicyRelease(active.epoch(), List.copyOf(controlPolicies(active, registry)),
            List.copyOf(controlConstraints(active, registry))).compile(registry, Set.of());
        authorizeActor(evidence.proposer(), PROPOSE(registry), bundle, registry, now);
        authorizeActor(evidence.approver(), APPROVE(registry), bundle, registry, now);
    }

    private static Set<Policy> controlPolicies(PolicyRelease release, OperationRegistry registry) {
        return new HashSet<>(release.policies().stream().filter(p -> ACTIONS(registry).contains(p.action())).toList());
    }
    private static Set<PlatformConstraint> controlConstraints(PolicyRelease release, OperationRegistry registry) {
        return new HashSet<>(release.platformConstraints().stream().filter(p -> ACTIONS(registry).contains(p.action())).toList());
    }
    private static Decision authorizeActor(Actor actor, String action, PolicyBundle bundle,
                                       OperationRegistry registry, Instant now) {
        Request request = actor.request();
        if (!action.equals(request.action()) || !RESOURCE.equals(request.resourceType())
            || !PLATFORM.equals(request.subjectScope()) || !PLATFORM.equals(request.resourceScope())) {
            throw new SecurityException("Publication requires platform control-plane authority");
        }
        registry.requireAction(action).attributeSchema().validateFacts(request.facts());
        actor.grants().forEach(g -> {
            var schema=registry.requireAction(g.action()).attributeSchema(); schema.validate(g.condition());
            if(g.authorization()!=null)g.authorization().allowPolicies().forEach(p->schema.validate(p.condition()));
        });
        Request current = new Request(request.subjectId(), PLATFORM, PLATFORM, action, RESOURCE,
            request.subjectEnabled(), request.facts(), now);
        Instant riskUntil = request.now().plusSeconds(1);
        for (var grant : actor.grants()) { if (grant.endsAt().isBefore(riskUntil)) riskUntil = grant.endsAt(); }
        Decision decision;
        try(var riskScope=actor.independentRiskProvider()==null?null:TrustedRiskFactsPip.bind(actor.independentRiskProvider())) {
        decision = TrustedRiskDecisions.evaluate(current, actor.grants(), bundle.candidates(current),
            bundle.platformConstraints(), Set.of(), riskUntil);
        if(decision.outcome()==Outcome.ALLOW)TrustedRiskFactsPip.verifyOperation(current,riskUntil);
        }
        if (decision.outcome() != Outcome.ALLOW) { throw new SecurityException("Publication authority denied: " + decision.reason()); }
        return decision;
    }
}
