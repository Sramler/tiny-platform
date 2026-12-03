package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.infrastructure.auth.user.dto.*;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.data.domain.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;

/** Query/count share current member and identity locks, correlated grants and one policy predicate. */
public final class JdbcPlatformTenantUserQueries {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final JdbcPlatformRoleGrantFence sources;
    private final JdbcPolicyReleaseStore policies;
    private final OperationRegistry registry;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final ZoneId zone;
    private final ObjectMapper mapper;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private static final Map<String,String> SORT=Map.of("id","u.id","username","u.username","displayName","sp.display_name","userCode","u.user_code");
    public JdbcPlatformTenantUserQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore policies,OperationRegistry registry,Clock clock,ZoneId zone,ObjectMapper mapper,Consumer<PbacExecutionService.AuditRecord> audit){
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);sources=new JdbcPlatformRoleGrantFence(source,zone,clock);this.policies=policies;this.registry=registry;this.clock=clock;this.zone=zone;this.mapper=mapper;this.audit=audit;transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    public record MemberSummary(String id, String userCode, String username, String displayName,
            String membershipId, String membershipStatus, boolean effectiveActive, String membershipRevision) {}

    public Page<MemberSummary> list(Long tenant,ScopedUserQuery query,Pageable pageable){return read(tenant,null,query,pageable,((registry).requireExecutionPoints(Set.of("platform-tenant-user.list")).action()),("platform-tenant-user.list"));}
    public Optional<MemberSummary> get(Long tenant,Long user){if(user==null||user<=0)throw new IllegalArgumentException("Positive target user required");return read(tenant,user,new ScopedUserQuery(null,null),PageRequest.of(0,1),((registry).requireExecutionPoints(Set.of("platform-tenant-user.detail")).action()),("platform-tenant-user.detail")).stream().findFirst();}
    private Page<MemberSummary> read(Long tenant,Long user,ScopedUserQuery query,Pageable pageable,String action,String point){
        if(tenant==null||tenant<=0)throw new IllegalArgumentException("Positive target tenant required");
        Objects.requireNonNull(query);Objects.requireNonNull(pageable);if(pageable.isUnpaged()||pageable.getPageSize()<1||pageable.getPageSize()>100||pageable.getOffset()>10000)throw new IllegalArgumentException("Bounded user page required");
        String username=text(query.username(),50),nickname=text(query.displayName(),100);
        var order=new ArrayList<String>();for(var sort:pageable.getSort()){if(!SORT.containsKey(sort.getProperty())||sort.isIgnoreCase()||sort.getNullHandling()!=Sort.NullHandling.NATIVE)throw new IllegalArgumentException("Unsupported user ordering");order.add(SORT.get(sort.getProperty())+" "+sort.getDirection().name());}if(order.size()>3)throw new IllegalArgumentException("User ordering budget exceeded");order.add("u.id DESC");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("User query must own its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||CurrentActorResolver.resolveActiveTenantId(auth)!=null||!"PLATFORM".equals(TenantContext.getActiveScopeType())||TenantContext.getActiveTenantId()!=null||TenantContext.getActiveScopeId()!=null)throw new AccessDeniedException("Exact PLATFORM stewardship scope required");
        try{return transaction.execute(tx->{var release=policies.readActiveForExecution();var compiled=release.compile(registry,Set.of());return sources.executeRequiredAndAnyOf(actor,Set.of(action),Set.of(((registry).requireExecutionPoints(Set.of("platform-tenant.list")).action()),((registry).requireExecutionPoints(Set.of("platform-tenant.detail")).action())),authority->{
            Instant now=clock.instant();var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");var subjectFacts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));
            var request=new PolicyModel.Request(actor.toString(),scope,scope,action,("platform-tenant-user"),true,subjectFacts,now);
            var grants=authority.grants().stream().filter(g->g.action().equals(action)).map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("platform-tenant-user"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
            if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,action,grants,release.policies()))throw new AccessDeniedException("Current tenant user list policy required");
            var targetTenant=jdbc.queryForList("SELECT * FROM tenant WHERE id=? FOR SHARE",tenant);
            if(targetTenant.size()!=1||!"ACTIVE".equals(targetTenant.getFirst().get("lifecycle_status"))||!flag(targetTenant.getFirst().get("enabled"))||!targetTenant.getFirst().containsKey("deleted_at")||targetTenant.getFirst().get("deleted_at")!=null)throw new AccessDeniedException("Enabled, active, undeleted target tenant required for user stewardship");
            var tenantFacts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>(subjectFacts);
            Map.of("id","id","code","code","name","name","domain","domain","lifecycleStatus","lifecycle_status","planCode","plan_code").forEach((key,column)->{
                Object value=targetTenant.getFirst().get(column);if(value!=null&&!value.toString().isBlank()&&value.toString().equals(value.toString().trim()))tenantFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(value.toString()));
            });
            tenantFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("enabled"))),new PolicyModel.Flag(flag(targetTenant.getFirst().get("enabled"))));
            if(!targetTenant.getFirst().containsKey("deleted_at"))throw new AccessDeniedException("Current target tenant deletion fact required");
            tenantFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("deleted"))),new PolicyModel.Flag(targetTenant.getFirst().get("deleted_at")!=null));
            boolean targetAllowed=false;
            for(String directoryAction:List.of(((registry).requireExecutionPoints(Set.of("platform-tenant.list")).action()),((registry).requireExecutionPoints(Set.of("platform-tenant.detail")).action()))) {
                var directoryGrants=authority.grants().stream().filter(g->g.action().equals(directoryAction)).map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("platform-tenant"),GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
                var directoryRequest=new PolicyModel.Request(actor.toString(),scope,scope,directoryAction,("platform-tenant"),true,tenantFacts,clock.instant());
                var directorySnapshot=new PbacExecutionService.Snapshot(tenant.toString(),directoryRequest,directoryGrants,compiled,release.epoch(),now,authority.validUntil());
                String directoryPoint=directoryAction.equals(((registry).requireExecutionPoints(Set.of("platform-tenant.list")).action()))?("platform-tenant.list"):("platform-tenant.detail");
                try { new PbacExecutionService(registry,ignored->directorySnapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(directoryPoint,tenant.toString()),()->Boolean.TRUE);targetAllowed=true; }
                catch(PbacExecutionService.AuthorizationRejected rejected) { /* Another explicitly allowed directory action may authorize this same target. */ }
            }
            if(!targetAllowed)throw new AccessDeniedException("Current target tenant directory authorization required");
            final Instant sourceUntil=authority.validUntil();
            var columns=new LinkedHashMap<PolicyModel.Attribute,String>();Map.of("id","u.id","membershipId","tu.id","ownerTenantId","tu.tenant_id","membershipStatus","tu.status","username","u.username","userCode","u.user_code","nickname","sp.display_name","enabled","u.enabled","accountNonExpired","u.account_non_expired","accountNonLocked","u.account_non_locked").forEach((key,column)->columns.put(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,((key))))),column));columns.put(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(("credentialsNonExpired"))))),"u.credentials_non_expired");
            var plan=new SqlPolicyQueryCompiler().compile(request,grants,release.policies(),release.platformConstraints(),new SqlPolicyQueryCompiler.Bindings("ps.scope_tenant",columns,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("platform-tenant-user.list").attributeSchema()),sourceUntil);
            var params=new HashMap<String,Object>(plan.parameters());params.put("owner",tenant);params.put("targetUser",user);params.put("observed",LocalDateTime.ofInstant(now,zone));params.put("username",username);params.put("nickname",nickname);params.put("limit",pageable.getPageSize());params.put("offset",pageable.getOffset());
            String from=" FROM `user` u JOIN tenant_user tu ON tu.user_id=u.id JOIN user_scope_profile sp ON sp.user_id=tu.user_id AND sp.tenant_id=tu.tenant_id AND BINARY sp.scope_type=BINARY 'TENANT' CROSS JOIN (SELECT CAST(NULL AS SIGNED) scope_tenant) ps WHERE u.deleted_at IS NULL AND tu.tenant_id=:owner AND (:targetUser IS NULL OR u.id=:targetUser) AND BINARY tu.status=BINARY 'ACTIVE' AND tu.joined_at<=:observed AND (tu.left_at IS NULL OR tu.left_at>:observed) AND (:username IS NULL OR u.username LIKE CONCAT('%',:username,'%') ESCAPE '!') AND (:nickname IS NULL OR sp.display_name LIKE CONCAT('%',:nickname,'%') ESCAPE '!') AND ("+plan.predicate()+")";
            long total=Objects.requireNonNull(named.queryForObject("SELECT COUNT(*)"+from,params,Long.class));
            var rows=named.queryForList("SELECT "+TenantUserPageRows.PLATFORM_PROJECTION+from+" ORDER BY "+String.join(",",order)+" LIMIT :limit OFFSET :offset",params);
            TenantUserPageRows.lock(jdbc,tenant,rows,TenantUserPageRows.PLATFORM_PROJECTION);
            Instant deadline=sourceUntil;
            for(var row:rows){var end=local(row.get("left_at"));if(end!=null&&end.atZone(zone).toInstant().isBefore(deadline))deadline=end.atZone(zone).toInstant();}
            final Instant until=deadline;
            Runnable fresh=()->{if(clock.instant().isBefore(now)||!clock.instant().isBefore(until))throw new AccessDeniedException("User query proof expired");};
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh.run();}});
            var result=new ArrayList<MemberSummary>();for(var row:rows){var facts=new HashMap<>(subjectFacts);String target=row.get("id").toString();Map.of("id",target,"membershipId",row.get("membership_id").toString(),"ownerTenantId",tenant.toString(),"membershipStatus",row.get("membership_status").toString()).forEach((key,value)->facts.put(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,((key))))),new PolicyModel.Text(value)));
                for(String key:List.of("username","nickname","userCode")){Object value=row.get(key.equals("userCode")?"user_code":key);if(value instanceof String valueText&&!valueText.isBlank()&&valueText.equals(valueText.trim()))facts.put(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,((key))))),new PolicyModel.Text(valueText));}
                Map.of("enabled","enabled","accountNonExpired","account_non_expired","accountNonLocked","account_non_locked","credentialsNonExpired","credentials_non_expired").forEach((key,column)->facts.put(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,((key))))),new PolicyModel.Flag(flag(row.get(column)))));
                var rowRequest=new PolicyModel.Request(actor.toString(),scope,scope,action,("platform-tenant-user"),true,facts,clock.instant());var snapshot=new PbacExecutionService.Snapshot(tenant+":"+target,rowRequest,grants,compiled,release.epoch(),now,until);
                result.add(new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,tenant+":"+target),()->dto(row,LocalDateTime.ofInstant(now,zone))));
            }
            if(mapper.writeValueAsBytes(result).length>1_048_576)throw new AccessDeniedException("User query response budget exceeded");audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(point,tenant+":query"),actor.toString(),scope,new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),release.epoch(),clock.instant()));fresh.run();return new PageImpl<>(result,pageable,total);
        });});}catch(JdbcPlatformRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current user list source required",rejected);}
    }
    private MemberSummary dto(Map<String,Object> row,LocalDateTime now){
        boolean active="ACTIVE".equals(row.get("membership_status"))&&flag(row.get("enabled"))&&flag(row.get("account_non_expired"))&&flag(row.get("account_non_locked"))&&flag(row.get("credentials_non_expired"));
        return new MemberSummary(row.get("id").toString(),Objects.toString(row.get("user_code"),null),Objects.toString(row.get("username"),null),Objects.toString(row.get("nickname"),null),row.get("membership_id").toString(),Objects.toString(row.get("membership_status"),null),active,row.get("membership_revision").toString());
    }
    private static LocalDateTime local(Object value){return value==null?null:value instanceof LocalDateTime local?local:((java.sql.Timestamp)value).toLocalDateTime();}
    private static boolean flag(Object value){if(value instanceof Boolean flag)return flag;if(value instanceof Number number&&(number.longValue()==0||number.longValue()==1))return number.longValue()==1;throw new AccessDeniedException("Invalid user flag");}
    private static String text(String value,int limit){if(value==null||value.isBlank())return null;if(value.length()>limit||!value.equals(value.trim())||value.codePoints().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Canonical bounded user filter required");return value.replace("!","!!").replace("%","!%").replace("_","!_");}
}
