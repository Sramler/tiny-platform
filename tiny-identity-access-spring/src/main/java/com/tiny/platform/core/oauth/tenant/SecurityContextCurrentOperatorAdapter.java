package com.tiny.platform.core.oauth.tenant;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.tenantmanagement.application.port.CurrentOperatorReader;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class SecurityContextCurrentOperatorAdapter implements CurrentOperatorReader {

    @Override
    public OperatorSnapshot currentOperator() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof SecurityUser securityUser) {
            return new OperatorSnapshot(securityUser.getUserId(), securityUser.getUsername());
        }
        return new OperatorSnapshot(null, null);
    }
}
