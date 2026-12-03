package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.auth.role.domain.RoleConstraintViolationLog;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.data.domain.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Final query PEP: exact owner scope and policy predicates precede pagination and counts. */
public class RoleConstraintViolationLogQueryService {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence platform;
    private final JdbcTenantRoleGrantFence tenant;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private record Context(long actor,Long tenant,PolicyModel.Scope scope,String action,String resource,
        PolicyRelease release,List<PolicyModel.Grant> grants,Instant expires,String totp) {}
    private static final SqlPolicyQueryCompiler.Bindings BINDINGS=new SqlPolicyQueryCompiler.Bindings("a.tenant_id",Map.ofEntries(
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"violationId")),"a.violation_id_text"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"principalType")),"a.principal_type"),
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"principalId")),"a.principal_id_text"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"scopeType")),"a.scope_type"),
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"scopeId")),"a.scope_id_text"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"violationType")),"a.violation_type"),
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"violationCode")),"a.violation_code")),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("platform-role-constraint.violations").attributeSchema());
    public RoleConstraintViolationLogQueryService(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit) {
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);
        this.recentAge=Objects.requireNonNull(recentAge);if(recentAge.isZero()||recentAge.isNegative())throw new IllegalArgumentException("Positive authentication freshness required");
        platform=new JdbcPlatformRoleGrantFence(source,zone,clock);tenant=new JdbcTenantRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    public Page<RoleConstraintViolationLog> query(Long tenantId,String principalType,Long principalId,String scopeType,Long scopeId,
            String violationType,String violationCode,LocalDateTime from,LocalDateTime to,Pageable page) {
        if(tenantId==null||tenantId<=0||!tenantId.equals(TenantContext.getActiveTenantId()))throw new AccessDeniedException("Exact current tenant required");
        return page(false,principalType,principalId,scopeType,scopeId,violationType,violationCode,from,to,page);
    }
    public Page<RoleConstraintViolationLog> queryInPlatform(String principalType,Long principalId,String scopeType,Long scopeId,
            String violationType,String violationCode,LocalDateTime from,LocalDateTime to,Pageable page) {
        return page(true,principalType,principalId,scopeType,scopeId,violationType,violationCode,from,to,page);
    }
    private Page<RoleConstraintViolationLog> page(boolean isPlatform,String principalType,Long principalId,String scopeType,Long scopeId,
            String violationType,String violationCode,LocalDateTime from,LocalDateTime to,Pageable page) {
        if(page==null||page.isUnpaged()||page.getPageSize()>200||page.getOffset()>100000
                ||page.getSort().stream().anyMatch(o->!o.getProperty().equals("createdAt")||o.isAscending()))throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("Invalid violation page budget or sort");
        if(from!=null&&to!=null&&from.isAfter(to))throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("Invalid violation time range");
        for(Long id:Arrays.asList(principalId,scopeId))if(id!=null&&id<=0)throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("Positive filter IDs required");
        return execute(isPlatform,c->{
            var request=new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),c.action(),c.resource(),true,
                Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(c.actor())),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(c.totp())),clock.instant());
            var plan=new SqlPolicyQueryCompiler().compile(request,c.grants(),c.release().policies(),c.release().platformConstraints(),BINDINGS,c.expires());
            var params=new HashMap<String,Object>(plan.parameters());params.put("owner",c.tenant());
            String relation="(SELECT e.*,CAST(e.id AS CHAR) violation_id_text,CAST(e.principal_id AS CHAR) principal_id_text,CAST(e.scope_id AS CHAR) scope_id_text FROM role_constraint_violation_log e WHERE e.tenant_id <=> :owner) a";
            var predicate=new StringBuilder(plan.predicate());
            add(predicate,params,"a.principal_type","principalType",text(principalType));add(predicate,params,"a.principal_id","principalId",principalId);
            add(predicate,params,"a.scope_type","scopeType",text(scopeType));add(predicate,params,"a.scope_id","scopeId",scopeId);
            add(predicate,params,"a.violation_type","violationType",text(violationType));add(predicate,params,"a.violation_code","violationCode",text(violationCode));
            if(from!=null){predicate.append(" AND a.created_at>=:from");params.put("from",from);}
            if(to!=null){predicate.append(" AND a.created_at<=:to");params.put("to",to);}
            long count=named.queryForObject("SELECT COUNT(*) FROM "+relation+" WHERE "+predicate,params,Long.class);
            params.put("limit",page.getPageSize());params.put("offset",page.getOffset());
            var rows=named.query("SELECT a.id,a.tenant_id,a.principal_type,a.principal_id,a.scope_type,a.scope_id,a.violation_type,a.violation_code,a.direct_role_ids,a.effective_role_ids,a.details,a.created_at FROM "+relation+" WHERE "+predicate+" ORDER BY a.created_at DESC,a.id DESC LIMIT :limit OFFSET :offset",params,(rs,index)->{
                var row=new RoleConstraintViolationLog();row.setId(rs.getLong("id"));row.setTenantId((Long)rs.getObject("tenant_id"));
                row.setPrincipalType(rs.getString("principal_type"));row.setPrincipalId((Long)rs.getObject("principal_id"));row.setScopeType(rs.getString("scope_type"));row.setScopeId((Long)rs.getObject("scope_id"));
                row.setViolationType(rs.getString("violation_type"));row.setViolationCode(rs.getString("violation_code"));row.setDirectRoleIds(rs.getString("direct_role_ids"));row.setEffectiveRoleIds(rs.getString("effective_role_ids"));
                row.setDetails(rs.getString("details"));row.setCreatedAt(rs.getObject("created_at",LocalDateTime.class));return row;});
            if(!clock.instant().isBefore(plan.validUntil()))throw new AccessDeniedException("Violation query plan expired");
            return new PageImpl<>(rows,page,count);
        });
    }
    private <T>T execute(boolean isPlatform,Function<Context,T> query) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Violation query must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current subject required");
        Long tenantId=TenantContext.getActiveTenantId();
        if(isPlatform?!"PLATFORM".equals(TenantContext.getActiveScopeType())||tenantId!=null||TenantContext.getActiveScopeId()!=null||com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport.resolveActiveTenantId(auth)!=null:
            !"TENANT".equals(TenantContext.getActiveScopeType())||tenantId==null||tenantId<=0||!tenantId.equals(TenantContext.getActiveScopeId())||!tenantId.equals(com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport.resolveActiveTenantId(auth)))
            throw new AccessDeniedException("Audit HTTP domain must match the exact current scope");
        String point=(isPlatform?"platform":"tenant")+"-role-constraint.violations";
        var scope=new PolicyModel.Scope(isPlatform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,isPlatform?"platform":tenantId.toString());
        var operation=registry.requireExecutionPoint(point);var proof=RecentAuthenticationFacts.evaluate(auth,AuthenticationFactorType.TOTP,clock.instant(),recentAge);
        try{return transaction.execute(tx->{
            var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            if(isPlatform)return platform.execute(actor,operation.action(),s->finish(point,context(actor,null,scope,operation.action(),operation.resourceType(),release,
                s.grants().stream().map(g->grant(actor,scope,operation.resourceType(),g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil(),proof),query));
            return tenant.execute(actor,tenantId,operation.action(),s->finish(point,context(actor,tenantId,scope,operation.action(),operation.resourceType(),release,
                s.grants().stream().map(g->grant(actor,scope,operation.resourceType(),g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil(),proof),query));
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current violation query authority required",denied);}
    }
    private Context context(long actor,Long tenant,PolicyModel.Scope scope,String action,String resource,PolicyRelease release,List<PolicyModel.Grant> grants,Instant source,RecentAuthenticationFacts.Evidence proof) {
        var request=new PolicyModel.Request(Long.toString(actor),scope,scope,action,resource,true,Map.of(),clock.instant());
        var until=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,grants,release.policies(),release.platformConstraints(),proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),source);
        return new Context(actor,tenant,scope,action,resource,release,grants,until,proof.state().name());
    }
    private <T>T finish(String point,Context c,Function<Context,T> query) {
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(c.scope(),c.action(),c.resource(),c.grants(),c.release().policies()))
            throw new AccessDeniedException("Current scoped violation query policy required");
        // Audit events are immutable; no row/gap lock on the audit table before its independent decision insert.
        T result=query.apply(c);fresh(c);
        audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(point,c.scope().id()),Long.toString(c.actor()),c.scope(),
            new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),c.release().epoch(),clock.instant()));
        fresh(c);TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(c);}});return result;
    }
    private void fresh(Context c){if(!clock.instant().isBefore(c.expires()))throw new AccessDeniedException("Violation query authorization expired");}
    private static void add(StringBuilder sql,Map<String,Object> params,String column,String key,Object value){if(value!=null){sql.append(" AND ").append(column).append("=:").append(key);params.put(key,value);}}
    private static String text(String value){if(value==null||value.isBlank())return null;if(value.length()>128)throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("Violation filter exceeds budget");return value.strip();}
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,String resource,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,resource,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
}
