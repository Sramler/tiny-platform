package com.tiny.platform.application.config;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.numbering.core.CurrentTenantProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class NumberingTenantConfiguration {

    @Bean
    @ConditionalOnMissingBean(CurrentTenantProvider.class)
    CurrentTenantProvider numberingCurrentTenantProvider() {
        return () -> {
            if (TenantContext.isPlatformScope()) {
                return null;
            }
            Long tenantId = TenantContext.getActiveTenantId();
            if (tenantId == null) {
                throw new IllegalStateException("active tenant is required for numbering");
            }
            return tenantId.toString();
        };
    }
}
