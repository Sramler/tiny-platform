package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.auth.role.domain.*;
import com.tiny.platform.accesscontrol.domain.model.RoleConstraintKind;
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
public class RoleConstraintReadService {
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
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"kind")),"a.rule_kind"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ruleId")),"a.rule_id_text"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),"a.role_id_text"),
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"relatedRoleId")),"a.related_id_text"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"scopeType")),"a.rule_scope"),
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"maxAssignments")),"a.rule_max")),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("platform-role-constraint.cardinality").attributeSchema());
    public RoleConstraintReadService(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit) {
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);
        this.recentAge=Objects.requireNonNull(recentAge);if(recentAge.isZero()||recentAge.isNegative())throw new IllegalArgumentException("Positive authentication freshness required");
        platform=new JdbcPlatformRoleGrantFence(source,zone,clock);tenant=new JdbcTenantRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    public List<RoleHierarchy> hierarchy(boolean platformScope) {return rows(platformScope,RoleConstraintKind.HIERARCHY,(rs,index)->{
        var row=new RoleHierarchy();row.setChildRoleId(rs.getLong("child_role_id"));row.setParentRoleId(rs.getLong("parent_role_id"));return row;});}
    public List<RoleMutex> mutex(boolean platformScope) {return rows(platformScope,RoleConstraintKind.MUTEX,(rs,index)->{
        var row=new RoleMutex();row.setLeftRoleId(rs.getLong("left_role_id"));row.setRightRoleId(rs.getLong("right_role_id"));return row;});}
    public List<RolePrerequisite> prerequisite(boolean platformScope) {return rows(platformScope,RoleConstraintKind.PREREQUISITE,(rs,index)->{
        var row=new RolePrerequisite();row.setRoleId(rs.getLong("role_id"));row.setRequiredRoleId(rs.getLong("required_role_id"));return row;});}
    public List<RoleCardinality> cardinality(boolean platformScope) {return rows(platformScope,RoleConstraintKind.CARDINALITY,(rs,index)->{
        var row=new RoleCardinality();row.setRoleId(rs.getLong("role_id"));row.setScopeType(rs.getString("scope_type"));row.setMaxAssignments(rs.getInt("max_assignments"));return row;});}
    private <T>List<T> rows(boolean platformScope,RoleConstraintKind kind,org.springframework.jdbc.core.RowMapper<T> mapper) {
        return execute(platformScope,kind,c->{
            var request=new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),c.action(),c.resource(),true,
                Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(c.actor())),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(c.totp())),clock.instant());
            var plan=new SqlPolicyQueryCompiler().compile(request,c.grants(),c.release().policies(),c.release().platformConstraints(),BINDINGS,c.expires());
            String role=switch(kind){case HIERARCHY->"child_role_id";case MUTEX->"left_role_id";default->"role_id";};
            String related=switch(kind){case HIERARCHY->"CAST(e.parent_role_id AS CHAR)";case MUTEX->"CAST(e.right_role_id AS CHAR)";case PREREQUISITE->"CAST(e.required_role_id AS CHAR)";case CARDINALITY->"NULL";};
            String scope=kind==RoleConstraintKind.CARDINALITY?"e.scope_type":"NULL";
            String max=kind==RoleConstraintKind.CARDINALITY?"e.max_assignments":"NULL";
            String relation="(SELECT e.*,'"+kind.key()+"' rule_kind,CAST(e.id AS CHAR) rule_id_text,CAST(e."+role+" AS CHAR) role_id_text,"+related+" related_id_text,"+scope+" rule_scope,"+max+" rule_max FROM role_"+kind.key()+" e WHERE e.tenant_id <=> :owner) a";
            var params=new HashMap<String,Object>(plan.parameters());params.put("owner",c.tenant());
            var result=named.query("SELECT a.* FROM "+relation+" WHERE "+plan.predicate()+" ORDER BY a.id LIMIT 1001",params,mapper);
            if(result.size()>1000)throw new AccessDeniedException("Constraint query exceeds result budget");
            if(!clock.instant().isBefore(plan.validUntil()))throw new AccessDeniedException("Constraint query plan expired");
            return List.copyOf(result);
        });
    }
    private <T>T execute(boolean isPlatform,RoleConstraintKind kind,Function<Context,T> query) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Constraint query must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current subject required");
        Long tenantId=TenantContext.getActiveTenantId();
        if(isPlatform?!"PLATFORM".equals(TenantContext.getActiveScopeType())||tenantId!=null||TenantContext.getActiveScopeId()!=null||com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport.resolveActiveTenantId(auth)!=null:
            !"TENANT".equals(TenantContext.getActiveScopeType())||tenantId==null||tenantId<=0||!tenantId.equals(TenantContext.getActiveScopeId())||!tenantId.equals(com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport.resolveActiveTenantId(auth)))
            throw new AccessDeniedException("Constraint HTTP domain must match the exact current scope");
        String point=(isPlatform?"platform":"tenant")+"-role-constraint."+kind.key();
        var scope=new PolicyModel.Scope(isPlatform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,isPlatform?"platform":tenantId.toString());
        var operation=registry.requireExecutionPoint(point);var proof=RecentAuthenticationFacts.evaluate(auth,AuthenticationFactorType.TOTP,clock.instant(),recentAge);
        try{return transaction.execute(tx->{
            var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            if(isPlatform)return platform.execute(actor,operation.action(),s->finish(point,context(actor,null,scope,operation.action(),operation.resourceType(),release,
                s.grants().stream().map(g->grant(actor,scope,operation.resourceType(),g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil(),proof),query));
            return tenant.execute(actor,tenantId,operation.action(),s->finish(point,context(actor,tenantId,scope,operation.action(),operation.resourceType(),release,
                s.grants().stream().map(g->grant(actor,scope,operation.resourceType(),g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil(),proof),query));
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current constraint query authority required",denied);}
    }
    private Context context(long actor,Long tenant,PolicyModel.Scope scope,String action,String resource,PolicyRelease release,List<PolicyModel.Grant> grants,Instant source,RecentAuthenticationFacts.Evidence proof) {
        var request=new PolicyModel.Request(Long.toString(actor),scope,scope,action,resource,true,Map.of(),clock.instant());
        var until=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,grants,release.policies(),release.platformConstraints(),proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),source);
        return new Context(actor,tenant,scope,action,resource,release,grants,until,proof.state().name());
    }
    private <T>T finish(String point,Context c,Function<Context,T> query) {
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(c.scope(),c.action(),c.resource(),c.grants(),c.release().policies()))
            throw new AccessDeniedException("Current scoped constraint query policy required");
        // Policy/source fences protect authorization; the owned RR transaction fixes the returned rule snapshot.
        T result=query.apply(c);fresh(c);
        audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(point,c.scope().id()),Long.toString(c.actor()),c.scope(),
            new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),c.release().epoch(),clock.instant()));
        fresh(c);TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(c);}});return result;
    }
    private void fresh(Context c){if(!clock.instant().isBefore(c.expires()))throw new AccessDeniedException("Constraint query authorization expired");}
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,String resource,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,resource,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
}
