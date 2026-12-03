package com.tiny.platform.infrastructure.workflow.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.core.oauth.security.DelegationResourceResolver;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Locks persisted request and exact deployed definition; actor is the delegate binding, never an engine variable. */
public final class WorkflowBusinessDelegationResourceResolver implements DelegationResourceResolver {
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

    private final JdbcTemplate jdbc;
    public WorkflowBusinessDelegationResourceResolver(DataSource source,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){this.registry=java.util.Objects.requireNonNull(registry);jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);}
    @Override public Set<String> actions(){return ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-business.platform_config_change.approve","workflow-business.platform_config_change.manage","workflow-business.platform_config_change.start","workflow-business.platform_connector_publish.approve","workflow-business.platform_connector_publish.manage","workflow-business.platform_connector_publish.start","workflow-business.platform_permission_publish.approve","workflow-business.platform_permission_publish.manage","workflow-business.platform_permission_publish.start","workflow-business.platform_role_baseline_change.approve","workflow-business.platform_role_baseline_change.manage","workflow-business.platform_role_baseline_change.start","workflow-business.platform_template_publish.approve","workflow-business.platform_template_publish.manage","workflow-business.platform_template_publish.start","workflow-business.platform_tenant_onboarding.approve","workflow-business.platform_tenant_onboarding.manage","workflow-business.platform_tenant_onboarding.start","workflow-business.platform_tenant_plan_change.approve","workflow-business.platform_tenant_plan_change.manage","workflow-business.platform_tenant_plan_change.start","workflow-business.platform_tenant_suspend_restore.approve","workflow-business.platform_tenant_suspend_restore.manage","workflow-business.platform_tenant_suspend_restore.start")),registry).operations().stream().map(op->op.action()).collect(java.util.stream.Collectors.toUnmodifiableSet());}
    @Override public Resource resolve(DelegationAuthority.Binding binding,DelegationAuthority.Stage stage){
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Workflow delegation requires business transaction");
        if(!("workflow-business-request").equals(binding.resourceType()) || !binding.resourceId().matches("[1-9][0-9]{0,18}"))throw new AccessDeniedException("Canonical workflow business request binding required");
        var rows=jdbc.queryForList("SELECT scope_type,tenant_id,request_id,process_key,process_definition_id,status,lock_version,submitted_subject_id,submitted_input_hash FROM workflow_business_request WHERE id=? FOR UPDATE",Long.parseLong(binding.resourceId()));
        if(rows.size()!=1)throw new AccessDeniedException("Current workflow business request required");
        var row=rows.getFirst();
        Long tenant=row.get("tenant_id") instanceof Number number?number.longValue():null;
        if(!binding.scopeType().equals(row.get("scope_type")) || !Objects.equals(binding.scopeId(),tenant)
                || !"0".equals(binding.resourceRevision()) || !binding.inputHash().equals(row.get("submitted_input_hash"))
                || Set.of("REJECTED","START_FAILED","FAILED","COMPLETED","CANCELLED").contains(row.get("status")))throw new AccessDeniedException("Workflow delegation scope, immutable input or state changed");
        if(!(row.get("lock_version") instanceof Number revision) || revision.longValue()<0
                || !(row.get("submitted_subject_id") instanceof Number owner) || owner.longValue()<=0
                || !(row.get("request_id") instanceof String requestId) || requestId.isBlank())
            throw new AccessDeniedException("Current workflow business facts required");
        String status=String.valueOf(row.get("status"));
        try{com.tiny.platform.infrastructure.workflow.model.WorkflowBusinessRequestStatus.valueOf(status);}
        catch(IllegalArgumentException invalid){throw new AccessDeniedException("Known current workflow business status required",invalid);}
        var family=com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(registry,String.valueOf(row.get("process_key"))).orElseThrow(()->new AccessDeniedException("Registered workflow business family required"));
        var phase=java.util.Arrays.stream(com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.Phase.values()).filter(p->family.action(registry,p).equals(binding.action())).findFirst().orElseThrow(()->new AccessDeniedException("Action does not belong to deployed business family"));
        String definition=String.valueOf(row.get("process_definition_id"));
        var definitions=jdbc.queryForList("SELECT KEY_,TENANT_ID_,SUSPENSION_STATE_ FROM ACT_RE_PROCDEF WHERE ID_=? FOR SHARE",definition);
        if(definitions.size()!=1 || !family.processKey().equals(definitions.getFirst().get("KEY_"))
                || !Objects.equals(tenant==null?null:tenant.toString(),definitions.getFirst().get("TENANT_ID_"))
                || !Integer.valueOf(1).equals(((Number)definitions.getFirst().get("SUSPENSION_STATE_")).intValue()))throw new AccessDeniedException("Current exact deployed business definition required");
        var facts=Map.<PolicyModel.Attribute,PolicyModel.Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(binding.subjectId())),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processKey")),new PolicyModel.Text(family.processKey()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processDefinitionId")),new PolicyModel.Text(definition),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestId")),new PolicyModel.Text(String.valueOf(row.get("request_id"))),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision")),new PolicyModel.Text(Long.toString(revision.longValue())),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")),new PolicyModel.Text(status),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"submittedSubjectId")),new PolicyModel.Text(Long.toString(owner.longValue())),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"inputHash")),new PolicyModel.Text(binding.inputHash()));
        return new Resource(family.point(phase),binding.resourceId(),"0",binding.inputHash(),facts);
    }
}
