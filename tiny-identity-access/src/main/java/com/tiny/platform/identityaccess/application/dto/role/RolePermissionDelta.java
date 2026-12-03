package com.tiny.platform.identityaccess.application.dto.role;

import java.util.List;
import java.util.TreeSet;

/** Explicit permission changes; absent or invisible bindings are never replaced. */
public record RolePermissionDelta(List<Long> addPermissionIds, List<Long> removePermissionIds) {
    public RolePermissionDelta {
        addPermissionIds = validate(addPermissionIds);
        removePermissionIds = validate(removePermissionIds);
        int count = addPermissionIds.size() + removePermissionIds.size();
        if (count == 0 || count > 100 || addPermissionIds.stream().anyMatch(removePermissionIds::contains)) {
            throw new IllegalArgumentException("Require 1..100 disjoint permission changes");
        }
    }
    private static List<Long> validate(List<Long> values) {
        if (values == null || values.size() > 100 || values.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new IllegalArgumentException("Explicit positive permission IDs required");
        }
        var unique = new TreeSet<>(values);
        if (unique.size() != values.size()) throw new IllegalArgumentException("Duplicate permission ID");
        return List.copyOf(unique);
    }
}
