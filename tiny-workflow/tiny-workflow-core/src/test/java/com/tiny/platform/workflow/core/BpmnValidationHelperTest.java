package com.tiny.platform.workflow.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class BpmnValidationHelperTest {

  private static final String BPMN_XML = """
      <?xml version="1.0" encoding="UTF-8"?>
      <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
          xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
          targetNamespace="https://tiny.example/workflow">
        <bpmn:process id="approval" isExecutable="true">
          <bpmn:startEvent id="start" />
        </bpmn:process>
      </bpmn:definitions>
      """;

  private final BpmnValidationHelper helper = new BpmnValidationHelper();

  @Test
  void normalizesMissingHistoryTimeToLive() {
    String normalized = helper.fixBpmnValidationErrors(BPMN_XML);

    assertTrue(normalized.contains("camunda:historyTimeToLive=\"30\""));
    assertTrue(helper.validateBpmnXml(normalized).isValid());
  }

  @Test
  void rejectsLegacyEmbeddedPermissionExpressions() {
    for(String key:java.util.List.of("tp:startPermission","tp:approvePermission","tp:managePermission")) {
      String xml=BPMN_XML.replace("<bpmn:startEvent", "<bpmn:extensionElements><camunda:properties><camunda:property name=\""+key+"\" value=\"system:*\"/></camunda:properties></bpmn:extensionElements><bpmn:startEvent");
      org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,()->helper.fixBpmnValidationErrors(xml));
    }
  }

  @Test
  void reportsMalformedXmlWithoutThrowingFromValidation() {
    BpmnValidationHelper.BpmnValidationResult result = helper.validateBpmnXml("<broken>");

    assertFalse(result.isValid());
    assertTrue(result.getMessage().contains("BPMN XML 解析失败"));
  }
}
