package com.tiny.platform.application.controller.role;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta;
import java.math.BigDecimal;
import java.util.List;

/** Strict transport parsing prevents fractional/string IDs or old replacement fields being coerced. */
public record RolePermissionChangeRequest(List<?> addPermissionIds, List<?> removePermissionIds) {
    public RolePermissionChangeRequest {
        var delta = new RolePermissionDelta(ids(addPermissionIds), ids(removePermissionIds));
        addPermissionIds = delta.addPermissionIds();
        removePermissionIds = delta.removePermissionIds();
    }
    public RolePermissionDelta toDelta() {
        return new RolePermissionDelta(ids(addPermissionIds), ids(removePermissionIds));
    }
    @JsonAnySetter public void rejectUnknownAttribute(String name, Object value) {
        throw new IllegalArgumentException("Unsupported permission change attribute");
    }
    private static List<Long> ids(List<?> values) {
        if (values == null || values.size() > 100) throw new IllegalArgumentException("Explicit bounded ID arrays required");
        return values.stream().map(value -> {
            if (!(value instanceof Number number)) throw new IllegalArgumentException("Permission IDs must be integers");
            try { return new BigDecimal(number.toString()).longValueExact(); }
            catch (ArithmeticException | NumberFormatException invalid) { throw new IllegalArgumentException("Permission ID is not an integer", invalid); }
        }).toList();
    }
}
