# 502：既有租户链编辑器的个人视口关联

本迁移仅补 tenant 1 的既有链编辑器 ui_action 9504 → API 21666（PUT /sys/scheduling/chains/{chainId}/versions/{versionId}/viewport），类型 OPTIONAL_GESTURE。不新增角色权限、展示选择、账号或父链。

实际调用证据：ChainEditor.vue 的 canStore 检查 scheduling:chain-viewport:update，updateChainViewport 独立保存个人视口；主图编辑不因此获得视口保存权。平台等价入口已有可选关联，租户1入口遗漏。其他租户未发现相同有效编辑器，不推定补齐。

执行语义：JdbcNavigationBusinessRequirements.java:56 排除 UI 可选手势的必需授权闭包；ApiDependencyStore.java:50 将其归入 optional 集合。后端视口独立对象鉴权、当前主体归属及 CAS 保持不变。

独立交叉审查纠正：menu_api_dependency 没有可选用法列，MENU 运行读取硬编码 REQUIRED。因此本迁移不包含租户详情的权限摘要和模板差异接口；不能把它们挂到 MENU 并宣称可选。该两项另行设计真实功能入口。

正式前置检查精确限定节点 ID、作用域、父链、API、权限21304的 tenant_id=1、requirements、实际 HTTP 执行点以及目标关联不存在。只推进 UI9504 dependency_revision 和 tenant1 MENU_CONFIG。

验证：502-preflight.json 的11项实际 tiny_web 只读检查全部通过。OptionalGestureDependencyMigrationTest 两项通过，定向 reactor BUILD SUCCESS，日志 /private/tmp/optional-gesture-502-test.log。尚未执行真实 SpringLiquibase；需主线程统一重启后核验迁移、关联及角色来源不变，不能把上述测试算成已部署。

部署回读：2026-11-05 18:18:09 原 dev SpringLiquibase 已执行；见 [501-504-readback.tsv](501-504-readback.tsv)。角色、账号、角色权限及展示授权数量保持基线。上述“尚待启动”为提交前检查状态，不再代表当前部署状态。
