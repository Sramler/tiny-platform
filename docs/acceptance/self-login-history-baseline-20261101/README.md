# 本人登录历史正式自服务基线（2026-11-01）

## 原因与修复

此前 account:login-history:read 仅由一天有效的历史自服务角色提供；角色4075/4080的分配4197/4202于2026-10-12 13:43到期，当前403是该来源失效的真实结果。仅修正错误文案不能解决本人自服务能力缺口。

按本次用户明确要求，将当前作用域本人登录历史纳入正式 SELF_SERVICE 数据配置。JdbcAuthenticationAuditQueries 对 self 分支读取当前版本化基线，经 JdbcAccountSelfServiceFence 锁定有效账号、当前作用域资格、原始凭据及强失效状态，再将该基线与当前发布的显式拒绝/平台约束一起编译为SQL来源谓词。数据规则仍在数据库，不在Java补默认允许或按管理员名推导。配置缺失/停用不会自动生成基线授权。其他审计查询和读取他人历史仍使用现有角色/策略授权。

条件为 SUBJECT.id = RESOURCE.userId；查询另强制当前主体及LOGIN事件，租户仅当前tenant_id，平台仅tenant_id IS NULL。分页、参数白名单、认证准入、输出脱敏、审计和事务新鲜性保持。平台本人历史不再为审计治理读取锁定全部租户。

## 正式迁移

486-self-login-history-baseline，经原IDEA dev DEBUG的真实SpringLiquibase执行，databasechangelog记录 EXECUTED，2026-11-01 12:55:46。启动PID14262，12:56:14启动成功；实际tiny_web，无替代数据库或服务。

- SELF_SERVICE PLATFORM修订3→4，摘要3b56415d7cb1810bbb4214dcfb16082c96163755f64a37646750b894964cc57f。
- SELF_SERVICE TENANT修订1→2，摘要b19bbb77a5be39e1de34a045f296c6312636fe1fdab8311b1335f42a914b560e。
- 各增加一条account:login-history:read / self-login-event本人条件；保留原基线启用状态和其他条件语义，统一推进该组规则修订并更新摘要。
- 回执operation_configuration_migration_receipt / 486-self-login-history-baseline，SHA256=5f6f88b40d080bf2f78939a0a9e009cbc84f04d84714138b0443235ee78a9f57，数据库复算一致。不可变触发器继续保护。
- 原角色分配结束时间不变，未续期、未激活旧来源；发布epoch仍17。

## 自动化

后端27项通过：SelfLoginHistoryBaselineTest六项（平台/租户正常读取来源、无效账号拒绝、显式拒绝保留；同时验证他人对象不允许），UserControllerTest十九项，AuthenticationAuditReadHttpBindingTest两项。真实SQL编译及PDP执行，没有以管理员全权模拟本人来源。

前端Profile七项通过，包含403/500区分及成功重试清除旧错误、回填列表/总数。vue-tsc、build-only、Web Session-only边界与规则build/validate通过。

日志：/tmp/self-login-history-tests.log、/tmp/self-history-ui.log、/tmp/self-history-typecheck.log、/tmp/self-history-build.log、/tmp/self-history-session-boundary.log、/tmp/self-history-rules.log。

## 真实页面与接口

使用现有platform_admin本人密码登录，保留原登录MFA可选提醒流程；未绑定、激活或解绑认证因子。

- 个人中心→登录历史表格实际加载成功，截图history-loaded.png（等待实际数据行加载后采集）。
- GET /sys/users/current/login-history?page=0&size=20&sort=createdAt,desc：200、success=true，20行、总数352。
- page0/size10和page1/size10均200，返回不同的10行。对这20个真实ID只读核对数据库，user_id均1481且tenant_id均NULL，unexpected=0。
- 额外携带userId=1的读取请求返回400，不接受客户端指定其他主体。
- 同一路径不发送Cookie返回401；保留当前有效会话返回200。
- 后续已补齐租户真实浏览器验收：default/admin主体1、租户1，4页335条全部仅属当前租户本人；角色仍到期、有效角色历史读取绑定0时接口仍200。页面翻页、越界参数400和匿名401通过，详见../tenant-self-login-history-20261101/README.md。

## 变更范围与清理

invariants-before.json / invariants-after.json的12类摘要中，仅baseline_rules_semantics变化；账号、角色、分配、角色权限、来源、条件、执行绑定、操作定义、导航和启用状态均未变化。没有创建测试账号/资源或业务记录；真实登录、查询审计及正式迁移回执按设计保留，无需清理业务测试数据。此前login-history-20261101.md是修复前历史结论，以本记录作为当前状态。
