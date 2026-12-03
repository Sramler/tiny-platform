package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.List;
import java.util.Objects;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;

/**
 * A navigation hint only. CONDITIONAL means an actual object/request is still needed.
 * This result must never be used as a business AuthorizationResult or an allowedActions entry.
 * The navigation request itself must separately pass its own final PDP and source fence.
 */
public final class NavigationDependencyProjection {
    public enum State { NO_SOURCE, POLICY_DENIED, CONDITIONAL, PRESENT }

    public State assess(Request request, List<Grant> grants, List<Policy> policies,
                        List<PlatformConstraint> constraints) {
        Objects.requireNonNull(request);
        if (!request.subjectEnabled() || !request.subjectScope().equals(request.resourceScope()))
            return State.POLICY_DENIED;
        boolean source = false, conditional = false, legacySource = false, activatedAllow = false;
        for (var grant : grants) {
            if (!grant.subjectId().equals(request.subjectId()) || !grant.scope().equals(request.subjectScope())
                    || !grant.action().equals(request.action()) || !grant.resourceType().equals(request.resourceType())
                    || request.now().isBefore(grant.startsAt()) || !request.now().isBefore(grant.endsAt())) continue;
            Match match = grant.condition().evaluate(request.facts());
            source |= match != Match.FALSE;
            conditional |= match == Match.UNKNOWN;
            if(grant.authorization()==null)legacySource=true;
            else {
                boolean possible=grant.authorization().allowPolicies().isEmpty();
                for(var policy:grant.authorization().allowPolicies()) {
                    Match restriction=policy.condition().evaluate(request.facts());
                    possible |= restriction!=Match.FALSE;
                    conditional |= restriction==Match.UNKNOWN || !policy.obligations().isEmpty();
                }
                activatedAllow |= match!=Match.FALSE && possible;
            }
        }
        if (!source) return State.NO_SOURCE;
        for (var constraint : constraints) {
            if (!constraint.action().equals(request.action()) || !constraint.resourceType().equals(request.resourceType())) continue;
            Match match = constraint.condition().evaluate(request.facts());
            if (match == Match.TRUE) return State.POLICY_DENIED;
            conditional |= match == Match.UNKNOWN;
        }
        boolean possibleAllow = false;
        for (var policy : policies) {
            if (!policy.scope().equals(request.subjectScope()) || !policy.action().equals(request.action())
                    || !policy.resourceType().equals(request.resourceType())) continue;
            if(policy.effect()==Effect.ALLOW && !legacySource)continue;
            Match match = policy.condition().evaluate(request.facts());
            if (policy.effect() == Effect.DENY && match == Match.TRUE) return State.POLICY_DENIED;
            if (policy.effect() == Effect.ALLOW && match != Match.FALSE) possibleAllow = true;
            conditional |= match == Match.UNKNOWN;
        }
        if (!activatedAllow && !possibleAllow) return State.POLICY_DENIED;
        return conditional ? State.CONDITIONAL : State.PRESENT;
    }

    public static boolean navigationRequirementSatisfied(State state, boolean negated) {
        // A policy denial/unknown object is not proof that a capability source is absent.
        return negated ? state == State.NO_SOURCE : state == State.PRESENT || state == State.CONDITIONAL;
    }
}
