# 498：确认的成员列表入口关联修复

已完成定向Maven测试、真实SpringLiquibase启动迁移与数据库回读；实际页面验收尚未完成。

实际库快照（2026-11-05 15:51:14）确认：`UI_ACTION 5799` 是 TENANT/1 的 `/system/user` 页面 8 下 `memberships`。`user.vue:45` 明确把该操作链接到 `/tenant/memberships`，该页面 `TenantMemberships.vue:58` 调用 `GET /sys/tenant-memberships`，对应同作用域 API 21405。入口和 API 均只要求 group 0 / permission 20994 / 非否定，即 `identity:membership:list`。这是按真实调用建立的替代证据，不依据“成员”标题猜测。

498只增加 `5799 → 21405 REQUIRED`，推进该操作 `dependency_revision` 与 TENANT/1 的 `MENU_CONFIG` version_seq/UUID，既有catalog摘要因此失效。前置检查锁定父链、scope、permission、单组要求、空旧关联、实际HTTP执行绑定及版本行；漂移HALT，不覆盖客户已有配置。保留主键、权限、路由、账号及全部角色关系。

快照中选择5799的角色为0、绑定20994的角色为0。即使随后有合法角色选择，该关系引入的要求与操作原要求完全一致，不追加额外业务权限；运行PBAC及数据范围仍由原权限来源决定。迁移本身不授予用户入口，也不增加注册页面。实际启动前及启动后应执行 `498-readback.sql` 核对最新角色影响，不能将快照当成永恒真相。

## 其余五项未伪造关联

- `identity:membership:suspend/resume/remove`：API和生产页面调用存在，但正式目录无 `/tenant/memberships` 页面及三个生命周期手势；5799是查询跳转，不能把三个写动作附给它。需要完整注册页面、单条/批量手势、数据范围定义并接展示投影；本次尚未实现，不能称六项完成。
- `access:permission:status:update`：`/platform/permissions` 静态路由和开关存在，但正式目录没有此页/手势；该页同时自动读取权限目录、角色列表和首角色权限，并可打开统一角色授权抽屉。须先确认完整页面依赖和哪些属于可选治理动作，不把状态写追加给普通权限目录或角色编辑功能。
- `scheduling:execution:pause`（TENANT）：正式暂停节点9751仅PLATFORM。租户实际日志详情挂载 `ExecutionControlPanel`，目录没有 `/scheduling/log` 页面及暂停手势；部分租户还无调度父目录。不得复用9751跨作用域或把暂停POST挂到任务/历史页面所有使用者。

主审已允许有充分证据的新资源登记（不授角色展示），但上述注册尚未作为本498范围完成。必要后续是逐页完整定义、同作用域父链与所有手势投影，不是补业务权。隐藏新菜单也不自动保证旧可达路由无影响，必须验收导航准入变化。

## 待运行定向检查

`MembershipEntryDependencyMigrationTest`验证真实快照中入口/API相同要求、原角色影响、前端实际调用、漂移门禁及无授权写入。2项定向测试已通过。用户授权命令行启动原dev配置，498于2026-11-05 16:22:51执行；498-live-readback.tsv证实精确关联与版本更新。实际页面仍未验收，不将启动及回读替代页面结果。
