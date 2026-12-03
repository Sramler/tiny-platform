# Tiny Platform 人员核心安全与验收矩阵

> 状态：目标态验收契约；指标为首版设计目标，WF-00C 基线后可收紧但不得静默放宽  
> 实施路线：`TINY_PLATFORM_WORKFORCE_IMPLEMENTATION_TASK_CARDS.md`

## 1. 参考容量包络

单租户首版设计目标：

```text
Person/User                 100,000
OrganizationUnit            20,000
树深                         <= 50
WorkforceRelationship       150,000
OrganizationMembership      300,000
Position                    100,000
PositionAssignment          300,000
RoleAssignmentSource        1,000,000
单次组织变更影响 Item         500,000
```

若 WF-00C 实际生产规模更高，以实际峰值的 2 倍作为目标包络，并重新评审索引、批次和存储。

## 2. 性能目标

在参考包络、正常负载和命中必要索引条件下：

| 场景 | 目标 |
|---|---:|
| 当前 active context 权威校验 p95 | <= 50 ms |
| 未缓存有效角色解析 p95 | <= 200 ms |
| 组织树首屏 p95 | <= 500 ms |
| 人员/任职分页查询 p95 | <= 300 ms |
| 授权 explain p95 | <= 500 ms |
| 单条状态命令 p95 | <= 300 ms（不含审批） |
| 1000 item 迁移批次 | <= 60 s |
| Outbox 正常积压恢复 | <= 5 min |
| 紧急撤权可见 | <= 5 s，目标同事务/同步版本失效 |

安全撤权不得为了性能依赖最终一致投影。

## 3. 可用性与一致性目标

- 普通查询扩展故障可按能力降级，但核心授权扩展失败 fail closed。
- 组织新结构版本在 COMMITTED 前完全不可见。
- change plan 分批失败不得出现部分结构对外生效。
- Outbox 至少一次投递，消费者幂等。
- 权限、关系结束和 tenant membership 失效必须由权威表/版本同步生效。
- orphan owner/assignee/custodian 生产门禁为 0。

## 4. 威胁模型

### T01 伪造 activeAssignmentId

攻击：提交其他人员或其他 tenant 的 assignment。

控制：User/Person/tenant/relationship/membership/assignment 全链权威校验；Bearer/Session 成对冲突 fail closed。

### T02 使用过期任职或关系

控制：每次检查状态与 `[from,to)`；Token 不保存可长期信任的完整任职快照；权限版本变化。

### T03 组织合并导致扩权

控制：role scope、DataScope、RBAC3 和 DENY 重新预检；高风险角色 MANUAL_REVIEW；结构版本原子提交。

### T04 多授权来源撤权不完整

控制：每来源稳定、非空 sourceKey；最后来源结束才过期；人工硬禁用优先；授权 explain/残留门禁。

### T05 外包/实习通过角色并集绕过限制

控制：关系事实参与统一 DENY；DENY 优先于 allow；多 scope 不无条件合并。

### T06 扩展注入权限

控制：扩展只能通过 PolicyContributor 或 RoleAssignmentSource；源码扫描禁止修改 SecurityContext/JWT/role_permission。

### T07 Person 合并造成账号权限串联

控制：角色 principal 仍是 User；Person 合并不合并 RoleAssignment；合并需审批和安全复核。

### T08 PLATFORM 越权进入租户

控制：PLATFORM 不等于 GROUP；使用 support delegation；记录 actor、tenant、permission ceiling 和工单。

### T09 业务交接阻塞紧急撤权

控制：EMERGENCY 模式立即提升安全版本并失效 Token；单据进入受控共享/冻结队列。

### T10 旧 Token 使用失效 ORG/DEPT/UNIT

控制：UNIT 切换提升版本；旧 claim 明确拒绝/受控刷新；不混拼 Session 和 Bearer。

### T11 跨租户外键和 IDOR

控制：复合 tenant FK、Repository tenant 条件、AccessGuard、404/deny 测试；禁止单 ID 查询后再信任 DTO tenantId。

### T12 回溯补录篡改历史权限

控制：recorded_at/source_effective_at；专项权限和审批；不自动重算已完成历史裁决。

### T13 ChangePlan TOCTOU

控制：precheck 绑定 sourceVersion/impactDigest；执行前复检和锁定；版本变化拒绝。

### T14 Outbox 重放副作用

控制：eventId + handler 幂等键；aggregateVersion 顺序；逐项执行记录。

### T15 PII 通过 explain/日志泄露

控制：字段级权限、脱敏 DTO、最小事件 payload、日志扫描和反向测试。

## 5. 标准验收租户数据集

```text
Tenant A 集团
├─ GROUP 集团总部
├─ LEGAL_ENTITY 总部法人
│  ├─ BUSINESS_UNIT 平台事业部
│  │  ├─ DEPARTMENT 研发部
│  │  │  ├─ SECTION 后端组
│  │  │  └─ TEAM 架构团队
│  │  └─ DEPARTMENT 产品部
│  └─ BRANCH 华东分支
├─ LEGAL_ENTITY 子公司 B
├─ PROJECT 数据治理项目
└─ COMMITTEE 技术委员会

Tenant B 独立公司（隔离反例）
```

人员样本：正式员工、实习、外包、派遣、顾问、退休返聘、无账号人员、一人多账号、同 Person 跨 tenant、主岗+兼职、借调、代理和项目成员。

## 6. 功能验收矩阵

### Identity/Relationship

- User 可无 Person；无账号 Person 可进入人员名册但不能获得 USER 角色。
- Person 合并保留历史 actor，不合并账号权限。
- 实习转正式结束旧 relationship、创建新关系。
- 退休返聘不恢复旧角色、待办和 active assignment。
- relationship 到期时定时任务未运行也立即失效。

### Organization/Membership

- 每 tenant 唯一当前行政结构。
- 主行政 membership 时间不重叠；并发激活只有一条成功。
- PROJECT/COMMITTEE 不成为默认行政归属。
- 部门吸收合并、新设合并、拆分、移动、撤销均保持历史快照。
- 未登记引用、未分配人员/岗位/授权阻断 change plan。

### Position/Assignment

- 主岗、兼职、借调、代理的区间、工作量和编制正确。
- 岗位撤销处理全部 assignment type、汇报线和在途业务。
- ACTING 有期限、权限上限且默认禁止再委托。
- 找不到指定 reporting type 上级时明确 fail closed/业务兜底。

### Authorization

- 同角色来自岗位和人工审批，岗位结束后人工来源仍有效。
- 最后来源结束后授权失效。
- 人工硬禁用不能被来源恢复绕过。
- OUTSOURCED/INTERN DENY 优先。
- explain 完整展示 Principal/Source/Scope/Role/Permission/DataScope/Policy。

### Business Continuity

- 离职覆盖草稿、已认领、候选、已完成、归档单据。
- 历史 actor/subject 不改写；owner/assignee/custodian 可交接。
- 紧急停用先撤权，队列接管不丢任务。
- 组织撤并不改法人、编号、签章和历史审批。
- 交接完成后 orphan responsibility=0。

## 7. Session/Bearer 矩阵

至少覆盖：

```text
Session only
Bearer only
Session + Bearer 一致
Session + Bearer scope 冲突
Session + Bearer assignment 冲突
JWT orphan assignment
Session stale assignment
relationship/assignment 刚结束
organization structure version 刚提交
旧 ORG/DEPT claim 访问 UNIT 运行态
```

冲突和孤儿统一 fail closed，不静默降级到 TENANT 放行。

## 8. 数据库与迁移验收

- fresh DB include 全量成功；
- 已执行到当前末尾的升级库成功；
- backfill 重跑幂等；
- composite tenant reference 反向测试；
- CHECK/生成列/唯一键在目标 MySQL 真实运行；
- anomaly blocking=0；
- 行数、集合摘要和权限差异对账；
- user_unit Drop 前旧读写为零；
- Drop 后启动和 E2E 通过。

## 9. 扩展验收

国家、行业和客户扩展分别覆盖安装、tenant 启用、升级、停用、卸载。证明：

- 不修改核心表；
- 不在核心 Service 特判；
- 不直接注入权限；
- 扩展故障按安全级别降级/fail closed；
- 不安全卸载被阻断；
- 核心单独运行正常。

## 10. 观测指标

```text
workforce_command_latency
active_context_validation_latency
effective_role_resolution_latency
organization_projection_lag
outbox_pending/oldest_age/dead_letter
change_plan_unresolved/failed_items
responsibility_orphan_count
authorization_deny_count by policy
migration_anomaly_count by code
legacy_user_unit_read/write_count
```

日志必须带 trace/correlation、tenant、aggregate type/id、plan/batch/event ID，不打印 PII、Token 和合同内容。

## 11. 完成裁决

只有以下全部成立才能标记模型替换完成：

1. G0～G7 全部通过；
2. 参考数据集的功能、安全、迁移、业务连续性 E2E 全绿；
3. 性能目标达标或有批准的、限定期限的豁免；
4. blocking anomaly、orphan responsibility、legacy read/write 全为零；
5. 真实 SpringLiquibase/应用启动证据对应交付 SHA；
6. 当前态文档已切换，目标态描述不再冒充未实现能力。
