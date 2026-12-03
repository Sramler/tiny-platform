package com.tiny.platform.infrastructure.auth.user.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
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

/** Policy filtering precedes totals and paging, including suspended and historical memberships. */
public final class JdbcTenantMembershipQueries {
    public record Page(List<JdbcTenantMembershipOperations.View> items,long total){public Page{items=List.copyOf(items);}}
    private final JdbcTemplate jdbc;private final NamedParameterJdbcTemplate named;private final TransactionTemplate transaction;
    private final JdbcTenantRoleGrantFence sources;private final JdbcPolicyReleaseStore releases;private final OperationRegistry registry;
    private final com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness;private final Clock clock;private final Consumer<PbacExecutionService.AuditRecord> audit;
    public JdbcTenantMembershipQueries(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,Clock clock,ZoneId zone,Consumer<PbacExecutionService.AuditRecord> audit){
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
        sources=new JdbcTenantRoleGrantFence(source,zone,clock);this.releases=releases;this.registry=registry;this.freshness=java.util.Objects.requireNonNull(freshness);this.clock=clock;this.audit=Objects.requireNonNull(audit);
    }
    public static final class InvalidPage extends IllegalArgumentException {
        private InvalidPage() {
            super("Bounded membership page required");
        }
    }

    public Page list(int page,int size){
        if(page<0||size<1||size>100||(long)page*size>10000)throw new InvalidPage();
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Membership query owns transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth),tenant=TenantContext.getActiveTenantId();
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||tenant==null||tenant<=0||!"TENANT".equals(TenantContext.getActiveScopeType())||!tenant.equals(TenantContext.getActiveScopeId())||!tenant.equals(CurrentActorResolver.resolveActiveTenantId(auth)))throw new AccessDeniedException("Exact current tenant required");
        String action=((registry).requireExecutionPoints(switch(String.valueOf(("list"))){case "resume" -> Set.of("tenant-membership.resume"); case "list" -> Set.of("tenant-membership.list"); case "remove" -> Set.of("tenant-membership.remove"); case "suspend" -> Set.of("tenant-membership.suspend"); case "read" -> Set.of("tenant-membership.read"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
        try{return transaction.execute(tx->{var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());return sources.execute(actor,tenant,action,current->{
            var now=clock.instant();var proof=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,freshness.sensitiveTotp());
            var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,tenant.toString());var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(proof.state().name()));
            var request=new PolicyModel.Request(actor.toString(),scope,scope,action,("tenant-membership"),true,facts,now);
            var grants=current.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"tenant-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("tenant-membership"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
            final Instant expires=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,grants,bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),proof.validUntil()):Map.of(),current.validUntil());
            Runnable fresh=()->{if(clock.instant().isBefore(now)||!clock.instant().isBefore(expires))throw new AccessDeniedException("Membership authorization expired");};
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh.run();}});
            if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,action,grants,release.policies()))throw new AccessDeniedException("Membership list policy required");
            var columns=new HashMap<PolicyModel.Attribute,String>();Map.of("id","m.id","userId","m.user_id","tenantId","m.tenant_id","beforeStatus","m.status","afterStatus","m.status","revision","m.revision","identityEnabled","u.identity_enabled").forEach((key,value)->columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),value));
            var plan=new SqlPolicyQueryCompiler().compile(request,grants,release.policies(),release.platformConstraints(),new SqlPolicyQueryCompiler.Bindings("m.tenant_id",columns,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("tenant-membership.list").attributeSchema()),expires);
            String from=" FROM tenant_user m JOIN (SELECT id,CAST(enabled AND account_non_expired AND account_non_locked AND credentials_non_expired AS SIGNED) identity_enabled FROM `user`) u ON u.id=m.user_id WHERE m.tenant_id=:tenant AND ("+plan.predicate()+")";
            var params=new HashMap<String,Object>(plan.parameters());params.put("tenant",tenant);params.put("offset",page*size);params.put("limit",size);
            long total=Objects.requireNonNull(named.queryForObject("SELECT COUNT(*)"+from,params,Long.class));var rows=named.queryForList("SELECT m.id,m.user_id,m.tenant_id,m.status,m.revision,u.identity_enabled"+from+" ORDER BY m.id LIMIT :limit OFFSET :offset",params);
            var result=new ArrayList<JdbcTenantMembershipOperations.View>();
            // Count and page belong to one repeatable-read snapshot. Only returned members are
            // locked, then compared with that snapshot before their final object decision.
            for(var row:rows){
                var held=jdbc.queryForList("SELECT m.id,m.user_id,m.tenant_id,m.status,m.revision,CAST(u.enabled AND u.account_non_expired AND u.account_non_locked AND u.credentials_non_expired AS SIGNED) identity_enabled FROM tenant_user m JOIN `user` u ON u.id=m.user_id WHERE m.id=? AND m.tenant_id=? FOR SHARE",row.get("id"),tenant);
                if(held.size()!=1||!row.equals(held.getFirst()))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Membership changed during query; retry required");
                var value=new JdbcTenantMembershipOperations.View(row.get("id").toString(),row.get("user_id").toString(),row.get("tenant_id").toString(),row.get("status").toString(),row.get("revision").toString());var objectFacts=new HashMap<>(facts);
                Map.of("id",value.membershipId(),"userId",value.userId(),"tenantId",value.tenantId(),"beforeStatus",value.status(),"afterStatus",value.status(),"revision",value.revision()).forEach((key,text)->objectFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(text)));
                Object enabled=row.get("identity_enabled");if(!(enabled instanceof Number flag)||(flag.longValue()!=0&&flag.longValue()!=1))throw new AccessDeniedException("Invalid identity fact");objectFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("identityEnabled"))),new PolicyModel.Flag(flag.longValue()==1));
                var snapshot=new PbacExecutionService.Snapshot(value.membershipId(),new PolicyModel.Request(actor.toString(),scope,scope,action,("tenant-membership"),true,objectFacts,now),grants,bundle,release.epoch(),now,expires);
                result.add(new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(("tenant-membership."+("list")),value.membershipId()),()->value));
            }
            audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(("tenant-membership."+("list")),"query"),actor.toString(),scope,new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),release.epoch(),clock.instant()));fresh.run();return new Page(result,total);
        });});}catch(JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current membership list authority required",denied);}
    }
}
