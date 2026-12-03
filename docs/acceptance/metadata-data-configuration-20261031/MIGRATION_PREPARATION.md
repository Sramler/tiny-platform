# Metadata 配置前向转换准备（2026-10-31）

本文件只记录迁移准备。没有执行数据库写入、应用启动或正式授权变更，不能用本文件宣称运行态转换完成。

## 冻结输入

- `before-operation-configurations.json`：从上一轮实际编译运行的完整契约证据转换，411动作、102资源类型、520执行点，逐字段保留属性类型。
- `before-account-baselines.json`：直接运行本轮转换前已有编译产物导出；SELF_SERVICE/NAVIGATION × PLATFORM/TENANT 四组，共24条规则，条件使用原 `PolicyReleaseCodec` JSON。
- `before-http-binding-scopes.tsv`：实际 tiny_web 的服务器标识、数据库名、HTTP绑定及其显式scope；未从权限码前缀推断。
- `before-permission-definitions.tsv`：权限主数据实际tenant_id、enabled及definition_revision。该表没有scope_type字段，tenant_id不能被当作通用执行契约的默认scope。

旧 OperationRegistry 不含作用域字段。485不凭空增加“所有作用域”，仍保留现有请求准入、HTTP scope、正式来源scope及最终对象鉴权；内部/异步已有作用域检查也不能因映射迁移被跳过。

## 新库与存量库启动

三个历史自定义迁移执行顺序早于485。它们需要完整旧类型契约来验证历史策略，因此仅在 `tiny-platform-migration` 中使用 `FrozenOperationConfiguration` 读取不可变迁移输入；不能依赖尚未建立的数据表，也不能再依赖已退休Java权限目录。

485在原DDL/数据迁移之后建立新配置表，并在独立事务内等价种入411定义、520绑定和24基线规则。它检查目标表为空、当前策略摘要并使用冻结完整契约编译当前策略；不创建角色绑定、不激活来源、不变更发布epoch。最后写入数据头及不可变回执，记录实际database/serverUuid/当前epoch和两个种子文件摘要。

新库按同一顺序运行；已有库跳过历史已执行changeset，再运行485。正式运行态只能读取数据库，禁止引用FrozenOperationConfiguration或将JSON种子用作缺表/缺配置兜底。

DDL失败须按MySQL隐式提交对账，不能自动重试。结构与数据种入分开changeset；数据事务失败时不得手动补行后继续，应先核对正式回执及目标表状态。

## 摘要协议

operation head：按action排序的 `action<TAB>resourceType<TAB>definitionRevision<TAB>tenantTemplateAllowed<TAB>canonicalAttributes<LF>`，随后按执行点排序的 `point<TAB>action<TAB>bindingRevision<LF>`，整体UTF-8 SHA-256。canonicalAttributes为按namespace/name排序、对象键顺序namespace/name/type的紧凑JSON数组。运行时须parse JSON后归一化，不能哈希MySQL格式化后的原始JSON文本。

baseline head：按action排序的 `action<TAB>resourceType<TAB>ruleRevision<TAB>conditionDocument<LF>`，整体UTF-8 SHA-256。condition_document使用LONGTEXT保留原codec文本，防JSON归一化改变摘要。baseline与operation初始revision均为1。

## 已执行验证

`python3 scripts/platform/pbac/verify-operation-configuration-seed.py` 通过：新种子与旧完整契约411动作/520点逐条一致，四组基线24规则结构有效。新单测覆盖冻结类型与执行点、重复动作拒绝、基线条件类型，以及autocommit/已有配置目标拒绝覆盖。Maven、真实SpringLiquibase与在线验收由主任务顺序执行并另补结果。

## 同正式提案/审批发布的接入

PolicyRelease保留旧schemaVersion1字节格式；只有显式携带configurationChanges时使用schemaVersion2。配置候选通过现有提案和独立审批，提交版本/digest与当前配置一致性复核后，在publishGoverned的同一事务中替换数据、推进policy epoch，并写不可变configuration publication receipt。读取当前配置仅生成下一epoch草稿，不自动保存、提案或审批。

基线变更保守证明当前数据条件包含关系，仅允许现有动作子集和对象范围收窄。执行映射不得修改本身治理执行点，不得将旧来源/回执引用的动作重新解释为新权限，也不得给历史退役目标动作新执行绑定而复活来源。需要此类语义转换时明确拒绝并要求专门的来源转换，不会表面保存成功。

租户模板适用性tenantTemplateAllowed同样为显式数据字段。初始411条布尔值仅在冻结迁移数据时按旧validator结论采集，运行时不再依赖权限码前缀。该字段控制模板适用性，不是业务允许或作用域准入。

当前在线治理边界：`tenantTemplateAllowed` 保持原值或从 true 收窄为 false 可以进入现有审批发布；从 false 改为 true 明确拒绝，提示需要执行作用域能力核验和专门的已审核转换。当前纯执行契约尚无可证明额外租户执行能力的配置契约，不能只改一个布尔值就宣称平台动作可由租户模板正常执行。本轮实际配置测试保持这些标志不变，不从权限名称推断，也不扩大模板范围。
