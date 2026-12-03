# Demo 后台阻断与恢复验收

当前状态：实现与集成验证中，不能声明实际后台正向恢复通过。

## 2026-11-17 正式维护入口只读实测

原dev及两个已关闭窗口的历史控制台停止后，维护CLI在实际`tiny_web`执行`SNAPSHOT / approved=false`成功（退出0），核对原始部署、完整冻结运行依赖、当前策略17、执行配置10、主体1481/3289及导航目录。没有执行VERIFY/APPLY，没有创建来源或启动授权窗口。首次30秒停机等待不足而安全停止了尝试，之后采用90秒有界等待；没有强杀数据库或绕过连接排空。

原dev以原命令恢复为PID37377，12:54:54启动成功。只读对账用户/角色/分配/业务授权/导航/业务数据计数仍为28/80/43/941/421/0。脱敏证据见[human-governance-snapshot-live.json](human-governance-snapshot-live.json)。该结果只证明实际维护读取路径，不替代新来源的完整事务回滚、提交、在线独立审批和撤销验收。

清理自身BLOCKED的显式恢复核心及离线入口已实现：沿用当前独立技术清理授权，只恢复诊断，不恢复业务执行或原委托。强制同数据源事务管理器、实际JDBC事务绑定和MANDATORY审计代理；固定维护期限受原服务来源到期及10秒事务预算限制，普通技术清理的1秒预算不变。恢复与不可变回执原子保存，完整运行围栏之后再次验证期限。

后端7类41项定向测试通过，见[测试汇总](cleanup-recovery-test-summary.json)及[日志](cleanup-recovery-tests.log)。离线CLI独立编译、12项边界、8项环境覆盖拒绝、真实Spring审计代理及本机配置导入链只读解析通过，见[CLI验证](cleanup-recovery-cli-verification.txt)。回滚指纹包含事务引擎、DDL、触发器写入闭包、操作配置版本及受影响行；不接受调用方自报工作负载凭据。

原dev以原命令重启为PID40242，13:06:08启动成功，528由真实SpringLiquibase EXECUTED。账号状态、角色业务授权、分配及导航摘要前后完全一致，业务数据与恢复回执均0，见[迁移前](recovery-migration-before.json)、[迁移后](recovery-migration-after.json)。重启后正常平台登录、现有可选绑定的“暂不设置”进入实际页面，列表GET200且0行，生成未自动获授；见[网络](post528-browser-requests.txt)及[截图](../../../output/playwright/generation-post528-baseline.png)。

尚未执行真实清理恢复VERIFY/APPLY，没有合法BLOCKED任务的正向恢复证据；本节不代替该项或原六项整体闭环。下一次实际来源安装的typed计划仍在构建检查，不能将占位模板当作可执行方案。

## 2026-11-17 12:42 提交与收尾一致性复核

交叉检查新增确认两处缺口并修复：提交原来只验证计划第一行的服务来源，已改为在同一事务中分批核验全部固定行的原用户及服务来源，任一拒绝均不入队；业务派发BLOCKED原来同时阻止独立技术收尾，现拆分cleanup诊断，终结/清理仍检查当前独立服务授权、原任务、物理owner/epoch与过期租约。清理拒绝独立停止扫描，成功批次推进cleanup修订，旧失败CAS不能覆盖新进展；不复活业务执行。

- 后端96项定向测试通过，含完整计划、生产委托适配器、技术PEP、独立诊断和清理状态读取；见 `cleanup-coverage-test-summary.json` 与 `cleanup-coverage-backend-tests.log`。前端34项及类型检查、具体验收编排器14项通过，见 `generation-run-console-verification.txt`。
- 原dev命令重启为PID34971，12:36:35启动成功；527由真实SpringLiquibase EXECUTED。原6个生成历史状态保持，用户/角色/分配/业务授权/导航/业务数据计数仍为28/80/43/941/421/0；见 `cleanup-migration-before.json`、`cleanup-migration-after.json`。历史BLOCKED迁移时保守保留清理阻断，不自动恢复旧来源。
- 实际浏览器正常登录platform_admin并打开 `/export/testData`，原权限下列表200且0行，生成按钮未自动授予；网络记录见 `post527-browser-requests.txt`，截图见 `../../../output/playwright/generation-post527-baseline.png`。未提交生成或授权，此页证据不能代替新生成表单/清理诊断的非空实测。
- 维护工具另修复local-dev计划契约与进程清单正则两处执行前阻塞；真实进程/主机/触发器只读核对及59项纯检查通过。仍未执行真实新来源的安装事务。新的精确准备文件不属于授权许可，旧窗口保持关闭。

## 2026-11-17 12:22 当前复核（优先于下文阶段记录）

- 补齐人员治理初始化的明确导航选择、完整父链/业务要求检查及原回执永久撤销；工具纯测试54项通过，尚未提交真实初始化。真实目录读取证明两人所需父页面可由工作负载读取动作满足，无需额外增加租户查看业务权。见 `human-governance-navigation-pure-tests.log`、`human-governance-navigation-catalogue-readonly.json`。
- 新增不可执行的固定生成计划、原计划只读恢复、独立短期准备及手动提交。旧预览不能续期或改造为新预留。计划期限仅限制准备/提交；实际执行仍受原有限委托约束。纯预留自然到期按精确条件和修订终结，保留审计，不依赖过期用户权、不执行生成或删除业务数据。
- 后端定向42项通过，前端五组239项及类型检查通过。见 `generation-reservation-backend-tests.log`、`generation-reservation-ui-verification.txt`。自然到期竞争测试是SQL/CAS契约测试，不能冒充真实数据库并发验收。
- 原dev命令重启为PID31845，12:21:14启动成功；526两份changeset由真实SpringLiquibase执行。迁移前后用户/角色/分配/业务授权/导航授权/生成任务/业务数据计数保持 `28/80/43/941/421/6/0`。实际EXPLAIN使用新增期限索引范围扫描。见 `reservation-migration-before.json`、`reservation-migration-after.json`。
- 正常管理员登录后，未获工作负载治理和预留读取许可的请求仍为403；只证明没有自动增加权限。没有开启新授权窗口，没有创建新来源、账号或测试任务。完整允许路径、独立审批、生成及撤销后的实际页面验证仍未完成，不得以本节代码/迁移通过代替交付闭环。

- 技术诊断逐阶段绑定任务、原委托、输入、业务修订和物理世代；明确拒绝停止自动扫描，暂态失败退避。诊断不改业务状态、授权或占用。
- 独立恢复动作默认无人获授，仅支持本人同作用域、未领取的 PENDING/BLOCKED。RUNNING 阻断不由该入口恢复。
- 前端显式手动恢复，保留未知结果，不自动重放。API定向42项及类型检查通过；后端首轮完整应用测试21项通过，随后增加注册目录和实际事务管理器测试，最终结果另记。
- 原dev PID1942正常退出。PID11838于10:31启动时，真实SpringLiquibase执行524及525成功，随后执行目录拒绝启动：平台/租户retry曾被声明在同一执行组，而两者权限动作不同。
- 实际数据库配置正确，见registry-readback.json。修复是拆分业务模块执行契约，不改已执行迁移、权限或摘要；首次失败日志保留在startup-first-failure.log。

本轮未开启新测试授权窗口，未修改账号、角色授权或复活旧来源。旧有限验收清理结果仍适用。尚欠最终启动、实际页面/接口及受限后台行为证据，单测不能替代。

## 最终启动与补充回归

执行组修复后，完整应用reactor构建通过；真实OperationRegistry、事务管理器回滚与控制器定向共5项通过，见registry-and-rollback-tests.log。事务测试使用真实DataSourceTransactionManager/JdbcTemplate与模拟JDBC连接，证明rollback被调用且无commit，不冒充实库并发回滚。

原dev参数重新启动为PID12528，2026-11-17 10:36:13（上海）输出 `Started TinyPlatformBootApplication in 30.45 seconds`。524/525均已执行且未改写，运行目录分组冲突已排除。仍欠实际页面/接口和受限后台行为验收，未将启动成功记为整体完成。

## 实际未授权拒绝与页面

正常Session/CSRF登录的1481调用恢复写接口，返回403 `Current native demo authorization source required`，traceId `7899c7b87e79eccad6b8e161f5c9fb00`。前后真实库对账：测试任务业务/派发状态及修订、原委托和物理世代均未变，恢复回执0，两个新retry权限的角色绑定0。见ungranted-retry-http.json及可复核脚本verify_ungranted_retry.py。目标为历史PREPARING测试任务，此次仅证明缺少当前来源的受控拒绝；不证明合法BLOCKED任务的成功恢复或原委托撤销拒绝。

Chrome实际页面使用platform_admin正常登录，经既有可选绑定提示的“暂不设置，继续访问”进入 `/export/testData`；页面正常显示PLATFORM、可查看/可编辑范围、新建入口及0条数据，未出现恢复或后台生成入口。未保存任何配置或业务数据，也未改认证因子。空列表页面不能证明非空诊断与恢复交互已验收。

## 专用数据编辑冲突及清理

随后在既有专用产品RV20261031DEMOAUTH范围，经实际新建页面创建记录17，名称RV20261117UIConflict。实际页面打开revision2编辑草稿，独立正式HTTP保存推进为revision3；原页面保存被 `Prepared target revision changed` 拒绝，描述草稿 `RV20261117 unsaved revision-2 draft` 保留且输入仍可编辑，见revision-conflict-draft.jpg。此前一次尝试因开发热更新导致抽屉关闭，已作废，不算通过。

放弃草稿后实际页面查询最新修订，并单行删除17；页面0条，真实库复核记录17及该产品范围均0，见crud-ui-conflict-cleanup.json。并发正式保存的回执见crud-concurrent-update-3.json。此次证明业务编辑修订冲突与草稿保留，不替代角色授权配置冲突或未知保存结果刷新验收；创建响应已正常完成，未形成可验收的pending刷新。

## 恢复操作的通用二次验证

已补齐428与未知结果的区别：428保留原任务、修订及命令，通用组件验证后只能人工再次提交；明确403可读取最新状态后重新确认，500/超时未知状态保持锁定且刷新仅GET。修订变化提示原草稿失效，读取失败保留原状态并释放loading。

API47项、组件最终30项、请求拦截器133项分别通过（210项，不重复累加前一轮组件结果），日志为retry-verification-tests.log、retry-component-final.log、retry-request-tests.log；类型检查通过，见retry-typecheck.log。这是自动化证据，仍未取得真实获授权恢复动作的428页面验收。

## 真实提交刷新仅查询原结果

通过实际页面创建专用记录18，随后编辑描述。在浏览器观测到真实 `commit/update` 发出后立即进行正常页面刷新；未拦截网络、未修改响应或sessionStorage。持续网络观测无截断：一个prepare、一个commit，刷新后仅原命令结果GET及列表GET，没有重发prepare/commit。原update命令为3694d8bc-aeca-49fc-96d4-82dfc836ebaf，页面提示原提交确认成功，记录18；见pending-update-refresh-network.json和pending-update-recovered.jpg。

首次create刷新也观察到原结果GET，但网络缓冲截断，单独保留pending-refresh-network.json，不用它证明请求完整性。完整无重放结论仅基于后续update的连续无截断观测。

实际页面删除记录18，数据库确认专用产品范围0；原create/update回执各一份、修订1/2，见pending-refresh-cleanup.json。此项补齐正常授权下真实刷新恢复；结果GET因撤权返回403且保留pending的实际页面场景仍未覆盖。

## 持锁派发资格复核与隔离并发验证

交叉审查发现事务外预读READY后，另一节点可先提交BLOCKED/未来RETRY，而原线程进入业务事务后没有复核派发状态。对象PBAC仍执行，但可能绕过停止重试/退避语义。已在原来源检查之后、任务持锁阶段统一检查当前READY/RETRY及到期时间，接入claim、批次/发布租约检查及技术清理；不改变来源锁顺序、委托或对象鉴权。

最终定向33项通过，见locked-phase-tests.log。原dev使用原命令重启为PID16651，11:04:41启动完成，见locked-phase-startup.log；没有启动替代服务。

经用户call_7f1bf3462b7148c88653df860ecc5c70明确许可，独立MySQL测试4项通过、无跳过：诊断BLOCKED退出扫描、旧物理世代失败CAS=0、旧诊断不覆盖新修订、两连接READY预读后提交BLOCKED再进入持锁门禁被拒。见isolated-mysql-tests.log。异常是隔离夹具注入，不能冒充真实用户/工作负载双策略拒绝或正向恢复；该测试不连接tiny_web业务表。

临时库目标及许可见isolated-run-target.json；每例清理后另经只读查询确认库不存在，见isolated-cleanup.json。没有新增账号、业务授权或重新计时。真实受限后台生成及成功恢复仍未完成。

## 后续执行器与准备期核查

交叉核查未发现新工作负载审批必然改变用户prepare的sourceHash或策略epoch；同角色增量新增不同治理权限及导航也不推进原generate/create来源世代。当前精确任务治理仍必须在原300秒内完成，不得重置原prepare或原分配期限。需要长时间审批的业务尚缺独立不可变计划登记与短期执行确认分离的产品契约，本轮未擅自新增。

修复验收工具的成功响应保护：生成commit的2xx必须返回原任务、预期行数、合法修订/状态/已暂存行数，以及不超窗口的有效期限；空回执、其他任务、超范围行数、错误期限等保留unresolved，禁止后续新写或重放。完整回执也只能提交一次。此为本地执行器防误判测试，不是实际生成完成证据。测试见formal-console-receipt-tests.log；没有新增授权、任务或账号。

执行器补充拒绝将已关闭call_47e537复制到新目录重新计时，连同既有回执保护共30项本地契约测试通过。下一轮有限许可正在等待用户明确回复；尚未创建角色、开启窗口或写入授权。

## 两人安装治理路径收敛（实现中）

真实申请58的403是现有独立审批条件正确执行，不属于账号认证故障。3289当前有效角色4091/4182均由初始化回执管理，普通角色增量授权明确拒绝；不能用该入口扩大受管来源。历史StandingPolicyGovernance依赖旧策略/回执及legacy provision，当前pbac_source_authorization存在时旧provision主动拒绝，不能移除门禁后复用。

新实现方向限定为安装维护层的显式治理岗位初始化：两个不同主体、明确工作负载/动作/作用域/授予上限及期限；复用当前JdbcSourceAuthorizationStore生效证明，不增加重复ALLOW策略，不改旧角色、旧来源或认证材料。仍须真实目标/停写排空/依赖摘要/回滚对账/原子审计及永久回执，专用撤销必须配套。后续在线服务提案仍独立审批。当前仅在实现计划校验，尚无可执行provision入口，不声称闭环。

旧两人验收器新增assignment_path_report并在begin_generation之前拒绝不可能的角色分配链；普通来源生效预检不再被当作独立审批路径已成立。30项本地契约测试通过，见assignment-path-preflight-tests.log。该检查不授予审批资格，也未启动窗口。

### 2026-11-17 后续实现与验证边界

已新增 ReviewedHumanWorkloadGovernance 事务执行器及本机维护 CLI，复用现有不可变安装/撤销回执和当前来源激活证明，不创建平行回执表。计划22项、回执7项及维护边界12项离线检查通过；尚未执行真实停写回滚、正式提交或在线撤销验收。见工具目录 HUMAN_GOVERNANCE_MAINTENANCE.md。

同时修复现有来源目录读取/撤销丢失目标授权范围的问题：从不可变源授权行加载完整定义并核对摘要，保留已过期来源的目标事实供撤销鉴权。WorkloadGovernanceBoundaryTest及WorkloadSameSourceCeilingTest共8项通过，见 human-governance-runtime-target-tests.log。尚未重启验收，初始无来源的目录投影仍需明确作用域契约，不能以去掉作用域条件代替修复。

### 显式目录作用域及重启复核

无来源目录已改用显式 targetScopeType/targetScopeId，保持未知来源ID及世代为空，不伪造已建立来源。已有来源仍检查存储的全部目标。后端15项定向测试、前端12项定向测试及类型检查通过；正式验收工具30项本地测试通过。原dev命令核验后重启为PID28001，正常管理员1481会话读取平台和租户目录均403，证明未因本次修复自动增加治理权限（scoped-catalogue-postrestart-denial.json）。该证据不证明受限来源的允许路径或端到端生成完成。下一轮仍须解决精确上限与短预览顺序，见NEXT_ACCEPTANCE_PLAN.md开头的当前阻断。

后台终态收尾增加了物理执行世代校验。若当前世代没有可清理行、同一任务仍有其他世代残留，清理事务回滚，并由现有独立清理诊断停止自动扫描。原先这种情况会反复执行零行清理。平台和租户共用的技术执行、诊断及扫描定向 Java 回归已通过。尚无该异常场景的实际后台运行回执。

生成页面现在独立展示 cleanupState=BLOCKED，明确停止自动清理；终态残留条数继续展示，只有 RETRY 才提示下次检查时间。复用现有前端终态回归验证阻断提示与残留条数同时出现、无写请求。真实后台阻断及恢复回执仍待验收。
