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

/** Current source fences and row policy filtering before any chain state leaves the application. */
public final class JdbcSchedulingChainQueries implements SchedulingChainQueries {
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

    public JdbcSchedulingChainQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source, PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
                                 OperationRegistry registry, Clock clock, ZoneId zone,
                                 Consumer<List<PbacExecutionService.AuditRecord>> audit) {
        jdbc = new JdbcTemplate(source); jdbc.setQueryTimeout(5); named = new NamedParameterJdbcTemplate(jdbc);
        transaction = new TransactionTemplate(manager); transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ); transaction.setTimeout(10);
        platformSources = new JdbcPlatformRoleGrantFence(source, zone, clock); tenantSources = new JdbcTenantRoleGrantFence(source, zone, clock);
        this.releases = Objects.requireNonNull(releases); this.registry = Objects.requireNonNull(registry);
        this.freshness=Objects.requireNonNull(freshness);this.clock= Objects.requireNonNull(clock); this.audit = Objects.requireNonNull(audit);
    }
    @Override public Page list(boolean platform,String code,String name,int page,int size) {
        if(page<0||size<1||size>200||(long)page*size>100000)throw new IllegalArgumentException("Chain page exceeds budget");
        validateFilter(code);validateFilter(name);
        return execute(platform,"list",c->query(c,code,name,page,size));
    }
    @Override public Detail read(boolean platform,String id) {
        if(id==null||!id.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical audit ID required");
        long key;try{key=Long.parseLong(id);}catch(NumberFormatException error){throw new IllegalArgumentException("Chain ID exceeds range",error);}
        return execute(platform,"read",c->detail(c,key));
    }
    private static void validateFilter(String value){if(value!=null&&(value.isBlank()||value.length()>64))throw new IllegalArgumentException("Invalid audit filter");}
    private <T>T execute(boolean platform,String verb,java.util.function.Function<Context,T> operation) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Chain query must own its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth),tenant=TenantContext.getActiveTenantId();
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current chain identity required");
        boolean exact=platform?"PLATFORM".equals(TenantContext.getActiveScopeType())&&tenant==null&&TenantContext.getActiveScopeId()==null&&ActiveTenantResponseSupport.resolveActiveTenantId(auth)==null:
            "TENANT".equals(TenantContext.getActiveScopeType())&&tenant!=null&&tenant>0&&tenant.equals(TenantContext.getActiveScopeId())&&tenant.equals(ActiveTenantResponseSupport.resolveActiveTenantId(auth));
        if(!exact)throw new AccessDeniedException("Exact chain query scope required");
        String action=((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.chain.list"); case "false|read" -> Set.of("tenant.scheduling.chain.read"); case "false|activate" -> Set.of("tenant.scheduling.chain.activate"); case "false|delete" -> Set.of("tenant.scheduling.chain.delete"); case "false|update" -> Set.of("tenant.scheduling.chain.update"); case "false|create" -> Set.of("tenant.scheduling.chain.create"); case "true|list" -> Set.of("platform.scheduling.chain.list"); case "true|read" -> Set.of("platform.scheduling.chain.read"); case "true|activate" -> Set.of("platform.scheduling.chain.activate"); case "true|delete" -> Set.of("platform.scheduling.chain.delete"); case "true|update" -> Set.of("platform.scheduling.chain.update"); case "true|create" -> Set.of("platform.scheduling.chain.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":tenant.toString());
        try{return transaction.execute(tx->{var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            if(platform)return platformSources.execute(actor,action,s->finish(context(actor,tenant,platform,scope,verb,release,s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil()),operation));
            return tenantSources.execute(actor,tenant,action,s->finish(context(actor,tenant,platform,scope,verb,release,s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil()),operation));
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current chain source required",denied);}
    }
    private <T>T finish(Context c,java.util.function.Function<Context,T> operation){
        String action=((registry).requireExecutionPoints(switch(String.valueOf((c.platform())) + "|" + String.valueOf((c.verb()))){case "false|list" -> Set.of("tenant.scheduling.chain.list"); case "false|read" -> Set.of("tenant.scheduling.chain.read"); case "false|activate" -> Set.of("tenant.scheduling.chain.activate"); case "false|delete" -> Set.of("tenant.scheduling.chain.delete"); case "false|update" -> Set.of("tenant.scheduling.chain.update"); case "false|create" -> Set.of("tenant.scheduling.chain.create"); case "true|list" -> Set.of("platform.scheduling.chain.list"); case "true|read" -> Set.of("platform.scheduling.chain.read"); case "true|activate" -> Set.of("platform.scheduling.chain.activate"); case "true|delete" -> Set.of("platform.scheduling.chain.delete"); case "true|update" -> Set.of("platform.scheduling.chain.update"); case "true|create" -> Set.of("platform.scheduling.chain.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(c.scope(),action,("scheduling-chain"),c.grants(),c.release().policies()))throw new AccessDeniedException("Current chain policy required");
        T result=operation.apply(c);fresh(c);return result;
    }
    private Context context(long actor, Long tenant, boolean platform, PolicyModel.Scope scope, String verb, PolicyRelease release, List<PolicyModel.Grant> grants, Instant limit) {
        var now=clock.instant(); var proof=RecentAuthenticationFacts.evaluate(SecurityContextHolder.getContext().getAuthentication(),MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,freshness.sensitiveTotp());
        var policyRequest=new PolicyModel.Request(Long.toString(actor),scope,scope,((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.chain.list"); case "false|read" -> Set.of("tenant.scheduling.chain.read"); case "false|activate" -> Set.of("tenant.scheduling.chain.activate"); case "false|delete" -> Set.of("tenant.scheduling.chain.delete"); case "false|update" -> Set.of("tenant.scheduling.chain.update"); case "false|create" -> Set.of("tenant.scheduling.chain.create"); case "true|list" -> Set.of("platform.scheduling.chain.list"); case "true|read" -> Set.of("platform.scheduling.chain.read"); case "true|activate" -> Set.of("platform.scheduling.chain.activate"); case "true|delete" -> Set.of("platform.scheduling.chain.delete"); case "true|update" -> Set.of("platform.scheduling.chain.update"); case "true|create" -> Set.of("platform.scheduling.chain.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-chain"),true,Map.of(),now);
        limit=PolicyFactDependencies.constrainDeadline(policyRequest,grants,release.policies(),release.platformConstraints(),proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),proof.validUntil()):Map.of(),limit);
        var result = new Context(actor,tenant,platform,scope,verb,release,grants,now,limit,Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(proof.state().name())));
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){ @Override public void beforeCommit(boolean readOnly){ fresh(result); } });
        return result;
    }
    private record Filter(String predicate,Map<String,Object> parameters) {}
    private Filter filter(Context c,String code,String name){
        var columns=new HashMap<PolicyModel.Attribute,String>();Map.of("id","a.id","tenantId","a.tenant_id","code","a.code","createdBy","a.created_by","enabled","a.enabled","executionStrategy","a.execution_strategy","parameterStrategy","a.parameter_strategy","failureScheduleStrategy","a.failure_schedule_strategy").forEach((key,value)->columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),value));
        var request=new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),((registry).requireExecutionPoints(switch(String.valueOf((c.platform())) + "|" + String.valueOf((c.verb()))){case "false|list" -> Set.of("tenant.scheduling.chain.list"); case "false|read" -> Set.of("tenant.scheduling.chain.read"); case "false|activate" -> Set.of("tenant.scheduling.chain.activate"); case "false|delete" -> Set.of("tenant.scheduling.chain.delete"); case "false|update" -> Set.of("tenant.scheduling.chain.update"); case "false|create" -> Set.of("tenant.scheduling.chain.create"); case "true|list" -> Set.of("platform.scheduling.chain.list"); case "true|read" -> Set.of("platform.scheduling.chain.read"); case "true|activate" -> Set.of("platform.scheduling.chain.activate"); case "true|delete" -> Set.of("platform.scheduling.chain.delete"); case "true|update" -> Set.of("platform.scheduling.chain.update"); case "true|create" -> Set.of("platform.scheduling.chain.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-chain"),true,c.facts(),c.observed());
        var plan=new SqlPolicyQueryCompiler().compile(request,c.grants(),c.release().policies(),c.release().platformConstraints(),new SqlPolicyQueryCompiler.Bindings("a.tenant_id",columns,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("tenant.scheduling.chain.list").attributeSchema()),c.expires());
        var params=new HashMap<String,Object>(plan.parameters());params.put("tenant",c.tenant());String predicate="a.tenant_id <=> :tenant AND ("+plan.predicate()+")";
        if(code!=null){predicate+=" AND LOCATE(LOWER(:code),LOWER(a.code))>0";params.put("code",code);}
        if(name!=null){predicate+=" AND LOCATE(LOWER(:name),LOWER(a.name))>0";params.put("name",name);}
        return new Filter(predicate,params);
    }
    private Page query(Context c,String code,String name,int page,int size){
        var filter=filter(c,code,name);var params=new HashMap<>(filter.parameters());params.put("limit",size);params.put("offset",(long)page*size);
        // The owned RR snapshot binds count, page and object facts to one read view.
        long count=Objects.requireNonNull(named.queryForObject("SELECT COUNT(*) FROM scheduling_chain a WHERE "+filter.predicate(),params,Long.class));
        var rows=named.queryForList("SELECT a.id,a.revision,a.tenant_id,a.code,a.name,a.enabled,a.created_by,a.cron_expression,a.cron_timezone,a.fixed_rate_seconds,a.execution_strategy,a.misfire_strategy,a.failure_schedule_strategy,a.parameter_strategy,a.batch_date_offset,DATE_FORMAT(a.execution_authority_until,'%Y-%m-%dT%H:%i:%s.%fZ') execution_authority_until,a.created_at,a.updated_at,(SELECT COUNT(*) FROM scheduling_chain_version v WHERE v.chain_id=a.id AND v.tenant_id <=> a.tenant_id AND v.status='ACTIVE') active_count,(SELECT MAX(v.id) FROM scheduling_chain_version v WHERE v.chain_id=a.id AND v.tenant_id <=> a.tenant_id AND v.status='ACTIVE') current_version_id,(SELECT MAX(v.version_no) FROM scheduling_chain_version v WHERE v.chain_id=a.id AND v.tenant_id <=> a.tenant_id AND v.status='ACTIVE') current_version_no,(SELECT MAX(v.version_no) FROM scheduling_chain_version v WHERE v.chain_id=a.id AND v.tenant_id <=> a.tenant_id AND v.status='DRAFT') draft_version_no FROM scheduling_chain a WHERE "+filter.predicate()+" ORDER BY a.id DESC LIMIT :limit OFFSET :offset",params);
        var records=new ArrayList<PbacExecutionService.AuditRecord>();
        try{var result=new ArrayList<Map<String,Object>>();for(var row:rows){var value=view(row);authorize(c,value,records);result.add(value.fields());}records.add(queryRecord(c,"query",false));fresh(c);return new Page(result,Long.toString(count),page,size);}
        finally{if(!records.isEmpty())audit.accept(List.copyOf(records));}
    }
    private Detail detail(Context c,long id){
        var filter=filter(c,null,null);var params=new HashMap<>(filter.parameters());params.put("id",id);
        var rows=named.queryForList("SELECT a.id,a.revision,a.tenant_id,a.code,a.name,a.enabled,a.created_by,a.cron_expression,a.cron_timezone,a.fixed_rate_seconds,a.execution_strategy,a.misfire_strategy,a.failure_schedule_strategy,a.parameter_strategy,a.batch_date_offset,DATE_FORMAT(a.execution_authority_until,'%Y-%m-%dT%H:%i:%s.%fZ') execution_authority_until,a.created_at,a.updated_at,(SELECT COUNT(*) FROM scheduling_chain_version v WHERE v.chain_id=a.id AND v.tenant_id <=> a.tenant_id AND v.status='ACTIVE') active_count,(SELECT MAX(v.id) FROM scheduling_chain_version v WHERE v.chain_id=a.id AND v.tenant_id <=> a.tenant_id AND v.status='ACTIVE') current_version_id,(SELECT MAX(v.version_no) FROM scheduling_chain_version v WHERE v.chain_id=a.id AND v.tenant_id <=> a.tenant_id AND v.status='ACTIVE') current_version_no,(SELECT MAX(v.version_no) FROM scheduling_chain_version v WHERE v.chain_id=a.id AND v.tenant_id <=> a.tenant_id AND v.status='DRAFT') draft_version_no,COALESCE(OCTET_LENGTH(a.description),0)+COALESCE(OCTET_LENGTH(a.chain_params),0) detail_bytes FROM scheduling_chain a WHERE "+filter.predicate()+" AND a.id=:id",params);
        if(rows.size()!=1){audit.accept(List.of(queryRecord(c,Long.toString(id),true)));throw new AccessDeniedException("Chain record unavailable in current scope");}
        var row=rows.getFirst();if(row.get("detail_bytes") instanceof Number bytes&&bytes.longValue()>65536)throw new AccessDeniedException("Chain detail exceeds transfer budget");
        var records=new ArrayList<PbacExecutionService.AuditRecord>();
        try{var value=view(row);authorize(c,value,records);var detail=named.queryForMap("SELECT a.description,a.chain_params FROM scheduling_chain a WHERE "+filter.predicate()+" AND a.id=:id",params);fresh(c);return new Detail(value.fields(),text(detail.get("description")),text(detail.get("chain_params")));}
        finally{if(!records.isEmpty())audit.accept(List.copyOf(records));}
    }
    private void authorize(Context c,View row,List<PbacExecutionService.AuditRecord> records){
        var facts=new HashMap<>(c.facts());
        for(String key:List.of("id","code","createdBy","executionStrategy","parameterStrategy","failureScheduleStrategy")){Object value=row.fields().get(key);if(value!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(value.toString()));}
        for(String key:List.of("enabled"))facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(Boolean.TRUE.equals(row.fields().get(key))?"1":"0"));
        if(row.fields().get("recordTenantId")!=null)facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("tenantId"))),new PolicyModel.Text(row.fields().get("recordTenantId").toString()));
        var snapshot=new PbacExecutionService.Snapshot(row.fields().get("id").toString(),new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),((registry).requireExecutionPoints(switch(String.valueOf((c.platform())) + "|" + String.valueOf((c.verb()))){case "false|list" -> Set.of("tenant.scheduling.chain.list"); case "false|read" -> Set.of("tenant.scheduling.chain.read"); case "false|activate" -> Set.of("tenant.scheduling.chain.activate"); case "false|delete" -> Set.of("tenant.scheduling.chain.delete"); case "false|update" -> Set.of("tenant.scheduling.chain.update"); case "false|create" -> Set.of("tenant.scheduling.chain.create"); case "true|list" -> Set.of("platform.scheduling.chain.list"); case "true|read" -> Set.of("platform.scheduling.chain.read"); case "true|activate" -> Set.of("platform.scheduling.chain.activate"); case "true|delete" -> Set.of("platform.scheduling.chain.delete"); case "true|update" -> Set.of("platform.scheduling.chain.update"); case "true|create" -> Set.of("platform.scheduling.chain.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-chain"),true,facts,c.observed()),c.grants(),c.release().compile(registry,Set.of()),c.release().epoch(),c.observed(),c.expires());
        new PbacExecutionService(registry,ignored->snapshot,clock,records::add,Map.of()).execute(new PbacExecutionService.Invocation((((c.platform())?"platform.":"tenant.")+"scheduling.chain."+(c.verb())),row.fields().get("id").toString()),()->row);
    }
    private PbacExecutionService.AuditRecord queryRecord(Context c,String id,boolean denied){return new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation((((c.platform())?"platform.":"tenant.")+"scheduling.chain."+(c.verb())),id),Long.toString(c.actor()),c.scope(),new PolicyModel.Decision(denied?PolicyModel.Outcome.DENY:PolicyModel.Outcome.ALLOW,denied?"OBJECT_NOT_VISIBLE":"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),c.release().epoch(),clock.instant());}
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,("scheduling-chain"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private void fresh(Context c){if(clock.instant().isBefore(c.observed())||!clock.instant().isBefore(c.expires()))throw new AccessDeniedException("Chain authority expired");}
    private static View view(Map<String,Object> row){
        var fields=new LinkedHashMap<String,Object>();
        for(String entry:List.of("id:id","revision:revision","tenant_id:recordTenantId","code:code","name:name","created_by:createdBy","cron_expression:cronExpression","cron_timezone:cronTimezone","execution_strategy:executionStrategy","misfire_strategy:misfireStrategy","failure_schedule_strategy:failureScheduleStrategy","parameter_strategy:parameterStrategy")){String[] pair=entry.split(":");fields.put(pair[1],text(row.get(pair[0])));}
        for(String entry:List.of("fixed_rate_seconds:fixedRateSeconds","batch_date_offset:batchDateOffset","created_at:createdAt","updated_at:updatedAt")){String[] pair=entry.split(":");Object value=row.get(pair[0]);fields.put(pair[1],value instanceof java.sql.Timestamp date?date.toLocalDateTime():value);}
        if(((Number)row.get("active_count")).longValue()>1)throw new AccessDeniedException("Chain publication is ambiguous");
        fields.put("currentVersionId",text(row.get("current_version_id")));fields.put("currentVersionNo",row.get("current_version_no"));fields.put("draftVersionNo",row.get("draft_version_no"));fields.put("publicationStatus",row.get("current_version_id")==null?"UNPUBLISHED":"PUBLISHED");
        Object enabled=row.get("enabled");fields.put("enabled",enabled instanceof Boolean flag?flag:enabled!=null&&((Number)enabled).intValue()!=0);
        Object deadline=row.get("execution_authority_until");fields.put("executionAuthorityUntil",deadline==null?null:java.time.Instant.parse(deadline.toString()).toString());
        return new View(fields);
    }
    private static String text(Object value){return value==null?null:value.toString();}
    private static void canonicalId(String value){if(!value.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical chain type ID required");Long.parseLong(value);}
}
