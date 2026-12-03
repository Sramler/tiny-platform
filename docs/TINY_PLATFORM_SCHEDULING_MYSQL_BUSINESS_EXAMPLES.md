# MySQL 卸数业务示例：HTTP / gRPC / Shell 调度扩展验收设计

状态：部分实施。最新本机七模式单任务、五节点卸数交付链、真实页面触发及控制场景证据见 [开发环境验收记录](TINY_PLATFORM_SCHEDULING_LOCAL_ACCEPTANCE_20260921.md)。完整 UI 创建/编排/发布与故障矩阵尚未全部覆盖，E4/E5 不标记全部完成；下文阶段记录中的“未部署”等描述为当时历史状态。
日期：2026-09-20。目标环境：standard_cluster，真实双节点应用、真实 MySQL、真实网络/进程。

本文件是后续实施和验收任务书，不用历史 Demo 结果代替本方案的通过证据。
参考 PostgreSQL/Perl 会话的加工分层、文件和完成标志范式；数据源为 MySQL，不引入 PostgreSQL、PL/Perl 或 PostgreSQL RULE。

## 1. 范围与当前基线

- 当前 JobHandler 已定义 HTTP / GRPC / SHELL、SYNC / CALLBACK / POLL，以及 submit/query/cancel；每个 Handler 固定声明一种结果方式。
- 当前 standard_cluster 实测仅注册三个 BEAN/SYNC 执行器。Shell 有 Perl 5.38.2，但数据库模块、脚本、授权和业务结果协议尚未部署。
- 现有 dev JobHandlerDemoRuntime 是内存作业与 loopback 示例，不能证明跨节点持久化、远端重启或 SSH 卸数能力。
- 任务链 DRAIN 已有真实业务证据；运行中任务检查点暂停、executionEpoch 全链路、强制终止仍未接入，见执行控制设计。
- 本示例不修改真实业务表、不向真实外部接收方传输数据；使用专用合成数据、验收账户和受信接收服务。
- 首阶段让实际业务跑通，不把检查点暂停当成 Shell/SSH 卸数的前置条件，也不把正常终止进程等同于业务可恢复。

## 2. 统一业务：日终增量、全量加工及卸数交付

同一组数据验证三种模式，避免三个无关的“打印成功”示例。

1. HTTP 校验并封存日期批次，确定数据集版本和前日基线。
2. gRPC 生成当日净增量，再生成当日有效全量快照。
3. Shell/Perl 将 MySQL 快照导出为 TXT，并发布 `.ok`。
4. HTTP 接收服务验证文件、行数和校验和，模拟外部平台幂等入库并返回接收回执。

可单独测试：每个任务由 fixture 预置其输入，不要求只能从整条任务链进入。
正式混合链要求逐节点引用前驱返回的业务标识，不从“今天最新批次”隐式查找输入。

### 固定验收数据

每次验收使用独立 datasetKey；业务日期固定为 2099-09-11，基线为 2099-09-10。
这些日期只是测试分区，不允许按日期范围清理非本次数据。

- 前日基线：ID 1–100，共 100 条，每条 amountCent=1000，金额合计 100000 分。
- 当天更新 ID 1–10，金额改为 1500 分，共 10 条。
- 当天删除 ID 11–15，共 5 条。
- 当天新增 ID 101–105，每条 2000 分，共 5 条。
- 当天新增并删除 ID 201、202，保留 4 条原始流水，但日终净变化为零。
- 原始流水共 24 条；最终增量 20 条：INSERT=5、UPDATE=10、DELETE=5。
- 最终有效全量 100 条，amountCent 合计 110000 分；不包含 11–15、201、202。
- 增量 DELETE 使用墓碑；本方案 full 明确只含有效行，不继承历史 INSERT/UPDATE 标签来表示“今天变化”。
- 第二个作用域使用相同业务 ID、不同金额，验证查询、文件、回调和接收端不会串租户。

另设空数据集和无变化日期两个不同场景：空数据集 full/increment 均为 0；无变化日期 increment=0，但 full 继承前日 100 条，不能错误清空。

## 3. 示例数据与批次模型

在现有 MySQL 实例创建专用验收数据库（拟名 tiny_scheduling_example），与 tiny_web 调度运行库区分；不能把演示业务字段加进 scheduling_*。
沿用 MySQL 单数表命名，用前缀表达层次，不照搬 PostgreSQL schema：

- example_dataset：数据集归属、版本、业务日期、封存状态。
- example_business：合成业务当前行。
- example_change：原始流水，包含业务 ID、操作、顺序及数据集版本。
- example_increment：当天净增量。
- example_full：当天有效全量。
- example_export_batch：批次、来源版本、制品引用、行数、SHA-256、生成/接收状态。
- example_export_increment / example_export_full：与对应 TXT 列集合相同的明细快照。
- example_remote_job：作业 ID、所属作用域、请求摘要、状态、执行所有者及租约、结果/错误。
- example_callback_outbox：已持久化结果的回调待发送记录及确认状态。
- example_receipt：接收批次、摘要和幂等回执。
- example_received_row：模拟下游实际接收的数据，用于最终内容断言。

所有业务表保存 tenant_id；平台数据明确 tenant_id IS NULL，租户数据必须匹配可信上下文。
平台空值唯一性使用项目现有的规范化作用域键/生成列机制，不能依赖 MySQL UNIQUE 对 NULL 自动互斥，也不创建 tenant_id=0 的伪租户。
记录和唯一键至少包含作用域、datasetKey；批次内行唯一键还包含业务 ID。禁止跨数据集按裸 ID 查找。

封存后不可原地修改输入；修数产生新 revision/batch。初版 fixture 在同一事务完成种子并封存，执行端只读该封存数据集。
不要直接用 MAX(自增ID) 作为已提交水位：ID 分配顺序不等于事务提交顺序。真实业务后续需另行设计 CDC/事务水位，不能宣称本示例已解决持续写入中的一致性截取。
金额使用整数分；日期和时区契约固定；大结果留在业务库/文件，不放入调度参数或超出 JobHandler 结果大小限制。

## 4. 任务示例及能力

以下 Handler 名称为拟定稳定标识，只有部署且能力目录可见后才允许建任务。
初始 scheduleType=NONE、enabled=true、blockStrategy=WAIT、maxRetry=0。Cron 触发另设独立测试，默认不开定时以免持续污染。
失败重试用例单独设 maxRetry=1；超时阈值必须区分提交超时、业务完成期限和控制确认期限。

### H01：HTTP 同步批次准备

- Handler：`http:mysqlBatchPrepareV1`，SYNC，queryable=true，cancellable=false。
- 输入：datasetKey、businessDate、previousDate、fixtureRevision；不得由用户参数指定 tenantId、URL、SQL 或凭证。
- 调用受信业务服务 `POST /example/jobs/prepare`（目标接口草案，不是已有平台匿名接口）。
- 事务内校验前日基线、封存数据集，创建/复用相同业务幂等键的批次。
- 只在持久化完成后返回 SUCCESS，结果包括 batchId、sourceRevision、baselineRows=100、sourceEvents=24。
- 相同请求重复提交返回同一批次；同 key 不同输入返回冲突。
- 负例：基线不存在、日期不合法、跨域批次、请求超时后重新查询原作业，均不能误判成功或重复封存。

### G01：gRPC 同步净增量加工

- Handler：`grpc:mysqlIncrementBuildV1`，SYNC，queryable=true，cancellable=false。
- 输入：H01 的 batchId；使用强类型 Protobuf `BuildIncrement` 请求/结果，不使用通用任意方法名或任意 SQL。
- 按已封存输入和前日基线处理 INSERT/UPDATE/DELETE，写入 example_increment 后提交。
- 返回 incrementSnapshotId、rows=20、insertRows=5、updateRows=10、deleteRows=5、ignoredNetZero=2。
- 小数据集同步；大批量不是无限拉长 RPC deadline，应使用单独的异步 Handler。
- 验证每个 ID 的最终值，不只核对总行数；重复 RPC 不增加行数。

### G02：gRPC 异步全量加工

- Handler：`grpc:mysqlFullBuildCallbackV1`（CALLBACK）和 `grpc:mysqlFullBuildPollV1`（POLL），均 queryable=true。
- 两个 Handler 是相同业务的结果通道变体，必须用不同 batch 验收，不在一条链里对同一输出同时加工。
- `SubmitFullBuild` 只返回 ACCEPTED + remoteJobId；独立执行线程按持久化作业记录处理，不能只存在 ConcurrentMap。
- `GetJob` 查询进度、业务状态、结果；CALLBACK 通过已认证结果入口和持久化 outbox 重试送达。
- 最终写入 example_full，共 100 条，金额 110000 分；只有提交完成才能发 SUCCESS。
- 同步调用线程返回不代表业务结束；平台实例应保持 RUNNING/WAITING_RESULT，后继不能提前开始。
- 第一阶段 cancellable=false；实现并验收确认取消协议后使用明确版本化能力，不能先置 true。

### S01：Shell/Perl 同步 MySQL 增量卸数

- Handler：拟 `shell:mysqlIncrementExportV1`，SYNC，queryable=true，cancellable=false。
- 这是业务 JobHandler 包装器，内部调用固定白名单脚本；不替换既有带内容摘要的普通脚本注册机制。
- 输入：incrementSnapshotId、batchId、businessDate；部署配置固定脚本、数据库连接引用及输出根目录。
- Pod 内方式：专用低权限执行环境安装 Perl + DBI + DBD::mysql；或选择 mysql 客户端路径，初版固定一种，不能静默切换驱动语义。
- 脚本从 MySQL 写入该批次导出明细快照，再从该快照读取并生成 TXT，保证查表可重现实际文件内容。
- 同步等待脚本退出，同时将脱敏日志写入任务日志。退出码 0 后还需核对批次状态、制品及清单，不能仅凭 exit 0 判成功。
- 结果返回 artifactId、rows=20、SHA-256、batchId，而不是返回文件全文或任意本地路径。
- 暂不支持任务级暂停/强停；普通脚本超时若不能确认退出，保持结果待确认并查询，不自动启动替代作业。

### S02：SSH + Shell/Perl 异步 MySQL 全量卸数

- Handler：拟 `shell:mysqlFullExportSshPollV1`，POLL，queryable=true，cancellable=false。
- tiny Java 通过 SSH 库连接受信执行服务器，调用固定 runner；不使用 Kubernetes exec/Job/suspend，也不要求远端安装 tiny 应用。
- 验收服务器可用当前集群内专用 SSH runner Pod 模拟外部 Linux 服务器；SSH 是真实连接，脚本不在应用 JVM 中执行。
- SSH 库应校验 pinned known_hosts、公钥身份与目标白名单，禁用 agent forwarding；密钥来自受控 Secret，不放任务参数/命令行/日志。
- `runner submit` 返回 remoteJobId；`runner status` 从持久化账本读取结果。操作名/脚本 ID 固定，参数编码为受限结构化载荷，不拼接 Shell 字符串。
- runner 必须持久化领取和运行身份；跨节点或进程失联时保持 UNKNOWN，不能单靠租约过期重复启动尚未确认退出的脚本。
- 真实作业处理 fullSnapshotId 并生成 100 行全量文件，保存远程制品及结果；SSH 断开后可重新查询同一作业，不重发新作业。
- 第一阶段采用 POLL，无需远端主动回连。后续 CALLBACK 需另加认证回调能力，不能把 stdout 当持久化回调。
- SSH 远端方式的 Perl/数据库驱动安装在远端；Java 使用 SSH 库时不要求 tiny Pod 安装 ssh 命令行。

### H02：HTTP 异步交付与接收确认

2026-09-21 实施进展：严格 TXT/OK 接收校验、真实 loopback HTTP 上传、MySQL 接收行与回执原子提交已实现。
隔离集群探针验证 100 行/110000 分、重建服务后的重复回执、摘要冲突/认证/作用域/格式拒绝。
后续已串接真实 SSH 制品传输→HTTP 上传→MySQL 接收，100 行与导出快照逐行一致且重复安全。
后续已补 HTTP/POLL Handler、持久化 ACCEPTED 与异步接收入库，真实 SSH 制品验证 ACCEPTED→SUCCESS，
接收服务重建后查询/重复提交结果一致。
已实测子 JVM 在 ACCEPTED 后退出可由查询恢复；RUNNING 在数据库屏障前被终止后保持未确认、不抢占、不重复入库且清理被拒绝。
H02 CALLBACK 的加密 outbox、有限重投、查询兜底与派发器隔离已实现并通过真实 SSH/HTTP 提交组件验证；
回调接收端仍是受控 JobResultCallback SPI，不是网络回调或平台状态机验收。
平台 Pod/Worker 故障演练及实际任务链仍未接入。
后续目标契约如下，不将组件验收外推为异步交付全部完成。

- Handler：`http:mysqlDeliveryCallbackV1`（CALLBACK）、`http:mysqlDeliveryPollV1`（POLL），queryable=true，cancellable=false。
- 输入：exportBatchId、artifactId；受信接收服务目标由部署配置固定，不允许用户填写任意 URL。
- 文件通过受控传输通道上传到接收服务临时区域，不能让接收服务去读取发送端的 Pod 本地路径。
- 提交成功只返回 ACCEPTED；接收服务核对清单、SHA-256、实际解析行数、字段及批次身份后，持久化接收数据和回执。
- 最终 SUCCESS 表示本示例定义的“接收并完成模拟入库”，不是仅拿到 HTTP 200/202。
- 同一作用域+交付批次+摘要重复提交返回同一回执；同批次不同摘要拒绝，不覆盖已交付文件。
- 各通道变体独立测试；CALLBACK 丢失时通过查询收敛，重复及乱序通知不能覆盖终态。

## 5. 文件及业务完成协议

- 存储位置：受控根目录下 `YYYYMMDD/batchId/business_data_increment.txt` 或 `business_data_full.txt`，并有同名 `.ok`。
- batch 子目录是避免同日重跑覆盖已交付文件的明确增强；保留日期目录和 TXT/OK 范式。
- TXT：UTF-8、固定列顺序、Ctrl-A 分隔。明确 NULL 和字段转义规范，并让生成端与接收端共用契约测试；不能简单 split 换行后宣称支持嵌入换行。
- 初版规范：反斜杠、Ctrl-A、换行、回车进行可逆转义，NULL 为未转义的 `\N`；字面量 `\N` 必须转义反斜杠。验收加入这些特殊字符。
- rows=0 时 TXT 严格 0 字节，不写表头；OK 仍存在且 rows=0。有数据时含表头，rows 不计表头。
- `.ok` 至少含 file、batch_id、data_date、rows、bytes、sha256、format_version；来自同一制品快照。
- 先生成并关闭/同步 TXT 临时文件，再在同文件系统原子发布 TXT，最后发布 OK；接收端看到 OK 仍需验证摘要及实际文件，不能只看标志存在。
- 数据库与文件系统不能被当成同一事务。批次状态区分 SNAPSHOT_READY / FILE_READY / DELIVERY_PENDING / DELIVERED / FAILED；中断后按已提交快照和校验重建缺失文件，而非覆盖已交付版本。
- exp 明细字段与 TXT 一致；批次/文件元数据放独立批次表，用作用域、导出日期/时间等受控快照定位关系关联，不私自给 TXT 增加数据库内部 ID。
- 验收阶段存储可用受控共享卷或 SSH 服务器制品目录；双节点必须通过 artifactId 访问同一不可变文件，不能假设两个 Pod 的 `/tmp` 相同。

## 6. 任务链示例

### CH01：日终串行闭环

H01 准备批次 → G01 净增量 → G02 全量 → S02 SSH 全量卸数 → H02 全量交付。
最终断言接收端有效行=100、金额=110000 分、源快照/导出快照/TXT/回执一致。

### CH02：混合模式并行分叉与汇合

H01 → G01 → G02；G02 成功后分叉执行 S01 增量卸数和 S02 全量卸数；两者成功后汇合到校验任务，再进入交付步骤。
用现有支持的 AND 汇合语义，确认两个输出都完成才允许校验；不增加仅有图形没有执行语义的网关。
增量和全量交付到不同验收接收数据集，不能同一接收表重复应用两份数据后误称正确。
图上跨节点连线标注业务输出引用和成功依赖；异步 ACCEPTED 不算满足依赖。

### CH03：失败重试及分流

预置一次性、持久化故障注入，在导出提交前明确失败；人工重试只重跑失败节点，前驱 batch/revision 不变。
校验成功前驱实例不增加，旧失败 attempt 保留，新尝试引用原输入；最终接收结果无重复。
文件提交成功但响应丢失属于 UNKNOWN 查询收敛场景，不作为可直接重试的 FAILED。
另建排他网关按明确 FAILED 进入告警/补偿示例；已消费失败结果进入补偿后，原节点手动重试应安全拒绝。

### CH04：DRAIN 与子链

将 S02 异步卸数封装为子链，在其 RUNNING 时暂停父链：已有远端作业允许完成和记账，但 H02 不派发。
确认活动作业完成、父链处于暂停后恢复，只执行剩余步骤。
再加子链独立暂停：恢复父链不解除子链暂停。记录父/子 runId、remoteJobId、控制命令、文件摘要。
这是任务链排空，不要求脚本具备检查点，也不描述成“脚本在处理中被暂停”。

## 7. 参数与结果模板

任务参数只表达业务选择。准备任务示例：

```json
{"datasetKey":"e2e_unload_<runKey>","businessDate":"2099-09-11","previousDate":"2099-09-10","fixtureRevision":1}
```

前驱输出引用使用当前任务链已经验证的参数映射机制；不得为文档虚构 `${nodes.*}` 等未支持语法。
后续任务保存明确的 batchId/snapshotId/artifactId，单任务验收由 setup 注入，混合链从不可变前驱输出映射。
参数映射若当前实现不能实现类型安全取值，须作为实施缺口补测试，不在脚本里查询全局“最新结果”绕过。

成功结果摘要范式：

```json
{"batchId":"<batch>","artifactId":"<artifact>","rows":20,"sha256":"<digest>","receiptId":"<receipt>"}
```

平台负责的 tenant、instanceId、attempt、认证凭证从可信 Invocation 派生，不接受任务参数覆盖。
当前 Invocation 不带 executionEpoch；第一阶段不能声称已按执行段隔离旧事件。检查点阶段须同步扩展 Invocation、账本、回调/查询协议及鉴权后再验收。
业务幂等键（作用域+数据集版本+操作）跨平台重试保持稳定；平台 instance/attempt 幂等键只用于执行尝试身份，不可代替业务去重键。

## 8. 验收用例与判定

每个结果模式至少做：真实提交、观察中间态、最终结果、任务日志、数据库副作用和重复提交。

1. H01/G01/S01 同步成功：最终数据/制品已经提交才返回；错误退出不能 SUCCESS。
2. G02/H02 CALLBACK 与 POLL 各一轮：实际观察 RUNNING/WAITING_RESULT，再到终态；验证后继启动时间晚于业务提交。
3. S02：真实 SSH 提交→断开→再次 SSH 查询同一 remoteJobId→文件完成；提交次数/作业数均为 1。
4. 空数据：TXT=0 字节，OK rows=0；无变化日 full 保留前日数据。
5. 转义：包含 Ctrl-A、换行、反斜杠、NULL、中文的数据逐字段往返一致。
6. 业务失败与手动重试：仅一次受控故障，最终成功；对比 run/attempt/snapshot，成功前驱不重跑。
7. 提交响应丢失、重复回调、错误签名、错租户、旧 attempt：有明确拒绝/幂等结果，不能污染新执行。
8. 相同任务同时从两个节点触发：串行/丢弃/覆盖分别验收；覆盖不支持取消的远端任务时必须拒绝/等待确认，不能启动第二份作业。
9. CH01/CH02/CH04：串行、并行汇合、父子 DRAIN；逐节点数据库断言不能只检查整链 SUCCESS。
10. 业务服务重启后已提交 remoteJobId 可查询；不能因有共享表就推断旧工作停止并抢跑。未知在途写入保持待确认，确认可安全恢复才继续。
11. 浏览器真实任务管理/编排：能力选项、JSON 参数、执行一次、运行中状态、日志、失败原因、暂停/恢复入口与后端真实结果一致。
12. 清理：无活动实例/远端作业后精确回收本次 fixture、制品、回执、调度关联记录，残留门禁通过。

证据至少包括：工作区制品摘要、镜像 digest、迁移版本、任务/链/版本/run/instance/attempt/Worker、remoteJobId、批次及制品摘要、预期/实际数据断言、日志/页面证据、清理结果。
生产外部接收方未配置前只验收受信模拟接收服务，不扩大为实际外部生产平台已接通。

## 9. 与执行控制增强的分期

第一期：以上真实提交、查询/回调、业务幂等、SSH卸数、文件交付、任务链 DRAIN、基本失败重试。未知状态安全保留属于负例通过，不代表远端终止成功。

第二期：实现并消费 JobControlHandler，新增可合作的分批导出脚本/HTTP/gRPC 控制作业：

- 在处理 100 条中的 40 条后请求暂停，事务边界保存检查点，确认物理执行退出。
- 逻辑互斥保留；恢复分配新 epoch，处理剩余 60 条，最终 100 条且无重复/遗漏。
- 控制通道不被繁忙业务线程池占满；控制确认与业务 SUCCESS 分开。
- 强制终止仅针对可确认的受管执行单元；SSH 中断、RPC deadline、Pod 删除请求不是最终停止证据。
- 旧 epoch 结果、晚到控制确认及副作用防护必须同时验证，不以仅平台拒收旧回调代替业务写端约束。

上述第二期当前未实现；UI 在能力未注册前不得展示可用按钮。具体状态/账本契约引用执行控制设计，不另造第二套冲突状态机。

## 10. 实施任务及交付边界

### E1：示例业务模块与数据种子

2026-09-20 实施进展：新增 `examples/scheduling-mysql/` 可选 Maven 模块、独立 SpringLiquibase schema、
封存合成数据与增量/全量加工、按作用域精确清理。`verify-mysql-example.py` 已在 standard_cluster 的
一次性真实 MySQL 库通过首次/重复迁移及撤销 DDL 权限后的加工验证（24 事件、20 增量、100 全量、
110000 分、重复加工幂等、跨租户拒绝与数据集回收）。这属于 E1 数据层证据；应用镜像与 `tiny_web` 未变更，
E2–E5 尚未交付，不能作为多模式调度验收。可执行入口与边界见 `examples/scheduling-mysql/README.md`。

建议独立可选示例模块，由 tiny-platform-boot 显式装配，依赖 tiny-scheduling-api；业务 SQL/脚本不得进入调度核心。
采用专用 acceptance profile + 显式开关，不启用整套 dev 配置，不原地放宽现有 dev-only Demo 限制。
拟目录 `examples/scheduling-mysql/` 保存数据定义、fixture、SSH runner/Perl、协议及验收工具；实际模块命名按模块治理门禁确定。
负责专用库、最小 DB 账户、数据集封存、精确清理；真实 SpringLiquibase fresh/存量/重复迁移通过后才能声明完成。

### E2：HTTP/gRPC 服务及 Handler

2026-09-20 组件实施：`ExampleJobStore` 持久化 ACCEPTED/RUNNING/终态，业务结果与加工副作用同事务提交；
仅可重新入队未领取的 ACCEPTED 作业，未知 RUNNING 不抢占。`ExampleTransports` 使用真实回环 HTTP 和
gRPC/HTTP2，服务凭证绑定固定作用域，不接受请求参数指定租户、地址或 SQL。`ExampleConfiguration` 仅在
Maven 示例模块存在、`scheduling-mysql-acceptance` profile 及显式 enabled 同时生效时注册三项 PLATFORM Handler：
`mysqlHttpPrepare`、`mysqlGrpcIncrement`、`mysqlGrpcFullPoll`。不运行启动迁移，不自动种子，不注册 CALLBACK/取消能力。

真实组件探针已通过：HTTP 同步加工、gRPC 同步加工与异步轮询、重复请求、变更请求拒绝、错误服务凭证、
错租户/remoteId、服务对象重建后读取原结果、未入队 ACCEPTED 恢复、前置失败无全量副作用、
新 attempt 成功且旧失败记录不变。注意“服务对象重建”不是 Pod 故障或双节点并发验收。
4 项快速测试通过（含默认关闭、生产 profile 拒绝、只注册真实支持组合）；初次回环绑定被沙箱拒绝，获准重跑后通过。
新增 `mysql-example-002` 由真实 SpringLiquibase fresh/repeat 执行通过。

后续回调组件实施：新增 `mysql-example-003`，outbox 保存 AES-GCM 凭证密文及平台 instance/attempt，
密文 AAD 绑定作用域和执行尝试。提交事务保存投递意图，终态后由回环 HTTP/gRPC 调用平台回调 SPI；
60 秒领取租约、失败 5 秒重试、10 次上限后 DEAD；PENDING/DEAD 阻止自动清理。
HTTP/gRPC 的组件探针已验证受控接收器拒绝后服务对象重建重投、重复回调幂等、错误 token 拒绝、凭证不明文落库。
该探针的接收器是受控测试实现，不等于真实 HandlerExecutionService 的旧 attempt/终态并发验证。
配置需独立 callback-enabled、callback-key 及平台回调 Bean，才注册 `mysqlGrpcFullCallback`；默认不新增该能力。

剩余：CALLBACK 在真实调度状态机的幂等确认与旧 attempt 拒绝验收、H02 文件接收服务、跨 Pod/进程故障及完整调度验收。
当前不能把三项组件通过写成 E2 全部完成。

同一现有应用节点可承担业务服务角色，但必须真实 HTTP / HTTP2 RPC 通信；进程角色、目标服务、独立线程池和持久化作业明确。
新增 first-party 控制面接口同步 DTO/权限载体/菜单依赖和回归；服务间调用使用受信身份，不能借浏览器 Session 或匿名豁免。
实现业务事务、outbox、查询、幂等接收，不以循环内存模拟完成。

### E3：Shell/SSH 环境与制品

2026-09-21 组件进展：Perl DBI/DBD::mysql 固定 SQL 导出脚本与锁定依赖的独立非 root 镜像已实现，
在 standard_cluster 一次性 MySQL 库通过真实 20 行增量、100 行全量、零行、重复导出及 TXT/OK/数据库一致性验证。
脚本写入 EXPORTING/FILE_READY，EXPORTING 阻止清理；文件按作用域隔离并拒绝覆盖不同内容。
格式单测 12 项通过。具体镜像摘要、运行命令及边界见 `examples/scheduling-mysql/README.md`。
首轮通过探针启动独立 Perl 进程，不是调度 Worker 调用。
后续真实跨节点 SSH 组件探针已通过：A 节点 Java Shell/POLL Handler → B 节点 SSH runner → Perl 卸出 100 行；
新 JVM 重连查询、重复提交结果一致、错误主机密钥及作用域/attempt 拒绝均通过。
OpenSSH 严格目录校验未关闭，非 root 用户在挂载卷内创建安全 home/.ssh。
实际 Worker 接入、runner Pod 重建恢复、共享制品存储与 H02 平台全链路交付仍未完成，不能据此宣布 E3 全部交付。
具体镜像摘要、可重跑命令及临时资源边界见示例 README。

固定 Linux 镜像依赖版本、脚本摘要、运行账户、数据库权限、网络策略和存储；macOS Perl 原生模块不能直接拷到 Linux。
本地 Shell 和远程 SSH 分别验收；脚本只接受受限业务参数，不允许任意 SQL、路径或 `--force` 覆盖已交付批次。
SSH runner 用真实 Shell/Perl 执行而非 sleep + 假结果，提交/查询协议和进程状态持久化。

### E4：任务管理与任务链种子

只在能力目录可见且 E1–E3 通过后注册各任务和 CH01–CH04；默认无定时。
通过真实 API 建任务、发布和触发；禁止 SQL 直接改运行状态制造通过结果。
成功后可显式保留演示定义和证据供用户查看；普通自动验收 finally 清理，未知执行禁止强删。

### E5：双节点完整验收

先单任务各模式/结果通道，再混合拓扑，再竞争/断连/重启负例，最后真实浏览器闭环。
构建包含获批工作区代码，镜像导入两节点，迁移和服务配置一致；API健康/编译不是业务完成门禁。
日志与回调凭证脱敏，测试清理与报告必须一起交付。明确区分已通过、未执行、失败以及安全拒绝。

## 11. 关联

- [JobHandler 当前契约](TINY_PLATFORM_JOB_HANDLER.md)
- [任务与任务链执行控制增强](TINY_PLATFORM_SCHEDULING_EXECUTION_CONTROL_DESIGN.md)
- [standard_cluster 已有验收记录](../deploy/standard_cluster/SCHEDULING-CONTROL-IMPLEMENTATION.md)
- [原本地 Demo：不是本方案的集群验收结果](TINY_PLATFORM_JOB_HANDLER_DEMO.md)
