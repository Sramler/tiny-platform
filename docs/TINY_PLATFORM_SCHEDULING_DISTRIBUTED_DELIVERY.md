# 分布式调度能力实施状态

## 边界与架构

保留 Quartz 负责任务链定时触发；独立任务当前由 TaskScheduleScanner 扫描到期计划，不应宣称全部计划都走 Quartz。调度中心将实例与执行快照写入共享数据库，可信 Worker 通过数据库原子抢占执行，执行结果与日志仍走现有实例/历史接口。无新增公开远程代码执行接口。

共享数据库 Worker 必须部署在可信内网，使用受控数据库凭证；这不是适用于不可信租户自带机器的 Agent 协议。租户自带执行器需要独立的认证、授权、任务租约和回传协议，本批未实现。

## 本批新增

- `scheduling.worker.enabled` 默认 true，关闭时不注册、不扫描、不抢占、不回收业务实例。
- `scheduling.dispatcher.enabled` 默认 true，关闭到期任务扫描与 Quartz 启动恢复；Worker profile 同时关闭 Quartz auto-startup。
- `scheduling-center` 和 `scheduling-worker` 为叠加 profile，默认 All-in-One 行为不变。后者绑定 HTTP 到 127.0.0.1，并非最小依赖的无 Web 独立制品。
- 现有 `/scheduling/quartz/cluster-status` 在 PLATFORM 作用域且具备原有 `scheduling:cluster:view` 权限时，补充 Quartz 节点、Worker 节点、平台失败实例/退出未确认告警。租户响应不包含新增基础设施明细。查询有数量上限，不返回任务参数、完整错误或凭证。
- 平台调度管理新增集群监控页签，以 `panel=cluster` 保存选中状态，不新增菜单/API 载体，不扩大权限。
- 告警来自持久化实例状态和心跳的只读投影：失败最近 24 小时最多 100 条、退出未确认最多 100 条、节点最多各 200 条。页面每 10 秒刷新，可关闭；失联不触发强制接管。没有邮件/短信送达、告警确认/关闭和历史事件存档。

## 部署命令

先使用现有安全配置注入数据源等环境变量，不在命令行写密码。两个进程必须连接同一套调度业务表与 Quartz 表。

调度中心：

```sh
bash scripts/platform/run-platform-immutable.sh --spring.profiles.active=dev,scheduling-center --server.port=9000
```

可信执行节点（使用另一端口）：

```sh
bash scripts/platform/run-platform-immutable.sh --spring.profiles.active=dev,scheduling-worker --server.port=9001 --scheduling.worker.name=worker-a
```

远端机器上的数据源不能仍指向它自己的 localhost，须由部署配置指向共享数据库。执行器 Bean/白名单脚本必须在相应 Worker 安装；当前表单的执行器列表仍来自中心的本地注册表，异构远程独有执行器的选择/校验尚未闭环。

## 明确未完成

JobHandler 通用执行扩展、异步回调/轮询及接入边界见 `docs/TINY_PLATFORM_JOB_HANDLER.md`。该能力不意味着已经提供任意 URL 的 HTTP 执行器或业务 gRPC 服务；业务模块需要实现并登记协议适配 Handler。

- 历史 PARALLEL/SEQUENTIAL 任务及历史快照的收口迁移。本批展示数量告警，不静默改写已发布快照。
- 两 JVM 抢占与故障场景全链路验收，跨机器网络分区、僵尸进程恢复和 fencing token 验证。
- 远程独有执行器的目录管理、容量/健康探测、停机排空与受控退役。
- 外发告警 outbox、投递幂等、重试与最终送达证明。无凭证时不发送真实外部通知。
- Shell 日志聚合、完整 stdout/stderr 流式检索等超出现有结果日志的能力。

## 应用角色与节点容量监控（2026-09-13）

新增基础设施表 `scheduling_runtime_node`（迁移 270），每个进程生成独立 applicationId，5 秒采样一次，通过同一行关联 Quartz instanceId 与 Worker ID。它不是任务执行实例表，也不参与路由或执行锁判定；仅 PLATFORM 原有集群查看权限可读取。正常关闭移除自身采样，异常退出样本保留最多约 24 小时；Worker 注册仍使用原有安全退役规则。

Worker 两处列表直接展示所属 applicationId、主机名、PID、JVM 启动时间；使用精确 workerId 关联，不按名称或行序猜测。进程信息在启动后捕获一次随心跳上报，不采集命令行或环境变量；主机名不可解析时显示未知。PID 是所在主机/容器命名空间内的标识，不是集群唯一 ID，容器部署时主机名也可能是容器名。缺失遥测显示未上报，过期遥测标记历史采样。这是 JSON 遥测扩展，无新增 DDL。

集群监控新增应用实例/调度角色、Quartz 采样状态、独立任务扫描完成时间与进程累计扫描/派发失败次数。平台积压统计只查询 `tenant_id IS NULL`：到期独立任务计划数、最久到期等待秒数、PENDING 执行实例数（含依赖和重试等待）；不是全租户业务统计，也不代表 Quartz 触发延迟。

Worker 区域展示执行器路由标识及其允许作用域，以及实际执行池、派发池的活跃线程/最大线程/排队量/队列剩余槽位。能力来自真实执行器注册表，含已有 BEAN 类别名与 Shell 白名单标识，不返回脚本路径、源码或任务参数。接单状态由 Worker 启用及退出标志产生；过期采样在页面显示未知，不展示为可接单。

容量仅为观测值，不是预留或硬性并发承诺：当前 CallerRunsPolicy 可在提交线程执行，最大线程数并非严格业务并发上限。数据库占用执行实例数与线程活跃数含义不同。成功心跳说明当时能写共享库，不证明全部业务依赖健康。

本批不提供在线停用/排空按钮、容量驱动路由、远端独有执行器创建表单闭环或按 Worker 下钻筛选运行记录；不将监控采样用作故障接管证据。回退需先停止新 reporter 再按迁移回退删除遥测表，不涉及任务数据。

验证：最终后端 package 通过，14 项定向测试（含 7 项真实 MySQL 事务测试）无失败/跳过；前端 Cluster 组件 3 项通过（双角色与容量、失联不误报接单、缺失遥测不捏造容量）。迁移 270 已通过真实应用 SpringLiquibase 执行。专用 E2E 平台身份经密码/MFA 登录，真实页面显示应用/Quartz/Worker 关联及实际线程池数据。全量前端 type-check 仍有既有 Task.vue:121 和 Sider.vue:360 错误，本次新增文件没有报告错误；未进行双机器容量/故障演练。

最终制品重启后 `/csrf` 200，专用平台 Session 的 `/scheduling/quartz/cluster-status` 200，断言 runtimeNodes 与 platformBacklog 存在；页面验收截图为 `output/playwright/scheduling-capacity-monitor.png`、`output/playwright/scheduling-worker-capacity.png`。服务保留运行，测试浏览器已关闭。

因此本批属于分布式治理基础能力，不代表用户列举的所有能力已经完成。

## 回退

### 审计任务链命名收口

迁移 271 将历史 `dag` / `dag_version` / `dag_node` / `dag_edge` / `dag_run` 对象类型分别改为 `chain` / `chain_version` / `chain_node` / `chain_edge` / `chain_run`，新写入同步使用新编码。审计筛选、列表及详情展示任务链、版本、节点、连线、运行等中文名称，不保留旧编码兼容分支。迁移不改 objectId、操作人、动作、时间、详情 JSON 或租户归属；历史详情中的旧字段名保留原始证据，不进行全文替换。审计记录不随业务任务清理而删除。回退时须停止新写入并同时回退代码和该迁移，防止新旧编码混写。

2026-09-13 验证：105 项后端定向测试、6 项审计页面测试通过；真实 SpringLiquibase 执行 271 成功，745 条旧类型完成迁移。总计 1116 条审计记录未减少，按 PLATFORM/租户 1/租户 3 分组的行数及非类型字段 CRC 汇总迁移前后相同。

### Worker 生命周期补充

本地启动与 dev-bootstrap 使用 `run-platform-immutable.sh`，复制到独立私有临时目录后运行，JAR 权限只读。不要再直接运行可被 Maven 覆盖的 target JAR。脚本不会自动构建、停止其他进程或删除运行目录；构建必须先完成再复制，复制时发现变化则拒绝启动。退出后可按日志中的精确路径清理目录，运行期间禁止删除。生产发布同样应使用版本化且不原地覆盖的制品目录。

Worker 每次启动仍使用不同实例 ID，不能用固定 ID 覆盖活跃旧进程。`scheduling.worker.retire-after-sec` 默认 3600 秒，0 或负值关闭自动退役；实际宽限不小于 60 秒及路由心跳超时的三倍。每分钟检查一次，仅移除超期且无 RESERVED/RUNNING/ execution_active 执行引用的注册行（同时检查 locked_by、routed_worker_id）。历史执行、路由统计、任务状态和执行锁不变；恢复心跳会重新注册。正常退出注销也保留有活动执行的记录，退出标志阻止后续心跳重新注册和领取新任务。

这不是“确认进程死亡”或故障接管。仍占用执行的失联节点继续显示疑似失联，必须单独核查旧进程退出，禁止为消除告警清除执行锁。退役会移除空闲旧节点的注册记录，不保留节点生命周期事件表，操作数量记录在服务日志。

2026-09-13 生命周期验收：9 项测试通过（6 个真实 MySQL 事务测试、3 个角色/退出测试）；真实服务 12:44:47 自动退役 4 条空闲历史注册。四条原始注册备份在 `/private/tmp/worker-retirement-backup.irfpyeAT/worker-registration.sql`，临时目录需另行归档才可长期保留。之后对独立副本进程执行 SIGTERM，Quartz/Camunda/JPA/Hikari 正常关闭，无 NoClassDefFoundError，退出 Worker 注册剩余 0 条。标准 dev-stack 验证通过。任务及执行锁没有清理；退役仅移除注册元数据。退出验收后已再次使用独立副本恢复服务。

无 DDL 或业务数据迁移。回退代码及配置即可；切换部署角色前先确认已有执行结束，不依靠关闭开关取消任务。保持原 dev/prod profile 可恢复 All-in-One。不得为解除退出未确认告警直接清除 execution_active。

## 验证记录（2026-09-13）

- 64 个后端定向回归通过；角色开关/监控作用域定向测试 4 个通过（其中 2 个监控测试与前一组重叠，不累加为唯一用例数）。
- 5 个真实 MySQL 事务测试通过，包含失联测试 Worker 查询；fixture 随事务回滚。
- 平台页签组件 5 个测试通过，包括无 cluster 权限不展示入口。
- boot reactor package 成功，本地 9000 新制品启动成功，原 All-in-One 配置不变；标准 dev-stack 通过（SKIP_MVN=1，脚本内认证 Tier1 实际运行，Tier2 未启用）。
- Playwright 专用平台 E2E 身份密码/TOTP 登录，真实集群 API 200，页面显示 1 个 Quartz 节点、5 个 Worker 记录（1 个心跳正常、4 个历史失联），236 个历史策略风险提示。未伪造权限或替换业务 API。截图 output/playwright/scheduling-cluster-monitor.png。
- 全量前端 type-check 未通过：既有 Task.vue:121 SelectValue 类型及 Sider.vue:360 url/never 错误。本批新增文件无报告错误；不宣称全量构建通过。
- 未启动第二个真实 Worker，也未进行外部告警投递。
