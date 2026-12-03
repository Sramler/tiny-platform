package com.tiny.platform.application.controller.audit;

import com.tiny.platform.infrastructure.auth.audit.service.*;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/sys/audit/authorization")
public class AuthorizationAuditController extends AuthorizationAuditQueryController {
    private final AuthorizationAuditRetention retention;
    public AuthorizationAuditController(AuthorizationAuditQueries queries,AuthorizationAuditRetention retention) {
        super(queries,AuthorizationAuditQueries.Domain.TENANT);this.retention=retention;
    }
    @DeleteMapping("/purge")
    public ResponseEntity<Map<String,Object>> purge(@RequestParam(defaultValue="90")int retentionDays,jakarta.servlet.http.HttpServletRequest request) {
        return AuthorizationAuditRetentionHttpSupport.execute(retention,AuthorizationAuditQueries.Domain.TENANT,retentionDays,request);
    }
}
