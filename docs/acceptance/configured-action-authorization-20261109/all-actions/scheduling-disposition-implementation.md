# 未接受调度结果的正式处置与执行契约

本轮实现“放弃结果并保留占用”，不把它当作远端终止、业务成功或历史实例完成。原 [916 / 920 可行性核查](scheduling-disposition-evidence.md) 的物理退出缺证结论仍有效。511 已随真实 SpringLiquibase 启动执行；独立行政处置的后端 43 项、面板 21 项及类型检查通过。最新重启后的真实 HTTP 负向与受保护数据回读也已通过；**916 / 920 仍未处置，执行占用继续保留**。

## 正式处置

- 使用已有 `POST /scheduling/execution-log/{instanceId}/control`，明确 `action=TERMINATE`、`resultDisposition=DISCARD_AND_ISOLATE`、原因与命令 ID，同时提交控制版本、attempt、执行 epoch、账本修订和结果摘要。GET 摘要的 `eligible` 只说明状态满足申请条件，不是授权结论。
- [HandlerResultDispositionService](../../../../tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/service/HandlerResultDispositionService.java) 独立于 `scheduling.execution-control.enabled` 注册，在自有事务中锁定精确原对象，执行当前独立 TERMINATE 来源、真实对象 PBAC 以及提交前复核。不存在的 `chainId` 保持未知；幂等重试仍复核当前来源与原快照。命令及回执查询以 `scope_id` 完整唯一键定位，同时复核租户；缺失键只保留相应唯一索引空隙保护。
- [Controller](../../../../tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/controller/HandlerControlController.java) 使用独立服务处理明确的结果处置意图；GET 在既有 `withLogAccess` 日志来源及对象 PEP 后附加只读摘要，返回摘要标志和结果哈希，不返回原委托材料或结果正文。物理控制关闭时仍保持 `enabled=false`、不提供物理 `allowedActions`；普通 PAUSE/RESUME/TERMINATE 路径仍受原开关约束。处置成功后的状态读取仍走日志读取 PEP。
- [511 结构迁移](../../../../tiny-platform-boot/src/main/resources/db/changelog/511-handler-result-disposition.yaml) 新增不可变回执表，绑定原输入、结果、回调及租约摘要。回执、控制命令完成、执行日志和精确 CAS 在同一事务；CAS 失败全部回滚。
- 处置仅把结果处理标记为 `BLOCKED / RESULT_DISCARDED_OCCUPANCY_RETAINED`。原 handler 观察、`result_json`、`consumed`、实例状态、原执行委托与 `execution_active` 均不改变。回执明确 `physicalExitConfirmed=false`、`occupancyReleased=false`。
- [HandlerExecutionService](../../../../tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/service/HandlerExecutionService.java) 在原执行行锁内以 `FOR SHARE` 当前读取精确作用域回执，避免旧 RR 快照漏读已提交处置；旧回调、排队中的协调任务及租约恢复不能重新接受该结果，诊断更新也不能覆盖新的 BLOCKED 修订。这仅隔离该结果的处理，不保证其他任务或并行任务被隔离，更不释放占用。
- [操作面板](../../../../tiny-scheduling/tiny-scheduling-ui/src/components/ExecutionControlPanel.vue) 在物理控制关闭时仍展示 `pendingResult`，处置按钮继续要求当前 TERMINATE 权限、当前展示配置及相同 attempt。原因和确认均需人工提交；403 保留草稿、不会自动重发；物理控制关闭时也不会因展示行政处置而开始轮询。

## 916 / 920 的当前来源与合法路径

2026-11-09 23:42:56 +08:00 的[独立只读核查](scheduling-disposition-source-check.json)绑定 `tiny_web` / `dc67ad14-9914-11f0-8286-9863279b9310`，使用 RR 只读事务后回滚，没有业务写入或锁定读：

- 916 / 920 的 `chain_id`、`chain_run_id` 均为 NULL；仍为实例 RUNNING、`execution_active=1`、handler SUCCESS、`local_exited=1`、`consumed=0`，处置回执均为 0。采样中的协调修订为 746；后台协调可继续推进诊断修订，提交必须使用当次 GET 的完整快照。
- 全部 PLATFORM `platform:scheduling:execution:terminate` 绑定仅有 51214、51622、51976。三者原生条件及已激活允许策略都要求 `not(equal(RESOURCE.chainId, Text("0")))`；51976 还要求主体 1481。条件修订/摘要、来源世代、授权摘要及不可变激活回执均一致。1481 当前有效角色闭包命中 assignment 4212 → role 1040 → binding 51976。
- [事实构造](../../../../tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/service/HandlerResultDispositionService.java)不为 NULL `chain_id` 写入虚构值。[条件内核](../../../../tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyModel.java)将缺失属性的比较判为 UNKNOWN，NOT 仍保持 UNKNOWN；[最终 PDP](../../../../tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyDecisionPoint.java)拒绝 `REQUIRED_ATTRIBUTE_UNKNOWN`。不能把它解释成 SQL/语言层面的“NULL 不等于字符串 0，所以允许”。

因此，**当前已存在的三份平台 TERMINATE 配置都不能合法处置这两份 standalone 结果**；换用其中另一角色或主体也不能补足缺失的链事实，TENANT 来源不能跨作用域授权它们。新行政入口使正确授权的对象具有申请路径，但 `eligible=true`、物理开关状态、权限码出现在列表或现有链对象授权均不能替代这两份对象的最终允许。未发现可直接完成 916 / 920 的既有合法路径；本轮不补权、不恢复旧来源、不启用任务、不制造 `chainId` 或终态。即使另有合法来源允许 `DISCARD_AND_ISOLATE`，成功也仅停止接受/重试该结果，不能使 `execution_active` 归零；释放占用仍缺原执行器、原 attempt/epoch 的可信物理退出证明及对应正式处置链。

[修复前 GET](scheduling-disposition-live-before.json)曾在物理控制关闭时只返回 unavailable，没有 `pendingResult`；该证据证明旧可用性问题，不能代替新协议的负向验收。

[最新真实 HTTP 证据](scheduling-disposition-live-final.json)来自重启后的 PID 95856，采样于 23:43:05 +08:00，主体 1481 / PLATFORM：两条 GET 均 200，`enabled=false`、`allowedActions=[]`、`pendingResult.eligible=true`、`occupancyRetained=true`；随后按各自当次完整摘要明确提交新处置命令，两条 POST 均为 `403 / REQUIRED_ATTRIBUTE_UNKNOWN`。请求前后原结果/租约/输入/回调摘要、attempt/epoch、实例/handler 状态、`consumed`、`local_exited` 和占用完全相同；处置回执、控制命令及采样处置日志计数均为 0，事务内 DRAFT 未留下记录。这证明新入口可达且最终对象拒绝生效，没有通过关闭物理开关绕过授权，也没有正式处置这两条结果。

## 技术协调停止的设计复核

[原委托绑定只读复核](scheduling-original-binding-review.json)确认：916 当前任务修订为 4、920 为 2，两者原委托修订均为 1；原输入哈希、主体/作用域/对象及持久租约关系一致，但不能抵消独立修订漂移。租约 JSON 的实例 ID 为字符串，按规范文本比较一致，不属于身份漂移。

当前协调先在任务停用检查处拒绝，尚未进入原委托固定期限验证，故继续记技术 RETRY。公开 `revalidate` 在未过期时还会执行业务授权，不能用作纯诊断接口；即使拆出不作允许判断的事实读取，完整 `requireBinding` 仍会因上述修订漂移拒绝。本轮不从原 claims 回填 expected revision、不省略修订比较、不把普通拒绝或重试次数推为永久过期，也不为这两条历史数据新增更弱的诊断协议。技术协调仍未停止；停止技术重试、正式放弃结果与物理退出/释放占用是三个不同结论。

用户随后明确批准了一次不超过 30 分钟、仅主体 1481 和实例 916/920 的精确行政处置来源，要求 3289 独立审批并在完成后撤销；[条件草案](scheduling-disposition-scoped-proposal.json)仍是准备材料，不是已保存/生效证明。该后续批准不改变前述原委托绑定复核结论，也不授权修改原委托或释放物理占用；正式保存、激活、正向处置与撤销须分别留存回执。

## 调度入口契约

[SchedulingOperationContracts](../../../../tiny-scheduling/tiny-scheduling-api/src/main/java/com/tiny/platform/authorization/contracts/SchedulingOperationContracts.java) 将 87 个原未审核 HTTP 执行点补为明确检查声明。连同已有 6 个物理控制点，共 93 个 HTTP 点；另有 18 个内部点（节点/边变更、自动激活、COVER），总注册点 111。登记不是新增授权或运行验收。

| 入口 | 当前调用人的必要检查 |
| --- | --- |
| 列表、详情、任务类型、运行查询、视口、运行暂停/恢复 | 主动作逐对象执行；不额外要求独立列表或详情动作 |
| 任务新建/编辑 | 普通定义仅主动作；启用自动调度才追加激活与执行；COVER 才追加覆盖控制 |
| 链定义新建/编辑 | 启用已配置的定时调度追加激活；确有当前发布图才捕获图执行及实际任务/COVER 闭包 |
| 版本新建/编辑/发布/删除 | 按真实图差异逐节点/边检查；保留任务和子版本引用读取；发布替换旧 ACTIVE 才检查归档，修改正文才检查更新，启用自动调度才捕获执行 |
| 手动执行 | 当前提交人捕获固定图及实际任务/COVER 闭包；原始认证、委托、工作负载双策略另验 |
| 原生运行/节点控制 | 当前控制动作检查所有受影响对象；继续执行重验原提交者委托，不把控制权推成新的 execute 授权 |

条件分支保留明确服务器谓词，不能把全部条件动作无条件并入普通编辑，也不允许客户端选择跳过。对应实现为 `JdbcSchedulingTaskCommands`、`JdbcSchedulingChainCommands`、`SchedulingChainVersionTransition`、`SchedulingChainGraphAuthorization`、`SchedulingGraphDelegation`、`SchedulingInstanceAuthorization` 和 `JdbcSchedulingRuntimeCommands`。

## 当前验证与限制

- [最新后端定向日志](/private/tmp/tiny-full-goal-disposition-availability-tests.log)：`HandlerResultDispositionTest` 24、`HandlerReconciliationBoundaryTest` 15、`HandlerControlControllerTest` 4，共 43 项，0 失败/错误/跳过，`BUILD SUCCESS`；SHA-256 `ba7e8167b340b124e864d0de9b4efe44347172116812f26b0aa91a8111e35cde`。覆盖物理关闭时的读取/独立处置 403、日志拒绝后不读取摘要、缺失链事实、当前来源撤销、提交前过期、精确 CAS、幂等、旧快照回调和回滚。JDBC 使用受控响应，不是真实库竞争测试。
- [面板日志](/private/tmp/tiny-administrative-disposition-panel-test.log)21 项通过，SHA-256 `f0296de7e729fef1957dfb52916d29ae80496ae229fdc8baeffae910120557e5`；[类型检查](/private/tmp/tiny-administrative-disposition-ui-typecheck.log)退出 0，SHA-256 `849f148c301defb30adb7cfd48b0c0fc9dccadb26d80dc1b316ae07fb9977540`。覆盖禁用物理控制、人工确认、权限/展示撤销、历史 attempt、拒绝保留草稿和无自动请求；不等同真实浏览器验收。
- [最终定向批次日志](/private/tmp/tiny-full-goal-final-tests.log)中的 `SchedulingEntryContractTest` 9 项通过，交叉验证声明与图差异、实际嵌套图委托捕获；该批次早于独立行政入口可用性修复，不将其作为最新 Controller 的运行证据。
- [真实迁移回读](full-goal-migration-readback.json)确认 511 于 23:19:18 执行、唯一键/生成作用域列和禁止修改/删除回执的触发器存在，采样时回执表为空。结构启动成功不等于实际处置成功。
- 新协议的真实 HTTP 负向和采样受保护数据不变已核对；真实浏览器交互、正向业务处置、独立拒绝审计持久化及真实并发处置/回调竞争不由这些证据替代。未确认历史物理退出，也没有接受原结果、正式处置这两条记录或释放执行占用；不得把上述测试数量相加为全范围授权完成结论。
