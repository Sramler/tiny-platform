package com.tiny.platform.boot.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.auth.role.pbac.DelegatedWorkflowAccessAdapter;
import com.tiny.platform.infrastructure.workflow.pbac.JdbcWorkflowDelegationInputs;
import com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.DelegatedWorkflowTenantAdapter;
import com.tiny.platform.workflow.api.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real immutable request and actual engine definition/root identity; forged public domain commands must stop before authority or writes. */
class WorkflowDomainCommandIdentityMySqlIT extends WorkflowNativeDomainEngineEndMySqlIT {
    @Test void actualAssetRequestRejectsForeignCommandDefinitionAndInstance()throws Exception{
        nativeFixture();var correct=submitted.get();
        for(var changed:forged(correct))assertThatThrownBy(()->transaction().executeWithoutResult(tx->adapter.execute(changed)))
            .isInstanceOf(AccessDeniedException.class).hasMessageContaining("Exact persisted asset request");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_governance_asset",Integer.class)).isZero();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(nativeInstance).count()).isEqualTo(1);
    }
    @Test void actualRoleRequestRejectsForeignCommandDefinitionAndInstanceBeforeDomainAuthority()throws Exception{
        nativeFixture();var mapper=new ObjectMapper();var authority=mock(DelegationAuthority.class);var audit=mock(AuthorizationAuditService.class);
        var inputs=new JdbcWorkflowDelegationInputs(source,mapper);
        var registry=OperationRegistry.aggregate(List.of(new OperationRegistry.Module("native-role",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("role.create","role.delete","role.update")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations())));
        var access=new DelegatedWorkflowAccessAdapter(source,mapper,registry,provider(authority),provider(inputs),audit);
        var command=actualRequest("platform_role_baseline_change",Map.of("roleId","1","expectedRevision","0"),((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.update")).action()),("managed-role"));
        for(var changed:forged(command))assertThatThrownBy(()->transaction().executeWithoutResult(tx->access.execute(changed)))
            .isInstanceOf(AccessDeniedException.class).hasMessageContaining("Exact persisted native access request");
        verifyNoInteractions(authority,audit);
    }
    @Test void actualTenantRequestRejectsForeignCommandDefinitionAndInstanceBeforeDomainAuthority()throws Exception{
        nativeFixture();var mapper=new ObjectMapper();var authority=mock(DelegationAuthority.class);var audit=mock(AuthorizationAuditService.class);
        var tenant=new DelegatedWorkflowTenantAdapter(source,provider(authority),mapper,audit,provider(new JdbcWorkflowDelegationInputs(source,mapper)),"UTC",new com.tiny.platform.tenantmanagement.infrastructure.spring.service.TenantRetainedStorageUsage(java.util.List.of(new com.tiny.platform.infrastructure.auth.user.pbac.NativeAvatarStorageUsageContributor(source),new com.tiny.platform.infrastructure.export.pbac.NativeExportStorageUsageContributor(source,8))),com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var command=actualRequest("platform_tenant_plan_change",Map.of("tenantId","1","expectedRevision","0","targetPlanCode","STANDARD"),((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("platform-tenant.profile.update")).action()),("tenant-profile"));
        for(var changed:forged(command))assertThatThrownBy(()->transaction().executeWithoutResult(tx->tenant.execute(changed)))
            .isInstanceOf(AccessDeniedException.class).hasMessageContaining("Exact persisted workflow command identity");
        verifyNoInteractions(authority,audit);
    }
    private WorkflowBusinessDomainCommands.Command actualRequest(String family,Map<String,Object> raw,String action,String resource){
        var mapper=new ObjectMapper();var fields=WorkflowBusinessInput.submitted(raw);String digest=hash(mapper.writeValueAsString(fields));
        String bpmn="""
            <?xml version="1.0" encoding="UTF-8"?><definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="exact-domain-identity"><process id="%s" isExecutable="true"><startEvent id="start"/><sequenceFlow id="s" sourceRef="start" targetRef="review"/><userTask id="review"/></process></definitions>
            """.formatted(family);
        engine.getRepositoryService().createDeployment().addString(family+".bpmn",bpmn).deploy();
        String definition=engine.getRepositoryService().createProcessDefinitionQuery().processDefinitionKey(family).withoutTenantId().singleResult().getId();
        String instance=engine.getRuntimeService().startProcessInstanceById(definition,"pbac-request:93").getId();
        jdbc.update("INSERT INTO workflow_business_request(id,scope_type,request_id,request_title,process_key,process_instance_id,process_definition_id,payload_json,status,submitted_subject_id,submitted_input_hash,submitted_input_keys) VALUES(93,'PLATFORM','exact-domain-93','Exact domain identity',?,?,?,?, 'SUBMITTED',7,?,?)",family,instance,definition,mapper.writeValueAsString(fields),digest,mapper.writeValueAsString(fields.keySet()));
        var claim=new DelegationAuthority.Binding(7,"PLATFORM",null,action,resource,"1","0",digest);
        return new WorkflowBusinessDomainCommands.Command(93,family,definition,instance,"0",digest,fields,UUID.randomUUID(),List.of(claim));
    }
    private List<WorkflowBusinessDomainCommands.Command> forged(WorkflowBusinessDomainCommands.Command c){
        return List.of(copy(c,c.definitionId()+"-foreign",c.instanceId()),copy(c,c.definitionId(),c.instanceId()+"-foreign"));
    }
    private WorkflowBusinessDomainCommands.Command copy(WorkflowBusinessDomainCommands.Command c,String definition,String instance){return new WorkflowBusinessDomainCommands.Command(c.requestId(),c.processKey(),definition,instance,c.revision(),c.inputHash(),c.submittedInput(),c.delegationId(),c.bindings());}
}
