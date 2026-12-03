package com.tiny.platform.application.controller.audit;

import com.tiny.platform.infrastructure.auth.audit.service.*;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import java.util.Map;

final class AuthorizationAuditRetentionHttpSupport {
    private AuthorizationAuditRetentionHttpSupport() {}
    static ResponseEntity<Map<String,Object>> execute(AuthorizationAuditRetention retention,AuthorizationAuditQueries.Domain domain,int days,jakarta.servlet.http.HttpServletRequest request) {
        if(!domain.name().equals(TenantContext.getActiveScopeType()))throw new AccessDeniedException("Audit HTTP domain does not match current scope");
        if(request.getParameterMap().entrySet().stream().anyMatch(entry->!entry.getKey().equals("retentionDays")||entry.getValue().length!=1))
            throw new BusinessException(ErrorCode.INVALID_PARAMETER,"仅接受一个 retentionDays 参数，清理范围由当前作用域决定");
        if(days<1||days>3650)throw new BusinessException(ErrorCode.INVALID_PARAMETER,"保留天数必须为 1–3650");
        return ResponseEntity.ok(Map.of("deleted",retention.purge(days),"retentionDays",days));
    }
}
