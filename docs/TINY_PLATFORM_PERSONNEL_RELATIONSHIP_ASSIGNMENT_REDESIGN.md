# Tiny Platform 人员关系、组织任职与授权模型重设计

> 状态：目标态设计与破坏性迁移基线  
> 日期：2026-08-27  
> 适用分支：`sb4` 及其后续演进  
> 变更性质：不兼容旧 `user_unit` 写契约；历史数据只迁移，不保留长期双写兼容

配套专题与裁决顺序：

1. `TINY_PLATFORM_WORKFORCE_CORE_EXTENSION_ARCHITECTURE.md` 是最高层架构契约，负责核心字段准入和国家/行业/客户扩展边界；
2. `TINY_PLATFORM_WORKFORCE_CANONICAL_DOMAIN_MODEL.md` 是规范英文术语、对象关系以及 Java/数据库/API 命名的唯一来源；
3. 本文负责总体领域边界、聚合关系、迁移阶段和完成定义；
4. `TINY_PLATFORM_PERSONNEL_IDENTITY_AND_WORKFORCE_MODEL.md` 负责 Person/User、租户成员、法人、用工关系、入转调离和隐私；
5. `TINY_PLATFORM_ORGANIZATION_CHANGE_GOVERNANCE.md` 负责组织类型能力、结构版本、合并/拆分/移动/撤销和引用注册表；
6. `TINY_PLATFORM_POSITION_ASSIGNMENT_LIFECYCLE.md` 负责岗位、编制边界、主兼职/借调/代理、汇报线、岗位撤销和在途业务；
7. `TINY_PLATFORM_WORKFORCE_DERIVED_AUTHORIZATION.md` 负责岗位策略、多授权来源、DENY、active context、版本信号和授权解释。
8. `TINY_PLATFORM_WORKFORCE_BUSINESS_RECORD_CONTINUITY.md` 负责离职、退休、岗位撤销和组织撤并后的历史单据、在途任务、责任交接、归档保管与访问连续性。
9. `TINY_PLATFORM_WORKFORCE_PHYSICAL_DATA_MODEL.md` 负责最终表、字段、复合租户约束、索引、时间与删除语义；
10. `TINY_PLATFORM_WORKFORCE_COMMAND_API_CONTRACT.md` 负责状态矩阵、正式 API、DTO、错误码、权限码和事务边界；
11. `TINY_PLATFORM_WORKFORCE_MIGRATION_AND_CUTOVER_RUNBOOK.md` 负责 anomaly、映射、Expand/Backfill/Switch/Contract、回滚和生产清单；
12. `TINY_PLATFORM_WORKFORCE_ACCEPTANCE_AND_SECURITY_MATRIX.md` 负责容量指标、威胁模型、标准数据集、Session/Bearer 与完成裁决。

专题细节覆盖本文概述；专题之间冲突时，身份/关系事实由人员专题裁决，组织结构事实由组织变更专题裁决，岗位任职事实由岗位专题裁决，最终安全授权由派生授权专题裁决。当前完成度仍以 `TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md` 为准。

总目标固定为：核心模型稳定表达身份、人员关系、组织归属、任职与权限；国家、行业和客户差异只能通过版本化扩展接入，不得要求核心表或授权主链增加专属字段与条件分支。

## 1. 决策摘要

当前 `user_unit` 同时表达“用户属于组织”“主部门”“兼职部门”，并被 active scope、DataScope、角色适用性和用户表单共同消费。该模型无法准确表达正式员工、实习、外包、派遣、顾问，以及主岗、兼任、借调、挂职、代理和项目任职。

目标模型将概念拆分为：

1. `user`：认证主体，不再等同于自然人或员工；
2. `tenant_user`：账号进入租户的成员资格；
3. `person`：全局自然人身份，不产生任何权限；
4. `workforce_relationship`：人员与租户内业务主体之间的用工或合作关系；
5. `organization_unit`：租户内主行政组织树；
6. `organization_membership`：人员与组织/部门之间有效期化的成员关系；
7. `position`：组织单元中的岗位定义；
8. `position_assignment`：人员在某岗位上的有效任职事实；
9. `role_assignment`：唯一运行时角色授权事实，并记录授权来源；
10. `role_data_scope`：角色能够访问的数据几何；
11. `activeAssignmentId`：请求使用的任职身份；`activeScopeType` 继续只表达业务空间。

正式契约不再接受 `unitIds + primaryUnitId`，不再提供 `UserUnit` DTO，也不允许业务代码以 `user_unit` 推断正式任职。

## 2. 不能混用的概念

| 概念 | 回答的问题 | 不负责 |
|---|---|---|
| Person | 这个自然人是谁 | 登录、租户成员、权限 |
| User | 使用哪个安全主体登录 | 员工类型、部门任职 |
| Tenant membership | 能否进入某个租户 | 劳动关系、岗位和权限 |
| Workforce relationship | 以何种关系为哪个业务主体工作 | 具体岗位和系统权限 |
| Organization unit | 集团、法人、事业部、部门如何组织 | 谁属于该节点、谁在其中任职 |
| Organization membership | 某人在何时以何种成员关系属于哪个组织/部门 | 具体岗位和系统权限 |
| Position | 组织中定义了什么岗位 | 当前由谁担任 |
| Position assignment | 谁在何时以何种方式任职 | 自动等同于系统权限 |
| Role assignment | 为什么、在何作用域拥有角色 | 人事关系本身 |
| Permission/Data scope | 能做什么、能访问哪些数据 | 人事档案 |

授权计算必须遵守：

```text
有效账号
∩ 有效 tenant_user
∩ 授权来源仍有效
∩ role_assignment 时间与状态有效
∩ 当前 active scope 可进入
∩ 功能权限满足
∩ 数据范围覆盖
− 显式拒绝
```

`PLATFORM` 只表示 SaaS 平台控制面。集团总部、法人、事业部、部门、岗位和任职都必须属于非空租户；`tenant_id IS NULL` 不得表达集团级业务，也不得表达所有租户通配。

## 3. 聚合与关系

```text
Person 1 ── N User
Person 1 ── N WorkforceRelationship
User   N ── M Tenant                    via tenant_user

Tenant 1 ── N OrganizationUnit          主行政树
WorkforceRelationship 1 ── N OrganizationMembership
OrganizationUnit 1 ── N OrganizationMembership
OrganizationUnit 1 ── N Position
WorkforceRelationship 1 ── N PositionAssignment
Position 1 ── N PositionAssignment
OrganizationMembership 1 ── N PositionAssignment

User 1 ── N RoleAssignment
PositionAssignment 1 ── N RoleAssignmentSource
Role N ── M Permission
Role 1 ── N RoleDataScope
```

任职不是授权。岗位策略或审批可以依据任职创建 `role_assignment`，但运行时权限只从有效 `role_assignment` 解析。

## 4. 数据模型

### 4.1 person

```sql
CREATE TABLE person (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  person_no VARCHAR(64) NOT NULL,
  display_name VARCHAR(128) NOT NULL,
  legal_name VARCHAR(128) NULL,
  person_type VARCHAR(24) NOT NULL DEFAULT 'NATURAL_PERSON',
  status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
  created_at DATETIME NOT NULL,
  updated_at DATETIME NOT NULL,
  UNIQUE KEY uk_person_no (person_no),
  CHECK (person_type IN ('NATURAL_PERSON','EXTERNAL_CONTACT')),
  CHECK (status IN ('ACTIVE','INACTIVE','DECEASED','MERGED'))
);
```

`person` 不带 `tenant_id`，但本身绝不产生 PLATFORM 或租户权限。敏感证件不进入本表。

`user` 新增可空 `person_id`；服务账号允许没有 person。一个 person 可以关联多个历史账号，账号合并不得改写历史 `created_by`。

### 4.2 workforce_relationship

```sql
CREATE TABLE workforce_relationship (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  person_id BIGINT NOT NULL,
  legal_entity_unit_id BIGINT NULL,
  employer_party_ref VARCHAR(128) NULL,
  supplier_ref VARCHAR(128) NULL,
  relationship_type VARCHAR(24) NOT NULL,
  workforce_no VARCHAR(64) NULL,
  effective_from DATETIME NOT NULL,
  effective_to DATETIME NULL,
  status VARCHAR(24) NOT NULL,
  source_system VARCHAR(64) NULL,
  source_record_id VARCHAR(128) NULL,
  created_at DATETIME NOT NULL,
  updated_at DATETIME NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  CHECK (relationship_type IN (
    'EMPLOYEE','INTERN','OUTSOURCED','DISPATCHED',
    'CONSULTANT','PARTNER_STAFF','TEMPORARY','RETIRED_REHIRED'
  )),
  CHECK (status IN ('DRAFT','PENDING','ACTIVE','SUSPENDED','ENDED','CANCELLED')),
  CHECK (effective_to IS NULL OR effective_to > effective_from)
);
```

外包和派遣必须保留实际雇主或供应商引用；不得用组织节点冒充供应商。

### 4.3 organization_unit

目标态新增 `organization_structure`，并为 `organization_unit` 增加 `structure_id`；每个 tenant 必须有且仅有一套当前 ACTIVE 行政结构作为默认成员归属、active scope 和 DataScope 几何来源。现表迁移保留节点 ID，但结构语义按版本切换。

`unit_type` 目标态扩展为：

```text
GROUP, LEGAL_ENTITY, BUSINESS_UNIT, BRANCH, DIVISION,
DEPARTMENT, SECTION, TEAM, PROJECT, COMMITTEE, VIRTUAL
```

`parent_id` 只表达主行政树。矩阵、成本归属和协作关系进入独立 `organization_unit_relation`，DataScope 默认不得沿辅助关系传播。

必须建立父子类型矩阵校验。ORG/DEPT 旧值在迁移中分别映射为经盘点确定的具体类型，不允许长期保留含义模糊的 `ORG`。

法人注册资料、分支机构属性等类型专属字段进入 `legal_entity_profile/branch_profile` 等一对一 Profile；国家、行业和客户字段继续进入扩展表，不加入 `organization_unit` 核心列。

#### 4.3.1 组织变更、合并与拆分

组织调整不得通过直接覆盖 `parent_id/name/status` 完成。必须建模为可审批、可预检、可调度生效的变更计划：

```text
organization_change_plan
- id
- tenant_id
- change_type
- effective_at
- status
- reason
- approval_instance_id
- created_by
- version

organization_change_item
- plan_id
- source_unit_id
- target_unit_id
- action
- allocation_rule
```

`change_type` 至少支持：

```text
MERGE, SPLIT, MOVE, RENAME, ABOLISH, TYPE_CHANGE
```

部门合并示例：A、B 合并为 C。生效前必须形成确定映射，而不是在事务中临时猜测：

```text
A membership             -> C membership / END / MANUAL_REVIEW
B membership             -> C membership / END / MANUAL_REVIEW
A position               -> C position / ABOLISH / MANUAL_REVIEW
B position               -> C position / ABOLISH / MANUAL_REVIEW
A/B role scope           -> C / END / MANUAL_REVIEW
A/B custom data scope    -> C / END / MANUAL_REVIEW
流程候选组、待办和规则引用 -> 保留历史快照 + 新业务切换目标
```

合并硬约束：

1. source 与 target 必须属于同一 tenant；跨租户重组是迁出租户/迁入租户流程，不是普通 merge；
2. 合并生效前冻结 source 的新增岗位、成员和新授权；
3. 每条有效 membership、assignment、position、role scope 和 CUSTOM data scope 必须有唯一处置结果；
4. 两个来源的主行政 membership 合并后不得产生重叠主归属；
5. 同一人员在 A、B 同时任职时必须按岗位映射去重或保留多任职，禁止按 userId 粗暴合并；
6. target 的岗位编制、角色基数和职责分离约束必须重新校验；
7. source 在生效后进入 `ENDED/MERGED`，不得物理删除；
8. 历史业务、审计和审批继续引用原 unit/position/assignment，并保存名称快照；
9. 新请求不得激活已结束 source scope；旧 Session/Bearer 必须失效或重新选择 scope；
10. 整个计划必须具备 dry-run、影响清单、幂等执行、失败回滚和对账结果。

组织拆分无法自动推断人员和岗位去向，必须提供逐项 allocation。未分配项阻断生效，不允许默认放入第一个目标部门。

### 4.4 organization_membership

人员的组织和部门归属不能只从岗位反推。大型集团存在无编制岗位的成员、待岗人员、项目/委员会成员、借调人员，以及行政归属与实际任职单位不同的情况，因此需要独立成员关系：

```sql
CREATE TABLE organization_membership (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  person_id BIGINT NOT NULL,
  user_id BIGINT NULL,
  workforce_relationship_id BIGINT NOT NULL,
  unit_id BIGINT NOT NULL,
  membership_type VARCHAR(32) NOT NULL,
  is_primary_administrative TINYINT(1) NOT NULL DEFAULT 0,
  effective_from DATETIME NOT NULL,
  effective_to DATETIME NULL,
  status VARCHAR(24) NOT NULL,
  source_membership_id BIGINT NULL,
  source_system VARCHAR(64) NULL,
  source_record_id VARCHAR(128) NULL,
  created_at DATETIME NOT NULL,
  updated_at DATETIME NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  CHECK (membership_type IN (
    'ADMINISTRATIVE','AFFILIATED','SECONDMENT_HOST',
    'PROJECT_MEMBER','COMMITTEE_MEMBER','TEMPORARY_MEMBER'
  )),
  CHECK (status IN ('DRAFT','PENDING','ACTIVE','SUSPENDED','ENDED','CANCELLED')),
  CHECK (effective_to IS NULL OR effective_to > effective_from)
);
```

成员关系参与授权须遵循 [PBAC 目标设计](./TINY_PLATFORM_PBAC_TARGET_DESIGN.md) §2.5：仅相关派生授权场景依赖 Workforce；组织事实缺失保持未知并拒绝需要该事实的操作，禁止隐式组织锚点或 DataScope 回退。

成员关系语义：

- `ADMINISTRATIVE`：正式行政归属，用于人员名册和组织展示默认值；授权中仅作为显式策略登记的可信组织事实，不自动产生数据范围或授权来源；
- `AFFILIATED`：跨部门常设成员，不替代主行政归属；
- `SECONDMENT_HOST`：借调期间的借入组织关系；
- `PROJECT_MEMBER`：项目型组织成员；
- `COMMITTEE_MEMBER`：委员会成员；
- `TEMPORARY_MEMBER`：其他有明确期限的临时成员。

硬约束：

1. membership、workforce relationship 和 unit 必须属于同一 tenant；
2. membership 有效期必须被 workforce relationship 有效期覆盖；
3. 同一 workforce relationship 的有效主行政归属时间区间不得重叠；
4. `is_primary_administrative=true` 只能用于 `ADMINISTRATIVE`；
5. PROJECT/COMMITTEE 成员不能成为主行政归属；
6. unit 禁用或结束时，不得新增或激活 membership；已有关系必须显式迁移、暂停或结束；
7. 一个人在不同 workforce relationship 下可以分别拥有主行政归属，例如同时服务多个法人。

这张表不是旧 `user_unit` 的改名：主体从 user 升级为 person + workforce relationship，关系具有类型、有效期和状态机，并且不直接承担主岗位语义。

### 4.5 position

```sql
CREATE TABLE position (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  unit_id BIGINT NOT NULL,
  code VARCHAR(64) NOT NULL,
  name VARCHAR(128) NOT NULL,
  position_category VARCHAR(64) NULL,
  position_level VARCHAR(32) NULL,
  managerial_flag TINYINT(1) NOT NULL DEFAULT 0,
  headcount_limit INT NULL,
  effective_from DATETIME NOT NULL,
  effective_to DATETIME NULL,
  status VARCHAR(24) NOT NULL,
  created_at DATETIME NOT NULL,
  updated_at DATETIME NOT NULL,
  UNIQUE KEY uk_position_tenant_code (tenant_id, code),
  CHECK (status IN ('DRAFT','ACTIVE','SUSPENDED','ENDED')),
  CHECK (headcount_limit IS NULL OR headcount_limit >= 0),
  CHECK (effective_to IS NULL OR effective_to > effective_from)
);
```

岗位是人力组织事实，不等于 Role。

#### 4.5.1 岗位撤销、合并与替代

岗位生命周期采用：

```text
DRAFT -> ACTIVE -> SUSPENDED -> ACTIVE
                 \-> ABOLISHED
                 \-> ENDED
```

- `SUSPENDED`：暂时停止新增任职，既有任职按策略继续或暂停；
- `ABOLISHED`：岗位制度性撤销，不可重新激活；
- `ENDED`：岗位因版本、组织结束等原因自然终止；
- 任何已产生历史任职的岗位禁止物理删除。

岗位撤销使用 `position_change_plan`，至少明确：

```text
positionId
effectiveAt
changeType = ABOLISH / MERGE / REPLACE / MOVE
replacementPositionId nullable
assignmentDisposition = END / TRANSFER / MANUAL_REVIEW
roleDisposition = REVOKE_DERIVED / REEVALUATE / MANUAL_REVIEW
```

撤销生效规则：

1. 立即禁止在该岗位上创建生效时间覆盖撤销点的新 assignment；
2. 所有跨越撤销点的 ACTIVE/PENDING assignment 必须结束、迁移或进入人工处理，不能悬空；
3. `POSITION_ASSIGNMENT` 来源的角色随原 assignment 结束而失效；若迁移到替代岗位，必须按新岗位策略重新计算，禁止照搬旧权限；
4. MANUAL、WORKFLOW_APPROVAL 等其他来源角色不得被误删；
5. 代理、借调和兼职分别处置，不能只处理 PRIMARY；
6. `reports_to_assignment_id`、工作流候选人、岗位负责人和编制统计必须重新校验；
7. activeAssignmentId 指向被结束任职时必须清理，旧 Token/Session 不得继续使用；
8. 历史审批继续显示原岗位名称快照和原 assignmentId。

### 4.6 position_assignment

```sql
CREATE TABLE position_assignment (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  person_id BIGINT NOT NULL,
  user_id BIGINT NULL,
  workforce_relationship_id BIGINT NOT NULL,
  organization_membership_id BIGINT NOT NULL,
  position_id BIGINT NOT NULL,
  unit_id BIGINT NOT NULL,
  assignment_type VARCHAR(24) NOT NULL,
  is_primary TINYINT(1) NOT NULL DEFAULT 0,
  workload_ratio DECIMAL(5,2) NULL,
  effective_from DATETIME NOT NULL,
  effective_to DATETIME NULL,
  status VARCHAR(24) NOT NULL,
  source_assignment_id BIGINT NULL,
  reports_to_assignment_id BIGINT NULL,
  original_assignment_policy VARCHAR(24) NULL,
  source_system VARCHAR(64) NULL,
  source_record_id VARCHAR(128) NULL,
  created_at DATETIME NOT NULL,
  updated_at DATETIME NOT NULL,
  version BIGINT NOT NULL DEFAULT 0,
  CHECK (assignment_type IN (
    'PRIMARY','PART_TIME','SECONDMENT','ACTING',
    'TEMPORARY_POST','PROJECT','ADVISORY'
  )),
  CHECK (status IN ('DRAFT','PENDING','ACTIVE','SUSPENDED','ENDED','CANCELLED')),
  CHECK (workload_ratio IS NULL OR (workload_ratio > 0 AND workload_ratio <= 100)),
  CHECK (effective_to IS NULL OR effective_to > effective_from)
);
```

硬约束：

1. assignment、relationship、membership、position、unit 必须属于同一 tenant；
2. assignment 有效期必须同时被 workforce relationship 和 membership 有效期覆盖；
3. assignment.unit_id 必须等于 membership.unit_id；
4. position 必须属于 assignment.unit_id；岗位移动不得静默改写历史；
5. `SECONDMENT` 必须关联 `SECONDMENT_HOST` membership、具有 `source_assignment_id`，并明确原任职处理策略；
6. 同一 workforce relationship 的有效 PRIMARY 任职时间区间不得重叠；
7. `user_id` 若非空，必须关联同一 person，且存在有效 `tenant_user`；
8. 任职结束不一定结束行政 membership；membership 结束则必须结束或迁移其下任职。

### 4.7 role_assignment 来源

不把 `POSITION` 或 `PERSON` 加入 `scope_type`。`scope_type` 继续表示权限生效空间：

```text
PLATFORM, TENANT, ORG, DEPT
```

目标态将 `ORG/DEPT` 收敛为统一 `UNIT`，避免 BUSINESS_UNIT、DIVISION、TEAM 等继续被迫映射到模糊二分类型。该收敛必须另立整线迁移任务，一次覆盖数据库、JWT、Session、active scope、缓存、审计、RBAC3、DataScope 与前端；在整线切换完成前运行态继续只使用现有 `ORG/DEPT`，禁止局部引入 `UNIT` 形成三套语义。

新增授权依据表，允许同一授权事实拥有多个来源：

```sql
CREATE TABLE role_assignment_source (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  tenant_id BIGINT NULL,
  role_assignment_id BIGINT NOT NULL,
  source_type VARCHAR(32) NOT NULL,
  source_key VARCHAR(128) NOT NULL,
  normalized_tenant_id BIGINT GENERATED ALWAYS AS (IFNULL(tenant_id, 0)) STORED,
  reason VARCHAR(512) NULL,
  effective_from DATETIME NOT NULL,
  effective_to DATETIME NULL,
  status VARCHAR(24) NOT NULL,
  approval_instance_id VARCHAR(128) NULL,
  created_at DATETIME NOT NULL,
  updated_at DATETIME NOT NULL,
  UNIQUE KEY uk_role_assignment_source (
    role_assignment_id, source_type, source_key, normalized_tenant_id
  )
);
```

`source_type`：

```text
MANUAL, POSITION_ASSIGNMENT, WORKFORCE_POLICY,
ORGANIZATION_POLICY, WORKFLOW_APPROVAL, SYSTEM,
IMPORT, BREAK_GLASS
```

只有最后一个有效 source 结束时，对应 role assignment 才失效。任职结束只能回收该任职来源，禁止误删其他人工或审批来源。

## 5. Active context

运行上下文目标态：

```json
{
  "activeTenantId": 10,
  "activeScopeType": "DEPT",
  "activeScopeId": 101,
  "activeAssignmentId": 9001
}
```

`activeAssignmentId` 是执行身份，不是 scope。服务端每个请求必须验证：

1. assignment 属于当前 user/person；
2. assignment、relationship、tenant_user 当前有效；
3. assignment tenant 等于 active tenant；
4. assignment unit 位于 active scope 允许的组织几何内；
5. Bearer 与 Session 对 assignment 的成对声明不得冲突；
6. 冲突、孤儿或过期声明 fail closed；
7. 无 assignment 的人工授权操作仍可执行，但审计必须标明授权来源。

`activeScopeType` 不扩展到 POSITION/PERSON。SELF 和特定人员可见性继续由 DataScope 表达。

## 6. 正式 API（不兼容）

### 6.1 用户 API

用户创建/更新 DTO 删除：

```text
unitIds
primaryUnitId
```

账号管理不再顺带修改任职。创建账号、建立租户成员、建立人员关系和任职是不同命令，可由上层向导编排，但必须分别审计。

### 6.2 人员关系 API

```text
POST   /sys/workforce/relationships
GET    /sys/workforce/relationships/{id}
GET    /sys/workforce/relationships?personId=&status=
PUT    /sys/workforce/relationships/{id}
POST   /sys/workforce/relationships/{id}/activate
POST   /sys/workforce/relationships/{id}/suspend
POST   /sys/workforce/relationships/{id}/end
```

禁止通过普通 PUT 任意覆盖状态和生效期，状态变更使用显式命令。

### 6.3 岗位 API

```text
POST   /sys/positions
GET    /sys/positions/{id}
GET    /sys/positions?unitId=&status=
PUT    /sys/positions/{id}
POST   /sys/positions/{id}/activate
POST   /sys/positions/{id}/end
```

### 6.4 任职 API

```text
POST   /sys/assignments
GET    /sys/assignments/{id}
GET    /sys/assignments?personId=&unitId=&status=
PUT    /sys/assignments/{id}
POST   /sys/assignments/{id}/activate
POST   /sys/assignments/{id}/suspend
POST   /sys/assignments/{id}/end
POST   /sys/assignments/{id}/secondments
POST   /sys/assignments/{id}/acting
```

### 6.5 组织成员关系与组织变更 API

```text
POST   /sys/organization-memberships
GET    /sys/organization-memberships/{id}
GET    /sys/organization-memberships?personId=&userId=&unitId=&status=
PUT    /sys/organization-memberships/{id}
POST   /sys/organization-memberships/{id}/activate
POST   /sys/organization-memberships/{id}/suspend
POST   /sys/organization-memberships/{id}/end
POST   /sys/organization-memberships/{id}/set-primary-administrative

POST   /sys/organization-change-plans
POST   /sys/organization-change-plans/{id}/precheck
POST   /sys/organization-change-plans/{id}/submit
POST   /sys/organization-change-plans/{id}/execute
GET    /sys/organization-change-plans/{id}/impact

POST   /sys/position-change-plans
POST   /sys/position-change-plans/{id}/precheck
POST   /sys/position-change-plans/{id}/execute
GET    /sys/position-change-plans/{id}/impact
```

组织页的“成员”查询返回 membership 及当前 assignments，不再返回仅含 `unitId/isPrimary` 的 `UserUnit`。组织/岗位变更的 `execute` 必须要求已通过预检和审批，并使用幂等键。

旧接口删除：

```text
GET    /sys/org/{unitId}/users
GET    /sys/org/user/{userId}/units
POST   /sys/org/{unitId}/users/{userId}
DELETE /sys/org/{unitId}/users/{userId}
```

替代查询：

```text
GET /sys/assignments?unitId={unitId}&status=ACTIVE
GET /sys/assignments?userId={userId}&status=ACTIVE
```

## 7. 权限和数据范围

### 7.1 有效角色

`EffectiveRoleResolutionService` 继续只从 `role_assignment` 解析，不在请求时直接把岗位映射成权限。岗位策略通过命令或事件物化 role assignment/source。

### 7.2 组织成员集合

所有原 `user_unit` 成员查询改为有效 membership 投影：

```text
visible users in unit =
  active organization_membership.user_id
  where membership.unit_id in visible unit geometry
  and workforce_relationship is active
  and tenant_user is active
```

人员名册以 membership 为准，岗位名册以 assignment 为准。没有 `user_id` 的人员成员关系和任职可以出现在名册中，但不会成为系统授权主体。

### 7.3 默认数据范围锚点

旧“主部门”改为：

```text
当前 activeAssignmentId 对应 unit
→ 若未选择 assignment，取当前 workforce relationship 的有效 PRIMARY assignment
→ 若没有岗位任职，取有效主行政 organization membership
→ 若仍不存在，SELF/fail-closed，禁止任意选择第一条兼职
```

DataScope Contract B 必须按此重新定义，不再引用 `user_unit`。

### 7.4 外包与实习限制

外包、实习等不是角色或 scope。限制进入策略层，例如：

```text
OUTSOURCED DENY sensitive_export
INTERN DENY final_payment_approval
SECONDMENT DENY approve_originating_unit_request
```

裁决优先级：

```text
安全前置失败 > 显式 DENY > 条件 ALLOW > 默认拒绝
```

## 8. 状态与时间

所有关系事实的有效判定统一为：

```text
status = ACTIVE
AND effective_from <= now
AND (effective_to IS NULL OR effective_to > now)
```

授权查询必须实时检查时间，不能依赖定时任务及时更新状态。定时任务只负责状态归档、通知和派生撤权。

关键状态变更：

```text
DRAFT -> PENDING -> ACTIVE -> SUSPENDED -> ACTIVE
                          \-> ENDED
PENDING -------------------> CANCELLED
```

结束后的记录不恢复；重新建立关系时创建新记录，确保任期和审计边界清晰。

## 9. 生命周期联动

### 入职/进入

```text
person
→ user（可选）
→ tenant_user
→ workforce_relationship
→ primary administrative organization_membership
→ primary position_assignment
→ role policy/approval
→ role_assignment + source
```

### 转岗

结束旧 assignment、创建新 assignment；仅回收旧 assignment 来源，保留其他来源授权；更新 active assignment 并提升 permissionsVersion。

### 借调

保留或暂停原 assignment，建立 SECONDMENT assignment；借调结束自动回收借调来源授权。是否保留借出部门权限必须由显式策略决定。

### 离职/外包到期

先按 `TINY_PLATFORM_WORKFORCE_BUSINESS_RECORD_CONTINUITY.md` 完成或提交在途单据、待办、owner、assignee、custodian 和定时任务责任交接；再结束 workforce relationship，级联结束 membership、assignment 和对应授权 source；根据租户成员政策将 tenant_user 置 LEFT/SUSPENDED；清理 active context；提升 `tokenSecurityVersion/tokenNotBefore` 并强制 Session/Token 失效。历史 actor/subject 不得因交接而改写。

### 组织或岗位调整

```text
创建 change plan
→ dry-run 生成 membership/position/assignment/role/data-scope 影响清单
→ 逐项补齐迁移或结束映射
→ 审批
→ 冻结来源节点的新写入
→ 在 effectiveAt 幂等执行
→ 提升权限与菜单版本、清理失效 active context
→ 对账
→ 来源节点进入 ENDED/MERGED/ABOLISHED
```

任何未决人员、岗位、任职、授权、业务单据 owner/assignee/custodian 或在途任务映射都会阻断计划生效。

## 10. 破坏性迁移策略

不保留面向调用方的旧契约，但数据库切换必须采用可验证的 expand-switch-contract：

### M1：Expand

1. 新建 person、workforce_relationship、organization_membership、position、position_assignment、role_assignment_source 及组织/岗位 change plan；
2. 为现有 user 生成 person；
3. 为每个有效 tenant_user 生成待确认 workforce relationship；
4. 把 ACTIVE user_unit 迁移为 organization_membership；主记录迁为主 ADMINISTRATIVE，其他记录按已确认规则迁为 AFFILIATED 或进入异常清单；
5. 不从普通 user_unit 猜测岗位。只有存在可验证岗位来源时才生成 position/position_assignment；其余人员允许暂时只有 membership；
6. 对无主记录、多个主记录、主记录指向非部门、悬空或跨租户数据直接阻断迁移，不静默猜测；
7. 建立迁移对账表和残留门禁。

M1 期间旧表只读，新表为新写唯一真相源；禁止长期双写。

### M2：Switch

1. active scope 准入切到有效 membership + assignment；
2. DataScope 主锚点切到 active/primary assignment，缺少岗位时回退主行政 membership；
3. RoleAssignmentSyncService 的 unit 成员查询切到 membership；
4. permissionsVersion 输入从 user_unit 改为 membership/assignment/relationship 版本；
5. 用户 DTO 删除 unitIds/primaryUnitId；
6. 前端切到人员关系和任职 API；
7. 删除旧组织成员写 API；
8. 真实 Session/Bearer、ORG/DEPT active scope 和 DataScope 回归通过。

### M3：Contract

1. 删除 UserUnit domain/repository/service/DTO；
2. 删除 user_unit 表及相关索引；
3. 删除旧前端 UserUnit 类型和调用；
4. 源码、迁移、运行库残留扫描均为零；
5. SpringLiquibase 真实启动验证通过后方可标记完成。

禁止在 M2 全部通过前执行 M3。

## 11. 可执行任务卡

### CARD-WF-00：规范模型冻结

- 评审并冻结 Canonical Domain Model；
- 确认 Person/User、Membership/Assignment、Position/Role、Principal/Source/Scope 边界；
- 确认 OrganizationStructure、OrganizationUnit、unit type 和 profile 模式；
- 建立 Java/数据库/API/TS 术语扫描门禁；
- 未通过本卡前不得创建新表、DTO 或公开 API。

### CARD-WF-01：模型与迁移基座

- 新表、外键、CHECK、索引、实体和 Repository；
- person/user、relationship/tenant、position/unit 的租户一致性门禁；
- migration anomaly 表与对账脚本；
- 不改运行读链。

验收：Liquibase 真实启动；迁移重复执行幂等；异常数据明确阻断。

### CARD-WF-02：人员关系状态机

- WorkforceRelationshipService 和显式状态命令；
- 禁止任意状态覆盖；
- 外包/实习/派遣字段校验；
- 审计事件与定向测试。

### CARD-WF-03：组织类型、人员成员关系与组织变更

- OrganizationMembership domain/service/API；
- 组织类型扩展及父子矩阵；
- 主行政归属时间不重叠；
- 跨部门、借入、项目和委员会成员关系；
- MERGE/SPLIT/MOVE/ABOLISH change plan、dry-run、影响清单和幂等执行；
- user_unit 到 membership 的阻断式迁移与对账。

### CARD-WF-04：岗位、任职与岗位撤销

- PositionService；
- AssignmentService；
- assignment 必须引用有效 membership；
- 主岗时间不重叠；
- 兼任、借调、代理；
- relationship、membership、position、unit 同租户和有效期覆盖；
- 岗位 ABOLISH/MERGE/REPLACE/MOVE change plan；
- 岗位撤销后的任职、汇报线、派生权限与 activeAssignment 清理；
- 并发冲突测试。

### CARD-WF-05：授权来源

- role_assignment_source；
- 任职策略物化角色；
- 多来源引用计数式撤权；
- 任职结束精准撤权；
- permissionsVersion 与强制失效信号。

### CARD-WF-06：active assignment

- JWT/Session 成对契约；
- activeAssignmentId 准入和冲突 fail-closed；
- active scope 与 assignment 几何校验；
- 审计记录执行任职身份。

### CARD-WF-07：DataScope 切换

- 主锚点改为 active/primary assignment；
- 无岗位人员回退主行政 membership；
- 成员集合改为有效 membership 投影，岗位集合使用 assignment；
- 重写 Contract B；
- user/org/menu/resource/dict/scheduling/export 定向回归。

### CARD-WF-08：API 与前端破坏性切换

- 删除用户 DTO 的 unitIds/primaryUnitId；
- 新增人员关系、岗位、任职页面；
- 用户页只管理账号和租户成员；
- 删除旧 UserUnit API 与前端类型；
- OpenAPI/TS/表单/测试同步。

### CARD-WF-09：历史迁移和删旧

- 运行迁移对账；
- 确认无旧读写；
- 删除 user_unit；
- 当前态文档和源码残留门禁；
- 真实 SpringLiquibase/应用启动验证。

### CARD-WF-10：身份、法人和隐私收口

- Person/User 绑定、合并与无账号人员；
- Tenant 1:N 法人以及 relationship 法人约束；
- 重新入职、关系类型转换和暂停策略；
- PII 字段权限、脱敏、导出与审计反向测试。

### CARD-WF-11：ORG/DEPT 到 UNIT 整线迁移

- scope 数据回填和冲突盘点；
- JWT/Session/active scope 成对契约；
- RBAC3、DataScope、缓存、版本、审计和前端一次切换；
- 切换前禁止局部产生 UNIT 运行数据；
- 切换后 ORG/DEPT 运行态残留为零。

### CARD-WF-12：事件、投影和大批量治理

- 事务 Outbox 和幂等消费者；
- 当前 membership/assignment 查询投影与组织闭包版本；
- 大规模组织 change plan 分批执行和原子版本提交；
- 失败重试、回滚、事件重放与全量对账。

### CARD-WF-13：策略、DENY 与授权解释

- position role policy 版本发布和权限 diff；
- workforce/assignment 条件 DENY；
- 静态与动态职责分离；
- support delegation/break-glass；
- 授权解释接口与 PII 输出限制。

### CARD-WF-14：核心扩展基础设施

- extension manifest、版本兼容和安装状态；
- tenant capability registry；
- 核心 validator/impact/policy SPI；
- 命名空间 API 与受控 UI slot；
- 扩展 migration namespace、启动兼容检查和源码反补丁门禁。

### CARD-WF-15：代表性扩展验收

- 一个国家扩展：例如中国编制或全球派驻；
- 一个行业扩展：例如制造资质或零售门店任职；
- 一个客户扩展：客户特有职级/审批，但不得改核心表；
- 覆盖安装、启用、升级、停用、卸载、事件重放和授权影响解释；
- 用三个扩展证明核心无需新增专属字段或修改有效角色解析。

## 12. 必须覆盖的测试矩阵

至少覆盖：

1. 正式员工一个主行政部门、一个主岗和多个跨部门兼职；
2. 正式员工跨部门借调，原权限保留与不保留两种策略；
3. 外包人员项目任职及敏感操作 deny；
4. 实习人员任职到期；
5. 同一 person 多账号，但只有一个账号拥有 tenant membership；
6. 同一 person 在多个租户分别任职，权限不串租户；
7. PLATFORM 账号与租户任职权限不互相推导；
8. 同角色同时来自岗位和人工审批，岗位结束后角色仍有效；
9. 最后一个授权 source 结束后角色失效；
10. 主任职时间区间并发冲突；
11. activeAssignmentId 与 activeScope 不一致时 fail-closed；
12. Session/Bearer assignment 声明冲突时 fail-closed；
13. relationship/assignment 到期后即使定时任务未运行也不可访问；
14. 离职提升安全版本并使旧 Token/Session 失效；
15. 历史审批仍显示当时组织和岗位快照；
16. 有组织归属但无岗位的人员仍出现在部门名册，且不会因此自动获得角色；
17. 项目/委员会成员不会成为主行政归属或默认 DataScope 锚点；
18. 两部门合并时同一人员的重复成员关系和多任职按显式映射处理；
19. 部门拆分存在未分配人员、岗位或授权时阻断生效；
20. 岗位撤销覆盖主岗、兼职、借调和代理，并精准回收派生权限；
21. 组织/岗位历史记录和审批快照在变更后仍可解释；
22. person 合并不合并账号权限，重新入职不恢复旧授权；
23. `role_assignment_source` 的非空 sourceKey 唯一键阻止匿名重复来源；
24. 组织预检后版本变化会阻断执行，分批迁移不暴露半成品结构；
25. Outbox 重放不会重复派生角色、重复撤权或重复提升版本；
26. PII 查看、导出和授权解释均遵守字段级权限；
27. UNIT 整线切换前后不存在 ORG/DEPT/UNIT 三套混合运行语义；
28. 国家、行业、客户三个代表性扩展均不修改核心表或直接注入权限；
29. 扩展停用前能发现有效任职、角色来源、DENY 和在途流程并阻断不安全卸载；
30. Java、数据库、REST、TypeScript 和文档对同一概念使用规范英文名称；
31. 不存在 Institution 平行树、Department 子类体系、Position=Role 或 Employee=User；
32. user_unit 旧 API、DTO、表和源码引用最终为零。

## 13. 完成定义

只有同时满足以下条件，才能宣称旧人员归属模型完成替换：

1. 新写链不再写 user_unit；
2. active scope、DataScope、角色适用性和权限版本不再读 user_unit；
3. 用户 API 和前端不再出现 unitIds/primaryUnitId；
4. 任职派生权限具有可追踪 source，撤权不会误删其他来源；
5. 旧 API 返回 404/410，不能静默兼容；
6. 迁移异常数和旧表残留数均为零；
7. 定向测试、顺序 Maven 门禁、前端测试和类型检查通过；
8. 真实 SpringLiquibase 与应用启动验证通过；
9. 交付 SHA 对应的 Session/Bearer、租户隔离与 active scope E2E 证据齐全。
