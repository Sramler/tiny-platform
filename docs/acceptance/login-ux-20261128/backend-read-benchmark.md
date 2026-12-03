# 工作台 JDBC 组件吞吐实测

2026-11-28 在本机 `tiny_web` 用四个并发客户端、四个数据库连接测量。每轮对全部结果核对数量，HTTP 路由返回 438 条，平台角色授权来源涉及 12 个角色。角色来源只读并加共享锁，每次事务都回滚。[Java 入口](ResponseReadBench.java) · [24 行原始记录](backend-read-samples.tsv)

| 组件 | 版本 | 成功次数 | 每秒完成调用数 | p50 毫秒 | p95 毫秒 |
| --- | --- | ---: | ---: | ---: | ---: |
| 读取并校验 HTTP 路由 | 原 | 240 | 124.2 | 29.4 | 40.9 |
| 读取并校验 HTTP 路由 | 新 | 240 | 398.2 | 9.3 | 12.4 |
| 发现并锁定平台角色授权来源 | 原 | 96 | 45.9 | 76.9 | 121.3 |
| 发现并锁定平台角色授权来源 | 新 | 96 | 111.0 | 35.7 | 40.7 |

表内各列取每个版本六轮的中位数。每个 JVM 用固定的 192 MiB 初始堆与最大堆，关闭应用诊断日志。运行顺序为原、新、新、原。每次启动先预热每个客户端的 5 次路由读取和 2 次授权来源读取，再完成三轮，每轮每个客户端执行 10 次路由读取和 4 次授权来源读取。准备输入和校验用的额外单次读取均排除在计时之外。计时包含 JDBC、Java 处理和角色来源事务回滚。端到端 HTTP 请求还包含过滤器、业务查询和响应序列化。

## 复跑

在更新改动前产物前保存 `tiny-access-control`、`tiny-access-control-web`、`tiny-identity-access-jpa` 三个模块的完整 class 或 JAR，以包含内部类。两套类路径分别将对应版本的三个模块放在同一 boot 测试运行时类路径之前。本轮原版来自 dev 的 `target/classes`，已核实三个模块打包 JAR 中的主类与所用原始 class 字节一致。使用 dev 登录 shell 中既有的 `DB_*` 配置，连接地址必须为本机，库名必须为 `tiny_web`。

```bash
bench_dir=$(mktemp -d)
printf '%s\n' '<configuration><root level="OFF"/></configuration>' > "$bench_dir/logback.xml"
javac -proc:none -cp "$OLD_CP" -d "$bench_dir" docs/acceptance/login-ux-20261128/ResponseReadBench.java
for bench_cp in "$OLD_CP" "$NEW_CP" "$NEW_CP" "$OLD_CP"; do
  java -Xms192m -Xmx192m "-Dlogback.configurationFile=$bench_dir/logback.xml" \
    -cp "$bench_dir:$bench_cp" com.tiny.platform.identityaccess.infrastructure.jpa.pbac.ResponseReadBench
done
```

## 策略读取和编译

11 月 29 日在同一本机 `tiny_web` 对照指标查询所用的策略读取步骤。每笔可重复读事务持有策略头与发布记录的共享锁，读出文档后验证摘要。以相同的真实操作目录和空义务集合，分别调用 `readActiveForExecution()` 后再次编译，或直接使用 `readValidatedActiveForExecution(...).bundle()`。每笔均与基准逐项比较完整策略定义、版本和平台约束，再回滚。实际版本为 epoch 30，含 105 条策略、0 条平台约束。每次编译会按这 105 条策略分别查找对应业务动作。[计时入口](ResponseReadBench.java) · [60 行原始记录](policy-read-samples.tsv)

四个独立 JVM 按原、新、新、原的顺序运行，只替换 `PolicyBundle` 主类与内部类。两版分别使用现行的逐条访问操作目录和候选的单次快照。根据本次对照，生产代码保留逐条访问。固定 192 MiB 堆、关闭诊断日志、四个并发连接。每个 JVM 内每种调用先预热 144 次，再交替执行六轮，每轮每种调用 48 次。每轮额外用于确认结果的单次读取不计时。下表为 `ABBA` 的 48 行，耗时包含持锁读取、策略解码和校验、编译、结果比对与回滚，各列取 12 个正式轮次的中位数。

| 操作目录读取方式 | 每笔编译次数 | 成功次数 | 每秒完成数 | p50 毫秒 | p95 毫秒 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 逐条访问 | 2 | 576/576 | 771.65 | 4.87 | 7.66 |
| 逐条访问 | 1 | 576/576 | 740.08 | 4.73 | 7.95 |
| 单次快照 | 2 | 576/576 | 717.57 | 5.00 | 7.96 |
| 单次快照 | 1 | 576/576 | 641.99 | 5.13 | 8.89 |

固定为每笔编译一次，旧版和新版的单轮吞吐范围分别为 544.59–913.36、491.73–843.16 次/秒。原先额外运行的一组已预热的六轮仅比较原版的两种调用，记录在 `initial` 的 12 行；其双编译与单编译的每秒完成数分别为 502.73、540.62，差异方向与四个 JVM 内的复测不同。现有结果支持复用同一事务已经校验的编译结果，对整段策略读取尚未观察到稳定加速。该样本也不含指标业务查询、HTTP 过滤器或浏览器耗时。

复跑时用与上节相同的类路径和 Java 启动参数，在 Java 类名末尾增加 `policy`。将相应版本的 `PolicyBundle*.class` 放到类路径最前端。原版主类 SHA-256 为 `7abca06f648a09b6794b56b0c324cfea8a621aa1c857e9c135a117c7b13b4e6f`，新版为 `34217f0e5797305d31b989d010e157732645585f422467b48687eb00fba3e6e0`。

## 锁范围复核

在两次短时可重复读事务中，分别按原 SQL 和新 SQL 锁定相同四个主键，覆盖两个平台权限、一个其他作用域权限及一个缺失权限。两种实现都匹配两个平台权限，InnoDB 都报告四个记录锁。分别核对 `performance_schema.data_locks` 中的索引、锁模式及被锁定的键，结果相同；两笔事务随后回滚。新 SQL 的 `EXPLAIN FORMAT=TREE` 显示从已排序 ID 驱动嵌套循环，在权限表的 PRIMARY 索引逐个单行查找。

## 菜单候选资源和显式角色选择

本机 `tiny_web` 取 31 个启用的平台目录或页面，交替执行原有逐项锁定读取与新批量读取。两版返回的每个菜单的 20 项定义字段、按菜单归组的 46 条条件的组号与取反值逐项一致。正式实现继续对每项资源做对象授权和审计。表中每一组仅计量候选菜单的数据库读取、结果比对所需字段的提取及事务回滚。

| 并发客户端 | 每轮每客户端读取 | 原版中位耗时 | 新版中位耗时 | 每秒完成读取组数，原 → 新 |
| ---: | ---: | ---: | ---: | ---: |
| 1 | 1 组 | 34.94 ms | 1.99 ms | 28.6 → 501.6 |
| 4 | 1 组 | 18.99 ms | 1.66 ms | 210.6 → 2402.8 |

每个并发度预热两轮，再测五轮，同轮交替新旧顺序。四并发的耗时从四个客户端统一放行计到全部完成；表内组数按每轮完成组数除以中位耗时计算。31 个菜单对应 93 次逐项查询，批量后为 2 次，`EXPLAIN` 均为范围扫描，分别使用菜单主键与 `idx_menu_permission_requirement_menu`。菜单 HTTP 请求还需计算树、判断授权、写审计和生成响应，需单独测量。[生产读取](../../../tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/menu/pbac/MenuQueries.java) · [对象授权与拒绝回归](../../../tiny-access-control-spring/src/test/java/com/tiny/platform/infrastructure/menu/pbac/MenuQueryBatchTest.java)

显式角色选择使用改动前的 dev class 和改动后的同名 Java 实现、同一数据源、同一判断时刻和可重复读事务，每次读取都回滚。单客户端交替测量，预热两轮，以下为五轮中位值。每轮均核对完整选择集合。

| 作用域 | 相同的菜单或按钮选择数 | 原版中位耗时 | 新版中位耗时 |
| --- | ---: | ---: | ---: |
| 平台 | 84 | 49.47 ms | 14.40 ms |
| 默认租户 | 48 | 6.88 ms | 4.83 ms |

使用当前平台主体的直接角色 ID 做 `EXPLAIN`，继承边走 `idx_role_hierarchy_tenant_child`，角色和显式选择走各自主键，三者均为范围扫描。角色继承图先按层发现，再在同一事务内锁定并重新核对，最后核对当前分配与选择。单角色上限和跨角色重复选择均有针对性回归。[生产选择器](../../../tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/menu/pbac/ExplicitNavigationSelections.java) · [继承竞争与上限回归](../../../tiny-access-control-spring/src/test/java/com/tiny/platform/infrastructure/menu/pbac/ExplicitNavigationSourceLockScopeTest.java)

对同一组 12 个已发现的平台角色，另用短时可重复读事务在 InnoDB 比较逐角色与批量查询的索引、锁模式和具体记录键。角色表（12 个记录锁）、继承表（2 个）、导航选择表（163 个）的锁集合各自相同。事务均已回滚。

## 迁移 612 的审计汇总结果复核

保留全部 30 组 `(event_type, result, count, source_rejected)` 汇总值，共 2,028,929 条审计事件，其中 21 条计入来源拒绝。计时结束后按原 SQL 做了一次只读复核，完整分组摘要与单连接和双连接对照留存的 SHA-256 完全相同。[分组明细](audit-summary-groups.tsv) · [单连接计时](audit-summary-index-samples.tsv) · [双连接计时](audit-summary-concurrency.tsv)

从本目录运行以下命令可复算原摘要。先把后两列解析成整数，按四列依次升序排列，再将数组序列化为无空格和末尾换行的 UTF-8 JSON。预期 SHA-256 为 `e3792e6e173207934b254f83bb660859dfdff7b654d6ffa5c00ae324eaee62fc`。

```sh
python3 - <<'PY'
import csv
import hashlib
import json

with open('audit-summary-groups.tsv', encoding='utf-8', newline='') as stream:
    rows = csv.DictReader(stream, delimiter='\t')
    groups = sorted((r['event_type'], r['result'], int(r['count']), int(r['source_rejected'])) for r in rows)
payload = json.dumps(groups, ensure_ascii=False, separators=(',', ':')).encode('utf-8')
print(hashlib.sha256(payload).hexdigest())
PY
```

## 一个真实菜单请求的审计提交时间

11 月 28 日 14:30 的 `GET /sys/menus/tree` 耗时 7.986 秒，返回 304。这是该主体在取样窗口内唯一的菜单请求。只读检查既有 MySQL 行格式二进制日志，在本地时间 14:30:19 至 14:30:31 内选取 `tiny_web.authorization_audit_log` 的 INSERT，限定 `module=menu-navigation` 且 `event_detail.invocation.executionPoint` 以 `menu.navigation.` 开头。60 行对应 60 个不同的事务 Xid，每个事务各写入一行；原始提交时间与本机提交时间戳相同。审计行本身没有 HTTP traceId，请求关联依据为作用域、主体和唯一菜单请求的时间窗口。

对每行，将应用生成决策时记下的 `event_detail.at` 转为 UTC 微秒，与该行所属事务的 `immediate_commit_timestamp` 相减。60 个时间差的最小值为 3.198 ms，中位数为 3.681 ms，p95 为 4.374 ms，最大值为 5.561 ms，合计 224.387 ms（占该请求耗时 2.81%）。这段横跨应用准备、审计连接借用和数据库写入到 binlog 提交计时点。它没有测到该计时点之后的刷盘、JDBC 返回、释放连接及请求线程恢复耗时，因此 2.81% 只对应这段可观测区间。首末决策生成时间相隔 4.332 秒，期间还执行菜单查询和授权判定。

作为独立对照，`performance_schema.events_statements_summary_by_digest` 中与专用 writer 相同列顺序的 `EXECUTE INSERT INTO authorization_audit_log` 在 `tiny_web` 累计执行 62,658 次，SQL 执行平均 0.564 ms、最大 101.091 ms。该摘要 FIRST_SEEN 为 11 月 23 日 23:53:18，LAST_SEEN 为 11 月 28 日 21:17:38（本地时间），汇总了多个请求和业务模块，无法直接分配给这 60 行。未将 PREPARE 或其他列顺序的 INSERT 混入统计。

现行规则要求 PBAC 决策审计独立持久化并同步传播失败。对象授权在写完决策后还会复核授权时效，后续对象拒绝或菜单事务回滚时，前序决策仍可追溯。把证据积压到请求结束后再一起提交会改变这一行为。进一步定位剩余等待，可分段记录专用池取连接、执行写入、读取生成主键和归还连接的耗时。[授权规则](../../../.agent/src/rules/93-tiny-platform-authorization-model.rules.md) · [同步审计写入](../../../tiny-audit/tiny-audit-spring/src/main/java/com/tiny/platform/infrastructure/auth/audit/service/JdbcDurableAuthorizationAuditWriter.java) · [决策后复核](../../../tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/application/pbac/PbacExecutionService.java)
