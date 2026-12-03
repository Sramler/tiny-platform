# HTTP Metadata 到资源属性目录重构（2026-10-23）

> 当前态：第五轮已统一 HTTP 准入并关闭任意 resolver/manager 装配入口；第四轮已彻底删除 `ApiResourceDeclarations`、`CoreApiResourceDeclarations`，406 条 HTTP 部署属性由 `api_resource_binding` 持久仓储提供；下面前四轮保留为历史过程，最新职责与验收以第五轮为准。

## 范围与原因

原 `com.tiny.platform.accesscontrol.adapter.web.pbac` 的 28 个 `*HttpMetadata` 类分别维护 HTTP 方法、路径匹配、资源 ID 提取与作用域；资源管理只呈现 API 载体，无法完整呈现这些执行约束。单独补管理员导航不能修复这类定义分散问题。

本次删除这 28 个生产类，将其以及角色审批、租户治理、工作流的 3 组手写解析收敛到 `ApiResourceDeclarations` / `HttpResourceAttributes`。31 组转换声明共 281 条路由；加上已有类型化声明，运行目录共 56 组、406 条路由，全部具备结构化属性。`PbacHttpBindingCatalog` 是过滤链与资源管理共用的入口。

## 属性与治理边界

- 代码固定属性：HTTP 方法、模板、路径变量类型、租户/平台执行点、目标资源表达式、准入作用域、原始凭据检查位置。管理页面只读呈现这些约束。
- 业务权限要求：继续使用各载体独立 requirements 控制面，保留分组、否定条件及独立读写授权。
- 资源注册不授予用户业务权限；HTTP 准入不能代替对象级 PBAC、近期 TOTP、独立审批或提交检查。
- 风险等级、TOTP 时限和审批规则未被伪装为本次新增的动态属性，也不从 GET/POST 方法猜测。应用层 `application.pbac` 的领域动作定义不在本次删除范围。
- 不增加数据库可执行表达式，不允许通过 API 资源编辑载荷覆盖执行点或凭据要求。

## 资源管理行为

API 列表、详情和依赖候选读取在原有授权成功后附加 `httpResource`。真实 Spring MVC 映射与同源目录共同确定登记状态。一个 Controller 模板的多个合法业务分支通过 `variants` 展示；字面路由遮蔽按实际 Handler 排除；真正的多声明命中报告歧义。属性投影不是授权判断，不借此调用业务写命令。

前端在 API 表格已有行展开区域展示属性，不新增需要额外授权的按钮或接口。属性加入后再次验证响应大小预算。未知属性写入拒绝。

## 验证

- 迁移前源码与新声明独立差分：182,574 次比较，0 差异；覆盖方法、作用域、资源目标、上下文路径、非法 ID、溢出、UUID、长度和空白等边界。
- 全目录覆盖：56 组 / 406 条路由，812 次双作用域解析核对，缺失与差异均为 0。
- 后端定向测试：27 个测试类，97 项通过，失败/错误/跳过均为 0。包含实际 SecurityFilterChain + MockMvc 控制器测试；这些不是已登录浏览器端到端证据。
- 第一次测试发现资源控制器既有测试装配遗漏新增的 `PbacMenuAdministration` 依赖；补齐 mock 后资源链 7 项通过，并增加客户端不能覆盖 `httpResource` 的拒绝测试。
- 已 clean `tiny-access-control-web`，退休源码和孤儿编译类门禁通过；规则生成及一致性校验通过。
- 前端定向测试：`CarrierManagement.test.ts` 与 `HttpResourceAttributesPanel.test.ts`，2 个文件、19 项通过。命令：在 `tiny-platform-ui` 执行 `node node_modules/vitest/vitest.mjs run packages/access-control-ui/src/pages/resource/CarrierManagement.test.ts packages/access-control-ui/src/pages/resource/HttpResourceAttributesPanel.test.ts`。
- 全量前端类型检查仍受既有 `src/api/process.test.ts:40:107` 的 TS2322 阻塞（null 不能赋给 string/number/undefined）；不将定向测试通过表述为全量类型检查通过。
- 实际 IDEA dev DEBUG 重启成功：2026-10-23 22:54:10，`Started TinyPlatformBootApplication in 35.534 seconds`；Tomcat 9000 已启动。
- 已登录 `platform_admin` 在真实 `/system/resource` 打开“后端 API 接口”，列表加载成功；展开 `/sys/permissions` 后展示“已登记”、`PermissionRead`、`PLATFORM_OR_TENANT`、两作用域 `permission.list`、目标 `scope`、HTTP 作用域准入。此次真实页面验证是只读展示，不代表执行了列表中各业务写接口。
- 重启后再次执行退休源码/编译类门禁，通过。

## 授权与数据

本次不提交之前的导航草稿，不修改账号、角色分配、业务权限或授权条件，不发布新策略，不新增 schema/seed 迁移。真实库只读前后核对：`role_permission` 930 条、`role_assignment` 43 条、`role_navigation_grant` 385 条、`pbac_grant_condition` 930 条，各表完整内容摘要一致。正常登录产生会话及认证审计，不作为授权数据变更。

## 证据

目录：`docs/acceptance/http-resource-attributes-20261023/`。

- `independent-migration-differential.json` / `.txt`：独立差分、原源码与验证程序摘要。
- `backend-test-results.json`：逐测试类结果。
- `resource-attributes-auth-before.json`：授权数据基线。
- `resource-attributes-auth-after.json` / `authorization-comparison.json`：四张授权表前后摘要及一致结果。
- `frontend-tests.log`：19 项前端定向测试结果。
- `startup.txt`：真实 DEBUG 启动摘要。
- `live-ui.txt` / `api-resource-attributes.png`：真实 API 属性展示与截图。

旧 JSON/文档中的 Metadata 文件名属于历史证据，不代表保留运行兼容层；当前生产入口以本记录及源码为准。

## 第二轮：移除双解析模型和绑定包装

2026-10-23 继续实施。两个 worker 分别负责声明迁移和独立安全边界审查，并交叉讨论。第一轮仍由 `HttpOperationBindings` 解析 25 组、125 条路由，再转换为资源展示属性；其余路由已经由 `HttpResourceAttributes` 解析。目录还手工维护 56 组注册列表，存在定义与注册遗漏的维护风险。

本轮完成以下收敛：

- 删除 `HttpOperationBindings` 及 9 个绑定容器/包装：`AccessControlHttpBindings`、`AuditHttpBindings`、`PlatformUserHttpBindings`、`SchedulingHttpBindings`、`TenantUserHttpBindings`、`WorkforceHttpBindings`、`RoleApprovalHttpBindings`、`TenantGovernanceHttpBindings`、`WorkflowHttpBindings`。
- `CoreApiResourceDeclarations` 按六个模块提供统一 Route；`ApiResourceDeclarations` 汇总全部 56 组、406 条属性。`PbacHttpBindingCatalog` 从声明的 bindingId 自动构建注册目录，移除另一份手写绑定列表。
- 路径解析、解析结果及歧义异常统一到 `HttpResourceAttributes`。复合 ID 的顺序和正整数约束保持不变；同步现有测试、载体投影和辅助校验脚本引用。
- 交叉审查纠正了把领域动作派生展开为字符串快照的初稿，最终继续引用调度、组织、租户用户的领域常量及角色约束枚举，不引入第二份动作定义。
- 保留两个通用准入 manager、三个异常处理器及最终应用 PEP。认证、原始凭据期限、TOTP 和审批不是可删除的展示属性；本轮没有将执行约束开放为数据库编辑项。

本轮验证与证据单独位于 `docs/acceptance/http-resource-attributes-20261023/phase2/`，不复用上一轮测试结果作为本轮结果：

- 统一 Maven 定向回归：37 个测试类、141 项，失败/错误/跳过均为 0。包含新增七项固定边界负例和菜单、资源、调度、字典、租户的真实过滤链 MockMvc 测试；结果见 `backend-tests.json`。
- 独立旧源码与新源码差分：406 条属性集合一致，25 组、125 条迁移路由的 54,048 个请求场景，解析/准入/登记共 162,145 次比较，差异 0。见 `independent-conversion-differential.json`，附源码与独立程序摘要。
- 退休源码与孤儿编译类检查通过；规则源已同步生成并校验。无数据库结构或 seed 迁移，无账号或权限写入。
- 真实 IDEA dev DEBUG 于 23:11:07 启动成功，Tomcat 9000、Java 21.0.5，启动耗时 38.44 秒。证据 `phase2/startup.txt`。本轮 Maven 测试使用主机默认 Java 25，编译目标仍为 Java 21；真实运行在项目现有 Java 21 DEBUG 上验收。
- 实际管理员会话打开资源管理 API 页签，展开 `/sys/permissions/{id}`，显示 `PermissionRead`、`permission.detail`、`PLATFORM_OR_TENANT`、`{id1}` 及 HTTP 作用域准入。截图 `phase2/api-attributes.png`，页面读回 `phase2/live-api-attributes.txt`。未调用该行的删除或授权变更操作。
- 四张授权表的行数及内容摘要均与本轮开始前一致，见 `phase2/auth-before.json`、`phase2/auth-after.json`、`phase2/authorization-comparison.json`。未重新授权，未修改账号或发布策略。

复现后端回归：

```bash
mvn -pl tiny-access-control-web clean -q
mvn -pl tiny-access-control-web,tiny-platform-boot,tiny-tenant-management-web -am \
  '-Dtest=com.tiny.platform.accesscontrol.adapter.web.pbac.*Test,CodeOwnedCarrierHttpBindingOwnershipTest,DictControllerApiEndpointGuardRealControllerIntegrationTest,PlatformDictControllerApiEndpointGuardRealControllerIntegrationTest,MenuControllerRbacIntegrationTest,ResourceControllerRbacIntegrationTest,SchedulingControllerRbacIntegrationTest,TenantControllerRbacIntegrationTest' \
  -Dsurefire.failIfNoSpecifiedTests=false test -q
bash scripts/platform/verify-pbac-legacy-runtime-removal.sh
```

## 第三轮：应用操作属性同源展示与 HTTP 声明去重

2026-10-23，两个 worker 分别检查可投影属性与业务执行边界，交叉审查后实施。用户后续明确要求继续处理 `ApiResourceDeclarations.java` 和 `adapter.web.pbac` 的相关声明，本轮一并覆盖。

### 已实施

- 删除 `application.pbac.TrustedRiskMetadata` 纯转发别名，9 个 Java 调用文件直接引用 `domain.pbac.TrustedRiskAttributes`。其余业务操作/schema 契约保留；逐类审查见 `phase3/metadata-classification.md`。
- `ApiResourceDeclarations` 去掉 229 处相同租户/平台执行点重复实参；`CoreApiResourceDeclarations` 去掉 71 处，共 300 处。显式作用域、两作用域不同执行点及原始凭据检查位置保持原值。初步统计 301 误计了一处 helper 自身，最终数字以源码差分为准。
- API 属性投影按执行点读取最终 `OperationRegistry`，直接展示业务动作、资源类型、属性命名空间与类型。生产组合根延迟注入最终注册表，运行扩展也使用同一路径，不新建另一份动作/schema 清单。
- `HttpResourceView.Variant`、前端 TS 契约与资源管理展开面板同步新增 `tenantOperation` / `platformOperation`。属性类型可展开只读查看，实际对象事实不能由此填写；没有新增权限或写接口。
- 未关联执行点报告 `UNREGISTERED`，不适用作用域报告 `NOT_APPLICABLE`；展示范围固定为 `DIRECT_ENTRY_ONLY`。一个业务命令的全部对象、关联对象和阶段检查，仍由实际执行流程承担。

### 保留的必要校验与审查结论

`OperationRegistry` / `AttributeSchema` 是最终执行与策略发布使用的类型契约，不能由 HTTP 路径或数据库编辑替代。运行模块与代码目录的重复动作、执行点歧义及定义不一致断言保留；仅复用同一 OPERATIONS 的模块包装不等于重复声明。

本轮明确保留对象归属、修订号、原始凭据、可信 PIP、当前来源、租约、审批双方独立性、状态机、最终授权及提交校验。内部/异步动作没有 HTTP 路由仍须注册。`totpRecency`、`recentTotp`、`trustedTotpRecency` 属于不同现有事实契约，未进行合并或改名；schema 含有可信属性也不表示执行时已经满足近期认证。

406 条路由展开为 550 个适用作用域入口，其中 534 个能直接关联业务操作。其余 16 个是调度任务/链派发、重试、停止与节点控制入口（平台/租户各 8 个），其最终业务检查由动态执行流程负责，本轮不为它们臆造一个替代全部检查的单动作。这一集合已由定向测试锁定；新增无法关联的入口必须重新审查。

### 本轮验证结果

- 后端串行 Maven：51 个测试类、215 项，失败/错误/跳过均为 0。覆盖应用 PEP、策略/属性类型、可信事实清除、缺对象归属拒绝、HTTP 准入、实际过滤链 MockMvc 以及资源属性投影；不是所有业务写接口的真实执行验收。
- 新增 11 项后端测试：4 项应用事实边界、4 项最终目录投影边界、3 项 HTTP/业务目录关联边界。未用资源登记成功替代授权允许断言。
- 前端 3 个文件、22 项测试通过，包含资源列表交互、单分支与多分支展示、未知/歧义清除、只读类型属性及作用域隔离。
- 全量前端类型检查仍因既有 `src/api/process.test.ts:40:107` 的 TS2322 失败；本轮文件没有报告类型错误，不能表述为全量类型检查通过。
- 406 条路由所有字段与顺序前后一致，业务操作关联集合一致；快照 SHA-256 为 `d146501c481930891dbd1d7947846f7d32ceb5693634b6dd1a8c2842add50ce0`。
- 已 clean `tiny-access-control` 清除退休别名编译类；规则生成、规则校验、退休源码/编译类门禁通过，真实 DEBUG 重启后再次通过退休门禁。
- 真实 IDEA dev DEBUG：Java 21.0.5，2026-10-23 23:27:55 启动成功，耗时 32.938 秒，Tomcat 9000。真实 SpringLiquibase 报无待执行 changeset，本轮未修改 DDL/seed。Maven 使用主机默认 Java 25、编译目标 21。
- 真实 `platform_admin` 页面 `/system/resource` 的“后端 API 接口”成功加载；展开 `/sys/permissions/{id}`，读到 `permission.detail` → `access:permission:read` → `permission`，10 项 schema 属性中 `permissionEnabled` 为布尔、`trustedOriginalVerificationEpochSecond` 为整数。两作用域操作分别展示，字段来源与只读边界清楚。只读验收未点击删除/修改/授权操作。
- 实际 `tiny_web` 中四张授权表行数及内容摘要前后一致（930 / 43 / 385 / 930）；未修改账号、授予来源、导航授权、业务权限、策略或凭据。正常登录只产生会话及认证审计。

证据目录：`docs/acceptance/http-resource-attributes-20261023/phase3/`。包括 `backend-tests.json`、`frontend-tests.log`、`frontend-typecheck.log`、`route-differential.json`、前后路由及关联快照、逐类边界审查、`startup.txt`、`live-api-attributes.txt`、`api-operation-attributes.png`、授权前后摘要及比较结果。差分脚本记录本机采样过程；日常可重复回归使用下述仓库命令。

```bash
mvn -pl tiny-access-control clean -q
mvn -pl tiny-access-control-web,tiny-platform-boot,tiny-tenant-management-web -am \
  '-Dtest=com.tiny.platform.accesscontrol.application.pbac.*Test,com.tiny.platform.accesscontrol.domain.pbac.*Test,com.tiny.platform.accesscontrol.adapter.web.pbac.*Test,CodeOwnedCarrierHttpBindingOwnershipTest,PolicyPublicationRecentTotpTest,DictControllerApiEndpointGuardRealControllerIntegrationTest,PlatformDictControllerApiEndpointGuardRealControllerIntegrationTest,MenuControllerRbacIntegrationTest,ResourceControllerRbacIntegrationTest,SchedulingControllerRbacIntegrationTest,TenantControllerRbacIntegrationTest' \
  -Dsurefire.failIfNoSpecifiedTests=false test -q
bash scripts/platform/verify-pbac-legacy-runtime-removal.sh
# 在 tiny-platform-ui 目录执行：
npm run test:unit -- packages/access-control-ui/src/pages/resource/CarrierManagement.test.ts packages/access-control-ui/src/pages/resource/HttpResourceAttributesPanel.test.ts packages/access-control-ui/src/pages/resource/OperationResourceAttributesPanel.test.ts
```

## 第四轮：彻底移除 Java API 资源声明目录

2026-10-23，用户指出 `ApiResourceDeclarations`、`CoreApiResourceDeclarations` 仍属于代码硬编码，要求彻底移除。第三轮仅合并重复实参，没有解决登记来源问题；本轮替换实际运行来源，而非给声明类改名。独立 worker 检查持久化加载、异常边界并补充测试，主 worker 完成接线、迁移、过滤链与真实页面验收。

### 实现与边界

- 删除两个生产声明类和生产调用引用，并清理退休编译类。新增 `api_resource_binding` 全局部署属性表，467 两个 changeset 建表并登记原有 56 组、406 条 HTTP 路由。字段包含 HTTP 方法、路径模板、变量类型、两作用域执行点、目标表达式、作用域和凭据准入类型。
- `JdbcHttpResourceBindingSource` 从数据库读取完整快照；`PbacHttpBindingCatalog` 为过滤链和资源管理共同提供目录。启动在真实 Liquibase 完成后校验登记；每次读取先访问持久化来源，再按内容是否相同复用编译结果。一次请求的解析与准入使用同一快照，管理端多步检查固定快照。
- 空目录、读取失败、非法属性、重复或歧义路由均不能回退到旧允许结果。没有 Java 静态目录、CSV 运行时加载或其他兼容兜底；CSV 仅用于正式迁移。测试独立冻结旧快照作为比较基线，不进入生产制品。
- 全局部署属性与作用域内 `api_endpoint` 载体分离，普通载体的启停、编辑与 requirements 写入不能改变全局 HTTP 执行保护。管理页面展示持久化属性，仍为只读部署约束；本轮不声称已提供执行点、凭据模式的在线编辑功能，后续变更须走受控迁移。
- 通用路径解析、真实 MVC handler 归属检查、`OperationRegistry` 类型契约、最终对象 PEP、原始凭据、近期 TOTP 与独立审批继续由执行代码保障。把登记存入数据库不等于将安全执行规则变成任意可编辑字段，也不代表登记即授予业务权限。
- 两个离线载体校验程序改读新采集快照中的 `relations.api_resource_binding`，缺少该表时明确拒绝。旧历史采集包不能直接冒充完整的新快照；不修改历史转换回执，不以代码目录补缺。本轮验证了程序编译，未重新执行历史转换。

### 测试与真实验收

- 本轮最终定向后端报告：39 个测试类、183 项，失败/错误/跳过均为 0。包括数据库加载 12 项、持久化目录 6 项、迁移全字段比较、实际 `DefaultSecurityConfig` 过滤链与真实控制器 MockMvc。不是全部模块的全量测试。
- 补充过滤链测试首次整类运行时，额外触发了 3 项需要 MySQL 的工作流业务夹具，因沙箱禁止数据库套接字连接而未完成，不能算通过。随后仅运行本任务需要的 5 项不写数据库的过滤链方法并通过；没有将无关业务夹具提升权限后写入真实库。
- 前端 3 个文件、22 项通过。此次未重跑全量类型检查，第三轮记录的既有 TS2322 不作已修复声明。
- 两个离线校验程序 Java 21 编译通过。规则源生成与校验、退休源码/编译类门禁通过；真实 IDEA 重启后再次检查无两个退休类残留。
- 真实 IDEA dev DEBUG 使用 Java 21.0.5，2026-10-23 23:45:25 启动成功，耗时 43.266 秒，Tomcat 9000。SpringLiquibase 实际执行 `467-api-resource-binding-schema` 与 `467-api-resource-binding-registration`，均为 EXECUTED。未另起替代后端。
- 真实 `tiny_web` 核验：406 条、56 组，全部字段与迁移一致；数据库身份与 changeset checksum 见 `phase4/database-registration.json`。
- 实际 `platform_admin` 访问 `/system/resource` → “后端 API 接口”，`GET /sys/api-endpoints` 返回 200。展开 `/sys/permissions/{id}` 展示持久化登记 `PermissionRead`、`PLATFORM_OR_TENANT`、`permission.detail`、`{id1}`、HTTP 作用域准入及 `access:permission:read` → `permission` 的类型属性。页面读回和截图已保存；未点击业务修改或授权操作。
- 四张授权表前后完整摘要相同：`role_permission` 930、`role_assignment` 43、`role_navigation_grant` 385、`pbac_grant_condition` 930。没有修改账号、凭据、业务权限、导航授权或发布策略。新增持久化登记属于正式结构/登记迁移；正常登录产生会话及认证审计。本轮未另行核对发布版本号。

证据目录：`docs/acceptance/http-resource-attributes-20261023/phase4/`。`backend-tests.json`、`frontend-tests.log` 为定向结果；`startup.txt` 为真实启动与迁移摘要；`database-registration.json` / `database-bindings.tsv` 为真实库核对；`auth-before.json` / `auth-after.json` / `authorization-comparison.json` 为授权基线；`live-api-attributes.txt` / `persisted-api-attributes.png` 为实际页面；`legacy-removal.log` / `rules.log` 为守卫结果。

复现定向后端门禁（按顺序执行，不与 IDEA 构建并行）：

```bash
mvn -pl tiny-access-control-web clean -q
mvn -pl tiny-platform-boot,tiny-tenant-management-web -am \
  '-Dtest=*ResourceAttributesTest,*HttpResource*Test,*ResourceAttribute*Test,*Binding*Test,*DeclarationTest,NativeHttpPathContractTest,NativeIdentity*HttpTest,NativeDemoUsageAdmissionContractTest,CodeOwnedCarrierHttpBindingOwnershipTest,ResourceOperationLinkageTest,DictControllerApiEndpointGuardRealControllerIntegrationTest,PlatformDictControllerApiEndpointGuardRealControllerIntegrationTest,MenuControllerRbacIntegrationTest,ResourceControllerRbacIntegrationTest,SchedulingControllerRbacIntegrationTest,TenantControllerRbacIntegrationTest' \
  -Dsurefire.failIfNoSpecifiedTests=false test -q
mvn -pl tiny-platform-boot -am \
  '-Dtest=ApiResourceBindingMigrationTest,DefaultSecurityConfigUserEndpointIntegrationTest,WorkflowCancellationSecurityChainIntegrationTest#unscopedAnonymousBusinessRequestsUseActualAuthenticationEntryPoint+cancellationAnonymousPreviewAndCommandRemainUnauthorized+cancellationExactPlatformAndTenantCanReachFinalPepButWriteRequiresCsrf+cancellationUnknownSessionCannotReachFinalPep+cancellationBodylessAndForeignActorInputsCannotReachFinalPep' \
  -Dsurefire.failIfNoSpecifiedTests=false test -q
bash scripts/platform/verify-pbac-legacy-runtime-removal.sh
```

## 第五轮：资源属性驱动的单一 HTTP 准入（2026-10-24）

本轮解决第四轮仍存在的重复执行路径，不是移动包或改名。生产 HTTP 登记仍由数据库提供，最终业务权限仍由应用事务中的 PBAC 执行层裁决。

- 删除 `ScopeAdmissionAuthorizationManager`、`RequestCredentialAuthorizationManager`，统一为 `HttpResourceAdmission`。按登记的凭据模式执行作用域、当前认证、原始 REQUEST 凭据、主体/作用域一致性和原截止期限检查；FINAL_PEP 与 HTTP_AND_FINAL_PEP 的期限检查位置保持原语义，未续签原凭据。
- 作用域类型由资源属性模型持有。HTTP 准入不定义业务动作、对象策略或角色权限，不替代最终 PEP、近期 TOTP、独立审批和业务提交校验。
- 目录先解析唯一匹配，再把此次不可变解析结果交给准入，不再二次读取路径匹配。结果只存在于本次调用，不放入可由调用者伪造的请求属性，也不跨请求缓存。
- 删除未调用的 `matches()`，关闭任意 resolver/manager 的公开装配入口。Binding 只能从资源属性内部构建；测试也不再注入一个与登记属性无关的任意允许/拒绝 manager。
- 完整快照校验统一到 `HttpResourceAttributes.validate`；存储读取检查完整集合但不编译正则。只有新快照编译可执行匹配器，内容未变化时复用编译结果；数据库读取失败仍不回退旧允许快照。不同信任入口保留同源校验，不以去重为由删除完整性检查。
- 三个异常处理器保留各自状态码与适用范围。JDBC 加载仍是技术存储职责，本轮没有为了减少文件数机械搬迁，也不宣称已实现在线编辑部署约束。

验证：最终串行 Maven 定向门禁 34 类、166 项，失败/错误/跳过均为 0。新增“只解析一次请求”和“作用域变化后不能复用匹配结果”两项回归；现有原凭据主体/类型/作用域、截止相等拒绝、歧义拒绝、实际 SecurityFilterChain、菜单/资源控制器最终拒绝测试继续通过。首次编译发现两处测试仍引用退休 Manager 类型，已迁移并完整重跑。本轮未改前端契约，未重复宣称此前前端测试是本轮运行结果。

真实 IDEA dev DEBUG：2026-10-24 00:06:04 启动成功，Java 21.0.5，耗时 35.582 秒，Tomcat 9000；SpringLiquibase 无待执行 changeset。本轮未修改结构迁移或登记数据，未提交账号、凭据、导航、授权或策略变更。规则生成/校验通过，重启后退休源码与编译类门禁再次通过。

证据：`docs/acceptance/http-resource-attributes-20261023/phase5/backend-tests.json`、`startup.txt`、`rules.log`、`legacy-removal.log`。本轮 Maven 命令：

```bash
mvn -pl tiny-access-control-web clean -q
mvn -pl tiny-platform-boot,tiny-tenant-management-web -am \
  '-Dtest=*ResourceAttributesTest,*HttpResource*Test,*ResourceAttribute*Test,*Binding*Test,*DeclarationTest,NativeHttpPathContractTest,NativeIdentity*HttpTest,NativeDemoUsageAdmissionContractTest,CodeOwnedCarrierHttpBindingOwnershipTest,DefaultSecurityConfigUserEndpointIntegrationTest,MenuControllerRbacIntegrationTest,ResourceControllerRbacIntegrationTest' \
  -Dsurefire.failIfNoSpecifiedTests=false test -q
bash scripts/platform/verify-pbac-legacy-runtime-removal.sh
```

本轮真实页面验收：`platform_admin` 登录后打开 `/system/resource` → 后端 API 接口，展开 `/sys/permissions/{id}`；成功读回 `PermissionRead`、`permission.detail`、`{id1}`、`PLATFORM_OR_TENANT`、`access:permission:read` 与两作用域操作属性。证据 `phase5/live-api-attributes.txt`、`phase5/unified-admission-api.png`。仅进行登录及只读页面操作；未用该结果替代写业务的权限测试，未触发 TOTP 绑定或修改认证配置。

两个离线载体校验程序使用新的属性作用域类型并已重新以 `--release 21` 编译通过，结果见 `phase5/offline-validator-compile.txt`；未执行离线授权或转换写入。
