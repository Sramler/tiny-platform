# Tiny Platform 人员核心命令与 API 契约

> 状态：目标态实现契约；接口尚未实现  
> 规范命名：`TINY_PLATFORM_WORKFORCE_CANONICAL_DOMAIN_MODEL.md`

## 1. 通用协议

- REST 资源使用复数 kebab-case。
- 创建返回 201；同步命令成功返回 200/204；异步 Plan 返回 202。
- 写请求必须携带幂等键；更新和状态命令携带 `expectedVersion`。
- 普通 PUT/PATCH 不得直接修改 lifecycle status。
- 批量命令默认全量预检后执行；需要部分成功时必须使用 Plan/Item 并逐项返回结果。
- 所有 tenant、person、unit、assignment 和 role ID 均由后端从当前上下文和权威表验证，不信任前端组合。

统一错误响应沿用项目 BusinessException 结构，增加稳定 `errorCode`、`details`、`conflictIds`、`currentVersion`。

## 2. 状态命令矩阵

### 2.1 WorkforceRelationship

| 当前 | 命令 | 目标 | 关键前置 | 安全副作用 |
|---|---|---|---|---|
| DRAFT | submit | PENDING | 字段完整、无冲突 | 无权限 |
| PENDING | activate | ACTIVE | 法人/外部组织、时间、主归属计划有效 | 允许后续任职授权 |
| DRAFT/PENDING | cancel | CANCELLED | 无已生效依赖 | 无 |
| ACTIVE | suspend | SUSPENDED | suspensionPolicy 明确 | 清 active assignment、按策略撤权 |
| SUSPENDED | resume | ACTIVE | 当前关系仍满足准入 | 重算，不自动恢复已撤销人工授权 |
| ACTIVE/SUSPENDED | end | ENDED | 责任交接预检通过；紧急模式例外 | 撤 source、提升安全版本 |

禁止类型原地转换；实习转正式等创建新 relationship。

### 2.2 OrganizationMembership

| 当前 | 命令 | 目标/效果 | 前置 |
|---|---|---|---|
| DRAFT | activate | ACTIVE | relationship/unit 有效、区间覆盖、主行政不重叠 |
| ACTIVE | set-primary-administrative | ACTIVE | type=ADMINISTRATIVE、同 relationship 锁定校验 |
| ACTIVE | suspend | SUSPENDED | 下属 assignment 处置明确 |
| SUSPENDED | resume | ACTIVE | 冲突复检 |
| ACTIVE/SUSPENDED | end | ENDED | assignment 结束/迁移完成 |

### 2.3 Position

| 当前 | 命令 | 目标 | 前置 |
|---|---|---|---|
| DRAFT | activate | ACTIVE | unit 可定义岗位 |
| ACTIVE | suspend | SUSPENDED | 新任职冻结策略明确 |
| SUSPENDED | resume | ACTIVE | unit 仍有效 |
| ACTIVE/SUSPENDED | change-plan execute | ABOLISHED/ENDED | assignment、role、workflow 全部处置 |

禁止有历史任职的 Position DELETE。

### 2.4 PositionAssignment

| 当前 | 命令 | 目标 | 前置 |
|---|---|---|---|
| DRAFT | submit | PENDING | relationship/membership/position 同 tenant |
| PENDING | activate | ACTIVE | 区间、主岗、编制、工作量、RBAC3/策略通过 |
| DRAFT/PENDING | cancel | CANCELLED | 无有效来源 |
| ACTIVE | suspend | SUSPENDED | 责任/授权策略明确 |
| SUSPENDED | resume | ACTIVE | 全量复检 |
| ACTIVE/SUSPENDED | end | ENDED | 在途责任处置、来源撤权 |

SECONDMENT/ACTING 使用专门创建命令，不通过普通 create 伪造 sourceAssignment。

### 2.5 RoleAssignmentSource

| 当前 | 命令 | 目标 | 前置 |
|---|---|---|---|
| PENDING | activate | ACTIVE | source 有效、角色约束通过 |
| ACTIVE | expire | EXPIRED | 结束时间或来源结束 |
| ACTIVE | disable | DISABLED | 人工/安全原因 |
| DISABLED | enable | ACTIVE | 来源仍有效、重新校验 |

最后一个有效 source 结束后，RoleAssignment 进入 EXPIRED；人工硬禁用不因 source 恢复自动解除。

## 3. 正式 API

### 3.1 Person

```text
POST   /sys/persons
GET    /sys/persons/{personId}
GET    /sys/persons
POST   /sys/persons/{personId}/user-links
POST   /sys/person-merges/precheck
POST   /sys/person-merges
```

Person DTO 不默认返回证件、联系方式和合同字段；扩展摘要单独授权。

### 3.2 WorkforceRelationship

```text
POST /sys/workforce-relationships
GET  /sys/workforce-relationships/{id}
GET  /sys/workforce-relationships
PUT  /sys/workforce-relationships/{id}
POST /sys/workforce-relationships/{id}/submit
POST /sys/workforce-relationships/{id}/activate
POST /sys/workforce-relationships/{id}/suspend
POST /sys/workforce-relationships/{id}/resume
POST /sys/workforce-relationships/{id}/end
POST /sys/workforce-relationships/{id}/cancel
```

### 3.3 Organization

```text
GET  /sys/organization-structures/current
GET  /sys/organization-units
GET  /sys/organization-units/{id}
POST /sys/organization-units
PUT  /sys/organization-units/{id}

POST /sys/organization-memberships
GET  /sys/organization-memberships/{id}
GET  /sys/organization-memberships
PUT  /sys/organization-memberships/{id}
POST /sys/organization-memberships/{id}/activate|suspend|resume|end
POST /sys/organization-memberships/{id}/set-primary-administrative
```

结构变更不走普通 unit update：

```text
POST /sys/organization-change-plans
POST /sys/organization-change-plans/{id}/precheck
POST /sys/organization-change-plans/{id}/submit
POST /sys/organization-change-plans/{id}/approve
POST /sys/organization-change-plans/{id}/schedule
POST /sys/organization-change-plans/{id}/execute
GET  /sys/organization-change-plans/{id}/impact
GET  /sys/organization-change-plans/{id}/reconciliation
```

### 3.4 Position/Assignment

```text
POST/GET/PUT /sys/positions[/id]
POST /sys/position-change-plans [...plan commands...]

POST /sys/position-assignments
GET  /sys/position-assignments/{id}
GET  /sys/position-assignments
PUT  /sys/position-assignments/{id}
POST /sys/position-assignments/{id}/submit|activate|suspend|resume|end|cancel
POST /sys/position-assignments/{id}/secondments
POST /sys/position-assignments/{id}/acting-assignments
```

### 3.5 Responsibility Transfer

```text
POST /sys/business-responsibility-transfer-plans
POST /sys/business-responsibility-transfer-plans/{id}/precheck
POST /sys/business-responsibility-transfer-plans/{id}/submit
POST /sys/business-responsibility-transfer-plans/{id}/execute
GET  /sys/business-responsibility-transfer-plans/{id}/impact
GET  /sys/business-responsibility-transfer-plans/{id}/reconciliation
```

### 3.6 Active Context

目标请求：

```json
{
  "scopeType": "UNIT",
  "scopeId": 101,
  "activeAssignmentId": 9001,
  "expectedPermissionsVersion": "..."
}
```

目标响应明确 `tokenRefreshRequired`、新 context、结构版本和权限版本。当前 ORG/DEPT 到 UNIT 切换前不得提前发布该最终契约。

## 4. DTO 最小字段

所有写 DTO 包含：

```text
expectedVersion（更新/命令）
effectiveFrom/effectiveTo（适用对象）
reason（高风险命令）
```

所有响应包含：

```text
id
status
version
effectiveFrom/effectiveTo
createdAt/updatedAt
```

Plan 响应额外包含 impactDigest、sourceVersion、unresolvedCount、blockingCount、executionProgress、reconciliationStatus。

## 5. 错误码

### 身份与关系

```text
PERSON_LINK_CONFLICT
PERSON_MERGE_CONFLICT
WORKFORCE_RELATIONSHIP_CONFLICT
WORKFORCE_RELATIONSHIP_TYPE_IMMUTABLE
RELATIONSHIP_PERIOD_INVALID
EXTERNAL_ORGANIZATION_REQUIRED
```

### 组织与任职

```text
ORGANIZATION_STRUCTURE_VERSION_CONFLICT
ORGANIZATION_UNIT_CAPABILITY_DENIED
ORGANIZATION_PARENT_TYPE_INVALID
PRIMARY_MEMBERSHIP_OVERLAP
MEMBERSHIP_OUTSIDE_RELATIONSHIP_PERIOD
PRIMARY_ASSIGNMENT_OVERLAP
ASSIGNMENT_OUTSIDE_MEMBERSHIP_PERIOD
HEADCOUNT_EXCEEDED
WORKLOAD_RATIO_EXCEEDED
SECONDMENT_SOURCE_REQUIRED
ACTING_SOURCE_REQUIRED
REPORTING_LINE_CONFLICT
```

### 授权与上下文

```text
ROLE_ASSIGNMENT_SOURCE_INVALID
ROLE_ASSIGNMENT_SOURCE_CONFLICT
ACTIVE_ASSIGNMENT_INVALID
ACTIVE_CONTEXT_CONFLICT
UNIT_SCOPE_NOT_ALLOWED
AUTHORIZATION_POLICY_DENIED
```

### 变更与交接

```text
CHANGE_PLAN_VERSION_CONFLICT
CHANGE_PLAN_HAS_UNRESOLVED_ITEMS
CHANGE_PLAN_REFERENCE_UNREGISTERED
CHANGE_PLAN_RECONCILIATION_FAILED
BUSINESS_RESPONSIBILITY_ORPHANED
WORKFLOW_TASK_TRANSFER_BLOCKED
EMERGENCY_HANDOVER_QUEUE_UNAVAILABLE
```

## 6. 权限码建议

```text
workforce:person:view|create|edit|merge
workforce:relationship:view|create|edit|activate|suspend|end
workforce:membership:view|create|edit|activate|end
workforce:position:view|create|edit|change
workforce:assignment:view|create|edit|activate|suspend|end
workforce:organization-change:view|create|approve|execute
workforce:responsibility-transfer:view|create|approve|execute
workforce:authorization-explain:view
```

PII 与导出独立权限，不由上述 view 自动包含。

## 7. 事务边界

本地事务：单个 relationship/membership/position/assignment/source 状态命令，以及 Outbox 同事务写入。

Saga/Plan：人员离开、组织变更、岗位撤销、责任交接、跨模块待办转移。Plan 执行不能在一个超大数据库事务中修改所有模块。

安全规则：

- 计划离开在 effectiveAt 协调交接和撤权；
- 紧急停用立即强制失效，再进入受控队列；
- 权限撤销不得等待异步投影；
- 事件消费者不得直接改变另一个聚合状态，必须调用正式命令。

## 8. 幂等与并发

- 创建与命令使用 `Idempotency-Key`；同 key 不同 payload 返回冲突。
- `expectedVersion` 不匹配返回 409 和 currentVersion。
- 区间/编制校验前锁定 relationship/position 聚合行。
- Plan precheck 绑定 sourceVersion/impactDigest；执行前再次比较。
- Outbox/event consumer 使用 eventId + handler 唯一消费记录。

## 9. 旧契约处置

删除 `unitIds/primaryUnitId` 和旧 UserUnit API。切换窗口可返回 410 和迁移说明，不接受或静默转换旧 payload。账号创建、TenantMembership、WorkforceRelationship、OrganizationMembership 和 PositionAssignment 是独立命令，可由向导编排但分别审计。

