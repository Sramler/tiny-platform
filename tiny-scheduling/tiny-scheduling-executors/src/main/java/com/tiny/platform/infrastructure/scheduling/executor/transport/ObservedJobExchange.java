package com.tiny.platform.infrastructure.scheduling.executor.transport;

import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.propagation.Propagator;
import java.util.Objects;

/**
 * 为每次提交、查询或取消建立独立的远端调用 span，并在结束/异常时关闭。
 * 长时间异步任务不维持一个无限存活的 span，业务生命周期始终由实例 ID 和尝试号关联。
 * 包装器应作为 RemoteJobHandler 的 Exchange 注入，而不是从业务参数读取追踪信息。
 */
public final class ObservedJobExchange implements RemoteJobHandler.Exchange {
    private final Tracer tracer;
    private final JobTracingHeaders headers;
    private final RemoteJobHandler.Exchange delegate;
    private final JobHandler.Mode mode;
    public ObservedJobExchange(Tracer tracer,Propagator propagator,JobHandler.Mode mode,RemoteJobHandler.Exchange delegate) {
        this.tracer=Objects.requireNonNull(tracer); this.headers=new JobTracingHeaders(tracer,propagator);
        this.mode=Objects.requireNonNull(mode); this.delegate=Objects.requireNonNull(delegate);
    }
    public JobHandler.Observation exchange(RemoteJobHandler.Request request) throws Exception {
        var span=tracer.spanBuilder().kind(Span.Kind.CLIENT).name("scheduling."+mode.name().toLowerCase(java.util.Locale.ROOT)+"."+request.action()).start();
        try(var scope=tracer.withSpan(span)) {
            // 实例标识仅为 trace 属性，不作为高基数指标标签或认证依据。
            span.tag("scheduling.instance.id",String.valueOf(request.instanceId()));
            span.tag("scheduling.attempt",Integer.toString(request.attempt()));
            return delegate.exchange(new RemoteJobHandler.Request(request.action(),request.instanceId(),request.attempt(),
                    request.tenantId(),request.idempotencyKey(),request.remoteId(),request.context(),request.parameters(),
                    request.callbackToken(),headers.get()));
        } catch(Exception failure) {
            span.error(failure); throw failure;
        } finally { span.end(); }
    }
}
