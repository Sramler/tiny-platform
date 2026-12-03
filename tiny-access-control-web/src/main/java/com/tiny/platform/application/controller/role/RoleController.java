package com.tiny.platform.application.controller.role;

import com.tiny.platform.identityaccess.application.dto.role.RoleCreateUpdateDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleRequestDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleResponseDto;
import com.tiny.platform.infrastructure.auth.role.service.RoleService;
import com.tiny.platform.infrastructure.core.dto.PageResponse;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/sys/roles")
public class RoleController {
    private final RoleService roleService;
    public RoleController(RoleService roleService) { this.roleService = roleService; }

    @GetMapping
    public ResponseEntity<PageResponse<RoleResponseDto>> list(RoleRequestDto query, @PageableDefault Pageable pageable) {
        return ResponseEntity.ok(new PageResponse<>(roleService.roles(query, pageable)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<RoleResponseDto> get(@PathVariable("id") Long id) {
        return roleService.roleDetail(id).map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}/edit")
    public ResponseEntity<RoleCreateUpdateDto> editDetail(@PathVariable("id") long id) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(roleService.roleForEdit(id));
    }

    public record CreatedRole(long id) {}
    @PostMapping
    public ResponseEntity<CreatedRole> create(@RequestBody RoleDefinitionRequest dto) {
        return ResponseEntity.status(201).body(new CreatedRole(roleService.create(dto)));
    }
    @PutMapping("/{id}")
    public ResponseEntity<Void> update(@PathVariable("id") Long id, @RequestBody RoleDefinitionRequest dto) {
        roleService.update(id,dto);
        return ResponseEntity.noContent().build();
    }
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable("id") Long id) {
        roleService.delete(id);
        return ResponseEntity.noContent().build();
    }

    /**
     * 获取所有角色列表（不分页，适用于a-transfer）
     */
    @GetMapping("/all")
    public ResponseEntity<List<RoleResponseDto>> getAllRoles() {
        // 直接查全部
        return ResponseEntity.ok(roleService.roleOptions());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<org.springframework.http.ProblemDetail> invalidDefinition(IllegalArgumentException failure) {
        var problem=org.springframework.http.ProblemDetail.forStatusAndDetail(org.springframework.http.HttpStatus.BAD_REQUEST,
                "角色配置无效，请检查角色标识、名称及治理选项");
        problem.setProperty("code","INVALID_ROLE_DEFINITION");
        return ResponseEntity.badRequest().header("Cache-Control","no-store").body(problem);
    }

    // ==================== 角色权限分配API ====================

    @GetMapping("/{id}/permissions")
    public ResponseEntity<List<Long>> getRolePermissions(@PathVariable("id") Long id) {
        return ResponseEntity.ok(roleService.getPermissionIdsByRoleId(id));
    }

    @PatchMapping("/{id}/permissions")
    public ResponseEntity<Void> changeRolePermissions(@PathVariable("id") Long id,
            @RequestBody RolePermissionChangeRequest request) {
        roleService.changeRolePermissions(id, request.toDelta());
        return ResponseEntity.noContent().build();
    }

}
