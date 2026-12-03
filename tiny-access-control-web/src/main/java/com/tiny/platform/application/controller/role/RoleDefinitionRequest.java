package com.tiny.platform.application.controller.role;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.tiny.platform.identityaccess.application.dto.role.RoleCreateUpdateDto;

/** Definition writes cannot silently accept retired assignment payloads. */
public final class RoleDefinitionRequest extends RoleCreateUpdateDto {
    @JsonAnySetter
    public void rejectUnknownAttribute(String name, Object value) {
        throw new IllegalArgumentException("Unsupported role definition attribute");
    }
}
