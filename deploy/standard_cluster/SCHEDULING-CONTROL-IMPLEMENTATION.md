# standard_cluster 执行控制实施与验收清单

依据：`docs/TINY_PLATFORM_SCHEDULING_EXECUTION_CONTROL_DESIGN.md`。
2026-09-20 用户授权：最终构建包含整个工作区代码，不再仅隔离调度变更。
本文件按阶段记录实际结果；没有勾选的能力不得对外宣称完成。

## 最新真实业务验收（2026-09-20，优先于后文历史阶段记录）

环境：standard_cluster，应用镜像 control-2，现有业务库 tiny_web。
使用用户明确指定的平台账户经正常密码及服务端可选 MFA skip 登录，无伪造 Session、无平台 API mock。
这是“Session API → 实际调度/Worker → 真实业务库”验收，不是浏览器页面验收。

- 串行 DRAIN：任务链 460，运行 475 / 477 成功。A 运行中暂停，A 正常完成，B 在暂停期间保持 PENDING，资源占用归零；恢复后 B 成功，A/B 各一条实例。
- 运行 477 负例：重复相同控制命令不新增账本；同 key 改载荷拒绝；PAUSING 提前恢复拒绝；终态暂停拒绝。暂停完成后另等待 4 秒确认 B 不派发。
- 父子链：父链 461、版本 464、父运行 478、子运行 479。子链独立暂停与父链暂停同时存在；恢复父链后子链仍 PAUSED、父链 tail 仍 PENDING；恢复子链后父子均 SUCCESS。
- 基础失败重试：链 460 版本 465，运行 480。实例 821（A）保持 SUCCESS/attempt1；822（B）FAILED/attempt1 保留，新增 823 FAILED/attempt2。未改输入，所以继续失败符合预期，不能称为检查点恢复成功。
- 实际执行覆盖 worker-3c85bb1d 与 worker-7a483855；运行 480 的两次失败尝试分别落在两个 Worker。
- 全部上述实例 execution_active=0；无遗留 RUNNING/RESERVED/PENDING/PAUSED 实例。没有为验证结果直接改数据库状态。
- 验收脚本曾因 Long 字符串与数字严格比较错误退出，运行 476 已通过正常控制 API 恢复至 SUCCESS。另修正 START/END 提交契约；没有削弱后端校验。

### 未通过/尚未具备的目标能力

- 当前实时能力目录只有 delayTaskExecutor、loggingTaskExecutor、upperCaseExecutor，均 BEAN/SYNC、不可取消、不可查询。
- Shell/HTTP/GRPC 的同步、异步回调、轮询在当前集群没有已注册的可执行 Handler，因此未验收。已有 dev loopback Demo 不代表集群持久化远端服务，不能拿旧本地结果替代。
- JobControlHandler 未接入协调器：运行中任务检查点暂停、资源释放后续跑、新 epoch 和旧回调隔离、强制终止均未实现验收。
- 现有手动 retry 的基础行为已验证，但并发准入、参数快照、补偿消费及检查点恢复增强未完成，不能整体勾选 D。
- 混合模式并行拓扑、远端未知结果、失联/重启、租户 MFA 页面及浏览器交互尚未验证。

### 证据及现场

- `/tmp/chain-real-drain.log`、`/tmp/chain-real-drain-negative-2.log`
- `/tmp/chain-real-child-drain.log`、`/tmp/chain-real-failure-retry.log`
- `/tmp/chain-real-capabilities.log`
- 为排查尚未完成的扩展能力，保留专用任务 756/757、链 460/461、对应上述版本/运行/审计；均无自动定时规则。不得清理其他业务数据。
- `deploy/standard_cluster/verify-control-api.mjs` 新增复用、父子链、负例和重试验收入口。
  后续写入验收必须显式 `CONTROL_KEEP_EVIDENCE=1`；默认只读，未实现完整对称回收前禁止默认新增记录。
- 可复验入口：`CONTROL_RUN_DRAIN=1 CONTROL_REUSE_CHAIN=460 CONTROL_REUSE_TASKS=756,757`；
  父子链为 `CONTROL_RUN_CHILD_DRAIN=1 CONTROL_REUSE_CHAIN=460 CONTROL_CHILD_VERSION=463 CONTROL_TAIL_TASK=757`；
  基础重试为 `CONTROL_RUN_FAILURE_RETRY=1 CONTROL_REUSE_CHAIN=460 CONTROL_TAIL_TASK=757`。
  以上均需显式保留开关、受控环境注入认证信息，以及 NODE_EXTRA_CA_CERTS 指向已有集群 CA；不关闭 TLS 校验。

## 制品及环境基线

- [x] 只读核对 tiny-aio / tiny-worker-01 Ready，每节点一个应用副本，MySQL Ready。
- [x] 当前工作区 boot 及其全部 reactor 依赖 package 通过（跳过测试，仅为构建证据）。
- [x] 前端全量 type-check 和生产静态包构建通过。
- [ ] 最终包含本次新增代码和静态包的 all-in-one 镜像构建、双节点导入。
- [ ] 记录最终工作区源码摘要、JAR SHA、镜像 digest、迁移清单；脏工作区不能仅以 HEAD 标识制品。
- [ ] 存量库增量启动及独立临时库 fresh / 再次启动验证。
- [ ] 保持现有集群网络、安全与双节点约束发布；不能用 standard/deploy.sh 退回单节点。

完整工作区带入权限等其他变更，新增迁移 279 必须纳入启动验证，不能把它排除后称为全部代码发布。
应用回退与数据库回退分开评估，禁止通过自动回滚删除 PBAC 历史数据。

## A. 控制契约与安全默认值

- [x] 新增独立 JobControlHandler SPI，不改变 JobHandler 原 submit/query/cancel 协议。
- [x] 区分控制确认与业务结果；能力默认不支持，检查点/确认声明一致性校验。
- [x] 命令与观察绑定 instanceId、attemptNo、executionEpoch、租户、版本和 commandId。
- [x] 协议边界单测 5 项通过；结合调度接口/取消/Quartz 恢复共 29 项通过，无跳过。
- [ ] 接入服务端能力目录及 Worker 路由；目前 SPI 未被执行协调器消费，不开放按钮。

## B. 持久化与任务链运行级 DRAIN

- [ ] 新增控制命令账本及运行控制状态，租户隔离、命令幂等、状态版本 CAS。
- [ ] 派发预留与启动前检查共享持久化屏障；不得只在扫描器内判断。
- [ ] 完成结果入账与后继派发分离，暂停时仍接收同步/异步结果。
- [ ] 子链控制来源传播，恢复不解除子链独立人工暂停。
- [ ] API/权限载体/TS/UI 同步，返回受理而非伪造已暂停；真实启动迁移验收。

## C. 任务检查点与控制执行

- [ ] 分离物理资源占用和业务互斥，暂停期间不放行重复任务。
- [ ] BEAN 协作检查点与白名单 Shell 协议；控制线程不能被执行池阻塞。
- [ ] HTTP/GRPC 独立控制与确认通道；远端受理/停止分离。
- [ ] 恢复签发新 epoch/凭证；旧结果隔离，检查点与提交水位一致性。
- [ ] 强制终止仅适用于明确支持的隔离单元/远端，未知结果保持占用。

## D. 失败后手动恢复

- [ ] 重试失败节点与检查点恢复分别实现；失败尝试不可覆盖。
- [ ] 自动重试/手动恢复/重复点击共用原子准入，同一业务互斥重新校验。
- [ ] 保留成功节点，区分条件未命中与上游失败阻塞，禁止绕过补偿分支。
- [ ] 原版本/参数快照不变；修改输入或版本必须新运行。

## E. standard_cluster 真实场景矩阵

仅使用唯一前缀专用测试数据和受信测试服务，记录 ID 后精确清理；不清理既有业务运行。
执行端至少覆盖两节点，不以在两个 Pod 上运行相同纯单测代替真实集群业务验证。

- [ ] BEAN/Shell/HTTP/GRPC 各自同步成功、业务失败、超时/未知结果。
- [ ] 已支持的 CALLBACK/POLL 组合：受理后继续运行、回调/查询结果一致性、重复及旧 epoch 事件。
- [ ] 两节点争抢同一任务、串行/丢弃/覆盖，只有有效执行有权产生业务写入。
- [ ] 混合模式并行任务链暂停、排空、恢复；成功分支不重跑、子链独立暂停保留。
- [ ] 暂停中完成、终止与恢复竞争、提交结果未知、控制确认迟到。
- [ ] 检查点恢复验证无遗漏/重复业务写入和线程/连接释放。
- [ ] 节点失联/恢复及服务滚动重启；无停止证据不得自动重跑。
- [ ] 失败节点手动恢复、已走补偿拒绝恢复、自动重试与手动请求竞争。
- [ ] 平台/租户认证浏览器闭环，非法权限及跨租户均拒绝。

每个场景保留制品摘要、runId/instanceId/attempt/epoch、控制事件与业务数据断言。
负例通过意味着安全拒绝，不意味着远端任务已被终止。通过数量必须分别统计真实集群、组件及单元测试。

## 2026-09-20 本轮实际结果

- 新增可选控制 SPI 和 5 项契约测试，尚未被协调器消费；不属于运行中暂停功能交付。
- 完整运行时依赖 reactor 构建通过；前端 type-check、静态打包通过，任务/任务链页面定向测试 38 项通过。
- 调度扩大回归 OAuth 模块 232 项：223 通过、9 项真实库用例因环境开关未启用而跳过；无失败。
  修正两项现有 DTO 旧断言：enabled 省略为 null；控制节点 taskId 可空，TASK 绑定仍由服务端校验。
- 最终 `container,all-in-one` package 通过，包含当前工作区运行时依赖、新 SPI 及本轮前端静态产物。
  候选 JAR SHA-256：`f430d7ebca1900c02c41a4c28c048e16cc1a997ef2ad7eeb618b8b696dfe506f`。
- 上述 JAR 为前序候选，不包含下述后续 DRAIN 代码，不能用于本次最终交付。

### 后续 DRAIN 实施进展（未完成部署验收）

- 已新增迁移 280、运行控制账本服务、租户范围控制接口，以及前端本次运行暂停／恢复入口。
- Worker 预留和开始执行前检查根运行锁与持久化屏障；控制节点推进也接入屏障。
  已运行任务继续完成，不将 DRAIN 描述为检查点暂停或强制停止。
- 派发读取使用当前锁定读，防止 MySQL REPEATABLE READ 旧快照漏读已提交暂停命令。
- 后端定向 24 项通过（控制接口 3、Worker 16、SPI 5），前端运行历史 10 项通过。
- 新增 `verify-chain-control.py` 与 Java 真实库探针，使用两节点临时 Pod 和独立临时库。
  补充旧事务快照竞争用例；已编译，尚未执行到业务断言。
- 恢复了停止的既有 Apple 容器服务、tiny-aio 和 tiny-worker-01；未重建集群。
- 完整 SpringLiquibase fresh 验证在历史迁移 243 创建审计保护触发器时失败：
  MySQL 二进制日志开启，临时库账号缺少所要求的全局权限（错误 1419）。
  没有修改共享 MySQL 的全局配置或提升临时账号权限；本次临时 Pod、Secret、账号、数据库已清理。
- 未替换业务应用镜像、未迁移业务数据库；B 的运行态验收及 C–E 仍未完成。
  下一步需在隔离 MySQL 实例完成全量迁移验证，再验证存量库增量迁移和业务部署；
  不应绕过历史迁移或降低共享数据库安全配置来获取通过结果。

### 临时迁移提权获批后的验证

- 用户明确批准隔离测试账号在迁移期间临时获得全局 SUPER。脚本须显式传入
  `--allow-temporary-super`；两次迁移之后通过 finally 撤销并查询 `mysql.user.Super_priv=N`，
  然后才执行运行控制探针。不修改业务账号或 MySQL 全局配置。
- 完整 master 的 SpringLiquibase fresh 及第二节点重复迁移均通过（包含 280）。
- 修正探针 TASK 实例缺少 task_id 的夹具错误；保留数据库节点类型约束。
- 普通权限下两节点组件探针通过：暂停受理 PAUSING、跨节点派发阻断、跨租户拒绝、
  活跃执行退出后 PAUSED、恢复派发且成功实例不被改写、旧事务快照不能绕过新暂停命令。
- 验证包 SHA-256：`bf75d102ba7f470ee8825b2e0bbad123737a68592952482a412c3b7dfde269ec`。
  日志：`/tmp/chain-drain-cluster-approved.log`。此包是当前编译类与依赖组成的组件探针，
  不是已部署的新业务镜像，也不代表实际 Worker 执行业务、多模式或浏览器验收。
- 存量业务库增量升级、新镜像部署以及 C–E 的完整场景仍待完成。
- 本次临时 Pod、Secret、数据库与账号均已清理；验证脚本退出码 0。

本轮日志位于 `/tmp/chain-control-all-in-one.log`、`/tmp/chain-control-regression.log`、
`/tmp/chain-control-ui-typecheck.log`、`/tmp/chain-control-ui-build.log`、`/tmp/chain-control-ui-tests.log`；
这些是本机临时证据，不等同于已归档 CI 报告或生产验收。
