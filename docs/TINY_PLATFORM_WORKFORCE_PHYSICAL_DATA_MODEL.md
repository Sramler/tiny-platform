# Tiny Platform 人员核心物理数据模型

> 状态：目标态实现契约；尚未创建这些表  
> 数据库：MySQL 8.x  
> 规范对象：`TINY_PLATFORM_WORKFORCE_CANONICAL_DOMAIN_MODEL.md`

## 1. 通用约定

- 表名使用单数 `snake_case`。
- 主键使用 `BIGINT AUTO_INCREMENT`；业务和事件跨系统标识另设稳定 key。
- 租户业务表必须有非空 `tenant_id`。
- 时间存 UTC `DATETIME(6)`，有效期采用半开区间 `[effective_from,effective_to)`。
- 当前记录判定必须同时检查状态与时间，不依赖定时任务更新状态。
- 可变聚合使用 `version BIGINT NOT NULL DEFAULT 0` 做乐观锁。
- 历史事实不物理删除；核心业务表不使用 `ON DELETE CASCADE` 删除历史链。
- CHECK 只承担单行约束；跨行时间重叠和跨表 tenant 一致性由事务服务与复合外键共同保证。

所有租户父表增加：

```sql
UNIQUE KEY uk_<table>_tenant_id (`tenant_id`, `id`)
```

子表优先使用 `(tenant_id, foreign_id)` 复合外键，避免单列 ID 跨租户串联。

## 2. 时间与修订语义

```text
created_at/updated_at     数据写入时间
effective_from/to        业务有效时间
recorded_at              系统首次获知该事实的时间
source_effective_at      外部权威源声明的生效时间，可选
structure_version        组织结构可见版本
version                  聚合并发版本
```

本阶段不实现完整双时态数据库，但 relationship、membership、assignment 和 change plan 必须保留 `recorded_at`，支持审计“何时知道”。回溯补录不得覆盖原记录，应建立修订记录或新有效区间。

## 3. Identity

### 3.1 person

```text
id BIGINT PK
person_no VARCHAR(64) NOT NULL UNIQUE
display_name VARCHAR(128) NOT NULL
legal_name VARCHAR(128) NULL
person_type VARCHAR(24) NOT NULL
status VARCHAR(24) NOT NULL
canonical_person_id BIGINT NULL
created_at/updated_at DATETIME(6)
version BIGINT
```

约束：`person_type IN (NATURAL_PERSON,EXTERNAL_CONTACT)`；`status IN (ACTIVE,INACTIVE,DECEASED,MERGED)`；MERGED 必须有 canonical_person_id，且不能指向自身。

索引：`person_no` 唯一、`canonical_person_id`、`status`。

### 3.2 person_merge_record

```text
id
survivor_person_id
merged_person_id
reason
approved_by
merged_at
created_at
```

唯一键 `(merged_person_id)`；禁止同一 Person 被重复合并。历史 User/单据 actor 不批量改写。

### 3.3 user.person_id

向现有 `user` 增加可空 `person_id` 和索引。FK 使用 RESTRICT/SET NULL 取决于现有 User 生命周期，但禁止级联删除 Person。

`tenant_user` 当前表名可保留，代码语义逐步收敛为 TenantMembership；不在本次强制改表名。

## 4. Organization

### 4.1 organization_structure

```text
id
tenant_id
code VARCHAR(64)
name VARCHAR(128)
structure_type VARCHAR(24)
status VARCHAR(24)
is_current TINYINT(1)
current_version BIGINT
effective_from/to
current_admin_marker TINYINT GENERATED
created_at/updated_at
version
```

唯一键：

```text
(tenant_id, code)
(tenant_id, current_admin_marker)
```

`current_admin_marker=1` 仅当 structure_type=ADMINISTRATIVE、status=ACTIVE、is_current=1，否则 NULL，以保证每租户最多一个当前行政结构。Service 另保证需要时恰好一个。

### 4.2 organization_unit 目标字段

保留现有 ID、tenant_id、parent_id、code、name、sort_order、status 和审计字段，新增：

```text
structure_id BIGINT NOT NULL
unit_type VARCHAR(32) NOT NULL
effective_from DATETIME(6) NOT NULL
effective_to DATETIME(6) NULL
structure_version_from BIGINT NOT NULL
structure_version_to BIGINT NULL
recorded_at DATETIME(6) NOT NULL
version BIGINT NOT NULL
```

唯一键：`(tenant_id, structure_id, code)`；是否保留旧 `(tenant_id,code)` 唯一键由数据审计决定，目标态允许不同结构复用 code。

索引：

```text
(tenant_id, structure_id, parent_id, status)
(tenant_id, structure_id, unit_type, status)
(tenant_id, structure_id, structure_version_from, structure_version_to)
```

`parent_id` 必须引用同 tenant、同 structure 的 unit；MySQL 无法用普通 FK 完整表达同 structure 三列关系时，由 composite unique/FK 或 Service 锁定校验。

### 4.3 organization_unit_closure

```text
tenant_id
structure_id
structure_version
ancestor_unit_id
descendant_unit_id
depth INT
PRIMARY KEY (...全部维度...)
```

用于 UNIT_AND_CHILD 和组织变更版本化查询。结构新版本未 COMMITTED 前不对运行查询可见。

### 4.4 类型 Profile

首批：

```text
legal_entity_profile(unit_id PK, tenant_id, registration_no, jurisdiction_code,
                     legal_name, status, version)
branch_profile(unit_id PK, tenant_id, branch_kind, external_reference, version)
```

Profile 的 `(tenant_id,unit_id)` 复合 FK 指向 organization_unit，只允许匹配 unit_type。国家/行业/客户字段不得加入核心 Profile。

## 5. Workforce

### 5.1 workforce_relationship

```text
id
tenant_id
person_id
legal_entity_unit_id NULL
relationship_type VARCHAR(24)
workforce_no VARCHAR(64) NULL
external_organization_type VARCHAR(32) NULL
external_organization_source VARCHAR(64) NULL
external_organization_id VARCHAR(128) NULL
external_organization_name_snapshot VARCHAR(256) NULL
effective_from/to DATETIME(6)
status VARCHAR(24)
suspension_policy VARCHAR(32) NULL
source_system/source_record_id
recorded_at/source_effective_at
created_at/updated_at
version
```

不建立万能 Party 核心表。雇主、供应商、EOR/PEO 等通过结构化 ExternalOrganizationReference 或扩展表表达。

唯一键：权威源存在时 `(tenant_id,source_system,source_record_id)`；workforce_no 是否唯一由 tenant 策略决定，不作为全球硬约束。

索引：`(tenant_id,person_id,status,effective_from,effective_to)`、法人、外部组织引用。

### 5.2 organization_membership

```text
id
tenant_id
person_id
user_id NULL
workforce_relationship_id
unit_id
membership_type VARCHAR(32)
is_primary_administrative TINYINT(1)
effective_from/to
status
source_membership_id NULL
source_system/source_record_id
recorded_at/source_effective_at
created_at/updated_at
version
```

唯一键不能简单使用 `(relationship,unit,type)`，因为同一关系可以在不重叠时期重新进入同一 unit。使用权威源唯一键和 Service 区间冲突校验。

索引：

```text
(tenant_id,workforce_relationship_id,status,effective_from,effective_to)
(tenant_id,unit_id,status,effective_from,effective_to)
(tenant_id,user_id,status)
(tenant_id,person_id,status)
```

激活/调整主行政 membership 时 `SELECT ... FOR UPDATE` 锁定 workforce_relationship 行，再校验所有 ACTIVE/PENDING 区间，解决并发唯一性。

### 5.3 position

```text
id
tenant_id
unit_id
code/name
position_category/position_level NULL
managerial_flag
headcount_limit NULL
status VARCHAR(24)
effective_from/to
recorded_at
created_at/updated_at
version
```

唯一键 `(tenant_id,code)`；索引 unit/status/effective interval。`NULL headcount_limit` 表示不参与编制限制，0 表示冻结占编任职。

### 5.4 position_assignment

```text
id
tenant_id
person_id
user_id NULL
workforce_relationship_id
organization_membership_id
position_id
unit_id
assignment_type VARCHAR(24)
is_primary TINYINT(1)
occupies_headcount TINYINT(1)
workload_ratio DECIMAL(5,2) NULL
effective_from/to
status
source_assignment_id NULL
reports_to_assignment_id NULL（过渡；正式汇报关系进入独立表）
original_assignment_policy NULL
permission_ceiling_policy_id NULL
source_system/source_record_id
recorded_at/source_effective_at
created_at/updated_at
version
```

激活时锁定 relationship 和 position 行，依次校验主岗重叠、工作量、编制、membership 覆盖、借调/代理引用。

索引：person、user、relationship、membership、position、unit 的当前有效查询。

### 5.5 assignment_reporting_line

```text
id
tenant_id
subordinate_assignment_id
manager_assignment_id
reporting_type
effective_from/to
status
recorded_at
created_at/updated_at
version
```

同一 subordinate + reporting_type 的有效区间默认不得重叠；项目或客户扩展需要多上级时必须显式 capability。

## 6. Authorization Source

### 6.1 role_assignment_source

```text
id
tenant_id NULL（PLATFORM 来源为空）
role_assignment_id
source_type VARCHAR(32)
source_key VARCHAR(128) NOT NULL
normalized_tenant_id BIGINT GENERATED
reason VARCHAR(512) NULL
effective_from/to
status VARCHAR(24)
approval_instance_id VARCHAR(128) NULL
created_at/updated_at
version
```

唯一键 `(role_assignment_id,source_type,source_key,normalized_tenant_id)`。所有来源必须有稳定、非空 sourceKey；数值 ID、UUID、审批号和扩展策略版本均规范化为字符串 key。

角色有效查询要求 role_assignment 自身有效且存在至少一个有效 source。`role_assignment` 人工硬禁用字段/状态优先。

## 7. Governance Plans

### 7.1 organization_change_plan/item

Plan：tenant、change_type、effective_at、status、source_structure_version、target_structure_version、impact_digest、approval、created_by、version。

Item：source_unit、target_unit、reference_type、action、allocation_rule、handler、status、error_code、version。

### 7.2 position_change_plan/item

Plan 同上；Item 必须覆盖 position、assignment disposition、role disposition、reporting/workflow disposition。

### 7.3 business_responsibility_transfer_plan/item

Plan：trigger_type/id、effective_at、source_version、impact_digest、approval、status、version。

Item：module、record_type/id、responsibility_type、source/target principal/unit、action、status、error_code、attempt_count。

所有 Plan/Item 使用 idempotency key 或唯一 business key，禁止重复执行。

## 8. Reference Registries

```text
organization_reference_registry
business_record_reference_registry
```

Registry 是部署级元数据，不保存动态业务结果。建议唯一键 `(owning_module,reference_type,entity_name,field_name)`；未登记引用默认 BLOCK。

## 9. Outbox

```text
outbox_event
- id BIGINT PK
- event_id CHAR(36) UNIQUE
- tenant_id NULL
- aggregate_type/key/version
- event_type/schema_version
- payload JSON
- occurred_at/available_at
- status
- attempt_count
- locked_by/locked_at
- correlation_id/causation_id
- created_at/processed_at
```

JSON 只用于版本化事件 payload，不是领域永久数据模型。索引 `(status,available_at,id)` 和 aggregate 顺序键。

## 10. 查询投影

首批投影：

```text
current_organization_membership
current_position_assignment
current_workforce_authorization_fact（可选，先测量再决定）
```

投影可重建、非授权最终真相。涉及即时撤权的查询必须同时检查安全版本或权威表，不能只依赖异步投影。

## 11. 删除和保留

| 对象 | 物理删除 |
|---|---|
| Person/User/Relationship/Membership/Assignment | 禁止已有历史引用后删除 |
| DRAFT 且无引用对象 | 可按治理接口删除 |
| OrganizationUnit/Position | 有历史后禁止 |
| RoleAssignmentSource | 禁止，使用 EXPIRED/DISABLED |
| ChangePlan/TransferPlan | 禁止 |
| Outbox | 按 retention 归档/清理 |
| 查询投影 | 可重建/删除 |

## 12. 实现前未决项门禁

进入 DDL 实现前必须由 WF-00E 冻结：

1. 现有 `user` FK 删除行为；
2. organization_unit 旧唯一键是否可安全放宽；
3. MySQL 当前版本对 CHECK/生成列/复合 FK 的实际行为；
4. ExternalOrganizationReference 是否满足首批外包/派遣需求；
5. 当前生产规模下 closure 和投影存储估算；
6. 所有新表字符集、排序规则与现库一致。
