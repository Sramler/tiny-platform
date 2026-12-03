package com.tiny.platform.tenantmanagement.infrastructure.spring;

import com.tiny.platform.tenantmanagement.infrastructure.spring.configuration.RetiredTenantTemplateConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class RetiredTenantTemplateConfigurationTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
        .withUserConfiguration(RetiredTenantTemplateConfiguration.class);

    @Test
    void currentConfigurationRequiresNoDatabaseOrAutomaticGranting() {
        context.run(application -> assertThat(application).hasNotFailed()
            .hasSingleBean(RetiredTenantTemplateConfiguration.class));
    }

    @Test
    void explicitlyDisabledHistoricalSettingIsHarmless() {
        context.withPropertyValues("tiny.platform.tenant.auto-initialize-platform-template-if-missing=false",
            "tiny.platform.tenant.platform-tenant-code=")
            .run(application -> assertThat(application).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "tiny.platform.tenant.auto-initialize-platform-template-if-missing=true",
        "tiny.platform.tenant.platform-tenant-code=default"
    })
    void historicalAutoCopyCannotBeSilentlyReenabled(String setting) {
        context.withPropertyValues(setting).run(application -> {
            assertThat(application).hasFailed();
            assertThat(application.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class)
                .hasStackTraceContaining("explicitly selected published native baseline");
        });
    }
}
