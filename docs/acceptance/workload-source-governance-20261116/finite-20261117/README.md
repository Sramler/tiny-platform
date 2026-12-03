# 有限真实验收记录与操作器

`formal_console.py` 是本轮独立 Session/CSRF 操作器，不沿用旧验收许可。导入、编译、测试均不发 HTTP。用户许可见父目录 `finite-acceptance-approval.json`；权限 ID 和原有 UNRESTRICTED 授予能力读取证据见 `formal-preflight.json`。

## 当前结果（按journal及只读证据）

本轮窗口为上海时间2026-11-17 **00:55:28—01:25:28**，已开始且不重置。许可见父目录`finite-acceptance-approval.json`及本目录`generation-supplement-approval.json`。

- 角色：管理员4254、审批人4255；管理员GRANT申请52已独立审批APPLIED，分配4315。两角色治理权限和展示配置保存200。
- 生成准备：固定commandId `763d7c08-a6f8-463a-875f-1e2becc4d279`，错误DTO返回400；`corrected-prepare-zero-row-proof.json`确认该命令的preparedRows=0、generationRows=0后，修正DTO使用同command返回200。previewId `80b6fd26-5f67-43c5-bb26-9ea85d6da868`，到期上海时间01:05:51.527894；内部预留job/行范围来自只读准备正文，只代表PREPARING预留任务，不代表已commit或运行生成。公开inputHash与内部生成计划inputHash分别保留，不混为同一字段。
- 审批人分配：正式GRANT提交返回403 / `AUTHORIZATION_EXPIRED_BEFORE_COMMIT`。`unassigned-reviewer-proof.json`确认4255/3289分配0，待批或已生效申请0。固定1秒提交期限已修复并通过定向回归；本记录不将代码修复当成实际正向通过。
- 管理员清理：REVOKE申请54已APPLIED，目标原分配4315/revision1；4254导航清空200、权限清空200、停用204。
- 审批人清理：4255导航清空200、两项权限清空200、停用204。成员读取接口403未补权；以新鲜只读数据库零分配、零待批或已生效申请证据确认无需撤销分配，清理仍执行正式写接口鉴权，未伪造审批回执。
- 最终只读核验：见 `finite-final-readback.json`（上海时间01:09:06）。4254/4255均停用，权限/导航/分配均0；申请52/54均APPLIED且54精确撤销4315。唯一准备回执READY但已自然到期；预留生成记录PREPARING、staged_rows=0、delegation_id为空，没有commit或运行，保留审计记录。测试行0，服务来源0、服务提案0，策略版本仍17。
- 尚未执行：服务来源提案/批准发布、生成commit、后台实际两行生成、服务来源撤销。没有这些证据，不能交付为整体闭环完成。

## 操作器约束

本轮已采用获批的“先有限generate授权并固定计时，再prepare”的补充顺序，不能重新调用旧`start`开启第二个窗口。审批人为独立3289；正式清理只撤销本轮精确分配、清空两新角色授权和展示、停用角色保留历史。不得重用旧来源或为失败重启期限。

所有请求回执写`journal.json`，不保存密码/Cookie/CSRF。未收到HTTP响应时保留unresolved阻止后续写入，需读取对账；有现存journal不能重新初始化覆盖。HTTP非成功不自动重试。最终仍需根worker复核主体、到期时间、精确授权条件和清理残留；脚本不是授权凭证或验收结论。

验证：`python3 docs/acceptance/workload-source-governance-20261116/finite-20261117/test_formal_console.py`，18项本地guard测试通过，未调用服务。

## 准备命令与后续治理授权的隔离核查

初始403和空角色状态属于早期历史证据；补充许可已获批准且已实施。当前授权与清理状态以上节为准。

已核对 `NativeDemoUsageAuthority.captureSourceHash` 只纳入 generate/create 的当前来源和原始认证；准备消费同时核对 source_hash 与 release_epoch。后加完全独立的 workload 治理动作及展示关系不会由其本身改变这两个动作的来源证明：role_permission INSERT仅推进新关系的世代，不推进角色身份世代。不能在prepare后改变generate条件、回执、角色启用状态、分配/期限、原认证或发布策略版本，也不能另加generate/create来源。

该结论是代码证据，不是实际commit通过。补充范围已获批准；提交仍须保留原generate/create证明并在commit前只读比对；任何漂移都拒绝本次提交，不重新prepare第二个任务，也不延长300秒准备期限或30分钟授权期限。


## 已批准的原用户 generate 补充模式

补充许可`call_29585d25c23345d6b7d28c580dd0a0dc`已用于本轮原空角色4254/4255。`begin_generation`在首次授权写前固定了本轮30分钟；该初始化步骤已执行，不能重做或重置期限。以下说明为已批准操作模式，不是新一轮执行指令。

先独立分配admin角色，再`prepare_generation(first_date,days=1,rows_per_day=2)`；只尝试一个生成命令。只读数据库固定job/rows后`bind_prepared_generation(prepared)`绑定原public回执，禁止调用旧`start`重新计时。之后原`save_grants`追加治理权限，不修改已有generate关系/条件；所有grant/assignment/service使用原截止。`clear_role('admin',...)`自动将新增generate纳入清理。原create依赖既有权，不新增。补充模式已发生实际HTTP请求，结果以上节和journal为准；18项本地guard测试仅证明操作器保护逻辑，不替代实际闭环。

## 尚未完成：精确单任务审批与短期执行确认的衔接

当前单任务范围需要 prepare 后生成的 jobId、保留行编号和输入摘要；随后再建立精确授予上限、独立角色分配与工作负载来源双人审批，均占用同一不可变 300 秒准备窗口。代码审查不能证明完整人工治理流程可稳定在该窗口完成，本轮未将其标记为闭环通过。不得延长或重签原准备回执来掩盖该可用性问题；后续需明确业务计划审批与短期执行确认的衔接设计。本轮不新增该产品流程、不更改 300 秒期限。

另确认后台 `NativeDemoUsageAuthority.heldDelegated` 存在额外固定 1 秒事务期限。已改为原委托、原认证授权及原用户来源实际截止的最小值；原工作负载来源重验、对象 PDP、显式资源二次验证与提交期限检查保持。定向测试及真实执行结论由本轮最终回归记录汇总，不能据此宣称后台实际派发已验收成功。

## 最终回读与期限修复边界

[最终回读](finite-final-readback.json)确认服务来源/提案0、业务行0、策略版本17；仍保留过期READY准备及PREPARING预留job（staged=0、delegation=NULL）。这些残留不是有效执行授权，也不是“记录全为0”。

[deadline-tests.log](deadline-tests.log)记录4类共19项（4+4+2+9）定向回归通过；委托路径同类1秒残余也已修复并回归通过，尚无新的后台commit或服务来源正向发布证据。

## 最终回归与页面

- 审批期限与请求契约：4类19项通过，见 `deadline-tests.log`。
- 委托期限、原确认过期、字段权限与请求契约：4类19项通过，见 `delegated-deadline-tests.log`（两轮共有2项请求契约重复运行，不能按38项唯一测试计数）。
- 实际浏览器撤销后仍显示策略版本17及原策略页面，工作负载临时页签不再显示，截图 `admin-after-revoke.jpg`。页面观察不替代写接口拒绝证明。

最终代码已由原dev DEBUG命令重启加载（PID97103，01:12:21启动成功）。正常登录后1481和3289的工作负载来源读取均403，见 `final-restart-revoked-read.json`。没有重新授予、延长窗口或执行第二个生成命令。

## 继续收敛：分页与正式计划响应

- count/候选分页使用同一RR快照；仅当前页生成记录与主键行按固定顺序持锁，再做原过滤、对象及字段校验，漂移拒绝而不补扫。`demo-list-readonly-lock-proof.json`证明真实SQL及generation共享/排他锁冲突、回滚后释放；当前无业务行，尚不证明非空分页锁范围。
- generate准备响应新增服务端只读generationPlan，区分公开确认摘要与内部计划摘要；原300秒及commit两ID不变，未来无需查库拼装审批范围。前端拒绝不匹配或过期摘要，不把摘要当授权。
- 完整回归见 `page-plan-test-summary.json` / `page-plan-complete-tests.log`；前端39项及type-check通过。扩展测试发现并修正旧事务夹具、517历史输入夹具及混合mock maker零调用断言，未降低生产鉴权或修改已执行迁移。
- 单任务精确验收需要在原确认窗口完成治理；这是本轮精确范围的衔接限制，不据此认定所有预先治理工作负载均需新增长效计划产品。新有限窗口方案在 `../next-finite-review/PLAN.md`，尚未获新许可、未执行。

最终原dev PID1942于01:28:50启动。实际浏览器以1481/PLATFORM进入演示数据页面，可查看与可编辑两次GET均200，空列表与分页正常，见 `page-plan-live.json` 和 `page-plan-live-empty.jpg`；非空页与实际后台生成尚未完成。后端最终19类90项、前端39项、type-check通过；操作器及独立契约合计24项通过，见 `../next-finite-review/operator-tests.log`。新窗口许可正在等待，未创建新来源。
