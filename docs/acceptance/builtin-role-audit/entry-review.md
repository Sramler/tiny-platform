# 内置角色入口与执行关系核查

以 `role.builtin=1` 的真实 26 个角色为全集，按数据库 role_level 划分 PLATFORM 9、TENANT 17；不按角色代码推断作用域。原始关系取证见 `relation-snapshot.sql`，脱敏解析器 `relation-audit.py`。基线输出 `entry-relations.tsv`、`entry-api-executions.tsv`、`entry-role-summary.tsv`、`entry-action-source-links.tsv` 与 `relation-findings.json` 保留迁移前状态。

297 条显式展示选择逐条核对独立 MENU/UI_ACTION 主键、作用域、完整数据库父链、requirements 分组/否定及关联 API。442 条角色展开接口边逐条核对当前启用 API、HTTP 绑定、相同作用域的已登记执行点与动作。动作码相同不等于同一 permission_id；来源表仅标记需进一步核对的直接绑定，不能据此自动补权。

发现 role21 的 64/66/68/70 为停用旧字典入口；对应 5820/5821/5818/5819 的标题、作用域及访问要求一致。旧入口及旧回执均没有 API 关联，因此不能声称旧新 API 集合相等。替代入口依赖单独核对现有正式来源；9438/9439 是前端页签容器，并非四按钮的数据库父链。正式迁移493由独立 worker 准备，回执保留旧选择；不启用旧载体，不增加业务权。执行与回读见主验收记录。

## 确认并修复的前端链路问题

- 字典租户共享组件原来只看业务权限，没有消费展示选择；现在平台/租户父子组件共享一份当前投影。无页签选择不挂载子页签，写按钮同时检查展示和业务，内置只读行也不泄露未选中的禁用写入口。删除确认和保存再次检查，投影撤销保留草稿但不能提交，认证上下文变化清除旧表单。
- 编号共享页面原来对 TENANT 默认通过展示检查；现在全部按精确动作键检查，支持仅选择版本操作或编号台账，不强制读取未选详情。权限变化失效在途响应/确认。494 补租户五个版本操作的必要候选读取关联，登记真实但未选择的模板派生载体；不新增任何角色选择或业务授权。
- 建模独立租户页面默认展开全部页签，草稿与设计写入口未消费选择。现在父子复用当前投影，未选页签不挂载，不读取草稿；创建、校验、部署、删除、保存分别核对对应入口。已有服务端对象 allowedActions 和最终 API 鉴权保留，授权变化使在途提交失效。

## 自动化证据

字典五个文件 39 项通过，vue-tsc --build 通过（字典阶段）。编号 NumberingLedger/NumberingGovernance 两文件 23 项通过，覆盖租户未选入口、仅台账读取、迟到响应失效及两个作用域独立版本操作。建模 Modeling/ProcessDraftList/ProcessDesigner 最终32项通过（含未选页签不挂载、未选草稿不读取及无写入口）。本worker合计39+23+32=94项通过。最终统一类型检查及真实重启由主验收统一执行。

这些测试仅证明组件行为；不代替正式 SpringLiquibase、各实际主体页面/API验收。真实会话结果、未授予业务能力和无法覆盖的角色分别保留在主记录，不以管理员或代码可调用推断其他角色已可访问。

编号候选读取依据：GET19739 `/sys/numbering/rules/{ruleCode}/versions` 为TENANT1已启用API。role21已有 `numbering:rule:read` 权限18767、绑定50307、MATCHED不可变回执 `migration:source-authorization:13:50307`；有限ALLOW主体1/1302、条件TRUE，当前分配335/336有效。新增依赖不等于新增授权，未在来源内的主体仍须拒绝。

## 正式迁移后回读

493/494 经原应用 SpringLiquibase 执行后重新采集一致性只读快照：26角色、299展示选择、458角色展开接口边，结构/作用域/执行点异常为0。role21最终48选择：移除旧64/66/68/70，增加替代5818/5819/5820/5821及容器9438/9439，没有选中停用载体。其他25角色展示选择完全不变，全部830业务权限绑定与迁移前相同；差异见 `after-relation-delta.json`。迁移前297基线未覆盖，后结果见 `after-entry-*.tsv` 与 `after-relation-findings.json`。

全库 `verify-resource-api-dependencies.sh tiny_web` 实际通过：94菜单、461界面操作、1587接口、921关联边；531声明映射、0未映射、0错误，20显式排除。回执 `after-global-closure.json`。不把载体闭包等同业务授权允许。

实际租户 admin1 的 `/process/modeling` 投影200、items为空，页面显示无可用建模页签，见 `live-tenant-modeling.json/png`。编号配额403为当前有效订阅前置失败（Current enabled numbering subscription required），不能将其归为缺业务权限而补权。实际页面其余覆盖及未确认项以 `live.md` 为准。
