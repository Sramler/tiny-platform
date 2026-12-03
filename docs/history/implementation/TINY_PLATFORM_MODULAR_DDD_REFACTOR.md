# tiny-platform 现代 SaaS 模块化 DDD 重构基线

> 历史记录。命令、路径和验收状态对应原记录时期。

## 1. 决策

### 2026-09-24 当前运行态：旧 OAuth 宿主退役

- `tiny-platform-boot` 是唯一生产启动模块；`tiny-oauth-server` 已移出 Maven reactor、依赖管理与 Boot 运行时依赖树，旧 POM、`OauthServerApplication` 和旧目录均已删除。仍有效的验证脚本迁至 `scripts/platform/`，历史资料迁至 `docs/legacy-oauth-host/`。
- 原宿主生产 Java、`application*.yaml`、Liquibase 资源及测试按上下文迁入 Identity/Access Control、Tenant、Scheduling、Workflow、Audit、Web 等模块与 Boot 组合根；数据库 changeset 路径保持不变。
- 验证：`bash scripts/verify-ddd-module-boundaries.sh`；隔离数据库凭据执行 `mvn -o -pl tiny-platform-boot -am test`；`mvn -o -pl tiny-platform-boot -am package -DskipTests`；运行时依赖树及 Boot JAR 均无旧宿主。独立临时 MySQL `tiny_verify_0924` 的真实 Boot JAR 启动返回 HTTP 200，`DATABASECHANGELOG` 记录 310 条；验证容器和端口已清理。
- 下文的 2026-09-23 切片及 Phase 1/2 记录描述迁移过程，不再代表当前运行态。

### 2026-09-23 组合根示例隔离切片

- Boot 内的 JobHandler loopback 示例实现、资源和测试迁入 `examples/scheduling-handler`；仅显式 Maven profile `scheduling-handler-examples` 将其装入 Boot。
- 示例只依赖调度 API，不依赖 OAuth 宿主或 Boot；原有运行时启用和生产禁用条件保持不变。
- Boot 保留启动入口、嵌入 UI、运行探针和克隆环境保护四个明确的组合适配器；边界门禁由过时的单文件限制改为精确路径白名单，其他生产源码仍拒绝。
- 本切片不代表 `tiny-oauth-server` 已退役：认证实现、调度宿主适配、配置与历史 Liquibase 仍需继续按上下文迁移，不得直接删掉 Boot 的宿主依赖。
- `tiny-access-control-web` 的生产依赖改为 `tiny-web-api`（异常契约所有者）；OAuth 宿主仅供真实 Controller/API requirement 集成测试使用。Boot 运行时依赖树仍显示 OAuth 宿主为直接依赖，需按剩余所有权切片继续迁移。
- 纯 Worker 路由选择规则 `TaskRouteSelector` 和其测试迁入 Scheduling core；OAuth 宿主保留数据库候选查询与事务计数更新，通过已有公开选择接口调用核心规则。
- 调度 Worker 线程池配置与租户上下文传播测试迁入 Scheduling starter；通过 `tiny-tenant-management` 公开 `TenantContext` 契约获取活动租户，组合时仍由宿主提供链路上下文 `TaskDecorator`。原 Bean 名与调度开关保持不变。
- Workflow 的流程模型状态、校验状态、作用域与业务申请状态四个纯枚举迁入 Workflow core，保持枚举值及 Java 包名不变，以维持现有 JPA 字符串持久化、接口和测试兼容；实体、Repository 与复杂平台服务仍由宿主提供，后续需分别迁移。

### 非空宿主包的后续所有权

- `core/oauth/**` 与 `infrastructure/auth/{user,role}/**`：身份、认证、Session、用户和角色归 Identity & Access；其中 API endpoint requirement、菜单载体及权限决策归 Access Control。原目录名 `auth` 不能代替逐类所有权判断。
- `infrastructure/scheduling/**`：调度用例、执行、Worker 和路由归 Scheduling；需要平台身份、数据范围或租户写守卫的控制面入口，应先形成端口和平台适配，再迁入 Web/运行模块。
- `application/oauth/workflow/**` 与 `infrastructure/workflow/**`：流程模型、业务流程、Camunda 适配归 Workflow；纯状态规则优先迁移，JPA 实体/Repository、平台角色与权限发布需先划清跨上下文端口。
- `core/oauth/tenant/**` 中仍有租户模板及安全上下文适配，属于 Tenant 与 Identity/Access Control 的组合接缝；需按现有 ACL/Port 逐个迁移。
- `infrastructure/export/**`、`core/dict/**`、审计、幂等及菜单等非空包分别归各自能力或平台 Web 适配，不能因为位于 OAuth 宿主就归入认证模块。
- 总 `application*.yaml`、Liquibase master 与部署配置属于 Boot 组合根/迁移入口。已执行 changeset 的路径与校验和是升级契约，迁移前必须验证旧库和新库启动，禁止按源码包清理方式删除。

tiny-platform 采用“模块化单体 + 限界上下文 + 端口/适配器 + 单一运行制品”，不以微服务数量或 Maven 模块数量衡量 DDD 完成度。

- 一级业务模块按限界上下文命名，不按 controller/service/repository 技术层命名。
- 小型上下文优先在一个 Maven 模块内按 `domain/application/infrastructure/adapter` 包分层。
- 只有需要编译期隔离、多实现、可选安装或独立发布时，才拆成多个 Maven 子模块。
- `tiny-platform-boot` 是唯一目标生产启动模块；它只负责装配、运行配置和总迁移入口。
- 旧 `tiny-oauth-server` 兼容入口已在 2026-09-24 迁出实现并删除；现行验证脚本使用 `scripts/platform/`。
- 2026-09-24 边界收敛：`tiny-dict-api` 不再依赖 `tiny-dict-jpa`，实体相关服务接口与 DTO 映射由 `tiny-dict-spring` 承担；`tiny-scheduling-core` 不再依赖 `tiny-scheduling-jpa`，Repository/JDBC/定时监控实现由 `tiny-scheduling-jpa` 承担。Java 包名与 HTTP 契约保持不变。
- 尚未收敛的跨上下文接缝：`tiny-tenant-management-spring` 的租户初始化与模板适配器仍直接使用 Identity/Access Control Repository；`tiny-identity-access-web` 的用户控制器仍直接使用 Workforce/Identity Repository。它们位于外层适配器，不是领域层反向依赖，但会增加上下文耦合；后续按用例先定义只读/命令 Port，再逐个替换，不应一次性删 Repository 依赖。
- `tiny-web` 与 `tiny-numbering-server` 仍是独立示例/服务入口，不属于 `tiny-platform-boot` 的生产入口；是否退出默认 reactor 应按发布用途单独决策，不在本次依赖方向修正中删除。

## 2. 目标上下文地图

| 分类 | 限界上下文/能力 | 所有权 |
| --- | --- | --- |
| 核心 | Identity & Access | 身份、凭证、MFA、Session/JWT、角色与权限赋权 |
| 核心 | Tenant Management | 租户生命周期、成员资格、active scope、模板初始化 |
| 核心 | Access Control | 菜单、UI Action、API Endpoint、权限 requirement 与运行时决策 |
| 核心 | Entitlement | 套餐、Feature、License、租户功能授权与配额 |
| 支撑 | Workforce | 人员、组织、岗位、劳动关系与任职 |
| 支撑 | Dict | 稳定展示映射和可配置业务分类 |
| 支撑 | Numbering | 编号规则、分配、预占、台账与治理 |
| 支撑 | Workflow | 流程定义、业务流程用例与引擎端口 |
| 支撑 | Scheduling | 任务、DAG、运行与调度引擎端口 |
| 支撑 | Audit | 认证、授权与业务审计查询/留痕 |
| 技术 | Idempotent、Export、Web、Observability、Storage | 与具体业务领域解耦的可替换技术能力 |

`Authentication`、`Authorization`、`Tenancy`、`Entitlement`、`Data Scope` 是不同概念，不得重新聚合为无边界的 `auth` 大模块。

## 3. 依赖原则

上下文内部依赖只能朝向领域：

```text
adapter / infrastructure -> application -> domain -> tiny-platform-kernel
starter -> adapter + infrastructure + application
tiny-platform-boot -> starters
```

强制约束：

1. `domain` 不依赖 Spring、JPA、Servlet、Controller 或最终启动模块。
2. `application` 编排用例和事务，只依赖领域及外部端口。
3. JPA、Redis、Quartz、Camunda、HTTP 都是适配器/基础设施实现。
4. 跨上下文只通过公开 API、Port 或事件协作；禁止直接依赖对方 Entity、Repository、内部 Service。
5. `tiny-platform-kernel` 是受控 Shared Kernel，不允许成为 `common/utils` 垃圾桶。
6. `tiny-web-api` 只提供 HTTP 契约；领域层不得依赖它。
7. Starter 只负责条件装配，不承载领域规则。

## 4. 技术基础与运行模块

```text
tiny-platform-kernel             纯 Java Shared Kernel
tiny-web-api                     HTTP 响应等 Web 契约
tiny-web-spring-boot-starter     Spring Web 自动配置
tiny-platform-boot               目标唯一可执行应用
```

Maven artifactId 和目录统一使用连字符，Java package 使用点号。禁止新增 `tiny_web_*`、`tiny-common`、`tiny-base`、`tiny-expand` 等边界不清名称。

## 5. 当前到目标的迁移

| 当前所有者 | 目标所有者 |
| --- | --- |
| `OauthServerApplication`、总配置、总 Liquibase | `tiny-platform-boot` |
| OAuth/JWT/Session/MFA/User Identity | `tiny-identity-access` |
| Role/Permission/Assignment | `tiny-identity-access` |
| Tenant/active scope/bootstrap | `tiny-tenant-management` |
| Menu/UI Action/API Endpoint requirement | `tiny-access-control` |
| 套餐/Feature/配额 | `tiny-entitlement` |
| UserUnit/Organization/Position | `tiny-workforce` |
| Controller | 对应上下文的 `adapter.web` |
| JPA Repository/Entity | 对应上下文的 `infrastructure.jpa` |
| 全局 HTTP 响应/Advice | `tiny-web-api` / `tiny-web-spring-boot-starter` |

现有 `tiny-web` 是历史 All-in-One 示例，包含启动类、认证、JPA 和数据库驱动，不能作为 Shared Kernel 或 Web Base。它先消费新 Web 契约，后续在等价验证后退役。

## 6. 数据与安全边界

- 每张业务表必须明确所属上下文；共享 MySQL 实例不等于共享表所有权。
- 各上下文维护自己的 Liquibase master，`tiny-platform-boot` 只汇总 include。
- 迁移表、实体或 Repository 时不得改变 `tenant_id` 过滤、平台 `tenant_id IS NULL` 语义、权限守卫与审计链。
- 安全、权限和租户迁移必须同时覆盖允许、拒绝和跨租户误用路径。
- 跨上下文同步查询优先使用只读 Port；状态传播和最终一致性优先使用领域事件/Outbox。

## 7. 分阶段实施

### Phase 1：基础边界与兼容 Boot

- 建立 Kernel、Web API、Web Starter 和 Boot。
- 迁移真实 Web 契约与自动配置，不创建只改名字的空壳。
- Boot 暂时委托 `tiny-oauth-server`，保持运行行为不变。
- 增加静态依赖边界门禁和完整本地栈验证。

### Phase 2：Identity & Access / Tenant / Access Control

- 先定义公开契约和 Port，再迁移领域规则。
- JPA、Web、Session/JWT 适配器最后迁移。
- 保持 Session/Bearer、权限快照、token 撤销和 active scope 语义不变。

### Phase 3：Supporting Context 收口

- 按依赖收益调整 Dict、Audit、Workflow、Scheduling、Workforce 的 `domain/application/infrastructure/adapter` 边界。
- 不为了统一目录而机械增加 Maven 模块。

### Phase 4：运行入口切换

- `tiny-platform-boot` 接管 `@SpringBootApplication`、总 Liquibase 和运行配置。
- CI、部署脚本与文档全部切换后，删除旧 `tiny-oauth-server` 启动入口和历史 `tiny-web`。

## 8. 每阶段完成条件

1. Reactor 编译和受影响测试通过。
2. 依赖树没有领域层反向依赖和可选 Starter 传递依赖泄漏。
3. 涉及迁移/seed 时真实 SpringLiquibase 启动通过。
4. 本地 dev-stack 通过，Web Session-only、认证、权限和租户隔离不回退。
5. 文档、规则源、模块清单和实际 POM 同步。
6. 兼容入口必须标明退出条件，不得无限期形成双启动真相源。

## 9. 当前实施状态（2026-09-01）

Phase 1 已落地：

- `tiny-platform-kernel` 已建立纯 Java `DomainEvent` 契约。
- `tiny-web-api` 已从历史 `tiny-web` 接管 `GlobalResponse`、`ResponseCode`、`ResponseUtil`。
- `tiny-web-spring-boot-starter` 已接管 Problem 响应 Advice 和自动配置注册。
- `tiny-platform-boot` 已生成可执行 Boot JAR，并已接管 `@SpringBootApplication`、组件扫描、Entity/Repository 扫描和调度装配；扫描时显式排除旧 `OauthServerApplication`，不再委托旧入口。
- `scripts/verify-ddd-module-boundaries.sh` 已加入 Kernel、命名和 Boot 组成根门禁。

Phase 2 第一垂直切片已落地：

- `tiny-tenant-management` 已接管 `ActiveScope` 与 token/session active-scope 契约。
- `tiny-identity-access` 已接管强制 token 失效状态与认证作用域策略契约。
- `tiny-access-control` 已接管权限载体类型、API requirement fail-closed 决策和平台角色治理稳定码。
- 为避免一次性修改认证/租户全链，第一切片保留原 Java package；物理所有权已经转移，后续通过公开 API package 完成包名迁移。

Phase 2 第二垂直切片已落地：

- `tiny-identity-access` 已定义 `PermissionGrantReader` 出站 Port；权限 SQL 查询由宿主 JDBC Repository 实现，权限快照与 authority 组装不再依赖具体持久化类。
- `tiny-tenant-management` 已定义 `TenantLifecycleReader` 与只读快照；租户生命周期守卫改为依赖 Port，JPA Entity/Repository 被隔离在宿主适配器中。
- `tiny-access-control` 已接管权限与平台角色 selector 的查询契约及 DTO；Controller 与实现仍保持原 API 和 Spring Bean 行为。
- 第二切片继续保留既有公开 package，避免调用方大规模改名；新建 Port 使用对应限界上下文的 canonical package。

Phase 2 第三垂直切片已落地：

- `tiny-identity-access` 已接管角色创建/查询 DTO、平台角色申请 DTO、RBAC3 约束 DTO 和 `RoleConstraintService` 应用 Port。
- `tiny-access-control` 已接管权限管理查询 DTO 和 `PermissionManagementService` 应用 Port。
- Spring Data 分页契约、JPA Entity、Repository、事务实现和 Controller 仍位于宿主适配层；本切片没有把框架依赖带入核心模块。
- 边界脚本已登记上述类型的唯一物理所有者，阻止契约回流 `tiny-oauth-server`。

Phase 2 第四垂直切片已落地：

- `tiny-identity-access` 已接管不含存储记录的 `UserAuthenticationCredential` 凭证视图；旧表与凭证视图之间的映射仍留在宿主基础设施桥接层。
- `tiny-tenant-management` 已接管租户创建、查询、预检、初始化结果 DTO，以及模板差异和 bootstrap 预览值对象。
- `TenantService`、`TenantBootstrapService` 暂未迁入核心模块，因为它们仍暴露 Spring Data 分页或 JPA `Tenant` Entity；后续应先改为框架无关的 Application Port，再迁移接口。
- 边界脚本已登记本切片契约的唯一所有者，防止 DTO 和值对象回流宿主模块。

Phase 2 第五垂直切片已落地：

- 平台角色稳定码、查询 DTO 和查询 Port 已由 `tiny-access-control` 调整到 `tiny-identity-access`，消除 Role 概念的双重所有权。
- `tiny-access-control` 聚焦权限目录、载体、requirement 和运行时访问决策；`tiny-identity-access` 统一拥有 Role、角色审批与 RBAC3 契约。

Phase 2 第六垂直切片已落地：

- `tiny-tenant-management` 已建立框架无关的 `TenantCommandUseCase`、`TenantQueryUseCase` 与 `TenantBootstrapUseCase`；Controller 通过应用 Port 调用，Spring Data `Pageable` 只在 Web 适配层转换。
- `tiny-access-control` 已建立纯 Java `PermissionRequirementEvaluator`，承载组内 AND、组间 OR、否定条件、模块通配和禁用条件 fail-closed 语义；宿主审计适配器委托该领域服务。
- `tiny-identity-access` 已建立 `IdentityScopeReader` 与 `RoleHierarchyReader` 出站 Port；认证用户解析和有效角色解析不再直接依赖租户、平台档案、成员关系及角色层级 JPA Repository。
- OAuth 宿主加入 ArchUnit Java 21 架构测试，和 shell 门禁共同约束 canonical domain/application 包不得依赖 Spring、JPA、Servlet 或运行组合根。

Phase 2 第七垂直切片已落地（语义包迁移起点）：

- `tiny-tenant-management` 内已经物理迁移的租户请求/响应、预检、初始化及权限摘要 DTO，从历史 `com.tiny.platform.infrastructure.tenant.dto` 统一迁入 `com.tiny.platform.tenantmanagement.application.dto`。
- 平台模板差异与 bootstrap 预览值对象从历史 `infrastructure.tenant.service` 迁入 `tenantmanagement.application.model`；Tenant、Workflow 调用方和测试均只引用 canonical 应用契约。
- 边界脚本同时校验 canonical 文件所有权与旧 package 引用不存在，防止后续代码重新引入“物理在新模块、语义仍属于旧宿主”的漂移。
- 本切片没有把 Spring MVC、Spring Data 或 JPA 依赖引入纯 Java 核心模块；Web/JPA 适配器仍作为下一阶段独立适配器模块的迁移对象。

Phase 2 第八垂直切片已落地（核心语义包与 Tenant 适配器）：

- `tiny-identity-access` 已将 token 安全状态、角色治理码、角色 DTO/应用服务及认证凭证视图统一迁入 `identityaccess.domain/application` canonical package；旧 `core.oauth`、`infrastructure.auth.role/user` 契约包不再作为公开 API。
- `tiny-access-control` 已将权限管理 DTO/应用服务、权限选项、载体类型和 API requirement 决策统一迁入 `accesscontrol.application/domain` canonical package。
- Tenant 的 JPA Entity、Repository 与生命周期读取适配器迁入 `tiny-tenant-management-jpa`；应用服务、配额策略、生命周期守卫及开发初始化配置迁入 `tiny-tenant-management-spring`；Controller 与权限表达式守卫迁入 `tiny-tenant-management-web`。
- 宿主中的配额、冻结写守卫和工作流租户命令调用分别改为依赖 `TenantQuotaPolicy`、`TenantWriteGuard`、`TenantCommandUseCase`，避免宿主反向依赖 Tenant Spring 实现模块。
- Tenant 适配器测试随所有权迁入对应模块；OAuth 宿主不再包含 `infrastructure/tenant` 或 tenant Controller 生产实现。

Phase 2 第九垂直切片已落地（Identity / Access Control 叶子 Spring 适配器）：

- 新增 `tiny-identity-access-spring`，平台角色候选查询实现与对应单元测试迁入 `identityaccess.infrastructure.spring`，应用调用方继续只依赖 `PlatformRoleLookupService` Port。
- 新增 `tiny-access-control-spring`，权限候选与权限管理实现迁入 `accesscontrol.infrastructure.spring`，Controller 继续只依赖 Access Control 应用 Port。
- 两个适配器模块暂以兼容宿主提供的 JPA Repository/Entity 为出站依赖，由 `tiny-platform-boot` 单向组合；这是一段明确的迁移接缝，不代表持久化所有权已经完成。
- 边界门禁固定实现类所有权与 Boot 组合关系，防止叶子适配器回流 `tiny-oauth-server`。

Phase 2 第十垂直切片已落地（Identity / Access Control 叶子 Web 适配器）：

- 新增 `tiny-identity-access-web`，平台角色候选 Controller 迁入 `identityaccess.adapter.web`；对应单测与真实 Controller/API requirement 集成测试随所有权迁移。
- 新增 `tiny-access-control-web`，权限候选、权限管理 Controller 及权限管理访问守卫迁入 `accesscontrol.adapter.web`；单测和 RBAC 集成测试同步迁移。
- Web 适配器只面向已经抽离的应用 Port，`tiny-platform-boot` 负责组合 Spring 实现与 HTTP 入口；兼容宿主不反向依赖新 Web 模块。
- 两个 Web 模块共 24 个测试通过，其中包含真实权限载体与方法权限组合验证；边界门禁固定 Controller/Guard 所有权和 Boot 组合关系。

Phase 2 第十一垂直切片已落地（Access Control 首批 JPA 出站适配器）：

- 新增 `tiny-access-control-jpa`，权限管理 Repository 迁入 `accesscontrol.infrastructure.jpa.permission`，权限候选查询建立独立 Repository 与投影。
- `PermissionLookupServiceImpl` 不再借用 Identity 的共享 `RoleRepository`；历史 `findPermissionOptionsByTenantIdAndKeyword` 与 `PermissionOptionProjection` 已从 OAuth 宿主删除。
- 首个切片暂以宿主 `Role` Entity 作为 Spring Data 持久化锚点；该过渡接缝已在下一切片消除。
- `tiny-platform-boot` 显式组合 JPA/Spring/Web 三层 Access Control 适配器，边界门禁固定 Repository 所有权并禁止共享 Role Repository 重新承载权限候选查询。

Phase 2 第十二垂直切片已落地（Access Control JPA 去宿主依赖）：

- `tiny-access-control-jpa` 建立模块自有 `PermissionJpaEntity`，仅作为 `permission` 表与 native-query Repository 的持久化身份，不冒充完整领域聚合。
- 权限候选与权限管理 Repository 收窄为 Spring Data `Repository`，不再通过 `JpaRepository<Role, Long>` 暴露无需求的 Role CRUD 能力。
- 删除 `tiny-access-control-jpa -> tiny-oauth-server` 依赖，JPA 适配器现在只依赖 Access Control 核心与 Spring Data JPA；兼容宿主不再提供其编译期实体锚点。
- 边界门禁固定模块自有持久化身份，并禁止 JPA 模块重新依赖兼容宿主或引用宿主 `Role` Entity。

Phase 2 第十三垂直切片历史记录（Identity and Access 角色候选 JPA 去宿主依赖）：

2026-10-02 PBAC 前向替换：原裸候选 Repository/实体已删除；JdbcPlatformRoleCatalogExecutor 归属跨上下文的 Identity Management，通过当前平台来源围栏及策略 SQL 下推读取固定 DTO，使用 Tenant Management 的可信活动上下文，不依赖宿主 Role 聚合。以下描述原迁移步骤，不作为当前授权实现。

- 新增 `tiny-identity-access-jpa`，以模块自有 `RoleLookupJpaEntity` 和 native projection Repository 承载平台角色候选读取，不迁移或复制完整 Role 聚合。
- `PlatformRoleLookupServiceImpl` 改为依赖 `PlatformRoleLookupRepository` 与核心 `ActiveScopeReader` Port，不再引用宿主 `RoleRepository`、`Role` Entity、JPA Specification 或静态 `TenantContext`。
- 首个切片由兼容宿主临时提供 `TenantContextActiveScopeReader`；该过渡接缝已在下一切片消除。
- `tiny-identity-access-jpa` 与 `tiny-identity-access-spring` 均已删除对 `tiny-oauth-server` 的依赖；边界门禁固定 Boot 组合、新持久化所有权与禁止宿主类型回流规则。

Phase 2 第十四垂直切片已落地（活动作用域上下文所有权收口）：

- 纯 Java `TenantContext` 从兼容宿主迁入 `tiny-tenant-management`，与既有 `TenantContextContract`、`ActiveScope` 归属同一上下文；保持原包名和 ThreadLocal/清理语义，调用方无行为变化。
- `TenantContextActiveScopeReader` 迁入 `tiny-identity-access-spring` 的 scope 适配器包，Identity 服务仍只面向 `ActiveScopeReader` Port，兼容宿主不再持有该适配器。
- `tiny-access-control-spring` 删除对 `tiny-oauth-server` 的依赖，改为显式依赖 `tiny-tenant-management` 获取活动作用域契约；至此 Access Control JPA/Spring 均不依赖兼容宿主。
- 边界门禁固定 `TenantContext`、scope 适配器所有权，并禁止 Access Control Spring 重新依赖兼容宿主。

Phase 2 第十五垂直切片历史记录（Identity and Access Web 运行时去宿主依赖）：

2026-10-02 PBAC 前向替换：角色目录改由 HTTP metadata + 应用最终 PEP，PlatformRoleApprovalAccessGuard 及其他 Guard 的 canReadRoleCatalog 已删除；平台用户控制面完成应用 PEP 替换后，PlatformUserManagementAccessGuard 亦删除；角色基础/权限读取改为最终 PEP，旧包 RoleManagementAccessGuard 重复实现已删除，测试只引用规范包；其余入口按权限任务清单继续迁移。以下保留原模块搬迁证据。

- `PlatformUserManagementAccessGuard`、`RoleManagementAccessGuard`、`PlatformRoleApprovalAccessGuard` 的真实 Spring Bean 迁入 `tiny-identity-access-web` 规范 security 包，保留原 Bean 名和权限判定语义。
- 宿主同名旧类暂时保留为无 `@Component` 的 deprecated 测试兼容类，避免现存宿主单测一次性迁移，同时确保 Boot 不产生重名 Guard Bean。
- `tiny-identity-access-web` 对 `tiny-oauth-server` 的依赖降为 test scope，仅供真实 Controller/API requirement 集成测试夹具；生产运行依赖改为 Identity 核心、Tenant Management、Spring Web/Security。
- Identity Web 14 个测试通过；边界门禁固定新 Guard 所有权、旧 Guard 非 Bean 状态以及宿主仅允许 test-scope 依赖。

Phase 2 第十六垂直切片已落地（Tenant Management Web 运行时去宿主依赖）：

- `tiny-tenant-management` 新增 `TargetTenantLifecycleReadGuard` 应用端口；Tenant Controller 不再依赖 OAuth 宿主中的安全实现，宿主 `TenantLifecycleAccessGuard` 作为组合侧适配器实现该端口，生命周期、MFA 与审计语义保持不变。
- 框架无关的分页响应契约进入 `tiny-web-api`，Tenant Web 使用 `com.tiny.web.core.PageResponse`；Spring Data `Pageable` 仍只属于 Web 适配器并通过显式 `spring-data-commons` 依赖获得。
- Tenant Web 显式依赖 `tiny-idempotent-core` 获取幂等注解，不再借 `tiny-oauth-server` 的传递依赖；OAuth 宿主降为 test scope，仅用于真实 API requirement 过滤器集成测试。
- Tenant Web 41 个测试通过；边界门禁禁止生产代码导入 OAuth 宿主、固定生命周期端口和分页契约所有权，并约束兼容宿主仅允许 test-scope 依赖。

Phase 2 第十七垂直切片已落地（Tenant 配额跨上下文读取反转）：

- `tiny-tenant-management` 新增 `TenantUsageReader` 出站端口，统一表达租户配额所需的活动用户数、头像空间和成功导出文件空间，不向租户上下文暴露 Identity/Export Repository。
- `TenantQuotaService` 仅依赖租户自身 Repository 与 `TenantUsageReader`；原 `TenantUserRepository`、`UserAvatarRepository`、`ExportTaskRepository` 组合迁入兼容宿主适配器，计数、状态过滤及空值归零语义不变。
- 新增配额端口组合与超限拒绝测试；边界门禁禁止三个外部 Repository 回流 `TenantQuotaService`。
- `tiny-tenant-management-spring` 仍因初始管理员编排和授权审计依赖兼容宿主；本切片不误报为整个 Spring 适配器已去宿主依赖。

Phase 2 第十八垂直切片已落地（Tenant 初始管理员写链反转）：

- `tiny-tenant-management` 新增 `TenantInitialAdminProvisioner` 出站端口，提供用户名/邮箱/手机号占用检查，以及一次性初始管理员 provisioning 命令与最小结果。
- `TenantServiceImpl` 保留租户向导字段校验、配额裁决和事务编排，但不再直接依赖 User/Role Repository、`PasswordEncoder`、角色赋权服务或认证凭证桥接。
- 兼容宿主适配器完整承接用户保存、租户成员关系、`ROLE_TENANT_ADMIN` 赋权、LOCAL/PASSWORD 编码及认证方法写入；原 Tenant Service 测试通过真实适配器继续逐项验证这些安全语义，没有用宽松 mock 替换关键断言。
- Tenant Spring 当前仍通过兼容宿主获得授权审计与当前操作者模型；下一切片应分别建立审计写端口和操作者快照端口，之后才能删除其运行时宿主依赖。

Phase 2 第十九垂直切片已落地（Tenant 操作者与治理审计端口）：

- `CurrentOperatorReader` 仅向 Tenant 暴露 `userId/username` 最小快照；宿主 `SecurityContextCurrentOperatorAdapter` 负责读取 Spring Security 与 `SecurityUser`，Tenant Service 不再感知认证主体类型。
- `TenantGovernanceAuditWriter` 以稳定审计事件记录承载原 11 个写入字段；宿主适配器继续委托 `AuthorizationAuditService.log`，保留其 `REQUIRES_NEW` 持久化事务、actor/IP 提取和原始字段语义。
- Tenant 治理事件标识进入自身应用模型，值与现行审计事件码保持一致；`TenantServiceImpl` 不再导入 `AuthorizationAuditService` 或 `AuthorizationAuditEventType`。
- 原 Tenant Service 测试通过真实两个适配器继续验证底层审计调用参数；边界门禁禁止 `SecurityUser`、SecurityContext 和审计实现类型回流。
- 修正剩余依赖判断：Tenant Spring 尚不能删除 `tiny-oauth-server` 生产依赖，因为 `TenantBootstrapServiceImpl` 仍直接组合 Role/Resource 模板 Entity、Repository 与权限绑定服务；下一切片应建立平台模板读取/复制端口，而不是提前降为 test scope。

Phase 2 第二十垂直切片已落地（Tenant 平台模板编排接缝收口）：

- `tiny-tenant-management` 新增粗粒度 `PlatformTemplateProvisioner`，把模板初始化、租户复制、创建预览和模板差异统一表达为应用边界；`HistoricalPlatformTenantSource` 隔离历史平台租户配置来源。
- 原 971 行 `TenantBootstrapServiceImpl` 的 Role/Resource/Permission Repository 编排迁入兼容宿主 `TenantPlatformTemplateProvisioningAdapter`；Tenant Spring 保留轻量应用门面，只委托端口，不再感知跨上下文实体、Repository 或权限绑定服务。
- `tiny-tenant-management-spring -> tiny-oauth-server` 已降为 test scope；Jackson 3 改为显式依赖，避免继续依靠宿主传递依赖。平台模板详细测试及关联租户服务测试共 48 个通过。
- 通用 `ErrorCode`、`BusinessException`、`NotFoundException` 迁入 `tiny-web-api`，保持既有 package 和异常处理契约；OAuth 宿主只保留认证专属异常。
- 本切片完成 Tenant Spring 的运行时宿主依赖移除；模板具体 SQL/JPA 编排仍是兼容宿主适配器，后续可按 Role、Resource、Permission 各自上下文继续拆分出站适配器，但不得把该复杂编排搬回 Tenant 核心。

Phase 2 第二十一垂直切片已落地（历史平台租户解析归位）：

- `HistoricalPlatformTenantResolver` 与 `HistoricalPlatformTenantResolution` 在 Tenant Management 核心定义 bootstrap-only 边界，不暴露 JPA Entity、Repository 或 Spring 配置类型。
- `JpaHistoricalPlatformTenantResolver` 在 Tenant Spring 内组合 `HistoricalPlatformTenantSource` 与 `TenantRepository`，统一区分“未配置”“配置但租户不存在”“已解析”三种结果。
- OAuth 模板适配器删除 `TenantRepository`、Tenant JPA Entity 和配置源依赖，只消费解析后的 `configuredCode/tenantId`；历史回填拒绝条件、错误信息和一次性复制行为保持不变。
- 原 24 个模板详细测试继续通过真实 Tenant Spring 解析器覆盖该接缝；连同租户服务、配额和自动初始化测试共 48 个通过。

Phase 2 第二十二垂直切片已落地（Role 模板持久化 ACL）：

- Tenant Management 新增 `TenantRoleTemplateGateway`，并以 `RoleTemplateSnapshot`、`RoleTemplateClone`、`RoleCarrierGrant` 表达模板编排真正需要的最小角色数据；这些类型不是 Role 聚合副本，而是跨上下文防腐契约。
- 兼容宿主 `JpaTenantRoleTemplateGateway` 独占 Role JPA Entity、`RoleRepository` 和历史关联投影的转换，继续执行原角色保存及 `role_permission` 写入。
- `TenantPlatformTemplateProvisioningAdapter` 不再导入 Role Entity、Repository 或 `RoleResourceRelationProjection`；角色读取、存在性检查、批量克隆和授权全部经 Gateway 完成。
- 角色展示名截断、平台/租户后缀、跳过平台专属载体、权限绑定缺失时 fail-closed 等编排语义保持不变；24 个模板详细测试及关联测试共 48 个通过。

Phase 2 第二十三垂直切片已落地（Permission Binding 模板 ACL）：

- Tenant Management 新增 `TenantTemplatePermissionGateway` 与最小 `CarrierPermissionBinding`，把权限目录回填、载体 requirement 绑定、跨 scope requirement 克隆和绑定快照读取统一置于 Access Control 防腐边界之后。
- 兼容宿主 `JdbcTenantTemplatePermissionGateway` 独占 `ResourcePermissionBindingService` 与权限绑定投影转换，继续保留原 JdbcTemplate 可见性、flush 顺序和 fail-closed 行为。
- 模板编排器不再依赖 `ResourcePermissionBindingService` 或 `RoleResourcePermissionBindingView`；权限缺失、同载体多绑定冲突和载体类型回退校验保持不变。
- 24 个模板详细测试通过真实 Gateway 继续验证底层服务调用与绑定查询；连同关联测试共 48 个通过。

Phase 2 第二十四垂直切片已落地（Carrier 物理 Repository 收敛）：

- 兼容宿主新增 `JpaTenantCarrierTemplateStore`，统一封装 `CarrierProjectionRepository`、`MenuEntryRepository`、`UiActionEntryRepository` 与 `ApiEndpointEntryRepository`。
- 模板编排器不再直接执行三张载体表的查询、count、saveAll 或 flush；JPA Specification 和三表 flush 顺序由单一持久化适配器负责。
- 本切片刻意保留现有 `Resource` 兼容快照及父子克隆算法，先固定数据库写入边界；下一语义切片再将快照转换和平台控制面过滤策略移入 Access Control Carrier Gateway。
- 24 个模板详细测试继续通过真实 Store 验证菜单、按钮、API 保存和 flush 行为；关联测试共 48 个通过。

Phase 2 第二十五垂直切片已落地（Carrier 快照与平台策略语义归位）：

- Access Control 新增不可变 `CarrierTemplateSnapshot`，明确模板协调所需的载体字段，不再借用 OAuth 宿主的历史可变 `Resource` 兼容对象。
- 平台专属路由、权限族、租户治理与幂等治理过滤规则迁入 `PlatformControlPlaneCarrierPolicy`；普通租户模板仍递归跳过平台专属载体及其子节点。
- 模板协调器完成 `Resource -> CarrierTemplateSnapshot` 迁移，差异比较、预览计数、父子映射、角色授权载体定位全部改用 Access Control 语义快照。
- 迁移测试发现并显式保留旧 `Resource` 构造器提供的创建/更新时间默认值；24 个模板测试和总计 48 个关联测试恢复全绿，避免只做类型替换造成克隆审计字段退化。

Phase 2 第二十六垂直切片已落地（Carrier 克隆 Gateway 收口）：

- Access Control 新增 `TenantCarrierTemplateGateway`、`CarrierIdentity` 与 `CarrierCloneResult`，用显式载体命名空间表达三表之间的源—目标映射和被跳过的平台专属载体。
- `JpaTenantCarrierTemplateStore` 实现该 Gateway，承接 Carrier 投影转换、平台专属载体递归过滤、菜单/按钮/API 克隆、父节点二次绑定及三表 flush。
- Tenant 模板协调器只消费不可变快照和 Gateway 结果，不再导入 `MenuEntry`、`UiActionEntry`、`ApiEndpointEntry`、Carrier 投影或具体 JPA Store；代码由 936 行降至 671 行。
- 原 24 个模板详细测试继续通过真实 Gateway 验证三表保存、父子关系、字段复制、权限映射和 fail-closed 行为；关联测试共 48 个通过。

Phase 4 第一阶段已落地：

- `tiny-platform-boot` 已成为真实可执行组合根，不再调用 `OauthServerApplication.main`。
- 组合根保留 Spring Boot 默认的 `TypeExcludeFilter` 与 `AutoConfigurationExcludeFilter`，同时单独排除旧启动类，避免把 Starter 的 `@AutoConfiguration` 当普通组件提前扫描而破坏条件装配顺序。
- 新 Boot JAR 已在 MySQL 26.7 上完成真实启动：SpringLiquibase 校验 234 个 changeset、JPA、Camunda Engine、Quartz、OAuth 安全链均装配成功，`GET /csrf` 返回 200；统一 `verify-platform-local-dev-stack.sh` 门禁随后通过。
- 旧启动类、总 Liquibase 与运行配置暂留兼容宿主，待 CI、部署脚本及三个核心上下文适配器迁移完成后删除，避免形成未经验证的一次性大迁移。

Phase 4 第二阶段已落地：

- `tiny-oauth-server` 已移除可执行 `main` 和 Spring Boot Maven 运行插件；`OauthServerApplication` 仅保留给尚未迁移的宿主集成测试作为临时配置标记，不再是运行入口。
- `tiny-platform-boot` 显式组合 Tenant Spring/Web 适配器，本地 dev bootstrap、BFF 双节点脚本、调度验证脚本及相关 GitHub Actions 启动命令均切换到 `tiny-platform-boot`。
- 边界门禁禁止旧核心契约包名回流、Tenant 适配器回流 OAuth 宿主，以及旧宿主重新出现 `@SpringBootApplication` 或 `main`。

当前明确未完成、不得误报为完成的内容：

- `tiny-platform-boot` 已接管执行入口和已知 CI/本地启动脚本，并组合 Identity/Access Control 的首批 JPA/Spring/Web 适配器；总 Liquibase、通用运行配置及其余复杂适配器仍位于兼容宿主。
- Boot 对旧 `OauthServerApplication` 的排除使用精确类名过滤，不再编译引用宿主配置类型；这只是移除源码级接缝，运行时 OAuth 宿主依赖仍需在实现迁出后才能删除。
- Identity JPA 接管用户头像实体和 Repository；头像仍以 `user_id` 为持久化键，移除了仓库内无调用方的只读 `User` JPA 关联，避免 Identity JPA 反向依赖宿主用户实体。头像服务和租户配额读取适配仍沿用原 Repository 契约。
- `tiny-web-api` 接管容器可信客户端 IP 读取、User-Agent 设备描述、登录回跳地址消毒和通用分页响应；保留原 Java 包名及 HTTP 契约。宿主不再持有这些基础类型。
- Identity Spring 接管 `MultiFactorAuthenticationToken`、因子权限和最近验证证据的完整认证模型切片；保留原包名、Jackson 注解和验证时间语义，宿主仅消费该模块，不再定义这些类型。
- Audit JPA 接管 HTTP 请求日志实体与 Repository；新增 `tiny-audit-spring` 接管保存服务、脱敏规则、Filter、MVC 拦截器及配置。拦截器经 `HttpAuditIdentityResolver` 端口读取身份/活动租户/issuer；Boot 组合层实现该端口，仅依赖 `AuthenticatedIdentityPrincipal` 和 Tenant 契约，宿主 `SecurityUser` 实现身份契约。Audit Spring 不反向依赖宿主，宿主已不持有审计解析适配器。
- 认证链共用的 `ActiveTenantResponseSupport` 迁入 Identity Spring，改为读取 `AuthenticatedIdentityPrincipal`，保留线程活动租户、认证 details、principal、JWT claim 的原优先级与公共静态 API；Boot 审计适配器复用它，避免另维护一套租户解析实现。
- `User` JPA 实体归位 Identity JPA，`Role` JPA 实体归位 Access Control JPA；`SecurityUser` 与其 Jackson Long 编解码器归位 Identity Spring，保持原包名、构造函数和 Session JSON 字段。历史角色构造函数现在只接受 Access Control 核心的 `RoleCodeView`，`Role` 实现该只读契约；Identity Spring 不依赖 Access Control JPA。
- `UserRepository` 归位 Identity JPA；`RoleRepository` 连同其 `RoleResourceRelationProjection` 归位 Access Control JPA。保留原 Repository 接口、查询与包名，宿主消费所属模块的仓储，而不再声明这些持久化类型。
- 服务端会话的状态/请求/视图类型归位 Identity 核心，`UserSession` 与 Repository 归位 Identity JPA；存储策略、Jdbc/Redis 配置、活动过滤器、HTTP Session Listener、`UserSessionServiceImpl` 与登出 Handler 归位 Identity Spring。服务经 `SessionRevokeAuditPort`、`SessionLogoutAuditPort` 与 `TenantLoginLifecycleReader` 分别调用认证审计、租户生命周期；原审计服务接口与 Tenant Repository 实现这些端口，不引入反向宿主依赖。
- 认证审计接口与服务实现归位 Audit Spring；租户来源请求属性移入 `TenantContextContract`，旧 Filter 常量保留为别名。Audit Spring 使用 Identity/Tenant 契约解析作用域，不再依赖宿主 Filter；会话审计端口由正式审计服务实现。
- OAuth issuer 路由工具归位 Identity 核心，当前操作者读取适配器归位 Identity Spring；后者继续实现 Tenant 的 `CurrentOperatorReader`，保留 `SecurityUser` 主体解析语义。
- 授权审计服务与租户治理审计写适配器归位 Audit Spring；原审计事件实体、仓储和查询契约不变，Tenant Spring 仍经 `TenantGovernanceAuditWriter` Port 使用它。
- Tenant 的 JPA/Spring/Web 适配器已经迁出，且 Spring/Web 生产运行时均不再依赖兼容宿主；平台模板实现暂由兼容宿主作为出站适配器提供。Identity 与 Access Control 已完成契约语义迁移和首批查询/管理 Spring/Web 迁移，但安全过滤器、认证服务器配置、复杂写链 Controller 及持久化所有权仍待后续垂直迁移。
- 历史 `tiny-web` 尚未退役；目前仅迁出了稳定 HTTP 契约与 Advice。
- Entitlement 尚未建立独立限界上下文模块；Access Control 已建立模块，但领域模型、用例与适配器尚未完整迁入。

## 2026-10-18 跨上下文数据迁移适配器归位

`tiny-platform-migration` 承担既有账号密码、治理审批员策略和角色展示策略的三项一次性 Liquibase 转换。它处于外层基础设施，允许依赖 Access Control、Workflow Camunda 和 Scheduling Runtime 以编译完整策略；领域/业务模块不得反向依赖它。Boot 只保留 changelog 资源与模块装配，不再持有转换 SQL 和策略变换实现。

没有旧包转发类或双实现。已执行 changeset 的 ID/author/path 不变，仅显式接受实际 tiny_web 记录的三个原校验和，以避免重跑凭据迁移；不使用 ANY、不清空数据库校验和。新安装通过新类执行同一方法体。具体职责及测试命令见 `tiny-platform-migration/README.md`，运行证据见授权任务清单。
