# Tiny Platform 人员与组织规范英文领域模型

> 状态：目标态术语、对象、代码与 API 命名唯一来源  
> 上位契约：`TINY_PLATFORM_WORKFORCE_CORE_EXTENSION_ARCHITECTURE.md`  
> 当前完成度：`TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md`

## 1. 目的

本模型统一中文业务概念与英文代码对象，避免后续出现：

- `User/Person/Employee` 混用；
- `Organization/Institution/Department` 各自成为平行树模型；
- `Position/Role` 混用；
- `Membership/Assignment` 混用；
- `Scope/Source/Principal` 混用；
- 每种组织类型复制一套 Controller、Repository 和授权解析；
- 用万能对象表或无结构 JSON 代替正式领域模型。

## 2. 规范词汇

### 2.1 身份与人员

| 中文 | 规范英文 | 禁止替代 | 定义 |
|---|---|---|---|
| 自然人/人员 | `Person` | Employee、Staff、User | 与登录和租户无关的自然人身份 |
| 用户/账号 | `User` | Person、Employee | 可认证的安全主体 |
| 外部身份 | `UserIdentity` | LoginInfo | OIDC、LDAP、AD、手机号等登录身份 |
| 租户成员 | `TenantMembership` | Employee、UserTenantRole | User 进入 Tenant 的资格；数据库现表迁移时可保留 `tenant_user` 表名 |
| 人员关系 | `WorkforceRelationship` | Employment | 人与租户/法人间的通用用工或合作关系 |

`Employee` 不是核心实体，只是 `WorkforceRelationship.relationshipType=EMPLOYEE` 的业务视图。外包、实习和派遣同理。

### 2.2 组织结构

| 中文 | 规范英文 | 定义 |
|---|---|---|
| 组织结构 | `OrganizationStructure` | 租户内一套有版本的组织层级 |
| 组织节点 | `OrganizationUnit` | 结构中的统一节点实体 |
| 集团 | `GROUP` unit type | 业务集团节点，不是 PLATFORM |
| 法人机构 | `LEGAL_ENTITY` unit type + `LegalEntityProfile` | 具有法人专属资料的节点 |
| 业务单元/事业部 | `BUSINESS_UNIT` unit type | 经营或利润责任单元 |
| 分支机构 | `BRANCH` unit type + 可选 `BranchProfile` | 分公司、区域机构或分支 |
| 中心/分部 | `DIVISION` unit type | 管理中心或分部 |
| 部门 | `DEPARTMENT` unit type | 行政部门节点 |
| 科/室 | `SECTION` unit type | 部门下级组织 |
| 团队 | `TEAM` unit type | 稳定工作团队 |
| 项目组织 | `PROJECT` unit type 或项目扩展 | 只有作为组织空间时使用 |
| 委员会 | `COMMITTEE` unit type + 可选 profile | 治理或专业委员会 |
| 虚拟组织 | `VIRTUAL` unit type | 非行政、受限能力节点 |

中文“机构”没有固定英文对象。必须按语义选择：

- 法律主体：`LegalEntityProfile`；
- 组织树节点：`OrganizationUnit`；
- 分支机构：`BRANCH`；
- 政府、学校、医院等行业属性：对应扩展 profile；
- 禁止仅因中文名称叫“机构”就创建泛化 `Institution` 核心实体。

### 2.3 组织归属与任职

| 中文 | 规范英文 | 定义 |
|---|---|---|
| 组织成员关系 | `OrganizationMembership` | Person/relationship 属于某 OrganizationUnit 的有效期事实 |
| 岗位 | `Position` | OrganizationUnit 下的具体岗位或编制位 |
| 任职 | `PositionAssignment` | 某人占据某岗位的有效期事实 |
| 汇报关系 | `AssignmentReportingLine` | 两条任职之间的行政、业务或项目汇报 |
| 借调 | `SECONDMENT` assignment type | 引用原任职和借入 membership |
| 代理 | `ACTING` assignment type | 有截止时间和被代理任职的临时职责 |
| 兼职 | `PART_TIME` assignment type | 不替代主岗的额外任职 |

`OrganizationMembership` 回答“属于哪里”，`PositionAssignment` 回答“在那里担任什么”。二者不得合并。

### 2.4 授权

| 中文 | 规范英文 | 定义 |
|---|---|---|
| 授权主体 | `Principal` | 获得角色的主体；当前正式类型为 USER |
| 角色 | `Role` | 权限模板，不是岗位 |
| 权限 | `Permission` | 可执行的规范动作 |
| 角色分配 | `RoleAssignment` | Principal 在 Scope 中获得 Role 的授权事实 |
| 授权来源 | `RoleAssignmentSource` | 人工、任职、审批、策略等授权依据 |
| 作用域 | `Scope` | 角色生效的业务空间 |
| 数据范围 | `DataScope` | 能访问的对象集合或组织几何 |
| 执行上下文 | `ActiveContext` | 当前 tenant、unit、assignment 和委托上下文 |

## 3. 有界上下文

```text
Identity Context
├─ Person
├─ User
├─ UserIdentity
└─ TenantMembership

Workforce Context
├─ WorkforceRelationship
├─ OrganizationMembership
├─ PositionAssignment
└─ AssignmentReportingLine

Organization Context
├─ OrganizationStructure
├─ OrganizationUnit
├─ OrganizationRelation
├─ Position
└─ Type Profiles

Authorization Context
├─ Role
├─ Permission
├─ RoleAssignment
├─ RoleAssignmentSource
├─ DataScope
└─ AuthorizationPolicy

Extension Contexts
├─ Country extensions
├─ Industry extensions
├─ Customer extensions
└─ Integration adapters
```

依赖方向：

```text
Identity <- Workforce -> Organization
Identity + Workforce + Organization -> Authorization source/policy
Authorization 不反向拥有人员或组织事实
Extensions -> public core contracts
Core -X-> extension private models
```

## 4. 规范对象关系

```text
Person 1 ── N User
User N ── M Tenant                    via TenantMembership

Person 1 ── N WorkforceRelationship
Tenant 1 ── N WorkforceRelationship
LegalEntityProfile 1 ── N WorkforceRelationship

Tenant 1 ── N OrganizationStructure
OrganizationStructure 1 ── N OrganizationUnit
OrganizationUnit 1 ── N OrganizationUnit    parent/child
OrganizationUnit 1 ── 0..1 TypeProfile

WorkforceRelationship 1 ── N OrganizationMembership
OrganizationUnit 1 ── N OrganizationMembership

OrganizationUnit 1 ── N Position
OrganizationMembership 1 ── N PositionAssignment
Position 1 ── N PositionAssignment
PositionAssignment N ── N PositionAssignment via AssignmentReportingLine

User 1 ── N RoleAssignment
Role 1 ── N RoleAssignment
OrganizationUnit 1 ── N RoleAssignment       target UNIT scope
RoleAssignment 1 ── N RoleAssignmentSource
Role N ── M Permission
Role 1 ── N DataScopeRule
```

## 5. OrganizationStructure 与 OrganizationUnit

### 5.1 OrganizationStructure

目标表：

```text
organization_structure
- id
- tenant_id
- code
- name
- structure_type
- current_version
- status
- effective_from/to
```

`structure_type`：

```text
ADMINISTRATIVE
FUNCTIONAL
PROJECT
GOVERNANCE
```

近期授权与默认人员归属只消费每个 tenant 唯一 ACTIVE `ADMINISTRATIVE` 结构。其他结构通过 membership/relations 提供事实，但不自动进入 DataScope。

### 5.2 OrganizationUnit

目标表核心字段：

```text
organization_unit
- id
- tenant_id
- structure_id
- parent_id
- unit_type
- code
- name
- status
- effective_from/to
- structure_version_from/to
```

`OrganizationUnit` 使用统一实体和统一 CRUD/Change Plan。`Department`、`BusinessUnit` 等在代码里是 `unitType`，不是独立 JPA 继承树。

### 5.3 类型化 Profile

类型专属字段进入一对一 profile：

```text
organization_unit
├─ legal_entity_profile
├─ branch_profile
├─ business_unit_profile
├─ project_organization_profile
└─ committee_profile
```

Profile 规则：

- 主键同时是 `unit_id`；
- tenant 与 unit 一致；
- 仅允许匹配的 `unit_type`；
- Profile 不能改变主树父子语义；
- 国家、行业、客户字段继续进入扩展表，而不是不断增加 profile 核心字段。

## 6. 规范授权语法

每次权限判断必须能够还原为：

```text
Principal：谁获得权限
Source：为什么获得权限
Scope：权限在哪里生效
Role：获得什么角色模板
Permission：允许执行什么动作
DataScope：允许访问哪些对象
Context：这次以什么 tenant/unit/assignment/delegation 执行
Policy：是否存在条件或 DENY
```

示例：

```text
Principal = USER:100
Source = POSITION_ASSIGNMENT:9001
Scope = UNIT:101
Role = DEPARTMENT_MANAGER
Permission = system:user:view
DataScope = UNIT_AND_CHILD
Context.activeAssignmentId = 9001
Policy = no deny matched
```

核心映射规则：

- `Person` 不是当前 RoleAssignment principal；实际安全主体是 `User`。
- `PositionAssignment` 是 source，不是 scope。
- `OrganizationUnit` 是 UNIT scope，不是 principal。
- `Position` 不是 Role。
- `OrganizationMembership` 是资格/组织事实，不自动产生 permission。
- SELF/CUSTOM(USER) 属于 DataScope，不是 PERSON scope。

## 7. Scope 目标态

```text
PLATFORM
TENANT
UNIT
```

- PLATFORM：SaaS 控制面，tenantId/scopeId 均空；
- TENANT：整个租户，scopeId=tenantId；
- UNIT：租户内 OrganizationUnit，scopeId=unit.id。

PROJECT 只有在项目成为独立资源空间、成员域和生命周期域时才评估独立 scope；普通项目组织继续是 UNIT 或扩展业务域。

从当前 `ORG/DEPT` 到 `UNIT` 必须整线迁移，不能局部兼容。

## 8. 代码、数据库与 API 命名

| 层 | 规则 | 示例 |
|---|---|---|
| Java Entity | 单数 PascalCase | `OrganizationMembership` |
| Java Service | 聚合 + Service | `PositionAssignmentService` |
| DTO | 命令/响应语义 | `CreatePositionAssignmentRequest` |
| 数据库表 | 单数 snake_case | `position_assignment` |
| 外键 | 目标单数 + `_id` | `organization_membership_id` |
| REST 资源 | 复数 kebab-case | `/sys/position-assignments` |
| TypeScript 类型 | PascalCase | `PositionAssignment` |
| 事件 | 过去式事实 | `PositionAssignmentActivated` |
| 权限码 | 领域:资源:动作 | `workforce:assignment:create` |

正式 API 不使用缩写：

```text
/sys/organization-units
/sys/organization-memberships
/sys/positions
/sys/position-assignments
/sys/workforce-relationships
```

内部 Java 变量可以使用 `unitId`，但公开 DTO 禁止混用 `orgId/deptId/institutionId` 指向同一对象。

## 9. 扩展方式

扩展以稳定核心 ID 为锚点：

```text
Country extension -> workforceRelationshipId / assignmentId
Industry extension -> positionId / assignmentId / unitId
Customer extension -> core ID + extension policy/version
```

扩展不得：

- 创建另一套 Person/User/OrganizationUnit/Role 真相源；
- 向核心 DTO 塞永久无结构 properties；
- 在核心 enum 中加入单一客户类型；
- 直接向 User 写权限；
- 把扩展对象冒充 Scope。

## 10. 禁止的模型

```text
Employee extends User
Department extends OrganizationUnit JPA inheritance
Position extends Role
UserDepartment 同时承载成员、岗位和权限
Institution 与 OrganizationUnit 建立第二棵平行组织树
BusinessObject(type, properties_json) 作为所有领域实体
scopeType = PERSON / POSITION
```

## 11. 迁移命名映射

| 当前对象 | 目标对象 | 策略 |
|---|---|---|
| `user` | `User` + 可选 Person | 保留账号语义，回填 person |
| `tenant_user` | `TenantMembership` | 可先保留表名，代码语义收敛 |
| `organization_unit` ORG/DEPT | `OrganizationUnit` 具体 unitType | 阻断式类型映射 |
| `user_unit` | `OrganizationMembership` | 主记录转 ADMINISTRATIVE，其他人工确认 |
| 无岗位模型 | `Position` | 不从 user_unit 猜测岗位 |
| 无任职模型 | `PositionAssignment` | 只从权威数据建立 |
| ORG/DEPT scope | UNIT scope | 单独整线迁移 |
| 无授权来源 | `RoleAssignmentSource` | 人工/迁移来源显式回填 |

## 12. 完成定义

- Java、数据库、API、TypeScript 和文档使用同一规范词汇。
- “机构”在需求进入设计时被解析为 LegalEntity、Branch 或 OrganizationUnit，不产生模糊 Institution 核心实体。
- Department/BusinessUnit 等使用统一 OrganizationUnit，不复制授权解析。
- 类型专属字段通过 profile/extension 表承载，核心 unit 表保持稳定。
- 任意授权均可按 Principal/Source/Scope/Role/Permission/DataScope/Context/Policy 解释。
- 源码扫描不存在 `Employee extends User`、Position=Role、Person/Position scope 或客户专属核心分支。

