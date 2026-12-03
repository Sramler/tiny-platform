# 统一角色授权前端实施

2026-11-05。本文件记录本轮实现，interaction-review.md保留实施前审查基线。

- ResourceTransfer收敛为抽屉与三个视图切换：功能权限、数据权限、后台能力；唯一保存按钮调用同一NavigationGrantEditor.save。
- 删除role.vue独立writeGrantConditions提交链及第二套permission穿梭树/JSON条件编辑状态。后台能力在统一状态中明确选择；数据权限页不重复选择业务permission。
- NavigationGrantEditor使用服务端同事务businessPermissionIds/businessRevision，业务新增修改撤销、导航变化由同一NavigationGrantDelta提交；所有更改带expectedBusinessRevision，新增后台能力明确explicitBusinessPermissionIds。
- 数据权限使用PolicyConditionEditor，复用服务端attributes；NavigationBusinessLinks只负责完整方案/否定要求/固定前置引导，跳到唯一数据编辑视图。不再保留all/accounts/product的专用简易范围编辑器及businessScope退休文件。
- 字段读写选择来自readableFields/writableFields，仅支持的动作显示；新增支持动作必须显式选字段，空集也需明确确认；fieldRulesDocument与conditionDocument同一业务Addition提交。已有规则回显。
- 授予上限保留GrantAuthorityLimitsEditor并随同一来源提交，独立于业务使用范围。
- 保存中统一禁用关闭/重载/视图切换。脏草稿关闭或重载需要确认；二次验证和拒绝保留草稿，不自动重放。身份/作用域变化使旧上下文失效；permissionsVersion变化复核而不因父组件另行清空。

本轮没有修改真实角色授权或账号。实际页面与接口结果由主线程记录；本文不代替真实验收。

## 通用条件与演示字段接入

- 修复条件Select布尔值使用方式及递归索引类型，按真实组件交互验证布尔条件仍为Boolean；同值草稿在可信属性目录变化后重新校验，失效规则阻止保存。
- 演示数据读取严格接收Row.fieldAccess；未提供能力不推定允许。列表按行屏蔽不可读字段，详情/编辑隐藏不可读字段、禁用不可写字段。
- 编辑提交仅包含用户实际更改且可读可写的字段；读取后的初始表单快照避免null/隐藏字段被UI默认值无意覆盖。后端仍负责最终字段鉴权及持锁合并。
- 创建仍沿现有完整定义与创建对象授权，不宣称本轮已实现创建字段能力。日期/时间等成对组件在成员字段能力不齐时隐藏或只读，避免泄露另一字段。

## 功能单次数据范围（同日补齐）

数据权限按所选功能呈现，同一 AND 方案的非固定动作仅在资源类型与完整属性 schema 同构时共用一次条件编辑。提交保留逐动作修订与字段配置，并携带 `sharedScopes` 证明交由服务端复核。不同旧条件展示旧范围和新范围，明确确认才合并；再次改条件使确认失效。跨对象且无明确固定映射的定义显示缺口，不推导全部数据。固定前置条件仍来自功能定义，后台能力保持独立授予上限。

验证：`npm run type-check` 通过；NavigationGrantEditor/NavigationBusinessLinks 30 项通过（含单次范围生成双动作 batch、跨对象拒绝、旧范围显式合并）。这只证明前端契约与交互，真实角色写入和撤权验收由主任务统一记录。

### 组件证据口径补正

`NavigationGrantEditor.test.ts` 中历史内部状态驱动用例只记逻辑回归，不作为真实交互证明。本轮共享范围用例改由 `RoleAuthorizationInteraction.test.ts` 挂载实际 Ant Design Vue 及真实 `ResourceTransfer` 父抽屉：从表格勾选、功能范围按钮、条件下拉、字段复选框到父保存按钮均通过 DOM 操作；覆盖冲突保留、428 后不重放和手动再次保存。演示字段用例从列表编辑按钮进入、实际 textarea 输入及保存，不再注入组件内部草稿。此类组件测试仍使用 mocked HTTP，不替代本机 DEBUG 的真实页面/API 验收。
