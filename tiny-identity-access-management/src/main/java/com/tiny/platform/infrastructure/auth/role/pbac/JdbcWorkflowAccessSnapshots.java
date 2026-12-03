package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.service.WorkflowAccessSnapshots;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;

/** Every exposed row/condition is separately decided in one current source-fenced snapshot. */
@Component
public final class JdbcWorkflowAccessSnapshots implements WorkflowAccessSnapshots {
    private final JdbcTemplate jdbc;private final JdbcPlatformRoleGrantFence fence;private final JdbcAuthorizationSourceProofReader proofs;
    private final JdbcPolicyReleaseStore releases;private final OperationRegistry registry;private final ObjectMapper mapper;private final AuthorizationAuditService audit;
    private final TransactionTemplate transaction;private final Clock clock=Clock.systemUTC();private final Duration recentAge;
    public JdbcWorkflowAccessSnapshots(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,ObjectMapper mapper,AuthorizationAuditService audit,
            @Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness) {
        java.time.Duration recentAge = freshness.sensitiveTotp();
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.releases=releases;this.registry=registry;this.mapper=mapper;this.audit=audit;this.recentAge=recentAge;
        fence=new JdbcPlatformRoleGrantFence(source,ZoneId.of(zone),clock);proofs=new JdbcAuthorizationSourceProofReader(source,ZoneId.of(zone));
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(10);
    }
    private record Context(long actor,PolicyRelease release,PolicyBundle bundle,RecentAuthenticationFacts.Evidence totp){}
    private Context context(){
        var auth=SecurityContextHolder.getContext().getAuthentication();Long actor=CurrentActorResolver.resolveUserId(auth);
        if(auth==null||!auth.isAuthenticated()||auth instanceof AnonymousAuthenticationToken||actor==null||actor<=0||!"PLATFORM".equals(TenantContext.getActiveScopeType())
            ||TenantContext.getActiveTenantId()!=null||TenantContext.getActiveScopeId()!=null||CurrentActorResolver.resolveActiveTenantId(auth)!=null)throw new AccessDeniedException("Current stable platform subject required");
        var release=releases.readActiveForExecution();var factor=RecentAuthenticationFacts.evaluate(auth,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP,clock.instant(),recentAge);
        return new Context(actor,release,release.compile(registry,Set.of()),factor);
    }
    @Override public Map<String,Object> role(long id) {
        if(id<=0)throw new IllegalArgumentException("Stable role ID required");if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Workflow snapshot must own its transaction");
        return transaction.execute(tx->{var context=context();return fenced(context,Set.of(((registry).requireExecutionPoints(Set.of("role.detail")).action()),((registry).requireExecutionPoints(Set.of("role.permissions.read")).action()),((registry).requireExecutionPoints(Set.of("role.grant-condition.read")).action()),registry.requireExecutionPoint("permission.detail").action()),()->{var rows=jdbc.queryForList(JdbcRoleDefinitions.COLUMNS+" WHERE id=? AND tenant_id IS NULL AND role_level='PLATFORM' FOR SHARE",id);
            if(rows.size()!=1)throw new AccessDeniedException("Role outside snapshot scope");var role=rows.getFirst();var facts=roleFacts(context,role);decide(context,((registry).requireExecutionPoints(Set.of("role.detail")).action()),"role.detail",Long.toString(id),facts);
            var bindings=jdbc.queryForList("SELECT rp.id,rp.permission_id,c.condition_document,c.revision,r.generation FROM role_permission rp LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id "
                +"LEFT JOIN pbac_authorization_source_revision r ON r.source_kind='ROLE_PERMISSION' AND r.source_id=rp.id WHERE rp.role_id=? AND rp.tenant_id IS NULL ORDER BY rp.permission_id LIMIT 10001 FOR SHARE",id);
            if(bindings.size()>10000)throw new IllegalStateException("Role binding snapshot exceeds lock budget");var projected=new ArrayList<Map<String,Object>>();
            for(var binding:bindings) {
                long permission=((Number)binding.get("permission_id")).longValue();var target=permissionRow(permission);var permissionFacts=permissionFacts(context,target);
                decide(context,registry.requireExecutionPoint("permission.detail").action(),"permission.detail",Long.toString(permission),permissionFacts);
                var bindingFacts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();bindingFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(context.actor())));
                bindingFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text(Long.toString(id)));bindingFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionId")),new PolicyModel.Text(Long.toString(permission)));
                bindingFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionCode")),new PolicyModel.Text((String)target.get("permission_code")));bindingFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionEnabled")),new PolicyModel.Flag(flag(target.get("enabled"))));
                bindingFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")),new PolicyModel.Flag(flag(role.get("enabled"))));bindingFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleBuiltin")),new PolicyModel.Flag(flag(role.get("builtin"))));
                bindingFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"riskLevel")),new PolicyModel.Text((String)role.get("risk_level")));bindingFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"approvalMode")),new PolicyModel.Text((String)role.get("approval_mode")));
                decide(context,((registry).requireExecutionPoints(Set.of("role.permissions.read")).action()),"role.permissions.read",Long.toString(id),bindingFacts);
                if(binding.get("condition_document")==null||binding.get("revision")==null||binding.get("generation")==null)throw new AccessDeniedException("Unconverted native source condition cannot become workflow input");
                String document=(String)binding.get("condition_document");new PolicyReleaseCodec().decodeCondition(document.getBytes(java.nio.charset.StandardCharsets.UTF_8));var conditionFacts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>(bindingFacts);
                conditionFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"currentConditionSha256")),new PolicyModel.Text(hash(document)));conditionFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedConditionSha256")),new PolicyModel.Text(hash(document)));
                conditionFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision")),new PolicyModel.Text(binding.get("revision").toString()));conditionFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedUnrestricted")),new PolicyModel.Flag(com.tiny.platform.accesscontrol.domain.pbac.GrantConditionContainment.mayBeUnrestricted(GrantSourceConditions.decode(document))));
                conditionFacts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new PolicyModel.Text(context.totp().state().name()));decide(context,((registry).requireExecutionPoints(Set.of("role.grant-condition.read")).action()),"role.grant-condition.read",id+":"+permission,conditionFacts);
                projected.add(Map.of("permissionId",Long.toString(permission),"expectedPermissionRevision",definitionRevision("PERMISSION",permission),"expectedConditionRevision",binding.get("revision").toString(),
                    "expectedBindingGeneration",binding.get("generation").toString(),"conditionDocument",document));
            }
            var definition=new LinkedHashMap<String,Object>();definition.put("code",role.get("code"));definition.put("name",role.get("name"));definition.put("description",role.get("description"));definition.put("enabled",flag(role.get("enabled")));
            definition.put("builtin",flag(role.get("builtin")));definition.put("riskLevel",role.get("risk_level"));definition.put("approvalMode",role.get("approval_mode"));
            return Map.<String,Object>of("roleId",Long.toString(id),"expectedRevision",definitionRevision("ROLE",id),"expectedBindingsSha256",hash(mapper.writeValueAsString(bindings)),"roleDefinition",definition,"bindings",projected);
        });});
    }
    @Override public Map<String,Object> permission(long id) {
        if(id<=0)throw new IllegalArgumentException("Stable permission ID required");if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Workflow snapshot must own its transaction");
        return transaction.execute(tx->{var context=context();return fenced(context,Set.of(registry.requireExecutionPoint("permission.detail").action()),()->{var permission=permissionRow(id);decide(context,registry.requireExecutionPoint("permission.detail").action(),"permission.detail",Long.toString(id),permissionFacts(context,permission));
            var definition=new LinkedHashMap<String,Object>();definition.put("action",permission.get("permission_code"));definition.put("name",permission.get("permission_name"));definition.put("moduleCode",permission.get("module_code"));definition.put("actionCode",permission.get("action_code"));
            definition.put("permissionType",permission.get("permission_type"));definition.put("description",permission.get("description"));definition.put("enabled",flag(permission.get("enabled")));definition.put("builtin",flag(permission.get("built_in_flag")));
            return Map.<String,Object>of("permissionId",Long.toString(id),"expectedRevision",definitionRevision("PERMISSION",id),"permissionDefinition",definition);});});
    }
    private <T>T fenced(Context context,Set<String> actions,java.util.function.Supplier<T> operation){
        try{return fence.executeActions(context.actor(),actions,ignored->operation.get());}
        catch(JdbcPlatformRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current complete workflow snapshot read authority required",denied);}
    }
    private Map<String,Object> permissionRow(long id){var rows=jdbc.queryForList("SELECT id,permission_code,permission_name,module_code,action_code,permission_type,description,CAST(enabled AS SIGNED) enabled,CAST(built_in_flag AS SIGNED) built_in_flag FROM permission WHERE id=? AND tenant_id IS NULL FOR SHARE",id);if(rows.size()!=1)throw new AccessDeniedException("Permission outside snapshot scope");return rows.getFirst();}
    private Map<PolicyModel.Attribute,PolicyModel.Value> roleFacts(Context c,Map<String,Object> row){return Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(c.actor())),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new PolicyModel.Text(row.get("id").toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"code")),new PolicyModel.Text((String)row.get("code")),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"name")),new PolicyModel.Text((String)row.get("name")),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"enabled")),new PolicyModel.Flag(flag(row.get("enabled"))),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"builtin")),new PolicyModel.Flag(flag(row.get("builtin"))),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"riskLevel")),new PolicyModel.Text((String)row.get("risk_level")),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"approvalMode")),new PolicyModel.Text((String)row.get("approval_mode")));}
    private Map<PolicyModel.Attribute,PolicyModel.Value> permissionFacts(Context c,Map<String,Object> row){return Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(c.actor())),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionId")),new PolicyModel.Text(row.get("id").toString()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionCode")),new PolicyModel.Text((String)row.get("permission_code")),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionName")),new PolicyModel.Text((String)row.get("permission_name")),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"moduleCode")),new PolicyModel.Text(Objects.toString(row.get("module_code"),"ABSENT")),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionEnabled")),new PolicyModel.Flag(flag(row.get("enabled"))));}
    private void decide(Context c,String action,String point,String id,Map<PolicyModel.Attribute,PolicyModel.Value> facts) {
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        try{fence.execute(c.actor(),action,current->{var now=clock.instant();var grants=proofs.read(c.actor(),"PLATFORM",null,action,now).stream().map(p->new PolicyModel.Grant("source:"+p.assignmentId()+":"+p.effectiveRoleId()+":"+p.permissionId()+":"+hash(p.lineage().toString()),"assignment:"+p.assignmentId(),Long.toString(c.actor()),scope,action,registry.requireAction(action).resourceType(),GrantSourceConditions.decode(p.conditionDocument()),p.startsAt(),p.endsAt(),com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.authorization(p.authorizationDocument()))).toList();
            var request=new PolicyModel.Request(Long.toString(c.actor()),scope,scope,action,registry.requireAction(action).resourceType(),true,facts,now);
            Instant until=com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies.constrainDeadline(request,grants,c.bundle(),c.totp().state()==RecentAuthenticationFacts.State.RECENT?Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),c.totp().validUntil()):Map.of(),current.validUntil());
            if(!now.isBefore(until))throw new AccessDeniedException("Workflow snapshot policy fact expired");
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void beforeCommit(boolean readOnly){var checked=clock.instant();if(checked.isBefore(now)||!checked.isBefore(until))throw new AccessDeniedException("Workflow snapshot policy fact expired before commit");}});
            var snapshot=new PbacExecutionService.Snapshot(id,request,grants,c.bundle(),c.release().epoch(),now,until);
            new PbacExecutionService(registry,ignored->snapshot,clock,record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"workflow-access-snapshot",action,mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),Map.of()).execute(new PbacExecutionService.Invocation(point,id),()->null);return null;});}
        catch(JdbcPlatformRoleGrantFence.SourceRejected denied){throw new AccessDeniedException("Current native snapshot read authority required",denied);}
    }
    private String definitionRevision(String kind,long id){String table=switch(kind){case "ROLE"->"role";case "PERMISSION"->"permission";default->throw new IllegalArgumentException("Native definition kind required");};
        var values=jdbc.queryForList("SELECT definition_revision FROM "+table+" WHERE id=? FOR SHARE",Long.class,id);if(values.size()!=1||values.getFirst()<=0)throw new AccessDeniedException("Native business definition revision required");return values.getFirst().toString();}
    private static boolean flag(Object value){if(value instanceof Number n&&(n.longValue()==0||n.longValue()==1))return n.longValue()==1;throw new AccessDeniedException("Invalid snapshot boolean");}
    private static String hash(String value){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
