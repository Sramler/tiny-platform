package com.tiny.platform.identityaccess.adapter.web.security;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.util.Arrays;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/** Adds RFC 6750 challenges to security denials handled inside MVC. */
@ControllerAdvice
public final class BearerChallengeResponseAdvice implements ResponseBodyAdvice<Object> {
    @Override
    public boolean supports(MethodParameter method, Class<? extends HttpMessageConverter<?>> converter) {
        var handler = method.getMethodAnnotation(ExceptionHandler.class);
        return handler != null && Arrays.stream(handler.value()).anyMatch(type ->
            VerifiedCredentialContext.Rejected.class.equals(type) || AuthorizationRejected.class.equals(type)
                || AccessDeniedException.class.isAssignableFrom(type));
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter method, MediaType contentType,
            Class<? extends HttpMessageConverter<?>> converter, ServerHttpRequest request, ServerHttpResponse response) {
        if (!(response instanceof ServletServerHttpResponse servletResponse)
                || response.getHeaders().containsHeader(HttpHeaders.WWW_AUTHENTICATE)
                || !isAuthenticatedBearerRequest(request)) {
            return body;
        }
        int status = servletResponse.getServletResponse().getStatus();
        if (status == 401) {
            response.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\"");
        } else if (status == 403) {
            boolean insufficientPrivileges = body instanceof ProblemDetail problem && problem.getProperties() != null
                && "NO_COMPLETE_AUTHORIZATION".equals(problem.getProperties().get("reason"));
            response.getHeaders().set(HttpHeaders.WWW_AUTHENTICATE,
                insufficientPrivileges ? "Bearer error=\"insufficient_scope\"" : "Bearer");
        }
        return body;
    }

    private static boolean isAuthenticatedBearerRequest(ServerHttpRequest request) {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt)
                || !jwt.isAuthenticated()) {
            return false;
        }
        String header = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        return header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)
            && header.substring(7).equals(jwt.getToken().getTokenValue());
    }
}
