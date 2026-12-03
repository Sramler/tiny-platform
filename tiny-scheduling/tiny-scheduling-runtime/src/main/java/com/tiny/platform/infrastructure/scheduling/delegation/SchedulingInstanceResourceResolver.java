package com.tiny.platform.infrastructure.scheduling.delegation;

import com.tiny.platform.core.oauth.security.DelegationResourceResolver;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Actual execution input and current task definition are locked; neither caller facts nor old input are trusted. */
public final class SchedulingInstanceResourceResolver implements DelegationResourceResolver {
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

    public static final String RESOURCE=com.tiny.platform.authorization.contracts.SchedulingOperationContracts.RESOURCE;
    private final JdbcTemplate jdbc;
    public SchedulingInstanceResourceResolver(DataSource source,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry) {this.registry=java.util.Objects.requireNonNull(registry);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);}
    @Override public Set<String> actions(){var result=new HashSet<String>();for(String prefix:List.of("tenant.","platform.")){for(String kind:List.of("task","chain"))result.add(registry.requireExecutionPoint(prefix+"scheduling."+kind+".execute").action());for(String verb:List.of("stop","retry"))result.add(registry.requireExecutionPoint(prefix+"scheduling.chain."+verb).action());for(String verb:List.of("trigger","retry","pause","resume"))result.add(registry.requireExecutionPoint(prefix+"scheduling.node."+verb).action());}return Set.copyOf(result);}
    /** Mutable status/revision are policy facts; the original control proof binds immutable run/input identity. */
    public Actual control(long id,Long tenant,boolean run){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Control facts require transaction");
        String table=run?"scheduling_chain_run":"scheduling_task_instance",lengths=run?"COALESCE(OCTET_LENGTH(chain_params_snapshot),0)":"COALESCE(OCTET_LENGTH(params),0)+COALESCE(OCTET_LENGTH(execution_snapshot),0)";
        var budget=jdbc.queryForList("SELECT "+lengths+" bytes FROM "+table+" WHERE id=? AND tenant_id <=> ? FOR UPDATE",id,tenant);
        if(budget.size()!=1||((Number)budget.getFirst().get("bytes")).longValue()>393216)throw new org.springframework.security.access.AccessDeniedException("Control input transfer budget exceeded");
        String sql=run?"SELECT r.id,r.chain_id,r.chain_version_id,r.authorization_subject_id created_by,r.chain_params_snapshot,r.failure_schedule_strategy_snapshot,r.batch_date,r.status,r.lock_version command_revision,v.published_body_revision revision FROM scheduling_chain_run r JOIN scheduling_chain_version v ON v.id=r.chain_version_id AND v.tenant_id <=> r.tenant_id WHERE r.id=? AND r.tenant_id <=> ? FOR UPDATE":"SELECT i.id,i.task_id,i.chain_run_id,i.chain_version_id,i.node_code,i.node_type,i.params,i.execution_snapshot,i.attempt_no,i.status,r.authorization_subject_id created_by,i.command_revision,v.published_body_revision revision FROM scheduling_task_instance i JOIN scheduling_chain_run r ON r.id=i.chain_run_id AND r.tenant_id <=> i.tenant_id JOIN scheduling_chain_version v ON v.id=r.chain_version_id AND v.tenant_id <=> r.tenant_id WHERE i.id=? AND i.tenant_id <=> ? FOR UPDATE";
        var rows=jdbc.queryForList(sql,id,tenant);if(rows.size()!=1||rows.getFirst().get("revision")==null)throw new org.springframework.security.access.AccessDeniedException("Current scope fixed control object required");
        var row=rows.getFirst();var immutable=new TreeMap<>(row);for(String key:List.of("status","paused","command_revision"))immutable.remove(key);
        var input=new StringBuilder();immutable.forEach((key,value)->{String text=Objects.toString(value,"null");input.append(key).append(':').append(text.length()).append(':').append(text).append(';');});
        var facts=new LinkedHashMap<PolicyModel.Attribute,PolicyModel.Value>();for(String key:List.of("id","task_id","chain_id","chain_run_id","chain_version_id","node_code","node_type","attempt_no","command_revision","created_by")){Object value=row.get(key);if(value!=null)facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Text(value.toString()));}
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,run?"run_status":"instance_status"),new PolicyModel.Text(row.get("status").toString()));if(!run)facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"paused"),new PolicyModel.Flag("PAUSED".equals(row.get("status"))));
        NativeControlTransition.contribute((run?"control-run:":"control-instance:")+id,facts);
        return new Actual(id,tenant,row.get("revision").toString(),hash(input.toString()),facts);
    }
    public record Actual(long id,Long tenant,String revision,String hash,Map<PolicyModel.Attribute,PolicyModel.Value> facts){}
    public Actual definition(long id,Long tenant){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Definition facts require transaction");
        var rows=jdbc.queryForList("SELECT id,tenant_id,revision,code,name,executor,created_by,enabled,params,param_schema,timeout_sec,max_retry,retry_policy,block_strategy,route_strategy,schedule_type,auto_schedule_enabled,schedule_config,schedule_timezone,misfire_strategy,DATE_FORMAT(execution_authority_until,'%Y-%m-%dT%H:%i:%s.%fZ') AS execution_authority_until FROM scheduling_task WHERE id=? AND tenant_id <=> ? FOR UPDATE",id,tenant);
        if(rows.size()!=1)throw new org.springframework.security.access.AccessDeniedException("Exact schedule definition required");
        var row=rows.getFirst();var input=new StringBuilder();
        new TreeMap<>(row).forEach((k,v)->{String value=Objects.toString(v,"null");input.append(k).append(':').append(value.length()).append(':').append(value).append(';');});
        var facts=new LinkedHashMap<PolicyModel.Attribute,PolicyModel.Value>();
        for(String key:List.of("id","executor","created_by"))facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Text(Objects.toString(row.get(key),"")));
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"task_id"),new PolicyModel.Text(Long.toString(id)));
        return new Actual(id,tenant,row.get("revision").toString(),hash(input.toString()),facts);
    }
    /** A task definition within one immutable published graph; never a standalone task permission. */
    public Actual graphTaskDefinition(long version,long task,Long tenant,Actual graph){
        if(graph.id()!=version || !Objects.equals(graph.tenant(),tenant))throw new org.springframework.security.access.AccessDeniedException("Exact graph context required");
        var nodes=jdbc.queryForList("SELECT id FROM scheduling_chain_node WHERE chain_version_id=? AND task_id=? AND node_type='TASK' AND tenant_id <=> ? ORDER BY id FOR UPDATE",version,task,tenant);
        if(nodes.isEmpty() || nodes.size()>514)throw new org.springframework.security.access.AccessDeniedException("Task must belong to the captured published graph");
        var actual=definition(task,tenant);var facts=new LinkedHashMap<>(actual.facts());
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"chain_id"),Objects.requireNonNull(graph.facts().get(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"chain_id"))));
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"chain_version_id"),new PolicyModel.Text(Long.toString(version)));
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"version_revision"),new PolicyModel.Text(graph.revision()));
        return new Actual(task,tenant,actual.revision(),hash(actual.hash()+":"+graph.hash()),Map.copyOf(facts));
    }
    public Actual graphDefinition(long version,Long tenant){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Graph delegation requires transaction");
        var markerBudget=jdbc.queryForList("SELECT COALESCE(OCTET_LENGTH(definition),0) bytes FROM scheduling_chain_version WHERE id=? AND tenant_id <=> ? FOR UPDATE",version,tenant);
        if(markerBudget.size()!=1 || ((Number)markerBudget.getFirst().get("bytes")).longValue()>128)throw new org.springframework.security.access.AccessDeniedException("Native graph marker transfer budget exceeded");
        var nodeBudget=jdbc.queryForMap("SELECT COUNT(*) n,COALESCE(SUM(COALESCE(OCTET_LENGTH(override_params),0)+COALESCE(OCTET_LENGTH(meta),0)+COALESCE(OCTET_LENGTH(control_config),0)+COALESCE(OCTET_LENGTH(name),0)),0) bytes FROM scheduling_chain_node WHERE chain_version_id=? AND tenant_id <=> ?",version,tenant);
        var edgeBudget=jdbc.queryForMap("SELECT COUNT(*) n,COALESCE(SUM(COALESCE(OCTET_LENGTH(`condition`),0)+OCTET_LENGTH(from_node_code)+OCTET_LENGTH(to_node_code)),0) bytes FROM scheduling_chain_edge WHERE chain_version_id=? AND tenant_id <=> ?",version,tenant);
        if(((Number)nodeBudget.get("n")).longValue()>514 || ((Number)edgeBudget.get("n")).longValue()>5120 || ((Number)nodeBudget.get("bytes")).longValue()+((Number)edgeBudget.get("bytes")).longValue()>524288)throw new org.springframework.security.access.AccessDeniedException("Graph delegation transfer budget exceeded");
        var rows=jdbc.queryForList("SELECT v.id,v.chain_id,v.published_body_revision version_revision,v.definition,v.status,v.activated_at,c.enabled,c.created_by,c.code,c.name,c.description,c.chain_params,c.parameter_strategy,c.batch_date_offset,c.cron_timezone,DATE_FORMAT(c.execution_authority_until,'%Y-%m-%dT%H:%i:%s.%fZ') execution_authority_until,c.execution_strategy,c.failure_schedule_strategy,c.misfire_strategy FROM scheduling_chain_version v JOIN scheduling_chain c ON c.id=v.chain_id AND c.tenant_id <=> v.tenant_id WHERE v.id=? AND v.tenant_id <=> ? FOR UPDATE",version,tenant);
        if(rows.size()!=1 || rows.getFirst().get("activated_at")==null || !Set.of("ACTIVE","ARCHIVED").contains(rows.getFirst().get("status")))throw new org.springframework.security.access.AccessDeniedException("Published enabled graph definition required");
        var marker=json(Objects.toString(rows.getFirst().get("definition"),"{}"));
        if(!new HashSet<>(marker.propertyNames()).equals(Set.of("editor")) || !"diagram-js".equals(marker.path("editor").asString()) || rows.getFirst().get("version_revision")==null)throw new org.springframework.security.access.AccessDeniedException("Only native immutable published graph bodies may be delegated");
        var nodes=jdbc.queryForList("SELECT id,node_code,node_type,task_id,child_version_id,name,override_params,timeout_sec,max_retry,parallel_group,meta,control_config FROM scheduling_chain_node WHERE chain_version_id=? AND tenant_id <=> ? ORDER BY id FOR UPDATE",version,tenant);
        var edges=jdbc.queryForList("SELECT id,from_node_code,to_node_code,edge_type,`condition` FROM scheduling_chain_edge WHERE chain_version_id=? AND tenant_id <=> ? ORDER BY id FOR UPDATE",version,tenant);
        if(nodes.isEmpty()||nodes.size()>514||edges.size()>5120)throw new org.springframework.security.access.AccessDeniedException("Graph delegation exceeds object budget");
        var input=new StringBuilder();var stable=new LinkedHashMap<>(rows.getFirst());stable.remove("enabled");stable.remove("status");append(input,stable);nodes.forEach(row->append(input,row));edges.forEach(row->append(input,row));
        if(input.length()>524288)throw new org.springframework.security.access.AccessDeniedException("Graph delegation exceeds input budget");
        var facts=new LinkedHashMap<PolicyModel.Attribute,PolicyModel.Value>();
        for(String key:List.of("id","chain_id","version_revision","created_by"))facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Text(Objects.toString(rows.getFirst().get(key),"")));
        return new Actual(version,tenant,rows.getFirst().get("version_revision").toString(),hash(input.toString()),facts);
    }
    private static void append(StringBuilder input,Map<String,Object> fields){new TreeMap<>(fields).forEach((k,v)->{String value=Objects.toString(v,"null");input.append(k).append(':').append(value.length()).append(':').append(value).append(';');});}
    public Actual current(long id, Long tenant) {
        if(!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Execution facts require transaction");
        var budget=jdbc.queryForList("SELECT COALESCE(OCTET_LENGTH(params),0)+COALESCE(OCTET_LENGTH(execution_snapshot),0) bytes FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ? FOR UPDATE",id,tenant);
        if(budget.size()!=1 || ((Number)budget.getFirst().get("bytes")).longValue()>393216)throw new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.EXECUTION_INPUT_UNAVAILABLE,"Execution input transfer budget exceeded");
        var rows=jdbc.queryForList("SELECT i.id,i.tenant_id,i.task_id,i.chain_id,i.chain_version_id,i.node_code,i.node_type,i.params,i.execution_snapshot,r.status run_status,COALESCE(t.revision,v.published_body_revision) revision,t.enabled,t.executor,COALESCE(t.created_by,c.created_by) created_by,c.revision root_revision,v.published_body_revision version_revision,c.enabled chain_enabled,v.status version_status,v.activated_at,c.code chain_code,c.name chain_name,c.description chain_description,c.chain_params,c.parameter_strategy,c.batch_date_offset,c.cron_timezone,DATE_FORMAT(c.execution_authority_until,'%Y-%m-%dT%H:%i:%s.%fZ') execution_authority_until,c.execution_strategy,c.failure_schedule_strategy,c.misfire_strategy FROM scheduling_task_instance i LEFT JOIN scheduling_chain_run r ON r.id=i.chain_run_id AND r.tenant_id <=> i.tenant_id LEFT JOIN scheduling_task t ON t.id=i.task_id AND t.tenant_id <=> i.tenant_id LEFT JOIN scheduling_chain c ON c.id=i.chain_id AND c.tenant_id <=> i.tenant_id LEFT JOIN scheduling_chain_version v ON v.id=i.chain_version_id AND v.chain_id=c.id AND v.tenant_id <=> i.tenant_id WHERE i.id=? AND i.tenant_id <=> ? FOR UPDATE",id,tenant);
        if(rows.size()!=1)throw new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.EXECUTION_OBJECT_UNAVAILABLE,"Exact scoped execution instance required");
        var row=rows.getFirst();
        if("CANCELLED".equals(row.get("run_status")))throw new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.EXECUTION_RUN_CANCELLED,"Cancelled run cannot execute or acquire another lease");
        if("TASK".equals(row.get("node_type")) && (!enabled(row.get("enabled")) || row.get("executor")==null))throw new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.EXECUTION_TASK_UNAVAILABLE,"Native execution task disabled or missing");
        if(row.get("chain_id")!=null && (row.get("version_revision")==null || row.get("activated_at")==null || !Set.of("ACTIVE","ARCHIVED").contains(row.get("version_status"))))throw new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.EXECUTION_GRAPH_UNAVAILABLE,"Exact published chain execution required");
        if(row.get("execution_snapshot")==null || row.get("revision")==null)throw new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.EXECUTION_INPUT_UNAVAILABLE,"Native immutable execution input required");
        var input=new StringBuilder();
        for(String key:List.of("task_id","chain_id","chain_version_id","version_revision","node_code","node_type","params","execution_snapshot","chain_code","chain_name","chain_description","chain_params","parameter_strategy","batch_date_offset","cron_timezone","execution_strategy","failure_schedule_strategy","misfire_strategy")) {
            var value=Objects.toString(row.get(key),"null");input.append(key).append(':').append(value.length()).append(':').append(value).append(';');
        }
        var facts=new LinkedHashMap<PolicyModel.Attribute,PolicyModel.Value>();
        for(String key:List.of("id","task_id","chain_id","chain_version_id","root_revision","version_revision","chain_enabled","executor","created_by")){String value=Objects.toString(row.get(key),null);if(value!=null&&!value.isBlank())facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Text(value));}
        return new Actual(id,tenant,row.get("revision").toString(),hash(input.toString()),facts);
    }
    @Override public boolean supportsScheduleConsent(List<DelegationAuthority.Binding> bindings,java.time.Instant until,String workload){
        if(!"scheduling-worker".equals(workload)||until==null||bindings.isEmpty())return false;
        var first=bindings.getFirst();Long tenant=first.scopeId();
        if(bindings.stream().anyMatch(b->b.subjectId()!=first.subjectId()||!b.scopeType().equals(first.scopeType())||!Objects.equals(b.scopeId(),tenant)||!Set.of(RESOURCE,("scheduling-cover")).contains(b.resourceType())))return false;
        if(RESOURCE.equals(first.resourceType()) && first.resourceId().matches("task:[1-9][0-9]{0,18}") && bindings.stream().noneMatch(b->b.resourceId().startsWith("version:"))){
            long task=Long.parseLong(first.resourceId().substring(5));var rows=jdbc.queryForList("SELECT enabled,auto_schedule_enabled,schedule_type,schedule_config,DATE_FORMAT(execution_authority_until,'%Y-%m-%dT%H:%i:%s.%fZ') AS execution_authority_until FROM scheduling_task WHERE id=? AND tenant_id <=> ? FOR UPDATE",task,tenant);
            if(rows.size()!=1)return false;var row=rows.getFirst();
            if(!enabled(row.get("enabled"))||!enabled(row.get("auto_schedule_enabled"))||"NONE".equals(row.get("schedule_type"))||row.get("schedule_config")==null||!until.equals(consentUntil(row.get("execution_authority_until"))))return false;
            var actual=definition(task,tenant);var expected=new ArrayList<DelegationAuthority.Binding>();expected.add(new DelegationAuthority.Binding(first.subjectId(),first.scopeType(),tenant,registry.requireExecutionPoint((tenant==null?"platform.":"tenant.")+"scheduling.task.execute").action(),RESOURCE,"task:"+task,actual.revision(),actual.hash()));
            if("COVER".equals(jdbc.queryForObject("SELECT block_strategy FROM scheduling_task WHERE id=? AND tenant_id <=> ? FOR UPDATE",String.class,task,tenant)))expected.add(SchedulingCoverBindings.template(registry,this,task,tenant,first.subjectId()));
            return expected.size()==bindings.size()&&new HashSet<>(expected).equals(new HashSet<>(bindings));
        }
        int matches=0;
        for(var binding:bindings){
            if(!binding.resourceId().matches("version:[1-9][0-9]{0,18}"))continue;
            long version=Long.parseLong(binding.resourceId().substring(8));
            var rows=jdbc.queryForList("SELECT c.enabled,c.cron_expression,c.fixed_rate_seconds,DATE_FORMAT(c.execution_authority_until,'%Y-%m-%dT%H:%i:%s.%fZ') execution_authority_until,v.status FROM scheduling_chain_version v JOIN scheduling_chain c ON c.id=v.chain_id AND c.tenant_id <=> v.tenant_id WHERE v.id=? AND v.tenant_id <=> ? FOR UPDATE",version,tenant);
            if(rows.size()!=1)continue;var row=rows.getFirst();
            if(!enabled(row.get("enabled"))||!"ACTIVE".equals(row.get("status"))||row.get("cron_expression")==null&&row.get("fixed_rate_seconds")==null||!until.equals(consentUntil(row.get("execution_authority_until"))))continue;
            var actual=new SchedulingGraphDelegation(jdbc.getDataSource(),this).bindings(version,tenant,first.subjectId());
            if(actual.size()==bindings.size()&&new HashSet<>(actual).equals(new HashSet<>(bindings)))matches++;
        }
        return matches==1;
    }
    private static java.time.Instant consentUntil(Object value){if(value==null)return null;if(value instanceof String text)return java.time.Instant.parse(text);return value instanceof java.time.LocalDateTime local?local.toInstant(java.time.ZoneOffset.UTC):((java.sql.Timestamp)value).toLocalDateTime().toInstant(java.time.ZoneOffset.UTC);}
    private static boolean enabled(Object value){return Boolean.TRUE.equals(value)||value instanceof Number n&&n.intValue()==1;}
    private static String hash(String input){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    @Override public Resource resolve(DelegationAuthority.Binding binding,DelegationAuthority.Stage stage) {
        return resolve(binding,stage,new HashMap<>());
    }
    @Override public Map<DelegationAuthority.Binding,Resolved> resolveBatch(List<DelegationAuthority.Binding> bindings,DelegationAuthority.Stage stage){
        Objects.requireNonNull(stage);var result=new LinkedHashMap<DelegationAuthority.Binding,Resolved>();var graphs=new HashMap<String,Actual>();
        for(var binding:bindings){if(binding==null || result.containsKey(binding))throw new IllegalArgumentException("Unique graph bindings required");result.put(binding,new Resolved(resolve(binding,stage,graphs),sourceRanges(binding,stage)));}
        return Map.copyOf(result);
    }
    private Actual phaseGraph(long version,Long tenant,Map<String,Actual> graphs){return graphs.computeIfAbsent(Objects.toString(tenant,"PLATFORM")+":"+version,key->graphDefinition(version,tenant));}
    private Resource resolve(DelegationAuthority.Binding binding,DelegationAuthority.Stage stage,Map<String,Actual> graphs) {
        if(!RESOURCE.equals(binding.resourceType()) || !actions().contains(binding.action()) || !binding.resourceId().matches("((task:|version:|control-run:|control-instance:)?[1-9][0-9]{0,18}|graph-task:[1-9][0-9]{0,18}:[1-9][0-9]{0,18})"))throw new org.springframework.security.access.AccessDeniedException("Exact execution binding required");
        boolean control=binding.resourceId().startsWith("control-");
        var configured=registry.requireAction(binding.action());
        boolean platform="PLATFORM".equals(binding.scopeType());
        String prefix=(platform?"platform.":"tenant.")+"scheduling.";
        var exactPoints=configured.executionPoints().stream().filter(p->p.startsWith(prefix)).toList();
        if(exactPoints.size()!=1)throw new org.springframework.security.access.AccessDeniedException("Unambiguous execution action scope required");
        String point=exactPoints.getFirst();
        if(control==point.endsWith(".execute"))throw new org.springframework.security.access.AccessDeniedException("Execution and control resource purposes cannot be interchanged");
        boolean graphTask=binding.resourceId().startsWith("graph-task:");
        if(graphTask && !point.equals(prefix+"task.execute"))throw new org.springframework.security.access.AccessDeniedException("Graph task binding requires task execution purpose");
        var parts=graphTask?binding.resourceId().split(":"):null;
        var actual=graphTask?graphTaskDefinition(Long.parseLong(parts[1]),Long.parseLong(parts[2]),binding.scopeId(),phaseGraph(Long.parseLong(parts[1]),binding.scopeId(),graphs)):binding.resourceId().startsWith("control-run:")?control(Long.parseLong(binding.resourceId().substring(12)),binding.scopeId(),true):binding.resourceId().startsWith("control-instance:")?control(Long.parseLong(binding.resourceId().substring(17)),binding.scopeId(),false):binding.resourceId().startsWith("task:")?definition(Long.parseLong(binding.resourceId().substring(5)),binding.scopeId()):binding.resourceId().startsWith("version:")?phaseGraph(Long.parseLong(binding.resourceId().substring(8)),binding.scopeId(),graphs):current(Long.parseLong(binding.resourceId()),binding.scopeId());
        if(!actual.revision().equals(binding.resourceRevision()) || !actual.hash().equals(binding.inputHash()))throw new org.springframework.security.access.AccessDeniedException("Execution definition or immutable input changed");
        return new Resource(point,binding.resourceId(),actual.revision(),actual.hash(),actual.facts());
    }
    @Override public boolean admitsDerived(List<DelegationAuthority.Binding> parent,DelegationAuthority.Binding child){
        if(!child.resourceId().matches("[1-9][0-9]{0,18}"))return false;
        var relation=jdbc.queryForList("SELECT i.task_id,i.chain_run_id,i.chain_version_id,i.node_type,i.params,i.execution_snapshot,t.params task_params,t.executor,t.param_schema FROM scheduling_task_instance i LEFT JOIN scheduling_task t ON t.id=i.task_id AND t.tenant_id <=> i.tenant_id WHERE i.id=? AND i.tenant_id <=> ? FOR UPDATE",Long.parseLong(child.resourceId()),child.scopeId());
        if(relation.size()!=1)return false;
        var row=relation.getFirst();boolean task="TASK".equals(row.get("node_type"));
        if(task){
            var snapshot=NativeExecutionSnapshotCodec.read(Objects.toString(row.get("execution_snapshot"),null),((Number)row.get("task_id")).longValue());
            if(!snapshot.getTaskType().getExecutor().equals(row.get("executor")) || !json(snapshot.getTask().getParams()).equals(json(Objects.toString(row.get("task_params"),"{}")))
                || !nullableJson(snapshot.getTaskType().getParamSchema()).equals(nullableJson(Objects.toString(row.get("param_schema"),null))))return false;
        }
        if(row.get("chain_run_id")==null){
            if(!task || !json(Objects.toString(row.get("params"),"{}")).equals(json(Objects.toString(row.get("task_params"),"{}"))))return false;
            String target="task:"+row.get("task_id");
            return parent.stream().anyMatch(p->p.resourceId().equals(target)&&p.resourceRevision().equals(child.resourceRevision())&&p.action().equals(child.action()));
        }
        String version="version:"+row.get("chain_version_id");
        if(parent.stream().noneMatch(p->p.resourceId().equals(version)&&registry.requireAction(p.action()).executionPoints().contains((p.scopeType().equals("PLATFORM")?"platform.":"tenant.")+"scheduling.chain.execute")))return false;
        var graph=jdbc.queryForList("SELECT i.params,n.override_params,r.chain_params_snapshot,r.batch_date,r.parent_instance_id,c.chain_params,c.parameter_strategy FROM scheduling_task_instance i JOIN scheduling_chain_run r ON r.id=i.chain_run_id AND r.tenant_id <=> i.tenant_id JOIN scheduling_chain c ON c.id=r.chain_id AND c.tenant_id <=> r.tenant_id JOIN scheduling_chain_node n ON n.chain_version_id=i.chain_version_id AND n.node_code=i.node_code AND n.tenant_id <=> i.tenant_id AND n.node_type=i.node_type AND n.task_id <=> i.task_id WHERE i.id=? AND i.tenant_id <=> ? FOR UPDATE",Long.parseLong(child.resourceId()),child.scopeId());
        if(graph.size()!=1)return false;
        var fields=graph.getFirst();var expected="NONE".equals(fields.get("parameter_strategy"))?JSON.createObjectNode():(tools.jackson.databind.node.ObjectNode)json(Objects.toString(fields.get("chain_params"),"{}"));
        expected.put("batchDate",fields.get("batch_date").toString());
        if(fields.get("parent_instance_id")!=null){var inherited=jdbc.queryForList("SELECT params FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ? FOR UPDATE",String.class,fields.get("parent_instance_id"),child.scopeId());if(inherited.size()!=1)return false;merge(expected,json(inherited.getFirst()));}
        if(!expected.equals(json(Objects.toString(fields.get("chain_params_snapshot"),"{}"))))return false;
        var params=task?(tools.jackson.databind.node.ObjectNode)json(Objects.toString(row.get("task_params"),"{}")):JSON.createObjectNode();merge(params,expected);merge(params,json(Objects.toString(fields.get("override_params"),"{}")));
        if(!params.equals(json(Objects.toString(fields.get("params"),"{}"))))return false;
        return registry.requireAction(child.action()).executionPoints().contains((child.scopeType().equals("PLATFORM")?"platform.":"tenant.")+"scheduling.chain.execute") || task&&parent.stream().anyMatch(p->p.resourceId().equals("graph-task:"+row.get("chain_version_id")+":"+row.get("task_id"))&&p.resourceRevision().equals(child.resourceRevision())&&p.action().equals(child.action()));
    }
    private static final tools.jackson.databind.ObjectMapper JSON=tools.jackson.databind.json.JsonMapper.builder().enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static tools.jackson.databind.JsonNode json(String text){var value=JSON.readTree(text);if(value==null || !value.isObject())throw new org.springframework.security.access.AccessDeniedException("Typed business parameters required");return value;}
    private static tools.jackson.databind.JsonNode nullableJson(String text){return text==null?JSON.nullNode():json(text);}
    private static void merge(tools.jackson.databind.node.ObjectNode target,tools.jackson.databind.JsonNode source){for(String key:source.propertyNames())target.set(key,source.get(key));}
public com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry operationRegistry(){return registry;}
}
