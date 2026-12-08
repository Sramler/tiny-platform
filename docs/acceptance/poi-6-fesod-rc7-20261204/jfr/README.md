# 5 万与 10 万行 XLSX 读取复测

2026-12-04，macOS arm64，JDK 25.0.4.1，JVM 堆固定 1 GiB。每档八列，四列普通内联文本、四列数字。5 万行和 10 万行分别含 20 万和 40 万个 `inlineStr`，同一档输入在所有版本复用。每次读取校验行数、单元格数和 ID 合计。

基线使用 POI 5.5.1 和原版 Fesod RC7，升级组使用 POI 6.0.0 和项目中的 Fesod RC7 兼容 JAR。计时依次运行旧、新、新、旧四个独立 JVM。每档每路径预热 4 次、计时 6 次。两条路径交替读取，分别统计墙钟、主线程 CPU 和累计分配。各组 JFR 在独立 JVM 预热 5 次后录制接下来的 10 次。读取探针复用项目 `SpreadsheetVersionBenchmarkTest` 的两套解析逻辑。CPU 采用 5 ms 配置的 `jdk.ExecutionSample`，分配采用 `jdk.ObjectAllocationSample` 的权重。按读取调用栈归类，分配权重用于比较热点比例，累计分配以 ThreadMXBean 的计时样本为准。

## 为什么 POI SAX 提速

POI 5.5.1 的 `XSSFSheetXMLHandler` 为每个内联字符串创建 `XSSFRichTextString` 和背后的 XmlBeans 对象，然后取出字符串。POI 6.0.0 对普通文本直接返回解码结果，含 `_x` 的字符串保留兼容路径。10 万行 JFR 中，基线 rich-text 调用栈占 CPU 样本的 17.3%、分配样本权重的 47.6%，升级后两项都未采到。旧版 `DateUtil.isADateFormat` 也有明显样本，POI 6 对非日期格式补了缓存。本数据集支持把内联字符串优化视为主要因素，格式判断缓存视为另一个有源码和采样支持的因素。[POI 字符串路径变更 #1244](https://github.com/apache/poi/pull/1244) · [POI 6 变更日志](https://poi.apache.org/changes#Version+6.0.0)

Fesod RC7 通过自己的 `XlsxSaxAnalyser` 和 `CellTagHandler` 处理单元格，内联文本直接走 `XlsxEscapeUtils.utfDecode`，数值走 Fesod 的转换器及格式化器。10 万行 CPU 热点在两个版本都集中在 SAX/XML（70.2% → 68.3%）和 Fesod 单元格及转换（29.3% → 31.0%）。Fesod 单元格及转换占分配样本权重的 48.0% → 50.8%，两版都未采到 POI rich-text 栈。[Fesod RC7 XLSX 单元格处理源码](https://github.com/apache/fesod/blob/2.1.0-incubating-rc7/fesod-sheet/src/main/java/org/apache/fesod/sheet/analysis/v07/handlers/CellTagHandler.java)

## 混合计时中位数

- 5 万行 POI SAX 墙钟 768.50 → 600.06 ms，主线程分配 873.81 → 351.11 MiB。
- 10 万行 POI SAX 墙钟 1756.76 → 1207.67 ms，主线程分配 1753.60 → 708.29 MiB。
- 5 万行 Fesod 墙钟 514.82 → 566.61 ms，主线程分配 321.45 → 321.41 MiB。两对 JVM 的时延变化方向相反。
- 10 万行 Fesod 墙钟 1032.44 → 1227.87 ms，主线程分配 641.83 → 641.77 MiB。该档位另做独立 JVM 的只读 Fesod 对照。

[计时原始样本](./read-samples.csv)

## 只恢复旧文本路径的对照

在临时 classpath 中保留 POI 6.0.0 及其依赖，只把 `XSSFSheetXMLHandler` 的内联文本分支改回逐格创建 `XSSFRichTextString`，再用 5 万行文件按原版、改动版、改动版、原版运行。每个 JVM 预热 5 次并计时 6 次。两对主线程 CPU 中位数分别从 760.68 → 895.15 ms、1020.40 → 1129.37 ms。累计分配从 358.08 → 786.83 MiB、347.34 → 786.79 MiB。这个对照复现了约 430–440 MiB 的额外分配，说明内联字符串包装是本样本的主要额外分配来源。对照代码仅用于本地归因。

[调用栈归类与方法级热点](./jfr-hotspots.csv)

## 10 万行 Fesod 单路径复测

独立 JVM 中只运行 Fesod。顺序为新版、旧版、旧版、新版，各预热 6 次、计时 6 次。新版两个 JVM 的主线程 CPU 中位数为 1509.69 和 1677.54 ms，旧版为 1254.96 和 1228.32 ms。相邻两对分别高 20.3% 和 36.6%。主线程累计分配仍约 642 MiB。这个样本下观察到稳定的 CPU 增加方向，幅度随批次变化。

JFR 的相同读取次数中，Fesod 主读取调用栈 CPU 样本为 1491 → 1552，单元格/转换组为 437 → 481，SAX/XML 为 1046 → 1060，ZIP/OPC 为 4 → 5。热点分布相近，单次采样不足以把独立计时中的整段回归归因到某个方法。结果确认 Fesod 没有经过 POI 的富文本路径，也不支持把 10 万行 Fesod 的 CPU 增量归因到富文本、临时修复或 ZIP 解压。

[独立 Fesod 样本](./isolated-samples.csv) · [恢复旧文本路径的对照样本](./ablation-samples.csv)

[依赖隔离矩阵与分段计时](./factorial/README.md)
