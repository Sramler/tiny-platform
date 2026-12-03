# PBAC V4 项目适配与 Spring Security 7.1.1 未来方向评审（当前不采用）

> 状态：未来方向参考，当前不采用。根据用户 2026-10-18 的决定，本文不作为当前技术选型、实施任务、验收要求或变更授权的依据。
> 生效边界：本文保留历史分析和测试记录；后文的“采用”“必须”“实施顺序”等均属于候选方案内部要求，不代表当前项目已采纳。后续只有用户明确重新采纳并完成评审后，才能据此安排实施；当前继续遵循既有生效契约。
> 日期：2026-10-18；分支目标：sb4；核查基线：HEAD b7b781d5 加当前未提交工作树。
> 上位入口：[权限文档地图](TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md)。最终语义归入 [PBAC 目标设计](TINY_PLATFORM_PBAC_TARGET_DESIGN.md)，任务拆分归入 [任务卡](TINY_PLATFORM_PBAC_IMPLEMENTATION_TASK_CARDS.md)，执行状态只在 [任务清单](TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md) 维护。
> 历史输入：用户提供的《PBAC_V4_统一实施基线_完整版.txt》及当时关于 Spring Security 7.1.1 ConditionalAuthorizationManager 的选型要求；当前采纳状态以上述最新决定为准。

## 1. 两个 Worker 的分工与互审结论

- 语义 Worker：来源关联、四态、查询、字段、账号基线和复合要求。
- 执行 Worker：事务围栏、认证期限、撤权、委托、发布审批与回滚。
- 双方互审确认：不能把已有来源关联、查询拒绝、独立审批和事务锁重写；不能把同步 precondition 当字段执行器；不能将源码存在写成实际验收通过。
- 主线程复核关键源码并执行四组核心测试；本轮未修改业务源码、授权数据或启动替代服务。

## 2. 候选技术选型与职责（当前不采用）

候选方案提出采用 Spring Security 7.1.1 AuthorizationManager SPI 与 ConditionalAuthorizationManager，保留现有 PBAC 内核和应用执行点；此建议当前不采用。

调用结构：

```text
SecurityFilterChain：认证、CSRF、Session/Bearer、可信作用域
  -> 精确 HTTP 元数据匹配
  -> ConditionalAuthorizationManager：认证条件分流
       true  -> 对应领域 AuthorizationManager：准入、作用域和元数据校验
       false -> 显式 denyAll
  -> 应用 PEP：可信来源、对象 before/proposedAfter、策略及真实认证
  -> PolicyDecisionPoint：RBAC 来源条件 + ABAC 属性 + 发布策略 + 强制边界
  -> 对应查询/字段/写入执行器、来源和发布围栏、必要审计
```

RBAC 提供角色分配、继承和权限来源；ABAC 表达来源和策略中的对象、环境及认证条件；PBAC 统一解释。账号本人基线和受限委托是正式来源，不被强制角色前置替代。普通业务的许可策略来自发布版本；本人自服务由 AccountSelfServiceBaseline.effectiveRelease 补入代码拥有的版本化基线 ALLOW，同时保留发布 DENY 和强制约束，不要求额外数据库 ALLOW 才能使用本人基线。

禁止将 hasRole 与独立范围判断直接 allOf 后作为业务最终允许，避免丢失来源关联。禁止以 ROLE_SUPER_ADMIN 为无条件旁路。

### 官方 API 已核实

- 包：org.springframework.security.authorization.ConditionalAuthorizationManager，自 7.1 提供。
- 条件类型为 Predicate<Authentication>，不是对象/请求属性规则引擎。
- whenTrue 必需；whenFalse 未指定时默认 permitAll。本项目受保护入口必须显式 denyAll。
- 本地核对：spring-security-core/7.1.1 的 sources.jar；官方文档：https://github.com/spring-projects/spring-security/blob/7.1.1/docs/modules/ROOT/pages/servlet/authorization/architecture.adoc

二次互审后的局部接线形态（待实施，非当前运行声明）：在现有 RoleDefinitionAuthorizationManager 内部组织条件分流，不在 SecurityConfig 外再套一层。

```java
private final AuthorizationManager<RequestAuthorizationContext> delegate =
    ConditionalAuthorizationManager.<RequestAuthorizationContext>when(
        auth -> auth.isAuthenticated()
                && !(auth instanceof AnonymousAuthenticationToken))
    .whenTrue(this::authorizeScopeAndMetadata)
    .whenFalse(SingleResultAuthorizationManager.denyAll())
    .build();
```

上述为类内部示意：authorize 委托 delegate；authorizeScopeAndMetadata 是私有方法，保留原精确作用域和元数据逻辑，不再次调用 authorize，禁止 whenTrue(this) 形成递归。框架将 null Authentication 交给 false 分支。条件通过不表示 TOTP、资格或对象权限已经满足，后续原检查仍执行。adapter 不得返回 null 表示无决定。

现有生产构造点有 DefaultSecurityConfig.java:129 和 PbacHttpBindingCatalog.java:62；CodeOwnedCarrierHttpBindingOwnership.java:40 使用后者。内部改造使两个入口保持一致；仅在前者外包 CAM 后剥除原 manager 认证判断，会遗漏 catalog 路径。此次是认证条件编排统一，不应宣称它本身增加了 RBAC/ABAC 决策能力。

不能用非平台作为租户分支条件；无效/缺失 scope 必须拒绝。不能把登录、OAuth、首次 TOTP 绑定、补认证、自服务和静态资源全部纳入一个全局条件分支。

## 3. 已有能力及实际边界

### 来源、决策、发布策略

`tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyDecisionPoint.java:59` 按完整 Grant 校验主体、作用域、动作、资源、期限和条件。`:88` 要求 grant 与匹配的允许 policy 均存在。发布 policy 是独立许可上限，不能因 V4 的 ExistsPath 公式将其删除。

`PolicyDecisionPointTest.java:52` 已有跨角色范围拼接反例，结果为 NOT_APPLICABLE。因此 V4 的“必须 DENY”应修为“PEP 阻断，分别验证内部 outcome 和原因”。

当前不同适用 grant 或允许 policy 之间出现 UNKNOWN 会导致整体 INDETERMINATE。SQL 使用 IS NOT NULL 保持一致。这不改变单个条件树内部 FALSE AND UNKNOWN=FALSE、TRUE OR UNKNOWN=TRUE 的三值逻辑。忽略可替代允许路径的 UNKNOWN 会扩大允许集合，不属于普通修复，本轮不变更。

### 查询、复合要求、本人基线

`tiny-access-control-jpa/src/main/java/com/tiny/platform/accesscontrol/infrastructure/jpa/pbac/SqlPolicyQueryCompiler.java:66` 至 `:106` 已实现作用域限制、完整来源条件并集、发布允许条件及拒绝过滤。`:94` 明确拒绝不能执行的行级 obligations。

`tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/user/pbac/JdbcTenantUserQueries.java:77` 及 `JdbcPlatformTenantUserQueries.java:79` 已使用同一谓词计数与分页；不能外推所有导出和聚合。

`JdbcPlatformTenantUserQueries.java:50` 至 `:72` 已复合校验平台域、目标租户状态、目录 list/view，再校验成员查询。无需另建万能复合引擎。

`tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/application/pbac/AccountSelfServiceBaseline.java:24` 至 `:44` 已构造本人来源并保留发布拒绝；`NativeIdentityAuthority.java:47` 已接线。账号自服务与四项可取消的导航授权必须分别验收。

### 执行与事务

`tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/application/pbac/PbacExecutionService.java:72` 明确只接同步前置门禁，不实现字段转换；`:103` 后重查认证/授权变化，审计失败阻止回调。它不单独承诺提交线性一致性。

`tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/role/pbac/JdbcRoleDefinitions.java:80` 至 `:105` 已有发布读取、来源 fence、目标锁、近期认证与提交截止；`:154` 分平台/租户调用来源围栏。

**明确代码事实、运行影响待复现：** `tiny-access-control-spring/src/main/java/com/tiny/platform/core/oauth/security/pbac/JdbcDelegationCurrentAuthority.java:156` 至 `:171` 已校验原始认证、委托、有限同意期限并注册提交检查；`:218` 又使用 observed.plusSeconds(1)，`:235` 进入 snapshot，`:252` 在 beforeCommit 拒绝超时。因此是额外阶段上限与授权有效期混用，不能表述为原授权只有1秒。不得简单调大或删除检查。

### 发布治理

`tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/role/pbac/JdbcPolicyPublicationService.java:76` 已有规范文档摘要、当前提案人来源与认证证据；`tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/application/pbac/PolicyPublication.java:63` 已验证不同审批人及当前双方权限。

本轮所查发布链未发现完整的通用差异/扩权分类报告和产品化回滚入口；此结论限于已查链路，不等于全仓库不存在相关辅助实现。新增前须进一步检索复用。

## 4. 收敛后的实施任务

### I0 契约对齐和入口矩阵（先做）

- 将 V4 覆盖条款融入既有目标文档，不并存 V2 正文和末尾冲突规则。
- 保留来源许可与发布策略上限；精确定义 UNKNOWN 与四态，修正反例状态断言。
- 按实际动作记录：HTTP入口、最终PEP、必要要求、policy/source/object围栏、事务拥有者、认证截止、撤权写入口、一致性等级。
- 现目标已有 C-STRICT/C-BOUNDED/C-PRESENTATION。先将控制面纳入明确严格语义；未核验的动作不猜测 TTL/Δ，不静默变更安全契约。
- 完成条件：首批角色属性、导航授权、策略发布、一个委托动作全部有可追踪入口及撤权排序证据。

### I1 Spring Security 7.1.1 条件接线（最小纵向切片）

- 首改 RoleDefinitionAuthorizationManager 内部，保留 DefaultSecurityConfig.java:129 和 PbacHttpBindingCatalog.java:62 的公共调用方式。
- 使用上文条件 manager；true 私有方法保留精确 PLATFORM/TENANT 和元数据检查，最终 JdbcRoleDefinitions PEP 不变；不更改业务授权集合。
- 分三档验证：原 manager/catalog 的独立预期；实际 DefaultSecurityConfig 的授权 manager 接线；完整 HTTP 请求的认证、CSRF、Session/Bearer。覆盖 null/匿名/未认证、仅密码、准确平台/租户、缺scope、错scope及未知method/path。仅密码是否通过业务操作取决于该操作原有认证要求，不能一律等同匿名拒绝。
- 同时验证业务层无grant、无policy、显式DENY、TOTP过期、来源撤销均不能执行。
- 复用 `tiny-platform-boot/src/test/java/com/tiny/platform/core/oauth/security/ApiEndpointControllerMappingDriftIT.java:334` 的实际配置门禁。它取实际 AuthorizationFilter 的 manager 后直接 authorize，不执行整个 doFilter，因此不能证明 Cookie/Bearer 认证或 CSRF。其预期依赖同一 catalog，还需独立固定的允许/拒绝预期，避免两路同时错误却比较一致。
- 该 IT 会启动 Spring 应用并使用 e2e 配置，运行前核对数据源与迁移，不当作无副作用纯单测。不能用 helper 或 builder 测试冒充完整 HTTP 验收。
- 完成局部后按入口矩阵扩展，保留本人认证管理的原始凭据一致性检查。

### I2 委托窗口与提交顺序

- 核验上述1秒窗口承担的阶段预算/授权有效期职责，基于原认证、原委托、来源和工作负载真实截止及持锁协议修正。
- 先评估复用 `NativeOriginalAuthenticationRiskProvider.guardPhase` 和 `JdbcOriginalCredentialTransactionFence.guardUntil`；两者不替代来源及工作负载期限，不单独扩展为通用巨型围栏。
- 区分执行预算和权限期限；不靠统一放大超时，不续签原始认证。
- 可控时钟反例：超过1秒但真实授权仍有效；真实截止到达；撤销后重授；输入摘要/资源修订变化。
- 并发测试分别控制业务先取得围栏和撤权先提交两个时序；不按响应时间猜测越权。

### I3 查询等价与单个字段场景

- 先验证已有用户列表/COUNT/分页与对象PDP的一致性，逐消费者盘点导出和聚合。
- 选一个实际敏感字段作为首个typed projection场景，定义逐对象读取、掩码、筛选、排序、导出和修改语义。
- 当前SQL编译子集拒绝任何非空 policy obligations，不只是未知ID。先完成执行器和查询计划衔接、参数验证、输出证明，再精确开放支持的子集。禁止注册空gate冒充FIELD_MASK。
- 反例：甲明文乙脱敏、拒绝行不进入COUNT、未知义务、过滤/聚合侧信道、输出失败不泄露原文。

### I4 扩权差异与新发布式回滚

- 复用现有提案/审批/不可变发布，增加类型化差异报告及摘要，绑定base epoch和候选内容。
- 标记新增动作、放宽条件、删除拒绝、范围扩大、字段解敏；无法证明包含关系必须标UNKNOWN，不自动认定安全。
- 回滚将旧内容作为新的候选，经当前双方独立授权和认证审批，产生新epoch，不恢复历史凭据或委托。
- 反例：差异摘要变化、旧提案来源撤销重授、同人自批、新强制约束、并发发布冲突。

### I5 本地真实验收及后续多节点证据

- 本地使用 IDEA DEBUG(dev)、npm run dev 和实际 tiny_web；先记录账号/角色/授权/版本基线。
- 平台与租户各验证正常执行、错误对象/作用域拒绝、同会话撤权生效、恢复；新建角色导航默认显式保存及后续取消不回填。
- 授权变化刷新与账号禁用、密码/TOTP变化强制失效分别验证。
- UI/HTTP已提交测试数据走业务接口补偿，核验关联残留，保留必要审计。迁移必须真实SpringLiquibase启动。
- 通知丢失不必拒绝可权威核验的合法请求；不能取得必需权威状态才拒绝受影响操作。
- 双节点、断库、网络分区、性能及不可逆副作用演练单独提供隔离方案，不能默认在dev进行。

任务映射：I0→原PBAC-01；I1→02/06；I2→05/09/10；I3→04/08；I4→05/07；I5→对应任务验收。此处不新建平行完成状态。

## 5. 本轮实际验证与证据限制

顺序执行，无跳过用例：

```sh
mvn -pl tiny-access-control -am -Dtest=PolicyDecisionPointTest,PbacExecutionServiceTest -Dsurefire.failIfNoSpecifiedTests=false test
mvn -pl tiny-access-control -am -Dtest=AccountSelfServiceBaselineTest,PolicyPublicationTest -Dsurefire.failIfNoSpecifiedTests=false test
```

第一组22项，第二组14项，总36项，失败0、错误0、跳过0。参数 failIfNoSpecifiedTests=false 仅允许无指定测试的反应堆模块，不表示跳过目标用例。

原始输出：/tmp/pbac-v4-core-review-tests.log；/tmp/pbac-v4-baseline-publication-tests.log。它们是本轮临时验证输出，不是永久上线证据。

未运行 MySQL IT、未做本轮 IDEA/浏览器真实业务验收、未做多节点或生产验收。SqlPolicyQueryCompilerMySqlIT 与 JdbcPolicyReleaseStoreMySqlIT 含 CREATE/DROP tp_pbac_UUID，不能默认运行，也不能把其DDL改指tiny_web。源码中已有测试不等于本轮已通过。

历史建议顺序为先交付 I0 + I1 的角色定义纵向切片，同时处理 I2 的确定性窗口反例，再扩展字段和发布治理。该顺序仅保留供未来评审参考，当前不据此启动或安排任务。

## 6. 第二轮双 Worker 复核记录

本轮双方再次只读核查并交换反驳，主线程复核 catalog 第二生产入口、实际配置门禁与窗口代码。未新增运行测试、未改变业务代码或数据库；上文36项属于第一轮证据，未重复宣称为新一轮通过。

- 修正：CAM外层包装改为现有manager内部编排，覆盖两条生产调用路径，减少重复判断。
- 修正：固定1秒为叠加阶段上限，不是唯一授权期限；实际误拒绝尚待可控时钟/真实路径验证。
- 修正：复用已有实际配置授权门禁，补它未覆盖的完整HTTP证据，不另造重复测试体系。
- 保留：来源和发布策略两层许可、四态、保守UNKNOWN、已有对象/SQL一致语义及最终PEP。
- 保留并限定：字段执行器和通用差异报告是所查链路的能力边界，不能据此断言所有DTO泄露或全仓库毫无相关实现。
- 未证实：全部入口围栏完整、全部字段输出安全、固定窗口已造成生产故障、多节点撤权及性能达标。继续按任务逐条取证。

## 7. ConditionalAuthorizationManager 重构稿与官方方向复核

输入：用户后续提供《PBAC_V4_ConditionalAuthorizationManager_重构实施方案_完整版.txt》。两位 Worker 分别核查项目适配和官方演进方向并互审；本节为建议修订，不表示实际代码已接入。

### 官方证据与推断边界（2026-10-18 查询）

- [7.1 新增能力](https://docs.spring.io/spring-security/reference/whats-new.html) 明确列出 ConditionalAuthorizationManager、程序化 MFA 的 when/withWhen，属于已发布能力。
- [授权架构](https://docs.spring.io/spring-security/reference/servlet/authorization/architecture.html) 将 AuthorizationManager 作为请求、方法和消息授权 SPI；条件 manager 是多个组合实现之一，工厂是创建标准 manager 的机制，不是本项目策略引擎。
- [7.2 文档](https://docs.spring.io/spring-security/reference/7.2/servlet/authorization/index.html) 当前标为开发版本；[官方里程碑](https://github.com/spring-projects/spring-security/milestones) 是计划跟踪，不构成未来生产兼容或 PBAC 功能承诺。
- 本轮未找到 CAM 将取代策略内核、查询编译、字段义务或提交围栏的官方承诺。面向未来的判断是基于稳定SPI与职责隔离的工程判断，不是Spring路线图保证。

### 新稿必须修正的内容

1. R1及示例仍为外包现有manager，采用本评审I1的内部CAM方案，覆盖两个生产调用点；不是重复套类。
2. 删除示例 /api/role-definitions/**；采用现有RoleDefinitionHttpMetadata精确method/path，当前实际路径为/sys/roles及其对象入口。不得引入项目禁止的/api伪前缀。
3. “保留白名单”限定为已登记认证协议、静态资源和错误处理专用规则；不得恢复旧业务Guard或租户生命周期路径白名单。
4. 策略上限改为“适用有效策略集”：普通业务使用已发布ALLOW；本人基线允许由代码拥有的版本化策略补入，发布DENY仍有效。
5. 查询公式必须包含来源条件并集与有效ALLOW策略条件并集的交集，再叠加强制范围、拒绝范围和当前UNKNOWN规则；不能只保留来源并集。
6. Grant当前无obligations字段，义务来自命中Policy；不要凭“来源路径有义务”的抽象描述暗中迁移数据模型。
7. “保留现有类”改成“首卡保持已验证安全契约，后续按缺陷和差分证据重构或替换，旧实现同步退出”；不永久冻结类名和结构。
8. R3改为逐入口评估，只有确实存在Authentication条件分流的入口采用CAM；直接AuthorizationManager同样符合官方SPI，不以CAM接入数量衡量架构成熟度。

### 选型结论

合理选择：Spring Security 7.1.1 AuthorizationManager SPI + 必要位置的ConditionalAuthorizationManager + 框架无关的RBAC来源/ABAC策略内核 + 当前事务执行边界。

不合理选择：为了框架路线预测把全平台权限改成CAM条件树，或保持所有旧判断不动只增加包装层。前者丢失查询/提交语义，后者增加重复与技术债。

标准MFA因子能力若后续采用，必须先与项目原始认证证明、TOTP验证时间、GLOBAL凭据及强制失效语义做等价适配，不能复制旧authority并以当前时间重新构造近期性。显式.access(manager)也不能假定自动被全局AuthorizationManagerFactory改写；需核对具体接线及测试。
