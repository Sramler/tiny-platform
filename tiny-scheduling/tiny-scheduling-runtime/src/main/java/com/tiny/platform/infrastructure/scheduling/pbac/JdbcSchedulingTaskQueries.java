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
public final class JdbcSchedulingTaskQueries implements SchedulingTaskQueries {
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
                           PolicyRelease release, List<PolicyModel.Grant> grants, Instant observed, Instant expires,
                           Map<PolicyModel.Attribute,PolicyModel.Value> facts) {}

    public JdbcSchedulingTaskQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source, PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
                                 OperationRegistry registry, Clock clock, ZoneId zone,
                                 Consumer<List<PbacExecutionService.AuditRecord>> audit) {
        jdbc = new JdbcTemplate(source); jdbc.setQueryTimeout(5); named = new NamedParameterJdbcTemplate(jdbc);
        transaction = new TransactionTemplate(manager); transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ); transaction.setTimeout(10);
        platformSources = new JdbcPlatformRoleGrantFence(source, zone, clock); tenantSources = new JdbcTenantRoleGrantFence(source, zone, clock);
        this.releases = Objects.requireNonNull(releases); this.registry = Objects.requireNonNull(registry);
        this.freshness=Objects.requireNonNull(freshness);this.clock= Objects.requireNonNull(clock); this.audit = Objects.requireNonNull(audit);
    }
    @Override public Page list(boolean platform,String typeId,String code,String name,int page,int size) {
        if(page<0||size<1||size>200||(long)page*size>100000)throw new IllegalArgumentException("Task page exceeds budget");
        validateFilter(code);validateFilter(name);if(typeId!=null)canonicalId(typeId);
        return execute(platform,"list",c->query(c,typeId,code,name,page,size));
    }
    @Override public Detail read(boolean platform,String id) {
        if(id==null||!id.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical audit ID required");
        long key;try{key=Long.parseLong(id);}catch(NumberFormatException error){throw new IllegalArgumentException("Task ID exceeds range",error);}
        return execute(platform,"read",c->detail(c,key));
    }
    private static void validateFilter(String value){if(value!=null&&(value.isBlank()||value.length()>64))throw new IllegalArgumentException("Invalid audit filter");}
    private <T>T execute(boolean platform,String verb,java.util.function.Function<Context,T> operation) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Task query must own its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth),tenant=TenantContext.getActiveTenantId();
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current task identity required");
        boolean exact=platform?"PLATFORM".equals(TenantContext.getActiveScopeType())&&tenant==null&&TenantContext.getActiveScopeId()==null&&ActiveTenantResponseSupport.resolveActiveTenantId(auth)==null:
            "TENANT".equals(TenantContext.getActiveScopeType())&&tenant!=null&&tenant>0&&tenant.equals(TenantContext.getActiveScopeId())&&tenant.equals(ActiveTenantResponseSupport.resolveActiveTenantId(auth));
        if(!exact)throw new AccessDeniedException("Exact task query scope required");
        String action=((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.task.list"); case "false|read" -> Set.of("tenant.scheduling.task.read"); case "false|activate" -> Set.of("tenant.scheduling.task.activate"); case "false|delete" -> Set.of("tenant.scheduling.task.delete"); case "false|update" -> Set.of("tenant.scheduling.task.update"); case "false|create" -> Set.of("tenant.scheduling.task.create"); case "true|list" -> Set.of("platform.scheduling.task.list"); case "true|read" -> Set.of("platform.scheduling.task.read"); case "true|activate" -> Set.of("platform.scheduling.task.activate"); case "true|delete" -> Set.of("platform.scheduling.task.delete"); case "true|update" -> Set.of("platform.scheduling.task.update"); case "true|create" -> Set.of("platform.scheduling.task.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":tenant.toString());
        try{return transaction.execute(tx->{var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            if(platform)return platformSources.execute(actor,action,s->finish(context(actor,tenant,platform,scope,verb,release,s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil()),operation));
            return tenantSources.execute(actor,tenant,action,s->finish(context(actor,tenant,platform,scope,verb,release,s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil()),operation));
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current task source required",denied);}
    }
    private <T>T finish(Context c,java.util.function.Function<Context,T> operation){
        String action=((registry).requireExecutionPoints(switch(String.valueOf((c.platform())) + "|" + String.valueOf((c.verb()))){case "false|list" -> Set.of("tenant.scheduling.task.list"); case "false|read" -> Set.of("tenant.scheduling.task.read"); case "false|activate" -> Set.of("tenant.scheduling.task.activate"); case "false|delete" -> Set.of("tenant.scheduling.task.delete"); case "false|update" -> Set.of("tenant.scheduling.task.update"); case "false|create" -> Set.of("tenant.scheduling.task.create"); case "true|list" -> Set.of("platform.scheduling.task.list"); case "true|read" -> Set.of("platform.scheduling.task.read"); case "true|activate" -> Set.of("platform.scheduling.task.activate"); case "true|delete" -> Set.of("platform.scheduling.task.delete"); case "true|update" -> Set.of("platform.scheduling.task.update"); case "true|create" -> Set.of("platform.scheduling.task.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(c.scope(),action,("scheduling-task"),c.grants(),c.release().policies()))throw new AccessDeniedException("Current task policy required");
        T result=operation.apply(c);fresh(c);return result;
    }
    private Context context(long actor, Long tenant, boolean platform, PolicyModel.Scope scope, String verb, PolicyRelease release, List<PolicyModel.Grant> grants, Instant limit) {
        var now=clock.instant(); var proof=RecentAuthenticationFacts.evaluate(SecurityContextHolder.getContext().getAuthentication(),MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,freshness.sensitiveTotp());
        var policyRequest=new PolicyModel.Request(Long.toString(actor),scope,scope,((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.task.list"); case "false|read" -> Set.of("tenant.scheduling.task.read"); case "false|activate" -> Set.of("tenant.scheduling.task.activate"); case "false|delete" -> Set.of("tenant.scheduling.task.delete"); case "false|update" -> Set.of("tenant.scheduling.task.update"); case "false|create" -> Set.of("tenant.scheduling.task.create"); case "true|list" -> Set.of("platform.scheduling.task.list"); case "true|read" -> Set.of("platform.scheduling.task.read"); case "true|activate" -> Set.of("platform.scheduling.task.activate"); case "true|delete" -> Set.of("platform.scheduling.task.delete"); case "true|update" -> Set.of("platform.scheduling.task.update"); case "true|create" -> Set.of("platform.scheduling.task.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-task"),true,Map.of(),now);
        limit=PolicyFactDependencies.constrainDeadline(policyRequest,grants,release.policies(),release.platformConstraints(),proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),proof.validUntil()):Map.of(),limit);
        var result = new Context(actor,tenant,platform,scope,verb,release,grants,now,limit,Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(proof.state().name())));
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){ @Override public void beforeCommit(boolean readOnly){ fresh(result); } });
        return result;
    }
    private record Filter(String predicate,Map<String,Object> parameters) {}
    private Filter filter(Context c,String typeId,String code,String name){
        var columns=new HashMap<PolicyModel.Attribute,String>();Map.of("id","a.id","tenantId","a.tenant_id","code","a.code","executor","a.executor","createdBy","a.created_by","enabled","a.enabled","typeId","a.type_id","owner","a.owner","scheduleType","a.schedule_type","autoScheduleEnabled","a.auto_schedule_enabled").forEach((key,value)->columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),value));
        var request=new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),((registry).requireExecutionPoints(switch(String.valueOf((c.platform())) + "|" + String.valueOf((c.verb()))){case "false|list" -> Set.of("tenant.scheduling.task.list"); case "false|read" -> Set.of("tenant.scheduling.task.read"); case "false|activate" -> Set.of("tenant.scheduling.task.activate"); case "false|delete" -> Set.of("tenant.scheduling.task.delete"); case "false|update" -> Set.of("tenant.scheduling.task.update"); case "false|create" -> Set.of("tenant.scheduling.task.create"); case "true|list" -> Set.of("platform.scheduling.task.list"); case "true|read" -> Set.of("platform.scheduling.task.read"); case "true|activate" -> Set.of("platform.scheduling.task.activate"); case "true|delete" -> Set.of("platform.scheduling.task.delete"); case "true|update" -> Set.of("platform.scheduling.task.update"); case "true|create" -> Set.of("platform.scheduling.task.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-task"),true,c.facts(),c.observed());
        var plan=new SqlPolicyQueryCompiler().compile(request,c.grants(),c.release().policies(),c.release().platformConstraints(),new SqlPolicyQueryCompiler.Bindings("a.tenant_id",columns,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("tenant.scheduling.task.list").attributeSchema()),c.expires());
        var params=new HashMap<String,Object>(plan.parameters());params.put("tenant",c.tenant());String predicate="a.tenant_id <=> :tenant AND ("+plan.predicate()+")";
        if(typeId!=null){predicate+=" AND a.type_id=:typeId";params.put("typeId",typeId);}
        if(code!=null){predicate+=" AND LOCATE(LOWER(:code),LOWER(a.code))>0";params.put("code",code);}
        if(name!=null){predicate+=" AND LOCATE(LOWER(:name),LOWER(a.name))>0";params.put("name",name);}
        return new Filter(predicate,params);
    }
    private Page query(Context c,String typeId,String code,String name,int page,int size){
        var filter=filter(c,typeId,code,name);var params=new HashMap<>(filter.parameters());params.put("limit",size);params.put("offset",(long)page*size);
        // The owned RR snapshot binds count, page and object facts to one read view.
        long count=Objects.requireNonNull(named.queryForObject("SELECT COUNT(*) FROM scheduling_task a WHERE "+filter.predicate(),params,Long.class));
        var rows=named.queryForList("SELECT a.id,a.revision,a.tenant_id,a.type_id,a.code,a.name,a.executor,a.enabled,a.created_by,a.owner,a.timeout_sec,a.max_retry,a.concurrency_policy,a.block_strategy,a.route_strategy,a.schedule_type,a.auto_schedule_enabled,a.schedule_config,a.schedule_timezone,a.misfire_strategy,DATE_FORMAT(a.execution_authority_until,'%Y-%m-%dT%H:%i:%s.%fZ') execution_authority_until,a.next_trigger_at,a.created_at,a.updated_at FROM scheduling_task a WHERE "+filter.predicate()+" ORDER BY a.id DESC LIMIT :limit OFFSET :offset",params);
        var records=new ArrayList<PbacExecutionService.AuditRecord>();
        try{var result=new ArrayList<Map<String,Object>>();for(var row:rows){var value=view(row);authorize(c,value,records);result.add(value.fields());}records.add(queryRecord(c,"query",false));fresh(c);return new Page(result,Long.toString(count),page,size);}
        finally{if(!records.isEmpty())audit.accept(List.copyOf(records));}
    }
    private Detail detail(Context c,long id){
        var filter=filter(c,null,null,null);var params=new HashMap<>(filter.parameters());params.put("id",id);
        var rows=named.queryForList("SELECT a.id,a.revision,a.tenant_id,a.type_id,a.code,a.name,a.executor,a.enabled,a.created_by,a.owner,a.timeout_sec,a.max_retry,a.concurrency_policy,a.block_strategy,a.route_strategy,a.schedule_type,a.auto_schedule_enabled,a.schedule_config,a.schedule_timezone,a.misfire_strategy,DATE_FORMAT(a.execution_authority_until,'%Y-%m-%dT%H:%i:%s.%fZ') execution_authority_until,a.next_trigger_at,a.created_at,a.updated_at,COALESCE(OCTET_LENGTH(a.description),0)+COALESCE(OCTET_LENGTH(a.param_schema),0)+COALESCE(OCTET_LENGTH(a.params),0)+COALESCE(OCTET_LENGTH(a.retry_policy),0) detail_bytes FROM scheduling_task a WHERE "+filter.predicate()+" AND a.id=:id",params);
        if(rows.size()!=1){audit.accept(List.of(queryRecord(c,Long.toString(id),true)));throw new AccessDeniedException("Task record unavailable in current scope");}
        var row=rows.getFirst();if(row.get("detail_bytes") instanceof Number bytes&&bytes.longValue()>131072)throw new AccessDeniedException("Task detail exceeds transfer budget");
        var records=new ArrayList<PbacExecutionService.AuditRecord>();
        try{var value=view(row);authorize(c,value,records);var detail=named.queryForMap("SELECT a.description,a.params,a.param_schema,a.retry_policy FROM scheduling_task a WHERE "+filter.predicate()+" AND a.id=:id",params);fresh(c);return new Detail(value.fields(),text(detail.get("description")),text(detail.get("params")),text(detail.get("param_schema")),text(detail.get("retry_policy")));}
        finally{if(!records.isEmpty())audit.accept(List.copyOf(records));}
    }
    private void authorize(Context c,View row,List<PbacExecutionService.AuditRecord> records){
        var facts=new HashMap<>(c.facts());
        for(String key:List.of("id","code","executor","createdBy","typeId","owner","scheduleType")){Object value=row.fields().get(key);if(value!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(value.toString()));}
        for(String key:List.of("enabled","autoScheduleEnabled"))facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(Boolean.TRUE.equals(row.fields().get(key))?"1":"0"));
        if(row.fields().get("recordTenantId")!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("tenantId"))),new PolicyModel.Text(row.fields().get("recordTenantId").toString()));
        var snapshot=new PbacExecutionService.Snapshot(row.fields().get("id").toString(),new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),((registry).requireExecutionPoints(switch(String.valueOf((c.platform())) + "|" + String.valueOf((c.verb()))){case "false|list" -> Set.of("tenant.scheduling.task.list"); case "false|read" -> Set.of("tenant.scheduling.task.read"); case "false|activate" -> Set.of("tenant.scheduling.task.activate"); case "false|delete" -> Set.of("tenant.scheduling.task.delete"); case "false|update" -> Set.of("tenant.scheduling.task.update"); case "false|create" -> Set.of("tenant.scheduling.task.create"); case "true|list" -> Set.of("platform.scheduling.task.list"); case "true|read" -> Set.of("platform.scheduling.task.read"); case "true|activate" -> Set.of("platform.scheduling.task.activate"); case "true|delete" -> Set.of("platform.scheduling.task.delete"); case "true|update" -> Set.of("platform.scheduling.task.update"); case "true|create" -> Set.of("platform.scheduling.task.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-task"),true,facts,c.observed()),c.grants(),c.release().compile(registry,Set.of()),c.release().epoch(),c.observed(),c.expires());
        new PbacExecutionService(registry,ignored->snapshot,clock,records::add,Map.of()).execute(new PbacExecutionService.Invocation((((c.platform())?"platform.":"tenant.")+"scheduling.task."+(c.verb())),row.fields().get("id").toString()),()->row);
    }
    private PbacExecutionService.AuditRecord queryRecord(Context c,String id,boolean denied){return new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation((((c.platform())?"platform.":"tenant.")+"scheduling.task."+(c.verb())),id),Long.toString(c.actor()),c.scope(),new PolicyModel.Decision(denied?PolicyModel.Outcome.DENY:PolicyModel.Outcome.ALLOW,denied?"OBJECT_NOT_VISIBLE":"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),c.release().epoch(),clock.instant());}
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,("scheduling-task"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private void fresh(Context c){if(clock.instant().isBefore(c.observed())||!clock.instant().isBefore(c.expires()))throw new AccessDeniedException("Task authority expired");}
    private static View view(Map<String,Object> row){
        var fields=new LinkedHashMap<String,Object>();
        for(String entry:List.of("id:id","revision:revision","tenant_id:recordTenantId","type_id:typeId","code:code","name:name","executor:executor","created_by:createdBy","owner:owner","concurrency_policy:concurrencyPolicy","block_strategy:blockStrategy","route_strategy:routeStrategy","schedule_type:scheduleType","schedule_config:scheduleConfig","schedule_timezone:scheduleTimezone","misfire_strategy:misfireStrategy")){String[] pair=entry.split(":");fields.put(pair[1],text(row.get(pair[0])));}
        for(String entry:List.of("timeout_sec:timeoutSec","max_retry:maxRetry","next_trigger_at:nextTriggerAt","created_at:createdAt","updated_at:updatedAt")){String[] pair=entry.split(":");Object value=row.get(pair[0]);fields.put(pair[1],value instanceof java.sql.Timestamp date?date.toLocalDateTime():value);}
        for(String entry:List.of("enabled:enabled","auto_schedule_enabled:autoScheduleEnabled")){String[] pair=entry.split(":");Object value=row.get(pair[0]);fields.put(pair[1],value instanceof Boolean flag?flag:value!=null&&((Number)value).intValue()!=0);}
        Object deadline=row.get("execution_authority_until");fields.put("executionAuthorityUntil",deadline==null?null:java.time.Instant.parse(deadline.toString()).toString());
        return new View(fields);
    }
    private static String text(Object value){return value==null?null:value.toString();}
    private static void canonicalId(String value){if(!value.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical task type ID required");Long.parseLong(value);}
}
