package com.tiny.platform.identityaccess.application.dto.role;

import java.util.*;

/** Explicit direct-assignment changes. Revocation addresses the observed assignment, never an invisible user set. */
public record RoleMemberDelta(List<Long> addUserIds,List<Long> removeAssignmentIds,String activationReviewDigest) {
    public RoleMemberDelta(List<Long> addUserIds,List<Long> removeAssignmentIds) { this(addUserIds,removeAssignmentIds,null); }
    public RoleMemberDelta {
        if(activationReviewDigest!=null && !activationReviewDigest.matches("[a-f0-9]{64}(,[a-f0-9]{64}){0,49}"))throw new IllegalArgumentException("Invalid role activation review digest");
        addUserIds=canonical(addUserIds);removeAssignmentIds=canonical(removeAssignmentIds);
        if(addUserIds.size()+removeAssignmentIds.size()>50 || addUserIds.isEmpty()&&removeAssignmentIds.isEmpty())
            throw new IllegalArgumentException("Member delta must contain 1..50 explicit changes");
    }
    private static List<Long> canonical(List<Long> values) {
        if(values==null || values.stream().anyMatch(id->id==null||id<=0) || new HashSet<>(values).size()!=values.size())
            throw new IllegalArgumentException("Explicit unique positive IDs required");
        return values.stream().sorted().toList();
    }
}
