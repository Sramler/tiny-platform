package com.tiny.platform.boot.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.core.oauth.security.TokenSecurityStateService;
import com.tiny.platform.core.oauth.security.pbac.*;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.workflow.pbac.*;
import com.tiny.platform.workflow.api.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.*;
import org.camunda.bpm.engine.delegate.JavaDelegate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Native domain mutation immediately followed by actual engine end under the production durable authority. */
class WorkflowNativeDomainEngineEndMySqlIT extends NativeWorkflowPlatformAdmissionMySqlIT {
    static final String FAMILY="platform_config_change";
    static final String APPROVAL=com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),FAMILY).orElseThrow().approve(com.tiny.platform.testsupport.OperationConfigurationFixture.load());
    final AtomicBoolean failAudit=new AtomicBoolean();
    final AtomicReference<WorkflowBusinessDomainCommands.Command> submitted=new AtomicReference<>();
    DelegatedWorkflowAssetAdapter adapter;DelegationAuthority authority;
    String nativeInstance,nativeDefinition,nativeJob;
    List<DelegationAuthority.Binding> claims;
    void nativeFixture()throws Exception{
        // Actual base 186/388/399 schema is retained; never drop an already-migrated table.
        jdbc.update("DELETE FROM workflow_business_request WHERE id=91");
        for(String file:List.of("187-workflow-governance-asset.yaml","388-pbac-workflow-business-delegation.yaml","399-pbac-workflow-prepared-confirmation.yaml","183-user-token-security-state.yaml","389-pbac-workload-principal.yaml","394-pbac-schedule-consent.yaml","519-workload-independent-source.yaml","520-workload-source-governance.yaml"))migrate(file);
        grant(90,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-asset.configuration.publish")).action()),TRUE);grant(91,APPROVAL,TRUE);
        var policies=new ArrayList<>(releases.readActive().policies());
        policies.add(policy("native-config",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-asset.configuration.publish")).action()),("workflow-governance-publication"),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"delegatedWorkflowFamily")),new PolicyModel.Text(FAMILY))));
        policies.add(policy("native-config-approval",APPROVAL,("workflow-business-request"),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processKey")),new PolicyModel.Text(FAMILY))));
        releases.bootstrapIsolatedValidation(1,new PolicyRelease(2,policies,List.of()),"isolated-native-domain-fixture");
        String secret="owned-native-camunda-engine-secret-32-bytes";
        jdbc.update("INSERT INTO pbac_workload_principal(principal_id,credential_digest,enabled,revision,expires_at) VALUES('camunda-engine',?,TRUE,0,'2099-01-01')",hash(secret));
        WorkloadSourceFixture.install(jdbc,"camunda-engine",hash(secret),Map.of(
            REGISTRY.requireExecutionPoints(Set.of("workflow-asset.configuration.publish")).action(),"workflow-governance-publication",
            APPROVAL,"workflow-business-request"),clock.instant().minusSeconds(1),clock.instant().plusSeconds(3600));
        var mapper=new ObjectMapper();var inputs=new JdbcWorkflowDelegationInputs(source,mapper);
        var delegated=new AtomicReference<DelegationAuthority>();
        var audit=mock(AuthorizationAuditService.class);
        jdbc.execute("CREATE TABLE native_workflow_mutation_audit(actor_id BIGINT,action_code VARCHAR(128),detail TEXT)");
        when(audit.logDelegatedWorkflowMutation(anyLong(),eq("workflow-asset"),anyString(),anyString())).thenAnswer(call->{
            if(failAudit.get())throw new IllegalStateException("Actual native mutation audit unavailable");
            jdbc.update("INSERT INTO native_workflow_mutation_audit VALUES(?,?,?)",call.getArgument(0),call.getArgument(2),call.getArgument(3));return null;
        });
        ObjectProvider<WorkflowAssetPayloadValidator> validators=mock(ObjectProvider.class);when(validators.orderedStream()).thenAnswer(call->java.util.stream.Stream.empty());
        adapter=new DelegatedWorkflowAssetAdapter(source,mapper,provider(delegated),provider(inputs),validators,audit,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var current=new JdbcDelegationCurrentAuthority(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,new JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),new TokenSecurityStateService(new NamedParameterJdbcTemplate(source)),releases,REGISTRY,
            List.of(adapter,new WorkflowBusinessDelegationResourceResolver(source,com.tiny.platform.testsupport.OperationConfigurationFixture.load())),new WorkloadCredentialAuthenticator(Map.of("camunda-engine",secret)),mapper,clock,ZoneOffset.UTC,records->{});
        authority=new JdbcDelegationAuthority(source,current,clock,ZoneOffset.UTC);delegated.set(authority);
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(authentication.getPrincipal(),null,List.of(FactorGrantedAuthority.withAuthority("FACTOR_PASSWORD").issuedAt(clock.instant()).build(),FactorGrantedAuthority.withAuthority("FACTOR_TOTP").issuedAt(clock.instant()).build())));
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();
        var original=OwnedNativeAuthenticationFixture.originalIssuer(jdbc,7L,null,clock,Set.of("FACTOR_PASSWORD","FACTOR_TOTP"),clock.instant().plusSeconds(300));
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.bind(original);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(authentication.getPrincipal(),null,com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),original.originalFactors())));
        JavaDelegate nativeCommand=execution->{
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            var command=submitted.get();assertThat(command.instanceId()).isEqualTo(execution.getProcessInstanceId());
            adapter.execute(command);
            jdbc.update("UPDATE workflow_business_request SET status='APPLIED' WHERE id=92");
        };
        ((org.camunda.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)((org.camunda.bpm.engine.impl.ProcessEngineImpl)engine).getProcessEngineConfiguration()).getBeans().put("nativeDomainFinalCommit",nativeCommand);
        engine.getRepositoryService().createDeployment().addString("native-final-domain.bpmn","""
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:camunda="http://camunda.org/schema/1.0/bpmn" targetNamespace="native-pbac">
              <process id="platform_config_change" isExecutable="true"><startEvent id="start"/><sequenceFlow id="s1" sourceRef="start" targetRef="native"/>
                <serviceTask id="native" camunda:asyncBefore="true" camunda:delegateExpression="${nativeDomainFinalCommit}"/>
                <sequenceFlow id="s2" sourceRef="native" targetRef="end"/><endEvent id="end"/>
              </process>
            </definitions>
            """).deploy();
        nativeDefinition=engine.getRepositoryService().createProcessDefinitionQuery().processDefinitionKey(FAMILY).withoutTenantId().singleResult().getId();
        nativeInstance=engine.getRuntimeService().startProcessInstanceById(nativeDefinition,"pbac-request:92").getId();nativeJob=engine.getManagementService().createJobQuery().processInstanceId(nativeInstance).singleResult().getId();
        var fields=WorkflowBusinessInput.submitted(Map.<String,Object>of("assetKey",WorkflowPublishedAssets.INPUT_LIMIT,"assetName","Native final configuration","expectedRevision","0","assetVersion","1","assetPayload",Map.of("value",4096)));String digest=hash(mapper.writeValueAsString(fields));
        jdbc.update("INSERT INTO workflow_business_request(id,scope_type,request_id,request_title,process_key,process_instance_id,process_definition_id,payload_json,status,submitted_subject_id,submitted_input_hash,submitted_input_keys) VALUES(92,'PLATFORM','native-final-92','Native final request',?,?,?,?, 'SUBMITTED',7,?,?)",FAMILY,nativeInstance,nativeDefinition,mapper.writeValueAsString(fields),digest,mapper.writeValueAsString(fields.keySet()));
        var transaction=transaction();transaction.executeWithoutResult(tx->{
            var nativeClaims=adapter.bindings(new WorkflowBusinessDomainCommands.Submission(7,"PLATFORM",null,92,FAMILY,nativeDefinition,digest,fields));
            var complete=new ArrayList<>(nativeClaims);complete.add(new DelegationAuthority.Binding(7,"PLATFORM",null,APPROVAL,("workflow-business-request"),"92","0",digest));claims=List.copyOf(complete);
            var delegation=authority.capture(claims,UUID.randomUUID(),"camunda-engine");submitted.set(new WorkflowBusinessDomainCommands.Command(92,FAMILY,nativeDefinition,nativeInstance,"0",digest,fields,delegation.id(),claims));
        });
    }
    @Test void actualFinalDomainCommitSurvivesNativeEngineEndWithoutHistoricalFallback()throws Exception{
        nativeFixture();CompletableFuture.runAsync(()->engine.getManagementService().executeJob(nativeJob)).join();
        assertCommitted();assertThat(jdbc.queryForObject("SELECT status FROM workflow_business_request WHERE id=92",String.class)).isEqualTo("APPLIED");
        // A later attempted delegate revalidation cannot borrow the disappeared engine instance or a history record.
        assertThatThrownBy(()->transaction().execute(tx->authority.revalidate(submitted.get().delegationId(),claims,"camunda-engine",DelegationAuthority.Stage.FINAL_COMMIT))).isInstanceOf(RuntimeException.class);
    }
    @Test void nativeAuditFailureRollsBackEngineEndAndPublicationAndFreshJobRetryCommits()throws Exception{
        nativeFixture();failAudit.set(true);assertThatThrownBy(()->CompletableFuture.runAsync(()->engine.getManagementService().executeJob(nativeJob)).join()).isInstanceOf(java.util.concurrent.CompletionException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_governance_asset",Integer.class)).isZero();assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM native_workflow_mutation_audit",Integer.class)).isZero();assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(nativeInstance).count()).isEqualTo(1);
        failAudit.set(false);CompletableFuture.runAsync(()->engine.getManagementService().executeJob(nativeJob)).join();assertCommitted();
    }
    @Test void revokedWorkloadSourceCannotBeRestoredByNewSourceAtEngineCommit()throws Exception{
        nativeFixture();
        String original=jdbc.queryForObject("SELECT current_source_id FROM pbac_workload_source_head WHERE principal_id='camunda-engine'",String.class);
        WorkloadSourceFixture.revoke(jdbc,original,clock.instant());
        WorkloadSourceFixture.install(jdbc,"camunda-engine",hash("owned-native-camunda-engine-secret-32-bytes"),Map.of(
            REGISTRY.requireExecutionPoints(Set.of("workflow-asset.configuration.publish")).action(),"workflow-governance-publication",
            APPROVAL,"workflow-business-request"),clock.instant().minusSeconds(1),clock.instant().plusSeconds(3600));
        assertThatThrownBy(()->CompletableFuture.runAsync(()->engine.getManagementService().executeJob(nativeJob)).join()).isInstanceOf(java.util.concurrent.CompletionException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_governance_asset",Integer.class)).isZero();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(nativeInstance).count()).isEqualTo(1);
    }
    @Test void originalUserSourceRemainsMandatoryAtEngineCommit()throws Exception{
        nativeFixture();jdbc.update("UPDATE pbac_grant_condition SET condition_document=?,revision=revision+1 WHERE role_permission_id=90",FALSE);
        assertThatThrownBy(()->CompletableFuture.runAsync(()->engine.getManagementService().executeJob(nativeJob)).join()).isInstanceOf(java.util.concurrent.CompletionException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_governance_asset",Integer.class)).isZero();
    }
    @Test void persistedPayloadTamperingCannotReuseImmutableDelegationHash()throws Exception{
        nativeFixture();var mapper=new ObjectMapper();var changed=new LinkedHashMap<>(submitted.get().submittedInput());changed.put("assetPayload",Map.of("value",8192));
        jdbc.update("UPDATE workflow_business_request SET payload_json=? WHERE id=92",mapper.writeValueAsString(changed));
        assertThatThrownBy(()->CompletableFuture.runAsync(()->engine.getManagementService().executeJob(nativeJob)).join()).isInstanceOf(java.util.concurrent.CompletionException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_governance_asset",Integer.class)).isZero();assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(nativeInstance).count()).isEqualTo(1);
    }
    void assertCommitted(){assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(nativeInstance).count()).isZero();assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_governance_asset",Integer.class)).isEqualTo(1);assertThat(jdbc.queryForObject("SELECT actor_id FROM native_workflow_mutation_audit",Long.class)).isEqualTo(7);transaction().executeWithoutResult(tx->assertThat(new WorkflowPublishedAssets(source,new ObjectMapper()).submittedInputLimit()).isEqualTo(4096));}
    TransactionTemplate transaction(){var tx=new TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);return tx;}
    static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    static <T>ObjectProvider<T> provider(T value){ObjectProvider<T> provider=mock(ObjectProvider.class);when(provider.getObject()).thenReturn(value);return provider;}
    static <T>ObjectProvider<T> provider(AtomicReference<T> value){ObjectProvider<T> provider=mock(ObjectProvider.class);when(provider.getObject()).thenAnswer(call->value.get());return provider;}
}
