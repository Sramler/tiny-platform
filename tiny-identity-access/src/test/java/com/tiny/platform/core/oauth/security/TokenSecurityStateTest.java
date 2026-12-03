package com.tiny.platform.core.oauth.security;

import com.tiny.platform.identityaccess.domain.security.TokenSecurityState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class TokenSecurityStateTest {
    @Test void preservesIndependentGlobalAndScopeVersions() {
        TokenSecurityState state = new TokenSecurityState(7L, 2L, "TENANT", 2L, "v3", LocalDateTime.MIN, 3, 5);
        assertEquals(3, state.globalTokenVersion());
        assertEquals(5, state.scopeTokenVersion());
        assertEquals("v3", state.tokenSecurityVersion());
    }
}
