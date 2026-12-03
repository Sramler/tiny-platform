package com.tiny.platform.core.oauth.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class AuthorizationNavigationRequestCacheTest {
    @Test
    void apiAndFetchRequestsNeverCreateLoginContinuation() {
        for (String path : new String[]{"/sys/users/current", "/platform/users", "/oauth2/authorize"}) {
            var request = new MockHttpServletRequest("GET", path);
            request.addHeader("Sec-Fetch-Mode", "cors");
            var cache = new AuthorizationNavigationRequestCache();
            var response = new MockHttpServletResponse();
            cache.saveRequest(request, response);
            assertThat(cache.getRequest(request, response)).isNull();
        }
    }

    @Test
    void authorizationNavigationPreservesClientAndStateIncludingTenantIssuer() {
        for (String path : new String[]{"/oauth2/authorize", "/default/oauth2/authorize"}) {
            var request = new MockHttpServletRequest("GET", path);
            request.addHeader("Sec-Fetch-Mode", "navigate");
            request.setQueryString("client_id=web&state=original-state");
            var response = new MockHttpServletResponse();
            var cache = new AuthorizationNavigationRequestCache();
            cache.saveRequest(request, response);
            assertThat(cache.getRequest(request, response).getRedirectUrl())
                    .contains(path, "client_id=web", "state=original-state");
        }
    }
}
