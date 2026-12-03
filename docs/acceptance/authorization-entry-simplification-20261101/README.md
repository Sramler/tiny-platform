# 授权接入学习成本三项收敛验收（2026-11-01）

状态：代码、定向回归、实际前端草稿验收及原 IDEA DEBUG 重启后的只读接口复核通过。本轮不包含新增真实授权写入。

## 三项实施

1. 明确 HTTP 与对象授权边界：HTTP TinyAuthorizationManager 只承载绑定解析、认证/作用域与适用凭据协议。新增标准 Spring AuthorizationManager<Invocation> 对象适配器 TinyObjectAuthorizationManager，直接委托既有 PbacExecutionService；没有第二套策略算法。测试证明 HTTP 允许仍可被最终对象授权拒绝，业务回调为0。
2. 减少重复请求拼装：PbacExecutionService.forObjects 接受可信 AuthoritySource 和 TargetSource，从当前数据注册表派生动作/类型，集中构造请求与快照、关联事实期限和提交围栏。实际接入 MenuTransaction、CarrierTransaction、TenantRoleAssignments。保留源/对象锁、版本、显式拒绝、类型检查、纯撤销规则及事务一致性。未被规则引用的 TOTP 事实不会缩短期限，适用条件的明确期限仍保留。其他模块未宣称全部迁移。
3. 结构化客户配置：策略提案用权限规则、平台限制、账号基础能力和只读业务操作目录四个页签；递归条件表单支持比较、组合和否定，64位整数保留字符串精度。高级 JSON 折叠保留。审批复用只读详情。未修改后端发布协议、独立审批要求和实际授权。

同时修复分页记录定位和轮询卸载编辑器：第二页编辑绑定真实记录，不能使用页内索引；刷新保留页签/抽屉草稿并临时禁用操作。二次验证成功仍不自动提交。草稿基准版本不因后台刷新自动升级；未改变的目录/基础能力配置不重复加入提案。

接入说明：../../TINY_PLATFORM_AUTHORIZATION_EXECUTION_ENTRY.md。

## 自动化结果

- 后端68项通过，失败/跳过0，Maven完整源码与测试编译通过：backend-tests.log、tests.json。包含HTTP允许/对象拒绝、对象和主体替换、认证后撤权重读、相关/无关事实期限、事务提交过期、载体详情、菜单、两方向租户角色关系与审批型纯撤销。
- 前端35项通过：frontend-tests.log。包含第二页真实记录、只读详情、刷新不卸载、基准版本不漂移、未变化配置剔除、整数范围、错误高级文档及原428保留草稿/不自动重放测试。
- vue-tsc --noEmit -p tsconfig.app.json 通过，覆盖src及packages；不是只检查空references根配置。

## 实际页面与数据结果

沿用原 IDEA dev DEBUG、5173和真实tiny_web；管理员主体1481。实际结构化配置已读取，第二页记录打开正确，修改规则标识仅改变草稿；online刷新后抽屉值仍保留。账号基础能力开关只改草稿，确认覆盖后恢复当前配置。已发布提案详情能打开只读规则表单，输入禁用。原JSON默认折叠。

截图：structured-policy.png、rule-editor.png、baseline-editor.png、read-only-review.png。runtime-acceptance.json记录实际五个只读接口均200：当前主体、角色列表、API11详情、按钮330详情、提案队列。策略版本仍17，待发布0；本轮没有提交/审批提案、创建测试账号、改变资源安全配置或新增授权。before/after-fingerprints.json八组指纹完全相同，账号、授权关系、来源、业务操作及基础能力均未变化。本地测试草稿已覆盖恢复。

## 最终后端重启复核（07:28–07:30 上海时间）

用户恢复窗口后，工具通过原IDEA重启dev DEBUG。PID74475在07:28:37启动，SpringLiquibase确认无待执行迁移。VM.class_hierarchy确认新TinyObjectAuthorizationManager已实际加载，见runtime-startup.txt。

在新的管理员会话1481下，七个只读接口均200：当前主体、角色列表、API11详情、按钮330详情、角色审批列表、角色审批详情12、策略队列。资源管理“目录与页面”实际加载列表；结构化策略页载入真实配置草稿。补充截图restart-resources.png、restart-structured-policy.png。版本仍17、待发布0。

restart-before/after-fingerprints.json八组完全相同；不以数小时前的快照推定本次无漂移。没有提交提案、修改账号或扩展授权。HTTP允许/对象拒绝、撤权重读及提交过期等负向路径仍以68项后端回归证明；本次真实页面/HTTP验收限读取与本地草稿，不宣称真实授权写入验收。

此前“IDEA无窗口”阻塞现已解除；历史原进程读取证据由runtime-acceptance.json的previousRuntime字段保留，当前checks为最终后端复核结果。
