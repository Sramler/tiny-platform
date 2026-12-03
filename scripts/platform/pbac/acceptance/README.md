# PBAC 场景执行门禁

从仓库根运行。此目录只做代码门禁与采集，不声明目标已实现。

PBAC-01 动作/边界盘点继续使用现有 `inventory.py`，实际应用导出的 catalog/schema 是动作真相源，不维护第二套手写动作目录：

```sh
python3 scripts/platform/pbac/inventory.py --runtime-directory /absolute/private/idea-export \
  --budget-reference /absolute/private/existing-reviewed-budget.json \
  --output /absolute/private/action-boundary-inventory.json
python3 -m unittest discover -s scripts/platform/pbac -p test_inventory.py
```

`runtime-directory` 包含同次实际启动的 `catalog.json`、`schemas.json`、`runtime.json`；若有 `modules.json`，按实际注册的 module id 绑定每个动作的唯一所有者，缺失则明确 UNKNOWN。输出保留原注解文本库存，附加 `runtimeFreeze`：完整属性/schema、执行点、输入 SHA、源码字面量行号及模块目录。源码匹配仅供定位，动态生成的动作可能没有字面量，不是 Java 解析结果或最终 PEP 时点证明。重复动作/执行点、目录/schema 不一致、模块归属缺失或重复（提供模块文件时）直接失败。

所有动作的来源能力、使用作用域、一致性、撤权时限、线性化点与预算适用性必须逐项审阅；自动关联结果始终为 `REVIEW_REQUIRED_NOT_PASS`。既有预算只保存引用和摘要，不将导航预算扩展成全域阈值。重新执行会重新绑定当前源码，不证明运行制品与源码相同；实际 IDEA 启动、HTTP 准入和业务执行验收仍独立记录。输出权限固定 0600。

工件同时绑定目标设计文件摘要，引用 §3.2/3.3/4.2/4.3/5.3 的共同约束；仅当章节正文出现完整反引号动作名时自动添加逐动作契约引用。不展开 `list/view` 等缩写、不按模块猜测动作、不将目标条款写成已执行证据。已有明确契约可用于填写审阅依据，但具体动作等级、授权线性化点、数值时限与容量预算仍需明确确认。

```sh
python3 scripts/platform/pbac/acceptance/verify_scenarios.py
python3 -m unittest discover -s scripts/platform/pbac/acceptance -p 'test_*.py'
python3 scripts/platform/pbac/acceptance/verify_scenarios.py --require-complete
```

前两条检查库存和采样算法。第三条在场景仍有缺口时退出 1。清单中的每个 `command` 是实际 Maven selector；只有唯一 Maven 生命周期拥有者执行。MySQL fixture 必须使用已有测试 harness 创建的 UUID 自有数据库，不得将个人业务库作为测试目标。运行后可以采集真实 Surefire testcase：

```sh
python3 scripts/platform/pbac/acceptance/collect_receipts.py --output /tmp/pbac-scenario-run-receipt.json
```

输出文件必须不存在，权限 0600。报告 SHA、源码 SHA 和文件时间仅用于漂移诊断，不能证明该报告执行了当前源码；最终执行者必须绑定交付制品、运行日志、拓扑和精确场景断言。库存、组件、SQL、实际 App、standard_cluster 是不同证据层级。不得把所有 selector 通过换算成全部场景通过。

HTTP 采样器只执行 GET，不创建故障、不改授权、不清理数据库。凭据只通过 `headerEnvironment` 指定的环境变量读取，配置和输出不包含凭据与响应正文：

```sh
python3 scripts/platform/pbac/acceptance/measure_http.py --config /tmp/pbac-measurement.json --output /tmp/pbac-measurement-result.json
```

配置示例（预算必须来自实际 G0 冻结，示例没有虚构阈值）：

```json
{
  "phase": "hot",
  "topology": "local owned fixture; node A/B and storage identifiers required",
  "artifactSha256": "actual delivered artifact digest",
  "policyEpoch": "actual epoch",
  "samplesPerWorkload": 1000,
  "concurrency": 8,
  "timeoutSeconds": 5,
  "workloads": [
    {"tenant":"owned-A","node":"A","operation":"allowed-read","url":"http://127.0.0.1:9000/owned-read-route","expectedStatuses":[200],"headerEnvironment":{"Cookie":"PBAC_MEASUREMENT_COOKIE_A"}},
    {"tenant":"owned-B","node":"B","operation":"revoked-read","url":"http://127.0.0.1:9001/owned-read-route","expectedStatuses":[403],"headerEnvironment":{"Cookie":"PBAC_MEASUREMENT_COOKIE_B"}}
  ],
  "budgets": {}
}
```

记录每次完整响应延迟、状态安全断言、字节数、按租户的最近秩 p95/p99、总墙钟吞吐。单响应最多 1 MiB、并发最多 64；传输失败记状态 0。实际 URL 必须选择无副作用的受控读取。采样阶段 `cold/change/storm` 还要求 `phaseEvidenceSha256`，指向真正冷启动、发布或故障操作记录的摘要；标签本身不制造该故障。采样结果持续为 INCOMPLETE，退出 2，直到最终执行者补齐比较与遥测，不能将采样程序执行成功当验收 PASS。

S19 尚缺真实 cold reset/业务基线/多规模数据增长执行器及授权分段计时、SQL 次数、扫描行、CPU/GC采集；必须明确相同硬件、一致性要求和实际预算。S20 尚缺自有租户批量撤权/大策略/组织增长执行器、失效事件操作记录、队列/回源/扫描行遥测及另一租户隔离预算。两者可立即复用该工具采集同时运行的两个租户，故障注入由唯一部署拥有者对明确自有资源执行。SQL 和扫描行缺数据时返回 null，绝不由请求数量推算。

## 有界自有 MySQL 测量

新增 `PbacOwnedPerformanceMySqlIT#measureOwnedColdHotAndRevocationIsolationWithoutInventedBudgets`，复用实际 Camunda、386/183/408 来源与原始认证测试夹具。一个随机 UUID 库、两个自有 TENANT、184 个有界样本：首用、同 RR 业务基线、生产授权热路径，随后来源条件有限变更与另一租户同时读取，最后验证撤权后为空与其他租户仍可见。列表、XML 单对象读取及真实引擎 claim 最终写均经过当前生产 SourceReader/PDP；原始认证只建立一次，阶段间不续签。

唯一 Maven 拥有者运行 manifest 的精确 selector。`PBAC_MEASUREMENT_OUTPUT` 必须为不存在的 `/tmp` 文件；结果 0600，数据库创建与清理均由既有随机自有库 harness 执行。直接 SQL 列表/点读取是低层业务控制基线；严格写基线调用相同引擎 claim。不要把列表 SQL 控制基线当完整 HTTP 业务对等基线。

```sh
python3 scripts/platform/pbac/acceptance/summarize_owned_samples.py \
  --samples /tmp/pbac-owned-performance-fresh.csv \
  --output /tmp/pbac-owned-performance-summary.json
```

JDBC 代理保持 `InfrastructureProxy` 原数据源资源键，授权与 Camunda 使用同一原事务；仅数实际执行及客户端读取行，不冒充 DB examined rows。来源变更遵守 tenant → condition 锁序；SQL 故障不是授权拒绝，不吞掉。并发期间 A 可见或不可见均记录，来源最后一次撤权提交之后必须拒绝，B 每次必须允许且不泄露另一租户对象。首用不等同缓存清空后的真正 DB/JVM 冷启动；有限两个租户不等同大租户、事件风暴及全生产硬件。预算、完整审计成本、CPU/GC、扫描行、真正冷启动和集群执行证据不足时仍 INCOMPLETE。
