# application.pbac Metadata 独立边界审查（2026-10-23）

本轮范围共 80 个 `*Metadata` 类：79 个动作/资源/schema 契约，1 个纯转发别名。另审查 `CodeOwnedMetadataCatalog` 聚合器（不计入这 80 个后缀类）。

## 判断原则及两 worker 讨论结论

- **可投影**：动作编码、资源类型、执行点集合、属性 namespace/name/type，从实际 `OperationRegistry` 同源只读投影，资源管理不维护第二套 schema。声明可见不等于执行点安装、更不等于业务 ALLOW。
- **不改成数据库可编辑事实**：操作时的对象状态、归属、修订号、原值/拟值、来源世代、原始认证、租约、审批人与申请摘要。schema 是这些事实的类型契约；实际值仍由可信 PIP/应用服务取得。
- **保留执行**：最终 PEP、当前授权重验、对象锁/事务、CAS、幂等回执、独立四眼、原始凭据与 TOTP、提交/输出边界检查。HTTP 目录不能替代内部/异步执行点。
- **重复删除**：`TrustedRiskMetadata` 只有 `TrustedRiskAttributes` 的同值转发，移除后调用方直接引用 domain 常量；其他 79 个契约不因名字带 Metadata 而机械删除或重命名。
- **保留聚合校验**：`compose(runtime)` 对运行贡献重复模块/动作/执行点及与代码声明不一致的检查有价值。重复声明应共享契约，不能删除冲突拒绝逻辑。

### 讨论中纠正的风险

`totpRecency`、`recentTotp`、`trustedTotpRecency` 是三个不同现有属性键，不能因为都表示近期 TOTP 就合并。前两者来自各业务事实链，第三个来自可信原始认证 PIP。替换会改变策略 schema 和事实语义，本轮完整保留。

`PlatformRoleApprovalMetadata` 的写入 SCHEMA 包含 `targetEnabled`，队列 QUEUE_SCHEMA 没有；合并相似 schema 会扩大可引用事实。一个操作可有多个执行点（如 precheck / commit），内部 `role-delegation.grant` 等无 HTTP 路由也必须保留。

## 逐类清单

所有“同源投影/保留”项仅将静态契约暴露为只读资源属性，不删除本表最后一列对应的业务执行检查。清单描述的是职责边界，不宣称每个校验都位于 Metadata 文件中；Metadata 本身通常只声明类型，执行在其消费者中。

| 类 | 本轮分类 | 必须保留的业务边界 |
|---|---|---|
| `AuthenticationAuditReadMetadata` | 同源投影 / 保留代码契约 | 认证审计：主体/域、查询过滤及当前输出边界 |
| `AuthorizationAuditReadMetadata` | 同源投影 / 保留代码契约 | 授权审计：租户/平台域、行过滤与导出独立裁决 |
| `AuthorizationAuditRetentionMetadata` | 同源投影 / 保留代码契约 | 审计保留：批次、保留边界及删除事务 |
| `CarrierMetadata` | 同源投影 / 保留代码契约 | 按钮/API：独立命名空间、原值/拟值、requirements 与实际路由所有权 |
| `ChainRunControlMetadata` | 同源投影 / 保留代码契约 | 链运行控制：运行归属、发布图关系、状态、原委托与租约 |
| `ExportTaskQueryMetadata` | 同源投影 / 保留代码契约 | 导出任务查询：任务归属、当前授权、行过滤和下载边界 |
| `GrantConditionMetadata` | 同源投影 / 保留代码契约 | 授予条件：原值/拟值、CAS、管理来源、逐权限授予/撤销 |
| `IdempotentConsoleMetadata` | 同源投影 / 保留代码契约 | 幂等控制台：规则/记录/黑名单对象与允许状态、逐项批量授权 |
| `IdempotentMetricsMetadata` | 同源投影 / 保留代码契约 | 幂等指标：平台作用域及实际采样授权 |
| `MenuMetadata` | 同源投影 / 保留代码契约 | 菜单控制面：父链、作用域、原值/拟值及 requirements |
| `MenuNavigationMetadata` | 同源投影 / 保留代码契约 | 菜单投影：显式导航来源、当前 PBAC、结构父链及版本 |
| `NativeAvatarMetadata` | 同源投影 / 保留代码契约 | 头像：本人归属、当前资格、内容摘要/大小、修订和输出边界 |
| `NativeDemoGenerationCleanupMetadata` | 同源投影 / 保留代码契约 | 演示数据清理：固定生成批次、归属与清理事务 |
| `NativeDemoUsageMetadata` | 同源投影 / 保留代码契约 | 演示数据：所属作用域、对象状态与调用来源 |
| `NativeExportMetadata` | 同源投影 / 保留代码契约 | 导出：提交/执行/发布/下载、字段与行策略、当前快照 |
| `NativeExportTechnicalMetadata` | 同源投影 / 保留代码契约 | 导出技术执行：原工作负载、任务摘要、租约及服务主体 |
| `NativeIdentityMetadata` | 同源投影 / 保留代码契约 | 统一账号：内置/本人保护、强失效、修订、近期认证及账号状态 |
| `NativeTotpMetadata` | 同源投影 / 保留代码契约 | TOTP 管理：统一账号、登记状态、原始认证、验证码及全账号失效 |
| `NumberingAllocationMetadata` | 同源投影 / 保留代码契约 | 编号：当前规则/分配/业务引用、发布版本/摘要、事务和原委托（按本类场景） |
| `NumberingBusinessFlowMetadata` | 同源投影 / 保留代码契约 | 编号：当前规则/分配/业务引用、发布版本/摘要、事务和原委托（按本类场景） |
| `NumberingGovernanceMetadata` | 同源投影 / 保留代码契约 | 编号：当前规则/分配/业务引用、发布版本/摘要、事务和原委托（按本类场景） |
| `NumberingLedgerMetadata` | 同源投影 / 保留代码契约 | 编号：当前规则/分配/业务引用、发布版本/摘要、事务和原委托（按本类场景） |
| `NumberingRegulatoryMetadata` | 同源投影 / 保留代码契约 | 编号：当前规则/分配/业务引用、发布版本/摘要、事务和原委托（按本类场景） |
| `NumberingRuleMetadata` | 同源投影 / 保留代码契约 | 编号：当前规则/分配/业务引用、发布版本/摘要、事务和原委托（按本类场景） |
| `OrganizationAffiliationMetadata` | 同源投影 / 保留代码契约 | 组织：当前关系、有效期、职责转移/引用、目标范围与可信 Workforce 事实 |
| `OrganizationCommandMetadata` | 同源投影 / 保留代码契约 | 组织：当前关系、有效期、职责转移/引用、目标范围与可信 Workforce 事实 |
| `OrganizationQueryMetadata` | 同源投影 / 保留代码契约 | 组织：当前关系、有效期、职责转移/引用、目标范围与可信 Workforce 事实 |
| `PermissionDefinitionMetadata` | 同源投影 / 保留代码契约 | 权限定义：代码身份、原值/拟值、描述摘要及发布治理 |
| `PermissionReadMetadata` | 同源投影 / 保留代码契约 | 权限查询：目录对象事实及读取范围 |
| `PermissionStatusMetadata` | 同源投影 / 保留代码契约 | 权限状态：当前/拟状态、内置限制及近期认证 |
| `PlatformDictionaryMetadata` | 同源投影 / 保留代码契约 | 平台字典：平台对象、稳定编码约束与原值/拟值 |
| `PlatformRoleApprovalMetadata` | 同源投影 / 保留代码契约 | 角色审批：独立四眼、申请状态/目标/受益人、提交与队列 schema 差异 |
| `PlatformRoleCatalogMetadata` | 同源投影 / 保留代码契约 | 平台角色目录：当前平台角色及可见范围 |
| `PlatformRoleChangeMetadata` | 同源投影 / 保留代码契约 | 平台角色变更：目标、角色、条件、来源与审批请求摘要 |
| `PlatformTenantUserQueryMetadata` | 同源投影 / 保留代码契约 | 平台代管成员：目标租户生命周期、目录权限与成员权限复合裁决 |
| `PlatformUserMutationMetadata` | 同源投影 / 保留代码契约 | 平台资格：统一账号/平台资料边界、原值/拟值、近期认证 |
| `PlatformUserReadMetadata` | 同源投影 / 保留代码契约 | 平台用户查询：资料/角色读取独立裁决与对象过滤 |
| `RoleConstraintMutationMetadata` | 同源投影 / 保留代码契约 | 角色约束：目标/关联角色、原值/拟值、约束锁与审计同提交 |
| `RoleConstraintReadMetadata` | 同源投影 / 保留代码契约 | 角色约束查询：平台/租户对象与关系类型 |
| `RoleConstraintViolationMetadata` | 同源投影 / 保留代码契约 | 角色约束违规：当前域、违规对象与查询范围 |
| `RoleDefinitionMetadata` | 同源投影 / 保留代码契约 | 角色定义：作用域、内置/受管属性、原值/拟值及默认显式导航事务 |
| `RoleMemberMetadata` | 同源投影 / 保留代码契约 | 角色成员：目标角色及成员查询范围 |
| `RolePermissionChangeMetadata` | 同源投影 / 保留代码契约 | 角色权限变更：管理来源、目标角色和逐权限 grant/revoke |
| `RolePermissionReadMetadata` | 同源投影 / 保留代码契约 | 角色权限读取：绑定、条件和当前角色对象 |
| `RoleReadMetadata` | 同源投影 / 保留代码契约 | 角色查询：平台/租户角色对象范围 |
| `SchedulingAuditMetadata` | 同源投影 / 保留代码契约 | 调度：当前对象/图/版本/状态、范围、CAS 或原始执行来源；定义权限不派生执行权 |
| `SchedulingChainMetadata` | 同源投影 / 保留代码契约 | 调度：当前对象/图/版本/状态、范围、CAS 或原始执行来源；定义权限不派生执行权 |
| `SchedulingChainVersionMetadata` | 同源投影 / 保留代码契约 | 调度：当前对象/图/版本/状态、范围、CAS 或原始执行来源；定义权限不派生执行权 |
| `SchedulingClusterMetadata` | 同源投影 / 保留代码契约 | 调度：当前对象/图/版本/状态、范围、CAS 或原始执行来源；定义权限不派生执行权 |
| `SchedulingCoverMetadata` | 同源投影 / 保留代码契约 | 调度：当前对象/图/版本/状态、范围、CAS 或原始执行来源；定义权限不派生执行权 |
| `SchedulingExecutorMetadata` | 同源投影 / 保留代码契约 | 调度：当前对象/图/版本/状态、范围、CAS 或原始执行来源；定义权限不派生执行权 |
| `SchedulingHandlerControlMetadata` | 同源投影 / 保留代码契约 | 调度：当前对象/图/版本/状态、范围、CAS 或原始执行来源；定义权限不派生执行权 |
| `SchedulingRuntimeReadMetadata` | 同源投影 / 保留代码契约 | 调度：当前对象/图/版本/状态、范围、CAS 或原始执行来源；定义权限不派生执行权 |
| `SchedulingTaskMetadata` | 同源投影 / 保留代码契约 | 调度：当前对象/图/版本/状态、范围、CAS 或原始执行来源；定义权限不派生执行权 |
| `SchedulingTaskTypeMetadata` | 同源投影 / 保留代码契约 | 调度：当前对象/图/版本/状态、范围、CAS 或原始执行来源；定义权限不派生执行权 |
| `TenantBaselineDiffMetadata` | 同源投影 / 保留代码契约 | 租户：当前生命周期/成员资格、目标对象及查询范围；模板版本/配额/状态由对应服务校验 |
| `TenantBaselineSelectionMetadata` | 同源投影 / 保留代码契约 | 租户：当前生命周期/成员资格、目标对象及查询范围；模板版本/配额/状态由对应服务校验 |
| `TenantDictionaryMetadata` | 同源投影 / 保留代码契约 | 租户：当前生命周期/成员资格、目标对象及查询范围；模板版本/配额/状态由对应服务校验 |
| `TenantDirectoryMetadata` | 同源投影 / 保留代码契约 | 租户：当前生命周期/成员资格、目标对象及查询范围；模板版本/配额/状态由对应服务校验 |
| `TenantLifecycleMetadata` | 同源投影 / 保留代码契约 | 租户：当前生命周期/成员资格、目标对象及查询范围；模板版本/配额/状态由对应服务校验 |
| `TenantMembershipMetadata` | 同源投影 / 保留代码契约 | 租户：当前生命周期/成员资格、目标对象及查询范围；模板版本/配额/状态由对应服务校验 |
| `TenantPermissionSummaryMetadata` | 同源投影 / 保留代码契约 | 租户：当前生命周期/成员资格、目标对象及查询范围；模板版本/配额/状态由对应服务校验 |
| `TenantProfileMetadata` | 同源投影 / 保留代码契约 | 租户：当前生命周期/成员资格、目标对象及查询范围；模板版本/配额/状态由对应服务校验 |
| `TenantProvisionMetadata` | 同源投影 / 保留代码契约 | 租户：当前生命周期/成员资格、目标对象及查询范围；模板版本/配额/状态由对应服务校验 |
| `TenantUserDetailMetadata` | 同源投影 / 保留代码契约 | 租户：当前生命周期/成员资格、目标对象及查询范围；模板版本/配额/状态由对应服务校验 |
| `TenantUserQueryMetadata` | 同源投影 / 保留代码契约 | 租户：当前生命周期/成员资格、目标对象及查询范围；模板版本/配额/状态由对应服务校验 |
| `TokenInspectionMetadata` | 同源投影 / 保留代码契约 | 凭据检查：原始凭据、当前身份安全版本及输出边界 |
| `UiActionNavigationMetadata` | 同源投影 / 保留代码契约 | 按钮投影：来源关联、分组/否定条件、版本与 CONDITIONAL 非业务允许 |
| `UserRoleChangeMetadata` | 同源投影 / 保留代码契约 | 用户角色变更：目标主体、角色/来源范围及审批独立性 |
| `WorkflowAssetMetadata` | 同源投影 / 保留代码契约 | 工作流：引擎/模型/实例/任务等真实对象、当前状态/归属、复合动作和独立审批/委派来源 |
| `WorkflowBusinessMetadata` | 同源投影 / 保留代码契约 | 工作流：引擎/模型/实例/任务等真实对象、当前状态/归属、复合动作和独立审批/委派来源 |
| `WorkflowContentMetadata` | 同源投影 / 保留代码契约 | 工作流：引擎/模型/实例/任务等真实对象、当前状态/归属、复合动作和独立审批/委派来源 |
| `WorkflowDefinitionMetadata` | 同源投影 / 保留代码契约 | 工作流：引擎/模型/实例/任务等真实对象、当前状态/归属、复合动作和独立审批/委派来源 |
| `WorkflowDeploymentMetadata` | 同源投影 / 保留代码契约 | 工作流：引擎/模型/实例/任务等真实对象、当前状态/归属、复合动作和独立审批/委派来源 |
| `WorkflowEngineMetadata` | 同源投影 / 保留代码契约 | 工作流：引擎/模型/实例/任务等真实对象、当前状态/归属、复合动作和独立审批/委派来源 |
| `WorkflowHistoryMetadata` | 同源投影 / 保留代码契约 | 工作流：引擎/模型/实例/任务等真实对象、当前状态/归属、复合动作和独立审批/委派来源 |
| `WorkflowInstanceMetadata` | 同源投影 / 保留代码契约 | 工作流：引擎/模型/实例/任务等真实对象、当前状态/归属、复合动作和独立审批/委派来源 |
| `WorkflowModelMetadata` | 同源投影 / 保留代码契约 | 工作流：引擎/模型/实例/任务等真实对象、当前状态/归属、复合动作和独立审批/委派来源 |
| `WorkflowTaskMetadata` | 同源投影 / 保留代码契约 | 工作流：引擎/模型/实例/任务等真实对象、当前状态/归属、复合动作和独立审批/委派来源 |
| `TrustedRiskMetadata` | 删除纯转发别名 | 直接引用 `TrustedRiskAttributes`；可信 PIP 剥离客户端事实、原始认证及阶段有效期重验保持不变 |

## 固定回归样例

`ResourceAttributeExecutionBoundaryTest` 覆盖：有动作与 schema 仍不能在缺少头像归属事实时执行删除；三类 TOTP 键不串用；客户端伪造 trusted TOTP 被清除且缺失在 NOT 下仍为 UNKNOWN；审批队列与写入 schema 不合并；大小/归属类型错误与可信属性类型覆盖被拒绝。测试执行结果由主验收记录统一填写，本文不把新增测试等同于已运行。
