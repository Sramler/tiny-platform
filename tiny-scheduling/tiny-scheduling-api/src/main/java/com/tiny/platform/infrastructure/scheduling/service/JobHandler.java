package com.tiny.platform.infrastructure.scheduling.service;

import java.util.Map;
import java.util.Set;

/**
 * 四种执行模式共用的业务扩展契约。传输受理不等于业务执行成功。
 * 执行实例/尝试标识用于持久化生命周期；Trace ID 仅用于诊断调用，不作为幂等或认证依据。
 * 暂停、检查点恢复等高级控制由 JobControlHandler 显式声明，不能由运行模式推断。
 */
public interface JobHandler {
    enum Mode { BEAN, SHELL, HTTP, GRPC }
    enum ResultMode { SYNC, CALLBACK, POLL }
    enum Phase {
        SUBMITTING, ACCEPTED, RUNNING, PAUSED, UNKNOWN, SUCCESS, FAILED, CANCELLED;
        public boolean terminal() { return this == SUCCESS || this == FAILED || this == CANCELLED; }
    }
    record Capabilities(Mode mode, ResultMode resultMode, boolean queryable, boolean cancellable) {
        public Capabilities {
            java.util.Objects.requireNonNull(mode);
            java.util.Objects.requireNonNull(resultMode);
            if (resultMode == ResultMode.POLL && !queryable) throw new IllegalArgumentException("POLL requires status query");
        }
    }
    /** ID 和运行域由平台分配，与业务参数分离；回调凭证禁止输出到日志。 */
    final class Invocation {
        private final Long instanceId;
        private final int attempt;
        private final SchedulingExecutionContext context;
        private final String callbackToken;
        private final long executionEpoch;
        private final String inputDigest;
        private final java.util.function.Consumer<String> log;
        public Invocation(Long instanceId, int attempt, SchedulingExecutionContext context, String callbackToken) {
            this(instanceId,attempt,context,callbackToken,1,null);
        }
        public Invocation(Long instanceId,int attempt,SchedulingExecutionContext context,String callbackToken,long executionEpoch,String inputDigest) {
            if(executionEpoch<1) throw new IllegalArgumentException("执行代次必须为正数");
            this.instanceId=instanceId; this.attempt=attempt; this.context=context; this.callbackToken=callbackToken;
            this.executionEpoch=executionEpoch;this.inputDigest=inputDigest;
            this.log=JobExecutionLog.capture();
        }
        public Long instanceId() { return instanceId; }
        public int attempt() { return attempt; }
        public SchedulingExecutionContext context() { return context; }
        public String callbackToken() { return callbackToken; }
        public long executionEpoch() {return executionEpoch;}
        public String inputDigest() {return inputDigest;}
        /** 系统元数据独立于业务参数；检查点必须绑定当前不可变输入摘要。 */
        public Map<String,Object> executionMetadata() {
            Map<String,Object> result=new java.util.LinkedHashMap<>(context.toMap());
            result.put("executionEpoch",executionEpoch);
            if(inputDigest!=null)result.put("inputDigest",inputDigest);
            return java.util.Collections.unmodifiableMap(result);
        }
        public void log(String message) { log.accept(message); }
        public String idempotencyKey() { return "job:" + instanceId + ":" + attempt; }
        @Override public String toString() { return "JobInvocation[instanceId=" + instanceId + ", attempt=" + attempt + "]"; }
    }
    record Observation(Phase phase, String remoteId, Object result, String errorCode) {
        public Observation { java.util.Objects.requireNonNull(phase); }
        public static Observation success(Object result) { return new Observation(Phase.SUCCESS,null,result,null); }
        public static Observation accepted(String remoteId) { return new Observation(Phase.ACCEPTED,remoteId,null,null); }
    }
    Capabilities capabilities();
    /** 允许的运行域；Shell 适配必须覆盖并配置明确白名单。 */
    default Set<String> allowedScopes() { return Set.of("*"); }
    /** 纯本地前置校验，不允许 I/O 或业务副作用；校验失败才可证明尚未提交。 */
    default void validate(Invocation invocation, Map<String,Object> params) {}
    Observation submit(Invocation invocation, Map<String,Object> params) throws Exception;
    /** 查询/取消必须设置有限网络截止时间，取消请求受理不等于执行已经退出。 */
    default Observation query(Long instanceId, int attempt, Long tenantId, String remoteId) throws Exception {
        throw new UnsupportedOperationException("Status query not supported");
    }
    default Observation cancel(Long instanceId, int attempt, Long tenantId, String remoteId) throws Exception {
        throw new UnsupportedOperationException("Cancellation not supported");
    }
}
