package com.tiny.platform.identityaccess.application.service;

import com.tiny.platform.identityaccess.application.dto.role.RoleMemberDelta;

public interface RoleMemberChanges {
    /** Current direct tenant assignment authority and per-member policy, checked in the write transaction. */
    void change(long roleId,RoleMemberDelta delta);
}
