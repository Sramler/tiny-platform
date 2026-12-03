# 当前授权产品缺口与证据口径

基线为 current-after-500/matrix.json 的409业务动作（268已有启用界面关联、56有HTTP无启用界面关联、85无公共HTTP映射）。这个分类是结构证据，不是409个动作的真实业务验收结果；current-evidence-matrix.json中44项当前成功HTTP、6项当前拒绝HTTP及21项仅历史HTTP分别计账。真实场景可组合多个动作，不能按测试文件名推定覆盖。

## 已确认并修复或正在交付的代码/配置问题

|模块|确认问题|处理与边界|
|---|---|---|
|字典|读取输出漏最终PEP/显式安全Gate；全域10001锁|已补最终输出鉴权与同事务来源围栏、独立只读当前投影及对象定点锁；真实平台并发/租户专用数据CRUD清理证据见dictionary-current-bb280d3c54b6.json、tenant-dictionary-69db7a6521ba.json。不是只凭结构判定。|
|示例数据|36字段配置与真正输出/实际写入脱节及新增字段检查缺口|495/496显式来源字段迁移与同来源行列检查，受限测试及清理证据另见restricted-fields-evidence.json。创建不从读取/修改推导授权。|
|租户链视口|现有调用缺UI关联|502仅补tenant1 UI9504→API21666 OPTIONAL_GESTURE，未授展示/业务权；见502-optional-viewport.md。|
|租户详情|摘要/模板差异实际可点击功能未登记，页面打开自动获取|503独立UI_ACTION+按需加载及投影，不能挂到MENU伪造OPTIONAL；11项UI测试通过且503实际迁移、页面边界验收完成。|
|租户执行控制|实际三按钮只有authority，无功能载体/投影|504仅已有tenant1父链登记三手势；共享API保留三OR、SCOPE_ONLY及按真实body.action最终PEP。UI14测试通过，真实运行控制需有效工作负载，见504-execution-control.md。|
|资源关联保存|拒绝后前端跳异常页丢草稿|精确资源写入口保留400/403草稿；真实403原页草稿保留、单次提交及数据库残留0已验，见resource-draft-live.json。|

## 孤立旧界面收敛

PermissionControl 的重复角色授权页和未登记旧路由已正式退役；详情见文末。权限启停/反查角色仍是后端治理能力，没有正式交付UI，不把删除旧页说成已实现替代界面。

## 无UI不构成缺陷的具体类别

- 导航menu/ui-action读取：启动与展示投影基础设施，不新建它自己的按钮。
- TOTP setup/activate：安全设置的多步凭据协议子步骤，不要求每步单独公共入口。
- numbering allocation/flow/regulatory：业务客户端能力；没有当前SPA调用证据不自动新增界面，后端对象权限和委托仍需按场景验收。
- 平台身份创建、平台资格创建：统一provision复合命令子步骤，不能分别授予客户才算完整功能。
- task-type API：现有TaskType.vue文件不等于活跃产品；routes.ts:25将旧页重定向任务管理，module.ts:13映射LegacyTaskManagement。不能直接复活旧页面。
- stats、getOrgById：当前检索只有API函数及测试调用，没有生产页面消费证据，不能凭封装存在认定关系缺口。
- export/generation technical-cleanup/expire/fail等：后台生命周期与行/字段检查，不需要公共入口；必须保留原始委托和当前策略，独立异步验收。
- 图节点/边/任务activate/cover、租户初始化子步骤、工作流业务approve等：由完整命令内部执行，按执行契约追踪，不能因无独立URL漏掉最终PEP，也不能机械增UI。

## 尚待证据，不等于确认代码缺陷

idempotent console、工作流内容normalize/validate/engine与历史任务、numbering外部客户端等缺少本轮逐动作真实成功/拒绝/撤权场景。应复用已有正式权限和合法业务对象分批验证；没有角色能力或有效运行/委托时标记前置不足，不补权作假。不可用409条统一incomplete覆盖上述已通过真实场景，也不可用95类自动化回归代替所有真实操作。

## 2026-11-05 PermissionControl 最终收敛

已移除无菜单登记、无生产深链消费者的 `/platform/permissions` 路由及 PermissionControl.vue，删除仅该页面使用的详情、反查角色、启停前端包装与 DTO。共享 getPermissionList/getPermissionOptions 保留；正式角色工作台与策略发布路由保留。后端权限详情、状态治理及角色反查接口与鉴权均未修改。

`access:permission:status:update` 与 `access:permission:roles:read` 分类为现有 HTTP-only 治理能力，无正式交付界面；不是已被资源管理全部替代，也不是页面验收通过。409 动作证据矩阵对应行新增 productDisposition 与理由，原 HTTP 关联/运行证据未改。未新增菜单、授予或激活来源。
