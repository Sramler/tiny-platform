package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.core.oauth.security.DelegationResourceResolver;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.workflow.api.WorkflowBusinessDomainAdapter;
import com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Domain-owned platform workflow writes; original source and workload policy are checked immediately before CAS. */
@Component
public final class DelegatedWorkflowTenantAdapter implements WorkflowBusinessDomainAdapter,DelegationResourceResolver {
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

    private final com.tiny.platform.tenantmanagement.infrastructure.spring.service.TenantRetainedStorageUsage retainedStorage;
    private final JdbcTemplate jdbc;
    private final org.springframework.beans.factory.ObjectProvider<DelegationAuthority> authority;
    private final ObjectMapper mapper;
    private final org.springframework.beans.factory.ObjectProvider<com.tiny.platform.workflow.api.WorkflowDelegationInputs> inputs;
    private final ZoneId zone;
    private final com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService audit;
    public DelegatedWorkflowTenantAdapter(DataSource source,org.springframework.beans.factory.ObjectProvider<DelegationAuthority> authority,ObjectMapper mapper,
            com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService audit,
            org.springframework.beans.factory.ObjectProvider<com.tiny.platform.workflow.api.WorkflowDelegationInputs> inputs,
            @Value("${tiny.pbac.stored-time-zone}") String storedTimeZone,com.tiny.platform.tenantmanagement.infrastructure.spring.service.TenantRetainedStorageUsage retainedStorage,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){this.registry=java.util.Objects.requireNonNull(registry);
        this.retainedStorage=java.util.Objects.requireNonNull(retainedStorage);
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.authority=authority;this.mapper=mapper;this.audit=audit;this.inputs=inputs;zone=ZoneId.of(storedTimeZone);
    }
    @Override public Set<String> processKeys(){return Set.of("platform_tenant_plan_change","platform_tenant_suspend_restore");}
    @Override public Set<String> actions(){return Set.of(((registry).requireExecutionPoints(Set.of("platform-tenant.profile.update")).action()),((registry).requireExecutionPoints(switch(String.valueOf(("freeze"))){case "decommission" -> Set.of("platform-tenant.lifecycle.decommission"); case "delete" -> Set.of("platform-tenant.lifecycle.delete"); case "freeze" -> Set.of("platform-tenant.lifecycle.freeze"); case "unfreeze" -> Set.of("platform-tenant.lifecycle.unfreeze"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()),((registry).requireExecutionPoints(switch(String.valueOf(("unfreeze"))){case "decommission" -> Set.of("platform-tenant.lifecycle.decommission"); case "delete" -> Set.of("platform-tenant.lifecycle.delete"); case "freeze" -> Set.of("platform-tenant.lifecycle.freeze"); case "unfreeze" -> Set.of("platform-tenant.lifecycle.unfreeze"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()));}
    private void transaction(){if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Delegated tenant mutation requires owning workflow transaction");}
    private static String text(Map<String,Object> input,String key){
        Object value=input.get(key);if(!(value instanceof String text)||text.isBlank()||!text.equals(text.strip()))throw new IllegalArgumentException("Canonical workflow field required: "+key);return text;
    }
    private static long id(Map<String,Object> input){String value=text(input,"tenantId");if(!value.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical string tenantId required");return Long.parseLong(value);}
    private static String verb(Map<String,Object> input){return switch(text(input,"lifecycleAction")){case "SUSPEND"->"freeze";case "RESTORE"->"unfreeze";default->throw new IllegalArgumentException("Explicit supported lifecycle action required");};}
    private Map<String,Object> target(long tenant,String revision){
        var rows=jdbc.queryForList("SELECT * FROM tenant WHERE id=? FOR UPDATE",tenant);
        if(rows.size()!=1 || rows.getFirst().get("deleted_at")!=null || !Set.of("ACTIVE","FROZEN").contains(rows.getFirst().get("lifecycle_status")))throw new AccessDeniedException("Mutable current tenant required");
        var row=rows.getFirst();if(!revision.matches("0|[1-9][0-9]{0,18}") || ((Number)row.get("profile_revision")).longValue()!=Long.parseLong(revision))throw new AccessDeniedException("Workflow tenant revision changed");return row;
    }
    @Override public List<DelegationAuthority.Binding> bindings(WorkflowBusinessDomainCommands.Submission submission){
        transaction();if(!"PLATFORM".equals(submission.scopeType())||submission.scopeId()!=null)throw new AccessDeniedException("Platform workflow domain scope required");
        long tenant=id(submission.submittedInput());String revision=text(submission.submittedInput(),"expectedRevision");target(tenant,revision);
        String action=submission.processKey().equals("platform_tenant_plan_change")?((registry).requireExecutionPoints(Set.of("platform-tenant.profile.update")).action()):((registry).requireExecutionPoints(switch(String.valueOf((verb(submission.submittedInput())))){case "decommission" -> Set.of("platform-tenant.lifecycle.decommission"); case "delete" -> Set.of("platform-tenant.lifecycle.delete"); case "freeze" -> Set.of("platform-tenant.lifecycle.freeze"); case "unfreeze" -> Set.of("platform-tenant.lifecycle.unfreeze"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
        String resource=action.equals(((registry).requireExecutionPoints(Set.of("platform-tenant.profile.update")).action()))?("tenant-profile"):("tenant-lifecycle");
        return List.of(new DelegationAuthority.Binding(submission.actorId(),"PLATFORM",null,action,resource,Long.toString(tenant),revision,submission.inputHash()));
    }
    private record Input(String family,Map<String,Object> fields){}
    private Input submitted(DelegationAuthority.Binding binding){
        var trusted=inputs.getObject().read(binding);
        if(!processKeys().contains(trusted.processKey()))throw new AccessDeniedException("Exact workflow tenant family required");
        Map<String,Object> input=trusted.fields();
        if(!Long.toString(id(input)).equals(binding.resourceId()) || !text(input,"expectedRevision").equals(binding.resourceRevision()))throw new AccessDeniedException("Workflow target binding differs from persisted input");
        return new Input(trusted.processKey(),input);
    }
    @Override public Resource resolve(DelegationAuthority.Binding binding,DelegationAuthority.Stage stage){
        transaction();if(!"PLATFORM".equals(binding.scopeType())||binding.scopeId()!=null||!actions().contains(binding.action()))throw new AccessDeniedException("Explicit platform tenant delegation required");
        var received=submitted(binding);var input=received.fields();long tenant=Long.parseLong(binding.resourceId());var row=target(tenant,binding.resourceRevision());
        var facts=new LinkedHashMap<PolicyModel.Attribute,PolicyModel.Value>();String point;
        if(binding.action().equals(((registry).requireExecutionPoints(Set.of("platform-tenant.profile.update")).action()))){
            if(!received.family().equals("platform_tenant_plan_change"))throw new AccessDeniedException("Profile delegation belongs to another business family");
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"delegatedWorkflowFamily")),new PolicyModel.Text(received.family()));
            if(!("tenant-profile").equals(binding.resourceType()))throw new AccessDeniedException("Profile resource required");
            var before=new LinkedHashMap<String,Object>();TenantProfileValues.COLUMNS.forEach((name,column)->before.put(name,canonical(row.get(column))));before.put("enabled",flag(before.get("enabled")));
            var delta=TenantProfileValues.normalize(Map.of("planCode",text(input,"targetPlanCode")));var after=new LinkedHashMap<>(before);after.putAll(delta);
            long[] usage=usage(tenant);
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(binding.subjectId())));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId")),new PolicyModel.Text(binding.resourceId()));
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"lifecycleStatus")),new PolicyModel.Text(String.valueOf(row.get("lifecycle_status"))));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"usedUsers")),new PolicyModel.IntegerValue(usage[0]));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"usedStorageBytes")),new PolicyModel.IntegerValue(usage[1]));
            profileFacts(facts,"before",before);profileFacts(facts,"after",after);com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("platform-tenant.profile.update").attributeSchema().fields(PolicyModel.Namespace.RESOURCE,"before").keySet().forEach(name->facts.put(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(("changed")+Character.toUpperCase((name).charAt(0))+(name).substring(1))))),new PolicyModel.Flag(!Objects.equals(before.get(name),after.get(name)))));
            // UNKNOWN is replaced only by CurrentAuthority's verified original TOTP evidence.
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text("UNKNOWN"));point=("platform-tenant.profile.update");
        }else{
            if(!received.family().equals("platform_tenant_suspend_restore"))throw new AccessDeniedException("Lifecycle delegation belongs to another business family");
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"delegatedWorkflowFamily")),new PolicyModel.Text(received.family()));
            String verb=verb(input),before=String.valueOf(row.get("lifecycle_status")),after=verb.equals("freeze")?"FROZEN":"ACTIVE";
            if(!("tenant-lifecycle").equals(binding.resourceType()) || !((registry).requireExecutionPoints(switch(String.valueOf((verb))){case "decommission" -> Set.of("platform-tenant.lifecycle.decommission"); case "delete" -> Set.of("platform-tenant.lifecycle.delete"); case "freeze" -> Set.of("platform-tenant.lifecycle.freeze"); case "unfreeze" -> Set.of("platform-tenant.lifecycle.unfreeze"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()).equals(binding.action())
                    || !(verb.equals("freeze")&&before.equals("ACTIVE")||verb.equals("unfreeze")&&before.equals("FROZEN")))throw new AccessDeniedException("Exact current lifecycle transition required");
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(binding.subjectId())));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId")),new PolicyModel.Text(binding.resourceId()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"beforeStatus")),new PolicyModel.Text(before));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"afterStatus")),new PolicyModel.Text(after));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"beforeEnabled")),new PolicyModel.Flag(flag(row.get("enabled"))));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"afterDeleted")),new PolicyModel.Flag(false));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text("UNKNOWN"));point=("platform-tenant.lifecycle."+(verb));
        }
        return new Resource(point,binding.resourceId(),binding.resourceRevision(),binding.inputHash(),facts);
    }
    @Override public Map<String,Object> execute(WorkflowBusinessDomainCommands.Command command){
        transaction();var claims=command.bindings().stream().filter(b->actions().contains(b.action())).toList();if(claims.size()!=1)throw new AccessDeniedException("Exactly one native tenant claim required");var binding=claims.getFirst();
        var trusted=inputs.getObject().read(binding);
        if(trusted.requestId()!=command.requestId()||!Objects.equals(trusted.processKey(),command.processKey())||!Objects.equals(trusted.definitionId(),command.definitionId())||!Objects.equals(trusted.instanceId(),command.instanceId())||!Objects.equals(trusted.hash(),command.inputHash())||!Objects.equals(binding.inputHash(),command.inputHash()))throw new AccessDeniedException("Exact persisted workflow command identity required");
        var input=submitted(binding).fields();if(!Objects.equals(input.get("requestId"),command.submittedInput().get("requestId")))throw new AccessDeniedException("Workflow command input changed");
        resolve(binding,DelegationAuthority.Stage.FINAL_COMMIT);
        authority.getObject().revalidate(command.delegationId(),command.bindings(),"camunda-engine",DelegationAuthority.Stage.FINAL_COMMIT);
        long tenant=Long.parseLong(binding.resourceId());String status;
        int updated;
        if(binding.action().equals(((registry).requireExecutionPoints(Set.of("platform-tenant.profile.update")).action()))){
            String plan=(String)TenantProfileValues.normalize(Map.of("planCode",text(input,"targetPlanCode"))).get("planCode");
            updated=jdbc.update("UPDATE tenant SET plan_code=?,profile_revision=profile_revision+1,updated_at=? WHERE id=? AND profile_revision=? AND deleted_at IS NULL",plan,LocalDateTime.now(zone),tenant,Long.parseLong(binding.resourceRevision()));status="TENANT_PLAN_CHANGED";
        }else{
            String next=verb(input).equals("freeze")?"FROZEN":"ACTIVE";
            updated=jdbc.update("UPDATE tenant SET lifecycle_status=?,profile_revision=profile_revision+1,updated_at=? WHERE id=? AND profile_revision=? AND deleted_at IS NULL",next,LocalDateTime.now(zone),tenant,Long.parseLong(binding.resourceRevision()));status="TENANT_"+next;
        }
        if(updated!=1)throw new AccessDeniedException("Delegated tenant CAS failed");
        String detail=mapper.writeValueAsString(Map.of("targetTenantId",binding.resourceId(),"subjectId",Long.toString(binding.subjectId()),
            "workflowRequestId",Long.toString(command.requestId()),"delegationId",command.delegationId().toString(),
            "inputHash",command.inputHash(),"beforeRevision",binding.resourceRevision(),"afterRevision",Long.toString(Math.addExact(Long.parseLong(binding.resourceRevision()),1))));
        audit.logDelegatedWorkflowMutation(binding.subjectId(),"workflow-tenant",binding.action(),detail);
        return Map.of("resourceType","TENANT","resourceId",Long.toString(tenant),"domainStatus",status,"revision",Long.toString(Math.addExact(Long.parseLong(binding.resourceRevision()),1)));
    }
    private long[] usage(long tenant){
        // The workflow keeps its owning RR transaction and the locked tenant capacity anchor.
        long users=Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM tenant_user FORCE INDEX (idx_tenant_user_tenant_status) WHERE tenant_id=? AND status='ACTIVE' AND BINARY status=BINARY 'ACTIVE' FOR SHARE",Long.class,tenant)),bytes=0;
        bytes=Math.addExact(bytes,retainedStorage.retainedBytes(tenant));return new long[]{users,bytes};
    }
    private static long nonnegative(Object value){if(value==null)return 0;if(!(value instanceof Number number)||number.longValue()<0)throw new AccessDeniedException("Invalid usage fact");return number.longValue();}
    private static boolean flag(Object value){if(value instanceof Boolean result)return result;if(value instanceof Number number&&(number.longValue()==0||number.longValue()==1))return number.longValue()==1;throw new AccessDeniedException("Invalid boolean fact");}
    private static Object canonical(Object value){return value instanceof java.sql.Timestamp time?time.toLocalDateTime():value;}
    private void profileFacts(Map<PolicyModel.Attribute,PolicyModel.Value> facts,String side,Map<String,Object> values){com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("platform-tenant.profile.update").attributeSchema().fields(PolicyModel.Namespace.RESOURCE,"before").forEach((name,type)->{
        Object value=values.get(name);boolean present=value!=null&&!(value instanceof String text&&text.isBlank());facts.put(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,((side)+Character.toUpperCase((name+"Present").charAt(0))+(name+"Present").substring(1))))),new PolicyModel.Flag(present));if(!present)return;
        PolicyModel.Value fact=switch(type){case TEXT->new PolicyModel.Text(String.valueOf(value));case FLAG->new PolicyModel.Flag(flag(value));case INTEGER->new PolicyModel.IntegerValue(value instanceof LocalDateTime time?time.atZone(zone).toInstant().toEpochMilli():((Number)value).longValue());};facts.put(((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,((side)+Character.toUpperCase((name).charAt(0))+(name).substring(1))))),fact);
    });}
}
