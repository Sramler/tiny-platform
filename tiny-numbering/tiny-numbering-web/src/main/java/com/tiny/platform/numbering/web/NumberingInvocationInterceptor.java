package com.tiny.platform.numbering.web;

import com.tiny.platform.numbering.api.NumberingFacade.Invocation;
import com.tiny.platform.numbering.core.NumberingInvocationContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;

public final class NumberingInvocationInterceptor implements HandlerInterceptor {
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        NumberingInvocationContext.set(new Invocation(
                "REST", authentication == null ? null : authentication.getName(),
                request.getHeader("X-Correlation-ID")));
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception exception) {
        NumberingInvocationContext.clear();
    }
}
