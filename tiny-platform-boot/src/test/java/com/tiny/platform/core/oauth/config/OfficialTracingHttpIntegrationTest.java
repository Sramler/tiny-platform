package com.tiny.platform.core.oauth.config;

import com.sun.net.httpserver.HttpServer;
import com.tiny.platform.core.oauth.interceptor.HttpRequestLoggingInterceptor;
import com.tiny.platform.core.oauth.interceptor.HttpAuditIdentityResolver;
import com.tiny.platform.core.oauth.model.HttpRequestLog;
import com.tiny.platform.core.oauth.service.HttpRequestLogService;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.export.config.ExportConfig;
import com.tiny.platform.infrastructure.core.exception.base.BaseExceptionHandler;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration;
import org.springframework.boot.micrometer.observation.autoconfigure.ObservationAutoConfiguration;
import org.springframework.boot.micrometer.tracing.autoconfigure.MicrometerTracingAutoConfiguration;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.otlp.OtlpTracingAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcObservationAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Isolated real HTTP: real Tomcat, Boot tracing, Security, application and native export executors, and OTLP HTTP.
 * Only audit persistence is replaced by an in-memory sink; no database or production collector.
 * Deliberately NOT the e2e profile (the production logging Filter must be registered).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(30)
class OfficialTracingHttpIntegrationTest {
    private static final String PARENT_TRACE = "0123456789abcdef0123456789abcdef";
    private static final String PARENT_SPAN = "0123456789abcdef";
    private ConfigurableApplicationContext context;
    private HttpServer collector;
    private String baseUrl;
    private final LinkedBlockingQueue<byte[]> otlpRequests = new LinkedBlockingQueue<>();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @TempDir
    static Path temporaryDirectory;

    @BeforeAll
    void start() throws Exception {
        Path scratch = Files.createDirectory(temporaryDirectory.toRealPath().resolve("export-scratch"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        collector = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        collector.createContext("/v1/traces", exchange -> {
            otlpRequests.add(exchange.getRequestBody().readAllBytes());
            exchange.getResponseHeaders().set("Content-Type", "application/x-protobuf");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        collector.start();
        context = new SpringApplicationBuilder(TestApp.class).run(
                "--spring.config.name=tracing-isolated-test", "--spring.profiles.active=tracing-test",
                "--server.port=0", "--server.address=127.0.0.1", "--spring.main.banner-mode=off",
                "--spring.application.name=tracing-test", "--logging.config=",
                "--logging.level.root=WARN", "--logging.level.org.springframework=WARN",
                "--logging.level.com.tiny=INFO",
                "--management.tracing.sampling.probability=1", "--management.tracing.propagation.type=W3C",
                "--management.tracing.export.otlp.enabled=true",
                "--management.opentelemetry.tracing.export.otlp.endpoint=http://127.0.0.1:"
                        + collector.getAddress().getPort() + "/v1/traces",
                "--spring.task.execution.pool.core-size=1", "--spring.task.execution.pool.max-size=1",
                "--tiny.export.native.scratch-directory=" + scratch,
                "--tiny.export.native.worker-pool-size=1", "--tiny.export.native.response-pool-size=1");
        baseUrl = "http://127.0.0.1:"
                + ((ServletWebServerApplicationContext) context).getWebServer().getPort();
    }

    @AfterAll
    void stop() {
        if (context != null) { context.close(); }
        if (collector != null) { collector.stop(0); }
        client.close();
        MDC.clear();
    }

    @Test
    void shouldUseOneTraceForResponseMdcAuditAndOtlpWithRealParent() throws Exception {
        HttpResponse<String> response = get("/ids", "traceparent", parent("01"),
                "X-Correlation-Id", "ffffffffffffffffffffffffffffffff");
        String[] ids = response.body().split("\\|");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(ids[0]).isEqualTo(PARENT_TRACE);
        assertThat(ids[1]).matches("[0-9a-f]{16}").isNotEqualTo(PARENT_SPAN);
        assertThat(response.headers().firstValue("X-Trace-Id")).contains(ids[0]);
        assertThat(response.headers().firstValue("X-Request-Id")).contains(ids[2]);
        assertThat(response.headers().firstValue("X-Correlation-Id")).contains(ids[3]);
        flush();
        HttpRequestLog audit = context.getBean(AuditSink.class).logs.stream()
                .filter(log -> ids[2].equals(log.getRequestId())).findFirst().orElseThrow();
        assertThat(audit.getTraceId()).isEqualTo(ids[0]);
        // Security creates a secured-request child span around the Controller.
        assertThat(context.getBean(RecordingExporter.class).spans)
                .anySatisfy(span -> {
                    assertThat(span.getTraceId()).isEqualTo(ids[0]);
                    assertThat(span.getSpanId()).isEqualTo(audit.getSpanId());
                    assertThat(span.getParentSpanId()).isEqualTo(PARENT_SPAN);
                });
        assertThat(context.getBean(RecordingExporter.class).spans)
                .anySatisfy(span -> {
                    assertThat(span.getSpanId()).isEqualTo(ids[1]);
                    assertThat(span.getParentSpanId()).isEqualTo(audit.getSpanId());
                });
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        boolean found = false;
        while (System.nanoTime() < deadline) {
            byte[] wire = otlpRequests.poll(100, TimeUnit.MILLISECONDS);
            if (wire != null && HexFormat.of().formatHex(wire).contains(audit.getSpanId())) {
                assertThat(HexFormat.of().formatHex(wire)).contains(PARENT_TRACE);
                found = true;
                break;
            }
        }
        assertThat(found).as("official exporter sent the actual span over OTLP HTTP").isTrue();
    }

    @Test
    void shouldReturnActualTraceInProblemDetail() throws Exception {
        HttpResponse<String> response = get("/failure", "traceparent", parent("01"));
        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.headers().firstValue("X-Trace-Id")).contains(PARENT_TRACE);
        var body = context.getBean(tools.jackson.databind.json.JsonMapper.class).readTree(response.body());
        assertThat(body.path("traceId").asText()).isEqualTo(PARENT_TRACE);
        assertThat(body.path("requestId").asText())
                .isEqualTo(response.headers().firstValue("X-Request-Id").orElseThrow());
        assertThat(context.getBean(AuditSink.class).logs).anySatisfy(log -> {
            assertThat(log.getRequestId()).isEqualTo(body.path("requestId").asText());
            assertThat(log.getTraceId()).isEqualTo(PARENT_TRACE);
            assertThat(log.getStatus()).isEqualTo(500);
        });
    }

    @Test
    void shouldPropagateThroughAsyncProxyAndServletCallable() throws Exception {
        for (String path : List.of("/annotated", "/callable")) {
            HttpResponse<String> response = get(path, "traceparent", parent("01"),
                    "X-Correlation-Id", "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee");
            assertThat(response.statusCode()).isEqualTo(200);
            String[] ids = response.body().split("\\|");
            assertThat(ids[0]).isEqualTo(PARENT_TRACE);
            assertThat(ids[1]).matches("[0-9a-f]{16}");
            assertThat(ids[2]).isEqualTo(response.headers().firstValue("X-Request-Id").orElseThrow());
            assertThat(ids[3]).isEqualTo("eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee");
        }
    }

    @Test
    void shouldIgnoreLegacyHeadersAndMalformedW3cAndKeepRequestsIndependent() throws Exception {
        for (String value : List.of("ff-" + PARENT_TRACE + "-" + PARENT_SPAN + "-01",
                "00-" + PARENT_TRACE + "-0000000000000000-01")) {
            HttpResponse<String> response = get("/ids?trace_id=" + PARENT_TRACE,
                    "traceparent", value, "X-Trace-Id", PARENT_TRACE, "x-b3-traceid", PARENT_TRACE);
            assertThat(response.headers().firstValue("X-Trace-Id").orElseThrow())
                    .matches("[0-9a-f]{32}").isNotEqualTo(PARENT_TRACE);
            assertThat(response.headers().firstValue("X-Correlation-Id")).isEmpty();
        }
        HttpResponse<String> legacy = get("/ids?trace_id=" + PARENT_TRACE,
                "X-Trace-Id", PARENT_TRACE, "trace-id", PARENT_TRACE,
                "b3", PARENT_TRACE + "-" + PARENT_SPAN + "-1",
                "X-B3-TraceId", PARENT_TRACE, "X-B3-SpanId", PARENT_SPAN, "X-B3-Sampled", "1");
        assertThat(legacy.headers().firstValue("X-Trace-Id").orElseThrow())
                .matches("[0-9a-f]{32}").isNotEqualTo(PARENT_TRACE);
        String first = get("/ids").headers().firstValue("X-Trace-Id").orElseThrow();
        assertThat(get("/ids").headers().firstValue("X-Trace-Id").orElseThrow()).isNotEqualTo(first);
    }

    @Test
    void shouldKeepUnsampledIdsAndAuditSecurityRejection() throws Exception {
        HttpResponse<String> unsampled = get("/ids", "traceparent", parent("00"));
        assertThat(unsampled.body()).startsWith(PARENT_TRACE + "|");
        String unsampledSpan = unsampled.body().split("\\|")[1];
        HttpResponse<String> denied = get("/denied", "traceparent", parent("01"));
        assertThat(denied.statusCode()).isEqualTo(401);
        assertThat(denied.headers().firstValue("X-Trace-Id")).contains(PARENT_TRACE);
        String requestId = denied.headers().firstValue("X-Request-Id").orElseThrow();
        assertThat(context.getBean(AuditSink.class).logs).anySatisfy(log -> {
            assertThat(log.getRequestId()).isEqualTo(requestId);
            assertThat(log.getStatus()).isEqualTo(401);
            assertThat(log.getTraceId()).isEqualTo(PARENT_TRACE);
        });
        flush();
        assertThat(context.getBean(RecordingExporter.class).spans)
                .noneMatch(span -> span.getSpanId().equals(unsampledSpan));
    }

    @Test
    void shouldRestoreApplicationExecutorContextAfterChildAndException() throws Exception {
        HttpResponse<String> response = get("/async",
                "traceparent", parent("01"), "X-Correlation-Id", "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        String[] ids = response.body().split("\\|");
        assertThat(ids[0]).isEqualTo(PARENT_TRACE);
        assertThat(ids[1]).isNotEqualTo(ids[2]); // child differs from server span
        assertThat(ids[3]).isEqualTo("eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee");
        ThreadPoolTaskExecutor executor = context.getBean("taskExecutor", ThreadPoolTaskExecutor.class);
        // Bypass decoration so clearMissing cannot mask leaked worker-thread state.
        String residue = executor.getThreadPoolExecutor().submit(() -> String.valueOf(context.getBean(Tracer.class).currentSpan())
                + MDC.get("traceId") + MDC.get("spanId") + MDC.get("correlationId")
                + MDC.get("requestId")).get(5, TimeUnit.SECONDS);
        assertThat(residue).isEqualTo("nullnullnullnullnull");
        flush();
        assertThat(context.getBean(RecordingExporter.class).spans).anySatisfy(span -> {
            assertThat(span.getSpanId()).isEqualTo(ids[1]);
            assertThat(span.getParentSpanId()).isEqualTo(ids[2]);
        });
    }

    @Test
    void shouldPropagateRequestTraceToNativeExportResponseAndClearReusedThread() throws Exception {
        String correlationId = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee";
        for (String flags : List.of("01", "00")) {
            HttpResponse<String> response = get("/native-executor?executor=nativeExportResponseExecutor",
                    "traceparent", parent(flags), "X-Correlation-Id", correlationId);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            assertThat(response.headers().firstValue("X-Trace-Id")).contains(PARENT_TRACE);
            String[] ids = response.body().split(java.util.regex.Pattern.quote("|"));
            assertThat(ids[0]).isEqualTo(PARENT_TRACE);
            assertThat(ids[1]).matches("[0-9a-f]{16}");
            assertThat(ids[2]).isEqualTo(response.headers().firstValue("X-Request-Id").orElseThrow());
            assertThat(ids[3]).isEqualTo(correlationId);
        }

        var executor = context.getBean("nativeExportResponseExecutor", ExecutorService.class);
        assertThat(executor.submit(OfficialTracingHttpIntegrationTest::capturedIds).get(5, TimeUnit.SECONDS))
                .isEqualTo("null|null|null|null");
    }

    @Test
    void shouldIsolateNativeExportBackgroundWorkerFromRequestThreadContext() throws Exception {
        HttpResponse<String> response = get("/native-executor?executor=nativeExportWorkerExecutor",
                "traceparent", parent("01"), "X-Correlation-Id", "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(response.headers().firstValue("X-Trace-Id")).contains(PARENT_TRACE);
        assertThat(response.body()).isEqualTo("null|null|null|null");
    }

    private String parent(String flags) { return "00-" + PARENT_TRACE + "-" + PARENT_SPAN + "-" + flags; }
    private HttpResponse<String> get(String path, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(10));
        if (headers.length > 0) { request.headers(headers); }
        return client.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
    }
    private void flush() {
        CompletableResultCode result = context.getBean(SdkTracerProvider.class).forceFlush().join(5, TimeUnit.SECONDS);
        assertThat(result.isSuccess()).isTrue();
    }

    @Test
    void shouldCloseLocalSpanAndRestoreBusinessMdcWhenUnobservedRequestThrows() {
        Tracer tracer = context.getBean(Tracer.class);
        assertThat(tracer.currentSpan()).isNull();
        var request = new org.springframework.mock.web.MockHttpServletRequest("GET", "/export/failure");
        request.addHeader("X-Correlation-Id", "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee");
        var response = new org.springframework.mock.web.MockHttpServletResponse();
        MDC.put("requestId", "outer-request");
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> context.getBean(
                    com.tiny.platform.core.oauth.filter.HttpRequestLoggingFilter.class).doFilter(request, response,
                    (req, res) -> {
                        assertThat(tracer.currentSpan()).isNotNull();
                        assertThat(MDC.get("traceId")).isEqualTo(response.getHeader("X-Trace-Id"));
                        throw new jakarta.servlet.ServletException("expected local failure");
                    })).isInstanceOf(jakarta.servlet.ServletException.class).hasMessage("expected local failure");
            assertThat(tracer.currentSpan()).isNull();
            assertThat(MDC.get("traceId")).isNull();
            assertThat(MDC.get("correlationId")).isNull();
            assertThat(MDC.get("requestId")).isEqualTo("outer-request");
        } finally {
            MDC.clear();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAsync
    @EnableWebSecurity
    @ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, SslAutoConfiguration.class,
            DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class,
            MetricsAutoConfiguration.class, SimpleMetricsExportAutoConfiguration.class, ObservationAutoConfiguration.class,
            OpenTelemetrySdkAutoConfiguration.class, OpenTelemetryTracingAutoConfiguration.class,
            MicrometerTracingAutoConfiguration.class, OtlpTracingAutoConfiguration.class,
            WebMvcObservationAutoConfiguration.class, SecurityFilterAutoConfiguration.class})
    @Import({HttpRequestLoggingFilterConfig.class, HttpRequestLoggingProperties.class, ContextPropagationConfig.class,
            AsyncExecutionConfig.class, ExportConfig.class, HttpRequestLoggingInterceptor.class,
            HttpRequestLoggingMvcConfig.class,
            ProbeController.class, AsyncProbe.class, TestErrors.class})
    static class TestApp {
        @Bean HttpAuditIdentityResolver auditIdentityResolver() {
            return new HttpAuditIdentityResolver() {
                @Override public String currentIssuer() { return null; }
                @Override public String currentUserId() { return null; }
                @Override public Long currentActiveTenantId() { return null; }
            };
        }
        @Bean AuditSink auditSink() { return new AuditSink(); }
        @Bean RecordingExporter recordingExporter() { return new RecordingExporter(); }
        @Bean SpanProcessor recordingProcessor(RecordingExporter exporter) { return SimpleSpanProcessor.create(exporter); }
        @Bean SecurityFilterChain security(HttpSecurity http) throws Exception {
            return http.authorizeHttpRequests(r -> r.requestMatchers("/denied").authenticated().anyRequest().permitAll())
                    .exceptionHandling(e -> e.authenticationEntryPoint((req, res, ex) -> res.setStatus(401))).build();
        }
    }

    @RestController
    static class ProbeController {
        private final Tracer tracer;
        private final ConfigurableApplicationContext context;
        ProbeController(Tracer tracer, ConfigurableApplicationContext context) { this.tracer = tracer; this.context = context; }
        @GetMapping("/ids") String ids() {
            return capturedIds();
        }
        @GetMapping("/failure") String failure() { throw new IllegalStateException("expected tracing probe"); }
        @GetMapping("/callable") Callable<String> callable() { return OfficialTracingHttpIntegrationTest::capturedIds; }
        @GetMapping("/annotated") String annotated() throws Exception {
            return context.getBean(AsyncProbe.class).task().get(5, TimeUnit.SECONDS);
        }
        @GetMapping("/async") String async() throws Exception {
            String parent = tracer.currentSpan().context().spanId();
            return context.getBean("taskExecutor", ThreadPoolTaskExecutor.class).submit(() -> {
                assertThat(tracer.currentSpan().context().spanId()).isEqualTo(parent);
                Span child = tracer.nextSpan().name("async-child").start();
                String result = "";
                try (Tracer.SpanInScope scope = tracer.withSpan(child)) {
                    result = MDC.get("traceId") + "|" + MDC.get("spanId") + "|" + parent + "|" + MDC.get("correlationId");
                    throw new IllegalStateException("test-failure");
                } catch (IllegalStateException expected) {
                    assertThat(expected).hasMessage("test-failure");
                    child.error(expected);
                } finally { child.end(); }
                assertThat(MDC.get("spanId")).isEqualTo(parent);
                return result;
            }).get(5, TimeUnit.SECONDS);
        }

        @GetMapping("/native-executor") String nativeExecutor(@RequestParam String executor) throws Exception {
            assertThat(tracer.currentSpan().context().traceId()).isEqualTo(PARENT_TRACE);
            assertThat(MDC.get("requestId")).isNotBlank();
            assertThat(MDC.get("correlationId")).isEqualTo("eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee");
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
            TenantContext.setActiveTenantId(42L);
            try {
                String requestSpanId = tracer.currentSpan().context().spanId();
                FutureTask<String> work = new FutureTask<>(() -> {
                    if ("nativeExportResponseExecutor".equals(executor)) {
                        assertThat(tracer.currentSpan().context().spanId()).isEqualTo(requestSpanId);
                        assertThat(MDC.get("spanId")).isEqualTo(requestSpanId);
                    } else {
                        assertThat(tracer.currentSpan()).isNull();
                    }
                    assertThat(TenantContext.getActiveTenantId()).isNull();
                    assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
                    return capturedIds();
                });
                context.getBean(executor, ExecutorService.class).execute(work);
                return work.get(5, TimeUnit.SECONDS);
            } finally {
                TenantContext.clear();
            }
        }
    }
    private static String capturedIds() {
        return MDC.get("traceId") + "|" + MDC.get("spanId") + "|" + MDC.get("requestId") + "|" + MDC.get("correlationId");
    }
    static class AsyncProbe {
        @Async("taskExecutor") public CompletableFuture<String> task() { return CompletableFuture.completedFuture(capturedIds()); }
    }
    @RestControllerAdvice
    static class TestErrors extends BaseExceptionHandler { }
    static class AuditSink implements HttpRequestLogService {
        final List<HttpRequestLog> logs = new CopyOnWriteArrayList<>();
        @Override public void save(HttpRequestLog log) { logs.add(log); }
    }
    static class RecordingExporter implements SpanExporter {
        final List<SpanData> spans = new CopyOnWriteArrayList<>();
        @Override public CompletableResultCode export(Collection<SpanData> values) { spans.addAll(values); return CompletableResultCode.ofSuccess(); }
        @Override public CompletableResultCode flush() { return CompletableResultCode.ofSuccess(); }
        @Override public CompletableResultCode shutdown() { return CompletableResultCode.ofSuccess(); }
    }
}
