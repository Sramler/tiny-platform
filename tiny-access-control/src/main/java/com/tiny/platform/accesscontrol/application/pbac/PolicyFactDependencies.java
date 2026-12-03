package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.time.Instant;
import java.util.*;

/** References of the conditions the PDP actually considers, not a decision or an authentication gate. */
public final class PolicyFactDependencies {
    private PolicyFactDependencies() {}

    public static Set<PolicyModel.Attribute> referenced(Collection<PolicyModel.Condition> conditions) {
        var result = new HashSet<PolicyModel.Attribute>();
        for (var condition : conditions) visit(condition, result);
        return Set.copyOf(result);
    }

    public static Set<PolicyModel.Attribute> applicable(PolicyModel.Request request,
            Collection<PolicyModel.Grant> grants, Collection<PolicyModel.Policy> policies,
            Collection<PolicyModel.PlatformConstraint> constraints) {
        var conditions = new ArrayList<PolicyModel.Condition>();
        boolean publishedAllow = PolicyDecisionPoint.usesPublishedAllow(request, grants);
        for (var grant : grants) {
            if (!grant.subjectId().equals(request.subjectId()) || !grant.scope().equals(request.subjectScope())
                    || !grant.action().equals(request.action()) || !grant.resourceType().equals(request.resourceType())
                    || request.now().isBefore(grant.startsAt()) || !request.now().isBefore(grant.endsAt())) continue;
            conditions.add(grant.condition());
            if (grant.authorization() != null) grant.authorization().allowPolicies().forEach(policy -> conditions.add(policy.condition()));
        }
        for (var policy : policies) {
            if ((publishedAllow || policy.effect() == PolicyModel.Effect.DENY)
                    && policy.scope().equals(request.subjectScope()) && policy.action().equals(request.action())
                    && policy.resourceType().equals(request.resourceType())) conditions.add(policy.condition());
        }
        for (var constraint : constraints) {
            if (constraint.action().equals(request.action()) && constraint.resourceType().equals(request.resourceType()))
                conditions.add(constraint.condition());
        }
        return referenced(conditions);
    }

    /** Only facts used by the applicable policy can shorten the existing source/credential deadline. */
    public static Instant constrainDeadline(PolicyModel.Request request, Collection<PolicyModel.Grant> grants,
            Collection<PolicyModel.Policy> policies, Collection<PolicyModel.PlatformConstraint> constraints,
            Map<PolicyModel.Attribute, Instant> factDeadlines, Instant sourceUntil) {
        Instant result = Objects.requireNonNull(sourceUntil);
        var dependencies = applicable(request, grants, policies, constraints);
        for (var entry : factDeadlines.entrySet())
            if (dependencies.contains(entry.getKey()) && entry.getValue().isBefore(result)) result = entry.getValue();
        return result;
    }

    public static Instant constrainDeadline(PolicyModel.Request request, Collection<PolicyModel.Grant> grants,
            PolicyBundle bundle, Map<PolicyModel.Attribute, Instant> factDeadlines, Instant sourceUntil) {
        return constrainDeadline(request, grants, bundle.candidates(request), bundle.platformConstraints(), factDeadlines, sourceUntil);
    }

    private static void visit(PolicyModel.Condition condition, Set<PolicyModel.Attribute> result) {
        switch (condition) {
            case PolicyModel.Constant ignored -> {}
            case PolicyModel.Equal equal -> result.add(equal.attribute());
            case PolicyModel.Same same -> { result.add(same.left()); result.add(same.right()); }
            case PolicyModel.Compare compare -> result.add(compare.attribute());
            case PolicyModel.CompareAttributes compare -> { result.add(compare.left()); result.add(compare.right()); }
            case PolicyModel.All all -> all.conditions().forEach(child -> visit(child, result));
            case PolicyModel.Any any -> any.conditions().forEach(child -> visit(child, result));
            case PolicyModel.Not not -> visit(not.condition(), result);
        }
    }
}
