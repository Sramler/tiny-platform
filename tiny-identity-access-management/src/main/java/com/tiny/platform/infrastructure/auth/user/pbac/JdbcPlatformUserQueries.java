package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import org.springframework.data.domain.*;

/** Current authority, profile rows and assignment visibility share a bounded owned snapshot. */
public final class JdbcPlatformUserQueries {
    private final JdbcPolicyReleaseStore releases;
    private final JdbcPlatformRoleGrantFence sources;
    private final OperationRegistry registry;
    private final Clock clock;
    private final ZoneId zone;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final TransactionTemplate transaction;
    public JdbcPlatformUserQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,Clock clock,ZoneId zone,Consumer<PbacExecutionService.AuditRecord> audit) {
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);
        this.zone=Objects.requireNonNull(zone);this.audit=Objects.requireNonNull(audit);this.sources=new JdbcPlatformRoleGrantFence(source,zone,clock);
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    private record Context(Long actor,PolicyModel.Scope scope,PolicyRelease release,List<PolicyModel.Grant> grants,Instant now,Instant deadline) {}
    private <T> T within(String action,Function<Context,T> operation) {
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Platform user query must own its snapshot");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth);
        if(auth==null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken || actor==null || actor<=0
                || !"PLATFORM".equals(TenantContext.getActiveScopeType()) || TenantContext.getActiveScopeId()!=null
                || TenantContext.getActiveTenantId()!=null || CurrentActorResolver.resolveActiveTenantId(auth)!=null)
            throw new AccessDeniedException("Authenticated PLATFORM scope required");
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        try { return transaction.execute(status->{
            var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            return sources.execute(actor,action,current->{
                var resource=registry.requireAction(action).resourceType();
                var grants=current.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                    "platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),resource,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,action,grants,release.policies()))
                    throw new AccessDeniedException("Current platform user policy required");
                Instant now=clock.instant(),deadline=current.validUntil();
                return operation.apply(new Context(actor,scope,release,grants,now,deadline));
            });
        }); } catch(JdbcPlatformRoleGrantFence.SourceRejected denied) { throw new AccessDeniedException("Current platform user authority required",denied); }
    }
    private static final SqlPolicyQueryCompiler.Bindings USER_BINDINGS=new SqlPolicyQueryCompiler.Bindings("v.scope_tenant",Map.of(
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),"v.user_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"username")),"v.username",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"platformStatus")),"v.platform_status",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"enabled")),"v.enabled"),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("platform-user.detail").attributeSchema());
    private static final SqlPolicyQueryCompiler.Bindings ROLE_BINDINGS=new SqlPolicyQueryCompiler.Bindings("v.scope_tenant",Map.of(
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),"v.user_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"platformStatus")),"v.platform_status",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),"v.role_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleCode")),"v.code",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")),"v.enabled"),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("platform-user.roles").attributeSchema());
    private static final String ACTIVE="a.tenant_id IS NULL AND a.scope_id IS NULL AND BINARY a.scope_type=BINARY 'PLATFORM' AND BINARY a.principal_type=BINARY 'USER' AND BINARY a.status=BINARY 'ACTIVE' AND a.start_time<=:now AND (a.end_time IS NULL OR a.end_time>:now)";
    private static final String USER_COLUMNS="u.id,CAST(u.id AS CHAR) user_id,CAST(NULL AS SIGNED) scope_tenant,u.username,sp.display_name nickname,sp.email,sp.phone,u.enabled,u.builtin,u.account_non_expired,u.account_non_locked,u.credentials_non_expired,u.last_login_at,"
        +"sp.display_name display_name,p.status platform_status,p.created_at,p.updated_at,CAST(p.revision AS CHAR) revision";
    private static final String USER_FROM=" FROM platform_user_profile p JOIN `user` u ON u.id=p.user_id JOIN user_scope_profile sp ON sp.user_id=p.user_id AND BINARY sp.scope_type=BINARY 'PLATFORM' AND sp.tenant_id IS NULL WHERE u.deleted_at IS NULL AND BINARY p.status<>BINARY 'REMOVED'";
    private static final String USER_TABLE="(SELECT "+USER_COLUMNS+",EXISTS(SELECT 1 FROM role_assignment a JOIN role r ON r.id=a.role_id WHERE a.principal_id=u.id AND "+ACTIVE+" AND r.tenant_id IS NULL AND BINARY r.role_level=BINARY 'PLATFORM' AND r.enabled=1) has_role"+USER_FROM+") v";
    private SqlPolicyQueryCompiler.Plan plan(Context c,String action,SqlPolicyQueryCompiler.Bindings bindings) {
        var request=new PolicyModel.Request(c.actor().toString(),c.scope(),c.scope(),action,registry.requireAction(action).resourceType(),true,
            Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(c.actor().toString())),c.now());
        var plan=new SqlPolicyQueryCompiler().compile(request,c.grants(),c.release().policies(),c.release().platformConstraints(),bindings,c.deadline());
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){plan.requireFresh(clock.instant());}});
        return plan;
    }
    private Map<String,Object> parameters(Context c,SqlPolicyQueryCompiler.Plan plan) {
        var parameters=new HashMap<String,Object>(plan.parameters());parameters.put("now",LocalDateTime.ofInstant(c.now(),zone));return parameters;
    }
    public Page<PlatformUserListItemDto> list(String keyword,Boolean enabled,String status,Pageable page) {
        if(page==null || page.isUnpaged() || page.getPageSize()>100 || page.getPageNumber()>10000) throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("Bounded platform user page required");
        String search=text(keyword,128),state=text(status,16);
        if(state!=null && !Set.of("ACTIVE","DISABLED").contains(state)) throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("Invalid platform status");
        for(var order:page.getSort()) if(!Set.of("updatedAt","userId").contains(order.getProperty())) throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("Unsupported platform user sort");
        return within(((registry).requireExecutionPoints(Set.of("platform-user.list")).action()),c->{
            var plan=plan(c,((registry).requireExecutionPoints(Set.of("platform-user.list")).action()),USER_BINDINGS);var parameters=parameters(c,plan);
            String where=plan.predicate();
            if(search!=null){where+=" AND (LOCATE(:keyword,v.username)>0 OR LOCATE(:keyword,v.nickname)>0 OR LOCATE(:keyword,v.display_name)>0)";parameters.put("keyword",search);}
            if(state!=null){where+=" AND BINARY v.platform_status=BINARY :status";parameters.put("status",state);}
            if(enabled!=null){where+=" AND v.enabled=:enabled";parameters.put("enabled",enabled);}
            String from=" FROM "+USER_TABLE+" WHERE "+where;
            long count=Objects.requireNonNull(named.queryForObject("SELECT COUNT(*)"+from,parameters,Long.class));
            parameters.put("limit",page.getPageSize());parameters.put("offset",page.getOffset());
            String sort=page.getSort().isUnsorted()?"v.updated_at DESC,v.id DESC":page.getSort().stream().map(o->("userId".equals(o.getProperty())?"v.id":"v.updated_at")+(o.isAscending()?" ASC":" DESC")).collect(java.util.stream.Collectors.joining(","))+",v.id DESC";
            var selected=named.queryForList("SELECT v.*"+from+" ORDER BY "+sort+" LIMIT :limit OFFSET :offset",parameters);
            var held=lockUsers(c,selected);
            var rows=selected.stream().map(row->{var value=held.get(((Number)row.get("id")).longValue());decide(c,"platform-user.list",value,false);return listDto(value);}).toList();
            audit(c,("platform-user.list"),plan);return new PageImpl<>(rows,page,count);
        });
    }
    public Optional<PlatformUserDetailDto> get(Long id) {
        positive(id);
        return within(((registry).requireExecutionPoints(Set.of("platform-user.detail")).action()),c->{
            var plan=plan(c,((registry).requireExecutionPoints(Set.of("platform-user.detail")).action()),USER_BINDINGS);var parameters=parameters(c,plan);parameters.put("id",id);
            var selected=named.queryForList("SELECT v.* FROM "+USER_TABLE+" WHERE "+plan.predicate()+" AND v.id=:id",parameters);
            var held=lockUsers(c,selected);var rows=selected.stream().map(row->{var value=held.get(((Number)row.get("id")).longValue());decide(c,"platform-user.detail",value,false);return detailDto(value);}).toList();
            audit(c,("platform-user.detail"),plan);return rows.stream().findFirst();
        });
    }
    public List<PlatformUserRoleDto> roles(Long id) {
        positive(id);
        return within(((registry).requireExecutionPoints(Set.of("platform-user.roles")).action()),c->{
            var plan=plan(c,((registry).requireExecutionPoints(Set.of("platform-user.roles")).action()),ROLE_BINDINGS);var parameters=parameters(c,plan);parameters.put("id",id);
            String selection="SELECT DISTINCT r.id,CAST(r.id AS CHAR) role_id,CAST(p.user_id AS CHAR) user_id,CAST(NULL AS SIGNED) scope_tenant,p.status platform_status,r.code,r.name,r.description,r.enabled,r.builtin "
                +"FROM platform_user_profile p JOIN role_assignment a ON a.principal_id=p.user_id JOIN role r ON r.id=a.role_id "
                +"WHERE p.user_id=:id AND "+ACTIVE+" AND r.tenant_id IS NULL AND BINARY r.role_level=BINARY 'PLATFORM'";
            var selected=named.queryForList("SELECT v.* FROM ("+selection+") v WHERE "+plan.predicate()+" ORDER BY v.id LIMIT 501",parameters);
            if(selected.size()>500) throw new IllegalStateException("Assigned role response budget exceeded");
            var rows=new ArrayList<PlatformUserRoleDto>();
            for(var row:selected){
                parameters.put("selectedRole",row.get("id"));
                var current=named.queryForList(selection+" AND r.id=:selectedRole FOR SHARE",parameters);
                if(current.size()!=1||!row.equals(current.getFirst()))throw changed();
                // Protect the selected relation's expiry without unrelated users' assignments.
                var times=jdbc.queryForList("SELECT start_time,end_time FROM role_assignment WHERE principal_id=? AND role_id=? AND tenant_id IS NULL AND scope_id IS NULL AND BINARY scope_type=BINARY 'PLATFORM' AND BINARY principal_type=BINARY 'USER' AND BINARY status=BINARY 'ACTIVE' FOR SHARE",id,row.get("id"));
                protectTime(c,times);decide(c,"platform-user.roles",row,true);
                rows.add(new PlatformUserRoleDto(((Number)row.get("id")).longValue(),string(row,"code"),string(row,"name"),string(row,"description"),bool(row.get("enabled")),bool(row.get("builtin"))));
            }
            audit(c,("platform-user.roles"),plan);return rows;
        });
    }
    private Map<Long,Map<String,Object>> lockUsers(Context c,List<Map<String,Object>> selected){
        var result=new HashMap<Long,Map<String,Object>>();
        for(var row:selected.stream().sorted(Comparator.comparingLong(value->((Number)value.get("id")).longValue())).toList()){
            long id=((Number)row.get("id")).longValue();var params=new HashMap<String,Object>();params.put("id",id);
            // Match target-account mutation order: identity/profile before its assignment rows.
            var current=named.queryForList("SELECT "+USER_COLUMNS+USER_FROM+" AND u.id=:id FOR SHARE",params);
            if(current.size()!=1)throw changed();
            // Assignment projection depends only on this returned account. A current keyset walk
            // protects its exact principal range and referenced roles, never all platform assignments.
            boolean hasRole=false;long after=0;
            for(;;){
                var assignments=jdbc.queryForList("SELECT a.id,a.start_time,a.end_time,r.id role_id,r.enabled role_enabled,r.tenant_id role_tenant,r.role_level FROM role_assignment a JOIN role r ON r.id=a.role_id WHERE a.principal_id=? AND a.id>? AND a.tenant_id IS NULL AND a.scope_id IS NULL AND BINARY a.scope_type=BINARY 'PLATFORM' AND BINARY a.principal_type=BINARY 'USER' AND BINARY a.status=BINARY 'ACTIVE' ORDER BY a.id LIMIT 256 FOR SHARE",id,after);
                protectTime(c,assignments);
                for(var assignment:assignments){
                    after=((Number)assignment.get("id")).longValue();var start=local(assignment.get("start_time"));var end=local(assignment.get("end_time"));
                    var now=LocalDateTime.ofInstant(c.now(),zone);
                    if(start!=null&&!start.isAfter(now)&&(end==null||end.isAfter(now))&&assignment.get("role_tenant")==null&&"PLATFORM".equals(assignment.get("role_level"))&&bool(assignment.get("role_enabled")))hasRole=true;
                }
                if(assignments.size()<256)break;
            }
            var held=new HashMap<>(current.getFirst());held.put("has_role",hasRole?1:0);
            if(!same(row,held))throw changed();
            result.put(id,held);
        }
        return result;
    }
    private static boolean same(Map<String,Object> before,Map<String,Object> after){
        var left=new HashMap<>(before);var right=new HashMap<>(after);
        left.put("has_role",bool(left.get("has_role")));right.put("has_role",bool(right.get("has_role")));
        return left.equals(right);
    }
    private void protectTime(Context c,List<Map<String,Object>> rows){
        Instant until=c.deadline();for(var row:rows)for(String key:List.of("start_time","end_time")){
            var value=local(row.get(key));if(value!=null){var boundary=value.atZone(zone).toInstant();if(boundary.isAfter(c.now())&&boundary.isBefore(until))until=boundary;}
        }
        final Instant deadline=until;
        Runnable fresh=()->{if(clock.instant().isBefore(c.now())||!clock.instant().isBefore(deadline))throw new AccessDeniedException("Platform user projection expired");};
        fresh.run();TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh.run();}});
    }
    private void decide(Context c,String point,Map<String,Object> row,boolean role){
        var operation=registry.requireExecutionPoint(point);var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Text(c.actor().toString()));
        Map<String,String> fields=role?Map.of("userId","user_id","platformStatus","platform_status","roleId","role_id","roleCode","code"):Map.of("userId","user_id","platformStatus","platform_status","username","username");
        fields.forEach((key,column)->{Object value=row.get(column);if(value!=null&&!value.toString().isBlank())facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Text(value.toString()));});
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,role?"roleEnabled":"enabled"),new PolicyModel.Flag(bool(row.get("enabled"))));
        String id=role?row.get("user_id")+":"+row.get("role_id"):row.get("user_id").toString();
        var request=new PolicyModel.Request(c.actor().toString(),c.scope(),c.scope(),operation.action(),operation.resourceType(),true,facts,c.now());
        var snapshot=new PbacExecutionService.Snapshot(id,request,c.grants(),c.release().compile(registry,Set.of()),c.release().epoch(),c.now(),c.deadline());
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,id),()->true);
    }
    private static PlatformUserListItemDto listDto(Map<String,Object> r){return new PlatformUserListItemDto(((Number)r.get("id")).longValue(),string(r,"username"),string(r,"nickname"),string(r,"display_name"),bool(r.get("enabled")),bool(r.get("builtin")),string(r,"platform_status"),bool(r.get("has_role")),local(r.get("updated_at")),string(r,"revision"));}
    private static PlatformUserDetailDto detailDto(Map<String,Object> r){return new PlatformUserDetailDto(((Number)r.get("id")).longValue(),string(r,"username"),string(r,"nickname"),string(r,"display_name"),string(r,"email"),string(r,"phone"),bool(r.get("enabled")),bool(r.get("builtin")),bool(r.get("account_non_expired")),bool(r.get("account_non_locked")),bool(r.get("credentials_non_expired")),string(r,"platform_status"),bool(r.get("has_role")),local(r.get("last_login_at")),local(r.get("created_at")),local(r.get("updated_at")));}
    private static String string(Map<String,Object> row,String key){return Objects.toString(row.get(key),null);}
    private static LocalDateTime local(Object value){return value==null?null:value instanceof LocalDateTime local?local:((java.sql.Timestamp)value).toLocalDateTime();}
    private static boolean bool(Object value){if(value instanceof Boolean flag)return flag;if(value instanceof Number number&&(number.longValue()==0||number.longValue()==1))return number.longValue()==1;throw new IllegalStateException("Invalid platform user security flag");}
    private static org.springframework.web.server.ResponseStatusException changed(){return new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Platform user projection changed; retry required");}
    private void audit(Context c,String point,SqlPolicyQueryCompiler.Plan plan) {
        plan.requireFresh(clock.instant());audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(point,"platform"),c.actor().toString(),c.scope(),
            new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),c.release().epoch(),clock.instant()));plan.requireFresh(clock.instant());
    }
    private static void positive(Long id){if(id==null || id<=0)throw new IllegalArgumentException("Positive platform user required");}
    private static String text(String value,int max){if(value==null || value.isBlank())return null;var text=value.strip();if(text.length()>max || !java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(text))throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("Invalid query text");return text;}
}
