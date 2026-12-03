# JobHandler 扩展与执行生命周期

## 暂停与恢复设计入口

当前契约不支持运行中任务的通用暂停与断点恢复；`cancellable` 不能解释为可暂停或可强杀。
目标能力及任务链控制边界见 [执行控制增强设计](TINY_PLATFORM_SCHEDULING_EXECUTION_CONTROL_DESIGN.md)。
该文档是待实施设计，不代表现有 Handler 或 UI 已支持这些操作。

## 边界

平台提供 `tiny-scheduling-api` 的 `JobHandler` 契约、能力目录、执行账本和结果收敛。业务模块提供 Spring Bean，内部使用自己的 HTTP 客户端、gRPC 生成 Stub、业务服务或受控脚本调用。这里不是可在页面输入任意 URL、Proto 或命令的通用远程执行工具；不新增不受认证保护的回调路由。

现有 `TaskExecutor` BEAN 与登记的 Shell 白名单脚本保持同步执行。新的 `JobHandler` 声明 BEAN/SHELL/HTTP/GRPC 与一个固定的 SYNC/CALLBACK/POLL 结果契约，平台将其注册为 `<mode小写>:<beanName>`。前端仅允许选择当前运行域可见的扩展；未部署 HTTP/gRPC 扩展时对应选项不可用。结果方式是该扩展的真实契约，不是可任意切换的任务参数。改变协议语义时使用新 Bean 名称/版本，不原地改变已有任务的契约。

## 最小业务扩展

实现 `JobHandler` 并注册为 Spring Bean，例如 `reportV1`：

```java
public Capabilities capabilities() {
    return new Capabilities(Mode.HTTP, ResultMode.CALLBACK, true, true);
}
public Set<String> allowedScopes() { return Set.of("PLATFORM"); }
public Observation submit(Invocation invocation, Map<String,Object> params) throws Exception {
    // 业务客户端在部署配置中固定目标地址、凭证、超时和响应判定。
    // 提交 invocation.idempotencyKey()；将 callbackToken 安全传给受信任远端。
    // 根据业务服务实际返回结果，返回 Observation.accepted(remoteJobId)。
    // 如果已得到最终业务结果，则返回 Observation.success(result)。
}
```

上面为扩展方法示意，不是已部署的业务服务。`query(instanceId, attempt, tenantId, remoteId)` 查询最终结果；`cancel(...)` 请求远端取消，只有远端明确已停止时才能返回 CANCELLED。两者都必须有限时、可重入、幂等，不能依赖浏览器 Session 或默认租户上下文。gRPC 异步客户端不等于业务异步：Unary 返回最终结果用 SYNC，返回作业编号才使用 CALLBACK/POLL。

Shell 扩展必须明确列举 allowedScopes，禁止 `*`；脚本应固定路径、参数映射和最小运行账户，不能拼接用户命令。普通脚本继续使用既有内容摘要固定的白名单注册，不因支持新契约而开放任意源码。

## 回调接入

业务的已认证 HTTP/gRPC 入口注入 API 模块的 `JobResultCallback`，调用 `callback(instanceId, attempt, tenantId, token, observation)`，不依赖基础设施实现类。平台验证数据库中的租户绑定和每次执行的随机 256 位秘密；数据库仅存 SHA-256 摘要。token 不在普通查询、任务参数或日志中返回，Invocation.toString 也不包含它。业务入口仍须有自己的路由权限/身份认证、TLS、限流和载荷限制，禁止绕过平台安全链直接开放匿名 Controller。默认未提供公共回调 URL。

回调返回 false 表示凭据、执行归属或结果冲突；重复的相同最终结果可幂等确认。旧 attempt 的回调不会覆盖新的尝试。终态不可被后续回调改写；RUNNING 不回退为 ACCEPTED。结果最大 64 KiB，errorCode 只接受短的稳定大写编码，禁止把凭证/原始远端异常放进去。

## 状态与安全语义

- 提交前持久化 SUBMITTING；受理为 ACCEPTED，远端明确报告运行为 RUNNING，通信结果不明为 UNKNOWN。
- 只有 SUCCESS/FAILED/CANCELLED 是最终业务证据。同步扩展只返回受理信息视为协议不完整，保留 UNKNOWN，不判定成功。
- 原执行实例在等待阶段仍为 RUNNING，摘要显示 `WAITING_RESULT` 和阶段；业务线程结束后不会因为 Future 完成而释放互斥。结果查询使用独立调度线程，不占用原任务执行/派发线程。
- 最终结果与本地提交线程退出都确认后，在数据库事务内完成历史、实例和下游依赖更新，再释放 execution_active。覆盖/取消先请求远端停止，不响应的远端继续占用；超时不是退出证据。
- 如果进程在本地退出确认前崩溃，账本会保持未确认，不能自动推定线程死亡并放行；需要运维确认。没有查询/取消能力且回调丢失的任务也会保留未知状态，而非自动重试产生重复副作用。
- 已确认 FAILED 才进入既有重试策略；回调等待超时目前通过现有“退出未确认”告警暴露，不会伪造 FAILED 或强制解锁。

迁移 272 新建 `scheduling_handler_execution`。该账本保存业务状态，不是 Worker 心跳；不可随失联节点退役一起删除。回退前必须确认没有未收敛执行，并停止新协议写入，不能直接删账本解除互斥。

## 验收入口

`CHAIN_STORAGE_REAL_TEST=1` 的 `HandlerExecutionRealIntegrationTest` 使用真实 MySQL 事务回滚，覆盖回调认证/跨租户/旧尝试、终态幂等、本地退出确认、未知状态、轮询、取消和异步分叉汇合；执行前须通过应用 SpringLiquibase 完成迁移 272。业务接入仍需为自己的 HTTP/gRPC/脚本协议增加真实服务端测试，不能把这些 SPI 测试等同于业务远端已接通。

### 2026-09-13 本地验证记录

- 后端定向门禁 141 项通过，包含真实 MySQL 的 HandlerExecution 与 ChainStorage 测试；前端任务表单/API 定向测试 36 项通过。
- 迁移 272 已由真实应用 SpringLiquibase 执行，最新制品已启动；`verify-platform-local-dev-stack.sh` 通过（复用运行服务、跳过 Maven 构建，登录 Tier 2 未启用）。
- Playwright 使用真实平台登录检查任务页及新建表单，能力目录返回有效契约；未登录请求不能取得能力目录。没有创建或执行业务任务。
- 尚未通过的独立检查：前端全量类型检查存在 Task.vue 的 SelectValue、Sider.vue 的 url 类型问题；API Controller 漂移门禁因两个既有测试配置重复定义 apiEndpointEntryRepository 而无法启动。未开启 Bean 覆盖来绕过此问题。
- 此记录不代表真实远程 HTTP/gRPC 业务已接通，也不替代双 JVM 故障、远端取消及生产网络验收。
