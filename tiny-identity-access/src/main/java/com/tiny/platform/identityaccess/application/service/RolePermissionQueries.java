package com.tiny.platform.identityaccess.application.service;

import java.util.List;

public interface RolePermissionQueries {
    /** Current visible bindings only; the result is never a replacement command. */
    List<Long> visiblePermissionIds(long roleId);
}
