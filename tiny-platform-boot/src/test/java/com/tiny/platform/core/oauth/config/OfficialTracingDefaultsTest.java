package com.tiny.platform.core.oauth.config;

import io.micrometer.tracing.Tracer;
import io.micrometer.registry.otlp.OtlpMeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.resources.Resource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.micrometer.observation.autoconfigure.ObservationAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.otlp.OtlpMetricsExportAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration;
import org.springframework.boot.micrometer.tracing.autoconfigure.MicrometerTracingAutoConfiguration;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.otlp.OtlpTracingAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.FileSystemResource;

import static org.assertj.core.api.Assertions.assertThat;

class OfficialTracingDefaultsTest {
    @Test
    void shouldKeepRealTracingWithoutExporterUsingApplicationDefaults() throws Exception {
        // Resolve the shipped YAML defaults without developer environment overrides or loading business beans.
        MutablePropertySources sources = new MutablePropertySources();
        // src/test/resources/application.yaml shadows production defaults on the test classpath.
        new YamlPropertySourceLoader().load("application", new FileSystemResource("src/main/resources/application.yaml"))
                .forEach(sources::addLast);
        var defaults = new PropertySourcesPropertyResolver(sources);
        assertThat(defaults.getProperty("management.tracing.export.otlp.enabled")).isEqualTo("false");
        assertThat(defaults.getProperty("management.otlp.metrics.export.enabled")).isEqualTo("false");
        assertThat(defaults.getProperty("management.tracing.propagation.type")).isEqualTo("W3C");
        assertThat(defaults.getProperty("management.tracing.sampling.probability")).isEqualTo("0.1");

        // Use SpringApplication so Boot's OTel event-publisher application listener runs too.
        try (var context = new SpringApplicationBuilder(DefaultsApp.class).web(WebApplicationType.NONE)
                .run("--spring.config.name=tracing-defaults-test", "--spring.main.banner-mode=off",
                        "--logging.level.root=WARN", "--logging.level.org.springframework=WARN",
                        "--spring.application.name=" + defaults.getProperty("spring.application.name"),
                        "--management.tracing.export.otlp.enabled="
                                + defaults.getProperty("management.tracing.export.otlp.enabled"),
                        "--management.otlp.metrics.export.enabled="
                                + defaults.getProperty("management.otlp.metrics.export.enabled"),
                        "--management.tracing.propagation.type=" + defaults.getProperty("management.tracing.propagation.type"))) {
            assertThat(context.getBean(Resource.class).getAttribute(AttributeKey.stringKey("service.name")))
                    .isEqualTo("tiny-platform");
            assertThat(context.getBeansOfType(Tracer.class)).hasSize(1);
            assertThat(context.getBeansOfType(OtlpHttpSpanExporter.class)).isEmpty();
            assertThat(context.getBeansOfType(OtlpGrpcSpanExporter.class)).isEmpty();
            assertThat(context.getBeansOfType(OtlpMeterRegistry.class)).isEmpty();
            assertThat(context.getBeansOfType(SimpleMeterRegistry.class)).hasSize(1);
            Tracer tracer = context.getBean(Tracer.class);
            var span = tracer.nextSpan().name("no-export-probe").start();
            try (var scope = tracer.withSpan(span)) {
                assertThat(span.context().traceId()).matches("[0-9a-f]{32}");
                assertThat(org.slf4j.MDC.get("traceId")).isEqualTo(span.context().traceId());
            } finally {
                span.end();
            }
            assertThat(tracer.currentSpan()).isNull();
            assertThat(org.slf4j.MDC.get("traceId")).isNull();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({MetricsAutoConfiguration.class, SimpleMetricsExportAutoConfiguration.class,
            OtlpMetricsExportAutoConfiguration.class, ObservationAutoConfiguration.class, OpenTelemetrySdkAutoConfiguration.class,
            OpenTelemetryTracingAutoConfiguration.class, MicrometerTracingAutoConfiguration.class,
            OtlpTracingAutoConfiguration.class})
    static class DefaultsApp { }
}
