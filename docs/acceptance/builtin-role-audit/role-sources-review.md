# 内置角色职责与授权来源核查

只读快照：2026-11-04 11:09:59.000000，实际数据库 `tiny_web`。以 `role.builtin=TRUE` 为唯一入选条件，不按 ROLE_ 名称前缀推定内置。本轮共 26 个角色：平台 9、租户 17；直接权限绑定 830、展示选择 297、角色分配 17，无涉及内置角色的继承边。

## 来源与数据范围

830 条绑定中，765 条按运行时 `JdbcSourceAuthorizationStore.current` 的字段语义核对通过：绑定/条件世代、条件修订、条件与授权文档 SHA-256、不可变回执全字段、scope/action/resource 及文档内部目标均一致。65 条缺少当前生效来源，未激活或补权。全部动作有当前执行点、权限定义启用。来源完整不等于某主体对某对象允许；当前账号资格、精确作用域、来源中的主体限制、对象范围和显式拒绝仍需最终 PEP。

完整未经扁平化的条件及来源允许文档见 [inventory-snapshot.json](inventory-snapshot.json)，逐绑定索引见 [permission-sources.tsv](permission-sources.tsv)。不同来源的动作和条件不得分开求并集。

|角色|作用域|绑定/完整证明/缺证明|展示数|分配数|职责核查|
|---|---|---:|---:|---:|---|
|5 `ROLE_SYSTEM_ADMIN`|TENANT 1|42/42/0|15|0|租户系统管理员；已有42项受条件限制来源，无当前分配，不能按管理说明补齐其余功能。|
|6 `ROLE_TENANT_USER`|TENANT 1|0/0/0|4|0|只有4项历史展示选择、零业务绑定；职责说明不构成已授权，不自动补权。|
|16 `ROLE_OPERATOR`|TENANT 1|0/0/0|4|0|只有4项历史展示选择、零业务绑定；职责说明不构成已授权，不自动补权。|
|17 `ROLE_USER_MANAGER`|TENANT 1|0/0/0|4|0|只有4项历史展示选择、零业务绑定；职责说明不构成已授权，不自动补权。|
|18 `ROLE_VIEWER`|TENANT 1|0/0/0|4|0|只有4项历史展示选择、零业务绑定；职责说明不构成已授权，不自动补权。|
|19 `ROLE_GUEST`|TENANT 1|0/0/0|4|0|只有4项历史展示选择、零业务绑定；职责说明不构成已授权，不自动补权。|
|21 `ROLE_TENANT_ADMIN`|TENANT 1|156/156/0|46|2|default租户管理；156项均有来源，受主体与对象范围限制。|
|23 `ROLE_DEVELOPER`|TENANT 1|0/0/0|4|0|只有4项历史展示选择、零业务绑定；职责说明不构成已授权，不自动补权。|
|25 `ROLE_USER`|TENANT 1|0/0/0|4|2|只有4项历史展示选择、零业务绑定；职责说明不构成已授权，不自动补权。|
|683 `ROLE_TENANT_ADMIN`|TENANT 3|82/82/0|6|2|tenant3管理员；82项来源，不能复制default的156项作为补权依据。|
|1040 `ROLE_SUPER_ADMIN`|PLATFORM |190/182/8|78|4|平台超级管理员；“全部权限”文案不是真实允许范围，8项workflow仍未激活。|
|1050 `ROLE_PLATFORM_ADMIN`|PLATFORM |176/168/8|47|5|平台控制面管理员；168项证明、8项workflow未激活，另有已撤销与限定主体分配。|
|1378 `ROLE_PLATFORM_AUDITOR`|PLATFORM |0/0/0|4|0|只有4项历史展示选择、零业务绑定；职责说明不构成已授权，不自动补权。|
|1382 `ROLE_VIEWER`|TENANT 3|0/0/0|4|0|只有4项历史展示选择、零业务绑定；职责说明不构成已授权，不自动补权。|
|1383 `ROLE_DEVELOPER`|TENANT 3|0/0/0|4|0|只有4项历史展示选择、零业务绑定；职责说明不构成已授权，不自动补权。|
|1384 `ROLE_USER`|TENANT 3|0/0/0|4|0|只有4项历史展示选择、零业务绑定；职责说明不构成已授权，不自动补权。|
|1385 `ROLE_USER_MANAGER`|TENANT 3|0/0/0|4|0|只有4项历史展示选择、零业务绑定；职责说明不构成已授权，不自动补权。|
|1386 `ROLE_GUEST`|TENANT 3|0/0/0|4|0|只有4项历史展示选择、零业务绑定；职责说明不构成已授权，不自动补权。|
|1387 `ROLE_OPERATOR`|TENANT 3|0/0/0|4|0|只有4项历史展示选择、零业务绑定；职责说明不构成已授权，不自动补权。|
|1396 `ROLE_TENANT_ADMIN`|PLATFORM |117/117/0|23|0|代码称租户管理员，但真实作用域PLATFORM且无分配；不能迁到TENANT或照名称赋权。|
|1397 `ROLE_TENANT_ADMIN`|TENANT 7|41/0/41|4|0|tenant7历史管理员；41项无生效证明、无分配，不激活、不归档其有效引用。|
|2018 `ROLE_PLATFORM_PRODUCT`|PLATFORM |4/0/4|4|0|产品审批职责说明；4项workflow启动绑定未激活，启动不等于审批，当前不能认定可履职。|
|2019 `ROLE_PLATFORM_OPS`|PLATFORM |1/0/1|4|0|运营复核职责说明；1项workflow启动未激活，当前不能认定可履职。|
|2020 `ROLE_PLATFORM_SECURITY`|PLATFORM |3/0/3|4|0|安全审批职责说明；3项workflow启动未激活，不等于安全审批权。|
|4089 `SELF_ACCOUNT_1481_BASELINE`|PLATFORM |6/6/0|4|1|旧账号本人基线角色；6项来源及1481分配仍存在，与现有效账号自服务基线重叠，但未证明可删除，不做撤销。|
|4091 `ROLE_PLATFORM_GOVERNANCE_REVIEWER`|PLATFORM |12/12/0|6|1|独立角色治理审批；12项有来源，description固定近期TOTP文案过时，执行以显式安全配置及凭据协议为准，不改受管定义。|

## 真实缺口与本轮不变边界

- 65项缺证明分布：1040=8、1050=8、1397=41、2018=4、2019=1、2020=3。与[历史逐来源追溯](../grant-policy-convergence-20261027/inactive-source-migration-review.md)一致：24项平台workflow为PRESERVE_PHASE_ONLY，41项tenant7不在首份有限主体允许映射。存在转换谱系不等于已批准生效，不重复激活。
- 14个角色零业务绑定；包含平台审计员和租户用户/只读/运营/开发者等。其名称描述无法作为补权授权；“缺少符合职责的正式业务授权”独立列出，实际责任范围需要产品/治理确认。
- 分配338/339把PLATFORM角色1040挂在TENANT1主体1/1299名下。是历史错域引用，不能算作平台有效使用者，不能用它跨域允许。分配1077已REVOKED。逐分配见 [assignment-boundaries.tsv](assignment-boundaries.tsv)。
- 来源经常保留显式SUBJECT.id集合。同一角色被分配给新增主体，不等于历史有限主体来源对该主体生效。静态表只确定排除或保留对象待判，绝不把UNKNOWN算为ALLOW。
- 1040“全部权限”、1396租户职责与PLATFORM域、2018–2020“审批”与workflow启动绑定、4091固定TOTP文案均属职责说明漂移。本轮不改受管角色定义、不根据文案扩大权限。
- 4089仍有有效分配及6项正式来源。当前本人资料/TOTP/密码状态由账号自服务基线实现，不依赖角色有效期；这可以证明旧角色不应成为本人功能前置，但不能直接证明可撤销全部旧来源。清理需逐动作历史用途和显式治理，当前保留。

## 证据边界

本子项只有只读数据/代码审计，未修改角色、账号、来源或配置。缺乏某角色有效本人会话时，不将其他管理员会话的访问结果视为该角色的实际验收。页面/接口/撤权验收另见主记录。

## 只读复跑

`collect-inventory.py` 只执行 SELECT，凭据从白名单环境变量读取，不打印密码；输出包含授权条件但不包含认证材料。为保留初始证据，最终复跑使用独立目录：

```bash
python3 docs/acceptance/builtin-role-audit/collect-inventory.py --output-dir /private/tmp/builtin-role-audit-final
cmp docs/acceptance/builtin-role-audit/protected-inventory-sha256.txt /private/tmp/builtin-role-audit-final/protected-inventory-sha256.txt
```

角色定义、分配、继承、权限绑定与完整来源证据的初始 SHA-256 为 `cee7b7390d374093a8a8a125f4a6507a130813d5e58123701561ac27df1a7672`。此摘要有意不含采样时间和展示资源结构；展示关联修复须另按逐项结构验收。静态结果不能替代实际主体的请求执行结论。

[缺少业务授权及主体覆盖差距的独立清单](business-authorization-gaps.tsv) 仅记录差距，不定义自动授予清单。4项旧字典节点的替代核对见 [独立交叉复核](dictionary-replacement-cross-review.md)：role21 的47/49/51/53及必要读取业务来源完整，仅适用主体1/1302；本轮明确修复范围允许精确迁移四项展示选择到已证实的替代节点，不扩大业务权限。迁移前替代节点5820/5821/5818/5819没有展示选择，旧新API集合并不相同，不能省略依赖闭包复核。

## 已选租户页面的展示执行补查

role5/21选有 `/scheduling/chain` 与 `/process/deployment`、`/process/definition` 等页面，但没有选择所属写按钮；具备相关业务来源不等于已选按钮。确认修复：

- Chain 的新建、配置、删除、执行、节点编排消费精确 `scheduling-chain-*` 投影；原业务authority条件保留。无投影的宿主默认不展示，投影变化使旧表单及命令上下文失效。运行记录仍是已选页面导航，不伪造一个未登记的按钮标识。
- Deployment 的文件部署、单删、批删使用独立展示选择，删除仍保留行allowedActions；上传读取文件后和删除确认时复核。批量选择与批量key一致，不能因有单删而显示批删。
- Definition 的预览、启动、批删及跳转新草稿分别检查正式展示key，并保留行allowedActions及平台限制。新草稿入口检查目标建模页的`process-model-create`，不能用源页已有查看权推导。
- 通过既有宿主能力注入`usePresentation`，业务包不导入平台访问控制实现；生产适配器使用当前身份/作用域的统一投影。没有增加业务来源或修改展示配置。

Chain、Deployment、Definition 的定向组件验收包含“业务权限存在但展示未选时隐藏”、“选择变化后入口失效”、“已捕获上传回调在撤销展示后不提交”、“行允许delete但展示未选不打开删除确认”。实际页面结果由主验收记录独立列出。

## 已选页面的前端展示消费复核

297 条展示选择去重路由后覆盖个人中心、平台/租户资源与角色、字典、编号、流程及调度页面。不能以“页面已选择”推导它的全部按钮。租户角色 5、21 已选择流程/调度页面，但未选择这些页面下的界面操作，原共享页面仅依据业务 authorities/allowedActions 渲染命令，构成确认的展示消费遗漏。

本轮调度 Chain、Task、ChainHistory、Audit 通过宿主统一 useUiActionProjection 消费当前作用域、规范页面路径的展示投影，缺少提供器默认不可见；保留原业务权限、对象状态和后端执行检查。写入处理器再次核对展示，投影变化参与上下文失效，旧详情响应不重新打开。ChainHistory 中日志/子运行是现有导航，不捏造新的未登记界面标识。流程 Deployment、Definition 的上传/启动/删除及批量删除消费各自已登记的独立展示键，仍保留服务端行 allowedActions；批量删除确认时再次逐行核验。Modeling、Instance、Task 由交叉 worker 同步检查，不能把本节单元回归当成全部本人会话验收。

定向回归：Chain / Deployment / Definition 19 项通过；SchedulingTask / ChainHistory 40 项通过（包含业务权限存在、展示为空时按钮与捕获处理器均不执行的负向用例）。实际页面验收由主记录汇总，未新增任何角色/权限来源或账号绑定。

补充回归：Audit 10 项通过；上述六个页面合计 69 项定向测试通过。SchedulingTask 与 Audit 测试身份修正为运行时实际读取的 permissions 字段，未恢复已退休的 authorities 兼容。493 只读前置脚本直接读取正式迁移的 23 项 sqlCheck；建表前以 information_schema 确认不存在回执表，正式迁移建表后仍执行回执不存在检查，避免独立 SQL 副本漏检。
