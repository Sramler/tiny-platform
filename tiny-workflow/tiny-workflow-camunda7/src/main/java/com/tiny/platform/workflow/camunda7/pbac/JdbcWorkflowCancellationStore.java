package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.workflow.api.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Immutable command receipts. Engine/request mutation and this receipt belong to the same owning transaction. */
final class JdbcWorkflowCancellationStore {
    record Stored(WorkflowCancellationReceipt receipt,String inputHash,String authorityStamp,long engineRevision,Long beforeRevision,String previousStatus,String reason){}
    record Request(long id,long revision,String status,String processKey,String inputHash,long submittedSubject){}
    private final JdbcTemplate jdbc;private final ZoneId zone;private final Clock clock;
    JdbcWorkflowCancellationStore(DataSource source,ZoneId zone,Clock clock){jdbc=new JdbcTemplate(source);this.zone=zone;this.clock=clock;}
    Optional<Stored> command(UUID id){transaction();return jdbc.query("SELECT * FROM workflow_business_cancellation_receipt WHERE command_id=? FOR UPDATE",(rs,n)->new Stored(new WorkflowCancellationReceipt(UUID.fromString(rs.getString("command_id")),rs.getString("process_instance_id"),rs.getString("process_definition_id"),string(rs.getObject("request_id")),string(rs.getObject("request_after_revision")),Long.toString(rs.getLong("subject_id")),rs.getString("scope_type"),string(rs.getObject("tenant_id")),rs.getString("cause"),rs.getString("resulting_business_status"),rs.getObject("completed_at",LocalDateTime.class).atZone(zone).toInstant()),rs.getString("input_hash"),rs.getString("authority_stamp"),rs.getLong("expected_engine_revision"),rs.getObject("request_before_revision")==null?null:rs.getLong("request_before_revision"),rs.getString("previous_business_status"),rs.getString("reason")),id.toString()).stream().findFirst();}
    Request request(String instance,String definition,WorkflowScopeAuthority.Subject subject,boolean required){
        transaction();var rows=jdbc.queryForList("SELECT id,lock_version,status,process_key,submitted_input_hash,submitted_subject_id,scope_type,tenant_id,process_definition_id FROM workflow_business_request WHERE BINARY process_instance_id=BINARY ? FOR UPDATE",instance);
        if(rows.isEmpty()&&!required)return null;
        if(rows.size()!=1)throw new AccessDeniedException("Exact native business request required");var row=rows.getFirst();
        if(!Objects.equals(row.get("scope_type"),subject.scope().kind().name())||!Objects.equals(number(row.get("tenant_id")),subject.tenant())||!Objects.equals(row.get("process_definition_id"),definition)
                ||!(row.get("submitted_input_hash") instanceof String hash)||!hash.matches("[a-f0-9]{64}"))throw new AccessDeniedException("Cancellation request scope/definition/input differs");
        long revision=((Number)row.get("lock_version")).longValue();if(revision<0)throw new AccessDeniedException("Canonical request revision required");
        long id=((Number)row.get("id")).longValue();
        if(!(row.get("submitted_subject_id") instanceof Number original)||original.longValue()<=0||id<=0
            ||!(row.get("process_key") instanceof String key)||key.isBlank())throw new AccessDeniedException("Original submitted identity and family required");
        String status=String.valueOf(row.get("status"));
        try { com.tiny.platform.infrastructure.workflow.model.WorkflowBusinessRequestStatus.valueOf(status); }
        catch(IllegalArgumentException invalid){throw new AccessDeniedException("Native business status required",invalid);}
        var definitions=jdbc.queryForList("SELECT KEY_,TENANT_ID_ FROM ACT_RE_PROCDEF WHERE BINARY ID_=BINARY ? FOR SHARE",definition);
        if(definitions.size()!=1||!Objects.equals(key,definitions.getFirst().get("KEY_"))||!Objects.equals(subject.engineTenant(),definitions.getFirst().get("TENANT_ID_")))throw new AccessDeniedException("Exact request/deployed family required");
        return new Request(id,revision,status,key,(String)row.get("submitted_input_hash"),original.longValue());
    }
    void update(Request request,String cause,long actor){
        transaction();if(request==null)return;
        String next=cause.equals("APPROVAL_REJECT")?"REJECTED":"CANCELLED";
        if(request.status().equals("COMPLETED")||request.status().equals("CANCELLED")||request.status().equals("PREPARED"))throw new AccessDeniedException("Business request is not cancellable");
        if(cause.equals("APPROVAL_REJECT")&&!request.status().equals("REJECTED"))throw new AccessDeniedException("Owned rejection decision must precede engine termination");
        if(jdbc.update("UPDATE workflow_business_request SET status=?,last_action_by=?,updated_by=?,completed_at=?,lock_version=lock_version+1 WHERE id=? AND lock_version=? AND BINARY status=BINARY ?",next,Long.toString(actor),Long.toString(actor),LocalDateTime.ofInstant(clock.instant(),zone),request.id(),request.revision(),request.status())!=1)throw new AccessDeniedException("Cancellation request CAS failed");
    }
    WorkflowCancellationReceipt insert(UUID command,String instance,String definition,WorkflowScopeAuthority.Subject subject,String cause,long engineRevision,Request request,String stamp,String inputHash,String reason){
        transaction();Instant now=clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);String status=request==null?null:cause.equals("APPROVAL_REJECT")?"REJECTED":"CANCELLED";Long after=request==null?null:Math.addExact(request.revision(),1);
        if(jdbc.update("INSERT INTO workflow_business_cancellation_receipt(command_id,process_instance_id,process_definition_id,request_id,subject_id,scope_type,tenant_id,cause,expected_engine_revision,request_before_revision,request_after_revision,previous_business_status,resulting_business_status,authority_stamp,input_hash,reason,completed_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",command.toString(),instance,definition,request==null?null:request.id(),subject.actor(),subject.scope().kind().name(),subject.tenant(),cause,engineRevision,request==null?null:request.revision(),after,request==null?null:request.status(),status,stamp,inputHash,reason,LocalDateTime.ofInstant(now,zone))!=1)throw new IllegalStateException("Cancellation receipt insert failed");
        return new WorkflowCancellationReceipt(command,instance,definition,request==null?null:Long.toString(request.id()),after==null?null:after.toString(),Long.toString(subject.actor()),subject.scope().kind().name(),subject.tenant()==null?null:subject.tenant().toString(),cause,status,now);
    }
    private static Long number(Object value){return value==null?null:((Number)value).longValue();}
    private static String string(Object value){return value==null?null:value.toString();}
    private static void transaction(){if(!TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly()||!Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ))throw new IllegalStateException("Owning writable RR cancellation transaction required");}
}
