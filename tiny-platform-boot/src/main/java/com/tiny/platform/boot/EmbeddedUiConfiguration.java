package com.tiny.platform.boot;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.regex.Pattern;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.io.ClassPathResource;

/** Public, immutable UI assets only. Business/API requests retain the existing security chain. */
@Configuration(proxyBeanMethods = false)
@Profile("all-in-one")
public class EmbeddedUiConfiguration {
    // Keep collision paths aligned with the UI devBackendProxy route contract.
    private static final Pattern PAGES = Pattern.compile(
        "^(/|/login|/bootstrap|/exception/(400|401|403|404|500|503)|/system(?:/[^.]*)?"
        + "|/self/security/totp-(bind|verify)"
        + "|/platform(?:/(?:audit(?:/(?:authentication|authorization))?|token-debug|tenants(?:/[^/]+)?|permissions|(?:template-)?roles|users(?:/(?:governance|tenant-stewardship))?|role-assignment-requests|role-constraints(?:/(?:hierarchy|mutex|prerequisite|cardinality|violations))?|dicts(?:/(?:type|item|overrides))?|scheduling(?:/(?:chain(?:/(?:detail|history))?|task|task-type|history|audit))?|process(?:/(?:modeling|deployment|definition|instance|task))?))?"
        + "|/scheduling(?:/(?:chain(?:/(?:detail|history))?|task|task-type|history|audit))?"
        + "|/process(?:/(?:modeling|deployment|definition|instance|task))?"
        + "|/export(?:/(?:task|testData|examples?))?)$");

    static String resourcePath(String method, String path, String destination, String mode, String accept) {
        if (!("GET".equals(method) || "HEAD".equals(method))
            || path.contains("..") || path.contains("\\") || path.contains("%")) return null;
        if (path.startsWith("/assets/") || path.equals("/favicon.ico") || path.equals("/preboot.js")) {
            return "static" + path;
        }
        if (path.equals("/index.html")) return "static/index.html";
        boolean document = destination != null && !destination.isBlank()
            ? destination.equals("document") || destination.equals("iframe")
            : (mode == null || mode.isBlank() || mode.equals("navigate"))
                && accept != null && (accept.contains("text/html") || accept.contains("application/xhtml+xml"));
        return document && PAGES.matcher(path).matches() ? "static/index.html" : null;
    }

    static String pageRedirect(String method, String path) {
        return ("GET".equals(method) || "HEAD".equals(method)) && "/auth/login".equals(path)
            ? "/login"
            : null;
    }

    @Bean
    FilterRegistrationBean<Filter> embeddedUi() {
        if (!new ClassPathResource("static/index.html").exists()) {
            throw new IllegalStateException("all-in-one requires UI assets packaged with Maven -Pall-in-one");
        }
        Filter filter = (request, response, chain) -> {
            HttpServletRequest req = (HttpServletRequest) request;
            HttpServletResponse res = (HttpServletResponse) response;
            String redirect = pageRedirect(req.getMethod(), req.getRequestURI());
            if (redirect != null) {
                res.sendRedirect(redirect);
                return;
            }
            String resource = resourcePath(req.getMethod(), req.getRequestURI(),
                req.getHeader("Sec-Fetch-Dest"), req.getHeader("Sec-Fetch-Mode"), req.getHeader("Accept"));
            if (resource == null) { chain.doFilter(request, response); return; }
            ClassPathResource asset = new ClassPathResource(resource);
            if (!asset.exists()) { res.sendError(404); return; }
            String type = req.getServletContext().getMimeType(resource);
            if (resource.endsWith(".js")) type = "application/javascript";
            res.setContentType(type == null ? "application/octet-stream" : type);
            res.setHeader("Cache-Control", "no-store");
            res.setHeader("X-Content-Type-Options", "nosniff");
            res.setHeader("X-Frame-Options", "DENY");
            res.setHeader("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; worker-src 'self' blob:; connect-src 'self'; frame-ancestors 'none'; object-src 'none'; base-uri 'self'");
            if (req.isSecure()) res.setHeader("Strict-Transport-Security", "max-age=31536000");
            res.setContentLengthLong(asset.contentLength());
            if (!"HEAD".equals(req.getMethod())) {
                try (var input = asset.getInputStream()) { input.transferTo(res.getOutputStream()); }
            }
        };
        FilterRegistrationBean<Filter> bean = new FilterRegistrationBean<>(filter);
        bean.setOrder(Ordered.HIGHEST_PRECEDENCE + 20);
        return bean;
    }
}
