package com.tiny.platform.application.oauth.workflow;

import com.tiny.platform.workflow.api.ProcessEngineService;
import com.tiny.platform.workflow.api.WorkflowTaskContext;
import com.tiny.platform.workflow.api.WorkflowContentOperations;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import com.tiny.platform.infrastructure.workflow.service.PlatformWorkflowBusinessDataValidationService;
import com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;

import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;

/**
 * ProcessController 单元测试：部署、列表、删除等端点委托给 ProcessEngineService，
 * 验证 200/400 及租户上下文传递。
 */
class ProcessControllerTest {

    private ProcessEngineService processEngineService;
    private WorkflowContentOperations contentOperations;
    private PlatformWorkflowBusinessDataValidationService platformWorkflowBusinessDataValidationService;
    private WorkflowBusinessRequestService workflowBusinessRequestService;
    private ProcessController controller;
    private com.tiny.platform.workflow.api.WorkflowTaskCompletion completion;

    @BeforeEach
    void setUp() {
        processEngineService = mock(ProcessEngineService.class);
        contentOperations = mock(WorkflowContentOperations.class);
        platformWorkflowBusinessDataValidationService = mock(PlatformWorkflowBusinessDataValidationService.class);
        workflowBusinessRequestService = mock(WorkflowBusinessRequestService.class);
        when(workflowBusinessRequestService.prepareInput(anyString(),anyString(),any())).thenAnswer(call->call.getArgument(2));
        when(workflowBusinessRequestService.createSubmittedRequest(anyString(), any(), any(), any(), any()))
            .thenReturn(Optional.empty());
        completion = mock(com.tiny.platform.workflow.api.WorkflowTaskCompletion.class);
        when(completion.context()).thenReturn(new WorkflowTaskContext("task-1", "资料审核", "UserTask_Review", "inst-1",
            "platform_tenant_onboarding:1:1", "platform_tenant_onboarding", null));
        doAnswer(invocation -> {
            java.util.function.Function<com.tiny.platform.workflow.api.WorkflowTaskCompletion, Object> operation = invocation.getArgument(1);
            return operation.apply(completion);
        }).when(processEngineService).executeTaskCompletion(anyString(), any());
        controller = new ProcessController();
        // Configured business family used by prepare/commit tests; generic processKey remains unregistered.
        var registry = new com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry(
            java.util.stream.Stream.of("start", "approve", "manage").map(phase ->
                new com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry.Operation(
                    "workflow:platform:config-change:" + phase, "workflow-business-request",
                    java.util.Set.of("workflow-business.platform_config_change." + phase),
                    new com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema(Map.of()))).toList());
        ReflectionTestUtils.setField(controller, "registry", registry);
        ReflectionTestUtils.setField(controller, "processEngineService", processEngineService);
        ReflectionTestUtils.setField(controller, "contentOperations", contentOperations);
        ReflectionTestUtils.setField(
            controller,
            "platformWorkflowBusinessDataValidationService",
            platformWorkflowBusinessDataValidationService
        );
        ReflectionTestUtils.setField(controller, "workflowBusinessRequestService", workflowBusinessRequestService);
        TenantContext.setCurrentTenant("tenant-1");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        com.tiny.platform.core.oauth.tenant.TenantContext.clear();
    }

    @Test
    void retiredInstanceTaskEndpointHasNoControllerMapping() throws Exception {
        org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build()
            .perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/process/instance/inst-1/tasks"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
        org.mockito.Mockito.verifyNoInteractions(processEngineService);
    }

    @Nested
    class RetiredDirectDeployRail {
        /** Design doc §12.1.1: deployment writes only through POST /process/models/{id}/deploy. */
        @Test void directDeployEndpointsHaveNoControllerMapping() throws Exception {
            var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
            for(String path:java.util.List.of("/process/deploy","/process/deploy-with-info")) {
                mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                        .contentType("application/json").content("{\"bpmnXml\":\"<bpmn/>\",\"name\":\"Example\"}"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isNotFound());
            }
            org.mockito.Mockito.verifyNoInteractions(processEngineService);
        }
        @Test void deploymentRequestTypeAndDeployMethodAreGone() {
            assertThat(java.util.Arrays.stream(ProcessController.class.getDeclaredClasses())
                .map(Class::getSimpleName)).doesNotContain("DeploymentRequest");
            assertThat(java.util.Arrays.stream(ProcessController.class.getDeclaredMethods())
                .map(java.lang.reflect.Method::getName)).doesNotContain("deploy");
            assertThat(java.util.Arrays.stream(com.tiny.platform.workflow.api.WorkflowDeploymentCommand.Source.values())
                .map(Enum::name)).containsExactly("SAVED_MODEL");
        }
    }

    @Nested
    class TaskRelease {
        @Test void releasesClaimedTaskThroughTheEngine() {
            var response = controller.releaseTask("task-1");
            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getBody()).containsEntry("success", true);
            verify(processEngineService).releaseTask("task-1");
        }
        @Test void propagatesAccessDeniedWithoutSwallowingIt() {
            doThrow(new org.springframework.security.access.AccessDeniedException("denied"))
                .when(processEngineService).releaseTask("task-1");
            assertThatThrownBy(() -> controller.releaseTask("task-1"))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        }
        @Test void releaseMappingDoesNotTriggerTaskCompletion() throws Exception {
            var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                    .post("/process/task/task-1/release"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
            verify(processEngineService).releaseTask("task-1");
            verify(processEngineService, never()).executeTaskCompletion(anyString(), any());
        }
    }

    @Nested
    class ListDeployments {
        @Test void passesOnlyBoundedSearchIntent() {
            var query=new com.tiny.platform.workflow.api.WorkflowDeploymentQuery("Test","manual",1,10);
            var result=new com.tiny.platform.workflow.api.WorkflowDeploymentPage(java.util.List.of(),0,1,10);
            when(processEngineService.listDeployments(query)).thenReturn(result);
            assertThat(controller.listDeployments("Test","manual",1,10).getBody()).isEqualTo(result);
            verify(processEngineService).listDeployments(query);
        }
        @Test void doesNotSwallowCurrentAuthorizationRejection() {
            when(processEngineService.listDeployments(any())).thenThrow(new org.springframework.security.access.AccessDeniedException("denied"));
            org.junit.jupiter.api.Assertions.assertThrows(org.springframework.security.access.AccessDeniedException.class,
                ()->controller.listDeployments(null,null,0,20));
        }
        @Test void rejectsUnboundedPageBeforeCallingAdapter() {
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                ()->controller.listDeployments(null,null,0,201));
            org.mockito.Mockito.verifyNoInteractions(processEngineService);
        }
    }

    @Nested
    class DeleteDeployment {

        @Test
        void deleteDeployment_whenSuccess_returns200() {
            ResponseEntity<Map<String, Object>> response = controller.deleteDeployment("dep-789");

            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getBody()).containsEntry("success", true);
            assertThat(response.getBody()).containsKey("message");
            verify(processEngineService).deleteDeployment("dep-789");
        }

        @Test
        void deleteDeployment_propagatesCurrentAuthorizationDenial() {
            doThrow(new org.springframework.security.access.AccessDeniedException("denied"))
                .when(processEngineService).deleteDeployment(anyString());
            org.junit.jupiter.api.Assertions.assertThrows(org.springframework.security.access.AccessDeniedException.class,
                ()->controller.deleteDeployment("dep-999"));
        }
    }

    @Nested
    class StartProcess {
        @Test void startUsesAuthorizedContextAndAttachesInCallback() {
            var command=mock(com.tiny.platform.workflow.api.WorkflowProcessStart.class);
            when(command.context()).thenReturn(new com.tiny.platform.workflow.api.WorkflowProcessStart.Context("processKey","def-1","1"));
            when(command.start(any())).thenReturn("inst-1");
            when(processEngineService.executeProcessStart(eq("processKey"),any())).thenAnswer(call -> {
                java.util.function.Function<com.tiny.platform.workflow.api.WorkflowProcessStart,Object> operation=call.getArgument(1);
                return operation.apply(command);
            });
            Authentication authentication=auth("unused-session-authority");
            var input=Map.<String,Object>of("var","value","tpBusinessRequestId",999L);
            when(platformWorkflowBusinessDataValidationService.prepareStartVariables("processKey",input,authentication)).thenReturn(input);
            when(workflowBusinessRequestService.createSubmittedRequest(eq("processKey"),eq("1"),eq("def-1"),any(),eq(authentication))).thenReturn(Optional.of(100L));
            var response=controller.start("processKey","def-1",input,authentication,"COMMIT");
            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getBody()).containsEntry("instanceId","inst-1");
            verify(command).start(Map.of("var","value"));
            verify(workflowBusinessRequestService).attachProcessInstance(null,"inst-1",null,authentication);
            assertThat(input).containsEntry("tpBusinessRequestId",999L);
        }
        @Test void preparePersistsServerReceiptWithoutInvokingEngineStart() {
            String key="platform_config_change";var context=new com.tiny.platform.workflow.api.WorkflowProcessStart.Context(key,"def-1",null);
            when(processEngineService.prepareProcessStart(eq(key),any())).thenAnswer(call->{java.util.function.Function<com.tiny.platform.workflow.api.WorkflowProcessStart.Context,Object> operation=call.getArgument(1);return operation.apply(context);});
            Authentication authentication=auth("ignored");var input=Map.<String,Object>of("requestId","REQ-1");
            when(workflowBusinessRequestService.prepareInput(key,"def-1",input)).thenReturn(input);
            when(platformWorkflowBusinessDataValidationService.prepareStartVariables(key,input,authentication)).thenReturn(input);
            var receipt=new com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService.PreparedStart("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa","def-1","a".repeat(64),"PLATFORM",null,input);
            when(workflowBusinessRequestService.prepareSubmittedRequest(key,null,"def-1",input,authentication)).thenReturn(receipt);
            assertThat(controller.start(key,"def-1",input,authentication,"PREPARE").getBody()).containsEntry("prepared",receipt);
            verify(processEngineService,never()).executeProcessStart(anyString(),any());
        }
        @Test void businessCommitUsesOnlyServerPreparedVariablesAndExactRequest() {
            String key="platform_config_change";var command=mock(com.tiny.platform.workflow.api.WorkflowProcessStart.class);when(command.context()).thenReturn(new com.tiny.platform.workflow.api.WorkflowProcessStart.Context(key,"def-1",null));when(command.start(any())).thenReturn("inst-1");
            when(processEngineService.executeProcessStart(eq(key),any())).thenAnswer(call->{java.util.function.Function<com.tiny.platform.workflow.api.WorkflowProcessStart,Object> operation=call.getArgument(1);return operation.apply(command);});
            Authentication authentication=auth("ignored");var confirmation=Map.<String,Object>of("confirmationId","aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
            when(workflowBusinessRequestService.consumePrepared(key,null,"def-1",confirmation,authentication)).thenReturn(new com.tiny.platform.infrastructure.workflow.service.WorkflowBusinessRequestService.ConfirmedStart(101L,Map.of("serverInput","immutable")));
            assertThat(controller.start(key,"def-1",confirmation,authentication,"COMMIT").getBody()).containsEntry("instanceId","inst-1");verify(command).start(Map.of("serverInput","immutable","tpBusinessRequestId",101L));
            verify(workflowBusinessRequestService,never()).prepareInput(anyString(),anyString(),any());verify(workflowBusinessRequestService).attachProcessInstance(101L,"inst-1",null,authentication);
        }
        @Test void startDenialPropagatesBeforeBusinessCallback() {
            when(processEngineService.executeProcessStart(eq("processKey"),any()))
                .thenThrow(new org.springframework.security.access.AccessDeniedException("PBAC denied"));
            assertThatThrownBy(()->controller.start("processKey","def-1",null,auth("workflow:*"),"COMMIT"))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
            verify(platformWorkflowBusinessDataValidationService,never()).prepareStartVariables(anyString(),any(),any());
            verify(workflowBusinessRequestService,never()).createSubmittedRequest(anyString(),any(),any(),any(),any());
        }
    }

    @Nested
    class CompleteTask {

        @Test
        void completeTask_whenAuthorizedTaskAlreadyEnded_returnsConflict() {
            doThrow(new com.tiny.platform.workflow.api.WorkflowTaskEnded())
                .when(processEngineService).executeTaskCompletion(eq("ended-task"), any());

            var response = controller.completeTask("ended-task", Map.of("result", "approved"), null);

            assertThat(response.getStatusCode().value()).isEqualTo(409);
            assertThat(response.getBody()).containsEntry("code", "WORKFLOW_TASK_ENDED");
            org.mockito.Mockito.verifyNoInteractions(completion);
        }

        @Test
        void completeTask_whenSuccess_passesValidatedVariablesToEngine() {
            Authentication authentication = auth("workflow:platform:tenant-onboarding:approve");
            WorkflowTaskContext taskContext = new WorkflowTaskContext(
                "task-1",
                "资料审核",
                "UserTask_Review",
                "inst-1",
                "platform_tenant_onboarding:1:1",
                "platform_tenant_onboarding",
                null
            );
            Map<String, Object> requestVariables = Map.of(
                "decision",
                "APPROVE",
                "comment",
                "资料完整"
            );
            Map<String, Object> completeVariables = Map.of(
                "decision",
                "APPROVE",
                "comment",
                "资料完整",
                "tpWorkflowStatus",
                "APPROVED_IN_STEP"
            );
            when(platformWorkflowBusinessDataValidationService.prepareTaskCompleteVariables(
                taskContext,
                requestVariables,
                authentication
            )).thenReturn(completeVariables);

            ResponseEntity<Map<String, Object>> response =
                controller.completeTask("task-1", requestVariables, authentication);

            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getBody()).containsEntry("success", true);
            verify(processEngineService).executeTaskCompletion(eq("task-1"), any());
            verify(platformWorkflowBusinessDataValidationService)
                .prepareTaskCompleteVariables(taskContext, requestVariables, authentication);
            verify(completion).complete(completeVariables);
            verify(completion).hasRemainingTasks();
            verify(workflowBusinessRequestService).finishTask(taskContext, completeVariables, authentication, false);
        }

        @Test
        void completeTask_whenPlatformDecisionRejected_terminatesProcessAndMarksRequestRejected() {
            Authentication authentication = auth("workflow:platform:tenant-onboarding:approve");
            WorkflowTaskContext taskContext = new WorkflowTaskContext(
                "task-1",
                "资料审核",
                "UserTask_Review",
                "inst-1",
                "platform_tenant_onboarding:1:1",
                "platform_tenant_onboarding",
                null
            );
            Map<String, Object> requestVariables = Map.of("decision", "REJECT", "comment", "资料不完整");
            Map<String, Object> completeVariables = Map.of(
                "decision",
                "REJECT",
                "comment",
                "资料不完整",
                "tpWorkflowStatus",
                "REJECTED"
            );
            when(platformWorkflowBusinessDataValidationService.prepareTaskCompleteVariables(
                taskContext,
                requestVariables,
                authentication
            )).thenReturn(completeVariables);
            when(workflowBusinessRequestService.isRejectDecision(completeVariables)).thenReturn(true);
            when(workflowBusinessRequestService.isPlatformWorkflow("platform_tenant_onboarding")).thenReturn(true);

            ResponseEntity<Map<String, Object>> response =
                controller.completeTask("task-1", requestVariables, authentication);

            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getBody()).containsEntry("message", "任务已拒绝，流程实例已终止");
            verify(workflowBusinessRequestService).rejectTask(taskContext, completeVariables, authentication);
            verify(completion).terminateInstance();
            verify(processEngineService, never()).cancelInstance(any(),any());
            verify(completion, never()).complete(any());
        }

        @Test
        void completeTask_whenBusinessValidationFails_propagatesAndDoesNotComplete() {
            Authentication authentication = auth("workflow:platform:tenant-onboarding:approve");
            WorkflowTaskContext taskContext = new WorkflowTaskContext(
                "task-1",
                "资料审核",
                "UserTask_Review",
                "inst-1",
                "platform_tenant_onboarding:1:1",
                "platform_tenant_onboarding",
                null
            );
            Map<String, Object> requestVariables = Map.of("decision", "APPROVE");
            when(platformWorkflowBusinessDataValidationService.prepareTaskCompleteVariables(
                taskContext,
                requestVariables,
                authentication
            )).thenThrow(BusinessException.validationError("审批任务必须提交审批意见"));

            assertThatThrownBy(() -> controller.completeTask("task-1", requestVariables, authentication))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("审批任务必须提交审批意见");

            verify(completion, never()).complete(any());
        }
    }

    @Test void engineInfoUsesTypedPortAndDoesNotWrapAuthorizationDenial() {
        var info=new com.tiny.platform.workflow.api.WorkflowEngineInfo("camunda","fixture-version");
        when(processEngineService.getEngineInfo()).thenReturn(info);
        assertThat(controller.engineInfo().getBody()).isSameAs(info);
        var denied=new org.springframework.security.access.AccessDeniedException("denied");
        when(processEngineService.getEngineInfo()).thenThrow(denied);
        assertThatThrownBy(()->controller.engineInfo()).isSameAs(denied);
    }
    @Test void retiredGuardCannotRemainOnTheRuntimeClasspath() {
        assertThatThrownBy(()->Class.forName("com.tiny.platform.application.oauth.workflow.security.WorkflowAccessGuard"))
            .isInstanceOf(ClassNotFoundException.class);
    }
    @Test void retiredEngineTenantCrudHasNoControllerOrPortMethod() {
        assertThat(java.util.Arrays.stream(ProcessController.class.getDeclaredMethods()).map(java.lang.reflect.Method::getName)).doesNotContain("createTenant","listTenants");
        assertThat(java.util.Arrays.stream(ProcessEngineService.class.getDeclaredMethods()).map(java.lang.reflect.Method::getName)).doesNotContain("createTenant","listTenants","validateBpmnXml");
    }

    private static Authentication auth(String authority) {
        return new UsernamePasswordAuthenticationToken(
            "alice",
            "n/a",
            List.of(new SimpleGrantedAuthority(authority))
        );
    }
}
