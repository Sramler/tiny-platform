package com.tiny.platform.infrastructure.auth.resource.pbac;

import java.util.*;
import com.tiny.platform.accesscontrol.domain.pbac.NavigationDependencyProjection;
import java.util.function.Predicate;
import org.springframework.security.access.AccessDeniedException;

/** Strict persisted requirement decoding shared by menu and UI presentation projections. */
public final class NavigationRequirementRows {
    private NavigationRequirementRows() {}
    public record Requirement(String action, int group, boolean negated) {}

    public static Map<Long, List<Requirement>> parse(List<Map<String, Object>> rows, Long tenant,
            String carrierColumn, String enabledColumn, Predicate<String> registeredAction) {
        if (rows.size() > 64000) throw new AccessDeniedException("Navigation requirement budget exceeded");
        var result = new HashMap<Long, List<Requirement>>();
        var distinct = new HashSet<String>();
        for (var row : rows) {
            long carrier = number(row.get(carrierColumn));
            long permission = number(row.get("permission_id"));
            long group = number(row.get("requirement_group"));
            Long owner = row.get("tenant_id") == null ? null : number(row.get("tenant_id"));
            Object code = row.get("permission_code");
            if (!Objects.equals(tenant, owner) || carrier <= 0 || permission <= 0 || group < 0 || group > 15
                    || !flag(row.get(enabledColumn)) || !(code instanceof String action)
                    || !registeredAction.test(action) || !distinct.add(carrier + ":" + group + ":" + permission))
                throw new AccessDeniedException("Invalid or unregistered navigation requirement");
            var values = result.computeIfAbsent(carrier, ignored -> new ArrayList<>());
            values.add(new Requirement((String) code, (int) group, flag(row.get("negated"))));
            if (values.size() > 64) throw new AccessDeniedException("Navigation requirement budget exceeded");
        }
        result.replaceAll((id, values) -> List.copyOf(values));
        return Map.copyOf(result);
    }
    public static boolean satisfied(List<Requirement> requirements,
            Map<String, NavigationDependencyProjection.State> states) {
        if (requirements.isEmpty()) return true;
        var groups = new HashMap<Integer, Boolean>();
        for (var requirement : requirements) {
            boolean accepted = NavigationDependencyProjection.navigationRequirementSatisfied(
                Objects.requireNonNull(states.get(requirement.action())), requirement.negated());
            groups.merge(requirement.group(), accepted, (left, right) -> left && right);
        }
        return groups.containsValue(true);
    }

    private static long number(Object value) {
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long)
            return ((Number) value).longValue();
        if (value instanceof java.math.BigInteger integer) {
            try { return integer.longValueExact(); } catch (ArithmeticException ignored) { }
        }
        throw new AccessDeniedException("Invalid navigation requirement number");
    }
    private static boolean flag(Object value) {
        if (value instanceof Boolean flag) return flag;
        long number = number(value);
        if (number == 0 || number == 1) return number == 1;
        throw new AccessDeniedException("Invalid navigation requirement boolean");
    }
}
