package com.tiny.platform.workflow.starter;
import java.util.Set;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.tiny.platform.workflow.api.ProcessEngineService;
import com.tiny.platform.workflow.core.BpmnValidationHelper;
import org.camunda.bpm.engine.HistoryService;
import org.camunda.bpm.engine.IdentityService;
import org.camunda.bpm.engine.ManagementService;
import org.camunda.bpm.engine.ProcessEngine;
import org.camunda.bpm.engine.RepositoryService;
import org.camunda.bpm.engine.RuntimeService;
import org.camunda.bpm.engine.TaskService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class WorkflowAutoConfigurationTest {

  private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
      .withConfiguration(AutoConfigurations.of(WorkflowAutoConfiguration.class))
      .withBean(ProcessEngine.class, () -> mock(ProcessEngine.class))
      .withBean(RepositoryService.class, () -> mock(RepositoryService.class))
      .withBean(RuntimeService.class, () -> mock(RuntimeService.class))
      .withBean(TaskService.class, () -> mock(TaskService.class))
      .withBean(HistoryService.class, () -> mock(HistoryService.class))
      .withBean(ManagementService.class, () -> mock(ManagementService.class))
      .withBean(IdentityService.class, () -> mock(IdentityService.class))
      .withBean(com.tiny.platform.infrastructure.runtime.version.RuntimeVersionStore.class,
          () -> mock(com.tiny.platform.infrastructure.runtime.version.RuntimeVersionStore.class))
      .withPropertyValues("tiny.pbac.stored-time-zone=UTC")
      .withBean(javax.sql.DataSource.class, () -> mock(javax.sql.DataSource.class))
      .withBean(org.springframework.transaction.PlatformTransactionManager.class, () -> mock(org.springframework.transaction.PlatformTransactionManager.class))
      .withBean(com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore.class,
          () -> mock(com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore.class))
      .withBean(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry.class,
          () -> ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("workflow-task.claim","workflow-task.complete","workflow-task.list","workflow-task.release")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()))
      .withBean(com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService.class,
          () -> mock(com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService.class))
      .withBean(tools.jackson.databind.ObjectMapper.class, tools.jackson.databind.ObjectMapper::new);

  @Test
  void configuresReusableWorkflowBeansForEmbeddedCamunda() {
    contextRunner.run(context -> {
      assertThat(context).hasSingleBean(BpmnValidationHelper.class);
      assertThat(context).hasSingleBean(ProcessEngineService.class);
      assertThat(context).hasSingleBean(com.tiny.platform.workflow.camunda7.pbac.WorkflowInstanceStateExecutor.class);
      assertThat(context).hasSingleBean(com.tiny.platform.workflow.camunda7.pbac.WorkflowInstanceQueryExecutor.class);
      assertThat(context).hasSingleBean(com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskClaimExecutor.class);
      assertThat(context).hasSingleBean(com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskReleaseExecutor.class);
      assertThat(context).hasSingleBean(com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskCompletionExecutor.class);
      assertThat(context).hasSingleBean(com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskQueryExecutor.class);
    });
  }

  @Test
  void backsOffWhenWorkflowIsDisabled() {
    contextRunner
        .withPropertyValues("camunda.bpm.enabled=false")
        .run(context -> {
          assertThat(context).doesNotHaveBean(BpmnValidationHelper.class);
          assertThat(context).doesNotHaveBean(ProcessEngineService.class);
          assertThat(context).doesNotHaveBean(com.tiny.platform.workflow.camunda7.pbac.WorkflowInstanceStateExecutor.class);
          assertThat(context).doesNotHaveBean(com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskClaimExecutor.class);
          assertThat(context).doesNotHaveBean(com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskReleaseExecutor.class);
          assertThat(context).doesNotHaveBean(com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskQueryExecutor.class);
        });
  }
  @Test
  void scanningEngineAdaptersDoesNotActivatePbacWithoutAutoConfiguration() {
    new ApplicationContextRunner().withUserConfiguration(AdapterScan.class)
        .withPropertyValues("camunda.bpm.enabled=false")
        .run(context -> {
          assertThat(context).hasNotFailed();
          assertThat(context).doesNotHaveBean(com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskClaimExecutor.class);
          assertThat(context).doesNotHaveBean(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry.Module.class);
        });
  }

  @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
  @org.springframework.context.annotation.ComponentScan(basePackageClasses = com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskPbacConfiguration.class)
  static class AdapterScan {}

}
