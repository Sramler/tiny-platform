package com.tiny.platform.application.controller.user;

import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserCreateDto;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserDetailDto;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserListItemDto;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserRoleDto;
import com.tiny.platform.infrastructure.auth.user.service.PlatformUserManagementService;
import com.tiny.platform.infrastructure.core.dto.PageResponse;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/platform/users")
public class PlatformUserManagementController {

    private final PlatformUserManagementService platformUserManagementService;

    public PlatformUserManagementController(PlatformUserManagementService platformUserManagementService) {
        this.platformUserManagementService = platformUserManagementService;
    }

    @GetMapping
    public ResponseEntity<PageResponse<PlatformUserListItemDto>> list(
        @RequestParam(value = "keyword", required = false) String keyword,
        @RequestParam(value = "enabled", required = false) Boolean enabled,
        @RequestParam(value = "status", required = false) String status,
        @PageableDefault(size = 10, sort = "updatedAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(new PageResponse<>(
            platformUserManagementService.list(keyword, enabled, status, pageable)
        ));
    }

    /** Minimal account reference projection; list policies still filter records before paging. */
    @GetMapping("/reference-options")
    public ResponseEntity<List<PlatformUserReference>> referenceOptions(
        @RequestParam("keyword") String keyword) {
        if (keyword == null || keyword.isBlank() || keyword.strip().length() > 128) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请输入1至128位账号查询条件");
        }
        var readable = platformUserManagementService.list(
            keyword.strip(), null, null, PageRequest.of(0, 20, Sort.by("userId").ascending()));
        return ResponseEntity.ok(readable.getContent().stream()
            .map(user -> new PlatformUserReference(user.userId(), user.username(), user.displayName()))
            .toList());
    }

    public record PlatformUserReference(@com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING) Long userId, String username, String displayName) { }

    @GetMapping("/{id}")
    public ResponseEntity<PlatformUserDetailDto> get(@PathVariable("id") Long id) {
        return platformUserManagementService.get(id)
            .map(ResponseEntity::ok)
            .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}/roles")
    public ResponseEntity<List<PlatformUserRoleDto>> getRoles(@PathVariable("id") Long id) {
        return ResponseEntity.ok(platformUserManagementService.getRoles(id));
    }

    @PostMapping
    public ResponseEntity<Void> create(@RequestBody PlatformUserCreateRequest request) {
        if (request == null || request.userId() == null || request.userId() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请求体必须提供合法 userId");
        }
        platformUserManagementService.create(
            new PlatformUserCreateDto(request.userId(), request.displayName(), request.status())
        );
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/batch-delete")
    public ResponseEntity<Void> batchDelete(@RequestBody com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserBatchDeleteCommand command) {
        platformUserManagementService.batchDelete(command);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<Void> updateStatus(@PathVariable("id") Long id,
                                             @RequestBody PlatformUserStatusUpdateRequest request) {
        if (request == null || request.status() == null || request.status().isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "请求体必须提供 status");
        }
        platformUserManagementService.updateStatus(id, request.status());
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{id}/roles")
    public ResponseEntity<Void> changeRoles(@PathVariable("id")Long id,@RequestBody PlatformUserRolesChangeRequest request) {
        platformUserManagementService.changeRoles(id,delta(request));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/roles/precheck")
    public ResponseEntity<Void> precheckRoleChange(@PathVariable("id")Long id,@RequestBody PlatformUserRolesChangeRequest request) {
        platformUserManagementService.precheckRoleChange(id,delta(request));
        return ResponseEntity.noContent().build();
    }

    private static com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta delta(PlatformUserRolesChangeRequest request) {
        if(request==null)throw BusinessException.validationError("请求体不能为空");
        return new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(request.addRoleIds(),request.removeRoleIds(),request.activationReviewDigest());
    }

    public record PlatformUserCreateRequest(Long userId, String displayName, String status) {
    }

    public record PlatformUserStatusUpdateRequest(String status) {
    }

    public record PlatformUserRolesChangeRequest(List<Long> addRoleIds,List<Long> removeRoleIds,String activationReviewDigest) {
        public PlatformUserRolesChangeRequest(List<Long> addRoleIds,List<Long> removeRoleIds){this(addRoleIds,removeRoleIds,null);}
    }
}
