package com.tiny.platform.infrastructure.scheduling.delegation;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.core.oauth.security.DelegationResourceResolver;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Immutable native command resource; every asynchronous phase keeps the original control source. */
public final class SchedulingHandlerControlAuthorization implements DelegationResourceResolver {
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

    private final JdbcTemplate jdbc;private final java.util.function.Supplier<DelegationAuthority> authority;
    private final java.util.function.Supplier<SchedulingCoverCoordinator> cover;
    public static final String WORKLOAD="scheduling-worker";
    public SchedulingHandlerControlAuthorization(JdbcTemplate jdbc,java.util.function.Supplier<DelegationAuthority> authority,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){this(jdbc,authority,()->null,registry);}
    public SchedulingHandlerControlAuthorization(JdbcTemplate jdbc,java.util.function.Supplier<DelegationAuthority> authority,java.util.function.Supplier<SchedulingCoverCoordinator> cover,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){this.registry=java.util.Objects.requireNonNull(registry);this.jdbc=jdbc;this.authority=authority;this.cover=cover;}
    @Override public Set<String> actions(){var result=new HashSet<String>();for(boolean platform:List.of(false,true))for(var command:com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.Action.values())result.add(registry.requireExecutionPoint(command.executionPoint(platform)).action());return Set.copyOf(result);}
    private Map<String,Object> locked(long command,Long tenant){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Handler control authority requires protected transaction");
        var rows=jdbc.queryForList("""
            SELECT c.*,i.task_id,i.chain_id,i.chain_run_id,i.authorization_subject_id execution_subject_id,
              i.authorization_delegation_id original_execution_id,h.handler_id,h.input_digest,h.execution_epoch actual_execution_epoch,
              h.attempt_no actual_attempt,h.invocation_context,h.phase actual_execution_phase,h.consumed
            FROM scheduling_handler_control c JOIN scheduling_task_instance i ON i.id=c.instance_id AND i.tenant_id <=> c.tenant_id
            JOIN scheduling_handler_execution h ON h.instance_id=c.instance_id AND h.attempt_no=c.attempt_no AND h.tenant_id <=> c.tenant_id
            WHERE c.id=? AND c.tenant_id <=> ? FOR UPDATE
            """,command,tenant);
        if(rows.size()!=1)throw new SecurityException("Exact native handler command unavailable");var row=rows.getFirst();
        if(row.get("subject_id")==null||row.get("original_execution_id")==null||row.get("input_digest")==null||row.get("input_binding_hash")==null)throw new SecurityException("Handler command has no native original authority");
        if(!Objects.equals(row.get("input_binding_hash").toString(),executionHash(row)))throw new SecurityException("Handler immutable execution input changed");
        long target=num(row,"execution_epoch"),actual=num(row,"actual_execution_epoch");boolean resume="RESUME".equals(row.get("action"));
        if(actual!=target&&!(resume&&"DRAFT".equals(row.get("phase"))&&actual+1==target)&&!(resume&&"REQUESTED".equals(row.get("phase"))&&actual+1==target))throw new SecurityException("Handler execution epoch changed");
        if(num(row,"actual_attempt")!=num(row,"attempt_no"))throw new SecurityException("Handler execution attempt changed");
        Long latest=jdbc.queryForObject("SELECT MAX(id) FROM scheduling_handler_control WHERE instance_id=? AND tenant_id <=> ? AND attempt_no=?",Long.class,row.get("instance_id"),tenant,row.get("attempt_no"));
        if(latest==null||latest!=command)throw new SecurityException("Handler control command superseded");
        return row;
    }
    private static String text(Object value){return value instanceof byte[] bytes?new String(bytes,StandardCharsets.UTF_8):value.toString();}
    public static String executionHash(Map<String,Object> row){try{String context=row.get("invocation_context")==null?"":text(row.get("invocation_context"));if(context.length()>262144)throw new SecurityException("Handler input exceeds authority budget");String input=String.join("\n",row.get("handler_id").toString(),row.get("input_digest").toString(),context,row.get("attempt_no").toString());return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private static long num(Map<String,Object> row,String key){return((Number)row.get(key)).longValue();}
    private static String hash(Map<String,Object> row){try{var input=new StringBuilder();for(String key:List.of("command_id","instance_id","attempt_no","execution_epoch","expected_version","action","reason","actor","subject_id","original_state","target_state","input_binding_hash")){Object value=row.get(key);String part=value==null?"":value.toString();input.append(key.length()).append(':').append(key).append(part.length()).append(':').append(part);}return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.toString().getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private DelegationAuthority.Binding binding(Map<String,Object> row,Long tenant){var command=com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.Action.valueOf(row.get("action").toString());return new DelegationAuthority.Binding(num(row,"subject_id"),tenant==null?"PLATFORM":"TENANT",tenant,registry.requireExecutionPoint(command.executionPoint(tenant==null)).action(),"scheduling-handler-control",row.get("id").toString(),"0",hash(row));}
    public void capture(long command,Long tenant,UUID commandId){var row=locked(command,tenant);var delegation=authority.get().capture(List.of(binding(row,tenant)),commandId,WORKLOAD);authority.get().revalidate(delegation.id(),List.of(binding(row,tenant)),WORKLOAD,DelegationAuthority.Stage.START);if(jdbc.update("UPDATE scheduling_handler_control SET authorization_delegation_id=? WHERE id=? AND tenant_id <=> ? AND phase='DRAFT' AND authorization_delegation_id IS NULL",delegation.id().toString(),command,tenant)!=1)throw new SecurityException("Handler control capture state changed");}
    public Map<String,Object> validateCoverControl(long command,Long tenant,long target){var row=locked(command,tenant);if(row.get("cover_target_id")==null||num(row,"cover_target_id")!=target||!"TERMINATE".equals(row.get("action"))||!"AUTOMATIC_COVER".equals(row.get("reason")))throw new SecurityException("Exact independent cover command required");return row;}
    public void require(long command,Long tenant,DelegationAuthority.Stage stage){var row=locked(command,tenant);if(row.get("cover_target_id")!=null){var coordinator=cover.get();if(coordinator==null)throw new SecurityException("Cover control authority is not wired");var receipt=jdbc.queryForList("SELECT authorization_delegation_id,handler_control_id FROM scheduling_cover_target WHERE id=? AND tenant_id <=> ? FOR UPDATE",row.get("cover_target_id"),tenant);if(receipt.size()!=1||!Objects.equals(receipt.getFirst().get("authorization_delegation_id"),row.get("authorization_delegation_id"))||!Objects.equals(receipt.getFirst().get("handler_control_id"),row.get("id")))throw new SecurityException("Cover original proof changed");coordinator.require(num(row,"cover_target_id"),tenant,stage);return;}if(row.get("authorization_delegation_id")==null)throw new SecurityException("Handler control has no original delegate");authority.get().revalidate(UUID.fromString(row.get("authorization_delegation_id").toString()),List.of(binding(row,tenant)),WORKLOAD,stage);}
    @Override public Resource resolve(DelegationAuthority.Binding expected,DelegationAuthority.Stage stage){
        if(!("scheduling-handler-control").equals(expected.resourceType())||!expected.resourceId().matches("[1-9][0-9]{0,18}"))throw new SecurityException("Unknown handler control resource");
        var row=locked(Long.parseLong(expected.resourceId()),expected.scopeId());var actual=binding(row,expected.scopeId());if(!actual.equals(expected))throw new SecurityException("Handler control immutable intent changed");
        var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();Map<String,String> keys=Map.of("id","id","instanceId","instance_id","taskId","task_id","chainId","chain_id","runId","chain_run_id","createdBy","execution_subject_id","attemptNo","attempt_no","executionEpoch","execution_epoch","handlerId","handler_id");for(var key:keys.entrySet())if(row.get(key.getValue())!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key.getKey()))),new PolicyModel.Text(row.get(key.getValue()).toString()));if(expected.scopeId()!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("tenantId"))),new PolicyModel.Text(expected.scopeId().toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("currentState"))),new PolicyModel.Text(row.get("original_state").toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("proposedState"))),new PolicyModel.Text(row.get("target_state").toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("revision"))),new PolicyModel.Text("0"));return new Resource(com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.Action.valueOf(row.get("action").toString()).executionPoint(expected.scopeId()==null),expected.resourceId(),"0",actual.inputHash(),facts);
    }
}
