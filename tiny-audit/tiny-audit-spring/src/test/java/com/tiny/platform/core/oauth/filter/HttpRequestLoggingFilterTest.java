package com.tiny.platform.core.oauth.filter;

import com.tiny.platform.core.oauth.config.HttpRequestLoggingProperties;
import com.tiny.platform.core.oauth.model.HttpRequestLog;
import com.tiny.platform.core.oauth.service.HttpRequestLogService;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class HttpRequestLoggingFilterTest {

    @ParameterizedTest
    @CsvSource({"/auth/login,302", "/auth/logout,302"})
    void shouldAuditCurrentSecurityEndpointsWithoutController(String path, int status) throws Exception {
        HttpRequestLogService logService = mock(HttpRequestLogService.class);
        HttpRequestLoggingFilter filter = newFilter(defaultProperties(), logService);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, resp) -> ((HttpServletResponse) resp).setStatus(status));

        ArgumentCaptor<HttpRequestLog> captor = ArgumentCaptor.forClass(HttpRequestLog.class);
        verify(logService).save(captor.capture());
        assertThat(captor.getValue().getRawPath()).isEqualTo(path);
        assertThat(captor.getValue().getStatus()).isEqualTo(status);
        assertThat(captor.getValue().getTraceId()).isEqualTo(response.getHeader("X-Trace-Id"));
        assertThat(captor.getValue().getSpanId()).isEqualTo("bbbbbbbbbbbbbbbb");
        assertThat(captor.getValue().getTraceSource()).isEqualTo("micrometer");
    }

    @Test
    void shouldSaveFallbackAuditLogForSecurityRejectedRequest() throws Exception {
        HttpRequestLogService logService = mock(HttpRequestLogService.class);
        HttpRequestLoggingFilter filter = newFilter(defaultProperties(), logService);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        request.setQueryString("client_id=web&password=secret123");
        request.setParameter("client_id", "web");
        request.setParameter("password", "secret123");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, resp) -> ((HttpServletResponse) resp).setStatus(401));

        ArgumentCaptor<HttpRequestLog> captor = ArgumentCaptor.forClass(HttpRequestLog.class);
        verify(logService).save(captor.capture());

        HttpRequestLog saved = captor.getValue();
        assertThat(saved.getStatus()).isEqualTo(401);
        assertThat(saved.getSuccess()).isFalse();
        assertThat(saved.getQueryString()).isEqualTo("client_id=web&password=***");
        assertThat(request.getAttribute(HttpRequestLoggingFilter.ATTR_AUDIT_LOGGED)).isEqualTo(Boolean.TRUE);
    }

    @Test
    void shouldNotDuplicateAuditLogWhenInterceptorAlreadyMarkedRequest() throws Exception {
        HttpRequestLogService logService = mock(HttpRequestLogService.class);
        HttpRequestLoggingFilter filter = newFilter(defaultProperties(), logService);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/test");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, resp) -> {
            req.setAttribute(HttpRequestLoggingFilter.ATTR_AUDIT_LOGGED, Boolean.TRUE);
            ((HttpServletResponse) resp).setStatus(401);
        });

        verify(logService, never()).save(org.mockito.ArgumentMatchers.any(HttpRequestLog.class));
    }

    @Test
    void shouldKeepCorrelationSeparateFromOfficialTrace() throws Exception {
        HttpRequestLogService logService = mock(HttpRequestLogService.class);
        HttpRequestLoggingFilter filter = newFilter(defaultProperties(), logService);

        String traceId = "0123456789abcdef0123456789abcdef";
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/oauth2/authorize");
        request.setQueryString("client_id=web&trace_id=" + traceId);
        request.setParameter("client_id", "web");
        request.addHeader("X-Correlation-Id", traceId);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, resp) -> ((HttpServletResponse) resp).setStatus(302));

        assertThat(response.getHeader("X-Trace-Id")).isEqualTo("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        assertThat(response.getHeader("X-Correlation-Id")).isEqualTo(traceId);
        assertThat(request.getAttribute(HttpRequestLoggingFilter.ATTR_TRACE_SOURCE)).isEqualTo("micrometer");

        ArgumentCaptor<HttpRequestLog> captor = ArgumentCaptor.forClass(HttpRequestLog.class);
        verify(logService).save(captor.capture());
        assertThat(captor.getValue().getTraceId()).isEqualTo(response.getHeader("X-Trace-Id"));
    }

    @Test
    void shouldIgnoreRemovedTraceHeadersAndQueryParameter() throws Exception {
        HttpRequestLoggingProperties properties = defaultProperties();
        HttpRequestLogService logService = mock(HttpRequestLogService.class);
        HttpRequestLoggingFilter filter = newFilter(properties, logService);

        String traceId = "fedcba9876543210fedcba9876543210";
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/oauth2/authorize");
        request.setQueryString("trace_id=" + traceId);
        request.setParameter("trace_id", traceId);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, resp) -> ((HttpServletResponse) resp).setStatus(302));

        assertThat(request.getAttribute(HttpRequestLoggingFilter.ATTR_TRACE_SOURCE)).isNotEqualTo("query_trace_id");
        assertThat(response.getHeader("X-Trace-Id")).isNotEqualTo(traceId);
    }

    private HttpRequestLoggingFilter newFilter(HttpRequestLoggingProperties properties, HttpRequestLogService logService) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("test");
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
}
