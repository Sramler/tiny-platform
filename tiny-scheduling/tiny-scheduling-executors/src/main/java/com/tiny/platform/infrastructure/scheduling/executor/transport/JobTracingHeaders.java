package com.tiny.platform.infrastructure.scheduling.executor.transport;

import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 使用平台 Micrometer/W3C 配置传播当前调用上下文，不解析自定义追踪头、不生成替代 Trace ID。
 * 必须在当前调用的 span scope 内获取；异步轮询/回调的独立调用使用各自 scope。
 * 本工具不把追踪上下文当作持久化执行身份，也不传播租户或凭证为 baggage。
 */
public final class JobTracingHeaders implements Supplier<Map<String,String>> {
    private final Tracer tracer;
    private final Propagator propagator;
    public JobTracingHeaders(Tracer tracer,Propagator propagator) {
        this.tracer=java.util.Objects.requireNonNull(tracer);
        this.propagator=java.util.Objects.requireNonNull(propagator);
    }
    public Map<String,String> get() {
        Map<String,String> headers=new LinkedHashMap<>();
        var span=tracer.currentSpan();
        if(span!=null) propagator.inject(span.context(),headers,Map::put);
        // 仅允许标准诊断上下文跨边界，避免部署中的 baggage 自动携带业务敏感数据。
        headers.keySet().removeIf(key->!key.equalsIgnoreCase("traceparent") && !key.equalsIgnoreCase("tracestate"));
        return Map.copyOf(headers);
    }
}
