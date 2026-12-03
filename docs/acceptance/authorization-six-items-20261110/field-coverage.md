# 字段权限覆盖与最终发布复核

状态：实现及最终 27 项定向测试通过，真实受限业务生命周期尚未验收。本文件只记录已登记的字段执行能力，不将可信策略属性、API 登记或演示模块外推为全业务字段授权。

## 实际适用范围

本轮主审只读核对的 `tiny_web` server UUID 为 `dc67ad14-9914-11f0-8286-9863279b9310`，迁移前 704 个 changeset。真实 `operation_definition.field_capabilities_document IS NOT NULL` 仅 6 行，与 495/496 正式迁移及执行契约一致；见 [实际基线](runtime-baseline.json)。

| 当前业务动作 | 资源 | 可配置读取字段 | 可配置写入字段 |
| --- | --- | --- | --- |
| `platform:demo:usage:read` / `tenant:demo:usage:read` | `native-demo-usage-row` | 36 | 0 |
| `platform:demo:usage:update` / `tenant:demo:usage:update` | 同上 | 36 | 36 |
| `platform:demo:usage:create` / `tenant:demo:usage:create` | 同上 | 0 | 36 |

字段全集来自 [NativeDemoUsageFields.java:17](../../../tiny-export/tiny-export-api/src/main/java/com/tiny/platform/infrastructure/export/core/NativeDemoUsageFields.java#L17)，与定义校验复用同一集合；不包括对象 ID、tenant ID、revision，不支持任意 JSON 子路径或未来字段通配。`metadata`、`attachmentInfo` 等当前是原子业务字段，不等于其内部每个属性可单独治理。

其他业务没有登记可执行字段目录，属于扩展范围尚未实现；本轮没有新增其字段、权限、角色、账号或来源。通用控制面必须继续拒绝与执行契约不一致的字段配置，不能只发布 JSON 就声称该业务已支持字段权限。

## 执行覆盖矩阵

| 阶段 | 当前执行链及准确位置 | 覆盖与边界 |
| --- | --- | --- |
| 配置加载、发布 | [JdbcOperationConfiguration.java:97](../../../tiny-access-control-jpa/src/main/java/com/tiny/platform/accesscontrol/infrastructure/jpa/pbac/JdbcOperationConfiguration.java#L97)、[ExecutionContract.java:128](../../../tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/ExecutionContract.java#L128) | 字段能力必须与模块执行契约完全一致；未登记业务不能配置虚假字段能力。 |
| 来源保存、授予上限 | [JdbcGrantConditionCommands.java:112](../../../tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/role/pbac/JdbcGrantConditionCommands.java#L112)、[PolicyModel.java:154](../../../tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyModel.java#L154) | 显式字段规则校验能力范围，并随同来源授权证明；不能向 Grant 注入与来源不同的字段规则。 |
| 行×字段组合 | [FieldAccess.java:54](../../../tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/FieldAccess.java#L54) | 先验证整体对象允许，再逐来源独立验证所有阶段；只有该来源自身允许整组阶段才贡献字段。合法来源之间可以并集，不能跨对象或前后阶段拼凑。 |
| 列表、详情、编辑读取 | [JdbcNativeDemoUsageRows.java:32](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoUsageRows.java#L32)、[同文件:145](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoUsageRows.java#L145) | 普通读取使用 read，编辑读取使用 update；每行当前 PEP 后按 FieldAccess 投影 definition，响应包含实际 readable/writable。 |
| 查询过滤 | [NativeDemoUsageAuthority.java:159](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/NativeDemoUsageAuthority.java#L159) 的 `rowPlan` | productCode/status/usageDate 过滤只使用同时可读取所需过滤字段的来源，保留其原行谓词；不能用隐藏字段过滤探测值。行查询现存广锁另列下文。 |
| 创建与创建重放 | [JdbcNativeDemoUsageRows.java:69](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoUsageRows.java#L69)、[同文件:83](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoUsageRows.java#L83) | supplied 字段、服务端产生的非空字段及实际持久值复核；显式 null 也需对应写权；创建不隐含读取权。 |
| 修改、预检、实际保存及重放 | [JdbcNativeDemoUsageRows.java:93](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoUsageRows.java#L93)、[同文件:107](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoUsageRows.java#L107)、[同文件:156](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoUsageRows.java#L156) | 未提交字段保留旧值；未知字段拒绝；完全不可访问字段连猜中旧值也不能提交；实际变化字段必须具备写权，before/proposed/actual 保持同来源检查。 |
| 保存后响应 | [JdbcNativeDemoUsageRows.java:158](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoUsageRows.java#L158) | Receipt 只返回 commandId、revision、ids；完整前后定义用于内部不可变回执，未直接返回给调用者。重新读取仍走字段投影。 |
| 后台生成批次 | [JdbcNativeDemoUsageRows.java:131](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoUsageRows.java#L131)、[JdbcNativeDemoGenerationWorker.java:20](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoGenerationWorker.java#L20) | 原 GENERATE/CREATE 委托及当前 workload 校验保留；逐行拟创建和实际写入均验证字段。 |
| 后台生成最终发布（本轮修复） | [JdbcNativeDemoGenerationPublication.java:25](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoGenerationPublication.java#L25)、[NativeDemoUsageAuthority.java:123](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/NativeDemoUsageAuthority.java#L123) | 保留原聚合行证明；再一次 `FOR SHARE` 当前结果集读取同 generation 的策略事实，逐行验证 proposed+actual 全部生成字段。来源字段仍按 FieldAccess 合并；不要求单一来源拥有全部字段。 |
| 撤权、原委托失效 | [JdbcDelegationCurrentAuthority.java:171](../../../tiny-access-control-spring/src/main/java/com/tiny/platform/core/oauth/security/pbac/JdbcDelegationCurrentAuthority.java#L171)、[NativeDemoUsageAuthority.java:54](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/NativeDemoUsageAuthority.java#L54) | 原来源全文仍须出现在当前来源中，不用新来源替代，不续签；本轮字段检查不替代该围栏、原凭据、workload 和业务 lease 校验。 |
| 导出 | [NativeExportRequestAuthority.java:34](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/pbac/NativeExportRequestAuthority.java#L34)、[NativeExportRowAuthority.java:68](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/pbac/NativeExportRowAuthority.java#L68) | 导出使用独立 dataset row 与 `export.native.*.field` 列动作，原来源和当前对象策略在执行、发布、下载阶段另验。**read 隐藏不自动撤销 export 列许可；export 许可也不授予 read/update。** |

当前独立导出列动作按 sheet 的 dataset/field 裁决，不是本轮 6 项 FieldAccess 目录。它不提供同一 sheet 不同行显示不同列的通用模型；此产品能力未完成，不能将独立列授权错误称为 read 字段继承，也不能在本次修复中自动增加关联权限。

## 本轮修复与反例范围

旧最终发布只验证原来源仍存在，以及 CREATE 的 proposed/actual 行谓词。原来源全文相同不意味着其中贡献字段的来源仍在当前事实下独立允许。生产内核合成反例使用相同来源集合：一个条件来源有完整写字段，另一个常真来源只有 productCode；条件事实变化后，行 PDP 仍 ALLOW，而 FieldAccess 拒绝完整生成字段。纯 Java probe 运行输出为 `RECENT: row=ALLOW/fullFields=true`、`EXPIRED: row=ALLOW/fullFields=false`。

这不是实际数据库已有该来源的声明，也不是新增内嵌 TOTP 授权的建议；当前新增授权应遵循资源二次验证配置规范。测试另外覆盖普通来源有效期到期，证明 live narrow 来源不能替代已失效来源的字段；真实原委托围栏通常会更早拒绝此到期情形。不能把受控 JDBC 反例外推为已完成真实 HTTP/Worker 攻击复现。

新增最终检查只复用原持久来源及当前策略，读取同一持锁 generation 的事实，不产生新权限。两条业务 SQL（原聚合证明与新增当前事实结果集），不逐行发起 SQL；风险事实只在当前事务捕获一次。检查闭包绑定事务 marker、原有效截止及实际被引用事实的到期点，不能跨事务复用。未配置、未引用近期事实时，不因旧 TOTP 跨过固定时间而拒绝。

## 测试证据与当前状态

主审执行最终统一回归，各类合计 **27 项，0 failure/error/skip**；对应报告摘要见 [后端测试回执](backend-tests.json)：

| 测试 | 最终数量 | 重点 |
| --- | --- | --- |
| FieldAccessTest | 10 | 同来源行列、部分证据不能贡献、跨阶段来源不能拼接、缺规则、隐藏字段猜值、显式拒绝和 schema 范围。 |
| NativeDemoUsageFieldProjectionTest | 4 | 36 字段目录、create 不暗含 read、隐藏输出和缺省保留、未知字段拒绝。 |
| NativeDemoUsageAuthorityVerificationTest | 2 | 本地可信验证 provider 与已验证原委托接线，不靠 UI 判断授权。 |
| NativeDemoGenerationPublicationFieldTest | 11 | 真实 publication 代码与受控 JDBC、字段/PDP 内核；PLATFORM/TENANT 反例、合法并集、跨行/跨阶段拼接拒绝、丢行、期限和事务复用。 |

追加的 2 项边界已实际执行通过：未引用近期事实不引入固定截止；普通全字段来源到期不能被窄来源替代。实际页面已验证切换功能保留字段草稿并丢弃；之后以现有管理员完成一条专用示例记录的实际 403 草稿保留、新建、仅描述修改、保存回读及精确删除，见 [页面证据](demo-live-evidence.json)。该管理员具有全部字段能力，因此这不证明受限非空字段投影、越字段写入或自然到期后的拒绝；清理后业务数据恢复 0 行。

统一门禁命令：

```sh
mvn -pl tiny-export/tiny-export-spring -am \
  -Dtest=NativeDemoGenerationPublicationFieldTest,NativeDemoUsageFieldProjectionTest,NativeDemoUsageAuthorityVerificationTest,FieldAccessTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

## 真实验收的有限方案

1. 先绑定本次构建摘要、原 dev 进程、真实库 UUID 和现有身份/作用域；只记录 actorId、scope、permissionsVersion 与相关权限是否存在，不保存 Cookie、凭据或全部用户资料。对照 [保护基线](protected-before.json)；不变更账号、角色、来源或字段授权。
2. 以现有已授权身份分别读取非空 list/read/edit，核验实际业务字段与响应 fieldAccess 一致。空数据或 403 只能证明相应空集/拒绝，不证明受限非空字段投影。当前身份没有所需范围时记录未验证，禁止临时扩大权限。
3. 仅在现有权利同时覆盖创建、修改与正式清理时，使用唯一命名、单行演示数据验证 prepare/commit/read；保存只返回 Receipt，重新读取检查投影。隐藏/只读字段负向请求应拒绝且行修订和摘要不变。生成只使用 `days=1, rowsPerDay=1`，观察最终发布及字段复核，完成后按原业务删除/清理接口补偿并核对业务残留；正式审计和必要不可变回执保留。
4. 不为制造“两个角色字段并集”“自然到期”或“发布间撤权”去修改既有常态来源。若现有可用来源不能安全提供这些场景，其真实生命周期仍标未验证；受控测试证明具体算法边界，不能替代该缺口。需要专用来源时必须另列准确主体、对象范围、有限期限及补偿方案，由主审按用户已授权范围判断后才能操作。
5. 导出单独验证当前 dataset/field 权限，使用最小单行、明确字段请求；下载验证自身原来源和当前策略。不能用 demo read 的字段结果推导 export 允许或拒绝。文件/任务按已有技术清理流程核验残留，不修改旧导出任务。
6. 对本轮追加事实 SELECT，可在实际 MySQL 事务回滚内使用真实现存 generation 做语法/执行计划验证；不得改为创建临时数据库或向生产业务补夹具。无非空合适 generation 时记录未覆盖，不能用空结果声称非空字段检查已验收。

## 另行记录的未完事项

- demo 普通 list count/page 在 [JdbcNativeDemoUsageRows.java:47](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoUsageRows.java#L47) 仍有广范围 `FOR SHARE`；本轮字段修复未顺手更改。局部化应采用 snapshot count/page、只锁本页行及对应 generation 当前状态、全事实比较与对象/字段重验，不能只移除锁或把旧 RR 的可见状态当当前事实。
- 其他业务对象的字段目录与输出/写入/导出执行尚未登记，不能机械复制这 36 个字段或新增权限占位。
- JSON 字段内部属性权限、同一导出表中逐行不同列、真实多角色/自然到期/跨节点撤权完整验收仍不能认定闭环。
