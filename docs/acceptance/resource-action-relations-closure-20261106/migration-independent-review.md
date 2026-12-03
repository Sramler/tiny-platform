# 506 独立只读复核

审查对象：`ApiDependencySemanticsMigration`、506 冻结 JSON、生成器及定向测试。未执行数据库写入，未与迁移作者并发运行 Maven。

初次审查识别以下边界；最终冻结版本已逐项修正并复查：

1. 生成器已比较原review身份、原快照挂载字段及完整 requirements 到 capture 的漂移，包括分组、权限ID、否定、顺序、canonical fixed条件和tenant。运行时再以requirements_revision拒绝capture后的变更。
2. 运行时已锁后核对 pagePath、菜单/页签父节点、menu.type、presentationKind、enabled、declared及原语义。载体定义普通修改不推进dependency_revision的缺口已覆盖。
3. 原快照、最新capture、冻结manifest及运行时数据库/serverUuid元组已绑定；错目标拒绝。这是审查的tiny_web固定965边部署补偿，不是任意fresh DB的通用seed。

其余已确认：

- 事务禁止autocommit，先锁定并验证全部边再写入，异常交由Liquibase整体回滚；不在CustomTask内部commit。
- CURRENT_ACTION执行锁后每个替代组正向交集校验；无直接role grants/策略写入。
- 退休allowlist严格限5793/21697、5794/21704、9440/1055、9445/1054，替代边要求包含在审查集合中。
- 2条OPTIONAL_GESTURE不改usage；变更推进行为所属owner revision及MENU_CONFIG。
- 在不写出文件的模式重新调用最终生成器build，冻结文件与重建结果一致：965行、4退休、2条OPTIONAL_GESTURE，SHA256 `2d9526e7723e5dab33fb48610c5e270ad7bb667738f2339e781e2a05cb332d3e`。
- drift-before-write测试已补正确数据库identity，并断言实际进入owner读取，避免因提前错目标拒绝而误报覆盖。

最终只读复核结论：上述阻断项已关闭，未发现剩余事务、扩权或超范围归档问题。此文件不替代真实SpringLiquibase启动与用户界面验收；最终Java检查由主任务顺序执行，本审查未重复启动Maven。
