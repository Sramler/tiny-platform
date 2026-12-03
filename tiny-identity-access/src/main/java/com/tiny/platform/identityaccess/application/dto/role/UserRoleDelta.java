package com.tiny.platform.identityaccess.application.dto.role;

import java.util.*;

/** Explicit direct-assignment changes. Revocation addresses the observed assignment, never an invisible user set. */
public record UserRoleDelta(List<Long> addRoleIds,List<Long> removeAssignmentIds,String activationReviewDigest) {
    public UserRoleDelta(List<Long> addRoleIds,List<Long> removeAssignmentIds) { this(addRoleIds,removeAssignmentIds,null); }
    public UserRoleDelta {
        if(activationReviewDigest!=null && !activationReviewDigest.matches("[a-f0-9]{64}(,[a-f0-9]{64}){0,49}"))throw new IllegalArgumentException("Invalid role activation review digest");
        addRoleIds=canonical(addRoleIds);removeAssignmentIds=canonical(removeAssignmentIds);
        if(addRoleIds.size()+removeAssignmentIds.size()>50 || addRoleIds.isEmpty()&&removeAssignmentIds.isEmpty())
            throw new IllegalArgumentException("User role delta must contain 1..50 explicit changes");
    }
    private static List<Long> canonical(List<Long> values) {
        if(values==null || values.stream().anyMatch(id->id==null||id<=0) || new HashSet<>(values).size()!=values.size())
            throw new IllegalArgumentException("Explicit unique positive IDs required");
        return values.stream().sorted().toList();
    }
}
