package com.tiny.platform.infrastructure.scheduling.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.*;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Current source fences and row policy filtering before any task state leaves the application. */
public final class JdbcSchedulingRuntimeQueries implements SchedulingRuntimeQueries {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final TransactionTemplate transaction;
    private final JdbcPlatformRoleGrantFence platformSources;
    private final JdbcTenantRoleGrantFence tenantSources;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness;private final Clock clock;
    private final Consumer<List<PbacExecutionService.AuditRecord>> audit;
    private record Context(long actor, Long tenant, boolean platform, PolicyModel.Scope scope, String verb,
                           PolicyRelease release, PolicyBundle bundle, List<PolicyModel.Grant> grants, Instant observed, Instant expires,
                           Map<PolicyModel.Attribute,PolicyModel.Value> facts) {}

    public JdbcSchedulingRuntimeQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source, PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
                                 OperationRegistry registry, Clock clock, ZoneId zone,
                                 Consumer<List<PbacExecutionService.AuditRecord>> audit) {
        jdbc = new JdbcTemplate(source); jdbc.setQueryTimeout(5); named = new NamedParameterJdbcTemplate(jdbc);
        transaction = new TransactionTemplate(manager); transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ); transaction.setTimeout(10);
        platformSources = new JdbcPlatformRoleGrantFence(source, zone, clock); tenantSources = new JdbcTenantRoleGrantFence(source, zone, clock);
        this.releases = Objects.requireNonNull(releases); this.registry = Objects.requireNonNull(registry);
        this.freshness=Objects.requireNonNull(freshness);this.clock= Objects.requireNonNull(clock); this.audit = Objects.requireNonNull(audit);
    }
    @Override public Page runs(Runs q,int page,int size){
        Objects.requireNonNull(q);budget(page,size);id(q.chainId());filterValue(q.status());filterValue(q.triggerType());filterValue(q.runNo());window(q.from(),q.to());
        return execute(platform(),"run:list",c->page(c,false,q.chainId(),null,null,q.status(),q.triggerType(),q.runNo(),null,null,null,q.from(),q.to(),page,size));
    }
    @Override public Page instances(Instances q,int page,int size){
        Objects.requireNonNull(q);budget(page,size);id(q.taskId());id(q.chainId());id(q.runId());filterValue(q.status());filterValue(q.worker());filterValue(q.source());window(q.from(),q.to());if(q.mode()!=null&&!Set.of("BEAN","SHELL","HTTP","GRPC").contains(q.mode()))throw new IllegalArgumentException("Invalid execution mode");
        return execute(platform(),"instance:list",c->page(c,true,q.chainId(),q.runId(),q.taskId(),q.status(),null,null,q.mode(),q.worker(),q.source(),q.from(),q.to(),page,size));
    }
    @Override public Map<String,Object> run(String chainId,String runId){id(chainId);requiredId(runId);return execute(platform(),"run:read",c->detail(c,false,chainId,null,runId));}
    @Override public Map<String,Object> instance(String chainId,String runId,String instanceId){id(chainId);id(runId);requiredId(instanceId);return execute(platform(),"instance:read",c->detail(c,true,chainId,runId,instanceId));}
    @Override public Map<String,Object> stats(String chainId){requiredId(chainId);return execute(platform(),"stats:read",c->{var f=filter(c,false,chainId,null,null,null,null,null);var result=named.queryForMap("SELECT CAST(COUNT(*) AS CHAR) total,CAST(COALESCE(SUM(a.status='SUCCESS'),0) AS CHAR) success,CAST(COALESCE(SUM(a.status IN ('FAILED','PARTIAL_FAILED')),0) AS CHAR) failed,AVG(TIMESTAMPDIFF(MICROSECOND,a.start_time,a.end_time)/1000) avgDurationMs FROM scheduling_chain_run a WHERE "+f.predicate(),f.parameters());var percentiles=named.queryForMap("SELECT MAX(CASE WHEN rn=CEIL(n*0.95) THEN durationMs END) p95DurationMs,MAX(CASE WHEN rn=CEIL(n*0.99) THEN durationMs END) p99DurationMs FROM (SELECT TIMESTAMPDIFF(MICROSECOND,a.start_time,a.end_time)/1000 durationMs,ROW_NUMBER() OVER(ORDER BY TIMESTAMPDIFF(MICROSECOND,a.start_time,a.end_time)) rn,COUNT(*) OVER() n FROM scheduling_chain_run a WHERE "+f.predicate()+" AND a.start_time IS NOT NULL AND a.end_time IS NOT NULL AND a.end_time>=a.start_time) ordered",f.parameters());result.putAll(percentiles);fresh(c);audit.accept(List.of(queryRecord(c,chainId,false)));return result;});}
    @Override public <T> T withLogAccess(String instanceId,java.util.function.Supplier<T> operation){requiredId(instanceId);Objects.requireNonNull(operation);return execute(platform(),"log:read",c->{detailSummary(c,instanceId);T result=operation.get();fresh(c);return result;});}
    @Override public Map<String,Object> log(String instanceId,Integer attempt,long after){
        requiredId(instanceId);if(after<0||attempt!=null&&attempt<1)throw new IllegalArgumentException("Invalid log cursor");
        return execute(platform(),"log:read",c->{var summary=detailSummary(c,instanceId);int current=Integer.parseInt(summary.get("attemptNo").toString()),selected=attempt==null?current:attempt;if(selected>current)throw new IllegalArgumentException("Attempt exceeds fixed instance");
            long bytes=Objects.requireNonNull(jdbc.queryForObject("SELECT COALESCE(SUM(COALESCE(OCTET_LENGTH(result),0)+COALESCE(OCTET_LENGTH(error_message),0)),0) FROM scheduling_task_history WHERE task_instance_id=? AND tenant_id <=> ?",Long.class,instanceId,c.tenant()));if(bytes>262144)throw new AccessDeniedException("Execution history exceeds transfer budget");
            var histories=jdbc.queryForList("SELECT attempt_no attempt,status,start_time startTime,end_time endTime,duration_ms durationMs,worker_id worker,result,error_message error FROM scheduling_task_history WHERE task_instance_id=? AND tenant_id <=> ? ORDER BY attempt_no LIMIT 128",instanceId,c.tenant());
            for(var row:histories)for(String key:List.of("result","error"))row.put(key,com.tiny.platform.infrastructure.scheduling.service.SchedulingExecutionLogStore.sanitize(text(row.get(key))));
            var logs=new com.tiny.platform.infrastructure.scheduling.service.SchedulingExecutionLogStore(jdbc);var events=logs.read(Long.valueOf(instanceId),selected,c.tenant(),after);var result=new LinkedHashMap<String,Object>();result.put("instance",summary);result.put("attempts",histories);result.put("selectedAttempt",selected);result.put("diagnostic",com.tiny.platform.infrastructure.scheduling.service.SchedulingExecutionLogStore.sanitize(jdbc.queryForObject("SELECT LEFT(error_message,4000) FROM scheduling_task_instance WHERE id=? AND tenant_id <=> ?",String.class,instanceId,c.tenant())));result.put("handler",logs.handlerStatus(Long.valueOf(instanceId),selected,c.tenant()));result.put("events",events);result.put("nextCursor",events.isEmpty()?Long.toString(after):events.getLast().get("id"));result.put("hasMore",events.size()==200);fresh(c);return result;
        });
    }
    private Map<String,Object> detailSummary(Context c,String instanceId){var f=filter(c,true,null,null,null,null,null,null);var p=new HashMap<>(f.parameters());p.put("id",instanceId);var rows=named.queryForList("SELECT "+columns(true)+" FROM scheduling_task_instance a WHERE "+f.predicate()+" AND a.id=:id FOR SHARE",p);if(rows.size()!=1)throw new AccessDeniedException("Log instance unavailable");var records=new ArrayList<PbacExecutionService.AuditRecord>();try{var value=view(rows.getFirst());authorize(c,value,records);var result=new LinkedHashMap<>(value.fields());result.put("controlCleanup",controlCleanup(instanceId,c.tenant()));return result;}finally{if(!records.isEmpty())audit.accept(List.copyOf(records));}}
    private static boolean platform(){return "PLATFORM".equals(TenantContext.getActiveScopeType());}
    private static void budget(int page,int size){if(page<0||size<1||size>200||(long)page*size>100000)throw new IllegalArgumentException("Runtime page exceeds budget");}
    private static void id(String value){if(value!=null)requiredId(value);}
    private static void requiredId(String value){if(value==null||!value.matches("[1-9][0-9]{0,18}")||new java.math.BigInteger(value).compareTo(java.math.BigInteger.valueOf(Long.MAX_VALUE))>0)throw new IllegalArgumentException("Canonical runtime identifier required");}
    private static LocalDateTime time(String value,boolean end){if(value.length()>32)throw new IllegalArgumentException("Invalid runtime time filter");return value.length()==10?(end?LocalDate.parse(value).atTime(23,59,59,999999000):LocalDate.parse(value).atStartOfDay()):LocalDateTime.parse(value);}
    private static void window(String from,String to){try{var a=from==null?null:time(from,false);var b=to==null?null:time(to,true);if(a!=null&&b!=null&&a.isAfter(b))throw new IllegalArgumentException("Runtime window inverted");}catch(java.time.DateTimeException failure){throw new IllegalArgumentException("Invalid runtime time filter",failure);}}
    private static void filterValue(String value){if(value!=null&&(value.isBlank()||value.length()>128))throw new IllegalArgumentException("Invalid runtime filter");}
    private <T>T execute(boolean platform,String verb,java.util.function.Function<Context,T> operation) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Task query must own its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth),tenant=TenantContext.getActiveTenantId();
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current task identity required");
        boolean exact=platform?"PLATFORM".equals(TenantContext.getActiveScopeType())&&tenant==null&&TenantContext.getActiveScopeId()==null&&ActiveTenantResponseSupport.resolveActiveTenantId(auth)==null:
            "TENANT".equals(TenantContext.getActiveScopeType())&&tenant!=null&&tenant>0&&tenant.equals(TenantContext.getActiveScopeId())&&tenant.equals(ActiveTenantResponseSupport.resolveActiveTenantId(auth));
        if(!exact)throw new AccessDeniedException("Exact task query scope required");
        String action=((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|log:read" -> Set.of("tenant.scheduling.log.read"); case "false|run:list" -> Set.of("tenant.scheduling.run.list"); case "false|instance:read" -> Set.of("tenant.scheduling.instance.read"); case "false|run:read" -> Set.of("tenant.scheduling.run.read"); case "false|stats:read" -> Set.of("tenant.scheduling.stats.read"); case "false|instance:list" -> Set.of("tenant.scheduling.instance.list"); case "true|log:read" -> Set.of("platform.scheduling.log.read"); case "true|run:list" -> Set.of("platform.scheduling.run.list"); case "true|instance:read" -> Set.of("platform.scheduling.instance.read"); case "true|run:read" -> Set.of("platform.scheduling.run.read"); case "true|stats:read" -> Set.of("platform.scheduling.stats.read"); case "true|instance:list" -> Set.of("platform.scheduling.instance.list"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":tenant.toString());
        try{return transaction.execute(tx->{var release=releases.readActiveForExecution();
            if(platform)return platformSources.execute(actor,action,s->finish(context(actor,tenant,platform,scope,verb,release,s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil()),operation));
            return tenantSources.execute(actor,tenant,action,s->finish(context(actor,tenant,platform,scope,verb,release,s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil()),operation));
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current task source required",denied);}
    }
    private <T>T finish(Context c,java.util.function.Function<Context,T> operation){
        String action=((registry).requireExecutionPoints(switch(String.valueOf((c.platform())) + "|" + String.valueOf((c.verb()))){case "false|log:read" -> Set.of("tenant.scheduling.log.read"); case "false|run:list" -> Set.of("tenant.scheduling.run.list"); case "false|instance:read" -> Set.of("tenant.scheduling.instance.read"); case "false|run:read" -> Set.of("tenant.scheduling.run.read"); case "false|stats:read" -> Set.of("tenant.scheduling.stats.read"); case "false|instance:list" -> Set.of("tenant.scheduling.instance.list"); case "true|log:read" -> Set.of("platform.scheduling.log.read"); case "true|run:list" -> Set.of("platform.scheduling.run.list"); case "true|instance:read" -> Set.of("platform.scheduling.instance.read"); case "true|run:read" -> Set.of("platform.scheduling.run.read"); case "true|stats:read" -> Set.of("platform.scheduling.stats.read"); case "true|instance:list" -> Set.of("platform.scheduling.instance.list"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(c.scope(),action,("scheduling-runtime"),c.grants(),c.release().policies()))throw new AccessDeniedException("Current task policy required");
        T result=operation.apply(c);fresh(c);return result;
    }
    private Context context(long actor, Long tenant, boolean platform, PolicyModel.Scope scope, String verb, PolicyRelease release, List<PolicyModel.Grant> grants, Instant limit) {
        var now=clock.instant(); var proof=RecentAuthenticationFacts.evaluate(SecurityContextHolder.getContext().getAuthentication(),MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,freshness.sensitiveTotp());
        var policyRequest=new PolicyModel.Request(Long.toString(actor),scope,scope,((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|log:read" -> Set.of("tenant.scheduling.log.read"); case "false|run:list" -> Set.of("tenant.scheduling.run.list"); case "false|instance:read" -> Set.of("tenant.scheduling.instance.read"); case "false|run:read" -> Set.of("tenant.scheduling.run.read"); case "false|stats:read" -> Set.of("tenant.scheduling.stats.read"); case "false|instance:list" -> Set.of("tenant.scheduling.instance.list"); case "true|log:read" -> Set.of("platform.scheduling.log.read"); case "true|run:list" -> Set.of("platform.scheduling.run.list"); case "true|instance:read" -> Set.of("platform.scheduling.instance.read"); case "true|run:read" -> Set.of("platform.scheduling.run.read"); case "true|stats:read" -> Set.of("platform.scheduling.stats.read"); case "true|instance:list" -> Set.of("platform.scheduling.instance.list"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-runtime"),true,Map.of(),now);
        limit=PolicyFactDependencies.constrainDeadline(policyRequest,grants,release.policies(),release.platformConstraints(),proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),proof.validUntil()):Map.of(),limit);
        var result = new Context(actor,tenant,platform,scope,verb,release,release.compile(registry,Set.of()),grants,now,limit,Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(proof.state().name())));
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){ @Override public void beforeCommit(boolean readOnly){ fresh(result); } });
        return result;
    }
    private record Filter(String predicate,Map<String,Object> parameters) {}
    private Filter filter(Context c,boolean instance,String chainId,String runId,String taskId,String status,String triggerType,String runNo){return filter(c,instance,chainId,runId,taskId,status,triggerType,runNo,null,null,null,null,null);}
    private Filter filter(Context c,boolean instance,String chainId,String runId,String taskId,String status,String triggerType,String runNo,String mode,String worker,String source,String from,String to){
        var columns=new HashMap<PolicyModel.Attribute,String>();
        Map<String,String> common=Map.of("id","a.id","tenantId","a.tenant_id","chainId","a.chain_id","versionId","a.chain_version_id","createdBy","a.authorization_subject_id","status","a.status","triggerType","a.trigger_type","revision",instance?"a.command_revision":"a.lock_version");
        common.forEach((key,value)->columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),value));
        if(instance)Map.of("runId","a.chain_run_id","taskId","a.task_id","nodeCode","a.node_code","nodeType","a.node_type","attemptNo","a.attempt_no").forEach((key,value)->columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),value));
        var request=new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),((registry).requireExecutionPoints(switch(String.valueOf((c.platform())) + "|" + String.valueOf((c.verb()))){case "false|log:read" -> Set.of("tenant.scheduling.log.read"); case "false|run:list" -> Set.of("tenant.scheduling.run.list"); case "false|instance:read" -> Set.of("tenant.scheduling.instance.read"); case "false|run:read" -> Set.of("tenant.scheduling.run.read"); case "false|stats:read" -> Set.of("tenant.scheduling.stats.read"); case "false|instance:list" -> Set.of("tenant.scheduling.instance.list"); case "true|log:read" -> Set.of("platform.scheduling.log.read"); case "true|run:list" -> Set.of("platform.scheduling.run.list"); case "true|instance:read" -> Set.of("platform.scheduling.instance.read"); case "true|run:read" -> Set.of("platform.scheduling.run.read"); case "true|stats:read" -> Set.of("platform.scheduling.stats.read"); case "true|instance:list" -> Set.of("platform.scheduling.instance.list"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-runtime"),true,c.facts(),c.observed());
        var plan=new SqlPolicyQueryCompiler().compile(request,c.grants(),c.release().policies(),c.release().platformConstraints(),new SqlPolicyQueryCompiler.Bindings("a.tenant_id",columns,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("tenant.scheduling.instance.list").attributeSchema()),c.expires());
        var params=new HashMap<String,Object>(plan.parameters());params.put("tenant",c.tenant());String predicate="a.tenant_id <=> :tenant AND a.authorization_subject_id IS NOT NULL AND "+(instance?"a.authorization_delegation_id":"a.authorization_parent_id")+" IS NOT NULL AND ("+plan.predicate()+")";
        if(chainId!=null){predicate+=" AND a.chain_id=:chainId";params.put("chainId",chainId);}
        if(runId!=null){predicate+=" AND a.chain_run_id=:runId";params.put("runId",runId);}
        if(taskId!=null){predicate+=" AND a.task_id=:taskId";params.put("taskId",taskId);}
        if(status!=null){predicate+=" AND a.status=:status";params.put("status",status);}
        if(triggerType!=null){predicate+=" AND a.trigger_type=:triggerType";params.put("triggerType",triggerType);}
        if(runNo!=null){predicate+=" AND LOCATE(:runNo,a.run_no)>0";params.put("runNo",runNo);}
        if(worker!=null){predicate+=" AND a.routed_worker_id=:worker";params.put("worker",worker);}
        if(source!=null){if(source.equals("CHAIN"))predicate+=" AND a.chain_id IS NOT NULL";else{predicate+=" AND a.trigger_type=:source";params.put("source",source);}}
        if(mode!=null){String executor="JSON_UNQUOTE(JSON_EXTRACT(a.execution_snapshot,'$.taskType.executor'))";if(mode.equals("BEAN"))predicate+=" AND ("+executor+" LIKE 'bean:%' OR "+executor+" NOT LIKE '%:%')";else{predicate+=" AND "+executor+" LIKE :mode";params.put("mode",mode.toLowerCase(Locale.ROOT)+":%");}}
        String time=instance?"a.created_at":"a.start_time";
        if(from!=null){predicate+=" AND "+time+">=:from";params.put("from",time(from,false));}
        if(to!=null){predicate+=" AND "+time+"<=:to";params.put("to",time(to,true));}
        return new Filter(predicate,params);
    }
    private static String table(boolean instance){return instance?"scheduling_task_instance":"scheduling_chain_run";}
    private static String columns(boolean instance){return instance?"a.id,a.command_revision revision,a.tenant_id,a.chain_id,a.chain_run_id,a.chain_version_id,a.authorization_subject_id,a.task_id,a.node_code,a.node_type,a.child_run_id,(SELECT child.chain_id FROM scheduling_chain_run child WHERE child.id=a.child_run_id AND child.tenant_id <=> a.tenant_id AND child.authorization_parent_id IS NOT NULL AND child.authorization_subject_id IS NOT NULL) child_chain_id,a.attempt_no,a.locked_by worker,a.routed_worker_id,a.status,a.dispatch_state,a.dispatch_reason,a.dispatch_revision,a.dispatch_attempts,a.dispatch_next_at,a.dispatch_first_failure_at,a.dispatch_last_failure_at,a.trigger_type,a.scheduled_at,a.next_retry_at,LEFT(JSON_UNQUOTE(JSON_EXTRACT(a.execution_snapshot,'$.task.name')),128) name,LEFT(JSON_UNQUOTE(JSON_EXTRACT(a.execution_snapshot,'$.taskType.executor')),128) executor,a.created_at,a.updated_at":"a.id,a.lock_version revision,a.tenant_id,a.chain_id,a.chain_version_id,a.authorization_subject_id,a.run_no,a.status,a.trigger_type,a.start_time,a.end_time,a.created_at";}
    private Page page(Context c,boolean instance,String chainId,String runId,String taskId,String status,String triggerType,String runNo,String mode,String worker,String source,String from,String to,int page,int size){
        var f=filter(c,instance,chainId,runId,taskId,status,triggerType,runNo,mode,worker,source,from,to);var p=new HashMap<>(f.parameters());p.put("limit",size);p.put("offset",(long)page*size);
        long count=Objects.requireNonNull(named.queryForObject("SELECT COUNT(*) FROM "+table(instance)+" a WHERE "+f.predicate(),p,Long.class));
        var rows=named.queryForList("SELECT "+columns(instance)+" FROM "+table(instance)+" a WHERE "+f.predicate()+" ORDER BY a.id DESC LIMIT :limit OFFSET :offset",p);
        var records=new ArrayList<PbacExecutionService.AuditRecord>();
        try{var result=new ArrayList<Map<String,Object>>();for(var row:rows){var value=view(row);authorize(c,value,records);result.add(value.fields());}records.add(queryRecord(c,"query",false));fresh(c);return new Page(result,Long.toString(count),page,size);}finally{if(!records.isEmpty())audit.accept(List.copyOf(records));}
    }
    private Map<String,Object> detail(Context c,boolean instance,String chainId,String runId,String key){
        var f=filter(c,instance,chainId,runId,null,null,null,null);var p=new HashMap<>(f.parameters());p.put("id",key);
        String body=instance?"a.params,a.execution_snapshot,a.result,a.error_message":"a.chain_params_snapshot,a.failure_schedule_strategy_snapshot,a.metrics";
        String bytes=instance?"COALESCE(OCTET_LENGTH(a.params),0)+COALESCE(OCTET_LENGTH(a.execution_snapshot),0)+COALESCE(OCTET_LENGTH(a.result),0)+COALESCE(OCTET_LENGTH(a.error_message),0)":"COALESCE(OCTET_LENGTH(a.chain_params_snapshot),0)+COALESCE(OCTET_LENGTH(a.failure_schedule_strategy_snapshot),0)+COALESCE(OCTET_LENGTH(a.metrics),0)";
        var rows=named.queryForList("SELECT "+columns(instance)+","+bytes+" body_bytes FROM "+table(instance)+" a WHERE "+f.predicate()+" AND a.id=:id FOR SHARE",p);
        if(rows.size()!=1){audit.accept(List.of(queryRecord(c,key,true)));throw new AccessDeniedException("Runtime object unavailable");}
        var row=rows.getFirst();if(((Number)row.get("body_bytes")).longValue()>262144)throw new AccessDeniedException("Runtime body exceeds transfer budget");var records=new ArrayList<PbacExecutionService.AuditRecord>();
        try{var value=view(row);authorize(c,value,records);var privateBody=named.queryForMap("SELECT "+body+" FROM "+table(instance)+" a WHERE "+f.predicate()+" AND a.id=:id FOR SHARE",p);var result=new LinkedHashMap<>(value.fields());for(var field:privateBody.entrySet())result.put(camel(field.getKey()),text(field.getValue()));if(instance)result.put("controlCleanup",controlCleanup(key,c.tenant()));fresh(c);return result;}finally{if(!records.isEmpty())audit.accept(List.copyOf(records));}
    }
    /** Called only after the existing instance/log object PEP; no input or authority proof is exposed. */
    private Map<String,Object> controlCleanup(String instanceId,Long tenant){
        var rows=jdbc.queryForList("SELECT d.state,d.reason,d.revision,d.parent_state_revision,d.parent_status,d.child_run_id,d.attempts,d.next_at,d.first_failure_at,d.last_failure_at FROM scheduling_task_instance i JOIN scheduling_chain_run r ON r.id=i.chain_run_id AND r.tenant_id <=> i.tenant_id JOIN scheduling_control_cleanup_diagnostic d ON d.instance_id=i.id AND d.parent_state_revision=r.control_state_revision AND d.parent_run_id=r.id AND d.tenant_id <=> i.tenant_id AND d.child_run_id=i.child_run_id AND CAST(d.parent_status AS BINARY)=CAST(r.status AS BINARY) WHERE i.id=? AND i.tenant_id <=> ? FOR SHARE",instanceId,tenant);
        return rows.isEmpty()?null:view(rows.getFirst()).fields();
    }
    private void authorize(Context c,View row,List<PbacExecutionService.AuditRecord> records){
        var facts=new HashMap<>(c.facts());
        for(String key:List.of("id","chainId","runId","taskId","versionId","createdBy","status","triggerType","nodeCode","nodeType","attemptNo","revision")){Object value=row.fields().get(key);if(value!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(value.toString()));}
        if(row.fields().get("recordTenantId")!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("tenantId"))),new PolicyModel.Text(row.fields().get("recordTenantId").toString()));
        var snapshot=new PbacExecutionService.Snapshot(row.fields().get("id").toString(),new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),((registry).requireExecutionPoints(switch(String.valueOf((c.platform())) + "|" + String.valueOf((c.verb()))){case "false|log:read" -> Set.of("tenant.scheduling.log.read"); case "false|run:list" -> Set.of("tenant.scheduling.run.list"); case "false|instance:read" -> Set.of("tenant.scheduling.instance.read"); case "false|run:read" -> Set.of("tenant.scheduling.run.read"); case "false|stats:read" -> Set.of("tenant.scheduling.stats.read"); case "false|instance:list" -> Set.of("tenant.scheduling.instance.list"); case "true|log:read" -> Set.of("platform.scheduling.log.read"); case "true|run:list" -> Set.of("platform.scheduling.run.list"); case "true|instance:read" -> Set.of("platform.scheduling.instance.read"); case "true|run:read" -> Set.of("platform.scheduling.run.read"); case "true|stats:read" -> Set.of("platform.scheduling.stats.read"); case "true|instance:list" -> Set.of("platform.scheduling.instance.list"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-runtime"),true,facts,c.observed()),c.grants(),c.bundle(),c.release().epoch(),c.observed(),c.expires());
        new PbacExecutionService(registry,ignored->snapshot,clock,records::add,Map.of()).execute(new PbacExecutionService.Invocation((((c.platform())?"platform.":"tenant.")+"scheduling."+(c.verb()).replace(':','.')),row.fields().get("id").toString()),()->row);
    }
    private PbacExecutionService.AuditRecord queryRecord(Context c,String id,boolean denied){return new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation((((c.platform())?"platform.":"tenant.")+"scheduling."+(c.verb()).replace(':','.')),id),Long.toString(c.actor()),c.scope(),new PolicyModel.Decision(denied?PolicyModel.Outcome.DENY:PolicyModel.Outcome.ALLOW,denied?"OBJECT_NOT_VISIBLE":"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),c.release().epoch(),clock.instant());}
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,("scheduling-runtime"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private void fresh(Context c){if(clock.instant().isBefore(c.observed())||!clock.instant().isBefore(c.expires()))throw new AccessDeniedException("Task authority expired");}
    private record View(Map<String,Object> fields) {}
    private static View view(Map<String,Object> row){var result=new LinkedHashMap<String,Object>();for(var field:row.entrySet()){String key=field.getKey();if(key.equals("body_bytes"))continue;Object value=field.getValue();String target=switch(key){case "tenant_id"->"recordTenantId";case "authorization_subject_id"->"createdBy";case "chain_version_id"->"versionId";case "chain_run_id"->"runId";default->camel(key);};result.put(target,value instanceof java.sql.Timestamp time?time.toLocalDateTime():value==null?null:value.toString());}if(result.containsKey("runId"))result.put("chainRunId",result.get("runId"));if(result.containsKey("versionId"))result.put("chainVersionId",result.get("versionId"));if(row.containsKey("task_id")){result.put("commandRevision",result.get("revision"));if(row.get("attempt_no") instanceof Number attempt){result.put("attemptNo",attempt.intValue());result.put("attempt",attempt.intValue());}result.put("source",row.get("chain_id")!=null?"CHAIN":row.get("trigger_type"));result.put("dispatchStatus",row.get("status"));}return new View(result);}
    private static String camel(String key){var out=new StringBuilder();boolean upper=false;for(char ch:key.toCharArray()){if(ch=='_'){upper=true;continue;}out.append(upper?Character.toUpperCase(ch):ch);upper=false;}return out.toString();}
    private static String text(Object value){return value==null?null:value instanceof byte[] bytes?new String(bytes,java.nio.charset.StandardCharsets.UTF_8):value.toString();}
}
