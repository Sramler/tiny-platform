package com.tiny.platform.boot;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(
    classes = TinyPlatformBootApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.MOCK,
    properties = {
        "spring.liquibase.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:oauth2-schema-h2.sql",
        "spring.sql.init.data-locations=optional:classpath:startup-no-data.sql",
        "spring.quartz.auto-startup=false",
        "spring.task.scheduling.enabled=false",
        "authentication.jwt.public-key-path=classpath:keys/public.pem",
        "authentication.jwt.private-key-path=classpath:keys/private.pem",
        "authentication.clients[0].client-id=startup-smoke",
        "authentication.clients[0].client-secret=startup-smoke-secret",
        "authentication.clients[0].authentication-methods[0]=client_secret_basic",
        "authentication.clients[0].grant-types[0]=client_credentials",
        "authentication.clients[0].scopes[0]=startup-smoke"
    }
)
@ActiveProfiles("test")
class TinyPlatformBootStartupTest {

    @Test
    void applicationContextStartsWithoutLegacyOauthHost() {
        assertThrows(ClassNotFoundException.class,
            () -> Class.forName("com.tiny.platform.OauthServerApplication"));
    }
}
