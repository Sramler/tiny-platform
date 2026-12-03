package com.tiny.platform.infrastructure.scheduling.delegation;

import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.scheduling.model.*;
import java.time.Duration;
import java.util.*;
import org.springframework.security.core.context.SecurityContextHolder;

/** Stable submission identity and immutable delegation travel with the instance through retries. */
public final class SchedulingInstanceAuthorization {
    private final SchedulingDelegatedExecution execution;
    private final SchedulingInstanceResourceResolver resources;
    private final String registeredPrincipal;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final DelegationAuthority authority;
    private final SchedulingGraphDelegation graphs;
    public SchedulingInstanceAuthorization(SchedulingDelegatedExecution execution,SchedulingInstanceResourceResolver resources,String registeredPrincipal,javax.sql.DataSource source,DelegationAuthority authority){
        this.execution=execution;this.resources=resources;this.registeredPrincipal=registeredPrincipal;this.jdbc=new org.springframework.jdbc.core.JdbcTemplate(source);this.authority=authority;this.graphs=new SchedulingGraphDelegation(source,resources);
    }
    private List<DelegationAuthority.Binding> bindings(SchedulingTaskInstance instance,long subject){
        var actual=resources.current(instance.getId(),instance.getTenantId());
        boolean platform=instance.getTenantId()==null;
        var result=new ArrayList<DelegationAuthority.Binding>();
        if("TASK".equals(instance.getNodeType()))result.add(new DelegationAuthority.Binding(subject,platform?"PLATFORM":"TENANT",instance.getTenantId(),
            resources.operationRegistry().requireExecutionPoint((platform?"platform.":"tenant.")+"scheduling.task.execute").action(),SchedulingInstanceResourceResolver.RESOURCE,
            instance.getId().toString(),actual.revision(),actual.hash()));
        if(instance.getChainRunId()!=null)result.add(new DelegationAuthority.Binding(subject,platform?"PLATFORM":"TENANT",instance.getTenantId(),
            resources.operationRegistry().requireExecutionPoint((platform?"platform.":"tenant.")+"scheduling.chain.execute").action(),SchedulingInstanceResourceResolver.RESOURCE,
            instance.getId().toString(),actual.revision(),actual.hash()));
        if(SchedulingCoverBindings.requested(instance))result.add(SchedulingCoverBindings.origin(resources.operationRegistry(),resources,instance,subject));
        return List.copyOf(result);
    }
    public void submit(SchedulingTaskInstance instance,UUID command){
        Long subject=CurrentSubjectIdentity.resolveUserId(SecurityContextHolder.getContext().getAuthentication());
        if(subject==null || subject<=0)throw new SecurityException("Authenticated scheduling submitter required");
        var delegation=execution.submit(bindings(instance,subject),command);
        instance.setAuthorizationSubjectId(subject);instance.setAuthorizationDelegationId(delegation.id().toString());
    }
    public void establishSchedule(long taskId,Long tenant,long actor,UUID command,boolean enabled,java.time.Instant consentUntil){
        jdbc.queryForList("SELECT id FROM scheduling_task WHERE id=? AND tenant_id <=> ? FOR UPDATE",taskId,tenant);
        if(!enabled){jdbc.update("DELETE FROM scheduling_task_schedule_authorization WHERE task_id=?",taskId);return;}
        var definition=resources.definition(taskId,tenant);
        var binding=new DelegationAuthority.Binding(actor,tenant==null?"PLATFORM":"TENANT",tenant,resources.operationRegistry().requireExecutionPoint((tenant==null?"platform.":"tenant.")+"scheduling.task.execute").action(),SchedulingInstanceResourceResolver.RESOURCE,"task:"+taskId,definition.revision(),definition.hash());
        var consent=new ArrayList<DelegationAuthority.Binding>();consent.add(binding);
        if("COVER".equals(jdbc.queryForObject("SELECT block_strategy FROM scheduling_task WHERE id=? AND tenant_id <=> ? FOR UPDATE",String.class,taskId,tenant)))consent.add(SchedulingCoverBindings.template(resources.operationRegistry(),resources,taskId,tenant,actor));
        var delegated=authority.captureScheduleConsent(consent,command,Objects.requireNonNull(consentUntil,"Explicit schedule deadline required"),registeredPrincipal);
        jdbc.update("INSERT INTO scheduling_task_schedule_authorization(task_id,subject_id,delegation_id) VALUES(?,?,?) ON DUPLICATE KEY UPDATE subject_id=VALUES(subject_id),delegation_id=VALUES(delegation_id)",taskId,actor,delegated.id().toString());
    }
    public void scheduled(SchedulingTaskInstance instance,UUID command){
        var rows=jdbc.queryForList("SELECT subject_id,delegation_id FROM scheduling_task_schedule_authorization WHERE task_id=? FOR UPDATE",instance.getTaskId());
        if(rows.size()!=1)throw new SecurityException("Automatic schedule has no trusted activation delegation");
        long subject=((Number)rows.getFirst().get("subject_id")).longValue();
        var delegation=authority.derive(UUID.fromString(rows.getFirst().get("delegation_id").toString()),bindings(instance,subject),command,registeredPrincipal);
        instance.setAuthorizationSubjectId(subject);instance.setAuthorizationDelegationId(delegation.id().toString());
    }
    public void establishChainSchedule(long chain,Long tenant,long actor,UUID command,boolean enabled,java.time.Instant consentUntil){
        var current=jdbc.queryForList("SELECT id FROM scheduling_chain_version WHERE chain_id=? AND tenant_id <=> ? AND status='ACTIVE' AND activated_at IS NOT NULL AND published_body_revision IS NOT NULL ORDER BY id FOR UPDATE",chain,tenant);
        if(!enabled || current.isEmpty()){jdbc.update("DELETE FROM scheduling_chain_schedule_authorization WHERE chain_id=?",chain);return;}
        if(current.size()!=1)throw new SecurityException("Automatic graph requires one fixed published version");
        long version=((Number)current.getFirst().get("id")).longValue();
        var delegation=authority.captureScheduleConsent(graphs.bindings(version,tenant,actor),command,Objects.requireNonNull(consentUntil,"Explicit graph schedule deadline required"),registeredPrincipal);
        jdbc.update("INSERT INTO scheduling_chain_schedule_authorization(chain_id,version_id,subject_id,delegation_id) VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE version_id=VALUES(version_id),subject_id=VALUES(subject_id),delegation_id=VALUES(delegation_id)",chain,version,actor,delegation.id().toString());
    }
    public void submitGraph(SchedulingChainRun run,List<SchedulingTaskInstance> instances,UUID command){
        Long actor=CurrentSubjectIdentity.resolveUserId(SecurityContextHolder.getContext().getAuthentication());
        if(actor==null || actor<=0)throw new SecurityException("Current graph submitter required");
        var parent=execution.submit(graphs.bindings(run.getChainVersionId(),run.getTenantId(),actor),command);
        run.setAuthorizationParentId(parent.id().toString());run.setAuthorizationSubjectId(actor);
        deriveGraph(run,instances);
    }
    public void scheduledGraph(SchedulingChainRun run,List<SchedulingTaskInstance> instances){
        var rows=jdbc.queryForList("SELECT subject_id,delegation_id,version_id FROM scheduling_chain_schedule_authorization WHERE chain_id=? FOR UPDATE",run.getChainId());
        if(rows.size()!=1 || !Objects.equals(((Number)rows.getFirst().get("version_id")).longValue(),run.getChainVersionId()))throw new SecurityException("Automatic chain lacks fixed activation delegation");
        run.setAuthorizationParentId(rows.getFirst().get("delegation_id").toString());run.setAuthorizationSubjectId(((Number)rows.getFirst().get("subject_id")).longValue());run.setTriggeredBy(run.getAuthorizationSubjectId().toString());
        deriveGraph(run,instances);
    }
    public void deriveGraph(SchedulingChainRun run,List<SchedulingTaskInstance> instances){
        if(run.getAuthorizationParentId()==null || run.getAuthorizationSubjectId()==null)throw new SecurityException("Graph has no immutable original parent delegation");
        if(instances.isEmpty())return;
        var children=instances.stream().map(instance->bindings(instance,run.getAuthorizationSubjectId())).toList();
        var delegated=authority.deriveBatch(UUID.fromString(run.getAuthorizationParentId()),children,UUID.randomUUID(),registeredPrincipal);
        if(delegated.size()!=instances.size())throw new SecurityException("Incomplete graph delegation batch");
        for(int index=0;index<instances.size();index++){
            var instance=instances.get(index);instance.setAuthorizationSubjectId(run.getAuthorizationSubjectId());instance.setAuthorizationDelegationId(delegated.get(index).id().toString());
        }
    }
    public void inheritGraph(SchedulingTaskInstance parent,SchedulingChainRun run,List<SchedulingTaskInstance> instances){
        require(parent,DelegationAuthority.Stage.DOWNSTREAM);
        if(jdbc.update("UPDATE scheduling_chain_run SET parent_instance_id=? WHERE id=? AND tenant_id <=> ?",parent.getId(),run.getId(),run.getTenantId())!=1)throw new SecurityException("Exact child run relation required");
        var rows=jdbc.queryForList("SELECT authorization_parent_id,authorization_subject_id FROM scheduling_chain_run WHERE id=? AND tenant_id <=> ? FOR UPDATE",parent.getChainRunId(),parent.getTenantId());
        if(rows.size()!=1 || rows.getFirst().get("authorization_parent_id")==null || rows.getFirst().get("authorization_subject_id")==null)throw new SecurityException("Parent run has no original fixed graph authority");
        run.setAuthorizationParentId(rows.getFirst().get("authorization_parent_id").toString());run.setAuthorizationSubjectId(((Number)rows.getFirst().get("authorization_subject_id")).longValue());
        deriveGraph(run,instances);
    }
    private List<DelegationAuthority.Binding> current(SchedulingTaskInstance instance){
        if(instance.getAuthorizationSubjectId()==null || instance.getAuthorizationDelegationId()==null)
            throw new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.ORIGINAL_EXECUTION_IDENTITY_UNAVAILABLE,"Instance has no trusted persistent delegation");
        try { return bindings(instance,instance.getAuthorizationSubjectId()); }
        catch(SchedulingAuthorizationFailure failure) { throw failure; }
        catch(NativeExecutionSnapshotCodec.Rejected failure) {
            throw new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.EXECUTION_INPUT_UNAVAILABLE,failure);
        }
        catch(org.springframework.security.access.AccessDeniedException failure) {
            if(SchedulingAuthorizationFailure.infrastructureFailure(failure)) throw failure;
            throw new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.EXECUTION_OBJECT_UNAVAILABLE,failure);
        }
    }
    public void claim(SchedulingTaskInstance instance,String worker){
        checked(instance,()->{
        var bindings=current(instance);
        var lease=execution.claim(instance.getId(),UUID.fromString(instance.getAuthorizationDelegationId()),bindings,
            registeredPrincipal,worker,bindings.getFirst().inputHash(),Duration.ofSeconds(10));
        instance.setExecutionLease(reference(lease));
        });
    }
    public void invalidateExecutionLease(SchedulingTaskInstance instance){
        if(!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Cancellation fence requires transaction");
        jdbc.update("UPDATE scheduling_execution_lease SET valid_until_micros=0 WHERE instance_id=?",instance.getId());
    }
    public void authorize(SchedulingTaskInstance instance,DelegationAuthority.Stage stage){checked(instance,()->{var bindings=current(instance);execution.authorize(UUID.fromString(instance.getAuthorizationDelegationId()),bindings,registeredPrincipal,stage);});}
    private SchedulingExecutionLease lease(SchedulingTaskInstance instance){
        var ref=instance.getExecutionLease();if(ref==null)throw new SecurityException("Invocation has no execution lease capability");
        return new SchedulingExecutionLease(ref.instanceId(),ref.delegationId(),ref.principal(),ref.worker(),ref.epoch(),ref.until(),ref.inputHash());
    }
    private SchedulingExecutionLeaseReference reference(SchedulingExecutionLease lease){return new SchedulingExecutionLeaseReference(lease.instanceId(),lease.delegationId(),lease.workloadPrincipal(),lease.workerId(),lease.epoch(),lease.validUntil(),lease.inputHash());}
    public void require(SchedulingTaskInstance instance,DelegationAuthority.Stage stage){checked(instance,()->execution.require(lease(instance),current(instance),stage));}
    public void checkpoint(SchedulingTaskInstance instance){checked(instance,()->instance.setExecutionLease(reference(execution.checkpoint(lease(instance),current(instance),Duration.ofSeconds(10)))));}
    public void relinquish(SchedulingTaskInstance instance){checked(instance,()->{execution.relinquish(lease(instance),current(instance));instance.setExecutionLease(null);});}
    public void complete(SchedulingTaskInstance instance,Runnable mutation){execution.complete(lease(instance),current(instance),mutation);}
    private void checked(SchedulingTaskInstance instance,Runnable check) {
        // Capture the original capability before any renewal/claim. Failure cannot bind a replacement lease.
        var original=instance.getExecutionLease();
        try { check.run(); }
        catch(SchedulingAuthorizationFailure failure) { throw failure.atLease(original); }
        catch(DelegationAuthority.OriginalDelegationUnavailable failure) {
            // Keep the store's exact original ID; a different capability cannot be blocked by this failure.
            if(original==null || !original.delegationId().equals(failure.delegationId())) throw failure;
            var reason=failure.reason()==DelegationAuthority.OriginalDelegationUnavailable.Reason.NOT_FOUND
                ? SchedulingAuthorizationFailure.Reason.ORIGINAL_DELEGATION_NOT_FOUND
                : SchedulingAuthorizationFailure.Reason.ORIGINAL_DELEGATION_BINDING_CHANGED;
            throw new SchedulingAuthorizationFailure(reason,failure).atLease(original);
        }
    }
}
