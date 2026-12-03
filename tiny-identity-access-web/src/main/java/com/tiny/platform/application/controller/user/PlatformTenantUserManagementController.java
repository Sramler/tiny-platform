package com.tiny.platform.application.controller.user;

import com.tiny.platform.infrastructure.auth.user.dto.ScopedUserQuery;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformTenantUserQueries.MemberSummary;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformTenantUserQueries;
import com.tiny.platform.infrastructure.core.dto.PageResponse;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/platform/tenants/{tenantId}/users")
public class PlatformTenantUserManagementController {

    private final JdbcPlatformTenantUserQueries platformTenantUserManagementService;
    public PlatformTenantUserManagementController(JdbcPlatformTenantUserQueries platformTenantUserManagementService) {
        this.platformTenantUserManagementService=platformTenantUserManagementService;
    }

    @GetMapping
    public ResponseEntity<PageResponse<MemberSummary>> list(
        @PathVariable("tenantId") Long tenantId,
        @Valid ScopedUserQuery query,
        @PageableDefault(size = 10, sort = "id", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(new PageResponse<>(
            platformTenantUserManagementService.list(tenantId, query, pageable)
        ));
    }

    @GetMapping("/{userId}")
    public ResponseEntity<MemberSummary> get(
        @PathVariable("tenantId") Long tenantId,
        @PathVariable("userId") Long userId
    ) {
        return platformTenantUserManagementService.get(tenantId, userId)
            .map(dto->ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(dto))
            .orElse(ResponseEntity.notFound().build());
    }
}
