# 原 65 条未激活授权来源复核

2026-11-18，只读查询本机 tiny_web，目标服务器与 479 审定服务器一致。策略版本 17，操作目录修订 10。以 [479 后原始清单](../grant-policy-convergence-20261027/inactive-source-refs.tsv) 的 65 个绑定为全集。记录的是数据库与代码证据，未发起业务写命令或以主体身份执行操作。

## 结论

- 65 个原绑定、关联角色和权限均存在，角色及权限均启用。全部 49 个不同动作都有操作定义和执行点。65 个绑定的当前来源和不可变授权回执均为 0。按动作和归属作用域查询其他启用角色的正式来源，平台和租户 7 均为 0。平台和租户 7 的当前策略也没有这 49 个动作的同作用域 ALLOW。租户 1、3 存在同动作来源；其中编号规则发布在租户 1、3 各有一条 ALLOW，均不覆盖租户 7。
- 可直接归档 0 条。每条均有启用且同归属的访问要求引用。49 个权限共涉及 56 个 API 正向需求引用和 9 个按钮需求引用（同一按钮可关联多个权限）。全部 56 个 API 引用可按 HTTP 方法、规范化路由变量名及同动作执行点匹配 HTTP 注册。按钮所属父页面存在且启用。所查关联属于配置与部署证据，未做逐主体页面可见性或业务鉴权实测。
- 截至 11 月 19 日已完成三组复核。65 条均保留未激活，可直接归档 0 条，已明确须正式授权 0 条。两类平台管理员 16 条已核对发起职责和本机流程使用，尚无立即授予依据。租户 7 的 41 条仍有有效引用，冻结依赖和退役决定见[租户生命周期证据](tenant-7-role-1397-lifecycle-review.md)。产品、运营、安全角色 8 条的分配、继承及历史审计已经补查。各组处置触发条件见[总账](README.md#479-原-65-条未激活来源复核总账)。
- 八种平台流程各有一个启用的 Camunda 定义。七个没有专属 HTTP 动作映射的流程使用通用 `POST /process/start`。该路由先进入 `workflow-definition.start`，业务流程准备和提交链仍走各自家族执行点。租户开通另有 `POST /sys/tenants` 和 `POST /sys/tenants/precheck` 的专属注册，执行契约包含工作流复合检查。通用入口与其他平台治理动作不构成来源替代。

## 逐条证据

### 两类管理员的 16 项发起职责复核

2026-11-18，使用本机 `tiny_web` 的只读一致性事务复核。八个流程各有一个已部署且启用的定义。逐个流程查询平台业务申请、Camunda 运行实例、Camunda 历史实例，以及按发起动作精确匹配的 PBAC 决策审计，四类记录均为 0。库中仍有 5 条其他流程的 Camunda 历史实例。这说明当前可查数据缺少八个流程的实际使用证据，历史保留窗口之外的使用情况未知。策略版本仍为 17，8 个动作各有一个操作目录执行点。

现有 [内置角色职责记录](../builtin-role-audit/role-sources-review.md) 将 1040 定位为平台超级管理员、1050 定位为平台控制面管理员，均未明确要求持有人发起全部八类流程。角色现有日常治理权限也无法证明其持有人是具体流程的发起责任人。因此本轮确认 **确需立即提交正式授权 0 项，继续保留未激活 16 项**。

以下条件用于后续有明确业务需求时设计最小授权。每份来源仅覆盖 `PLATFORM`、一项 `:start`、资源类型 `workflow-business-request`、表述中的精确 `RESOURCE.processKey` 和明确的发起主体。若某职责只交给角色的部分持有人，需按 `SUBJECT.id` 限定主体或使用专用发起角色。准备和提交继续绑定实际流程定义 ID、申请及输入摘要。审批、管理、最终业务命令与后台委托仍各自检查。项目当前发起动作的可信事实可表达流程、定义与提交人。若需要按目标租户、配置项或制品标识进一步限制，应先确认相应业务校验提供可信对象事实，不能把载荷字段直接写成已执行的授权条件。

- **生产配置变更**（1040／2789，1050／2790），`workflow:platform:config-change:start`。两边保留未激活。确认采用此流程后，仅对登记的配置变更发起人授权 `platform_config_change`，保留配置对象、变更与回滚校验。
- **连接器发布**（1040／2795，1050／2796），`workflow:platform:connector-publish:start`。两边保留未激活。若启用发布流程，限定连接器维护责任人及 `platform_connector_publish`，保留连接器白名单与凭据引用校验。
- **平台权限码发布**（1040／2801，1050／2802），`workflow:platform:permission-publish:start`。两边保留未激活。仅在采用权限主数据变更流程时为指定治理发起人授权 `platform_permission_publish`，保留影响分析与独立复核。现有策略提案和审批记录属于不同动作。
- **角色基线变更**（1040／2807，1050／2808），`workflow:platform:role-baseline-change:start`。两边保留未激活。仅在正式采用角色模板或基线变更流程时为指定发起人授权 `platform_role_baseline_change`，保留基线差异、授予上限与独立审批校验。
- **流程模板发布**（1040／2813，1050／2814），`workflow:platform:template-publish:start`。两边保留未激活。若采用集中发布流程，限定模板维护责任人和 `platform_template_publish`，保留模板及版本校验。
- **租户开通**（1040／2819，1050／2820），`workflow:platform:tenant-onboarding:start`。两边保留未激活。若产品启用当前开通请求的复合入口并明确交由平台控制面管理员办理，优先核对 1050 的指定发起主体，限 `platform_tenant_onboarding`。还需核对入口独立检查的 `workflow-definition.start`、定义和初始化输入校验。1040 仅在另有明确开通发起职责时单独考虑。
- **租户套餐变更**（1040／2825，1050／2826），`workflow:platform:tenant-plan-change:start`。两边保留未激活。若流程已纳入运营办理职责，限定指定运营发起人和 `platform_tenant_plan_change`，套餐、配额和目标租户由业务校验。只有职责正式分配给 1050 时才考虑该角色。
- **租户停用／恢复**（1040／2831，1050／2832），`workflow:platform:tenant-suspend-restore:start`。两边保留未激活。若要求经流程发起，限定指定租户生命周期发起人及 `platform_tenant_suspend_restore`，保留目标租户、原状态和独立审批校验。

流程用途见 [BPMN 平台模板设计](../../TINY_PLATFORM_BPMN_MODELER_DEEP_INTEGRATION_DESIGN.md)。本轮未提交授权、重跑迁移、修改账号或激活旧来源。

每行记录绑定、权限主键、业务动作、执行点、当前载体及其他作用域来源。平台通用工作流 HTTP 入口见上文。API 路径保留载体原始变量名，注册匹配时按路径段归一化变量名称。角色分配统计为直接分配及时间窗口，执行时仍须检查主体资格和对象条件。

### 超级管理员 · ROLE_SUPER_ADMIN（1040，保留未激活）

直接分配 4，其中状态与期限匹配 4。关联继承边 0。

- **2789**（权限 1941） `workflow:platform:config-change:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_config_change.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2795**（权限 1935） `workflow:platform:connector-publish:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_connector_publish.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2801**（权限 1929） `workflow:platform:permission-publish:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_permission_publish.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2807**（权限 1932） `workflow:platform:role-baseline-change:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_role_baseline_change.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2813**（权限 1938） `workflow:platform:template-publish:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_template_publish.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2819**（权限 1920） `workflow:platform:tenant-onboarding:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_tenant_onboarding.start`。API 74 `POST /sys/tenants/precheck`、API 565 `POST /sys/tenants`、按钮 9468 `/system/tenant`（父页面 646）、按钮 9757 `/platform/process`（父页面 298）。
- **2825**（权限 1923） `workflow:platform:tenant-plan-change:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_tenant_plan_change.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2831**（权限 1926） `workflow:platform:tenant-suspend-restore:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_tenant_suspend_restore.start`。按钮 9757 `/platform/process`（父页面 298）。

### 平台管理员（1050，保留未激活）

直接分配 5，其中状态与期限匹配 4。关联继承边 0。

- **2790**（权限 1941） `workflow:platform:config-change:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_config_change.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2796**（权限 1935） `workflow:platform:connector-publish:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_connector_publish.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2802**（权限 1929） `workflow:platform:permission-publish:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_permission_publish.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2808**（权限 1932） `workflow:platform:role-baseline-change:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_role_baseline_change.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2814**（权限 1938） `workflow:platform:template-publish:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_template_publish.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2820**（权限 1920） `workflow:platform:tenant-onboarding:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_tenant_onboarding.start`。API 74 `POST /sys/tenants/precheck`、API 565 `POST /sys/tenants`、按钮 9468 `/system/tenant`（父页面 646）、按钮 9757 `/platform/process`（父页面 298）。
- **2826**（权限 1923） `workflow:platform:tenant-plan-change:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_tenant_plan_change.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2832**（权限 1926） `workflow:platform:tenant-suspend-restore:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_tenant_suspend_restore.start`。按钮 9757 `/platform/process`（父页面 298）。

### 租户管理员 (bench-1m2)（1397，保留未激活）

直接分配 0，其中状态与期限匹配 0。关联继承边 0。

- **50300**（权限 18760） `numbering:rule:publish`，资源类型 `numbering-rule`，执行点 `numbering.rule.publish`、`numbering.rule.schedule`、`numbering.rule.scheduled-publish`。API 19700 `POST /sys/numbering/rules/{ruleCode}/versions/{version}/publish`、API 19827 `POST /sys/numbering/rules/{ruleCode}/versions/{version}/schedule-publication`。其他作用域来源 `PLATFORM:platform,TENANT:1,TENANT:3`。
- **50301**（权限 18761） `numbering:rule:preview`，资源类型 `numbering-rule`，执行点 `numbering.rule.detailed-preview`、`numbering.rule.preview`。API 19701 `POST /sys/numbering/rules/{ruleCode}/versions/{version}/preview`、API 19752 `POST /sys/numbering/rules/{ruleCode}/versions/{version}/detailed-preview`。其他作用域来源 `PLATFORM:platform,TENANT:1,TENANT:3`。
- **50302**（权限 18762） `numbering:rule:create`，资源类型 `numbering-rule`，执行点 `numbering.rule.copy`、`numbering.rule.save`、`numbering.rule.save-structured`。API 19702 `POST /sys/numbering/rules/drafts`、API 19708 `POST /sys/numbering/rules/structured-drafts`、API 19730 `POST /sys/numbering/rules/{ruleCode}/versions/{version}/copy-to-draft`。其他作用域来源 `PLATFORM:platform,TENANT:1,TENANT:3`。
- **50309**（权限 18771） `numbering:rule:read`，资源类型 `numbering-rule`，执行点 `numbering.rule.list`、`numbering.rule.structured`、`numbering.rule.versions`。API 19716 `GET /sys/numbering/rules/{ruleCode}/versions/{version}/structured`、API 19737 `GET /sys/numbering/rules`、API 19743 `GET /sys/numbering/rules/{ruleCode}/versions`。其他作用域来源 `PLATFORM:platform,TENANT:1,TENANT:3`。
- **50316**（权限 18780） `numbering:rule:update`，资源类型 `numbering-rule`，执行点 `numbering.rule.update-structured`。API 19723 `PUT /sys/numbering/rules/{ruleCode}/versions/{version}/structured`。其他作用域来源 `PLATFORM:platform,TENANT:1,TENANT:3`。
- **50348**（权限 18819） `numbering:rule:retire`，资源类型 `numbering-rule`，执行点 `numbering.rule.retire`。API 19818 `POST /sys/numbering/rules/{ruleCode}/versions/{version}/retire`。其他作用域来源 `PLATFORM:platform,TENANT:1,TENANT:3`。
- **50349**（权限 18820） `numbering:rule:delete`，资源类型 `numbering-rule`，执行点 `numbering.rule.delete`。API 19812 `DELETE /sys/numbering/rules/{ruleCode}/versions/{version}`。其他作用域来源 `PLATFORM:platform,TENANT:1,TENANT:3`。
- **50405**（权限 18972） `numbering:regulatory:post`，资源类型 `numbering-regulatory`，执行点 `numbering.regulatory.post`。API 19987 `POST /sys/numbering/regulatory/postings`。其他作用域来源 `TENANT:1,TENANT:3`。
- **50413**（权限 18971） `numbering:regulatory:request`，资源类型 `numbering-regulatory`，执行点 `numbering.regulatory.request`。API 19993 `POST /sys/numbering/regulatory/actions`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51285**（权限 21026） `workforce:organization:list`，资源类型 `organization-unit`，执行点 `workforce.organization.list`。API 1037 `GET /sys/org/list`、API 1040 `GET /sys/org/tree`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51286**（权限 21033） `workforce:organization:read`，资源类型 `organization-unit`，执行点 `workforce.organization.read`。API 1034 `GET /sys/org/{id}`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51287**（权限 21352） `workforce:affiliation:read`，资源类型 `organization-affiliation`，执行点 `workforce.affiliation.read`。API 21712 `GET /sys/organization-affiliations/unit/{unitId}`、API 21719 `GET /sys/organization-affiliations/user/{userId}`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51566**（权限 21217） `scheduling:chain-version:list`，资源类型 `scheduling-chain-version`，执行点 `tenant.scheduling.chain-version.list`。API 21621 `GET /sys/scheduling/chains/{chainId}/versions`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51567**（权限 21224） `scheduling:chain-version:read`，资源类型 `scheduling-chain-version`，执行点 `tenant.scheduling.chain-version.read`。API 21628 `GET /sys/scheduling/chains/{chainId}/versions/{versionId}`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51568**（权限 21169） `scheduling:chain:list`，资源类型 `scheduling-chain`，执行点 `tenant.scheduling.chain.list`。API 21581 `GET /sys/scheduling/chains`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51569**（权限 21176） `scheduling:chain:read`，资源类型 `scheduling-chain`，执行点 `tenant.scheduling.chain.read`。API 21588 `GET /sys/scheduling/chains/{id}`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51570**（权限 21073） `scheduling:executor:list`，资源类型 `scheduling-executor`，执行点 `tenant.scheduling.executor.list`。API 21493 `GET /sys/scheduling/executors`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51571**（权限 21385） `scheduling:instance:list`，资源类型 `scheduling-runtime`，执行点 `tenant.scheduling.instance.list`。API 20227 `GET /scheduling/task/{id}/runs`、API 20249 `GET /scheduling/chain/{chainId}/run/{runId}/nodes`、API 20494 `GET /scheduling/execution-log`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51572**（权限 21393） `scheduling:instance:read`，资源类型 `scheduling-runtime`，执行点 `tenant.scheduling.instance.read`。API 20348 `GET /scheduling/chain/{chainId}/run/{runId}/node/{nodeId}`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51573**（权限 21401） `scheduling:log:read`，资源类型 `scheduling-runtime`，执行点 `tenant.scheduling.log.read`。API 891 `GET /scheduling/task-instance/{instanceId}/log`、API 20500 `GET /scheduling/execution-log/{instanceId}`、API 20596 `GET /scheduling/execution-log/{instanceId}/control`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51574**（权限 21005） `scheduling:run-control:read`，资源类型 `scheduling-run-control`，执行点 `scheduling.run-control.read`。API 20545 `GET /scheduling/chain/{chainId}/run/{runId}/control`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51575**（权限 21369） `scheduling:run:list`，资源类型 `scheduling-runtime`，执行点 `tenant.scheduling.run.list`。API 20252 `GET /scheduling/chain/{chainId}/runs`、API 20509 `GET /scheduling/chain/runs`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51576**（权限 21377） `scheduling:run:read`，资源类型 `scheduling-runtime`，执行点 `tenant.scheduling.run.read`。API 20342 `GET /scheduling/chain/{chainId}/run/{runId}`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51577**（权限 21409） `scheduling:stats:read`，资源类型 `scheduling-runtime`，执行点 `tenant.scheduling.stats.read`。API 20255 `GET /scheduling/chain/{chainId}/stats`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51578**（权限 21081） `scheduling:task-type:list`，资源类型 `scheduling-task-type`，执行点 `tenant.scheduling.task-type.list`。API 21501 `GET /sys/scheduling/task-types`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51579**（权限 21088） `scheduling:task-type:read`，资源类型 `scheduling-task-type`，执行点 `tenant.scheduling.task-type.read`。API 21508 `GET /sys/scheduling/task-types/{id}`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51580**（权限 21121） `scheduling:task:list`，资源类型 `scheduling-task`，执行点 `tenant.scheduling.task.list`。API 21541 `GET /sys/scheduling/tasks`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51581**（权限 21128） `scheduling:task:read`，资源类型 `scheduling-task`，执行点 `tenant.scheduling.task.read`。API 21548 `GET /sys/scheduling/tasks/{id}`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51643**（权限 20597） `numbering:rule:audit:read`，资源类型 `numbering-rule-audit`，执行点 `numbering.audit.list`。API 19850 `GET /sys/numbering/rules/audit`。其他作用域来源 `PLATFORM:platform,TENANT:1,TENANT:3`。
- **51652**（权限 20844） `numbering:allocation:export`，资源类型 `numbering-allocation`，执行点 `numbering.ledger.export`。API 19843 `GET /sys/numbering/numbers/export`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51653**（权限 20837） `numbering:allocation:history:read`，资源类型 `numbering-allocation-history`，执行点 `numbering.ledger.history`。API 19767 `GET /sys/numbering/numbers/{allocationId}/history`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51654**（权限 20830） `numbering:allocation:list`，资源类型 `numbering-allocation`，执行点 `numbering.ledger.list`。API 19761 `GET /sys/numbering/numbers`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51655**（权限 20851） `numbering:sequence:read`，资源类型 `numbering-sequence`，执行点 `numbering.ledger.sequences`。API 20611 `GET /sys/numbering/numbers/sequence-states`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51658**（权限 20963） `numbering:governance:template:derive`，资源类型 `numbering-governance`，执行点 `numbering.governance.template.derive`。API 19937 `POST /sys/numbering/governance/derive-missing`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51663**（权限 20949） `numbering:governance:quota:read`，资源类型 `numbering-governance`，执行点 `numbering.governance.quota.read`。API 19925 `GET /sys/numbering/governance/quota`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51664**（权限 20956） `numbering:governance:template:diff`，资源类型 `numbering-governance`，执行点 `numbering.governance.template.diff`。API 19931 `GET /sys/numbering/governance/template-diff`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51669**（权限 20935） `numbering:flow:external:list`，资源类型 `numbering-business-flow`，执行点 `numbering.flow.external.list`。API 19968 `GET /sys/numbering/business-flow/{aggregateType}/{aggregateId}/external-numbers`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51670**（权限 20942） `numbering:flow:relation:list`，资源类型 `numbering-business-flow`，执行点 `numbering.flow.relation.list`。API 19974 `GET /sys/numbering/business-flow/{aggregateType}/{aggregateId}/relations`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51675**（权限 20921） `numbering:flow:external:register`，资源类型 `numbering-business-flow`，执行点 `numbering.flow.external.register`。API 19956 `POST /sys/numbering/business-flow/external-numbers`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51676**（权限 20928） `numbering:flow:relation:link`，资源类型 `numbering-business-flow`，执行点 `numbering.flow.relation.link`。API 19962 `POST /sys/numbering/business-flow/relations`。其他作用域来源 `TENANT:1,TENANT:3`。
- **51679**（权限 20914） `numbering:regulatory:list`，资源类型 `numbering-regulatory`，执行点 `numbering.regulatory.list`。API 20011 `GET /sys/numbering/regulatory/entries`。其他作用域来源 `TENANT:1,TENANT:3`。

### 平台产品负责人（2018，保留未激活）

直接分配 0，其中状态与期限匹配 0。关联继承边 0。

- **2848**（权限 1920） `workflow:platform:tenant-onboarding:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_tenant_onboarding.start`。API 74 `POST /sys/tenants/precheck`、API 565 `POST /sys/tenants`、按钮 9468 `/system/tenant`（父页面 646）、按钮 9757 `/platform/process`（父页面 298）。
- **2850**（权限 1923） `workflow:platform:tenant-plan-change:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_tenant_plan_change.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2853**（权限 1935） `workflow:platform:connector-publish:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_connector_publish.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2855**（权限 1938） `workflow:platform:template-publish:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_template_publish.start`。按钮 9757 `/platform/process`（父页面 298）。

### 平台运营负责人（2019，保留未激活）

直接分配 0，其中状态与期限匹配 0。关联继承边 0。

- **2862**（权限 1941） `workflow:platform:config-change:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_config_change.start`。按钮 9757 `/platform/process`（父页面 298）。

### 平台安全负责人（2020，保留未激活）

直接分配 0，其中状态与期限匹配 0。关联继承边 0。

- **2864**（权限 1926） `workflow:platform:tenant-suspend-restore:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_tenant_suspend_restore.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2866**（权限 1929） `workflow:platform:permission-publish:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_permission_publish.start`。按钮 9757 `/platform/process`（父页面 298）。
- **2868**（权限 1932） `workflow:platform:role-baseline-change:start`，资源类型 `workflow-business-request`，执行点 `workflow-business.platform_role_baseline_change.start`。按钮 9757 `/platform/process`（父页面 298）。

### 产品、运营、安全角色的八项处置复核

2026-11-19 对照 185 角色与流程种子、479 授权谱系和上面的 2026-11-18 本机只读快照。185 明确配置过下列八个发起绑定，同时分开声明相应的审批权限。历史设计能解释绑定来源，不能证明当前岗位有人承担发起职责。八条原绑定在迁移中原地保留。最近快照中三个角色均启用且无直接分配、无关联继承边，八个流程各有一个启用定义，业务申请、运行实例、历史实例及精确匹配发起动作的 PBAC 决策审计均为 0。同作用域正式来源为 0。

- **产品负责人 2018 · 2848**。租户开通，审核入驻、套餐及初始化方案。保留未激活。须明确产品负责人也承担开通提交职责后，才考虑限定 `platform_tenant_onboarding`。另核对开通复合入口需要的流程定义发起权。
- **产品负责人 2018 · 2850**。租户套餐、额度调整的产品侧审核。保留未激活。确认由产品岗位负责提交套餐变更后，限 `platform_tenant_plan_change`。
- **产品负责人 2018 · 2853**。连接器上架的产品侧审核。保留未激活。确认具体人员承担连接器发布提请后，限 `platform_connector_publish`，保留凭据引用与白名单校验。
- **产品负责人 2018 · 2855**。流程模板上架的产品侧审核。保留未激活。确认具体人员承担模板发布提请后，限 `platform_template_publish`，保留模板版本校验。
- **运营负责人 2019 · 2862**。生产配置变更，运营负责开通、变更、发布及运行结果复核。保留未激活。确认运营岗位负责提交配置变更单后，限 `platform_config_change`，保留变更对象和回滚校验。
- **安全负责人 2020 · 2864**。租户停用／恢复中的风险审核。保留未激活。明确的安全处置发起职责可支持单独授权 `platform_tenant_suspend_restore`，保留目标租户、原状态和独立审批。
- **安全负责人 2020 · 2866**。权限主数据发布的安全审核。保留未激活。仅在该岗位承担权限码变更提请时授权 `platform_permission_publish`。策略发布提案与审批属于各自的业务动作。
- **安全负责人 2020 · 2868**。角色基线变更的安全审核。保留未激活。仅在该岗位承担基线变更提请时授权 `platform_role_baseline_change`，保留授予上限和独立复核。

**处置建议为保留未激活 8 条、可直接归档 0 条、已证明确需正式授权 0 条。** 八个动作均有已部署流程、执行点和启用入口，且保有迁移谱系。后续若确定具体发起职责，最小授权限平台作用域、明确发起主体、单个 `:start` 动作及精确 `RESOURCE.processKey`。审批和最终执行业务命令仍独立裁决。

11 月 19 日早期核查记录：当时 MySQL 的 TCP 与 socket 均拒绝连接，先沿用 11 月 18 日快照。下方恢复后的查询补齐了该阶段的计数和三角色历史审计。

11 月 19 日 MySQL 恢复后，于上海时间 10:42 完成只读复核。连接的 `tiny_web` 服务器 UUID 与 479 审定目标一致，策略版本为 17。三个角色均启用且为内置角色，各自全部状态的直接分配、双向继承边以及历史角色分配申请均为 0。按审计表 `role_id` 命中 2018 两条、2019 八条、2020 两条。12 条均为 `PBAC_DECISION / ALLOW`，动作 `access:role:permissions:read`，执行点 `role.permissions.read`，记录的是对这些角色权限的读取。审计编号为 2018 的 1666598、1666600，2019 的 140390、140392、140393、140427、140429、140430、1666604、1666606，以及 2020 的 1666608、1666610。

八个绑定逐条回读均有启用权限及一个启用的平台流程定义，当前来源、历史来源回执、同平台作用域同动作来源、流程业务申请、运行实例、历史实例和八个发起动作的授权决策审计均为 0。历史申请与审计结论以本机现存记录为限。处置维持 **保留未激活 8 条，可直接归档 0 条，已证明确需正式授权 0 条**。查询均在只读事务中执行并回滚。

