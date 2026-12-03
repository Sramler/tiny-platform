# Tiny Platform 人员与组织变化后的业务单据连续性设计

> 状态：目标态跨业务契约  
> 适用事件：离职、退休、关系暂停、转岗、借调结束、岗位撤销、部门/机构合并拆分移动撤销  
> 上位契约：`TINY_PLATFORM_WORKFORCE_CORE_EXTENSION_ARCHITECTURE.md`

## 1. 目标

人员或组织变化后，系统必须同时做到：

1. 历史事实不可篡改；
2. 在途业务有人继续负责；
3. 已完成单据仍可解释和审计；
4. 原人员失去不再需要的访问权限；
5. 新责任人只获得完成交接所需的最小权限；
6. 组织撤并不改变原单据的法人、编号、签署和审批历史；
7. 所有转移可预检、可审批、可幂等执行、可对账。

## 2. 四类身份必须分开

业务单据不得只保存一个模糊 `user_id`。至少区分：

```text
creator/actor       谁执行了历史动作，不可改写
subject             单据涉及谁，例如请假人、报销人，不因离职改写
current owner       当前业务责任人，可转移
current assignee    当前待办执行人，可转派
custodian           归档保管责任人/组织，可转移
```

离职后不能把历史 `created_by/approved_by` 批量更新为继任者；继任者只接管 owner、assignee 或 custodian。

## 3. 历史引用与快照

需要保留的稳定引用：

```text
actor_user_id
actor_person_id nullable
actor_assignment_id nullable
actor_unit_id nullable
organization_structure_version
occurred_at
```

同时保存最小展示快照：

```text
actor_display_name_snapshot
position_name_snapshot
unit_name_snapshot
legal_entity_name_snapshot
```

规则：

- 快照只用于历史展示，不能重新参与当前授权；
- Person/User/Unit/Position 禁用或结束后，历史外键不得级联删除；
- 人员合并不改写原 actor_user_id；可通过 canonical person 映射聚合查询；
- 组织更名可显示“历史名称（当前名称）”，但原快照不覆盖。

## 4. 单据生命周期分类

每个接入模块必须把记录分为：

```text
DRAFT
IN_PROGRESS
COMPLETED
CANCELLED
ARCHIVED
```

默认处置：

| 状态 | 人员离开 | 组织撤并 |
|---|---|---|
| DRAFT | 转移、取消或允许本人限期处理 | 转到目标组织或取消 |
| IN_PROGRESS | 待办转派，业务 owner 显式交接 | 按变更计划映射 owner/unit |
| COMPLETED | 不改历史参与者，只迁移保管责任 | 不改法人、编号和历史组织快照 |
| CANCELLED | 保留历史，不重新激活 | 保留历史 |
| ARCHIVED | 只调整归档保管和访问策略 | 保留原归档分类，必要时迁保管组织 |

人员或组织变化不得默认修改业务单据自身状态。只有业务模块登记的策略可以取消、转移或继续。

## 5. 业务引用注册表

扩展组织引用注册表为人员、任职和业务责任统一注册：

```text
business_record_reference_registry
- reference_type
- owning_module
- entity/table
- record_id_field
- person_field nullable
- user_field nullable
- assignment_field nullable
- unit_field nullable
- legal_entity_field nullable
- lifecycle_field
- handler
- blocking
- transfer_policy
```

标准引用类型：

```text
HISTORICAL_ACTOR
SUBJECT
CURRENT_OWNER
CURRENT_ASSIGNEE
CUSTODIAN
ORG_CLASSIFICATION
LEGAL_ENTITY_OF_RECORD
WORKFLOW_CANDIDATE_RULE
SCHEDULED_JOB_OWNER
EXTERNAL_SYSTEM_OWNER
```

未登记引用默认 `BLOCK` 人员离开/组织 change plan 的自动提交；禁止静默忽略。

## 6. 责任交接计划

```text
business_responsibility_transfer_plan
- id
- tenant_id
- trigger_type
- trigger_id
- effective_at
- status
- approval_instance_id
- source_version
- impact_digest

business_responsibility_transfer_item
- plan_id
- module
- record_type
- record_id
- responsibility_type
- source_principal/unit
- target_principal/unit
- action
- status
- error_code
```

触发类型：

```text
WORKFORCE_RELATIONSHIP_END
RETIREMENT
USER_DISABLED
ASSIGNMENT_END
POSITION_ABOLISH
ORGANIZATION_CHANGE
MANUAL_HANDOVER
```

处置动作：

```text
TRANSFER
KEEP_HISTORICAL
CANCEL
COMPLETE_BEFORE_EFFECTIVE
MOVE_TO_SHARED_QUEUE
MOVE_TO_CUSTODIAN
MANUAL_REVIEW
BLOCK
```

预检后源记录版本变化必须重新预检。

## 7. 离职与退休

### 7.0 计划变更与紧急失效

必须区分：

```text
PLANNED       正常离职、退休、计划转岗、计划组织撤并
EMERGENCY     账号泄露、违规离场、强制停用、安全事件
```

PLANNED：在 effectiveAt 前完成预检和交接准备；生效点按同一编排提交责任转移、关系结束、撤权和会话失效，不能留下访问窗口。

EMERGENCY：安全优先，立即禁用账号、提升安全版本并使 Session/Token 失效；未交接的 owner/assignee 进入受控共享队列或冻结队列，由应急责任人异步接管。业务交接失败不得阻止紧急撤权。

共享/冻结队列必须有 tenant、模块、敏感级别、临时 custodian、SLA 和升级策略，不能成为永久无人区。

### 7.1 离职

离职生效前必须完成：

- DRAFT/IN_PROGRESS 单据影响清单；
- 本人待办、候选任务和委托清单；
- 业务 owner、定时任务、告警联系人、外部系统 owner 清单；
- 个人保管文档和共享资源清单；
- 未完成交接项及阻断项；
- 授权 source 和直接人工授权清单。

计划离职生效时：责任转移与关系/权限结束按同一 effectiveAt 编排；任一阻断项失败时阻断计划生效。紧急离场按 §7.0 先撤权，再进入受控队列，不能让单据成为无人负责状态。

### 7.2 退休

退休不是删除 Person。默认：

- 结束 EMPLOYEE relationship，必要时创建 RETIRED_REHIRED 新关系；
- 原工作账号按政策禁用或转换为有限退休服务账号；
- 工作职责、审批权和管理权限回收；
- 养老金、证明等退休服务属于独立权限域，不复用原岗位角色；
- 历史单据 actor/subject 保留；
- 返聘建立新 relationship/membership/assignment，不恢复旧权限。

## 8. 组织与岗位撤并

组织或岗位 change plan 必须包含单据影响：

- `LEGAL_ENTITY_OF_RECORD` 默认不可自动改变；
- 单据编号、合同主体、发票主体、签署主体和历史审批链不可因部门合并改写；
- `CURRENT_OWNER/CUSTODIAN` 可按映射迁到目标组织；
- 在途单据的业务分类 unit 是否迁移由模块策略决定；
- 高风险单据迁移后必须重新校验审批矩阵和职责分离；
- source 部门结束后，旧 active scope 不可继续访问，但目标组织授权用户可按保管/owner 策略读取历史。

吸收合并和新设合并必须分别配置责任迁移；不能默认把所有 B 部门单据改成 A/C 部门。

## 9. 工作流待办

工作流至少区分：

```text
claimed task
unclaimed candidate task
delegated task
escalated task
historical completed task
```

默认规则：

- 已完成任务不改处理人；
- 已认领未完成任务按流程策略转派、退回共享队列或阻断离开；
- 未认领候选任务按新组织/任职重新计算；
- 委托任务在委托失效后不得继续执行；
- 已签署/已审批意见不重新签名；
- 流程定义必须声明离开人员处置策略，未声明默认 BLOCK 高风险流程、共享队列处理低风险流程。

工作流引擎身份同步只是执行机制，业务责任转移结果才是治理真相。

## 10. 已完成单据的访问

已完成单据不能继续依赖原处理人的当前权限。读取裁决使用：

```text
当前用户功能权限
∩ 当前 owner/custodian/组织范围
∩ 单据法人和数据分类
∩ PII/敏感字段权限
∩ 法定保留与 legal hold
```

历史 actor 不因曾经创建或审批就永久拥有读取权限；离职人员即使账号仍存在，也不能凭历史参与关系访问企业单据，除非存在独立法定自助权限。

## 11. 法定保留、归档和删除

```text
record_retention_policy
legal_hold
archive_custodian
```

- 离职、退休、组织撤销不能触发业务单据级联删除；
- legal hold 优先于普通删除/匿名化请求；
- 归档后调整的是 custodian 和访问策略，不是历史 actor；
- 附件、评论、签章和审计日志与主单据采用同一保留链；
- PII 匿名化必须保留不可逆审计标识和法定必要字段。

## 12. 事件与幂等

核心事件：

```text
WorkforceRelationshipEndingPlanned
WorkforceRelationshipEnded
PersonRetired
PositionAssignmentEndingPlanned
OrganizationChangeApproved
OrganizationStructureCommitted
BusinessResponsibilityTransferCommitted
```

模块处理器必须：

- 使用 eventId/planId/itemId 幂等；
- 在预检阶段返回数量和阻断原因；
- 执行阶段保存逐项结果；
- 失败可重试并进入死信/人工处理；
- 对账确认不存在 orphan owner/assignee/custodian；
- 不在核心事务内跨模块修改海量单据。

## 13. 业务模块接入 SPI

```text
BusinessRecordImpactContributor
BusinessResponsibilityTransferHandler
WorkflowTaskTransferHandler
HistoricalActorSnapshotProvider
RecordRetentionPolicyProvider
```

扩展和业务模块只能通过 SPI 登记影响与执行转移，不能直接改 workforce 核心状态。人员/组织 change plan 只有在全部 blocking handler 预检通过后才能批准生效。

## 14. 模块接入顺序

建议第一批选择能够覆盖典型风险的模块：

1. Workflow：待办、候选、历史审批；
2. ExportTask：owner、历史导出文件、敏感数据访问；
3. Scheduling：DAG owner、运行历史和定时任务负责人；
4. 用户/组织控制面：审计 actor、责任归属；
5. 后续财务、合同、采购等模块按引用注册表接入。

## 15. 测试矩阵

至少覆盖：

1. 离职人员有草稿、已认领待办、未认领候选和已完成审批；
2. 退休后原工作权限失效，但历史 actor 和法定自助数据保留；
3. 返聘不恢复旧角色和旧待办；
4. 部门吸收合并与新设合并的 owner/custodian 迁移不同；
5. 法人不变和法人变化两类组织调整；法人变化默认阻断自动改写单据主体；
6. 岗位撤销后的定时任务、业务 owner 和代理待办；
7. 人员离开预检后新增待办导致版本变化，执行被拒绝；
8. 重放转移事件不会重复转派或覆盖历史 actor；
9. 转移部分失败不对外显示已完成计划；
10. completed/cancelled/archived 单据历史参与者不被改写；
11. 新 custodian 能按最小权限读取历史，不能获得原人员全部权限；
12. legal hold 阻止删除或匿名化；
13. 无处理器的新业务引用默认阻断；
14. 转移完成后 orphan owner/assignee/custodian 为零。

## 16. 完成定义

- 每个接入模块登记所有人员、任职、组织和责任引用。
- 离职、退休、岗位撤销和组织撤并都有完整影响清单和交接计划。
- 历史 actor/subject 不变，current owner/assignee/custodian 可追踪转移。
- 已完成单据的法人、编号、签署和审批历史不因组织变化被改写。
- 任何人员或组织变化后都不存在无人负责的在途业务。
- 权限回收与业务交接解耦但按发布计划有序提交，既不提前断业务，也不延迟撤权。
