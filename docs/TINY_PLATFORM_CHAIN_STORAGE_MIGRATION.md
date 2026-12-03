# Chain 存储迁移实施记录

## 当前完成状态（2026-09-13，269）

- START/TASK/END 统一存入 scheduling_chain_node；TASK/CONTROL 连线统一存入 scheduling_chain_edge。任务实体/边实体的 SQLRestriction 排除控制行，Worker 不为 START/END 创建实例。
- definition 不再存 controlFlow、viewport、boundaries；controlFlow 是后端读取关系表生成的编辑器传输投影，不是第二份存储真相。
- scheduling_chain_version.lock_version 由 JPA @Version 管理。编排修改/发布必须传 expectedLockVersion；过期值返回冲突。子节点/边编辑也触发版本变更。
- scheduling_chain_viewport 按作用域、用户、版本唯一保存视口。旧共用视角以空 user_id 保存为只读初始回退值，真实用户只能写自己的行。节点坐标仍在节点 meta 中。
- 视角单独保存不修改编排版本号；前端防止未变化视角重复提交，并为每次独立视角操作分配独立幂等标识。
- 本地前端代理补齐 chain 页面深链白名单，JSON API/写请求仍代理后端，不扩大权限豁免。

验证：真实 SpringLiquibase 269 成功、应用启动成功；77 个后端定向测试、4 个真实 MySQL 事务回滚型存储测试、66 个前端测试通过。真实库测试命令（调用方注入 DB_PASSWORD）：CHAIN_STORAGE_REAL_TEST=1 mvn -pl tiny-oauth-server -am -Dtest=ChainStorageRealIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false test。

真实浏览器通过专用 E2E 身份登录/TOTP，创建链 569、草稿 567，绑定测试任务 882，连通开始/任务/结束，保存、刷新、发布、执行并查看日志。run 577=SUCCESS，仅实例 996=SUCCESS，无控制节点执行实例。真实 HTTP 过期 lockVersion 返回 409，且定义未变。截图：output/playwright/chain-storage-269/execution-log.png。

验收后已清理上述自建链、版本、节点/边、视口、任务、运行/实例/历史、路由统计及精确关联测试审计；核验链/任务/实例残留均为 0。真实库事务测试的 storage_it_* 链残留 0。没有清理既有业务数据。临时登录凭证日志已删除；固定 E2E 身份按项目约定保留。

首轮租户浏览器验收使用点击添加任务、节点连线及上下文追加；当时一次工具栏拖拽没有得到预期任务节点，未标为通过。下述平台补验已覆盖拖拽及完整浏览器链路。

### 平台域补验（2026-09-13 12:02）

- 专用平台 E2E 身份经密码/TOTP 登录，页面新建 chain 570、草稿 version 568；Session API 建立仅休眠 20ms 的测试任务 883，自动调度始终关闭。
- 两次真实鼠标从工具栏拖动任务到画布，均创建 TASK 并打开右侧配置。第一次记录的 dragstart/drop 类型均为 task；第二次指定落点并绑定任务，使用上下文追加 END 和连线工具连接 START。本轮未复现首轮出现 END 的现象，未据此臆造根因或修改拖拽代码。
- 页面保存、刷新、发布、启用链、执行一次、节点记录、查看日志通过。刷新前后任务屏幕包围框均为 x=574.5、y=391.5、width=245、height=123，位置未漂移。
- 真实数据库 version 568 的 tenant_id 为 NULL，START/TASK/END 三行、CONTROL 两条；definition 仅 editor/revision。run 578=SUCCESS，唯一 task instance 997=SUCCESS（task 883），history 967=SUCCESS，无控制节点业务实例。日志返回 DelayTaskExecutor finished in 20 ms。
- 证据：output/playwright/chain-platform-drag.png、output/playwright/chain-platform-execution-log.png。
- 标准 verify-platform-local-dev-stack.sh 通过（复用现有前后端，SKIP_MVN=1、Tier2 未启用；脚本中的认证 Tier1 实际执行通过）。首次因本地仓库旧调度模块缺少新字段而失败，执行 tiny-scheduling-jpa 及上游 reactor install 后复验通过，不是运行中后端失败。
- 已关闭验收浏览器，事务清理本次自建链/版本/节点/边/视口/任务/运行/实例/历史/路由统计及精确测试审计 2963–2971；链、任务、实例残留均 0。没有删除已有业务数据；测试数据未另作备份，截图与本记录保留。临时登录日志已删除。

本次是上述指定流程验收，不等同全量 CI、所有浏览器手势或所有调度策略回归通过。

迁移前备份：/private/tmp/chain-storage-269.ZwRfN7/before.sql。269 尚未进行回退演练；旧应用不能直接运行在包含控制行的新表结构上，回退必须停调度、备份新数据并制定配套数据库恢复方案。下方保留历史实施记录，不代表当前仍未完成。

## 当前决策：不保留旧表名兼容（268）

用户明确要求不兼容旧表名。267 的兼容视图仅是历史过渡，新增 268 删除五个 scheduling_dag* 视图，数据仍保存在 scheduling_chain* 物理表；不删除业务数据。维护检查脚本及独立示例 seed 已切到新表名。历史 Liquibase 脚本与索引名称保持不变，避免校验和漂移。旧表名 SQL 将报错，不再提供兼容入口。

267 下述反向回滚步骤在执行 268 后不再可直接使用；如需回退应先制定停机恢复方案，不自动恢复兼容视图。268 的真实启动结果见本次交付说明。

## 范围

目标：统一 START/TASK/END 节点与关系表连线，补齐版本并发控制与关系约束，分离用户视口，最后统一 chain 表名。当前文件记录阶段状态，不代表全部完成。

## 2026-09-12 真实库预检

- ACTIVE 81、ARCHIVED 1、DRAFT 2。
- 控制 JSON 悬空连线 0；关系表悬空边 0。
- 孤立版本、孤立节点、缺失绑定任务均为 0。
- 节点/边与版本租户不一致均为 0；同一链多 ACTIVE 为 0。
- 发现未完成运行：chain 45 / version 45 / run 53 为 RUNNING；任务实例 150 为 PAUSED，151 为 PENDING。

## 已编码的迁移前一致性修复

单节点删除、编码修改时，同事务更新旧 definition.controlFlow.edges；保留无关布局并更新 revision，避免旧编辑器用过期定义覆盖此变更。该修复仍使用旧存储契约，不代表统一节点表已落地。

## 存储切换前置

必须确认活动批次的处置，不能擅自取消暂停/待执行任务。停调度、排空/保留运行、完整备份、迁移、启动和恢复须属于同一受控窗口。

未执行：控制节点入表、约束 DDL、lock_version、用户视图存储迁移。不得把未完成批次直接标成功；异常测试运行的清理不能替代迁移验证。

## 用户授权的异常测试运行清理

2026-09-12 用户明确允许清理平台与租户范围的问题调度。全范围排查仅发现 run 53 为 RUNNING。暂停本地后端后，备份并事务删除 tenant 1 / chain 45 的 run 53、关联实例 150/151/152（3 条）及历史（1 条）。任务、任务链定义与审计均保留；未清空正常运行历史。

恢复备份：`/private/tmp/tiny-chain-run53-backup.nePpRL/`，依次为 `01-run.sql`、`02-instances.sql`、`03-history.sql`。恢复应在停调度窗口确认 ID 未复用后依次导入。临时目录可能被系统清理，不作为长期归档。

清理后查询：RUNNING 批次 0，run 53 关联实例 0。本次清理不代表上述存储切换已完成。

## 物理表切换（267）

真实 SpringLiquibase 于 2026-09-12 执行成功：

- scheduling_dag → scheduling_chain
- scheduling_dag_version → scheduling_chain_version
- scheduling_dag_task → scheduling_chain_node
- scheduling_dag_edge → scheduling_chain_edge
- scheduling_dag_run → scheduling_chain_run

采用一次 RENAME TABLE 保留数据、主键、索引。五个 JPA 实体与运行统计 native SQL 使用新表。Java 类型、dag_id / dag_version_id / dag_run_id 列名和索引名暂时保留，避免混入契约变化。

旧表名保留 SQL SECURITY INVOKER 兼容视图，支持普通 DML，不支持 TRUNCATE / ALTER TABLE；维护脚本应逐步切到新表。后续迁移只能修改新物理表，不得向旧视图添加列。历史已执行 changelog 不修改。

迁移前后行数一致：chain 82、version 84、node 238、edge 147、run 85。自动校验入口：`bash scripts/platform/verify-chain-table-cutover.sh`，由调用方注入 DB_PASSWORD 和 MYSQL_BIN。此脚本只读，检查真实表/视图、行数、租户关系完整性以及 changeset 执行记录。

迁移前备份：`/private/tmp/tiny-chain-cutover.unyqns/scheduling-before.sql`，目录另有迁移前后行数。临时目录不是长期备份。迁移含 rollback：停应用后通过 Liquibase 回滚本 changeset，删除五个兼容视图并反向 RENAME，再部署旧代码。不要直接导入旧表名 dump 到当前兼容视图；回滚演练尚未执行。

本阶段不声称 START/END 已入表：scheduling_chain_node 仍仅包含任务节点，边界连线仍保存在 definition.controlFlow。完整业务 real-link 尚未重验。
