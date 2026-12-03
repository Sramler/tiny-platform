package com.tiny.platform.identityaccess.application.service;

import com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta;

public interface RolePermissionChanges {
    default void authorizeNavigation(long roleId, java.util.List<Long> grantPermissions, java.util.List<Long> revokePermissions) {
        throw new UnsupportedOperationException("Navigation authorization not configured");
    }
    void change(long roleId, RolePermissionDelta delta);
}
