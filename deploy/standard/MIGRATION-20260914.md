# 集群调度迁移预检（2026-09-14）

## 归属问题复核（2026-09-20）

本节是本次数据库实查结果；下文停止点、零副本和待批准字样均是 9 月 14 日的过程记录，不是当前状态。

- `approved-cluster-chain-scope-repair-20260914` 已于 `2026-09-14 08:12:01`（数据库记录时间）EXECUTED。链 1、版本 1、节点 1/2、边 1 的 tenant_id 均为 1；没有重复执行修复。
- `scheduling_dag*` 表/视图数量为 0。历史操作 changelog 中的旧表名是执行历史，不是运行时兼容表，不应改写历史脚本。
- 两个应用 Pod 当前分别位于 tiny-aio 与 tiny-worker-01，均 Ready、0 次重启；本次未重启、扩缩容或发布新镜像。这不替代跨节点故障切换验收。
- 新增 `scripts/platform/verify-chain-tenant-integrity.sh`：15 项目标库只读检查均为 0。已接入 `verify-chain-table-cutover.sh`，发现问题返回非零，不自动更改任何归属。
- MySQL 同连接 TEMPORARY 表回归通过：正常租户/平台 NULL、不存在的租户 0、父子错属、跨租户任务、租户引用平台子链。关闭连接自动释放临时表；未写持久业务表。

迁移前（旧 schema）通过 `bash scripts/platform/verify-chain-tenant-integrity.sh --sql dag` 生成只读 SQL，交由目标库维护连接执行；结果任何 violations 非 0 都必须阻止继续迁移。`--sql` 只生成 SQL，不代表检查已通过。迁移至 278 后使用无参数模式（DB_* 凭证）或 `--sql chain`。必须在停写窗口完成最终迁移前检查；运行中读检查不是并发一致性证明。中间 schema（已改表名但尚未改字段）不使用这两种布局。

临时表回归 SQL 可由 `bash scripts/platform/test-chain-tenant-integrity.sql.sh` 生成，在单个 MySQL 连接执行，每个返回 case 的失败数应为 0。双别名连线检查以实际物理表门禁验证（MySQL 临时表不能在一条语句重开）。

## 导出测试数据清理（2026-09-14 16:28）

用户要求优化 K8s 数据环境，已通过独立操作 `db/operations/cluster-clear-export-demo-20260914.yaml` 和真实 SpringLiquibase 清空集群 `tiny_web.demo_export_usage`，不加入全局迁移，不操作宿主数据库。

- 删除测试数据 11,100,005 条（租户 1：10,000,002；租户 2：100,002；租户 3：1,000,001）。未备份，不可直接恢复；保留表结构、索引和生成测试数据能力。
- 清理后 COUNT(*)=0。绕过 information_schema 统计缓存后，数据和索引合计 81,920 字节（80 KiB），清理前约 6.2 GiB。
- MySQL 数据卷 20G，当前已用 5.8G、可用 14G；此为虚拟机内可用空间，不代表宿主稀疏镜像文件已自动缩小。
- 两个应用及 MySQL 均 1/1 Running，应用无重启；临时数据库通道已关闭。未清理导出任务、下载文件、调度数据、账号或权限。

目标：保留集群 tiny_web 数据，迁移 DAG 到 Chain，构建新镜像并恢复两个应用副本。用户明确要求本次不备份。

## 最终部署状态（2026-09-14 16:18）

- 已完成获批历史数据清理、四条租户归属修复、253–278 主迁移及双实例启动。下文“停止点”保留为过程记录，不代表当前仍停机。
- 归属修复由独立操作 changelog `db/operations/cluster-chain-scope-repair-20260914.yaml` 执行，真实 SpringLiquibase 报告影响 4 行；未接入全局主 changelog。
- 主迁移仅使用候选 JAR 内资源，执行 69 个 changeset 成功。首次源码与 JAR 双资源入口被 Liquibase 拒绝，未进入更新；去掉重复入口后执行成功，未放宽校验和规则。
- 迁移后 chain 81、version 80、TASK 节点 234、TASK 边 147、run 83，与清理后的迁移前计数一致；新增 START 80、END 80。
- `verify-chain-table-cutover.sh` 真实库门禁通过；启用的任务链 API 缺主权限/requirement 数为 0。
- 镜像 `tiny-platform-app:local-20260914-chain-1`，digest `sha256:97ce40955c9c99fa60411e98ad6f21855659e70853d607be73e9441da2dcf2de`。
- 通过 `sh deploy/gateway/release.sh local-20260914-chain-1` 发布：两个 Pod 为 `tiny-platform-86cc6f755-tlgtp`、`tiny-platform-86cc6f755-vstrb`，均 Ready、0 次重启，Deployment 2/2 Available。
- 两个独立 worker 心跳正常，Quartz 集群实例数 2；Camunda JobExecutor 已启动。仍是一个 Kubernetes 节点上的两个应用实例，不是两个 Kubernetes 节点。
- MySQL、Calico、CoreDNS、Envoy Gateway、Headlamp、metrics-server 均 Ready。
- 使用现有 CA 验证 HTTPS：浏览器式 `Accept: text/html` 的 `/login` 和 `/scheduling/chain/history` 返回 200，`/preboot.js` 返回 200；匿名 `/sys/users/current` 返回 401。
- 普通 `Accept: */*` 的 `/login` 转发到 `/index.html` 时仍返回 400 missing_tenant；浏览器文档导航不走此路径。未修改租户过滤器，也未将此探测当作真实登录成功。
- 16 项任务链控制/策略/调度作业/权限守卫测试通过；登录/MFA/租户 Tier1 快速门禁通过，Tier2 未运行。
- 临时数据库 port-forward 已关闭；没有向应用账号授予额外权限。用户明确不备份，因此不能依赖恢复备份回退；新 schema 不允许直接切回旧应用镜像。

验收边界：已验证迁移、行数/关系、构建、启动、双实例心跳与未登录入口。尚未验证真实账号密码/TOTP 全流程、任务链真实执行、登录态故障切换及滚动发布；未执行全量 CI 或真实 Controller 全接口漂移门禁，不能据此宣称完整生产验收。

## 已执行

- 临时维护启动 tiny-aio，仅启动静态控制平面后，将 tiny-platform Deployment 设为 0 副本。
- 已恢复原始 /sbin/init 容器启动配置，解除 kubelet 临时屏蔽，恢复正常 kubelet/containerd；节点 Ready。
- MySQL mysql-0 为 1/1 Running；旧应用 Pod 已退出。
- 本次临时维护配置已清除。未删除数据库、卷或业务记录。

## 真实库预检

- 数据库：集群 tiny_web，最新已执行 changeset 为 252-process-model-api-carriers，尚未迁移为 scheduling_chain 表。
- scheduling_dag_run：CANCELLED 10、PARTIAL_FAILED 25、RUNNING 1、SUCCESS 48。
- 未完成运行：tenant_id=1，dag_id=45，dag_version_id=45，run_id=53。
- task_instance 150：task_id=133，PAUSED；task_instance 151：task_id=134，PENDING；均关联 run_id=53、tenant_id=1。
- Quartz JOB_DETAILS、TRIGGERS、FIRED_TRIGGERS 均为 0。

## 停止点

待用户决定上述未完成运行的处置。不把本地库此前获批的测试运行清理授权自动扩大到集群库；不擅自取消或删除。

迁移、新镜像构建、双实例恢复均未完成。当前应用为 0 副本，业务入口不可用，MySQL 和基础集群保持运行。决定运行处置后才能继续破坏兼容性的迁移，不应直接启动旧应用或滚动混跑新旧版本。

## 用户批准后的执行进展

- 用户明确允许清理后，事务删除 run 53（1 条）、实例 150/151/152（3 条）及关联历史（1 条），未删除任务定义或审计，未做备份；无直接恢复副本。
- 未完成运行降为 0。迁移前定义计数：DAG 81、版本 80、任务节点 234、边 147、历史运行 83。
- UI type-check、编号模块生产构建与真实 AntD 渲染校验、主 UI 生产构建通过；Maven reactor container/all-in-one package 通过（skipTests，不代表后端测试通过）。
- 候选镜像 tiny-platform-app:local-20260914-chain-1 已构建并导入节点，归档位于 /Users/bliu/code/sourceCode/tiny-aio-media/tiny-platform-local-20260914-chain-1；尚未部署。
- 修正 verify-chain-table-cutover.sh 的旧表名误写及 268 changeset ID；bash -n 通过，真实迁移后验证尚未执行。

### 历史阻塞（已于 2026-09-14 解除）：租户归属不一致

版本 1 属于 DAG 1，但版本 tenant_id=0，DAG tenant_id=1；tenant 表不存在 id=0。该版本的节点 1、2（对应 task 1、2）及 1 条边也为 tenant_id=0；任务、运行和实例的 tenant_id 均为 1。

其他检查：缺失任务 0、边端点缺失 0、节点与版本作用域不一致 0、边与版本作用域不一致 0、运行与 DAG 作用域不一致 0。节点与任务归属不一致仅上述 2 条。

待用户批准将该版本及其 2 节点、1 条边按所属 DAG 修正到 tenant_id=1。尚未变更这些归属，尚未执行 253–278 迁移，应用继续保持零副本；不能以镜像构建成功宣称双实例环境已恢复。
