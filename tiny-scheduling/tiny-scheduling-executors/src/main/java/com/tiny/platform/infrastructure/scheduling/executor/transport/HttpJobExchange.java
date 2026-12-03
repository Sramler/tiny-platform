package com.tiny.platform.infrastructure.scheduling.executor.transport;

import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import tools.jackson.databind.ObjectMapper;

/**
 * 固定目标的 HTTP JSON 任务协议。目标由部署配置确定，不从任务参数读取 URL。
 * 认证头按请求从凭证服务获取；追踪头应由官方 Micrometer Propagator 生成，不能用任务 ID 伪造。
 */
public final class HttpJobExchange implements RemoteJobHandler.Exchange, JobControlExchange, AutoCloseable {
    private final URI endpoint;
    private final Duration timeout;
    private final Supplier<Map<String,String>> headers;
    private final ObjectMapper json=new ObjectMapper();
    private final HttpClient client;
    public HttpJobExchange(URI endpoint, Duration timeout, Supplier<Map<String,String>> headers, boolean localDevelopment) {
        if (endpoint.getHost()==null || endpoint.getUserInfo()!=null || endpoint.getFragment()!=null
                || !("https".equals(endpoint.getScheme()) || (localDevelopment && "http".equals(endpoint.getScheme())
                && ("127.0.0.1".equals(endpoint.getHost()) || "[::1]".equals(endpoint.getHost())))))
            throw new IllegalArgumentException("HTTP 执行端须为 HTTPS；明文只允许显式本地测试");
        if (timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofMinutes(5))>0)
            throw new IllegalArgumentException("请求超时必须在 0 到 5 分钟之间");
        this.endpoint=endpoint; this.timeout=timeout; this.headers=Objects.requireNonNull(headers);
        // 禁止重定向，避免认证凭证和业务输入被转发到另一个地址。
        client=HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
    }
    public JobHandler.Observation exchange(RemoteJobHandler.Request request) throws Exception {
        return exchangePayload(request,request.tracing(),JobHandler.Observation.class);
    }
    public com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.ControlObservation exchangeControl(JobControlExchange.Request request) throws Exception {
        return exchangePayload(request,request.tracing(),com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.ControlObservation.class);
    }
    private <T> T exchangePayload(Object request,Map<String,String> tracing,Class<T> responseType) throws Exception {
        var builder=HttpRequest.newBuilder(endpoint).timeout(timeout).header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(request)));
        headers.get().forEach(builder::header);
        tracing.forEach(builder::setHeader);
        var response=client.send(builder.build(),ignored -> new LimitedBody());
        if (response.statusCode()!=200) throw new java.io.IOException("远端结果未确认，HTTP 状态="+response.statusCode());
        if (response.body().length>1048576) throw new java.io.IOException("远端响应超过限制");
        return json.readValue(response.body(),responseType);
    }
    /** 随 Spring Bean 销毁关闭连接池，避免测试或热重载遗留资源。 */
    @Override public void close() { client.close(); }
    /** 在接收过程中限制内存，而不是等整个响应分配完成后再检查。 */
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate=HttpResponse.BodySubscribers.ofByteArray();
        private java.util.concurrent.Flow.Subscription subscription;
        private int received;
        public java.util.concurrent.CompletionStage<byte[]> getBody() { return delegate.getBody(); }
        public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) {
            this.subscription=subscription; delegate.onSubscribe(subscription);
        }
        public void onNext(java.util.List<java.nio.ByteBuffer> buffers) {
            for(var buffer:buffers) {
                if(buffer.remaining()>1048576-received) {
                    subscription.cancel(); delegate.onError(new java.io.IOException("远端响应超过限制")); return;
                }
                received+=buffer.remaining();
            }
            delegate.onNext(buffers);
        }
        public void onError(Throwable failure) { delegate.onError(failure); }
        public void onComplete() { delegate.onComplete(); }
    }
}
