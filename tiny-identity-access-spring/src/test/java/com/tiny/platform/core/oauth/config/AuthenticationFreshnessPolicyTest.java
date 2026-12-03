package com.tiny.platform.core.oauth.config;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.junit.jupiter.api.Assertions.*;

class AuthenticationFreshnessPolicyTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(AuthenticationFreshnessConfiguration.class);

    @Test void bindsDefaultsWithoutChangingExistingBudgets() {
        context.run(c -> {
            assertNull(c.getStartupFailure());
            assertEquals(AuthenticationFreshnessPolicy.defaults(), c.getBean(AuthenticationFreshnessPolicy.class));
        });
    }
    @Test void bindsIndependentNonDefaultBudgets() {
        context.withPropertyValues("security.authentication.freshness.authentication=PT10M",
                "security.authentication.freshness.sensitive-totp=PT1M").run(c -> {
            assertNull(c.getStartupFailure());
            var policy = c.getBean(AuthenticationFreshnessPolicy.class);
            assertEquals(Duration.ofMinutes(10), policy.authentication());
            assertEquals(Duration.ofMinutes(1), policy.sensitiveTotp());
        });
    }
    @Test void rejectsInvalidBudgetsAtStartup() {
        for (String value : new String[]{"PT0S", "-PT1S", "not-a-duration"}) {
            context.withPropertyValues("security.authentication.freshness.sensitive-totp=" + value)
                    .run(c -> assertNotNull(c.getStartupFailure()));
        }
        assertThrows(IllegalArgumentException.class, () -> new AuthenticationFreshnessPolicy(null, Duration.ofMinutes(5)));
    }
    @Test void rejectsLegacyConfigurationRatherThanSilentlyExtendingItsBudget() {
        context.withPropertyValues("tiny.pbac.platform-role-approval.recent-authentication-age=PT1M")
                .run(c -> assertNotNull(c.getStartupFailure()));
    }
}
