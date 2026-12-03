# 人工工作负载治理初始化：复用回执契约

2026-11-17。源码核查结论；不代表已执行初始化、撤销或真实数据库验收。本轮不新增平行回执表，也不修改历史回执。

## 正式安装

复用 `426-human-policy-governance-entitlement.yaml` 的 `pbac_human_policy_governance_receipt`。其 update/delete 触发器永久保留命令 UUID 和审查证据。

- `command_id`：本次明确审批的唯一安装命令；不同输入不得复用，关闭后不得用于恢复。
- `intent_sha256`、`snapshot_sha256`、`plan_sha256`：分别绑定完整输入、真实主体/来源快照和审核计划；仅符合摘要格式不能替代现场核对。
- `operator_identity`、`target_document`：保留真实操作人、票据、数据库/服务器/部署、冻结及依赖摘要、工作负载、治理目标作用域和固定期限。
- `result_document.entries`：每个受管角色一项，必须包含 **JSON 数字 `roleId`、`assignmentId`**；记录对应主体、角色编码、权限绑定、原生生效回执和固定期限。不得改为字符串 ID 或另起顶层集合，否则既有受管身份查询无法识别。

普通角色和导航写入、条件配置、角色分配、约束及工作流委派已按该结果形状查验回执。源码入口：`ManagedGovernanceRoles`、`RoleAssignmentRepository.findGovernanceProvisionForRoleCurrent`、`RoleConstraintMutationPolicy`。判断与变更在同事务锁角色后执行当前读，不依赖角色名称或普通角色属性。

每项业务授权仍须使用当前 `JdbcSourceAuthorizationStore.activateWithGrantLimitsAndFields` 创建独立原生生效证明；安装回执本身不充当授权允许策略。不同权限绑定使用不同激活命令 ID。新安装不得调用已退休的 legacy provision，也不得修改已有受管角色来扩权。

## 永久撤销

复用 `428-human-policy-governance-lifecycle.yaml` 的 `pbac_human_policy_governance_lifecycle_receipt`，每个角色写一条 `operation=REVOKE`：

- 每角色使用不同 `command_id`，`provision_command_id` 指向原安装；共同撤销命令/输入摘要写入结果以便关联复核。
- 精确绑定原 `role_id`、`assignment_id`、`role_code`、当前原来源摘要和真实操作人；期限已过仍允许回收。
- 同事务停用角色、撤销原分配、回收其授权配置，保存不可变技术审计和结果。必须验证原安装范围及当前来源，不删除后来重授的其他来源。
- 已有触发器阻止角色重新启用、原 ID/编码重新创建及分配重新插入/激活。撤销回执禁止更新和删除。
- 重试只能核对原命令和已撤销结果；不能凭新命令重新激活同一受管身份。普通角色接口仍不得代替专用撤销流程。

## 已有测试与本轮剩余验证

已有源代码测试覆盖普通修改/删除、权限/条件、继承、分配的拒绝及重复读隔离下的当前回执读取：

- `PlatformApprovalPbacExecutionMySqlIT.ordinaryGovernanceMutationFacadeMatrixRejectsBeforeAnyWrite`
- `PlatformApprovalPbacExecutionMySqlIT.immutableGovernanceOwnershipBlocksRemoveReaddAndFreshUnboundedGrant`
- `PlatformApprovalPbacExecutionMySqlIT.governanceOwnershipUsesCurrentReadAfterEarlierRepeatableReadSnapshot`
- `RoleAssignmentSyncServiceTest.finiteGovernanceSourceCannotBeRemovedReaddedOrAssignedToAnotherActor`

这些是可复用的测试位置，**本核查没有重新执行上述 MySQL 测试**。新执行器仍需证明：完整回滚、真实停写/目标复核、两名主体分工、当前授予上限、同事务生效/审计、撤销幂等和旧来源不复活。线上服务来源提案继续由不同的真实主体审批；安装资格不等于服务提案已批准。


## 本轮显式导航契约与只读预检（2026-11-17）

安装计划分别携带 proposerNavigation/reviewerNavigation 的完整 selectedKeys 和 catalogRevision，无默认节点。SNAPSHOT 使用当前 JdbcRoleNavigationStore 导出目录及指纹；同事务保存前复用 RoleNavigationCatalog 的启用状态与父链校验，并按现有分组要求，仅核验该新角色明确的治理动作。目录遵循 RoleNavigationGrants.prove 的结构语义，不借历史目录要求额外授予租户业务操作；运行时显式拒绝仍保留。

当前真实目录只读核查：

- 提案人最小选择：MENU:312、MENU:4411、UI_ACTION:9897、UI_ACTION:9898、UI_ACTION:9900。
- 审批人最小选择：MENU:312、MENU:4411、UI_ACTION:9897、UI_ACTION:9899。
- MENU:4411 是“策略发布”，要求 platform:policy:read 或 platform:workload-source:read；工作负载读取满足后一组。该页面没有额外直接 API 依赖。
- MENU:312 是结构目录。其历史 system:tenant:list 要求不构成新角色业务授权需求。
- 四个工作负载入口对应读取、提案、独立审批、撤销，无额外业务动作。以上 ID 只是本次证据，不写死在工具内；安装仍须绑定实时目录修订。

不可变安装回执保存确切导航选择及修订。永久撤销只锁定原角色、逐项删除原回执选择并以修订号 CAS 推进，避免后来目录漂移阻断清理；重复撤销核验空选择及原修订+1。CLI 回滚指纹覆盖 role_navigation_grant、role_navigation_revision、role_navigation_receipt。

验证：使用原 dev 命令 classpath 执行工具 javac（退出0），三个无数据库测试分别通过22、18、19项，共59项。覆盖回执身份、原来源、期限、明确选择、父链缺失、目录指纹漂移、缺少业务动作及 CLI 严格字段。首次测试发现辅助断言未捕获目录校验的 IllegalArgumentException，已修正并完整重跑。

证据：[纯测试日志](human-governance-navigation-pure-tests.log)、[目录只读记录](human-governance-navigation-catalogue-readonly.json)。这些不代表离线实际安装、正式回滚验证或页面成功；本次未创建角色、未写授权、未启动授权窗口。


## 真实维护前置二次核查

再次发现并修复两个会阻断真实执行的入口问题：纯计划原仅允许 standard_cluster/owned-mysql，与本机 CLI 强制 local-dev 不一致；ps 行切分多转义导致真实进程清单无法解析。现已通过真实 CLI JSON 解析后完整计划校验，并保留 local-dev 实际执行必须使用 LocalHumanGovernanceFence 的限制；真实 ps 的964行和本机 UUID 均解析成功，且正确识别后端仍运行（因此没有执行维护）。

当前只读事实：1481/3289 均为有效、未删除、ACTIVE 平台身份，具有 GLOBAL/PLATFORM 强失效世代；四项工作负载治理权限主数据均启用。当前策略 epoch17，操作注册配置 revision10；未发现本协议的已安装回执。数据库账号具有 PROCESS/EVENT/TRIGGER 可见性，无启用事件。仍有运行后端会话，不能把本次检查当作停写完成。实际25个相关触发器通过维护工具的写表边界检查。

[计划模板](HUMAN_GOVERNANCE_PLAN_TEMPLATE.NOT_EXECUTABLE.json)只列出已确认主体、导航及能力，明确标记不可执行。新审核票据、新命令、精确预留任务/行/输入摘要、实际固定时间、停写排空证明、真实 actor/catalog 快照和完整运行依赖摘要仍必须现场取得；没有填造摘要或消费旧许可。

前向执行必须先完成当前业务用户的 generate/create 及最终 read/delete 清理来源核查、正式固定计划与到期预算，再停写收集真实快照，执行完整回滚并核验before=after，然后对同一精确计划提交。撤销需单独新鲜停写清单和运行摘要、原 provisionCommandId/inputSha256、逐角色原来源/分配/导航修订及独立完整回滚证明；过期不阻止回收，不能删除原回执或恢复旧来源。正常运行时的数据清理必须在服务来源撤销前完成。

证据：[真实资格及触发器只读清单](human-governance-install-preflight-readonly.json)、[本机清单解析](human-governance-host-inventory.log)、[触发器边界](human-governance-trigger-inventory.log)。未停止后端、未执行离线回滚事务、未安装授权。
