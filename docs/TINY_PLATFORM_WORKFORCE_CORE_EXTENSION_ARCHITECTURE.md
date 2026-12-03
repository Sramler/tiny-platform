# Tiny Platform 人员核心模型与扩展架构

> 状态：目标态最高层架构契约  
> 日期：2026-08-27  
> 目标：核心模型稳定表达身份、人员关系、组织归属、任职与权限；国家、行业和客户差异可扩展，且不得迫使核心表或授权主链反复打补丁。

对象、代码、数据库和 API 的规范英文名称以 `TINY_PLATFORM_WORKFORCE_CANONICAL_DOMAIN_MODEL.md` 为唯一来源；本文件负责核心与扩展的架构边界，不重复发明领域词汇。

## 1. 架构原则

1. 核心只保存跨国家、行业和客户长期稳定的业务事实。
2. 扩展保存地区法规、行业制度、客户流程和非通用属性。
3. 扩展可以提供事实、规则、校验、UI 和事件消费者，但不能成为第二套身份或授权真相源。
4. 所有运行时权限最终仍物化或裁决为核心 `role_assignment + permission + data scope + policy`。
5. 扩展之间默认隔离，通过稳定核心 ID 和公开事件协作，不直接关联彼此私表。
6. 核心升级不得要求理解每个扩展；扩展升级不得修改核心表或覆盖核心服务。
7. 禁止用无结构 JSON、客户字段列和代码条件分支伪装扩展架构。

## 2. 五类稳定核心事实

### 2.1 身份 Identity

```text
person
user
user_identity
tenant_user
```

只回答：自然人是谁、用哪个安全主体登录、是否能进入某租户。

### 2.2 人员关系 Workforce relationship

```text
workforce_relationship
```

只回答：某人与租户内业务主体以何种通用关系、在什么时间内发生联系。

核心只保留稳定枚举：

```text
EMPLOYEE, INTERN, OUTSOURCED, DISPATCHED,
CONSULTANT, PARTNER_STAFF, TEMPORARY, RETIRED_REHIRED
```

国家特有合同类型、税务身份、EOR/PEO 细分等进入扩展。

### 2.3 组织归属 Organization membership

```text
organization_unit
organization_membership
organization_structure_version
```

只回答：组织结构是什么、某人在何时以何种通用成员关系属于哪个节点。

### 2.4 任职 Assignment

```text
position
position_assignment
assignment_reporting_line
```

只回答：某人在何时、以何种通用方式担任哪个岗位，以及通用汇报关系。

### 2.5 权限 Authorization

```text
role
permission
role_assignment
role_assignment_source
role_data_scope
authorization_policy
```

只回答：谁、基于什么来源、在什么作用域、何时拥有何种能力和数据范围。

## 3. 核心字段准入标准

新字段只有同时满足以下条件才允许进入核心表：

1. 至少适用于多个国家和多个行业；
2. 属于该核心聚合的身份或生命周期不变量；
3. 会被核心查询、状态机或安全裁决稳定消费；
4. 不能通过独立扩展表和稳定 ID 自然表达；
5. 有明确数据类型、唯一性、有效期和迁移规则；
6. 不以具体客户、国家、法规或供应商命名。

任一条件不满足，默认进入扩展。

禁止进入核心的典型字段：

```text
social_security_city
china_establishment_type
works_council_code
eor_provider_name
customer_special_grade
tax_residency_detail
```

## 4. 扩展包模型

每个扩展必须声明：

```text
extension_key        全局稳定，例如 workforce.cn.establishment
extension_version    语义版本
extension_type       COUNTRY / INDUSTRY / CUSTOMER / INTEGRATION
owner
core_version_range
capabilities
permissions
event_subscriptions
data_residency
migration_version
status
```

命名规则：

```text
workforce.country.cn.establishment
workforce.country.eu.works-council
workforce.industry.manufacturing.shift-qualification
workforce.industry.retail.store-assignment
workforce.customer.acme.grade-policy
```

客户扩展不能使用匿名 `custom1/custom2` 命名。

## 5. 扩展点

### 5.1 数据扩展

扩展使用独立表，引用核心稳定 ID：

```text
cn_establishment_assignment
- tenant_id
- workforce_relationship_id
- establishment_type
- quota_id
- effective_from/to
```

要求：

- 表名和权限码带扩展命名空间；
- 必须有 tenant_id，除非扩展事实明确是全局且不产生权限；
- 外键或服务门禁验证 tenant 一致性；
- 有效期采用 `[from,to)`；
- 不反向要求核心实体依赖扩展实体。

核心表只引用自身或更基础核心，不保存 `extension_record_id`。

### 5.2 校验扩展

稳定 SPI：

```text
WorkforceRelationshipValidator
OrganizationMembershipValidator
PositionAssignmentValidator
OrganizationChangeImpactContributor
PositionChangeImpactContributor
AuthorizationPolicyContributor
BusinessRecordImpactContributor
BusinessResponsibilityTransferHandler
WorkflowTaskTransferHandler
```

校验器只能增加约束或返回结构化建议，不能绕过核心 MUST 约束。执行顺序固定：

```text
核心安全与租户约束
-> 国家扩展
-> 行业扩展
-> 客户扩展
-> 最终 deny/allow 裁决
```

扩展失败默认 fail closed；纯展示扩展可配置降级。

### 5.3 策略事实扩展

扩展可以向统一策略引擎提供事实：

```text
subject.country
subject.establishmentType
subject.workerCategory
assignment.location
qualification.valid
worksCouncil.member
```

扩展不得直接向 `SecurityContext` 注入权限字符串，也不得修改 JWT authorities。授权结果必须回到统一 policy/role assignment 链。

### 5.4 UI 扩展

扩展 UI 使用登记式 slot：

```text
person.detail.tabs
workforce.relationship.sections
organization.unit.sections
position.assignment.sections
change-plan.impact-panels
```

UI 扩展必须：

- 独立路由和 API 权限；
- 通过核心 ID 获取上下文；
- 不覆盖核心表单字段语义；
- 扩展不可用时核心页面仍可工作；
- 后端始终重新校验，不信任 UI 隐藏。

### 5.5 工作流扩展

扩展可以提供审批策略和候选解析，但不得直接修改核心状态。工作流完成后调用正式命令：

```text
activate relationship
activate assignment
commit organization change
publish policy
```

工作流变量保存核心 ID、扩展版本和策略版本，禁止只保存名称。

## 6. 能力声明与租户启用

扩展必须先安装，再按 tenant 启用：

```text
workforce_extension_installation
- extension_key
- installed_version
- status

tenant_workforce_capability
- tenant_id
- capability_key
- extension_key
- config_version
- status
```

示例能力：

```text
workforce.establishment
workforce.global-mobility
workforce.works-council
workforce.financial-allocation
workforce.location-assignment
workforce.qualification-gating
```

核心服务不得根据客户名称判断能力；只能读取 capability registry。

## 7. API 契约

核心 API 只返回核心 DTO。扩展数据通过命名空间端点读取：

```text
/sys/workforce/extensions/{extensionKey}/persons/{personId}
/sys/workforce/extensions/{extensionKey}/relationships/{relationshipId}
/sys/workforce/extensions/{extensionKey}/assignments/{assignmentId}
```

禁止核心 DTO 持续增加：

```json
{
  "extensions": {
    "arbitrary": "unvalidated payload"
  }
}
```

如果聚合读取确有性能需求，只允许通过受控扩展摘要协议：

```text
extensionKey
schemaVersion
summary
etag
```

摘要不可作为核心授权真相源。

## 8. 事件契约

核心发布版本化事实事件：

```text
PersonLinkedToUser
TenantMembershipChanged
WorkforceRelationshipChanged
OrganizationMembershipChanged
PositionAssignmentChanged
OrganizationStructureCommitted
PositionAbolished
RoleAssignmentSourceChanged
```

统一事件信封：

```text
eventId
eventType
schemaVersion
aggregateType
aggregateId
aggregateVersion
tenantId nullable
occurredAt
correlationId
causationId
payload
```

约束：

- 通过事务 Outbox 发布；
- 消费者幂等；
- 事件 schema 向后兼容，删除/改义使用新版本；
- 事件只携带完成消费所需的最小 PII；
- 扩展不能发布与核心同名事件冒充核心事实；
- 扩展故障不得回滚已提交核心事务，通过重试、死信和对账恢复。

## 9. 扩展与授权

扩展影响权限只有三条合法路径：

```text
扩展事实 -> AuthorizationPolicyContributor -> DENY/条件 ALLOW
扩展审批 -> role_assignment_source
扩展资格 -> position/assignment 激活校验
```

禁止：

- 直接写 `role_permission`；
- 绕过 RoleAssignmentSyncService 写授权；
- 在 JWT 中添加未受统一版本管理的权限 claims；
- 在业务 SQL 中根据扩展字段硬编码租户权限；
- 扩展停用后遗留无法追踪的角色。

扩展停用前必须 dry-run：

```text
active relationships
active assignments
role sources
DENY policies
pending workflows
unmigrated extension data
```

存在安全影响时阻断停用。

## 10. 迁移与版本兼容

每个扩展独立维护 migration namespace，不修改已执行核心 changeset。升级流程：

```text
compatibility precheck
-> extension schema expand
-> backfill
-> switch extension readers/writers
-> residual verification
-> contract
```

核心升级提供 `core_version_range` 检查。不兼容扩展必须在应用启动前阻断，不能启动后才在请求中失败。

## 11. 国家、行业和客户示例

### 中国编制扩展

```text
workforce.country.cn.establishment
```

承载编制类型、额度和调剂；通过 assignment validator 校验占编，不修改 position 核心字段语义。

### 全球派驻扩展

```text
workforce.country.global-mobility
```

承载 home/host entity、司法辖区、工作许可和派驻政策；通过 policy contributor 限制地域数据和权限。

### 制造资质扩展

```text
workforce.industry.manufacturing.qualification
```

承载设备、工种和证书；资格到期使相关 assignment 或权限失效。

### 客户职级扩展

```text
workforce.customer.{customerKey}.grade
```

承载客户特有职级和晋升流程；不得新增 `customer_grade` 核心列，也不得直接生成权限码。

## 12. 反模式

以下做法一律视为补丁式设计：

```text
organization_unit 增加 customer_xxx 字段
position 增加 country_specific_type 字段
user_unit 增加外包/实习/借调字段
核心 Service 中 if tenantCode == ...
核心 Controller 中 if country == ...
扩展直接修改 SecurityContext authorities
用 Map<String,Object> 作为永久扩展数据库模型
用配置字符串拼 SQL/DataScope
扩展直接引用另一个扩展私表
```

## 13. 架构门禁

新增扩展必须通过：

1. 核心字段准入审查；
2. extension manifest/schema/version 校验；
3. tenant capability 声明；
4. 租户隔离与 PII 权限测试；
5. 核心 SPI 契约测试；
6. 事件幂等与重放测试；
7. 扩展安装、升级、禁用和卸载 dry-run；
8. 授权解释能够显示扩展事实和最终裁决，但不泄露敏感字段；
9. 源码扫描确认没有客户名、国家特判和扩展私表跨模块引用；
10. 移除扩展后核心身份、关系、组织、任职和授权主链仍可运行。

## 14. 完成定义

- 核心五类事实的表、API、状态机和事件契约稳定。
- 至少用一个国家扩展、一个行业扩展和一个客户扩展验证机制，而不是只写抽象 SPI。
- 扩展可以安装、启用、升级、停用和卸载，且全过程可预检、可审计、可对账。
- 扩展只能通过正式来源和策略影响授权，不能形成第二真相源。
- 核心表不存在国家、行业、客户专属字段。
- 新差异需求可通过扩展完成，无需修改核心聚合和授权解析主链。
