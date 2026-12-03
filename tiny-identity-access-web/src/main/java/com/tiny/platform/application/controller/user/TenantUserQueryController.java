package com.tiny.platform.application.controller.user;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantUserQueries;
import com.tiny.platform.infrastructure.auth.user.dto.*;
import com.tiny.platform.identityaccess.application.model.ScopedUserSummary;
import com.tiny.platform.infrastructure.core.dto.PageResponse;
import jakarta.validation.Valid;
import org.springframework.data.domain.*;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/sys/users")
public class TenantUserQueryController {
    private final JdbcTenantUserQueries queries;
    public TenantUserQueryController(JdbcTenantUserQueries queries){this.queries=queries;}
    @GetMapping public ResponseEntity<PageResponse<ScopedUserSummary>> list(@Valid ScopedUserQuery query,@PageableDefault(size=10,sort="id",direction=Sort.Direction.DESC) Pageable pageable){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new PageResponse<>(queries.read(query,pageable)));}
}
