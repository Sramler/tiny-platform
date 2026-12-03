# HTTP 入口契约统计口径复查

> 本文保存513前的523/454拆分。513仅新增两个已审HTTP行政执行点；[最新实际库回读](full-entry-contract-after-513.json)为525安装/456审查，直接HTTP点430、支撑26、非直接69；启用载体数量和零未审/零不一致结论不变。

结论：本轮证据中没有遗漏的运行时 HTTP 入口。`523 installed / 454 reviewed` 的差额 69 不等于 69 个未审 HTTP 接口。准确拆分为 **523 = 428 个直接运行时 HTTP 点 + 26 个另有 entryChecks 的支撑点 + 69 个没有独立 HTTP entryChecks 的非直接 HTTP 点**。

[最终只读 API 报告](full-entry-contract-final.json)包含 1607 个启用载体：1585 条 REVIEWED、2 条认证协议、20 条非运行时模板，INVALID 与 UNREVIEWED 均为 0。1585 是包含不同租户副本的载体行数，去重后为 428 个执行点；454 是代码登记了完整入口检查的执行点数，两者不是同一个分母。

本复查使用已有 Surefire classpath 只读枚举当前编译的 `OperationContracts.modules()`，再与最终 API 报告交叉核对。另按适用作用域及 `api_resource_execution` 命令分支展开[保存的 417 条 HTTP binding](snapshot.json)，所得 428 点与最终运行时 API 点集完全相等；69 点与两份 HTTP 点集的交集均为空。未读取数据库、未运行 Maven，未改主 README 或任务清单。精确点名及证据 SHA 见[机器可读复查](full-entry-contract-scope-review.json)。

| 剩余点类别 | 数量 | 为什么没有独立 HTTP entry contract |
|---|---:|---|
| 工作流业务族与资产发布 | 26 | 23 个业务族阶段检查由加锁后的流程定义选定，3 个资产发布点由委派流程调用；外层通用流程启动、实例控制、任务完成入口已登记条件检查。 |
| 委派的权限定义与租户初始化 | 5 | `permission.definition.create/update` 和 `tenant.provision.create/baseline/initial-admin` 是审批完成时的原生域命令；列在 `workflow-task.complete` 对应条件分支中。 |
| 编号非 HTTP 调用 | 4 | `allocation.generate/reserve/bind` 由 gRPC/内部 facade 调用；`rule.scheduled-publish` 由持久委派的定时 Worker 执行。不能把这组称为“全部纯内部”。 |
| 示例数据基础执行点 | 8 | 平台/租户的 create、delete、generate、clear 基础点与 prepare/commit 等共享配置动作；HTTP 明确绑定已审阶段入口，clear→delete、generate→create 前置仍保留。 |
| 原生导出执行阶段与数据事实 | 12 | 平台/租户 submit 基础点及 execute、publish、field、user-row、usage-row 为阶段/字段/数据集检查；HTTP 绑定已审 submit.prepare、submit.commit、download。同步下载及数据集分支不能合并成任意 OR。 |
| 后台技术生命周期 | 14 | 示例数据 6 点、导出 8 点处理失败、过期、退役或清理，由原始委派与工作负载约束的生命周期服务调用，无独立 HTTP 路由。 |

代码依据：

- [WorkflowOperationContracts](../../../../tiny-workflow/tiny-workflow-api/src/main/java/com/tiny/platform/authorization/contracts/WorkflowOperationContracts.java) 的 `familyChecks`、`completionChecks` 和 `completionBranch`；[DelegatedWorkflowAccessAdapter](../../../../tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/role/pbac/DelegatedWorkflowAccessAdapter.java) 与 [DelegatedWorkflowTenantProvisionAdapter](../../../../tiny-tenant-management-spring/src/main/java/com/tiny/platform/tenantmanagement/infrastructure/spring/pbac/DelegatedWorkflowTenantProvisionAdapter.java) 保留原生对象执行。
- [GrpcNumberingService](../../../../tiny-numbering/tiny-numbering-grpc-server/src/main/java/com/tiny/platform/numbering/grpc/server/GrpcNumberingService.java)、[PbacNumberingAllocationCommands](../../../../tiny-numbering/tiny-numbering-platform-adapter/src/main/java/com/tiny/platform/numbering/pbac/PbacNumberingAllocationCommands.java)、[ScheduledPublicationWorker](../../../../tiny-numbering/tiny-numbering-server/src/main/java/com/tiny/platform/numbering/server/ScheduledPublicationWorker.java)。
- [ExportOperationContracts](../../../../tiny-export/tiny-export-api/src/main/java/com/tiny/platform/authorization/contracts/ExportOperationContracts.java) 的 `reviewedHttpChecks`；[JdbcNativeDemoConfirmation](../../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoConfirmation.java)、[NativeExportProofs](../../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/pbac/NativeExportProofs.java)、[NativeExportLifecycle](../../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/pbac/NativeExportLifecycle.java)、[NativeDemoGenerationLifecycle](../../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/NativeDemoGenerationLifecycle.java)。

该结论仅证明当前已登记运行时 HTTP 入口的检查集合覆盖与配置一致性。它不证明 523 个执行点的全部允许/拒绝路径、gRPC、后台 Worker、并发撤权或完整生命周期已完成真实业务验收；原始 binding 快照早于最终重启，本次通过其适用点集与最终 API 报告完全一致交叉核对，未重新查询数据库。
