# 调度通用执行适配器

本模块不依赖 examples，也不包含 MySQL 卸载业务。调度 starter 引入本模块；SSH 目标由
starter 的 `tiny.scheduling.ssh.targets` 部署白名单组装为通用 `JobHandler`，再由宿主当前的
执行器注册桥接发现，仍走统一执行账本、回调与轮询处理。

## 已提供

- `BeanJobHandler`：同步 Java 业务函数便捷入口，以及 BEAN 业务委托的 SYNC/POLL/CALLBACK、查询、取消、检查点暂停/恢复控制适配；运行域取包装器与业务委托交集。
- `RemoteJobHandler`：HTTP / GRPC / SHELL 的统一提交、查询、取消契约；仅展示构造时明确声明的能力。暂停/检查点恢复仍由 `JobControlHandler` 扩展，不虚构支持。
- `HttpJobExchange`：固定 HTTPS 目标、有限超时、禁止跳转、1 MiB 响应上限。显式测试开关只允许 127.0.0.1 / ::1 明文 HTTP。
- `GrpcJobExchange`：`tiny.scheduling.v1.Job/Execute` unary 方法，protobuf `StringValue` 内承载 JSON。Channel 的 TLS、认证及生命周期由部署配置管理。不可将明文测试 Channel 用于生产。
- `SshJobExchange`：固定目标、主机 SHA256 指纹校验、用户名+密码或用户名+私钥（可带私钥口令）、固定命令与 JSON 标准输入、输出限制、连接/认证/执行截止时间。不使用任务参数拼接命令，不自动降级认证。
- `JobTracingHeaders`：通过官方 Micrometer `Tracer` / `Propagator` 注入 W3C 追踪头，过滤 baggage；不会用执行实例 ID 生成 Trace ID。
- `ObservedJobExchange`：为每次提交、查询、取消创建并结束独立 CLIENT span；异常标记当前调用，不让异步任务长时间占用同一 span。

## 配置与边界

当前入口是受控部署配置 / Spring `@Bean`，尚未增加前端连接配置表单、凭证库及凭证权限 API。密码供应器、私钥路径必须来自受保护配置或凭证服务，不存入任务参数；不要在供应器实现中记录密钥。`AuthorizedKeysFile` 是 SSH 服务端配置，平台选择的是 `PRIVATE_KEY` 认证。

SSH 目标可声明 `connection-file`（执行时读取固定主机指纹、用户和私钥）或直接声明
`host`、`port`、`username`、`fingerprint`、`authentication`、`key-path` / `password-env`；
还必须声明 `command: tiny-job-<白名单名>` 和 `scopes: [PLATFORM]` 或具体租户域。
任务参数只能包含部署侧 `allowed-parameters` 指定的业务字段及调度器的 `batchDate`；
任务参数不能指定目标主机、认证、脚本路径或命令。介质离线时 Handler 仍注册，连接阶段
确定未提交远端命令则返回 `SSH_PRE_SUBMIT_FAILED`，不能长期停在 `PENDING`。

### BEAN 同步、异步与控制

同步函数仍使用 `new BeanJobHandler(scopes, validator, (invocation, parameters) -> result)`。
异步业务使用 `new BeanJobHandler(scopes, validator, businessHandler)`，其中业务 Handler 声明 BEAN + POLL/CALLBACK 并返回业务执行 ID；查询和取消结果必须返回同一业务执行 ID。回调通过 `JobResultCallback` 携带 invocation 的实例、尝试、运行域和凭证，平台账本负责认证、幂等及旧尝试拒绝，适配器不自行维护另一份完成状态。

业务实现 `JobControlHandler` 后，适配器支持请求暂停、查询控制进度、带检查点恢复、请求终止。校验包括命令 ID、完整 execution identity（含 epoch）、命令与确认状态、检查点 schema、恢复 invocation 归属。保留 ACCEPTED/IN_PROGRESS/UNKNOWN，不强行转换为 PAUSED/CANCELLED。同步与异步可以分别声明控制能力，禁止声明共享 JVM 任意线程的 ISOLATED_KILL。

**运行时边界**：HandlerExecutionService 已调用 query/cancel 并接收回调。HandlerControlService 持久化控制命令，由 Worker 调用 requestPause/resume/observeControl；迁移 282 增加控制账本、执行 epoch 和输入摘要。本地 SpringLiquibase 启动已验证迁移。恢复校验实例、尝试、运行域、epoch、检查点 schema 和输入摘要，并轮换回调凭证。入口受 `scheduling.execution-control.enabled` 控制，默认关闭，本地验收可显式启用；不得仅凭适配器测试启用生产控制。

任务日志详情已接入控制面板：只读能力查询、后端 allowedActions、独立终止权限、原因与确认、历史尝试只读。恢复入账和实际派发均获取任务链根运行锁，父链暂停时禁止节点恢复；已确认退出的检查点暂停不再阻塞 DRAIN，但仍保留任务逻辑互斥。同步恢复使用独立有界线程池，不阻塞暂停/终止协调。控制状态变化写入执行时间线，不记录检查点或凭证。

跨 Worker 恢复仅接受 `checkpointPortable=true`、已确认 PAUSED 且 `local_exited=true` 的持久化检查点；默认不可迁移。UNKNOWN/未确认退出不会因心跳超时自动接管或重新提交。当前真库用例验证的是重建协调器及改变 Worker 身份，不等于已完成真实 JVM 故障演练。

同步恢复确认 `ControlObservation.result` 必须携带最终 `Observation`，否则保留待确认状态；异步仍通过 POLL/CALLBACK 完成。成功回调先于恢复响应到达时，不将已完成业务误报为恢复拒绝。运行结果与控制结果仍分开记账。

`RemoteControlJobHandler` 为 HTTP/gRPC/SSH 共用的显式控制适配器；三个 transport 实现 JobControlExchange。仅声明实际支持的控制能力，普通脚本或接口不会自动获得暂停/恢复能力。控制受理不等于业务停止；没有有效暂停命令的 JobPausedException 保留为 UNKNOWN，不释放互斥。

将适配器组合为 `new RemoteJobHandler(capabilities, scopes, exchange, validator, tracingHeaders)`；`scopes` 必须明确配置 `PLATFORM` 或 `TENANT:<id>`，远端适配禁止通配。参数 validator 不得执行网络 I/O；必须按具体业务 schema 拒绝非法字段。认证成功不能替代远端对执行身份、租户、幂等键的校验。

启用平台标准 tracing 时，将 `exchange` 包装为 `new ObservedJobExchange(tracer, propagator, mode, exchange)`；它会在当前远端调用 span 内注入上下文。HTTP transport 独立注册 Bean 并随容器关闭，gRPC Channel 由部署层关闭。未注入追踪组件时不伪造诊断 ID。

`Request` 将 `context`（平台执行上下文）、`parameters`（业务输入）、`tracing`（当前诊断调用上下文）分开；另携带实例、尝试、幂等键及远端执行 ID。只在 CALLBACK 提交时传回调凭证，日志字符串不包含凭证或业务输入。查询/取消必须返回相同 remoteId。HTTP 将 tracing 放请求头，gRPC 放 Metadata，SSH 通过 JSON 信封传递。

远端响应为 `JobHandler.Observation` JSON：phase、remoteId、result、errorCode。HTTP 200、gRPC 正常返回、SSH 退出码 0 都不能单独代表业务 SUCCESS。SSH 建连/认证阶段确认命令未提交时使用 `SshPreSubmitException`，宿主可安全记为失败；命令通道打开后发生的传输异常仍由执行账本保留未知结果，适配器不自动重试提交。取消返回 ACCEPTED 时仍需等待远端退出确认。

本模块未实现任意第三方协议的自动识别；第三方服务可实现 `Exchange` 或 `JobHandler`。上游输出映射、运行输入覆盖规则继续由编排层处理，传输层不再次合并参数。完整持久化追踪恢复、Span Link、任务/节点全部身份扩展和前端配置尚需后续接入验证，不能以本模块单测宣称已完成。

## 示例收口与验证

MySQL `SshExportHandler` 已复用本模块 SSH 通道，只保留业务参数、制品和远端 ID 校验。MySQL 示例 HTTP/gRPC 的专用业务服务协议尚未切到统一 Job 协议，不将它们冒称通用适配器验收。

定向测试（顺序执行）：

```sh
mvn -pl tiny-scheduling/tiny-scheduling-executors -am \
  -Dtest=RemoteJobHandlerTest,HttpJobExchangeTest,GrpcJobExchangeTest,SshJobExchangeTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

测试为无业务数据库的契约与本机临时端口传输测试。真实页面、完整本地业务链和集群回归是另外的验收层；本轮未以已有旧制品通过记录替代新代码验收。

2026-09-21 本轮验证：本模块 13 项测试、示例参数/装配 5 项测试通过，零失败/跳过；调度 starter 同 reactor 编译通过。SSH 实测密码和私钥两种认证成功、错误主机指纹拒绝；HTTP 禁止重定向；gRPC 真实本机往返；追踪测试覆盖 span 成功/异常结束与 baggage 过滤。测试服务和临时密钥自动回收，未变更业务数据库或集群镜像。

BEAN 续验：新增 14 项适配契约测试，合计 27 项模块回归通过，调度 starter 同 reactor 编译通过。覆盖异步提交/轮询、回调凭证透传及缺失拒绝、取消仅受理、暂停确认、检查点恢复、旧 epoch/错尝试/跨租户/错 schema 拒绝、运行域交集和禁止共享 JVM 强杀声明。BEAN 控制测试使用业务委托测试替身，尚非真实数据库协调器或页面暂停恢复验收。

2026-09-21 本地控制续验（不是生产交付结论）：

- 本机 dev-stack 校验通过，迁移 `282-handler-control-ledger` 由真实 SpringLiquibase 执行，前后端 HTTP 就绪。控制入口仍默认关闭，未部署或修改集群应用。
- BEAN 控制适配 15 项、远端控制契约 9 项定向测试通过；拒绝旧 epoch、输入摘要变化和不匹配远端确认。
- `HandlerExecutionRealIntegrationTest` 真 MySQL 10 项通过，包括暂停保留互斥、恢复 epoch 递增和回调令牌轮换、旧令牌回调拒绝、最终成功释放互斥，以及无命令暂停信号保持 UNKNOWN。业务执行器为测试替身，不代表 HTTP/gRPC/SSH 实际业务完成。
- 真库测试发现并修复 Connector/J DATETIME 返回 LocalDateTime 引起的控制派发失败。测试事务回滚后，`handler_it_%` 任务与 `actor=test` 控制账本记录均为 0。
- 未触碰历史隔离实例 1420；四模式真实业务、页面控制、重启恢复与任务链屏障仍需继续验收，不能将以上 34 项定向测试写成四模式生产验收通过。

后续增量验证：BEAN 16 项、远端控制 9 项、真实本机 HTTP/gRPC/SSH 控制往返 3 项、SPI 5 项、真 MySQL 控制 14 项通过；页面组件 7 项与 `vue-tsc --build` 通过。另通过方法权限允许/拒绝及跨范围查找拒绝测试。上述远端服务是协议夹具，不是 MySQL 卸载业务；已有 SSH Pod 的 `tiny-export-v1` 脚本尚不支持控制协议。仍需落实实际四模式业务检查点、无重复/遗漏断言及真实进程重启验收，不能标记生产可交付。
