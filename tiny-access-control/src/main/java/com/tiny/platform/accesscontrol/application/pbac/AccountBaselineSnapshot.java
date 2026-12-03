package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import java.time.Instant;
import java.util.*;

/** A persisted, versioned account source. No business actions or default predicates live here. */
public record AccountBaselineSnapshot(String family, PolicyModel.ScopeKind scopeKind, long revision,
        String digest, boolean enabled, List<Rule> rules) {
    public record Rule(String action, String resourceType, PolicyModel.Condition condition) {
        public Rule {
            if (action == null || action.isBlank() || resourceType == null || resourceType.isBlank())
                throw new IllegalArgumentException("Explicit baseline action and resource required");
            Objects.requireNonNull(condition, "baseline condition");
        }
    }

    public AccountBaselineSnapshot {
        if (family == null || family.isBlank()) throw new IllegalArgumentException("Baseline family required");
        Objects.requireNonNull(scopeKind, "baseline scope");
        if (revision < 1 || digest == null || !digest.matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException("Versioned baseline evidence required");
        rules = List.copyOf(rules);
        if (rules.size() > 256 || (enabled && rules.isEmpty()))
            throw new IllegalArgumentException("Bounded explicit baseline rules required");
        var actions = new HashSet<String>();
        for (var rule : rules) if (!actions.add(rule.action()))
            throw new IllegalArgumentException("Duplicate baseline action");
    }

    public String proof() {
        return "account-baseline:" + family + ":" + scopeKind + ":" + revision + ":" + digest;
    }

    public Set<String> select(String scope, Set<String> requested) {
        if (!scopeKind.name().equals(scope)) throw new IllegalArgumentException("Baseline scope mismatch");
        if (!enabled) return Set.of();
        var available = new HashSet<String>();
        rules.forEach(rule -> available.add(rule.action()));
        available.retainAll(requested);
        return Set.copyOf(available);
    }

    private List<Rule> selected(PolicyModel.Scope scope, Set<String> actions) {
        if (!select(scope.kind().name(), actions).equals(actions))
            throw new IllegalArgumentException("Explicit enabled baseline actions required");
        return rules.stream().filter(rule -> actions.contains(rule.action())).sorted(Comparator.comparing(Rule::action)).toList();
    }

    public List<PolicyModel.Grant> grants(long actor, PolicyModel.Scope scope, Set<String> actions,
            Instant from, Instant until) {
        if (actor <= 0 || !from.isBefore(until)) throw new IllegalArgumentException("Current account source required");
        return selected(scope, actions).stream().map(rule -> new PolicyModel.Grant(
                proof() + ":" + actor + ":" + rule.action(), proof() + ":" + actor,
                Long.toString(actor), scope, rule.action(), rule.resourceType(), rule.condition(), from, until)).toList();
    }

    public PolicyRelease effectiveRelease(PolicyRelease published, PolicyModel.Scope scope, Set<String> actions) {
        var policies = new ArrayList<>(published.policies());
        for (var rule : selected(scope, actions)) policies.add(new PolicyModel.Policy(
                proof() + ":" + rule.action(), scope, rule.action(), rule.resourceType(),
                PolicyModel.Effect.ALLOW, rule.condition(), Set.of()));
        return new PolicyRelease(published.epoch(), policies, published.platformConstraints());
    }
}
