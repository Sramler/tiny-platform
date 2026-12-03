package com.tiny.platform.infrastructure.scheduling.service;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class SchedulingExecutionLogStoreTest {
    @Test
    void persistsTheActualCurrentSpanTraceIdRatherThanARequestHeaderOrBusinessId() {
        var jdbc = mock(JdbcTemplate.class);
        var tracer = mock(Tracer.class);
        var span = mock(Span.class);
        var context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn("0123456789abcdef0123456789abcdef");
        var store = new SchedulingExecutionLogStore(jdbc);
        ReflectionTestUtils.setField(store, "tracer", tracer);

        store.append(1712L, 1, null, "EXECUTION_STARTED", "Worker started");

        var invocation = mockingDetails(jdbc).getInvocations().iterator().next();
        assertEquals("0123456789abcdef0123456789abcdef", invocation.getArguments()[6]);
    }
}
