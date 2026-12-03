# JobHandler 同步／异步场景与本地全链路示例

> 当前授权验收入口：[四模式授权验收示例](../examples/scheduling-handler/AUTHORIZATION_ACCEPTANCE.md)。下文2026-09的运行与SQL回收记录是历史证据；当前共享tiny_web禁止执行旧脚本的直接删库记录路径，不能照搬作为现行授权闭环或回收方案。

面向 standard_cluster 的新 MySQL 加工、Shell/SSH 卸数及 HTTP/gRPC 交付示例见
[MySQL 业务示例设计](TINY_PLATFORM_SCHEDULING_MYSQL_BUSINESS_EXAMPLES.md)。以下仍是原本地 loopback Demo 记录，不代表新设计已部署验收。

这些示例用于验证调度平台与业务扩展的边界，不是生产报表、支付或文件服务。八个 Handler 都执行可核对的 `17 + 25 = 42`，分别经过 Java、真实白名单 Shell 进程、HTTP loopback 和 gRPC/Protobuf loopback。调度、认证、任务持久化、Worker、回调账本和执行记录使用本地平台真实实现，没有替换平台 API。

## 场景与选择

- `bean:demoBeanSync`：对应短时数据校验、金额计算；方法拿到最终业务结果才返回 SUCCESS。
- `bean:demoBeanAsync`：对应后台报表、批量统计；方法先返回作业 ID，后台完成后通过 JobResultCallback 报告最终结果。
- `shell:demoShellSync`：对应短时脚本校验；等待固定脚本进程退出并校验输出，才判断成功。非零退出不能当成功。
- `shell:demoShellAsync`：对应耗时批处理；后台执行适配器管理固定脚本，进程退出后回调。不是在 Shell 中用 `&` 后立即宣布任务成功。
- `http:demoHttpSync`：对应短时服务查询、同步转换；实际 HTTP 返回业务结果。HTTP 200 本身并不代表业务成功。
- `http:demoHttpAsync`：对应远程导出、批量处理；实际 HTTP 先返回受理信息，业务完成后通过受保护的 loopback HTTP 回调送回结果。查询可作为回调丢失的恢复手段。
- `grpc:demoGrpcSync`：对应内部同步计算服务；实际 HTTP/2 + Protobuf Unary 返回最终结果。
- `grpc:demoGrpcAsync`：对应内部长耗时作业；Unary 只返回受理结果，后续另一次实际 gRPC 调用回送业务终态。不是将 gRPC 的异步客户端 API 与业务异步混为一谈。

协议见 `examples/scheduling-handler/src/main/resources/scheduling-demo/job.proto`。示例采用 StringValue JSON 信封，生产业务应定义强类型消息和生成式客户端；gRPC 基本通信方式参见 [官方 Java 教程](https://grpc.io/docs/languages/java/basics/)。

## 任务管理中操作

在平台域“任务管理”中新建任务，运行模式与上述 ID 对应。结果方式由 Handler 能力确定，不能任意切换出不支持的组合。

任务参数：

```json
{"left":17,"right":25,"delayMs":4000,"fail":false}
```

`left/right` 为 -100000～100000 的整数；`delayMs` 为 0～10000 毫秒。示例 Shell 只接收校验后的两个整数，不接受脚本路径、URL、源码或命令。`fail:true` 用于验证确认失败与重试，不会调用真实业务。

选择“无（仅手动或任务链触发）”、关闭自动调度、保持任务启用、阻塞策略“串行排队”，然后保存并点击“执行一次”。异步应先显示 RUNNING / WAITING_RESULT，再转为 SUCCESS；打开执行日志应看到 sum=42、mode、实际 transport 和 attempt。失败示例配置重试次数 1、间隔 1 秒，最终应为 FAILED、attemptNo=2，日志包含 DEMO_REQUESTED_FAILURE。

## 显式启用和安全边界

2026-09-23 起，示例实现、资源和测试迁入 `examples/scheduling-handler`，默认 Boot 构建不再携带它们。需要先显式构建：

```sh
mvn -Pscheduling-handler-examples -pl tiny-platform-boot -am package -DskipTests
```

Maven profile 控制示例是否进入制品，下面的 Spring profile 与属性控制是否启动，两层开关都需要满足。迁移后首次构建必须清理 Boot 旧编译输出，避免增量构建残留旧示例类。

仅同时满足 Spring profile `dev,job-handler-demo` 与 `tiny.scheduling.demo.enabled=true` 才注册；prod/production profile 明确排除。示例仅授权 PLATFORM，不对租户开放。服务绑定随机的 127.0.0.1 端口，使用每次启动随机生成的内部服务凭据；回调还验证平台的每次执行秘密。没有增加平台匿名 Controller、关闭 CSRF 或放宽权限载体。

构建最新制品后，由现有本地环境机制注入数据库配置，在确认无活动任务并停止旧本地后端后启动：

```sh
bash scripts/platform/run-platform-immutable.sh \
  --spring.profiles.active=dev,job-handler-demo \
  --tiny.scheduling.demo.enabled=true --server.port=9000
```

演示服务与平台同 JVM，但 HTTP/gRPC 使用真实 socket，不使用 in-process transport。演示作业状态是有容量上限的内存状态，不能用于跨进程恢复、多 Worker 路由或生产故障转移；生产扩展必须使用独立、持久化的业务服务。重启前必须等示例任务收敛，不能删除账本来解除未知执行的互斥。

## 自动化验收与回收

先使用现有 `tiny-platform-ui/e2e/setup/generate-auth-state.mjs` 与专用平台 E2E 身份完成真实登录。密码等配置来自本地受控 `.env.e2e.local`，不写进脚本。使用 Node 24，从仓库根执行：

```sh
node scripts/verify-job-handler-demo.mjs tiny-platform-ui/e2e/.auth/platform-admin-user.json
```

脚本需 `E2E_DB_PASSWORD`、可选 `E2E_DB_HOST/PORT/USER/NAME` 和 `MYSQL_BIN`，以便精确回收自建记录；缺少回收前置时不创建任务。验证 UI 新建八种任务、执行、异步中间态、日志结果、实例与账本终态，再验证一次 gRPC 异步失败重试与恢复。默认 finally 回收此次任务 ID 对应的账本、实例、历史、任务审计及任务；仍在执行的记录保留并明确报错，禁止强删。

只有显式追加 `--keep-examples` 且全部验证通过时才保留八条 `demo_handler_*` 演示任务及执行证据，供用户重跑；全部关闭自动调度，此前缀为明确保留命名空间。普通验收使用 `e2e_handler_demo_*`，统一残留入口 `verify-test-db-residuals.sh` 已接入其只读审计，不能通过全局清扫强制释放 UNKNOWN 执行。报告与截图在 `output/playwright/job-handler-demo/`。不要把演示任务当作可清理的未知业务任务，也不要在多个运行之间重用执行幂等键。

独立传输集成测试（真实网络／OS 进程，默认快速测试不启用）：

```sh
JOB_HANDLER_DEMO_TEST=1 mvn -pl tiny-platform-boot -am \
  -Dtest=JobHandlerDemoRuntimeTest -Dsurefire.failIfNoSpecifiedTests=false test
```

关闭演示能力时，先停止新触发并等待所有演示实例结束，再使用普通 dev profile 重启。此时 HTTP/gRPC 演示 Handler 不再注册，保留任务不能再执行；不要据此误认为平台已部署真实业务服务。

## 本轮实测结果（2026-09-13）

- 平台任务管理 UI 的八种组合全部完成新建、执行、记录、日志及数据库结果断言；另有异步失败重试（FAILED、attemptNo=2）与修改参数后的恢复成功，共 10 次执行验证。普通回收运行与显式保留运行各通过一遍。
- 四种异步模式均观察到 RUNNING，并记录真实回调接收；HTTP/gRPC 并非仅用 mock 或 Java 直接调用模拟。
- 后端 145 项定向测试通过（包含真实 MySQL、网络、OS 进程与演示开关拒绝场景），前端 36 项通过；本地 dev-stack 门禁通过。
- 已保留平台域任务 ID 934～941，编码前缀 `demo_handler_40fe8ba0_`，每个模式各有同步/异步一条。全部为 NONE、自动调度关闭、任务启用、maxRetry=0；gRPC 异步任务额外保留失败重试及恢复记录。
- 验收后活动演示实例 0、临时任务残留 0、孤儿回调账本 0。已清理本轮失败尝试产生的自建测试记录；没有删除用户业务任务。
- 真实链路发现并修复了平台 Long ID 字符串序列化与演示协议数字转换不一致的问题；示例协议现在显式发送字符串 ID，接收同时支持数字/字符串。
- 未验收生产远端服务、跨 JVM 故障转移或全量 CI；已有全量类型/API 漂移检查问题不在本轮修复范围。
