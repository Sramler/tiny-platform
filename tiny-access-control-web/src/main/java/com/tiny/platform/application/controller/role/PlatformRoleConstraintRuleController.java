package com.tiny.platform.application.controller.role;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.RoleCardinalityRuleDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleCardinalityRuleUpsertDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleConstraintViolationLogDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleHierarchyEdgeDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleHierarchyEdgeUpsertDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleMutexRuleDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleMutexRuleUpsertDto;
import com.tiny.platform.identityaccess.application.dto.role.RolePrerequisiteRuleDto;
import com.tiny.platform.identityaccess.application.dto.role.RolePrerequisiteRuleUpsertDto;
import com.tiny.platform.infrastructure.auth.role.service.RoleConstraintRuleAdminService;
import com.tiny.platform.infrastructure.auth.role.service.RoleConstraintViolationLogQueryService;
import com.tiny.platform.infrastructure.core.dto.PageResponse;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import jakarta.validation.Valid;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/platform/role-constraints")
public class PlatformRoleConstraintRuleController {

    private static final int VIOLATIONS_MAX_PAGE_SIZE = 200;

    private final RoleConstraintRuleAdminService adminService;
    private final com.tiny.platform.infrastructure.auth.role.service.RoleConstraintReadService ruleQueries;
    private final RoleConstraintViolationLogQueryService violationLogQueryService;

    public PlatformRoleConstraintRuleController(
        RoleConstraintRuleAdminService adminService,
        com.tiny.platform.infrastructure.auth.role.service.RoleConstraintReadService ruleQueries,
        RoleConstraintViolationLogQueryService violationLogQueryService
    ) {
        this.adminService = adminService;
        this.ruleQueries = ruleQueries;
        this.violationLogQueryService = violationLogQueryService;
    }

    @PostMapping("/hierarchy")
    public ResponseEntity<?> upsertHierarchy(@Valid @RequestBody RoleHierarchyEdgeUpsertDto dto) {
        requirePlatformScope();
        adminService.upsertPlatformRoleHierarchyEdge(dto.getChildRoleId(), dto.getParentRoleId());
        return ResponseEntity.ok().build();
    }

    @PostMapping("/mutex")
    public ResponseEntity<?> upsertMutex(@Valid @RequestBody RoleMutexRuleUpsertDto dto) {
        requirePlatformScope();
        adminService.upsertPlatformRoleMutex(dto.getRoleIdA(), dto.getRoleIdB());
        return ResponseEntity.ok().build();
    }

    @PostMapping("/prerequisite")
    public ResponseEntity<?> upsertPrerequisite(@Valid @RequestBody RolePrerequisiteRuleUpsertDto dto) {
        requirePlatformScope();
        adminService.upsertPlatformRolePrerequisite(dto.getRoleId(), dto.getRequiredRoleId());
        return ResponseEntity.ok().build();
    }

    @PostMapping("/cardinality")
    public ResponseEntity<?> upsertCardinality(@Valid @RequestBody RoleCardinalityRuleUpsertDto dto) {
        requirePlatformScope();
        adminService.upsertPlatformRoleCardinality(dto.getRoleId(), dto.getScopeType(), dto.getMaxAssignments());
        return ResponseEntity.ok().build();
    }

    @GetMapping("/hierarchy")
    public ResponseEntity<?> listHierarchy() {
        requirePlatformScope();
        List<RoleHierarchyEdgeDto> result = ruleQueries.hierarchy(true).stream()
            .map(e -> new RoleHierarchyEdgeDto(e.getChildRoleId(), e.getParentRoleId()))
            .toList();
        return ResponseEntity.ok(result);
    }

    @DeleteMapping("/hierarchy")
    public ResponseEntity<?> deleteHierarchy(@RequestParam("childRoleId") Long childRoleId,
                                             @RequestParam("parentRoleId") Long parentRoleId) {
        requirePlatformScope();
        adminService.deletePlatformRoleHierarchyEdge(childRoleId, parentRoleId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/mutex")
    public ResponseEntity<?> listMutex() {
        requirePlatformScope();
        List<RoleMutexRuleDto> result = ruleQueries.mutex(true).stream()
            .map(r -> new RoleMutexRuleDto(r.getLeftRoleId(), r.getRightRoleId()))
            .toList();
        return ResponseEntity.ok(result);
    }

    @DeleteMapping("/mutex")
    public ResponseEntity<?> deleteMutex(@RequestParam("roleIdA") Long roleIdA,
                                         @RequestParam("roleIdB") Long roleIdB) {
        requirePlatformScope();
        adminService.deletePlatformRoleMutex(roleIdA, roleIdB);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/prerequisite")
    public ResponseEntity<?> listPrerequisite() {
        requirePlatformScope();
        List<RolePrerequisiteRuleDto> result = ruleQueries.prerequisite(true).stream()
            .map(r -> new RolePrerequisiteRuleDto(r.getRoleId(), r.getRequiredRoleId()))
            .toList();
        return ResponseEntity.ok(result);
    }

    @DeleteMapping("/prerequisite")
    public ResponseEntity<?> deletePrerequisite(@RequestParam("roleId") Long roleId,
                                                @RequestParam("requiredRoleId") Long requiredRoleId) {
        requirePlatformScope();
        adminService.deletePlatformRolePrerequisite(roleId, requiredRoleId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/cardinality")
    public ResponseEntity<?> listCardinality() {
        requirePlatformScope();
        List<RoleCardinalityRuleDto> result = ruleQueries.cardinality(true).stream()
            .map(r -> new RoleCardinalityRuleDto(r.getRoleId(), r.getScopeType(), r.getMaxAssignments()))
            .toList();
        return ResponseEntity.ok(result);
    }

    @DeleteMapping("/cardinality")
    public ResponseEntity<?> deleteCardinality(@RequestParam("roleId") Long roleId,
                                               @RequestParam("scopeType") String scopeType) {
        requirePlatformScope();
        adminService.deletePlatformRoleCardinality(roleId, scopeType);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/violations")
    public ResponseEntity<?> listViolations(
        @RequestParam(value = "principalType", required = false) String principalType,
        @RequestParam(value = "principalId", required = false) Long principalId,
        @RequestParam(value = "scopeType", required = false) String scopeType,
        @RequestParam(value = "scopeId", required = false) Long scopeId,
        @RequestParam(value = "violationType", required = false) String violationType,
        @RequestParam(value = "violationCode", required = false) String violationCode,
        @RequestParam(value = "createdAtFrom", required = false) @DateTimeFormat(iso = ISO.DATE_TIME) LocalDateTime createdAtFrom,
        @RequestParam(value = "createdAtTo", required = false) @DateTimeFormat(iso = ISO.DATE_TIME) LocalDateTime createdAtTo,
        Pageable pageable
    ) {
        requirePlatformScope();
        Pageable safePageable = normalizeViolationsPageable(pageable);
        var page = violationLogQueryService
            .queryInPlatform(
                principalType,
                principalId,
                scopeType,
                scopeId,
                violationType,
                violationCode,
                createdAtFrom,
                createdAtTo,
                safePageable
            )
            .map(l -> new RoleConstraintViolationLogDto(
                l.getId(),
                l.getPrincipalType(),
                l.getPrincipalId(),
                l.getScopeType(),
                l.getScopeId(),
                l.getViolationType(),
                l.getViolationCode(),
                l.getDirectRoleIds(),
                l.getEffectiveRoleIds(),
                l.getDetails(),
                l.getCreatedAt()
            ));
        return ResponseEntity.ok(new PageResponse<>(page));
    }

    private Pageable normalizeViolationsPageable(Pageable pageable) {
        int pageNumber = Math.max(0, pageable.getPageNumber());
        int requestedSize = pageable.getPageSize();
        int size = requestedSize <= 0 ? 20 : Math.min(requestedSize, VIOLATIONS_MAX_PAGE_SIZE);
        Sort sort = pageable.getSort();
        if (sort == null || sort.isUnsorted()) {
            sort = Sort.by(Sort.Direction.DESC, "createdAt");
        }
        return PageRequest.of(pageNumber, size, sort);
    }

    private void requirePlatformScope() {
        if (!TenantContext.isPlatformScope()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅支持平台作用域访问");
        }
    }
}
