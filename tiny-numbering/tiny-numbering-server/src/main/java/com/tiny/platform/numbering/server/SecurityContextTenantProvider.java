package com.tiny.platform.numbering.server;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.numbering.core.CurrentTenantProvider;
import org.springframework.stereotype.Component;

@Component
public final class SecurityContextTenantProvider implements CurrentTenantProvider {
    @Override public String currentTenantId(){
        var admitted=VerifiedCredentialContext.current();
        if(admitted==null||admitted.kind()!=VerifiedCredentialContext.Kind.REQUEST||!admitted.scopeType().equals(TenantContext.getActiveScopeType())||!java.util.Objects.equals(admitted.tenantId(),TenantContext.getActiveTenantId())||!java.util.Objects.equals(admitted.scopeId(),TenantContext.getActiveScopeId()))throw new IllegalStateException("Admitted native caller required");
        return "PLATFORM".equals(admitted.scopeType())?null:admitted.tenantId().toString();
    }
}
