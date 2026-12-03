package com.tiny.platform.infrastructure.auth.role.service;


import com.tiny.platform.identityaccess.application.dto.role.RoleCreateUpdateDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleRequestDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleResponseDto;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Service
public class RoleServiceImpl implements RoleService {
    private final com.tiny.platform.identityaccess.application.service.RoleQueries roleQueries;
    private final com.tiny.platform.identityaccess.application.service.RolePermissionChanges permissionChanges;
    private final com.tiny.platform.identityaccess.application.service.RolePermissionQueries permissionQueries;
    private final com.tiny.platform.identityaccess.application.service.RoleDefinitions definitions;
    public RoleServiceImpl(com.tiny.platform.identityaccess.application.service.RoleQueries roleQueries,
                           com.tiny.platform.identityaccess.application.service.RolePermissionChanges permissionChanges,
                           com.tiny.platform.identityaccess.application.service.RolePermissionQueries permissionQueries,
                           com.tiny.platform.identityaccess.application.service.RoleDefinitions definitions) {
        this.definitions=Objects.requireNonNull(definitions);
        this.permissionQueries=java.util.Objects.requireNonNull(permissionQueries);
        this.permissionChanges=java.util.Objects.requireNonNull(permissionChanges);
        this.roleQueries=java.util.Objects.requireNonNull(roleQueries);
    }

    @Override
    public Page<RoleResponseDto> roles(RoleRequestDto query, Pageable pageable) {
        if(pageable==null || pageable.isUnpaged())throw new IllegalArgumentException("Paged role query required");
        var result=roleQueries.list(query,pageable.getPageNumber(),pageable.getPageSize());
        return new PageImpl<>(result.records(),pageable,result.total());
    }

    @Override public Optional<RoleResponseDto> roleDetail(Long id) {
        if(id==null)throw new IllegalArgumentException("Positive role ID required");
        return roleQueries.detail(id);
    }
    @Override public List<RoleResponseDto> roleOptions() { return roleQueries.options(); }

    @Override public RoleCreateUpdateDto roleForEdit(Long id) {
        if (id == null) throw new IllegalArgumentException("Positive role ID required");
        return definitions.readForEdit(id);
    }

    @Override public long create(RoleCreateUpdateDto dto) { return definitions.create(dto); }
    @Override public void update(Long id, RoleCreateUpdateDto dto) {
        if(id==null)throw new IllegalArgumentException("Positive role ID required");
        definitions.update(id,dto);
    }
    @Override public void delete(Long id) {
        if(id==null)throw new IllegalArgumentException("Positive role ID required");
        definitions.delete(id);
    }

    @Override
    public void changeRolePermissions(Long roleId, com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta delta) {
        if(roleId==null)throw new IllegalArgumentException("Positive role ID required");
        permissionChanges.change(roleId,delta);
    }

    @Override
    public List<Long> getPermissionIdsByRoleId(Long roleId) {
        if(roleId==null)throw new IllegalArgumentException("Positive role ID required");
        return permissionQueries.visiblePermissionIds(roleId);
    }

}
