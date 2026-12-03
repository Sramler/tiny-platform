# 504：租户执行控制功能入口闭环

确认缺口：ExecutionLog 实际渲染 ExecutionControlPanel，原组件只按业务权限展示暂停、恢复、终止；tenant 1 有任务页39及共享控制接口，但没有对应三功能载体。平台已有9751–9753。不能把内部执行动作无公共独立 URL 判为无界面用途。

改动范围：只在 tenant1 既有效菜单39（父25→17）登记 scheduling-execution-pause/resume/terminate，各自要求21442/21449/20122之一，并关联状态读取GET20591和命令POST20597。其他租户没有同一有效任务页父链，不推定新增。没有角色授权、展示选择或账号写入。

共享接口不是三动作全授：API20597三组OR保持不变；HTTP184 credential_admission=SCOPE_ONLY，映射pause不执行pause业务允许判断。HandlerControlController按真实JSON action解析；HandlerControlService在事务内创建DRAFT后capture；SchedulingHandlerControlAuthorization从持久action映射pause/resume/terminate的各自执行点、可信对象与原委托。未通过会回滚。迁移对上述SCOPE_ONLY、三OR、三个执行点及归属作精确前置。

前端沿用SchedulingUiHost.usePresentation，平台用/platform/scheduling，租户用/scheduling/task，三按钮都需展示投影与各自业务权限同时满足。投影缺失fail closed；permitted参与上下文失效，撤回展示使已准备确认草稿和迟到请求失效。不自动重放请求。

验证：504-preflight.json实际tiny_web只读23项均通过；ExecutionControlPanel.test.ts共14项通过（包括无展示仍有业务权不显示、投影撤回清确认）；TenantExecutionGestureMigrationTest定向reactor BUILD SUCCESS。日志/private/tmp/execution-control-504-ui.log和/private/tmp/execution-control-504-migration-test.log。真实SpringLiquibase尚待主线程启动。无新增授权，因此不能把新按钮对既有角色隐藏误判为迁移失败，也不宣称已完成真实暂停/恢复/终止执行验收。

部署回读：2026-11-05 18:18:09 原 dev SpringLiquibase 已执行；见 [501-504-readback.tsv](501-504-readback.tsv)。角色、账号、角色权限及展示授权数量保持基线。上述“尚待启动”为提交前检查状态，不再代表当前部署状态。
