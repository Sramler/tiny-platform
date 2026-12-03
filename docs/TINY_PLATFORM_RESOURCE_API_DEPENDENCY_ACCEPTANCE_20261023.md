# 资源定义与直接 API 关联补齐验收（2026-10-23）

## 范围与边界

按当前已有页面源码补齐目录、菜单、页签、按钮与真实 API 载体的关系，先完善关系再考虑账号绑定。本次不修改账号、密码、角色分配、角色权限、导航授权或治理来源，不提交策略提案或发布策略。

API dependency 表是控制面的依赖元数据，不能替代运行时 PBAC、对象校验或认证准入。目录是结构节点，不伪造接口；纯导航和认证协议显式记录原因，协议接口不注册成业务权限。新增资源定义不等于给任何账号授予使用权或授予权。

## 原因与修复

已有种子主要覆盖部分用户管理控件，缺少跨模块页面、真实页签及按钮的完整登记；部分父页面混入了子操作的接口。另发现错页父链、平台字典挂在租户页面、重复空页，以及平台流程页展示租户专属部署/删除入口等作用域问题。

1. 460–461 补已有代码实现的载体缺口，保留精确方法、URI 模板和作用域，仅建立权限定义，不授予角色。
2. 462 修复错页父链及重复节点，保存原记录回执；已有角色引用的错误节点保留停用，新正确节点不复制导航授权。
3. 463 为既有页面与控件建立第一轮依赖关系。历史变更集保持不变。
4. 464 补平台运行控制的三个代码已实现载体。平台流程页移除租户专属部署页签与定义删除入口；API 层拒绝错误作用域，运行控制使用正确平台路径。
5. 465 登记源码核验后的页签、按钮和直接依赖，完整保留 requirements 分组与否定。同页同作用域唯一键、父链、API 唯一性和未知协议均有检查。
6. 466 将只属于子节点的关联从父页面剥离，保留真实父页面首载与共享查询；只处理 463 引入的关系，保护原基线和自定义额外关系，保存原修订号及逐边证据回执。

## 自动化复验入口

使用 login shell 已配置的 DB_* 环境变量，禁止在命令或记录中写出口令：

```bash
bash scripts/platform/verify-resource-api-dependencies.sh tiny_web /tmp/resource-api-dependencies-check
(cd scripts/platform && python3 -m unittest test_resource_api_dependencies.py test_resource_presentation_catalog.py test_resource_dependency_pruning.py)
```

四份 active 清单分别覆盖 core、modules、support 和新增 presentation 节点。`resource_api_dependencies.py` 只读检查同域精确接口、父链、未登记 owner、缺失及无效依赖；`resource_presentation_catalog.py` 生成登记迁移；`resource_dependency_pruning.py` 生成有限的父边归属修正。

## 验收证据

- 实际环境：原 IDEA `TinyPlatformBootApplication` dev DEBUG、本机 `tiny_web`、现有 Vite；未另起替代后端或测试数据库。最终 PID 73772，9000 监听，21:58:42 启动完成。
- 真实 `SpringLiquibase` 已执行 460–466 共 9 个 changeset；执行记录见 [liquibase-execution.json](acceptance/resource-api-dependencies-20261023/liquibase-execution.json)。迁移文件摘要见 [migration-sha256.json](acceptance/resource-api-dependencies-20261023/migration-sha256.json)。
- 数据库载体总量：menu 106、ui_action 602、api_endpoint 1832；本次活动页面/页签/按钮共 528，目录排除 20。新增节点声明 319 项，按真实已有作用域展开新增 ui_action 395 行；没有给任何角色自动勾选。
- 当前直接 API 关联 904 条；未登记 owner、缺失、无效、多余关联、未声明 owner 均为 0。见 [closure-summary.json](acceptance/resource-api-dependencies-20261023/closure-summary.json) 及 [完整只读报告](acceptance/resource-api-dependencies-20261023/closure-report.json)。
- 462 保留 21 份父链修复回执；466 保留 277 份逐边剥离回执，涉及 45 个父页面。表分别为 `resource_lineage_repair_receipt`、`resource_dependency_prune_receipt`，计数见 [migration-receipts.json](acceptance/resource-api-dependencies-20261023/migration-receipts.json)。
- `role_permission` 930、`role_assignment` 43、`role_navigation_grant` 385、`pbac_grant_condition` 930，四表计数与 SHA-256 摘要和迁移前完全一致，见 [authorization-digests.json](acceptance/resource-api-dependencies-20261023/authorization-digests.json)。策略 head 仍为 13，没有执行提案或发布。
- 工具单测 32 项通过；资源树模型及组件交互 12 项通过；流程/调度作用域相关 7 文件 63 项通过，见 [module-ui-tests.json](acceptance/resource-api-dependencies-20261023/module-ui-tests.json)。共 107 项定向测试通过；Maven 离线 resources 构建成功。
- 464–466 全量 DML 在真实 tiny_web 事务中验证并回滚，缺失/多余/无效均为零；465 重复应用结果不变。466 回滚验证使用同结构临时回执表，因 MySQL 临时表自引用限制，仅测试模型将 INSERT 自 NOT EXISTS 换成 INSERT IGNORE/同复合主键；正式持久表 SQL 另已由真实 SpringLiquibase 完整执行成功。DDL 并未冒称事务回滚。
- 多 worker 分别核对后端载体、核心 UI、流程/调度模块并互审父边归属；发现的模板参数拼写、跨域操作、遗漏会话控件及排序规则冲突均先修复后复验。

本次未进行已绑定管理员账号的页面截图或全业务实际执行，不编造截图路径；关系证据使用可复验的真实库报告和组件测试。

## 保留边界

本次不要求 platform_admin 绑定，也不以账号页面可见性作为关系完整性的证据。新增节点没有自动加入任何角色选择；本人自服务的运行时基线投影不在本次改造中。登录 MFA、TOTP 绑定、会话管理仍按认证协议执行，未新增业务授权。

静态清单及真实数据库检查覆盖本次已有页面与已登记载体；不宣称未来新增页面或新租户实例自动完整。现有资源管理组件交互测试与真实库关系检查分别记账，不将两者描述成已登录的全业务操作验收。

## 后续评审修复

2026-10-24 的菜单作用域、关联保护、访问要求版本和资源展示投影修复，见 [评审修复验收](TINY_PLATFORM_RESOURCE_MANAGEMENT_REVIEW_FIX_20261024.md)。该记录区分代码测试、真实库验证和既有展示授权不足的在线限制，不改变本记录的原始迁移证据。
