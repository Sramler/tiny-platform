package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.SqlPolicyQueryCompiler;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.tenantmanagement.application.TenantQueryUseCase;
import com.tiny.platform.tenantmanagement.application.dto.*;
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
import tools.jackson.databind.ObjectMapper;

/** Owns the final query boundary; policy filtering precedes count and pagination. */
public final class JdbcTenantDirectory implements TenantQueryUseCase {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final JdbcPlatformRoleGrantFence sources;
    private final JdbcPolicyReleaseStore policies;
    private final OperationRegistry registry;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final ObjectMapper mapper;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private static final Map<String,String> SORT=Map.of("id","t.id","code","t.code","name","t.name","enabled","t.enabled","createdAt","t.created_at","updatedAt","t.updated_at");
    private static final Map<String,String> TEXT=Map.of("id","id","code","code","name","name","domain","domain","lifecycleStatus","lifecycle_status","planCode","plan_code");
    public JdbcTenantDirectory(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore policies,OperationRegistry registry,Clock clock,ZoneId zone,ObjectMapper mapper,Consumer<PbacExecutionService.AuditRecord> audit){
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);sources=new JdbcPlatformRoleGrantFence(source,zone,clock);this.policies=policies;this.registry=registry;this.clock=clock;this.mapper=mapper;this.audit=audit;
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    @Override public TenantPage query(TenantRequestDto query,PageQuery page){return read(null,Objects.requireNonNull(query),page,((registry).requireExecutionPoints(Set.of("platform-tenant.list")).action()),("platform-tenant.list"));}
    @Override public Optional<TenantResponseDto> findViewById(Long id){if(id==null||id<=0)throw new IllegalArgumentException("Positive tenant required");return read(id,new TenantRequestDto(),new PageQuery(0,1,"id",true),((registry).requireExecutionPoints(Set.of("platform-tenant.detail")).action()),("platform-tenant.detail")).content().stream().findFirst();}
    private TenantPage read(Long target,TenantRequestDto query,PageQuery page,String action,String point){
        Objects.requireNonNull(page);long offset=(long)page.pageNumber()*page.pageSize();if(page.pageNumber()<0||page.pageSize()<1||page.pageSize()>100||offset>10000)throw new IllegalArgumentException("Bounded tenant page required");
        String sort=page.sortProperty()==null?"id":page.sortProperty();if(!SORT.containsKey(sort))throw new IllegalArgumentException("Unsupported tenant sort");
        String code=text(query.getCode(),32),name=text(query.getName(),128),domain=text(query.getDomain(),255),lifecycle=text(query.getLifecycleStatus(),16);
        if(lifecycle!=null&&!Set.of("ACTIVE","FROZEN","DECOMMISSIONED").contains(lifecycle))throw new IllegalArgumentException("Unknown lifecycle filter");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Tenant directory must own its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentSubjectIdentity.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||CurrentActorResolver.resolveActiveTenantId(auth)!=null||!"PLATFORM".equals(TenantContext.getActiveScopeType())||TenantContext.getActiveTenantId()!=null||TenantContext.getActiveScopeId()!=null)throw new AccessDeniedException("Exact platform directory scope required");
        try{return transaction.execute(tx->{var release=policies.readActiveForExecution();var compiled=release.compile(registry,Set.of());return sources.execute(actor,action,authority->{
            Instant now=clock.instant(),until=authority.validUntil();var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");var subject=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));
            var request=new PolicyModel.Request(actor.toString(),scope,scope,action,("platform-tenant"),true,subject,now);
            var grants=authority.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"platform-assignment:"+g.assignmentId(),actor.toString(),scope,g.action(),("platform-tenant"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
            if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,action,grants,release.policies()))throw new AccessDeniedException("Current tenant directory policy required");
            var columns=new LinkedHashMap<PolicyModel.Attribute,String>();TEXT.forEach((key,column)->columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),"t."+column));columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("enabled"))),"t.enabled");columns.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("deleted"))),"t.deleted");
            var plan=new SqlPolicyQueryCompiler().compile(request,grants,release.policies(),release.platformConstraints(),new SqlPolicyQueryCompiler.Bindings("t.scope_tenant",columns,com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("platform-tenant.list").attributeSchema()),until);
            Runnable fresh=()->{if(clock.instant().isBefore(now))throw new AccessDeniedException("Directory clock regressed");plan.requireFresh(clock.instant());};TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){fresh.run();}});
            var params=new HashMap<String,Object>(plan.parameters());params.put("target",target);params.put("code",code);params.put("name",name);params.put("domain",domain);params.put("lifecycle",lifecycle);params.put("enabled",query.getEnabled());params.put("includeDeleted",Boolean.TRUE.equals(query.getIncludeDeleted()));params.put("limit",page.pageSize());params.put("offset",offset);
            String from=" FROM (SELECT tenant.*,CAST(NULL AS SIGNED) scope_tenant,(deleted_at IS NOT NULL) deleted FROM tenant) t WHERE ("+plan.predicate()+") AND (:target IS NULL OR t.id=:target) AND (:includeDeleted=TRUE OR t.deleted=FALSE) AND (:code IS NULL OR LOCATE(:code,t.code)>0) AND (:name IS NULL OR LOCATE(:name,t.name)>0) AND (:domain IS NULL OR LOCATE(:domain,t.domain)>0) AND (:lifecycle IS NULL OR BINARY t.lifecycle_status=BINARY :lifecycle) AND (:enabled IS NULL OR t.enabled=:enabled)";
            long count=Objects.requireNonNull(named.queryForObject("SELECT COUNT(*)"+from,params,Long.class));
            var rows=named.queryForList("SELECT t.id,t.profile_revision,t.code,t.name,t.domain,t.enabled,t.lifecycle_status,t.plan_code,t.expires_at,t.max_users,t.max_storage_gb,t.contact_name,t.contact_email,t.contact_phone,t.remark,t.created_at,t.updated_at,t.deleted"+from+" ORDER BY "+SORT.get(sort)+(page.ascending()?" ASC":" DESC")+",t.id ASC LIMIT :limit OFFSET :offset",params);
            for(var row:rows.stream().sorted(Comparator.comparingLong(value->((Number)value.get("id")).longValue())).toList()){
                var held=jdbc.queryForList("SELECT id,profile_revision,code,name,domain,enabled,lifecycle_status,plan_code,expires_at,max_users,max_storage_gb,contact_name,contact_email,contact_phone,remark,created_at,updated_at,(deleted_at IS NOT NULL) deleted FROM tenant WHERE id=? FOR SHARE",row.get("id"));
                if(held.size()!=1||!row.equals(held.getFirst()))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Tenant changed during directory query; retry required");
            }
            var result=new ArrayList<TenantResponseDto>();for(var row:rows){var facts=new HashMap<>(subject);TEXT.forEach((key,column)->{Object value=row.get(column);if(value!=null&&!value.toString().isBlank()&&value.toString().equals(value.toString().trim()))facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(key))),new PolicyModel.Text(value.toString()));});facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("enabled"))),new PolicyModel.Flag(flag(row.get("enabled"))));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("deleted"))),new PolicyModel.Flag(flag(row.get("deleted"))));
                String id=row.get("id").toString();var rowRequest=new PolicyModel.Request(actor.toString(),scope,scope,action,("platform-tenant"),true,facts,clock.instant());var snapshot=new PbacExecutionService.Snapshot(id,rowRequest,grants,compiled,release.epoch(),now,until);
                result.add(new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,id),()->dto(row)));
            }
            if(mapper.writeValueAsBytes(result).length>1_048_576)throw new AccessDeniedException("Tenant directory response budget exceeded");audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(point,target==null?"query":target.toString()),actor.toString(),scope,new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),release.epoch(),clock.instant()));fresh.run();return new TenantPage(result,count,(int)((count+page.pageSize()-1)/page.pageSize()),page.pageNumber(),page.pageSize());
        });});}catch(JdbcPlatformRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current tenant directory source required",denied);}
    }
    private static TenantResponseDto dto(Map<String,Object> row){var dto=new TenantResponseDto();dto.setProfileRevision(((Number)row.get("profile_revision")).longValue());dto.setId(((Number)row.get("id")).longValue());dto.setCode(string(row,"code"));dto.setName(string(row,"name"));dto.setDomain(string(row,"domain"));dto.setEnabled(flag(row.get("enabled")));dto.setLifecycleStatus(string(row,"lifecycle_status"));dto.setPlanCode(string(row,"plan_code"));var expires=local(row.get("expires_at"));dto.setExpiresAt(expires==null?null:expires.toString());dto.setMaxUsers(integer(row.get("max_users")));dto.setMaxStorageGb(integer(row.get("max_storage_gb")));dto.setContactName(string(row,"contact_name"));dto.setContactEmail(string(row,"contact_email"));dto.setContactPhone(string(row,"contact_phone"));dto.setRemark(string(row,"remark"));dto.setCreatedAt(local(row.get("created_at")));dto.setUpdatedAt(local(row.get("updated_at")));return dto;}
    private static Integer integer(Object value){return value==null?null:((Number)value).intValue();}
    private static String string(Map<String,Object> row,String key){return Objects.toString(row.get(key),null);}
    private static LocalDateTime local(Object value){return value==null?null:value instanceof LocalDateTime local?local:((java.sql.Timestamp)value).toLocalDateTime();}
    private static boolean flag(Object value){if(value instanceof Boolean flag)return flag;if(value instanceof Number number&&(number.longValue()==0||number.longValue()==1))return number.longValue()==1;throw new AccessDeniedException("Invalid tenant flag");}
    private static String text(String value,int limit){if(value==null||value.isBlank())return null;if(value.length()>limit||!value.equals(value.trim())||value.codePoints().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Canonical bounded tenant filter required");return value;}
}
