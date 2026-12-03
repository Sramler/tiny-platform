package com.tiny.platform.core.oauth.tenant;

import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.tenantmanagement.application.port.TenantGovernanceAuditWriter;
import org.springframework.stereotype.Component;

@Component
public class AuthorizationTenantGovernanceAuditAdapter implements TenantGovernanceAuditWriter {

    private final AuthorizationAuditService auditService;

    public AuthorizationTenantGovernanceAuditAdapter(AuthorizationAuditService auditService) {
        this.auditService = auditService;
    }

    @Override
    public void write(AuditEvent event) {
        auditService.log(
            event.eventType(),
            event.tenantId(),
            event.targetUserId(),
            event.roleId(),
            event.scopeType(),
            event.scopeId(),
            event.module(),
            event.resourcePermission(),
            event.eventDetail(),
            event.result(),
            event.resultReason()
        );
    }
}
