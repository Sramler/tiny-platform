package com.tiny.platform.application.controller.role;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.tiny.platform.identityaccess.application.dto.role.RoleMemberDelta;
import java.math.BigDecimal;
import java.util.List;

/** Strict transport parsing prevents fractional/string IDs or old replacement fields being coerced. */
public record RoleMemberChangeRequest(List<?> addUserIds, List<?> removeAssignmentIds,String activationReviewDigest) {
    public RoleMemberChangeRequest(List<?> addUserIds,List<?> removeAssignmentIds) {this(addUserIds,removeAssignmentIds,null);}
    public RoleMemberChangeRequest {
        var delta = new RoleMemberDelta(ids(addUserIds), ids(removeAssignmentIds),activationReviewDigest);
        addUserIds = delta.addUserIds();
        removeAssignmentIds = delta.removeAssignmentIds();
    }
    public RoleMemberDelta toDelta() {
        return new RoleMemberDelta(ids(addUserIds), ids(removeAssignmentIds),activationReviewDigest);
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
