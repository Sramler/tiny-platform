package com.tiny.platform.infrastructure.workflow.service;

import com.tiny.platform.infrastructure.auth.role.repository.RoleRepository;
import com.tiny.platform.infrastructure.workflow.model.ProcessModelScopeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProcessModelBusinessValidationServiceTest {

    private static final String BUSINESS_BPMN = """
        <?xml version="1.0" encoding="UTF-8"?>
        <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                          xmlns:camunda="http://camunda.org/schema/1.0/bpmn">
          <bpmn:process id="platform_tenant_onboarding" name="租户开通审批" isExecutable="true">
            <bpmn:extensionElements>
              <camunda:properties>
                <camunda:property name="tp:businessModule" value="platform.tenant.lifecycle"/>
                <camunda:property name="tp:roleCodes" value="ROLE_PLATFORM_PRODUCT,ROLE_PLATFORM_ADMIN"/>
              </camunda:properties>
            </bpmn:extensionElements>
            <bpmn:startEvent id="StartEvent_1"/>
            <bpmn:userTask id="Task_Review" name="资料审核"
                           camunda:candidateGroups="PLATFORM_PRODUCT"
                           camunda:formKey="forms/platform/tenant-onboarding-review"/>
            <bpmn:serviceTask id="Task_Provisioning" name="初始化租户"
                              camunda:delegateExpression="${platformTenantProvisioningConnector}"/>
            <bpmn:endEvent id="EndEvent_1"/>
          </bpmn:process>
        </bpmn:definitions>
        """;

    @Mock
    private RoleRepository roleRepository;

    private ProcessModelBusinessValidationService service;

    @BeforeEach
    void setUp() {
        service = new ProcessModelBusinessValidationService(roleRepository);
    }

    @Test
    void validate_whenBusinessReferencesExist_passesWithRegistryWarnings() {
        when(roleRepository.findEnabledRoleCodesByTenantIdAndCodes(isNull(), anyList()))
            .thenAnswer(invocation -> invocation.getArgument(1));

        ProcessModelBusinessValidationService.BusinessValidationResult result =
            service.validate(BUSINESS_BPMN, ProcessModelScopeType.PLATFORM, null);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
        assertThat(result.warnings()).contains(
            "表单注册中心尚未接入当前校验链，本次仅校验 formKey 非空与格式",
            "连接器注册中心尚未接入当前校验链，本次仅校验 delegateExpression 格式"
        );
    }

    @Test
    void validate_whenRoleMissing_returnsBusinessErrors() {
        when(roleRepository.findEnabledRoleCodesByTenantIdAndCodes(isNull(), anyList()))
            .thenReturn(List.of("ROLE_PLATFORM_ADMIN"));

        ProcessModelBusinessValidationService.BusinessValidationResult result =
            service.validate(BUSINESS_BPMN, ProcessModelScopeType.PLATFORM, null);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors())
            .contains("角色不存在、未启用或不属于当前 scope: ROLE_PLATFORM_PRODUCT");
    }

    @Test
    void validate_whenCandidateGroupNotDeclaredInTpRoleCodes_returnsError() {
        when(roleRepository.findEnabledRoleCodesByTenantIdAndCodes(isNull(), anyList()))
            .thenAnswer(invocation -> invocation.getArgument(1));
        String xml = BUSINESS_BPMN.replace("ROLE_PLATFORM_PRODUCT,ROLE_PLATFORM_ADMIN", "ROLE_PLATFORM_ADMIN");

        ProcessModelBusinessValidationService.BusinessValidationResult result =
            service.validate(xml, ProcessModelScopeType.PLATFORM, null);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors())
            .contains("用户任务 资料审核(Task_Review) 的候选组 PLATFORM_PRODUCT 未包含在 tp:roleCodes 中");
    }

    @Test
    void validate_withoutBusinessMetadataOnlyChecksStructure() {
        String xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL">
              <bpmn:process id="legacy_process" name="Legacy Process" isExecutable="true">
                <bpmn:userTask id="Task_1" name="人工处理"/>
              </bpmn:process>
            </bpmn:definitions>
            """;

        ProcessModelBusinessValidationService.BusinessValidationResult result =
            service.validate(xml, ProcessModelScopeType.TENANT, 9L);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
        assertThat(result.warnings()).contains("流程未声明 tp:* 业务元数据，当前仅完成 BPMN 结构校验与节点基础检查");
    }

    @Test
    void rejectsEmbeddedPermissionExpressions() {
        when(roleRepository.findEnabledRoleCodesByTenantIdAndCodes(isNull(), anyList()))
            .thenAnswer(invocation -> invocation.getArgument(1));
        for (String key : List.of("tp:startPermission","tp:approvePermission","tp:managePermission")) {
            String xml=BUSINESS_BPMN.replace("<camunda:properties>","<camunda:properties><camunda:property name=\""+key+"\" value=\"workflow:*\"/>");
            assertThat(service.validate(xml,ProcessModelScopeType.PLATFORM,null).errors())
                .contains("BPMN 不再承载权限表达式，请迁移到 PBAC 策略: "+key);
        }
    }

    private static final String ASSIGNEE_TASK =
        "<bpmn:userTask id=\"review\" name=\"审核\" camunda:assignee=\"3513\" camunda:formKey=\"forms/document/review\"/>";

    private static String documentBpmn(String startEventAttributes, String userTaskXml) {
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <bpmn:definitions xmlns:bpmn="http://www.omg.org/spec/BPMN/20100524/MODEL"
                              xmlns:camunda="http://camunda.org/schema/1.0/bpmn">
              <bpmn:process id="document_approval" name="单据审批" isExecutable="true">
                <bpmn:startEvent id="opened" %s/>
                %s
                <bpmn:endEvent id="approved"/>
              </bpmn:process>
            </bpmn:definitions>
            """.formatted(startEventAttributes, userTaskXml);
    }

    @Test
    void validate_whenAssigneeDeclared_doesNotRequireCandidateGroup() {
        var result = service.validate(documentBpmn("", ASSIGNEE_TASK), ProcessModelScopeType.PLATFORM, null);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
        assertThat(result.warnings()).doesNotContain("用户任务 审核(review) 未配置候选组");
    }

    @Test
    void validate_whenCandidateUsersDeclared_returnsExplicitError() {
        String xml = documentBpmn("", "<bpmn:userTask id=\"review\" name=\"审核\" "
            + "camunda:candidateUsers=\"3513, 3514\" camunda:formKey=\"forms/document/review\"/>");

        var result = service.validate(xml, ProcessModelScopeType.PLATFORM, null);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).contains("用户任务 审核(review) 声明了 camunda:candidateUsers，"
            + "第一版不支持，请改用 camunda:assignee 或 camunda:candidateGroups");
    }

    @Test
    void validate_whenAssigneeAndHumanPerformerCoexist_returnsEngineConstraintError() {
        String xml = documentBpmn("", """
            <bpmn:userTask id="review" name="审核" camunda:assignee="3513" camunda:formKey="forms/document/review">
              <bpmn:humanPerformer/>
            </bpmn:userTask>
            """);

        var result = service.validate(xml, ProcessModelScopeType.PLATFORM, null);

        assertThat(result.errors()).contains("用户任务 审核(review) 同时声明 camunda:assignee "
            + "与 humanPerformer（Camunda 引擎禁止）");
    }

    @Test
    void validate_whenAssigneeAndCandidateGroupsCoexist_returnsWarningNotError() {
        String xml = documentBpmn("", "<bpmn:userTask id=\"review\" name=\"审核\" "
            + "camunda:assignee=\"3513\" camunda:candidateGroups=\"PLATFORM_ADMIN\" "
            + "camunda:formKey=\"forms/document/review\"/>");
        when(roleRepository.findEnabledRoleCodesByTenantIdAndCodes(isNull(), anyList()))
            .thenAnswer(invocation -> invocation.getArgument(1));

        var result = service.validate(xml, ProcessModelScopeType.PLATFORM, null);

        assertThat(result.valid()).isTrue();
        assertThat(result.warnings()).anySatisfy(warning ->
            assertThat(warning).contains("候选组将被遮蔽"));
    }

    @Test
    void validate_whenAssigneeReferencesInitiator_returnsAntiSelfReviewError() {
        String xml = documentBpmn("camunda:initiator=\"starter\"",
            "<bpmn:userTask id=\"review\" name=\"审核\" camunda:assignee=\"${starter}\" "
                + "camunda:formKey=\"forms/document/review\"/>");

        var result = service.validate(xml, ProcessModelScopeType.PLATFORM, null);

        assertThat(result.errors()).anySatisfy(error ->
            assertThat(error).contains("引用了流程发起人", "违反防自审约束"));
    }

    @Test
    void validate_whenExpressionAssigneeIsNotInitiator_passes() {
        String xml = documentBpmn("camunda:initiator=\"starter\"",
            "<bpmn:userTask id=\"review\" name=\"审核\" "
                + "camunda:assignee=\"${approvalResolver.findReviewer(document)}\" "
                + "camunda:formKey=\"forms/document/review\"/>");

        var result = service.validate(xml, ProcessModelScopeType.PLATFORM, null);

        assertThat(result.errors()).isEmpty();
    }

    @Test
    void validate_whenPlatformRoleRefExists_resolvesById() {
        String xml = documentBpmn("", "<bpmn:userTask id=\"review\" name=\"审核\" "
            + "camunda:candidateGroups=\"platform-role:4091\" camunda:formKey=\"forms/document/review\"/>");
        when(roleRepository.findEnabledRoleIdsByTenantIdAndIds(isNull(), anyList()))
            .thenReturn(List.of("4091"));

        var result = service.validate(xml, ProcessModelScopeType.PLATFORM, null);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
        assertThat(result.errors()).doesNotContain("角色不存在、未启用或不属于当前 scope: ROLE_PLATFORM-ROLE:4091");
    }

    @Test
    void validate_whenPlatformRoleRefMissing_returnsRoleError() {
        String xml = documentBpmn("", "<bpmn:userTask id=\"review\" name=\"审核\" "
            + "camunda:candidateGroups=\"platform-role:4091\" camunda:formKey=\"forms/document/review\"/>");
        when(roleRepository.findEnabledRoleIdsByTenantIdAndIds(isNull(), anyList()))
            .thenReturn(List.of());

        var result = service.validate(xml, ProcessModelScopeType.PLATFORM, null);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors())
            .contains("平台角色不存在、未启用或不属于当前 scope: platform-role:4091");
    }
}
