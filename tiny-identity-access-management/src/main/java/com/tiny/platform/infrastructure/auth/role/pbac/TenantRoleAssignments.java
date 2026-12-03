package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.*;

/** Shared final relationship authorization and write phase for both tenant assignment views. */
final class TenantRoleAssignments {
    private final OperationRegistry registry;
    private final JdbcTenantRoleGrantFence sources;
    private final Clock clock;
    private final Duration recentAge;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    TenantRoleAssignments(OperationRegistry registry,JdbcTenantRoleGrantFence sources,Clock clock,Duration recentAge,
            Consumer<PbacExecutionService.AuditRecord> audit) {
        this.registry=registry;this.sources=sources;this.clock=clock;this.recentAge=recentAge;this.audit=audit;
    }
    void authorize(long actor,long tenant,PolicyModel.Scope scope,long roleId,Map<String,Object> role,long user,Map<String,Object> person,String assignment,String status,String executionPoint,PolicyRelease release,PolicyBundle bundle) {
        String action=registry.requireExecutionPoint(executionPoint).action();
        sources.execute(actor,tenant,action,current->{
            var now=clock.instant();var proof=RecentAuthenticationFacts.evaluate(SecurityContextHolder.getContext().getAuthentication(),MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,now,recentAge);
            var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>ofEntries(
                Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(actor))),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(proof.state().name())),
                Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text(Long.toString(roleId))),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text(Long.toString(user))),
                Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentId")),new PolicyModel.Text(assignment)),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"username")),new PolicyModel.Text((String)person.get("username"))),
                Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentStatus")),new PolicyModel.Text(status)),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"membershipStatus")),new PolicyModel.Text((String)person.get("status"))),
                Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userEnabled")),new PolicyModel.Flag(flag(person,"enabled"))),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")),new PolicyModel.Flag(flag(role,"enabled"))),
                Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleBuiltin")),new PolicyModel.Flag(flag(role,"builtin"))),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"riskLevel")),new PolicyModel.Text((String)role.get("risk_level"))),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"approvalMode")),new PolicyModel.Text((String)role.get("approval_mode"))));
            var grants=current.grants().stream().map(g->new PolicyModel.Grant("assignment:"+g.assignmentId()+":role:"+g.effectiveRoleId()+":permission:"+g.permissionId(),"membership:"+g.membershipId()+":assignment:"+g.assignmentId(),Long.toString(actor),scope,g.action(),("role-member"),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(g.conditionDocument()),g.startsAt(),g.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(g.authorizationDocument()))).toList();
            Map<PolicyModel.Attribute,Instant> deadlines=proof.state()==RecentAuthenticationFacts.State.RECENT
                ?Map.of(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency"),proof.validUntil()):Map.of();
            PbacExecutionService.forObjects(registry,
                ignored->new PbacExecutionService.Authority(Long.toString(actor),scope,true,grants,bundle,release.epoch(),current.validUntil(),deadlines),
                (invocation,authority)->new PbacExecutionService.Target(Long.toString(user),facts),clock,audit,Map.of(),
                    com.tiny.platform.accesscontrol.spring.pbac.TinyObjectAuthorizationManager.commitFence(clock))
                .execute(new PbacExecutionService.Invocation(executionPoint,Long.toString(user)),()->null);
            return null;
        });
    }
    static void insertConfirmed(JdbcTemplate jdbc,OperationRegistry registry,long tenant,long actor,
            Map<Long,List<Long>> additions,String digest,PolicyRelease release,PolicyModel.Scope scope,
            LocalDateTime observed,boolean wholeSecondStart) {
        if(additions.isEmpty())return;
        RoleAssignmentEffects.requireConfirmed(JdbcRoleAssignmentEffects.assessBatch(jdbc,registry,release,scope,additions),digest);
        var startsAt=wholeSecondStart?observed.withNano(0):observed;
        for(var entry:new TreeMap<>(additions).entrySet())for(Long role:entry.getValue())
            jdbc.update("INSERT INTO role_assignment (principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,granted_by,granted_at,updated_at) VALUES ('USER',?,?,?,'TENANT',?,'ACTIVE',?,?,?,?)",
                entry.getKey(),role,tenant,tenant,startsAt,actor,observed,observed);
    }
    static void revoke(JdbcTemplate jdbc,long tenant,long role,long user,long assignment) {
        if(jdbc.update("DELETE FROM role_assignment WHERE id=? AND tenant_id=? AND role_id=? AND principal_id=? AND BINARY principal_type=BINARY 'USER' AND BINARY scope_type=BINARY 'TENANT' AND scope_id=?",assignment,tenant,role,user,tenant)!=1)
            throw new AccessDeniedException("Assignment changed before revocation");
    }
    static List<Map<String,Object>> records(JdbcTemplate jdbc,long tenant,long target,boolean byRole) {
        String related=byRole?"principal_id":"role_id";
        String root=byRole?"role_id":"principal_id";
        var rows=jdbc.queryForList("SELECT id,"+related+",status,start_time,end_time,granted_by,granted_at FROM role_assignment WHERE tenant_id=? AND "+root+"=? AND BINARY principal_type=BINARY 'USER' AND BINARY scope_type=BINARY 'TENANT' AND scope_id=? ORDER BY id LIMIT 10001 FOR UPDATE",tenant,target,tenant);
        if(rows.size()>10000)throw new IllegalStateException("Assignment evidence exceeds budget");
        return rows;
    }
    static LinkedHashSet<Long> currentRoles(JdbcTemplate jdbc,long tenant,long user,LocalDateTime observed) {
        return new LinkedHashSet<>(jdbc.queryForList("SELECT role_id FROM role_assignment WHERE tenant_id=? AND principal_id=? AND BINARY principal_type=BINARY 'USER' AND BINARY scope_type=BINARY 'TENANT' AND scope_id=? AND BINARY status=BINARY 'ACTIVE' AND start_time<=? AND (end_time IS NULL OR end_time>?) ORDER BY role_id",Long.class,tenant,user,tenant,observed,observed));
    }
    static boolean flag(Map<String,Object> row,String key){var value=row.get(key);if(!(value instanceof Number n)||(n.longValue()!=0&&n.longValue()!=1))throw new AccessDeniedException("Invalid member security fact");return n.longValue()==1;}
    static LocalDateTime time(Object value){if(value instanceof LocalDateTime t)return t;if(value instanceof java.sql.Timestamp t)return t.toLocalDateTime();throw new AccessDeniedException("Invalid membership time");}
    static String digest(List<Long> values) {
        try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(values.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
}
