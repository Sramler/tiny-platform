package com.tiny.platform.core.oauth.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Redirect checks use the same real SessionManager and original-proof HTTP fixture. */
class SecurityControllerRedirectTest {
    private final SecurityControllerTest fixture = new SecurityControllerTest();
    @BeforeEach void prepare() { fixture.prepare(); }
    @AfterEach void clear() { fixture.clear(); }
    @Test void verifiedFormKeepsInternalAuthorizeDestination() throws Exception {
        String location = submit("/oauth2/authorize?client_id=web&scope=openid");
        assertTrue(location.startsWith("/oauth2/authorize?"));
        assertTrue(location.contains("client_id=web"));
    }
    @Test void externalDestinationFallsBackToRootAfterGenuineVerification() throws Exception {
        String location = submit("https://external.invalid/callback");
        assertFalse(location.contains("external.invalid"));
        assertTrue(location.contains("redirect=%2F"));
    }
    @Test void protocolRelativeDestinationCannotLeaveApplication() throws Exception {
        String location = submit("//external.invalid/callback");
        assertFalse(location.contains("external.invalid"));
        assertTrue(location.contains("redirect=%2F"));
    }
    private String submit(String destination) throws Exception {
        return fixture.mvc.perform(post("/self/security/totp/check-form")
            .session(fixture.session).param("totpCode", "123456").param("redirect", destination))
            .andExpect(status().is3xxRedirection()).andReturn().getResponse().getHeader("Location");
    }
}
