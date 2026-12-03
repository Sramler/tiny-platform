package com.tiny.platform.application.controller.audit;

import com.tiny.platform.infrastructure.auth.audit.service.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import java.util.Map;

@RestController
@RequestMapping("/platform/audit/authorization")
public class PlatformAuthorizationAuditController extends AuthorizationAuditQueryController {
    private final AuthorizationAuditRetention retention;
    public PlatformAuthorizationAuditController(AuthorizationAuditQueries queries,AuthorizationAuditRetention retention) {super(queries,AuthorizationAuditQueries.Domain.PLATFORM);this.retention=retention;}
    @DeleteMapping("/purge")
    public ResponseEntity<Map<String,Object>> purge(@RequestParam(defaultValue="90")int retentionDays,jakarta.servlet.http.HttpServletRequest request) {
        return AuthorizationAuditRetentionHttpSupport.execute(retention,AuthorizationAuditQueries.Domain.PLATFORM,retentionDays,request);
    }
}
