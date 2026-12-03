package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.tracing.TaskTrace;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import liquibase.integration.spring.SpringLiquibase;
import org.camunda.bpm.engine.ProcessEngine;
import org.camunda.bpm.engine.delegate.JavaDelegate;
import org.camunda.bpm.engine.spring.SpringTransactionsProcessEngineConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowAsyncTracingTest {
    @Test
    void persistsJobLinkAcrossRollbackAndRetryAndRemovesItOnCompletionOrCancellation() throws Exception {
        var exporter = new RecordingExporter();
        try (var provider = SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter)).build()) {
            var tracer = new OtelTracer(provider.get("workflow-test"), new OtelCurrentTraceContext(), event -> {});
            var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("CREATE TABLE pbac_export_job (id VARCHAR(36) PRIMARY KEY)");
            jdbc.execute("CREATE TABLE scheduling_task_instance (id BIGINT PRIMARY KEY)");
            var migration = new SpringLiquibase();
            migration.setDataSource(source);
            migration.setChangeLog("classpath:db/changelog/613-async-task-trace-links.yaml");
            migration.afterPropertiesSet();

            var failOnce = new AtomicBoolean(true);
            JavaDelegate delegate = execution -> {
                assertThat(tracer.currentSpan()).isNotNull();
                if (failOnce.getAndSet(false)) throw new IllegalStateException("rollback probe");
            };
            var configuration = new SpringTransactionsProcessEngineConfiguration();
            configuration.setProcessEngineName("workflow-tracing-" + UUID.randomUUID());
            configuration.setDataSource(source);
            var transactionManager = new DataSourceTransactionManager(source);
            configuration.setTransactionManager(transactionManager);
            configuration.setDatabaseSchemaUpdate("true");
            configuration.setJobExecutorActivate(false);
            configuration.setMetricsEnabled(false);
            configuration.setDbMetricsReporterActivate(false);
            configuration.setEnforceHistoryTimeToLive(false);
            configuration.setBeans(Map.of("probe", delegate));
            var beans = new StaticListableBeanFactory(Map.of("tracer", tracer));
            configuration.setProcessEnginePlugins(List.of(
                    new WorkflowTaskPbacConfiguration().workflowAsyncTracingPlugin(beans.getBeanProvider(Tracer.class))));
            var engine = configuration.buildProcessEngine();
            try (var worker = Executors.newSingleThreadExecutor()) {
                deploy(engine);
                var request = tracer.nextSpan().name("submit").start();
                String traceparent;
                String firstProcess;
                String cancelledProcess;
                try (var scope = tracer.withSpan(request)) {
                    traceparent = TaskTrace.capture(tracer);
                    firstProcess = start(engine);
                    cancelledProcess = start(engine);
                    String rolledBack = new TransactionTemplate(transactionManager).execute(status -> {
                        String process = start(engine);
                        status.setRollbackOnly();
                        return process;
                    });
                    assertThat(engine.getRuntimeService().createProcessInstanceQuery()
                            .processInstanceId(rolledBack).count()).isZero();
                    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_async_job_trace", Integer.class))
                            .isEqualTo(2);
                } finally {
                    request.end();
                }
                String firstJob = jobId(engine, firstProcess);
                String cancelledJob = jobId(engine, cancelledProcess);
                assertThat(origin(jdbc, firstJob)).containsExactly(traceparent);
                assertThat(origin(jdbc, cancelledJob)).containsExactly(traceparent);

                var failed = worker.submit(() -> engine.getManagementService().executeJob(firstJob));
                assertThatThrownBy(() -> failed.get(5, TimeUnit.SECONDS)).hasRootCauseMessage("rollback probe");
                assertThat(origin(jdbc, firstJob)).containsExactly(traceparent);
                assertThat(jobId(engine, firstProcess)).isEqualTo(firstJob);

                worker.submit(() -> engine.getManagementService().executeJob(firstJob)).get(5, TimeUnit.SECONDS);
                assertThat(origin(jdbc, firstJob)).isEmpty();
                engine.getRuntimeService().deleteProcessInstance(cancelledProcess, "test cancellation");
                assertThat(origin(jdbc, cancelledJob)).isEmpty();
                assertThat(worker.submit(tracer::currentSpan).get(5, TimeUnit.SECONDS)).isNull();

                var attempts = exporter.spans.stream().filter(span -> span.getName().equals("workflow.job.execute")).toList();
                assertThat(attempts).hasSize(2).allSatisfy(attempt -> {
                    assertThat(attempt.getTraceId()).isNotEqualTo(request.context().traceId());
                    assertThat(attempt.getParentSpanContext().isValid()).isFalse();
                    assertThat(attempt.getLinks()).singleElement().satisfies(link -> {
                        assertThat(link.getSpanContext().getTraceId()).isEqualTo(request.context().traceId());
                        assertThat(link.getSpanContext().getSpanId()).isEqualTo(request.context().spanId());
                    });
                });
                assertThat(attempts.get(0).getTraceId()).isNotEqualTo(attempts.get(1).getTraceId());

                String olderJob = jobId(engine, start(engine));
                assertThat(origin(jdbc, olderJob)).isEmpty();
                worker.submit(() -> engine.getManagementService().executeJob(olderJob)).get(5, TimeUnit.SECONDS);
                assertThat(exporter.spans.getLast().getLinks()).isEmpty();
            } finally {
                engine.close();
                jdbc.execute("SHUTDOWN");
            }
        }
    }

    private static void deploy(ProcessEngine engine) {
        engine.getRepositoryService().createDeployment().addString("tracing.bpmn", """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:camunda="http://camunda.org/schema/1.0/bpmn" targetNamespace="tracing-test">
              <process id="traced" isExecutable="true">
                <startEvent id="start"/><sequenceFlow id="toWork" sourceRef="start" targetRef="work"/>
                <serviceTask id="work" camunda:asyncBefore="true" camunda:delegateExpression="${probe}"/>
                <sequenceFlow id="toEnd" sourceRef="work" targetRef="end"/><endEvent id="end"/>
              </process>
            </definitions>
            """).deploy();
    }

    private static String start(ProcessEngine engine) {
        return engine.getRuntimeService().startProcessInstanceByKey("traced").getId();
    }

    private static String jobId(ProcessEngine engine, String process) {
        return engine.getManagementService().createJobQuery().processInstanceId(process).singleResult().getId();
    }

    private static List<String> origin(JdbcTemplate jdbc, String jobId) {
        return jdbc.queryForList("SELECT origin_traceparent FROM workflow_async_job_trace WHERE job_id=?", String.class, jobId);
    }

    private static final class RecordingExporter implements SpanExporter {
        private final List<SpanData> spans = new ArrayList<>();

        @Override
        public CompletableResultCode export(Collection<SpanData> batch) {
            spans.addAll(batch);
            return CompletableResultCode.ofSuccess();
        }

        @Override
        public CompletableResultCode flush() {
            return CompletableResultCode.ofSuccess();
        }

        @Override
        public CompletableResultCode shutdown() {
            return CompletableResultCode.ofSuccess();
        }
    }
}
