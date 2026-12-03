package com.tiny.platform.tenantmanagement.adapter.web;
import com.tiny.platform.tenantmanagement.application.TenantAuthorizationSummaryQuery;
import com.tiny.platform.tenantmanagement.application.dto.TenantPermissionSummaryDto;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
@RestController
public final class TenantAuthorizationSummaryController {
    private final TenantAuthorizationSummaryQuery query;
    public TenantAuthorizationSummaryController(TenantAuthorizationSummaryQuery query){this.query=query;}
    @GetMapping("/sys/tenants/{id}/permission-summary")
    public ResponseEntity<TenantPermissionSummaryDto> read(@PathVariable("id")Long id){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(query.read(id));}
}
