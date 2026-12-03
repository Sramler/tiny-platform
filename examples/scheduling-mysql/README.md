# MySQL 调度业务示例

> **2026-10-11 当前执行约束**：本地业务验收使用 IDEA DEBUG(dev)、npm run dev 和本机 tiny_web，测试后恢复本轮数据并查询核验。`checkpoint-ui-session.mjs`、`verify-checkpoint-platform.mjs`、`verify-checkpoint-ssh-local.py` 已删除；下文涉及它们及保留诊断库的描述仅为历史记录，不是可执行指引。`verify-checkpoint-local.mjs` 保留为独立故障注入组件探针，须事先确认隔离验证范围，禁止改接 tiny_web 或默认本地运行。下文曾保留的诊断库已于本轮授权清理，不再作为在线证据。现行规则见 [测试手册](../../docs/TINY_PLATFORM_TESTING_PLAYBOOK.md)。

本模块按 `docs/TINY_PLATFORM_SCHEDULING_MYSQL_BUSINESS_EXAMPLES.md` 的 E1–E5 推进。
最新状态：本机七模式单任务、五节点卸数交付链、真实浏览器触发及运行历史、DRAIN/失败重试已验证。
详见 [2026-09-21 开发环境验收记录](../../docs/TINY_PLATFORM_SCHEDULING_LOCAL_ACCEPTANCE_20260921.md)。
下文各阶段进展保留为历史证据；其中“尚未部署”等描述只适用于对应阶段，不覆盖该最新记录。
第一阶段本地开发环境已按历史实例 1420 隔离例外收口；第二阶段双节点故障转移及生产发布未完成。

## 检查点业务故障探针（本地）

`CheckpointExportStore` 实际分批写入 MySQL 出口明细，同时提交水位。验收使用专用随机库和 DML-only 账号，两个独立 JVM 分别在暂停提交后、批次提交前非正常退出，第三个 JVM 检验恢复结果与拒绝路径。默认清理本次库及账号，不操作平台业务历史。

```sh
mvn -pl examples/scheduling-mysql -am -Pscheduling-mysql-examples -DskipTests test-compile
mvn -pl examples/scheduling-mysql -Pscheduling-mysql-examples dependency:build-classpath -Dmdep.outputFile=target/checkpoint-classpath.txt
node examples/scheduling-mysql/scripts/verify-checkpoint-local.mjs
```

凭证从本地 `.env.e2e.local` 读取，不输出；Java/MySQL 可通过 `JAVA_HOME`、`MYSQL_BIN` 指定。已验证 100 条唯一明细、110000 分、未提交批次回滚、旧 epoch/摘要/租户拒绝。探针另含通用 `BeanJobHandler` 的同步暂停/恢复验证；**不能将业务子进程探针作为平台 Worker 重启全链路证据。**

### BEAN 真实页面检查点（2026-09-23）

`mysqlCheckpointBean` 仅在验收 profile 下显式开启 `tiny.scheduling.mysql-example.checkpoint-enabled=true` 时注册。
通过通用 BEAN 适配器调用同一业务存储，支持 SYNC 检查点暂停、确认退出后恢复和状态查询；不声明强制终止。
本地页面实例 1637 已验证：60 行暂停且水位保持不变，恢复到 epoch 2，最终 100 条唯一明细、110000 分，平台 SUCCESS。
此项仅证明 BEAN；其他模式及 JVM 重启分别在下述验收中记录。

`checkpoint-ui-session.mjs` 启动有界 9010/5175 服务，使用独立示例库，关闭 Quartz 自动触发及 Camunda Job 执行器；
必须显式 `CHECKPOINT_UI_RETAIN_EVIDENCE=1` 才能运行。它使用已构建的 boot JAR 和示例模块，运行前须先构建最新制品。
输入 `stop` 后关闭自有服务并删除临时 DML 账号，保留诊断库；平台测试任务应先经 API 禁用并核对运行终态。
进程被强制结束时 finally 不能保证执行，必须核查对应精确名称的临时账号，不能据脚本约定假定已清理。

### HTTP/gRPC 检查点执行端（2026-09-23）

`CheckpointRemoteEndpoint` 提供只绑定回环地址、独立服务凭证认证的标准 HTTP/gRPC 任务协议，
业务仍使用同一 `CheckpointExportStore`，没有任意 SQL/URL/路径参数。
配置 `checkpoint-remote-enabled=true` 和独立 `checkpoint-secret` 后注册 `mysqlCheckpointHttp`、`mysqlCheckpointGrpc`；
默认关闭，生产 profile 禁用。当前只声明 SYNC 检查点暂停/恢复/查询，不声明 CALLBACK、强制终止或跨主机恢复已验收。

`verify-checkpoint-local.mjs` 已包含真实 HTTP/gRPC 网络及 MySQL 明细断言：暂停后提交段协作退出、
水位不增加、恢复后 100 个唯一业务 ID/110000 分。脚本优先加载工作区执行器 classes，避免误用本地 Maven 仓库旧制品。

`verify-checkpoint-platform.mjs` 是真实平台 API 验收（不是页面按钮测试）：先启动最新制品的
`checkpoint-ui-session.mjs`，再用仓库正常密码/MFA 登录脚本生成 `/private/tmp/checkpoint-ui-auth.json`，
指定该会话打印的 `CHECKPOINT_DATABASE=tp_example_<12位后缀>` 运行验证脚本。
它创建仅手动触发的专用任务，经 Session/CSRF 控制 API 请求暂停与恢复，并只读核对独立库真实明细；
finally 禁用本轮任务并保留诊断历史。若运行失败，不自动重试未确认执行，也不直接修改终态。

2026-09-23 已在同一个隔离库完成真实平台 JVM 崩溃恢复：旧进程 10599 停止，新进程 10754
读取实例 1643 的持久化检查点，GRPC 任务 1211 从已暂停的 20 行恢复到 epoch 2；
最终平台 SUCCESS，出口 100 条且业务 ID 全部唯一、合计 110000 分。测试任务已禁用，
临时 DML 账号及服务已关闭，历史诊断库保留。这是本地重启证据，不等于双节点故障转移或生产发布验收。

### Shell 检查点接入与本地验收（2026-09-23）

验收 profile 下再显式开启 `checkpoint-ssh-enabled=true` 才注册 `mysqlCheckpointShell`。
部署配置须提供 `checkpoint-ssh-host`、`checkpoint-ssh-port`、`checkpoint-ssh-username`、
`checkpoint-ssh-fingerprint` 及 `checkpoint-ssh-authentication=PRIVATE_KEY|PASSWORD`；
私钥方式使用 `checkpoint-ssh-private-key`，密码方式使用 `checkpoint-ssh-password`。
服务端仅允许强制命令 `tiny-checkpoint-v1`，任务参数只有 `datasetKey`，数据库凭证来自受控挂载。
Perl 端按十行事务推进，水位与出口明细同事务，并提供暂停/恢复确认；不支持强制终止或任意脚本。
独立业务探针 `verify-checkpoint-ssh-local.py` 已通过真实 SSH/Perl/MySQL 链路：十行分批写入、
暂停后水位不增长、恢复后 100 条唯一明细和 110000 分；同时验证任意 SQL 参数、跨租户查询、
相同身份更换输入摘要均被拒绝。探针只开放虚拟网关上的临时数据库转发，来源限定本轮容器 IP；
执行后删除示例库、DML 账号、容器与转发。

真实平台会话（正常密码/MFA、Session/CSRF）中的 Shell 任务 1212／实例 1644 通过暂停 20 行、
确认本地执行段退出、恢复至 epoch 2、平台 SUCCESS 与真库 100 条唯一明细／110000 分。
第二个 Shell 任务 1213／实例 1645 在 20 行暂停后，旧 JVM PID 12274 退出，新 JVM PID 12523
读取相同检查点并恢复至 epoch 2；平台与真库均成功。两任务已禁用，容器、转发、DML 账号及登录态文件已清理；
合成诊断库 `tp_example_768520b35a04` 保留用于历史核对。以上证明本地平台进程重启恢复，
**尚未证明双节点故障转移或生产环境发布**。其他三种模式的页面按钮流程见下段。

同一隔离库又完成 Shell 的真实浏览器页面控制：正常密码/MFA 登录后，在“任务日志”页签打开
实例 1648 的详情，通过页面“暂停”提交原因并确认，平台显示 `PAUSED/localExited=true`；
两次只读检查业务水位均为 90 条唯一明细、95000 分。随后通过页面“恢复”，平台转为
`RESUMED/SUCCESS`、epoch 2，业务达到 100 条唯一明细、110000 分。
本轮任务 1214–1216 均已禁用、实例 1646–1648 均为 SUCCESS；前两次页面实例在填写确认前已自然完成，
页面未对已结束执行发出暂停命令。页面验收同时发现已结束后确认表单滞留的问题，已修复并补组件回归测试。

同一隔离库继续完成 BEAN／HTTP／gRPC 的真实浏览器控制：正常密码/MFA 登录，从“任务日志”详情点击暂停、填写原因、确认，再点击恢复。实例 1649（BEAN，任务 1217）暂停时执行段退出，但最后一批已完成，故只将其计为页面控制闭环证据；恢复后 epoch 2、平台 SUCCESS。实例 1650（HTTP，任务 1218）暂停在 30 条唯一明细／35000 分，实例 1651（gRPC，任务 1219）暂停在 20 条／25000 分；两者均确认 `PAUSED/localExited=true`，两次只读业务水位不变，页面恢复后为 `RESUMED/SUCCESS`、epoch 2，最终各 100 条唯一明细、110000 分。三任务均为手动 `NONE`，验收后已禁用；历史及诊断库保留。这里证明本地单节点页面控制和真实 MySQL 检查点，不等于双节点故障转移或生产环境发布。

BEAN 中途暂停另由真实平台 API 补验：任务 1220／实例 1652 暂停在 20 条，稳定水位且 `localExited=true`，恢复到 epoch 2 后 SUCCESS、100 条唯一明细／110000 分，任务已禁用。历史任务 1048 的受限停用及实例 1420 隔离状态见开发环境验收记录。

复验需先构建最新 `-Pscheduling-mysql-examples` 制品及本地 SSH 镜像，然后在显式批准的受限数据库转发下运行。
`CHECKPOINT_SSH=1` 可让 `checkpoint-ui-session.mjs` 管理自有 SSH 容器与转发；
`CHECKPOINT_MODE=SHELL` 让 `verify-checkpoint-platform.mjs` 仅创建 Shell 验收任务。

## E1 当前内容

- Maven `scheduling-mysql-examples` profile 显式加入模块；默认构建不带入。
- 专用库 Liquibase 入口：`classpath:mysql-example/changelog.yaml`。
- 仅接受 `tiny_scheduling_example` 或一次性 `tp_example_*` 库名，拒绝 root 账号。
- 数据集按租户（平台为 NULL）和 `e2e_unload_*` 标识隔离；加工事务先锁定封存数据集。
- CHANGED / UNCHANGED / EMPTY 三类固定合成数据；加工可重复调用。
- 清理限定本模块表和指定数据集；存在未确认终态的远端作业时拒绝清理。
- `example_export_*` 表包含内部归属元数据；后续文件导出必须显式选择协议字段，禁止 `SELECT *`。

## 验证

在仓库根目录执行（使用项目要求的 JDK 21 和 Maven 仓库配置）：

```sh
mvn -Pscheduling-mysql-examples -pl examples/scheduling-mysql -am test
python3 deploy/standard_cluster/verify-mysql-example.py
```

第二条命令需 `standard_cluster` 可达和当前 boot JAR。它在集群 MySQL 新建随机命名的临时库与账号，
通过独立探针执行首次/重复 SpringLiquibase，再撤销 DDL 权限，以 DML-only 账号验证业务加工。
不授予全局 SUPER，不操作 `tiny_web`，不替换应用镜像；finally 精确删除本次临时库、账号、Pod 和 Secret。
另执行真实 HTTP/gRPC 组件探针，但仍不是 E5 的真实调度任务、SSH 或双节点业务验收。

## E2 当前内容

- `ExampleJobStore`：持久化执行尝试，业务副作用与成功结果同事务；未知 RUNNING 不自动抢占。
- `ExampleTransports`：只绑定节点内 `127.0.0.1`，真实 HTTP/gRPC 通信，服务凭证绑定作用域。
- `mysqlHttpPrepare`：HTTP/SYNC；`mysqlGrpcIncrement`：GRPC/SYNC；`mysqlGrpcFullPoll`：GRPC/POLL。
- 异步接受后查询终态；未领取作业可由查询恢复入队，成功结果可跨服务对象重建查询。
- 相同执行身份变更参数拒绝，新 attempt 保留独立历史；业务加工沿用封存批次幂等。
- 可选 CALLBACK：加密凭证与投递意图随接受作业持久化，终态后经真实 HTTP/gRPC 回环传输调用 `JobResultCallback`。
  失败 5 秒后重试，领取租约 60 秒，最多 10 次后 DEAD；PENDING/DEAD 均阻止自动清理。
  重复投递要求平台接收器幂等；组件探针只验证受控接收器，尚未证明真实平台状态机闭环。
- 不声明取消、检查点暂停或远端强制终止支持。

运行装配同时需要 `scheduling-mysql-acceptance` profile 与 `tiny.scheduling.mysql-example.enabled=true`，
并提供同前缀 `jdbc-url`、`username`、`password`、`service-secret`（至少 32 字符）。秘密通过环境/Secret 注入，
不得写入任务参数。部署前须独立完成迁移，运行账号仅授予 DML；当前未在业务应用开启。
此节点内回环适配器不能改成外网明文服务，跨节点远程端点需另行设计 TLS 与受信身份。

回调另需 `tiny.scheduling.mysql-example.callback-enabled=true` 与 `callback-key`（随机 32 字节的 Base64，
独立于 service-secret），并必须有平台 `JobResultCallback` Bean。此时才增加 `mysqlGrpcFullCallback`。
密钥必须两节点一致并跨重启保存；存在未确认事件时不能直接替换，否则旧密文无法解密。
密文绑定作用域及 instance/attempt，token 不进入业务 JSON 或日志。当前没有实现密钥轮换工具或 DEAD 重放 UI。

## 尚未交付

E2/H02 回调的真实平台调度状态机接入验收、平台 Pod/Worker 故障验收；E3 的实际 Worker 接入与持久制品部署；
E4 的任务及任务链注册；E5 的部署、逐模式执行和完整页面验收。
当前不得将模块加入运行时后直接宣称这些能力已可用。

### H02 接收协议校验进展（2026-09-21）

`ExportArtifactValidator` 已实现接收前 TXT/OK 校验：固定字段/文件名/批次身份、严格 UTF-8、
SHA-256、字节数、日期、行数、唯一业务 ID 和按 FULL/INCREMENT 区分的操作编码。
保留 Perl NULL/反斜杠/Ctrl-A/LF/CR 转义语义；拒绝截断、未知转义及带表头的零行文件。
输入上限为 8 MiB（TXT）及 4096 字节（OK）；HTTP 接入时仍须在读取请求体阶段执行同等限流。
五项测试覆盖真实 Perl 编码输出→Java 解码、零行、篡改、重复行、错误批次和非法 UTF-8。
`ExampleReceiptHttp` 与 `ExampleReceiptStore` 已接入实际 HTTP 上传、接收事务及持久回执。
服务仅监听 loopback，通过独立服务凭证认证，作用域来自部署配置，不接受上传请求指定租户。
接收目标必须预置隔离数据集与日期；按作用域/数据集/种类/日期定位交付批次，摘要冲突拒绝。
接收行和回执原子提交；同批次同摘要返回已有回执，FULL/INCREMENT 使用不同接收批次。

2026-09-21 `python3 deploy/standard_cluster/verify-mysql-example.py` 已通过真实 MySQL/DML-only 验收：
100 行、110000 分、逐行文本解码正确；重建接收服务后重复上传返回同一回执且没有重复行；
错误凭证、错误作用域、摘要冲突及非法文件均被拒绝。原 E1/E2 作业和受控回调探针同时回归通过。
首轮上传内容由受控探针生成；后续 SSH 实际制品接收验证见下节。
同步 /receipt 的 HTTP 200 仅在接收事务提交后返回；后续异步 /delivery 与 HTTP/POLL Handler 进展见下节。
尚未启用业务应用或任务链，因此不是 H02 全部交付成功或 E4/E5 验收证据。

## E3：已验证的 Perl 卸数组件（2026-09-21）

`scripts/export-mysql.pl` 固定使用 Perl DBI/DBD::mysql，参数仅为 dataset 与 INCREMENT/FULL。
数据库、账号、作用域和根目录由受控环境指定，不接受任务参数里的 SQL/路径/凭证。
读取封存快照，先持久化 export 明细，再生成 UTF-8/Ctrl-A TXT 与 `.txt.ok` 清单。
输出根目录按 `platform|tenant_ID/YYYYMMDD/dataset/` 隔离；TXT 四列为 business_id、amount_cent、text_value、operation。
零行文件为 0 字节；非零文件包含表头，清单 rows 不含表头。同步文件及目录后发布完成标志，
使用不覆盖的硬链接发布；已有不同内容拒绝覆盖。异常保持 EXPORTING，阻止自动清理，不能当作 SUCCESS。

非 root 镜像 `tiny-mysql-export:local-20260921-e3-2` 已构建并导入 tiny-aio。
OCI index 摘要：`sha256:f1c52a066f22cffea6b1de4fa11ee8ccf6f046e63b92ad37187e3a1d46e0db0f`。
Containerfile 固定基础摘要及 Perl 5.36 / DBI 1.643 / DBD::mysql 4.050 的 Debian 包版本。
12 项格式测试通过；真实 MySQL、DML-only 账号和非 root Perl 进程已验证 20 行增量、100 行全量、
零行两种导出、重复执行、逐 ID 金额与操作类型、摘要/清单/数据库快照一致，并拒绝非法路径及错误作用域，非仅检查 exit 0。

```sh
perl examples/scheduling-mysql/scripts/format-test.pl
python3 deploy/standard_cluster/verify-mysql-example.py --export-image tiny-mysql-export:local-20260921-e3-2
```

上述 Perl 单独探针通过 kubectl exec 启动，不是业务执行协议；后续 SSH 探针结果见下节。
生产任务不能使用 kubectl exec。
业务应用未替换镜像，也未注册 Shell Handler。制品使用探针临时卷并随探针回收，正式共享存储尚未部署。

## E3：真实 SSH / Shell POLL 组件验收（2026-09-21）

`SshExportHandler` 使用固定 SSH 目标、公钥认证与 pinned SHA256 主机指纹；
只发送固定 `tiny-export-v1` 命令及受限 JSON，不接收任务参数中的脚本、路径、SQL 或凭证。
`ssh-runner.pl` 在启动 Perl 前落盘 instance/attempt 账本，查询及重复提交复用同一身份。
断连不代表取消；未知结果不自动重新启动脚本。当前不声明暂停或终止能力。

镜像 `tiny-mysql-ssh:local-20260921-e3-6` 已导入 B 节点，OCI index：
`sha256:9e8abba0006e51dddb154c3393e2d86017d616d63a8fa3d6b734c34f0e7f2c3c`。
非 root、只读根文件系统、关闭转发及密码认证；临时网络策略只开放本次客户端到 runner 的 2222 端口。
OpenSSH StrictModes 保持启用。Secret 公钥复制到 exporter 自有 home/.ssh，目录 0700、公钥 0600；
不能直接使用组可写的 Secret 父目录或 /tmp 作为授权公钥路径。

```sh
python3 deploy/standard_cluster/verify-mysql-example.py --ssh-only --ssh-image tiny-mysql-ssh:local-20260921-e3-6
```

已通过：真实新建/重复 SpringLiquibase、DML-only MySQL、A 节点 Java → B 节点 SSH → Perl 全量 100 行、
客户端退出后的新 JVM 查询、重复提交结果一致及账本 launchCount=1、错误主机密钥和作用域/attempt 拒绝。
这不是实际调度 Worker / 任务链验收，也未验证 runner Pod 重建恢复；账本与制品目前仍在临时卷中。
临时库、账号、Pod、Secret 与网络策略由探针回收，应用镜像及业务库未变更。

### SSH 实际制品 → HTTP → 接收数据库（2026-09-21）

`ssh-runner.pl` 增加受限 artifact 请求：只允许读取指定 instance/attempt 已完成账本中记录的文件，
调用方不能传路径；拒绝符号链接和超限文件，并复核账本摘要及字节数。
Java 使用原 pinned SSH 身份获取 TXT/OK，先执行格式校验，再通过 HTTP 请求体传输文件，
接收服务不读取 SSH 服务器或发送端的本地路径。

镜像 `tiny-mysql-ssh:local-20260921-e3-7`（B 节点），OCI index：
`sha256:257735b0a60e147aa308e79101bcbae42a7d5e943993d86415769f16616aaa22`。

```sh
python3 deploy/standard_cluster/verify-mysql-example.py --ssh-only --ssh-image tiny-mysql-ssh:local-20260921-e3-7
```

已通过真实 MySQL→Perl→SSH 文件读取→HTTP 上传→MySQL 接收事务：
接收 100 行与 example_export_full 的业务 ID、金额、文本、操作逐行一致，金额合计 110000 分；
重复上传回执一致且无重复行。新建/重复迁移、SSH 新 JVM 查询和原拒绝场景同时通过。
这是组件组合验收；后续 HTTP/POLL 实现与验证见下节。

### H02 HTTP/POLL 异步交付（2026-09-21）

新增 `HttpDeliveryHandler`（HTTP/POLL，queryable=true、cancellable=false），参数限定
`dataset`、`exportInstanceId`、`exportAttempt`。通过固定 SSH Handler 读取真实制品，向固定 loopback 接收服务提交。
`/delivery` 把已校验上传内容、请求摘要及 instance/attempt 写入 example_remote_job 后返回 ACCEPTED/202；
独立有界工作池领取 ACCEPTED，接收行、回执与 SUCCESS 同一事务提交。
查询可恢复未领取 ACCEPTED 的派发；RUNNING 不按时间抢占，数据库未知失败不伪造 FAILED。
相同执行身份不同参数拒绝，相同参数返回持久化观测结果。账本中不保存 SSH/HTTP 凭证。

可选装配同时开启 `tiny.scheduling.mysql-example.ssh-enabled=true`、`delivery-enabled=true`，
并提供独立 `delivery-secret`（至少 32 字符），增加 `mysqlHttpDeliveryPoll`；默认仍关闭。
本轮未替换应用镜像或在业务应用开启此装配。

上述 SSH 探针命令已升级并验证：真实制品 → Handler submit 返回 ACCEPTED → query SUCCESS；
重建接收服务及账本对象后查询/重复提交结果不变；错误 attempt 拒绝；100 行逐字段一致、金额 110000 分且无重复。
临时库的新建/重复 SpringLiquibase 及模块快速回归同时通过，临时资源回收。
进程故障与 HTTP/CALLBACK 组件验证见下节；正式 PVC、平台 Worker 与任务链执行仍未完成。

### H02 真实子进程故障验证（2026-09-21）

`ExampleDeliveryRecoveryProbe` 已加入 `verify-mysql-example.py` 默认隔离集群验收：

- 子 JVM 提交 ACCEPTED 后直接 `Runtime.halt(23)`；新接收服务经真实 HTTP 查询重新派发并完成，回执和接收行各 1 条。
- 第二次尝试由真实执行代码领取 RUNNING；父探针持有数据集行锁，阻止其进入接收事务，确认 RUNNING 后终止该子 JVM。
- 确认子 JVM 退出并释放屏障后，重建账本/服务并查询，状态仍为 RUNNING，不自动抢占、不增加接收行；业务清理守卫拒绝清理未确认作业。

没有通过 UPDATE phase 制造故障状态或通过结果。测试最后仅在确认自有子进程已退出后删除该隔离 fixture 的两条账本，再对称清理数据；
业务平台的 RUNNING 恢复策略没有放宽。临时库、账号、Pod、Secret 已由外层脚本回收。
本轮同时通过真实新建/重复 SpringLiquibase、原 HTTP/gRPC 作业与受控回调、HTTP 接收幂等回归。
边界：验证的是接收服务子进程故障，不是平台应用 Pod/Worker 迁移故障；H02 CALLBACK 独立验证见下节，不能沿用原作业回调结果宣称已完成。

### H02 CALLBACK 持久化投递（2026-09-21）

新增 `mysqlHttpDeliveryCallback`，仅在 SSH、delivery、callback 三个开关同时开启时注册。
HTTP 提交携带平台生成的 callback token；接受任务与加密 outbox 意图同事务提交，
AES-GCM AAD 绑定作用域及 delivery instance/attempt。相同执行身份不能切换 POLL/CALLBACK 或重新绑定 token。
终态后投递器调用配置的 `JobResultCallback` SPI：60 秒领取租约、失败 5 秒后重试、最多 10 次后 DEAD；
PENDING/DEAD 均阻止自动清理，查询兜底仍返回数据库权威终态。
原作业与交付作业使用不同 key 前缀筛选领取，避免共享 outbox 时错误消费。

```sh
python3 deploy/standard_cluster/verify-mysql-example.py --ssh-image tiny-mysql-ssh:local-20260921-e3-7
```

上述组合探针已通过真实 SSH 制品与 HTTP/CALLBACK 提交、首次回调拒绝、接收服务重建后重投、
密文存储、错误 token 重绑定拒绝、查询兜底、重复回调受控幂等及原派发器拒绝领取 H02 事件。
同时回归原 HTTP/gRPC 回调、进程故障探针、POLL 与 100 行/110000 分逐字段一致性。
这里的回调接收端是受控 SPI 实现，回调并非跨网络 HTTP 请求，也不是实际平台状态机；
平台注册、真实 callback token 生命周期、Worker/任务链推进与 E4/E5 尚未验证。
