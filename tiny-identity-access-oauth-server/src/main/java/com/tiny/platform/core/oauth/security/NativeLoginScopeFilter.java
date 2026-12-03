package com.tiny.platform.core.oauth.security;

import com.tiny.platform.core.oauth.tenant.TenantContextFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Objects;
import org.springframework.web.filter.OncePerRequestFilter;

/** Resolves only the form-login scope before its provider; business credential admission follows verified Bearer authentication. */
public final class NativeLoginScopeFilter extends OncePerRequestFilter {
    private final TenantContextFilter tenant;
    public NativeLoginScopeFilter(TenantContextFilter tenant) { this.tenant=Objects.requireNonNull(tenant); }
    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        String path=request.getServletPath();
        if(path==null||path.isEmpty()){
            path=request.getRequestURI();String context=request.getContextPath();
            if(context!=null&&!context.isEmpty()&&path.startsWith(context))path=path.substring(context.length());
        }
        return !"POST".equalsIgnoreCase(request.getMethod())||!"/auth/login".equals(path);
    }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws ServletException,IOException {
        tenant.doFilter(request,response,chain);
    }
}
