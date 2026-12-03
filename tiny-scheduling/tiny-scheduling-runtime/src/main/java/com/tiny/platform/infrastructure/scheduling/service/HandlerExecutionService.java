package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository;
import com.tiny.platform.infrastructure.scheduling.executor.transport.SshPreSubmitException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;

/** Durable business result channel. A business transport must forward the per-attempt secret, never log it. */
@Service
@ConditionalOnProperty(prefix="tiny.scheduling", name="enabled", havingValue="true", matchIfMissing=true)
public class HandlerExecutionService implements JobResultCallback {
    @org.springframework.beans.factory.annotation.Autowired
    private com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceAuthorization instanceAuthorization;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private SchedulingExecutionLogStore executionLogs;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ObjectProvider<TaskExecutorRegistry> registry;
    private final ObjectProvider<TaskWorkerService> workers;
    private final SchedulingTaskInstanceRepository instances;
    private final TransactionTemplate tx;
    @Value("${scheduling.worker.enabled:true}") private boolean workerEnabled = true;

    public HandlerExecutionService(JdbcTemplate jdbc, ObjectMapper mapper, ObjectProvider<TaskExecutorRegistry> registry,
            ObjectProvider<TaskWorkerService> workers, SchedulingTaskInstanceRepository instances, PlatformTransactionManager transactions) {
        this.jdbc=jdbc; this.mapper=mapper; this.registry=registry; this.workers=workers;
        this.instances=instances; this.tx=new TransactionTemplate(transactions);this.tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** Worker heartbeats publish the renewed capability to the same durable result ledger transaction. */
    public void synchronizeLease(SchedulingTaskInstance instance){
        if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Handler lease publication requires heartbeat transaction");
        instanceAuthorization.require(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CHECKPOINT);
        var rows=jdbc.queryForList("SELECT authorization_lease,consumed FROM scheduling_handler_execution WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ? FOR UPDATE",instance.getId(),instance.getAttemptNo(),instance.getTenantId());
        if(rows.isEmpty())return;if(rows.size()!=1||Boolean.TRUE.equals(rows.getFirst().get("consumed")))throw new SecurityException("Handler heartbeat attempt no longer active");
        Object document=rows.getFirst().get("authorization_lease");if(document==null)throw new SecurityException("Handler heartbeat has no original execution capability");
        var previous=mapper.readValue(document instanceof byte[] bytes?new String(bytes,StandardCharsets.UTF_8):document.toString(),com.tiny.platform.infrastructure.scheduling.model.SchedulingExecutionLeaseReference.class);var current=instance.getExecutionLease();
        if(current==null||previous.epoch()!=current.epoch()||!previous.delegationId().equals(current.delegationId())||!previous.worker().equals(current.worker())||!previous.inputHash().equals(current.inputHash()))throw new SecurityException("Handler heartbeat capability changed");
        if(jdbc.update("UPDATE scheduling_handler_execution SET authorization_lease=CAST(? AS JSON) WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ? AND consumed=FALSE",mapper.writeValueAsString(current),instance.getId(),instance.getAttemptNo(),instance.getTenantId())!=1)throw new SecurityException("Handler heartbeat ledger changed");
        instanceAuthorization.require(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CHECKPOINT);
    }

    public void submit(SchedulingTaskInstance instance, SchedulingExecutionContext proposedContext, String handlerId,
            JobHandler handler, Map<String,Object> proposedParams) {
        final var context=com.tiny.platform.infrastructure.scheduling.delegation.NativeInvocationBinding.context(instance,proposedContext);
        final var params=com.tiny.platform.infrastructure.scheduling.delegation.NativeInvocationBinding.params(instance,proposedParams);
        if(!Objects.equals(handlerId,com.tiny.platform.infrastructure.scheduling.delegation.NativeInvocationBinding.executor(instance)))throw new SecurityException("Handler identifier differs from fixed native executor");
        var registered=registry.getObject().find(handlerId).orElseThrow(()->new SecurityException("Native handler is not registered"));
        if(!(registered instanceof TaskExecutorRegistry.ManagedExecutor managed)||managed.handler()!=handler||!managed.allows(instance.getTenantId()))throw new SecurityException("Handler object or scope differs from native registration");
        byte[] entropy=new byte[32]; new SecureRandom().nextBytes(entropy);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
        tx.executeWithoutResult(status->{
        instanceAuthorization.require(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.START);
        jdbc.update("""
                INSERT INTO scheduling_handler_execution(instance_id,attempt_no,tenant_id,handler_id,callback_hash,phase,invocation_context,invocation_params,input_digest)
                VALUES (?,?,?,?,?,'SUBMITTING',?,?,?)
                """,instance.getId(),instance.getAttemptNo(),instance.getTenantId(),handlerId,hash(token),
                mapper.writeValueAsString(context.toMap()),mapper.writeValueAsString(params),hash(mapper.writeValueAsString(params)));
        jdbc.update("UPDATE scheduling_handler_execution SET authorization_lease=CAST(? AS JSON) WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ?",
            mapper.writeValueAsString(instance.getExecutionLease()),instance.getId(),instance.getAttemptNo(),instance.getTenantId());
        jdbc.update("UPDATE scheduling_task_instance SET error_message='WAITING_RESULT: SUBMITTING' WHERE id=? AND tenant_id <=> ? AND attempt_no=? AND status='RUNNING'",
                instance.getId(),instance.getTenantId(),instance.getAttemptNo());
        instanceAuthorization.require(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.START);
        });
        instance.setPhysicalExecutionEpoch(1L);
        var invocation=new JobHandler.Invocation(instance.getId(),instance.getAttemptNo(),context,token,1,hash(mapper.writeValueAsString(params)));
        try {
            handler.validate(invocation,params);
        } catch (RuntimeException validationFailure) {
            apply(instance.getId(),instance.getAttemptNo(),instance.getTenantId(),
                    new JobHandler.Observation(JobHandler.Phase.FAILED,null,null,"VALIDATION_FAILED"));
            return;
        }
        try {
            tx.executeWithoutResult(status->{
            instanceAuthorization.require(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.START);
            if (executionLogs != null) executionLogs.append(instance.getId(),instance.getAttemptNo(),instance.getTenantId(),
                    "SUBMITTING", "本地校验通过，准备向执行端提交；" + SchedulingHandlerLogMessages.describe(handlerId)
                            + "；此阶段尚不能判定远端已接受或业务成功");
            });
            var result=handler.submit(invocation,params);
            if (result == null || (handler.capabilities().resultMode() == JobHandler.ResultMode.SYNC && !result.phase().terminal())) {
                result=new JobHandler.Observation(JobHandler.Phase.UNKNOWN,null,null,"INVALID_HANDLER_RESULT");
            }
            apply(instance.getId(),instance.getAttemptNo(),instance.getTenantId(),result);
        } catch (JobPausedException paused) {
            // 暂停退出信号必须有平台持久化命令配合，不能被业务任意用作成功/取消。
            int pausedRows=tx.execute(status->{
                var authority=authorizedInstance(instance.getId(),instance.getAttemptNo(),instance.getTenantId());
                int changed=jdbc.update("""
                    UPDATE scheduling_handler_execution h SET phase='PAUSED'
                    WHERE h.instance_id=? AND h.attempt_no=? AND h.tenant_id <=> ? AND h.consumed=FALSE
                      AND h.phase NOT IN ('SUCCESS','FAILED','CANCELLED')
                      AND EXISTS (SELECT 1 FROM scheduling_handler_control c WHERE c.instance_id=h.instance_id
                        AND c.tenant_id <=> h.tenant_id AND c.attempt_no=h.attempt_no AND c.execution_epoch=h.execution_epoch
                        AND c.action='PAUSE' AND c.phase IN ('REQUESTED','DISPATCHING','ACCEPTED','IN_PROGRESS','WAITING_EXIT','PAUSED'))
                    """,instance.getId(),instance.getAttemptNo(),instance.getTenantId());
                instanceAuthorization.require(authority,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CHECKPOINT);
                return changed;
            });
            if(pausedRows==0) {
                // 无匹配暂停命令时只能保留未知结果，不能把业务异常解释为已安全暂停。
                apply(instance.getId(),instance.getAttemptNo(),instance.getTenantId(),
                        new JobHandler.Observation(JobHandler.Phase.UNKNOWN,null,null,"PAUSE_WITHOUT_CONFIRMED_COMMAND"));
            }
        } catch (SshPreSubmitException e) {
            // 连接或认证阶段尚未打开远端命令通道，可确定没有提交业务执行。
            apply(instance.getId(),instance.getAttemptNo(),instance.getTenantId(),
                    new JobHandler.Observation(JobHandler.Phase.FAILED,null,null,"SSH_PRE_SUBMIT_FAILED"));
        } catch (Exception e) {
            // The remote side may already be running. Neither transport timeout nor submit exception permits retry.
            apply(instance.getId(),instance.getAttemptNo(),instance.getTenantId(),
                    new JobHandler.Observation(JobHandler.Phase.UNKNOWN,null,null,"SUBMISSION_UNCONFIRMED"));
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
        }
    }

    /** Authenticated, tenant-bound callback facade for business HTTP/gRPC controllers. No public anonymous endpoint. */
    public boolean callback(Long instanceId, int attempt, Long tenantId, String token, JobHandler.Observation observation) {
        if (token == null || token.length() > 128) return false;
        var hashes=jdbc.queryForList("SELECT callback_hash FROM scheduling_handler_execution WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ?",
                String.class,instanceId,attempt,tenantId);
        if (hashes.size()!=1 || !MessageDigest.isEqual(hashes.getFirst().getBytes(StandardCharsets.UTF_8),hash(token).getBytes(StandardCharsets.UTF_8))) return false;
        boolean accepted = apply(instanceId,attempt,tenantId,observation,null,hash(token));
        if (accepted && executionLogs != null) tx.executeWithoutResult(status->{authorizedInstance(instanceId,attempt,tenantId);executionLogs.append(instanceId,attempt,tenantId,"CALLBACK",observation.phase().name());});
        return accepted;
    }

    private boolean apply(Long id, int attempt, Long tenantId, JobHandler.Observation result) {
        return apply(id,attempt,tenantId,result,null,null);
    }
    private boolean apply(Long id,int attempt,Long tenantId,JobHandler.Observation result,Long epoch,String expectedHash) {
        return Boolean.TRUE.equals(tx.execute(status->applyFenced(id,attempt,tenantId,result,epoch,expectedHash)));
    }
    private boolean discarded(Long id,int attempt,Long tenantId){
        // Lock the handler even when no receipt exists; a concurrently arriving disposition must wait.
        var epochs=jdbc.queryForList("SELECT execution_epoch FROM scheduling_handler_execution WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ? FOR UPDATE",Long.class,id,attempt,tenantId);
        if(epochs.isEmpty())return false;
        // A callback can join an existing RR transaction. Read the receipt currently,
        // rather than reusing a snapshot from before the handler lock was acquired.
        return !jdbc.queryForList("SELECT control_id FROM scheduling_handler_result_disposition FORCE INDEX (uk_handler_result_disposition) WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ? AND execution_epoch=? AND scope_id=? FOR SHARE",id,attempt,tenantId,epochs.getFirst(),tenantId==null?0L:tenantId).isEmpty();
    }
    private void requireUnaccepted(Long id,int attempt,Long tenantId){if(discarded(id,attempt,tenantId))throw new IllegalStateException("Handler result was formally discarded; occupancy is retained");}
    private SchedulingTaskInstance authorizedInstance(Long id,int attempt,Long tenantId) {
        requireUnaccepted(id,attempt,tenantId);
        var instance=instances.findById(id).filter(i->Objects.equals(i.getTenantId(),tenantId)&&Objects.equals(i.getAttemptNo(),attempt)).orElseThrow(()->new SecurityException("Exact handler attempt required"));
        var leaseRows=jdbc.queryForList("SELECT authorization_lease FROM scheduling_handler_execution WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ? FOR UPDATE",String.class,id,attempt,tenantId);
        if(leaseRows.size()!=1 || leaseRows.getFirst()==null)throw new SecurityException("Handler has no persisted execution capability");
        instance.setExecutionLease(mapper.readValue(leaseRows.getFirst(),com.tiny.platform.infrastructure.scheduling.model.SchedulingExecutionLeaseReference.class));
        instanceAuthorization.require(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CHECKPOINT);
        return instance;
    }
    private boolean applyFenced(Long id,int attempt,Long tenantId,JobHandler.Observation result,Long epoch,String expectedHash) {
        if(discarded(id,attempt,tenantId))return false;
        authorizedInstance(id,attempt,tenantId);
        Objects.requireNonNull(result);
        String json=mapper.writeValueAsString(result.result());
        if (json.getBytes(StandardCharsets.UTF_8).length>65536 || (result.remoteId()!=null && result.remoteId().length()>512)
                || (result.errorCode()!=null && !result.errorCode().matches("[A-Z0-9_:-]{1,128}"))) {
            throw new IllegalArgumentException("Invalid or oversized handler observation");
        }
        var previousPhases=jdbc.queryForList("SELECT phase FROM scheduling_handler_execution WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ?",String.class,id,attempt,tenantId);
        int updated=jdbc.update("""
                UPDATE scheduling_handler_execution SET phase=?, remote_id=COALESCE(?,remote_id),result_json=?,error_code=?,updated_at=NOW(6)
                WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ? AND consumed=FALSE
                  AND phase NOT IN ('SUCCESS','FAILED','CANCELLED','PAUSED')
                  AND NOT (phase='RUNNING' AND ? IN ('SUBMITTING','ACCEPTED'))
                  AND NOT (phase='ACCEPTED' AND ?='SUBMITTING')
                  AND (? IS NULL OR execution_epoch=?) AND (? IS NULL OR callback_hash=?)
                  AND NOT EXISTS (SELECT 1 FROM scheduling_handler_control c WHERE c.instance_id=? AND c.attempt_no=?
                    AND c.tenant_id <=> ? AND c.phase='PAUSED' AND c.execution_epoch=scheduling_handler_execution.execution_epoch
                    AND c.id=(SELECT MAX(last_c.id) FROM scheduling_handler_control last_c WHERE last_c.instance_id=? AND last_c.tenant_id <=> ?))
                """,result.phase().name(),result.remoteId(),json,result.errorCode(),id,attempt,tenantId,result.phase().name(),result.phase().name(),
                epoch,epoch,expectedHash,expectedHash,id,attempt,tenantId,id,tenantId);
        if (updated>0) {
            if (executionLogs != null && !previousPhases.contains(result.phase().name())) {
                String message = result.phase().terminal() ? json : result.phase().name();
                if (result.errorCode() != null) message += "；原因码：" + result.errorCode();
                executionLogs.append(id,attempt,tenantId,result.phase().name(),message);
            }
            jdbc.update("UPDATE scheduling_task_instance SET error_message=? WHERE id=? AND tenant_id <=> ? AND attempt_no=? AND status='RUNNING'",
                    "WAITING_RESULT: "+result.phase().name(),id,tenantId,attempt);
            return true;
        }
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT COUNT(*)=1 FROM scheduling_handler_execution WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ?
                  AND phase=? AND result_json=CAST(? AS JSON) AND error_code <=> ?
                  AND (? IS NULL OR execution_epoch=?) AND (? IS NULL OR callback_hash=?)
                """,Boolean.class,id,attempt,tenantId,result.phase().name(),json,result.errorCode(),epoch,epoch,expectedHash,expectedHash));
    }

    public boolean pending(SchedulingTaskInstance instance) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT COUNT(*)>0 FROM scheduling_handler_execution WHERE instance_id=? AND tenant_id <=> ? AND consumed=FALSE",
                Boolean.class,instance.getId(),instance.getTenantId()));
    }

    @Scheduled(fixedDelay=1000, initialDelay=5000, scheduler="handlerResultScheduler")
    public void reconcile() {
        if (!workerEnabled) return;
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Handler reconciliation must own its business transaction and rollback boundary");
        var rows=jdbc.queryForList("SELECT instance_id,attempt_no,tenant_id,handler_id,remote_id,execution_epoch,reconcile_revision FROM scheduling_handler_execution WHERE consumed=FALSE AND local_exited=TRUE AND NOT EXISTS(SELECT 1 FROM scheduling_handler_result_disposition d WHERE d.scope_id=COALESCE(scheduling_handler_execution.tenant_id,0) AND d.instance_id=scheduling_handler_execution.instance_id AND d.tenant_id <=> scheduling_handler_execution.tenant_id AND d.attempt_no=scheduling_handler_execution.attempt_no AND d.execution_epoch=scheduling_handler_execution.execution_epoch) AND reconcile_state<>'BLOCKED' AND (reconcile_next_at IS NULL OR reconcile_next_at<=NOW(6)) ORDER BY updated_at LIMIT 50");
        for (var row:rows) {
            Long id=((Number)row.get("instance_id")).longValue();
            int attempt=((Number)row.get("attempt_no")).intValue();
            Long tenantId=row.get("tenant_id")==null?null:((Number)row.get("tenant_id")).longValue();
            try {
                tx.executeWithoutResult(status->recoverExecutionLease(id,attempt,tenantId));
                observe(id,attempt,tenantId,(String)row.get("handler_id"),(String)row.get("remote_id"),((Number)row.get("execution_epoch")).longValue());
                tx.executeWithoutResult(status -> consume(id,attempt,tenantId));
                jdbc.update("UPDATE scheduling_handler_execution SET reconcile_state='READY',reconcile_reason=NULL,reconcile_attempts=0,reconcile_next_at=NULL,reconcile_revision=reconcile_revision+1 WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ? AND execution_epoch=? AND reconcile_revision=? AND reconcile_state<>'BLOCKED'",id,attempt,tenantId,row.get("execution_epoch"),row.get("reconcile_revision"));
            } catch (RuntimeException e) {
                boolean missing=e instanceof MissingOriginalExecutionCapability;
                var expired=e instanceof com.tiny.platform.identityaccess.application.port.DelegationAuthority.OriginalDelegationExpired value?value:null;
                var rejected=e instanceof com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure value&&value.lease()!=null?value:null;
                boolean blocked=missing||expired!=null||rejected!=null;
                String reason=missing?"MISSING_ORIGINAL_EXECUTION_CAPABILITY":expired!=null?"ORIGINAL_DELEGATION_EXPIRED":rejected!=null?rejected.reason().name():"RECONCILIATION_RETRY_REQUIRED";
                String delegation=expired!=null?expired.delegationId().toString():rejected!=null?rejected.lease().delegationId().toString():null;
                String failedLease=rejected==null?null:mapper.writeValueAsString(rejected.lease());
                // This update is diagnostic only, after the failed business transaction has rolled back.
                // A delayed failure cannot block a replacement attempt, lease, epoch or reconciliation revision.
                int changed=jdbc.update("UPDATE scheduling_handler_execution SET reconcile_state=?,reconcile_reason=?,reconcile_next_at=CASE WHEN ? THEN NULL ELSE TIMESTAMPADD(SECOND,LEAST(300,POW(2,LEAST(reconcile_attempts+1,9))),NOW(6)) END,reconcile_attempts=LEAST(reconcile_attempts+1,1000000),reconcile_first_failure_at=COALESCE(reconcile_first_failure_at,NOW(6)),reconcile_last_failure_at=NOW(6),reconcile_revision=reconcile_revision+1 WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ? AND execution_epoch=? AND consumed=FALSE AND reconcile_revision=? AND reconcile_state<>'BLOCKED' AND (?=FALSE OR authorization_lease IS NULL) AND (? IS NULL OR (authorization_lease IS NOT NULL AND BINARY JSON_UNQUOTE(JSON_EXTRACT(authorization_lease,'$.delegationId'))=BINARY ?)) AND (? IS NULL OR authorization_lease=CAST(? AS JSON))",blocked?"BLOCKED":"RETRY",reason,blocked,id,attempt,tenantId,row.get("execution_epoch"),row.get("reconcile_revision"),missing,delegation,delegation,failedLease,failedLease);
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("Handler reconciliation {}, instanceId={}, attempt={}, reason={}, errorType={}",changed==0?"diagnostic-stale":blocked?"blocked":"deferred",id,attempt,reason,e.getClass().getSimpleName());
            }
        }
    }

    private static final class MissingOriginalExecutionCapability extends SecurityException {
        MissingOriginalExecutionCapability(){super("Missing original handler execution capability");}
    }

    private void recoverExecutionLease(Long id,int attempt,Long tenantId) {
        requireUnaccepted(id,attempt,tenantId);
        var instance=instances.findById(id).filter(i->Objects.equals(i.getTenantId(),tenantId)&&Objects.equals(i.getAttemptNo(),attempt)).orElseThrow();
        var rows=jdbc.queryForList("SELECT authorization_lease FROM scheduling_handler_execution WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ? AND consumed=FALSE FOR UPDATE",String.class,id,attempt,tenantId);
        if(rows.size()!=1 || rows.getFirst()==null)throw new MissingOriginalExecutionCapability();
        var ref=mapper.readValue(rows.getFirst(),com.tiny.platform.infrastructure.scheduling.model.SchedulingExecutionLeaseReference.class);
        instance.setExecutionLease(ref);
        String worker=workers.getObject().getWorkerId();
        if(!worker.equals(ref.worker()) || !java.time.Instant.now().isBefore(ref.until()))instanceAuthorization.claim(instance,worker);
        else instanceAuthorization.checkpoint(instance);
        jdbc.update("UPDATE scheduling_handler_execution SET authorization_lease=CAST(? AS JSON) WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ?",mapper.writeValueAsString(instance.getExecutionLease()),id,attempt,tenantId);
    }

    private void observe(Long id, int attempt, Long tenantId, String handlerId, String remoteId,long epoch) {
        tx.executeWithoutResult(status->authorizedInstance(id,attempt,tenantId));
        var executor=registry.getObject().find(handlerId).orElse(null);
        if (!(executor instanceof TaskExecutorRegistry.ManagedExecutor managed) || !managed.allows(tenantId)) return;
        var phase=jdbc.queryForObject("SELECT phase FROM scheduling_handler_execution WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ?",String.class,id,attempt,tenantId);
        if (JobHandler.Phase.valueOf(phase).terminal() || "PAUSED".equals(phase)) return;
        var handler=managed.handler();
        Boolean cancelled=jdbc.queryForObject("SELECT status='CANCELLED' OR cover_requested FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ?",Boolean.class,id,tenantId);
        JobHandler.Observation result;
        try {
            result=null;
            if (Boolean.TRUE.equals(cancelled) && handler.capabilities().cancellable()) result=handler.cancel(id,attempt,tenantId,remoteId);
            else if (handler.capabilities().queryable()) result=handler.query(id,attempt,tenantId,remoteId);
        } catch (Exception e) {
            // Query failure is absence of evidence, not task failure. Keep ownership and await callback/recovery.
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IllegalStateException("Handler observation temporarily unavailable",e);
        }
        // Only our source-fenced application checks can classify original expiry. Transport exceptions,
        // even those carrying a similar cause, are not trusted proof of an expired stored delegation.
        if (result!=null) {
            if(executionLogs!=null && !phase.equals(result.phase().name())) {
                var observed=result;tx.executeWithoutResult(status->{authorizedInstance(id,attempt,tenantId);executionLogs.append(id,attempt,tenantId,Boolean.TRUE.equals(cancelled)?"CANCEL_OBSERVED":"POLL_RESULT",observed.phase().name());});
            }
            apply(id,attempt,tenantId,result,epoch,null);
        }
        tx.executeWithoutResult(status->{
        var authority=authorizedInstance(id,attempt,tenantId);
        jdbc.update("UPDATE scheduling_handler_execution SET updated_at=NOW(6) WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ?",id,attempt,tenantId);
        jdbc.update("UPDATE scheduling_task_instance SET error_message=? WHERE id=? AND tenant_id <=> ? AND status='RUNNING'",
                Boolean.TRUE.equals(cancelled)?"CANCEL_REQUESTED: 等待业务退出确认":"WAITING_RESULT: "+phase,id,tenantId);
        instanceAuthorization.require(authority,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.CHECKPOINT);
        });
    }

    private void consume(Long id,int attempt,Long tenantId) {
        var rows=jdbc.queryForList("SELECT * FROM scheduling_handler_execution WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ? AND consumed=FALSE AND local_exited=TRUE FOR UPDATE",id,attempt,tenantId);
        if(rows.isEmpty() || discarded(id,attempt,tenantId)) return;
        var row=rows.getFirst(); var phase=JobHandler.Phase.valueOf((String)row.get("phase"));
        if(!phase.terminal()) return;
        jdbc.queryForObject("SELECT id FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ? FOR UPDATE",Long.class,id,tenantId);
        var found=tenantId==null?instances.findById(id).filter(i -> i.getTenantId()==null):instances.findByIdAndTenantId(id,tenantId);
        var instance=authorizedInstance(id,attempt,tenantId);
        Long historyId=jdbc.queryForObject("SELECT MAX(id) FROM scheduling_task_history WHERE task_instance_id=? AND attempt_no=? AND tenant_id <=> ?",Long.class,id,attempt,tenantId);
        if(historyId==null) throw new IllegalStateException("Execution history missing");
        jdbc.update("UPDATE scheduling_handler_execution SET consumed=TRUE WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ?",id,attempt,tenantId);
        Object result=row.get("result_json")==null?null:mapper.readValue(row.get("result_json").toString(),Object.class);
        workers.getObject().completeHandler(instance,historyId,new JobHandler.Observation(phase,(String)row.get("remote_id"),result,(String)row.get("error_code")));
        jdbc.update("UPDATE scheduling_task_instance SET execution_active=FALSE WHERE id=? AND tenant_id <=> ?",id,tenantId);
    }

    private static String hash(String token) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
        catch(java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
