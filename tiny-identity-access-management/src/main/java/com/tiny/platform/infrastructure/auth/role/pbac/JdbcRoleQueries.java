package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.*;
import com.tiny.platform.identityaccess.application.service.RoleQueries;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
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

/** Current, scoped role projections. No binding IDs are inferred from role read permission. */
public final class JdbcRoleQueries implements RoleQueries {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence platformSources;
    private final JdbcTenantRoleGrantFence tenantSources;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final TransactionTemplate transaction;
    private static final SqlPolicyQueryCompiler.Bindings BINDINGS=new SqlPolicyQueryCompiler.Bindings("r.tenant_id",Map.of(
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),"r.role_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"code")),"r.code",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"name")),"r.name",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"enabled")),"r.enabled",
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"builtin")),"r.builtin",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"riskLevel")),"r.risk_level",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"approvalMode")),"r.approval_mode"),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("role.detail").attributeSchema());
    public JdbcRoleQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Consumer<PbacExecutionService.AuditRecord> audit) {
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);
        platformSources=new JdbcPlatformRoleGrantFence(source,zone,clock);tenantSources=new JdbcTenantRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    @Override public Page list(RoleRequestDto query,int page,int size) {
        if(page<0 || page>9999 || size<1 || size>100)throw new IllegalArgumentException("Role page exceeds 100 rows or 10000 pages");
        Objects.requireNonNull(query);return execute("role.list",null,search(query.getName()),search(query.getCode()),page,size,false);
    }
    @Override public Optional<RoleResponseDto> detail(long id) {
        if(id<=0)throw new IllegalArgumentException("Positive role ID required");
        return execute("role.detail",id,null,null,0,1,false).records().stream().findFirst();
    }
    @Override public List<RoleResponseDto> options() {return execute("role.options",null,null,null,0,500,true).records();}
    private Page execute(String point,Long target,String name,String code,int page,int size,boolean completeOptions) {
        if(TransactionSynchronizationManager.isActualTransactionActive() &&
            (TransactionSynchronizationManager.isCurrentTransactionReadOnly() || !Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())))
            throw new IllegalStateException("Role read requires writable repeatable-read composition");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth);
        if(auth==null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken || actor==null || actor<=0)throw new AccessDeniedException("Current subject required");
        Long tenant=TenantContext.getActiveTenantId();String type=TenantContext.getActiveScopeType();
        boolean platform="PLATFORM".equals(type);
        if(platform) {
            if(tenant!=null || TenantContext.getActiveScopeId()!=null || CurrentActorResolver.resolveActiveTenantId(auth)!=null)throw new AccessDeniedException("Exact platform scope required");
        } else if(!"TENANT".equals(type) || tenant==null || tenant<=0 || !tenant.equals(TenantContext.getActiveScopeId()) || !tenant.equals(CurrentActorResolver.resolveActiveTenantId(auth))) {
            throw new AccessDeniedException("Exact tenant management scope required");
        }
        var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":tenant.toString());
        try {return transaction.execute(tx->{
            var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            if(platform)return platformSources.execute(actor,((registry).requireExecutionPoints(Set.of(point)).action()),current->query(point,target,name,code,page,size,completeOptions,actor,tenant,scope,release,
                current.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),current.validUntil()));
            return tenantSources.execute(actor,tenant,((registry).requireExecutionPoints(Set.of(point)).action()),current->query(point,target,name,code,page,size,completeOptions,actor,tenant,scope,release,
                current.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),current.validUntil()));
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current role read authority required",denied);}
    }
    private Page query(String point,Long target,String name,String code,int page,int size,boolean completeOptions,long actor,Long tenant,
            PolicyModel.Scope scope,PolicyRelease release,List<PolicyModel.Grant> grants,Instant expires) {
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,((registry).requireExecutionPoints(Set.of(point)).action()),("managed-role"),grants,release.policies()))
            throw new AccessDeniedException("Current scoped role read policy required");
        String level=tenant==null?"PLATFORM":"TENANT";
        var request=new PolicyModel.Request(Long.toString(actor),scope,scope,((registry).requireExecutionPoints(Set.of(point)).action()),("managed-role"),true,
            Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor))),clock.instant());
        var plan=new SqlPolicyQueryCompiler().compile(request,grants,release.policies(),release.platformConstraints(),BINDINGS,expires);
        var parameters=new HashMap<String,Object>(plan.parameters());parameters.put("scopeTenant",tenant);parameters.put("level",level);
        String predicate=plan.predicate();
        if(target!=null){predicate+=" AND r.id=:target";parameters.put("target",target);}
        if(name!=null){predicate+=" AND LOCATE(LOWER(:name),LOWER(r.name))>0";parameters.put("name",name);}
        if(code!=null){predicate+=" AND LOCATE(LOWER(:code),LOWER(r.code))>0";parameters.put("code",code);}
        String relation="(SELECT id,CAST(id AS CHAR) role_id,tenant_id,name,code,description,builtin,enabled,risk_level,approval_mode,created_at,updated_at FROM role WHERE tenant_id <=> :scopeTenant AND BINARY role_level=BINARY :level) r WHERE "+predicate;
        long count=Objects.requireNonNull(named.queryForObject("SELECT COUNT(*) FROM "+relation,parameters,Long.class));
        if(completeOptions && count>size)throw new IllegalStateException("Visible role options exceed 500; use paged role query");
        parameters.put("limit",size);parameters.put("offset",Math.multiplyExact(page,size));
        org.springframework.jdbc.core.RowMapper<RoleResponseDto> mapper=(rs,index)->{
            var dto=new RoleResponseDto(rs.getLong("id"),rs.getString("name"),rs.getString("code"),rs.getString("description"),rs.getInt("builtin")==1,rs.getInt("enabled")==1,
                rs.getObject("created_at",LocalDateTime.class),rs.getObject("updated_at",LocalDateTime.class));
            dto.setRecordTenantId(tenant);dto.setRiskLevel(rs.getString("risk_level"));dto.setApprovalMode(rs.getString("approval_mode"));return dto;
        };
        var rows=named.query("SELECT r.* FROM "+relation+" ORDER BY r.id LIMIT :limit OFFSET :offset",parameters,mapper);
        var bundle=release.compile(registry,Set.of());
        for(var row:rows){
            var held=jdbc.query("SELECT id,name,code,description,builtin,enabled,risk_level,approval_mode,created_at,updated_at FROM role WHERE id=? AND tenant_id <=> ? AND BINARY role_level=BINARY ? FOR SHARE",mapper,row.getId(),tenant,level);
            if(held.size()!=1||!projection(row).equals(projection(held.getFirst())))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Role changed during query; retry required");
            var facts=new HashMap<>(request.facts());
            Map.of("roleId",row.getId().toString(),"code",row.getCode(),"name",row.getName(),"riskLevel",row.getRiskLevel(),"approvalMode",row.getApprovalMode()).forEach((key,value)->facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Text(value)));
            facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"enabled"),new PolicyModel.Flag(row.isEnabled()));
            facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"builtin"),new PolicyModel.Flag(row.isBuiltin()));
            var objectRequest=new PolicyModel.Request(request.subjectId(),scope,scope,request.action(),request.resourceType(),true,facts,request.now());
            var snapshot=new PbacExecutionService.Snapshot(row.getId().toString(),objectRequest,grants,bundle,release.epoch(),request.now(),expires);
            new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,row.getId().toString()),()->true);
        }
        plan.requireFresh(clock.instant());
        audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(point,target==null?scope.id():target.toString()),Long.toString(actor),scope,
            new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),release.epoch(),clock.instant()));
        plan.requireFresh(clock.instant());
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){plan.requireFresh(clock.instant());}});
        return new Page(rows,count);
    }
    private static List<Object> projection(RoleResponseDto row){return Arrays.asList(row.getId(),row.getRecordTenantId(),row.getName(),row.getCode(),row.getDescription(),row.isBuiltin(),row.isEnabled(),row.getRiskLevel(),row.getApprovalMode(),row.getCreatedAt(),row.getUpdatedAt());}
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument) {
        return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,("managed-role"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));
    }
    private static String search(String value){if(value==null || value.isBlank())return null;String s=value.strip();if(s.length()>128 || !java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(s))throw new IllegalArgumentException("Invalid role search text");return s;}
}
