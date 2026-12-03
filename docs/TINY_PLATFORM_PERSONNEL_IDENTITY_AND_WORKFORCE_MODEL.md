# Tiny Platform 人员身份与人员关系专题设计

> 状态：目标态设计；不代表运行态已替换 `user/tenant_user/user_unit`  
> 上位设计：`TINY_PLATFORM_PERSONNEL_RELATIONSHIP_ASSIGNMENT_REDESIGN.md`
> 规范对象与英文命名：`TINY_PLATFORM_WORKFORCE_CANONICAL_DOMAIN_MODEL.md`

## 1. 固定决策

1. `person` 是全局自然人身份，不带 `tenant_id`，不产生任何权限。
2. `user` 是认证主体；一个 person 可关联多个 user，服务账号可以没有 person。
3. `tenant_user` 只表达账号进入租户的成员资格，不表达劳动关系、部门或权限。
4. `workforce_relationship` 必须属于一个非空 tenant；正式人员关系还应关联该 tenant 内的法人节点。
5. 跨 tenant 任职必须在每个 tenant 分别建立 relationship、membership、assignment 和授权，禁止权限自动合并。
6. PLATFORM 是 SaaS 控制面，不是集团人事域；平台员工的人事关系也应进入明确业务 tenant。
7. 人员关系类型转换通过结束旧关系、创建新关系完成，禁止原地把 INTERN/OUTSOURCED 改成 EMPLOYEE。

## 2. Person 与账号

关系基数：

```text
Person 1:N User
User 0..1 Person
User N:M Tenant via tenant_user
```

约束：

- person 使用不可变 `person_no`；禁止以姓名、邮箱、手机号作为合并键。
- user 停用不删除 person；person 停用不改写历史操作者。
- user 更换 person 绑定属于高风险治理动作，必须审批并记录前后值。
- person 合并采用 `person_merge_record`，保留 survivor、merged、原因、操作者和时间；不批量改写历史审计。
- 合并后权限按 user 重新校验，禁止仅因 person 合并而合并两个账号的角色。
- 无账号人员可以存在 relationship、membership 和 assignment，但不能成为 `principal_type=USER` 的授权主体。

## 3. Tenant、集团与法人

近期固定模型：

```text
Tenant = 强安全与数据隔离域
Tenant 1:N LEGAL_ENTITY organization unit
```

- 一个租户允许多个法人。
- `workforce_relationship.legal_entity_unit_id` 对 EMPLOYEE/INTERN/DISPATCHED 必填；顾问或外部合作人员可按策略为空。
- 集团、法人和部门都必须有 tenant；`tenant_id=NULL` 不表示集团级。
- 暂不引入跨租户 GROUP scope。集团汇总使用显式聚合服务或后续独立 group 模型。

## 4. WorkforceRelationship 状态机

```text
DRAFT -> PENDING -> ACTIVE -> SUSPENDED -> ACTIVE
                  \-> CANCELLED        \-> ENDED
```

有效区间统一采用半开区间 `[effective_from, effective_to)`，数据库存 UTC，API 使用带时区 ISO-8601。

类型及最低要求：

| 类型 | 法人 | 雇主/供应商 | 主行政归属 |
|---|---:|---:|---:|
| EMPLOYEE | 必填 | 默认当前法人 | ACTIVE 时恰好一个 |
| INTERN | 必填 | 可选 | ACTIVE 时恰好一个 |
| DISPATCHED | 必填 | 必填 | ACTIVE 时恰好一个 |
| OUTSOURCED | 服务法人可选 | 供应商必填 | 可无，但至少一个服务 membership |
| CONSULTANT | 可选 | 合同方必填 | 可无 |
| PARTNER_STAFF | 可选 | 合作方必填 | 可无 |
| TEMPORARY | 按策略 | 按策略 | 按策略 |
| RETIRED_REHIRED | 必填 | 当前法人 | ACTIVE 时恰好一个 |

关系到期或结束时，授权查询必须立即视为无效，不能依赖定时任务先更新状态。

## 5. 入转调离

### 进入

```text
Person -> User(可选) -> tenant_user -> WorkforceRelationship
       -> OrganizationMembership -> PositionAssignment(可选)
       -> 授权策略/审批 -> RoleAssignmentSource
```

### 类型转换与重新入职

- 实习转正式、外包转正式、派遣转正式：结束旧 relationship，建立新 relationship。
- membership/assignment 是否迁移必须逐条决定；敏感角色重新审批。
- 重新入职复用 person，可复用或新建 user，但创建新 relationship；旧角色、旧任职不得自动恢复。

### 暂停关系

休假、停薪留职、长期病假不等于离职。暂停必须记录原因和权限策略：

```text
KEEP_SELF_SERVICE
SUSPEND_DUTIES
SUSPEND_ALL_TENANT_ACCESS
CUSTOM
```

### 离开

```text
relationship ENDED
-> memberships/assignments 结束
-> 对应 role sources 结束
-> active context 清理
-> tenant_user LEFT/SUSPENDED（按成员政策）
-> tokenSecurityVersion/tokenNotBefore 提升
```

## 6. 隐私与字段权限

敏感信息不得直接进入普通列表 DTO。最低权限拆分：

```text
person:basic:view
person:contact:view
person:identity:view
workforce:relationship:view
workforce:contract:view
workforce:supplier:view
```

- 日志和审计默认不记录证件、合同和联系方式明文。
- 导出权限必须独立于查看权限。
- Person 的法定留存、匿名化和删除请求由专门治理流程处理，不能级联删除历史业务记录。

## 7. 强制失效矩阵

| 事件 | permissionsVersion | tokenSecurityVersion | Session/Token |
|---|---:|---:|---|
| membership/assignment 普通变化 | 提升 | 视风险 | 刷新权限快照 |
| relationship 暂停职责 | 提升 | 建议提升 | 清理 active assignment |
| relationship 结束 | 提升 | 必须提升 | 强制失效 |
| tenant_user SUSPENDED/LEFT | 提升 | 必须提升 | 强制失效 |
| person 合并 | 重新计算 | 高风险时提升 | 重新认证/复核 |
| user 禁用 | 提升 | 必须提升 | 强制失效 |

## 8. 完成条件

- 身份、账号、租户成员和人员关系没有字段或 API 概念混用。
- 类型转换、重新入职、暂停和离开均有状态机测试。
- 跨 tenant 相同 person 的权限不合并。
- 无 user 人员可以进入人员名册，但不能获得 USER 角色。
- PII 查看、导出和审计均有反向权限测试。
