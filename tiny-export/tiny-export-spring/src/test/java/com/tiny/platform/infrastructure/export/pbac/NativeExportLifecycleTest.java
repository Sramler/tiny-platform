package com.tiny.platform.infrastructure.export.pbac;

import io.micrometer.tracing.Link;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class NativeExportLifecycleTest {
    @Test
    void queuedPendingJobsDoNotHideTheNextDispatchBatch() throws Exception {
        var ids = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var pending = new ArrayList<Runnable>();
        var limits = new ArrayList<Integer>();
        var worker = mock(NativeExportWorker.class);
        try (var sql = mockConstruction(JdbcTemplate.class, withSettings().defaultAnswer(call -> {
            if (!call.getMethod().getName().equals("query")) return RETURNS_DEFAULTS.answer(call);
            assertTrue(call.<String>getArgument(0).contains(NativeExportPhaseDiagnostics.Phase.DISPATCH.due()));
            var args = (Object[]) call.getRawArguments()[2];
            int limit = (Integer) args[3];
            limits.add(limit);
            return ids.subList(0, limit).stream().map(id -> new NativeExportLifecycle.PendingJob(id, null)).toList();
        }))) {
            var lifecycle = new NativeExportLifecycle(mock(DataSource.class), worker,
                mock(NativeExportRetention.class), mock(NativeExportFiles.class), pending::add,
                Clock.systemUTC(), ZoneOffset.UTC);
            lifecycle.poll();
            assertEquals(2, pending.size());
            lifecycle.poll();
            assertEquals(List.of(2, 4), limits);
            assertEquals(4, pending.size());
            pending.forEach(Runnable::run);
            for (UUID id : ids) verify(worker).executeDispatched(id);
            verifyNoMoreInteractions(worker);
        }
    }

    @Test
    void dispatchCreatesLinkedRootAndClosesScopeEvenWhenWorkFails() throws Exception {
        UUID id = UUID.randomUUID();
        String traceId = "0123456789abcdef0123456789abcdef";
        String spanId = "0123456789abcdef";
        String traceparent = "00-" + traceId + "-" + spanId + "-01";
        var tracer = mock(Tracer.class);
        var builder = mock(Span.Builder.class, RETURNS_SELF);
        var originBuilder = mock(TraceContext.Builder.class, RETURNS_SELF);
        var origin = mock(TraceContext.class);
        var span = mock(Span.class);
        var scope = mock(Tracer.SpanInScope.class);
        when(tracer.spanBuilder()).thenReturn(builder);
        when(tracer.traceContextBuilder()).thenReturn(originBuilder);
        when(originBuilder.build()).thenReturn(origin);
        when(builder.start()).thenReturn(span);
        when(tracer.withSpan(span)).thenReturn(scope);
        var worker = mock(NativeExportWorker.class);
        var failure = new IllegalStateException("execution failed");
        doThrow(failure).when(worker).executeDispatched(id);

        try (var sql = mockConstruction(JdbcTemplate.class, withSettings().defaultAnswer(call -> {
            if (!call.getMethod().getName().equals("query")) return RETURNS_DEFAULTS.answer(call);
            assertTrue(call.<String>getArgument(0).startsWith("SELECT id,origin_traceparent"));
            return List.of(new NativeExportLifecycle.PendingJob(id, traceparent));
        }))) {
            var lifecycle = new NativeExportLifecycle(mock(DataSource.class), worker,
                    mock(NativeExportRetention.class), mock(NativeExportFiles.class), Runnable::run,
                    Clock.systemUTC(), ZoneOffset.UTC);
            ReflectionTestUtils.setField(lifecycle, "tracer", tracer);
            lifecycle.poll();
        }

        verify(builder).setNoParent();
        verify(builder).addLink(new Link(origin));
        verify(originBuilder).traceId(traceId);
        verify(originBuilder).spanId(spanId);
        verify(originBuilder).sampled(true);
        verify(builder).tag("export.job.id", id.toString());
        var order = inOrder(tracer, worker, scope, span);
        order.verify(tracer).withSpan(span);
        order.verify(worker).executeDispatched(id);
        order.verify(scope).close();
        order.verify(span).error(failure);
        order.verify(span).end();
    }

}
