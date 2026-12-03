# Tiny Platform 岗位与任职生命周期专题设计

> 状态：目标态设计  
> 上位设计：`TINY_PLATFORM_PERSONNEL_RELATIONSHIP_ASSIGNMENT_REDESIGN.md`
> 规范对象与英文命名：`TINY_PLATFORM_WORKFORCE_CANONICAL_DOMAIN_MODEL.md`

## 1. 固定决策

1. `position` 是组织中的岗位定义，`position_assignment` 是人员占据岗位的时间事实，两者都不等于 Role。
2. assignment 必须引用有效 workforce relationship 和 organization membership。
3. membership 可以没有岗位；任职不能脱离 membership。
4. 岗位和任职一旦被历史业务引用就不得物理删除。
5. 岗位撤销、合并、替代和迁移必须使用 position change plan。
6. `activeAssignmentId` 是执行身份，不是 `scopeType`。

## 2. 编制边界

当前版本采用单层 `position`，同时承担“部门下的具体岗位/编制位”。暂不引入 `job_definition`；职类、职级仅作为岗位属性。

若未来需要集团统一职族、标准职责和岗位实例，必须通过独立迁移拆为：

```text
job_definition -> position -> position_assignment
```

不得继续向当前 position 无限制叠加集团职族职责。

`headcount_limit` 语义：

- `NULL`：不参与编制限制，不表示未知；
- `0`：冻结占编制任职；
- 正整数：允许的占编制有效任职数。

assignment 类型的默认编制行为：

| 类型 | 占编制 | 占工作量 |
|---|---:|---:|
| PRIMARY | 是 | 是 |
| PART_TIME | 按岗位策略 | 是 |
| SECONDMENT | 按借调策略 | 是 |
| ACTING | 否 | 可选 |
| TEMPORARY_POST | 按策略 | 是 |
| PROJECT | 否 | 是 |
| ADVISORY | 否 | 可选 |

同一 workforce relationship 下参与工作量计算的有效 assignment 默认合计不得超过 100%；突破必须有显式超配审批。

## 3. 任职状态机

```text
DRAFT -> PENDING -> ACTIVE -> SUSPENDED -> ACTIVE
                  \-> CANCELLED        \-> ENDED
```

- 有效期采用 `[effective_from, effective_to)`。
- EMPLOYEE 等要求主岗的场景由策略约束，不强制所有 relationship 必须有 PRIMARY。
- 同一 workforce relationship 的 PRIMARY 有效期不得重叠。
- PENDING 参与未来冲突预检，但不产生运行时权限。
- ENDED/CANCELLED 不可恢复；重新任职创建新 assignment。

## 4. 借调、代理和兼职

### 借调

借调创建：

```text
SECONDMENT_HOST membership
+ SECONDMENT assignment
+ source_assignment_id
+ original_assignment_policy
```

原任职策略：

```text
KEEP_ACTIVE
SUSPEND_DUTIES
REDUCE_PERMISSIONS
END_ORIGINAL
```

借调结束只回收借调来源授权；原任职是否恢复由计划明确决定。

### 代理

ACTING 必须：

- 指向被代理 assignment；
- 有明确结束时间；
- 定义权限上限；
- 默认禁止继续转委托；
- 记录代理理由和审批；
- 对高风险动作保留实际操作者和被代理身份。

### 兼职

PART_TIME 不替代 PRIMARY。兼职是否获得岗位角色由岗位策略决定，禁止默认复制主岗权限。

## 5. 汇报线

```text
assignment_reporting_line
- subordinate_assignment_id
- manager_assignment_id
- reporting_type
- effective_from
- effective_to
- status
```

类型：

```text
ADMINISTRATIVE
FUNCTIONAL
PROJECT
DOTTED_LINE
```

工作流“查直属领导”必须声明 reporting type 和业务日期；找不到时 fail closed 或进入明确兜底流程，禁止任意沿组织树取首个负责人。

## 6. 岗位 Change Plan

类型：

```text
ABOLISH
MERGE
REPLACE
MOVE
SPLIT
```

每条受影响 assignment 必须选择：

```text
END
TRANSFER
KEEP_UNTIL_END
MANUAL_REVIEW
```

每条派生角色来源必须选择：

```text
REVOKE_DERIVED
REEVALUATE_BY_NEW_POSITION
KEEP_OTHER_SOURCES_ONLY
MANUAL_REVIEW
```

岗位撤销生效后：

- 禁止新建覆盖撤销点的 assignment；
- PRIMARY、PART_TIME、SECONDMENT、ACTING 全部处置；
- 迁移任职按新岗位策略重新授权，不复制旧权限；
- activeAssignmentId 清理；
- 汇报线、编制、工作流候选和业务负责人重新校验；
- 原岗位进入 ABOLISHED/ENDED，历史快照保留。

## 7. 在途业务

岗位/任职变化不能只处理权限：

| 对象 | 默认策略 |
|---|---|
| 已认领审批任务 | 保留或转派，由流程定义决定 |
| 未认领候选任务 | 按新任职重新计算候选人 |
| 新流程实例 | 仅使用新结构和有效任职 |
| 定时任务负责人 | 必须重新分配，否则阻断撤销 |
| 业务 owner | 依据引用注册表迁移或保留历史 |
| 代理待办 | 代理到期后按原流程策略退回/转派 |

业务模块接入岗位负责人时必须登记变更处理器，未登记默认阻断岗位 change plan。

## 8. Active assignment

准入条件：

```text
assignment belongs to current user/person
AND relationship/membership/assignment all active at now
AND tenant matches activeTenantId
AND unit is compatible with active scope
AND assignment is permitted for requested operation
```

Bearer 与 Session 的 activeAssignment 声明不得拼装；冲突、孤儿和过期均 fail closed。任职结束或岗位撤销时必须提升相应版本并清理会话中的 assignment。

## 9. 并发与唯一性

- 创建/激活 assignment 时锁定 workforce relationship 或使用聚合版本。
- 主岗重叠、编制、工作量和职责分离在同一事务预检。
- 批量转岗使用 batchId 和逐项幂等键。
- 未来生效 assignment 与当前 assignment 一起参与区间冲突判断。
- 回溯补录使用专项权限，不自动重算已结束历史授权。

## 10. 完成条件

- 主岗、兼职、借调、代理、项目任职均有状态机和并发测试。
- 岗位撤销覆盖全部任职类型和在途业务引用。
- 任职结束精准结束来源授权，不影响其他来源。
- activeAssignment 冲突与过期 fail closed。
- 历史审批可显示当时岗位、任职和汇报关系快照。
