# 页签创建、ID与父链修复及本地实际验收

日期：2026-10-20。对应联合评审R01/R02/R03；两位worker分别处理后端领域/写入契约、前端表单/ID边界，主任务复核、顺序构建及真实页面验收。未扩展到其余评审重构项。

## 修复结果

- UiAction定义必填presentationKind：TAB或UI_ACTION；前端、DTO自定义JSON Creator、持久化列及拟值PBAC事实一致。旧请求缺字段明确拒绝，不加入隐式默认兼容。
- 新建可选页签或按钮，编辑类型只读。TAB必须直属页面，无父操作；按钮可直属页面或根TAB；普通按钮为叶子，拒绝嵌套TAB、按钮父级、错页/错作用域及循环；已有子项的TAB不能改为按钮。保留独立未绑定页面按钮的原有合法定义。
- presentationKind变化纳入现有显式导航引用保护。原始凭据、近期TOTP、当前最终PBAC、事务锁、作用域/租户归属、审计及版本失效保留，不新增Manager或授权旁路。
- Web Long的字符串响应在资源UI边界进行严格安全整数归一；list/get/create回执、完整菜单树及API关系读取采用一致ID表示，修复严格比较、选择器及Set类型不一致。超出Number.MAX_SAFE_INTEGER明确拒绝，不静默舍入或使用宽松==。本次不是全项目BIGINT迁移，写DTO继续收精确JSON整数。
- 真实页面发现ResourceForm未绑定model，真实Ant Form不发finish，因此保存未产生POST。补:model="form"并以真实Ant Form/输入事件回归；测试不直接修改wrapper.vm私有状态。

## 本地环境与构建

沿用IDEA TinyPlatformBootApplication DEBUG/dev、npm run dev及tiny_web，无替代服务/数据库。用户完成原配置重启及本人认证；新后端PID90395，2026-10-20 23:14:32启动成功，端口9000；前端PID26619、5173。实际数据库localhost:3306/tiny_web，服务器dongkangdeMacBook-Pro.local，UUID dc67ad14-9914-11f0-8286-9863279b9310。

SpringLiquibase实际启动检查通过：Run0、Previously run524；本轮没有DDL/seed或新迁移。

验证命令（Maven按顺序执行，未并发共享target）：

```sh
mvn -pl tiny-platform-boot -am -DskipTests compile
mvn -pl tiny-access-control-web,tiny-access-control-spring -am -Dtest=CarrierCommandsTest,CarrierRowsPresentationTest,CarrierParentRulesTest,ExplicitNavigationReferenceGuardTest -DfailIfNoTests=false -Dsurefire.failIfNoSpecifiedTests=false test
mvn -pl tiny-platform-boot -am -DskipTests test-compile
cd tiny-platform-ui
npm run test:unit -- packages/access-control-ui/src/pages/resource packages/access-control-ui/src/api/carrier.test.ts
npm run type-check
```

整应用compile/test-compile通过；后端12项定向通过；最终前端9文件44项通过，vue-tsc --build通过。定向测试不冒充全项目/全量E2E全绿。首次shell的npm未在PATH，改用本机现有Node绝对路径后执行成功，未安装依赖或更换服务。

## 平台侧实际页面链路

使用platform_admin、PLATFORM作用域，通过localhost:5173/system/resource：

1. 新增选择TAB，填写it-tab-fix-20261020-p-tab、验收平台页签、actionKey it-tab-fix-p-tab，所属用户治理menu295，自动路径/platform/users。POST /sys/ui-actions在23:26:55返回200，生成5805。
2. 精确查询重新读取，显示类型页签、所属用户治理、无父页签。
3. 新增按钮it-tab-fix-20261020-p-button。所属页签候选实际出现平台用户、租户用户代管和新建验收平台页签，仅根TAB，没有普通按钮。选择新TAB保存，23:30:25返回200，生成5806。
4. 列表重新查询显示类型按钮、所属用户治理、所属验收平台页签；真实SQL确认5806.parent_ui_action_id=5805，5805.parent_menu_id=295，tenant_id均NULL、PLATFORM。
5. 角色1040配置权限只读打开，筛选验收平台，左右均显示系统管理→用户治理→验收平台页签→验收平台按钮，类型/操作标识正确且新节点均未勾选。没有提交角色导航或业务授权；资源创建不自动授予角色。
6. 子按钮存在时尝试删父页签，23:36:37真实HTTP409，父子均保留。随后取消失败确认，先删按钮再删页签，23:39:46、23:41:07各返回204。

[平台父候选截图](./reviews/resource-management-20261020/fix-platform-parent-candidates.png)、[按钮重新读取](./reviews/resource-management-20261020/fix-platform-button-reread.png)、[角色授权树](./reviews/resource-management-20261020/fix-platform-authorization-tree.png)。

## 租户侧实际页面链路

切换default/admin并由用户完成本人TOTP；同一IDEA/npm dev，无重启：

1. 创建TAB it-tab-fix-20261020-t-tab，所属用户管理menu8、/system/user，23:46:13真实POST200，生成5807。
2. 精确重读类型页签、所属用户管理。
3. 新建按钮it-tab-fix-20261020-t-button，同页父候选仅新租户TAB，没有平台两个TAB。保存23:48:19返回200，生成5808；重新查询正确显示所属验收租户页签。
4. 真实库确认TAB5807与BUTTON5808的tenant_id=1、resource_level=TENANT，5807.parent_menu_id=8，5808.parent_ui_action_id=5807，page_path均/system/user；启用非法父链数量0。
5. 角色5配置权限只读打开，左右完整树显示系统管理→用户管理→验收租户页签→验收租户按钮，类型与父链一致、未勾选。没有保存或扩展角色权限。
6. 租户精确查询已存在的平台按钮platform-users-create为空（真实平台定义仍存在1条），验证读取投影按租户隔离；不是将空结果写为HTTP403证据。
7. 先删按钮后删页签，23:53:09、23:54:18真实HTTP204。
8. 额外负例：新建未提交对象it-tab-fix-20261020-t-invalid，选租户用户管理后把页面路径改成/platform/users。23:55:27真实POST403，页面显示拒绝原因UI action requires its exact owner menu and page path，traceId 849808774c497815213cbd2c5eade018；未落库。之后返回资源管理，未增加兼容或放宽条件。

[租户父候选](./reviews/resource-management-20261020/fix-tenant-parent-candidates.png)、[按钮重新读取](./reviews/resource-management-20261020/fix-tenant-button-reread.png)、[角色授权树](./reviews/resource-management-20261020/fix-tenant-authorization-tree.png)、[平台资源查询隔离](./reviews/resource-management-20261020/fix-tenant-platform-query-isolated.png)、[非法归属403](./reviews/resource-management-20261020/fix-tenant-invalid-owner-403.png)。

## 测试数据恢复与残留

写前前缀it-tab-fix-20261020%为0；UI_ACTION行数基线：TENANT UI_ACTION117，PLATFORM UI_ACTION82，PLATFORM TAB2。仅新增上述4个临时载体，没有创建账号、角色、要求、API关联或角色导航授权。

最终按实际ID5805/5806/5807/5808及本轮前缀读库核验：

- ui_action载体：0。
- ui_action_permission_requirement关联：0。
- ui_action_api_dependency关联：0。
- role_navigation_grant中对应UI_ACTION关联：0。
- 失败负例前缀：0。
- 载体分组行数恢复原117/82/2；启用非法父链0。

正式结构、既有资源及角色选择未改动；必要读取/写入/拒绝审计和runtime失效版本保留，不删除审计来伪装未发生测试。所有已提交对象均经业务接口删除，不用SQL直接清业务数据。清理核验输出见同目录附件。

## 证据边界

真实页面完成两侧创建、提交、列表重读、候选、授权树读取和业务接口清理。没有向角色新增测试授权，不把“授权树出现”宣称为“已授予权限”。本轮账号没有access:ui-action:view来源时，编辑入口仍按权限隐藏；没有为了测试添加该权限，重读以受控列表实际字段为证。

非法按钮父/嵌套TAB/类型转换由后端定向测试覆盖；本轮真实HTTP负例为有子项父删除409和页面归属路径不一致403。未将其冒充所有恶意跨租户ID写入、并发修改或TOTP到期的完整动态矩阵；原校验链保留，不为验收放宽规则。

## 关键文件

- [CarrierCommands.java](/Users/bliu/code/tiny-platform/tiny-access-control-web-api/src/main/java/com/tiny/platform/accesscontrol/adapter/web/dto/CarrierCommands.java:12)
- [PbacCarrierAdministration.java](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/PbacCarrierAdministration.java:148)
- [CarrierRows.java](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/CarrierRows.java:25)
- [ExplicitNavigationReferenceGuard.java](/Users/bliu/code/tiny-platform/tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/resource/pbac/ExplicitNavigationReferenceGuard.java:21)
- [ResourceForm.vue](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/ResourceForm.vue:2)
- [resourceId.ts](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/api/resourceId.ts:2)
- [carrier.ts](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/api/carrier.ts:44)
- [menu.ts](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/api/menu.ts:1)
- [apiDependencies.ts](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/api/apiDependencies.ts:1)
- [ResourceForm.test.ts](/Users/bliu/code/tiny-platform/tiny-platform-ui/packages/access-control-ui/src/pages/resource/ResourceForm.test.ts:1)

[清理核验输出](./reviews/resource-management-20261020/fix-cleanup-verification.txt)
