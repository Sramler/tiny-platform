package com.tiny.platform.identityaccess.infrastructure.spring.scope;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.ActiveScopeReader;
import org.springframework.stereotype.Component;

/** Adapts the shared request scope context to the Identity and Access application port. */
@Component
public class TenantContextActiveScopeReader implements ActiveScopeReader {

    @Override
    public boolean isPlatformScope() {
        return TenantContext.isPlatformScope();
    }
}
