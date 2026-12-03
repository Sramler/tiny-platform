package com.tiny.platform.infrastructure.scheduling.executor.transport;

import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import com.tiny.platform.infrastructure.scheduling.service.JobControlHandler;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * BEAN 通用适配：同步函数走便捷入口，异步/执行控制走业务委托。
 * 不私建线程池或强杀 JVM 线程；中断、请求受理均不代表已退出。
 * 异步业务通过平台 JobResultCallback 回传结果，身份及凭证仍由持久化账本验证。
 */
public final class BeanJobHandler implements JobControlHandler {
    @FunctionalInterface public interface Business { Object execute(Invocation invocation, Map<String,Object> parameters) throws Exception; }
    private final Set<String> scopes;
    private final Consumer<Map<String,Object>> validator;
    private final JobHandler delegate;
    private final Capabilities capabilities;
    private final ControlCapabilities controls;
    public BeanJobHandler(Set<String> scopes, Consumer<Map<String,Object>> validator, Business business) {
        this(scopes,validator,synchronous(Objects.requireNonNull(business)));
    }
    /** 能力在注册时固定；支持暂停恢复的委托须同时实现 JobControlHandler。 */
    public BeanJobHandler(Set<String> scopes, Consumer<Map<String,Object>> validator, JobHandler delegate) {
        if (scopes.isEmpty()) throw new IllegalArgumentException("必须配置运行域");
        this.validator=Objects.requireNonNull(validator);
        this.delegate=Objects.requireNonNull(delegate); this.capabilities=Objects.requireNonNull(delegate.capabilities());
        var businessScopes=Set.copyOf(delegate.allowedScopes());
        var effective=new java.util.HashSet<>(scopes);
        if(scopes.contains("*")) effective=new java.util.HashSet<>(businessScopes);
        else if(!businessScopes.contains("*")) effective.retainAll(businessScopes);
        if(effective.isEmpty()) throw new IllegalArgumentException("包装器与业务委托没有共同运行域");
        this.scopes=Set.copyOf(effective);
        if(capabilities.mode()!=Mode.BEAN) throw new IllegalArgumentException("BEAN 不能包装其他模式");
        this.controls=delegate instanceof JobControlHandler control ? Objects.requireNonNull(control.controlCapabilities()):ControlCapabilities.unsupported();
        if(controls.terminationMode()==TerminationMode.ISOLATED_KILL)
            throw new IllegalArgumentException("本进程 BEAN 不支持隔离进程强杀");
    }
    private static JobHandler synchronous(Business business) {
        return new JobHandler() {
            public Capabilities capabilities() { return new Capabilities(Mode.BEAN,ResultMode.SYNC,false,false); }
            public Observation submit(Invocation invocation,Map<String,Object> params) throws Exception {
                return Observation.success(business.execute(invocation,params));
            }
        };
    }
    public Capabilities capabilities() { return capabilities; }
    public ControlCapabilities controlCapabilities() { return controls; }
    public Set<String> allowedScopes() { return scopes; }
    private void check(Long tenant) {
        if(tenant!=null && tenant<=0) throw new IllegalArgumentException("租户标识无效");
        String scope=tenant==null?"PLATFORM":"TENANT:"+tenant;
        // 包装器授权不能扩大业务委托原有运行域。
        if((!scopes.contains("*") && !scopes.contains(scope))
                || (!delegate.allowedScopes().contains("*") && !delegate.allowedScopes().contains(scope)))
            throw new SecurityException("BEAN 运行域不匹配");
    }
    private void identity(Long instance,int attempt,Long tenant) {
        if(instance==null || instance<=0 || attempt<1) throw new IllegalArgumentException("执行身份无效");
        check(tenant);
    }
    public void validate(Invocation invocation, Map<String,Object> parameters) {
        Long tenant=Objects.requireNonNull(invocation.context()).getExecutionTenantId();
        identity(invocation.instanceId(),invocation.attempt(),tenant);
        if(capabilities.resultMode()==ResultMode.CALLBACK && (invocation.callbackToken()==null || invocation.callbackToken().isBlank()))
            throw new IllegalArgumentException("异步回调缺少平台凭证");
        validator.accept(parameters); delegate.validate(invocation,parameters);
    }
    public Observation submit(Invocation invocation, Map<String,Object> parameters) throws Exception {
        validate(invocation,parameters);
        var result=Objects.requireNonNull(delegate.submit(invocation,parameters));
        if(capabilities.resultMode()==ResultMode.SYNC && !result.phase().terminal())
            throw new IllegalStateException("同步 BEAN 未返回最终结果");
        if(!result.phase().terminal() && (result.remoteId()==null || result.remoteId().isBlank()))
            throw new IllegalStateException("异步 BEAN 缺少业务执行标识");
        return result;
    }
    public Observation query(Long instance,int attempt,Long tenant,String remote) throws Exception {
        if(!capabilities.queryable()) throw new UnsupportedOperationException("BEAN 不支持查询");
        identity(instance,attempt,tenant); requireRemote(remote);
        return observed(remote,delegate.query(instance,attempt,tenant,remote));
    }
    public Observation cancel(Long instance,int attempt,Long tenant,String remote) throws Exception {
        if(!capabilities.cancellable()) throw new UnsupportedOperationException("BEAN 不支持取消");
        identity(instance,attempt,tenant); requireRemote(remote);
        // 受理、执行中及未知状态原样保留，绝不伪造 CANCELLED。
        return observed(remote,delegate.cancel(instance,attempt,tenant,remote));
    }
    private static void requireRemote(String remote) {
        if(remote==null || remote.isBlank()) throw new IllegalArgumentException("缺少业务执行标识");
    }
    private static Observation observed(String remote,Observation result) {
        Objects.requireNonNull(result);
        if(!remote.equals(result.remoteId())) throw new SecurityException("业务结果执行身份不匹配");
        return result;
    }
    private JobControlHandler control(Command command,Action action) {
        Objects.requireNonNull(command); check(command.execution().tenantId());
        if(command.action()!=action) throw new IllegalArgumentException("控制命令类型不匹配");
        if(!(delegate instanceof JobControlHandler control)) throw new UnsupportedOperationException("BEAN 未实现控制接口");
        if(action==Action.TERMINATE ? controls.terminationMode()==TerminationMode.NONE : !controls.checkpointResumable())
            throw new UnsupportedOperationException("BEAN 未声明该控制能力");
        // 持久化、deadline、版本/epoch 栅栏和幂等由协调器治理，本适配器不能替代协调器。
        return control;
    }
    private ControlObservation confirmed(Command command,ControlObservation result) {
        Objects.requireNonNull(result);
        if(capabilities.resultMode()==ResultMode.SYNC && result.phase()==ControlPhase.RESUMED && result.result()==null)
            throw new IllegalStateException("同步恢复缺少最终业务结果");
        if(!command.commandId().equals(result.commandId()) || !command.execution().equals(result.execution()))
            throw new SecurityException("控制响应身份不匹配");
        if(result.checkpoint()!=null && !Objects.equals(controls.checkpointSchemaVersion(),result.checkpoint().schemaVersion()))
            throw new IllegalStateException("检查点版本不匹配");
        if((result.phase()==ControlPhase.PAUSED && command.action()!=Action.PAUSE)
                || (result.phase()==ControlPhase.RESUMED && command.action()!=Action.RESUME)
                || (result.phase()==ControlPhase.TERMINATED && command.action()!=Action.TERMINATE))
            throw new IllegalStateException("控制终态与命令不匹配");
        return result;
    }
    public ControlObservation requestPause(Command command) throws Exception {
        return confirmed(command,control(command,Action.PAUSE).requestPause(command));
    }
    public ControlObservation requestTermination(Command command) throws Exception {
        return confirmed(command,control(command,Action.TERMINATE).requestTermination(command));
    }
    public ControlObservation resume(Command command,Invocation invocation,Checkpoint checkpoint) throws Exception {
        var handler=control(command,Action.RESUME);
        Objects.requireNonNull(checkpoint); Objects.requireNonNull(invocation.context());
        if(!command.execution().instanceId().equals(invocation.instanceId()) || command.execution().attemptNo()!=invocation.attempt()
                || command.execution().executionEpoch()!=invocation.executionEpoch()
                || !Objects.equals(command.execution().tenantId(),invocation.context().getExecutionTenantId()))
            throw new SecurityException("恢复上下文与命令不匹配");
        if(invocation.inputDigest()==null || !invocation.inputDigest().equals(checkpoint.inputDigest()))
            throw new SecurityException("恢复输入与检查点不匹配");
        if(!controls.checkpointSchemaVersion().equals(checkpoint.schemaVersion())) throw new IllegalArgumentException("检查点版本不匹配");
        if(capabilities.resultMode()==ResultMode.CALLBACK && (invocation.callbackToken()==null || invocation.callbackToken().isBlank()))
            throw new IllegalArgumentException("恢复异步回调缺少平台凭证");
        return confirmed(command,handler.resume(command,invocation,checkpoint));
    }
    public ControlObservation observeControl(Command command) throws Exception {
        if(controls.confirmationMode()!=ConfirmationMode.QUERY && controls.confirmationMode()!=ConfirmationMode.BOTH)
            throw new UnsupportedOperationException("BEAN 不支持控制查询");
        return confirmed(command,control(command,command.action()).observeControl(command));
    }
}
