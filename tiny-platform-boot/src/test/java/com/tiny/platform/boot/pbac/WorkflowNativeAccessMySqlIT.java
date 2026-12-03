package com.tiny.platform.boot.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.auth.role.pbac.DelegatedWorkflowAccessAdapter;
import com.tiny.platform.workflow.api.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Native owner SQL/CAS/audit atomicity; shared production source/PDP evidence is independently verified. */
class WorkflowNativeAccessMySqlIT extends WorkflowAccessDefinitionRevisionMySqlIT {
    DelegatedWorkflowAccessAdapter adapter;DelegationAuthority authority;WorkflowDelegationInputs inputs;AuthorizationAuditService audit;
    final String hash="a".repeat(64);final ObjectMapper mapper=new ObjectMapper();
    @Override protected String initialPermissionCode(){return ((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("permission.detail","permission.list","permission.options")).action());}
    @Override protected String initialPermissionType(){return "API";}
    @BeforeEach void nativeOwner() {
        jdbc.execute("CREATE TABLE role_permission(id BIGINT PRIMARY KEY,role_id BIGINT,permission_id BIGINT,tenant_id BIGINT)");
        jdbc.execute("CREATE TABLE pbac_grant_condition(role_permission_id BIGINT,condition_document TEXT,revision BIGINT)");
        jdbc.execute("CREATE TABLE pbac_authorization_source_revision(source_kind VARCHAR(32),source_id BIGINT,generation BIGINT)");
        var registry=OperationRegistry.aggregate(List.of(new OperationRegistry.Module("role",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("role.create","role.delete","role.update")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),new OperationRegistry.Module("permission",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("permission.definition.create","permission.definition.update")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations()),new OperationRegistry.Module("permissionRead",ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("permission.detail","permission.list","permission.options","permission.roles.read")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations())));
        authority=mock(DelegationAuthority.class);inputs=mock(WorkflowDelegationInputs.class);audit=mock(AuthorizationAuditService.class);
        adapter=new DelegatedWorkflowAccessAdapter(source,mapper,registry,provider(authority),provider(inputs),audit);
    }
    @Test void actualRoleDefinitionCommitAdvancesBusinessRevisionAndRejectsOldCommand() {
        var command=transaction.execute(tx->command("platform_role_baseline_change",roleFields()));
        transaction.executeWithoutResult(tx->assertThat(adapter.execute(command).get("status")).isEqualTo("APPLIED"));
        assertThat(jdbc.queryForObject("SELECT name FROM role WHERE id=1",String.class)).isEqualTo("Published role");
        assertThat(jdbc.queryForObject("SELECT definition_revision FROM role WHERE id=1",Long.class)).isEqualTo(2L);
        assertThatThrownBy(()->transaction.executeWithoutResult(tx->adapter.execute(command))).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verify(authority).revalidate(command.delegationId(),command.bindings(),"camunda-engine",DelegationAuthority.Stage.FINAL_COMMIT);
        verify(audit).logDelegatedWorkflowMutation(eq(7L),eq("workflow-access"),eq("platform_role_baseline_change"),anyString());
    }
    @Test void immutableGovernanceOwnershipRejectsNewCaptureAndPreviouslyCapturedWorkflowCommand() {
        var captured=transaction.execute(tx->command("platform_role_baseline_change",roleFields()));
        jdbc.update("INSERT INTO pbac_human_policy_governance_receipt VALUES(?,?,?,?,?,CAST(? AS JSON),CAST(? AS JSON),CURRENT_TIMESTAMP)",
            UUID.randomUUID().toString(),"a".repeat(64),"b".repeat(64),"c".repeat(64),"isolated-reviewer","{}",
            "{\"entries\":[{\"roleId\":1,\"assignmentId\":999}]}");
        assertThatThrownBy(()->transaction.execute(tx->command("platform_role_baseline_change",roleFields())))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class)
            .hasMessage("Governance source requires its dedicated finite lifecycle command");
        assertThatThrownBy(()->transaction.executeWithoutResult(tx->adapter.execute(captured)))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class)
            .hasMessage("Governance source requires its dedicated finite lifecycle command");
        assertThat(jdbc.queryForObject("SELECT name FROM role WHERE id=1",String.class)).isEqualTo("Original");
        assertThat(jdbc.queryForObject("SELECT definition_revision FROM role WHERE id=1",Long.class)).isEqualTo(1L);
        verifyNoInteractions(authority,audit);
    }

    @Test void actualPermissionDefinitionCommitUsesExactBusinessRevision() {
        long revision=jdbc.queryForObject("SELECT definition_revision FROM permission WHERE id=2",Long.class);
        var fields=Map.<String,Object>of("permissionId","2","expectedRevision",Long.toString(revision),"permissionDefinition",Map.of("action",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("permission.detail","permission.list","permission.options")).action()),"name","Published permission","moduleCode","native","actionCode","read","permissionType","API","description","reviewed","enabled",true,"builtin",false),"roleChanges",List.of());
        var command=transaction.execute(tx->command("platform_permission_publish",fields));
        transaction.executeWithoutResult(tx->adapter.execute(command));
        assertThat(jdbc.queryForObject("SELECT definition_revision FROM permission WHERE id=2",Long.class)).isEqualTo(revision+1);
        assertThat(jdbc.queryForObject("SELECT permission_name FROM permission WHERE id=2",String.class)).isEqualTo("Published permission");
        assertThatThrownBy(()->transaction.executeWithoutResult(tx->adapter.execute(command))).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
    @Test void actualNativeAuditFailureRollsBackRoleAndRevision() {
        var command=transaction.execute(tx->command("platform_role_baseline_change",roleFields()));
        when(audit.logDelegatedWorkflowMutation(anyLong(),anyString(),anyString(),anyString())).thenThrow(new IllegalStateException("audit unavailable"));
        assertThatThrownBy(()->transaction.executeWithoutResult(tx->adapter.execute(command))).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT name FROM role WHERE id=1",String.class)).isEqualTo("Original");
        assertThat(jdbc.queryForObject("SELECT definition_revision FROM role WHERE id=1",Long.class)).isEqualTo(1L);
    }
    private Map<String,Object> roleFields(){return Map.of("roleId","1","expectedRevision","1","expectedBindingsSha256",sha(mapper.writeValueAsString(List.of())),"roleDefinition",Map.of("code","NATIVE","name","Published role","description","reviewed","enabled",true,"builtin",false,"riskLevel","LOW","approvalMode","NONE"),"addPermissionGrants",List.of(),"removePermissionGrants",List.of());}
    private WorkflowBusinessDomainCommands.Command command(String family,Map<String,Object> fields){
        var claims=adapter.bindings(new WorkflowBusinessDomainCommands.Submission(7,"PLATFORM",null,91,family,"exact:1",hash,fields));
        when(inputs.read(any())).thenReturn(new WorkflowDelegationInputs.Input(91,7,family,"exact:1","instance",hash,fields));
        return new WorkflowBusinessDomainCommands.Command(91,family,"exact:1","instance","0",hash,fields,UUID.randomUUID(),claims);
    }
    private static String sha(String value){try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(Exception failure){throw new IllegalStateException(failure);}}
    private static <T>ObjectProvider<T> provider(T value){ObjectProvider<T> provider=mock(ObjectProvider.class);when(provider.getObject()).thenReturn(value);return provider;}
}
