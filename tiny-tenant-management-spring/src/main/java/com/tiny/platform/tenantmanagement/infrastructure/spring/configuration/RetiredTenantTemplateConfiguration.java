package com.tiny.platform.tenantmanagement.infrastructure.spring.configuration;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/** Reject removed implicit-copy settings instead of silently ignoring an operator's request. */
@Component
public final class RetiredTenantTemplateConfiguration implements InitializingBean {
    private final Environment environment;

    public RetiredTenantTemplateConfiguration(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        if (Boolean.TRUE.equals(environment.getProperty(
                "tiny.platform.tenant.auto-initialize-platform-template-if-missing", Boolean.class))
                || StringUtils.hasText(environment.getProperty("tiny.platform.tenant.platform-tenant-code"))) {
            throw new IllegalStateException("Implicit platform/tenant template copying is retired; remove "
                + "tiny.platform.tenant.auto-initialize-platform-template-if-missing and "
                + "tiny.platform.tenant.platform-tenant-code. Tenant initialization requires an explicitly "
                + "selected published native baseline through the governed onboarding workflow.");
        }
    }
}
