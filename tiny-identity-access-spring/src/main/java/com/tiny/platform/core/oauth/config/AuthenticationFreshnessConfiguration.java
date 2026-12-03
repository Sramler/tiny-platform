package com.tiny.platform.core.oauth.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthenticationFreshnessPolicy.class)
public class AuthenticationFreshnessConfiguration {
    public AuthenticationFreshnessConfiguration(Environment environment) {
        if (environment.containsProperty("tiny.pbac.platform-role-approval.recent-authentication-age")) {
            throw new IllegalStateException("Migrate tiny.pbac.platform-role-approval.recent-authentication-age to security.authentication.freshness.sensitive-totp; legacy freshness configuration is not accepted");
        }
    }
}
