package com.tiny.platform.core.oauth.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Independent recency budgets; neither changes the original verification timestamp. */
@ConfigurationProperties("security.authentication.freshness")
public record AuthenticationFreshnessPolicy(
        @DefaultValue("PT30M") Duration authentication,
        @DefaultValue("PT5M") Duration sensitiveTotp) {
    public AuthenticationFreshnessPolicy {
        requirePositive(authentication);
        requirePositive(sensitiveTotp);
    }
    private static void requirePositive(Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("Authentication freshness must be a positive duration");
        }
    }
    public static AuthenticationFreshnessPolicy defaults() {
        return new AuthenticationFreshnessPolicy(Duration.ofMinutes(30), Duration.ofMinutes(5));
    }
}
