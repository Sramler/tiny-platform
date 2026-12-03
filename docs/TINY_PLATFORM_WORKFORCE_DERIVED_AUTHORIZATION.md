# Tiny Platform 任职派生授权专题设计

> 文档治理状态：专题设计，受 PBAC 目标约束；适用分支：`sb4`；校准日期：2026-09-20。
> 本文保留领域事实、数据归属与治理职责；其中授权合并、默认行为及失效语义以 PBAC 目标设计为准，不独立定义通用策略引擎。目标设计不代表运行态已实现。
> 统一入口：[权限文档地图](./TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md)；最终演进目标：[PBAC 目标设计](./TINY_PLATFORM_PBAC_TARGET_DESIGN.md)。

> 状态：目标态设计  
> 上位设计：`TINY_PLATFORM_PERSONNEL_RELATIONSHIP_ASSIGNMENT_REDESIGN.md`
> 规范对象与英文命名：`TINY_PLATFORM_WORKFORCE_CANONICAL_DOMAIN_MODEL.md`

## 1. 固定决策

1. 运行时有效角色唯一从 `role_assignment` 解析；不得在每次请求中直接把岗位映射成角色。
2. 岗位、任职、人员关系、审批和人工操作通过 `role_assignment_source` 说明授权依据。
3. 同一 role + principal + scope 可以有多个来源；最后一个有效来源结束后角色才失效。
4. 岗位和人员不加入通用 `scope_type`。
5. 人员关系限制使用策略/DENY，不使用特殊角色码或 DataScope 字符串拼装。

## 2. RoleAssignmentSource

```text
role_assignment_source
- id
- role_assignment_id
- source_type
- source_key
- reason
- effective_from
- effective_to
- status
- approval_instance_id
- created_at
- updated_at
```

MySQL 唯一键必须使用：

```text
(role_assignment_id, source_type, source_key, normalized_tenant_id)
```

来源要求：

| sourceType | sourceKey |
|---|---|
| POSITION_ASSIGNMENT | assignment.id，必填 |
| WORKFORCE_POLICY | policy version id，必填 |
| ORGANIZATION_POLICY | policy version id，必填 |
| WORKFLOW_APPROVAL | approval/request id，必填 |
| MANUAL | authorization event/request id，必填 |
| IMPORT | import batch item id，必填 |
| BREAK_GLASS | emergency grant id，必填 |
| SYSTEM | stable system policy id，必填 |

`source_key` 是非空 VARCHAR，可承载数值 ID、UUID、审批号和版本 key；不允许匿名授权。

## 3. 状态裁决

```text
role assignment effective =
  assignment.status = ACTIVE
  AND assignment time valid
  AND manual hard-disable is false
  AND exists(active source within source interval)
```

- RoleAssignment 的 start/end 是授权硬边界；source 不能突破。
- 人工 DISABLED 优先于所有 source；source 恢复不能绕过人工禁用。
- 最后一个 source 结束时 assignment 进入 EXPIRED。
- 不同 role/scope 必须是不同 assignment；来源不能改变 assignment scope。
- 重新激活已 EXPIRED 授权需要新 source 和完整约束校验。

## 4. 岗位角色策略

```text
position_role_policy
- id
- tenant_id
- position_id / position_category
- role_id
- derived_scope_type
- derived_scope_rule
- grant_mode
- approval_policy_id
- version
- status
```

`derived_scope_rule`：

```text
ASSIGNMENT_UNIT
PARENT_UNIT
TENANT
EXPLICIT_UNIT
```

`grant_mode`：

```text
AUTOMATIC
APPROVAL_REQUIRED
MANUAL_ONLY
```

策略采用 `DRAFT -> VALIDATED -> PUBLISHED -> RETIRED`。发布前必须 dry-run 当前任职人员的角色增减 diff；高风险角色默认重新审批。

策略变化不得直接修改历史 source。新策略发布后生成新 source、结束旧 source，并保持审计链。

## 5. Scope 与 DataScope

Role scope 表示角色在哪个业务空间生效：

```text
PLATFORM, TENANT, ORG, DEPT
```

目标态固定收敛为 `UNIT`；必须通过独立任务整体完成 `ORG/DEPT -> UNIT` 数据和运行链迁移，不得局部混用或长期保留三套语义。

DataScope 表示可访问的数据：

```text
SELF, CUSTOM(USER/UNIT), UNIT, UNIT_AND_CHILD, TENANT, ALL
```

锚点由具体策略显式声明（如 active assignment unit）；所需锚点缺失时不得隐式回退主行政 membership 或 SELF。自助访问须为独立显式策略。人员成员关系本身不自动授予功能权限；统一裁决遵循 PBAC 目标设计。

## 6. DENY 策略

```text
authorization_policy
- id
- tenant_id
- effect
- subject_condition
- permission_id/action
- scope condition
- resource condition
- priority
- version
- status
```

裁决顺序：

```text
账号/成员/关系/任职安全前置失败
> 显式 DENY
> 条件 ALLOW
> 默认拒绝
```

示例：

```text
OUTSOURCED DENY sensitive_export
INTERN DENY final_payment_approval
SECONDMENT DENY approve_originating_unit_request
ACTING DENY delegate_again
```

DENY 面向 permission/action，不面向角色名称。PLATFORM 管理员不默认绕过租户业务 DENY；break-glass 必须由明确策略允许并强审计。

## 7. 职责分离

- 静态职责分离：角色互斥、先决条件和基数继续由 RBAC3 处理。
- 动态职责分离：同一业务对象上的申请/审批冲突由业务授权策略处理。
- 多任职角色不能无条件跨 scope 合并；只合并 TENANT 角色与当前精确 scope 的有效角色。
- 组织变更、岗位迁移和策略发布必须重新跑 RBAC3 和动态冲突预检。

## 8. Active context 与版本信号

```text
ActiveContext
- activeTenantId
- activeScopeType
- activeScopeId
- activeAssignmentId
- delegationId nullable
- organizationStructureVersion
- permissionsVersion
```

Token 只携带最小稳定声明；服务端校验 relationship、membership、assignment 和 source 的当前有效性。禁止把完整任职或人员关系快照放进 JWT。

信号规则：

| 事件 | 权限版本 | 强制安全失效 |
|---|---:|---:|
| assignment 普通增减 | 是 | 视风险 |
| role source 增减 | 是 | 高风险撤权时是 |
| organization structure commit | 是 | active scope 失效时是 |
| position abolished | 是 | active assignment 失效时是 |
| relationship ended | 是 | 必须 |
| tenant_user suspended/left | 是 | 必须 |
| explicit DENY 发布 | 是 | 高风险时必须 |

## 9. 平台支持与委托

平台人员进入租户必须使用独立 `support_access_grant/delegation`：

```text
actorUserId
targetTenantId
permissionCeiling
reason/ticketId
effectiveFrom/to
approvedBy
delegationId
```

审计同时记录实际操作者、委托依据、目标租户和有效身份。PLATFORM role 不自动转成租户业务 role。

## 10. 事件与一致性

采用事务 Outbox 发布：

```text
WorkforceRelationshipEnded
OrganizationMembershipChanged
PositionAssignmentActivated/Ended
OrganizationChangeCommitted
PositionAbolished
RoleAssignmentSourceActivated/Expired
AuthorizationPolicyPublished
```

消费者必须幂等，负责派生/撤销角色、提升版本、清理 active context、通知工作流和更新查询投影。每个事件具有 aggregateId、aggregateVersion、eventId 和 occurredAt。

## 11. 授权解释

提供内部解释能力，至少输出：

```text
账号与 tenant membership
人员关系
active membership/assignment
命中的 role assignment
每个 role 的 source
功能权限
DataScope
DENY
最终裁决及版本
```

解释接口不得返回超出调用者字段权限的 PII。

## 12. 完成条件

- 同一角色多来源的创建、结束、人工禁用和恢复均有测试。
- sourceKey 为空、跨租户或无效任职全部 fail closed。
- 岗位策略发布具有 diff、审批和幂等物化证据。
- DENY 优先级、动态职责分离和 break-glass 有反向测试。
- Token/Session 在关系结束、岗位撤销和组织切换后不能继续使用旧上下文。
- 授权解释可还原“谁、因何、在何范围、为何允许/拒绝”。
