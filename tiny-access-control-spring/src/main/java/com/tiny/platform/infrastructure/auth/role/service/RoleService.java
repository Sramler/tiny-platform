package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.identityaccess.application.dto.role.RoleCreateUpdateDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleRequestDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleResponseDto;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import java.util.List;
import java.util.Optional;

public interface RoleService {
    Page<RoleResponseDto> roles(RoleRequestDto query, Pageable pageable);
    Optional<RoleResponseDto> roleDetail(Long id);
    List<RoleResponseDto> roleOptions();
    RoleCreateUpdateDto roleForEdit(Long id);
    long create(RoleCreateUpdateDto dto);
    void update(Long id, RoleCreateUpdateDto dto);
    void delete(Long id);
    // 保存角色与权限的分配关系（主契约；CARD-13D 已移除按 resource carrier id 写入的兼容路径）
    void changeRolePermissions(Long roleId, com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta delta);

    // 获取角色已分配权限ID列表（主契约）
    List<Long> getPermissionIdsByRoleId(Long roleId);

}
