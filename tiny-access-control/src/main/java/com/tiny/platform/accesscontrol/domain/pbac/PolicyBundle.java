package com.tiny.platform.accesscontrol.domain.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Policy;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.PlatformConstraint;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Validated immutable policy release; persistence/activation and trusted distribution are separate ports. */
public final class PolicyBundle {
    private record Key(PolicyModel.Scope scope, String action, String resourceType) {}
    private final long epoch;
    private final List<PlatformConstraint> platformConstraints;
    private final Map<Key, List<Policy>> index;

    public PolicyBundle(long epoch, Collection<Policy> policies, OperationRegistry registry,
                        Set<String> registeredObligations, Collection<PlatformConstraint> platformConstraints) {
        if (epoch < 1) { throw new IllegalArgumentException("Release epoch must be positive"); }
        this.platformConstraints = List.copyOf(platformConstraints);
        Set<String> constraintIds = new HashSet<>();
        for (PlatformConstraint constraint : this.platformConstraints) {
            if (!constraintIds.add(constraint.id())) {
                throw new IllegalArgumentException("Duplicate platform constraint id");
            }
            registry.requireAction(constraint.action()).attributeSchema().validate(constraint.condition());
            if (!registry.requireAction(constraint.action()).resourceType().equals(constraint.resourceType())) {
                throw new IllegalArgumentException("Platform constraint resource type disagrees with operation");
            }
        }
        Set<String> capabilities = Set.copyOf(registeredObligations);
        Map<Key, List<Policy>> candidates = new HashMap<>();
        Set<String> ids = new HashSet<>();
        for (Policy policy : List.copyOf(policies)) {
            if (!ids.add(policy.id())) { throw new IllegalArgumentException("Duplicate policy id"); }
            OperationRegistry.Operation operation = registry.requireAction(policy.action());
            operation.attributeSchema().validate(policy.condition());
            if (!operation.resourceType().equals(policy.resourceType())) {
                throw new IllegalArgumentException("Policy resource type disagrees with operation");
            }
            if (!capabilities.containsAll(policy.obligations())) {
                throw new IllegalArgumentException("Policy obligation has no registered executor");
            }
            Key key = new Key(policy.scope(), policy.action(), policy.resourceType());
            candidates.computeIfAbsent(key, ignored -> new ArrayList<>()).add(policy);
        }
        Map<Key, List<Policy>> immutable = new HashMap<>();
        candidates.forEach((key, values) -> immutable.put(key, List.copyOf(values)));
        this.index = Map.copyOf(immutable);
        this.epoch = epoch;
    }

    public List<PlatformConstraint> platformConstraints() { return platformConstraints; }

    public long epoch() { return epoch; }

    public List<Policy> candidates(PolicyModel.Request request) {
        return index.getOrDefault(new Key(request.subjectScope(), request.action(), request.resourceType()),
            List.of());
    }
}
