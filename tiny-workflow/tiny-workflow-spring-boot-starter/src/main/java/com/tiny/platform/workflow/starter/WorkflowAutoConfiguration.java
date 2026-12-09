package com.tiny.platform.workflow.starter;

import com.tiny.platform.workflow.camunda7.CamundaProcessEngineService;
import com.tiny.platform.workflow.core.BpmnValidationHelper;
import org.camunda.bpm.engine.ProcessEngine;
import org.camunda.bpm.spring.boot.starter.CamundaBpmAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@org.springframework.context.annotation.Import({com.tiny.platform.workflow.camunda7.pbac.WorkflowTaskPbacConfiguration.class})
@AutoConfigureAfter(CamundaBpmAutoConfiguration.class)
@ConditionalOnClass(name = "org.camunda.bpm.engine.ProcessEngine")
@ConditionalOnBean(ProcessEngine.class)
@ConditionalOnProperty(prefix = "camunda.bpm", name = "enabled", havingValue = "true", matchIfMissing = true)
public class WorkflowAutoConfiguration {

  @Bean
  @ConditionalOnMissingBean
  BpmnValidationHelper bpmnValidationHelper() {
    return new BpmnValidationHelper();
  }

  @Bean
  @ConditionalOnMissingBean
  CamundaProcessEngineService camundaProcessEngineService() {
    return new CamundaProcessEngineService();
  }

  /** Collects the decision declarations published by process definitions; none is mandatory. */
  @Bean
  @ConditionalOnMissingBean
  com.tiny.platform.workflow.camunda7.WorkflowTaskDecisionResolver workflowTaskDecisionResolver(
      org.springframework.beans.factory.ObjectProvider<com.tiny.platform.workflow.api.WorkflowTaskDecisionSource> sources) {
    return new com.tiny.platform.workflow.camunda7.WorkflowTaskDecisionResolver(sources.orderedStream().toList());
  }

  /**
   * Collects the per-process skeleton declarations. Shared by the deployment validation chain
   * and the runtime PBAC trust root, so both sides always enforce the same invariants.
   */
  @Bean
  @ConditionalOnMissingBean
  com.tiny.platform.workflow.api.WorkflowModelInvariantResolver workflowModelInvariantResolver(
      org.springframework.beans.factory.ObjectProvider<com.tiny.platform.workflow.api.WorkflowModelInvariantSource> sources) {
    return new com.tiny.platform.workflow.api.WorkflowModelInvariantResolver(sources.orderedStream().toList());
  }

}
