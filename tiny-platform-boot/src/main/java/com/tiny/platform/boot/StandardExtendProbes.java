package com.tiny.platform.boot;

import jakarta.servlet.Filter;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.LivenessState;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;

/** Status-only probes on the actual HTTPS listener; never exposes Actuator details. */
@Configuration(proxyBeanMethods = false)
@Profile("standard-extend")
public class StandardExtendProbes {
    static int status(String method, String path, boolean live, boolean ready) {
        if (!("GET".equals(method) || "HEAD".equals(method))) return 0;
        return switch (path) {
            case "/livez" -> live ? 200 : 503;
            case "/readyz" -> ready ? 200 : 503;
            default -> 0;
        };
    }

    /** Current SQL head + immutable digest/codec/registered schema, never a notification or cache. */
    private static boolean compatibleCurrentPolicy(JdbcPolicyReleaseStore policies) {
        try { return policies.readActive().epoch() > 0; }
        catch (RuntimeException unavailableOrIncompatible) { return false; }
    }

    @Bean
    FilterRegistrationBean<Filter> standardExtendProbeFilter(ApplicationAvailability availability, JdbcPolicyReleaseStore policies) {
        Filter filter = (request, response, chain) -> {
            var req = (HttpServletRequest) request;
            var res = (HttpServletResponse) response;
            boolean readinessRequest = "/readyz".equals(req.getRequestURI())
                && ("GET".equals(req.getMethod()) || "HEAD".equals(req.getMethod()));
            int code = status(req.getMethod(), req.getRequestURI(),
                    availability.getLivenessState() == LivenessState.CORRECT,
                    availability.getReadinessState() == ReadinessState.ACCEPTING_TRAFFIC
                        && (!readinessRequest || compatibleCurrentPolicy(policies)));
            if (code == 0) { chain.doFilter(request, response); return; }
            res.setStatus(code);
            res.setContentType("application/json");
            res.setHeader("Cache-Control", "no-store");
            res.setHeader("X-Content-Type-Options", "nosniff");
            if (!"HEAD".equals(req.getMethod())) {
                res.getWriter().write(code == 200 ? "{\"status\":\"UP\"}" : "{\"status\":\"DOWN\"}");
            }
        };
        var registration = new FilterRegistrationBean<>(filter);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return registration;
    }
}
