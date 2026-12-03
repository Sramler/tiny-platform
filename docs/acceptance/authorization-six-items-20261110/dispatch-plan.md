# 后台 BLOCKED、恢复与 CAS 的真实验收准备

2026-11-10 19:11–19:20（Asia/Shanghai）只读复核。目标数据库 `tiny_web`，server UUID `dc67ad14-9914-11f0-8286-9863279b9310`。本次仅查询元数据、期限、权限条件和代码；没有创建任务/委托、派发、授权、更新数据库或启动服务。本文件是准备与缺口记录，不是写入许可或正向验收回执。

## 当前可以确认的前置

| 项目 | 当前事实及边界 |
| --- | --- |
| 迁移及历史对象 | [dispatch-readonly.txt](dispatch-readonly.txt) 已证明 516 真实启动、7 列、索引与约束存在。916/920 已正式隔离结果，各有不可变处置回执，仍 `execution_active=1`，不符合派发诊断 UPDATE 条件。不得复活、重试或据此宣称物理占用释放。 |
| 可复用原委托 | 当前作用域、已启用任务、RUNNING 链、PENDING 未占用、无 handler、原委托与交互/自动期限均未过期的候选数为 **0**；18:50 原证据与本次重查一致。期限筛选本身也不等于来源、对象及服务策略全部 ALLOW。 |
| 现存安全执行器 | 活跃 `worker-f2d8b372` 的能力仅 `shell:localSshVerification → PLATFORM`（19:12:58 心跳）。dev 配置使用 `127.0.0.1:12224`、PRIVATE_KEY、白名单 `tiny-job-verify-transport`。[verify-transport.sh](../../../deploy/local-scheduling-ssh/verification-jobs/verify-transport.sh) 只消费 stdin，返回固定 `SUCCESS/ROUND_TRIP` JSON，不读业务数据、不写业务库、没有可配置脚本或外部目标。注册为 SYNC；无业务参数白名单，只接受平台注入的 `batchDate`。本次没有执行 SSH 命令，心跳不能代替实际往返成功证据。 |
| 其他执行器 | `delayTaskExecutor` 只是历史任务记录，当前能力表没有它；BEAN 求和示例需要另一个显式 profile，当前仅 dev。不能将这些历史名称当作可运行能力，也不需要为本方案默认开启示例服务。 |
| 操作人既有权限 | 1481 的当前平台角色 1040 有 task create/update/read、chain create/update/execute/stop、version create/update/publish、node/edge create、node trigger、实例和日志读取等来源。所查定义管理及链控制来源条件为 `subject.id=1481 AND TRUE`；这只是来源盘点，正式 API 仍须完整当前 PEP。`task.execute` 来源 **51981** 保留 `subject.id=1481 AND NOT(resource.chain_id='0')`，standalone 缺少 chain_id 时 UNKNOWN，不能伪造值或修改旧来源。应使用专用链图。 |
| 工作负载失效 | `scheduling-worker` 仍 enabled，但登记期限与现有 grants 均已于 **2026-11-09 00:40:30** 到期。无当前有效 grant。当前服务 ALLOW 策略固定 `workload:scheduling-worker`，换一个名字不自动得到业务许可。 |

连接配置核查只输出 host/port/authentication 类型；未输出私钥、口令、credential digest、原委托正文或授权证明。

## 到期究竟在哪里拒绝

如果已存在有效原用户委托并到达 `reserveTask`，服务登记到期不会落成普通无限 RETRY：

1. [JdbcDelegationCurrentAuthority.java](../../../tiny-access-control-spring/src/main/java/com/tiny/platform/core/oauth/security/pbac/JdbcDelegationCurrentAuthority.java) 303–306 行在校验登记/凭据后抛 `AccessDeniedException("Workload registration expired")`；`denied` 工厂在 423 行。凭据缺失/不匹配也由 [WorkloadCredentialAuthenticator.java](../../../tiny-access-control-spring/src/main/java/com/tiny/platform/core/oauth/security/pbac/WorkloadCredentialAuthenticator.java) 21–27 行明确拒绝。
2. [SchedulingDelegatedExecution.java](../../../tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/delegation/SchedulingDelegatedExecution.java) 47–50 行将该可信边界的拒绝分类为 `ORIGINAL_AUTHORIZATION_REJECTED`，保留数据库/事务异常 cause 的 RETRY。不是整段捕获 IllegalStateException。
3. [SchedulingDispatchDiagnostics.java](../../../tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/service/SchedulingDispatchDiagnostics.java) 43–57 行在预留事务回滚后，只写技术诊断，记录 `BLOCKED`、清除下次重试时间；不改业务状态、结果、原身份、委托或占用。

但当前不能借已到期 worker 新造一个合法待派发实例再等待后台拒绝：

- 链触发在 [SchedulingInstanceAuthorization.java](../../../tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/delegation/SchedulingInstanceAuthorization.java) 65–82 行捕获父委托后，当次调用 `deriveBatch`；[JdbcDelegationAuthority.java](../../../tiny-identity-access-jpa/src/main/java/com/tiny/platform/identityaccess/infrastructure/jpa/pbac/JdbcDelegationAuthority.java) 117 行已校验父子原来源及用户/工作负载双策略。
- [JdbcSchedulingRuntimeCommands.java](../../../tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/pbac/JdbcSchedulingRuntimeCommands.java) 106–107 行还在 task/chain/control 的持久回执前统一执行含工作负载的 `FINAL_COMMIT`。到期拒绝使运行、实例、派生委托与命令回执整事务回滚。
- 因而当前正式链触发负向最多证明“提交阶段拒绝且不留运行”，不能称为后台 BLOCKED 实测。Standalone 还有原条件 UNKNOWN，不是替代入口。

## 最小专用对象及授权范围——先满足前置，再确认测试窗口

现有工具没有可直接提交的本地工作负载恢复请求：[ReviewedWorkloadGovernance.java](../../../scripts/platform/pbac/workloads/ReviewedWorkloadGovernance.java) 29、31 行禁止续期/轮换已过期主体及复活过期 grants；[ReviewedWorkloadRegistration.java](../../../scripts/platform/pbac/workloads/ReviewedWorkloadRegistration.java) 15–18 行仅接受固定五主体初次登记、拒绝覆盖，34 行绑定 standard_cluster 或指定 owned-mysql。不能把 tiny_web 冒充这些目标，不能请求一个“30 分钟续旧 worker”的现成授权来绕过它们。

因此**本轮没有可直接提交并保证完成后台实测的有限授权请求**。需要先独立确认正常本地工作负载再登记/新身份治理能力及当前策略配置；该能力尚未证明，不作为本计划获准后的隐含扩权。不要先启动测试窗口，再不断追加恢复权限或延长期限。

前置具备后，建议一次审查固定以下最小范围；这些是准备约束，尚未实施：

- 操作主体只使用 1481；确需策略发布时由已有独立审批主体 3289 实际审批，仍须验证其当前审批权限。复用既有读写来源，不补用户 read 权、不修改 1040 原条件、不授物理执行控制或结果处置权限。
- 新建一个 `review-20261110-dispatch-*` 平台任务、一个平台链、一份发布版本，使用一个 TASK 节点（图模型需要时含 START/END），最多两个独立运行、每个 TASK 最多 attempt 1。任务仅 `shell:localSshVerification`、空业务参数、无自动调度、无 COVER、无业务失败重试。定义/图/运行及任务实例具体 ID 在执行前绑定清单。
- 需要的业务动作是该对象的定义保存/发布、`platform:scheduling:chain:execute`、派生的 `platform:scheduling:task:execute`、现有 `platform:scheduling:node:trigger`，以及当前实例/日志读取。清理若使用 run-stop，其对象和动作也须提前列出；不默认扩大到其他控制动作。
- 新运行的用户委托必须由当次真实认证正式生成；原始认证与委托期限取实际服务器结果，不人为延长。实验窗口建议不超过 30 分钟，预先固定截止时间；工作负载有限权限若获合法配置，也只覆盖上述新对象和必要动作，不能恢复旧来源或旧执行。
- 准备阶段先核对注册能力、SSH 服务、对象修订、完整请求 JSON、最终动作配置、双主体策略、审计/清理权限和截止时间，全部满足后再开始有限窗口。

## BLOCKED 与恢复分别证明什么

**永久拒绝停止重试是本目标。** 若新运行已持久化并处于合法待派发状态，可通过正式停用该专用任务自然产生 `EXECUTION_TASK_UNAVAILABLE`，或让原有限用户委托自然到期后首次到达派发。期望技术 BLOCKED、重试计数停止增长、无 handler/租约/占用/结果；均不需要损坏数据库。停用会推进 task revision，重新启用也不能使原委托重新有效，因此该用例只能验永久阻断与恢复拒绝，不能验正向恢复。

现有 SSH 验证脚本立即完成，没有延时/暂停参数。普通提交会安排 afterCommit 派发，不能依赖“赶在 Worker 前停用”的竞速作为确定性验收。若后续选择该方案，需要明确、安全的准备门：例如同一 dev 生命周期拥有者通过现存 `scheduling.worker.enabled=false` 暂停派发，完成正式提交及专用对象停用后再恢复；必须预先审查全局影响与窗口、保留原认证期限，不能临时另起服务或改表注入状态。本次未切换该配置。

**恢复入口不是无条件复活。** [SchedulingDispatchDiagnostics.java](../../../tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/service/SchedulingDispatchDiagnostics.java) 60–79 行仅允许既有 node-trigger，锁住同一 PENDING 未占用且无 handler 的尝试，在 READY 分支也校验原委托；BLOCKED/RETRY 清理诊断前后分别校验原 `DISPATCH`、`FINAL_COMMIT`，不 capture/derive/renew。

所有 BLOCKED 原因并非都永久破坏原委托。一个语义可达的可恢复情形是：原身份、来源证明、固定输入、定义修订及期限始终有效，但当前发布策略对这个具体实例存在显式 DENY；随后经正式发布撤除该 DENY。[JdbcDelegationCurrentAuthority.java](../../../tiny-access-control-spring/src/main/java/com/tiny/platform/core/oauth/security/pbac/JdbcDelegationCurrentAuthority.java) 171–201 行固定原来源全集，242 行读取最新发布策略；没有要求当前策略 epoch 必须等于捕获时 epoch，因此当前拒绝消失后仍需重新做完整允许裁决。BLOCKED 不自动恢复，由有权操作者 node-trigger 才能推进。

这只是可达性证明，**不是当前可立即执行的恢复验收**：Policy 模型 182–193 行没有 startsAt/endsAt，调度资源也没有可配置的可信时间事实，不能编造“DENY 自然到期”。构造该用例需先得到合法有效的新原委托、安全待派发门，以及仅目标实例 DENY 的正式发布/撤除两个审批；删除规则前必须有确定清理方案。旧来源撤销后重授、重新登录、更改 task revision、刷新委托或复制 claims 都不属于同一个原委托恢复。

当前单元/服务回归已经覆盖实际复合恢复→重新 reserve 链及过期 403；[backend-tests.json](backend-tests.json) 中 `SchedulingDispatchDiagnosticsTest`、`SchedulingDispatchRecoveryControllerTest`、`HandlerAuthorizationReconciliationTest` 是相应证据。它们不能冒充新的真实授权运行、SSH 调用或实库并发验收。

## CAS、历史与清理验收口径

- 对专用对象记录 before/after：作用域、instance/attempt、command_revision、原 subject/delegation、输入/快照摘要、dispatch_revision/state/reason、physical epoch、handler/lease/receipt/history/audit 计数。不要保存凭据正文。BLOCKED 后观察至少两个扫描周期，计数与诊断修订不应继续增加。
- 派发诊断 CAS 同时绑定上述原实例身份、command_revision、输入摘要、diagnostic revision，要求 PENDING、无占用、同 attempt 无 handler。任何新命令、输入/来源替换或已取得租约都应使旧诊断 UPDATE=0。Handler 协调还绑定 attempt、physical epoch、reconcile revision、原 delegation；类型化拒绝绑定完整原租约 JSON。检查的是技术写入不覆盖新执行，不是只有 HTTP 旧修订被拒绝。
- 真实竞争优先用两个正式客户端同一对象的旧/新修订命令，并记录实际锁等待、回执及胜者状态；不能把未发生的重叠称为 CAS 成功。要确定性命中后台读取与诊断写入之间的竞争，需要另行准备仅新对象的受控事务验证；不在 tiny_web 直接改原身份、租约或结果来注入故障。本轮只有单元 CAS 断言与只读真实库边界，未有新的受控并发写证据。
- 负向 BLOCKED 仍是业务 PENDING，不自动改成 FAILED/SUCCESS。结束后按已有正式命令停止专用运行、停用任务与链，保留实例、委托、日志、技术诊断、审计和不可变回执；有历史引用的任务不删除。任何新授权按其合法撤销入口撤回并验证失效，不能以删除审计清理。
- 若清理时原委托已过期，现有控制命令也可能拒绝；应提前验证清理权限与路径，允许以已禁用定义加 BLOCKED 历史保留收尾，不能为了“零残留”恢复旧授权或清空占用。916/920 和其处置回执始终只读。

## 本次实现复核结论

没有确认新的授权放行或后台分类遗漏。已到 reserve/reconciliation 的可信工作负载过期拒绝可以收敛到 BLOCKED；基础设施错误及未知程序异常仍 RETRY，外部 handler 不能伪造可信拒绝。已确认的未验收项是：本机有效原工作负载已不存在、合法的新登记前置未具备、无新的真实后台 BLOCKED/恢复/并发写运行证据。恢复入口有保守且可解释的当前策略重验语义，不应为了补实验而移除原来源/对象围栏或建立新的允许捷径。

即时诊断的同线程 afterCommit 延迟已实现修复并通过下述组件回归：两个提交后派发入口仅在确认提交后挂起残留事务上下文，预留失败完整回滚后，独立事务即时记录技术诊断。原业务事务未提交时仍禁止直接写诊断，原提交回滚时不派发。实际 MySQL 后台持久化和新运行时启动尚未由该组件证据证明。


## 提交后即时诊断的实现与组件验证

2026-11-10 20:09:23，主任务顺序 Maven 已通过 **27 项**：诊断 16、真实 Spring 生命周期 8、恢复控制器 3，失败/错误/跳过均为 0。见[报告与最终源码摘要](dispatch-after-commit-evidence.json)、[精简构建日志](dispatch-after-commit-tests.log)。生命周期使用真实 DataSourceTransactionManager / TransactionTemplate，JDBC 连接、repository 和业务 SQL 为内存替身，没有连接业务库。

`SchedulingService.dispatchAfterCommit` 与 `TaskWorkerService.wakeChainAfterCommit` 共用现有 `SchedulingDispatchDiagnostics.afterCommit`：仅在 Spring `afterCommit` 回调内使用应用事务管理器的 `NOT_SUPPORTED`，不在普通未提交调用中挂起事务。`failed` 先检查无活动业务事务，再以 `REQUIRES_NEW` 执行原精确 CAS，仅写 `dispatch_*` 技术列。测试证明两入口即时 BLOCKED、外层上下文恢复、回滚零派发、诊断故障只回滚独立事务、旧 CAS 不覆盖对象；原来源、对象 PEP、结果和占用未放松。

控制节点的后续实现已通过本轮统一 Maven（调度去重 64 项，见 [控制节点冻结证据](control-evidence.md)），真实启动和实库行为另验：`ChainControlRuntime` 按节点开启独立事务，锁后重读运行根、发布图、目标和上游；拒绝导致该节点完整回滚后，按原 attempt、命令修订、主体/委托、输入、节点类型/状态、childRun、租约和诊断修订 CAS 写技术 BLOCKED/RETRY。其他独立分支继续处理，扫描使用稳定游标；SUBCHAIN 创建、派生委托和父子关联仍在一个事务。上述 27 项只证明此前提交后即时诊断，不能代替本次控制节点回归。此前[4 项时序复现证据](dispatch-transaction-lifecycle-evidence.json)保留用于说明修复依据，不能当作当前延迟仍存在的结论。

迁移 518 新增按实例和父运行状态世代隔离的清理诊断，以及仅状态变化递增的 `control_state_revision`；不重置原 dispatch 诊断，不改原来源、结果或占用，不启动任务。普通终态 SUCCESS/FAILED/SKIPPED 子链不重新 claim/finish；已取消且子链已明确结束的历史节点无新清理工作时保持不动。原清理诊断存在时，只记录该次协调 DONE；未知或缺失 child 状态不得作为清理完成。原委托仍须重验，清理 BLOCKED 在实例详情独立展示，不能声称物理释放。

新增组件回归文件为 `ChainControlRuntimeTransactionTest`（事务、分支隔离、SUBCHAIN 原子回滚、JOIN 当前依赖、暂停门、历史终态不重写）、`ControlNodeDiagnosticsTest`（正常/清理阶段 CAS、世代、租约/handler 漂移、未知 child）和 `SchedulingControlCleanupMigrationTest`（DDL 契约）。这些测试使用模拟 JDBC，不连接数据库；迁移测试不证明 MySQL trigger 已运行。实际验证应先由原 dev 的 SpringLiquibase 加载 518，再只读核对列、主键和 trigger；状态变化/同状态更新的行为验证只能使用新建专用对象及明确的事务回滚，不能更新历史运行或向 tiny_web 注入故障。正式新运行的 BLOCKED/恢复/并发写仍受上述有效工作负载和授权前置限制。

最后取消补丁仅处理精确 child run 的未开始控制节点：稳定 ID 顺序当前加锁，要求 PENDING、无物理占用、无 handler、无 childRun；先全部逐对象原委托 FINAL_COMMIT 校验，再取消并失效旧控制租约，任一后续失败全事务回滚。普通终态历史与运行中的 SUBCHAIN 不进入该批取消；child 已 CANCELLED 导致原对象准入拒绝时，仍记录 CHILD_EXECUTION_AUTHORITY_REJECTED 技术阻断，不绕过准入。
