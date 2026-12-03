# 授权查询锁范围验收记录

当前工作区已实施来源闭包、返回对象及受影响图范围锁定。[最终定向门禁](full-goal-final-test-receipt.json)的 44 个测试类、423 项测试全部通过，0 失败、0 错误、0 跳过，其中包含 12 个真实 MySQL 只读/回滚案例；新 dev 运行态已完成启动和工作流读取补验。**这些证据分别证明下述测试、SQL 锁和实际 HTTP 读取范围，不代表全部业务生命周期或并发竞争均已验收。**代码承载于未提交工作区，基线 HEAD 为 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`；本次结果由回执中的源码指纹绑定，不等于该 HEAD 或最终交付 SHA 的全绿证据。

| 范围 | 当前锁定与复核边界 |
| --- | --- |
| 平台授权来源、策略发布 | [来源围栏](../../../../tiny-identity-access-jpa/src/main/java/com/tiny/platform/identityaccess/infrastructure/jpa/pbac/JdbcPlatformRoleGrantFence.java)只发现并锁定明确主体的分配/继承闭包、绑定、条件及来源证明；锁后重新读取当前分配与父边，发现闭包外新增则拒绝。独立当前读取得授权事实，保留原凭据、期限及提交前检查。[策略发布](../../../../tiny-access-control-spring/src/main/java/com/tiny/platform/accesscontrol/spring/publication/JdbcPolicyPublicationService.java)分别验证双方原始凭据和来源；读取使用共享身份锚点，发布写入保留稳定身份锚点。锁定来源本身不产生允许结论。 |
| 角色约束、角色审批 | [约束快照](../../../../tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/role/service/JdbcRoleConstraintSnapshotReader.java)只读取明确根角色的继承闭包及适用的互斥、前置、人数约束；约束写入独占端点根角色，其余祖先共享，当前边漂移拒绝。[审批执行器](../../../../tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/role/pbac/JdbcPlatformRoleApprovalExecutor.java)按当前操作者来源围栏执行，审批仍有独立 grant/revoke 判断；撤销不读取新增授予效果。 |
| 组织、人员归属 | [组织查询](../../../../tiny-workforce/tiny-workforce-spring/src/main/java/com/tiny/platform/workforce/application/pbac/JdbcOrganizationQueries.java)和[归属查询](../../../../tiny-workforce/tiny-workforce-spring/src/main/java/com/tiny/platform/workforce/application/pbac/JdbcOrganizationAffiliations.java)先策略筛选，再锁定返回对象/精确归属元组并比较当前事实。[组织命令](../../../../tiny-workforce/tiny-workforce-spring/src/main/java/com/tiny/platform/workforce/application/pbac/JdbcOrganizationCommands.java)的详情读取共享租户锚点；写入仍独占租户锚点以协调拓扑。父节点不变不扫描子树；迁移节点只检查受影响子树和新祖先，保留深度/环校验、父对象读取 PEP。子范围显式使用 `idx_org_unit_parent`。 |
| 编号规则、版本、审计 | [编号查询](../../../../tiny-numbering/tiny-numbering-platform-adapter/src/main/java/com/tiny/platform/numbering/pbac/NumberingRuleQueries.java)在授权分页后只锁选中 ID，版本查询先锁所属规则再锁选中版本；锁后逐对象 PEP 和事实比较仍在，空页不锁业务行。 |
| Camunda 任务、实例、定义、部署、历史 | 五个查询执行器使用[统一分页复核](../../../../tiny-workflow/tiny-workflow-camunda7/src/main/java/com/tiny/platform/workflow/camunda7/pbac/WorkflowQueryRows.java)：快照计数/分页，基础查询块内按选中主键当前读并锁定直接关联对象，重新执行策略/请求谓词，事实漂移返回 409。保留稳定排序、来源围栏、审计和 freshness；`latest_definition` 是快照展示提示，实际启动另行重验当前版本。MySQL 物化前后 `suspended/unassigned/ended` 的 `Long → Integer` 差异所致误报 409 已修复并通过真实库复验：只接受数学值完全相同的整数表示，0/1 改变、大整数差异及字符串/布尔/浮点/小数等类型转换仍拒绝。 |
| 调度结果处置 | [处置命令](../../../../tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/service/HandlerResultDispositionService.java)锁定原实例、attempt、epoch、修订与结果/租约摘要；命令及回执查询以 `scope_id` 完整唯一键定位并复核租户。[回调/协调](../../../../tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/service/HandlerExecutionService.java)持有处理器行后当前读取回执，防止旧 RR 快照漏读已提交处置。保留独立当前 DISCARD_RESULT 来源、最终对象 PEP、幂等重验、原子 CAS/审计；放弃结果仍保留执行占用。 |

所有读写分支继续受当前身份/作用域、原凭据、来源世代、发布策略、对象事实和事务期限约束。正常读路径不以整个作用域载体数量限制一页结果；必要写入锚点、唯一键空隙锁及图拓扑协调没有被删除。锁范围改变不授予新权限，也不续签旧来源。

已核对的验证记录如下。批次有重跑重叠，**不相加为独立覆盖总数**；测试运输层受控时，仅证明实际分派/PEP/事务及 SQL 边界，不能当作真实数据库锁竞争证明。

| 验证 | 结果与证据 |
| --- | --- |
| 最终定向门禁 | [完整回执](full-goal-final-test-receipt.json)：44 个测试类、423 项，0 失败/错误/跳过，包含 `WorkflowQueryRowsTest` 27 项及真实 MySQL 12 项。[本机日志](/private/tmp/tiny-full-goal-final-tests.log)，SHA-256 `72a96f7080359dbc61a620cd3b0090bb2b37487f375fa2887107a666fa4efdc2`；回执保存各报告与源码指纹，不与此前重叠批次累加。 |
| 工作流真实 MySQL 查询锁 | [12 案例及报告摘要](workflow-query-lock-mysql.json)覆盖六种查询投影的 TENANT / PLATFORM 组合，全部执行且 0 跳过，事务全部回滚。PLATFORM 的任务、定义、实例、历史实例、历史任务五个非空案例各返回 1 行：任务/历史各观察到 1 个主键 `S,REC_NOT_GAP` 锁，定义/实例各观察到 2 个（返回对象及直接关联对象）。其余七个空作用域只验证计数、SQL/执行计划及零业务行锁，报告明确 `rowLockExercised=false`。执行计划显式采用 `FORMAT=TRADITIONAL`。技术查询使用 `TRUE` 谓词，**只证明 SQL 当前读与锁边界，不能代替当前主体的对象鉴权证明**。 |
| 工作流实际 Session 读取 | [真实 HTTP 记录](workflow-query-http-live.json)中，PLATFORM 主体的任务、定义、实例、历史实例查询均返回 200，各返回 1 行，总数依次为 3、10、3、5。历史任务首次请求缺少必填参数而返回 400；补齐 `processInstanceId` 后的[独立补验](workflow-history-task-http-live.json)返回 200，总数 1、返回 1 行。这些是实际认证 Session 的只读请求，不是以技术 SQL 的 `TRUE` 谓词模拟用户授权。 |
| 部署查询作用域拒绝 | 同批 `/process/deployments` 返回 403。[绑定、日志及源码诊断](workflow-deployment-scope-diagnosis.json)确认已部署入口仅允许 TENANT，PLATFORM 请求在业务来源/策略评估前被作用域准入拒绝，属于正确拒绝；不能据此推断主体缺少正式来源，也不应通过补权修复。TENANT 下的实际授权读取成功仍未由本批证明。 |
| 新 dev 运行态启动 | [启动回执](full-goal-final-restart.json)记录 dev 进程 `93024` 于 23:19:39.666 完成启动，真实 SpringLiquibase 执行 `511-handler-result-disposition`、`512-api-composite-execution-requirements`，累计 593 个 changeset。上述实际 HTTP 证据采于本次启动后；启动通过不等于完整浏览器联动或全部业务操作验收。 |
| 定向批次 8 | 363 项，0 失败/错误/跳过，`BUILD SUCCESS`。[本机日志](/private/tmp/tiny-full-goal-batch8-diagnostic.log)，SHA-256 `b1e93e949d003cd0966219fe78120c6211b6a0d8d0a10c7c47f80cec5ff971cd`。包含来源/约束、管理/审批/审计/租户查询、编号、调度及执行契约测试。 |
| 定向批次 9 | 71 项通过：`WorkforceExecutionLockScopeTest` 19、`HandlerResultDispositionTest` 22、`HandlerReconciliationBoundaryTest` 15、`WorkflowQueryRowsTest` 15。[本机日志](/private/tmp/tiny-full-goal-batch9.log)，SHA-256 `07afc6d80a42d5fe5c0d9ed95b37d336890bc11564522caee8d1e24034e9b2da`。覆盖新增读取锚点、精确回执锁和旧快照回调拒绝。 |
| 导出分派 | `NativeExportRequestDispatchTest` 13 项通过，`BUILD SUCCESS`。[本机日志](/private/tmp/tiny-full-goal-export-dispatch.log)，SHA-256 `d2b2c6c2dd58b8e8f341cd2f21af0ebe2bef45770c3cdbcaa5c0a228b4c1d245`。 |
| 前端类型检查 | 主任务确认 `npm run type-check`（`vue-tsc --build`）退出 0。[本机日志](/private/tmp/tiny-full-goal-ui-typecheck.log)，SHA-256 `849f148c301defb30adb7cfd48b0c0fc9dccadb26d80dc1b316ae07fb9977540`；不代表浏览器联动验收。 |
| 组织子范围执行计划 | [只读 EXPLAIN](organization-child-lock-explain-after.json)确认 `(tenant_id,parent_id)` 使用 `idx_org_unit_parent`。没有执行写入，事务回滚；执行计划不替代并发验证。 |

仍需区分的证据边界与未覆盖结论：

- [工作流真实只读 MySQL 验证](../../../../tiny-workflow/tiny-workflow-camunda7/src/test/java/com/tiny/platform/workflow/camunda7/pbac/WorkflowQueryRowsReadOnlyMySqlIT.java)的 12 项通过不等于 12 项非空行锁证明；本机七个空作用域没有真实返回行。五个非空案例证明本次 `size=1` 的当前读/主键锁行为，不能外推部署列表非空读取、任意页规模、并发撤权或对象变更竞争。SQL 技术锁证明与真实 Session 的对象鉴权证据分别记账，不互相替代。
- [已有执行计划采样](selected-lock-explain.json)中的编号根/版本为零匹配行，不能证明真实编号数据下的锁范围或并发撤权行为。定向 mock 测试也不能替代 MySQL 撤权、拓扑变更、回执插入竞争。
- 最终定向门禁及正式 SpringLiquibase 启动已有上述回执；完整前端联动、相关业务数据残留核验以及最终交付 SHA 绑定仍须分别提供证据。本机日志已在回执保留摘要，未提交工作区的源码指纹不能改称最终交付 SHA。
- 首轮916/920按历史TERMINATE来源均403 / REQUIRED_ATTRIBUTE_UNKNOWN，原拒绝证据见[历史HTTP](scheduling-disposition-live-final.json)，不改写旧来源或UNKNOWN语义。随后经明确有限授权，独立行政DISCARD_RESULT已完成两实例真实处置、幂等和同会话撤权403，见[最终记录](finite-disposition-implementation.md)及[只读回执](finite-disposition-final-readback.json)。该行政处置保留原结果与占用，不宣称物理退出或释放；实际调度按钮展示不在本次新增授权内。
