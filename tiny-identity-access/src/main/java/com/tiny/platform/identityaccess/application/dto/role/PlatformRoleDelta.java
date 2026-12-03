package com.tiny.platform.identityaccess.application.dto.role;

import java.util.*;

/** Exact intent: unmentioned assignments, including hidden/future sources, remain unchanged. */
public record PlatformRoleDelta(List<Long> addRoleIds,List<Long> removeRoleIds,String activationReviewDigest) {
    public PlatformRoleDelta(List<Long> addRoleIds,List<Long> removeRoleIds) { this(addRoleIds,removeRoleIds,null); }
    public PlatformRoleDelta {
        if(activationReviewDigest!=null && !activationReviewDigest.matches("[a-f0-9]{64}(,[a-f0-9]{64}){0,49}"))throw new IllegalArgumentException("Invalid role activation review digest");
        addRoleIds=canonical(addRoleIds);removeRoleIds=canonical(removeRoleIds);
        if(addRoleIds.size()+removeRoleIds.size()>50 || addRoleIds.isEmpty() && removeRoleIds.isEmpty())
            throw new IllegalArgumentException("Role delta must contain 1..50 explicit changes");
        if(addRoleIds.stream().anyMatch(removeRoleIds::contains)) throw new IllegalArgumentException("Role cannot be both added and removed");
    }
    private static List<Long> canonical(List<Long> values) {
        if(values==null || values.stream().anyMatch(id->id==null || id<=0) || new HashSet<>(values).size()!=values.size())
            throw new IllegalArgumentException("Explicit unique positive role IDs required");
        return values.stream().sorted().toList();
    }
}
