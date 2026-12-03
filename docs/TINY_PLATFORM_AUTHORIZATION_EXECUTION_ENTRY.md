# 授权执行入口与业务接入

## 两个检查阶段

Spring Security 的 HTTP `TinyAuthorizationManager` 根据持久化 API 绑定解析执行点，并校验认证、当前作用域及适用的原始凭据协议。HTTP 返回允许，表示可以进入控制器，不代表允许修改某个对象。

业务事务加载并围栏保护目标对象、当前授权来源和策略版本后，执行最终对象授权。`TinyObjectAuthorizationManager` 适配 Spring `AuthorizationManager<Invocation>`；它只委托既有 `PbacExecutionService`，没有另建允许规则或策略计算器。资源管理的业务事务调用标准 `verify(authentication, invocation)`，拒绝由 Spring `AuthorizationDeniedException` 携带原策略原因输出；不保留同名管理器的自定义 `execute` 旁路。应用层内部和异步执行继续复用同一个 `PbacExecutionService` 内核，不另建策略计算器。所有调用必须留在所属事务中，不能缓存一个 `true` 再跨事务执行。

例如 GET `/sys/api-endpoints/11`：登录和 PLATFORM 准入通过后，仍要检查当前主体对接口11的查看权限及对象条件。路由已登记、按钮可见或 HTTP 阶段允许，均不能替代这一步。`TinyAuthorizationManagerTest.acceptedHttpRequestStillCannotExecuteAnUnauthorizedObject` 验证了 HTTP 允许但对象执行被拒、回调次数为0。

## 业务模块提供什么

使用 `PbacExecutionService.forObjects` 时，业务模块提供两个可信端口：

- `AuthoritySource`：当前主体、作用域、来源、发布策略、权威版本、来源期限及认证事实期限。
- `TargetSource`：当前目标稳定标识及从数据库对象取得的类型化事实。

这两个端口不能直接接受请求中的主体、策略、允许结论或对象事实。公共实现从当前 `OperationRegistry` 推导业务动作和资源类型，统一构造请求、快照和相关事实期限；注册表仍来自正式数据配置，不在 Java 中增加客户权限规则。

每次外部执行要求完成后重新加载两个端口，重新检查身份、来源和对象。未被适用规则引用的旧认证事实不能缩短期限。来源过期、对象不匹配、配置版本变化、显式拒绝和属性类型错误仍拒绝。

事务调用必须提供提交期限围栏；Spring 的 `commitFence(clock)` 在 `beforeCommit` 再检查。它不代替业务模块已有的来源锁、对象锁、并发撤权和修订号检查。普通查询的来源谓词也不由这个适配器替代。

本轮实际接入：`MenuTransaction`、`CarrierTransaction`、`TenantRoleAssignments`。其他业务现有 `SnapshotSource` 接口继续工作，不能据此声称所有业务已迁移。新增能力应优先使用公共对象入口；内部或异步委托仍须提供对应可信来源，不能借交互会话代替委托协议。

## 配置与动作的统一流程

HTTP 接线采用 [Spring Security 官方数据库策略示例](https://docs.spring.io/spring-security/reference/servlet/authorization/authorize-http-requests.html#_use_an_authorization_database_policy_agent_or_other_service) 的 `authorizeHttpRequests(...anyRequest().access(manager))`。`Authentication` 来自 SecurityContext；接口到执行点、执行点到动作来自正式数据配置，业务模块只提供已实现的执行点与可信事实类型。

资源管理、角色授权与实际业务调用共同使用以下关系：

1. 按钮 requirements 指定业务动作；API 关联记录用途、当前或独立动作，以及必要时所选执行点。
2. 编辑内容的 `GET .../{id}/edit` 与保存接口映射同一编辑动作，复用该动作的数据范围。独立 `GET .../{id}` 继续使用查看动作；不会由编辑权推导独立查看权。
3. 一个 API 承载多种命令时，`api_resource_execution` 逐项登记实际执行点；关联必须明确选择。数据库登记必须与业务命令分派契约一致。HTTP 不读取请求体猜权限，也不拿首个命令冒充整个接口。
4. 角色授权按所选执行点解析完整必要条件。既有显式拒绝、独立前置、固定范围及授予上限不变；已被当前动作满足的 OR 分支归约，不重复要求其他命令权限。
5. 最终业务事务加载当前对象和有效来源，再检查同一动作的对象范围及实际变更。编辑读取不制造拟修改事实；依赖未来输入的条件尚不可证明时保持拒绝，不能借编辑读取放宽数据范围。

运行记录及本轮验证边界见 [配置驱动授权验收](./acceptance/configured-action-authorization-20261109/README.md)。

## 客户如何配置

策略发布页默认用表格、规则表单和递归条件编辑器操作：选择已登记动作、配置作用域、允许或拒绝、对象条件；账号基础能力单独展示开关和条件。动作目录及执行支持保持只读。新规则默认拒绝且条件不满足，必须明确修改。

JSON 保留在折叠的高级入口，用于高级审阅与文档编辑；不会强迫普通编辑从整份 JSON 开始。它仍通过原服务端结构、属性类型、配置修订和独立审批校验，前端表单不能创造新的执行能力或直接发布。

编辑只更新本地草稿。后台列表刷新不覆盖草稿，提案基准版本取自草稿；旧版本冲突交给正式接口拒绝，不能自动换成最新版本提交。未变化的操作目录和基础能力配置不重复放入提案。审批详情复用只读表单，并保留原始文档审阅。

二次验证沿用资源安全配置和通用挑战组件。验证成功不自动重放，原草稿保留，用户再次确认才提交；没有发布或授予动作的页面验收不能当成真实写入验收。
