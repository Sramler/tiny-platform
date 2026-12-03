package com.tiny.platform.examples.mysql.infrastructure;

import com.tiny.platform.examples.mysql.domain.DatasetIdentity;
import com.tiny.platform.infrastructure.scheduling.service.JobControlHandler;
import com.tiny.platform.infrastructure.scheduling.service.JobPausedException;
import java.util.Map;
import java.util.Set;

/**
 * 可选本地验收 BEAN：同步分批业务通过通用 BeanJobHandler 接入平台控制账本。
 * 不另建业务线程，不把中断当作检查点；只有持久化 PAUSED 且当前执行段退出才暂停。
 * 仅声明已实现的暂停/恢复能力，不伪装成支持强制终止或异步回调。
 */
public final class CheckpointBeanHandler implements JobControlHandler {
    private static final String SCHEMA="mysql-export-v1";
    private final CheckpointExportStore store;
    private final long delayMillis;
    public CheckpointBeanHandler(CheckpointExportStore store,long delayMillis) {
        if(delayMillis<0 || delayMillis>5000) throw new IllegalArgumentException("批次间隔必须在 0..5000ms");
        this.store=java.util.Objects.requireNonNull(store);this.delayMillis=delayMillis;
    }
    public Capabilities capabilities() { return new Capabilities(Mode.BEAN,ResultMode.SYNC,true,false); }
    public Set<String> allowedScopes() { return Set.of("PLATFORM"); }
    public ControlCapabilities controlCapabilities() {
        return new ControlCapabilities(1,PauseMode.CHECKPOINT_EXIT,true,SCHEMA,
                TerminationMode.NONE,ConfirmationMode.QUERY,true);
    }
    public void validate(Invocation invocation,Map<String,Object> parameters) {
        requirePlatform(invocation.context().getExecutionTenantId());
        key(invocation.instanceId(),invocation.attempt());
        if(invocation.inputDigest()==null || !invocation.inputDigest().matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("必须提供平台输入摘要");
        ExampleParameters.require(parameters,Set.of("datasetKey"));
        if(!(parameters.get("datasetKey") instanceof String dataset)) throw new IllegalArgumentException("缺少数据集");
        new DatasetIdentity(null,dataset);
    }
    public Observation submit(Invocation invocation,Map<String,Object> parameters) throws Exception {
        validate(invocation,parameters);
        if(invocation.executionEpoch()!=1) throw new IllegalArgumentException("新提交必须使用初始代次");
        var scope=new DatasetIdentity(null,(String)parameters.get("datasetKey"));
        var key=key(invocation.instanceId(),invocation.attempt());
        store.accept(scope,key,invocation.inputDigest());
        return execute(invocation,new CheckpointExportStore.Binding(scope,key,invocation.inputDigest()));
    }
    private Observation execute(Invocation invocation,CheckpointExportStore.Binding binding) throws Exception {
        // 此示例有界执行，数据库异常/超时不转换为伪造的成功或暂停。
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.MINUTES.toNanos(5);
        while(System.nanoTime()<deadline) {
            var state=store.step(binding.scope(),binding.key(),invocation.executionEpoch(),binding.digest());
            if(state.epoch()!=invocation.executionEpoch()) throw new IllegalStateException("旧执行段已被栅栏阻断");
            if("PAUSED".equals(state.phase())) throw new JobPausedException();
            if("SUCCESS".equals(state.phase())) return observation(binding.key(),state);
            invocation.log("已提交检查点 rows="+state.rows()+", epoch="+state.epoch());
            Thread.sleep(delayMillis);
        }
        throw new java.util.concurrent.TimeoutException("示例执行段超过五分钟上限，结果需核对");
    }
    public Observation query(Long instance,int attempt,Long tenant,String remote) {
        requirePlatform(tenant);
        String key=key(instance,attempt);
        if(!key.equals(remote)) throw new SecurityException("远端执行身份不匹配");
        var binding=store.binding(tenant,key);
        return observation(key,store.query(binding.scope(),key,binding.digest()));
    }
    public ControlObservation requestPause(Command command) {
        requireAction(command,Action.PAUSE);
        var binding=binding(command);
        store.pause(binding.scope(),binding.key(),command.execution().executionEpoch(),binding.digest());
        return observeControl(command);
    }
    public ControlObservation resume(Command command,Invocation invocation,Checkpoint checkpoint) throws Exception {
        requireAction(command,Action.RESUME);
        var execution=command.execution();
        if(!execution.instanceId().equals(invocation.instanceId()) || execution.attemptNo()!=invocation.attempt()
                || execution.executionEpoch()!=invocation.executionEpoch() || invocation.context().getExecutionTenantId()!=null)
            throw new SecurityException("恢复命令与调用身份不一致");
        var binding=binding(command);
        if(!SCHEMA.equals(checkpoint.schemaVersion()) || !binding.digest().equals(checkpoint.inputDigest())
                || !binding.digest().equals(invocation.inputDigest())
                || !reference(binding.key(),execution.executionEpoch()-1).equals(checkpoint.reference()))
            throw new SecurityException("检查点版本、输入或执行段不匹配");
        store.resume(binding.scope(),binding.key(),execution.executionEpoch(),binding.digest());
        var result=execute(invocation,binding);
        return new ControlObservation(command.commandId(),execution,ControlPhase.RESUMED,null,
                reference(binding.key(),execution.executionEpoch()),result);
    }
    public ControlObservation observeControl(Command command) {
        requirePlatform(command.execution().tenantId());
        var binding=binding(command);
        var state=store.query(binding.scope(),binding.key(),binding.digest());
        if(state.epoch()!=command.execution().executionEpoch())
            return new ControlObservation(command.commandId(),command.execution(),ControlPhase.REJECTED,null,null);
        if(command.action()==Action.PAUSE && "PAUSED".equals(state.phase())) {
            String reference=reference(binding.key(),state.epoch());
            return new ControlObservation(command.commandId(),command.execution(),ControlPhase.PAUSED,
                    new Checkpoint(reference,SCHEMA,binding.digest()),reference);
        }
        if(command.action()==Action.RESUME && "SUCCESS".equals(state.phase()))
            return new ControlObservation(command.commandId(),command.execution(),ControlPhase.RESUMED,null,
                    reference(binding.key(),state.epoch()),observation(binding.key(),state));
        return new ControlObservation(command.commandId(),command.execution(),ControlPhase.IN_PROGRESS,null,null);
    }
    private CheckpointExportStore.Binding binding(Command command) {
        requirePlatform(command.execution().tenantId());
        return store.binding(null,key(command.execution().instanceId(),command.execution().attemptNo()));
    }
    private static Observation observation(String key,CheckpointExportStore.State state) {
        return new Observation(Phase.valueOf(state.phase()),key,
                "SUCCESS".equals(state.phase())?Map.of("rows",state.rows(),"amountCent",state.amountCent(),"watermark",state.watermark()):null,null);
    }
    private static String reference(String key,long epoch) { return key+":"+epoch; }
    private static String key(Long id,int attempt) {
        if(id==null || id<=0 || attempt<1) throw new IllegalArgumentException("非法执行身份");
        return "checkpoint_"+id+"_"+attempt;
    }
    private static void requirePlatform(Long tenant) { if(tenant!=null) throw new SecurityException("仅允许 PLATFORM 示例"); }
    private static void requireAction(Command command,Action action) {
        requirePlatform(command.execution().tenantId());
        if(command.action()!=action) throw new IllegalArgumentException("错误控制动作");
        if(command.deadline().isBefore(java.time.Instant.now())) throw new IllegalArgumentException("控制命令已过期");
    }
}
