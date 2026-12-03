# 资源业务权限、接口关联与角色授权验收（2026-11-06）

> 本轮代码、505 正式迁移、专用页面的实际保存及清理已完成。**页签／按钮业务权限配置因既有读取权缺失，保存回读未验收**；真实 428 和角色授权保存也未执行，不能宣称全部载体的写流程通过。
>
> 分支 `sb4`；提交基线 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`。本轮改动仍在工作区，此 SHA 不表示包含本轮改动的交付版本。

## 实现与权限边界

- 资源关联内新增“业务权限”页签，复用现有 requirements 作为唯一配置来源；资源基本信息的新建、编辑不再同时写入权限，没有新增功能目录。
- API 关联明确调用用途（执行、辅助读取、参照、验证、刷新）、授权关系（当前动作／独立前置）、声明动作和只读实际执行点。用途不是免鉴权开关；读取、参照和刷新目前只接受 GET／HEAD。
- 当前动作须在资源每一个权限组中正向必需，并与当前作用域的唯一登记执行映射一致。独立读取接口不会因关联编辑按钮就改成编辑权限。修改 requirements 不能破坏已有当前动作关联。
- 角色侧区分本功能动作与独立业务前置；同动作共享一份角色范围，独立前置须明确配置或已有正式来源。隐藏入口与撤销业务权分开，撤销候选不连带独立查看权。
- 完整 AND／OR、否定、固定条件、授予权、对象鉴权、修订号和事务校验保留。含否定组的多动作共享范围及跨对象模式范围不会被自动合并。接口契约仍为 `DIRECT_ENTRY_ONLY`，不声称枚举了复合命令内部的全部检查。

## 最终结果

| 验证项 | 结果与证据 |
| --- | --- |
| 后端定向回归 | 最终 BUILD SUCCESS，72 项通过、0 失败／错误／跳过；[自动化摘要](./automated-results.txt) |
| 资源前端 | 178 个不同测试通过：176 主组＋36 复跑−34 重复；不计作 212 项 |
| 角色前端、类型检查 | 41 项通过；`vue-tsc --build` 退出码 0 |
| 真实 505 迁移 | schema、migrate 均 EXECUTED；最终数据步骤 1310ms；[启动证明](./startup-proof.txt)、[库内回执](./migration-final.txt) |
| 存量转换 | 102 条页面关联＋863 条按钮关联＝965 条，965 份回执；仍为 LEGACY，不猜测用途，只回填唯一当前作用域动作；未确认映射为 0，受管 usage 未改变 |
| 版本 | 策略 epoch 17、operation revision 4，均未因本轮配置重构改变 |
| 实际接口闭环 | [live-contract.json](./live-contract.json) 63 项全部通过，使用两份专用 MENU 页面并已清理；包含保存回读、400／409 原子拒绝、旧 ID-only 命令拒绝、禁止基本表单夹带权限、独立前置分类与角色授权不变断言 |
| 实际页面保存 | 专用页面 9434：关联 PUT 400 后草稿保留，改为 VALIDATION 并手动保存返回 204、GET 200；业务权限单组编号 0→1（相同业务语义）手动 PUT 204、GET 200；[浏览器请求证据](./browser-request-evidence.txt) |
| 其他页面 | 菜单、页签／按钮、API 基本表单已检查；API 业务权限页签完成读取。详情见下方截图，不能外推为这些载体的全部保存流程通过 |
| 清理与不扩权 | [ui-fixture.json](./ui-fixture.json) 确认 9434 已清理；[final-delta.json](./final-delta.json) 中测试资源残留为 0，角色、展示选择、权限、角色权限、执行绑定／动作／定义、API、原关联及 requirements 的数量和摘要前后一致 |

关联摘要的前后一致针对原关联身份与 usage；505 新增用途／动作字段及不可变回执按迁移要求保留，不能将它理解为未执行正式迁移。未补业务授权、激活旧来源或修改账号。

## 未通过或未覆盖的边界

1. **页签／按钮业务权限读取**：`GET /sys/ui-actions/9573/requirements` 返回 403 `Current carrier source required`。1040 在本轮前即缺少 `access:ui-action:requirements:view`（20703），1481 的当前有效来源也没有该动作；已有普通详情读取和 requirements 修改权不自动蕴含专用读取权。执行映射一致，拒绝早于对象 PEP。未补权，因此本载体业务权限保存回读未完成；[失败请求](./blocked-ui-requirements.json)、[只读根因](./ui-action-requirements-read-boundary.json)。
2. **真实二次验证 428**：本轮未触发。草稿保留、验证后手动提交有自动化覆盖，不能写成真实验证码验收通过。
3. **角色实际授权写入／撤销**：未保存任何角色授权。目录 HTTP 200、分类断言、角色前后来源不变及自动化通过，不代替受限用户的实际授予、保存和撤权验证。
4. **存量用途**：965 条 LEGACY 仍需逐项正式确认用途；唯一动作已回填不等于用途已经确认，也不等于已证明所有复合执行步骤。

## 中间失败与修正

- 后端中间发生执行映射测试夹具断言失败，另一次构建在两处旧 `MenuCommands.Mutation` 测试构造调用编译失败；夹具同步后最终 72 项和整轮构建成功。不能用当时已成功的子模块掩盖整轮失败。
- 505 首次数据步骤因混合排序规则失败，DDL 已提交、数据步骤已回滚并对账；随后修正未成功执行的数据变更集及查询计划，再由真实 SpringLiquibase 成功执行。保留[首次对账](./migration-reconciliation.txt)、[计划对账](./migration-plan-reconciliation.txt)、[性能复核](./sql-performance-review.md)。
- 最初菜单夹具查询遗漏 parentId，在写入前 StopIteration；修正后 63 项通过。频繁修改测试菜单期间曾出现 `/sys/menus/tree` 409 及浏览器 503，重新进入后恢复；这是中间导航版本冲突，不能推断后端宕机，也不计作通过场景。

上述过程摘录保存在 [execution-events.txt](./execution-events.txt)，最终成功日志摘要保存在仓库，不仅依赖 `/tmp`。

## 页面截图

- [目录／页面基本表单](./screenshots/resource-action-menu-definition.png)
- [页签／按钮基本表单](./screenshots/resource-action-ui-definition.png)
- [API 基本表单](./screenshots/resource-action-api-definition.png)
- [关联拒绝后草稿保留](./screenshots/resource-action-rejected-draft.png)
- [手动保存关联](./screenshots/resource-action-saved-relation.png)
- [业务权限保存回读](./screenshots/resource-action-business-saved.png)
- [API 业务权限读取](./screenshots/resource-action-api-business.png)
- [页签／按钮配置读取权限边界](./screenshots/resource-action-ui-read-boundary.png)

原始截图位于 `output/playwright/resource-action-*.png`；本目录保存副本。主要代码入口为 `ApiDependencyRules`、`ApiDependencyValidation`、`ApiDependencyStore`、`JdbcNavigationBusinessRequirements`、`RoleNavigationGrants`、`ResourceBusinessPermissions.vue`、`ApiDependencyEditor.vue`、`NavigationGrantEditor.vue`。
