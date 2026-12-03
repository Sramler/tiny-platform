# Tiny Platform 人员核心模型实施任务卡

> 状态：可执行实施路线；所有卡片初始均为未实施  
> 开发主干：`sb4`  
> 架构入口：`TINY_PLATFORM_WORKFORCE_CORE_EXTENSION_ARCHITECTURE.md`  
> 规范对象：`TINY_PLATFORM_WORKFORCE_CANONICAL_DOMAIN_MODEL.md`  
> 单据连续性：`TINY_PLATFORM_WORKFORCE_BUSINESS_RECORD_CONTINUITY.md`  
> 物理模型：`TINY_PLATFORM_WORKFORCE_PHYSICAL_DATA_MODEL.md`  
> API 契约：`TINY_PLATFORM_WORKFORCE_COMMAND_API_CONTRACT.md`  
> 迁移手册：`TINY_PLATFORM_WORKFORCE_MIGRATION_AND_CUTOVER_RUNBOOK.md`  
> 安全验收：`TINY_PLATFORM_WORKFORCE_ACCEPTANCE_AND_SECURITY_MATRIX.md`  
> 当前态裁决：`TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md`

## 1. 实施总原则

1. 每张卡应能独立评审、验证和回滚，默认对应一个小型 PR 或一个明确提交批次。
2. 数据库 changeset 编号在实施时从 `db.changelog-master.yaml` 当前末尾申请，本文不预占固定编号。
3. 所有新表先 Expand；M2 主读链全部切换并验证前不得 Drop `user_unit`。
4. 不做长期双写：迁移窗口内旧表冻结写，新模型成为唯一新写真相源；旧读链逐条切换。
5. 不从 `user_unit` 猜测岗位。旧记录只能迁为 OrganizationMembership；Position/Assignment 需要权威来源。
6. 数据库迁移卡必须包含真实 SpringLiquibase/应用启动验证。
7. 涉及授权、active context 或 Token 失效的卡必须覆盖 Session 与 Bearer 两条链。
8. 同一 `tiny-oauth-server` Maven 模块不得并发执行 compile/test。
9. 每卡必须在交付说明中写清“本卡负责/不负责”，不得把关键验证默认推给下一卡。

## 2. 依赖总图

```text
Wave 0 设计冻结与基线
  -> Wave 1 数据与领域基础
      -> Wave 2 命令/API/事件能力
          -> Wave 3 历史数据迁移
              -> Wave 4 运行读链切换
                  -> Wave 4.5 业务单据连续性切换
                      -> Wave 5 API/前端破坏性切换
                          -> Wave 6 ORG/DEPT -> UNIT
                              -> Wave 7 user_unit 删旧

Wave 1 Extension SPI/Outbox
  -> Wave 8 代表性扩展验收

Wave 2 Business Continuity SPI
  -> Wave 4.5 单据和责任交接切换
```

禁止跳跃：Wave 3 对账未通过不能进入 Wave 4；Wave 4 所有运行消费者未切换不能进入 Wave 7。

## 3. 发布门

| Gate | 条件 | 允许进入 |
|---|---|---|
| G0 | Canonical、Physical、Command/API、Migration、Security/Acceptance 五类实现契约冻结 | 数据库实现 |
| G1 | 新核心表、外键、索引、状态机和 Outbox 启动通过 | 新 API |
| G2 | 新命令链、审计和扩展 SPI 通过 | 历史迁移 |
| G3 | 历史数据异常清零、对账一致 | 运行读链切换 |
| G4 | active scope、DataScope、角色和权限版本不再读 user_unit | 业务单据连续性切换 |
| G4.5 | 在途任务、owner、assignee、custodian 交接与对账闭合 | 前端切换 |
| G5 | 旧写 API 关闭、前端不再提交旧字段 | UNIT 迁移 |
| G6 | ORG/DEPT 运行数据与代码残留清零 | user_unit Drop |
| G7 | 真实启动、E2E、残留门禁全绿 | 模型替换完成 |

## 4. Wave 0：设计冻结与基线

### WF-00A：规范术语冻结

负责：

- 固化 Person/User、Membership/Assignment、Position/Role、Principal/Source/Scope；
- 固化 Java、表、DTO、REST、TS 和事件命名；
- 固化正式 API 资源名称。

不负责：创建数据库或业务代码。

产物：Canonical Domain Model 的评审记录和术语扫描清单。

验收：不存在 `Employee extends User`、Institution 平行树、Department JPA 子类、Position=Role、PERSON/POSITION scope 设计。

### WF-00B：当前数据质量审计

负责新增只读脚本，统计：

- user 无/重复 tenant membership；
- user_unit 无主、多个主、LEFT 主记录；
- unit 悬空父节点、环、跨租户引用、无效类型；
- user_unit 悬空 user/unit、跨租户、不一致状态；
- ORG/DEPT role scope 指向错误类型或错误 tenant；
- DataScope CUSTOM 悬空 target。

不负责：自动修复。

建议路径：

```text
scripts/platform/verify-workforce-migration-readiness.sh
```

验收：输出脱敏汇总和可导出的 anomaly ID；退出码 0/1/2 遵循测试手册。

### WF-00C：性能与容量基线

负责记录当前：组织节点数、人员数、user_unit 数、角色分配数、DataScope 查询延迟、权限版本计算延迟。

不负责：性能优化。

验收：形成后续迁移与查询投影的对比基线，明确大租户样本规模。

### WF-00D：迁移开关与状态登记

新增统一迁移状态：

```text
LEGACY_READ_WRITE
NEW_WRITE_LEGACY_READ
NEW_READ_WRITE
LEGACY_CONTRACTED
```

该状态只用于发布保护和启动校验，不允许业务请求按用户随机走两套真相源。

验收：非法阶段组合阻断启动；生产环境不能通过普通配置回退到双写。

### WF-00E：物理模型冻结

按 `TINY_PLATFORM_WORKFORCE_PHYSICAL_DATA_MODEL.md` 确认最终字段、复合租户 FK、生成列、CHECK、索引、删除行为、MySQL 能力和时间并发锁。

验收：所有未决项有明确结论；生成 DDL 草案在目标 MySQL 实例验证，不只做语法评审。

### WF-00F：命令/API 契约冻结

按 `TINY_PLATFORM_WORKFORCE_COMMAND_API_CONTRACT.md` 冻结状态矩阵、DTO、错误码、权限码、幂等和事务/Saga 边界。

验收：后端、前端、工作流和安全评审使用同一契约；不再允许实现阶段自行增加状态跳转。

### WF-00G：迁移演练设计

按 `TINY_PLATFORM_WORKFORCE_MIGRATION_AND_CUTOVER_RUNBOOK.md` 实现 readiness SQL/脚本草案、anomaly 目录、映射、对账、备份和回滚决策表。

验收：在脱敏副本或等价测试库完成一次只读预检演练，未执行生产写迁移。

### WF-00H：安全与容量基线

按 `TINY_PLATFORM_WORKFORCE_ACCEPTANCE_AND_SECURITY_MATRIX.md` 确认实际规模、性能目标、威胁控制、标准租户数据集和 E2E 组合。

验收：实际峰值超过参考包络时先更新容量设计；安全控制均有计划中的自动化反向测试。

G0 条件：WF-00A～WF-00H 全部完成。

## 5. Wave 1：数据与领域基础

### WF-01A：Person 基础模型

数据库：`person`、`person_merge_record`、`user.person_id`。

后端建议包：

```text
infrastructure/auth/person/domain
infrastructure/auth/person/repository
infrastructure/auth/person/service
```

验收：

- person_no 唯一；
- User 可选绑定 Person；
- 服务账号允许无 Person；
- person 合并不合并账号角色；
- Liquibase fresh/upgrade 启动通过。

### WF-01B：OrganizationStructure 基础模型

数据库：`organization_structure`、结构版本字段、`organization_unit.structure_id`。

迁移：为每个 tenant 创建默认 ADMINISTRATIVE 结构，将现有 unit 挂入该结构。

验收：每租户恰好一个当前 ACTIVE 行政结构；跨租户 structure/unit 被数据库或服务拒绝。

### WF-01C：组织类型与 Profile

扩展 unit type：GROUP、LEGAL_ENTITY、BUSINESS_UNIT、BRANCH、DIVISION、DEPARTMENT、SECTION、TEAM、PROJECT、COMMITTEE、VIRTUAL。

新增最小 Profile：`legal_entity_profile`、`branch_profile`。其他 Profile 按真实字段需求新增，不创建空壳表。

验收：父子能力矩阵、成员/岗位/scope 能力矩阵和 Profile 类型匹配测试通过。

### WF-01D：WorkforceRelationship 模型

数据库与实体：`workforce_relationship`。

验收：

- tenant/person/法人一致；
- 类型、状态和 `[from,to)` CHECK；
- EMPLOYEE/INTERN/DISPATCHED 法人要求；
- OUTSOURCED/DISPATCHED 的供应商引用要求；
- 类型转换不能原地修改。

### WF-01E：OrganizationMembership 模型

数据库与实体：`organization_membership`。

验收：

- relationship/person/unit 同租户；
- membership 区间被 relationship 覆盖；
- 主行政归属只能是 ADMINISTRATIVE；
- PROJECT/COMMITTEE 不能成为主行政归属；
- 主行政关系时间不重叠，并发创建只能成功一条。

### WF-01F：Position 模型

数据库与实体：`position`。

验收：岗位 tenant/unit 一致；code 租户内唯一；headcount 和状态约束；有历史任职的岗位不可删除。

### WF-01G：PositionAssignment 与 ReportingLine

数据库与实体：`position_assignment`、`assignment_reporting_line`。

验收：

- relationship/membership/position/unit 同租户；
- assignment 区间被 relationship 和 membership 覆盖；
- 主岗区间不重叠；
- 工作量和编制并发约束；
- SECONDMENT/ACTING 引用规则；
- reporting line 两端有效且同 tenant。

### WF-01H：RoleAssignmentSource

数据库与实体：`role_assignment_source`，使用非空 `source_key VARCHAR(128)` 和 normalized tenant 生成列。

验收：

- 所有 source type 必须有稳定 sourceKey；
- 多来源共享同一 role assignment；
- 最后一个来源结束才使授权过期；
- 人工硬禁用优先于来源恢复；
- 跨租户来源 fail closed。

### WF-01I：事务 Outbox 与核心事件信封

数据库：Outbox 表及处理状态；定义统一 `eventId/schemaVersion/aggregateVersion/correlationId/causationId`。

验收：事务提交才产生事件；重复消费幂等；失败进入重试/死信；事件不泄露不必要 PII。

### WF-01J：扩展注册与能力基座

数据库：extension installation、tenant capability；定义 validator、impact contributor、policy contributor SPI。

验收：核心先执行、扩展后执行；扩展只能加强约束；不兼容核心版本阻断启动；未启用 capability 不加载租户扩展。

G1 条件：WF-01A～WF-01J 全部完成并通过真实启动。

## 6. Wave 2：命令、API 与治理能力

### WF-02A：Person 命令与查询

API：`/sys/persons`，包含创建、查询、绑定账号、合并预检和合并命令。

不负责：人员关系和任职。

验收：权限载体闭包、PII 字段权限、审计和合并反向测试。

### WF-02B：WorkforceRelationship 状态机 API

API：`/sys/workforce-relationships`；状态变化使用 activate/suspend/end/cancel 命令，普通 PUT 不修改状态。

验收：类型转换、暂停策略、重新入职和到期实时失效。

### WF-02C：OrganizationMembership API

API：`/sys/organization-memberships`。

验收：设置主行政关系、跨部门、借入、项目/委员会成员；无岗位成员正常展示但不获得角色。

### WF-02D：Position API

API：`/sys/positions`；只负责岗位定义和普通非结构属性更新。

验收：岗位状态机、编制查询、单位能力校验；撤销不走普通 DELETE。

### WF-02E：PositionAssignment API

API：`/sys/position-assignments`，包含 activate/suspend/end/secondment/acting。

验收：主兼职、借调、代理、工作量、编制、汇报线与幂等命令。

### WF-02F：组织 Change Plan

API：创建、precheck、impact、submit、schedule、execute、rollback/reconcile。

验收：版本漂移、未登记引用、未分配项均阻断；大批次不暴露半迁移结构。

### WF-02G：岗位 Change Plan

覆盖 ABOLISH/MERGE/REPLACE/MOVE/SPLIT，逐条处置 assignment、role source、reporting line 和在途任务。

验收：不能用普通 CRUD 撤销岗位；迁移岗位重新计算权限。

### WF-02H：PositionRolePolicy

实现 DRAFT/VALIDATED/PUBLISHED/RETIRED、权限增减 diff、AUTOMATIC/APPROVAL_REQUIRED/MANUAL_ONLY。

验收：策略发布只通过 role assignment source 影响授权；高风险角色需要审批。

### WF-02I：授权解释和 DENY 基座

实现内部 explain 能力和统一 policy 裁决，输出 Principal/Source/Scope/Role/Permission/DataScope/Context/Policy。

验收：DENY 优先，解释遵守 PII 权限，不暴露其他租户事实。

### WF-02J：业务单据连续性基座

实现：

- `business_record_reference_registry`；
- responsibility transfer plan/item；
- BusinessRecordImpactContributor；
- BusinessResponsibilityTransferHandler；
- WorkflowTaskTransferHandler；
- orphan owner/assignee/custodian 对账。

验收：未登记引用默认阻断；历史 actor 不可转移；current owner/assignee/custodian 可幂等转移；预检绑定源版本。

G2 条件：WF-02A～WF-02J 完成；新写命令全部走新模型、审计和 Outbox；尚未切换旧运行读链。

## 7. Wave 3：历史数据迁移

### WF-03A：Person 回填

为可识别自然人的现有 user 建 Person；服务账号按规则跳过。建立 user/person 对账。

禁止：按姓名或手机号静默合并多个账号。

### WF-03B：WorkforceRelationship 回填

以有效 tenant_user 为候选生成迁移 relationship。无法确定类型、法人或供应商的记录进入 anomaly，不默认全部判为 EMPLOYEE。

### WF-03C：OrganizationMembership 回填

- user_unit 主记录 -> 主 ADMINISTRATIVE membership；
- 非主记录 -> AFFILIATED 或人工确认；
- 无主、多主、错误 unit type、悬空和跨租户全部阻断。

### WF-03D：RoleAssignmentSource 回填

现有直接授权回填明确 `IMPORT` 或 `MANUAL` 来源及迁移批次 key；不得生成空 sourceKey。

### WF-03E：岗位与任职导入

仅从权威岗位/人事数据导入 Position/Assignment。没有权威来源的租户允许暂时只有 membership，不生成“部门成员”虚假岗位。

### WF-03F：迁移对账与冻结旧写

对账：

```text
user/person
tenant membership/relationship
active user_unit/active organization membership
role assignment/source
orphan/cross-tenant/interval conflicts
```

对账为零后，迁移状态进入 `NEW_WRITE_LEGACY_READ`，关闭旧 user_unit 写入口。

G3 条件：所有阻断 anomaly 为零、迁移可幂等重跑、真实升级启动通过。

## 8. Wave 4：运行读链切换

每张卡只切一个运行消费者，禁止大爆炸替换。

### WF-04A：当前成员查询投影

建立 current organization membership projection 和索引，组织成员列表先切新投影。

### WF-04B：RoleAssignmentSyncService 成员解析

把 unit scope 角色反向成员解析从 user_unit 切到有效 membership + tenant_user + relationship。

### WF-04C：DataScope 默认锚点

切换为 active assignment unit -> PRIMARY assignment -> 主行政 membership -> SELF/fail closed。

必须重写并锁定 Contract B，不再引用 user_unit 主部门。

### WF-04D：DataScope 可见人员集合

user/org/menu/resource/dict/scheduling/export 等已接入模块逐个改为 membership/assignment 投影，保留各模块定向回归证据。

### WF-04E：ActiveAssignment Context

JWT/Session 增加成对 activeAssignment 声明和服务端权威校验；冲突、孤儿、过期 fail closed。

### WF-04F：TenantContextFilter active scope 准入

ORG/DEPT 阶段先使用有效 membership/assignment 证明可进入；不能只按旧 user_unit 判断。

### WF-04G：PermissionsVersion 和强制失效

版本输入改为 relationship/membership/assignment/source/structure；关系结束、成员失效等强风险动作提升安全版本。

### WF-04H：运行残留门禁

新增源码扫描，确保除迁移/删旧代码外：

```text
TenantContextFilter
DataScopeResolverService
RoleAssignmentSyncService
PermissionVersionService
UserServiceImpl
```

均不再依赖 UserUnitRepository/UserUnitService。

G4 条件：核心运行读链完全不读 user_unit；Session/Bearer 和定向测试全绿。

## 8.1 Wave 4.5：业务单据与责任连续性切换

本阶段必须在正式启用离职/退休/组织撤并自动执行前完成。

### WF-04I：Workflow 待办交接

覆盖已认领、未认领候选、委托、升级和已完成任务。已完成处理人不改写；在途任务转派、共享队列或阻断策略显式化。

### WF-04J：ExportTask 与 Scheduling 责任交接

- ExportTask：owner、历史文件、敏感下载权限；
- Scheduling：DAG owner、定时任务负责人、运行历史；
- 运维历史契约继续独立于 active DataScope，但读取必须服从当前功能权限和租户边界。

### WF-04K：历史单据访问与快照

建立 actor/person/assignment/unit/structureVersion 最小快照协议；历史 actor 不获得永久读取权，当前 owner/custodian 和数据分类参与访问裁决。

### WF-04L：离职、退休与组织变更交接编排

将 relationship end、retirement、position abolish、organization change 与责任 transfer plan 编排；先完成或提交责任交接，再结束职责和权限，阻断项失败时不得产生无人负责单据。

### WF-04M：单据连续性门禁

新增对账脚本，确认：

```text
orphan current owner = 0
orphan current assignee = 0
orphan custodian = 0
unregistered blocking reference = 0
completed record actor rewrite = 0
```

门禁条件：WF-04I～WF-04M 完成后，才能在生产启用自动离职、退休和组织/岗位 change plan 执行。

## 9. Wave 5：API 与前端破坏性切换

### WF-05A：用户 DTO 切断组织字段

从后端和前端删除 `unitIds/primaryUnitId`；账号管理不再顺带修改组织关系。

### WF-05B：旧组织成员 API 下线

删除旧 `/sys/org/{unitId}/users*` 和 `/sys/org/user/{userId}/units` 写读契约。切换窗口可返回明确 410，不提供静默适配。

### WF-05C：人员管理前端

新增 Person、WorkforceRelationship 管理页面；账号页面只管理账号和 tenant membership。

### WF-05D：组织成员前端

组织页展示 OrganizationMembership 及当前 Assignments；支持无岗位成员、跨部门、借入、项目/委员会成员。

### WF-05E：岗位和任职前端

新增岗位、任职、借调、代理、汇报线页面，撤销和合并进入 Change Plan 向导。

### WF-05F：组织变更前端

实现影响清单、未决映射、审批状态、执行进度、失败批次和对账结果；禁止一个确认框直接合并部门。

### WF-05G：前端/API 残留门禁

扫描 `UserUnit`、`unitIds`、`primaryUnitId` 和旧 URL；OpenAPI、TS 类型、表单和测试残留为零。

G5 条件：所有正式调用方只使用新 API，旧契约明确失效。

## 10. Wave 6：ORG/DEPT 到 UNIT 整线迁移

### WF-06A：Scope 数据预检

盘点 role assignment、RBAC3、DataScope、audit、runtime version、JWT/Session 和前端 scope 类型；为每条 ORG/DEPT 记录解析唯一 unit。

### WF-06B：数据库 Expand 与回填

扩展 CHECK/索引支持 UNIT，回填新 scope 列或影子表；当前读链仍只读旧 scope，禁止混合。

### WF-06C：后端原子切换

一次切换 RoleAssignment、RBAC3、DataScope、TenantContext、PermissionVersion、审计和 runtime version 的统一 UNIT 语义。

### WF-06D：Token/Session 与前端切换

claims、Session、active scope API、HeaderBar 和各页面统一 UNIT；旧 ORG/DEPT token 明确失效或受控刷新。

### WF-06E：UNIT 残留与真实链路门禁

数据库和源码中的运行态 ORG/DEPT 为零；历史审计字符串可保留但不得参与裁决。

G6 条件：系统只有 PLATFORM/TENANT/UNIT 三种运行 scope。

## 11. Wave 7：删旧与最终收口

### WF-07A：删除 UserUnit 代码

删除 domain/repository/service/DTO/controller 注入和测试 mock；迁移代码保留在明确历史包或脚本中。

### WF-07B：删除 user_unit 表

追加 Liquibase Drop changeset；执行前门禁确认无读写、无外键、无运行库残留需求。

### WF-07C：删除迁移开关和兼容代码

状态固定为 `LEGACY_CONTRACTED`，移除旧路径分支，禁止迁移开关继续成为永久复杂度。

### WF-07D：文档当前态切换

将授权任务清单、Layered Model、DataScope 指南和测试手册更新为新运行态；历史设计保留历史标签。

### WF-07E：最终验证

至少执行：

```text
bash scripts/platform/verify-platform-local-dev-stack.sh
bash scripts/platform/mvn-platform-boot-gate-sequential.sh
bash scripts/platform/verify-authorization-doc-current-state-drift.sh
bash scripts/platform/verify-api-endpoint-controller-drift.sh
bash scripts/platform/verify-test-db-residuals.sh
```

同时完成真实 SpringLiquibase/应用启动和 Session/Bearer/UNIT active context E2E。

G7 条件：旧模型残留为零，交付 SHA 对应全部验证证据。

## 12. Wave 8：扩展机制真实验收

Wave 8 可在核心稳定后与 Wave 6/7 的非冲突工作并行，但不能修改核心表规避 SPI。

### WF-08A：国家扩展

实现一个代表性扩展，例如中国编制或全球派驻。必须包含独立表、capability、validator/policy、事件和卸载预检。

### WF-08B：行业扩展

实现制造资质或零售门店任职；证明资格/地点事实能影响 assignment 或 DENY，而不修改核心 Position/User。

### WF-08C：客户扩展

实现客户特有职级或审批；禁止核心 `if tenantCode`、客户专属列和直接权限注入。

### WF-08D：扩展生命周期 E2E

覆盖安装、tenant 启用、升级、停用、卸载、事件重放、授权解释和不安全卸载阻断。

完成标准：三个扩展均不要求修改核心聚合或有效角色解析主链。

## 13. 每卡统一交付模板

```text
Card:
Objective:
In scope:
Out of scope:
Schema changes:
Backend changes:
Frontend changes:
Permission/carrier changes:
Migration/backfill:
Tests:
Real startup verification:
Rollback:
Residual scan:
Evidence SHA:
```

数据库卡的 Rollback 不能只写 Liquibase rollback；必须说明已产生业务数据后的恢复策略。破坏性 Contract 卡必须说明备份、恢复窗口和不可逆边界。

## 14. 推荐提交批次

为了控制评审规模，建议：

```text
Batch 1: WF-00A~D
Batch 2: WF-00E~H
Batch 3: WF-01A~C
Batch 4: WF-01D~G
Batch 5: WF-01H~J
Batch 6: WF-02A~E
Batch 7: WF-02F~J
Batch 8: WF-03A~F
Batch 9: WF-04A~D
Batch 10: WF-04E~H
Batch 11: WF-04I~M
Batch 12: WF-05A~G
Batch 13: WF-06A~E
Batch 14: WF-07A~E
Batch 15: WF-08A~D
```

同一 Batch 内也应按卡片顺序提交；数据库和运行消费者不得在一个不可审查的超大提交中混合完成。
