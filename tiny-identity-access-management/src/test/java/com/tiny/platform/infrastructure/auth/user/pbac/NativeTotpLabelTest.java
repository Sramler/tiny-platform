package com.tiny.platform.infrastructure.auth.user.pbac;

import java.net.URI;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NativeTotpLabelTest {
    private static final String SECRET="A".repeat(32);
    @Test void platformLabelUsesUsernameAndConsistentIssuer(){
        var uri=URI.create(JdbcNativeTotpCommands.enrollmentUri("platform_admin",SECRET));
        assertEquals("/TinyPlatform:platform_admin",uri.getPath());
        assertEquals("totp",uri.getHost());
        assertEquals("secret="+SECRET+"&issuer=TinyPlatform&algorithm=SHA1&digits=6&period=30",uri.getRawQuery());
    }
    @Test void tenantAndReservedCharactersCannotInjectUriParameters(){
        var uri=URI.create(JdbcNativeTotpCommands.enrollmentUri("张三+&?#/:name",SECRET));
        assertEquals("/TinyPlatform:张三+&?#/：name",uri.getPath());
        assertNull(uri.getFragment());
        assertFalse(uri.getRawQuery().contains("name"));
        assertFalse(uri.getRawPath().contains("+"));
    }
}
