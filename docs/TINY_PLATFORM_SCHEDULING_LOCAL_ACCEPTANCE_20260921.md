# 调度开发环境验收记录（2026-09-21）

> 2026-10-11：本文为历史证据，涉及独立本地服务/临时库的执行方式已退役；`deploy/standard_cluster/verify-mysql-local.py` 已删除，不得按下文命令恢复。曾保留的诊断库已授权清理。当前本地业务验收仅采用 IDEA DEBUG(dev) + npm run dev + 实际 tiny_web，测试数据恢复及残留核验见测试手册。

## 结论与边界

开发环境的多模式任务、五节点卸数交付闭环、真实页面触发与运行历史、DRAIN 暂停恢复、失败手动重试已通过。
这不是全部设计矩阵完成声明：页面从零创建任务、拖拽编排和发布，以及父子链独立暂停已补验；历史 UNKNOWN 的授权收尾、业务故障修复后成功重试的调度全链路仍未完成。
第二阶段集群专项验收未开展；本轮未替换集群应用镜像。

## 实际拓扑

- 前端：本机 Vite，localhost:5173；后端：本机 Java，9000。
- 平台数据库：本机 MySQL 3306 的 tiny_web；真实应用启动成功执行 280、281 两项 Liquibase 迁移。
- 最终示例库：本机 `tp_example_3ccfec7e0a6d`，独立 DML 账号，合成数据集 `e2e_unload_3ccfec7e0a6d`。
- Kubernetes 仅承载本次独立 SSH Pod，不使用集群应用、Worker 或集群 MySQL 代跑业务。
- Java 通过 localhost:12222 的 SSH 转发连接 Pod；业务命令仍走真实 SSH，不由 kubectl exec 代替。
- 经用户批准，数据库转发仅监听 192.168.64.1:3306，来源只允许 SSH 节点 192.168.64.3；MySQL 仍仅监听 127.0.0.1。
- SSH 使用 RSA-3072 PEM、公钥认证及固定主机指纹；Pod 出站仅放行指定数据库转发端口。
- 制品 SHA-256：`bb8197ae271ec4a22f0900aa610de5c48a0c6f52b96ba9ebddbb634aef7fd8ab`。包含未提交工作区变更，不声明干净提交可复现。

## 本轮修复

1. 示例参数显式允许并校验平台注入的 batchDate 元数据，不允许任意业务字段、SQL、路径或凭证覆盖；该元数据不改变封存示例业务日期。
2. JobHandler 新增无 I/O、无副作用的 validate 前置契约。该阶段失败记为 FAILED / VALIDATION_FAILED；submit 内异常仍为 UNKNOWN，不将网络不确定性误判为可重试失败。
3. HTTP 交付新增示例级 exportNodeCode 绑定：仅解析同租户、同一次链运行、直接前置、已成功的指定 SSH Handler，并校验输出 batchId。不是任意表达式引擎，不按全局“最近一次卸数”猜测制品。
4. 本地验收脚本使用已支持的 RSA PEM 格式，替代本机 Java SSH 库无法加载的 Ed25519 格式。

## 通过证据

- 模块测试：13 项，零失败、零跳过。
- 本机 MySQL HandlerExecutionRealIntegrationTest：8 项，零失败、零跳过；包括前置失败不提交、网络 UNKNOWN 保留互斥、回调鉴权、轮询终态和异步汇合。
- 专用测试用户 e2e_admin（1301）真实 Session 与 TOTP 登录通过；仅同步该测试账号密码，MFA 未修改。
- 单任务 1067–1073 / 实例 1455–1461 全部 SUCCESS：HTTP SYNC、GRPC SYNC、GRPC POLL、GRPC CALLBACK、SHELL POLL、HTTP POLL、HTTP CALLBACK。
- 非法参数任务 1074 / 实例 1462：FAILED，错误码 VALIDATION_FAILED，不再滞留 UNKNOWN。
- 五节点链 773 / 版本 775：H01 → G01 → G02-poll → S02 → H02-callback。
  - API 触发运行 742：5 个节点全部 SUCCESS。
  - 浏览器真实点击“执行一次”及“确认触发”，运行 743：5 个节点全部 SUCCESS。
  - 页面运行历史显示两次 SUCCESS，未出现浏览器 pageerror。
- 业务断言：24 条源事件、20 条净增量、100 条全量及接收行、110000 分；多次交付仅 1 条收据，4 条回调事件全部 ACKNOWLEDGED。
- TXT 为 2157 字节，SHA-256 为 `9accdc020eafd82639284a57d798bd37299b118640b7df755875c0bdecf8ba13`；三个 SSH 作业 1459/1467/1472 的 attempt 1 均 SUCCESS、launchCount=1。
- 本地控制验收链 772：运行 739 DRAIN/恢复 SUCCESS；重复控制幂等、同 key 不同内容冲突、排空前恢复拒绝、终态暂停拒绝均通过。
- 运行 740 手动失败重试：A 实例 1447 成功且未重跑；B 实例 1448/1449 分别保留 attempt 1/2 失败历史，链为预期 PARTIAL_FAILED。该示例故意持续失败，不宣称重试后成功。

## 页面与制品证据

- 页面截图：`output/playwright/mysql-local-platform.png`（内容为运行历史）。
- 最终运行日志与 SSH 账本 / TXT / OK 归档：`/private/tmp/mysql-local-u5w0np4s/`，其中 `export-evidence.tgz` 为合成制品，不含 SSH 密钥配置。
- 诊断轮次记录保留，包括早期密钥格式错误造成的 UNKNOWN；未直接改写调度状态或删除审计历史，不把它们计入通过项。
- 本轮专用 Pod、Secret、NetworkPolicy、临时转发及脚本启动的前后端已回收；本机 MySQL 保持运行。示例数据库及任务运行历史有意保留供复核。

## 重跑入口

先顺序构建包含示例模块的当前制品及测试类，勿与启动/其他 Maven 编译并发：

```sh
mvn -Pscheduling-mysql-examples -pl examples/scheduling-mysql -am test
mvn -Pall-in-one,scheduling-mysql-examples -pl tiny-platform-boot -am package -DskipTests
LOCAL_UI_VERIFY=1 LOCAL_MYSQL_RELAY_APPROVED=1 python3 deploy/standard_cluster/verify-mysql-local.py
```

脚本使用真实 E2E 配置、专用测试账号、本机 MySQL 和已导入的 SSH 示例镜像。
转发批准标志仅适用于文中限定的本地拓扑；节点地址变化时必须重新核对，不能扩大绑定范围。
生成全新合成数据集且不覆盖既有数据；失败时保留诊断库，不自动清理未知业务结果。
脚本路径位于 standard_cluster 目录只是复用 SSH Pod 管理工具，Java/前端/数据库执行位置仍为本机。

## 进入第二阶段前尚需补齐（续验前记录，结果见文末）

- 业务故障修复后成功重试的调度全链路、并行汇合的业务断言，以及设计矩阵其余缺项；不支持暂停/终止的远端 Handler 不得声明支持。
- 对早期诊断 UNKNOWN 记录实施有终止证据、经过控制面授权的收尾，不直接 SQL 改成成功。

## 当日续验（20:36 起）

- 发现宿主容器服务及两个节点已停止；恢复原节点后确认 A=.2、B=.3，数据库转发仍只绑定 .1 并允许 .3。未部署或更换集群应用镜像。
- 本地验收脚本增加启动前端口独占检查、私有目录制品副本、交付行数/金额强断言，以及 `LOCAL_CONTROL_VERIFY=1` 父子控制验收入口。
- 第一轮独立数据集 `e2e_unload_976b3258e2bb`：实例 1473–1479 七种模式成功，1480 非法参数在提交前失败；链 774 / 版本 776 / 运行 744、748 成功。
- 第二轮独立数据集 `e2e_unload_3a4aef1d2b3e`：实例 1497–1503 七种模式成功，1504 非法参数在提交前失败；链 780 / 版本 782 / 运行 749、753 成功。
- DRAIN 运行 750 通过幂等、版本冲突、排空屏障、恢复及终态拒绝；父链 782 / 运行 751、子链 781 / 运行 752 均成功。父链恢复后子链独立暂停保留，父链后继保持 PENDING，单独恢复子链才继续。
- 浏览器以真实 Session/MFA 创建任务、创建链 783，追加任务并绑定、拖动、保存、发布 v1 ACTIVE 成功。截图 `output/playwright/mysql-local-ui-created.png`。初轮测试的 Ant Select 输入定位及重复点击取消选择问题已修正，未用接口写入代替页面步骤。
- 关闭并重启本地前后端后，通过页面执行上述链 783 / 版本 785，运行 754 为 SUCCESS；运行历史正确展示，浏览器无 pageerror。该补验只使用本地 BEAN，无 SSH Pod 或数据库转发。
- 独立组件库 `tp_example_6c750b1a5d18` 实际迁移后通过 HTTP/gRPC 同步/轮询、重复/冲突/错租户拒绝、回调加密及重投、错误凭证拒绝、真实 HTTP 文件接收、ACCEPTED 后进程丢失恢复、RUNNING 进程丢失禁止抢占。库及专用账号已精确回收。这是组件级故障证据，不等同于调度链的失败重试成功证据。
- 曾错误地将回调组件探针与正在运行的示例服务共用 `tp_example_3a4aef1d2b3e`，该轮发生未确认回调、清理受阻，未计为通过；组件探针须使用独立库。该库保留诊断数据，不能宣称残留门禁通过。
- 本地 UNKNOWN 只读盘点：实例 1420 / attempt 1 / remote_id=NULL / SUBMISSION_UNCONFIRMED。现有调度 Controller 未提供带证据人工结案入口；未伪造回调、未直接 SQL 改终态。
- 两轮专用 SSH Pod/Secret/NetworkPolicy 与转发均已回收，私有证据分别位于 `/private/tmp/mysql-local-jeilcjiy/`、`/private/tmp/mysql-local-an2z2aow/`。

完整页面创建复验开关：`LOCAL_UI_CREATE_VERIFY=1 LOCAL_CONTROL_VERIFY=1 LOCAL_UI_VERIFY=1 LOCAL_MYSQL_RELAY_APPROVED=1 python3 deploy/standard_cluster/verify-mysql-local.py`。

## 最终业务续验与隔离决定

- 用户明确批准历史实例 **1420** 保留为隔离诊断记录：不重试、不修改终态，不计入成功项。其旧私有诊断日志已不存在，不能证明远端未提交。本轮未成功执行任务定义 1048 的禁用 API（首次请求缺少必填名称，已修正脚本但未重跑），不得声称该定义已被禁用。
- 新增真实业务恢复场景暴露并修复汇总缺陷：旧 FAILED 尝试会污染重试成功后的链状态。现在按每节点最新尝试汇总，同时任一旧尝试仍物理活跃时禁止提前完成。新增 3 个回归测试；修复前 2 个失败，修复后 12 个监控测试及 4 个依赖测试全部通过。
- 本轮本地制品 SHA-256：`17d03ad6355cefcfd5c835f0df2ea97277bd2e74b09827de008213fc8736bec8`。只重建、启动本地制品，未更新集群应用镜像。
- 数据集 `e2e_unload_101a4a06676e`：链 785 / 运行 756，前置实例 1527 仅执行一次；全量任务 1526 因业务前置缺失失败，独立增量业务任务修复前置后，手动重试实例 1529 成功，链为 SUCCESS，旧失败历史保留。
- 并行链 786 / 运行 757 / 实例 1530–1534：两条全量分支各为 100 行、110000 分；通过执行历史时间断言 JOIN 晚于两分支完成、尾节点晚于 JOIN，整体 SUCCESS。
- 七模式实例 1535–1541 全部 SUCCESS；非法参数 1542 在提交前拒绝。串行链 787 / 运行 758 / 实例 1543–1547 全部 SUCCESS；交付验证 100 行、110000 分，TXT 2157 字节且校验和与前轮一致。
- 清理首次遇到审计 object_id 字符排序规则冲突，事务回滚。修正为二进制精确 ID 比较后重跑成功：删除本轮 14 个任务、3 条链及其 22 个实例等关联合成记录，并删除专用库 `tp_example_101a4a06676e` 和专用账号；未备份数据库，日志/制品证据位于 `/private/tmp/mysql-local-cos6315i/`。未重写任何执行状态。
- SSH Pod、Secret、NetworkPolicy、受限临时转发、本地前后端已停止/回收。本轮清理不等于历史残留全部清零；此前 `tp_example_3a4aef1d2b3e` 等诊断数据仍按前文保留。
- 定向清理入口：`node scripts/cleanup-scheduling-local-acceptance.mjs <精确数据集前缀>` 默认只读；`--apply --offline` 要求本地后端停止，拒绝 UNKNOWN、活动执行及外部引用；`--drop-example-db` 另行检查示例库终态。历史 UNKNOWN 所属前缀硬性拒绝清理。残留基线可通过 `SCHEDULING_LOCAL_FIXTURE_PREFIX` 显式选择该检查。

结论：本地核心业务场景已通过，历史 UNKNOWN 按用户决定排除并保留；尚不能宣称所有历史数据清零、任务 1048 已禁用或集群验收完成。远端未声明支持的暂停/终止能力不在通过范围。

## 第一阶段开发环境收口续验（2026-09-23）

上述“任务 1048 未禁用”是当日状态，现已通过正常密码/MFA 平台会话和授权控制 API 收口：
先核对任务 1048 的名称、编码、平台域及 `NONE` 调度，再将 `enabled` 从 true 改为 false；
API 与数据库复读均确认 `enabled=0`、`auto_schedule_enabled=0`。
旧 Shell 执行器未在当前验收制品中注册，原通用编辑接口会以“执行器不存在”拒绝停用；
服务层现仅允许**原任务配置不变且 enabled true→false** 的退役操作跳过注册检查，
新建、修改执行配置及重新启用仍要求执行器存在。定向 `SchedulingServiceTenantScopeTest` 与最新制品构建通过，
并由新制品真实启动、登录及控制 API 验证。

历史实例 1420 仍是 `RUNNING/execution_active=1`，未重试、未改终态，按用户批准继续隔离且不计通过项；
禁用定义仅阻止后续触发，不代表远端已取消，也不把 UNKNOWN 当成功。

检查点扩展补验：BEAN 任务 1220／实例 1652 在 20 条唯一明细时暂停，平台确认本地执行段退出，
间隔复读业务水位不增长；恢复到 epoch 2 后平台 SUCCESS，最终 100 条唯一明细、110000 分。
该任务已禁用。HTTP、gRPC、Shell 的真实页面暂停／恢复及明细证据见
`examples/scheduling-mysql/README.md`；其中 BEAN 的此前页面实例 1649 暂停过晚，
本次实例 1652 才作为中途暂停证据。

**第一阶段本地开发环境按已批准的 1420 隔离例外完成收口。**
此结论不包含历史数据全部清零、1420 的未知远端结果结案、双节点故障转移、集群镜像替换或生产发布；
这些事项不得由本地单节点结果推定通过。
