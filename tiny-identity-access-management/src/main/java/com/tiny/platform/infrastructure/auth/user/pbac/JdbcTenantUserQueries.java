package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.infrastructure.auth.user.dto.*;
import com.tiny.platform.identityaccess.application.model.ScopedUserSummary;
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
public final class JdbcTenantUserQueries implements com.tiny.platform.identityaccess.application.port.ScopedUserQueries {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final JdbcTenantRoleGrantFence sources;
    private final JdbcPolicyReleaseStore policies;
    private final OperationRegistry registry;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final ZoneId zone;
    private final ObjectMapper mapper;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private static final Map<String,String> SORT=Map.of("id","u.id","username","u.username","displayName","sp.display_name","userCode","u.user_code");
    public JdbcTenantUserQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore policies,OperationRegistry registry,Clock clock,ZoneId zone,ObjectMapper mapper,Consumer<PbacExecutionService.AuditRecord> audit){
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);sources=new JdbcTenantRoleGrantFence(source,zone,clock);this.policies=policies;this.registry=registry;this.clock=clock;this.zone=zone;this.mapper=mapper;this.audit=audit;transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    /** Independent exact-object READ. It never scans a list page or reads the shared DTO. */
    public Optional<ScopedUserSummary> get(long userId){
        if(userId<=0)throw new IllegalArgumentException("Positive target user required");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("User detail must own its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth),tenant=CurrentActorResolver.resolveActiveTenantId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||tenant==null||tenant<=0||!"TENANT".equals(TenantContext.getActiveScopeType())||!tenant.equals(TenantContext.getActiveTenantId())||!tenant.equals(TenantContext.getActiveScopeId()))throw new AccessDeniedException("Exact tenant user detail scope required");
        try{return transaction.execute(tx->{var release=policies.readActiveForExecution();var compiled=release.compile(registry,Set.of());return sources.execute(actor,tenant,((registry).requireExecutionPoints(Set.of("tenant-user.detail")).action()),authority->{
            Instant now=clock.instant();var local=LocalDateTime.ofInstant(now,zone);
            var rows=jdbc.queryForList("SELECT u.id,u.username,u.user_code,sp.display_name AS nickname,u.enabled,u.account_non_expired,u.account_non_locked,u.credentials_non_expired,tu.id AS membership_id,tu.status AS membership_status,tu.left_at FROM tenant_user tu JOIN `user` u ON u.id=tu.user_id JOIN user_scope_profile sp ON sp.user_id=tu.user_id AND sp.tenant_id=tu.tenant_id AND BINARY sp.scope_type=BINARY 'TENANT' WHERE u.deleted_at IS NULL AND tu.tenant_id=? AND tu.user_id=? AND BINARY tu.status=BINARY 'ACTIVE' AND tu.joined_at<=? AND (tu.left_at IS NULL OR tu.left_at>?) FOR SHARE",tenant,userId,local,local);
            if(rows.size()>1)throw new AccessDeniedException("Ambiguous target membership");boolean missing=rows.isEmpty();
            Map<String,Object> row=missing?Map.of("id",userId,"enabled",false,"membership_status","ABSENT"):rows.getFirst();
            var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,tenant.toString());
            var grants=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"tenant-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("tenant-user"),GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
            Instant end=authority.validUntil();if(row.get("left_at")!=null){Object raw=row.get("left_at");Instant left=(raw instanceof LocalDateTime value?value:((java.sql.Timestamp)raw).toLocalDateTime()).atZone(zone).toInstant();if(left.isBefore(end))end=left;}final Instant deadline=end;
            Runnable fresh=()->{if(clock.instant().isBefore(now)||!clock.instant().isBefore(deadline))throw new AccessDeniedException("User detail proof expired");};TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh.run();}});
            var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id")),new PolicyModel.Text(Long.toString(userId)),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"enabled")),new PolicyModel.Flag(flag(row.get("enabled"))),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"membershipStatus")),new PolicyModel.Text(row.get("membership_status").toString()));
            var request=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("tenant-user.detail")).action()),("tenant-user"),true,facts,now);var snapshot=new PbacExecutionService.Snapshot(Long.toString(userId),request,grants,compiled,release.epoch(),now,deadline);
            var result=new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(("tenant-user.detail"),Long.toString(userId)),()->missing?Optional.<ScopedUserSummary>empty():Optional.of(dto(row,local)));fresh.run();return result;
        });});}catch(JdbcTenantRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current independent user detail source required",rejected);}
    }
    public Page<ScopedUserSummary> read(ScopedUserQuery query,Pageable pageable){
        Objects.requireNonNull(query);Objects.requireNonNull(pageable);if(pageable.isUnpaged()||pageable.getPageSize()<1||pageable.getPageSize()>100||pageable.getOffset()>10000)throw new IllegalArgumentException("Bounded user page required");
        String username=text(query.username(),50),nickname=text(query.displayName(),100);
        var order=new ArrayList<String>();for(var sort:pageable.getSort()){if(!SORT.containsKey(sort.getProperty())||sort.isIgnoreCase()||sort.getNullHandling()!=Sort.NullHandling.NATIVE)throw new IllegalArgumentException("Unsupported user ordering");order.add(SORT.get(sort.getProperty())+" "+sort.getDirection().name());}if(order.size()>3)throw new IllegalArgumentException("User ordering budget exceeded");order.add("u.id DESC");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("User query must own its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth),tenant=CurrentActorResolver.resolveActiveTenantId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||tenant==null||tenant<=0||!"TENANT".equals(TenantContext.getActiveScopeType())||!tenant.equals(TenantContext.getActiveTenantId())||!tenant.equals(TenantContext.getActiveScopeId()))throw new AccessDeniedException("Exact tenant user query scope required");
        try{return transaction.execute(tx->{var release=policies.readActiveForExecution();var compiled=release.compile(registry,Set.of());return sources.execute(actor,tenant,((registry).requireExecutionPoints(Set.of("tenant-user.list")).action()),authority->{
            Instant now=clock.instant();var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,tenant.toString());var subjectFacts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));
            var request=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("tenant-user.list")).action()),("tenant-user"),true,subjectFacts,now);
            var grants=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"tenant-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("tenant-user"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
            if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,((registry).requireExecutionPoints(Set.of("tenant-user.list")).action()),grants,release.policies()))throw new AccessDeniedException("Current tenant user list policy required");
            final Instant sourceUntil=authority.validUntil();
            var columns=new LinkedHashMap<PolicyModel.Attribute,String>();Map.of("id","u.id","membershipId","tu.id","ownerTenantId","tu.tenant_id","membershipStatus","tu.status","username","u.username","userCode","u.user_code","nickname","sp.display_name","enabled","u.enabled","accountNonExpired","u.account_non_expired","accountNonLocked","u.account_non_locked").forEach((key,column)->columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),column));columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("credentialsNonExpired"))),"u.credentials_non_expired");
            var plan=new SqlPolicyQueryCompiler().compile(request,grants,release.policies(),release.platformConstraints(),new SqlPolicyQueryCompiler.Bindings("tu.tenant_id",columns,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("tenant-user.list").attributeSchema()),sourceUntil);
            var params=new HashMap<String,Object>(plan.parameters());params.put("owner",tenant);params.put("observed",LocalDateTime.ofInstant(now,zone));params.put("username",username);params.put("nickname",nickname);params.put("limit",pageable.getPageSize());params.put("offset",pageable.getOffset());
            String from=" FROM `user` u JOIN tenant_user tu ON tu.user_id=u.id JOIN user_scope_profile sp ON sp.user_id=tu.user_id AND sp.tenant_id=tu.tenant_id AND BINARY sp.scope_type=BINARY 'TENANT' WHERE u.deleted_at IS NULL AND tu.tenant_id=:owner AND BINARY tu.status=BINARY 'ACTIVE' AND tu.joined_at<=:observed AND (tu.left_at IS NULL OR tu.left_at>:observed) AND (:username IS NULL OR u.username LIKE CONCAT('%',:username,'%') ESCAPE '!') AND (:nickname IS NULL OR sp.display_name LIKE CONCAT('%',:nickname,'%') ESCAPE '!') AND ("+plan.predicate()+")";
            long total=Objects.requireNonNull(named.queryForObject("SELECT COUNT(*)"+from,params,Long.class));
            var rows=named.queryForList("SELECT "+TenantUserPageRows.PROJECTION+from+" ORDER BY "+String.join(",",order)+" LIMIT :limit OFFSET :offset",params);
            TenantUserPageRows.lock(jdbc,tenant,rows);
            Instant deadline=sourceUntil;
            for(var row:rows){var end=local(row.get("left_at"));if(end!=null&&end.atZone(zone).toInstant().isBefore(deadline))deadline=end.atZone(zone).toInstant();}
            final Instant until=deadline;
            Runnable fresh=()->{if(clock.instant().isBefore(now)||!clock.instant().isBefore(until))throw new AccessDeniedException("User query proof expired");};
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh.run();}});
            var result=new ArrayList<ScopedUserSummary>();for(var row:rows){var facts=new HashMap<>(subjectFacts);String target=row.get("id").toString();Map.of("id",target,"membershipId",row.get("membership_id").toString(),"ownerTenantId",tenant.toString(),"membershipStatus",row.get("membership_status").toString()).forEach((key,value)->facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(value)));
                for(String key:List.of("username","nickname","userCode")){Object value=row.get(key.equals("userCode")?"user_code":key);if(value instanceof String valueText&&!valueText.isBlank()&&valueText.equals(valueText.trim()))facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(valueText));}
                Map.of("enabled","enabled","accountNonExpired","account_non_expired","accountNonLocked","account_non_locked","credentialsNonExpired","credentials_non_expired").forEach((key,column)->facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Flag(flag(row.get(column)))));
                var rowRequest=new PolicyModel.Request(actor.toString(),scope,scope,((registry).requireExecutionPoints(Set.of("tenant-user.list")).action()),("tenant-user"),true,facts,clock.instant());var snapshot=new PbacExecutionService.Snapshot(target,rowRequest,grants,compiled,release.epoch(),now,until);
                result.add(new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(("tenant-user.list"),target),()->dto(row,LocalDateTime.ofInstant(now,zone))));
            }
            if(mapper.writeValueAsBytes(result).length>1_048_576)throw new AccessDeniedException("User query response budget exceeded");audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(("tenant-user.list"),"query"),actor.toString(),scope,new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),release.epoch(),clock.instant()));fresh.run();return new PageImpl<>(result,pageable,total);
        });});}catch(JdbcTenantRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current user list source required",rejected);}
    }
    private ScopedUserSummary dto(Map<String,Object> row,LocalDateTime now){
        boolean active="ACTIVE".equals(row.get("membership_status"))&&flag(row.get("enabled"))&&flag(row.get("account_non_expired"))&&flag(row.get("account_non_locked"))&&flag(row.get("credentials_non_expired"));
        return new ScopedUserSummary(row.get("id").toString(),Objects.toString(row.get("user_code"),null),Objects.toString(row.get("username"),null),Objects.toString(row.get("nickname"),null),row.get("membership_id").toString(),Objects.toString(row.get("membership_status"),null),active);
    }
    private static LocalDateTime local(Object value){return value==null?null:value instanceof LocalDateTime local?local:((java.sql.Timestamp)value).toLocalDateTime();}
    private static boolean flag(Object value){if(value instanceof Boolean flag)return flag;if(value instanceof Number number&&(number.longValue()==0||number.longValue()==1))return number.longValue()==1;throw new AccessDeniedException("Invalid user flag");}
    private static String text(String value,int limit){if(value==null||value.isBlank())return null;if(value.length()>limit||!value.equals(value.trim())||value.codePoints().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Canonical bounded user filter required");return value.replace("!","!!").replace("%","!%").replace("_","!_");}
}
