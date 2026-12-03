package com.tiny.platform.workflow.camunda7.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

import com.tiny.platform.workflow.api.WorkflowCancellationAudit;
import com.tiny.platform.workflow.api.WorkflowCancellationReceipt;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.camunda.bpm.engine.RuntimeService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

/** The already-authorized approval callback is the sole owner of this termination command.
 * Its task COMPLETE and family APPROVE source/policy fences stay held through this mutation
 * and commit. No DELETE/MANAGE permission is inferred from the rejecting decision.
 */
final class WorkflowApprovalRejection {
    private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;
    private final JdbcTemplate jdbc;
    private final JdbcWorkflowCancellationStore store;
    private final RuntimeService runtime;
    private final WorkflowCancellationAudit audit;
    WorkflowApprovalRejection(DataSource source,ZoneId zone,Clock clock,RuntimeService runtime,WorkflowCancellationAudit audit,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){
        this.registry=Objects.requireNonNull(registry);
        this.jdbc=new JdbcTemplate(Objects.requireNonNull(source));jdbc.setQueryTimeout(5);
        this.store=new JdbcWorkflowCancellationStore(source,zone,clock);
        this.runtime=Objects.requireNonNull(runtime);this.audit=Objects.requireNonNull(audit);
    }
    WorkflowCancellationReceipt terminate(WorkflowScopeAuthority.Subject subject,String taskId,String definition,String instance,
            String approvedStamp,Runnable requireAuthorizedCallback){
        Objects.requireNonNull(requireAuthorizedCallback).run();
        if(!Objects.equals(subject,WorkflowScopeAuthority.current())||approvedStamp==null||!approvedStamp.matches("[a-f0-9]{64}"))throw new AccessDeniedException("Approval callback identity/evidence changed");
        var rows=jdbc.queryForList("SELECT REV_,TENANT_ID_,PROC_DEF_ID_,SUSPENSION_STATE_,BUSINESS_KEY_ FROM ACT_RU_EXECUTION WHERE BINARY ID_=BINARY ? AND ID_=PROC_INST_ID_ AND PARENT_ID_ IS NULL FOR UPDATE",instance);
        if(rows.size()!=1)throw new AccessDeniedException("Owned rejection requires live exact root");
        var root=rows.getFirst();
        if(!Objects.equals(subject.engineTenant(),root.get("TENANT_ID_"))||!Objects.equals(definition,root.get("PROC_DEF_ID_"))
                ||!(root.get("REV_") instanceof Number revision)||revision.longValue()<0
                ||!(root.get("SUSPENSION_STATE_") instanceof Number state)||state.intValue()!=1)throw new AccessDeniedException("Approval root scope/definition/state differs");
        var tasks=jdbc.queryForList("SELECT PROC_INST_ID_,PROC_DEF_ID_,ASSIGNEE_,TENANT_ID_,SUSPENSION_STATE_ FROM ACT_RU_TASK WHERE BINARY ID_=BINARY ? FOR UPDATE",taskId);
        if(tasks.size()!=1)throw new AccessDeniedException("Owned rejecting task disappeared");
        var task=tasks.getFirst();
        if(!Objects.equals(instance,task.get("PROC_INST_ID_"))||!Objects.equals(definition,task.get("PROC_DEF_ID_"))
                ||!Objects.equals(Long.toString(subject.actor()),task.get("ASSIGNEE_"))||!Objects.equals(subject.engineTenant(),task.get("TENANT_ID_"))
                ||!(task.get("SUSPENSION_STATE_") instanceof Number taskState)||taskState.intValue()!=1)throw new AccessDeniedException("Rejecting task identity/scope changed");
        var request=store.request(instance,definition,subject,true);
        if(subject.tenant()!=null||!Objects.equals(root.get("BUSINESS_KEY_"),"pbac-request:"+request.id())||com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(registry,request.processKey()).isEmpty()||!request.status().equals("REJECTED"))throw new AccessDeniedException("Explicit owned platform business rejection required");
        UUID command=UUID.randomUUID();
        String reason="APPROVAL_REJECT task="+taskId;
        String inputHash=hash(String.join("\n",Long.toString(subject.actor()),subject.scope().kind().name(),definition,instance,taskId,Long.toString(request.id()),Long.toString(request.revision()),request.inputHash(),approvedStamp));
        requireAuthorizedCallback.run();
        runtime.deleteProcessInstance(instance,reason);
        store.update(request,"APPROVAL_REJECT",subject.actor());
        var receipt=store.insert(command,instance,definition,subject,"APPROVAL_REJECT",revision.longValue(),request,approvedStamp,inputHash,reason);
        audit.record(subject.actor(),subject.scope().kind().name(),subject.tenant(),command,instance,"APPROVAL_REJECT",
            "definition="+definition+";task="+taskId+";request="+request.id()+";submittedSubject="+request.submittedSubject()+";revision="+receipt.requestRevision());
        requireAuthorizedCallback.run();
        return receipt;
    }
    private static String hash(String input){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
