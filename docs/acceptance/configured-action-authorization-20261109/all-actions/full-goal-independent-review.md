# 全目标独立交叉核查简报

2026-11-10。本简报只读核对已保存的测试、迁移、真实 HTTP、锁观测、保护数据回执及有关代码，并复跑无数据库访问的生产策略内核探针；结合本轮会话对有限处置的批准信息，没有重新运行 Maven、执行数据库写入或修改业务代码。**API 入口契约、正式迁移、定向回归和字典展示修复已有通过证据；916 / 920 的正向处置及其有限来源的完整治理闭环仍未完成。**以下数字按各自证据范围记账，不等同全业务授权验收完成。

| 核查项 | 已通过的证据 | 结论边界 |
| --- | --- | --- |
| API 复合要求正式迁移 | [真实启动](full-goal-final-restart.json)及[迁移回读](full-goal-migration-readback.json)确认 511、512 已由 SpringLiquibase 执行。512 涉及 72 个端点，requirements 从 72 增至 192，新增 120；原 requirement ID、主引用、分组及否定保持，修订各推进一次，当前关系与不可变回执一致。 | 迁移持久化与关联完整性通过；不把载体要求登记当作业务允许。511 回执结构存在也不等于已完成结果处置。 |
| HTTP 入口契约覆盖 | [最终清单](full-entry-contract-final.json)共 1607 条 API：1585 已审核、2 条认证协议、20 条非运行模板；无效 0、未审核 HTTP 0。[独立范围复核](full-entry-contract-scope-review.json)确认 428 个实际 HTTP 执行点均有检查声明，适用绑定点集合一致。 | 共注册 523 个执行点、454 个有独立入口检查；其余 69 个已分类为条件阶段、委托、内部或技术生命周期，不能说成 69 个未审 HTTP，也不能说它们均完成真实运行验收。 |
| 后端与前端回归 | [定向门禁](full-goal-final-test-receipt.json)：44 类、423 项，失败/错误/跳过均 0，内含 12 项真实 MySQL。[后续增量回执](disposition-final-test-receipt.json)：后端 43 项均通过，面板 21 项通过，类型检查退出 0。 | 43 项与 423 项重叠，不相加为独立总数；后续 Controller/处置可用性以增量及最新 HTTP 回执为准。21 项组件测试不等同真实浏览器正向处置。结果绑定脏工作区源码指纹，不宣称最终交付 SHA 全绿。 |
| 工作流分页锁收窄 | [12 个真实 MySQL 案例](workflow-query-lock-mysql.json)全部执行、0 跳过、全部回滚。五个非空 PLATFORM 案例各返回 1 行，观察到选中对象及必要直接关联对象的主键共享记录锁。物化前后整数 JDBC 表示差异引起的错误 409 已修复并通过复验；完整事实漂移仍拒绝，详见[锁审查](full-goal-lock-review.md)。 | 技术 SQL 使用 `TRUE` 谓词，**技术 SQL 锁证明不能替代当前主体的对象鉴权证明**。七个空作用域只验证计数、SQL/执行计划与零返回行，**不证明非空锁行为**。本批也不证明真实并发撤权或任意页规模。 |
| 工作流实际读取 | [真实 Session 请求](workflow-query-http-live.json)中任务、定义、实例、历史实例均 200；历史任务补齐必填参数后[独立补验](workflow-history-task-http-live.json)为 200。 | deployment 的 403 经[诊断](workflow-deployment-scope-diagnosis.json)确认为 TENANT-only 入口对 PLATFORM 的正确作用域拒绝，尚未进入业务来源评估；不能推断缺权或以补权修复。TENANT deployment 正向读取未由此证明。 |
| 字典三个导航入口 | [正式保存及页面回读](dictionary-display-repair.json)确认角色 1040 仅增加 UI_ACTION 9435、9436、9437，revision 25→26；三个页签和四个实际读取接口通过。[保护对账](dictionary-display-protected-after.json)仅导航新增 3 行，九类集合原有行均无修改或缺失。 | 没有增加业务权限、来源、条件或角色分配，没有修改账号。首次整页启动的身份/作用域漂移经正式“重新尝试”恢复；此项仅证明字典展示及已列读取接口。 |

迁移及只读复核绑定实际 `tiny_web`，server UUID 为 `dc67ad14-9914-11f0-8286-9863279b9310`。[迁移保护对账](full-goal-migration-readback.json)将上述三条导航新增明确归于此前正式展示授权保存；511/512 没有借迁移增加业务授权。旧阶段文档中的 1181 条未审 API 等数字不用于本简报的当前结论。

916 / 920 的最新实证仍是正确拒绝，而非处置成功。[最新 HTTP 与前后对账](scheduling-disposition-live-final.json)来自 PID 95856：两条摘要 GET 均 200，物理控制关闭、`allowedActions=[]`、`pendingResult.eligible=true`；提交完整当次快照后两条 POST 均为 `403 / REQUIRED_ATTRIBUTE_UNKNOWN`。两者为 standalone 实例，当前三份平台 TERMINATE 来源要求已知非零 `chainId`，缺失事实在 NOT 下仍为 UNKNOWN。原结果、输入、租约、回调摘要及 attempt/epoch 不变，实例仍 RUNNING、`consumed=0`、`execution_active=1`，控制命令、处置回执及采样处置日志均为 0。摘要可申请性不代表对象已获授权。

[原绑定独立复核](scheduling-original-binding-review.json)又确认：916 当前资源 revision 为 4、920 为 2，原委托均为 1。完整输入摘要及身份/作用域/租约等值检查通过，仍不能消除资源修订漂移。因此复用完整 `requireBinding` 的“原委托过期诊断”不能解决这两条遗留；本轮没有新增弱化诊断协议，不从 claims 回填 expected revision，也不省略该校验。

用户本轮已批准为这两条结果准备有限处置，当前状态是**正在正式准备，尚未验收完成**。[提案文件](scheduling-disposition-scoped-proposal.json)记录准备时的未保存草案状态；会话批准不等于系统内独立审批、保存、激活或执行回执。拟议边界为新专用来源、主体 1481、PLATFORM、仅实例 916/920 的 attempt 1 / epoch 1 及 `RESULT_DISCARDED_ISOLATED`，最长 30 分钟；不复活旧来源。其允许效果仅为停止接受/重试固定结果并记录保留占用的 BLOCKED 处置，不确认物理退出、不释放占用、不接受旧结果、不启用任务、不改写实例成功/取消状态。

准备过程还有两个已核实的具体阻塞，不能宣称该草案已可经现有正式流程执行：

- **有限期载体缺口。**[普通平台角色申请 DTO](../../../../tiny-access-control-web/src/main/java/com/tiny/platform/application/controller/role/PlatformRoleAssignmentRequestController.java)没有 start/end 字段并拒绝未知字段；[分配同步](../../../../tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/role/service/RoleAssignmentSyncService.java)将结束时间写为 `null`。该路径尚不能表达服务端最长 30 分钟的有效期；事后人工撤销计划不能证明已具备该期限约束。
- **同动作 UNKNOWN 叠加。**[原来源事实](scheduling-disposition-source-check.json)与[当前 PDP](../../../../tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyDecisionPoint.java)表明，既有来源仍参与评估，缺失 `chainId` 的 UNKNOWN 不会被新增来源的 TRUE 消除。使用已有生产编译类复跑[最小探针](/private/tmp/DispositionSourceCombinationProbe.java)，916、920 均得到 `proposedOnly=ALLOW`，而 `existingPlusProposed=INDETERMINATE / REQUIRED_ATTRIBUTE_UNKNOWN`。这是无数据库访问的内核反例，不是新来源的真实保存/激活验证，也不是新来源继承了旧发布允许条件。不能通过省略当前来源、伪造链事实或弱化 UNKNOWN 语义消除该反例。

尚未完成或尚无本批证据的事项：

- 新有限来源的正式保存、独立审批/激活，两条命令基于提交当时快照的正向结果、不可变回执和保护数据对账，以及随后撤销新分配/来源的收尾。目前不能预记其中任何一步已完成。
- 916 / 920 的可信物理退出及占用释放不在上述有限处置效果内；已有 `local_exited` 或 handler SUCCESS 不能替代原执行器、原 attempt/epoch 的退出证明。
- 全动作的真实允许/拒绝矩阵、非 HTTP/gRPC/Worker 生命周期、真实并发处置与回调竞争、相关完整浏览器联动，不能由 0 未审 HTTP、mock 回归或这批技术锁测试推得已验收。独立拒绝审计持久化也未由采样处置日志为零得到证明。
- 最终交付 SHA 及对应验证仍需单独绑定；本简报记录当前回执，不把未提交工作区验证扩大为干净提交的全量通过结论。
