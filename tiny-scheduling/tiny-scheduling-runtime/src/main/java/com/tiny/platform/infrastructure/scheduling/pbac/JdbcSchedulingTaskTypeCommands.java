package com.tiny.platform.infrastructure.scheduling.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.*;

/** Owns source/policy, object, optimistic revision and replay fences through the final commit. */
public final class JdbcSchedulingTaskTypeCommands implements SchedulingTaskTypeCommands {
    private record Authority(List<PolicyModel.Grant> grants,Instant until) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence platformSources;
    private final JdbcTenantRoleGrantFence tenantSources;
    private final com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness;private final Clock clock;
    private final ObjectMapper mapper;
    private final Function<Long,List<Map<String,Object>>> catalogue;
    private final Consumer<String> schemaValidator;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private static final String COLUMNS="SELECT id,tenant_id,code,name,description,executor,param_schema,default_timeout_sec,default_max_retry,CAST(enabled AS SIGNED) enabled,created_by,revision FROM scheduling_task_type";
    public JdbcSchedulingTaskTypeCommands(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,Clock clock,ZoneId zone,ObjectMapper mapper,Function<Long,List<Map<String,Object>>> catalogue,Consumer<String> schemaValidator,Consumer<PbacExecutionService.AuditRecord> audit) {
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);transaction=new TransactionTemplate(manager);transaction.setTimeout(10);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.releases=releases;this.registry=registry;this.freshness=Objects.requireNonNull(freshness);this.clock=clock;this.mapper=mapper;this.catalogue=catalogue;this.schemaValidator=schemaValidator;this.audit=audit;
        platformSources=new JdbcPlatformRoleGrantFence(source,zone,clock);tenantSources=new JdbcTenantRoleGrantFence(source,zone,clock);
    }
    @Override public Result execute(boolean platform,String verb,String id,JsonNode input) {
        if(!Set.of("create","update","delete").contains(verb))throw new IllegalArgumentException("Unknown task type command");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Task type command must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth),tenant=TenantContext.getActiveTenantId();
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current task type actor required");
        boolean exact=platform?"PLATFORM".equals(TenantContext.getActiveScopeType())&&tenant==null&&TenantContext.getActiveScopeId()==null&&ActiveTenantResponseSupport.resolveActiveTenantId(auth)==null:
            "TENANT".equals(TenantContext.getActiveScopeType())&&tenant!=null&&tenant>0&&tenant.equals(TenantContext.getActiveScopeId())&&tenant.equals(ActiveTenantResponseSupport.resolveActiveTenantId(auth));
        if(!exact)throw new AccessDeniedException("Exact task type command scope required");
        if(verb.equals("create")?id!=null:id==null)throw new IllegalArgumentException("Command target mismatch");
        if(id!=null)canonicalNumber(id,false);
        Map<String,Object> command=parse(verb,input);String commandId=(String)command.get("commandId"),digest=hash(mapper.writeValueAsString(List.of(verb,Objects.toString(id,"new"),command)));
        var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":tenant.toString());String action=((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.task-type.list"); case "false|read" -> Set.of("tenant.scheduling.task-type.read"); case "false|delete" -> Set.of("tenant.scheduling.task-type.delete"); case "false|update" -> Set.of("tenant.scheduling.task-type.update"); case "false|create" -> Set.of("tenant.scheduling.task-type.create"); case "true|list" -> Set.of("platform.scheduling.task-type.list"); case "true|read" -> Set.of("platform.scheduling.task-type.read"); case "true|delete" -> Set.of("platform.scheduling.task-type.delete"); case "true|update" -> Set.of("platform.scheduling.task-type.update"); case "true|create" -> Set.of("platform.scheduling.task-type.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
        try{return transaction.execute(tx->{var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            Function<Authority,Result> work=authority->{
                Instant started=clock.instant();var proof=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,started,freshness.sensitiveTotp());Instant until=authority.until();var policyRequest=new PolicyModel.Request(actor.toString(),scope,scope,action,("scheduling-task-type"),true,Map.of(),started);until=PolicyFactDependencies.constrainDeadline(policyRequest,authority.grants(),bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),proof.validUntil()):Map.of(),until);final Instant deadline=until;
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(started,deadline);}});
                long owner=platform?0:tenant;
                jdbc.update("INSERT INTO scheduling_task_type_command(owner_key,actor_id,command_id,request_digest,action_code,target_id) VALUES(?,?,?,?,?,?) ON DUPLICATE KEY UPDATE command_id=command_id",owner,actor,commandId,digest,action,id);
                var receipt=jdbc.queryForMap("SELECT * FROM scheduling_task_type_command WHERE owner_key=? AND actor_id=? AND command_id=? FOR UPDATE",owner,actor,commandId);
                if(!digest.equals(receipt.get("request_digest")))throw com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions.conflict("Command ID already bound to different input");
                if(receipt.get("result_id")!=null) {
                    var before=map(mapper.readTree((String)receipt.get("before_document")));var after=map(mapper.readTree((String)receipt.get("after_document")));
                    String result=receipt.get("result_id").toString(),revision=receipt.get("result_revision").toString();
                    decide(actor,scope,platform,verb,result,before,after,proof,authority,bundle,started,deadline);
                    if(!verb.equals("delete")){var current=current(tenant,result);decide(actor,scope,platform,verb,result,before,current,proof,authority,bundle,started,deadline);if(!revision.equals(current.get("revision").toString()))throw com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions.conflict("Task type changed since command completion");}
                    fresh(started,deadline);return new Result(result,revision);
                }
                Map<String,Object> before=id==null?Map.of():current(tenant,id);
                var proposed=new LinkedHashMap<String,Object>();
                if(!verb.equals("delete")) {
                    for(String key:List.of("code","name","description","executor","paramSchema","defaultTimeoutSec","defaultMaxRetry","enabled"))proposed.put(column(key),command.get(key));
                    proposed.put("created_by",before.isEmpty()?actor.toString():before.get("created_by"));proposed.put("tenant_id",tenant);
                    var descriptors=catalogue.apply(tenant);if(descriptors==null||descriptors.size()>128||descriptors.stream().filter(d->Objects.equals(d.get("id"),command.get("executor"))).count()!=1)throw new AccessDeniedException("Registered executor in current scope required");
                    schemaValidator.accept((String)command.get("paramSchema"));
                }
                decide(actor,scope,platform,verb,Objects.toString(id,"new"),before,proposed,proof,authority,bundle,started,deadline);
                if(id!=null&&!command.get("expectedRevision").equals(before.get("revision").toString()))throw com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions.conflict("Task type revision changed");
                String resultId=id;long next=before.isEmpty()?0:Math.addExact(((Number)before.get("revision")).longValue(),1);
                var now=LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC);
                if(verb.equals("create")) {
                    var key=new org.springframework.jdbc.support.GeneratedKeyHolder();
                    jdbc.update(connection->{var statement=connection.prepareStatement("INSERT INTO scheduling_task_type(tenant_id,code,name,description,executor,param_schema,default_timeout_sec,default_max_retry,enabled,created_by,revision,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,0,?,?)",java.sql.Statement.RETURN_GENERATED_KEYS);
                        Object[] values={tenant,command.get("code"),command.get("name"),command.get("description"),command.get("executor"),command.get("paramSchema"),command.get("defaultTimeoutSec"),command.get("defaultMaxRetry"),Boolean.TRUE.equals(command.get("enabled")),actor.toString(),now,now};for(int i=0;i<values.length;i++)statement.setObject(i+1,values[i]);return statement;},key);
                    resultId=Objects.requireNonNull(key.getKey()).toString();
                } else if(verb.equals("update")) {
                    if(jdbc.update("UPDATE scheduling_task_type SET code=?,name=?,description=?,executor=?,param_schema=?,default_timeout_sec=?,default_max_retry=?,enabled=?,revision=?,updated_at=? WHERE id=? AND tenant_id <=> ? AND revision=?",command.get("code"),command.get("name"),command.get("description"),command.get("executor"),command.get("paramSchema"),command.get("defaultTimeoutSec"),command.get("defaultMaxRetry"),Boolean.TRUE.equals(command.get("enabled")),next,now,id,tenant,command.get("expectedRevision"))!=1)throw com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions.conflict("Concurrent task type update");
                } else {
                    if(!jdbc.queryForList("SELECT id FROM scheduling_task WHERE type_id=? LIMIT 1 FOR UPDATE",id).isEmpty())throw com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions.conflict("Task type is referenced by a task");
                    if(jdbc.update("DELETE FROM scheduling_task_type WHERE id=? AND tenant_id <=> ? AND revision=?",id,tenant,command.get("expectedRevision"))!=1)throw com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions.conflict("Concurrent task type deletion");
                }
                Map<String,Object> after=verb.equals("delete")?Map.of():current(tenant,resultId);
                decide(actor,scope,platform,verb,resultId,before,after,proof,authority,bundle,started,deadline);
                jdbc.update("UPDATE scheduling_task_type_command SET result_id=?,result_revision=?,before_document=?,after_document=?,policy_epoch=? WHERE owner_key=? AND actor_id=? AND command_id=?",resultId,next,mapper.writeValueAsString(before),mapper.writeValueAsString(after),bundle.epoch(),owner,actor,commandId);
                fresh(started,deadline);return new Result(resultId,Long.toString(next));
            };
            if(platform)return platformSources.execute(actor,action,s->work.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));
            return tenantSources.execute(actor,tenant,action,s->work.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current task type command source required",denied);}
    }
    private Map<String,Object> current(Long tenant,String id){var rows=jdbc.queryForList(COLUMNS+" WHERE tenant_id <=> ? AND id=? FOR UPDATE",tenant,id);if(rows.size()!=1)throw new AccessDeniedException("Current scope task type required");return rows.getFirst();}
    private void decide(long actor,PolicyModel.Scope scope,boolean platform,String verb,String id,Map<String,Object> before,Map<String,Object> after,RecentAuthenticationFacts.Evidence proof,Authority authority,PolicyBundle bundle,Instant started,Instant until){
        var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(proof.state().name()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(id));
        for(var pair:List.of(Map.entry("current",before),Map.entry("proposed",after))){String prefix=pair.getKey();var row=pair.getValue();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(prefix+"Exists"))),new PolicyModel.Flag(!row.isEmpty()));for(String key:List.of("code","name","executor","createdBy","defaultTimeoutSec","defaultMaxRetry","enabled"))facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(prefix+Character.toUpperCase(key.charAt(0))+key.substring(1)))),new PolicyModel.Text(text(row.get(column(key)))));for(String key:List.of("description","paramSchema"))facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(prefix+Character.toUpperCase(key.charAt(0))+key.substring(1)+"Hash"))),new PolicyModel.Text(hash(row.get(column(key))==null?"null:":"text:"+text(row.get(column(key))))));}
        var request=new PolicyModel.Request(Long.toString(actor),scope,scope,((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.task-type.list"); case "false|read" -> Set.of("tenant.scheduling.task-type.read"); case "false|delete" -> Set.of("tenant.scheduling.task-type.delete"); case "false|update" -> Set.of("tenant.scheduling.task-type.update"); case "false|create" -> Set.of("tenant.scheduling.task-type.create"); case "true|list" -> Set.of("platform.scheduling.task-type.list"); case "true|read" -> Set.of("platform.scheduling.task-type.read"); case "true|delete" -> Set.of("platform.scheduling.task-type.delete"); case "true|update" -> Set.of("platform.scheduling.task-type.update"); case "true|create" -> Set.of("platform.scheduling.task-type.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-task-type"),true,facts,clock.instant());var snapshot=new PbacExecutionService.Snapshot(id,request,authority.grants(),bundle,bundle.epoch(),started,until);
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation((((platform)?"platform.":"tenant.")+"scheduling.task-type."+(verb)),id),()->null);
    }
    private Map<String,Object> parse(String verb,JsonNode input){
        if(input==null||!input.isObject())throw new IllegalArgumentException("Command object required");var keys=new HashSet<String>(Set.of("commandId"));if(!verb.equals("create"))keys.add("expectedRevision");if(!verb.equals("delete"))keys.addAll(Set.of("code","name","description","executor","paramSchema","defaultTimeoutSec","defaultMaxRetry","enabled"));
        if(!new HashSet<>(input.propertyNames()).equals(keys))throw new IllegalArgumentException("Exact command fields required");var result=new LinkedHashMap<String,Object>();String command=string(input,"commandId",36,false);if(!UUID.fromString(command).toString().equals(command))throw new IllegalArgumentException("Canonical command UUID required");result.put("commandId",command);
        if(!verb.equals("create")){String revision=string(input,"expectedRevision",19,false);canonicalNumber(revision,true);result.put("expectedRevision",revision);}
        if(!verb.equals("delete")){for(String key:List.of("code","name","executor")){String value=string(input,key,key.equals("executor")?255:128,false);if(!value.equals(value.trim())||value.codePoints().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Canonical definition field required");result.put(key,value);}result.put("description",string(input,"description",8192,true));String schema=string(input,"paramSchema",32768,true);if(schema!=null&&(schema.isBlank()||!mapper.readTree(schema).isObject()))throw new IllegalArgumentException("Object parameter schema required");result.put("paramSchema",schema);for(String key:List.of("defaultTimeoutSec","defaultMaxRetry")){var value=input.get(key);if(!value.isIntegralNumber()||!value.canConvertToInt()||value.intValue()<0||value.intValue()>(key.equals("defaultTimeoutSec")?86400:100))throw new IllegalArgumentException("Bounded integer required");result.put(key,value.intValue());}if(!input.get("enabled").isBoolean())throw new IllegalArgumentException("Boolean enabled required");result.put("enabled",input.get("enabled").booleanValue());}
        return result;
    }
    private static String string(JsonNode input,String key,int max,boolean nullable){var value=input.get(key);if(value.isNull()&&nullable)return null;if(!value.isString())throw new IllegalArgumentException("String field required: "+key);String text=value.stringValue();if(text.length()>max||(!nullable&&text.isBlank()))throw new IllegalArgumentException("Bounded string required: "+key);return text;}
    private Map<String,Object> map(JsonNode node){return mapper.convertValue(node,new tools.jackson.core.type.TypeReference<LinkedHashMap<String,Object>>(){});}
    private static void canonicalNumber(String value,boolean zero){if(value==null||!value.matches(zero?"0|[1-9][0-9]{0,18}":"[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical revision/ID required");Long.parseLong(value);}
    private static String column(String key){return switch(key){case "createdBy"->"created_by";case "paramSchema"->"param_schema";case "defaultTimeoutSec"->"default_timeout_sec";case "defaultMaxRetry"->"default_max_retry";default->key;};}
    private static String text(Object value){return value==null?"ABSENT":value instanceof Boolean flag?(flag?"1":"0"):value.toString();}
    private static String hash(String value){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,long assignment,long role,long permission,String action,Instant start,Instant end,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,"assignment:"+assignment,Long.toString(actor),scope,action,("scheduling-task-type"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private void fresh(Instant start,Instant end){if(clock.instant().isBefore(start)||!clock.instant().isBefore(end))throw new AccessDeniedException("Task type command authority expired");}
}
