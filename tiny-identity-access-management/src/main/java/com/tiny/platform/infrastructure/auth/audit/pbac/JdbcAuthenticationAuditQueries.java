package com.tiny.platform.infrastructure.auth.audit.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.infrastructure.auth.audit.service.*;
import com.tiny.platform.core.oauth.service.AuthenticationAuditQuery;
import com.tiny.platform.core.oauth.service.AuthenticationAuditSummary;
import com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.*;
import com.tiny.platform.core.oauth.security.RecentAuthenticationFacts;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType;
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

/** Bounded policy-filtered audit views. Platform governance is an explicitly distinct resource catalog. */
public final class JdbcAuthenticationAuditQueries implements AuthenticationAuditQueries {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence platform;
    private final JdbcTenantRoleGrantFence tenant;
    private final JdbcAccountBaselineStore baselines;
    private final JdbcAccountSelfServiceFence account;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    public record ExportEvidence(long actor,PolicyModel.Scope scope,Long requestedTenantId,String reason,String ticketId,long rowCount,long policyEpoch) {}
    private final Consumer<ExportEvidence> exports;
    private final Duration recentAge;
    private record Context(long actor,Long tenant,PolicyModel.Scope scope,String action,String resource,
        PolicyRelease release,List<PolicyModel.Grant> grants,Instant expires,String totp) {}
    private record Filter(String relation,String predicate,Map<String,Object> parameters,SqlPolicyQueryCompiler.Plan plan) {}
    private static final SqlPolicyQueryCompiler.Bindings BINDINGS=new SqlPolicyQueryCompiler.Bindings("a.policy_tenant_id",Map.ofEntries(
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"auditId")),"a.audit_id"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownerTenantId")),"a.owner_tenant_id"),
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownerLifecycle")),"a.owner_lifecycle"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"eventType")),"a.event_type"),
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),"a.user_id_text"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"username")),"a.username"),
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"authenticationProvider")),"a.authentication_provider"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"authenticationFactor")),"a.authentication_factor"),
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"result")),"a.result")),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("self-authentication-audit.list").attributeSchema());
    public JdbcAuthenticationAuditQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<ExportEvidence> exports) {
        this.exports=Objects.requireNonNull(exports);
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);
        this.recentAge=Objects.requireNonNull(recentAge);if(recentAge.isZero()||recentAge.isNegative())throw new IllegalArgumentException("Positive authentication freshness required");
        baselines=new JdbcAccountBaselineStore(source,registry);account=new JdbcAccountSelfServiceFence(source,clock,zone);
        platform=new JdbcPlatformRoleGrantFence(source,zone,clock);tenant=new JdbcTenantRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    @Override public LoginResult currentLoginHistory(int page,int size) {
        if(page<0||size<1||size>100||(long)page*size>100000)throw new IllegalArgumentException("Login history page exceeds budget");
        Domain domain="PLATFORM".equals(TenantContext.getActiveScopeType())?Domain.PLATFORM:Domain.TENANT;
        return execute(domain,"self",c->{
            var filter=filter(c,new AuthenticationAuditQuery(c.tenant(),c.actor(),null,"LOGIN",null,null,null),null,null);
            long total=count(filter);
            var records=rows(filter,size,(long)page*size).stream().map(e->new LoginEntry(e.id(),e.eventType(),e.success(),
                e.authenticationProvider(),e.authenticationFactor(),e.ipAddress(),e.userAgent(),e.createdAt())).toList();
            return new LoginResult(records,total,page,size);
        });
    }
    @Override public Result list(Domain domain,AuthenticationAuditQuery query,int page,int size) {
        return page(domain,"list",query,page,size);
    }
    private Result page(Domain domain,String point,AuthenticationAuditQuery query,int page,int size) {
        if(page<0||size<1||size>200||(long)page*size>100000)throw new IllegalArgumentException("Audit page exceeds budget");
        return execute(domain,point,c->{var filter=filter(c,query,null,null);long total=count(filter);
            return new Result(rows(filter,size,(long)page*size),total,page,size);});
    }
    @Override public AuthenticationAuditSummary summary(Domain domain,AuthenticationAuditQuery query) {
        return execute(domain,"summary",c->{var filter=filter(c,query,null,null);
            var groups=named.queryForList("SELECT a.event_type,a.result,COUNT(*) amount FROM "+filter.relation()+" WHERE "+filter.predicate()+" GROUP BY a.event_type,a.result LIMIT 1001",filter.parameters());
            if(groups.size()>1000)throw new BudgetExceeded("Audit summary grouping budget exceeded");
            long total=0,success=0,failure=0,loginSuccess=0,loginFailure=0;var events=new TreeMap<String,Long>();
            for(var row:groups){long n=((Number)row.get("amount")).longValue();total+=n;String result=(String)row.get("result");String event=(String)row.get("event_type");
                if("SUCCESS".equals(result)){success+=n;if("LOGIN".equals(event))loginSuccess+=n;}
                else {failure+=n;if("LOGIN".equals(event))loginFailure+=n;}events.merge(event,n,Long::sum);}
            var counts=events.entrySet().stream().sorted(Map.Entry.<String,Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .map(e->new AuthenticationAuditSummary.EventTypeCount(e.getKey(),e.getValue())).toList();
            fresh(filter);return new AuthenticationAuditSummary(total,success,failure,loginSuccess,loginFailure,counts);});
    }
    @Override public <T>T export(Domain domain,AuthenticationAuditQuery query,String reason,String ticket,Function<List<Entry>,T> response) {
        Objects.requireNonNull(response);return execute(domain,"export",c->{var filter=filter(c,query,text(reason),text(ticket));
            var size=named.queryForMap("SELECT COUNT(*) amount,COALESCE(SUM(COALESCE(OCTET_LENGTH(a.username),0)+COALESCE(OCTET_LENGTH(a.user_agent),0)+COALESCE(OCTET_LENGTH(a.authentication_provider),0)+COALESCE(OCTET_LENGTH(a.authentication_factor),0)+COALESCE(OCTET_LENGTH(a.ip_address),0)+COALESCE(OCTET_LENGTH(a.event_type),0)+COALESCE(OCTET_LENGTH(a.token_id),0)+COALESCE(OCTET_LENGTH(a.session_reference),0)+COALESCE(OCTET_LENGTH(a.tenant_resolution_code),0)+COALESCE(OCTET_LENGTH(a.tenant_resolution_source),0)),0) bytes FROM "+filter.relation()+" WHERE "+filter.predicate(),filter.parameters());
            if(((Number)size.get("amount")).longValue()>10000||((Number)size.get("bytes")).longValue()>8*1024*1024)throw new BudgetExceeded("Audit export exceeds row or byte budget");
            var result=response.apply(rows(filter,10000,0));fresh(filter);fresh(c);
            exports.accept(new ExportEvidence(c.actor(),c.scope(),query.tenantId(),text(reason),text(ticket),((Number)size.get("amount")).longValue(),c.release().epoch()));fresh(c);return result;});
    }
    private <T>T execute(Domain domain,String suffix,Function<Context,T> query) {
        Objects.requireNonNull(domain);if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Audit query must own its current transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current subject required");
        Long tenantId=TenantContext.getActiveTenantId();boolean isPlatform=domain==Domain.PLATFORM;
        if(isPlatform?!"PLATFORM".equals(TenantContext.getActiveScopeType())||tenantId!=null||TenantContext.getActiveScopeId()!=null||CurrentActorResolver.resolveActiveTenantId(auth)!=null:
            !"TENANT".equals(TenantContext.getActiveScopeType())||tenantId==null||tenantId<=0||!tenantId.equals(TenantContext.getActiveScopeId())||!tenantId.equals(CurrentActorResolver.resolveActiveTenantId(auth)))
            throw new AccessDeniedException("Audit HTTP domain must match the exact current scope");
        String point="self".equals(suffix)?"self-authentication-audit.list":(isPlatform?"platform":"tenant")+"-authentication-audit."+suffix;
        var scope=new PolicyModel.Scope(isPlatform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,isPlatform?"platform":tenantId.toString());
        var operation=registry.requireExecutionPoint(point);var proof=RecentAuthenticationFacts.evaluate(auth,AuthenticationFactorType.TOTP,clock.instant(),recentAge);
        try{return transaction.execute(tx->{
            var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            if("self".equals(suffix)) {
                TrustedRiskFactsPip.requireBound();
                var baseline=baselines.read("SELF_SERVICE",scope.kind());
                var selected=baseline.select(scope.kind().name(),Set.of(operation.action()));
                if(!selected.isEmpty()) {
                    var until=account.lock(actor,scope.kind().name(),tenantId);
                    var effective=baseline.effectiveRelease(release,scope,selected);
                    effective.compile(registry,Set.of());
                    return finish(point,context(actor,tenantId,scope,operation.action(),operation.resourceType(),effective,
                        baseline.grants(actor,scope,selected,clock.instant(),until),until,proof),query);
                }
            }
            if(isPlatform)return platform.execute(actor,operation.action(),s->finish(point,context(actor,null,scope,operation.action(),operation.resourceType(),release,
                s.grants().stream().map(g->grant(actor,scope,operation.resourceType(),g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil(),proof),query));
            return tenant.execute(actor,tenantId,operation.action(),s->finish(point,context(actor,tenantId,scope,operation.action(),operation.resourceType(),release,
                s.grants().stream().map(g->grant(actor,scope,operation.resourceType(),g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil(),proof),query));
        });}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current audit query authority required",denied);}
    }
    private Context context(long actor,Long tenant,PolicyModel.Scope scope,String action,String resource,PolicyRelease release,List<PolicyModel.Grant> grants,Instant source,RecentAuthenticationFacts.Evidence proof) {
        var request=new PolicyModel.Request(Long.toString(actor),scope,scope,action,resource,true,Map.of(),clock.instant());
        var until=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,grants,release.policies(),release.platformConstraints(),proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),source);
        return new Context(actor,tenant,scope,action,resource,release,grants,until,proof.state().name());
    }
    private <T>T finish(String point,Context c,Function<Context,T> query) {
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(c.scope(),c.action(),c.resource(),c.grants(),c.release().policies()))
            throw new AccessDeniedException("Current scoped audit query policy required");
        // Audit events are immutable; no row/gap lock on the audit table before its independent decision insert.
        T result=query.apply(c);fresh(c);
        audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(point,c.scope().id()),Long.toString(c.actor()),c.scope(),
            new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),c.release().epoch(),clock.instant()));
        fresh(c);TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh(c);}});return result;
    }
    private Filter filter(Context c,AuthenticationAuditQuery q,String reason,String ticket) {
        Objects.requireNonNull(q);if(q.tenantId()!=null&&(q.tenantId()<=0||c.tenant()!=null&&!c.tenant().equals(q.tenantId())))throw new AccessDeniedException("Audit tenant filter is outside current scope");
        if(q.startTime()!=null&&q.endTime()!=null&&q.startTime().isAfter(q.endTime()))throw new IllegalArgumentException("Invalid audit time range");
        if(q.userId()!=null&&q.userId()<=0)throw new IllegalArgumentException("Positive audit user ID required");
        var request=new PolicyModel.Request(Long.toString(c.actor()),c.scope(),c.scope(),c.action(),c.resource(),true,
            Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(c.actor())),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(c.totp())),clock.instant());
        var plan=new SqlPolicyQueryCompiler().compile(request,c.grants(),c.release().policies(),c.release().platformConstraints(),BINDINGS,c.expires());
        var params=new HashMap<String,Object>(plan.parameters());params.put("tenant",c.tenant());
        // The platform operation owns a governance projection; original ownership remains a typed row fact.
        // Explicit projection excludes the raw session credential, including from JDBC result sets.
        String relation="(SELECT e.id,e.tenant_id,e.user_id,e.username,e.event_type,e.success,e.authentication_provider,e.authentication_factor,"
            +"e.ip_address,e.user_agent,SHA2(NULLIF(e.session_id,''),256) session_reference,e.token_id,e.tenant_resolution_code,e.tenant_resolution_source,e.created_at,"
            +(c.tenant()==null?"NULL":"e.tenant_id")+" policy_tenant_id,CAST(e.id AS CHAR) audit_id,COALESCE(CAST(e.tenant_id AS CHAR),'platform') owner_tenant_id,"
            +"CAST(e.user_id AS CHAR) user_id_text,CASE WHEN e.success=1 THEN 'SUCCESS' ELSE 'FAILURE' END result,"
            +"CASE WHEN e.tenant_id IS NULL THEN 'PLATFORM' ELSE COALESCE(t.lifecycle_status,'UNKNOWN') END owner_lifecycle "
            +"FROM user_authentication_audit e LEFT JOIN tenant t ON t.id=e.tenant_id WHERE "+(c.tenant()==null?"TRUE":"e.tenant_id=:tenant")+") a";
        StringBuilder predicate=new StringBuilder(plan.predicate());
        if(("self-login-event").equals(c.resource())) {
            predicate.append(" AND a.user_id=:selfActor AND a.event_type='LOGIN'");params.put("selfActor",c.actor());
            if(c.tenant()==null)predicate.append(" AND a.tenant_id IS NULL");
        }
        // Governance reads explicitly include frozen/decommissioned history. Unknown owner lifecycle is denied.
        predicate.append(" AND a.owner_lifecycle IN ('PLATFORM','ACTIVE','FROZEN','DECOMMISSIONED')");
        if(java.util.Set.of(((registry).requireExecutionPoints(Set.of("tenant-authentication-audit.export")).action()),((registry).requireExecutionPoints(Set.of("platform-authentication-audit.export")).action())).contains(c.action())){
            predicate.append(" AND (a.owner_lifecycle<>'DECOMMISSIONED' OR (:recent=1 AND :justified=1))");
            params.put("recent","RECENT".equals(c.totp())?1:0);params.put("justified",reason!=null||ticket!=null?1:0);
        }
        add(predicate,params,"a.tenant_id","owner",q.tenantId());add(predicate,params,"a.event_type","event",text(q.eventType()));
        add(predicate,params,"a.user_id","user",q.userId());add(predicate,params,"a.username","username",text(q.username()));
        add(predicate,params,"a.success","success",q.success());
        if(q.startTime()!=null){predicate.append(" AND a.created_at>=:start");params.put("start",q.startTime());}
        if(q.endTime()!=null){predicate.append(" AND a.created_at<=:end");params.put("end",q.endTime());}
        var filter=new Filter(relation,predicate.toString(),params,plan);
        AuditTenantRows.lockContributors(jdbc,named,filter.relation(),filter.predicate(),filter.parameters(),()->{fresh(filter);fresh(c);});
        return filter;
    }
    private static void add(StringBuilder sql,Map<String,Object> params,String column,String key,Object value) {if(value!=null){sql.append(" AND ").append(column).append("=:").append(key);params.put(key,value);}}
    private long count(Filter filter){return named.queryForObject("SELECT COUNT(*) FROM "+filter.relation()+" WHERE "+filter.predicate(),filter.parameters(),Long.class);}
    private List<Entry> rows(Filter filter,int limit,long offset) {
        var params=new HashMap<String,Object>(filter.parameters());params.put("limit",limit);params.put("offset",offset);
        var result=named.query("SELECT a.* FROM "+filter.relation()+" WHERE "+filter.predicate()+" ORDER BY a.created_at DESC,a.id DESC LIMIT :limit OFFSET :offset",params,(rs,index)->
            new Entry(rs.getLong("id"),(Long)rs.getObject("tenant_id"),(Long)rs.getObject("user_id"),rs.getString("username"),rs.getString("event_type"),rs.getBoolean("success"),
                rs.getString("authentication_provider"),rs.getString("authentication_factor"),rs.getString("ip_address"),rs.getString("user_agent"),rs.getString("session_reference"),
                rs.getString("token_id"),rs.getString("tenant_resolution_code"),rs.getString("tenant_resolution_source"),rs.getObject("created_at",LocalDateTime.class)));
        fresh(filter);return List.copyOf(result);
    }
    private void fresh(Filter filter){if(!clock.instant().isBefore(filter.plan().validUntil()))throw new AccessDeniedException("Audit query plan expired");}
    private void fresh(Context c){if(!clock.instant().isBefore(c.expires()))throw new AccessDeniedException("Audit query authorization expired");}
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,String resource,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,resource,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private static String text(String value){if(value==null||value.isBlank())return null;var result=value.strip();if(result.length()>512||!java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(result))throw new IllegalArgumentException("Invalid audit filter");return result;}
}
