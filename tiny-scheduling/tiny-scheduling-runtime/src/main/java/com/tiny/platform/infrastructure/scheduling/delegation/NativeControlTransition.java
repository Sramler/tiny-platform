package com.tiny.platform.infrastructure.scheduling.delegation;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Server-owned transition facts, backed by locked rows and a verified committed state vector. */
public final class NativeControlTransition implements AutoCloseable {
    public record State(String before,String proposed,String beforeRevision,String committedRevision) {}
    private static final ThreadLocal<NativeControlTransition> CURRENT=new ThreadLocal<>();
    private final JdbcTemplate jdbc;
    private final Map<String,State> states;
    private final List<DelegationAuthority.Binding> claims;
    private boolean committed;
    private String authorizedOperation;
    private Long authorizedRun;
    private NativeControlTransition(DataSource source,List<DelegationAuthority.Binding> claims,Map<String,State> states,boolean committed){
        if(!TransactionSynchronizationManager.isActualTransactionActive()||CURRENT.get()!=null)throw new IllegalStateException("Control transition must own its transaction context");
        this.jdbc=new JdbcTemplate(source);this.claims=List.copyOf(claims);this.states=new LinkedHashMap<>(states);this.committed=committed;
        if(!this.states.keySet().equals(new HashSet<>(claims.stream().map(DelegationAuthority.Binding::resourceId).toList())))throw new org.springframework.security.access.AccessDeniedException("Transition closure changed");
        CURRENT.set(this);
        try{if(committed)verifyCommitted();}catch(RuntimeException failure){close();throw failure;}
    }
    public static NativeControlTransition begin(DataSource source,List<DelegationAuthority.Binding> claims,String operation,long target){
        JdbcTemplate jdbc=new JdbcTemplate(source);var states=new LinkedHashMap<String,State>();
        for(var binding:claims){var row=read(jdbc,binding);String before=row.get("status").toString(),proposed=before;boolean run=binding.resourceId().startsWith("control-run:");
            if(operation.equals("run-stop")&&(run||!Set.of("SUCCESS","FAILED","CANCELLED","SKIPPED").contains(before)))proposed="CANCELLED";
            if(operation.equals("node-pause")&&!run&&Long.parseLong(binding.resourceId().substring(17))==target)proposed="PAUSED";
            if(operation.equals("node-resume")&&!run&&Long.parseLong(binding.resourceId().substring(17))==target)proposed="PENDING";
            if(operation.equals("node-retry")){if(run)proposed="RUNNING";else if(before.equals("SKIPPED"))proposed="PENDING";}
            states.put(binding.resourceId(),new State(before,proposed,row.get("revision").toString(),null));
        }
        return new NativeControlTransition(source,claims,states,false);
    }
    public void authorize(DelegationAuthority authority,UUID delegation,String workload,String operation,long runId){
        if(committed||CURRENT.get()!=this)throw new org.springframework.security.access.AccessDeniedException("Control context is not mutable");
        authority.revalidate(delegation,claims,workload,DelegationAuthority.Stage.START);
        authorizedOperation=operation;authorizedRun=runId;
    }
    public static void requireAuthorized(String operation,Long runId){
        var context=CURRENT.get();
        if(context==null||context.committed||!Objects.equals(operation,context.authorizedOperation)||!Objects.equals(runId,context.authorizedRun))throw new org.springframework.security.access.AccessDeniedException("Native control command authorization required");
    }
    public static NativeControlTransition replay(DataSource source,List<DelegationAuthority.Binding> claims,Map<String,State> states){if(states==null)throw new org.springframework.security.access.AccessDeniedException("Native control receipt lacks transition evidence");return new NativeControlTransition(source,claims,states,true);}
    public void committed(){
        for(var binding:claims){var actual=read(jdbc,binding);var expected=states.get(binding.resourceId());if(!expected.proposed().equals(actual.get("status"))||Long.parseLong(actual.get("revision").toString())<Long.parseLong(expected.beforeRevision()))throw new org.springframework.security.access.AccessDeniedException("Actual control transition changed");states.put(binding.resourceId(),new State(expected.before(),expected.proposed(),expected.beforeRevision(),actual.get("revision").toString()));}
        committed=true;
    }
    private void verifyCommitted(){for(var binding:claims){var actual=read(jdbc,binding);var expected=states.get(binding.resourceId());if(expected.committedRevision()==null||!expected.proposed().equals(actual.get("status"))||!expected.committedRevision().equals(actual.get("revision").toString()))throw new org.springframework.security.access.AccessDeniedException("Committed transition drifted");}}
    public Map<String,State> evidence(){if(!committed)throw new IllegalStateException("Uncommitted transition");return Map.copyOf(states);}
    public static void contribute(String resource,Map<PolicyModel.Attribute,PolicyModel.Value> facts){
        var context=CURRENT.get();if(context==null)return;var state=context.states.get(resource);if(state==null)throw new org.springframework.security.access.AccessDeniedException("Control resource escaped transition closure");
        var binding=context.claims.stream().filter(b->b.resourceId().equals(resource)).findFirst().orElseThrow();var actual=read(context.jdbc,binding);
        if(!Objects.equals(actual.get("status"),context.committed?state.proposed():state.before()))throw new org.springframework.security.access.AccessDeniedException("Control state changed during authorization");
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"currentState"),new PolicyModel.Text(state.before()));facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedState"),new PolicyModel.Text(state.proposed()));
    }
    private static Map<String,Object> read(JdbcTemplate jdbc,DelegationAuthority.Binding binding){boolean run=binding.resourceId().startsWith("control-run:");String prefix=run?"control-run:":"control-instance:";if(!binding.resourceId().startsWith(prefix))throw new org.springframework.security.access.AccessDeniedException("Not a native control target");var rows=jdbc.queryForList("SELECT status,"+(run?"lock_version":"command_revision")+" revision FROM "+(run?"scheduling_chain_run":"scheduling_task_instance")+" WHERE id=? AND tenant_id <=> ? FOR UPDATE",Long.parseLong(binding.resourceId().substring(prefix.length())),binding.scopeId());if(rows.size()!=1)throw new org.springframework.security.access.AccessDeniedException("Scoped transition target missing");return rows.getFirst();}
    @Override public void close(){if(CURRENT.get()==this)CURRENT.remove();}
}
