package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.service.UserRoleAssignments.Assignment;
import com.tiny.platform.identityaccess.application.service.UserRoleAssignments.Candidate;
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

/** Current direct tenant assignment projections; independent from member grant and revoke authority. */
final class TenantRoleAssignmentQueries {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final JdbcPolicyReleaseStore releases;
    private final OperationRegistry registry;
    private final JdbcTenantRoleGrantFence tenantSources;
    private final Clock clock;
    private final Duration recentAge;
    private final ZoneId zone;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    private final TransactionTemplate transaction;
    private static final SqlPolicyQueryCompiler.Bindings BINDINGS=new SqlPolicyQueryCompiler.Bindings("b.tenant_id",Map.ofEntries(
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),"b.role_id"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),"b.user_id_text"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentId")),"b.assignment_id"),
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"username")),"b.username"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentStatus")),"b.status"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"membershipStatus")),"b.membership_status"),
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userEnabled")),"b.user_enabled"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")),"b.role_enabled"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleBuiltin")),"b.role_builtin"),
        Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"riskLevel")),"b.risk_level"),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"approvalMode")),"b.approval_mode")),com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("role.members.read").attributeSchema());
    TenantRoleAssignmentQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            Clock clock,ZoneId zone,Duration recentAge,Consumer<PbacExecutionService.AuditRecord> audit) {
        this.zone=Objects.requireNonNull(zone);this.recentAge=Objects.requireNonNull(recentAge);if(recentAge.isNegative()||recentAge.isZero())throw new IllegalArgumentException("Positive authentication freshness required");
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);named=new NamedParameterJdbcTemplate(jdbc);
        this.releases=Objects.requireNonNull(releases);this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);
        tenantSources=new JdbcTenantRoleGrantFence(source,zone,clock);
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    record Row(long assignmentId,long userId,String username,long roleId,String roleName,String status,LocalDateTime startsAt,LocalDateTime endsAt) {}
    List<Row> read(boolean byRole,long target,boolean candidates,String search,int limit) {
        if(candidates && (limit<1||limit>100||search!=null&&search.length()>50))throw new IllegalArgumentException("Candidate query exceeds budget");
        return execute(byRole,target,candidates,search==null||search.isBlank()?null:search.strip(),limit);
    }
    private List<Row> execute(boolean byRole,long targetId,boolean candidates,String search,int limit) {
        if(targetId<=0)throw new IllegalArgumentException("Positive role ID required");
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Role binding read must own its transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth);
        if(auth==null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken || actor==null || actor<=0)throw new AccessDeniedException("Current subject required");
        Long tenant=TenantContext.getActiveTenantId();String type=TenantContext.getActiveScopeType();
        if(!"TENANT".equals(type) || tenant==null || tenant<=0 || !tenant.equals(TenantContext.getActiveScopeId()) || !tenant.equals(CurrentActorResolver.resolveActiveTenantId(auth)))
            throw new AccessDeniedException("Exact tenant management scope required");
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,tenant.toString());
        try {return transaction.execute(tx->{
            var release=releases.readActiveForExecution();release.compile(registry,Set.of());
            return tenantSources.execute(actor,tenant,candidates?((registry).requireExecutionPoints(Set.of("role.members.candidates","role.members.grant","user.roles.candidates")).action()):((registry).requireExecutionPoints(Set.of("role.members.read","user.roles.read")).action()),current->query(byRole,targetId,actor,tenant,scope,release,
                current.grants().stream().map(g->grant(actor,scope,g.assignmentId(),g.effectiveRoleId(),g.permissionId(),g.action(),g.startsAt(),g.endsAt(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),g.conditionDocument(),g.authorizationDocument())).toList(),current.validUntil(),candidates,search,limit));
        });}catch(JdbcTenantRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current role read authority required",denied);}
    }
    private List<Row> query(boolean byRole,long targetId,long actor,Long tenant,PolicyModel.Scope scope,PolicyRelease release,List<PolicyModel.Grant> grants,Instant expires,boolean candidates,String search,int limit) {
        String action=candidates?((registry).requireExecutionPoints(Set.of("role.members.candidates","role.members.grant","user.roles.candidates")).action()):((registry).requireExecutionPoints(Set.of("role.members.read","user.roles.read")).action());
        if(!com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint.hasAllowCandidate(scope,action,("role-member"),grants,release.policies()))
            throw new AccessDeniedException("Current binding read policy required");
        String level="TENANT";
        if(byRole) {
        var roles=jdbc.queryForList("SELECT id FROM role WHERE id=? AND tenant_id <=> ? AND BINARY role_level=BINARY ? FOR SHARE",Long.class,targetId,tenant,level);
        if(roles.size()!=1)throw new AccessDeniedException("Managed role unavailable");
        } else {
        var targets=jdbc.queryForList("SELECT u.id FROM `user` u JOIN tenant_user m ON m.user_id=u.id AND m.tenant_id=? WHERE u.id=? FOR SHARE",Long.class,tenant,targetId);
        if(targets.size()!=1)throw new AccessDeniedException("Target tenant member unavailable");
        }
        var now=clock.instant();
        var proof=com.tiny.platform.core.oauth.security.RecentAuthenticationFacts.evaluate(SecurityContextHolder.getContext().getAuthentication(),com.tiny.platform.core.oauth.security.MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,recentAge);
        var request=new PolicyModel.Request(Long.toString(actor),scope,scope,action,("role-member"),true,
            Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor)),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name())),clock.instant());
        expires=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,grants,release.policies(),release.platformConstraints(),proof.state()==com.tiny.platform.core.oauth.security.RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),proof.validUntil()):Map.of(),expires);
        var plan=new SqlPolicyQueryCompiler().compile(request,grants,release.policies(),release.platformConstraints(),BINDINGS,expires);
        var parameters=new HashMap<String,Object>(plan.parameters());parameters.put("scopeTenant",tenant);parameters.put("normalizedTenant",tenant==null?0:tenant);parameters.put("level",level);parameters.put("target",targetId);
        String relation="""
            (SELECT a.id,CAST(a.id AS CHAR) assignment_id,a.principal_id user_id,CAST(a.principal_id AS CHAR) user_id_text,
                u.username,a.status,a.start_time,a.end_time,m.status membership_status,
                CAST(u.enabled AND u.account_non_expired AND u.account_non_locked AND u.credentials_non_expired AS SIGNED) user_enabled,
                CAST(r.id AS CHAR) role_id,r.name role_name,r.code role_code,r.tenant_id,CAST(r.enabled AS SIGNED) role_enabled,CAST(r.builtin AS SIGNED) role_builtin,r.risk_level,r.approval_mode
             FROM role_assignment a JOIN role r ON r.id=a.role_id JOIN `user` u ON u.id=a.principal_id
                JOIN tenant_user m ON m.tenant_id=a.tenant_id AND m.user_id=a.principal_id
             WHERE %s AND r.tenant_id=:scopeTenant AND BINARY r.role_level=BINARY 'TENANT'
                AND a.tenant_id=:scopeTenant AND BINARY a.principal_type=BINARY 'USER'
                AND BINARY a.scope_type=BINARY 'TENANT' AND a.scope_id=:scopeTenant) b
            """.formatted(byRole?"r.id=:target":"a.principal_id=:target");
        if(candidates)relation="""
            (SELECT 0 id,'new' assignment_id,u.id user_id,CAST(u.id AS CHAR) user_id_text,u.username,'ACTIVE' status,NULL start_time,NULL end_time,
                m.status membership_status,CAST(u.enabled AND u.account_non_expired AND u.account_non_locked AND u.credentials_non_expired AS SIGNED) user_enabled,
                CAST(r.id AS CHAR) role_id,r.name role_name,r.code role_code,r.tenant_id,CAST(r.enabled AS SIGNED) role_enabled,CAST(r.builtin AS SIGNED) role_builtin,r.risk_level,r.approval_mode
             FROM tenant_user m JOIN `user` u ON u.id=m.user_id JOIN role r ON r.tenant_id=m.tenant_id %s
             WHERE %s m.tenant_id=:scopeTenant AND BINARY r.role_level=BINARY 'TENANT' AND r.enabled=1 AND BINARY r.approval_mode=BINARY 'NONE'
                AND BINARY m.status=BINARY 'ACTIVE' AND m.joined_at<=:observed AND m.left_at IS NULL
                AND u.enabled=1 AND u.account_non_expired=1 AND u.account_non_locked=1 AND u.credentials_non_expired=1
                AND NOT EXISTS (SELECT 1 FROM role_assignment a WHERE a.tenant_id=m.tenant_id AND a.principal_id=u.id AND a.role_id=r.id
                    AND BINARY a.principal_type=BINARY 'USER' AND BINARY a.scope_type=BINARY 'TENANT' AND a.scope_id=m.tenant_id)) b
            """.formatted(byRole?"AND r.id=:target":"",byRole?"":"m.user_id=:target AND");
        parameters.put("observed",LocalDateTime.ofInstant(now,zone));
        parameters.put("limit",candidates?limit:10001);parameters.put("search",search);
        String predicate=plan.predicate()+(search==null?"":" AND "+(byRole?"b.username":"b.role_code")+"=:search");
        var selected=named.queryForList("SELECT b.* FROM "+relation+" WHERE "+predicate+" ORDER BY "+(byRole?"b.user_id,b.id":"b.role_id,b.id")+" LIMIT :limit",parameters);
        if(selected.size()>10000)throw new IllegalStateException("Visible member query budget exceeded");
        // Only returned role/member pairs are protected. Candidate absence is protected too;
        // selecting a candidate never bypasses the final assignment command's independent checks.
        var currentSelection=relation.strip();
        currentSelection=currentSelection.substring(1,currentSelection.length()-3);
        var bundle=release.compile(registry,Set.of());var result=new ArrayList<Row>();
        final Instant until=expires;
        String point=byRole?(candidates?"role.members.candidates":"role.members.read"):(candidates?"user.roles.candidates":"user.roles.read");
        for(var row:selected){
            long role=Long.parseLong(row.get("role_id").toString()),user=((Number)row.get("user_id")).longValue(),assignment=((Number)row.get("id")).longValue();
            if(candidates&&!jdbc.queryForList("SELECT id FROM role_assignment WHERE tenant_id=? AND role_id=? AND principal_id=? AND BINARY principal_type=BINARY 'USER' AND BINARY scope_type=BINARY 'TENANT' AND scope_id=? FOR SHARE",Long.class,tenant,role,user,tenant).isEmpty())throw changed();
            var values=new HashMap<String,Object>(parameters);values.put("selectedRole",role);values.put("selectedUser",user);values.put("selectedAssignment",assignment);
            var held=named.queryForList(currentSelection+" AND r.id=:selectedRole AND u.id=:selectedUser"+(candidates?"":" AND a.id=:selectedAssignment")+" FOR SHARE",values);
            if(held.size()!=1||!row.equals(held.getFirst()))throw changed();
            var facts=new HashMap<>(request.facts());
            Map.of("roleId","role_id","userId","user_id_text","assignmentId","assignment_id","username","username","assignmentStatus","status","membershipStatus","membership_status","riskLevel","risk_level","approvalMode","approval_mode").forEach((key,column)->{
                if(row.get(column)!=null)facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Text(row.get(column).toString()));
            });
            Map.of("userEnabled","user_enabled","roleEnabled","role_enabled","roleBuiltin","role_builtin").forEach((key,column)->facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,key),new PolicyModel.Flag(((Number)row.get(column)).longValue()==1)));
            var objectRequest=new PolicyModel.Request(Long.toString(actor),scope,scope,action,"role-member",true,facts,now);
            String object=role+":"+user+":"+(candidates?"new":assignment);
            var snapshot=new PbacExecutionService.Snapshot(object,objectRequest,grants,bundle,release.epoch(),now,until);
            new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation(point,object),()->true);
            result.add(new Row(assignment,user,Objects.toString(row.get("username"),null),role,Objects.toString(row.get("role_name"),null),Objects.toString(row.get("status"),null),date(row.get("start_time")),date(row.get("end_time"))));
        }
        plan.requireFresh(clock.instant());
        audit.accept(new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation(byRole?(candidates?"role.members.candidates":"role.members.read"):(candidates?"user.roles.candidates":"user.roles.read"),Long.toString(targetId)),Long.toString(actor),scope,
            new PolicyModel.Decision(PolicyModel.Outcome.ALLOW,"QUERY_FILTER_REQUIRED",Set.of(),Set.of(),Set.of()),release.epoch(),clock.instant()));
        plan.requireFresh(clock.instant());
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){public void beforeCommit(boolean readOnly){plan.requireFresh(clock.instant());}});
        return List.copyOf(result);
    }
    private static LocalDateTime date(Object value){return value==null?null:value instanceof LocalDateTime local?local:((java.sql.Timestamp)value).toLocalDateTime();}
    private static org.springframework.web.server.ResponseStatusException changed(){return new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Role membership changed during query; retry required");}
    private static PolicyModel.Grant grant(long actor,PolicyModel.Scope scope,long assignment,long role,long permission,String action,Instant start,Instant end,String source,String conditionDocument,String authorizationDocument) {
        return new PolicyModel.Grant("assignment:"+assignment+":role:"+role+":permission:"+permission,source,Long.toString(actor),scope,action,("role-member"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(conditionDocument),start,end,com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(authorizationDocument));
    }
}
