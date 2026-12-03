# 后端重构运行验收与历史目录要求复核（2026-10-24）

## 当前状态

13 条引用原因和原始转换回执已核实，诊断探针已修正。用户处理重命名对话框并明确允许重启后，已通过 IDEA 重启原 TinyPlatformBootApplication DEBUG：PID 32307，dev，9000，2026-10-24 10:44:52 启动成功。真实 Liquibase 确认无待执行迁移。

重启后以 platform_admin 完成正常登录，使用页面提供的“暂不设置，继续访问”跳过可选 TOTP 绑定；没有改变认证配置或绕过强制验证。菜单及关联读取已实际验收。资源管理主页面可进入，但四个页签仍缺显式展示授权，因此不宣称四页签完整验收通过。本次未补授权限。

## 对上轮结论的纠正

上轮探针把所有启用菜单的要求都送入页面业务要求解析器，因此将 13 条结构目录历史要求输出为 rejected。它只能说明停用权限不能作为页面的有效业务要求，**不能说明这些目录在当前运行链有故障**。

真实数据：13 条属于 11 个 type=0 目录。实际 `PbacMenuNavigation.read` 仅将 type=1 页面送入 requirements 解析；目录通过 `heldStructuralRequirementFacts` 提供 count/group/negated 事实，再检查显式父链、已允许子页面以及 MENU/STRUCTURAL_ANCESTOR 显式拒绝。目录不会凭旧权限产生业务允许。

全部 11 个目录均查到 `pbac_conversion_carrier_receipt.disposition=STRUCTURAL_DIRECTORY`，当前 13 个 permission/group/negated 元组与回执 originalRequirements 完全一致。见 `docs/acceptance/access-backend-runtime-20261024/receipt-comparison.json`。

## 来源与替代关系

| 历史引用 | 目录 ID | 当前机制 / 业务能力关系 |
|---|---|---|
| system:tenant:list | 312 | 系统目录按显式导航与允许子页面展示；租户列表业务使用独立 platform:tenant:list，不能替换成整个系统目录的门槛 |
| system:entry:view | 2 | 结构目录展示，原有限导航来源与当前子页面策略共同决定；不是全系统业务授权 |
| profile:entry:view | 3、317 | 个人页结构目录；本人自服务由账号基线和最终 PEP 控制，展示仍要显式选择 |
| exception:entry:view | 4、321 | 隐藏的历史异常页目录；不应启用旧页面权限 |
| monitor:view | 17、322 | 高级工具结构目录；下属功能分别鉴权，不存在可安全一对一替换的通用业务权限 |
| workflow:console:view/config、workflow:instance:control | 20 | 流程目录历史三组；实际模型、部署、实例、任务等已拆分业务动作，不能把旧控制权映射成任意一项或全部动作 |
| scheduling:entry:view | 25、970 | 调度目录展示；任务/链/运行等动作分别授权，不能由目录推导执行权限 |

转换源码 `scripts/platform/pbac/carrier_formula.py` 的 STRUCTURAL_DIRECTORY 分支明确保留原公式；`atomic_conversion.py` 同时停用退休 permission。`449-account-workbench-retired-requirement.yaml` 只清理 dashboard type=1 页面，不适用于本次目录。

所以本次确认应修复的是**诊断分类与验收描述**，不是授权数据。没有删除要求、启用旧权限、替换权限、补授导航或修改账号。删除这些结构要求还会改变当前拒绝策略能读取的 count/group/negated 事实，不属于无风险清理。

## 只读验证

- 实际库 tiny_web；服务器 UUID 记录在 `legacy-receipts.json` 的 identity 部分。
- 修正后的 `AccessRequirementsReadProbe.java` 按运行链区分目录与页面：72 条页面要求、522 条按钮要求均正常解码；13 条结构目录要求单独分类，0 条页面/按钮拒绝。
- 该探针只验证 JDBC 解码及分类，不代表角色业务许可。原始证据不覆盖，修正输出存 `corrected-read-probe.log`。
- 所有数据库操作只读，事务回滚，写入 0。
- 原始菜单、子节点、展示授权及替代权限库存：`legacy-inventory.json`；11 条转换回执：`legacy-receipts.json`。

## 重启后的实际页面与接口验收

2026-10-24 10:45–10:47，主体 platform_admin，PLATFORM：

| 页面行为 | 实际接口 | 结果 |
|---|---|---|
| 菜单导航加载 | GET /sys/menus/tree | 304，当前鉴权后 ETag 命中，系统管理及子页面可见 |
| 菜单管理列表 | GET /sys/menus | 200 |
| 展开系统目录 | GET /sys/menus/parent/{parentId} | 200 |
| 资源页面访问要求 | GET /sys/menus/{id}/requirements | 200，两项同组、均不取反 |
| 页面直接 API 关联 | GET /sys/menus/{id}/api-dependencies | 200 |
| 页面按钮、页签及父子关系 | GET /sys/ui-actions | 200，四个页签及下属操作可读 |
| 资源层级页签调用接口 | GET /sys/ui-actions/{id}/api-dependencies | 200，显示 menus/tree/all 与 ui-actions 两个 GET 依赖 |
| 展示投影 | GET /sys/navigation/ui-actions | 200，但资源页签未获展示选择 |

展开关联 API 显示 Menu 声明、PLATFORM_OR_TENANT、menu.carrier.tree-all、access:menu:read、menu 资源类型及 58 项条件属性。此处验证的是关联及属性读取，不等于逐个执行展示的目标 API，也不等于写操作验收。没有点击保存、删除或修改账号。

证据目录 `docs/acceptance/access-backend-runtime-20261024/`：
- `http-read-evidence.log`：上述真实请求状态、主体、requestId 和 traceId。
- `startup-evidence.log`：IDEA 新进程、dev、Liquibase、9000 及启动成功记录。
- `menu-requirements-after-restart.png`：访问要求。
- `api-attributes-after-restart.png`：关联 API 执行属性。
- `resource-tabs-after-restart.png`：资源主页面及无可见页签状态。
- `authorization-after-restart.json`：role_permission 930、role_assignment 43、role_navigation_grant 385、pbac_grant_condition 930，四组摘要与原基线完全一致。

## 剩余边界

四个页签 9419–9422 的显式展示授权缺口未改变，故页签内部操作及 API 反向关联页面本次未完成实际验收；没有借此次检查自动扩大授权。13 条历史目录引用无须启用或替换，本轮没有发现需要修改业务代码的新故障。已确认的遗留问题是此前诊断将结构目录混入页面业务要求，已修正探针及记录。
