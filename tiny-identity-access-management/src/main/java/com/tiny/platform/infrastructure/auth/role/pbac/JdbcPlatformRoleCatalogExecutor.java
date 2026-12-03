package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.CurrentSubjectIdentity;
import com.tiny.platform.core.oauth.tenant.ActiveTenantResponseSupport;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.service.PlatformRoleLookupService;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleOptionDto;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import java.time.Clock;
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

/** Application PEP: policy filtering precedes the result limit, including internal callers. */
public final class JdbcPlatformRoleCatalogExecutor implements PlatformRoleLookupService {
    private final JdbcPolicyReleaseStore releases;
    private final JdbcPlatformRoleGrantFence sources;
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final TransactionTemplate transaction;
    private static final SqlPolicyQueryCompiler.Bindings BINDINGS = new SqlPolicyQueryCompiler.Bindings("r.tenant_id",Map.of(
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id")),"r.role_id",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"code")),"r.code",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"name")),"r.name",
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"enabled")),"r.enabled",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"builtin")),"r.builtin",
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"riskLevel")),"r.risk_level",(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"approvalMode")),"r.approval_mode"),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("platform-role-catalog.read").attributeSchema());

    public JdbcPlatformRoleCatalogExecutor(DataSource source, PlatformTransactionManager manager, JdbcPolicyReleaseStore releases,
            JdbcPlatformRoleGrantFence sources, OperationRegistry registry, Clock clock, Consumer<PbacExecutionService.AuditRecord> audit) {
        this.releases=Objects.requireNonNull(releases);this.sources=Objects.requireNonNull(sources);this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);
        jdbc=new JdbcTemplate(Objects.requireNonNull(source));jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);
        transaction=new TransactionTemplate(Objects.requireNonNull(manager));transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    @Override public List<PlatformRoleOptionDto> findOptions(String keyword,int limit) {
        return findOptions(keyword, limit, null, 0);
    }
    @Override public List<PlatformRoleOptionDto> findAssignedOptions(long targetUserId, String keyword, long afterRoleId, int limit) {
        if (targetUserId <= 0 || afterRoleId < 0) throw new IllegalArgumentException("Valid target user and role cursor required");
        return findOptions(keyword, limit, targetUserId, afterRoleId);
    }
    private List<PlatformRoleOptionDto> findOptions(String keyword, int limit, Long targetUserId, long afterRoleId) {
        if(limit<1 || limit>500) throw new IllegalArgumentException("Role option limit must be 1..500");
        String search=keyword==null?null:keyword.strip();
        if(search!=null && (search.length()>128 || !java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(search)))
            throw new IllegalArgumentException("Role keyword exceeds its valid text budget");
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Role catalog must own its transaction");
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        Long actor=CurrentSubjectIdentity.resolveUserId(authentication);
        if(authentication==null || !authentication.isAuthenticated() || authentication instanceof AnonymousAuthenticationToken || actor==null || actor<=0
                || !"PLATFORM".equals(TenantContext.getActiveScopeType()) || TenantContext.getActiveScopeId()!=null
                || TenantContext.getActiveTenantId()!=null || ActiveTenantResponseSupport.resolveActiveTenantId(authentication)!=null)
            throw new AccessDeniedException("Authenticated PLATFORM scope required");
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        try { return transaction.execute(status->{
            var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            return sources.execute(actor,((registry).requireExecutionPoints(Set.of("platform-role-catalog.read")).action()),current->{
                var grants=current.grants().stream().map(g->new PolicyModel.Grant(
                    "assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),
                    "platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("platform-role"),
                    com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,((registry).requireExecutionPoints(Set.of("platform-role-catalog.read")).action()),grants,release.policies()))
                    throw new AccessDeniedException("Current role catalog policy required");

                var request=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("platform-role-catalog.read")).action()),("platform-role"),true,
                    Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString())),clock.instant());
                var plan=new SqlPolicyQueryCompiler().compile(request,grants,release.policies(),release.platformConstraints(),BINDINGS,current.validUntil());
                var parameters=new HashMap<String,Object>(plan.parameters());parameters.put("limit",limit);
                String predicate=plan.predicate();
                if (targetUserId != null) {
                    parameters.put("targetUserId", targetUserId);
                    parameters.put("afterRoleId", afterRoleId);
                    predicate += " AND r.id>:afterRoleId AND EXISTS (SELECT 1 FROM role_assignment ra WHERE ra.role_id=r.id"
                        + " AND ra.principal_type='USER' AND ra.principal_id=:targetUserId"
                        + " AND ra.scope_type='PLATFORM' AND ra.tenant_id IS NULL AND ra.scope_id IS NULL)";
                }
                if(search!=null && !search.isEmpty()) {
                    predicate+=" AND (LOCATE(LOWER(:keyword),LOWER(r.code))>0 OR LOCATE(LOWER(:keyword),LOWER(r.name))>0)";parameters.put("keyword",search);
                }
                org.springframework.jdbc.core.RowMapper<PlatformRoleOptionDto> mapper=(rs,row)->new PlatformRoleOptionDto(rs.getLong("id"),rs.getString("code"),rs.getString("name"),rs.getString("description"),
                    rs.getInt("enabled")==1,rs.getInt("builtin")==1,rs.getString("risk_level"),rs.getString("approval_mode"));
                var rows=named.query("SELECT r.id,r.code,r.name,r.description,r.enabled,r.builtin,r.risk_level,r.approval_mode FROM "
                    +"(SELECT id,CAST(id AS CHAR) role_id,tenant_id,code,name,description,enabled,builtin,risk_level,approval_mode FROM role "
                    +"WHERE tenant_id IS NULL AND role_level='PLATFORM' AND BINARY role_level=BINARY 'PLATFORM') r WHERE "+predicate+" ORDER BY r.id LIMIT :limit",parameters,
                    mapper);
                var bundle=release.compile(registry,Set.of());
                for(var row:rows){
                    var held=jdbc.query("SELECT id,code,name,description,enabled,builtin,risk_level,approval_mode FROM role WHERE id=? AND tenant_id IS NULL AND BINARY role_level=BINARY 'PLATFORM' FOR SHARE",mapper,row.roleId());
                    if(held.size()!=1||!row.equals(held.getFirst()))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Role catalog changed during query; retry required");
                    var facts=new HashMap<>(request.facts());
                    Map.of("id",row.roleId().toString(),"code",row.code(),"name",row.name(),"riskLevel",row.riskLevel(),"approvalMode",row.approvalMode()).forEach((key,value)->facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Text(value)));
                    facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"enabled"),new PolicyModel.Flag(row.enabled()));
                    facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"builtin"),new PolicyModel.Flag(row.builtin()));
                    var objectRequest=new PolicyModel.Request(actor.toString(),scope,scope,request.action(),request.resourceType(),true,facts,request.now());
                    var snapshot=new PbacExecutionService.Snapshot(row.roleId().toString(),objectRequest,grants,bundle,release.epoch(),request.now(),current.validUntil());
                    new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation("platform-role-catalog.read",row.roleId().toString()),()->true);
                }
                plan.requireFresh(clock.instant());
                audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(("platform-role-catalog.read"),"platform"),actor.toString(),scope,
                    new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),release.epoch(),clock.instant()));
                plan.requireFresh(clock.instant());
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){plan.requireFresh(clock.instant());}});
                return rows;
            });
        }); } catch(JdbcPlatformRoleGrantFence.SourceRejected denied) { throw new AccessDeniedException("Current role catalog authority required",denied); }
    }
}
