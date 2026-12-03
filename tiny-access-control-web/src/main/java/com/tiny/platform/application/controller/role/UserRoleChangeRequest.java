package com.tiny.platform.application.controller.role;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.tiny.platform.identityaccess.application.dto.role.UserRoleDelta;
import java.math.BigDecimal;
import java.util.List;

/** Strict transport parsing prevents fractional/string IDs or old replacement fields being coerced. */
public record UserRoleChangeRequest(List<?> addRoleIds, List<?> removeAssignmentIds,String activationReviewDigest) {
    public UserRoleChangeRequest(List<?> addRoleIds,List<?> removeAssignmentIds) {this(addRoleIds,removeAssignmentIds,null);}
    public UserRoleChangeRequest {
        var delta = new UserRoleDelta(ids(addRoleIds), ids(removeAssignmentIds),activationReviewDigest);
        addRoleIds = delta.addRoleIds();
        removeAssignmentIds = delta.removeAssignmentIds();
    }
    public UserRoleDelta toDelta() {
        return new UserRoleDelta(ids(addRoleIds), ids(removeAssignmentIds),activationReviewDigest);
    }
    @JsonAnySetter public void rejectUnknownAttribute(String name, Object value) {
        throw new IllegalArgumentException("Unsupported member change attribute");
    }
    private static List<Long> ids(List<?> values) {
        if (values == null || values.size() > 100) throw new IllegalArgumentException("Explicit bounded ID arrays required");
        return values.stream().map(value -> {
            if (!(value instanceof Number number)) throw new IllegalArgumentException("Member IDs must be integers");
            try { return new BigDecimal(number.toString()).longValueExact(); }
            catch (ArithmeticException | NumberFormatException invalid) { throw new IllegalArgumentException("Member ID is not an integer", invalid); }
        }).toList();
    }
}
