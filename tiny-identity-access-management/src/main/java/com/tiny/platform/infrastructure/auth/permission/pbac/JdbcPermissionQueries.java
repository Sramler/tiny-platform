package com.tiny.platform.infrastructure.auth.permission.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.application.dto.PermissionManagementDtos.*;
import com.tiny.platform.accesscontrol.application.dto.PermissionOptionDto;
import com.tiny.platform.accesscontrol.application.service.PermissionQueries;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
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

/** Bounded current permission projections; definition access never implies binding visibility. */
public final class JdbcPermissionQueries implements PermissionQueries {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence platform;
    private final JdbcTenantRoleGrantFence tenant;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private record Context(long actor,Long tenant,PolicyModel.Scope scope,String action,String resource,
        PolicyRelease release,List<PolicyModel.Grant> grants,Instant expires) {}
    private record Search(Long id,String keyword,String module,Boolean enabled,int limit,boolean truncate) {}
    private static final SqlPolicyQueryCompiler.Bindings DEFINITIONS=new SqlPolicyQueryCompiler.Bindings("p.tenant_id",Map.of(
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionId")),"p.permission_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionCode")),"p.permission_code",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionName")),"p.permission_name",
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"moduleCode")),"p.module_code",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionEnabled")),"p.permission_enabled"),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("permission.detail").attributeSchema());
    private static final SqlPolicyQueryCompiler.Bindings ROLES=new SqlPolicyQueryCompiler.Bindings("b.tenant_id",Map.of(
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionId")),"b.permission_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionCode")),"b.permission_code",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionEnabled")),"b.permission_enabled",
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),"b.role_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleCode")),"b.code",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleName")),"b.name",
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")),"b.role_enabled",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleBuiltin")),"b.role_builtin",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleRiskLevel")),"b.risk_level",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleApprovalMode")),"b.approval_mode"),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("permission.roles.read").attributeSchema());
    public JdbcPermissionQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Consumer<PbacExecutionService.AuditRecord> audit) {
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);
        platform=new JdbcPlatformRoleGrantFence(source,zone,clock);tenant=new JdbcTenantRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    @Override public List<PermissionListItemDto> list(String keyword,String moduleCode,Boolean enabled) {
        var search=new Search(null,text(keyword),text(moduleCode),enabled,5000,false);
        return execute("permission.list",null,c->definitions(c,search));
    }
    @Override public Optional<PermissionDetailDto> detail(long id) {
        positive(id);return execute("permission.detail",id,c->definitions(c,new Search(id,null,null,null,1,false)).stream()
            .map(row->new PermissionDetailDto(row.id(),row.permissionCode(),row.permissionName(),row.moduleCode(),row.enabled(),row.updatedAt())).findFirst());
    }
    @Override public List<PermissionOptionDto> options(String keyword,int limit) {
        if(limit<1||limit>100)throw new IllegalArgumentException("Permission option limit must be 1..100");
        var search=new Search(null,text(keyword),null,true,limit,true);
        return execute("permission.options",null,c->definitions(c,search).stream().map(row->new PermissionOptionDto(row.id(),row.permissionCode(),row.permissionName())).toList());
    }
    @Override public List<PermissionRoleBindingDto> roles(long id) {positive(id);return execute("permission.roles.read",id,c->bindings(c,id));}
    private <T>T execute(String point,Long target,Function<Context,T> query) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Permission query must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current subject required");
        Long tenantId=TenantContext.getActiveTenantId();boolean isPlatform="PLATFORM".equals(TenantContext.getActiveScopeType());
        if(isPlatform?tenantId!=null||TenantContext.getActiveScopeId()!=null||CurrentActorResolver.resolveActiveTenantId(auth)!=null:
            !"TENANT".equals(TenantContext.getActiveScopeType())||tenantId==null||tenantId<=0||!tenantId.equals(TenantContext.getActiveScopeId())||!tenantId.equals(CurrentActorResolver.resolveActiveTenantId(auth)))
            throw new AccessDeniedException("Exact permission management scope required");
        var scope=new PolicyModel.Scope(isPlatform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,isPlatform?"platform":tenantId.toString());
        var operation=registry.requireExecutionPoint(point);String action=operation.action(),resource=operation.resourceType();
        try{return transaction.execute(tx->{
            var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            if(isPlatform)return platform.execute(actor,action,s->finish(point,target,new Context(actor,tenantId,scope,action,resource,release,
                s.grants().stream().map(g->grant(actor,scope,resource,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil()),query));
            return tenant.execute(actor,tenantId,action,s->finish(point,target,new Context(actor,tenantId,scope,action,resource,release,
                s.grants().stream().map(g->grant(actor,scope,resource,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil()),query));
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current permission query authority required",denied);}
    }
    private <T>T finish(String point,Long target,Context context,Function<Context,T> query) {
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(context.scope(),context.action(),context.resource(),context.grants(),context.release().policies()))
            throw new AccessDeniedException("Current scoped permission query policy required");
        T result=query.apply(context);fresh(context);
        audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(point,target==null?context.scope().id():target.toString()),Long.toString(context.actor()),context.scope(),
            new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),context.release().epoch(),clock.instant()));
        fresh(context);TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(context);}});
        return result;
    }
    private SqlPolicyQueryCompiler.Plan plan(Context c,SqlPolicyQueryCompiler.Bindings bindings) {
        var request=new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),c.action(),c.resource(),true,
            Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(c.actor()))),clock.instant());
        return new SqlPolicyQueryCompiler().compile(request,c.grants(),c.release().policies(),c.release().platformConstraints(),bindings,c.expires());
    }
    private List<PermissionListItemDto> definitions(Context c,Search search) {
        var plan=plan(c,DEFINITIONS);var parameters=new HashMap<String,Object>(plan.parameters());parameters.put("tenant",c.tenant());
        String predicate=plan.predicate();
        if(search.id()!=null){predicate+=" AND p.id=:target";parameters.put("target",search.id());}
        if(search.keyword()!=null){predicate+=" AND (LOCATE(LOWER(:keyword),LOWER(p.permission_code))>0 OR LOCATE(LOWER(:keyword),LOWER(p.permission_name))>0)";parameters.put("keyword",search.keyword());}
        if(search.module()!=null){predicate+=" AND BINARY p.module_code=BINARY :module";parameters.put("module",search.module());}
        if(search.enabled()!=null){predicate+=" AND p.permission_enabled=:enabled";parameters.put("enabled",search.enabled()?1:0);}
        parameters.put("limit",search.limit()+(search.truncate()?0:1));
        String relation="(SELECT id,CAST(id AS CHAR) permission_id,tenant_id,permission_code,permission_name,module_code,CAST(enabled AS SIGNED) permission_enabled,updated_at FROM permission WHERE tenant_id <=> :tenant) p";
        org.springframework.jdbc.core.RowMapper<PermissionListItemDto> mapper=(rs,index)->
            new PermissionListItemDto(rs.getLong("id"),rs.getString("permission_code"),rs.getString("permission_name"),rs.getString("module_code"),rs.getInt("permission_enabled")==1,rs.getObject("updated_at",LocalDateTime.class));
        var rows=named.query("SELECT p.* FROM "+relation+" WHERE "+predicate+" ORDER BY p.permission_code,p.id LIMIT :limit",parameters,mapper);
        if(!search.truncate()&&rows.size()>search.limit())throw new IllegalStateException("Visible permission result exceeds budget; narrow filters");
        var bundle=c.release().compile(registry,Set.of());
        for(var row:rows.stream().sorted(Comparator.comparingLong(PermissionListItemDto::id)).toList()){
            var held=jdbc.query("SELECT id,permission_code,permission_name,module_code,CAST(enabled AS SIGNED) permission_enabled,updated_at FROM permission WHERE id=? AND tenant_id <=> ? FOR SHARE",mapper,row.id(),c.tenant());
            if(held.size()!=1||!row.equals(held.getFirst()))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Permission changed during query; retry required");
            var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
            facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Text(Long.toString(c.actor())));
            facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionId"),new PolicyModel.Text(Long.toString(row.id())));
            facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionCode"),new PolicyModel.Text(row.permissionCode()));
            if(row.permissionName()!=null&&!row.permissionName().isBlank())facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionName"),new PolicyModel.Text(row.permissionName()));
            if(row.moduleCode()!=null&&!row.moduleCode().isBlank())facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"moduleCode"),new PolicyModel.Text(row.moduleCode()));
            facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionEnabled"),new PolicyModel.Flag(row.enabled()));
            var now=clock.instant();var request=new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),c.action(),c.resource(),true,facts,now);
            var snapshot=new PbacExecutionService.Snapshot(Long.toString(row.id()),request,c.grants(),bundle,c.release().epoch(),now,c.expires());
            String point=search.id()!=null?"permission.detail":search.truncate()?"permission.options":"permission.list";
            new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,Long.toString(row.id())),()->true);
        }
        plan.requireFresh(clock.instant());return List.copyOf(rows);
    }
    private List<PermissionRoleBindingDto> bindings(Context c,long id) {
        var target=jdbc.queryForList("SELECT id FROM permission WHERE id=? AND tenant_id <=> ? FOR SHARE",Long.class,id,c.tenant());
        if(target.isEmpty())return List.of();
        var plan=plan(c,ROLES);var parameters=new HashMap<String,Object>(plan.parameters());parameters.put("tenant",c.tenant());parameters.put("normalized",c.tenant()==null?0:c.tenant());parameters.put("permission",id);parameters.put("level",c.tenant()==null?"PLATFORM":"TENANT");
        String selection="""
            SELECT r.id,CAST(r.id AS CHAR) role_id,r.code,r.name,r.tenant_id,CAST(r.enabled AS SIGNED) role_enabled,
                CAST(r.builtin AS SIGNED) role_builtin,r.risk_level,r.approval_mode,CAST(p.id AS CHAR) permission_id,p.permission_code,CAST(p.enabled AS SIGNED) permission_enabled
             FROM permission p JOIN role_permission rp ON rp.permission_id=p.id JOIN role r ON r.id=rp.role_id
             WHERE p.id=:permission AND p.tenant_id <=> :tenant AND rp.normalized_tenant_id=:normalized
                AND r.tenant_id <=> :tenant AND BINARY r.role_level=BINARY :level
            """;
        var rows=named.queryForList("SELECT b.* FROM ("+selection+") b WHERE "+plan.predicate()+" ORDER BY b.id LIMIT 5001",parameters);
        if(rows.size()>5000)throw new IllegalStateException("Visible permission bindings exceed budget");
        var bundle=c.release().compile(registry,Set.of());var result=new ArrayList<PermissionRoleBindingDto>();
        for(var row:rows){
            parameters.put("selectedRole",row.get("id"));
            var held=named.queryForList(selection+" AND r.id=:selectedRole FOR SHARE",parameters);
            if(held.size()!=1||!row.equals(held.getFirst()))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Permission binding changed during query; retry required");
            var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Text(Long.toString(c.actor())));
            Map.of("permissionId","permission_id","permissionCode","permission_code","roleId","role_id","roleCode","code","roleName","name","roleRiskLevel","risk_level","roleApprovalMode","approval_mode").forEach((key,column)->{
                Object value=row.get(column);if(value!=null&&!value.toString().isBlank())facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Text(value.toString()));
            });
            Map.of("permissionEnabled","permission_enabled","roleEnabled","role_enabled","roleBuiltin","role_builtin").forEach((key,column)->facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Flag(((Number)row.get(column)).longValue()==1)));
            var now=clock.instant();String object=id+":"+row.get("id");
            var request=new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),c.action(),c.resource(),true,facts,now);
            var snapshot=new PbacExecutionService.Snapshot(object,request,c.grants(),bundle,c.release().epoch(),now,c.expires());
            new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation("permission.roles.read",object),()->true);
            result.add(new PermissionRoleBindingDto(((Number)row.get("id")).longValue(),Objects.toString(row.get("code"),null),Objects.toString(row.get("name"),null)));
        }
        plan.requireFresh(clock.instant());return List.copyOf(result);
    }
    private void fresh(Context c){if(!clock.instant().isBefore(c.expires()))throw new AccessDeniedException("Permission query authorization expired");}
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,String resource,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,resource,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private static void positive(long value){if(value<=0)throw new IllegalArgumentException("Positive permission ID required");}
    private static String text(String value){if(value==null||value.isBlank())return null;var result=value.strip();if(result.length()>128||!java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(result))throw new IllegalArgumentException("Invalid permission search");return result;}
}
