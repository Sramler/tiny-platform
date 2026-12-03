package com.tiny.platform.boot.pbac;

import com.tiny.platform.workflow.camunda7.pbac.WorkflowRepeatableReadTransactionPlugin;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.camunda.bpm.engine.ProcessEngine;
import org.camunda.bpm.engine.delegate.JavaDelegate;
import org.camunda.bpm.engine.spring.SpringTransactionsProcessEngineConfiguration;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import static org.assertj.core.api.Assertions.*;

/** Real Camunda persisted async job, engine/domain same transaction and failed-job rollback. */
class WorkflowAsyncTransactionMySqlIT {
    JdbcTemplate admin,jdbc;String database;DriverManagerDataSource source;ProcessEngine engine;
    final AtomicBoolean fail=new AtomicBoolean();final List<Integer> levels=Collections.synchronizedList(new ArrayList<>());
    @BeforeEach void setup() {
        String password=System.getenv("DB_PASSWORD");if(password==null||password.isBlank())throw new IllegalStateException("DB_PASSWORD required");
        String prefix=env("PBAC_TEST_DATABASE_PREFIX","tp_pbac_");if(!prefix.matches("tp_pbac_(?:[a-f0-9]{16}_)?"))throw new IllegalArgumentException("Isolated test namespace required");
        String base="jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/";
        String options="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC&connectTimeout=5000&socketTimeout=30000&nullDatabaseMeansCurrent=true&sessionVariables=transaction_isolation='READ-COMMITTED'";
        admin=new JdbcTemplate(new DriverManagerDataSource(base+options,env("DB_USER","root"),password));database=prefix+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE DATABASE `"+database+"`");
        source=new DriverManagerDataSource(base+database+options,env("DB_USER","root"),password);jdbc=new JdbcTemplate(source);jdbc.execute("CREATE TABLE workflow_native_async_probe(instance_id VARCHAR(64) PRIMARY KEY)");
        JavaDelegate delegate=execution->{
            if(!TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                ||!Integer.valueOf(TransactionDefinition.ISOLATION_REPEATABLE_READ).equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()))
                throw new IllegalStateException("Native final command requires explicit owned writable RR transaction");
            levels.add(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel());jdbc.update("INSERT INTO workflow_native_async_probe VALUES(?)",execution.getProcessInstanceId());
            if(fail.get())throw new IllegalStateException("native domain denied before commit");
        };
        var configuration=new SpringTransactionsProcessEngineConfiguration();configuration.setProcessEngineName(database);configuration.setDataSource(source);
        configuration.setTransactionManager(new DataSourceTransactionManager(source));configuration.setDatabaseSchemaUpdate("true");configuration.setJobExecutorActivate(false);
        configuration.setMetricsEnabled(false);configuration.setDbMetricsReporterActivate(false);configuration.setHistory("full");configuration.setEnforceHistoryTimeToLive(false);
        configuration.setBeans(Map.of("pbacNativeAsyncProbe",delegate));configuration.setProcessEnginePlugins(List.of(new WorkflowRepeatableReadTransactionPlugin(source,configuration.getTransactionManager())));engine=configuration.buildProcessEngine();
        engine.getRepositoryService().createDeployment().addString("pbac-native-async.bpmn","""
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" xmlns:camunda="http://camunda.org/schema/1.0/bpmn" targetNamespace="pbac-test">
              <process id="pbac_native_async" isExecutable="true">
                <startEvent id="start"/><sequenceFlow id="toNative" sourceRef="start" targetRef="native"/>
                <serviceTask id="native" camunda:asyncBefore="true" camunda:delegateExpression="${pbacNativeAsyncProbe}"/>
                <sequenceFlow id="toEnd" sourceRef="native" targetRef="end"/><endEvent id="end"/>
              </process>
            </definitions>
            """).deploy();
    }
    @AfterEach void cleanup(){try{if(engine!=null)engine.close();}finally{if(admin!=null&&database!=null)admin.execute("DROP DATABASE IF EXISTS `"+database+"`");}}
    @Test void nativeAsyncJobReceivesExplicitRepeatableReadAndCommitsWithEngine() {
        String instance=engine.getRuntimeService().startProcessInstanceByKey("pbac_native_async").getId();var job=engine.getManagementService().createJobQuery().processInstanceId(instance).singleResult();
        assertThat(job).isNotNull();assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_native_async_probe",Integer.class)).isZero();
        CompletableFuture.runAsync(()->engine.getManagementService().executeJob(job.getId())).join();
        assertThat(levels).containsExactly(TransactionDefinition.ISOLATION_REPEATABLE_READ);assertThat(jdbc.queryForObject("SELECT instance_id FROM workflow_native_async_probe",String.class)).isEqualTo(instance);
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(instance).count()).isZero();assertThat(engine.getManagementService().createJobQuery().processInstanceId(instance).count()).isZero();
    }
    @Test void nativeFailureRollsBackEngineAndDomainAndFreshJobRetryCommitsOnce() {
        String instance=engine.getRuntimeService().startProcessInstanceByKey("pbac_native_async").getId();String job=engine.getManagementService().createJobQuery().processInstanceId(instance).singleResult().getId();fail.set(true);
        assertThatThrownBy(()->CompletableFuture.runAsync(()->engine.getManagementService().executeJob(job)).join()).isInstanceOf(java.util.concurrent.CompletionException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_native_async_probe",Integer.class)).isZero();assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(instance).count()).isEqualTo(1);
        fail.set(false);CompletableFuture.runAsync(()->engine.getManagementService().executeJob(job)).join();
        assertThat(levels).containsExactly(TransactionDefinition.ISOLATION_REPEATABLE_READ,TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM workflow_native_async_probe",Integer.class)).isEqualTo(1);assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(instance).count()).isZero();
    }
    private static String env(String key,String fallback){String value=System.getenv(key);return value==null||value.isBlank()?fallback:value;}
}
