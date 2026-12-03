package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.service.RolePermissionQueries;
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

/** Current permission binding projections; independent from role metadata and delegation authority. */
public final class JdbcRolePermissionQueries implements RolePermissionQueries {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence platformSources;
    private final JdbcTenantRoleGrantFence tenantSources;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final TransactionTemplate transaction;
    private static final SqlPolicyQueryCompiler.Bindings BINDINGS=new SqlPolicyQueryCompiler.Bindings("b.tenant_id",Map.of(
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),"b.role_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionId")),"b.permission_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionCode")),"b.permission_code",
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionEnabled")),"b.permission_enabled",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")),"b.role_enabled",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleBuiltin")),"b.role_builtin",
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"riskLevel")),"b.risk_level",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"approvalMode")),"b.approval_mode"),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("role.permissions.read").attributeSchema());
    public JdbcRolePermissionQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Consumer<PbacExecutionService.AuditRecord> audit) {
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);
        platformSources=new JdbcPlatformRoleGrantFence(source,zone,clock);tenantSources=new JdbcTenantRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    @Override public List<Long> visiblePermissionIds(long roleId) {
        if(roleId<=0)throw new IllegalArgumentException("Positive role ID required");
        if(TransactionSynchronizationManager.isActualTransactionActive() &&
            (TransactionSynchronizationManager.isCurrentTransactionReadOnly() || !Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())))
            throw new IllegalStateException("Role binding read requires writable repeatable-read composition");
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
            if(platform)return platformSources.execute(actor,((registry).requireExecutionPoints(Set.of("role.permissions.read")).action()),current->query(roleId,actor,tenant,scope,release,
                current.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),current.validUntil()));
            return tenantSources.execute(actor,tenant,((registry).requireExecutionPoints(Set.of("role.permissions.read")).action()),current->query(roleId,actor,tenant,scope,release,
                current.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),current.validUntil()));
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current role read authority required",denied);}
    }
    private List<Long> query(long roleId,long actor,Long tenant,PolicyModel.Scope scope,PolicyRelease release,List<PolicyModel.Grant> grants,Instant expires) {
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,((registry).requireExecutionPoints(Set.of("role.permissions.read")).action()),("role-permission"),grants,release.policies()))
            throw new AccessDeniedException("Current binding read policy required");
        String level=tenant==null?"PLATFORM":"TENANT";
        var roles=jdbc.queryForList("SELECT id FROM role WHERE id=? AND tenant_id <=> ? AND BINARY role_level=BINARY ? FOR SHARE",Long.class,roleId,tenant,level);
        if(roles.size()!=1)throw new AccessDeniedException("Managed role unavailable");
        var ids=jdbc.queryForList("SELECT permission_id FROM role_permission WHERE role_id=? AND normalized_tenant_id=? ORDER BY permission_id LIMIT 10001 FOR SHARE",Long.class,roleId,tenant==null?0:tenant);
        if(ids.size()>10000)throw new IllegalStateException("Role binding query budget exceeded");
        var request=new PolicyModel.Request(Long.toString(actor),scope,scope,((registry).requireExecutionPoints(Set.of("role.permissions.read")).action()),("role-permission"),true,
            Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor))),clock.instant());
        var plan=new SqlPolicyQueryCompiler().compile(request,grants,release.policies(),release.platformConstraints(),BINDINGS,expires);
        var parameters=new HashMap<String,Object>(plan.parameters());parameters.put("scopeTenant",tenant);parameters.put("normalizedTenant",tenant==null?0:tenant);parameters.put("level",level);parameters.put("role",roleId);
        String relation="""
            (SELECT p.id id,CAST(p.id AS CHAR) permission_id,p.permission_code,CAST(p.enabled AS SIGNED) permission_enabled,
                CAST(r.id AS CHAR) role_id,r.tenant_id,CAST(r.enabled AS SIGNED) role_enabled,CAST(r.builtin AS SIGNED) role_builtin,r.risk_level,r.approval_mode
             FROM role_permission rp JOIN role r ON r.id=rp.role_id JOIN permission p ON p.id=rp.permission_id
             WHERE r.id=:role AND r.tenant_id <=> :scopeTenant AND BINARY r.role_level=BINARY :level
               AND rp.normalized_tenant_id=:normalizedTenant AND p.normalized_tenant_id=:normalizedTenant) b
            """;
        var result=named.queryForList("SELECT b.id FROM "+relation+" WHERE "+plan.predicate()+" ORDER BY b.id LIMIT 10001",parameters,Long.class);
        if(result.size()>10000)throw new IllegalStateException("Visible binding query budget exceeded");
        plan.requireFresh(clock.instant());
        audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation("role.permissions.read",Long.toString(roleId)),Long.toString(actor),scope,
            new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),release.epoch(),clock.instant()));
        plan.requireFresh(clock.instant());
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){plan.requireFresh(clock.instant());}});
        return List.copyOf(result);
    }
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument) {
        return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,("role-permission"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));
    }
}
