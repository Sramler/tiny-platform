package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.model.SchedulingTaskInstance;
import com.tiny.platform.tracing.TaskTrace;
import io.micrometer.tracing.Tracer;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository;
import com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.util.*;

/** Coordinates control nodes transactionally. Ordinary tasks remain owned by TaskWorkerService. */
@Service
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
public class ChainControlRuntime implements ChainDependencyOverride {
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private Tracer tracer;
    @org.springframework.beans.factory.annotation.Autowired
    private com.tiny.platform.infrastructure.scheduling.delegation.SchedulingInstanceAuthorization instanceAuthorization;
    @org.springframework.beans.factory.annotation.Autowired
    private ObjectProvider<TaskWorkerService> workers;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private ChainRunControlService runControl;
    @org.springframework.beans.factory.annotation.Autowired
    private SchedulingDispatchDiagnostics diagnostics;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final SchedulingTaskInstanceRepository instances;
    private final ObjectProvider<SchedulingService> scheduling;
    private final TransactionTemplate transaction;
    private final SchedulingExecutionLogStore logs;
    public ChainControlRuntime(JdbcTemplate jdbc,ObjectMapper mapper,SchedulingTaskInstanceRepository instances,
            ObjectProvider<SchedulingService> scheduling,PlatformTransactionManager manager,SchedulingExecutionLogStore logs) {
        this.jdbc=jdbc;this.mapper=mapper;this.instances=instances;this.scheduling=scheduling;
        this.transaction=new TransactionTemplate(manager);this.transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.transaction.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);this.logs=logs;
    }
    private JsonNode json(String value) { return mapper.readTree(value==null?"{}":value); }
    private boolean controlled(SchedulingTaskInstance instance) {
        return instance.getChainRunId()!=null && jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_instance WHERE chain_run_id=? AND tenant_id <=> ? AND node_type<>'TASK'",
                Integer.class,instance.getChainRunId(),instance.getTenantId())>0;
    }
    private List<SchedulingTaskInstance> runInstances(SchedulingTaskInstance instance) {
        return instances.findByChainRunId(instance.getChainRunId()).stream().filter(i->Objects.equals(i.getTenantId(),instance.getTenantId())).toList();
    }
    private List<String> upstream(SchedulingTaskInstance instance) {
        return jdbc.queryForList("SELECT DISTINCT from_node_code FROM scheduling_chain_edge WHERE chain_version_id=? AND tenant_id <=> ? AND to_node_code=? AND edge_type IN ('TASK','CONTROL')",
                String.class,instance.getChainVersionId(),instance.getTenantId(),instance.getNodeCode());
    }
    private enum Readiness { WAIT, READY, SKIP }
    private Readiness readiness(SchedulingTaskInstance instance) {
        var codes=upstream(instance);
        if(codes.isEmpty()) return Readiness.READY;
        var latest=new HashMap<String,SchedulingTaskInstance>();
        for(var candidate:runInstances(instance)) latest.merge(candidate.getNodeCode(),candidate,(a,b)->a.getId()>b.getId()?a:b);
        List<String> states=new ArrayList<>();
        for(String code:codes) {
            var previous=latest.get(code);
            if(previous==null || previous.isExecutionActive()) return Readiness.WAIT;
            String state=previous.getStatus();
            if(!Set.of("SUCCESS","FAILED","CANCELLED","SKIPPED").contains(state)) return Readiness.WAIT;
            if("GATEWAY".equals(previous.getNodeType()) && "SUCCESS".equals(state))
                state=instance.getNodeCode().equals(json(previous.getResult()).path("selectedTarget").asString())?"SUCCESS":"SKIPPED";
            states.add(state);
        }
        if("GATEWAY".equals(instance.getNodeType()))
            return states.size()==1 && Set.of("SUCCESS","FAILED").contains(states.getFirst())?Readiness.READY:Readiness.SKIP;
        if("JOIN".equals(instance.getNodeType()))
            return ExclusiveGatewayPolicy.join(states)==ExclusiveGatewayPolicy.Join.READY?Readiness.READY:Readiness.SKIP;
        return states.stream().allMatch("SUCCESS"::equals)?Readiness.READY:Readiness.SKIP;
    }
    public Optional<Boolean> ready(SchedulingTaskInstance instance) {
        return controlled(instance)?Optional.of(readiness(instance)==Readiness.READY):Optional.empty();
    }
    public Optional<Boolean> unreachable(SchedulingTaskInstance instance) {
        return controlled(instance)?Optional.of(readiness(instance)==Readiness.SKIP):Optional.empty();
    }

    private List<ExclusiveGatewayPolicy.Branch> branches(JsonNode config) {
        if(!config.path("branches").isArray() || config.path("branches").size()>32)
            throw SchedulingExceptions.validation("网关需要最多 32 条条件分支");
        var branches=new ArrayList<ExclusiveGatewayPolicy.Branch>();
        for(var branch:config.path("branches")) {
            if(!branch.path("priority").isIntegralNumber() || !branch.path("target").isTextual())
                throw SchedulingExceptions.validation("分支必须提供目标编码和整数优先级");
            var path=new ArrayList<String>();
            if(branch.has("path")) {
                if(!branch.path("path").isArray()) throw SchedulingExceptions.validation("结果路径必须是字段数组");
                for(var field:branch.path("path")) { if(!field.isTextual()) throw SchedulingExceptions.validation("结果路径字段无效"); path.add(field.asString()); }
            }
            branches.add(new ExclusiveGatewayPolicy.Branch(branch.path("target").asString(),branch.path("priority").asInt(),
                new ExclusiveGatewayPolicy.Condition(branch.hasNonNull("status")?branch.path("status").asString():null,path,
                    path.isEmpty()?null:ExclusiveGatewayPolicy.Operator.valueOf(branch.path("operator").asString()),
                    branch.has("value")?mapper.convertValue(branch.get("value"),Object.class):null)));
        }
        return branches;
    }
    public void validateVersion(Long versionId,Long tenant) {
        try { validateVersionDefinition(versionId,tenant); }
        catch(IllegalArgumentException invalid) { throw SchedulingExceptions.validation("控制节点配置无效: %s",invalid.getMessage()); }
    }
    private void validateVersionDefinition(Long versionId,Long tenant) {
        var graph=new LinkedHashMap<Long,SubChainReferencePolicy.Version>();
        var pending=new ArrayDeque<Long>(); pending.add(versionId);
        while(!pending.isEmpty()) {
            Long id=pending.remove(); if(graph.containsKey(id)) continue;
            if(graph.size()>=256) throw SchedulingExceptions.validation("子链引用版本过多");
            var versions=jdbc.queryForList("SELECT chain_id,activated_at FROM scheduling_chain_version WHERE id=? AND tenant_id <=> ?",id,tenant);
            if(versions.size()!=1) throw SchedulingExceptions.validation("子链版本不存在或不属于当前作用域");
            var children=jdbc.queryForList("SELECT child_version_id FROM scheduling_chain_node WHERE chain_version_id=? AND tenant_id <=> ? AND node_type='SUBCHAIN'",Long.class,id,tenant);
            graph.put(id,new SubChainReferencePolicy.Version(tenant,((Number)versions.getFirst().get("chain_id")).longValue(),id,
                id.equals(versionId)||versions.getFirst().get("activated_at")!=null,children)); pending.addAll(children);
            for(var gateway:jdbc.queryForList("SELECT node_code,control_config FROM scheduling_chain_node WHERE chain_version_id=? AND tenant_id <=> ? AND node_type='GATEWAY'",id,tenant)) {
                String code=gateway.get("node_code").toString(); var config=json((String)gateway.get("control_config"));
                var declared=branches(config); String fallback=config.path("defaultTarget").asString();
                ExclusiveGatewayPolicy.decide("SUCCESS",Map.of(),declared,fallback);
                var targets=new HashSet<String>(); targets.add(fallback); declared.forEach(b->targets.add(b.target()));
                var outgoing=jdbc.queryForList("SELECT to_node_code FROM scheduling_chain_edge WHERE chain_version_id=? AND tenant_id <=> ? AND from_node_code=? AND edge_type='TASK'",String.class,id,tenant,code);
                var inbound=jdbc.queryForList("SELECT from_node_code FROM scheduling_chain_edge WHERE chain_version_id=? AND tenant_id <=> ? AND to_node_code=? AND edge_type='TASK'",String.class,id,tenant,code);
                if(!targets.equals(new HashSet<>(outgoing)) || inbound.size()!=1) throw SchedulingExceptions.validation("网关必须有一个上游，且条件和默认分支必须覆盖全部出线");
            }
        }
        SubChainReferencePolicy.validate(versionId,graph,8);
    }
    public void assertUnreferenced(Long chainId,Long tenant) {
        if(jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_node n JOIN scheduling_chain_version v ON v.id=n.child_version_id AND v.tenant_id <=> n.tenant_id WHERE v.chain_id=? AND v.tenant_id <=> ?",Integer.class,chainId,tenant)>0)
            throw SchedulingExceptions.operationNotAllowed("任务链已被子链节点引用，不能删除固定版本");
    }
    public void assertNotConsumed(Long runId,String nodeCode,Long tenant) {
        int consumed=jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_instance g WHERE g.chain_run_id=? AND g.tenant_id <=> ? AND g.node_type='GATEWAY' AND g.status='SUCCESS' AND JSON_UNQUOTE(JSON_EXTRACT(g.result,'$.sourceInstanceId')) IN (SELECT CAST(s.id AS CHAR) FROM scheduling_task_instance s WHERE s.chain_run_id=? AND s.tenant_id <=> ? AND s.node_code=?)",Integer.class,runId,tenant,runId,tenant,nodeCode);
        int nested=jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_run WHERE id=? AND tenant_id <=> ? AND parent_instance_id IS NOT NULL",Integer.class,runId,tenant);
        if(consumed>0 || nested>0) throw SchedulingExceptions.operationNotAllowed("结果已参与子链或网关推进，请发起新的父任务链运行，不能单独重跑业务节点");
    }

    private long scanAfterRun;
    @Scheduled(fixedDelay=1000)
    public synchronized void tick() {
        var runs=candidates(scanAfterRun);
        if(runs.isEmpty()&&scanAfterRun!=0){scanAfterRun=0;runs=candidates(0);}
        for(Long run:runs){
            scanAfterRun=run;
            try{advanceRun(run);}
            catch(RuntimeException failure){org.slf4j.LoggerFactory.getLogger(getClass()).warn("Control discovery failed: run={}, errorType={}",run,failure.getClass().getSimpleName());}
        }
    }
    private List<Long> candidates(long after){
        return jdbc.queryForList("SELECT DISTINCT i.chain_run_id FROM scheduling_task_instance i JOIN scheduling_chain_run r ON r.id=i.chain_run_id AND r.tenant_id <=> i.tenant_id"+SchedulingDispatchDiagnostics.cleanupJoin("i","r","d")+" WHERE i.chain_run_id>? AND "+SchedulingDispatchDiagnostics.controlCandidate("i","r","d")+" ORDER BY i.chain_run_id LIMIT 100",Long.class,after);
    }

    /** 新运行提交后同步推进开始事件，避免手动执行等待控制节点定时轮询。 */
    public void advanceRun(Long runId) {
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()){
            diagnostics.afterCommit(()->advanceRun(runId));return;
        }
        var scopes=jdbc.queryForList("SELECT tenant_id FROM scheduling_chain_run WHERE id=?",runId);
        if(scopes.size()!=1)return;
        Long tenant=number(scopes.getFirst().get("tenant_id"));
        // Only IDs and graph order survive discovery. All state, authority and dependencies are re-read below.
        var ids=orderedInstances(runId,tenant).stream().map(SchedulingTaskInstance::getId).toList();
        for(Long id:ids){
            var observed=new java.util.concurrent.atomic.AtomicReference<SchedulingDispatchDiagnostics.ControlAttempt>();
            try{transaction.executeWithoutResult(status->advanceNode(runId,tenant,id,observed));}
            catch(RuntimeException failure){
                int changed=0;
                try{if(observed.get()!=null)changed=diagnostics.failedControl(observed.get(),failure);}
                catch(RuntimeException unavailable){org.slf4j.LoggerFactory.getLogger(getClass()).warn("Control diagnostic unavailable: run={}, instance={}, errorType={}",runId,id,unavailable.getClass().getSimpleName());}
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("Control node stopped: run={}, instance={}, diagnosticChanged={}, errorType={}",runId,id,changed,failure.getClass().getSimpleName());
            }
        }
    }
    private void finish(SchedulingTaskInstance instance,String status,Object result) {
        instanceAuthorization.complete(instance,()->{
            instance.setStatus(status); instance.setResult(mapper.writeValueAsString(result)); instances.saveAndFlush(instance);
            logs.append(instance.getId(),instance.getAttemptNo(),instance.getTenantId(),"CONTROL_"+status,instance.getResult());
        });
    }
    private void advanceNode(Long runId,Long tenant,Long instanceId,java.util.concurrent.atomic.AtomicReference<SchedulingDispatchDiagnostics.ControlAttempt> observed) {
        boolean barrierAllows=true;
        if (runControl != null) {
            var scope = jdbc.queryForList("SELECT tenant_id FROM scheduling_chain_run WHERE id=?", runId);
            if (scope.isEmpty()) return;
            Long runTenant = scope.getFirst().get("tenant_id") == null ? null
                    : ((Number) scope.getFirst().get("tenant_id")).longValue();
            barrierAllows=runControl.lockAndAllowDispatch(runId, runTenant);
        }
        var runs=jdbc.queryForList("SELECT status,tenant_id,chain_version_id,lock_version,control_state_revision FROM scheduling_chain_run WHERE id=? AND tenant_id <=> ? FOR UPDATE",runId,tenant);
        if(runs.size()!=1) return;
        var row=runs.getFirst();String runStatus=row.get("status").toString();
        if(!barrierAllows&&"RUNNING".equals(runStatus))return;
        var run=new SchedulingDispatchDiagnostics.ControlRun(runId,tenant,number(row.get("chain_version_id")),runStatus,number(row.get("lock_version")),number(row.get("control_state_revision")));
        if(jdbc.queryForList("SELECT id FROM scheduling_task_instance WHERE id=? AND chain_run_id=? AND tenant_id <=> ? FOR UPDATE",instanceId,runId,tenant).size()!=1)return;
        var instance=instances.findById(instanceId).orElse(null);
        if(instance==null||!Objects.equals(tenant,instance.getTenantId())||!Objects.equals(runId,instance.getChainRunId()))return;
        var attempt=diagnostics.lockControl(instance,run).orElse(null);
        if(attempt==null||!attempt.ready())return;
        observed.set(attempt);
        var span = tracer == null || "TASK".equals(instance.getNodeType()) ? null
                : TaskTrace.execution(tracer, instance.getOriginTraceparent())
                        .name("scheduling.control.execute").tag("scheduling.instance.id", String.valueOf(instanceId)).start();
        try (var scope = span == null ? null : tracer.withSpan(span)) {
            advanceLockedNode(run, tenant, instance, attempt);
        } catch (RuntimeException failure) {
            if (span != null) span.error(failure);
            throw failure;
        } finally {
            if (span != null) span.end();
        }
    }

    private void advanceLockedNode(SchedulingDispatchDiagnostics.ControlRun run, Long tenant,
                                   SchedulingTaskInstance instance, SchedulingDispatchDiagnostics.ControlAttempt attempt) {
        // Parent root, published graph and target are held for this entire node mutation, including child creation.
        var versions=jdbc.queryForList("SELECT id FROM scheduling_chain_version WHERE id=? AND tenant_id <=> ? AND status IN ('ACTIVE','ARCHIVED') AND published_body_revision IS NOT NULL FOR SHARE",run.version(),tenant);
        if(versions.size()!=1)throw new com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure(com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure.Reason.EXECUTION_OBJECT_UNAVAILABLE,"Fixed published graph unavailable");
        if(jdbc.queryForList("SELECT id FROM scheduling_chain_node WHERE chain_version_id=? AND tenant_id <=> ? AND node_code=? FOR SHARE",run.version(),tenant,instance.getNodeCode()).size()!=1)
            throw new com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure(com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure.Reason.EXECUTION_OBJECT_UNAVAILABLE,"Fixed control node unavailable");
            instanceAuthorization.authorize(instance,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.DISPATCH);
            if(attempt.cleanup()) {
                if("CANCELLED".equals(instance.getStatus())&&!diagnostics.childPending(instance.getChildRunId(),tenant)){
                    diagnostics.completedCleanup(attempt);return;
                }
                instanceAuthorization.claim(instance,workers.getObject().getWorkerId());
                boolean cancelled="CANCELLED".equals(instance.getStatus());
                boolean complete=cancelChild(instance);
                if(cancelled||!complete)instanceAuthorization.relinquish(instance);
                if(complete)diagnostics.completedCleanup(attempt);
                return;
            }
            var predecessors=currentUpstream(instance);
            if("PENDING".equals(instance.getStatus())) {
                var readiness=currentReadiness(instance,predecessors);
                if(readiness==Readiness.WAIT)return;
                if(readiness==Readiness.SKIP) { instanceAuthorization.claim(instance,workers.getObject().getWorkerId()); finish(instance,"SKIPPED",Map.of("reason","unselected or unavailable upstream")); return; }
            }
            if("TASK".equals(instance.getNodeType())) {
                if("PENDING".equals(instance.getStatus()) && instance.getScheduledAt()==null) { instance.setScheduledAt(java.time.LocalDateTime.now()); instances.save(instance); }
                return;
            }
            instanceAuthorization.claim(instance,workers.getObject().getWorkerId());
            var snapshot=json(instance.getExecutionSnapshot());
            switch(instance.getNodeType()) {
                case "START", "END", "JOIN" -> finish(instance,"SUCCESS",Map.of());
                case "GATEWAY" -> {
                    var upstream=predecessors.getFirst();
                    var config=snapshot.path("config");
                    var output=json(sqlText(upstream.get("result")));
                    @SuppressWarnings("unchecked") Map<String,Object> data=output.isObject()?mapper.convertValue(output,Map.class):Map.of();
                    var decision=ExclusiveGatewayPolicy.decide(upstream.get("status").toString(),data,branches(config),config.path("defaultTarget").asString());
                    finish(instance,"SUCCESS",Map.of("selectedTarget",decision.target(),"skippedTargets",decision.skippedTargets(),"sourceInstanceId",upstream.get("id"),"sourceAttempt",upstream.get("attempt_no")));
                }
                case "SUBCHAIN" -> {
                    if(instance.getChildRunId()==null) {
                        Long childVersion=snapshot.path("childVersionId").asLong();
                        if(jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_chain_version v JOIN scheduling_chain c ON c.id=v.chain_id AND c.tenant_id <=> v.tenant_id WHERE v.id=? AND v.tenant_id <=> ? AND v.status IN ('ACTIVE','ARCHIVED') AND v.published_body_revision IS NOT NULL AND v.activated_at IS NOT NULL",Integer.class,childVersion,tenant)!=1) {
                            finish(instance,"FAILED",Map.of("reason","子链固定发布版本不可用")); return;
                        }
                        var child=scheduling.getObject().startChildRun(instance,snapshot.path("childVersionId").asLong());
                        jdbc.update("UPDATE scheduling_chain_run SET parent_instance_id=? WHERE id=? AND tenant_id <=> ?",instance.getId(),child.getId(),tenant);
                        instance.setChildRunId(child.getId()); instance.setStatus("RUNNING"); instances.saveAndFlush(instance);
                        logs.append(instance.getId(),instance.getAttemptNo(),tenant,"CHILD_STARTED","childRunId="+child.getId());
                    } else observeChild(instance);
                    if("RUNNING".equals(instance.getStatus()))instanceAuthorization.relinquish(instance);
                }
                default -> throw new IllegalStateException("Unknown control node");
            }
    }
    private static Long number(Object value){return value==null?null:((Number)value).longValue();}
    private static String sqlText(Object value){return value instanceof byte[] bytes?new String(bytes,java.nio.charset.StandardCharsets.UTF_8):Objects.toString(value,null);}
    private List<Map<String,Object>> currentUpstream(SchedulingTaskInstance instance){
        var codes=jdbc.queryForList("SELECT DISTINCT from_node_code FROM scheduling_chain_edge WHERE chain_version_id=? AND tenant_id <=> ? AND to_node_code=? AND edge_type IN ('TASK','CONTROL') ORDER BY from_node_code FOR SHARE",String.class,instance.getChainVersionId(),instance.getTenantId(),instance.getNodeCode());
        if(codes.isEmpty())return List.of();
        var parameters=new ArrayList<Object>();parameters.add(instance.getChainRunId());parameters.add(instance.getTenantId());parameters.addAll(codes);
        var rows=jdbc.queryForList("SELECT id,node_code,node_type,status,execution_active,result,attempt_no FROM scheduling_task_instance WHERE chain_run_id=? AND tenant_id <=> ? AND node_code IN ("+String.join(",",Collections.nCopies(codes.size(),"?"))+") ORDER BY id FOR SHARE",parameters.toArray());
        var latest=new LinkedHashMap<String,Map<String,Object>>();for(var row:rows)latest.put(row.get("node_code").toString(),row);
        return codes.stream().map(code->latest.getOrDefault(code,Map.of("status","PENDING","execution_active",true,"node_type","TASK"))).toList();
    }
    private Readiness currentReadiness(SchedulingTaskInstance instance,List<Map<String,Object>> predecessors){
        if(predecessors.isEmpty())return Readiness.READY;
        var states=new ArrayList<String>();
        for(var previous:predecessors){
            if(Boolean.TRUE.equals(previous.get("execution_active"))||previous.get("execution_active") instanceof Number n&&n.intValue()!=0)return Readiness.WAIT;
            String state=previous.get("status").toString();
            if(!Set.of("SUCCESS","FAILED","CANCELLED","SKIPPED").contains(state))return Readiness.WAIT;
            if("GATEWAY".equals(previous.get("node_type"))&&"SUCCESS".equals(state))state=instance.getNodeCode().equals(json(sqlText(previous.get("result"))).path("selectedTarget").asString())?"SUCCESS":"SKIPPED";
            states.add(state);
        }
        if("GATEWAY".equals(instance.getNodeType()))return states.size()==1&&Set.of("SUCCESS","FAILED").contains(states.getFirst())?Readiness.READY:Readiness.SKIP;
        if("JOIN".equals(instance.getNodeType()))return ExclusiveGatewayPolicy.join(states)==ExclusiveGatewayPolicy.Join.READY?Readiness.READY:Readiness.SKIP;
        return states.stream().allMatch("SUCCESS"::equals)?Readiness.READY:Readiness.SKIP;
    }
    private List<SchedulingTaskInstance> orderedInstances(Long runId,Long tenant) {
        var scoped=instances.findByChainRunId(runId).stream().filter(i->Objects.equals(tenant,i.getTenantId())).toList();
        var groups=new TreeMap<String,List<SchedulingTaskInstance>>();
        for(var instance:scoped)groups.computeIfAbsent(instance.getNodeCode(),ignored->new ArrayList<>()).add(instance);
        if(scoped.isEmpty())return List.of();
        var edges=jdbc.queryForList("SELECT from_node_code,to_node_code FROM scheduling_chain_edge WHERE chain_version_id=? AND tenant_id <=> ?",scoped.getFirst().getChainVersionId(),tenant);
        var degree=new HashMap<String,Integer>();groups.keySet().forEach(code->degree.put(code,0));var next=new HashMap<String,Set<String>>();
        for(var edge:edges){String from=edge.get("from_node_code").toString(),to=edge.get("to_node_code").toString();
            if(!groups.containsKey(from)||!groups.containsKey(to))throw new SecurityException("Fixed execution graph has an unresolved endpoint");
            if(next.computeIfAbsent(from,ignored->new TreeSet<>()).add(to))degree.compute(to,(key,value)->value+1);
        }
        var ready=new PriorityQueue<String>();degree.forEach((code,count)->{if(count==0)ready.add(code);});var ordered=new ArrayList<SchedulingTaskInstance>();
        while(!ready.isEmpty()){String code=ready.remove();ordered.addAll(groups.get(code));for(String child:next.getOrDefault(code,Set.of()))if(degree.compute(child,(key,value)->value-1)==0)ready.add(child);}
        if(ordered.size()!=scoped.size())throw new SecurityException("Fixed execution graph contains a cycle");return ordered;
    }
    private boolean observeChild(SchedulingTaskInstance instance) {
        var rows=jdbc.queryForList("SELECT status FROM scheduling_chain_run WHERE id=? AND tenant_id <=> ? FOR UPDATE",instance.getChildRunId(),instance.getTenantId());
        if(rows.size()!=1)throw new com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure(com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure.Reason.EXECUTION_OBJECT_UNAVAILABLE,"Fixed child run unavailable");
        String state=Objects.toString(rows.getFirst().get("status"),"");
        if(!Set.of("RUNNING","SCHEDULED","SUCCESS","FAILED","PARTIAL_FAILED","CANCELLED").contains(state))throw new com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure(com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure.Reason.EXECUTION_OBJECT_UNAVAILABLE,"Fixed child run state unavailable");
        int timeout=json(instance.getExecutionSnapshot()).path("timeoutSec").asInt(0);
        if(!Set.of("SUCCESS","FAILED","PARTIAL_FAILED","CANCELLED").contains(state) && timeout>0 && instance.getUpdatedAt()!=null
                && instance.getUpdatedAt().plusSeconds(timeout).isBefore(java.time.LocalDateTime.now())) {
            instance.setErrorMessage("TIMEOUT: 子链等待超时，正在确认子执行退出"); instances.saveAndFlush(instance);
            return cancelChild(instance);
        }
        if(!Set.of("SUCCESS","FAILED","PARTIAL_FAILED","CANCELLED").contains(state)) return false;
        var children=jdbc.queryForList("SELECT node_code,status,execution_active,result FROM scheduling_task_instance WHERE chain_run_id=? AND tenant_id <=> ? ORDER BY id FOR SHARE",instance.getChildRunId(),instance.getTenantId());
        if(children.stream().anyMatch(i->Boolean.TRUE.equals(i.get("execution_active"))||i.get("execution_active") instanceof Number n&&n.intValue()!=0||Set.of("RUNNING","RESERVED","PENDING","PAUSED").contains(i.get("status"))))return false;
        // A formal cancellation has already established this terminal business state. Observe only.
        if("CANCELLED".equals(instance.getStatus()))return true;
        var results=new LinkedHashMap<String,Object>();
        for(var child:children)results.put(child.get("node_code").toString(),mapper.convertValue(json(sqlText(child.get("result"))),Object.class));
        Map<String,Object> result=Map.of("childRunId",instance.getChildRunId(),"nodes",results);
        var outcome=ChainControlTransition.child("CANCELLED".equals(instance.getStatus()),instance.getChildRunId(),new ChainControlTransition.ChildObservation(state,true,result));
        String terminal=switch(outcome.action()) {case COMPLETE->"SUCCESS";case CANCELLED->"CANCELLED";case FAIL->"FAILED";default->throw new IllegalStateException("Child is not terminal");};
        if(!"CANCELLED".equals(instance.getStatus()) && instance.getErrorMessage()!=null && instance.getErrorMessage().startsWith("TIMEOUT:")) terminal="FAILED";
        finish(instance,terminal,result);
        return true;
    }
    private boolean cancelChild(SchedulingTaskInstance instance) {
        // The parent capability already protects this exact child relation. Each not-yet-started
        // control also retains its own original authority; validate all before changing the child run.
        if(jdbc.queryForList("SELECT id FROM scheduling_chain_run WHERE id=? AND tenant_id <=> ? AND parent_instance_id=? FOR UPDATE",instance.getChildRunId(),instance.getTenantId(),instance.getId()).size()!=1)
            throw new com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure(com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure.Reason.EXECUTION_OBJECT_UNAVAILABLE,"Exact child run relation unavailable");
        var controlIds=jdbc.queryForList("SELECT i.id FROM scheduling_task_instance i WHERE i.chain_run_id=? AND i.tenant_id <=> ? AND i.node_type IN ('START','END','JOIN','GATEWAY','SUBCHAIN') AND i.status='PENDING' AND i.execution_active=FALSE AND i.child_run_id IS NULL AND NOT EXISTS(SELECT 1 FROM scheduling_handler_execution h WHERE h.instance_id=i.id AND h.attempt_no=i.attempt_no AND h.tenant_id <=> i.tenant_id) ORDER BY i.id FOR UPDATE",Long.class,instance.getChildRunId(),instance.getTenantId());
        var controls=new ArrayList<SchedulingTaskInstance>();
        for(Long id:controlIds){
            var child=instances.findById(id).orElseThrow(()->new IllegalStateException("Locked child control disappeared"));
            if(!Objects.equals(child.getChainRunId(),instance.getChildRunId())||!Objects.equals(child.getTenantId(),instance.getTenantId())||!"PENDING".equals(child.getStatus())||child.isExecutionActive()||child.getChildRunId()!=null||!Set.of("START","END","JOIN","GATEWAY","SUBCHAIN").contains(child.getNodeType()))throw new IllegalStateException("Locked child control changed");
            try{instanceAuthorization.authorize(child,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT);}
            catch(com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure|com.tiny.platform.identityaccess.application.port.DelegationAuthority.OriginalDelegationExpired|com.tiny.platform.identityaccess.application.port.DelegationAuthority.OriginalDelegationUnavailable denied){
                throw new com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure(com.tiny.platform.infrastructure.scheduling.delegation.SchedulingAuthorizationFailure.Reason.CHILD_EXECUTION_AUTHORITY_REJECTED,denied);
            }
            controls.add(child);
        }
        for(var child:controls){
            instanceAuthorization.invalidateExecutionLease(child);
            child.setStatus("CANCELLED");child.setLockedBy(null);child.setLockTime(null);child.setScheduledAt(null);child.setNextRetryAt(null);
            instances.saveAndFlush(child);
        }
        jdbc.update("UPDATE scheduling_chain_run SET status='CANCELLED',end_time=NOW(),lock_version=lock_version+1 WHERE id=? AND tenant_id <=> ? AND status IN ('RUNNING','SCHEDULED')",instance.getChildRunId(),instance.getTenantId());
        jdbc.update("UPDATE scheduling_task_instance SET status='CANCELLED',cover_requested=TRUE WHERE chain_run_id=? AND tenant_id <=> ? AND node_type='TASK' AND status IN ('PENDING','RESERVED','RUNNING','PAUSED')",instance.getChildRunId(),instance.getTenantId());
        return observeChild(instance);
    }
}
