# 全动作验收证据覆盖（初始盘点）

> 本文下方是初始源码盘点和待运行计划，不代表当前执行状态。当前结果以 [implementation.md](implementation.md) 和逐动作运行证据表为准；95类528项及新增边界测试已执行，字典锁范围已修复并完成平台并发与租户接口验收。原始未执行计划保留用于追溯，禁止直接把其中隔离型测试指向 tiny_web。

基于本目录 411 动作历史矩阵；497 已退役的 2 个旧凭据动作单列，当前动作数为 409。该文档不把源码引用或测试文件存在视为验收通过。

## 可确认的覆盖与限制

- 379 项存在直接动作/执行点字符串测试引用；32 项未匹配直接引用。该数字不是测试通过数，动态构造测试可能覆盖更多。
- 对每个动作列出 executionPoints、HTTP 绑定和测试源码候选；不为间接调用自动生成“通过”。
- 当前缺少统一的逐动作运行回执（输入、目标、主体/作用域、动作、允许/拒绝结果、撤权前后、断言与源码版本），所以本轮实际和负向覆盖均保持未建立。
- 主线程报告的整体 BUILD SUCCESS 只能证明其所运行套件结果；除非逐断言能定位某动作，不外推到所有动作。

## 已确认安全缺口及边界

- 字典父布尔事实曾把非0任意数值转为true，现已改为严格0/1并有 DictionaryReadFactsTest；需由主线程记录最终运行结果。
- 字典查询仍使用全域共享锁及10001预算；属于可用性和并发范围遗留，不直接推定授权绕过。
- 两项旧租户凭据动作已按497退役，不应再当业务授权缺口或补授平台重置权。
- 85项内部动作只能按复合/Worker真实路径验收，不能为了覆盖率新增公共入口。详见 internal-execution-review.json。

## 分组执行清单

以下命令只为可执行测试计划，未执行；应由单一构建负责人顺序运行，避免 reactor 并发。若各模块存在环境型集成测试，须先按测试手册确认其隔离条件，禁止将破坏性测试指向 tiny_web。

### tiny-access-control

```sh
mvn -o -pl tiny-access-control -am -Dtest=GrantAdministrationPolicyTest,InstalledExecutionContractLookupTest,OperationVerificationExecutionTest,OperationVerificationProtocolTest,PolicyFactDependenciesTest,PolicyPublicationTest,ResourceAttributeExecutionBoundaryTest,SourceAuthorizationMigrationEquivalenceTest,SourceAuthorizationTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-access-control-jpa

```sh
mvn -o -pl tiny-access-control-jpa -am -Dtest=GrantAuthorityLimitsCodecTest,GrantAuthorityLimitsGuardTest,JdbcSourceAuthorizationStoreTest,PbacClusterProbe,PolicyReleaseCodecTest,SourceAuthorizationCodecTest,SourceAuthorizationSqlMySqlIT -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-access-control-spring

```sh
mvn -o -pl tiny-access-control-spring -am -Dtest=CarrierTransactionFreshnessTest,DelegationOperationReceiptTest,JdbcOperationVerificationStoreTest,MenuTransactionFreshnessTest,NativeOperationVerificationTest,OperationVerificationAliasAuthorizationTest,ParentMenuExplicitDenyTest,PlatformRoleAssignmentRequestServiceImplTest,PolicyApprovalAuthorizationOrderTest,ResourceTransactionPolicyDeadlineTest,UiActionDependencyStepUpTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-access-control-web

```sh
mvn -o -pl tiny-access-control-web -am -Dtest=ApiDependenciesTest,AuthenticationAuditReadHttpBindingTest,AuthorizationAuditRetentionHttpBindingTest,HttpAuthorizationTest,MenuHttpBindingTest,NativeHttpPathContractTest,NativeIdentityDeletionHttpTest,NativeIdentityPasswordResetHttpTest,PlatformGovernanceBindingContractTest,PolicyPublicationHttpBindingTest,ResourceAttributeBoundaryRegressionTest,ResourceIdentifierTest,RoleAssignmentEffectsExceptionHandlerTest,RoleMemberHttpBindingTest,RoleNavigationGrantHttpBindingTest,RoleReadHttpBindingTest,UserRoleHttpBindingTest,WorkflowAndTenantUserBindingContractTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-dict/tiny-dict-spring

```sh
mvn -o -pl tiny-dict/tiny-dict-spring -am -Dtest=PlatformDictionaryOverrideReadAuthorizationTest,PlatformDictionaryReadAuthorizationTest,TenantDictionaryReadAuthorizationTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-export/tiny-export-spring

```sh
mvn -o -pl tiny-export/tiny-export-spring -am -Dtest=NativeDemoSourceRejectionTest,NativeDemoUsageAuthorityVerificationTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-identity-access-jpa

```sh
mvn -o -pl tiny-identity-access-jpa -am -Dtest=JdbcAuthorizationSourceProofReaderMySqlIT,JdbcDelegationAuthorityMySqlIT,JdbcPlatformRoleGrantReaderMySqlIT,JdbcTenantRoleGrantReaderMySqlIT,LockedRoleGrantLifetimeTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-identity-access-management

```sh
mvn -o -pl tiny-identity-access-management -am -Dtest=EmptyRoleCreationTest,GrantConditionRangeEnforcementTest,GrantConditionSourceActivationTest,JdbcPlatformRoleCatalogExecutorTest,NativeAvatarPreviewEvidenceTest,NativeGlobalIdentityFactsTest,NativeIdentityEditPresentationTest,NativeIdentityVerificationBindingTest,NativeTotpConfiguredVerificationTest,NativeUserDetailsMySqlIT,NavigationAuthenticationPolicyTest,PlatformRoleAssignmentEffectsTest,PlatformUserBatchDeleteExecutionTest,RoleApprovalRegistryTest,RolePermissionInventoryLockReadOnlyMySqlIT,SelfLoginHistoryBaselineTest,SourceAuthorizationWritesTest,TenantRoleAssignmentEffectsTest,TenantRoleAssignmentQueryTest,TenantRoleRevocationApprovalTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-identity-access-oauth-server

```sh
mvn -o -pl tiny-identity-access-oauth-server -am -Dtest=JwtTokenCustomizerTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-identity-access-web

```sh
mvn -o -pl tiny-identity-access-web -am -Dtest=UserControllerTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-numbering/tiny-numbering-server

```sh
mvn -o -pl tiny-numbering/tiny-numbering-server -am -Dtest=StandaloneNumberingApplicationMySqlIT -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-platform-boot

```sh
mvn -o -pl tiny-platform-boot -am -Dtest=ApiEndpointControllerMappingDriftIT,CodeOwnedCarrierHttpBindingOwnershipTest,DictControllerApiEndpointGuardRealControllerIntegrationTest,MenuControllerTest,NativeAvatarActualAuditMySqlIT,NativeAvatarCommandsMySqlIT,NativeDemoGenerationMySqlIT,NativeDemoUsageRowsMySqlIT,NativeExport407MySqlRehearsalIT,NativeExportActualAuditMySqlIT,NativeExportPlatformOwnerSqlMySqlIT,NativeExportTenantMemberBoundaryMySqlIT,NativeIdentityCommandsMySqlIT,NativeIdentityControllerTest,NativeRiskStepUpGovernedMySqlIT,NativeStructuralNavigationMySqlIT,NativeTotpCommandsMySqlIT,NativeWorkflowCancellationMySqlIT,NativeWorkflowPlatformAdmissionMySqlIT,NumberingRulePolicyDeadlineTest,OperationContractOwnershipTest,PbacOwnedPerformanceMySqlIT,PbacReadinessMySqlIT,PlatformApprovalPbacExecutionMySqlIT,PlatformDictControllerApiEndpointGuardRealControllerIntegrationTest,PlatformRoleApprovalPolicyTest,PlatformRoleAssignmentRequestApiEndpointGuardRealControllerIntegrationTest,PlatformRoleConstraintRuleControllerRbacIntegrationTest,PolicyPublicationPbacMySqlIT,ProcessModelTemplateRuntimeIntegrationTest,ReadOnlyBindingContractInitializationTest,ResourceOperationLinkageTest,RoleConstraintRuleControllerRbacIntegrationTest,SchedulingChainGraphStoreMySqlIT,SchedulingCoverNativeMySqlIT,SchedulingDelegatedGraphMySqlIT,TenantBaselineSelectionMySqlIT,TenantContextFilterTest,TenantNativeBaselineDiffMySqlIT,TenantUserDetailPbacMySqlIT,WorkflowBusinessRequestServiceTest,WorkflowDomainCommandIdentityMySqlIT,WorkflowNativeAccessMySqlIT,WorkflowNativeDomainEngineEndMySqlIT,WorkflowSixFamilyEngineEndMySqlIT,WorkflowTaskClaimPbacMySqlIT,WorkflowTenantOnboardingActualAuditMySqlIT,WorkflowTenantOnboardingEngineEndMySqlIT -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-platform-migration

```sh
mvn -o -pl tiny-platform-migration -am -Dtest=FieldAuthorizationMigrationTest,FrozenOperationConfigurationTest,LegacyTotpVerificationMigrationTest,PlatformGovernanceReviewerMigrationTest,RoleBasedPresentationPolicyMigrationTest,SourceAuthorizationMigrationTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-scheduling/tiny-scheduling-runtime

```sh
mvn -o -pl tiny-scheduling/tiny-scheduling-runtime -am -Dtest=SchedulingChainGraphAuthorizationTest,SchedulingChainGraphChangesTest,SchedulingChainVersionTransitionTest,SchedulingDelegatedExecutionTest,SchedulingQueryPolicyDeadlineTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-tenant-management-spring

```sh
mvn -o -pl tiny-tenant-management-spring -am -Dtest=TenantBaselineTemplateValidatorTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-tenant-management-web

```sh
mvn -o -pl tiny-tenant-management-web -am -Dtest=TenantControllerApiEndpointGuardRealControllerIntegrationTest,TenantControllerRbacIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-workflow/tiny-workflow-spring-boot-starter

```sh
mvn -o -pl tiny-workflow/tiny-workflow-spring-boot-starter -am -Dtest=WorkflowAutoConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

### tiny-workflow/tiny-workflow-web

```sh
mvn -o -pl tiny-workflow/tiny-workflow-web -am -Dtest=ProcessControllerTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test
```

## 没有直接测试引用的动作

|动作|执行点|
|---|---|
|`platform:demo:generation:expire`|`demo.generation.technical.platform.expire`|
|`platform:demo:generation:fail`|`demo.generation.technical.platform.fail`|
|`platform:identity:create`|`identity.global.create`|
|`platform:scheduling:chain-edge:create`|`platform.scheduling.chain-edge.create`|
|`platform:scheduling:chain-edge:delete`|`platform.scheduling.chain-edge.delete`|
|`platform:scheduling:chain-node:create`|`platform.scheduling.chain-node.create`|
|`platform:scheduling:chain-node:delete`|`platform.scheduling.chain-node.delete`|
|`platform:scheduling:chain-viewport:update`|`platform.scheduling.chain-viewport.update`|
|`platform:self:credential:read`|`identity.platform.self.password.read`|
|`platform:self:profile:read`|`identity.platform.self.profile.read`|
|`platform:self:profile:update`|`identity.platform.self.profile.update`|
|`platform:self:totp:read`|`identity.platform.self.totp.read`|
|`scheduling:chain-edge:create`|`tenant.scheduling.chain-edge.create`|
|`scheduling:chain-edge:delete`|`tenant.scheduling.chain-edge.delete`|
|`scheduling:chain-edge:update`|`tenant.scheduling.chain-edge.update`|
|`scheduling:chain-node:delete`|`tenant.scheduling.chain-node.delete`|
|`scheduling:chain-node:update`|`tenant.scheduling.chain-node.update`|
|`scheduling:chain-viewport:update`|`tenant.scheduling.chain-viewport.update`|
|`scheduling:chain:execute`|`tenant.scheduling.chain.execute`|
|`scheduling:chain:retry`|`tenant.scheduling.chain.retry`|
|`scheduling:chain:stop`|`tenant.scheduling.chain.stop`|
|`scheduling:node:pause`|`tenant.scheduling.node.pause`|
|`scheduling:node:resume`|`tenant.scheduling.node.resume`|
|`scheduling:node:retry`|`tenant.scheduling.node.retry`|
|`scheduling:node:trigger`|`tenant.scheduling.node.trigger`|
|`system:self:avatar:delete`|`avatar.delete`|
|`system:self:credential:change`|`identity.self.password.change`|
|`system:self:credential:read`|`identity.self.password.read`|
|`system:self:profile:update`|`identity.self.profile.update`|
|`system:self:totp:read`|`identity.self.totp.read`|
|`tenant:demo:generation:expire`|`demo.generation.technical.tenant.expire`|
|`tenant:demo:generation:fail`|`demo.generation.technical.tenant.fail`|
