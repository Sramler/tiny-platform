package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import jakarta.validation.constraints.*;
import java.time.*;
import java.sql.Timestamp;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import static com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.*;

/**
 * 实例级持久化控制协调器。控制 I/O 不持有数据库锁，不与业务提交共用执行线程。
 * 执行中/暂停期间保留 execution_active 逻辑互斥；只有正常结果消费才能释放。
 * 默认关闭入口，必须完成真库、模式及权限验收后显式启用。
 */
@Service
@ConditionalOnProperty(prefix="scheduling.execution-control",name="enabled",havingValue="true")
public class HandlerControlService {
    public record Request(@NotNull UUID commandId,@NotNull Action action,@NotBlank String expectedVersion,
                          @NotBlank @Size(max=512) String reason) {
        public long expected(){if(expectedVersion==null||!expectedVersion.matches("0|[1-9][0-9]{0,18}")||new java.math.BigInteger(expectedVersion).compareTo(java.math.BigInteger.valueOf(Long.MAX_VALUE))>0)throw new IllegalArgumentException("Canonical control revision required");return Long.parseLong(expectedVersion);}
    }
    public record Status(boolean enabled, boolean supported, String version,String phase,String executionEpoch,
                         int attemptNo,String executionPhase,boolean localExited,ControlCapabilities capabilities,
                         List<Action> allowedActions,String blockedReason,Reconciliation reconciliation,HandlerResultDispositionService.PendingResult pendingResult) {
        public Status(boolean enabled,boolean supported,String version,String phase,String executionEpoch,int attemptNo,String executionPhase,boolean localExited,ControlCapabilities capabilities,List<Action> allowedActions,String blockedReason,Reconciliation reconciliation){this(enabled,supported,version,phase,executionEpoch,attemptNo,executionPhase,localExited,capabilities,allowedActions,blockedReason,reconciliation,null);}
        public Status withPending(HandlerResultDispositionService.PendingResult pending){return new Status(enabled,supported,version,phase,executionEpoch,attemptNo,executionPhase,localExited,capabilities,allowedActions,blockedReason,reconciliation,pending);}
        public Status(boolean enabled,boolean supported,String version,String phase,String executionEpoch,int attemptNo,String executionPhase,boolean localExited,ControlCapabilities capabilities,List<Action> allowedActions,String blockedReason){this(enabled,supported,version,phase,executionEpoch,attemptNo,executionPhase,localExited,capabilities,allowedActions,blockedReason,null);}
        public static Status unavailable(boolean enabled,String reason) {
            return new Status(enabled,false,"0","NONE","0",0,"NONE",false,ControlCapabilities.unsupported(),List.of(),reason);
        }
    }
    public record Reconciliation(String state,String reason,int attempts,String nextAttemptAt,String firstFailureAt,String lastFailureAt) {}
    private static Reconciliation reconciliation(Map<String,Object> execution){return new Reconciliation(Objects.toString(execution.get("reconcile_state"),"READY"),Objects.toString(execution.get("reconcile_reason"),null),execution.get("reconcile_attempts") instanceof Number count?count.intValue():0,Objects.toString(execution.get("reconcile_next_at"),null),Objects.toString(execution.get("reconcile_first_failure_at"),null),Objects.toString(execution.get("reconcile_last_failure_at"),null));}
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ObjectProvider<TaskExecutorRegistry> registry;
    private final ObjectProvider<TaskWorkerService> workers;
    private final TransactionTemplate tx;
    private final ChainRunControlService chainControl;
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.beans.factory.annotation.Qualifier("handlerResumeExecutor")
    private java.util.concurrent.ExecutorService resumeExecutor;
    @org.springframework.beans.factory.annotation.Autowired
    private com.tiny.platform.infrastructure.scheduling.delegation.SchedulingHandlerControlAuthorization controlAuthority;
    @org.springframework.beans.factory.annotation.Autowired
    private com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceAuthorization executionAuthority;
    @org.springframework.beans.factory.annotation.Autowired
    private com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository instances;
    private void controlFence(Map<String,Object> row,Long tenant,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage stage){
        controlAuthority.require(number(row,"id"),tenant,stage);
        org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){controlAuthority.require(number(row,"id"),tenant,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT);}});
    }
    private void executionFence(Long id,Long tenant,boolean prepare){
        var instance=instances.findById(id).filter(i->Objects.equals(i.getTenantId(),tenant)).orElseThrow(()->new SecurityException("Exact native handler instance required"));
        var row=execution(id,tenant,true);if(number(row,"attempt_no")!=instance.getAttemptNo())throw new SecurityException("Handler attempt changed");
        if(row.get("authorization_lease")==null)throw new SecurityException("Handler has no original execution capability");
        var lease=json.readValue(document(row.get("authorization_lease")),com.tiny.platform.infrastructure.scheduling.model.SchedulingExecutionLeaseReference.class);instance.setExecutionLease(lease);
        if(prepare){executionAuthority.authorize(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.DISPATCH);if(!Instant.now().isBefore(lease.until()))executionAuthority.claim(instance,workers.getObject().getWorkerId());}
        executionAuthority.checkpoint(instance);
        jdbc.update("UPDATE scheduling_handler_execution SET authorization_lease=CAST(? AS JSON) WHERE instance_id=? AND tenant_id <=> ? AND attempt_no=? AND execution_epoch=? AND consumed=FALSE",json.writeValueAsString(instance.getExecutionLease()),id,tenant,row.get("attempt_no"),row.get("execution_epoch"));
        executionAuthority.require(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.START);
    }
    @org.springframework.beans.factory.annotation.Autowired
    private HandlerResultDispositionService resultDispositions;
    private final Set<Long> inFlight=java.util.concurrent.ConcurrentHashMap.newKeySet();
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private SchedulingExecutionLogStore executionLogs;
    private void log(Map<String,Object> row,Long tenant,String phase) {
        if(executionLogs!=null)executionLogs.append(number(row,"instance_id"),(int)number(row,"attempt_no"),tenant,
                "CONTROL_"+phase,row.get("action")+" commandId="+row.get("command_id")+" epoch="+row.get("execution_epoch"));
    }
    public HandlerControlService(JdbcTemplate jdbc,ObjectMapper json,ObjectProvider<TaskExecutorRegistry> registry,
            ObjectProvider<TaskWorkerService> workers,PlatformTransactionManager transactions) {
        this.jdbc=jdbc;this.json=json;this.registry=registry;this.workers=workers;this.tx=new TransactionTemplate(transactions);this.tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.chainControl=new ChainRunControlService(jdbc,transactions);
    }
    private Long chainRun(Long id,Long tenant) {
        return jdbc.queryForObject("SELECT chain_run_id FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ?",Long.class,id,tenant);
    }
    private boolean sameWorker(Long id,Long tenant) {
        return Objects.equals(workers.getObject().getWorkerId(),jdbc.queryForObject(
                "SELECT locked_by FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ?",String.class,id,tenant));
    }
    private static long number(Map<String,Object> row,String key) {return ((Number)row.get(key)).longValue();}
    private static boolean flag(Map<String,Object> row,String key) {var value=row.get(key);return Boolean.TRUE.equals(value)||(value instanceof Number n && n.intValue()!=0);}
    private Map<String,Object> execution(Long id,Long tenant,boolean lock) {
        var rows=jdbc.queryForList("SELECT h.* FROM scheduling_handler_execution h WHERE h.instance_id=? AND h.tenant_id <=> ? ORDER BY attempt_no DESC LIMIT 1"+(lock?" FOR UPDATE":""),id,tenant);
        if(rows.isEmpty()) throw SchedulingExceptions.notFound("任务执行账本不存在");
        return rows.getFirst();
    }
    private Map<String,Object> latest(Long id,Long tenant) {
        var rows=jdbc.queryForList("""
                SELECT c.* FROM scheduling_handler_control c WHERE c.instance_id=? AND c.tenant_id <=> ?
                  AND c.attempt_no=(SELECT MAX(h.attempt_no) FROM scheduling_handler_execution h
                    WHERE h.instance_id=c.instance_id AND h.tenant_id <=> c.tenant_id)
                ORDER BY c.id DESC LIMIT 1
                """,id,tenant);
        return rows.isEmpty()?Map.of():rows.getFirst();
    }
    private JobControlHandler handler(Map<String,Object> execution,Long tenant) {
        var executor=registry.getObject().find(execution.get("handler_id").toString()).orElse(null);
        if(!(executor instanceof TaskExecutorRegistry.ManagedExecutor managed) || !managed.allows(tenant)
                || !(managed.handler() instanceof JobControlHandler handler)) throw SchedulingExceptions.conflict("执行器不支持检查点控制");
        return handler;
    }
    public Status status(Long id,Long tenant) {
        if(jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_handler_execution WHERE instance_id=? AND tenant_id <=> ?",Long.class,id,tenant)==0)
            return Status.unavailable(true,"该执行没有通用处理器控制账本");
        var execution=execution(id,tenant,false);var last=latest(id,tenant);
        var pending=resultDispositions==null?null:resultDispositions.status(id,tenant,execution);
        var executor=registry.getObject().find(execution.get("handler_id").toString()).orElse(null);
        if(!(executor instanceof TaskExecutorRegistry.ManagedExecutor managed) || !managed.allows(tenant)
                || !(managed.handler() instanceof JobControlHandler controlled)) return new Status(true,false,last.isEmpty()?"0":Long.toString(number(last,"id")),last.isEmpty()?"NONE":last.get("phase").toString(),Objects.toString(execution.get("execution_epoch"),"0"),(int)number(execution,"attempt_no"),Objects.toString(execution.get("phase"),"NONE"),flag(execution,"local_exited"),ControlCapabilities.unsupported(),List.of(),"处理器未声明执行控制能力",reconciliation(execution),pending);
        var caps=controlled.controlCapabilities();String phase=last.isEmpty()?"NONE":last.get("phase").toString();
        var allowed=new ArrayList<Action>();String reason="";
        boolean supported=caps.confirmationMode()==ConfirmationMode.QUERY || caps.confirmationMode()==ConfirmationMode.BOTH;
        if(!supported)reason="处理器未提供可查询的控制确认";
        else if(flag(execution,"consumed") || Set.of("SUCCESS","FAILED","CANCELLED").contains(execution.get("phase")))reason="执行已结束";
        else if(!Set.of("NONE","PAUSED","RESUMED","REJECTED").contains(phase)){
            reason="控制结果待确认，仅允许独立终止";if(caps.terminationMode()!=TerminationMode.NONE)allowed.add(Action.TERMINATE);
        }
        else if(execution.get("input_digest")==null)reason="历史执行缺少恢复输入快照";
        else if(!sameWorker(id,tenant) && !("PAUSED".equals(phase) && flag(execution,"local_exited") && caps.checkpointPortable()))reason="原 Worker 不可用；尚无安全接管证据";
        else {
            if(caps.checkpointResumable()) {
                if("PAUSED".equals(phase)) {
                    if(chainControl.isDispatchPaused(chainRun(id,tenant),tenant))reason="所属任务链或父链已暂停，请先恢复任务链";
                    else if(flag(execution,"local_exited"))allowed.add(Action.RESUME);
                } else allowed.add(Action.PAUSE);
            }
            if(caps.terminationMode()!=TerminationMode.NONE)allowed.add(Action.TERMINATE);
        }
        return new Status(true,supported,last.isEmpty()?"0":Long.toString(number(last,"id")),phase,Long.toString(number(execution,"execution_epoch")),
                (int)number(execution,"attempt_no"),execution.get("phase").toString(),flag(execution,"local_exited"),caps,List.copyOf(allowed),reason,reconciliation(execution),pending);
    }
    public Status command(Long id,Long tenant,Request request,String actor) {
        Long subject=com.tiny.platform.core.oauth.security.CurrentSubjectIdentity.resolveUserId(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication());
        if(subject==null||subject<=0||!Long.toString(subject).equals(actor)||!Objects.equals(tenant,TenantContext.getActiveTenantId())||!Objects.equals(TenantContext.getActiveScopeType(),tenant==null?"PLATFORM":"TENANT"))throw new SecurityException("Native control requires stable authenticated exact scope");
        request.expected();
        return tx.execute(transaction->{
            // 与任务链暂停使用同一根运行锁，锁顺序为根运行 -> 执行账本 -> 实例。
            if(request.action()==Action.RESUME && !chainControl.lockAndAllowDispatch(chainRun(id,tenant),tenant))
                throw SchedulingExceptions.conflict("所属任务链或父链已暂停，禁止恢复节点执行");
            var execution=execution(id,tenant,true);
            var duplicate=jdbc.queryForList("SELECT * FROM scheduling_handler_control WHERE command_id=? AND tenant_id <=> ?",request.commandId().toString(),tenant);
            if(!duplicate.isEmpty()) {
                var old=duplicate.getFirst();
                if("RESULT_DISCARDED_ISOLATED".equals(old.get("target_state")))throw SchedulingExceptions.conflict("该幂等标识属于结果处置，请使用原处置意图");
                if(number(old,"instance_id")!=id || !Objects.equals(old.get("action"),request.action().name())
                        || !Objects.equals(old.get("reason"),request.reason()) || !Objects.equals(old.get("actor"),actor)
                        || number(old,"expected_version")!=request.expected()) throw SchedulingExceptions.conflict("控制幂等标识已被使用");
                controlFence(old,tenant,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.START);
                return status(id,tenant);
            }
            var current=latest(id,tenant);long version=current.isEmpty()?0:number(current,"id");
            if(version!=request.expected()) throw SchedulingExceptions.conflict("控制状态已变化，请刷新");
            if(!status(id,tenant).allowedActions().contains(request.action()))throw SchedulingExceptions.conflict("当前执行不允许该控制操作，请刷新状态");
            if(flag(execution,"consumed") || Set.of("SUCCESS","FAILED","CANCELLED").contains(execution.get("phase")))
                throw SchedulingExceptions.conflict("任务已结束");
            if(execution.get("input_digest")==null || execution.get("invocation_context")==null)
                throw SchedulingExceptions.conflict("历史执行缺少受控恢复快照");
            var handler=handler(execution,tenant);var caps=handler.controlCapabilities();
            if(caps.confirmationMode()!=ConfirmationMode.QUERY && caps.confirmationMode()!=ConfirmationMode.BOTH)
                throw SchedulingExceptions.conflict("当前协调器需要可查询的控制确认通道");
            if(request.action()==Action.TERMINATE ? caps.terminationMode()==TerminationMode.NONE : !caps.checkpointResumable())
                throw SchedulingExceptions.conflict("处理器未声明该控制能力");
            String phase=current.isEmpty()?"NONE":current.get("phase").toString();
            if(request.action()!=Action.TERMINATE&&!Set.of("NONE","PAUSED","RESUMED","REJECTED").contains(phase)) throw SchedulingExceptions.conflict("上一个控制请求尚未确认");
            Object checkpoint=null;long epoch=number(execution,"execution_epoch");
            if(request.action()==Action.RESUME) {
                executionFence(id,tenant,true);
                if(!"PAUSED".equals(phase)||!flag(execution,"local_exited")) throw SchedulingExceptions.conflict("旧执行尚未确认暂停退出");
                checkpoint=current.get("checkpoint_json");
                var value=json.readValue(document(checkpoint),Checkpoint.class);
                if(!execution.get("input_digest").equals(value.inputDigest()) || !caps.checkpointSchemaVersion().equals(value.schemaVersion()))
                    throw SchedulingExceptions.conflict("检查点输入或版本不兼容");
                epoch++;
            } else if(request.action()==Action.PAUSE && "PAUSED".equals(phase)) throw SchedulingExceptions.conflict("任务已暂停");
            jdbc.update("""
                    INSERT INTO scheduling_handler_control(tenant_id,command_id,instance_id,attempt_no,execution_epoch,
                    expected_version,action,phase,checkpoint_json,reason,actor,deadline,subject_id,original_state,target_state,input_binding_hash) VALUES(?,?,?,?,?,?,?,'DRAFT',?,?,?,?,?,?,?,?)
                    """,tenant,request.commandId().toString(),id,number(execution,"attempt_no"),epoch,version,request.action().name(),
                    checkpoint==null?null:document(checkpoint),request.reason(),actor,Timestamp.from(Instant.now().plusSeconds(60)),
                    Long.parseLong(actor),execution.get("phase").toString(),switch(request.action()){case PAUSE->"PAUSED";case RESUME->"RUNNING";case TERMINATE->"CANCELLED";},
                    com.tiny.platform.infrastructure.scheduling.delegation.SchedulingHandlerControlAuthorization.executionHash(execution));
            var created=latest(id,tenant);controlAuthority.capture(number(created,"id"),tenant,request.commandId());
            if(request.action()==Action.TERMINATE)jdbc.update("UPDATE scheduling_handler_control SET phase='SUPERSEDED' WHERE instance_id=? AND tenant_id <=> ? AND attempt_no=? AND id<=? AND phase IN ('REQUESTED','DISPATCHING','ACCEPTED','IN_PROGRESS','UNKNOWN','WAITING_EXIT')",id,tenant,number(execution,"attempt_no"),version);
            jdbc.update("UPDATE scheduling_handler_control SET phase='REQUESTED' WHERE id=? AND tenant_id <=> ? AND phase='DRAFT'",created.get("id"),tenant);
            controlFence(created,tenant,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.START);
            log(latest(id,tenant),tenant,"REQUESTED");
            return status(id,tenant);
        });
    }
    /** Internal draft only: no effect is allowed before the whole target batch is derived. */
    public long planCoverControl(long coverTarget,Long id,Long tenant,long actor,UUID commandId){
        if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Cover plan requires task reservation transaction");
        var execution=execution(id,tenant,true);
        if(flag(execution,"consumed")||Set.of("SUCCESS","FAILED","CANCELLED").contains(execution.get("phase")))throw SchedulingExceptions.conflict("Cover target already ended");
        var capabilities=handler(execution,tenant).controlCapabilities();
        if(capabilities.terminationMode()==TerminationMode.NONE||capabilities.confirmationMode()!=ConfirmationMode.QUERY&&capabilities.confirmationMode()!=ConfirmationMode.BOTH)throw SchedulingExceptions.conflict("Cover target has no confirmed termination protocol");
        var current=latest(id,tenant);long expected=current.isEmpty()?0:number(current,"id");
        jdbc.update("""
            INSERT INTO scheduling_handler_control(tenant_id,command_id,instance_id,attempt_no,execution_epoch,
              expected_version,action,phase,reason,actor,deadline,subject_id,original_state,target_state,input_binding_hash,cover_target_id)
            VALUES(?,?,?,?,?,?,'TERMINATE','DRAFT',?,?,?, ?,?,'CANCELLED',?,?)
            """,tenant,commandId.toString(),id,number(execution,"attempt_no"),number(execution,"execution_epoch"),expected,
              "AUTOMATIC_COVER",Long.toString(actor),Timestamp.from(Instant.now().plusSeconds(60)),actor,execution.get("phase"),
              com.tiny.platform.infrastructure.scheduling.delegation.SchedulingHandlerControlAuthorization.executionHash(execution),coverTarget);
        return number(latest(id,tenant),"id");
    }
    /** Pure intent/fencing check used by the cover resolver; never recursively invokes the PDP. */
    public void validateCoverControl(long command,Long tenant,long coverTarget){controlAuthority.validateCoverControl(command,tenant,coverTarget);}
    /** Called only after every actual target proof has been derived in the same atomic transaction. */
    public void activateCoverControl(long command,Long tenant,long coverTarget,UUID delegation){
        var row=controlAuthority.validateCoverControl(command,tenant,coverTarget);
        if(!"DRAFT".equals(row.get("phase"))||row.get("authorization_delegation_id")!=null)throw new SecurityException("Cover command acceptance changed");
        if(jdbc.update("UPDATE scheduling_handler_control SET authorization_delegation_id=? WHERE id=? AND tenant_id <=> ? AND phase='DRAFT' AND cover_target_id=? AND authorization_delegation_id IS NULL",delegation.toString(),command,tenant,coverTarget)!=1)throw new SecurityException("Cover command CAS changed");
        controlFence(row,tenant,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.START);
        jdbc.update("UPDATE scheduling_handler_control SET phase='SUPERSEDED' WHERE instance_id=? AND tenant_id <=> ? AND attempt_no=? AND id<? AND phase IN ('REQUESTED','DISPATCHING','ACCEPTED','IN_PROGRESS','UNKNOWN','WAITING_EXIT')",row.get("instance_id"),tenant,row.get("attempt_no"),command);
        if(jdbc.update("UPDATE scheduling_handler_control SET phase='REQUESTED' WHERE id=? AND tenant_id <=> ? AND phase='DRAFT'",command,tenant)!=1)throw new SecurityException("Cover command activation changed");
        log(row,tenant,"REQUESTED");
    }
    private Command command(Map<String,Object> row,Long tenant) {
        // Connector/J 对 DATETIME 可返回 LocalDateTime，不假定所有 JDBC 时间值都是 Timestamp。
        Object storedDeadline=row.get("deadline");
        Instant deadline=storedDeadline instanceof Timestamp timestamp?timestamp.toInstant():
                ((LocalDateTime)storedDeadline).atZone(ZoneId.systemDefault()).toInstant();
        return new Command(UUID.fromString(row.get("command_id").toString()),new ExecutionIdentity(number(row,"instance_id"),
                (int)number(row,"attempt_no"),number(row,"execution_epoch"),tenant),Action.valueOf(row.get("action").toString()),
                number(row,"expected_version"),deadline,row.get("reason").toString());
    }
    /** 只在执行所属 Worker 上派发。Worker 重启后不猜测 BEAN 已退出，也不自动抢占。 */
    @Scheduled(fixedDelay=1000,initialDelay=5000,scheduler="handlerControlScheduler")
    public void reconcile() {
        var rows=jdbc.queryForList("""
                SELECT c.* FROM scheduling_handler_control c JOIN scheduling_task_instance i
                  ON i.id=c.instance_id AND i.tenant_id <=> c.tenant_id AND i.attempt_no=c.attempt_no
                WHERE c.action IN ('PAUSE','RESUME','TERMINATE')
                  AND c.phase IN ('REQUESTED','DISPATCHING','ACCEPTED','IN_PROGRESS','UNKNOWN','WAITING_EXIT')
                  AND (i.locked_by=? OR EXISTS (SELECT 1 FROM scheduling_handler_execution h
                    WHERE h.instance_id=c.instance_id AND h.tenant_id <=> c.tenant_id
                      AND h.attempt_no=c.attempt_no AND h.local_exited=TRUE))
                ORDER BY c.id LIMIT 25
                """,workers.getObject().getWorkerId());
        for(var row:rows) {
            Long tenant=row.get("tenant_id")==null?null:number(row,"tenant_id");
            long commandId=number(row,"id");
            if(!inFlight.add(commandId))continue;
            Runnable work=()->{
                Long previousTenant=TenantContext.getActiveTenantId();String previousSource=TenantContext.getTenantSource();String previousScope=TenantContext.getActiveScopeType();Long previousScopeId=TenantContext.getActiveScopeId();
                try {
                    TenantContext.clear();
                    TenantContext.setActiveScopeType(tenant==null?"PLATFORM":"TENANT");TenantContext.setActiveScopeId(tenant);
                    if(tenant!=null){TenantContext.setActiveTenantId(tenant);TenantContext.setTenantSource(TenantContext.SOURCE_UNKNOWN);}
                    dispatch(row,tenant);
                } catch(Exception failure) {
                try{tx.executeWithoutResult(transaction->{controlFence(row,tenant,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT);jdbc.update("UPDATE scheduling_handler_control SET phase='UNKNOWN' WHERE id=? AND tenant_id <=> ? AND phase IN ('DISPATCHING','ACCEPTED','IN_PROGRESS')",row.get("id"),tenant);});}
                catch(RuntimeException authorityUnavailable){/* Preserve the fenced state; an error never supplies a new control authority. */}
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("任务控制等待确认 commandId={}, errorType={}",row.get("command_id"),failure.getClass().getSimpleName());
            } finally {
                TenantContext.clear();if(previousTenant!=null)TenantContext.setActiveTenantId(previousTenant);
                if(previousSource!=null)TenantContext.setTenantSource(previousSource);if(previousScope!=null)TenantContext.setActiveScopeType(previousScope);if(previousScopeId!=null)TenantContext.setActiveScopeId(previousScopeId);
                inFlight.remove(commandId);
            }};
            // 同步恢复可能长期运行，必须与暂停/终止协调线程隔离；拒绝入池不改变命令状态。
            if(resumeExecutor!=null && "RESUME".equals(row.get("action")) && "REQUESTED".equals(row.get("phase"))) {
                try {resumeExecutor.execute(work);}catch(java.util.concurrent.RejectedExecutionException full){inFlight.remove(commandId);}
            } else work.run();
        }
    }
    private void dispatch(Map<String,Object> row,Long tenant) throws Exception {
        tx.executeWithoutResult(transaction->controlFence(row,tenant,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.DISPATCH));
        Long id=number(row,"instance_id");var command=command(row,tenant);
        var execution=execution(id,tenant,false);var handler=handler(execution,tenant);
        if("WAITING_EXIT".equals(row.get("phase"))) {confirm(row,tenant,null);return;}
        boolean first="REQUESTED".equals(row.get("phase"));
        String token=null;
        if(first) {
            if(command.deadline().isBefore(Instant.now())) {
                tx.executeWithoutResult(transaction->{controlFence(row,tenant,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT);jdbc.update("UPDATE scheduling_handler_control SET phase='REJECTED' WHERE id=? AND tenant_id <=> ? AND phase='REQUESTED'",row.get("id"),tenant);});return;
            }
            byte[] entropy=new byte[32];new java.security.SecureRandom().nextBytes(entropy);
            token=Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
            String hash=digest(token);
            boolean claimed=Boolean.TRUE.equals(tx.execute(transaction->{
                if(command.action()==Action.RESUME && !chainControl.lockAndAllowDispatch(chainRun(id,tenant),tenant))return false;
                controlFence(row,tenant,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CLAIM);
                var locked=execution(id,tenant,true);
                if(!sameWorker(id,tenant) && !(command.action()==Action.RESUME && flag(locked,"local_exited")
                        && "PAUSED".equals(locked.get("phase")) && handler.controlCapabilities().checkpointPortable()))return false;
                if(flag(locked,"consumed") || Set.of("SUCCESS","FAILED","CANCELLED").contains(locked.get("phase"))) {
                    jdbc.update("UPDATE scheduling_handler_control SET phase='REJECTED' WHERE id=? AND tenant_id <=> ? AND phase='REQUESTED'",row.get("id"),tenant);return false;
                }
                if(jdbc.update("UPDATE scheduling_handler_control SET phase='DISPATCHING' WHERE id=? AND tenant_id <=> ? AND phase='REQUESTED'",row.get("id"),tenant)!=1)return false;
                if(command.action()==Action.RESUME) {
                    executionFence(id,tenant,true);
                    if(!flag(locked,"local_exited") || number(locked,"execution_epoch")+1!=command.execution().executionEpoch())
                        throw SchedulingExceptions.conflict("恢复执行代次已变化");
                    jdbc.update("UPDATE scheduling_handler_execution SET execution_epoch=?,callback_hash=?,phase='SUBMITTING',local_exited=FALSE WHERE instance_id=? AND tenant_id <=> ? AND attempt_no=?",
                            command.execution().executionEpoch(),hash,id,tenant,command.execution().attemptNo());
                    jdbc.update("UPDATE scheduling_task_instance SET locked_by=? WHERE id=? AND tenant_id <=> ? AND attempt_no=?",
                            workers.getObject().getWorkerId(),id,tenant,command.execution().attemptNo());
                }
                return true;
            }));
            if(!claimed)return;
        }
        ControlObservation observation;
        if(!first) observation=handler.observeControl(command);
        else if(command.action()==Action.PAUSE) observation=handler.requestPause(command);
        else if(command.action()==Action.TERMINATE) observation=handler.requestTermination(command);
        else {
            @SuppressWarnings("unchecked") Map<String,Object> context=json.readValue(document(execution.get("invocation_context")),Map.class);
            var invocation=new JobHandler.Invocation(id,command.execution().attemptNo(),SchedulingExecutionContext.fromMap(context),token,
                    command.execution().executionEpoch(),execution.get("input_digest").toString());
            var checkpoint=json.readValue(document(row.get("checkpoint_json")),Checkpoint.class);
            var resumed=new java.util.concurrent.FutureTask<ControlObservation>(()->{
                TenantContext.clear();TenantContext.setActiveTenantId(tenant);TenantContext.setActiveScopeType(tenant==null?"PLATFORM":"TENANT");TenantContext.setActiveScopeId(tenant);
                try{return handler.resume(command,invocation,checkpoint);}
                finally{try{tx.executeWithoutResult(transaction->{// Physical exit attests this exact invocation only; it neither publishes a result nor renews revoked execution authority.
                    jdbc.update("UPDATE scheduling_handler_execution SET local_exited=TRUE WHERE instance_id=? AND tenant_id <=> ? AND attempt_no=? AND execution_epoch=? AND callback_hash=? AND input_digest=?",id,tenant,command.execution().attemptNo(),command.execution().executionEpoch(),digest(invocation.callbackToken()),invocation.inputDigest());});}finally{TenantContext.clear();}}
            });
            Thread.ofVirtual().name("pbac-handler-resume-"+row.get("id")).start(resumed);
            try{while(true){try{observation=resumed.get(1,java.util.concurrent.TimeUnit.SECONDS);break;}catch(java.util.concurrent.TimeoutException waiting){tx.executeWithoutResult(transaction->{controlFence(row,tenant,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CHECKPOINT);executionFence(id,tenant,false);});}}}
            catch(Exception failure){resumed.cancel(true);throw failure;}
        }
        confirm(row,tenant,observation);
    }
    private void confirm(Map<String,Object> row,Long tenant,ControlObservation observation) {
        tx.executeWithoutResult(transaction->{
            controlFence(row,tenant,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT);
            Long id=number(row,"instance_id");var execution=execution(id,tenant,true);var command=command(row,tenant);
            String current=jdbc.queryForObject("SELECT phase FROM scheduling_handler_control WHERE id=? AND tenant_id <=> ?",String.class,row.get("id"),tenant);
            if(Set.of("PAUSED","RESUMED","TERMINATED","REJECTED").contains(current))return;
            if(flag(execution,"consumed") || Set.of("SUCCESS","FAILED","CANCELLED").contains(execution.get("phase"))) {
                // 异步回调可能先于恢复响应到达，不能把已成功的新执行误报为恢复失败。
                boolean resumed=command.action()==Action.RESUME && observation!=null && observation.phase()==ControlPhase.RESUMED
                        && command.commandId().equals(observation.commandId()) && command.execution().equals(observation.execution())
                        && number(execution,"attempt_no")==command.execution().attemptNo()
                        && number(execution,"execution_epoch")==command.execution().executionEpoch();
                jdbc.update("UPDATE scheduling_handler_control SET phase=?,confirmation_reference=? WHERE id=? AND tenant_id <=> ?",
                        resumed?"RESUMED":"REJECTED",resumed?observation.confirmationReference():null,row.get("id"),tenant);
                log(row,tenant,resumed?"RESUMED":"REJECTED");return;
            }
            if(number(execution,"attempt_no")!=command.execution().attemptNo()
                    || number(execution,"execution_epoch")!=command.execution().executionEpoch())throw SchedulingExceptions.conflict("控制确认执行代次不匹配");
            if(observation==null) {
                if(!flag(execution,"local_exited"))return;
                var saved=jdbc.queryForMap("SELECT * FROM scheduling_handler_control WHERE id=? AND tenant_id <=> ?",row.get("id"),tenant);
                observationFromSaved(saved,tenant,execution);return;
            }
            if(!command.commandId().equals(observation.commandId()) || !command.execution().equals(observation.execution()))throw SchedulingExceptions.conflict("控制确认身份不匹配");
            if(observation.phase()==ControlPhase.RESUMED && handler(execution,tenant).capabilities().resultMode()==JobHandler.ResultMode.SYNC && observation.result()==null)
                throw SchedulingExceptions.conflict("同步恢复尚未确认最终业务结果");
            if(observation.phase()==ControlPhase.PAUSED) {
                if(command.action()!=Action.PAUSE || observation.checkpoint()==null || !execution.get("input_digest").equals(observation.checkpoint().inputDigest())
                        || !handler(execution,tenant).controlCapabilities().checkpointSchemaVersion().equals(observation.checkpoint().schemaVersion()))
                    throw SchedulingExceptions.conflict("暂停检查点无效");
            }
            if(observation.phase()==ControlPhase.RESUMED && command.action()!=Action.RESUME
                    || observation.phase()==ControlPhase.TERMINATED && command.action()!=Action.TERMINATE)throw SchedulingExceptions.conflict("控制终态不匹配");
            String phase=observation.phase().name();
            // 恢复提交后即使远端拒绝也不回退 epoch 或复用旧凭证，需先确认本次提交没有副作用。
            if(command.action()==Action.RESUME && observation.phase()==ControlPhase.REJECTED)phase="UNKNOWN";
            if((observation.phase()==ControlPhase.PAUSED || observation.phase()==ControlPhase.TERMINATED) && !flag(execution,"local_exited"))phase="WAITING_EXIT";
            jdbc.update("UPDATE scheduling_handler_control SET phase=?,checkpoint_json=COALESCE(?,checkpoint_json),confirmation_reference=? WHERE id=? AND tenant_id <=> ?",
                    phase,observation.checkpoint()==null?null:json.writeValueAsString(observation.checkpoint()),observation.confirmationReference(),row.get("id"),tenant);
            if(!phase.equals(current))log(row,tenant,phase);
            if("PAUSED".equals(phase)) jdbc.update("UPDATE scheduling_handler_execution SET phase='PAUSED' WHERE instance_id=? AND tenant_id <=> ? AND attempt_no=? AND execution_epoch=?",id,tenant,command.execution().attemptNo(),command.execution().executionEpoch());
            if("RESUMED".equals(phase)) jdbc.update("UPDATE scheduling_handler_execution SET phase='RUNNING' WHERE instance_id=? AND tenant_id <=> ? AND attempt_no=? AND execution_epoch=? AND phase='SUBMITTING'",id,tenant,command.execution().attemptNo(),command.execution().executionEpoch());
            if("TERMINATED".equals(phase)){
                jdbc.update("UPDATE scheduling_handler_execution SET phase='CANCELLED',result_json=NULL,error_code='CONTROL_TERMINATED',consumed=TRUE WHERE instance_id=? AND tenant_id <=> ? AND attempt_no=? AND execution_epoch=?",id,tenant,command.execution().attemptNo(),command.execution().executionEpoch());
                finalizeTermination(id,tenant,command.execution().attemptNo());
            }
            if(observation.result()!=null) {
                var result=observation.result();
                if(execution.get("remote_id")!=null && result.remoteId()!=null && !execution.get("remote_id").equals(result.remoteId()))
                    throw SchedulingExceptions.conflict("恢复结果远端执行身份不匹配");
                jdbc.update("""
                        UPDATE scheduling_handler_execution SET phase=?,result_json=?,error_code=?,remote_id=COALESCE(?,remote_id)
                        WHERE instance_id=? AND tenant_id <=> ? AND attempt_no=? AND execution_epoch=?
                        """,result.phase().name(),result.result()==null?null:json.writeValueAsString(result.result()),result.errorCode(),result.remoteId(),
                        id,tenant,command.execution().attemptNo(),command.execution().executionEpoch());
            }
        });
    }
    private void observationFromSaved(Map<String,Object> saved,Long tenant,Map<String,Object> execution) {
        String phase="PAUSE".equals(saved.get("action"))?"PAUSED":"TERMINATED";
        if(saved.get("confirmation_reference")==null)throw SchedulingExceptions.conflict("缺少停止确认");
        jdbc.update("UPDATE scheduling_handler_control SET phase=? WHERE id=? AND tenant_id <=> ? AND phase='WAITING_EXIT'",phase,saved.get("id"),tenant);
        log(saved,tenant,phase);
        jdbc.update("UPDATE scheduling_handler_execution SET phase=?,consumed=? WHERE instance_id=? AND tenant_id <=> ? AND attempt_no=? AND execution_epoch=?",
                "PAUSED".equals(phase)?"PAUSED":"CANCELLED",!"PAUSED".equals(phase),saved.get("instance_id"),tenant,execution.get("attempt_no"),execution.get("execution_epoch"));
        if("TERMINATED".equals(phase))finalizeTermination(number(saved,"instance_id"),tenant,(int)number(execution,"attempt_no"));
    }
    /** Independent TERMINATE source authorizes cancellation; revoked execute permission is never renewed. */
    private void finalizeTermination(Long id,Long tenant,int attempt){
        jdbc.update("UPDATE scheduling_task_instance SET status='CANCELLED',execution_active=FALSE,cover_requested=FALSE,locked_by=NULL,lock_time=NULL,next_retry_at=NULL,error_message='CONTROL_TERMINATED' WHERE id=? AND tenant_id <=> ? AND attempt_no=? AND status NOT IN ('SUCCESS','FAILED','CANCELLED','SKIPPED')",id,tenant,attempt);
        jdbc.update("UPDATE scheduling_task_history SET status='CANCELLED',end_time=COALESCE(end_time,CURRENT_TIMESTAMP(6)),duration_ms=COALESCE(duration_ms,TIMESTAMPDIFF(MICROSECOND,start_time,CURRENT_TIMESTAMP(6))/1000),error_message='CONTROL_TERMINATED' WHERE task_instance_id=? AND tenant_id <=> ? AND attempt_no=? AND status NOT IN ('SUCCESS','FAILED','CANCELLED')",id,tenant,attempt);
        jdbc.update("UPDATE scheduling_execution_lease SET valid_until_micros=0 WHERE instance_id=?",id);
    }
    private static String document(Object value){return value instanceof byte[] bytes?new String(bytes,java.nio.charset.StandardCharsets.UTF_8):value.toString();}
    private static String digest(String value) {
        try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
}
