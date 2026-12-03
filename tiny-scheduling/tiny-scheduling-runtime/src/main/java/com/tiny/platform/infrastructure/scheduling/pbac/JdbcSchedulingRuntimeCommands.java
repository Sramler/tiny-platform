package com.tiny.platform.infrastructure.scheduling.pbac;

import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.scheduling.delegation.*;
import com.tiny.platform.infrastructure.scheduling.service.SchedulingService;
import com.tiny.platform.infrastructure.scheduling.repository.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.*;

/** Native caller CAS, current original-source PEP and durable receipt share one InnoDB transaction. */
public final class JdbcSchedulingRuntimeCommands implements SchedulingRuntimeCommands {
    public record Result(String id,String revision,String kind) {}
    private record Receipt(Result result,String runRevision,Map<String,NativeControlTransition.State> transition) {}
    private final DataSource source;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final SchedulingService service;
    private final SchedulingTaskInstanceRepository instances;
    private final SchedulingChainRunRepository runs;
    private final SchedulingInstanceResourceResolver resources;
    private final SchedulingGraphDelegation graphs;
    private final DelegationAuthority authority;
    private final String workload;
    private final ObjectMapper json;
    public JdbcSchedulingRuntimeCommands(DataSource source,PlatformTransactionManager manager,SchedulingService service,
            SchedulingTaskInstanceRepository instances,SchedulingChainRunRepository runs,SchedulingInstanceResourceResolver resources,
            DelegationAuthority authority,String workload,ObjectMapper json){
        this.source=source;this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.tx=new TransactionTemplate(manager);tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setTimeout(10);
        this.service=service;this.instances=instances;this.runs=runs;this.resources=resources;this.graphs=new SchedulingGraphDelegation(source,resources);this.authority=authority;this.workload=workload;this.json=json;
    }
    private static final ObjectMapper STRICT=tools.jackson.databind.json.JsonMapper.builder(tools.jackson.core.json.JsonFactory.builder().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION).streamReadConstraints(tools.jackson.core.StreamReadConstraints.builder().maxNestingDepth(4).maxStringLength(128).build()).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public Result execute(String operation,long resource,Long run,Long node,String input){
        if(input==null||input.getBytes(StandardCharsets.UTF_8).length>2048)throw new IllegalArgumentException("Runtime command exceeds transfer budget");
        return execute(operation,resource,run,node,STRICT.readTree(input));
    }
    public Result execute(String operation,long resource,Long run,Long node,JsonNode input){
        if(resource<=0||(run!=null&&run<=0)||(node!=null&&node<=0))throw new IllegalArgumentException("Stable path identifiers required");
        var command=SchedulingRuntimeCommand.parse(operation,input);
        var authentication=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(authentication);
        if(authentication==null||!authentication.isAuthenticated()||actor==null||actor<=0)throw new AccessDeniedException("Authenticated runtime actor required");
        Long tenant=TenantContext.getActiveTenantId();boolean platform="PLATFORM".equals(TenantContext.getActiveScopeType());
        if(platform?tenant!=null:!"TENANT".equals(TenantContext.getActiveScopeType())||tenant==null)throw new AccessDeniedException("Exact active runtime scope required");
        String scope=platform?"PLATFORM":"TENANT";long scopeId=platform?0:tenant;
        String digest=hash(operation+"|"+resource+"|"+run+"|"+node+"|"+json.writeValueAsString(command));
        return tx.execute(status->{
            lockDefinition(operation,resource,tenant,command);
            var receipt=jdbc.queryForList("SELECT operation,resource_id,input_hash,delegation_id,claims_document,result_document FROM scheduling_runtime_command WHERE scope_type=? AND scope_id=? AND subject_id=? AND command_id=? FOR UPDATE",scope,scopeId,actor,command.commandId().toString());
            if(!receipt.isEmpty()){
                var row=receipt.getFirst();if(!operation.equals(row.get("operation"))||resource!=((Number)row.get("resource_id")).longValue()||!digest.equals(row.get("input_hash")))throw new AccessDeniedException("Runtime command retry changed intent");
                var claims=json.readValue(document(row.get("claims_document")),new TypeReference<List<DelegationAuthority.Binding>>(){});
                if(claims.stream().anyMatch(b->b.subjectId()!=actor||!b.scopeType().equals(scope)||!Objects.equals(b.scopeId(),tenant)))throw new AccessDeniedException("Runtime receipt ownership mismatch");
                var stored=json.readValue(document(row.get("result_document")),Receipt.class);var result=stored.result();
                if(!operation.endsWith("trigger")||operation.startsWith("node-"))lockControl(operation,resource,run,node,tenant,command,result.revision(),stored.runRevision(),operation.startsWith("node-")?Long.valueOf(result.id()):null);
                if(stored.transition()!=null){try(var transition=NativeControlTransition.replay(source,claims,stored.transition())){authority.revalidate(UUID.fromString(row.get("delegation_id").toString()),claims,workload,DelegationAuthority.Stage.FINAL_COMMIT);}}
                else authority.revalidate(UUID.fromString(row.get("delegation_id").toString()),claims,workload,DelegationAuthority.Stage.FINAL_COMMIT);
                return result;
            }
            List<DelegationAuthority.Binding> claims;
            UUID delegation;
            Result result;String committedRunRevision=null;
            NativeControlTransition transition=null;
            try{
            if(operation.equals("task-trigger")){
                var instance=service.triggerTask(resource);var actual=resources.current(instance.getId(),tenant);
                claims=List.of(binding(actor,tenant,"task","execute",instance.getId().toString(),actual));delegation=UUID.fromString(instance.getAuthorizationDelegationId());result=new Result(instance.getId().toString(),actual.revision(),"task-instance");
            }else if(operation.equals("chain-trigger")){
                var launched=service.triggerChain(resource);if(!Objects.equals(launched.getChainVersionId(),command.versionId()))throw new AccessDeniedException("Runtime command selected another graph version");
                claims=graphs.bindings(command.versionId(),tenant,actor);delegation=UUID.fromString(launched.getAuthorizationParentId());result=new Result(launched.getId().toString(),jdbc.queryForObject("SELECT lock_version FROM scheduling_chain_run WHERE id=?",String.class,launched.getId()),"chain-run");
            }else{
                lockControl(operation,resource,run,node,tenant,command,null,null,null);
                claims=controlClaims(operation,resource,run,command.instanceId(),tenant,actor);
                transition=NativeControlTransition.begin(source,claims,operation,command.instanceId()==null?run:command.instanceId());
                delegation=authority.capture(claims,command.commandId(),"scheduling-worker").id();
                transition.authorize(authority,delegation,workload,operation,run);
                Long resultingRun=null;
                switch(operation){
                    case "run-stop"->service.stopChainRun(resource,run);
                    case "run-retry"->resultingRun=service.retryChainRun(resource,run).getId();
                    case "node-trigger"->service.triggerNode(resource,run,node);
                    case "node-retry"->service.retryNode(resource,run,node);
                    case "node-pause"->service.pauseNode(resource,run,node);
                    case "node-resume"->service.resumeNode(resource,run,node);
                    default->throw new IllegalArgumentException("Unsupported runtime mutation");
                }
                instances.flush();runs.flush();
                Map<String,Object> latest=null;
                if(operation.startsWith("node-"))latest=jdbc.queryForList("SELECT i.id,i.command_revision FROM scheduling_task_instance i JOIN scheduling_chain_node n ON n.chain_version_id=i.chain_version_id AND n.node_code=i.node_code AND n.tenant_id <=> i.tenant_id WHERE i.chain_run_id=? AND i.tenant_id <=> ? AND n.id=? ORDER BY i.attempt_no DESC,i.id DESC FOR UPDATE",run,tenant,node).getFirst();
                String revision=operation.startsWith("run-")?jdbc.queryForObject("SELECT lock_version FROM scheduling_chain_run WHERE id=? AND tenant_id <=> ?",String.class,run,tenant):latest.get("command_revision").toString();
                transition.committed();
                String id=resultingRun!=null?resultingRun.toString():operation.startsWith("run-")?run.toString():latest.get("id").toString();
                result=new Result(id,revision,operation.startsWith("run-")?"chain-run":"task-instance");
                committedRunRevision=jdbc.queryForObject("SELECT lock_version FROM scheduling_chain_run WHERE id=? AND tenant_id <=> ?",String.class,run,tenant);
            }
            authority.revalidate(delegation,claims,workload,DelegationAuthority.Stage.FINAL_COMMIT);
            jdbc.update("INSERT INTO scheduling_runtime_command(scope_type,scope_id,subject_id,command_id,operation,resource_id,input_hash,delegation_id,claims_document,result_document,committed_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)",scope,scopeId,actor,command.commandId().toString(),operation,resource,digest,delegation.toString(),json.writeValueAsString(claims),json.writeValueAsString(new Receipt(result,committedRunRevision,transition==null?null:transition.evidence())),LocalDateTime.now(ZoneOffset.UTC));
            return result;
            }finally{if(transition!=null)transition.close();}
        });
    }
    private void lockDefinition(String operation,long id,Long tenant,SchedulingRuntimeCommand command){
        if(operation.equals("task-trigger")){
            var actual=resources.definition(id,tenant);if(!actual.revision().equals(command.expectedTaskRevision()))throw new AccessDeniedException("Task revision changed");
        }else if(operation.equals("chain-trigger")){
            var rows=jdbc.queryForList("SELECT revision FROM scheduling_chain WHERE id=? AND tenant_id <=> ? FOR UPDATE",id,tenant);
            if(rows.size()!=1||!rows.getFirst().get("revision").toString().equals(command.expectedRootRevision()))throw new AccessDeniedException("Root revision changed");
            var versions=jdbc.queryForList("SELECT id,published_body_revision FROM scheduling_chain_version WHERE chain_id=? AND tenant_id <=> ? AND status='ACTIVE' AND activated_at IS NOT NULL FOR UPDATE",id,tenant);
            if(versions.size()!=1||!Objects.equals(((Number)versions.getFirst().get("id")).longValue(),command.versionId())||!Objects.toString(versions.getFirst().get("published_body_revision")).equals(command.expectedPublishedBodyRevision()))throw new AccessDeniedException("Fixed published graph changed");
        }
    }
    private void lockControl(String operation,long chain,Long run,Long node,Long tenant,SchedulingRuntimeCommand command,String replayRevision,String replayRunRevision,Long replayInstance){
        if(run==null)throw new IllegalArgumentException("Explicit run required");
        var rows=jdbc.queryForList("SELECT lock_version FROM scheduling_chain_run WHERE id=? AND chain_id=? AND tenant_id <=> ? FOR UPDATE",run,chain,tenant);
        String expected=operation.startsWith("run-")&&replayRevision!=null?replayRevision:replayRunRevision!=null?replayRunRevision:command.expectedRunRevision();
        if(rows.size()!=1||!rows.getFirst().get("lock_version").toString().equals(expected))throw new AccessDeniedException("Run revision changed");
        if(operation.startsWith("node-")){
            if(node==null)throw new IllegalArgumentException("Explicit graph node required");
            var nodes=jdbc.queryForList("SELECT i.id,i.command_revision FROM scheduling_task_instance i JOIN scheduling_chain_node n ON n.chain_version_id=i.chain_version_id AND n.node_code=i.node_code AND n.tenant_id <=> i.tenant_id WHERE i.chain_run_id=? AND i.tenant_id <=> ? AND n.id=? ORDER BY i.attempt_no DESC,i.id DESC FOR UPDATE",run,tenant,node);
            String revision=replayRevision==null?command.expectedInstanceRevision():replayRevision;
            if(nodes.isEmpty()||!Objects.equals(((Number)nodes.getFirst().get("id")).longValue(),(replayInstance==null?command.instanceId():replayInstance))||!nodes.getFirst().get("command_revision").toString().equals(revision))throw new AccessDeniedException("Node attempt or revision changed");
        }
    }
    private List<DelegationAuthority.Binding> controlClaims(String operation,long chain,Long run,Long instance,Long tenant,long actor){
        String kind=operation.startsWith("run-")?"chain":"node",verb=operation.substring(operation.indexOf('-')+1);var result=new ArrayList<DelegationAuthority.Binding>();
        result.add(binding(actor,tenant,kind,verb,"control-run:"+run,resources.control(run,tenant,true)));
        List<Long> targets=operation.equals("node-retry")?jdbc.queryForList("SELECT target.id FROM scheduling_task_instance original JOIN scheduling_chain_edge edge ON edge.chain_version_id=original.chain_version_id AND edge.from_node_code=original.node_code AND edge.tenant_id <=> original.tenant_id JOIN scheduling_task_instance target ON target.chain_run_id=original.chain_run_id AND target.tenant_id <=> original.tenant_id AND (target.id=original.id OR (target.node_code=edge.to_node_code AND target.status='SKIPPED')) WHERE original.id=? AND original.tenant_id <=> ? ORDER BY target.id FOR UPDATE",Long.class,instance,tenant).stream().distinct().toList():operation.startsWith("run-")?jdbc.queryForList("SELECT id FROM scheduling_task_instance WHERE chain_run_id=? AND tenant_id <=> ? ORDER BY id FOR UPDATE",Long.class,run,tenant):List.of(instance);
        if(!targets.contains(instance)&&operation.equals("node-retry")){targets=new ArrayList<>(targets);targets.add(instance);}
        if(targets.size()>2047)throw new AccessDeniedException("Control graph exceeds claim budget");
        for(Long target:targets)result.add(binding(actor,tenant,kind,verb,"control-instance:"+target,resources.control(target,tenant,false)));
        return List.copyOf(result);
    }
    private DelegationAuthority.Binding binding(long actor,Long tenant,String kind,String verb,String id,SchedulingInstanceResourceResolver.Actual actual){
        var operation=resources.operationRegistry().requireExecutionPoint((tenant==null?"platform.":"tenant.")+"scheduling."+kind+"."+verb);
        return new DelegationAuthority.Binding(actor,tenant==null?"PLATFORM":"TENANT",tenant,operation.action(),operation.resourceType(),id,actual.revision(),actual.hash());
    }
    private static String document(Object value){return value instanceof byte[] bytes?new String(bytes,StandardCharsets.UTF_8):value.toString();}
    private static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException failure){throw new IllegalStateException(failure);}}
}
