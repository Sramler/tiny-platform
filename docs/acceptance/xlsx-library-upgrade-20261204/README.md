# XLSX 库升级与性能验收

日期：2026-12-04。基线为 POI 5.4.1 / Fesod 2.0.1-incubating，升级为 POI 5.5.1 / Fesod 2.1.0-incubating。Apache 的 `2.1.0-incubating-rc7` 和 `2.1.0-incubating` 标签均指向提交 `5a9a16b9e35060e9d80eede2d1a1dea63ebf9f3e`。Maven Central 以 `2.1.0-incubating` 发布该提交对应的构件。统一换行符后，正式构件源码包中的 350 个 Java 文件与 RC7 标签逐文件一致。POI 与该 Fesod 正式发布包编译使用的版本对齐，未跨到 POI 6。升级不改变 writer 的默认选择或 HTTP 契约。

- [Fesod 2.1.0 发布公告](https://fesod.apache.org/blog/2026/10/07/apache-fesod-2-1-0-incubating-released/)
- [Fesod 兼容性与依赖](https://fesod.apache.org/docs/quickstart/guide/)

## 测量边界

- 写入走现有 POI / Fesod 平台适配器，保留生产配置的 64 行窗口或批次、压缩临时文件、私有目录和 100 MiB 临时空间预算。包含迭代器取数、写盘及关闭清理，不含数据库、队列、HTTP、下载以及写后验证。
- 读取是 POI SAX 和 Fesod 监听器逐行解析，固定使用基线生成的同一批 XLSX 文件。当前仓库未找到使用这两套库的生产 XLSX 导入链路；不代表上传、业务规则校验和入库速度。
- 10,000 / 50,000 行 × 8 列，数字和中文文本混合。每个组合预热 4 次、计量 9 次，正反顺序交替，单线程。回读校验行数、单元格数和 ID 合计，每轮核对私有暂存目录无残留。
- 时延为本机墙钟时间，反映当前机器、文件系统和文件形态。Java 主线程累计分配量不等于峰值堆、RSS 或跨线程总分配量。未测并发、复杂公式样式、共享字符串密集工作簿及其他格式。

## 本地复测

用同一个空样本目录先跑基线，让基准生成固定输入，再复用该目录跑升级组。不需要数据库。每组使用独立 JVM 与相同 JVM 参数。公开测试和带私有临时目录的基准分 JVM，避免 POI 全局临时文件策略串扰。使用本地平台构建所需的 Maven 缓存及 JDK。

```bash
export TINY_XLSX_BENCH_FIXTURES="$(mktemp -d)"
export JAVA_TOOL_OPTIONS="-Xmx1024m -Djava.io.tmpdir=/private/tmp" # macOS
export MAVEN_TEST=POIWriterAdapterTest,FesodWriterAdapterTest,NativeExportFilesReservationTest,SpreadsheetVersionBenchmarkTest
MAVEN_ARGS="-DreuseForks=false -Dpoi.version=5.4.1 -Dfesod.version=2.0.1-incubating" \
  bash scripts/platform/mvn-platform-boot-gate-sequential.sh > baseline.log 2>&1
MAVEN_ARGS="-DreuseForks=false" \
  bash scripts/platform/mvn-platform-boot-gate-sequential.sh > upgraded.log 2>&1
```

控制台 `XLSX_SAMPLE` 行的字段依次是路径、行数、样本序号、耗时 ns、主线程分配字节数和 XLSX 字节数。

## 结果与解释

- **文件大小。** 1 万行约 0.39 MiB，5 万行约 1.95 MiB。两条写入路径升级前后中位数没有实质变化。
- **分配量。** 5 万行 POI SAX 读取 867.79 → 882.84 MiB（+1.7%），Fesod 读取 321.42 → 321.39 MiB（约持平）。POI 写入 397.69 → 402.64 MiB（+1.2%），Fesod 写入 566.83 → 571.77 MiB（+0.9%）。该值可超过 JVM 堆上限，因为它累加整个操作中分配后又被回收的对象。
- **首轮 5 万行时延。** POI 读取 1.192 → 0.759 s，Fesod 读取 0.661 → 0.491 s，POI 写入 5.442 → 4.295 s，Fesod 写入 4.929 → 4.351 s。基线波动明显，例如 POI 写入 4.44–18.58 s，升级组 4.28–4.41 s。这里记录本机观测值，不把全部差异归因于依赖升级。
- **同一升级组内。** 5 万行样本中，Fesod SAX 读取比 POI SAX 读取少约 64% 的主线程分配，耗时 0.491 s 对 0.759 s。两种平台写入器耗时接近，Fesod 分配量高约 42%。两条读取链路的解析 API 不同，这组大小与数据类型的结果不足以改变默认 writer 或推断线上入库性能。
- **后续优化。** 采样时主线程曾停在私有暂存目录的逐行预算检查。若要进一步降低导出时延，先用稳定负载量化这段成本，保留逐字节硬预算、权限和成功/失败清理边界，同时把源数据查询与 writer 耗时分别记录。

原始首轮样本为 [benchmark-samples.csv](./benchmark-samples.csv)。环境为 macOS arm64，JDK 25.0.4.1，堆上限 1024 MiB。Maven 顺序门禁确认升级后 POI 核心、OOXML 和 lite 均为 5.5.1，Fesod sheet 与 common 均为 2.1.0-incubating。两种 writer 的分表/表头/合计回归、文件预算回归及基准共 9 个测试通过。

### 反向复测决定最终结论

首轮 1 万行的四条路径看起来快了 58%–68%。用同一份文件反向运行（先升级组、后基线组，每组新 JVM，仍为 4 次预热 + 9 次采样），差异缩小到 ±2%。因此不能把首轮的大幅下降归因于升级，5 万行首轮的下降也需要同等负载下的反向复测才能确认。

- POI 读取 144.96 → 143.97 ms（−0.7%），Fesod 读取 103.64 → 101.70 ms（−1.9%）。
- POI 写入 869.47 → 875.65 ms（+0.7%），Fesod 写入 866.25 → 882.32 ms（+1.9%）。

[反向复测原始样本](./reverse-run-samples.csv)。用相同测试类加 `-Dtiny.xlsx.bench.quick=true` 可只跑 1 万行。反向复测直接用门禁解析出的各组运行时 classpath，避免重复构建对复测时段的影响。基线首次将基准和普通适配器测试放在同一 JVM，普通测试受 POI 全局临时文件策略影响。基准数据校验通过，随后用基线 classpath 独立补跑 8 项回归，全部通过。升级组顺序门禁使用独立 JVM，9 项均通过。
