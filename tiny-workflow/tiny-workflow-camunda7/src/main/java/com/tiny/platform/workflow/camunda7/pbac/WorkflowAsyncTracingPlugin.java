package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.tracing.TaskTrace;
import io.micrometer.tracing.Tracer;
import java.sql.Connection;
import java.sql.SQLException;
import org.camunda.bpm.engine.ProcessEngineException;
import org.camunda.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.camunda.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.camunda.bpm.engine.impl.context.Context;
import org.camunda.bpm.engine.impl.interceptor.CommandContext;
import org.camunda.bpm.engine.impl.interceptor.Session;
import org.camunda.bpm.engine.impl.interceptor.SessionFactory;
import org.camunda.bpm.engine.impl.jobexecutor.AsyncContinuationJobHandler;
import org.camunda.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.camunda.bpm.engine.impl.persistence.entity.JobEntity;
import org.camunda.bpm.engine.impl.persistence.entity.JobManager;
import org.springframework.beans.factory.ObjectProvider;

/** Associates each async continuation with the span active when Camunda created that job. */
final class WorkflowAsyncTracingPlugin extends AbstractProcessEnginePlugin {
    private final ObjectProvider<Tracer> tracers;

    WorkflowAsyncTracingPlugin(ObjectProvider<Tracer> tracers) {
        this.tracers = tracers;
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        Tracer tracer = tracers.getIfAvailable();
        if (tracer == null) return;
        // Use the engine's own transaction; rollback and job deletion also roll back or remove the link.
        configuration.getSessionFactories().put(JobManager.class, new SessionFactory() {
            @Override
            public Class<?> getSessionType() {
                return JobManager.class;
            }

            @Override
            public Session openSession() {
                return new TracedJobManager(tracer);
            }
        });
        var handler = new TracedContinuationHandler(tracer);
        configuration.getJobHandlers().put(handler.getType(), handler);
    }

    private static class TracedJobManager extends JobManager {
        private final Tracer tracer;

        TracedJobManager(Tracer tracer) {
            this.tracer = tracer;
        }

        @Override
        public void insertJob(JobEntity job) {
            super.insertJob(job);
            if (!isAsyncContinuation(job)) return;

            String traceparent = TaskTrace.capture(tracer);
            if (traceparent == null) return;

            try (var statement = connection(Context.getCommandContext()).prepareStatement(
                    "INSERT INTO workflow_async_job_trace(job_id,origin_traceparent) VALUES(?,?)")) {
                statement.setString(1, job.getId());
                statement.setString(2, traceparent);
                statement.executeUpdate();
            } catch (SQLException failure) {
                throw new ProcessEngineException("Could not store workflow job trace link", failure);
            }
        }

        @Override
        public void deleteJob(JobEntity job, boolean fireDeleteEvent) {
            super.deleteJob(job, fireDeleteEvent);
            if (!isAsyncContinuation(job)) return;

            try (var statement = connection(Context.getCommandContext()).prepareStatement(
                    "DELETE FROM workflow_async_job_trace WHERE job_id=?")) {
                statement.setString(1, job.getId());
                statement.executeUpdate();
            } catch (SQLException failure) {
                throw new ProcessEngineException("Could not remove workflow job trace link", failure);
            }
        }
    }

    private static class TracedContinuationHandler extends AsyncContinuationJobHandler {
        private final Tracer tracer;

        TracedContinuationHandler(Tracer tracer) {
            this.tracer = tracer;
        }

        @Override
        public void execute(AsyncContinuationConfiguration configuration, ExecutionEntity execution,
                            CommandContext context, String tenantId) {
            var job = context.getCurrentJob();
            var span = TaskTrace.execution(tracer, origin(context, job.getId()))
                    .name("workflow.job.execute")
                    .tag("workflow.job.id", job.getId())
                    .tag("workflow.process.instance.id", execution.getProcessInstanceId())
                    .start();
            try (var scope = tracer.withSpan(span)) {
                super.execute(configuration, execution, context, tenantId);
            } catch (RuntimeException failure) {
                span.error(failure);
                throw failure;
            } finally {
                span.end();
            }
        }
    }

    private static boolean isAsyncContinuation(JobEntity job) {
        return AsyncContinuationJobHandler.TYPE.equals(job.getJobHandlerType());
    }

    private static Connection connection(CommandContext context) {
        return context.getDbSqlSession().getSqlSession().getConnection();
    }

    private static String origin(CommandContext context, String jobId) {
        try (var statement = connection(context).prepareStatement(
                "SELECT origin_traceparent FROM workflow_async_job_trace WHERE job_id=?")) {
            statement.setString(1, jobId);
            try (var rows = statement.executeQuery()) {
                return rows.next() ? rows.getString(1) : null;
            }
        } catch (SQLException failure) {
            throw new ProcessEngineException("Could not load workflow job trace link", failure);
        }
    }
}
