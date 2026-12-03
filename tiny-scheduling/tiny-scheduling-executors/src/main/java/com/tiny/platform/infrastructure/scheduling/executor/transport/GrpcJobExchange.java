package com.tiny.platform.infrastructure.scheduling.executor.transport;

import com.google.protobuf.StringValue;
import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import io.grpc.*;
import io.grpc.protobuf.ProtoUtils;
import io.grpc.stub.ClientCalls;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.ObjectMapper;

/**
 * 统一 gRPC 任务协议：StringValue 内承载与 HTTP 一致的 JSON 信封。
 * Channel 由部署层管理 TLS、凭证及官方追踪拦截器；本类不关闭共享 Channel，不启用自动业务重试。
 * 非本协议的第三方服务应提供独立适配，不能仅修改方法名就认为兼容。
 */
public final class GrpcJobExchange implements RemoteJobHandler.Exchange, JobControlExchange {
    public static final MethodDescriptor<StringValue,StringValue> METHOD=MethodDescriptor.<StringValue,StringValue>newBuilder()
            .setType(MethodDescriptor.MethodType.UNARY).setFullMethodName("tiny.scheduling.v1.Job/Execute")
            .setRequestMarshaller(ProtoUtils.marshaller(StringValue.getDefaultInstance()))
            .setResponseMarshaller(ProtoUtils.marshaller(StringValue.getDefaultInstance())).build();
    private final Channel channel;
    private final Duration timeout;
    private final ObjectMapper json=new ObjectMapper();
    public GrpcJobExchange(Channel channel, Duration timeout) {
        this.channel=java.util.Objects.requireNonNull(channel);
        if (timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofMinutes(5))>0)
            throw new IllegalArgumentException("gRPC 截止时间必须在 0 到 5 分钟之间");
        this.timeout=timeout;
    }
    public JobHandler.Observation exchange(RemoteJobHandler.Request request) throws Exception {
        return exchangePayload(request,request.tracing(),JobHandler.Observation.class);
    }
    public com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.ControlObservation exchangeControl(JobControlExchange.Request request) throws Exception {
        return exchangePayload(request,request.tracing(),com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.ControlObservation.class);
    }
    private <T> T exchangePayload(Object request,java.util.Map<String,String> tracing,Class<T> responseType) throws Exception {
        var metadata=new Metadata();
        tracing.forEach((key,value)->metadata.put(Metadata.Key.of(key,Metadata.ASCII_STRING_MARSHALLER),value));
        var traced=ClientInterceptors.intercept(channel,io.grpc.stub.MetadataUtils.newAttachHeadersInterceptor(metadata));
        var result=ClientCalls.blockingUnaryCall(traced,METHOD,CallOptions.DEFAULT
                .withDeadlineAfter(timeout.toMillis(),TimeUnit.MILLISECONDS).withMaxInboundMessageSize(1048576),
                StringValue.of(json.writeValueAsString(request)));
        return json.readValue(result.getValue(),responseType);
    }
}
