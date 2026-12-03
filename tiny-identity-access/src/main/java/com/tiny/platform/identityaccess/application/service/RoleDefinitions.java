package com.tiny.platform.identityaccess.application.service;

import com.tiny.platform.identityaccess.application.dto.role.RoleCreateUpdateDto;

/** Definition lifecycle is independent of reading role details and assigning permissions or users. */
public interface RoleDefinitions {
    RoleCreateUpdateDto readForEdit(long roleId);
    long create(RoleCreateUpdateDto definition);
    void update(long roleId, RoleCreateUpdateDto definition);
    void delete(long roleId);
}
