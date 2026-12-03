package com.tiny.platform.accesscontrol.domain.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Decision;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Effect;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Grant;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Match;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Policy;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.PlatformConstraint;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Request;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Pure object-level decision kernel. Does not perform I/O, cache allows, or execute business operations. */
public final class PolicyDecisionPoint {
    /**
     * Adapters must load a coherent, fresh snapshot before calling; an ALLOW still carries mandatory
     * obligations for the PEP. This kernel alone cannot prove revocation/transaction linearizability.
     */
    public Decision evaluate(Request request, List<Grant> grants, List<Policy> policies,
                             List<PlatformConstraint> platformConstraints, Set<String> executableObligations) {
        Objects.requireNonNull(request, "request");
        grants = List.copyOf(grants);
        policies = List.copyOf(policies);
        platformConstraints = List.copyOf(platformConstraints);
        executableObligations = Set.copyOf(executableObligations);
        if (!request.subjectEnabled() || !request.subjectScope().equals(request.resourceScope())) {
            return rejected(Outcome.DENY, "SECURITY_BOUNDARY");
        }
        Set<String> ids = new HashSet<>();
        for (Grant grant : grants) {
            if (!ids.add(grant.id())) { return rejected(Outcome.INDETERMINATE, "DUPLICATE_GRANT"); }
        }
        ids.clear();
        for (Policy policy : policies) {
            if (!ids.add(policy.id())) { return rejected(Outcome.INDETERMINATE, "DUPLICATE_POLICY"); }
        }
        Set<String> grantIds = new LinkedHashSet<>();
        Set<String> policyIds = new LinkedHashSet<>();
        Set<String> obligations = new LinkedHashSet<>();
        boolean unknown = false;
        boolean publishedAllow = usesPublishedAllow(request, grants);
        boolean activatedMatch = false;
        Set<String> legacyMatchedGrants = new LinkedHashSet<>();
        Set<String> constraintIds = new HashSet<>();
        for (PlatformConstraint constraint : platformConstraints) {
            if (!constraintIds.add(constraint.id())) {
                return rejected(Outcome.INDETERMINATE, "DUPLICATE_PLATFORM_CONSTRAINT");
            }
            if (!constraint.action().equals(request.action())
                || !constraint.resourceType().equals(request.resourceType())) { continue; }
            Match match = constraint.condition().evaluate(request.facts());
            if (match == Match.TRUE) {
                return new Decision(Outcome.DENY, "PLATFORM_CONSTRAINT", Set.of(),
                    Set.of(constraint.id()), Set.of());
            }
            unknown |= match == Match.UNKNOWN;
        }
        for (Grant grant : grants) {
            if (!grant.subjectId().equals(request.subjectId())
                || !grant.scope().equals(request.subjectScope())
                || !grant.action().equals(request.action())
                || !grant.resourceType().equals(request.resourceType())
                || request.now().isBefore(grant.startsAt()) || !request.now().isBefore(grant.endsAt())) {
                continue;
            }
            Match match = grant.condition().evaluate(request.facts());
            unknown |= match == Match.UNKNOWN;
            if (match == Match.TRUE) { grantIds.add(grant.id()); }
            if (grant.authorization() == null) {
                if (match == Match.TRUE) legacyMatchedGrants.add(grant.id());
            } else {
                boolean restrictionMatched = grant.authorization().allowPolicies().isEmpty();
                // Evaluate every migrated restriction even if another branch already matches.
                for (Policy restriction : grant.authorization().allowPolicies()) {
                    Match restrictionMatch = restriction.condition().evaluate(request.facts());
                    unknown |= restrictionMatch == Match.UNKNOWN;
                    if (restrictionMatch == Match.TRUE) {
                        restrictionMatched = true;
                        policyIds.add(restriction.id());
                        obligations.addAll(restriction.obligations());
                    }
                }
                if (match == Match.TRUE && restrictionMatched) {
                    activatedMatch = true;
                    policyIds.add(grant.authorization().id());
                }
            }
        }
        boolean legacyPolicyMatched = false;
        // Never return at the first allow: later deny policies and obligations must be evaluated.
        for (Policy policy : policies) {
            if (!policy.scope().equals(request.subjectScope()) || !policy.action().equals(request.action())
                || !policy.resourceType().equals(request.resourceType())) {
                continue;
            }
            // Formal sources carry their reviewed positive rules. Published prohibitions always apply.
            if (policy.effect() == Effect.ALLOW && !publishedAllow) continue;
            Match match = policy.condition().evaluate(request.facts());
            unknown |= match == Match.UNKNOWN;
            if (match == Match.TRUE) {
                if (policy.effect() == Effect.DENY) {
                    return new Decision(Outcome.DENY, "EXPLICIT_DENY", Set.of(), Set.of(policy.id()), Set.of());
                }
                legacyPolicyMatched = true;
                policyIds.add(policy.id());
                obligations.addAll(policy.obligations());
            }
        }
        if (unknown) { return rejected(Outcome.INDETERMINATE, "REQUIRED_ATTRIBUTE_UNKNOWN"); }
        if (!activatedMatch && (legacyMatchedGrants.isEmpty() || !legacyPolicyMatched)) {
            // Preserve matched evidence for audit: a missing policy must not look like a
            // missing grant. Partial matches never authorize execution or obligations.
            return new Decision(Outcome.NOT_APPLICABLE, "NO_COMPLETE_AUTHORIZATION",
                grantIds, policyIds, Set.of());
        }
        if (!executableObligations.containsAll(obligations)) {
            return rejected(Outcome.INDETERMINATE, "OBLIGATION_NOT_EXECUTABLE");
        }
        return new Decision(Outcome.ALLOW, "COMPLETE_AUTHORIZATION", grantIds, policyIds, obligations);
    }

    /** Published positives still describe legacy/no-source diagnostics; formal-only sources own theirs. */
    public static boolean usesPublishedAllow(Request request, java.util.Collection<Grant> grants) {
        boolean activated = false;
        for (var grant : grants) {
            if (!grant.subjectId().equals(request.subjectId()) || !grant.scope().equals(request.subjectScope())
                || !grant.action().equals(request.action()) || !grant.resourceType().equals(request.resourceType())
                || request.now().isBefore(grant.startsAt()) || !request.now().isBefore(grant.endsAt())) continue;
            if (grant.authorization() == null) return true;
            activated = true;
        }
        return !activated;
    }

    public static boolean hasAllowCandidate(PolicyModel.Scope scope, String action,
                                            List<Grant> grants, List<Policy> policies) {
        return grants.stream().anyMatch(g -> g.authorization() != null && g.scope().equals(scope) && g.action().equals(action))
            || policies.stream().anyMatch(p -> p.effect() == Effect.ALLOW && p.scope().equals(scope) && p.action().equals(action));
    }

    /** Structural prefilter only; never an authorization decision or substitute for evaluate. */
    public static boolean hasAllowCandidate(PolicyModel.Scope scope, String action, String resource,
                                            List<Grant> grants, List<Policy> policies) {
        return grants.stream().anyMatch(g -> g.authorization() != null && g.scope().equals(scope)
                && g.action().equals(action) && g.resourceType().equals(resource))
            || policies.stream().anyMatch(p -> p.effect() == Effect.ALLOW && p.scope().equals(scope)
                && p.action().equals(action) && p.resourceType().equals(resource));
    }

    /** One trusted subject/action/time snapshot; every row still uses the same object decision kernel. */
    public List<Decision> evaluateBatch(List<Request> requests, List<Grant> grants, List<Policy> policies,
                                        List<PlatformConstraint> constraints, Set<String> executableObligations) {
        requests = List.copyOf(requests);
        if (requests.size() > 200) { throw new IllegalArgumentException("Batch exceeds 200 objects"); }
        if (requests.isEmpty()) { return List.of(); }
        var first = requests.getFirst();
        for (var request : requests) {
            if (!request.subjectId().equals(first.subjectId()) || !request.subjectScope().equals(first.subjectScope())
                || !request.action().equals(first.action()) || !request.resourceType().equals(first.resourceType())
                || request.subjectEnabled() != first.subjectEnabled() || !request.now().equals(first.now())
                || !sharedFacts(request).equals(sharedFacts(first))) {
                throw new IllegalArgumentException("Batch must use a single authorization snapshot");
            }
        }
        var immutableGrants = List.copyOf(grants);
        var immutablePolicies = List.copyOf(policies);
        var immutableConstraints = List.copyOf(constraints);
        var obligations = Set.copyOf(executableObligations);
        return requests.stream().map(request -> evaluate(request, immutableGrants, immutablePolicies,
            immutableConstraints, obligations)).toList();
    }

    private static java.util.Map<PolicyModel.Attribute, PolicyModel.Value> sharedFacts(Request request) {
        return request.facts().entrySet().stream()
            .filter(entry -> entry.getKey().namespace() != PolicyModel.Namespace.RESOURCE)
            .collect(java.util.stream.Collectors.toUnmodifiableMap(java.util.Map.Entry::getKey, java.util.Map.Entry::getValue));
    }

    private static Decision rejected(Outcome outcome, String reason) {
        return new Decision(outcome, reason, Set.of(), Set.of(), Set.of());
    }
}
