# role21 字典展示选择替代的独立复核

本轮用户明确允许修复确认的展示与关联缺口，因此不能把462当时“不复制选择”的范围限制解释成永久禁止修复。以下仅证明四对替代关系；未直接写库、未新增业务权限。

|旧停用按钮|当前有效替代|动作权限|替代API（REQUIRED）|
|---|---|---|---|
|64 retired-dict-type-create|5820 dict-type-create|47 dict:type:create|997 POST /dict/types；1000 GET /dict/types|
|66 retired-dict-type-delete|5821 dict-type-delete|49 dict:type:delete|998 DELETE /dict/types/{id}；1000 GET /dict/types|
|68 retired-dict-item-create|5818 dict-item-create|51 dict:item:create|990 POST /dict/items；993 GET /dict/items|
|70 retired-dict-item-delete|5819 dict-item-delete|53 dict:item:delete|991 DELETE /dict/items/{id}；993 GET /dict/items|

四对均为 TENANT / tenant1，标题分别完全一致；正向 requirement 的permissionId/group0/sort1/negated0完全相同。旧节点parent2、pagePath `/system`；替代parent43、pagePath `/system/dict`，43的父节点是2。role21已经显式选择MENU2及MENU43，不需新增父链。

旧节点当前没有API关联，462不可变原始回执中的apiDependencies也是空数组。因此不能声称旧新API集合完全相同。替代节点的6个不同API均启用且同租户，分别执行原业务动作和列表刷新；GET要求20584 dict:type:read、20546 dict:item:read，原role21绑定51157/51159均已有完整生效证明。4写动作绑定37/39/41/43同样完整。六项角色条件均TRUE，但来源允许仍限定SUBJECT.id为1或1302，不得扩大此范围。

主体1/admin、1302/e2e_bind_user的账号enabled/account_non_expired/account_non_locked/credentials_non_expired均为真、未删除；TENANT1成员均ACTIVE且未退出，role21分配335/336均ACTIVE且无end_time；租户1启用且ACTIVE。这证明现有合法接收人可进入业务校验，不替代请求时最新对象与安全配置判定。

建议本轮精确迁移role21的四项展示选择到上述四个既有替代节点，撤掉对应停用选择并保留原始不可变回执；不启用旧节点、不改requirements、不新增业务来源、不修改账号或分配。不应用到其他角色，也不把其他历史停用资源一并复制。执行前后必须对账选择数量、父链、来源摘要，使用真实租户会话验证展示及相关接口。

## 两个现行页签容器

进一步核对前端发现，类型与字典项的视图还分别要求9438/type、9439/item展示选择。这两项是UI_ACTION/TAB，同属TENANT1、parentMenu43、parentUiAction为空；四个按钮也仅指向parentMenu43，故不能称它们为数据库父链。

- 9438的访问要求是20584 dict:type:read，调用1000 GET /dict/types。
- 9439的访问要求是20546 dict:item:read，调用993 GET /dict/items与21115 GET /dict/types/current；后者要求20584。
- 两项读取已具备角色21正式来源，主体范围仍仅1/1302。新页面容器不增加业务能力，但需要显式展示选择才能让原四个功能实际可达。

因此493的最终修复范围是**删除四项旧停用选择、添加四项一对一替代和两项必要视图选择**，角色21展示总数46→48，其他角色展示不变。旧节点仍停用，业务绑定及来源不变。原46行选择与创建信息写入独立不可变迁移回执，旧462回执不改写。数据变化与导航修订15→16、TENANT1 MENU_CONFIG信号同事务。

22项真实只读前置查询已通过：[前置结果](migration-493-preflight-result.json)。包含旧新权限精确对应、7个API的方法/路径/执行点/动作、六项来源的完整证明及固定授权文档摘要。部署后用 `python3 docs/acceptance/builtin-role-audit/verify-dictionary-repair.py post --output docs/acceptance/builtin-role-audit/migration-493-readback.json` 校验精确差异；前置通过不代替真实SpringLiquibase启动与页面验收。
