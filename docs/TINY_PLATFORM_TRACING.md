# Spring Boot 4.2 标准链路追踪

适用于 tiny-platform 的 sb4 分支。根 POM 使用 Spring Boot 4.2.0，BOM 管理 Micrometer 1.18.0、Micrometer Tracing 1.8.0 和 OpenTelemetry 1.68.0。

## 4.2.0 升级口径

- 继续采用 W3C 上下文传播、默认 `traceId` / `spanId` MDC 键和 Spring/Micrometer 观测约定。Boot 4.2 新增的 `management.tracing.mdc.trace-id-key` 和 `management.tracing.mdc.span-id-key` 保持默认值，以匹配项目 Logback pattern。
- `management.observations.conventions=open-telemetry` 是可选切换。采用前应核对受影响的 span、指标名、标签和仪表盘查询。
- `management.tracing.baggage.tag-fields` 在 OpenTelemetry 下会把指定的入站 baggage 写为 span 属性。项目的 `X-Correlation-Id` 继续走独立业务关联契约，敏感身份信息不得配置为追踪 baggage 标签。
- 请求 ID、业务关联 ID、响应头、审计脱敏与持久化仍由项目实现。自定义执行器继续使用 `ContextPropagatingTaskDecorator`。

参考 [Spring Boot 4.2 发布说明](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.2-Release-Notes#observability-improvements)。

## 标识契约

| 标识 | 来源与用途 |
| --- | --- |
| traceId / spanId | 官方 Micrometer Tracing + OpenTelemetry；有效 W3C traceparent 延续远程父上下文，无有效父上下文时创建新 trace |
| correlationId | 前端 app_correlation_id 会话存储；通过 X-Correlation-Id 传递，只作业务日志关联，不用于鉴权或 tracing 父子关系 |
| requestId | 后端为每次请求生成；X-Request-Id 响应头 |
| clientRequestId | 客户端 X-Request-Id，和后端 requestId 分开记录 |

响应 X-Trace-Id 是本次请求的实际 traceId；不回写前端会话。X-Correlation-Id 响应回显经过校验的业务关联 ID。
旧 X-Trace-Id、trace-id、B3 请求头和 trace_id query 不再被项目 Filter 解析；CORS 不再允许旧追踪请求头。
前端工具改为 utils/correlationId.ts，不提供旧 traceId.ts 导出别名，不迁移 app_trace_id 存储。
前端路由自身的 404 使用 correlationId；后端错误使用响应实际 traceId，无响应 ID 时不伪造。
业务 correlationId 记录在日志 MDC 与 Span 的 client.correlation_id 属性中，不新增审计表列；审计表 trace_id 保存实际 traceId。

## 实现边界

- 引入 spring-boot-starter-opentelemetry，所有版本由 Boot BOM 管理。
- Boot HTTP observation Filter（最高优先级 + 1）先建立 scope，项目日志 Filter（+ 2）读取当前 Span，随后进入 Security。
- 未建立 HTTP observation scope 的请求仅通过官方 Tracer API 建立局部 http.request.log Span，不解析或生成自定义 tracing ID。
- 日志包装、脱敏、Security 拒绝审计、请求属性与响应头由项目保留；trace/span MDC 不再由项目 Filter 设置或清空。
- HTTP 审计记录 server span。同一请求内的 Security、业务和异步子 span 共享 traceId，各自保留实际 spanId。
- ContextPropagatingTaskDecorator 保留；SLF4J accessor 只传播业务 MDC，trace/span 交给官方 accessor，避免父 spanId 覆盖子 Span。
- 应用 `taskExecutor` 使用显式任务装饰器传播追踪与业务日志上下文，保留有界队列、拒绝和关闭策略。
- 原生导出同步生成和下载在 `nativeExportResponseExecutor` 恢复请求 span、`requestId` 和 `correlationId`。后台导出线程使用作业自身的 span。两个线程池的授权按已固化的委托或输出凭证执行，认证与租户上下文保持隔离。
- 日志 MDC 中的租户字段不是 TenantContext 或 SecurityContext 的传播方案。
- Camunda、Quartz 等跨数据库/重启的异步执行不在此次范围；线程装饰器不解决持久化任务关联。

启用 `dev` 且未启用 `prod` 时，控制台显示调用方法和行号，普通文件同步写入。其余情况使用异步文件输出，控制台省略调用位置，两个异步 appender 均关闭 caller data。`dev` 和 `prod` 同时启用时，日志输出采用 `prod` 策略。各环境保留追踪 MDC，认证审计同步写入独立文件并输出至控制台。

应用服务名统一为 `tiny-platform`。默认日志文件为 `logs/tiny-platform.log`、`logs/tiny-platform-error.log` 和 `logs/tiny-platform-audit.log`，滚动归档沿用对应前缀。部署可以通过 `APP_NAME` 覆盖文件名前缀，通过 `LOG_PATH` 覆盖日志目录。仓库内的历史日志保留原名，按原目录结构存入 `logs/legacy-oauth-server/` 的切换批次目录。

### 生产日志采集

`prod` 的控制台、主日志、错误日志和认证审计日志使用 Spring Boot 的 ECS JSON 编码，每条事件占一行。采集端按 JSON 解析，并以 `service.name=tiny-platform` 和顶层 `traceId`、`spanId` 建立日志与追踪的关联。业务 MDC 白名单还包括 `requestId`、`correlationId`、`activeTenantId`、`userId` 和 `clientIp`。异常堆栈位于 `error.stack_trace`。开发日志继续使用键值文本。

`standard` 和 `standard-extend` 的生产路径为 `/var/log/tiny-platform`，由独立的 `app-logs` 卷提供写权限。容器继续以非 root 运行，根文件系统只读。该卷使用 `emptyDir`，Pod 删除时会清除。跨 Pod 留存通过集中采集实现，采集控制台即可覆盖认证审计事件。若同时采集文件，采集端需避免对同一事件重复计数。文件滚动的时间和容量上限仅在本地卷生命周期内生效。

### 持久任务的追踪关联

- 提交时保存当前 span 的 W3C `traceparent`。后台执行开启独立 trace，并通过 OTLP Span Link 指向发起 span。每次执行独立采样。排障时可用导出 `jobId`、调度 `instanceId` 与尝试编号、工作流 `processInstanceId` 与作业 ID 定位执行 span。
- 原生异步导出在任务提交事务写入关联。调度手动触发、编排和显式重试写入关联，后台派发与实际任务执行共享同一执行 trace。Camunda 在 `asyncBefore` / `asyncAfter` 作业入队时写入关联，成功或取消时随作业删除。
- Liquibase 613 添加导出和调度的可空来源列，以及 Camunda 作业关联表。既有作业和无提交 span 的作业仍会创建本地执行 span。追踪字段仅用于可观测性。

## 配置

默认启用标准 tracing，根请求采样概率 0.1；有效远程父上下文遵循父采样决策。
未采样请求仍有实际 traceId/spanId；采样决定是否记录导出，不用于判断请求是否具有追踪标识。
默认关闭外部 OTLP 导出，避免向未经配置的端点发送数据。启用时使用部署环境变量：

```sh
MANAGEMENT_TRACING_EXPORT_OTLP_ENABLED=true
MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT=https://collector.example/v1/traces
```

Collector 地址、认证和 TLS 由部署环境注入；本次不配置生产 Collector 或采集凭证。
当 Collector 使用私有 CA 时，为追踪导出单独绑定 PEM truststore。下面的环境变量示例只信任指定 CA，Collector 证书的 SAN 需要匹配 endpoint 的主机名或 IP。

```sh
MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_SSL_BUNDLE=collector
SPRING_SSL_BUNDLE_PEM_COLLECTOR_TRUSTSTORE_CERTIFICATE=file:/etc/tiny-platform/collector-ca.pem
```

多个信号共用 Collector 时，可在 `management.opentelemetry.otlp` 设置 `endpoint`、`headers` 和 `compression`。各信号的专用设置优先，headers 按键合并。共用 HTTP endpoint 使用 Collector 基础地址，Boot 自动附加对应的 `/v1/traces`、`/v1/metrics` 或 `/v1/logs`。仅导出 traces 时可沿用上面的信号专用 endpoint，避免共用地址被日志导出器采用。
如果 OTLP 追踪或日志导出器使用 SSL bundle，4.2.0 会拒绝带 `options.ciphers` 或 `options.enabled-protocols` 的 bundle，部署时须检查实际使用的配置。
starter 还带入 OTLP metrics registry，因此同时显式设置 management.otlp.metrics.export.enabled=false，避免额外的默认指标外发；不改变已有指标采集与 Actuator 端点。
只关闭导出应使用 MANAGEMENT_TRACING_EXPORT_OTLP_ENABLED=false，不要用关闭整个 SDK 代替导出开关。
删除 http.request-log.trace-id-fallback-strategy 与 trace-id-query-param-allowed-path-fragments；它们不再有实现。
业务 ID 是高基数信息，不添加到 Micrometer 指标标签，不将敏感身份信息自动传播为 baggage。

## 验证

定向后端命令（同模块串行）：

```sh
MAVEN_TEST=OfficialTracingDefaultsTest,OfficialTracingHttpIntegrationTest,CoreOauthConfigCoverageTest,HttpRequestLoggingInterceptorTest bash scripts/platform/mvn-platform-boot-gate-sequential.sh
```

日志 profile 回归可单独执行 `mvn -pl tiny-platform-boot -am -Dtest=LogbackProfileTest -Dsurefire.failIfNoSpecifiedTests=false test`。测试在独立 JVM 加载真实 Logback 配置，核对配置状态、文件分流、异常堆栈及 MDC 字段。

OfficialTracingHttpIntegrationTest 使用随机本地端口、真实 Tomcat / Boot tracing / Security / 项目线程池和 OTLP HTTP exporter，审计持久化使用内存 sink。它验证 `taskExecutor` 和 MVC Callable 传播追踪及业务 MDC，并通过真实原生导出线程池验证响应线程传播追踪字段，以及后台线程隔离请求上下文。测试自行创建导出所需的私有 scratch 目录。
该测试不是完整业务应用或 MySQL 验证，也不使用会禁用项目日志 Filter 的 e2e profile。
Filter、配置属性、落库服务和线程上下文的单测分别位于 `tiny-audit/tiny-audit-spring` 和 `tiny-identity-access-oauth-server`，随各自模块运行。

前端：在 tiny-platform-ui 执行：

```sh
npm run test:unit -- packages/ui-infrastructure/src/utils/correlationId.test.ts packages/ui-infrastructure/src/utils/request.test.ts src/api/security.test.ts src/router/index.test.ts src/views/exception/404.test.ts
```

本地真实验收复用已启动的 IDEA DEBUG（`dev`）后端及其实际配置的 `tiny_web`。测试前核验同一次启动的 Boot 版本、profile、监听端口及实际数据库。等待应用完成启动并进入就绪状态后再发探针。Tomcat 开始监听时，Spring 上下文仍可能在初始化，日志 MDC 尚未就绪。环境自举入口见测试手册。

真实 HTTP / MySQL 定向验收（显式选择共享本地 dev 环境；应用须保持运行）：

```sh
node scripts/platform/verify-tracing-real-http.mjs
```

从环境读取 DB_PASSWORD（或 E2E_DB_PASSWORD），其余连接参数支持 DB_HOST / DB_PORT / DB_USER / DB_NAME 及对应 E2E_DB_*；默认访问 127.0.0.1:9000 和本机 tiny_web，可用 TRACING_BASE_URL 覆盖 HTTP 地址。探针默认核对审计服务名为 tiny-platform，自定义服务名通过 TRACING_EXPECTED_SERVICE_NAME 指定。
脚本验证 W3C 已采样/未采样父上下文、旧头忽略、无效上下文、匿名 401，并等待异步审计真实落库；只输出脱敏 ID 证据，最后按本次捕获的精确 request_id 删除测试 HTTP 审计行，不改业务数据。它不负责启停服务；dev-stack 脚本退出时会关闭其自启动的后端，单独续验须明确服务生命周期拥有者。
使用脚本输出的 `requestId` 在本轮应用日志中查找 `REQ_LOG`，逐条核对日志和 HTTP/MySQL 的 `traceId`、状态及审计来源，同时检查日志前缀的 MDC `traceId`、`spanId`。日志的 span 可能是子 span，按有效 ID 和所属 trace 验收。保留日志作为验收证据。

验收 Collector 时，在本机回环地址启用 OTLP/HTTP TLS 接收器和 traces 文件导出，将应用的 traces endpoint 指向该 HTTPS 地址。用临时 CA 签发带正确 SAN 的服务端证书，通过上述 SSL bundle 加载 CA。应用就绪后运行同一探针脚本，用 MySQL 审计的 `trace_id` 与 `span_id` 在 Collector 输出中定位 `SERVER` span，核对 HTTP 状态和采样结果。若将根请求采样临时设为 0，只有带已采样 W3C 父上下文的测试请求应导出 server span。

### 结构化输出与新服务名复验（2026-12-01）

- 顺序门禁通过 15 项测试。生产控制台和三个文件均可逐行解析为 ECS JSON，包含应用服务名、追踪字段及异常堆栈，未列入白名单的 MDC 字段被过滤。开发文本输出和认证审计分流通过回归。
- IDEA DEBUG 的 `dev` 实例复用本机 `tiny_web`，以 PEM SSL bundle 信任回环 Collector 的测试 CA。5/5 条 HTTP 响应、`REQ_LOG` 和 MySQL 审计一致。两个采样服务端 span 的 traceId、spanId、状态均与审计一致，Collector 资源及审计的服务名均为 `tiny-platform`。三个未采样服务端 span 均未导出。两轮探针共 10 条审计按精确 requestId 清理，复核残留为 0。
- 验收覆盖本地 TLS、生产输出格式与两个工作负载清单的卷配置。生产 Kubernetes 集群的实际挂载与集中采集仍需对应环境验证。

### 4.2.0 本地验证（2026-11-30）

- 基线为 `sb4` 工作树，HEAD `b7b781d5`。IDEA DEBUG 启动日志确认 Spring Boot 4.2.0、Spring Framework 7.1.0、`dev` profile、Tomcat `127.0.0.1:9000` 可达及实际连接本机 `tiny_web`（MySQL 26.10.0）。SpringLiquibase 显示 704 个已执行变更集，本轮无待执行变更。
- 原保存配置完成启动耗时约 485 秒。为缩短等待，验收在同一 IDEA 配置的第二次 DEBUG 进程中执行，仅该进程通过 `CAMUNDA_BPM_AUTODEPLOYMENTENABLED=false` 跳过 Camunda 资源自动部署。Camunda 引擎仍启动，追踪配置沿用项目默认值。
- 应用就绪后，真实 HTTP/MySQL 探针退出码为 0，五类全部通过。`GET /csrf` 的已采样和未采样 W3C 均沿用父 traceId，旧追踪请求头及查询参数被忽略，无效 W3C 产生新 traceId。匿名 `GET /sys/users/current` 返回 401 并保留有效 W3C traceId。业务 `X-Correlation-Id` 独立回显。
- 按 `requestId` 核对 5/5 条 HTTP 响应、`REQ_LOG` 和 MySQL `http_request_log`。三处 traceId 一致，日志和数据库状态一致，审计来源均为 `micrometer`。日志 MDC 有对应的 traceId 和有效的 spanId，首个请求的业务 correlationId 同时出现在日志前缀。可在历史归档的 `oauth-server.log` 搜索样本 `requestId=0ecf2f33800445e9b8dfd83f1e739d66`。
- 启动窗口的首轮五条请求也通过了 HTTP、审计落库及日志正文核对，但 `REQ_LOG` 前缀的 MDC traceId/spanId 为空。证据时间在 Tomcat 监听后、应用 `Started` 日志前。同一 JVM 就绪后复跑，5/5 条 MDC 均通过。两轮共 10 条测试审计按精确 requestId 清理，未改业务数据。
- 对本轮验证的 W3C 传播、MDC、日志和审计落库，现有实现无需调整。部署与验收应以应用就绪作为接入条件，保证启动期间的 MDC 不影响判定。本轮未验证生产 OTLP Collector/TLS；未切换 OTel 语义约定或 baggage 标签。

### 4.2.0 本地 Collector 与 TLS 验证（2026-11-30）

- 使用官方 `otelcol-contrib` 0.166.0 macOS ARM64 二进制并核验发布资产 SHA-256。OTLP/HTTP 接收器仅监听 `127.0.0.1:4318`，临时 CA 签发含 `127.0.0.1` IP SAN 的证书，traces pipeline 通过 file exporter 输出 JSONL。
- 独立客户端使用测试 CA 成功协商 TLS 1.3。缺少 CA、主机名与 SAN 不匹配分别得到证书校验错误。
- 隔离的 Boot 4.2.0 自动配置导出器验证通过。没有配置测试 CA 时，JVM 记录 `SSLHandshakeException: PKIX path building failed`，Collector 中该 span 为 0 条。配置 PEM SSL bundle 后，Collector 收到 1 条匹配的 span，`traceId=50259fa47790d36ac6183ee459c093c8`、`spanId=7ab4208625cf61c9`。
- 完整应用验收通过，基线为 `sb4` 工作树（HEAD `b7b781d5`）、IDEA DEBUG `dev`、Spring Boot 4.2.0 和本机 `tiny_web`（MySQL 26.10.0）。仅本次启动跳过 Camunda 资源自动部署，将根采样率设为 `0`、批量导出间隔设为 `1s`，并用 `localotlp` PEM SSL bundle 将 traces 导出到 `https://127.0.0.1:4318/v1/traces`。已采样的 W3C 父上下文仍按父采样决策导出。
- 应用就绪后，HTTP、Logback MDC 与 `http_request_log` 的 5/5 条核对通过。下列 ID 来自本轮请求。对两个已采样请求，Collector 的 `SERVER` spanId 与审计 spanId 完全一致，HTTP 状态也一致。两个 server span 沿用共同的 W3C 父 traceId `cc0af440c4c414d20a3a91db072e9ba3` 和父 spanId `e23c05b7338e967c`。
  - 已采样 `/csrf` 200，`requestId=dcad0cb1e8d746f3993a128641a2e87c`。审计和 Collector server span 为 `36aba246722df96a`，日志 MDC span `54532b10e26744af` 在 Collector 中沿父子关系回溯到该 server span。业务 correlationId 的响应头、日志 MDC 和 span 属性 `client.correlation_id` 一致。
  - 匿名 `/sys/users/current` 401，`requestId=18ca2630087b4cc4960ecb76299d5cb0`。审计、Collector server span 和日志 MDC span 均为 `47ae69b60621259b`。
  - 未采样 W3C `/csrf` 200，`requestId=c1f99b54301a46e08c540f5f62094e9c`，沿用同一个 traceId。审计 span `05afed2224bd797b` 在 Collector 中为 0 条。
  - 旧头及查询参数 `/csrf` 200，`requestId=28cadae068724a6ba4fb4896f4c9b743`，生成新 traceId `00258dfb0ab1e728823986eeed491976`。审计 span `7072bf47c3be99b6` 在 Collector 中为 0 条。
  - 无效 W3C `/csrf` 200，`requestId=42b730d50bfc4092a1bae9b558f32d85`，生成新 traceId `fbf5e84db446cabe3fe98d022ba1df42`。审计 span `6b4c289a49fe4a2c` 在 Collector 中为 0 条。
- HTTP/MySQL 探针与四方核对均以退出码 0 完成。五条探针审计按精确 requestId 清理，独立查询残留为 0。现有 Boot 自动配置、W3C 传播、日志与审计实现满足本轮验收。生产 Collector 证书链、认证和 mTLS 仍需在对应环境验证。

### 历史本地验证（2026-08-26，Spring Boot 4.1.1 工作树）

- 后端顺序编译/测试门禁通过；真实联调修正后 38 项定向测试通过，0 失败/跳过。
- 覆盖真实 W3C 父子关系、旧头忽略、无效上下文、未采样请求、401、ProblemDetail、两类执行器、@Async、Servlet Callable、异常恢复与本地 OTLP HTTP 导出。
- 默认配置验证：关闭 traces/metrics 外部导出后，实际 tracing MDC 与本地指标注册表仍可用。
- 前端 5 个测试文件、44 项通过；vue-tsc 与生产构建通过，无 mixed import 警告。
- 规则生成校验、git diff --check、verify-camunda-runtime-boundary.sh default 通过，未引入 Jackson 2 实现依赖。
- 首次 dev-stack 因 MySQL 不可连接返回 exit 2；环境恢复后完整 verify-platform-local-dev-stack.sh 返回 0，真实 SpringLiquibase 校验 199 个已执行 changeset、无待执行变更，平台模板与专用 e2e 管理员自举通过。
- 最新代码重启后，真实 HTTP → 异步审计 → MySQL 五类验证全部通过，五条探针审计按精确 request_id 清理。
- Playwright CLI 使用专用 e2e 账号完成真实密码 + TOTP 登录、工作台/个人中心访问；修正后 16 条请求的响应/日志/数据库 traceId 一致，11 条业务请求验证通过。菜单 ETag 的 304、无头像的 204 按实际接口契约验收，不要求所有成功请求都是 200。
- 真实联调发现并修正 Filter 兜底仍匹配旧退出路径、漏掉 /auth/login 与 /auth/logout 的问题；现在按现行 Security 处理路径记录登录 302 与退出响应，并补充回归测试。/login 是现行登录页，不是旧 tracing 协议兼容入口。
- 浏览器 Session Cookie 为 HttpOnly，无 access/refresh token 存储或 Bearer 请求；业务请求发送 X-Correlation-Id，不发送旧 X-Trace-Id，也不自行伪造 traceparent。
- 退出请求 302 与退出后旧 Session 重放 401 均保存 micrometer 审计，响应/日志/数据库 traceId 对齐；验收结束后按唯一 User-Agent 和精确主键删除 41 条 HTTP 测试审计、5 条认证测试审计，测试会话残留为 0。

验证边界与环境记录：持续浏览器验收使用自有前后端进程，后端暂停 Quartz 自动启动以免触发无关作业；完整 dev-stack 已另行按默认配置执行。未运行可选 Tier2 MockMvc 全链路，也不把本地 Collector 测试等同于生产 OTLP/TLS 验收。
本机 .env.e2e.local 的密码在自举 shell 解析器与 Node dotenv 解析器中有差异；首次登录失败后只读核对确认，浏览器验收采用与自举脚本一致的解析，不重置密码、不绕过认证或 MFA。该测试环境解析差异未在此次追踪改造中扩展修复。重启窗口的 Vite /csrf 502 不作为应用就绪后验证结果。

## 发布与回滚

前后端及调用方需同步发布；旧头不再决定后端 traceId。先在测试环境核对响应/日志/审计/导出的 ID 一致，再启用生产 Collector。
回滚应整体回退此次前后端与配置变更，不混用新前端关联协议和旧后端 trace 生成策略。此次不变更数据库结构。

参考：[Boot Tracing](https://docs.spring.io/spring-boot/reference/actuator/tracing.html)、[Context propagation](https://docs.spring.io/spring-boot/reference/actuator/observability.html#actuator.observability.context-propagation)。
