package com.tiny.platform.boot.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.workflow.api.*;
import com.tiny.platform.workflow.camunda7.pbac.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.assertj.core.api.Assertions.*;

/** Actual 186/388/399/413, actual Camunda and native predicates; no old authorization bridge. */
class NativeWorkflowCancellationMySqlIT extends NativeWorkflowPlatformAdmissionMySqlIT {
    static final String MANAGE=com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),KEY).orElseThrow().manage(com.tiny.platform.testsupport.OperationConfigurationFixture.load());
    org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean cancellationFactory;
    org.springframework.transaction.PlatformTransactionManager cancellationManager;
    org.springframework.context.annotation.AnnotationConfigApplicationContext cancellationAuditContext;
    com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService actualCancellationAudit;
    @org.springframework.context.annotation.Configuration(proxyBeanMethods=false)
    @org.springframework.transaction.annotation.EnableTransactionManagement static class CancellationAuditTransactions {}
    @org.junit.jupiter.api.AfterEach void closeCancellationFactory(){
        if(cancellationAuditContext!=null)cancellationAuditContext.close();
        if(cancellationFactory!=null){try{if(engine!=null){engine.close();engine=null;}}finally{cancellationFactory.destroy();}}
    }
    void cancellationFixture()throws Exception{
        // Hard target proof before any fixture-local destructive DDL: this database name was
        // generated in this instance's owning BeforeEach, never accepted from DB_NAME/input.
        String actualDatabase=jdbc.queryForObject("SELECT DATABASE()",String.class);
        if(database==null||!database.matches("tp_pbac_(?:[a-f0-9]{16}_)?[a-f0-9]{32}")
            ||!database.equals(actualDatabase)||jdbc.getDataSource()!=source||source.getUrl()==null
            ||!source.getUrl().split("\\?",2)[0].endsWith("/"+database))
            throw new IllegalStateException("Owned freshly-created disposable schema proof required before fixture DDL");
        System.out.println("VERIFIED DISPOSABLE FIXTURE TARGET: "+actualDatabase);
        // Execute the exact three native carrier CREATE statements from the owned production migration,
        // avoiding legacy resource backfill in this deliberately native fixture.
        String nativeCarriers;
        try(var migration=NativeWorkflowCancellationMySqlIT.class.getClassLoader().getResourceAsStream("db/changelog/125-split-resource-carrier-tables.yaml")){
            if(migration==null)throw new IllegalStateException("Actual native carrier migration resource missing");
            nativeCarriers=new String(migration.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        }
        var ddl=java.util.regex.Pattern.compile("(?s)CREATE TABLE IF NOT EXISTS `[^`]+`.*?ENGINE=InnoDB[^;]*;").matcher(nativeCarriers);
        int carrierTables=0;while(ddl.find()){jdbc.execute(ddl.group());carrierTables++;}
        if(carrierTables!=3)throw new IllegalStateException("Exact native carrier DDL drift");
        migrate("126-carrier-permission-requirement-tables.yaml");
        migrate("128-carrier-id-autoincrement-safe-migration.yaml");migrate("181-runtime-version-store.yaml");migrate("182-rename-runtime-version-signal.yaml");
        grant(90,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-instance.delete")).action()),TRUE);
        jdbc.update("DELETE FROM workflow_business_request WHERE id=91");
        for(String file:List.of("186-workflow-business-request.yaml","187-workflow-governance-asset.yaml","388-pbac-workflow-business-delegation.yaml","399-pbac-workflow-prepared-confirmation.yaml","413-pbac-workflow-cancellation.yaml"))migrate(file);
        jdbc.update("INSERT INTO workflow_business_request(id,scope_type,request_id,request_title,process_key,process_instance_id,process_definition_id,payload_json,status,submitted_subject_id,submitted_input_hash,submitted_input_keys) VALUES(91,'PLATFORM','native-cancel-91','Native cancel request',?,?,?,'{}','SUBMITTED',7,?,'[]')",KEY,instance,definition,java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        grant(91,MANAGE,TRUE);grant(92,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-task.complete")).action()),TRUE);
        var policies=new ArrayList<>(releases.readActive().policies());
        policies.add(policy("cancel-instance",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-instance.delete")).action()),("workflow-instance"),new PolicyModel.Constant(true)));
        policies.add(policy("cancel-business-manage",MANAGE,("workflow-business-request"),new PolicyModel.Constant(true)));
        policies.add(policy("cancel-task-complete",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("workflow-task.complete")).action()),("workflow-task"),new PolicyModel.Constant(true)));
        releases.bootstrapIsolatedValidation(1,new PolicyRelease(2,policies,List.of()),"isolated-native-cancellation-fixture");
        migrate("081-authorization-audit-log.yaml");
        cancellationFactory=new org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean();cancellationFactory.setDataSource(source);
        cancellationFactory.setJpaVendorAdapter(new org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter());
        cancellationFactory.setManagedTypes(org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes.of(
            com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog.class.getName(),
            com.tiny.platform.infrastructure.workflow.model.WorkflowBusinessRequestEntity.class.getName()));
        cancellationFactory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto","none"));cancellationFactory.afterPropertiesSet();
        var emf=Objects.requireNonNull(cancellationFactory.getObject());var manager=new org.springframework.orm.jpa.JpaTransactionManager(emf);manager.setDataSource(source);cancellationManager=manager;
        var old=(org.camunda.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)((org.camunda.bpm.engine.impl.ProcessEngineImpl)engine).getProcessEngineConfiguration();var beans=new HashMap<>(old.getBeans());engine.close();
        var configuration=new org.camunda.bpm.engine.spring.SpringTransactionsProcessEngineConfiguration();configuration.setProcessEngineName(database);configuration.setDataSource(source);configuration.setTransactionManager(manager);
        configuration.setDatabaseSchemaUpdate("false");configuration.setJobExecutorActivate(false);configuration.setHistory("full");configuration.setEnforceHistoryTimeToLive(false);configuration.setMetricsEnabled(false);configuration.setDbMetricsReporterActivate(false);configuration.setBeans(beans);configuration.setProcessEnginePlugins(List.of(new WorkflowRepeatableReadTransactionPlugin(source,manager)));engine=configuration.buildProcessEngine();
        var repository=new org.springframework.data.jpa.repository.support.JpaRepositoryFactory(org.springframework.orm.jpa.SharedEntityManagerCreator.createSharedEntityManager(emf)).getRepository(com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository.class);
        cancellationAuditContext=new org.springframework.context.annotation.AnnotationConfigApplicationContext();cancellationAuditContext.register(CancellationAuditTransactions.class);
        cancellationAuditContext.registerBean("transactionManager",org.springframework.transaction.PlatformTransactionManager.class,()->manager);
        cancellationAuditContext.registerBean(com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository.class,()->repository);
        cancellationAuditContext.registerBean(tools.jackson.databind.ObjectMapper.class,()->new tools.jackson.databind.ObjectMapper());
        cancellationAuditContext.registerBean(com.tiny.platform.infrastructure.auth.audit.service.DurableAuthorizationAuditWriter.class,()->entry->{throw new AssertionError("Mutation may not use independent decision writer");});
        cancellationAuditContext.registerBean(com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService.class);cancellationAuditContext.refresh();
        actualCancellationAudit=cancellationAuditContext.getBean(com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService.class);
        // Reuse actual realm/material generations and original held strong state in the 408 owner fixture.
        var original=OwnedNativeAuthenticationFixture.originalIssuer(jdbc,7L,null,clock,Set.of("FACTOR_PASSWORD","FACTOR_TOTP"),clock.instant().plusSeconds(300));
        VerifiedCredentialContext.bind(original);
        var auth=SecurityContextHolder.getContext().getAuthentication();SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(auth.getPrincipal(),null,
            com.tiny.platform.core.oauth.security.AuthenticationFactorAuthorities.recordVerifiedFactors(List.of(),original.originalFactors())));
    }
    WorkflowCancellationAudit cancellationAudit(){return actualCancellationAudit::logWorkflowCancellation;}
    WorkflowInstanceStateExecutor states(){return new WorkflowInstanceStateExecutor(source,cancellationManager,releases,
        new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),REGISTRY,clock,record->{},engine.getRuntimeService(),ZoneOffset.UTC,cancellationAudit(),new JdbcCredentialAuthenticationAcceptance(source,clock,ZoneOffset.UTC));}
    WorkflowCancellationCommand confirmation(WorkflowCancellationPreview preview){return new WorkflowCancellationCommand(UUID.randomUUID(),preview.definitionId(),preview.engineRevision(),preview.requestRevision(),preview.authorityStamp(),"Actual owned cancellation acceptance");}
    @Test void actualCancellationCommitsEngineRequestAuditAndReceiptAndReplaysUnderCurrentAuthority()throws Exception{
        cancellationFixture();var executor=states();var preview=executor.cancellationPreview(instance);var command=confirmation(preview);var receipt=executor.cancel(instance,command);
        assertThat(receipt.businessStatus()).isEqualTo("CANCELLED");assertThat(receipt.requestRevision()).isEqualTo("1");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(instance).count()).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM workflow_business_request WHERE id=91",String.class)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='workflow-cancellation'",Integer.class)).isEqualTo(1);
        assertThat(executor.cancel(instance,command)).isEqualTo(receipt);
        jdbc.update("UPDATE pbac_grant_condition SET condition_document=?,revision=revision+1 WHERE role_permission_id=90",FALSE);
        assertThatThrownBy(()->executor.cancel(instance,command)).isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_business_cancellation_receipt",Integer.class)).isEqualTo(1);
    }
    @Test void actualCancellationRejectsChangedSourceOrObjectBeforeEngineMutation()throws Exception{
        cancellationFixture();var executor=states();var preview=executor.cancellationPreview(instance);var command=confirmation(preview);
        jdbc.update("UPDATE workflow_business_request SET lock_version=lock_version+1 WHERE id=91");
        assertThatThrownBy(()->executor.cancel(instance,command)).isInstanceOf(RuntimeException.class);
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(instance).count()).isEqualTo(1);
        var fresh=confirmation(executor.cancellationPreview(instance));jdbc.update("UPDATE pbac_grant_condition SET condition_document=?,revision=revision+1 WHERE role_permission_id=91",FALSE);
        assertThatThrownBy(()->executor.cancel(instance,fresh)).isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_business_cancellation_receipt",Integer.class)).isZero();
    }
    @Test void actualCancellationAuditFailureRollsEngineAndRequestBackThenExactRetryCommits()throws Exception{
        cancellationFixture();var executor=states();var command=confirmation(executor.cancellationPreview(instance));jdbc.execute("CREATE TRIGGER reject_owned_cancellation_audit BEFORE INSERT ON authorization_audit_log FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='owned actual cancellation audit failure'");
        assertThatThrownBy(()->executor.cancel(instance,command)).isInstanceOf(RuntimeException.class);
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(instance).count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM workflow_business_request WHERE id=91",String.class)).isEqualTo("SUBMITTED");
        assertThat(jdbc.queryForObject("SELECT lock_version FROM workflow_business_request WHERE id=91",Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_business_cancellation_receipt",Integer.class)).isZero();
        jdbc.execute("DROP TRIGGER reject_owned_cancellation_audit");assertThat(executor.cancel(instance,command).businessStatus()).isEqualTo("CANCELLED");
    }
    @Test void actualApprovalRejectionUsesApproveWithoutDeleteOrManageAndCommitsRejectedReceipt()throws Exception{
        cancellationFixture();jdbc.update("DELETE FROM role_permission WHERE id IN(90,91)");new WorkflowTaskClaimExecutor(source,cancellationManager,releases,new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),REGISTRY,clock,record->{},engine.getTaskService()).claim(task);
        var executor=new WorkflowTaskCompletionExecutor(source,cancellationManager,releases,
            new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),REGISTRY,clock,record->{},engine.getTaskService(),states());
        executor.execute(task,command->{jdbc.update("UPDATE workflow_business_request SET status='REJECTED',lock_version=lock_version+1 WHERE id=91 AND status='SUBMITTED'");command.terminateInstance();return null;});
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(instance).count()).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM workflow_business_request WHERE id=91",String.class)).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT cause FROM workflow_business_cancellation_receipt",String.class)).isEqualTo("APPROVAL_REJECT");
        assertThat(jdbc.queryForObject("SELECT lock_version FROM workflow_business_request WHERE id=91",Long.class)).isEqualTo(2);
    }
    @Test void actualCancellationAuditBeanRefusesIndependentWrite()throws Exception{
        cancellationFixture();assertThatThrownBy(()->actualCancellationAudit.logWorkflowCancellation(7,"PLATFORM",null,UUID.randomUUID(),instance,"USER_CANCEL","{}"))
            .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log",Integer.class)).isZero();
    }

    @Test void actualOriginalCredentialRevocationRejectsCancellationWithoutAdoptingNewStrongState()throws Exception{
        cancellationFixture();var executor=states();var command=confirmation(executor.cancellationPreview(instance));
        jdbc.update("UPDATE user_token_security_state SET token_version=token_version+1 WHERE user_id=7");
        assertThatThrownBy(()->executor.cancel(instance,command)).isInstanceOf(RuntimeException.class);
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(instance).count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_business_cancellation_receipt",Integer.class)).isZero();
    }
    @Test void actualMissingOriginalSubmitterCannotBeReplacedByCurrentActor()throws Exception{
        cancellationFixture();jdbc.update("UPDATE workflow_business_request SET submitted_subject_id=NULL,submitted_input_hash=NULL,submitted_input_keys=NULL WHERE id=91");
        assertThatThrownBy(()->states().cancellationPreview(instance)).isInstanceOf(RuntimeException.class);
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(instance).count()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_business_cancellation_receipt",Integer.class)).isZero();
    }

    @Test void delegatedPhaseReadsCurrentBusinessFactsWithoutChangingImmutableBinding() throws Exception {
        cancellationFixture();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM api_endpoint e JOIN api_endpoint_permission_requirement r ON r.api_endpoint_id=e.id JOIN permission p ON p.id=r.permission_id WHERE e.tenant_id IS NULL AND e.resource_level='PLATFORM' AND e.uri='/process/instance/{instanceId}/cancellation-preview' AND e.method='GET' AND r.requirement_group=0 AND r.negated=0 AND p.permission_code='workflow:instance:delete'",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM runtime_version_signal WHERE version_domain='MENU_CONFIG' AND scope_type='PLATFORM' AND tenant_id IS NULL AND scope_id IS NULL AND reason='pbac-workflow-cancellation-preview'",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Integer.class)).isEqualTo(11);
        String hash=jdbc.queryForObject("SELECT submitted_input_hash FROM workflow_business_request WHERE id=91",String.class);
        var binding=new com.tiny.platform.identityaccess.application.port.DelegationAuthority.Binding(7,"PLATFORM",null,APPROVE,("workflow-business-request"),"91","0",hash);
        var resolver=new com.tiny.platform.infrastructure.workflow.pbac.WorkflowBusinessDelegationResourceResolver(source,com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var transaction=new org.springframework.transaction.support.TransactionTemplate(cancellationManager);
        transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        for(String status:List.of("SUBMITTED","APPROVED_IN_STEP","APPLYING")){
            jdbc.update("UPDATE workflow_business_request SET status=?,lock_version=lock_version+1 WHERE id=91",status);
            long revision=jdbc.queryForObject("SELECT lock_version FROM workflow_business_request WHERE id=91",Long.class);
            var resource=transaction.execute(ignored->resolver.resolve(binding,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT));
            assertThat(resource.revision()).isEqualTo("0");
            assertThat(resource.facts().get((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision")))).isEqualTo(new PolicyModel.Text(Long.toString(revision)));
            assertThat(resource.facts().get((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"status")))).isEqualTo(new PolicyModel.Text(status));
            assertThat(resource.facts().get((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"submittedSubjectId")))).isEqualTo(new PolicyModel.Text("7"));
        }
        jdbc.update("UPDATE workflow_business_request SET submitted_subject_id=NULL WHERE id=91");
        assertThatThrownBy(()->transaction.execute(ignored->resolver.resolve(binding,com.tiny.platform.identityaccess.application.port.DelegationAuthority.Stage.FINAL_COMMIT)))
            .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    @Test void actualJpaRejectionFlushesBeforeJdbcCancellationReceiptWithinSameTransaction() throws Exception {
        cancellationFixture();jdbc.update("DELETE FROM role_permission WHERE id IN(90,91)");
        new WorkflowTaskClaimExecutor(source,cancellationManager,releases,new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),REGISTRY,clock,record->{},engine.getTaskService()).claim(task);
        var requestRepository=new org.springframework.data.jpa.repository.support.JpaRepositoryFactory(org.springframework.orm.jpa.SharedEntityManagerCreator.createSharedEntityManager(cancellationFactory.getObject()))
            .getRepository(com.tiny.platform.infrastructure.workflow.repository.WorkflowBusinessRequestRepository.class);
        var business=new com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService(requestRepository,new tools.jackson.databind.ObjectMapper(),com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var executor=new WorkflowTaskCompletionExecutor(source,cancellationManager,releases,new JdbcTenantRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcPlatformRoleGrantFence(source,ZoneOffset.UTC,clock),new JdbcAuthorizationSourceProofReader(source,ZoneOffset.UTC),REGISTRY,clock,record->{},engine.getTaskService(),states());
        executor.execute(task,command->{business.rejectTask(command.context(),Map.of("decision","REJECT"),org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication());command.terminateInstance();return null;});
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(instance).count()).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM workflow_business_request WHERE id=91",String.class)).isEqualTo("REJECTED");
        assertThat(jdbc.queryForObject("SELECT lock_version FROM workflow_business_request WHERE id=91",Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT cause FROM workflow_business_cancellation_receipt",String.class)).isEqualTo("APPROVAL_REJECT");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='workflow-cancellation' AND actor_user_id=7",Integer.class)).isEqualTo(1);
    }

}
