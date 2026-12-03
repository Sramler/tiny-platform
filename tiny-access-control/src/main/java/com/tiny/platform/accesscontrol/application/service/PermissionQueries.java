package com.tiny.platform.accesscontrol.application.service;

import com.tiny.platform.accesscontrol.application.dto.PermissionManagementDtos.*;
import com.tiny.platform.accesscontrol.application.dto.PermissionOptionDto;
import java.util.*;

/** Current policy-filtered definition and binding projections. */
public interface PermissionQueries {
    List<PermissionListItemDto> list(String keyword,String moduleCode,Boolean enabled);
    Optional<PermissionDetailDto> detail(long permissionId);
    List<PermissionOptionDto> options(String keyword,int limit);
    List<PermissionRoleBindingDto> roles(long permissionId);
}
