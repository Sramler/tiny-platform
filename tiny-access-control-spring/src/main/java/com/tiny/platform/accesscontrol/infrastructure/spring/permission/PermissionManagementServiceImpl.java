package com.tiny.platform.accesscontrol.infrastructure.spring.permission;

import com.tiny.platform.accesscontrol.application.service.*;
import com.tiny.platform.accesscontrol.application.dto.PermissionManagementDtos.*;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
public class PermissionManagementServiceImpl implements PermissionManagementService {
    private final PermissionQueries queries;
    private final PermissionStatusChanges changes;
    public PermissionManagementServiceImpl(PermissionQueries queries,PermissionStatusChanges changes){this.queries=Objects.requireNonNull(queries);this.changes=Objects.requireNonNull(changes);}
    @Override public List<PermissionListItemDto> list(String keyword,String moduleCode,Boolean enabled){return queries.list(keyword,moduleCode,enabled);}
    @Override public Optional<PermissionDetailDto> get(Long permissionId){positive(permissionId);return queries.detail(permissionId);}
    @Override public List<PermissionRoleBindingDto> roles(Long permissionId){positive(permissionId);return queries.roles(permissionId);}
    @Override public void updateEnabled(Long permissionId,boolean enabled){positive(permissionId);changes.update(permissionId,enabled);}
    private static void positive(Long id){if(id==null||id<=0)throw new IllegalArgumentException("Positive permission ID required");}
}
