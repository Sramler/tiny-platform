# 配置驱动动作授权与 Spring Security 接入验收

日期：2026-11-09；环境：原 dev 后端、Vite 5173、本机 `tiny_web`。前半轮迁移及管理员验收没有新增授权或账号；后续按用户明确批准，通过正式流程建立专用受限角色和账号并完成清理。既有正式授权、账号及历史来源未修改或激活。

## 结论与边界

通用链路实现、正式迁移、定向自动化及以下实际接口/页面验收已完成。`UI_ACTION` 和 `API_ENDPOINT` 两种载体的受限主体均已证明：仅编辑权可以读取编辑表单并保存范围内对象，独立查看及越界编辑被拒；另行授予独立查看后，撤销编辑权使原会话编辑读取和保存返回 403，独立查看仍返回 200。两轮测试账号和授权已清理；新建 UI 资源已删除，临时修改的既有 API 定义已恢复。

**不能据此宣称全产品 409 个动作已经完成真实授权生命周期验收。** 两种资源编辑载体均已有各自的真实受限主体证据；其他业务动作仍以各自验收记录为准，不能从这两种载体或全量结构检查外推。

## 继续核查：工作流来源拒绝与逐动作证据

继续核查发现：工作流内容校验/规范化在授权来源围栏被拒时返回 403，但缺少正式来源拒绝审计。现已在原事务回滚后同步写入 `PBAC_SOURCE_PRECONDITION`，保留主体、作用域、动作、策略版本及实际执行阶段；未进入对象决策的拒绝不伪造 PDP `DENY`。审计写失败不允许返回 XML 结果。

18 项定向后端测试通过。原 dev 后端重启后，以同一有效内存 BPMN XML 验证：管理员两项接口均 200，审批人两项均 403；审计 `1782895/1782896` 已持久化，模型 9、部署 10、策略版本 17 及正式授权来源均未变。未创建/部署流程模型，不需要新增授权或账号。见[测试回执](all-actions/workflow-audit-tests.json)、[重启记录](all-actions/workflow-audit-restart.json)、[真实请求与审计回读](all-actions/workflow-content-post-fix-after-proof.json)。

实际审计页面进一步发现原因过滤只读旧 JSON，漏掉正式 `result_reason`。已统一查询条件并保留原租户/PBAC 边界，最终 25 项测试通过，其中 4 项仅以真实 MySQL 参数派生 SELECT 验证 JSON 与组合条件，不建库、不写数据。再次重启后，实际页面按主体/原因能查到两条工作流拒绝，加动作筛选只返回目标事件；[页面回读](all-actions/audit-reason-ui-readback.json)、[组合筛选与截图路径](all-actions/audit-reason-ui-combined.json)、[最终测试](all-actions/audit-final-tests.json)、[最终重启](all-actions/audit-filter-restart.json)。审计摘要仍仅识别旧 `SUCCESS/DENIED`，其统计口径已单列遗留，没有将来源拒绝改写成最终 PDP `DENY`。

本次继续核查前后九组授权与账号记录均无新增、变更或缺失：[最终保护摘要](all-actions/audit-final-protected-after.json)。工作流只处理内存 XML，无新业务数据待清理。

全动作索引已重新按真实会话作用域及请求命令归属，旧历史结果保留；未分类响应不能冒充已通过执行点。当前剩余事项及证据统一见[逐动作核查记录](all-actions/README.md)，不再沿用旧“无执行器”或“实例 924 待执行”的结论。

## 实现落点

- HTTP 使用 Spring Security 的 `authorizeHttpRequests(...access(...))` 和 `AuthorizationManager<RequestAuthorizationContext>`，由现有 `TinyAuthorizationManager` 承接。没有另造一套 HTTP 安全框架。
- 目录、按钮、API 资源事务使用标准 `AuthorizationManager.verify` 调用对象授权；拒绝通过 Spring `AuthorizationDeniedException` 映射为 403，二次验证挑战仍保留 428。其他业务模块继续复用同一 `PbacExecutionService`，没有宣称全部改成方法注解或新的适配器。
- 菜单、按钮、API、统一账号、租户资料新增专用编辑读取执行点，复用现有编辑动作；独立查看接口保持原动作。编辑读取不伪造拟变更事实，保存仍验证真实对象和变更。
- 共享多命令 API 从数据库读取命令/执行点关系，加载时核对实际部署契约及 `OperationRegistry`。关联配置明确选定当前作用域执行点；实际请求仍由业务处理器根据真实命令确定执行点，不能由前端选择绕过鉴权。
- 角色授权闭包、关联保存检查、展示投影和安全配置读取同一执行映射。独立前置读取仍是独立动作，不从编辑权自动授予。完整分组、否定、对象条件和并发撤权校验保留。

标准接入参考：[Spring Security 使用自定义授权服务](https://docs.spring.io/spring-security/reference/servlet/authorization/authorize-http-requests.html#_use_an_authorization_database_policy_agent_or_other_service)。

## 迁移与当前配置

真实应用启动已执行 507/508；不是仅运行 SQL 或模拟迁移。

- 操作配置修订号：`4 → 5`；执行点总数 `523`。
- 已发布策略 epoch：`17`，没有新增策略提案或发布。
- 共享调度控制接口绑定 184 的 PAUSE、RESUME、TERMINATE 分别指向当前 PLATFORM/TENANT 的执行点。
- 迁移保留不可变回执及被替换关系；未改变角色、业务权限、授权来源或账号。

证据：[迁移回执](migration-receipt.json)、[运行配置及 Liquibase 结果](configured-mappings.tsv)。

## 实际验收

| 场景 | 结果 | 证据 |
| --- | --- | --- |
| 目录、按钮、API、租户资料编辑读取 | 当前有效对象返回 200 | [读取记录](online-reads.json) |
| 统一账号编辑读取 | 4 个普通账号 200；本人内置账号 1481 为 403，符合现有来源的非本人/非内置限制 | [HTTP](identity-edit-read-investigation.json)、[来源](identity-edit-read-source-evidence.json) |
| API 实际页面编辑 | 点击编辑调用 `/sys/api-endpoints/11/edit` 返回 200；临时仅修改名称，手动保存 204，回读 200；再经页面保存原值 204 | [原值](api-edit-baseline.json)、[回读](api-save-read.json) |
| 无资源编辑权主体 | 审批人 3289 正常认证后，编辑读取和 PUT 保存均 403；原定义不变 | [拒绝与恢复](negative-and-restoration.json) |
| 多命令关联读取 | 恢复执行关联明确为 `platform.scheduling.execution.resume`，辅助日志读取仍为独立动作 | [实际读取](online-reads.json) |
| 非法执行点保存 | 缺失选择、错动作、错作用域均 400；每次内容及修订号保持原值 | [负向请求](association-negative.json) |
| 页面旧版本冲突 | 草稿用途改为参照查询；服务器同内容保存推进版本后，页面手动保存返回 409，草稿仍保留，未自动重放；确认放弃后重新读取原配置 | [冲突记录](association-conflict.json) |
| 角色配置闭包读取 | API 编辑只需要编辑动作；恢复执行不混入暂停/终止；菜单/按钮的独立参照读取保留 | [角色读取](role-closure-read.json) |

目录错误作用域/不存在对象的试探读取也记录了 403，不当作有效对象正向验收。本人账号的 403 不以补权、改策略或补造事实解决。

本轮 API 11 的名称已经恢复；关联 9752 内容保持原值。为旧草稿冲突验证，以正式接口保存完全相同的关联一次，修订号 `4 → 5`；该修订及审计保留，不倒退版本。[同内容保存回执](association-noop-save.json)。

截图位于 `output/playwright/configured-action-20261109/`：`api-edit-draft.png`、`command-selection.png`、`conflict-draft.png`。截图仅证明实际界面；HTTP/回读证据证明服务端行为。

### 受限角色与 UI_ACTION 编辑生命周期

专用角色 `4199`、账号 `3305`、资源 A `9891` / B `9892`；角色分配经正式独立审批申请 `27` 生效。第一阶段只授予资源 A 的编辑权及限定范围的必要列表/父链读取，没有独立查看权；第二阶段才显式增加资源 A 的独立查看权。没有修改管理员或审批人账号。

| 阶段 | 实际结果 |
| --- | --- |
| 仅编辑，无独立查看 | A 的 `GET /sys/ui-actions/9891/edit` 为 200；独立 `GET /sys/ui-actions/9891` 为 403；B 的编辑读取为 403 |
| 范围内保存与越界拒绝 | 受限账号实际页面保存 A 返回 204，回读 200；PUT B 返回 403，管理员回读确认 B 未改变；A 的独立查看仍为 403 |
| 显式增加独立查看 | A 独立 GET 为 200，B 独立 GET 仍为 403 |
| 撤编辑，保留查看 | 同一旧会话 `/sys/users/current` 为 200；A 编辑读取及 PUT 均为 403，独立 GET 为 200；实际页面编辑入口消失，查看仍可用 |
| 清理 | 撤销申请 `28` 正式审批生效；角色授权及展示选择清零、角色停用；账号软删除后原会话为 401；A/B 经业务删除接口清理 |

撤权阶段的 403 与清理账号后的 401 分别验证，未将未登录当作权限撤销证明。只读抽屉展示可读取的列表定义，独立查看接口的授权结果另由真实 HTTP 验证。

证据：[完整请求及清理记录](restricted-carrier-20261109064754_eb1400-journal.json)、[实际页面保存与撤权](restricted-ui-evidence.json)。截图：`output/playwright/configured-action-20261109/restricted-edit-readback.png`、`restricted-revoked-view.png`。

### 受限角色与 API_ENDPOINT 编辑生命周期

另经用户明确批准，专用角色 `4200`、账号 `3306` 通过正式独立审批申请 `29` 获得有限授权。编辑权仅限 API `11`，API `13` 作为越界对照；仅临时修改 API `11` 的展示标题，不改变资源标识、路径、请求方法、访问要求或接口关系。第一阶段没有独立查看权，后续才显式增加 API `11` 的独立查看权。

| 阶段 | 实际结果 |
| --- | --- |
| 仅编辑，无独立查看 | `GET /sys/api-endpoints/11/edit` 为 200；独立 GET `11` 为 403；GET `13/edit` 为 403 |
| 范围内保存与越界拒绝 | 受限账号实际页面 PUT `11` 为 204，回读 200；PUT `13` 为 403且定义不变；API `11` 独立查看仍为 403 |
| 显式增加独立查看 | API `11` 独立 GET 为 200，API `13` 独立 GET 仍为 403 |
| 撤编辑，保留查看 | 同一旧会话 `/sys/users/current` 为 200；API `11` 编辑读取及 PUT 均为 403，独立 GET 为 200；页面编辑入口消失，查看仍可用 |
| 清理与恢复 | 撤销申请 `30` 正式审批生效；角色授权及展示选择清零、角色停用；账号软删除后原会话为 401；API `11` 全部定义字段恢复基线，API `13` 全部定义字段保持基线 |

证据：[完整请求、审批及恢复记录](restricted-api-20261109070705_27c978-journal.json)、[实际页面保存与撤权](restricted-api-ui-evidence.json)。截图：`output/playwright/configured-action-20261109/restricted-api-edit-readback.png`、`restricted-api-revoked-view.png`。历史角色、软删除账号和审计回执保留，清理不通过直接删库完成。

后续审计阶段统计、API执行要求一致性、509迁移、错误配置拒绝及原调度委托过期分类的实施与实际验收，统一见[全动作当前记录](all-actions/README.md)。下列测试数字和受限场景保持各自阶段范围，不与后续测试重复累加，也不外推为409动作全量验收通过。

## 自动化与全量结构核查

- 后端：23 个测试类、161 项通过，0 失败/错误；包括标准授权适配、403/428、编辑读取与保存的动作/对象事实、命令选择、角色闭包、迁移精确匹配及过期重验。[结果](test-results.json)。
- 本轮三项关联/属性/二次验证前端套件：40 项通过；`npm run type-check` 通过。
- 当前配置审计工具 7 项离线回归通过；旧历史 411 行报告回算一致，没有改写历史结果。
- 当前实际配置：409 个动作、523 个执行点，关联错误 0、缺失执行动作 0；274 项有界面关联、54 项有 HTTP 无界面入口、81 项无公共 HTTP。后两类需按后台/内部能力解释，不能直接当作缺陷或当作已经实际执行过。

[全量结构结果](all-actions/summary.json)、[独立交叉核对](all-actions/independent-crosscheck.json)。结构一致不等于 409 项业务全部端到端通过。

## 数据恢复与最终复核

前半轮迁移及管理员 HTTP/UI 验收后的 9 组保护摘要一致：角色、权限、角色权限、展示选择、来源条件、来源、不可变来源回执、角色分配及账号。见 [验收前](protected-before.json)、[迁移后](protected-after-migration.json)、[前半轮验收后](protected-final.json)、[前半轮状态](final-state.json)。

两轮受限验收结束后的 9 组既有记录变更或缺失数均为 0。专用角色 `4199/4200` 已停用且权限、展示选择清零；账号 `3305/3306` 已软删除；测试 UI 资源 `9891/9892` 已删除。新增的 2 个停用角色、2 个软删除账号和 9 份不可变来源回执按历史保留，生效来源、授权关系及条件无新增残留。最终已发布策略 epoch 为 `17`，操作配置修订号为 `5`。见 [最终既有记录对照](preexisting-final-after-restricted.json)、[两轮清理后状态](restricted-combined-final-state.json)；UI 阶段对照另存于 [阶段记录](preexisting-after-restricted.json)。

独立只读复核确认 API `11` 的完整定义已恢复、`13` 未改变，访问要求、页面/按钮关联及 HTTP 绑定的前后摘要一致。API `11` 的更新时间和操作人保留测试及恢复审计，不回写为旧值；补充修订字段的基线采集在首次获准标题写入之后，只证明此后的字段未漂移，不冒充写前快照。见 [API 定义与关系保护复核](restricted-api-independent-after-proof.json)。

[UI 的 5 份来源回执](restricted-source-receipts-proof.json)及 [API 的 4 份来源回执](restricted-api-source-receipts-proof.json)均与限定对象条件相符，清理后对应生效来源为 0。API 专用浏览器中账号清理后的旧会话返回 401，专用窗口已关闭，见 [页面证据](restricted-api-ui-evidence.json)。
