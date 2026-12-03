package com.tiny.platform.accesscontrol.domain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pure fail-closed evaluator: rows in a group are AND; groups are OR. */
public final class PermissionRequirementEvaluator {

    public Evaluation evaluate(Collection<Requirement> requirements, Collection<String> authorities) {
        Set<String> normalizedAuthorities = normalize(authorities);
        if (requirements == null || requirements.isEmpty()) {
            return Evaluation.denied(null, List.of(), List.of(), List.of(), "REQUIREMENT_ROWS_MISSING_FAIL_CLOSED");
        }
        Map<Integer, List<Requirement>> groups = new LinkedHashMap<>();
        for (Requirement requirement : requirements) {
            if (requirement != null && requirement.group() != null) {
                groups.computeIfAbsent(requirement.group(), ignored -> new ArrayList<>()).add(requirement);
            }
        }
        if (groups.isEmpty()) {
            return Evaluation.denied(null, List.of(), List.of(), List.of(), "REQUIREMENT_GROUPS_MISSING_FAIL_CLOSED");
        }
        for (Map.Entry<Integer, List<Requirement>> entry : groups.entrySet()) {
            if (entry.getValue().stream().allMatch(row -> satisfied(row, normalizedAuthorities))) {
                return detail(entry.getKey(), entry.getValue(), normalizedAuthorities, true);
            }
        }
        Map.Entry<Integer, List<Requirement>> first = groups.entrySet().iterator().next();
        return detail(first.getKey(), first.getValue(), normalizedAuthorities, false);
    }

    private Evaluation detail(Integer group, List<Requirement> rows, Set<String> authorities, boolean allowed) {
        LinkedHashSet<String> matched = new LinkedHashSet<>();
        LinkedHashSet<String> missing = new LinkedHashSet<>();
        LinkedHashSet<String> negated = new LinkedHashSet<>();
        boolean disabledPositive = false;
        for (Requirement row : rows) {
            String code = normalizeCode(row.permissionCode());
            if (code == null) {
                continue;
            }
            boolean present = implies(authorities, code);
            if (present) {
                matched.add(code);
            }
            if (row.negated()) {
                negated.add(code);
            } else if (!present || !row.enabled()) {
                missing.add(code);
            }
            if (!row.negated() && !row.enabled()) {
                disabledPositive = true;
            }
        }
        String reason = allowed
            ? "REQUIREMENT_GROUP_SATISFIED"
            : disabledPositive ? "REQUIREMENT_PERMISSION_DISABLED" : "REQUIREMENT_NOT_SATISFIED";
        return new Evaluation(allowed, group, List.copyOf(matched), List.copyOf(missing), List.copyOf(negated), reason);
    }

    private boolean satisfied(Requirement requirement, Set<String> authorities) {
        String code = normalizeCode(requirement.permissionCode());
        if (code == null || !requirement.enabled()) {
            return false;
        }
        boolean present = implies(authorities, code);
        return requirement.negated() ? !present : present;
    }

    private static boolean implies(Set<String> authorities, String required) {
        if (authorities.contains(required)) {
            return true;
        }
        int colon = required.indexOf(':');
        return colon > 0 && authorities.contains(required.substring(0, colon) + ":*");
    }

    private static Set<String> normalize(Collection<String> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String value : values) {
            String normalized = normalizeCode(value);
            if (normalized != null) {
                result.add(normalized);
            }
        }
        return result;
    }

    private static String normalizeCode(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    public record Requirement(Integer group, String permissionCode, boolean negated, boolean enabled) {
    }

    public record Evaluation(
        boolean allowed,
        Integer requirementGroup,
        List<String> matchedPermissionCodes,
        List<String> missingPermissionCodes,
        List<String> negatedPermissionCodes,
        String reason
    ) {
        private static Evaluation denied(Integer group, List<String> matched, List<String> missing,
                                         List<String> negated, String reason) {
            return new Evaluation(false, group, matched, missing, negated, reason);
        }
    }
}
