package com.tiny.platform.accesscontrol.adapter.web.dto;

import java.util.List;
import java.util.Objects;

/** Read-only requirement snapshot; labels never participate in the write command. */
public record RequirementsView(String revision, List<Value> values) {
    public RequirementsView {
        requireRevision(revision);
        values = List.copyOf(Objects.requireNonNull(values));
    }
    public record Value(long requiredPermissionId, int group, boolean negated,
                        String permissionCode, String permissionName, String fixedGrantCondition) {
        public Value(long permission,int group,boolean negated,String code,String name){this(permission,group,negated,code,name,null);}
    }

    public static void requireRevision(String revision) {
        if (revision == null || !revision.matches("0|[1-9][0-9]{0,17}"))
            throw new IllegalArgumentException("Canonical requirements revision required");
    }
}
