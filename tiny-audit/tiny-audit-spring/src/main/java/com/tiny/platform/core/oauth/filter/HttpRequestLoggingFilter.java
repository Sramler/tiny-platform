package com.tiny.platform.core.oauth.filter;

import com.tiny.platform.core.oauth.config.HttpRequestLoggingProperties;
import com.tiny.platform.core.oauth.logging.HttpLogSanitizer;
import com.tiny.platform.core.oauth.model.HttpRequestLog;
import com.tiny.platform.core.oauth.service.HttpRequestLogService;
import com.tiny.platform.infrastructure.core.util.IpUtils;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.lang.NonNull;
import org.springframework.util.StringUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.ContentCachingResponseWrapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 在官方 HTTP observation scope 内包装请求并记录审计。
 * traceId/spanId 归 Tracer 管理；业务关联只读取 X-Correlation-Id，不接受旧追踪协议。
 */
public class HttpRequestLoggingFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(HttpRequestLoggingFilter.class);

    public static final String ATTR_START_TIME = HttpRequestLoggingFilter.class.getName() + ".START";
    public static final String ATTR_TRACE_ID = HttpRequestLoggingFilter.class.getName() + ".TRACE_ID";
    public static final String ATTR_SPAN_ID = HttpRequestLoggingFilter.class.getName() + ".SPAN_ID";
    public static final String ATTR_REQUEST_ID = HttpRequestLoggingFilter.class.getName() + ".REQUEST_ID";
    public static final String ATTR_CLIENT_REQUEST_ID = HttpRequestLoggingFilter.class.getName() + ".CLIENT_REQUEST_ID";
    public static final String ATTR_TRACE_SOURCE = HttpRequestLoggingFilter.class.getName() + ".TRACE_SOURCE";
    public static final String ATTR_AUDIT_LOGGED = HttpRequestLoggingFilter.class.getName() + ".AUDIT_LOGGED";
    public static final String ATTR_ENV = HttpRequestLoggingFilter.class.getName() + ".ENV";
    public static final String ATTR_SERVICE = HttpRequestLoggingFilter.class.getName() + ".SERVICE";
    public static final String ATTR_USER_ID = HttpRequestLoggingFilter.class.getName() + ".USER_ID";

    public static final String ATTR_CORRELATION_ID = HttpRequestLoggingFilter.class.getName() + ".CORRELATION_ID";
    private static final List<String> BUSINESS_MDC_KEYS =
            List.of("requestId", "correlationId", "clientIp", "userId", "activeTenantId");

    private final Tracer tracer;
    private final HttpRequestLoggingProperties properties;
    private final HttpRequestLogService logService;
    private final String serviceName;
    private final String env;

    public HttpRequestLoggingFilter(HttpRequestLoggingProperties properties,
                                    HttpRequestLogService logService,
                                    Environment environment,
                                    @Value("${spring.application.name:oauth-server}") String serviceName, Tracer tracer) {
        this.tracer = tracer;
        this.properties = properties;
        this.logService = logService;
        this.serviceName = serviceName;
        this.env = resolveEnv(environment);
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        if (!properties.isEnabled()) {
            return true;
        }
        String uri = request.getRequestURI();
        if (!StringUtils.hasText(uri)) {
            return false;
        }
        return matchesAnyPrefix(uri, properties.getExcludedPathPrefixes());
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain)
            throws ServletException, IOException {
        if (!properties.isEnabled()) {
            filterChain.doFilter(request, response);
            return;
        }

        Span currentSpan = tracer.currentSpan();
        if (currentSpan != null) {
            filterWithSpan(request, response, filterChain, currentSpan);
            return;
        }
        // Observation 被排除时仍通过官方 API 创建局部 span，不再伪造 tracing ID。
        Span fallback = tracer.nextSpan().name("http.request.log").start();
        try (Tracer.SpanInScope scope = tracer.withSpan(fallback)) {
            filterWithSpan(request, response, filterChain, fallback);
        } catch (IOException | ServletException | RuntimeException ex) {
            fallback.error(ex);
            throw ex;
        } finally {
            fallback.end();
        }
    }

    private void filterWithSpan(HttpServletRequest request, HttpServletResponse response,
                                FilterChain filterChain, Span span) throws ServletException, IOException {
        ContentCachingRequestWrapper requestWrapper = wrapRequest(request);
        boolean passthroughResponseBody = isResponseBodyPassthrough(requestWrapper);
        HttpServletResponse responseToUse = passthroughResponseBody ? response : wrapResponse(response);
        ContentCachingResponseWrapper responseWrapper = responseToUse instanceof ContentCachingResponseWrapper ccr
                ? ccr
                : null;

        long start = System.currentTimeMillis();
        requestWrapper.setAttribute(ATTR_START_TIME, start);
        requestWrapper.setAttribute(ATTR_SERVICE, serviceName);
        requestWrapper.setAttribute(ATTR_ENV, env);

        String clientRequestId = resolveClientRequestId(requestWrapper);
        String requestId = createRequestId();
        String traceId = span.context().traceId();
        String spanId = span.context().spanId();
        String correlationId = resolveCorrelationId(requestWrapper);
        setResponseCorrelationHeaders(responseToUse, requestId, traceId);
        if (correlationId != null) {
            responseToUse.setHeader("X-Correlation-Id", correlationId);
            exposeHeader(responseToUse, "X-Correlation-Id");
            span.tag("client.correlation_id", correlationId);
        }

        requestWrapper.setAttribute(ATTR_REQUEST_ID, requestId);
        requestWrapper.setAttribute(ATTR_CLIENT_REQUEST_ID, clientRequestId);
        requestWrapper.setAttribute(ATTR_TRACE_ID, traceId);
        requestWrapper.setAttribute(ATTR_TRACE_SOURCE, "micrometer");
        requestWrapper.setAttribute(ATTR_SPAN_ID, spanId);
        requestWrapper.setAttribute(ATTR_CORRELATION_ID, correlationId);

        var previousMdc = MDC.getCopyOfContextMap();
        MDC.put("requestId", requestId);
        if (correlationId != null) {
            MDC.put("correlationId", correlationId);
        } else {
            MDC.remove("correlationId");
        }
        // 补充 clientIp，便于在所有日志 pattern 中统一输出 IP
        String clientIp = IpUtils.getClientIp(requestWrapper);
        if (StringUtils.hasText(clientIp)) {
            MDC.put("clientIp", clientIp);
        }

        try {
            filterChain.doFilter(requestWrapper, responseToUse);
        } finally {
            if (!requestWrapper.isAsyncStarted()) {
                saveFallbackAuditLogIfNeeded(requestWrapper, responseToUse);
            }
            // 恢复进入过滤器前的 MDC，避免误清理其他框架写入的上下文
            restoreMdc(previousMdc);

            if (responseWrapper != null && requestWrapper.isAsyncStarted()) {
                requestWrapper.getAsyncContext().addListener(new AsyncListener() {
                    @Override
                    public void onComplete(AsyncEvent event) throws IOException {
                        responseWrapper.copyBodyToResponse();
                    }

                    @Override
                    public void onTimeout(AsyncEvent event) {
                    }

                    @Override
                    public void onError(AsyncEvent event) {
                    }

                    @Override
                    public void onStartAsync(AsyncEvent event) {
                    }
                });
            } else if (responseWrapper != null) {
                responseWrapper.copyBodyToResponse();
            }
        }
    }

    private ContentCachingRequestWrapper wrapRequest(HttpServletRequest request) {
        if (request instanceof ContentCachingRequestWrapper existing) {
            return existing;
        }
        return new ContentCachingRequestWrapper(request, properties.getMaxBodyLength());
    }

    private ContentCachingResponseWrapper wrapResponse(HttpServletResponse response) {
        if (response instanceof ContentCachingResponseWrapper existing) {
            return existing;
        }
        return new ContentCachingResponseWrapper(response);
    }

    private boolean isResponseBodyPassthrough(HttpServletRequest request) {
        String uri = request.getRequestURI();
        // SSE must flush each event immediately; keep request metadata auditing but
        // never buffer its response until the long-lived connection completes.
        if ("GET".equals(request.getMethod()) && "/self/authorization/events".equals(uri)) return true;
        if (!StringUtils.hasText(uri)) {
            return false;
        }
        return matchesAnyPrefix(uri, properties.getResponseBodyPassthroughPathPrefixes());
    }

    private boolean matchesAnyPrefix(String uri, List<String> prefixes) {
        if (!StringUtils.hasText(uri) || prefixes == null || prefixes.isEmpty()) {
            return false;
        }
        return prefixes.stream()
                .filter(StringUtils::hasText)
                .anyMatch(uri::startsWith);
    }

    private String resolveClientRequestId(HttpServletRequest request) {
        String requestIdHeader = request.getHeader("X-Request-Id");
        if (!StringUtils.hasText(requestIdHeader)) {
            return null;
        }
        String clientRequestId = sanitizeRequestId(requestIdHeader);
        if (clientRequestId == null) {
            if (log.isDebugEnabled()) {
                log.debug("[REQUEST_ID] 客户端 X-Request-Id 格式非法，忽略。value={}", requestIdHeader);
            }
            return null;
        }
        if (log.isDebugEnabled()) {
            log.debug("[REQUEST_ID] 从请求头获取客户端 X-Request-Id: {} -> {}", requestIdHeader, clientRequestId);
        }
        return clientRequestId;
    }

    private String createRequestId() {
        String requestId = randomHex();
        if (log.isDebugEnabled()) {
            log.debug("[REQUEST_ID] 生成服务端 requestId: {}", requestId);
        }
        return requestId;
    }

    private String resolveCorrelationId(HttpServletRequest request) {
        return sanitizeCorrelationId(request.getHeader("X-Correlation-Id"));
    }

    private void setResponseCorrelationHeaders(HttpServletResponse response, String requestId, String traceId) {
        response.setHeader("X-Request-Id", requestId);
        response.setHeader("X-Trace-Id", traceId);
        exposeHeader(response, "X-Request-Id");
        exposeHeader(response, "X-Trace-Id");
    }

    private void saveFallbackAuditLogIfNeeded(HttpServletRequest request, HttpServletResponse response) {
        if (Boolean.TRUE.equals(request.getAttribute(ATTR_AUDIT_LOGGED))) {
            return;
        }
        int status = response.getStatus();
        if (!shouldSaveFallbackAudit(request, status)) {
            return;
        }

        try {
            HttpRequestLog fallbackLog = new HttpRequestLog();
            fallbackLog.setServiceName((String) request.getAttribute(ATTR_SERVICE));
            fallbackLog.setEnv((String) request.getAttribute(ATTR_ENV));
            fallbackLog.setTraceId((String) request.getAttribute(ATTR_TRACE_ID));
            fallbackLog.setSpanId((String) request.getAttribute(ATTR_SPAN_ID));
            fallbackLog.setRequestId((String) request.getAttribute(ATTR_REQUEST_ID));
            fallbackLog.setClientRequestId((String) request.getAttribute(ATTR_CLIENT_REQUEST_ID));
            fallbackLog.setTraceSource((String) request.getAttribute(ATTR_TRACE_SOURCE));
            fallbackLog.setRequestAt(LocalDateTime.now());
            fallbackLog.setModule(extractModuleName(request.getRequestURI()));
            fallbackLog.setUserId((String) request.getAttribute(ATTR_USER_ID));
            fallbackLog.setClientIp(IpUtils.getClientIp(request));
            fallbackLog.setHost(truncate(HttpLogSanitizer.sanitizeHeaderValue(HttpHeaders.HOST,
                    request.getHeader(HttpHeaders.HOST)), 128));
            fallbackLog.setUserAgent(truncate(HttpLogSanitizer.sanitizeHeaderValue(HttpHeaders.USER_AGENT,
                    request.getHeader(HttpHeaders.USER_AGENT)), 512));
            fallbackLog.setHttpVersion(request.getProtocol());
            fallbackLog.setMethod(request.getMethod());
            fallbackLog.setPathTemplate(request.getRequestURI());
            fallbackLog.setRawPath(request.getRequestURI());
            fallbackLog.setQueryString(truncate(HttpLogSanitizer.sanitizeQueryString(request.getQueryString()), 1024));

            if (request instanceof ContentCachingRequestWrapper cachingRequest) {
                long requestSize = cachingRequest.getContentLengthLong();
                fallbackLog.setRequestSize(requestSize >= 0 ? requestSize : null);
            } else {
                long requestSize = request.getContentLengthLong();
                fallbackLog.setRequestSize(requestSize >= 0 ? requestSize : null);
            }
            if (response instanceof ContentCachingResponseWrapper cachingResponse) {
                fallbackLog.setResponseSize((long) cachingResponse.getContentSize());
            }

            fallbackLog.setStatus(status);
            fallbackLog.setSuccess(status < 400);
            Object startAttr = request.getAttribute(ATTR_START_TIME);
            if (startAttr instanceof Long startTime) {
                fallbackLog.setDurationMs((int) (System.currentTimeMillis() - startTime));
            }
            if (status >= 400) {
                fallbackLog.setError("filter-fallback status=" + status);
            }

            logService.save(fallbackLog);
            request.setAttribute(ATTR_AUDIT_LOGGED, Boolean.TRUE);
            if (log.isDebugEnabled()) {
                log.debug("[REQ_LOG][FALLBACK] 通过 Filter 兜底记录请求日志: method={} path={} status={} traceId={} requestId={}",
                        fallbackLog.getMethod(),
                        fallbackLog.getRawPath(),
                        fallbackLog.getStatus(),
                        fallbackLog.getTraceId(),
                        fallbackLog.getRequestId());
            }
        } catch (Exception e) {
            log.warn("[REQ_LOG][FALLBACK] Filter 兜底记录失败: {}", e.getMessage(), e);
        }
    }

    private boolean shouldSaveFallbackAudit(HttpServletRequest request, int status) {
        if (status >= 400) {
            return true;
        }
        String uri = request.getRequestURI();
        if (!StringUtils.hasText(uri)) {
            return false;
        }
        return uri.contains("/oauth2/")
                || uri.contains("/connect/")
                || "/login".equals(uri)
                || "/auth/login".equals(uri)
                || "/auth/logout".equals(uri);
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

    private void exposeHeader(HttpServletResponse response, String headerName) {
        String existing = response.getHeader(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS);
        LinkedHashSet<String> exposed = new LinkedHashSet<>();
        if (StringUtils.hasText(existing)) {
            for (String item : existing.split(",")) {
                if (StringUtils.hasText(item)) {
                    exposed.add(item.trim());
                }
            }
        }
        exposed.add(headerName);
        response.setHeader(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, String.join(", ", exposed));
    }

    private void restoreMdc(java.util.Map<String, String> previousMdc) {
        // 仅恢复本项目拥有的键；traceId/spanId 的生命周期由官方 scope 负责。
        for (String key : BUSINESS_MDC_KEYS) {
            String previous = previousMdc == null ? null : previousMdc.get(key);
            if (previous == null) {
                MDC.remove(key);
            } else {
                MDC.put(key, previous);
            }
        }
    }

    private String sanitizeRequestId(String value) {
        String normalized = normalizeHex(value);
        if (normalized == null || normalized.length() == 0 || normalized.length() > 32) {
            return null;
        }
        return normalized;
    }

    private String sanitizeCorrelationId(String value) {
        String normalized = normalizeHex(value);
        if (normalized == null || normalized.length() != 32) {
            return null;
        }
        if ("00000000000000000000000000000000".equals(normalized)) {
            return null;
        }
        return normalized;
    }

    private String normalizeHex(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String normalized = value.trim().replace("-", "").toLowerCase(Locale.ROOT);
        if (!StringUtils.hasText(normalized)) {
            return null;
        }
        for (int i = 0; i < normalized.length(); i++) {
            char ch = normalized.charAt(i);
            boolean isHex = (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f');
            if (!isHex) {
                return null;
            }
        }
        return normalized;
    }

    private String randomHex() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private String resolveEnv(Environment environment) {
        String[] activeProfiles = environment.getActiveProfiles();
        if (activeProfiles.length > 0) {
            return activeProfiles[0];
        }
        String[] defaultProfiles = environment.getDefaultProfiles();
        return defaultProfiles.length > 0 ? defaultProfiles[0] : "default";
    }

}
