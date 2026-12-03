package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions;
import com.tiny.platform.authorization.contracts.SchedulingOperationContracts;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;

/** Discards an unaccepted result, never its original observation or physical execution occupancy. */
@Service
public class HandlerResultDispositionService {
    public static final String MODE="DISCARD_AND_ISOLATE";
    public record Request(UUID commandId, String action, String resultDisposition, String expectedVersion,
                          String reason, String expectedAttempt, String expectedExecutionEpoch,
                          String expectedReconcileRevision, String expectedResultDigest) {
        public Request {
            Objects.requireNonNull(commandId);
            if (!SchedulingOperationContracts.DISCARD_RESULT_COMMAND.equals(action) || !MODE.equals(resultDisposition)
                    || reason==null || reason.isBlank() || reason.length()>512
                    || expectedResultDigest==null || !expectedResultDigest.matches("[a-f0-9]{64}"))
                throw new IllegalArgumentException("Complete result disposition intent required");
            number(expectedVersion,true);number(expectedAttempt,false);number(expectedExecutionEpoch,false);
            number(expectedReconcileRevision,true);
        }
    }
    public record PendingResult(boolean eligible, String resultDigest, String reconcileRevision,
                                String disposition, String receiptId, boolean occupancyRetained, String requiredAction) {}
    private record Authority(List<PolicyModel.Grant> grants, Instant observed, Instant until) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence platformSources;
    private final JdbcTenantRoleGrantFence tenantSources;
    private final AuthenticationFreshnessPolicy freshness;
    private final AuthorizationAuditService audit;
    private final ObjectMapper json;
    private final Clock clock=Clock.systemUTC();

    public HandlerResultDispositionService(DataSource source, PlatformTransactionManager manager,
            JdbcPolicyReleaseStore releases, OperationRegistry registry, AuthenticationFreshnessPolicy freshness,
            AuthorizationAuditService audit, ObjectMapper json, @Value("${tiny.pbac.stored-time-zone}") String zone) {
        this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);
        this.tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setTimeout(10);
        this.releases=releases;this.registry=registry;this.freshness=freshness;this.audit=audit;this.json=json;
        platformSources=new JdbcPlatformRoleGrantFence(source,ZoneId.of(zone),clock);
        tenantSources=new JdbcTenantRoleGrantFence(source,ZoneId.of(zone),clock);
    }

    /** Read-only overlay after the log/object PEP; physical control remains independently disabled. */
    public HandlerControlService.Status status(long instance,Long tenant,HandlerControlService.Status physical) {
        Objects.requireNonNull(physical);
        var executions=jdbc.queryForList("""
            SELECT h.attempt_no,h.execution_epoch,h.phase,h.local_exited,h.consumed,
              h.reconcile_state,h.reconcile_reason,h.reconcile_attempts,h.reconcile_next_at,
              h.reconcile_first_failure_at,h.reconcile_last_failure_at,h.reconcile_revision,
              h.authorization_lease IS NOT NULL has_authorization_lease,h.input_digest IS NOT NULL has_input_digest
            FROM scheduling_handler_execution h WHERE h.instance_id=? AND h.tenant_id <=> ?
            ORDER BY h.attempt_no DESC LIMIT 1
            """,instance,tenant);
        if(executions.isEmpty())return physical;
        var execution=executions.getFirst();
        var controls=jdbc.queryForList("SELECT id,phase FROM scheduling_handler_control WHERE instance_id=? AND tenant_id <=> ? AND attempt_no=? ORDER BY id DESC LIMIT 1",instance,tenant,execution.get("attempt_no"));
        var latest=controls.isEmpty()?Map.<String,Object>of():controls.getFirst();
        var reconciliation=new HandlerControlService.Reconciliation(Objects.toString(execution.get("reconcile_state"),"READY"),Objects.toString(execution.get("reconcile_reason"),null),
            execution.get("reconcile_attempts") instanceof Number count?count.intValue():0,Objects.toString(execution.get("reconcile_next_at"),null),Objects.toString(execution.get("reconcile_first_failure_at"),null),Objects.toString(execution.get("reconcile_last_failure_at"),null));
        return new HandlerControlService.Status(physical.enabled(),physical.supported(),latest.isEmpty()?"0":latest.get("id").toString(),Objects.toString(latest.get("phase"),"NONE"),
            execution.get("execution_epoch").toString(),((Number)execution.get("attempt_no")).intValue(),execution.get("phase").toString(),flag(execution,"local_exited"),
            physical.capabilities(),physical.allowedActions(),physical.blockedReason(),reconciliation,status(instance,tenant,execution));
    }

    /** Called only after the existing log/object read PEP. No callback credentials or result body are returned. */
    public PendingResult status(long instance,Long tenant,Map<String,Object> execution) {
        var receipts=jdbc.queryForList("SELECT control_id FROM scheduling_handler_result_disposition FORCE INDEX (uk_handler_result_disposition) WHERE scope_id=? AND instance_id=? AND tenant_id <=> ? AND attempt_no=? AND execution_epoch=?",
                tenant==null?0L:tenant,instance,tenant,execution.get("attempt_no"),execution.get("execution_epoch"));
        String digest=jdbc.queryForObject("SELECT SHA2(COALESCE(CAST(result_json AS CHAR),'null'),256) FROM scheduling_handler_execution WHERE instance_id=? AND tenant_id <=> ? AND attempt_no=? AND execution_epoch=?",
                String.class,instance,tenant,execution.get("attempt_no"),execution.get("execution_epoch"));
        boolean eligible=receipts.isEmpty() && !flag(execution,"consumed") && flag(execution,"local_exited")
                && Set.of("SUCCESS","FAILED","CANCELLED").contains(execution.get("phase"))
                && (flag(execution,"has_authorization_lease") || execution.get("authorization_lease")!=null)
                && (flag(execution,"has_input_digest") || execution.get("input_digest")!=null);
        boolean retained=Boolean.TRUE.equals(jdbc.queryForObject("SELECT execution_active FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ?",Boolean.class,instance,tenant));
        return new PendingResult(eligible && retained,digest,Objects.toString(execution.get("reconcile_revision"),"0"),
                receipts.isEmpty()?null:MODE,receipts.isEmpty()?null:receipts.getFirst().get("control_id").toString(),retained,
                registry.requireExecutionPoint(SchedulingOperationContracts.discardResultExecutionPoint(tenant==null)).action());
    }

    public void discard(long instance,Long tenant,Request request) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Result disposition owns its transaction");
        // HTTP admission binds the configured verification gate; internal callers must retain it too.
        TrustedRiskFactsPip.requireBound();
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        boolean platform=tenant==null;
        if(auth==null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken || actor==null || actor<=0
                || !Objects.equals(tenant,TenantContext.getActiveTenantId())
                || !Objects.equals(TenantContext.getActiveScopeType(),platform?"PLATFORM":"TENANT")
                || !Objects.equals(TenantContext.getActiveScopeId(),tenant)
                || !Objects.equals(ActiveTenantResponseSupport.resolveActiveTenantId(auth),tenant))
            throw new AccessDeniedException("Stable result-disposition actor and exact scope required");
        String point=SchedulingOperationContracts.discardResultExecutionPoint(platform);
        var operation=registry.requireExecutionPoint(point);
        var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":tenant.toString());
        String requestDigest=hash(json.writeValueAsString(List.of(instance,platform?"platform":tenant.toString(),actor,request)));
        try {
            tx.executeWithoutResult(transaction->{
                // Same object-first lock order as handler callback/recovery and existing physical control.
                var row=lock(instance,tenant);
                var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
                Function<Authority,Void> work=authority->{
                    var duplicates=jdbc.queryForList("SELECT c.id,c.action control_action,c.phase control_phase,c.target_state control_target,d.request_digest,d.receipt_document,d.receipt_sha256 FROM scheduling_handler_control c FORCE INDEX (uk_handler_control_command) LEFT JOIN scheduling_handler_result_disposition d ON d.control_id=c.id WHERE c.scope_id=? AND c.tenant_id <=> ? AND c.command_id=? FOR UPDATE",tenant==null?0L:tenant,tenant,request.commandId().toString());
                    long control;
                    boolean replay=!duplicates.isEmpty();
                    if(replay){
                        var duplicate=duplicates.getFirst();
                        if(!SchedulingOperationContracts.DISCARD_RESULT_COMMAND.equals(duplicate.get("control_action")) || !"RESULT_DISCARDED".equals(duplicate.get("control_phase")) || !"RESULT_DISCARDED_ISOLATED".equals(duplicate.get("control_target")) || !requestDigest.equals(duplicate.get("request_digest")) || duplicate.get("receipt_document")==null
                                || !hash(document(duplicate.get("receipt_document"))).equals(duplicate.get("receipt_sha256")))
                            throw SchedulingExceptions.conflict("处置幂等标识已被使用或回执不完整");
                        requireReplay(row,json.readTree(document(duplicate.get("receipt_document"))),request);
                        control=longValue(duplicate,"id");
                    } else {
                        requireExpected(row,request);
                        Long version=jdbc.queryForObject("SELECT COALESCE(MAX(id),0) FROM scheduling_handler_control WHERE instance_id=? AND tenant_id <=> ? AND attempt_no=?",Long.class,instance,tenant,row.get("attempt_no"));
                        if(version==null || version!=number(request.expectedVersion(),true))throw SchedulingExceptions.conflict("控制状态已变化，请刷新");
                        jdbc.update("INSERT INTO scheduling_handler_control(tenant_id,command_id,instance_id,attempt_no,execution_epoch,expected_version,action,phase,reason,actor,deadline,subject_id,original_state,target_state,input_binding_hash) VALUES(?,?,?,?,?,?,'DISCARD_RESULT','DRAFT',?,?,?,?,?,'RESULT_DISCARDED_ISOLATED',?)",
                                tenant,request.commandId().toString(),instance,row.get("attempt_no"),row.get("execution_epoch"),version,request.reason(),actor.toString(),java.sql.Timestamp.from(clock.instant()),actor,row.get("phase"),hash(snapshot(row)));
                        control=jdbc.queryForObject("SELECT id FROM scheduling_handler_control FORCE INDEX (uk_handler_control_command) WHERE scope_id=? AND tenant_id <=> ? AND command_id=?",Long.class,tenant==null?0L:tenant,tenant,request.commandId().toString());
                    }
                    final long command=control;
                    Runnable authorize=()->authorize(actor,scope,point,operation,authority,bundle,command,row);
                    authorize.run();
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){authorize.run();}});
                    if(replay)return null; // Current sources/PDP are required even for an immutable completed command.
                    if(!jdbc.queryForList("SELECT control_id FROM scheduling_handler_result_disposition FORCE INDEX (uk_handler_result_disposition) WHERE scope_id=? AND instance_id=? AND tenant_id <=> ? AND attempt_no=? AND execution_epoch=? FOR UPDATE",tenant==null?0L:tenant,instance,tenant,row.get("attempt_no"),row.get("execution_epoch")).isEmpty())
                        throw SchedulingExceptions.conflict("该结果已有正式处置回执");
                    var receipt=new LinkedHashMap<String,Object>();
                    receipt.put("commandId",request.commandId().toString());receipt.put("controlId",Long.toString(command));
                    receipt.put("actor",actor.toString());receipt.put("scope",scope);receipt.put("action",operation.action());
                    receipt.put("decision",MODE);receipt.put("reason",request.reason());receipt.put("physicalExitConfirmed",false);
                    receipt.put("occupancyReleased",false);receipt.put("original",json.readTree(snapshot(row)));
                    receipt.put("request",request);receipt.put("requestDigest",requestDigest);receipt.put("policyEpoch",bundle.epoch());receipt.put("at",clock.instant().toString());
                    String document=json.writeValueAsString(receipt);
                    jdbc.update("INSERT INTO scheduling_handler_result_disposition(control_id,tenant_id,instance_id,attempt_no,execution_epoch,request_digest,result_digest,receipt_document,receipt_sha256) VALUES(?,?,?,?,?,?,?,?,?)",
                            command,tenant,instance,row.get("attempt_no"),row.get("execution_epoch"),requestDigest,row.get("result_digest"),document,hash(document));
                    int changed=jdbc.update("""
                        UPDATE scheduling_handler_execution h SET reconcile_state='BLOCKED',reconcile_reason='RESULT_DISCARDED_OCCUPANCY_RETAINED',reconcile_next_at=NULL,reconcile_revision=reconcile_revision+1
                        WHERE h.instance_id=? AND h.tenant_id <=> ? AND h.attempt_no=? AND h.execution_epoch=? AND h.reconcile_revision=?
                          AND h.consumed=FALSE AND h.local_exited=TRUE AND h.phase=? AND BINARY h.input_digest=BINARY ?
                          AND SHA2(COALESCE(CAST(h.result_json AS CHAR),'null'),256)=?
                          AND SHA2(COALESCE(CAST(h.authorization_lease AS CHAR),'null'),256)=?
                          AND SHA2(COALESCE(h.callback_hash,''),256)=?
                          AND EXISTS(SELECT 1 FROM scheduling_task_instance i WHERE i.id=h.instance_id AND i.tenant_id <=> h.tenant_id
                            AND i.attempt_no=h.attempt_no AND i.authorization_delegation_id=? AND i.execution_active=TRUE AND i.status=?)
                          AND EXISTS(SELECT 1 FROM scheduling_execution_lease l WHERE l.instance_id=h.instance_id AND l.delegation_id=? AND l.worker_id=? AND l.epoch=? AND l.input_hash=? AND l.workload_principal=? AND l.valid_until_micros=?)
                        """,instance,tenant,row.get("attempt_no"),row.get("execution_epoch"),row.get("reconcile_revision"),row.get("phase"),row.get("input_digest"),row.get("result_digest"),row.get("lease_digest"),row.get("callback_digest"),row.get("original_execution_id"),row.get("instance_status"),row.get("lease_delegation_id"),row.get("lease_worker_id"),row.get("lease_epoch"),row.get("lease_input_hash"),row.get("lease_workload"),row.get("lease_until"));
                    if(changed!=1)throw SchedulingExceptions.conflict("原结果或执行代次已变化，处置未保存");
                    if(jdbc.update("UPDATE scheduling_handler_control SET phase='RESULT_DISCARDED' WHERE id=? AND tenant_id <=> ? AND phase='DRAFT'",command,tenant)!=1)
                        throw SchedulingExceptions.conflict("处置命令状态已变化");
                    jdbc.update("INSERT INTO scheduling_execution_log(tenant_id,instance_id,attempt_no,event_code,message) VALUES(?,?,?,'RESULT_DISCARDED',?)",tenant,instance,row.get("attempt_no"),"处置回执="+command+"；原结果未被接受，物理退出未确认，执行占用保留");
                    // The immutable receipt and execution log are committed atomically with this administrative decision.
                    return null;
                };
                if(platform)platformSources.execute(actor,operation.action(),s->work.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,operation.resourceType(),g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),g.conditionDocument(),g.authorizationDocument())).toList(),s.observedAt(),s.validUntil())));
                else tenantSources.execute(actor,tenant,operation.action(),s->work.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,operation.resourceType(),g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),g.conditionDocument(),g.authorizationDocument())).toList(),s.observedAt(),s.validUntil())));
            });
        } catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected failure){throw new AccessDeniedException("Current independent result-disposition source required",failure);}
    }

    private Map<String,Object> lock(long instance,Long tenant) {
        var sizes=jdbc.queryForList("SELECT COALESCE(OCTET_LENGTH(result_json),0)+COALESCE(OCTET_LENGTH(authorization_lease),0) bytes FROM scheduling_handler_execution WHERE instance_id=? AND tenant_id <=> ? ORDER BY attempt_no DESC LIMIT 1 FOR UPDATE",instance,tenant);
        if(sizes.size()!=1 || longValue(sizes.getFirst(),"bytes")>262144)throw new AccessDeniedException("Exact bounded handler result required");
        var rows=jdbc.queryForList("""
            SELECT h.*,i.task_id,i.chain_id,i.chain_run_id,i.authorization_subject_id execution_subject_id,
              i.authorization_delegation_id original_execution_id,i.status instance_status,i.execution_active,
              l.delegation_id lease_delegation_id,l.worker_id lease_worker_id,l.epoch lease_epoch,l.input_hash lease_input_hash,l.workload_principal lease_workload,l.valid_until_micros lease_until,
              SHA2(COALESCE(CAST(h.result_json AS CHAR),'null'),256) result_digest,
              SHA2(COALESCE(CAST(h.authorization_lease AS CHAR),'null'),256) lease_digest,
              SHA2(COALESCE(h.callback_hash,''),256) callback_digest
            FROM scheduling_handler_execution h JOIN scheduling_task_instance i ON i.id=h.instance_id AND i.tenant_id <=> h.tenant_id AND i.attempt_no=h.attempt_no
            JOIN scheduling_execution_lease l ON l.instance_id=i.id AND l.delegation_id=i.authorization_delegation_id
            WHERE h.instance_id=? AND h.tenant_id <=> ? ORDER BY h.attempt_no DESC LIMIT 1 FOR UPDATE
            """,instance,tenant);
        if(rows.size()!=1)throw new AccessDeniedException("Exact original result, instance and lease required");
        return rows.getFirst();
    }
    static void requireExpected(Map<String,Object> row,Request request){
        if(longValue(row,"attempt_no")!=number(request.expectedAttempt(),false)
                || longValue(row,"execution_epoch")!=number(request.expectedExecutionEpoch(),false)
                || longValue(row,"reconcile_revision")!=number(request.expectedReconcileRevision(),true)
                || !request.expectedResultDigest().equals(row.get("result_digest")))throw SchedulingExceptions.conflict("结果快照已变化，请刷新后重新确认");
        if(flag(row,"consumed") || !flag(row,"local_exited") || !flag(row,"execution_active")
                || !Set.of("SUCCESS","FAILED","CANCELLED").contains(row.get("phase"))
                || row.get("authorization_lease")==null || row.get("input_digest")==null || row.get("original_execution_id")==null)
            throw SchedulingExceptions.conflict("只有尚未接受的终态结果可以放弃；占用仍须保留");
    }
    static void requireReplay(Map<String,Object> row,tools.jackson.databind.JsonNode receipt,Request request){
        var original=receipt.path("original");
        // Nullable native columns only (handler remote reference and instance task/chain references).
        var nullable=Set.of("remote_id","task_id","chain_id","chain_run_id");
        if(!original.isObject())throw SchedulingExceptions.conflict("原处置对象已变化，不能复用旧回执");
        for(String field:List.of("instance_id","attempt_no","execution_epoch","handler_id","remote_id","task_id","chain_id","chain_run_id","execution_subject_id","phase","result_digest","lease_digest","callback_digest","input_digest","original_execution_id","lease_delegation_id","lease_worker_id","lease_epoch","lease_input_hash","lease_workload","lease_until","instance_status","execution_active","consumed","local_exited")){
            // The application mapper omits null map values. Absence represents only a null value,
            // never a wildcard: a new non-null object/lease fact must still reject this receipt.
            var stored=original.path(field);
            boolean absent=stored.isMissingNode()||stored.isNull();
            if(absent&&!nullable.contains(field) || !absent&&!stored.isValueNode()
                    || !Objects.equals(absent?null:stored.asText(),Objects.toString(row.get(field),null)))throw SchedulingExceptions.conflict("原处置对象已变化，不能复用旧回执");
        }
        if(longValue(row,"attempt_no")!=number(request.expectedAttempt(),false) || longValue(row,"execution_epoch")!=number(request.expectedExecutionEpoch(),false)
                || longValue(row,"reconcile_revision")!=number(request.expectedReconcileRevision(),true)+1
                || !"RESULT_DISCARDED_OCCUPANCY_RETAINED".equals(row.get("reconcile_reason")) || !"BLOCKED".equals(row.get("reconcile_state")))
            throw SchedulingExceptions.conflict("原处置围栏已变化");
    }
    private void authorize(long actor,PolicyModel.Scope scope,String point,OperationRegistry.Operation operation,Authority authority,PolicyBundle bundle,long command,Map<String,Object> row){
        var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Text(Long.toString(actor)));
        Map.of("instanceId","instance_id","taskId","task_id","chainId","chain_id","runId","chain_run_id","createdBy","execution_subject_id","attemptNo","attempt_no","executionEpoch","execution_epoch","handlerId","handler_id").forEach((key,column)->{if(row.get(column)!=null)facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Text(row.get(column).toString()));});
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),new PolicyModel.Text(Long.toString(command)));
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision"),new PolicyModel.Text("0"));
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"currentState"),new PolicyModel.Text(row.get("phase").toString()));
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedState"),new PolicyModel.Text("RESULT_DISCARDED_ISOLATED"));
        if(scope.kind()==PolicyModel.ScopeKind.TENANT)facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId"),new PolicyModel.Text(scope.id()));
        var now=clock.instant();var proof=RecentAuthenticationFacts.evaluate(SecurityContextHolder.getContext().getAuthentication(),MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,freshness.sensitiveTotp());
        var recent=new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp");facts.put(recent,new PolicyModel.Text(proof.state().name()));
        var request=new PolicyModel.Request(Long.toString(actor),scope,scope,operation.action(),operation.resourceType(),true,facts,now);
        var until=PolicyFactDependencies.constrainDeadline(request,authority.grants(),bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of(recent,proof.validUntil()):Map.of(),authority.until());
        var snapshot=new PbacExecutionService.Snapshot(Long.toString(command),request,authority.grants(),bundle,bundle.epoch(),authority.observed(),until);
        new PbacExecutionService(registry,ignored->snapshot,clock,record->audit.log("PBAC_DECISION",scope.kind()==PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(scope.id()),null,null,scope.kind().name(),scope.kind()==PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(scope.id()),"scheduling-handler-control",point,json.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),Map.of())
                .execute(new PbacExecutionService.Invocation(point,Long.toString(command)),()->null);
    }
    private String snapshot(Map<String,Object> row){var result=new LinkedHashMap<String,Object>();for(String field:List.of("instance_id","attempt_no","execution_epoch","reconcile_revision","handler_id","phase","remote_id","task_id","chain_id","chain_run_id","execution_subject_id","result_digest","lease_digest","callback_digest","input_digest","original_execution_id","lease_delegation_id","lease_worker_id","lease_epoch","lease_input_hash","lease_workload","lease_until","instance_status","execution_active","consumed","local_exited"))result.put(field,row.get(field));return json.writeValueAsString(result);}
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,String type,long assignment,long role,long permission,String action,Instant start,Instant end,String condition,String authorization){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,"assignment:"+assignment,Long.toString(actor),scope,action,type,GrantSourceConditions.decode(condition),start,end,GrantSourceConditions.authorization(authorization));}
    static long number(String value,boolean zero){if(value==null || !value.matches(zero?"0|[1-9][0-9]{0,18}":"[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical result revision required");try{return Long.parseLong(value);}catch(NumberFormatException e){throw new IllegalArgumentException("Result revision exceeds supported range",e);}}
    static long longValue(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    static boolean flag(Map<String,Object> row,String key){return Boolean.TRUE.equals(row.get(key)) || row.get(key) instanceof Number n && n.intValue()!=0;}
    static String document(Object value){return value instanceof byte[] bytes?new String(bytes,StandardCharsets.UTF_8):value.toString();}
    static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
