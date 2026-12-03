package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.RequirementsView;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

/** Shared permission facts for requirement governance; does not authorize the carrier or atom. */
public final class RequirementPermissionFacts {
    private RequirementPermissionFacts() {}

    public record Resolved(Map<String, Object> facts, String name) {
        public RequirementsView.Value view(Map<String, Object> entry) {
            return new RequirementsView.Value(((Number) entry.get("permission_id")).longValue(),
                    ((Number) entry.get("requirement_group")).intValue(), flag(entry.get("negated")),
                    Objects.toString(facts.get("permissionCode"), null), name, Objects.toString(entry.get("fixed_grant_condition"),null));
        }
    }

    public static Resolved resolve(JdbcTemplate jdbc, Long tenant, Map<String, Object> base,
            Map<String, Object> entry, boolean attaching, Predicate<String> registeredAction) {
        return resolve(jdbc,tenant,base,entry,attaching,registeredAction,true);
    }

    static Resolved resolve(JdbcTemplate jdbc, Long tenant, Map<String,Object> base,
            Map<String,Object> entry, boolean attaching, Predicate<String> registeredAction, boolean lock) {
        long permission = ((Number) entry.get("permission_id")).longValue();
        var found = jdbc.queryForList("SELECT permission_code,permission_name,enabled FROM permission"
                + " WHERE id=? AND normalized_tenant_id=?"+(lock?" FOR SHARE":""), permission, tenant == null ? 0 : tenant);
        if (found.size() != 1) throw new AccessDeniedException("Current owner permission required");
        var definition = found.getFirst();
        boolean enabled = flag(definition.get("enabled"));
        String code = Objects.toString(definition.get("permission_code"), null);
        if (attaching && (!enabled || !registeredAction.test(code)))
            throw new AccessDeniedException("Enabled registered requirement action required");
        var facts = new HashMap<>(base);
        facts.put("projectionKind", "REQUIREMENT");
        facts.put("requiredPermissionId", Long.toString(permission));
        facts.put("permissionCode", code);
        facts.put("permissionEnabled", enabled);
        facts.put("group", entry.get("requirement_group"));
        facts.put("negated", flag(entry.get("negated")));
        return new Resolved(facts, Objects.toString(definition.get("permission_name"), null));
    }

    private static boolean flag(Object value) {
        if (value instanceof Boolean flag) return flag;
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            long number = ((Number) value).longValue();
            if (number == 0 || number == 1) return number == 1;
        }
        if (java.math.BigInteger.ZERO.equals(value)) return false;
        if (java.math.BigInteger.ONE.equals(value)) return true;
        throw new AccessDeniedException("Invalid requirement boolean fact");
    }
}
