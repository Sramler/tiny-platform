package com.tiny.platform.application.idempotent.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Kind;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.infrastructure.idempotent.console.dto.IdempotentPage;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Current platform authority surrounds SQL filtering and atomic before/after mutations. */
public final class PbacIdempotentConsole {
    public record Mutation(String action,long epoch,List<Map<String,Object>> before,List<Map<String,Object>> after) {}
    private record Context(long actor,String action,Kind kind,PolicyRelease release,PolicyModel.Scope scope,
                           List<PolicyModel.Grant> grants,Map<PolicyModel.Attribute,PolicyModel.Value> facts,Instant deadline) {}
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence fence;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<Mutation> mutations;
    public PbacIdempotentConsole(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,Clock clock,ZoneId zone,Duration recentAge,
            Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations) {
        this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);
        this.recentAge=Objects.requireNonNull(recentAge);this.audit=Objects.requireNonNull(audit);this.mutations=Objects.requireNonNull(mutations);
        if(recentAge.isZero()||recentAge.isNegative())throw new IllegalArgumentException("Positive authentication age required");
        fence=new JdbcPlatformRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    public IdempotentPage<Map<String,Object>> list(Kind kind,int page,int size) {
        return list(kind,page,size,null,null,null,null);
    }
    public IdempotentPage<Map<String,Object>> list(Kind kind,int page,int size,String scene,String bizCode,String key,String state) {
        Objects.requireNonNull(kind);
        if(kind!=Kind.RULE&&(scene!=null||bizCode!=null)||kind!=Kind.RECORD&&(key!=null||state!=null))throw new IllegalArgumentException("Inapplicable console filter");
        for(var value:Arrays.asList(scene,bizCode,key,state))if(value!=null&&(value.length()>512||!java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(value)))throw new IllegalArgumentException("Invalid console filter");
        if(page<0||page>10000||size<1||size>100)throw new IllegalArgumentException("Invalid console pagination");
        return execute(kind,"read",c->{
            if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(c.scope(),c.action(),kind.resource(),c.grants(),c.release().policies()))throw new AccessDeniedException("Current console read policy required");
            var request=request(c,c.facts());
            var columns=new HashMap<PolicyModel.Attribute,String>();
            columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),"r.resource_id");
            columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("exists"))),"r.exists_flag");
            fields(kind).forEach((field,column)->columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(field))),"r."+column));
            var plan=new SqlPolicyQueryCompiler().compile(request,c.grants(),c.release().policies(),c.release().platformConstraints(),
                new SqlPolicyQueryCompiler.Bindings("r.tenant_id",columns,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("idempotent-console.blacklist.create").attributeSchema()),c.deadline());
            var parameters=new HashMap<String,Object>(plan.parameters());parameters.put("size",size);parameters.put("offset",(long)page*size);
            String relation="(SELECT t.*,NULL tenant_id,CAST(id AS CHAR) resource_id,1 exists_flag FROM "+table(kind)+" t) r";
            String predicate=plan.predicate();
            if(scene!=null&&!scene.isBlank()){predicate+=" AND BINARY r.scene=BINARY :scene";parameters.put("scene",scene);}
            if(bizCode!=null&&!bizCode.isBlank()){predicate+=" AND BINARY r.biz_code=BINARY :biz";parameters.put("biz",bizCode);}
            if(key!=null&&!key.isBlank()){predicate+=" AND LOCATE(BINARY :key,BINARY r.id)=1";parameters.put("key",key);}
            if(state!=null&&!state.isBlank()){predicate+=" AND BINARY r.state=BINARY :state";parameters.put("state",state);}
            Long count=named.queryForObject("SELECT COUNT(*) FROM "+relation+" WHERE "+predicate,parameters,Long.class);
            var selected=named.queryForList("SELECT "+projection(kind)+" FROM "+relation+" WHERE "+predicate+" ORDER BY r.id LIMIT :size OFFSET :offset",parameters);
            var held=new HashMap<String,Map<String,Object>>();
            // Only returned objects are locked. The count and page share the repeatable-read
            // snapshot; a changed/deleted selected object rejects the whole response.
            Comparator<Map<String,Object>> lockOrder=kind==Kind.RECORD
                ?Comparator.comparing(value->listId(kind,value))
                :Comparator.comparingLong(value->((Number)value.get("id")).longValue());
            for(var row:selected.stream().sorted(lockOrder).toList()) {
                String id=listId(kind,row);
                var current=jdbc.queryForList("SELECT "+projection(kind)+" FROM "+table(kind)
                    +" r WHERE r.id=? AND CAST(r.id AS BINARY)=CAST(? AS BINARY) FOR SHARE",id,id);
                if(current.size()!=1||!row.equals(current.getFirst()))
                    throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,
                        "Console object changed during query; retry required");
                held.put(id,current.getFirst());
            }
            var rows=new ArrayList<Map<String,Object>>();
            for(var row:selected) {
                String id=listId(kind,row);var current=held.get(id);
                var facts=new LinkedHashMap<String,Object>();facts.put("id",id);
                fields(kind).keySet().forEach(field->{Object value=current.get(field);
                    if("enabled".equals(field)&&value instanceof Number n){if(n.longValue()!=0&&n.longValue()!=1)throw new AccessDeniedException("Invalid enabled fact");value=n.longValue()==1;}
                    facts.put(field,value);});
                authorize(c,"read",id,facts,Map.of());rows.add(current);
            }
            audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(kind.point("read"),"query"),Long.toString(c.actor()),c.scope(),
                new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),c.release().epoch(),clock.instant()));
            plan.requireFresh(clock.instant());long total=count==null?0:count;
            return new IdempotentPage<>(rows,total,(int)((total+size-1)/size),page,size);
        });
    }
    public long createRule(IdempotentConsoleCommands.Rule command) {
        Objects.requireNonNull(command);return execute(Kind.RULE,"create",c->{
            var after=rule(command);authorize(c,"create","new",Map.of(),after);
            long id=insert("INSERT INTO sys_idempotent_rule(scope,scene,biz_code,enabled,ttl_seconds) VALUES (?,?,?,?,?)",
                command.scope(),command.scene(),command.bizCode(),command.enabled(),command.ttlSeconds());
            after.put("id",Long.toString(id));record(c,List.of(),List.of(after));return id;
        });
    }
    public void updateRule(long id,IdempotentConsoleCommands.Rule command) {
        positive(id);Objects.requireNonNull(command);execute(Kind.RULE,"update",c->{
            var before=lock(Kind.RULE,Long.toString(id));var after=rule(command);after.put("id",Long.toString(id));authorize(c,"update",Long.toString(id),before,after);
            jdbc.update("UPDATE sys_idempotent_rule SET scope=?,scene=?,biz_code=?,enabled=?,ttl_seconds=?,updated_time=CURRENT_TIMESTAMP WHERE id=?",
                command.scope(),command.scene(),command.bizCode(),command.enabled(),command.ttlSeconds(),id);
            record(c,List.of(before),List.of(after));return null;
        });
    }
    public void status(IdempotentConsoleCommands.Batch batch,boolean enabled) {
        Objects.requireNonNull(batch);execute(Kind.RULE,"status",c->{
            var before=new ArrayList<Map<String,Object>>();var after=new ArrayList<Map<String,Object>>();
            for(long id:batch.values()) {var old=lock(Kind.RULE,Long.toString(id));var next=new LinkedHashMap<>(old);next.put("enabled",enabled);
                authorize(c,"status",Long.toString(id),old,next);before.add(old);after.add(next);}
            for(long id:batch.values())jdbc.update("UPDATE sys_idempotent_rule SET enabled=?,updated_time=CURRENT_TIMESTAMP WHERE id=?",enabled,id);
            record(c,before,after);return null;
        });
    }
    public long createBlacklist(IdempotentConsoleCommands.Blacklist command) {
        Objects.requireNonNull(command);return execute(Kind.BLACKLIST,"create",c->{
            var after=new LinkedHashMap<String,Object>();after.put("keyPattern",command.keyPattern());after.put("reason",command.reason());
            authorize(c,"create","new",Map.of(),after);
            long id=insert("INSERT INTO sys_idempotent_blacklist(key_pattern,reason) VALUES (?,?)",command.keyPattern(),command.reason());
            after.put("id",Long.toString(id));record(c,List.of(),List.of(after));return id;
        });
    }
    public void deleteRule(long id){positive(id);delete(Kind.RULE,Long.toString(id),"delete");}
    public void deleteBlacklist(long id){positive(id);delete(Kind.BLACKLIST,Long.toString(id),"delete");}
    public void retry(IdempotentConsoleCommands.Retry command){Objects.requireNonNull(command);delete(Kind.RECORD,command.key(),"retry");}
    private void delete(Kind kind,String id,String verb) {
        execute(kind,verb,c->{var before=lock(kind,id);authorize(c,verb,id,before,Map.of());
            if(kind==Kind.RECORD&&!"FAILED".equals(before.get("state")))throw new IllegalArgumentException("Only failed records can be retried");
            int changed=jdbc.update("DELETE FROM "+table(kind)+" WHERE id=? AND CAST(id AS BINARY)=CAST(? AS BINARY)"+(kind==Kind.RECORD?" AND CAST(state AS BINARY)=CAST('FAILED' AS BINARY)":""),id,id);
            if(changed!=1)throw new IllegalStateException("Locked console record changed");
            record(c,List.of(before),List.of());return null;});
    }
    private <T>T execute(Kind kind,String verb,Function<Context,T> operation) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Console must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0
            ||!"PLATFORM".equals(TenantContext.getActiveScopeType())||TenantContext.getActiveTenantId()!=null||TenantContext.getActiveScopeId()!=null
            ||ActiveTenantResponseSupport.resolveActiveTenantId(auth)!=null)throw new AccessDeniedException("Current platform subject required");
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");String action=kind.action(registry,verb);
        try{return transaction.execute(tx->{var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            return fence.execute(actor,action,authority->{
                var proof=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,clock.instant(),recentAge);
                var grants=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                    "platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),kind.resource(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));
                Instant deadline=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(new PolicyModel.Request(actor.toString(),scope,scope,action,kind.resource(),true,facts,clock.instant()),grants,release.policies(),release.platformConstraints(),proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),authority.validUntil());
                var context=new Context(actor,action,kind,release,scope,grants,facts,deadline);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(context);}});
                T result=operation.apply(context);fresh(context);return result;
            });});}catch(JdbcPlatformRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current console source required",denied);}
    }
    private void authorize(Context c,String verb,String id,Map<String,Object> before,Map<String,Object> after) {
        var facts=new HashMap<>(c.facts());facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(id));
        addFacts(facts,"",before);addFacts(facts,"proposed",after);
        var snapshot=new PbacExecutionService.Snapshot(id,request(c,facts),c.grants(),c.release().compile(registry,Set.of()),c.release().epoch(),clock.instant(),c.deadline());
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(c.kind().point(verb),id),()->null);
    }
    private void record(Context c,List<Map<String,Object>> before,List<Map<String,Object>> after){mutations.accept(new Mutation(c.action(),c.release().epoch(),before,after));fresh(c);}
    private static void addFacts(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String prefix,Map<String,Object> row) {
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?("exists"):(prefix)+Character.toUpperCase(("exists").charAt(0))+("exists").substring(1))))),new PolicyModel.Flag(!row.isEmpty()));
        row.forEach((name,value)->{if(value==null||"id".equals(name))return;
            var attribute=(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(((prefix).isEmpty()?(name):(prefix)+Character.toUpperCase((name).charAt(0))+(name).substring(1)))));
            if(!com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("idempotent-console.blacklist.create").attributeSchema().attributes().containsKey(attribute))return;
            facts.put(attribute,value instanceof Boolean flag?new PolicyModel.Flag(flag):value instanceof Number number?new PolicyModel.IntegerValue(number.longValue()):new PolicyModel.Text(value.toString()));});
    }
    private Map<String,Object> lock(Kind kind,String id) {
        var rows=jdbc.queryForList("SELECT * FROM "+table(kind)+" WHERE id=? AND CAST(id AS BINARY)=CAST(? AS BINARY) FOR UPDATE",id,id);
        if(rows.size()!=1)throw new AccessDeniedException("Console object unavailable");
        var raw=rows.getFirst();var result=new LinkedHashMap<String,Object>();result.put("id",raw.get("id").toString());
        fields(kind).forEach((field,column)->{Object value=raw.get(column);if("enabled".equals(field)&&value instanceof Number n){if(n.longValue()!=0&&n.longValue()!=1)throw new AccessDeniedException("Invalid enabled fact");value=n.longValue()==1;}result.put(field,value);});return result;
    }
    private long insert(String sql,Object...values) {
        var keys=new GeneratedKeyHolder();jdbc.update(connection->{var statement=connection.prepareStatement(sql,java.sql.Statement.RETURN_GENERATED_KEYS);
            for(int i=0;i<values.length;i++)statement.setObject(i+1,values[i]);return statement;},keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
    private static Map<String,Object> rule(IdempotentConsoleCommands.Rule command){var values=new LinkedHashMap<String,Object>();values.put("scope",command.scope());values.put("scene",command.scene());values.put("bizCode",command.bizCode());values.put("enabled",command.enabled());values.put("ttlSeconds",command.ttlSeconds());return values;}
    private static String listId(Kind kind,Map<String,Object> row) {
        Object id=row.get(kind==Kind.RECORD?"key":"id");
        if(id==null)throw new IllegalStateException("Console query returned no object identity");
        return id.toString();
    }
    private static String table(Kind kind){return switch(kind){case RULE->"sys_idempotent_rule";case RECORD->"sys_idempotent_token";case BLACKLIST->"sys_idempotent_blacklist";};}
    private static Map<String,String> fields(Kind kind){return switch(kind){case RULE->Map.of("scope","scope","scene","scene","bizCode","biz_code","enabled","enabled","ttlSeconds","ttl_seconds");case RECORD->Map.of("state","state");case BLACKLIST->Map.of("keyPattern","key_pattern","reason","reason");};}
    private static String projection(Kind kind){return switch(kind){case RULE->"r.id,r.scope,r.scene,r.biz_code AS bizCode,r.enabled,r.ttl_seconds AS ttlSeconds,r.created_time AS createdAt,r.updated_time AS updatedAt";case RECORD->"r.id AS `key`,r.state,r.created_time AS createdAt,r.expire_time AS expireAt";case BLACKLIST->"r.id,r.key_pattern AS keyPattern,r.reason,r.created_time AS createdAt";};}
    private PolicyModel.Request request(Context c,Map<PolicyModel.Attribute,PolicyModel.Value> facts){return new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),c.action(),c.kind().resource(),true,facts,clock.instant());}
    private void fresh(Context c){if(!clock.instant().isBefore(c.deadline()))throw new AccessDeniedException("Console authorization expired");}
    private static void positive(long id){if(id<=0)throw new IllegalArgumentException("Positive ID required");}
}
