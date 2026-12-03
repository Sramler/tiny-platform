# 资源管理评审修复验收（2026-10-24）

本次按 R01–R08 修复菜单、页签、按钮、API 关联及访问要求。使用现有 IDEA dev DEBUG、Vite 和实际 `tiny_web`。不修改账号，不新增或扩大角色、业务权限、导航授权、策略来源。

## 修复范围

| 编号 | 原因与处理 | 验收口径 |
| --- | --- | --- |
| R01 | 平台 `tenant_id IS NULL` 扫描混入合法 `TENANT/null` 模板；菜单锁、唯一性及查询漂移检查增加准确的 `resource_level`，保留目标对象作用域检查。 | 平台读取不再被租户模板阻断；跨作用域目标仍拒绝。 |
| R02 | 导航引用保护未覆盖页面的 UI 子项/API 依赖。已有页签/按钮时禁止修改页面路径或类型；已有 API 依赖时禁止切换类型。 | 先解除关联，冲突返回 409；不隐式级联。 |
| R03 | requirements 全集替换缺少草稿版本。三载体新增独立 `requirements_revision`；GET 返回字符串 revision，写入必须提供规范字符串 expectedRevision。 | 完整 PBAC/引用检查后同事务 CAS；同值保存也递增；旧版本 409；前端保留草稿，不自动重放。 |
| R04 | 资源页硬编码页签、按钮没有消费正式展示投影。接入现有 `useUiActionProjection`，独立动作键控制相应入口。 | 激活页签撤销后安全切换；在途结果失效；没有展示授权时明确提示，不自动补授。业务 PEP 保持独立。 |
| R05 | API ID 不变却能修改 method/uri，导致引用含义漂移。被引用 API 禁止修改路由身份。 | 引用保护返回 409；允许非路由属性修改；不绕过执行绑定检查。 |
| R06 | 反向引用扫描整个目录才过滤目标，预算受无关资源影响。先按显式 API 依赖筛选，再执行 PBAC；父节点名称独立授权读取。 | 无关资源不占反查预算。真实引用超过 1000 仍明确拒绝；本次未实现分页，不返回伪完整结果。 |
| R07 | 清单证据指向已退休 Metadata。替换为当前 Controller 证据，并增加清单证据存在性回归。 | 完整门禁保留 verify-evidence/require-complete/require-applied，不能关闭证据检查求通过。 |
| R08 | requirements 只显示 ID；关联 API 无连续解释入口。逐条件授权后返回名称/编码；关联列表复用已有 HTTP 执行属性展开。 | 显示字段不进入写 DTO；不增加读取授权；DIRECT_ENTRY_ONLY 不冒充完整业务校验。 |

## 验证结果

- 后端：16 个定向测试类、31 项通过，无跳过。覆盖版本契约、原子 CAS、作用域 SQL、关联保护和既有父级显式拒绝等；不等同于完整真实 HTTP 写入验收。
- 前端：19 个文件原 139 项通过；最后追加一项读取撤销测试后，两个 requirements 文件 21 项通过（重叠不累加，最终独立 140 项）。全量 vue-tsc 通过。
- 清单 Python 测试：17 项通过。
- 实际库完整关联门禁：106 菜单、602 UI 动作、1832 API、904 关联；528 映射、0 未映射、0 错误、20 排除。
- 真实 SpringLiquibase：`468-resource-requirements-revision` 于 00:35:55 执行成功；IDEA 原配置 PID 13544 于 00:36:16 启动成功，最终修复版本 PID 15052 于 00:43:54 再次启动成功。新增三表版本列，不回填授权。
- 实际库回滚探针：调用生产 `RequirementsRevisionStore`，仅在事务内对菜单 318 版本连续推进两次；旧版本返回 409，回滚后完整菜单行和 requirements 与原值一致。该探针不代表完整 PBAC 命令或两个真实 HTTP 客户端并发验收。
- 菜单、UI 动作、API 和关联四份只读库存与评审前内容完全一致（不含新增的版本列），未隐式修改关联。
- 四份授权基线（role_permission、role_assignment、role_navigation_grant、pbac_grant_condition）前后数量和摘要完全一致。

## 在线验收与限制

当前 `platform_admin` 的有效正式角色未选择资源页四个页签（9419–9422）的显式导航来源；名称、路径和 actionKey 接线一致。新投影正确返回空集合，页面显示“当前没有可见的资源管理页签”。本次没有补授，因此不能宣称资源管理四页签在线正向验收全部通过。

原菜单 318 requirements 在线读取发现新增名称查询误用 `name`，实际正式列为 `permission_name`。已改为正式列名并修复测试夹具；最终 DEBUG 中从既有 `/system/menu` 入口读取菜单 318 成功，显示两条完整要求及编码，未提交保存。请求 traceId `ad5df49f812faeaa03e836f8f57d44a0`。

在线关联验收：菜单 318 → 页面按钮与操作 → `resource-tree` → `GET /sys/menus/tree/all`，成功展开 `menu.carrier.tree-all`、`access:menu:read`、资源类型 `menu` 及入口范围提示。未修改关联。

没有在真实库创建 1001 条测试资源；R06 的规模边界目前为 SQL/单元证据。没有提交真实关联或访问要求变更，避免改变既有授权展示关系；409、冲突草稿、引用保护分别由定向测试和实际 CAS 回滚探针覆盖，不夸大为完整端到端写验收。

## 证据

证据目录：`docs/acceptance/resource-management-review-fix-20261024/`。保留测试摘要、关联门禁报告、授权摘要、实际 CAS 回滚结果、启动迁移摘要和截图；不保存密码、Cookie 或验证码。

三位 worker 分别负责后端关联、版本契约、前端接入，并互查作用域、逐条件授权、共享业务能力下不同展示键的独立性。主任务统一执行 Maven 和实际 DEBUG 验收，避免并发编译同模块。

### 截图

- [菜单访问要求读取成功](acceptance/resource-management-review-fix-20261024/menu-requirements-success.png)
- [API 关联执行属性](acceptance/resource-management-review-fix-20261024/api-execution-attributes.png)
- [当前资源页签无正式展示授权](acceptance/resource-management-review-fix-20261024/resource-tabs-ungranted.png)

## 2026-10-24 后续：后端收敛

按后续指令暂停导航补授，先统一 tiny-access 的访问要求命令、事实读取及导航解析，并在同事务复用已编译策略。详细变更、安全边界、测试及真实库只读证据见 [后端收敛验收](TINY_PLATFORM_ACCESS_BACKEND_CONSOLIDATION_20261024.md)。没有扩大权限；此记录不覆盖此前实际页面验收的时间点。

### 后续展示补齐（最终）

用户已确认1040共享角色范围，四页签和四个必要读取入口已通过正式导航命令保存并回读；新增8条展示选择，业务权限与角色分配未变。四页签及关联接口实际验收结果见 [展示授权最终验收](TINY_PLATFORM_RESOURCE_NAVIGATION_COMPLETION_20261024.md)。
