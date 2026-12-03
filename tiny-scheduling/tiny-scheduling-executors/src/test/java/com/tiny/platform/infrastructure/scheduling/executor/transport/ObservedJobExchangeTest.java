package com.tiny.platform.infrastructure.scheduling.executor.transport;

import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import io.micrometer.tracing.*;
import io.micrometer.tracing.propagation.Propagator;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ObservedJobExchangeTest {
    private final Tracer tracer=mock(Tracer.class);
    private final Span span=mock(Span.class,RETURNS_SELF);
    private final Span.Builder builder=mock(Span.Builder.class,RETURNS_SELF);
    private final Propagator propagator=mock(Propagator.class);
    private final Tracer.SpanInScope scope=mock(Tracer.SpanInScope.class);
    private final TraceContext context=mock(TraceContext.class);
    private final RemoteJobHandler.Request request=new RemoteJobHandler.Request("query",12L,2,null,"job:12:2","remote",Map.of(),Map.of(),null,Map.of());
    private void prepare() {
        when(tracer.spanBuilder()).thenReturn(builder);when(builder.start()).thenReturn(span);when(tracer.currentSpan()).thenReturn(span);
        when(tracer.withSpan(span)).thenReturn(scope);when(span.context()).thenReturn(context);
    }
    @Test @SuppressWarnings("unchecked") void propagatesOfficialContextButNotBaggageAndEndsSpan() throws Exception {
        prepare();
        doAnswer(call->{
            Map<String,String> carrier=call.getArgument(1);
            carrier.put("traceparent","00-0123456789abcdef0123456789abcdef-0123456789abcdef-01");
            carrier.put("baggage","private-data");return null;
        }).when(propagator).inject(eq(context),any(Map.class),any());
        var exchange=new ObservedJobExchange(tracer,propagator,JobHandler.Mode.HTTP,input->{
            assertEquals(1,input.tracing().size());assertTrue(input.tracing().containsKey("traceparent"));
            assertEquals("job:12:2",input.idempotencyKey());return JobHandler.Observation.success(1);
        });
        assertEquals(1,exchange.exchange(request).result());verify(scope).close();verify(span).end();
    }
    @Test void failureEndsSpanWithoutConvertingToBusinessFailure() {
        prepare();
        var failure=new java.io.IOException("结果未确认");
        var exchange=new ObservedJobExchange(tracer,propagator,JobHandler.Mode.SHELL,input->{throw failure;});
        assertSame(failure,assertThrows(java.io.IOException.class,()->exchange.exchange(request)));
        verify(span).error(failure);verify(span).end();verify(scope).close();
    }
}
