package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.tenantmanagement.application.TenantAuthorizationSummaryQuery;
import com.tiny.platform.tenantmanagement.application.dto.TenantPermissionSummaryDto;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Aggregate authorization and current scoped facts share a bounded owning transaction. */
public final class JdbcTenantAuthorizationSummary implements TenantAuthorizationSummaryQuery {
    private final JdbcTemplate jdbc;
    private final JdbcPlatformRoleGrantFence sources;
    private final JdbcPolicyReleaseStore policies;
    private final OperationRegistry registry;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    public JdbcTenantAuthorizationSummary(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore policies,OperationRegistry registry,Clock clock,ZoneId zone,Consumer<PbacExecutionService.AuditRecord> audit){
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);sources=new JdbcPlatformRoleGrantFence(source,zone,clock);this.policies=policies;this.registry=registry;this.clock=clock;this.audit=audit;
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    @Override public TenantPermissionSummaryDto read(Long tenant){
        if(tenant==null||tenant<=0)throw new IllegalArgumentException("Positive target tenant required");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Tenant summary must own its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||CurrentActorResolver.resolveActiveTenantId(auth)!=null||!"PLATFORM".equals(TenantContext.getActiveScopeType())||TenantContext.getActiveTenantId()!=null||TenantContext.getActiveScopeId()!=null)throw new AccessDeniedException("Exact platform summary scope required");
        try{return transaction.execute(tx->{var release=policies.readActiveForExecution();var compiled=release.compile(registry,Set.of());return sources.execute(actor,((registry).requireExecutionPoints(Set.of("platform-tenant.authorization.summary")).action()),authority->{
            Instant now=clock.instant(),until=authority.validUntil();var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
            var target=jdbc.queryForList("SELECT lifecycle_status,deleted_at FROM tenant WHERE id=? FOR SHARE",tenant);
            if(target.size()!=1||target.getFirst().get("deleted_at")!=null||!"ACTIVE".equals(target.getFirst().get("lifecycle_status")))throw new AccessDeniedException("Active target tenant required for authorization summary");
            var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId")),new PolicyModel.Text(tenant.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"lifecycleStatus")),new PolicyModel.Text("ACTIVE"));
            var request=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("platform-tenant.authorization.summary")).action()),("tenant-authorization-summary"),true,facts,now);
            var grants=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("tenant-authorization-summary"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
            Runnable fresh=()->{if(clock.instant().isBefore(now)||!clock.instant().isBefore(until))throw new AccessDeniedException("Tenant summary proof expired");};TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh.run();}});
            var snapshot=new PbacExecutionService.Snapshot(tenant.toString(),request,grants,compiled,release.epoch(),now,until);
            var result=new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(("platform-tenant.authorization.summary"),tenant.toString()),()->aggregate(tenant));fresh.run();return result;
        });});}catch(JdbcPlatformRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current summary source required",denied);}
    }
    private TenantPermissionSummaryDto aggregate(long tenant){
        // This endpoint deliberately aggregates the entire selected tenant. Keep current reads
        // and its contributing row/range locks, without a catalogue-size or Java materialization cap.
        var roles=jdbc.queryForMap("SELECT COUNT(*) total,COALESCE(SUM(enabled=1),0) enabled FROM role WHERE tenant_id=? FOR SHARE",tenant);
        var permissions=jdbc.queryForMap("SELECT COUNT(*) total,COALESCE(SUM(enabled=1),0) enabled FROM permission WHERE normalized_tenant_id=? FOR SHARE",tenant);
        jdbc.queryForObject("SELECT COUNT(*) FROM role_permission WHERE normalized_tenant_id=? FOR SHARE",Long.class,tenant);
        long assigned=count("SELECT COUNT(DISTINCT p.id) FROM role_permission rp JOIN role r ON r.id=rp.role_id AND r.tenant_id=? JOIN permission p ON p.id=rp.permission_id AND p.normalized_tenant_id=? WHERE rp.normalized_tenant_id=? AND p.enabled=1 FOR SHARE",tenant,tenant,tenant);
        long total=0,bound=0;long[] counts=new long[3];String[] tables={"menu","ui_action","api_endpoint"};
        for(int index=0;index<tables.length;index++){
            String table=tables[index];
            counts[index]=count("SELECT COUNT(*) FROM "+table+" WHERE tenant_id=? AND BINARY resource_level=BINARY 'TENANT' FOR SHARE",tenant);
            // Requirements are independently mutable, so protect their target-tenant range as well.
            count("SELECT COUNT(*) FROM "+table+"_permission_requirement WHERE tenant_id=? FOR SHARE",tenant);
            long associated=count("SELECT COUNT(DISTINCT c.id) FROM "+table+" c JOIN "+table+"_permission_requirement q ON q."+table+"_id=c.id AND q.tenant_id=? JOIN permission p ON p.id=q.permission_id AND p.normalized_tenant_id=? WHERE c.tenant_id=? AND BINARY c.resource_level=BINARY 'TENANT' FOR SHARE",tenant,tenant,tenant);
            total=Math.addExact(total,counts[index]);bound=Math.addExact(bound,associated);
        }
        return new TenantPermissionSummaryDto(tenant,value(roles,"total"),value(roles,"enabled"),value(permissions,"enabled"),assigned,total,bound,counts[0],counts[1],counts[2]);
    }
    private long count(String sql,Object...parameters){return Objects.requireNonNull(jdbc.queryForObject(sql,Long.class,parameters));}
    private static long value(Map<String,Object> row,String key){Object value=row.get(key);if(!(value instanceof Number number)||number.longValue()<0)throw new IllegalStateException("Invalid authorization aggregate");return number.longValue();}
}
