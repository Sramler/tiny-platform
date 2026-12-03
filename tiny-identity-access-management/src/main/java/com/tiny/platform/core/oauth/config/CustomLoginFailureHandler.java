package com.tiny.platform.core.oauth.config;

import com.tiny.platform.core.oauth.security.RedirectPathSanitizer;
import com.tiny.platform.core.oauth.service.AuthenticationAuditService;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;

/** Failed transport attempts never mutate shared identity or mint trusted actor evidence. */
public final class CustomLoginFailureHandler implements AuthenticationFailureHandler {
    private static final Logger logger = LoggerFactory.getLogger(CustomLoginFailureHandler.class);
    private final AuthenticationAuditService audit;
    public CustomLoginFailureHandler(AuthenticationAuditService audit) {
        this.audit = Objects.requireNonNull(audit, "authentication audit");
    }
    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException exception) throws IOException, ServletException {
        String username = request.getParameter("username");
        if (username != null && !username.isBlank()) {
            // Caller text is an attempted account name, never an authenticated actor ID.
            String boundedUsername = username.length() <= 128 ? username : username.substring(0, 128);
            try {
                audit.recordLoginFailure(boundedUsername, null, "LOCAL", "PASSWORD", request);
            } catch (RuntimeException unavailable) {
                // Authentication remains denied; no success, fallback identity write or material log.
                logger.error("Failed authentication audit unavailable");
            }
        }
        String destination = RedirectPathSanitizer.sanitize(request.getParameter("redirect"), request);
        String url = "/login?error=true";
        if (destination != null && !destination.isBlank() && !"/".equals(destination)) {
            url += "&redirect=" + URLEncoder.encode(destination, StandardCharsets.UTF_8);
        }
        // Request-local handler prevents another concurrent failure replacing this redirect URL.
        new SimpleUrlAuthenticationFailureHandler(url).onAuthenticationFailure(request, response, exception);
    }
}
