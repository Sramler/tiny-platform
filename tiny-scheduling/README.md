# Tiny Scheduling

`tiny-scheduling` 是 Tiny Platform 的可嵌入任务链调度能力。生产运行入口由
`tiny-platform-boot` 提供；迁移期的 `tiny-oauth-server` 仍承载部分平台适配实现，
`tiny-scheduling-spring-boot-starter` 装配已迁出的调度基础设施。模块边界不意味着必须独立部署。

## 模块

- `tiny-scheduling-api`：写入 DTO、执行上下文和调度引擎端口。
- `tiny-scheduling-jpa`：调度实体与 Spring Data Repository。
- `tiny-scheduling-core`：DAG 依赖判断、运行状态收敛及安全日志工具。
- `tiny-scheduling-quartz`：Quartz Job、Cron 恢复与调度器适配。
- `tiny-scheduling-web`：与 HTTP/权限相关的可复用组件；平台控制面仍由宿主适配。
- `tiny-scheduling-spring-boot-starter`：条件装配实体、Repository、核心服务、Quartz 与 Worker 线程池；宿主提供链路上下文 `TaskDecorator`。
- `tiny-scheduling-ui`：可嵌入 Vue 3 控制台；请求、Session、CSRF、身份及租户上下文由宿主注入。

## 稳定边界

- 业务 API 继续使用 `/scheduling/**`，没有 `/api` 兼容伪前缀。
- 数据表、`tenant_id` 过滤、权限标识和 Liquibase changeSet 保持不变。
- Quartz 通过 `SchedulingChainExecutionPort` 调用宿主执行入口，不再依赖 OAuth 的具体服务类型。

### 后端任务链命名

任务链仅保留 `enabled` 开关：启用、有调度配置且有已发布版本时注册 Quartz；未发布时等待发布；无调度配置时仅手动或父链触发。禁用删除未来调度，不取消现有运行。失败策略 STOP 会禁用任务链。迁移 277 将历史关闭自动调度且有定时配置的任务链转为禁用（保留配置），然后删除 `cron_enabled`，前后端不再提供第二个开关。

实体、Repository、DTO、执行接口、Quartz Job 与监控服务统一使用 `Chain`；任务链节点使用 `SchedulingChainNode`。不保留旧 Java 类别名。

迁移 `276-chain-java-job-class` 将默认 `QRTZ_JOB_DETAILS.JOB_CLASS_NAME` 中的旧 Job 全限定名更新为 `ChainExecutionJob`。升级前必须停掉共享该 Quartz 数据库的旧版本节点，再统一启动新版本，不支持新旧 Job 类名混跑；回退时先停新版本，回滚此迁移，再恢复旧制品。自定义 Quartz 表前缀的部署须先对实际 Job 表执行同等迁移。

运行时契约已统一：JSON / URI 参数使用 `chainId`、`chainVersionId`、`chainRunId`，数据库列使用对应 `chain_*`，前端页面及 API 方法使用 `Chain`。旧 `/scheduling/dag` 接口不再注册，旧接口载体停用；历史审计及已执行迁移保留原文，不提供旧字段兼容层。

迁移 278 必须在停止旧服务、无运行中任务且 Quartz 无旧 Job 的维护窗口执行；本次本地预检满足这些条件。迁移按列与索引拆分，可重试；生成列与实例检查约束按原语义重建。禁止旧制品连接迁移后的数据库，也不要仅恢复旧 JAR 回退。带持久化 Quartz Job 的其他环境需要先完成旧 Job 的受控停调与清理再升级，不能直接套用本地空表前提。
- UI 不持有 access/refresh token；请求客户端必须由同源 BFF/HttpOnly Session 宿主注入。

## 当前宿主适配

认证主体解析、DataScope、租户冻结写守卫、幂等注解及统一 ProblemDetail 仍属于
`tiny-oauth-server` 平台适配层。它们不是调度领域依赖，后续若提供独立 `tiny-scheduling-server`，应由该
Server 提供等价适配，不能在 core 中重新依赖 OAuth 实现。
