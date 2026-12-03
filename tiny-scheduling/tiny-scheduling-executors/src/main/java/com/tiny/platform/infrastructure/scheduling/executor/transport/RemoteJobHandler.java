package com.tiny.platform.infrastructure.scheduling.executor.transport;

import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 远端任务统一协议适配器，不包含卸载、对账等业务逻辑。
 * 提交确认丢失时将异常交回平台执行账本处理，绝不在传输层自行重试。
 */
public final class RemoteJobHandler implements JobHandler {
    /** 执行身份与业务参数分离；回调凭证只能发送给受信执行端，禁止输出到日志。 */
    public record Request(String action, Long instanceId, int attempt, Long tenantId,
                          String idempotencyKey, String remoteId, Map<String,Object> context,
                          Map<String,Object> parameters, String callbackToken, Map<String,String> tracing) {
        @Override public String toString() {
            return "RemoteJobRequest[action=" + action + ", instanceId=" + instanceId + ", attempt=" + attempt + "]";
        }
    }
    /** 传输实现必须限制连接、读取时间及响应大小，不能将 HTTP 200 等同于业务成功。 */
    @FunctionalInterface public interface Exchange { Observation exchange(Request request) throws Exception; }
    private final Capabilities capabilities;
    private final Set<String> scopes;
    private final Exchange exchange;
    private final Consumer<Map<String,Object>> validator;
    private final java.util.function.Supplier<Map<String,String>> tracing;

    public RemoteJobHandler(Capabilities capabilities, Set<String> scopes, Exchange exchange,
                            Consumer<Map<String,Object>> validator) {
        this(capabilities,scopes,exchange,validator,Map::of);
    }
    /** tracing 应注入 JobTracingHeaders，不能来自任务参数或未经校验的业务头。 */
    public RemoteJobHandler(Capabilities capabilities, Set<String> scopes, Exchange exchange,
                            Consumer<Map<String,Object>> validator, java.util.function.Supplier<Map<String,String>> tracing) {
        if (capabilities.mode() == Mode.BEAN) throw new IllegalArgumentException("BEAN 使用本地处理器");
        if (scopes.isEmpty() || scopes.contains("*")) throw new IllegalArgumentException("远端执行器必须指定运行域白名单");
        this.capabilities=capabilities; this.scopes=Set.copyOf(scopes);
        this.exchange=Objects.requireNonNull(exchange); this.validator=Objects.requireNonNull(validator);
        this.tracing=Objects.requireNonNull(tracing);
    }
    public Capabilities capabilities() { return capabilities; }
    public Set<String> allowedScopes() { return scopes; }
    private void check(Long tenant) {
        if (!scopes.contains(tenant == null ? "PLATFORM" : "TENANT:" + tenant))
            throw new SecurityException("远端执行器运行域不匹配");
    }
    public void validate(Invocation invocation, Map<String,Object> parameters) {
        Objects.requireNonNull(invocation.context(), "执行上下文不能为空");
        if (invocation.instanceId() == null || invocation.instanceId() <= 0 || invocation.attempt() < 1)
            throw new IllegalArgumentException("执行身份无效");
        check(invocation.context().getExecutionTenantId());
        if (capabilities.resultMode()==ResultMode.CALLBACK
                && (invocation.callbackToken()==null || invocation.callbackToken().isBlank()))
            throw new IllegalArgumentException("异步回调必须提供平台签发的凭证");
        validator.accept(parameters);
    }
    public Observation submit(Invocation invocation, Map<String,Object> parameters) throws Exception {
        return submit(invocation,parameters,false);
    }
    /** 仅显式控制适配器可启用检查点退出；普通同步端点不能用 PAUSED 冒充完成。 */
    Observation submit(Invocation invocation, Map<String,Object> parameters, boolean checkpointExit) throws Exception {
        validate(invocation, parameters);
        var result=Objects.requireNonNull(exchange.exchange(new Request("submit", invocation.instanceId(), invocation.attempt(),
                invocation.context().getExecutionTenantId(), invocation.idempotencyKey(), null,
                invocation.executionMetadata(), java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(parameters)),
                capabilities.resultMode() == ResultMode.CALLBACK ? invocation.callbackToken() : null,traceHeaders())));
        // PAUSED 不是业务成功；协调器还须用控制回执核对检查点并确认本地提交段退出。
        if (checkpointExit && capabilities.resultMode()==ResultMode.SYNC && result.phase()==Phase.PAUSED)
            throw new com.tiny.platform.infrastructure.scheduling.service.JobPausedException();
        // 同步协议不能以“已接收”提前结束；违反约定时交由账本保留不确定性。
        if (capabilities.resultMode() == ResultMode.SYNC && !result.phase().terminal())
            throw new IllegalStateException("同步执行未返回最终业务结果");
        if (!result.phase().terminal() && (result.remoteId() == null || result.remoteId().isBlank()))
            throw new IllegalStateException("异步执行缺少远端执行标识");
        return result;
    }
    public Observation query(Long instance, int attempt, Long tenant, String remote) throws Exception {
        if (!capabilities.queryable()) throw new UnsupportedOperationException("执行端不支持查询");
        return control("query",instance,attempt,tenant,remote);
    }
    public Observation cancel(Long instance, int attempt, Long tenant, String remote) throws Exception {
        if (!capabilities.cancellable()) throw new UnsupportedOperationException("执行端不支持取消");
        // 返回 ACCEPTED 仅代表取消请求受理；真正 CANCELLED 必须由远端确认退出。
        return control("cancel",instance,attempt,tenant,remote);
    }
    private Observation control(String action, Long instance, int attempt, Long tenant, String remote) throws Exception {
        check(tenant);
        if (instance == null || instance <= 0 || attempt < 1 || remote == null || remote.isBlank())
            throw new IllegalArgumentException("远端执行身份无效");
        var result=Objects.requireNonNull(exchange.exchange(new Request(action,instance,attempt,tenant,
                "job:"+instance+":"+attempt,remote,Map.of(),Map.of(),null,traceHeaders())));
        if (!remote.equals(result.remoteId())) throw new SecurityException("远端响应执行标识不匹配");
        return result;
    }
    private Map<String,String> traceHeaders() {
        Map<String,String> result=new java.util.LinkedHashMap<>();
        tracing.get().forEach((key,value)-> {
            if("traceparent".equals(key) || "tracestate".equals(key)) result.put(key,value);
        });
        return Map.copyOf(result);
    }
}
