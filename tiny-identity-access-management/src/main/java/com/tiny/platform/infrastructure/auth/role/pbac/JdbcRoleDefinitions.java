package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.security.RecentAuthenticationFacts;
import com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.RoleCreateUpdateDto;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;

/** Current role definition lifecycle; new roles have no navigation, permission or principal assignments. */
public final class JdbcRoleDefinitions implements com.tiny.platform.identityaccess.application.service.RoleDefinitions {
    public record Mutation(long roleId, Long tenantId, String action, long epoch, Map<String,Object> before, Map<String,Object> after) {
        public Mutation { before=Collections.unmodifiableMap(new LinkedHashMap<>(before));after=Collections.unmodifiableMap(new LinkedHashMap<>(after)); }
    }
    private record Authority(List<PolicyModel.Grant> grants, Instant until) {}
    private final JdbcTemplate jdbc;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcPlatformRoleGrantFence platform;
    private final JdbcTenantRoleGrantFence tenant;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final ZoneId zone;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final Consumer<Mutation> mutations;
    public JdbcRoleDefinitions(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit,Consumer<Mutation> mutations) {
        this.jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);
        this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);this.recentAge=Objects.requireNonNull(recentAge);
        if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Positive authentication freshness required");
        this.audit=Objects.requireNonNull(audit);this.mutations=Objects.requireNonNull(mutations);
        platform=new JdbcPlatformRoleGrantFence(source,zone,clock);tenant=new JdbcTenantRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    private record Result(long id, RoleCreateUpdateDto editForm) {}

    @Override public RoleCreateUpdateDto readForEdit(long roleId) {
        return execute(roleId, null, "role.update", true).editForm();
    }
    @Override public long create(RoleCreateUpdateDto definition) {
        return execute(null, Objects.requireNonNull(definition), "role.create", false).id();
    }
    @Override public void update(long roleId, RoleCreateUpdateDto definition) {
        execute(roleId, Objects.requireNonNull(definition), "role.update", false);
    }
    @Override public void delete(long roleId) {
        execute(roleId, null, "role.delete", false);
    }

    record Input(String code,String name,String description,boolean enabled,boolean builtin,String risk,String approval) {
        static Input capture(RoleCreateUpdateDto dto) {
            if(dto==null)return null;
            String code=text(dto.getCode(),50,false),name=text(dto.getName(),50,false),description=text(dto.getDescription(),100,true);
            if(!code.matches("[A-Z][A-Z0-9_]{1,49}"))throw new IllegalArgumentException("Canonical role code required");
            if(dto.getRiskLevel()!=null&&!Set.of("LOW","NORMAL","HIGH","CRITICAL").contains(dto.getRiskLevel()))throw new IllegalArgumentException("Invalid risk level");
            if(dto.getApprovalMode()!=null&&!Set.of("NONE","ONE_STEP").contains(dto.getApprovalMode()))throw new IllegalArgumentException("Invalid approval mode");
            return new Input(code,name,description,dto.isEnabled(),dto.isBuiltin(),dto.getRiskLevel(),dto.getApprovalMode());
        }
        private static String text(String value,int limit,boolean optional) {
            if(value==null){if(optional)return null;throw new IllegalArgumentException("Required role text missing");}
            var result=value.strip();if(result.isEmpty()){if(optional)return null;throw new IllegalArgumentException("Required role text missing");}
            if(result.length()>limit||!java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(result))throw new IllegalArgumentException("Invalid role text");return result;
        }
    }
    private Result execute(Long roleId, RoleCreateUpdateDto dto, String point, boolean editRead) {
        if (roleId != null && roleId <= 0) throw new IllegalArgumentException("Positive role ID required");
        String action = registry.requireExecutionPoint(point).action();
        final Input input=Input.capture(dto);
        if(TransactionSynchronizationManager.isActualTransactionActive() && (TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())))
            throw new IllegalStateException("Role definition requires writable repeatable-read transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0)throw new AccessDeniedException("Current subject required");
        Long tenantId=TenantContext.getActiveTenantId();boolean isPlatform="PLATFORM".equals(TenantContext.getActiveScopeType());
        if(isPlatform?tenantId!=null||TenantContext.getActiveScopeId()!=null||CurrentActorResolver.resolveActiveTenantId(auth)!=null:
            !"TENANT".equals(TenantContext.getActiveScopeType())||tenantId==null||tenantId<=0||!tenantId.equals(TenantContext.getActiveScopeId())||!tenantId.equals(CurrentActorResolver.resolveActiveTenantId(auth)))
            throw new AccessDeniedException("Exact managed scope required");
        var scope=new PolicyModel.Scope(isPlatform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,isPlatform?"platform":tenantId.toString());
        String level=isPlatform?"PLATFORM":"TENANT";
        try {return Objects.requireNonNull(transaction.execute(tx->{
            var release=releases.readActiveForExecution();var bundle=release.compile(registry,Set.of());
            return withAuthority(actor,tenantId,scope,action,("managed-role"),authority->{
                Map<String,Object> before=Map.of();
                if(roleId!=null) {
                    ManagedGovernanceRoles.rejectOrdinaryMutation(jdbc,roleId);
                    var rows=jdbc.queryForList(COLUMNS+" WHERE id=? AND tenant_id <=> ? AND BINARY role_level=BINARY ?" + (editRead ? " FOR SHARE" : " FOR UPDATE"),roleId,tenantId,level);
                    if(rows.size()!=1)throw new AccessDeniedException("Managed role unavailable");before=rows.getFirst();
                }
                Map<String,Object> proposed=new LinkedHashMap<>();
                if(input!=null) {
                    proposed.put("code",input.code());proposed.put("name",input.name());proposed.put("description",input.description());
                    proposed.put("enabled",input.enabled()?1:0);proposed.put("builtin",input.builtin()?1:0);
                    proposed.put("risk_level",input.risk()!=null?input.risk():before.isEmpty()?"NORMAL":before.get("risk_level"));
                    proposed.put("approval_mode",input.approval()!=null?input.approval():before.isEmpty()?"NONE":before.get("approval_mode"));
                    if(!Set.of("LOW","NORMAL","HIGH","CRITICAL").contains(proposed.get("risk_level"))||!Set.of("NONE","ONE_STEP").contains(proposed.get("approval_mode")))throw new AccessDeniedException("Invalid role governance state");
                }
                var now=clock.instant();var proof=RecentAuthenticationFacts.evaluate(auth,AuthenticationFactorType.TOTP,now,recentAge);
                Instant deadline=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(new PolicyModel.Request(actor.toString(),scope,scope,action,("managed-role"),true,Map.of(),now),authority.grants(),bundle,proof.state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),authority.until());
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){if(!clock.instant().isBefore(deadline))throw new AccessDeniedException("Role definition authorization expired before commit");}});
                String target=roleId==null?"new:"+input.code():roleId.toString();
                var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(actor.toString()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text(roleId==null?"NEW":roleId.toString()));
                facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name()));
                addFacts(facts,before,false);
                // Reading authorizes the current definition as a no-op. Saving checks the actual proposed values.
                addFacts(facts,editRead ? before : proposed,true);
                decide(actor,scope,action,("managed-role"),point,target,facts,authority,release,bundle,deadline);
                if (editRead) return new Result(roleId, editForm(before));
                Long changedId=roleId;var local=LocalDateTime.ofInstant(now,zone);
                if(action.equals(((registry).requireExecutionPoints(Set.of("role.delete")).action()))) {
                    assertUnreferenced(roleId);
                    jdbc.update("DELETE FROM role_navigation_grant WHERE role_id=?",roleId);
                    jdbc.update("DELETE FROM role WHERE id=? AND tenant_id <=> ?",roleId,tenantId);
                } else {
                    if(roleId!=null && !Objects.equals(before.get("code"),input.code()))throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("Role code is immutable; create a new role for a new identity");
                    var conflicts=jdbc.queryForList("SELECT id FROM role WHERE tenant_id <=> ? AND (code=? OR name=?) AND (? IS NULL OR id<>?) LIMIT 1 FOR UPDATE",Long.class,tenantId,input.code(),input.name(),roleId,roleId);
                    if(!conflicts.isEmpty())throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.alreadyExists("角色名称或标识已存在");
                    if(roleId==null) {
                        var key=new org.springframework.jdbc.support.GeneratedKeyHolder();
                        jdbc.update(connection->{var statement=connection.prepareStatement("INSERT INTO role (tenant_id,role_level,code,name,description,enabled,builtin,risk_level,approval_mode,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)",java.sql.Statement.RETURN_GENERATED_KEYS);
                            statement.setObject(1,tenantId);statement.setString(2,level);statement.setString(3,input.code());statement.setString(4,input.name());statement.setString(5,input.description());
                            statement.setBoolean(6,input.enabled());statement.setBoolean(7,input.builtin());statement.setObject(8,proposed.get("risk_level"));statement.setObject(9,proposed.get("approval_mode"));statement.setObject(10,local);statement.setObject(11,local);return statement;},key);
                        changedId=Objects.requireNonNull(key.getKey()).longValue();
                    } else jdbc.update("UPDATE role SET name=?,description=?,enabled=?,builtin=?,risk_level=?,approval_mode=?,updated_at=? WHERE id=? AND tenant_id <=> ?",input.name(),input.description(),input.enabled(),input.builtin(),proposed.get("risk_level"),proposed.get("approval_mode"),local,roleId,tenantId);
                }
                var after=action.equals(((registry).requireExecutionPoints(Set.of("role.delete")).action()))?Map.<String,Object>of():jdbc.queryForMap(COLUMNS+" WHERE id=?",changedId);
                mutations.accept(new Mutation(changedId,tenantId,action,release.epoch(),before,after));
                if(!clock.instant().isBefore(deadline))throw new AccessDeniedException("Role definition authorization expired");return new Result(changedId, null);
            });
        }));}catch(JdbcPlatformRoleGrantFence.SourceRejected|JdbcTenantRoleGrantFence.SourceRejected rejected){throw new AccessDeniedException("Current role definition authority required",rejected);}
    }
    private static RoleCreateUpdateDto editForm(Map<String, Object> row) {
        var form = new RoleCreateUpdateDto();
        form.setCode((String) row.get("code"));
        form.setName((String) row.get("name"));
        form.setDescription((String) row.get("description"));
        form.setEnabled(flag(row.get("enabled")));
        form.setBuiltin(flag(row.get("builtin")));
        form.setRiskLevel((String) row.get("risk_level"));
        form.setApprovalMode((String) row.get("approval_mode"));
        return form;
    }

    static final String COLUMNS="SELECT id,code,name,description,CAST(enabled AS SIGNED) enabled,CAST(builtin AS SIGNED) builtin,risk_level,approval_mode FROM role";
    static void addFacts(Map<PolicyModel.Attribute,PolicyModel.Value> facts,Map<String,Object> row,boolean after) {
        facts.put(after?(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedExists")):(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"exists")),new PolicyModel.Flag(!row.isEmpty()));
        var fields=Map.of("code",after?(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedCode")):(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"code")),"name",after?(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedName")):(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"name")),
            "risk_level",after?(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedRiskLevel")):(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"riskLevel")),"approval_mode",after?(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedApprovalMode")):(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"approvalMode")));
        fields.forEach((name,key)->facts.put(key,new PolicyModel.Text(row.isEmpty()?"ABSENT":Objects.requireNonNull((String)row.get(name)))));
        facts.put(after?(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedEnabled")):(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"enabled")),new PolicyModel.Flag(!row.isEmpty()&&flag(row.get("enabled"))));
        facts.put(after?(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedBuiltin")):(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"builtin")),new PolicyModel.Flag(!row.isEmpty()&&flag(row.get("builtin"))));
        facts.put(after?(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedDescriptionSha256")):(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"descriptionSha256")),new PolicyModel.Text(hash((String)row.get("description"))));
    }
    private void assertUnreferenced(long id) {
        for(String query:List.of("SELECT role_id FROM role_assignment WHERE role_id=?","SELECT role_id FROM role_permission WHERE role_id=?",
            "SELECT child_role_id FROM role_hierarchy WHERE child_role_id=? OR parent_role_id=?",
            "SELECT left_role_id FROM role_mutex WHERE left_role_id=? OR right_role_id=?",
            "SELECT role_id FROM role_prerequisite WHERE role_id=? OR required_role_id=?",
            "SELECT role_id FROM role_cardinality WHERE role_id=?","SELECT role_id FROM role_data_scope WHERE role_id=?",
            "SELECT role_id FROM platform_role_assignment_request WHERE role_id=?")) {
            Object[] args=query.contains(" OR ")?new Object[]{id,id}:new Object[]{id};
            if(!jdbc.queryForList(query+" LIMIT 1 FOR UPDATE",Long.class,args).isEmpty())throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("角色仍有绑定或历史引用，请停用角色并显式治理关联");
        }
    }
    private static String hash(String value){try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest((value==null?"null":"text:"+value).getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    private <T>T withAuthority(long actor,Long tenantId,PolicyModel.Scope scope,String action,String resource,Function<Authority,T> operation) {
        if(tenantId==null)return platform.execute(actor,action,s->operation.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,resource,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"platform-assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));
        return tenant.execute(actor,tenantId,action,s->operation.apply(new Authority(s.grants().stream().map(g->grant(actor,scope,resource,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),s.validUntil())));
    }
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,String resource,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument){return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,resource,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));}
    private void decide(long actor,PolicyModel.Scope scope,String action,String resource,String point,String target,Map<PolicyModel.Attribute,PolicyModel.Value> facts,Authority authority,PolicyRelease release,PolicyBundle bundle,Instant deadline) {
        var now=clock.instant();var request=new PolicyModel.Request(Long.toString(actor),scope,scope,action,resource,true,facts,now);
        var snapshot=new PbacExecutionService.Snapshot(target,request,authority.grants(),bundle,release.epoch(),now,deadline.isBefore(authority.until())?deadline:authority.until());
        new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,target),()->null);
    }
    private static boolean flag(Object value){if(value instanceof Number n && (n.longValue()==0||n.longValue()==1))return n.longValue()==1;throw new AccessDeniedException("Invalid boolean fact");}
}
