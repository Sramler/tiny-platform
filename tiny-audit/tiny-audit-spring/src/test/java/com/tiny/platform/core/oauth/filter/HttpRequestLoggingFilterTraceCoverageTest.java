package com.tiny.platform.core.oauth.filter;

import ch.qos.logback.classic.Level;
import com.tiny.platform.core.oauth.config.HttpRequestLoggingProperties;
import com.tiny.platform.core.oauth.model.HttpRequestLog;
import com.tiny.platform.core.oauth.service.HttpRequestLogService;
import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HttpRequestLoggingFilterTraceCoverageTest {
    @Test
    void sseFlushesToClientBeforeRequestCompletion() throws Exception {
        var filter=newFilter(new HttpRequestLoggingProperties(),mock(HttpRequestLogService.class),new MockEnvironment());
        var response=new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("GET","/self/authorization/events"),response,(request,wrapped)->{
            assertThat(wrapped).isNotInstanceOf(ContentCachingResponseWrapper.class);
            wrapped.setContentType("text/event-stream");
            wrapped.getWriter().write("event:recheck\ndata:{}\n\n");wrapped.flushBuffer();
            assertThat(response.getContentAsString()).contains("event:recheck");
        });
    }

    private Level previousLevel;

    @BeforeEach
    void enableDebugForFilterLogger() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(HttpRequestLoggingFilter.class);
        previousLevel = logger.getLevel();
        logger.setLevel(Level.DEBUG);
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(HttpRequestLoggingFilter.class);
        logger.setLevel(previousLevel);
    }

    @Test
    void shouldHandleShouldNotFilterBranches() throws Exception {
        HttpRequestLoggingProperties disabled = new HttpRequestLoggingProperties();
        disabled.setEnabled(false);
        HttpRequestLoggingFilter disabledFilter = newFilter(disabled, mock(HttpRequestLogService.class), new MockEnvironment());
        assertThat(disabledFilter.shouldNotFilter(new MockHttpServletRequest("GET", "/api/x"))).isTrue();

        HttpRequestLoggingProperties enabled = new HttpRequestLoggingProperties();
        HttpRequestLoggingFilter filter = newFilter(enabled, mock(HttpRequestLogService.class), new MockEnvironment());

        HttpServletRequest blankUriRequest = mock(HttpServletRequest.class);
        when(blankUriRequest.getRequestURI()).thenReturn("");
        assertThat(filter.shouldNotFilter(blankUriRequest)).isFalse();

        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/actuator/health"))).isTrue();
        assertThat(filter.shouldNotFilter(new MockHttpServletRequest("GET", "/api/users"))).isFalse();
    }

    @Test
    void shouldBypassFilterWhenDisabledInDoFilterInternal() throws Exception {
        HttpRequestLoggingProperties properties = new HttpRequestLoggingProperties();
        properties.setEnabled(false);
        HttpRequestLogService logService = mock(HttpRequestLogService.class);
        HttpRequestLoggingFilter filter = newFilter(properties, logService, new MockEnvironment());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/ping");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, resp) -> ((HttpServletResponse) resp).setStatus(204));

        assertThat(response.getStatus()).isEqualTo(204);
        assertThat(response.getHeader("X-Trace-Id")).isNull();
        verify(logService, never()).save(any(HttpRequestLog.class));
    }

    @Test
    void shouldShortCircuitInsideDoFilterInternalWhenDisabled() throws Exception {
        HttpRequestLoggingProperties properties = new HttpRequestLoggingProperties();
        properties.setEnabled(false);
        HttpRequestLogService logService = mock(HttpRequestLogService.class);
        HttpRequestLoggingFilter filter = newFilter(properties, logService, new MockEnvironment());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/ping");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, (req, resp) -> ((HttpServletResponse) resp).setStatus(202));

        assertThat(response.getStatus()).isEqualTo(202);
        verify(logService, never()).save(any(HttpRequestLog.class));
    }

    @Test
    void shouldHandleAsyncRequestBranchAndRestorePreviousMdc() throws Exception {
        HttpRequestLogService logService = mock(HttpRequestLogService.class);
        HttpRequestLoggingFilter filter = newFilter(defaultProperties(), logService, new MockEnvironment());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/oauth2/authorize");
        request.setAsyncSupported(true);
        request.setParameter("trace_id", "0123456789abcdef0123456789abcdef");
        request.setQueryString("trace_id=0123456789abcdef0123456789abcdef");
        request.addHeader("span-id", "0123456789abcdef");
        MockHttpServletResponse response = new MockHttpServletResponse();

        response.setHeader("Access-Control-Expose-Headers", "ETag");
        MDC.put("preExisting", "v");

        filter.doFilter(request, response, (req, resp) -> {
            assertThat(req.getAttribute(HttpRequestLoggingFilter.ATTR_TRACE_ID)).isEqualTo("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
            AsyncContext asyncContext = req.startAsync(req, resp);
            assertThat(asyncContext).isNotNull();
            ((HttpServletResponse) resp).setStatus(200);
        });

        Object listenersObj;
        try {
            listenersObj = ReflectionTestUtils.invokeMethod(request.getAsyncContext(), "getListeners");
        } catch (IllegalStateException ex) {
            listenersObj = null;
        }
        if (listenersObj == null) {
            listenersObj = ReflectionTestUtils.getField(request.getAsyncContext(), "listeners");
        }
        assertThat(listenersObj).isInstanceOf(List.class);
        @SuppressWarnings("unchecked")
        List<AsyncListener> listeners = (List<AsyncListener>) listenersObj;
        assertThat(listeners).isNotEmpty();
        AsyncListener listener = listeners.get(0);
        AsyncEvent event = new AsyncEvent(request.getAsyncContext(), request, response);
        listener.onStartAsync(event);
        listener.onTimeout(event);
        listener.onError(event);
        listener.onComplete(event);

        assertThat(MDC.get("preExisting")).isEqualTo("v");
        assertThat(MDC.get("traceId")).isNull();
        assertThat(response.getHeader("Access-Control-Expose-Headers"))
                .contains("ETag")
                .contains("X-Request-Id")
                .contains("X-Trace-Id");
        verify(logService, never()).save(any(HttpRequestLog.class));
    }

    @Test
    void shouldWrapExistingCachingWrappersAndMergeExposeHeaders() {
        HttpRequestLoggingFilter filter = newFilter(defaultProperties(), mock(HttpRequestLogService.class), new MockEnvironment());

        MockHttpServletRequest rawRequest = new MockHttpServletRequest("GET", "/x");
        ContentCachingRequestWrapper requestWrapper = new ContentCachingRequestWrapper(rawRequest, 1024);
        Object sameRequest = ReflectionTestUtils.invokeMethod(filter, "wrapRequest", requestWrapper);
        assertThat(sameRequest).isSameAs(requestWrapper);

        MockHttpServletResponse rawResponse = new MockHttpServletResponse();
        ContentCachingResponseWrapper responseWrapper = new ContentCachingResponseWrapper(rawResponse);
        Object sameResponse = ReflectionTestUtils.invokeMethod(filter, "wrapResponse", responseWrapper);
        assertThat(sameResponse).isSameAs(responseWrapper);

        rawResponse.setHeader("Access-Control-Expose-Headers", "ETag, X-Request-Id");
        ReflectionTestUtils.invokeMethod(filter, "setResponseCorrelationHeaders", rawResponse, "r1", "t1");
        assertThat(rawResponse.getHeader("X-Request-Id")).isEqualTo("r1");
        assertThat(rawResponse.getHeader("X-Trace-Id")).isEqualTo("t1");
        assertThat(rawResponse.getHeader("Access-Control-Expose-Headers"))
                .isEqualTo("ETag, X-Request-Id, X-Trace-Id");
    }

    @Test
    void shouldCoverFallbackAuditHelpers() {
        HttpRequestLogService logService = mock(HttpRequestLogService.class);
        HttpRequestLoggingProperties properties = defaultProperties();
        HttpRequestLoggingFilter filter = newFilter(properties, logService, new MockEnvironment());

        MockHttpServletRequest auditReq = new MockHttpServletRequest("GET", "/custom/path");
        MockHttpServletResponse auditResp = new MockHttpServletResponse();
        auditResp.setStatus(200);
        auditReq.setAttribute(HttpRequestLoggingFilter.ATTR_AUDIT_LOGGED, Boolean.TRUE);
        ReflectionTestUtils.invokeMethod(filter, "saveFallbackAuditLogIfNeeded", auditReq, auditResp);
        verify(logService, never()).save(any(HttpRequestLog.class));

        MockHttpServletRequest noSaveReq = new MockHttpServletRequest("GET", "/api/ok");
        noSaveReq.setAttribute(HttpRequestLoggingFilter.ATTR_SERVICE, "svc");
        noSaveReq.setAttribute(HttpRequestLoggingFilter.ATTR_ENV, "test");
        noSaveReq.setAttribute(HttpRequestLoggingFilter.ATTR_TRACE_ID, "0123456789abcdef0123456789abcdef");
        noSaveReq.setAttribute(HttpRequestLoggingFilter.ATTR_REQUEST_ID, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        MockHttpServletResponse noSaveResp = new MockHttpServletResponse();
        noSaveResp.setStatus(200);
        ReflectionTestUtils.invokeMethod(filter, "saveFallbackAuditLogIfNeeded", noSaveReq, noSaveResp);
        verify(logService, never()).save(any(HttpRequestLog.class));

        assertThat(invokeBoolean(filter, "shouldSaveFallbackAudit", new MockHttpServletRequest("GET", "/api/x"), 500))
                .isTrue();
        HttpServletRequest blank = mock(HttpServletRequest.class);
        when(blank.getRequestURI()).thenReturn("");
        assertThat(invokeBoolean(filter, "shouldSaveFallbackAudit", blank, 200)).isFalse();
        assertThat(invokeBoolean(filter, "shouldSaveFallbackAudit", new MockHttpServletRequest("GET", "/oauth2/token"), 200))
                .isTrue();
        assertThat(invokeBoolean(filter, "shouldSaveFallbackAudit", new MockHttpServletRequest("GET", "/connect/userinfo"), 200))
                .isTrue();
        assertThat(invokeBoolean(filter, "shouldSaveFallbackAudit", new MockHttpServletRequest("GET", "/login"), 200))
                .isTrue();
        assertThat(invokeBoolean(filter, "shouldSaveFallbackAudit", new MockHttpServletRequest("POST", "/auth/login"), 302))
                .isTrue();
        assertThat(invokeBoolean(filter, "shouldSaveFallbackAudit", new MockHttpServletRequest("POST", "/auth/logout"), 204))
                .isTrue();
        assertThat(invokeBoolean(filter, "shouldSaveFallbackAudit", new MockHttpServletRequest("GET", "/logout"), 200))
                .isFalse();
        assertThat(invokeBoolean(filter, "shouldSaveFallbackAudit", new MockHttpServletRequest("GET", "/api/x"), 200))
                .isFalse();
    }

    @Test
    void shouldSaveFallbackAuditWithoutCachingWrappersAndHandleSaveFailure() {
        HttpRequestLogService logService = mock(HttpRequestLogService.class);
        HttpRequestLoggingFilter filter = newFilter(defaultProperties(), logService, new MockEnvironment());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/fail");
        request.setAttribute(HttpRequestLoggingFilter.ATTR_SERVICE, "svc");
        request.setAttribute(HttpRequestLoggingFilter.ATTR_ENV, "test");
        request.setAttribute(HttpRequestLoggingFilter.ATTR_TRACE_ID, "0123456789abcdef0123456789abcdef");
        request.setAttribute(HttpRequestLoggingFilter.ATTR_REQUEST_ID, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        request.setAttribute(HttpRequestLoggingFilter.ATTR_START_TIME, System.currentTimeMillis() - 5);
        request.setQueryString("password=abc");
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setStatus(401);

        doThrow(new RuntimeException("db down")).when(logService).save(any(HttpRequestLog.class));
        ReflectionTestUtils.invokeMethod(filter, "saveFallbackAuditLogIfNeeded", request, response);
        verify(logService).save(any(HttpRequestLog.class));
        assertThat(request.getAttribute(HttpRequestLoggingFilter.ATTR_AUDIT_LOGGED)).isNull();
    }

    @Test
    void shouldCoverMiscHelpersAndMdcRestoreAndLogTraceIdHeaders() {
        HttpRequestLoggingFilter filter = newFilter(defaultProperties(), mock(HttpRequestLogService.class), new MockEnvironment());

        assertThat(invokeObj(filter, "extractModuleName", (Object) null)).isNull();
        assertThat(invokeObj(filter, "extractModuleName", "")).isNull();
        assertThat(invokeString(filter, "extractModuleName", "/oauth2/token")).isEqualTo("oauth2");
        assertThat(invokeObj(filter, "extractModuleName", "/")).isNull();

        assertThat(invokeObj(filter, "truncate", (Object) null, 10)).isNull();
        assertThat(invokeObj(filter, "truncate", "", 10)).isNull();
        assertThat(invokeObj(filter, "truncate", "abc", 0)).isNull();
        assertThat(invokeString(filter, "truncate", "abc", 10)).isEqualTo("abc");
        assertThat(invokeString(filter, "truncate", "abcdef", 3)).isEqualTo("abc");

        MDC.put("traceId", "official");
        MDC.put("requestId", "old");
        ReflectionTestUtils.invokeMethod(filter, "restoreMdc", (Object) null);
        assertThat(MDC.get("traceId")).isEqualTo("official");
        assertThat(MDC.get("requestId")).isNull();
        ReflectionTestUtils.invokeMethod(filter, "restoreMdc", Map.of("requestId", "restored"));
        assertThat(MDC.get("requestId")).isEqualTo("restored");
    }

    @Test
    void shouldCoverResolveClientRequestIdBranchesAndInvalidQueryTraceParam() throws Exception {
        HttpRequestLoggingFilter filter = newFilter(defaultProperties(), mock(HttpRequestLogService.class), new MockEnvironment());

        MockHttpServletRequest noHeaderReq = new MockHttpServletRequest("GET", "/x");
        assertThat(invokeObj(filter, "resolveClientRequestId", noHeaderReq)).isNull();

        MockHttpServletRequest invalidHeaderReq = new MockHttpServletRequest("GET", "/x");
        invalidHeaderReq.addHeader("X-Request-Id", "not_hex");
        assertThat(invokeObj(filter, "resolveClientRequestId", invalidHeaderReq)).isNull();

        MockHttpServletRequest validHeaderReq = new MockHttpServletRequest("GET", "/x");
        validHeaderReq.addHeader("X-Request-Id", "ABCDEF");
        assertThat(invokeString(filter, "resolveClientRequestId", validHeaderReq)).isEqualTo("abcdef");


    }

    @Test
    void shouldCoverResolveEnvBranches() {
        HttpRequestLoggingFilter filter = newFilter(defaultProperties(), mock(HttpRequestLogService.class), new MockEnvironment());

        MockEnvironment activeEnv = new MockEnvironment().withProperty("x", "y");
        activeEnv.setActiveProfiles("dev");
        assertThat(invokeString(filter, "resolveEnv", activeEnv)).isEqualTo("dev");

        Environment noActiveWithDefault = mock(Environment.class);
        when(noActiveWithDefault.getActiveProfiles()).thenReturn(new String[0]);
        when(noActiveWithDefault.getDefaultProfiles()).thenReturn(new String[]{"defaultX"});
        assertThat(invokeString(filter, "resolveEnv", noActiveWithDefault)).isEqualTo("defaultX");

        Environment noProfiles = mock(Environment.class);
        when(noProfiles.getActiveProfiles()).thenReturn(new String[0]);
        when(noProfiles.getDefaultProfiles()).thenReturn(new String[0]);
        assertThat(invokeString(filter, "resolveEnv", noProfiles)).isEqualTo("default");
    }

    @Test
    void shouldCoverFallbackAuditSuccessPathViaReflectionWithoutStartTime() throws Exception {
        HttpRequestLogService logService = mock(HttpRequestLogService.class);
        HttpRequestLoggingFilter filter = newFilter(defaultProperties(), logService, new MockEnvironment());

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/connect/userinfo");
        request.setAttribute(HttpRequestLoggingFilter.ATTR_SERVICE, "svc");
        request.setAttribute(HttpRequestLoggingFilter.ATTR_ENV, "test");
        request.setAttribute(HttpRequestLoggingFilter.ATTR_TRACE_ID, "0123456789abcdef0123456789abcdef");
        request.setAttribute(HttpRequestLoggingFilter.ATTR_SPAN_ID, "0123456789abcdef");
        request.setAttribute(HttpRequestLoggingFilter.ATTR_REQUEST_ID, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        request.setAttribute(HttpRequestLoggingFilter.ATTR_CLIENT_REQUEST_ID, "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb");
        request.setAttribute(HttpRequestLoggingFilter.ATTR_TRACE_SOURCE, "header_x_trace_id");
        request.setAttribute(HttpRequestLoggingFilter.ATTR_USER_ID, "u1");
        request.setQueryString("code=abc123");
        request.addHeader("Host", "example.test");
        request.addHeader("User-Agent", "JUnit");
        request.setContentType("application/json");
        request.setContent("{\"x\":1}".getBytes());

        MockHttpServletResponse rawResponse = new MockHttpServletResponse();
        ContentCachingResponseWrapper response = new ContentCachingResponseWrapper(rawResponse);
        response.setStatus(200);
        response.getWriter().write("{\"ok\":true}");
        response.getWriter().flush();

        ReflectionTestUtils.invokeMethod(filter, "saveFallbackAuditLogIfNeeded", request, response);

        ArgumentCaptor<HttpRequestLog> captor = ArgumentCaptor.forClass(HttpRequestLog.class);
        verify(logService).save(captor.capture());
        HttpRequestLog saved = captor.getValue();
        assertThat(saved.getSuccess()).isTrue();
        assertThat(saved.getError()).isNull();
        assertThat(saved.getQueryString()).isEqualTo("code=***");
        assertThat(saved.getTraceSource()).isEqualTo("header_x_trace_id");
    }

    private HttpRequestLoggingFilter newFilter(HttpRequestLoggingProperties properties,
                                               HttpRequestLogService logService,
                                               Environment environment) {
        io.micrometer.tracing.Tracer tracer = mock(io.micrometer.tracing.Tracer.class);
        io.micrometer.tracing.Span span = mock(io.micrometer.tracing.Span.class);
        io.micrometer.tracing.TraceContext context = mock(io.micrometer.tracing.TraceContext.class);
        org.mockito.Mockito.when(tracer.currentSpan()).thenReturn(span);
        org.mockito.Mockito.when(span.context()).thenReturn(context);
        org.mockito.Mockito.when(context.traceId()).thenReturn("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        org.mockito.Mockito.when(context.spanId()).thenReturn("bbbbbbbbbbbbbbbb");
        return new HttpRequestLoggingFilter(properties, logService, environment, "tiny-oauth-server", tracer);
    }

    private HttpRequestLoggingProperties defaultProperties() {
        HttpRequestLoggingProperties properties = new HttpRequestLoggingProperties();
        properties.setEnabled(true);
        return properties;
    }

    private Object invokeObj(Object target, String methodName, Object... args) {
        return ReflectionTestUtils.invokeMethod(target, methodName, args);
    }

    private String invokeString(Object target, String methodName, Object... args) {
        return (String) ReflectionTestUtils.invokeMethod(target, methodName, args);
    }

    private boolean invokeBoolean(Object target, String methodName, Object... args) {
        Boolean result = (Boolean) ReflectionTestUtils.invokeMethod(target, methodName, args);
        return Boolean.TRUE.equals(result);
    }
}
