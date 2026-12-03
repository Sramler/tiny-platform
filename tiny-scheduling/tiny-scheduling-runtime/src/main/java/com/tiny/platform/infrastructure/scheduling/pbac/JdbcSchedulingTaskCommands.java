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
public final class JdbcSchedulingTaskCommands implements SchedulingTaskCommands {
    public record ScheduleAuthorization(long taskId,Long tenantId,long subjectId,UUID commandId,boolean enabled,Instant executionAuthorityUntil){}
    private Consumer<ScheduleAuthorization> scheduleAuthorization=change->{if(change.enabled())throw new AccessDeniedException("Persistent automatic execution delegation is required");};
    public void setScheduleAuthorization(Consumer<ScheduleAuthorization> authorization){scheduleAuthorization=Objects.requireNonNull(authorization);}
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
    private final java.util.function.BiConsumer<String,Map<String,Object>> schemaValidator;
    private final ZoneId storedZone;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private static final List<String> DEFINITION_COLUMNS=List.of("code","name","description","executor","owner","params","param_schema","timeout_sec","max_retry","retry_policy","block_strategy","route_strategy","enabled","schedule_type","auto_schedule_enabled","schedule_config","schedule_timezone","misfire_strategy","execution_authority_until");
    private static final String COLUMNS="SELECT id,tenant_id,"+String.join(",",DEFINITION_COLUMNS.stream().map(c->c.equals("execution_authority_until")?"DATE_FORMAT(execution_authority_until,'%Y-%m-%dT%H:%i:%s.%fZ') AS execution_authority_until":c).toList())+",created_by,revision,next_trigger_at FROM scheduling_task";
    public JdbcSchedulingTaskCommands(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,Clock clock,ZoneId zone,ObjectMapper mapper,Function<Long,List<Map<String,Object>>> catalogue,java.util.function.BiConsumer<String,Map<String,Object>> schemaValidator,Consumer<PbacExecutionService.AuditRecord> audit) {
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);transaction=new TransactionTemplate(manager);transaction.setTimeout(10);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.storedZone=zone;this.releases=releases;this.registry=registry;this.freshness=Objects.requireNonNull(freshness);this.clock=clock;this.mapper=mapper;this.catalogue=catalogue;this.schemaValidator=schemaValidator;this.audit=audit;
        platformSources=new JdbcPlatformRoleGrantFence(source,zone,clock);tenantSources=new JdbcTenantRoleGrantFence(source,zone,clock);
    }
    @Override public Result execute(boolean platform,String verb,String id,JsonNode input) {
        if(!Set.of("create","update","delete").contains(verb))throw new IllegalArgumentException("Unknown task command");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Task command must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth),tenant=TenantContext.getActiveTenantId();
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current task actor required");
        boolean exact=platform?"PLATFORM".equals(TenantContext.getActiveScopeType())&&tenant==null&&TenantContext.getActiveScopeId()==null&&ActiveTenantResponseSupport.resolveActiveTenantId(auth)==null:
            "TENANT".equals(TenantContext.getActiveScopeType())&&tenant!=null&&tenant>0&&tenant.equals(TenantContext.getActiveScopeId())&&tenant.equals(ActiveTenantResponseSupport.resolveActiveTenantId(auth));
        if(!exact)throw new AccessDeniedException("Exact task command scope required");
        if(verb.equals("create")?id!=null:id==null)throw new IllegalArgumentException("Command target mismatch");
        if(id!=null)canonicalNumber(id,false);
        SchedulingTaskCommand command=SchedulingTaskCommand.parse(verb,input,mapper);String commandId=command.commandId().toString(),digest=hash(mapper.writeValueAsString(List.of(verb,Objects.toString(id,"new"),command)));
        var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":tenant.toString());String action=((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.task.list"); case "false|read" -> Set.of("tenant.scheduling.task.read"); case "false|activate" -> Set.of("tenant.scheduling.task.activate"); case "false|delete" -> Set.of("tenant.scheduling.task.delete"); case "false|update" -> Set.of("tenant.scheduling.task.update"); case "false|create" -> Set.of("tenant.scheduling.task.create"); case "true|list" -> Set.of("platform.scheduling.task.list"); case "true|read" -> Set.of("platform.scheduling.task.read"); case "true|activate" -> Set.of("platform.scheduling.task.activate"); case "true|delete" -> Set.of("platform.scheduling.task.delete"); case "true|update" -> Set.of("platform.scheduling.task.update"); case "true|create" -> Set.of("platform.scheduling.task.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
        try{return transaction.execute(tx->{var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            Function<Authority,Result> work=authority->{
                Instant started=clock.instant();var proof=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,started,freshness.sensitiveTotp());Instant until=authority.until();var policyRequest=new PolicyModel.Request(actor.toString(),scope,scope,action,("scheduling-task"),true,Map.of(),started);until=PolicyFactDependencies.constrainDeadline(policyRequest,authority.grants(),bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),proof.validUntil()):Map.of(),until);final Instant deadline=until;
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(started,deadline);}});
                long owner=platform?0:tenant;
                jdbc.update("INSERT INTO scheduling_task_command(owner_key,actor_id,command_id,request_digest,action_code,target_id) VALUES(?,?,?,?,?,?) ON DUPLICATE KEY UPDATE command_id=command_id",owner,actor,commandId,digest,action,id);
                var receipt=jdbc.queryForMap("SELECT * FROM scheduling_task_command WHERE owner_key=? AND actor_id=? AND command_id=? FOR UPDATE",owner,actor,commandId);
                if(!digest.equals(receipt.get("request_digest")))throw com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions.conflict("Command ID already bound to different input");
                if(receipt.get("result_id")!=null) {
                    var before=map(mapper.readTree((String)receipt.get("before_document")));var after=map(mapper.readTree((String)receipt.get("after_document")));
                    String result=receipt.get("result_id").toString(),revision=receipt.get("result_revision").toString();
                    decide(actor,scope,platform,verb,result,before,after,proof,authority,bundle,started,deadline);
                    if(!verb.equals("delete")){var current=current(tenant,result);decide(actor,scope,platform,verb,result,before,current,proof,authority,bundle,started,deadline);if(!revision.equals(current.get("revision").toString()))throw com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions.conflict("Task changed since command completion");}
                    if(!verb.equals("delete"))scheduleAuthorization.accept(new ScheduleAuthorization(Long.parseLong(result),tenant,actor,command.commandId(),command.definition().enabled()&&command.definition().autoScheduleEnabled(),command.definition().executionAuthorityUntil()==null?null:Instant.parse(command.definition().executionAuthorityUntil())));
                    fresh(started,deadline);return new Result(result,revision);
                }
                Map<String,Object> before=id==null?Map.of():current(tenant,id);
                var proposed=new LinkedHashMap<String,Object>();
                if(!verb.equals("delete")) {
                    proposed.putAll(definition(command.definition()));
                    proposed.put("created_by",before.isEmpty()?actor.toString():before.get("created_by"));proposed.put("tenant_id",tenant);
                    var descriptors=catalogue.apply(tenant);if(descriptors==null||descriptors.size()>128||descriptors.stream().filter(d->Objects.equals(d.get("id"),command.definition().executor())).count()!=1)throw new AccessDeniedException("Registered executor in current scope required");
                    schemaValidator.accept(command.definition().paramSchema(),mapper.convertValue(mapper.readTree(command.definition().params()),new tools.jackson.core.type.TypeReference<LinkedHashMap<String,Object>>(){}));
                }
                decide(actor,scope,platform,verb,Objects.toString(id,"new"),before,proposed,proof,authority,bundle,started,deadline);
                if(id!=null&&!command.expectedRevision().toString().equals(before.get("revision").toString()))throw com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions.conflict("Task revision changed");
                String resultId=id;long next=before.isEmpty()?0:Math.addExact(((Number)before.get("revision")).longValue(),1);
                var now=LocalDateTime.ofInstant(clock.instant(),storedZone);
                if(!verb.equals("delete")) proposed.put("next_trigger_at",nextTrigger(command.definition(),before,now));
                if(verb.equals("create")) {
                    var values=new ArrayList<Object>();values.add(tenant);for(String column:DEFINITION_COLUMNS)values.add(column.equals("execution_authority_until")&&proposed.get(column)!=null?LocalDateTime.ofInstant(Instant.parse(proposed.get(column).toString()),java.time.ZoneOffset.UTC):proposed.get(column));values.add(actor.toString());values.add(proposed.get("next_trigger_at"));values.add(now);values.add(now);
                    var key=new org.springframework.jdbc.support.GeneratedKeyHolder();
                    String sql="INSERT INTO scheduling_task(tenant_id,"+String.join(",",DEFINITION_COLUMNS)+",created_by,next_trigger_at,created_at,updated_at,revision,concurrency_policy) VALUES("+String.join(",",Collections.nCopies(values.size(),"?"))+",0,'SINGLETON')";
                    jdbc.update(connection->{var statement=connection.prepareStatement(sql,java.sql.Statement.RETURN_GENERATED_KEYS);for(int i=0;i<values.size();i++)statement.setObject(i+1,values.get(i));return statement;},key);
                    resultId=Objects.requireNonNull(key.getKey()).toString();
                } else if(verb.equals("update")) {
                    var values=new ArrayList<Object>();for(String column:DEFINITION_COLUMNS)values.add(column.equals("execution_authority_until")&&proposed.get(column)!=null?LocalDateTime.ofInstant(Instant.parse(proposed.get(column).toString()),java.time.ZoneOffset.UTC):proposed.get(column));values.add(next);values.add(proposed.get("next_trigger_at"));values.add(now);values.add(id);values.add(tenant);values.add(command.expectedRevision());
                    if(jdbc.update("UPDATE scheduling_task SET "+String.join(",",DEFINITION_COLUMNS.stream().map(c->c+"=?").toList())+",revision=?,next_trigger_at=?,updated_at=?,type_id=NULL,concurrency_policy='SINGLETON' WHERE id=? AND tenant_id <=> ? AND revision=?",values.toArray())!=1)throw com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions.conflict("Concurrent task update");
                } else {
                    for(String table:List.of("scheduling_chain_node","scheduling_task_instance","scheduling_task_history"))if(!jdbc.queryForList("SELECT id FROM "+table+" WHERE task_id=? LIMIT 1 FOR UPDATE",id).isEmpty())throw com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions.conflict("Task has definition/execution references");
                    scheduleAuthorization.accept(new ScheduleAuthorization(Long.parseLong(id),tenant,actor,command.commandId(),false,null));
                    if(jdbc.update("DELETE FROM scheduling_task WHERE id=? AND tenant_id <=> ? AND revision=?",id,tenant,command.expectedRevision())!=1)throw com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions.conflict("Concurrent task deletion");
                }
                Map<String,Object> after=verb.equals("delete")?Map.of():current(tenant,resultId);
                decide(actor,scope,platform,verb,resultId,before,after,proof,authority,bundle,started,deadline);
                if(!verb.equals("delete"))scheduleAuthorization.accept(new ScheduleAuthorization(Long.parseLong(resultId),tenant,actor,command.commandId(),command.definition().enabled()&&command.definition().autoScheduleEnabled(),command.definition().executionAuthorityUntil()==null?null:Instant.parse(command.definition().executionAuthorityUntil())));
                jdbc.update("UPDATE scheduling_task_command SET result_id=?,result_revision=?,before_document=?,after_document=?,policy_epoch=? WHERE owner_key=? AND actor_id=? AND command_id=?",resultId,next,mapper.writeValueAsString(before),mapper.writeValueAsString(after),bundle.epoch(),owner,actor,commandId);
                fresh(started,deadline);return new Result(resultId,Long.toString(next));
            };
            if(platform)return platformSources.execute(actor,action,s->work.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));
            return tenantSources.execute(actor,tenant,action,s->work.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current task command source required",denied);}
    }
    private Map<String,Object> current(Long tenant,String id){
        // Lock the row and inspect server-side lengths before transferring legacy JSON/TEXT.
        // The same lock remains held through the full read, final PEP and receipt commit.
        var sizes=jdbc.queryForList("SELECT COALESCE(OCTET_LENGTH(description),0)+COALESCE(OCTET_LENGTH(params),0)+COALESCE(OCTET_LENGTH(param_schema),0)+COALESCE(OCTET_LENGTH(retry_policy),0) AS detail_bytes FROM scheduling_task WHERE tenant_id <=> ? AND id=? FOR UPDATE",tenant,id);
        if(sizes.size()!=1)throw new AccessDeniedException("Current scope task required");
        if(((Number)sizes.getFirst().get("detail_bytes")).longValue()>131072)throw new AccessDeniedException("Task command detail exceeds transfer budget");
        return jdbc.queryForMap(COLUMNS+" WHERE tenant_id <=> ? AND id=? FOR UPDATE",tenant,id);
    }
    private void decide(long actor,PolicyModel.Scope scope,boolean platform,String verb,String id,Map<String,Object> before,Map<String,Object> after,RecentAuthenticationFacts.Evidence proof,Authority authority,PolicyBundle bundle,Instant started,Instant until){
        var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(proof.state().name()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(id));
        for(var pair:List.of(Map.entry("current",before),Map.entry("proposed",after))){String prefix=pair.getKey();var row=pair.getValue();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(prefix+"Exists"))),new PolicyModel.Flag(!row.isEmpty()));for(String key:List.of("code","name","executor","createdBy","timeoutSec","maxRetry","enabled","blockStrategy","routeStrategy","scheduleType","autoScheduleEnabled","scheduleTimezone","misfireStrategy"))facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(prefix+Character.toUpperCase(key.charAt(0))+key.substring(1)))),new PolicyModel.Text(text(row.get(column(key)))));for(String key:List.of("description","owner","scheduleConfig","params","paramSchema","retryPolicy"))facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(prefix+Character.toUpperCase(key.charAt(0))+key.substring(1)+"Hash"))),new PolicyModel.Text(hash(row.get(column(key))==null?"null:":"text:"+text(row.get(column(key))))));}
        for(var pair:List.of(Map.entry("current",before),Map.entry("proposed",after))){Object deadline=pair.getValue().get("execution_authority_until");facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(pair.getKey()+"ExecutionAuthorityUntilHash"))),new PolicyModel.Text(hash(deadline==null?"null:":"text:"+Instant.parse(deadline.toString()).toString())));}
        var request=new PolicyModel.Request(Long.toString(actor),scope,scope,((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((verb))){case "false|list" -> Set.of("tenant.scheduling.task.list"); case "false|read" -> Set.of("tenant.scheduling.task.read"); case "false|activate" -> Set.of("tenant.scheduling.task.activate"); case "false|delete" -> Set.of("tenant.scheduling.task.delete"); case "false|update" -> Set.of("tenant.scheduling.task.update"); case "false|create" -> Set.of("tenant.scheduling.task.create"); case "true|list" -> Set.of("platform.scheduling.task.list"); case "true|read" -> Set.of("platform.scheduling.task.read"); case "true|activate" -> Set.of("platform.scheduling.task.activate"); case "true|delete" -> Set.of("platform.scheduling.task.delete"); case "true|update" -> Set.of("platform.scheduling.task.update"); case "true|create" -> Set.of("platform.scheduling.task.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),("scheduling-task"),true,facts,clock.instant());var snapshot=new PbacExecutionService.Snapshot(id,request,authority.grants(),bundle,bundle.epoch(),started,until);
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation((((platform)?"platform.":"tenant.")+"scheduling.task."+(verb)),id),()->null);
        if(!verb.equals("activate")&&truth(after.get("enabled"))&&truth(after.get("auto_schedule_enabled"))){
            String activation=((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf(("activate"))){case "false|list" -> Set.of("tenant.scheduling.task.list"); case "false|read" -> Set.of("tenant.scheduling.task.read"); case "false|activate" -> Set.of("tenant.scheduling.task.activate"); case "false|delete" -> Set.of("tenant.scheduling.task.delete"); case "false|update" -> Set.of("tenant.scheduling.task.update"); case "false|create" -> Set.of("tenant.scheduling.task.create"); case "true|list" -> Set.of("platform.scheduling.task.list"); case "true|read" -> Set.of("platform.scheduling.task.read"); case "true|activate" -> Set.of("platform.scheduling.task.activate"); case "true|delete" -> Set.of("platform.scheduling.task.delete"); case "true|update" -> Set.of("platform.scheduling.task.update"); case "true|create" -> Set.of("platform.scheduling.task.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
            Function<Authority,Void> check=current->{Instant deadline=current.until().isBefore(until)?current.until():until;decide(actor,scope,platform,"activate",id,before,after,proof,current,bundle,started,deadline);return null;};
            if(platform)platformSources.execute(actor,activation,source->check.apply(new Authority(source.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),g.conditionDocument(),g.authorizationDocument())).toList(),source.validUntil())));
            else tenantSources.execute(actor,Long.parseLong(scope.id()),activation,source->check.apply(new Authority(source.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),g.conditionDocument(),g.authorizationDocument())).toList(),source.validUntil())));
        }
    }
    private Map<String,Object> definition(SchedulingTaskDefinition value){var result=new LinkedHashMap<String,Object>();var document=mapper.valueToTree(value);for(String key:document.propertyNames()){JsonNode node=document.get(key);result.put(column(key),node.isNull()?null:node.isBoolean()?node.booleanValue():node.isIntegralNumber()?node.intValue():node.stringValue());}return result;}
    private static boolean truth(Object value){return Boolean.TRUE.equals(value)||value instanceof Number number&&number.intValue()==1;}
    private Object nextTrigger(SchedulingTaskDefinition value,Map<String,Object> before,LocalDateTime now){
        if(!value.enabled()||!value.autoScheduleEnabled())return null;
        boolean same=Objects.equals(before.get("schedule_type"),value.scheduleType())&&Objects.equals(before.get("schedule_config"),value.scheduleConfig())&&Objects.equals(before.get("schedule_timezone"),value.scheduleTimezone());
        if(same&&truth(before.get("enabled"))&&truth(before.get("auto_schedule_enabled"))&&before.get("next_trigger_at")!=null)return before.get("next_trigger_at");
        if(value.scheduleType().equals("FIX_RATE"))return now.plusSeconds(Long.parseLong(value.scheduleConfig()));
        try{var cron=new org.quartz.CronExpression(value.scheduleConfig());cron.setTimeZone(TimeZone.getTimeZone(value.scheduleTimezone()));var next=cron.getNextValidTimeAfter(Date.from(now.atZone(storedZone).toInstant()));return next==null?null:LocalDateTime.ofInstant(next.toInstant(),storedZone);}catch(java.text.ParseException invalid){throw new IllegalArgumentException("Invalid Cron",invalid);}
    }
    private Map<String,Object> map(JsonNode node){return mapper.convertValue(node,new tools.jackson.core.type.TypeReference<LinkedHashMap<String,Object>>(){});}
    private static void canonicalNumber(String value,boolean zero){if(value==null||!value.matches(zero?"0|[1-9][0-9]{0,18}":"[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical revision/ID required");Long.parseLong(value);}
    private static String column(String key){return key.replaceAll("([a-z])([A-Z])","$1_$2").toLowerCase(Locale.ROOT);}
    private static String text(Object value){return value==null?"ABSENT":value instanceof Boolean flag?(flag?"1":"0"):value.toString();}
    private static String hash(String value){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,long assignment,long role,long permission,String action,Instant start,Instant end,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,"assignment:"+assignment,Long.toString(actor),scope,action,("scheduling-task"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private void fresh(Instant start,Instant end){if(clock.instant().isBefore(start)||!clock.instant().isBefore(end))throw new AccessDeniedException("Task command authority expired");}
}
