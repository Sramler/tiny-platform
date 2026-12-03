# 离线工具 API 兼容核验

本轮只编译和运行纯逻辑自测，未执行 prepare/apply/revoke 等数据库命令，未创建或修改授权。

活跃 bootstrap 工具的 PolicyPublication / Metadata 动作读取改为显式传入 OperationRegistry；入口从已经停写、排空并绑定的同一 Connection 调用 PlatformUserCreateInitialization.registry(c)，其读取当前 JdbcOperationConfiguration，不恢复静态目录或运行时冻结 JSON 兜底。历史验收文件未改写。

全部 scripts/platform/bootstrap/*.java 已用最终生产类路径 javac 编译通过；6 个无需外部输入的纯自测通过。另4个恢复工具自测要求原先评审的 base/candidate 两份策略文件，本轮未提供，未宣称其完整通过，详见 offline-tool-selftests.json。PlatformRoleApprovalInitializationTest 同步既有“附加认证由资源配置控制”口径，不再把 totpRecency 当作授权条件的隐式门禁。

ActualNavigationSqlBudget 是只读分析器，不执行授权。它现在明确要求第二个参数为真实应用 schemas.json 证据（evidenceLevel=ACTUAL_APPLICATION_REGISTRY_ATTRIBUTE_SCHEMAS）；无证据拒绝，不补 Java 权限默认。已编译验证，本轮未执行其中可选的 SQL 分析。

冻结411条映射仅存在于 OfflineOperationConfigurationFixtureTest（纯测试），生产工具不得调用；客户运行配置仍只从实际数据库读取。
