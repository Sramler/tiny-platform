package com.tiny.platform.core.oauth.session;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class SessionStorePolicyValidatorTest {

    @Test
    void shouldAllowMemoryForDevelopment() {
        TinySessionProperties properties = properties(TinySessionProperties.StoreType.MEMORY);
        MockEnvironment environment = new MockEnvironment().withProperty("spring.profiles.active", "dev");
        environment.setActiveProfiles("dev");

        assertThatCode(() -> new SessionStorePolicyValidator(properties, environment).afterPropertiesSet())
                .doesNotThrowAnyException();
    }

    @Test
    void shouldRejectMemoryForProduction() {
        TinySessionProperties properties = properties(TinySessionProperties.StoreType.MEMORY);
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");

        assertThatThrownBy(() -> new SessionStorePolicyValidator(properties, environment).afterPropertiesSet())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jdbc 或 redis");
    }

    @Test
    void shouldAllowSharedStoresForProduction() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("server.request.header.forwarded.strategy", "web-server")
                .withProperty("server.servlet.session.cookie.secure", "true")
                .withProperty("server.servlet.session.cookie.http-only", "true");
        environment.setActiveProfiles("prod");

        assertThatCode(() -> new SessionStorePolicyValidator(
                properties(TinySessionProperties.StoreType.JDBC), environment).afterPropertiesSet())
                .doesNotThrowAnyException();
        assertThatCode(() -> new SessionStorePolicyValidator(
                properties(TinySessionProperties.StoreType.REDIS), environment).afterPropertiesSet())
                .doesNotThrowAnyException();
    }

    @Test
    void shouldRejectInsecureProductionCookieOverrides() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        assertThatThrownBy(() -> new SessionStorePolicyValidator(
                properties(TinySessionProperties.StoreType.JDBC), environment).afterPropertiesSet())
                .hasMessageContaining("Secure 和 HttpOnly");
        environment.withProperty("server.servlet.session.cookie.secure", "true")
                .withProperty("server.servlet.session.cookie.http-only", "true");
        assertThatThrownBy(() -> new SessionStorePolicyValidator(new TinySessionProperties(
                TinySessionProperties.StoreType.REDIS, null, null, false, "Strict", null),
                environment).afterPropertiesSet()).hasMessageContaining("Secure 和 HttpOnly");
    }

    @Test
    void sharedStoresUseSameConfiguredTimeout() {
        var properties = new TinySessionProperties(TinySessionProperties.StoreType.JDBC,
                null, null, true, "Strict", java.time.Duration.ofSeconds(45));
        var jdbc = org.mockito.Mockito.mock(org.springframework.session.jdbc.JdbcIndexedSessionRepository.class);
        var redis = org.mockito.Mockito.mock(org.springframework.session.data.redis.RedisSessionRepository.class);
        var configuration = new TinySessionStoreConfiguration();
        configuration.jdbcSessionTimeout(properties).customize(jdbc);
        configuration.redisSessionTimeout(properties).customize(redis);
        org.mockito.Mockito.verify(jdbc).setDefaultMaxInactiveInterval(java.time.Duration.ofSeconds(45));
        org.mockito.Mockito.verify(redis).setDefaultMaxInactiveInterval(java.time.Duration.ofSeconds(45));
        assertThatThrownBy(() -> new TinySessionProperties(null, null, null, false, null,
                java.time.Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
    }

    private static TinySessionProperties properties(TinySessionProperties.StoreType storeType) {
        return new TinySessionProperties(storeType, null, null, true, null, null);
    }

    @Test
    void shouldRejectTrustAllProxyAndFrameworkForwardingInProduction() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("server.request.header.forwarded.strategy", "web-server")
                .withProperty("server.servlet.session.cookie.secure", "true")
                .withProperty("server.servlet.session.cookie.http-only", "true");
        env.setActiveProfiles("prod");
        env.withProperty("server.tomcat.remoteip.internal-proxies", ".*");
        assertThatThrownBy(() -> new SessionStorePolicyValidator(
                properties(TinySessionProperties.StoreType.JDBC), env).afterPropertiesSet())
                .hasMessageContaining("可信代理");
        env.withProperty("server.tomcat.remoteip.internal-proxies", "127\\.0\\.0\\.1")
                .withProperty("server.request.header.forwarded.strategy", "framework");
        assertThatThrownBy(() -> new SessionStorePolicyValidator(
                properties(TinySessionProperties.StoreType.JDBC), env).afterPropertiesSet())
                .hasMessageContaining("web-server");
    }

    @Test
    void shouldRejectMissingDisabledOrLegacyForwardingInProduction() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("server.servlet.session.cookie.secure", "true")
                .withProperty("server.servlet.session.cookie.http-only", "true");
        environment.setActiveProfiles("prod");
        var validator = new SessionStorePolicyValidator(
                properties(TinySessionProperties.StoreType.JDBC), environment);

        assertThatThrownBy(validator::afterPropertiesSet).hasMessageContaining("web-server");
        environment.withProperty("server.request.header.forwarded.strategy", "none");
        assertThatThrownBy(validator::afterPropertiesSet).hasMessageContaining("web-server");
        environment.withProperty("server.request.header.forwarded.strategy", "web-server")
                .withProperty("server.forward-headers-strategy", "native");
        assertThatThrownBy(validator::afterPropertiesSet).hasMessageContaining("旧 server.forward-headers-strategy");
    }
}
