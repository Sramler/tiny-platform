# tiny-platform 项目协作入口

tiny-platform 是插件化单体、多租户平台。默认开发分支为 `sb4`，`sb3` 只接选择性 backport。按任务读取下列规则和文档。

## 规则与当前实现

- [全局协作规则](.agent/src/rules/00-base.rules.md) · [平台规则](.agent/src/rules/90-tiny-platform.rules.md) · [专题约束索引](.agent/src/PROJECT_CONTRACTS.md)
- [认证](.agent/src/rules/91-tiny-platform-auth.rules.md) · [权限标识](.agent/src/rules/92-tiny-platform-permission.rules.md) · [授权](.agent/src/rules/93-tiny-platform-authorization-model.rules.md) · [租户治理](.agent/src/rules/94-tiny-platform-tenant-governance.rules.md)
- [授权文档入口](docs/TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md) · [当前模型](docs/TINY_PLATFORM_AUTHORIZATION_MODEL.md) · [PBAC 目标](docs/TINY_PLATFORM_PBAC_TARGET_DESIGN.md) · [状态与验收](docs/TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md)
- [模块化架构](docs/TINY_PLATFORM_MODULAR_DDD_REFACTOR.md) · [前端模块化](docs/TINY_PLATFORM_UI_MODULARIZATION.md) · [链路追踪](docs/TINY_PLATFORM_TRACING.md) · [项目技能参考](.agent/src/skills/README.md)

## 协作与安全

- AI 变更 HTTP/gRPC 对外契约时，须依据 [API 规则](.agent/src/rules/80-api.rules.md#postman-同步必须) 在交付前主动生成并校验 Postman 资产，完成已获授权的云端同步。
- 规则源在 `.agent/src/**`。禁止项优先，其次按项目规则覆盖通用规则、从严解释。遇到影响交付的歧义，说明假设和实际风险。
- 变更保持最小、可回滚。安全、权限和租户隔离不得弱化。Web 固定使用同源 HttpOnly Session 与 CSRF，最终对象授权由后端执行。不得从展示状态、账号名或老角色推导授权，不自动激活旧来源。
- 当前设计、实施状态及历史验收分别维护。当前入口只引用适用证据。未跑通的范围明确标注，验证结果绑定实际代码和运行环境。

## 术语

审批决策全链路只有两个值，不得再引入同义词或别名：

| 中文 | 契约值 | 领域状态 | 含义 |
|---|---|---|---|
| 同意 | `APPROVE` | `APPROVED`（已审核） | 唯一的通过路径 |
| 退回 | `RETURN` | `RETURNED`（退回） | 退回申请人，可修改后重提；系统**没有**终态"拒绝" |

- 契约值即 `DemoUsageDocument.Transition` 的枚举名，也是 BPMN 网关条件 `documentDecision` 比较的字面量，也是流转历史记录的 transition。三者必须同名，禁止在前端或 adapter 里再翻译一次。
- 合法决策集由流程定义声明（实现 `WorkflowTaskDecisionSource`），后端随任务列表下发 `allowedDecisions`，任务页只渲染下发的值，默认 `APPROVE`/`RETURN`。新增决策应改声明，不要改页面。
- **BPMN activity id `returned` 与决策值无关**：它是流程节点标识，`grep returned` 命中的节点分支 switch 不代表审批接受 `returned` 这个取值。

## 工作流任务的两种授权路径

`GET /process/tasks` 有两个互不推导的入口，排障前先看调用形状，别只打裸列表就下结论：

| 调用形状 | 授权来源 | 未满足时 |
|---|---|---|
| `status=assigned` 且 `assignee=<自己>`（个人待办：`Task.vue` inbox、首页待办） | 流程把任务直指派给该人时，临时合成 `workflow-task.list` 来源；若无直指派定义，直接返回空页 | 不会 403 |
| 其余形状（管理台「任务列表」，不带 `assignee`） | 必须由**角色**授予 `workflow:task:list`（权限 id 20144） | 403 `Current native workflow authority required` |

- 判定在 `WorkflowTaskQueryExecutor`：`personalInbox` 三个分量（直指派启用、`status=assigned`、`assignee` 等于当前用户）同时成立才走直指派分支，否则落到 `sources.execute(...)` 的角色闸门；闸门 fail-closed 发生在查库之前（`WorkflowScopeAuthority`），所以拒绝而不是返回空列表。
- **"能办这一个任务"不等于"能查任务清单"**：`workflow-task.complete` 由直指派按任务实例授予，`workflow-task.list` 只能来自角色，两者不互相推导。给业务角色补 20144 等于放开当前作用域的全量任务可见面，属越权面变更，需单独评估而不是当作补漏。
- 因此"审批人看不到待办"与"审批人查管理台列表 403"是两回事：前者是缺陷，后者是预期行为。

## 本地验证

- 默认使用现有 IDEA DEBUG（dev）后端、`tiny-platform-ui npm run dev` 与本机 `tiny_web`。[测试规则](.agent/src/rules/50-testing.rules.md) · [测试手册](docs/TINY_PLATFORM_TESTING_PLAYBOOK.md) · [CI 规则](.agent/src/rules/58-cicd.rules.md)
- 测试前记录基线；事务内回滚，已提交的 HTTP/UI/异步写入走正式补偿并核对残留，保留必要审计和正式迁移。建删库、create-drop、故障注入等只能在明确获准的隔离环境运行。
- 涉及 Liquibase、种子或载体回填，须通过真实 SpringLiquibase／应用启动验证。变更控制面 DTO 时同步接口、前端表单与定向测试。
- 工具可直接完成的验证由助手执行。后端定向构建与测试使用[顺序门禁](scripts/platform/mvn-platform-boot-gate-sequential.sh)，同模块不并发编译和测试。自举入口、构建依赖诊断及环境退出码见测试手册。
- 本地环境仅按任务从 login shell 读取已授权的 `DB_*`、`E2E_DB_*`、`MYSQL_*`、`FRONTEND_*` 白名单变量。不得输出凭据或启动文件全文。

<API_TASKS>
Before responding to any non-trivial API engineering task — designing, implementing, mocking, testing, monitoring, documenting, or deploying an API or Postman Flow — read `postman/skills/api-builder/SKILL.md` and follow it. It is the default entry point for API work in this repository. Pure questions and trivial one-line edits do not need it.
</API_TASKS>
