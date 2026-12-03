package com.tiny.platform.boot.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.infrastructure.workflow.model.WorkflowBusinessRequestEntity;
import com.tiny.platform.infrastructure.workflow.repository.WorkflowBusinessRequestRepository;
import com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService;
import com.tiny.platform.infrastructure.workflow.pbac.WorkflowPublishedAssets;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.*;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.*;

/** Actual JPA prepared receipt, original durable proof, engine start and owned transaction rollback. */
class WorkflowPreparedStartMySqlIT extends WorkflowNativeDomainEngineEndMySqlIT {
    LocalContainerEntityManagerFactoryBean factory;TransactionTemplate preparedTransaction;WorkflowBusinessRequestService service;
    void preparationFixture()throws Exception {
        nativeFixture();
        String start=com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.family(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),"platform_config_change").orElseThrow().action(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands.Phase.START);
        grant(94,start,TRUE);
        var policies=new ArrayList<>(releases.readActive().policies());policies.add(policy("prepared-config-start",start,("workflow-business-request"),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"processKey")),new PolicyModel.Text("platform_config_change"))));
        releases.bootstrapIsolatedValidation(2,new PolicyRelease(3,policies,List.of()),"isolated-prepared-native-fixture");
        factory=new LocalContainerEntityManagerFactoryBean();factory.setDataSource(source);factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());factory.setManagedTypes(PersistenceManagedTypes.of(WorkflowBusinessRequestEntity.class.getName(),com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog.class.getName()));factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto","none"));factory.afterPropertiesSet();
        var emf=Objects.requireNonNull(factory.getObject());var manager=new JpaTransactionManager(emf);manager.setDataSource(source);preparedTransaction=new TransactionTemplate(manager);preparedTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var oldConfiguration=(org.camunda.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)((org.camunda.bpm.engine.impl.ProcessEngineImpl)engine).getProcessEngineConfiguration();var engineBeans=new HashMap<>(oldConfiguration.getBeans());engine.close();
        var configuration=new org.camunda.bpm.engine.spring.SpringTransactionsProcessEngineConfiguration();configuration.setProcessEngineName(database);configuration.setDataSource(source);configuration.setTransactionManager(manager);configuration.setDatabaseSchemaUpdate("false");configuration.setJobExecutorActivate(false);configuration.setMetricsEnabled(false);configuration.setDbMetricsReporterActivate(false);configuration.setHistory("full");configuration.setEnforceHistoryTimeToLive(false);configuration.setBeans(engineBeans);configuration.setProcessEnginePlugins(List.of(new com.tiny.platform.workflow.camunda7.pbac.WorkflowRepeatableReadTransactionPlugin(source,manager)));engine=configuration.buildProcessEngine();
        var entityManager=SharedEntityManagerCreator.createSharedEntityManager(emf);var repository=new JpaRepositoryFactory(entityManager).getRepository(WorkflowBusinessRequestRepository.class);
        service=new WorkflowBusinessRequestService(repository,new ObjectMapper(),com.tiny.platform.testsupport.OperationConfigurationFixture.load());service.setDelegationAuthority(authority);service.setPublishedAssets(new WorkflowPublishedAssets(source,new ObjectMapper()));
    }
    @AfterEach void closePreparedFactory(){if(factory!=null){try{if(engine!=null){engine.close();engine=null;}}finally{factory.destroy();}}}
    @Test void actualPreparedReceiptCommitsOnlyOriginalImmutableInputAndStartsExactEngineDefinition()throws Exception {
        preparationFixture();var auth=SecurityContextHolder.getContext().getAuthentication();
        var receipt=preparedTransaction.execute(tx->service.prepareSubmittedRequest("platform_config_change",null,nativeDefinition,fields("PREPARED-REAL-1"),auth));
        assertThat(jdbc.queryForObject("SELECT status FROM workflow_business_request WHERE submission_delegation_id=?",String.class,receipt.confirmationId())).isEqualTo("PREPARED");
        preparedTransaction.executeWithoutResult(tx->{var confirmed=service.consumePrepared("platform_config_change",null,nativeDefinition,Map.of("confirmationId",receipt.confirmationId()),auth);var process=engine.getRuntimeService().startProcessInstanceById(nativeDefinition,"pbac-request:"+confirmed.requestId(),confirmed.variables());service.attachProcessInstance(confirmed.requestId(),process.getId(),nativeDefinition,auth);});
        var row=jdbc.queryForMap("SELECT status,process_instance_id,payload_json FROM workflow_business_request WHERE submission_delegation_id=?",receipt.confirmationId());
        assertThat(row.get("status")).isEqualTo("SUBMITTED");assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(row.get("process_instance_id").toString()).processDefinitionId(nativeDefinition).count()).isEqualTo(1);
        assertThat(row.get("payload_json").toString()).contains("original prepared value");
        assertThatThrownBy(()->preparedTransaction.executeWithoutResult(tx->service.consumePrepared("platform_config_change",null,nativeDefinition,Map.of("confirmationId",receipt.confirmationId()),auth))).isInstanceOf(RuntimeException.class);
    }
    @Test void revokedOriginalStartSourceRejectsCommitAndKeepsPreparedRequest()throws Exception {
        preparationFixture();var auth=SecurityContextHolder.getContext().getAuthentication();var receipt=preparedTransaction.execute(tx->service.prepareSubmittedRequest("platform_config_change",null,nativeDefinition,fields("PREPARED-REAL-2"),auth));
        jdbc.update("UPDATE permission SET enabled=FALSE WHERE id=94");
        assertThatThrownBy(()->preparedTransaction.executeWithoutResult(tx->service.consumePrepared("platform_config_change",null,nativeDefinition,Map.of("confirmationId",receipt.confirmationId()),auth))).isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM workflow_business_request WHERE submission_delegation_id=?",String.class,receipt.confirmationId())).isEqualTo("PREPARED");
    }
    @Test void failedEngineStartTransactionRollsReceiptBackForRetryWithoutExtendingEvidence()throws Exception {
        preparationFixture();var auth=SecurityContextHolder.getContext().getAuthentication();var receipt=preparedTransaction.execute(tx->service.prepareSubmittedRequest("platform_config_change",null,nativeDefinition,fields("PREPARED-REAL-3"),auth));
        assertThatThrownBy(()->preparedTransaction.executeWithoutResult(tx->{var confirmed=service.consumePrepared("platform_config_change",null,nativeDefinition,Map.of("confirmationId",receipt.confirmationId()),auth);engine.getRuntimeService().startProcessInstanceById(nativeDefinition,"pbac-request:"+confirmed.requestId(),confirmed.variables());throw new IllegalStateException("commit failure");})).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM workflow_business_request WHERE submission_delegation_id=?",String.class,receipt.confirmationId())).isEqualTo("PREPARED");
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceBusinessKey("pbac-request:"+jdbc.queryForObject("SELECT id FROM workflow_business_request WHERE submission_delegation_id=?",Long.class,receipt.confirmationId())).count()).isZero();
    }
    private Map<String,Object> fields(String id){return Map.of("requestId",id,"requestTitle","Actual prepared request","requestReason","original prepared value","assetKey",WorkflowPublishedAssets.INPUT_LIMIT,"assetName","Prepared configuration","expectedRevision","0","assetVersion","1","assetPayload",Map.of("value",4096));}
}
