package com.tiny.platform.infrastructure.scheduling.executor.transport;

import com.tiny.platform.infrastructure.scheduling.service.*;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 为已配置的 HTTP/gRPC/SSH 任务增加显式控制能力，普通脚本/接口默认不支持。
 * 本类只校验并传输持久化命令，不替代协调器的鉴权、版本锁和停止证据核验。
 */
public final class RemoteControlJobHandler implements JobControlHandler {
    private final RemoteJobHandler execution;
    private final JobControlExchange transport;
    private final ControlCapabilities controls;
    private final Supplier<Map<String,String>> tracing;
    public RemoteControlJobHandler(RemoteJobHandler execution,JobControlExchange transport,
                                   ControlCapabilities controls,Supplier<Map<String,String>> tracing) {
        this.execution=Objects.requireNonNull(execution); this.transport=Objects.requireNonNull(transport);
        this.controls=Objects.requireNonNull(controls); this.tracing=Objects.requireNonNull(tracing);
    }
    public Capabilities capabilities() {return execution.capabilities();}
    public ControlCapabilities controlCapabilities() {return controls;}
    public Set<String> allowedScopes() {return execution.allowedScopes();}
    public void validate(Invocation invocation,Map<String,Object> params) {execution.validate(invocation,params);}
    public Observation submit(Invocation invocation,Map<String,Object> params) throws Exception {
        return execution.submit(invocation,params,controls.checkpointResumable() && controls.pauseMode()==PauseMode.CHECKPOINT_EXIT);
    }
    public Observation query(Long id,int attempt,Long tenant,String remote) throws Exception {return execution.query(id,attempt,tenant,remote);}
    public Observation cancel(Long id,int attempt,Long tenant,String remote) throws Exception {return execution.cancel(id,attempt,tenant,remote);}
    private void check(Command command,Action action) {
        Objects.requireNonNull(command);
        if(command.action()!=action) throw new IllegalArgumentException("控制操作与命令不匹配");
        String scope=command.execution().tenantId()==null?"PLATFORM":"TENANT:"+command.execution().tenantId();
        if(!allowedScopes().contains(scope)) throw new SecurityException("控制运行域不匹配");
        if(action==Action.TERMINATE ? controls.terminationMode()==TerminationMode.NONE : !controls.checkpointResumable())
            throw new UnsupportedOperationException("执行端未声明控制能力");
    }
    private Map<String,String> headers() {
        var result=new java.util.LinkedHashMap<String,String>();
        tracing.get().forEach((key,value)->{if("traceparent".equals(key)||"tracestate".equals(key)) result.put(key,value);});
        return Map.copyOf(result);
    }
    private ControlObservation exchange(String operation,Command command,RemoteJobHandler.Request resume,Checkpoint checkpoint) throws Exception {
        var result=Objects.requireNonNull(transport.exchangeControl(new JobControlExchange.Request(operation,command,resume,checkpoint,headers())));
        if(capabilities().resultMode()==ResultMode.SYNC && result.phase()==ControlPhase.RESUMED && result.result()==null)
            throw new IllegalStateException("同步恢复缺少最终业务结果");
        if(!command.commandId().equals(result.commandId()) || !command.execution().equals(result.execution()))
            throw new SecurityException("远端控制确认身份不匹配");
        if(result.checkpoint()!=null && !Objects.equals(controls.checkpointSchemaVersion(),result.checkpoint().schemaVersion()))
            throw new IllegalStateException("远端检查点版本不匹配");
        if((result.phase()==ControlPhase.PAUSED && command.action()!=Action.PAUSE)
                || (result.phase()==ControlPhase.RESUMED && command.action()!=Action.RESUME)
                || (result.phase()==ControlPhase.TERMINATED && command.action()!=Action.TERMINATE))
            throw new IllegalStateException("控制确认类型不匹配");
        return result;
    }
    public ControlObservation requestPause(Command command) throws Exception {
        check(command,Action.PAUSE);return exchange("pause",command,null,null);
    }
    public ControlObservation requestTermination(Command command) throws Exception {
        check(command,Action.TERMINATE);return exchange("terminate",command,null,null);
    }
    public ControlObservation observeControl(Command command) throws Exception {
        check(command,command.action());
        if(controls.confirmationMode()!=ConfirmationMode.QUERY && controls.confirmationMode()!=ConfirmationMode.BOTH)
            throw new UnsupportedOperationException("控制确认不支持轮询");
        return exchange("observeControl",command,null,null);
    }
    public ControlObservation resume(Command command,Invocation invocation,Checkpoint checkpoint) throws Exception {
        check(command,Action.RESUME);Objects.requireNonNull(checkpoint);Objects.requireNonNull(invocation.context());
        if(!command.execution().instanceId().equals(invocation.instanceId()) || command.execution().attemptNo()!=invocation.attempt()
                || command.execution().executionEpoch()!=invocation.executionEpoch()
                || !Objects.equals(command.execution().tenantId(),invocation.context().getExecutionTenantId()))
            throw new SecurityException("恢复上下文身份不匹配");
        if(invocation.inputDigest()==null || !invocation.inputDigest().equals(checkpoint.inputDigest()))
            throw new SecurityException("恢复输入与检查点不匹配");
        if(!controls.checkpointSchemaVersion().equals(checkpoint.schemaVersion())) throw new IllegalArgumentException("检查点版本不兼容");
        if(capabilities().resultMode()==ResultMode.CALLBACK && (invocation.callbackToken()==null || invocation.callbackToken().isBlank()))
            throw new IllegalArgumentException("恢复缺少回调凭证");
        var request=new RemoteJobHandler.Request("resume",invocation.instanceId(),invocation.attempt(),command.execution().tenantId(),
                invocation.idempotencyKey()+":epoch:"+command.execution().executionEpoch(),null,invocation.executionMetadata(),Map.of(),
                capabilities().resultMode()==ResultMode.CALLBACK?invocation.callbackToken():null,headers());
        return exchange("resume",command,request,checkpoint);
    }
}
