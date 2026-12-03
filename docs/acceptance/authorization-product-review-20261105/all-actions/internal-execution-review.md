# 无公开HTTP动作执行路径核查

核查 87 个动作；只读代码审查，不修改业务代码，不执行 Maven。这里的“有调用”只表示找到静态执行链证据，不代表运行态闭环。

## 确定需继续追溯的缺口

- `system:user:credential:read` / `system:user:credential:replace`：本轮未发现生产执行调用，只有契约登记及历史迁移引用。不能凭名字认定已被统一账号替代，也不能立即删除。最小下一步是核对存量授权/载体引用以及统一账号凭据端点，证明替代后做正式归档。
- 工作流族使用动态执行点：阶段执行器存在，但尚未逐族验证实际流程部署和可达性；不把 resolver.actions 登记当执行证据。
- 所有 87 项均缺本轮真实 Worker/复合命令负向、撤权与回滚证据；本报告不把静态关联当实际验收。

## 逐动作分类

|动作|分类|实际调用证据|
|---|---|---|
|`access:permission:create`|COMPOSITE_COMMAND|`DelegatedWorkflowAccessAdapter.java:178`|
|`access:permission:grant`|COMPOSITE_COMMAND|`DelegatedWorkflowAccessAdapter.java:178`；`JdbcRolePermissionChanges.java:89`；`JdbcRolePermissionChanges.java:106`|
|`access:permission:revoke`|COMPOSITE_COMMAND|`DelegatedWorkflowAccessAdapter.java:178`；`JdbcRolePermissionChanges.java:89`；`JdbcRolePermissionChanges.java:106`|
|`access:permission:update`|COMPOSITE_COMMAND|`DelegatedWorkflowAccessAdapter.java:178`|
|`access:role:members:revoke`|COMPOSITE_COMMAND|`JdbcUserRoleAssignments.java:85`；`JdbcRoleMemberChanges.java:86`|
|`numbering:allocation:bind`|INTERNAL_NUMBERING_COMMAND|`PbacNumberingAllocationCommands.java:42`；`PbacNumberingAllocationCommands.java:52`；`PbacNumberingAllocationCommands.java:57`|
|`numbering:allocation:generate`|INTERNAL_NUMBERING_COMMAND|`PbacNumberingAllocationCommands.java:42`；`PbacNumberingAllocationCommands.java:52`；`PbacNumberingAllocationCommands.java:57`|
|`numbering:allocation:reserve`|INTERNAL_NUMBERING_COMMAND|`PbacNumberingAllocationCommands.java:42`；`PbacNumberingAllocationCommands.java:52`；`PbacNumberingAllocationCommands.java:57`|
|`platform:demo:generation:cleanup`|WORKLOAD_TECHNICAL|`JdbcNativeDemoGenerationCleanup.java:17`|
|`platform:demo:generation:expire`|WORKLOAD_TECHNICAL|`JdbcNativeDemoGenerationCleanup.java:17`|
|`platform:demo:generation:fail`|WORKLOAD_TECHNICAL|`JdbcNativeDemoGenerationCleanup.java:17`|
|`platform:export:execute`|DELEGATED_EXPORT|`NativeExportRowAuthority.java:65`；`NativeExportRowAuthority.java:70`；`NativeExportRowAuthority.java:134`|
|`platform:export:field`|DELEGATED_EXPORT|`NativeExportRowAuthority.java:65`；`NativeExportRowAuthority.java:70`；`NativeExportRowAuthority.java:134`|
|`platform:export:publish`|DELEGATED_EXPORT|`NativeExportRowAuthority.java:65`；`NativeExportRowAuthority.java:70`；`NativeExportRowAuthority.java:134`|
|`platform:export:technical:cleanup`|WORKLOAD_TECHNICAL|`NativeExportTechnicalOperations.java:16`；`NativeExportTechnicalOperations.java:21`|
|`platform:export:technical:expire`|WORKLOAD_TECHNICAL|`NativeExportTechnicalOperations.java:16`；`NativeExportTechnicalOperations.java:21`|
|`platform:export:technical:fail`|WORKLOAD_TECHNICAL|`NativeExportTechnicalOperations.java:16`；`NativeExportTechnicalOperations.java:21`|
|`platform:export:technical:retire`|WORKLOAD_TECHNICAL|`NativeExportTechnicalOperations.java:16`；`NativeExportTechnicalOperations.java:21`|
|`platform:export:usage-row`|DELEGATED_EXPORT|`NativeExportRowAuthority.java:65`；`NativeExportRowAuthority.java:70`；`NativeExportRowAuthority.java:134`|
|`platform:export:user-row`|DELEGATED_EXPORT|`NativeExportRowAuthority.java:65`；`NativeExportRowAuthority.java:70`；`NativeExportRowAuthority.java:134`|
|`platform:role:delegation:grant`|APPROVED_ROLE_COMMAND|`JdbcPlatformRoleApprovalExecutor.java:60`；`JdbcPlatformRoleApprovalExecutor.java:64`；`JdbcPlatformRoleApprovalExecutor.java:89`|
|`platform:role:delegation:revoke`|APPROVED_ROLE_COMMAND|`JdbcPlatformRoleApprovalExecutor.java:60`；`JdbcPlatformRoleApprovalExecutor.java:64`；`JdbcPlatformRoleApprovalExecutor.java:89`|
|`platform:scheduling:chain-edge:create`|COMPOSITE_COMMAND|`SchedulingChainGraphAuthorization.java:36`；`SchedulingChainGraphAuthorization.java:40`；`SchedulingChainGraphAuthorization.java:60`|
|`platform:scheduling:chain-edge:delete`|COMPOSITE_COMMAND|`SchedulingChainGraphAuthorization.java:36`；`SchedulingChainGraphAuthorization.java:40`；`SchedulingChainGraphAuthorization.java:60`|
|`platform:scheduling:chain-edge:update`|COMPOSITE_COMMAND|`SchedulingChainGraphAuthorization.java:36`；`SchedulingChainGraphAuthorization.java:40`；`SchedulingChainGraphAuthorization.java:60`|
|`platform:scheduling:chain-node:create`|COMPOSITE_COMMAND|`SchedulingChainGraphAuthorization.java:36`；`SchedulingChainGraphAuthorization.java:40`；`SchedulingChainGraphAuthorization.java:60`|
|`platform:scheduling:chain-node:delete`|COMPOSITE_COMMAND|`SchedulingChainGraphAuthorization.java:36`；`SchedulingChainGraphAuthorization.java:40`；`SchedulingChainGraphAuthorization.java:60`|
|`platform:scheduling:chain-node:update`|COMPOSITE_COMMAND|`SchedulingChainGraphAuthorization.java:36`；`SchedulingChainGraphAuthorization.java:40`；`SchedulingChainGraphAuthorization.java:60`|
|`platform:scheduling:chain:activate`|COMPOSITE_COMMAND|`JdbcSchedulingChainCommands.java:25`；`JdbcSchedulingChainCommands.java:56`；`JdbcSchedulingChainCommands.java:106`|
|`platform:scheduling:execution:resume`|DELEGATED_CONTROL|`HandlerControlService.java:54`；`HandlerControlService.java:55`；`HandlerControlService.java:186`|
|`platform:scheduling:execution:terminate`|DELEGATED_CONTROL|`HandlerControlService.java:54`；`HandlerControlService.java:55`；`HandlerControlService.java:186`|
|`platform:scheduling:task:activate`|COMPOSITE_COMMAND|`JdbcSchedulingTaskCommands.java:57`；`JdbcSchedulingTaskCommands.java:123`；`JdbcSchedulingTaskCommands.java:124`|
|`platform:scheduling:task:cover`|DELEGATED_CONTROL|`SchedulingCoverCoordinator.java:59`；`SchedulingCoverCoordinator.java:60`；`SchedulingCoverCoordinator.java:61`|
|`platform:tenant:baseline-instantiate`|WORKFLOW_DELEGATED_COMMAND|`DelegatedWorkflowTenantProvisionAdapter.java:149`；`JdbcTenantBaselineInstantiation.java:43`；`JdbcTenantBaselineInstantiation.java:101`|
|`platform:tenant:create`|WORKFLOW_DELEGATED_COMMAND|`DelegatedWorkflowTenantProvisionAdapter.java:149`；`JdbcTenantBaselineInstantiation.java:43`；`JdbcTenantBaselineInstantiation.java:101`|
|`platform:tenant:initial-admin-create`|WORKFLOW_DELEGATED_COMMAND|`DelegatedWorkflowTenantProvisionAdapter.java:149`；`JdbcTenantBaselineInstantiation.java:43`；`JdbcTenantBaselineInstantiation.java:101`|
|`scheduling:chain-edge:create`|COMPOSITE_COMMAND|`SchedulingChainGraphAuthorization.java:36`；`SchedulingChainGraphAuthorization.java:40`；`SchedulingChainGraphAuthorization.java:60`|
|`scheduling:chain-edge:delete`|COMPOSITE_COMMAND|`SchedulingChainGraphAuthorization.java:36`；`SchedulingChainGraphAuthorization.java:40`；`SchedulingChainGraphAuthorization.java:60`|
|`scheduling:chain-edge:update`|COMPOSITE_COMMAND|`SchedulingChainGraphAuthorization.java:36`；`SchedulingChainGraphAuthorization.java:40`；`SchedulingChainGraphAuthorization.java:60`|
|`scheduling:chain-node:create`|COMPOSITE_COMMAND|`SchedulingChainGraphAuthorization.java:36`；`SchedulingChainGraphAuthorization.java:40`；`SchedulingChainGraphAuthorization.java:60`|
|`scheduling:chain-node:delete`|COMPOSITE_COMMAND|`SchedulingChainGraphAuthorization.java:36`；`SchedulingChainGraphAuthorization.java:40`；`SchedulingChainGraphAuthorization.java:60`|
|`scheduling:chain-node:update`|COMPOSITE_COMMAND|`SchedulingChainGraphAuthorization.java:36`；`SchedulingChainGraphAuthorization.java:40`；`SchedulingChainGraphAuthorization.java:60`|
|`scheduling:chain:activate`|COMPOSITE_COMMAND|`JdbcSchedulingChainCommands.java:25`；`JdbcSchedulingChainCommands.java:56`；`JdbcSchedulingChainCommands.java:106`|
|`scheduling:execution:resume`|DELEGATED_CONTROL|`HandlerControlService.java:54`；`HandlerControlService.java:55`；`HandlerControlService.java:186`|
|`scheduling:execution:terminate`|DELEGATED_CONTROL|`HandlerControlService.java:54`；`HandlerControlService.java:55`；`HandlerControlService.java:186`|
|`scheduling:task:activate`|COMPOSITE_COMMAND|`JdbcSchedulingTaskCommands.java:57`；`JdbcSchedulingTaskCommands.java:123`；`JdbcSchedulingTaskCommands.java:124`|
|`scheduling:task:cover`|DELEGATED_CONTROL|`SchedulingCoverCoordinator.java:59`；`SchedulingCoverCoordinator.java:60`；`SchedulingCoverCoordinator.java:61`|
|`system:user:credential:read`|NO_RUNTIME_CALL_FOUND|未找到|
|`system:user:credential:replace`|NO_RUNTIME_CALL_FOUND|未找到|
|`tenant:demo:generation:cleanup`|WORKLOAD_TECHNICAL|`JdbcNativeDemoGenerationCleanup.java:17`|
|`tenant:demo:generation:expire`|WORKLOAD_TECHNICAL|`JdbcNativeDemoGenerationCleanup.java:17`|
|`tenant:demo:generation:fail`|WORKLOAD_TECHNICAL|`JdbcNativeDemoGenerationCleanup.java:17`|
|`tenant:export:execute`|DELEGATED_EXPORT|`NativeExportRowAuthority.java:65`；`NativeExportRowAuthority.java:70`；`NativeExportRowAuthority.java:134`|
|`tenant:export:field`|DELEGATED_EXPORT|`NativeExportRowAuthority.java:65`；`NativeExportRowAuthority.java:70`；`NativeExportRowAuthority.java:134`|
|`tenant:export:publish`|DELEGATED_EXPORT|`NativeExportRowAuthority.java:65`；`NativeExportRowAuthority.java:70`；`NativeExportRowAuthority.java:134`|
|`tenant:export:technical:cleanup`|WORKLOAD_TECHNICAL|`NativeExportTechnicalOperations.java:16`；`NativeExportTechnicalOperations.java:21`|
|`tenant:export:technical:expire`|WORKLOAD_TECHNICAL|`NativeExportTechnicalOperations.java:16`；`NativeExportTechnicalOperations.java:21`|
|`tenant:export:technical:fail`|WORKLOAD_TECHNICAL|`NativeExportTechnicalOperations.java:16`；`NativeExportTechnicalOperations.java:21`|
|`tenant:export:technical:retire`|WORKLOAD_TECHNICAL|`NativeExportTechnicalOperations.java:16`；`NativeExportTechnicalOperations.java:21`|
|`tenant:export:usage-row`|DELEGATED_EXPORT|`NativeExportRowAuthority.java:65`；`NativeExportRowAuthority.java:70`；`NativeExportRowAuthority.java:134`|
|`tenant:export:user-row`|DELEGATED_EXPORT|`NativeExportRowAuthority.java:65`；`NativeExportRowAuthority.java:70`；`NativeExportRowAuthority.java:134`|
|`workflow:configuration:publish`|WORKFLOW_DELEGATED_COMMAND|`DelegatedWorkflowAssetAdapter.java:115`|
|`workflow:connector:publish`|WORKFLOW_DELEGATED_COMMAND|`DelegatedWorkflowAssetAdapter.java:115`|
|`workflow:platform:config-change:approve`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowTaskCompletionExecutor.java:169`|
|`workflow:platform:config-change:manage`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowCancellationExecutor.java:50`|
|`workflow:platform:config-change:start`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowBusinessRequestService.java:155`|
|`workflow:platform:connector-publish:approve`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowTaskCompletionExecutor.java:169`|
|`workflow:platform:connector-publish:manage`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowCancellationExecutor.java:50`|
|`workflow:platform:connector-publish:start`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowBusinessRequestService.java:155`|
|`workflow:platform:permission-publish:approve`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowTaskCompletionExecutor.java:169`|
|`workflow:platform:permission-publish:manage`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowCancellationExecutor.java:50`|
|`workflow:platform:permission-publish:start`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowBusinessRequestService.java:155`|
|`workflow:platform:role-baseline-change:approve`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowTaskCompletionExecutor.java:169`|
|`workflow:platform:role-baseline-change:manage`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowCancellationExecutor.java:50`|
|`workflow:platform:role-baseline-change:start`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowBusinessRequestService.java:155`|
|`workflow:platform:template-publish:approve`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowTaskCompletionExecutor.java:169`|
|`workflow:platform:template-publish:manage`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowCancellationExecutor.java:50`|
|`workflow:platform:template-publish:start`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowBusinessRequestService.java:155`|
|`workflow:platform:tenant-onboarding:approve`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowTaskCompletionExecutor.java:169`|
|`workflow:platform:tenant-onboarding:manage`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowCancellationExecutor.java:50`|
|`workflow:platform:tenant-plan-change:approve`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowTaskCompletionExecutor.java:169`|
|`workflow:platform:tenant-plan-change:manage`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowCancellationExecutor.java:50`|
|`workflow:platform:tenant-plan-change:start`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowBusinessRequestService.java:155`|
|`workflow:platform:tenant-suspend-restore:approve`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowTaskCompletionExecutor.java:169`|
|`workflow:platform:tenant-suspend-restore:manage`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowCancellationExecutor.java:50`|
|`workflow:platform:tenant-suspend-restore:start`|WORKFLOW_PHASE|`WorkflowBusinessDelegationResourceResolver.java:41`；`WorkflowBusinessDelegationResourceResolver.java:53`；`WorkflowBusinessRequestService.java:155`|
|`workflow:template:publish`|WORKFLOW_DELEGATED_COMMAND|`DelegatedWorkflowAssetAdapter.java:115`|

完整源码路径、行号、节选与字面引用保存在同目录 JSON。复合命令、工作负载能力不应为追求每动作都有按钮而新增公开接口或授权。
