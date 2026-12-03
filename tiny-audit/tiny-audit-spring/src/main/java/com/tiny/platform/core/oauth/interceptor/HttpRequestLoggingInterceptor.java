package com.tiny.platform.core.oauth.interceptor;

import com.tiny.platform.core.oauth.config.HttpRequestLoggingProperties;
import com.tiny.platform.core.oauth.filter.HttpRequestLoggingFilter;
import com.tiny.platform.core.oauth.logging.HttpLogSanitizer;
import com.tiny.platform.core.oauth.model.HttpRequestLog;
import com.tiny.platform.core.oauth.service.HttpRequestLogService;
import com.tiny.platform.infrastructure.core.util.IpUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.slf4j.MDC;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Base64;

@Component
public class HttpRequestLoggingInterceptor implements HandlerInterceptor {

    private final HttpRequestLoggingProperties properties;
    private final HttpRequestLogService logService;
    private final HttpAuditIdentityResolver identityResolver;

    public HttpRequestLoggingInterceptor(HttpRequestLoggingProperties properties,
                                         HttpRequestLogService logService,
                                         HttpAuditIdentityResolver identityResolver) {
        this.properties = properties;
        this.logService = logService;
        this.identityResolver = identityResolver;
    }

    @Override
    public boolean preHandle(@NonNull HttpServletRequest request,
                             @NonNull HttpServletResponse response,
                             @NonNull Object handler) {
        if (properties.isEnabled()) {
            String userId = identityResolver.currentUserId();
            request.setAttribute(HttpRequestLoggingFilter.ATTR_USER_ID, userId);
            // 设置到 MDC，供 Logback 日志格式使用
            if (userId != null) {
                MDC.put("userId", userId);
            }
            Long activeTenantId = identityResolver.currentActiveTenantId();
            if (activeTenantId != null) {
                MDC.put("activeTenantId", String.valueOf(activeTenantId));
            }
        }
        return true;
    }

    @Override
    public void afterCompletion(@NonNull HttpServletRequest request,
                                @NonNull HttpServletResponse response,
                                @NonNull Object handler,
                                @Nullable Exception ex) {
        if (!properties.isEnabled()) {
            return;
        }
        if (Boolean.TRUE.equals(request.getAttribute(HttpRequestLoggingFilter.ATTR_AUDIT_LOGGED))) {
            return;
        }
        Object startAttr = request.getAttribute(HttpRequestLoggingFilter.ATTR_START_TIME);
        if (!(startAttr instanceof Long startTime)) {
            return;
        }

        HttpRequestLog log = new HttpRequestLog();
        log.setServiceName((String) request.getAttribute(HttpRequestLoggingFilter.ATTR_SERVICE));
        log.setEnv((String) request.getAttribute(HttpRequestLoggingFilter.ATTR_ENV));
        log.setTraceId((String) request.getAttribute(HttpRequestLoggingFilter.ATTR_TRACE_ID));
        log.setSpanId((String) request.getAttribute(HttpRequestLoggingFilter.ATTR_SPAN_ID));
        log.setRequestId((String) request.getAttribute(HttpRequestLoggingFilter.ATTR_REQUEST_ID));
        log.setClientRequestId((String) request.getAttribute(HttpRequestLoggingFilter.ATTR_CLIENT_REQUEST_ID));
        log.setTraceSource((String) request.getAttribute(HttpRequestLoggingFilter.ATTR_TRACE_SOURCE));
        log.setRequestAt(LocalDateTime.now());

        log.setModule(extractModuleName(request.getRequestURI()));
        String userId = (String) request.getAttribute(HttpRequestLoggingFilter.ATTR_USER_ID);
        if (!StringUtils.hasText(userId)) {
            userId = identityResolver.currentUserId();
        }
        log.setUserId(userId);
        log.setActiveTenantId(identityResolver.currentActiveTenantId());
        log.setIssuer(truncate(identityResolver.currentIssuer(), 255));
        log.setClientIp(IpUtils.getClientIp(request));
        log.setHost(truncate(HttpLogSanitizer.sanitizeHeaderValue(HttpHeaders.HOST, request.getHeader(HttpHeaders.HOST)), 128));
        log.setUserAgent(truncate(HttpLogSanitizer.sanitizeHeaderValue(HttpHeaders.USER_AGENT,
                request.getHeader(HttpHeaders.USER_AGENT)), 512));
        log.setHttpVersion(request.getProtocol());
        log.setMethod(request.getMethod());

        String pathTemplate = (String) request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        log.setPathTemplate(StringUtils.hasText(pathTemplate) ? pathTemplate : request.getRequestURI());
        log.setRawPath(request.getRequestURI());
        log.setQueryString(truncate(HttpLogSanitizer.sanitizeQueryString(request.getQueryString()), 1024));

        if (request instanceof ContentCachingRequestWrapper cachingRequest) {
            long requestSize = cachingRequest.getContentLengthLong();
            log.setRequestSize(requestSize >= 0 ? requestSize : null);
            if (properties.isIncludeRequestBody() && !"/self/identity/password".equals(log.getPathTemplate())
                    && !log.getPathTemplate().endsWith("/password-reset")
                    && !"/self/security/operation-verification".equals(log.getPathTemplate())) {
                log.setRequestBody(readBody(cachingRequest.getContentAsByteArray(),
                        cachingRequest.getCharacterEncoding(), cachingRequest.getContentType()));
            }
        } else {
            long requestSize = request.getContentLengthLong();
            log.setRequestSize(requestSize >= 0 ? requestSize : null);
        }

        if (response instanceof ContentCachingResponseWrapper cachingResponse) {
            log.setResponseSize((long) cachingResponse.getContentSize());
            if (properties.isIncludeResponseBody()) {
                log.setResponseBody(readBody(cachingResponse.getContentAsByteArray(),
                        cachingResponse.getCharacterEncoding(), response.getContentType()));
            }
        }

        int status = ex == null ? response.getStatus() : HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
        log.setStatus(status);
        log.setSuccess(status < 400 && ex == null);
        log.setDurationMs((int) (System.currentTimeMillis() - startTime));
        if (ex != null) {
            log.setError(truncate(ex.getMessage(), 512));
        }

        request.setAttribute(HttpRequestLoggingFilter.ATTR_AUDIT_LOGGED, Boolean.TRUE);
        logService.save(log);
    }

    private String extractModuleName(String uri) {
        if (!StringUtils.hasText(uri)) {
            return null;
        }
        String cleaned = uri.startsWith("/") ? uri.substring(1) : uri;
        int idx = cleaned.indexOf('/');
        String module = idx >= 0 ? cleaned.substring(0, idx) : cleaned;
        return StringUtils.hasText(module) ? module : null;
    }

    private String truncate(String value, int maxLength) {
        if (!StringUtils.hasText(value) || maxLength <= 0) {
            return null;
        }
        if (value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private String readBody(byte[] content, String encoding, String contentType) {
        if (content == null || content.length == 0) {
            return null;
        }
        int maxLength = properties.getMaxBodyLength();
        byte[] truncated = content.length > maxLength ? Arrays.copyOf(content, maxLength) : content;
        if (StringUtils.hasText(contentType) && contentType.toLowerCase().contains("multipart/form-data")) {
            return "base64:" + Base64.getEncoder().encodeToString(truncated);
        }
        Charset charset = StringUtils.hasText(encoding) ? Charset.forName(encoding) : StandardCharsets.UTF_8;
        String body = new String(truncated, charset);
        return HttpLogSanitizer.sanitizeBody(body, contentType);
    }
}
