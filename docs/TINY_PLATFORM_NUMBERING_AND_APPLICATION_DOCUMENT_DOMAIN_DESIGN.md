# Tiny Platform 编号中心与应用单据领域设计

状态：DOC-01/02/03 核心已落地；规则设计、审计查询、流水查询与导出、集群预占过期调度及宿主授权载体均已实现，真实生产环境证据仍按生产验收门禁提供。

## 1. 决策

模块命名固定为 `tiny-numbering`。这里的能力面向订单号、合同号、工单号、
凭证号等业务编号，不代表 Word/PDF 文件，也不拥有完整业务单据聚合。
`tiny-document` 名称保留给未来应用单据领域，后者通过 `NumberingFacade`
申请编号。

领域固定分为三层：

```text
Sequence Core -> Document Number -> Application Document
```

- `Sequence Core` 只负责序号原子分配、周期、分区、幂等和上限。
- `Document Number` 负责规则、渲染、账簿、编号生命周期与审计。
- `Application Document` 负责业务对象、单据类型、交易类型、动作、状态机、审批和业务流。
- 已签发序号只增不退；释放、过期和作废不进入回收池。
- 普通业务号允许断号；监管连续号必须使用独立账簿。
- 业务技术主键与单据编号分离。

## 2. 部署和使用矩阵

| 模式 | 依赖 | 生命周期所有者 | 数据库 | 适用场景 |
| --- | --- | --- | --- | --- |
| 直接模块 | api/core，可选 jdbc | 宿主应用 | 宿主库 | 自定义装配、非 Boot 宿主 |
| Embedded Starter | spring-boot-starter | 宿主应用 | 宿主库 | 插件化单体、All-in-One |
| 独立 gRPC | client + server | 独立服务 | 独立或共享专库 | 多应用共享、独立扩缩容 |

三种模式共享 `NumberingFacade` 语义，但不允许同一序列作用域由两套
彼此独立的数据库同时发号。部署切换必须保证单写权威。

## 3. 分布式一致性

流水唯一域：

```text
tenant_id + namespace + sequence_key + period_key + partition_key
```

当前 MySQL 实现使用：

1. 幂等分配记录查询；
2. 唯一键保护的流水行初始化；
3. `SELECT ... FOR UPDATE` 锁定流水行；
4. 原子更新当前值；
5. 在同一事务写入序号分配事实。

多节点可以共享数据库并并发发号。节点宕机可能造成断号，但不会造成序号
复用。Redis 不作为唯一性权威。

## 4. gRPC 架构决策

远程模式使用 Spring Boot 4.1 官方 Spring gRPC 支持：

- proto3 契约；
- `spring-boot-starter-grpc-server`；
- `spring-boot-starter-grpc-client`；
- 逻辑 channel `tiny-numbering`；
- blocking stub 适配同步领域门面；
- 后续流式/批量场景另设 RPC，不把单号接口改成流式语义。

客户端不发送可信 `tenantId`。服务端从 OAuth2 JWT 的 `tenant_id` claim
解析租户，并在数据库所有查询和唯一约束中携带租户维度。生产要求 TLS/mTLS、
服务身份、超时、重试预算和幂等 requestId。客户端只可对明确的瞬时错误重试。

## 5. 目标领域模型

### 5.1 应用单据

```text
BusinessObjectDefinition
  -> DocumentTypeDefinition
    -> TransactionTypeDefinition
      -> ApplicationDocument
```

标准动作：`CREATE/SAVE/SUBMIT/WITHDRAW/APPROVE/REJECT/POST/UNPOST/VOID/COPY/PUSH/PULL/CONVERT`。

编号生成时点：`ON_FIRST_SAVE/ON_SUBMIT/ON_APPROVE/ON_POST/ON_EXTERNAL_SYNC`。

### 5.2 编号策略

`NumberFormatVersion` 与 `DocumentNumberPolicyVersion` 分离：格式决定“长什么样”，
策略决定“哪类单据、哪个交易类型、哪个组织账簿、何时生成”。发布版本不可变。

### 5.3 编号生命周期

```text
RESERVED -> BOUND -> VOIDED
    |          
    +-> RELEASED
    +-> EXPIRED
```

所有终态号码都不可复用。重新编号通过 `旧号 VOIDED + 新号 BOUND + replacement`
关联表达，禁止原地覆盖。

### 5.4 规则定义模型

规则管理页不应直接编辑一个不可解释的 `pattern` 字符串。可扩展模型拆为：

```text
NumberingRule
  -> NumberingRuleVersion
       -> ordered NumberingElement[]
       -> SequencePolicy
       -> ManualNumberPolicy
       -> ValidationPolicy
```

`NumberingRule` 是稳定身份，包含租户、规则编码、名称、业务用途和启停状态。
`NumberingRuleVersion` 是可发布的不可变快照，包含编码方式、元素、流水策略、
时区、长度限制和生效时间。已发布版本不就地修改，变更时复制为新草稿。

规则预览必须同时返回：

- 样例编码，例如 `SO-20260828-SH-000001`；
- 每个元素的输入值、格式化值和输出区间；
- 最小/最大可能长度、超长风险和缺失变量；
- 测试时间、时区、流水值和模拟上下文；
- 流水唯一域和重置周期。

### 5.5 编码方式

| 方式 | 含义 | 修改策略 |
| --- | --- | --- |
| `AUTO` | 平台按规则生成 | `IMMUTABLE`、`EDITABLE_BEFORE_SUBMIT` 或 `REGENERATE_ONLY` |
| `MANUAL` | 用户输入，平台验证并登记 | 可按业务状态限制修改，修改后仍须保留旧号历史 |
| `AUTO_OR_MANUAL` | 默认自动，授权用户可手工改号 | 必须单独授权、说明理由并记录原号/新号 |

“自动编号可修改”不应是简单布尔值。建议使用 `NumberMutationPolicy`，至少表达
允许的业务阶段、所需权限、是否必填理由、是否重新校验唯一性和是否采用
`VOID + REPLACE` 语义。已绑定号码默认不允许直接改字符串。

手工编号仍必须进入 `document_number_allocation` 账簿，其 `source_type=MANUAL`，
执行租户级唯一性、字符集、长度、正则、保留前缀和敏感词校验；不得绕过编号中心
直接写入业务表。

### 5.6 编号元素

| 元素类型 | 内容 / 取值 | 关键配置 |
| --- | --- | --- |
| `CONSTANT` | 固定文本 | 内容、字符集、大小写 |
| `DATE_TIME` | 业务时间或系统时间 | 时间源、format、timezone |
| `ATTRIBUTE` | 单据/组织/租户等白名单属性 | 属性定义 ID、缺失策略、值映射 |
| `SEQUENCE` | 数字流水 | 初始值、步长、上限、长度、重置和分区依据 |
| `CHAR_SEQUENCE` | 字符流水，例如 `A..Z/AA..ZZ` | 字符集、进位规则、初始值、长度和耗尽策略 |
| `EXPRESSION` | 受限表达式的派生值 | 白名单函数、输入属性、超时/长度上限 |
| `CHECK_DIGIT` | 校验位 | 算法及参与计算的元素范围 |

每个元素建议保存：`elementId/order/type/sourceRef/literal/expression/format/length`、
`separatorBefore/separatorAfter`、`missingValuePolicy`、`defaultValue`、`paddingDirection`、
`paddingChar`、`overflowPolicy`、`casePolicy` 与 `includedInSequencePartition`。

高级设置必须受元素类型约束：

- `SEQUENCE` 超出宽度默认 `REJECT`，禁止截掉高位，否则会破坏唯一性；
- `ATTRIBUTE/EXPRESSION` 可配 `REJECT/TRUNCATE_LEFT/TRUNCATE_RIGHT/HASH_SUFFIX`；
- 补位支持 `LEFT/RIGHT/NONE`，补位符必须是单个允许字符；
- 分隔符是显式元数据，不应偷藏在属性值或公式中；
- 公式不允许反射、IO、网络、随机数或任意脚本，发布时必须编译和沙箱校验。

数字流水和字符流水都必须映射到单调增的内部整数序列。`CHAR_SEQUENCE` 只是
显示编码器，例如内部值 `27` 显示为 `AA`，不另造一套分布式计数器。

### 5.7 流水依据与账簿

“流水依据”决定哪些业务属性共享同一个计数器，例如全租户、组织、单据类型、
交易类型、财务账簿或它们的组合。发布时将其编译为稳定的 `partitionKey`，不允许
使用 label 等可变展示值。

“查看流水号”应是账簿查询，不是可随意修改的计数器页面。查询维度至少包含：

- 规则及发布版本、周期、分区、当前值、下一理论值和上限；
- 已分配数、已绑定数、预留数、释放/过期/作废数与断号数；
- 最近分配时间、容量水位和即将耗尽预警；
- 从流水值下钻到分配记录、业务对象和状态历史。

禁止普通管理员直接“调小当前值”。数据迁移需要调高起始值时，应使用独立的
`ADVANCE_SEQUENCE` 治理命令，只允许单调增、双人审批、说明理由并写入审计。

### 5.8 断码、补码与人工/系统干预

“断码”是流水值已分配，但号码因释放、过期、作废、事务回滚或故障而未形成
有效业务单据。普通业务号默认允许断码，但必须可解释。

`GapPolicy` 建议支持：

| 策略 | 语义 | 适用场景 |
| --- | --- | --- |
| `ALLOW_WITH_AUDIT` | 允许断码，保留原因 | 默认业务单号 |
| `DETECT_AND_ALERT` | 允许断码并生成告警/待办 | 需要日终对账的单号 |
| `REGULATED_LEDGER` | 使用独立连续账簿 | 凭证、发票等监管号 |

“补码”不是将缺失序号放回普通取号池。如法规或迁移必须填补，应使用
`GapResolution` 流程：断码检测 -> 证据核验 -> 双人审批 -> 创建“补码凭证/占位事实”
或受控补发 -> 关闭差异。补码记录必须关联原流水值，不得改小 `sequence_state.current_value`。

干预来源分为：

- `SYSTEM`：超时过期、发布切换、耗尽拒绝、断码扫描、系统补偿；
- `MANUAL`：管理员释放、作废、换号、推进流水、确认或补齐断码；
- `BUSINESS`：由单据撤回、删除、冲销等业务动作触发。

人工干预必须有独立权限、理由和审计；高风险操作应支持双人复核。系统干预必须
记录 `jobId/nodeId/triggerType`，不得伪装成人工操作。

### 5.9 无流水号与重复策略

规则可不包含 `SEQUENCE/CHAR_SEQUENCE`，例如外部编码、人工编码或属性组合编码。
但“无流水”不等于“无唯一性”：自动规则若不含流水且不能证明输入属性组合
稳定唯一，发布时应拒绝或明确降级为非唯一展示码。

`DuplicatePolicy` 建议支持：

| 策略 | 行为 | 约束 |
| --- | --- | --- |
| `REJECT` | 验重后拒绝重复 | 正式业务编号默认值 |
| `RETRY_GENERATION` | 发生唯一键冲突时重新生成 | 仅随机/散列元素；必须有有界重试 |
| `RETURN_EXISTING` | 同一幂等请求返回原编码 | 仅 requestId + fingerprint 完全相同 |
| `ALLOW_WITHIN_SCOPE` | 在显式范围内允许重复 | 仅非唯一展示码/分组码，不得作业务键 |

编码验重的作用域必须显式配置：`TENANT/RULE/BUSINESS_TYPE/PARTITION/EXTERNAL_SYSTEM`。
真正的唯一性必须由数据库唯一约束最终裁决，不能只依赖生成前 `SELECT`。

“不验重”只允许用于明确标记 `identifier=false` 的展示码、分组码或历史外部值；
对作为查找键、引用键或对外交换键的正式单据号，不允许关闭验重。

### 5.10 编辑联动策略

业务属性被编号元素引用后，编辑属性是否修改编码由 `NumberSynchronizationPolicy` 控制：

| 策略 | 行为 |
| --- | --- |
| `SNAPSHOT_ON_GENERATE` | 不联动；编码保留生成时属性快照，推荐默认 |
| `SYNC_WHILE_DRAFT` | 仅业务对象处于草稿且未对外引用时联动换号 |
| `EXPLICIT_REGENERATE` | 属性变更只标记“编码已过期”，由用户显式重新编号 |
| `NEVER_SYNC` | 永不联动，适用已提交、已审批、已过账或对外发布的单据 |

所谓“联动”也不是原地修改已分配号码，而是原子执行 `REPLACE`：旧号进入
`VOIDED`，新号进入 `BOUND`，两者通过 replacement 关系连接。联动必须做防抖/事务后触发，
禁止用户每输入一个字符就消耗一个流水号。

### 5.11 退号、作废与编码日志

需要“退号”能力，但对外业务术语建议拆成：

| 操作 | 适用状态 | 结果 | 是否复用号码 |
| --- | --- | --- | --- |
| `RELEASE` 释放预留号 | `RESERVED` | `RELEASED` | 否 |
| `EXPIRE` 预留超时 | `RESERVED` | `EXPIRED` | 否 |
| `VOID` 作废已绑定号 | `BOUND` | `VOIDED` | 否 |
| `REPLACE` 换号 | `BOUND` | 旧号 `VOIDED`，新号 `BOUND` | 否 |

“退号查询”应是对上述终态事实的可审计查询，支持按规则、号码、业务类型/业务 ID、
操作类型、操作人、时间、理由、原号/新号查询。它不等于删除分配记录。

编码日志分为三类：

1. `Allocation Ledger`：每次取得的流水值和最终号码，包括幂等 requestId、规则版本和分区；
2. `Lifecycle History`：预留、绑定、释放、过期、作废、换号状态迁移；
3. `Administration Audit`：规则草稿、预览、发布、退役、流水推进和权限拒绝。

日志至少记录：

- 生成的编码、内部流水值、规则编码/版本、周期和分区；
- `tenantId/operatorId/clientId/requestId/correlationId/sourceIp`；
- 调用入口 `entryPoint`，如 Java API、REST、gRPC、定时任务、业务事件、数据迁移；
- 调用方应用/模块、业务类型/业务 ID、干预来源、操作原因和结果码；
- 请求时间、生成时间、绑定时间、耗时、节点 ID；
- 元素输入快照的脱敏摘要、操作前后快照摘要与错误分类。

日志只追加，不提供普通更新/删除 API。敏感属性原值默认不进日志，通过摘要支持追溯。

### 5.12 建议的查询和命令面

```text
GET  /sys/numbering/rules/{ruleCode}/versions/{version}/elements
GET  /sys/numbering/sequences
GET  /sys/numbering/sequences/{sequenceStateId}/allocations
GET  /sys/numbering/numbers
GET  /sys/numbering/numbers/{allocationId}/history
GET  /sys/numbering/returns
POST /sys/numbering/numbers/{allocationId}/release
POST /sys/numbering/numbers/{allocationId}/void
POST /sys/numbering/numbers/{allocationId}/replace
```

查询权限与操作权限分离：`numbering:rule:read`、`numbering:sequence:read`、
`numbering:allocation:read`、`numbering:number:release`、`numbering:number:void`、
`numbering:number:replace`、`numbering:audit:read`。所有查询由服务端强制租户过滤，
禁止从查询参数信任 `tenantId`。

## 6. 模块边界

```text
tiny-numbering-api                 稳定 Java 门面和 DTO
tiny-numbering-core                领域服务、规则渲染、端口
tiny-numbering-jdbc                MySQL/JDBC 适配器和参考 schema
tiny-numbering-spring-boot-starter Embedded 自动装配
tiny-numbering-grpc-contract       protobuf 和生成 stub
tiny-numbering-grpc-server         gRPC 入站适配器
tiny-numbering-client              gRPC 出站适配器和客户端自动装配
tiny-numbering-web                 控制面 REST 适配器
tiny-numbering-server              独立部署应用
```

禁止业务插件直接调用 `SequenceAllocator` 生成正式单据号；正式单据号只能通过
`NumberingFacade`。

## 7. 实施任务

### DOC-01（本次已落地）基础切片

- Maven 模块和依赖方向；
- 受控模板渲染；
- JDBC 分布式序号；
- 幂等绑定；
- Embedded Starter；
- Spring gRPC 契约、服务端、客户端；
- 独立应用和数据库基线。

### DOC-02（部分落地）规则版本与控制面

- 已拆分 rule 与 immutable rule_version，运行时只读取当前 `PUBLISHED` 版本；
- 已实现新增草稿、受控模板校验/预览、乐观锁即时发布和旧版本退役；
- 已实现草稿乐观锁编辑、草稿删除、即时发布、数据库租约驱动的定时发布和手工退役；
- 已实现 `/sys/numbering/rules` 草稿、预览和发布 Controller；
- 宿主 Liquibase 217 已落地 `numbering:rule:create/preview/publish` 的 permission、api_endpoint 与 requirement 闭包，并派生至现有租户；
- 已实现独立 `@tiny-platform/numbering-ui` 前端模块，通过稳定页面 key 接入组合根，并闭合 menu/ui_action/API 权限载体；
- 已实现发布冲突检测、基础规则沙箱、管理操作审计存储及前端规则变更日志查询；
- 已实现结构化元素/策略 API 模型、元素设计器和受控编译器，支持常量、时间、属性、数字流水、字符流水及通用标识；
- 已通过 Liquibase 218 落地策略快照与有序元素源定义，Java 直接模块和 Embedded Starter 可调用 `saveStructuredDraft`；
- 已开放 `POST /sys/numbering/rules/structured-drafts`，Liquibase 219 同步落地平台模板、存量租户 API endpoint 与 `numbering:rule:create` requirement；
- 已开放 `GET /sys/numbering/rules/{ruleCode}/versions/{version}/structured`，按租户返回策略、编译 pattern、锁版本和有序元素；
- Liquibase 220 已落地 `numbering:rule:read`、租户管理员绑定和 GET endpoint/requirement 闭包；
- 已开放 `PUT /sys/numbering/rules/{ruleCode}/versions/{version}/structured`；只允许 `DRAFT`，使用独立 `version_lock` 乐观锁，pattern、策略和元素在同一事务原子更新；
- Liquibase 221/222 已落地版本级编辑锁与 `numbering:rule:update` PUT 载体闭包；前端元素设计器、提交前领域校验及核心规则测试已实现；
- 已实现租户内规则列表、版本列表和“历史版本复制为新草稿”；Liquibase 223/224 已闭合三条新路由载体。
- 已实现详细预览：返回最终编码、编译 pattern、时间/时区、样例流水、缺失属性及逐元素输出区间；Liquibase 225 已闭合详细预览载体。
- 已通过宿主 `NumberingAttributeResolver` 接入可信的租户编码、用户编码、主部门编码和上溯主组织编码；调用方同名变量不能覆盖可信值。公司和业务单元在对应主数据模型落地前保持禁用；
- 已实现人工编号登记、编号流水及状态历史查询、退号/作废/换号；高风险权限不默认绑定内置角色。
- 编码日志已记录 requestId、调用入口、操作主体、关联 ID、执行节点及生成/绑定/终态时间，并提供单次最多 10,000 条的租户内 CSV 导出。
- 已实现 `REUSE_RELEASED` 安全补码：仅复用从未绑定业务的 `RELEASED/EXPIRED`，多节点以行锁跳过已抢占记录，`VOIDED` 永不复用。
- 发布前已重新编译结构化源定义并与已存 pattern 比对，发现漂移则拒绝发布。

### DOC-03（部分落地）编号生命周期

- 已实现 generate-and-bind/reserve/bind/release/expire/void/replace；
- 已实现 allocation history，状态变更与历史写入使用同一 JDBC 事务；
- 已实现显式 tenantId、有限批次过期执行、到期租户自动发现、数据库租约、`SKIP LOCKED` 多节点抢占、失败回写和 Spring 定时触发；独立服务与 All-in-One 均启用调度，Embedded Starter 宿主须启用 Spring Scheduling；
- 已实现旧号作废、新号绑定和 replacement 关系的原子事务编排；
- 号码解释接口；
- 状态并发和审计测试。

### DOC-04 应用单据领域

- 业务对象、单据类型、交易类型；
- 单据聚合、动作和状态机；
- 编号时点；
- 采购或报销试点插件。

### DOC-05 平台模板和 SaaS 治理

- 已建立 `tenant_id IS NULL` 平台编号模板及规范化租户唯一键；
- 已提供缺失规则的事务化派生，复制规则、当前发布版本与元素，不覆盖租户现有规则；
- 已提供模板升级 diff，区分缺失、租户已修改和租户新增；
- 已建立 FREE/STANDARD/ENTERPRISE 套餐、租户订阅、规则数与月调用量配额快照；
- 已落地治理查询/派生接口、权限载体及前端治理面板；规则创建与号码分配均已接入事务内硬门禁；
- 已建立按 UTC 月份归集的 `numbering_monthly_usage` 使用量账本，幂等重放不重复计量，并以行锁保证多节点并发下的配额原子判定与递增。

### DOC-06 业务流和外部标识

- 已建立 `NumberingBusinessFlowFacade`，直接模块和 Embedded Starter 均可使用；
- 已支持 PUSH/PULL/WRITE_BACK 与 SPLIT/MERGE/REVERSE/REPLACE 有向业务关系；
- 已支持外部系统、外部类型、外部编号到内部业务聚合的租户内唯一映射及双向查询索引；
- 写入按 `tenant_id + request_id` 幂等，关系、映射与 Outbox 事件在同一事务提交；
- 已建立可租约投递的 `numbering_outbox_event`，支持多节点 `SKIP LOCKED` 抢占、30 秒租约、指数退避、最大重试和 `DEAD` 死信终态；
- 宿主提供 `NumberingOutboxPublisher` 即自动启用投递 Worker；没有发布器时只可靠落库，不静默丢弃；
- 已开放四条 Web API 和四个认证 gRPC 方法，读写权限分别为 `numbering:flow:read/write`；Liquibase 241 已闭合 Controller、API endpoint、requirement 和租户管理员授权载体。

### DOC-07 监管账簿

- 已建立独立监管账簿和治理申请表，监管入口只允许过账时 `generateAndBind`，不提供预占和号段缓存；
- 已实现作废与红冲申请、账簿行锁、申请人与审批人不可相同的四眼原则；
- 审批执行、原号码作废/换号、新红冲账簿行及 `reversal_of_id` 关系在同一事务提交；
- 已记录申请人、审批人、原因、请求时间、决定时间及结果账簿行，宿主与独立部署迁移均已落地；
- 已开放过账、申请、审批、拒绝和账簿查询的 Web/gRPC 契约；权限拆分为 read/post/request/approve，approve 不默认授予租户管理员；
- 已建立租户级序列化 SHA-256 前后哈希链，多节点追加前锁定链头；数据库触发器禁止更新和删除审计行；
- 审计源表永久只追加，归档采用“复制到 WORM 对象存储并记录批次范围、首尾哈希和对象校验和”的策略，不能通过修改或删除在线审计行伪造归档。

### DOC-08 生产门禁

- 真实 MySQL Liquibase 启动已在宿主嵌入模式持续验证；
- 已提供两个独立 gRPC 节点、共享 MySQL、真实 OAuth2 JWT 的 opt-in 门禁，覆盖匿名拒绝、跨节点幂等、并发唯一性和租户隔离；
- TLS 为默认模式，production-evidence 模式禁止 plaintext，并要求 mTLS 证书链和轮换演练证据；
- 每次请求使用 30 秒 deadline，门禁可配置操作数、P95 上限和最低吞吐；默认预生产基线为 1000 次、P95 500ms、20 ops/s；
- 已暴露 Outbox 积压/死信、过期租约、监管待审批和监管审计租户 Prometheus 指标，并定义告警基线；
- 已提供 `verify-production-readiness.sh preprod|production-evidence`，生产证据模式强制检查节点故障接管、mTLS、告警路由和备份恢复证据；
- 当前工作区缺少两个真实 gRPC 地址、两枚租户 JWT、生产证书和灾备证据，因此生产环境演练尚不能标记通过。

## 8. 完成标准

代码编译和单测只证明模块骨架成立。任何 DDL 交付只有在真实 MySQL 上完成
SpringLiquibase 启动后才算数据库验证通过；任何“分布式可用”结论只有在至少
双节点、共享数据库、真实 gRPC 链路并发测试后才成立。

当前验证记录：2026-08-27 已在本机 MySQL 临时库直接执行参考 schema，7 张表
创建成功；并验证同一业务键可同时保留 `VOIDED` 旧号和唯一 `BOUND` 新号。
2026-08-29 又通过 `tiny-oauth-server` 真实 Spring Boot 4.1.1 + SpringLiquibase + MySQL 启动，
并通过 Controller/API endpoint 真实库载体漂移门禁。双节点认证 gRPC、节点故障接管、
mTLS 轮换及备份恢复的自动化门禁已经落地，但仍需目标环境输入和审计证据才能执行。
