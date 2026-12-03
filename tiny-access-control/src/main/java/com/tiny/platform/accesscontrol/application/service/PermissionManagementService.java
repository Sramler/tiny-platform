package com.tiny.platform.accesscontrol.application.service;

import com.tiny.platform.accesscontrol.application.dto.PermissionManagementDtos;

import com.tiny.platform.accesscontrol.application.dto.PermissionManagementDtos.PermissionDetailDto;
import com.tiny.platform.accesscontrol.application.dto.PermissionManagementDtos.PermissionListItemDto;

import java.util.List;
import java.util.Optional;

public interface PermissionManagementService {

    List<PermissionListItemDto> list(String keyword, String moduleCode, Boolean enabled);

    Optional<PermissionDetailDto> get(Long permissionId);

    List<PermissionManagementDtos.PermissionRoleBindingDto> roles(Long permissionId);

    void updateEnabled(Long permissionId, boolean enabled);
}
