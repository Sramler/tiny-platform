package com.tiny.platform.core.oauth.session;

import java.util.Arrays;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;

final class SessionStorePolicyValidator implements InitializingBean {

    private final TinySessionProperties properties;
    private final Environment environment;

    SessionStorePolicyValidator(TinySessionProperties properties, Environment environment) {
        this.properties = properties;
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        boolean production = Arrays.stream(environment.getActiveProfiles())
                .anyMatch("prod"::equalsIgnoreCase);
        if (production && properties.storeType() == TinySessionProperties.StoreType.MEMORY) {
            throw new IllegalStateException(
                    "prod profile 禁止使用 tiny.session.store-type=memory；请选择 jdbc 或 redis");
        }
        if (production && (!properties.cookieSecure()
                || !environment.getProperty("server.servlet.session.cookie.secure", Boolean.class, false)
                || !environment.getProperty("server.servlet.session.cookie.http-only", Boolean.class, false))) {
            throw new IllegalStateException("prod Session Cookie 必须同时启用 Secure 和 HttpOnly");
        }
        if (production && !java.util.Set.of("Strict", "Lax").contains(properties.sameSite())) {
            throw new IllegalStateException("同源 prod Session SameSite 必须为 Strict 或 Lax");
        }
        if (production && (environment.containsProperty("server.forward-headers-strategy")
                || !"web-server".equals(environment.getProperty("server.request.header.forwarded.strategy")))) {
            throw new IllegalStateException(
                    "prod 必须使用 server.request.header.forwarded.strategy=web-server 并配置可信代理；不得配置旧 server.forward-headers-strategy");
        }
        String proxies = environment.getProperty("server.tomcat.remoteip.internal-proxies", "127\\.0\\.0\\.1|::1");
        if (production && (proxies.isBlank() || ".*".equals(proxies) || ".+".equals(proxies))) {
            throw new IllegalStateException("prod 不得使用空值或全匹配可信代理规则");
        }
    }
}
