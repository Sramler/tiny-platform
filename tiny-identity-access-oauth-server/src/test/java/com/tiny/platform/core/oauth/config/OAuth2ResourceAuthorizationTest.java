package com.tiny.platform.core.oauth.config;

import com.tiny.platform.core.oauth.security.NativeAccessTokenAudience;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationException;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeRequestAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.InMemoryRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class OAuth2ResourceAuthorizationTest {
    private static final String CALLBACK = "https://client.example/callback";
    private final OAuth2AuthorizationService authorizations = mock(OAuth2AuthorizationService.class);
    private final OAuth2AuthorizationConsentService consents = mock(OAuth2AuthorizationConsentService.class);
    private final RegisteredClient client = RegisteredClient.withId("internal")
            .clientId("client")
            .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
            .redirectUri(CALLBACK)
            .scope("openid")
            .build();
    private final OAuth2AuthorizationCodeRequestAuthenticationProvider provider =
            new OAuth2AuthorizationCodeRequestAuthenticationProvider(new InMemoryRegisteredClientRepository(client), authorizations, consents);

    OAuth2ResourceAuthorizationTest() {
        provider.setAuthenticationValidator(AuthorizationServerConfig.resourceRequestValidator());
    }

    @Test
    void invalidResourcesFailBeforeLoginConsentOrAuthorizationStorage() {
        for (Object value : List.of("", "urn:unknown", new String[] {
                NativeAccessTokenAudience.PLATFORM, NativeAccessTokenAudience.NUMBERING})) {
            var failure = assertThrows(OAuth2AuthorizationCodeRequestAuthenticationException.class,
                    () -> provider.authenticate(request(CALLBACK, Map.of("resource", value))));
            assertEquals("invalid_target", failure.getError().getErrorCode());
            assertEquals(CALLBACK, failure.getAuthorizationCodeRequestAuthentication().getRedirectUri());
            assertEquals("state", failure.getAuthorizationCodeRequestAuthentication().getState());
        }
        verifyNoInteractions(authorizations, consents);
    }

    @Test
    void registeredRedirectValidationStillPrecedesResourceValidation() {
        var failure = assertThrows(OAuth2AuthorizationCodeRequestAuthenticationException.class,
                () -> provider.authenticate(request("https://wrong.example/callback", Map.of("resource", ""))));
        assertEquals("invalid_request", failure.getError().getErrorCode());
        verifyNoInteractions(authorizations, consents);
    }

    @Test
    void supportedAndOmittedResourcesContinueToAuthentication() {
        for (Map<String, Object> parameters : List.<Map<String, Object>>of(
                Map.of(), Map.of("resource", NativeAccessTokenAudience.NUMBERING))) {
            var failure = assertThrows(OAuth2AuthorizationCodeRequestAuthenticationException.class,
                    () -> provider.authenticate(request(CALLBACK, parameters)));
            assertEquals("login_required", failure.getError().getErrorCode());
        }
        verifyNoInteractions(authorizations, consents);
    }

    private OAuth2AuthorizationCodeRequestAuthenticationToken request(String redirect, Map<String, Object> additional) {
        var anonymous = new AnonymousAuthenticationToken("key", "anonymous",
                AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));
        var parameters = new HashMap<>(additional);
        parameters.put("prompt", "none");
        parameters.put("code_challenge", "A".repeat(43));
        parameters.put("code_challenge_method", "S256");
        return new OAuth2AuthorizationCodeRequestAuthenticationToken(
                "https://issuer.example/oauth2/authorize", client.getClientId(), anonymous,
                redirect, "state", Set.of("openid"), parameters);
    }
}
