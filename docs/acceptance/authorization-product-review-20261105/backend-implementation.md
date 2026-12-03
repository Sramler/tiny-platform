# 统一角色授权与字段来源实现

2026-11-05。此文件记录本轮代码和自动化证据，实际部署及页面结果由本目录总记录维护。

## 统一命令

复用`PUT /sys/roles/{id}/navigation-grants`，没有新增授权引擎。Snapshot新增同事务可见businessPermissionIds和不透明businessRevision；摘要包含目标角色绑定ID、条件原文/修订、绑定和条件世代、当前来源回执及摘要。不会返回不可见绑定ID。

Command新增explicitBusinessPermissionIds和expectedBusinessRevision。后台能力需显式选择，条件变更只能属于选中导航要求或显式后台能力；明确选择本身不产生授权。任何业务变更必须携带businessRevision，新增/修改仍携带逐条件expectedRevision。现有GrantConditionCommands执行同一事务内的对象鉴权、授予/撤销、授予上限、条件CAS及不可变来源回执。旧草稿遇绑定或条件漂移拒绝；重复命令仍由原回执核对完整意图。移除业务权限若使保留入口失去完整要求组，统一命令拒绝回滚；取消展示不隐式删除业务权限。

## 字段规则

GrantConditionCommand、Batch Addition新增fieldRulesDocument；View返回fieldRulesDocument、readableFields、writableFields。原文严格为`{"readable":["字段key"],"writable":["字段key"]}`，支持显式空集合，不接受wildcard、重复或未知成员。

可配置字段来自当前Operation.fieldCapabilities。新建支持字段能力的来源必须显式填写；既有来源省略字段规则保留原值，不默认全部字段。字段规则写入同一个SourceAuthorization及其不可变回执，命令幂等摘要、拟授条件摘要、条件修订与原回执CAS共同绑定字段变化。

现有GrantAuthorityLimits.Entry增加字段上限。BOUNDED来源必须在同一Entry同时覆盖拟授记录条件及read/write字段子集；旧Entry无字段上限不推定全部。UNRESTRICTED仍保持既有明确的广泛治理语义。不会从操作者业务使用字段权推导授予权。已有导航授予证明也重验字段上限。

## 回归

顺序执行：

`mvn -o -pl tiny-identity-access-management -am -Dtest=RoleNavigationGrantsTest,GrantAuthorityLimitsTest,GrantAuthorityLimitsCodecTest,FieldRulesCodecTest,SourceAuthorizationWritesTest,GrantConditionCommandTest,FieldAccessTest,PolicyReleaseCodecTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test`

53项通过：导航17、授予上限5、字段执行8、DTO4、上限codec5、策略codec5、字段codec2、来源回执7。覆盖独立后台意图、未选能力拒绝、旧摘要拒绝、行/字段上限联合包含、字段回执原文摘要与保留、旧无字段来源解析。另先前统一HTTP命令/响应4项通过（RoleNavigationGrantErrorsTest）；最终整体构建仍应覆盖后续跨模块变更。

本轮未写正式授权、未激活旧来源、未修改账号。模板 grant 现支持显式 fieldRules，与模板摘要一起校验并原样派生到正式来源；支持字段的动作缺失规则或超出字段目录均拒绝，旧 activateInherited 重载也不能隐式授予全部。模板仍走既有独立发布与派生治理，不由业务使用权推导授予权。尚未将模板真实发布或全部业务对象宣称为字段闭环完成。

## 功能内一次范围配置

统一命令增加 `sharedScopes`：绑定当前选中节点、AND 分支、完整非固定权限集合。后端按当前来源读取结果证明资源类型与事实属性 schema 相同，并验证共享的新条件、各来源修订；仍逐来源执行正式授予上限与对象校验。不同旧范围默认拒绝，只有明确 `replaceDifferentConditions` 且当前整体/逐来源版本匹配时允许预览后的合并。跨对象辅助步骤只能使用显式固定条件，不自动复制全范围。字段规则保持逐动作约束，不跨动作合并行列许可。

新增 `SharedFunctionScopeTest` 五项，等待主线程统一构建；本节不代表实际页面验收完成。
