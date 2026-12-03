package com.tiny.platform.core.oauth.config;

import org.springframework.security.web.savedrequest.HttpSessionRequestCache;

/** Only the authorization protocol needs server-side login continuation; SPA pages use redirect. */
public final class AuthorizationNavigationRequestCache extends HttpSessionRequestCache {
    public AuthorizationNavigationRequestCache() {
        setRequestMatcher(request -> "GET".equals(request.getMethod())
                && !"XMLHttpRequest".equalsIgnoreCase(request.getHeader("X-Requested-With"))
                && (request.getHeader("Sec-Fetch-Mode") == null
                    || "navigate".equals(request.getHeader("Sec-Fetch-Mode")))
                && isAuthorizationPath(request.getRequestURI().substring(request.getContextPath().length())));
    }

    static boolean isAuthorizationPath(String path) {
        return path != null && (path.equals("/oauth2/authorize")
                || path.matches("^/[a-z0-9][a-z0-9-]{1,31}/oauth2/authorize$"));
    }
}
