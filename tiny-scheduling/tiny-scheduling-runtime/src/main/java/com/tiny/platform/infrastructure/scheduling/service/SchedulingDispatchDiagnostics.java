package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.scheduling.delegation.NativeControlTransition;
import com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure;
import com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceAuthorization;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Technical dispatch diagnostics never change the business state, original authority or occupancy. */
@Service
@ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
public final class SchedulingDispatchDiagnostics {
    public record Attempt(long instanceId,Long tenantId,int attempt,String commandRevision,Long subjectId,
            String delegationId,String inputFingerprint,long diagnosticRevision,String state,String reason,boolean ready) {}
    public record Recovery(String previousReason,long previousRevision,long revision) {}
    record ControlRun(long id,Long tenant,long version,String status,long revision,long stateRevision) {}
    record ControlAttempt(Attempt original,ControlRun run,String nodeCode,String nodeType,String status,
            Long childRun,boolean executionActive,String leaseFingerprint,boolean cleanup,long revision,boolean ready) {}
    private final JdbcTemplate jdbc;
    private final SchedulingInstanceAuthorization authorization;
    private final TransactionTemplate diagnosticTransaction;
    private final TransactionTemplate outsideTransaction;
    public SchedulingDispatchDiagnostics(DataSource source,SchedulingInstanceAuthorization authorization,PlatformTransactionManager manager){
        this.jdbc=new JdbcTemplate(source);this.jdbc.setQueryTimeout(5);this.authorization=authorization;
        diagnosticTransaction=new TransactionTemplate(manager);
        diagnosticTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        diagnosticTransaction.setTimeout(5);
        outsideTransaction=new TransactionTemplate(manager);
        outsideTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }
    /** Suspend residual resources only after commit; an uncommitted caller must keep waiting. */
    void afterCommit(Runnable dispatch){
        if(TransactionSynchronizationManager.isSynchronizationActive()){
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){
                @Override public void afterCommit(){outsideTransaction.executeWithoutResult(status->dispatch.run());}
            });
        }else{
            if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Dispatch must follow business commit");
            dispatch.run();
        }
    }
    private static String fingerprint(){
        return "SHA2(CONCAT(COALESCE(OCTET_LENGTH(CAST(params AS CHAR)),-1),':',COALESCE(CAST(params AS CHAR),''),'|',COALESCE(OCTET_LENGTH(CAST(execution_snapshot AS CHAR)),-1),':',COALESCE(CAST(execution_snapshot AS CHAR),'')),256)";
    }
    public Optional<Attempt> observe(SchedulingTaskInstance instance){return read(instance,false);}
    public boolean lockAndAllow(SchedulingTaskInstance instance){
        transaction();return read(instance,true).filter(Attempt::ready).isPresent();
    }
    private Optional<Attempt> read(SchedulingTaskInstance instance,boolean lock){
        var rows=jdbc.queryForList("SELECT id,tenant_id,attempt_no,command_revision,authorization_subject_id,authorization_delegation_id,dispatch_revision,dispatch_state,dispatch_reason,"+fingerprint()+" input_fingerprint,(status='PENDING' AND execution_active=FALSE AND dispatch_state IN ('READY','RETRY') AND (dispatch_next_at IS NULL OR dispatch_next_at<=NOW(6))) dispatch_ready FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ?"+(lock?" FOR UPDATE":""),instance.getId(),instance.getTenantId());
        if(rows.size()!=1)return Optional.empty();var row=rows.getFirst();
        Long subject=number(row.get("authorization_subject_id"));String delegation=Objects.toString(row.get("authorization_delegation_id"),null);
        if(!Objects.equals(number(row.get("attempt_no")),instance.getAttemptNo()==null?null:instance.getAttemptNo().longValue())
                ||!Objects.equals(subject,instance.getAuthorizationSubjectId())||!Objects.equals(delegation,instance.getAuthorizationDelegationId())
                ||!Objects.equals(Objects.toString(row.get("command_revision")),instance.getCommandRevision()))return Optional.empty();
        return Optional.of(new Attempt(instance.getId(),instance.getTenantId(),instance.getAttemptNo(),instance.getCommandRevision(),subject,delegation,
            Objects.toString(row.get("input_fingerprint")),number(row.get("dispatch_revision")),Objects.toString(row.get("dispatch_state")),Objects.toString(row.get("dispatch_reason"),null),flag(row.get("dispatch_ready"))));
    }
    /** Caller has already returned from the failed REQUIRES_NEW reservation, including rollback. */
    public int failed(Attempt original,RuntimeException failure){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Dispatch diagnostics must follow business rollback");
        String reason=reason(original,failure);boolean blocked=!"DISPATCH_RETRY_REQUIRED".equals(reason);
        return diagnosticTransaction.execute(status->jdbc.update("UPDATE scheduling_task_instance SET dispatch_state=?,dispatch_reason=?,dispatch_revision=dispatch_revision+1,dispatch_attempts=LEAST(dispatch_attempts+1,1000000),dispatch_next_at=CASE WHEN ? THEN NULL ELSE TIMESTAMPADD(SECOND,LEAST(300,POW(2,LEAST(dispatch_attempts+1,9))),NOW(6)) END,dispatch_first_failure_at=COALESCE(dispatch_first_failure_at,NOW(6)),dispatch_last_failure_at=NOW(6) WHERE id=? AND tenant_id <=> ? AND attempt_no=? AND command_revision=? AND authorization_subject_id <=> ? AND BINARY authorization_delegation_id <=> BINARY ? AND "+fingerprint()+"=? AND dispatch_revision=? AND dispatch_state<>'BLOCKED' AND status='PENDING' AND execution_active=FALSE AND NOT EXISTS(SELECT 1 FROM scheduling_handler_execution h WHERE h.instance_id=scheduling_task_instance.id AND h.attempt_no=scheduling_task_instance.attempt_no AND h.tenant_id <=> scheduling_task_instance.tenant_id)",
            blocked?"BLOCKED":"RETRY",reason,blocked,original.instanceId(),original.tenantId(),original.attempt(),original.commandRevision(),original.subjectId(),original.delegationId(),original.inputFingerprint(),original.diagnosticRevision()));
    }
    static String controlCandidate(String i,String r,String d){
        String due="("+i+".dispatch_state IN ('READY','RETRY') AND ("+i+".dispatch_next_at IS NULL OR "+i+".dispatch_next_at<=NOW(6)))";
        String normal="("+r+".status='RUNNING' AND "+i+".status IN ('PENDING','RUNNING') AND ("+i+".node_type<>'TASK' OR ("+i+".status='PENDING' AND "+i+".scheduled_at IS NULL AND "+i+".execution_active=FALSE)) AND "+due+")";
        String childPending="(NOT EXISTS(SELECT 1 FROM scheduling_chain_run child WHERE child.id="+i+".child_run_id AND child.tenant_id <=> "+i+".tenant_id AND child.status IN ('SUCCESS','FAILED','PARTIAL_FAILED','CANCELLED')) OR EXISTS(SELECT 1 FROM scheduling_task_instance child_instance WHERE child_instance.chain_run_id="+i+".child_run_id AND child_instance.tenant_id <=> "+i+".tenant_id AND (child_instance.execution_active=TRUE OR child_instance.status IN ('PENDING','RESERVED','RUNNING','PAUSED'))))";
        String cleanup="("+r+".status IN ('CANCELLED','FAILED','PARTIAL_FAILED','SUCCESS') AND "+i+".node_type='SUBCHAIN' AND "+i+".child_run_id IS NOT NULL AND ("+i+".status IN ('PENDING','RUNNING') OR ("+i+".status='CANCELLED' AND ("+childPending+" OR "+d+".instance_id IS NOT NULL))) AND ("+d+".instance_id IS NULL OR ("+d+".parent_run_id="+r+".id AND "+d+".tenant_id <=> "+i+".tenant_id AND CAST("+d+".parent_status AS BINARY)=CAST("+r+".status AS BINARY) AND "+d+".child_run_id="+i+".child_run_id AND "+d+".state IN ('READY','RETRY') AND ("+d+".next_at IS NULL OR "+d+".next_at<=NOW(6)))))";
        return "("+normal+" OR "+cleanup+")";
    }
    static String cleanupJoin(String i,String r,String d){return " LEFT JOIN scheduling_control_cleanup_diagnostic "+d+" ON "+d+".instance_id="+i+".id AND "+d+".parent_state_revision="+r+".control_state_revision ";}
    Optional<ControlAttempt> lockControl(SchedulingTaskInstance instance,ControlRun run){
        transaction();
        var rows=jdbc.queryForList("SELECT id,tenant_id,attempt_no,command_revision,authorization_subject_id,authorization_delegation_id,dispatch_revision,dispatch_state,dispatch_reason,chain_run_id,chain_version_id,node_code,node_type,status,child_run_id,execution_active,"+fingerprint()+" input_fingerprint,(dispatch_state IN ('READY','RETRY') AND (dispatch_next_at IS NULL OR dispatch_next_at<=NOW(6))) diagnostic_ready FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ? FOR UPDATE",instance.getId(),run.tenant());
        if(rows.size()!=1)return Optional.empty();var row=rows.getFirst();
        if(!Objects.equals(number(row.get("chain_run_id")),run.id())||!Objects.equals(number(row.get("chain_version_id")),run.version())
                ||!Objects.equals(number(row.get("attempt_no")),instance.getAttemptNo().longValue())||!Objects.equals(Objects.toString(row.get("command_revision")),instance.getCommandRevision())
                ||!Objects.equals(number(row.get("authorization_subject_id")),instance.getAuthorizationSubjectId())||!Objects.equals(row.get("authorization_delegation_id"),instance.getAuthorizationDelegationId())
                ||!Objects.equals(row.get("node_code"),instance.getNodeCode())||!Objects.equals(row.get("node_type"),instance.getNodeType())
                ||!Objects.equals(row.get("status"),instance.getStatus())||!Objects.equals(number(row.get("child_run_id")),instance.getChildRunId())
                ||flag(row.get("execution_active"))!=instance.isExecutionActive())return Optional.empty();
        var base=new Attempt(instance.getId(),run.tenant(),instance.getAttemptNo(),instance.getCommandRevision(),instance.getAuthorizationSubjectId(),instance.getAuthorizationDelegationId(),Objects.toString(row.get("input_fingerprint")),number(row.get("dispatch_revision")),Objects.toString(row.get("dispatch_state")),Objects.toString(row.get("dispatch_reason"),null),flag(row.get("diagnostic_ready")));
        boolean cleanup=Set.of("CANCELLED","FAILED","PARTIAL_FAILED","SUCCESS").contains(run.status())&&"SUBCHAIN".equals(instance.getNodeType())&&instance.getChildRunId()!=null&&Set.of("PENDING","RUNNING","CANCELLED").contains(instance.getStatus());
        boolean eligible=cleanup||"RUNNING".equals(run.status())&&Set.of("PENDING","RUNNING").contains(instance.getStatus())
                &&(!"TASK".equals(instance.getNodeType())||"PENDING".equals(instance.getStatus())&&instance.getScheduledAt()==null&&!instance.isExecutionActive());
        if(!eligible)return Optional.empty();
        var diagnostic=cleanup?cleanupRow(instance.getId(),run.stateRevision()):Optional.<Map<String,Object>>empty();
        if(cleanup&&"CANCELLED".equals(instance.getStatus())&&diagnostic.isEmpty()&&!childPending(instance.getChildRunId(),run.tenant()))return Optional.empty();
        boolean ready=cleanup?diagnostic.map(d->cleanupMatches(d,run,instance.getChildRunId())&&flag(d.get("ready"))).orElse(true):base.ready();
        long revision=cleanup?diagnostic.map(d->number(d.get("revision"))).orElse(0L):base.diagnosticRevision();
        return Optional.of(new ControlAttempt(base,run,instance.getNodeCode(),instance.getNodeType(),instance.getStatus(),instance.getChildRunId(),instance.isExecutionActive(),leaseFingerprint(instance.getId()),cleanup,revision,ready));
    }
    private Optional<Map<String,Object>> cleanupRow(long id,long generation){
        return jdbc.queryForList("SELECT parent_run_id,tenant_id,parent_status,child_run_id,state,revision,(state IN ('READY','RETRY') AND (next_at IS NULL OR next_at<=NOW(6))) ready FROM scheduling_control_cleanup_diagnostic WHERE instance_id=? AND parent_state_revision=? FOR UPDATE",id,generation).stream().findFirst();
    }
    private static boolean cleanupMatches(Map<String,Object> row,ControlRun run,Long child){return Objects.equals(number(row.get("parent_run_id")),run.id())&&Objects.equals(number(row.get("tenant_id")),run.tenant())&&Objects.equals(row.get("parent_status"),run.status())&&Objects.equals(number(row.get("child_run_id")),child);}
    private String leaseFingerprint(long id){
        var values=jdbc.queryForList("SELECT SHA2(CAST(JSON_ARRAY(instance_id,delegation_id,workload_principal,worker_id,epoch,valid_until_micros,input_hash) AS CHAR),256) fingerprint FROM scheduling_execution_lease WHERE instance_id=? FOR UPDATE",id);
        return values.isEmpty()?"ABSENT":Objects.toString(values.getFirst().get("fingerprint"));
    }
    boolean childPending(long child,Long tenant){
        transaction();var runs=jdbc.queryForList("SELECT status FROM scheduling_chain_run WHERE id=? AND tenant_id <=> ? FOR UPDATE",child,tenant);
        // An absent linked run cannot establish a terminal child result.
        if(runs.size()!=1||!Set.of("SUCCESS","FAILED","PARTIAL_FAILED","CANCELLED").contains(Objects.toString(runs.getFirst().get("status"),"")))return true;
        return !jdbc.queryForList("SELECT id FROM scheduling_task_instance WHERE chain_run_id=? AND tenant_id <=> ? AND (execution_active=TRUE OR status IN ('PENDING','RESERVED','RUNNING','PAUSED')) ORDER BY id FOR SHARE",child,tenant).isEmpty();
    }
    int failedControl(ControlAttempt original,RuntimeException failure){
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Control diagnostics must follow full business rollback");
        return diagnosticTransaction.execute(status->{
            var run=original.run();var base=original.original();
            var runs=jdbc.queryForList("SELECT status,lock_version,control_state_revision,chain_version_id FROM scheduling_chain_run WHERE id=? AND tenant_id <=> ? FOR UPDATE",run.id(),run.tenant());
            if(runs.size()!=1||!Objects.equals(runs.getFirst().get("status"),run.status())||number(runs.getFirst().get("lock_version"))!=run.revision()||number(runs.getFirst().get("control_state_revision"))!=run.stateRevision()||number(runs.getFirst().get("chain_version_id"))!=run.version())return 0;
            var rows=jdbc.queryForList("SELECT id FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ? AND attempt_no=? AND command_revision=? AND authorization_subject_id <=> ? AND BINARY authorization_delegation_id <=> BINARY ? AND "+fingerprint()+"=? AND chain_run_id=? AND chain_version_id=? AND node_code=? AND node_type=? AND status=? AND child_run_id <=> ? AND execution_active=? AND dispatch_revision=? FOR UPDATE",base.instanceId(),base.tenantId(),base.attempt(),base.commandRevision(),base.subjectId(),base.delegationId(),base.inputFingerprint(),run.id(),run.version(),original.nodeCode(),original.nodeType(),original.status(),original.childRun(),original.executionActive(),base.diagnosticRevision());
            if(rows.size()!=1||!Objects.equals(leaseFingerprint(base.instanceId()),original.leaseFingerprint()))return 0;
            if(!jdbc.queryForList("SELECT id FROM scheduling_handler_execution WHERE instance_id=? AND attempt_no=? AND tenant_id <=> ? FOR UPDATE",base.instanceId(),base.attempt(),base.tenantId()).isEmpty())return 0;
            String reason=reason(base,failure);boolean blocked=!"DISPATCH_RETRY_REQUIRED".equals(reason);
            if(original.cleanup()){
                var existing=cleanupRow(base.instanceId(),run.stateRevision());
                if(existing.isPresent()&&(!cleanupMatches(existing.get(),run,original.childRun())||number(existing.get().get("revision"))!=original.revision()||Set.of("BLOCKED","DONE").contains(existing.get().get("state"))))return 0;
                insertCleanup(original);
                return jdbc.update("UPDATE scheduling_control_cleanup_diagnostic SET state=?,reason=?,revision=revision+1,attempts=LEAST(attempts+1,1000000),next_at=CASE WHEN ? THEN NULL ELSE TIMESTAMPADD(SECOND,LEAST(300,POW(2,LEAST(attempts+1,9))),NOW(6)) END,first_failure_at=COALESCE(first_failure_at,NOW(6)),last_failure_at=NOW(6) WHERE instance_id=? AND parent_state_revision=? AND revision=? AND state IN ('READY','RETRY')",blocked?"BLOCKED":"RETRY",reason,blocked,base.instanceId(),run.stateRevision(),original.revision());
            }
            // A technical failure must not move the SUBCHAIN waiting/timeout clock.
            return jdbc.update("UPDATE scheduling_task_instance SET updated_at=updated_at,dispatch_state=?,dispatch_reason=?,dispatch_revision=dispatch_revision+1,dispatch_attempts=LEAST(dispatch_attempts+1,1000000),dispatch_next_at=CASE WHEN ? THEN NULL ELSE TIMESTAMPADD(SECOND,LEAST(300,POW(2,LEAST(dispatch_attempts+1,9))),NOW(6)) END,dispatch_first_failure_at=COALESCE(dispatch_first_failure_at,NOW(6)),dispatch_last_failure_at=NOW(6) WHERE id=? AND tenant_id <=> ? AND command_revision=? AND dispatch_revision=? AND dispatch_state IN ('READY','RETRY')",blocked?"BLOCKED":"RETRY",reason,blocked,base.instanceId(),base.tenantId(),base.commandRevision(),base.diagnosticRevision());
        });
    }
    private void insertCleanup(ControlAttempt original){var run=original.run();jdbc.update("INSERT IGNORE INTO scheduling_control_cleanup_diagnostic(instance_id,parent_state_revision,parent_run_id,tenant_id,parent_status,child_run_id) VALUES(?,?,?,?,?,?)",original.original().instanceId(),run.stateRevision(),run.id(),run.tenant(),run.status(),original.childRun());}
    void completedCleanup(ControlAttempt original){
        transaction();if(!original.cleanup())throw new IllegalArgumentException("Cleanup phase required");
        insertCleanup(original);
        if(jdbc.update("UPDATE scheduling_control_cleanup_diagnostic SET state='DONE',reason=NULL,next_at=NULL,revision=revision+1 WHERE instance_id=? AND parent_state_revision=? AND revision=? AND state IN ('READY','RETRY')",original.original().instanceId(),original.run().stateRevision(),original.revision())!=1)throw new IllegalStateException("Cleanup diagnostic changed during protected completion");
    }
    static String reason(Attempt original,RuntimeException failure){
        if(failure instanceof SchedulingAuthorizationFailure denied
                &&(denied.lease()==null||denied.lease().instanceId()==original.instanceId()&&Objects.equals(denied.lease().delegationId().toString(),original.delegationId())))return denied.reason().name();
        if(failure instanceof DelegationAuthority.OriginalDelegationExpired expired&&Objects.equals(original.delegationId(),expired.delegationId().toString()))return "ORIGINAL_DELEGATION_EXPIRED";
        if(failure instanceof DelegationAuthority.OriginalDelegationUnavailable unavailable&&Objects.equals(original.delegationId(),unavailable.delegationId().toString()))
            return "ORIGINAL_DELEGATION_"+(unavailable.reason()==DelegationAuthority.OriginalDelegationUnavailable.Reason.NOT_FOUND?"NOT_FOUND":"BINDING_CHANGED");
        return "DISPATCH_RETRY_REQUIRED";
    }
    /** Only the existing authenticated node-trigger command may resume the SAME still-valid execution. */
    public Optional<Recovery> recoverNodeTrigger(SchedulingTaskInstance instance){
        transaction();NativeControlTransition.requireAuthorized("node-trigger",instance.getChainRunId());
        var original=read(instance,true).orElseThrow(()->new org.springframework.security.access.AccessDeniedException("Dispatch attempt changed"));
        // No capture, derivation or renewal: an expired/revoked original requires a new explicit execution.
        requireOriginalForNodeTrigger(instance,DelegationAuthority.Stage.DISPATCH);
        if("READY".equals(original.state()))return Optional.empty();
        int changed=jdbc.update("UPDATE scheduling_task_instance SET dispatch_state='READY',dispatch_reason=NULL,dispatch_next_at=NULL,dispatch_revision=dispatch_revision+1 WHERE id=? AND tenant_id <=> ? AND attempt_no=? AND command_revision=? AND dispatch_revision=? AND dispatch_state IN ('RETRY','BLOCKED') AND status='PENDING' AND execution_active=FALSE AND NOT EXISTS(SELECT 1 FROM scheduling_handler_execution h WHERE h.instance_id=scheduling_task_instance.id AND h.attempt_no=scheduling_task_instance.attempt_no AND h.tenant_id <=> scheduling_task_instance.tenant_id)",original.instanceId(),original.tenantId(),original.attempt(),original.commandRevision(),original.diagnosticRevision());
        if(changed!=1)throw new org.springframework.security.access.AccessDeniedException("Blocked dispatch is not a resumable pending attempt");
        requireOriginalForNodeTrigger(instance,DelegationAuthority.Stage.FINAL_COMMIT);
        return Optional.of(new Recovery(original.reason(),original.diagnosticRevision(),original.diagnosticRevision()+1));
    }
    private void requireOriginalForNodeTrigger(SchedulingTaskInstance instance,DelegationAuthority.Stage stage){
        try{authorization.authorize(instance,stage);}
        catch(DelegationAuthority.OriginalDelegationExpired | DelegationAuthority.OriginalDelegationUnavailable unavailable){
            throw new org.springframework.security.access.AccessDeniedException("原执行委托已失效或不可用，不能恢复此尝试；请通过现有新派发命令创建新执行",unavailable);
        }
    }
    private static void transaction(){if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Dispatch check requires the business transaction");}
    private static Long number(Object value){return value==null?null:((Number)value).longValue();}
    private static boolean flag(Object value){return Boolean.TRUE.equals(value)||value instanceof Number number&&number.intValue()==1;}
}
