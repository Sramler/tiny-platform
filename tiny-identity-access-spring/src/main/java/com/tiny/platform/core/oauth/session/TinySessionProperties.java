package com.tiny.platform.core.oauth.session;

import org.springframework.boot.context.properties.ConfigurationProperties;
import java.time.Duration;

@ConfigurationProperties(prefix = "tiny.session")
public record TinySessionProperties(
        StoreType storeType,
        String namespace,
        String tableName,
        boolean cookieSecure,
        String sameSite,
        Duration timeout) {

    public TinySessionProperties {
        storeType = storeType == null ? StoreType.MEMORY : storeType;
        namespace = hasText(namespace) ? namespace : "tiny-platform:session";
        tableName = hasText(tableName) ? tableName : "SPRING_SESSION";
        sameSite = hasText(sameSite) ? sameSite : "Lax";
        timeout = timeout == null ? Duration.ofMinutes(30) : timeout;
        if (timeout.getSeconds() < 1) {
            throw new IllegalArgumentException("Session timeout must be at least one second");
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public enum StoreType {
        MEMORY,
        JDBC,
        REDIS
    }
}
