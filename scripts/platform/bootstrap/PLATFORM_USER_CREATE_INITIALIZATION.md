# 本地平台新建用户一次性初始化

此工具只建立一个明确平台主体的 `platform:user:create` 权益，不建立第二个超级管理员，不初始化审批人，也不提供正常策略发布能力。正常创建仍要求管理员自己的近期 TOTP。

入口：`PlatformUserCreateInitialization.java`（Java 21 源码启动）。不是 Spring bean，不可通过 HTTP 调用。使用当前应用完整、存在的运行 classpath；工具绑定源码、所有 classpath 文件及实际 Java 可执行文件摘要。数据库固定为本地 `127.0.0.1:3306/tiny_web`，凭据仅从 `DB_USER`（默认 root）及 `DB_PASSWORD` 环境读取，不写计划。不可用于集群。

前置：真实 SpringLiquibase 已执行 433；已有有效策略版本；操作者已被明确授权建立首份权益；目标主体有当前有效的平台资格和指定角色绑定。停止 IDEA 后端及其他数据库写入者，排空 tiny_web 的其他连接。不得自动杀其他会话。

使用同一组 Java 与 classpath 依次执行：

```text
java --class-path <已核验运行classpath> scripts/platform/bootstrap/PlatformUserCreateInitialization.java prepare <新0600计划路径> <主体ID> <已有平台角色ID> <真实操作人> <专项变更票据>
java --class-path <同一classpath> scripts/platform/bootstrap/PlatformUserCreateInitialization.java verify-rollback <计划路径>
java --class-path <同一classpath> scripts/platform/bootstrap/PlatformUserCreateInitialization.java apply <计划路径>
```

prepare 不写数据库。计划绑定数据库/服务器 UUID、策略头及摘要、主体/角色/分配快照、候选摘要、完整运行摘要，30 分钟失效。verify-rollback 执行同一来源/策略/回执写入并整体回滚，检查头、来源及回执未留下变更；apply 才提交。不修改任何现有策略或平台约束，仅追加一个精确主体、平台作用域、平台凭据域、非本人目标且要求近期 TOTP 的策略。来源同时限定主体和作用域，不会赋予该角色其他持有人权限。

`pbac_platform_create_initialization` 是同事务技术审计及永久关闭回执；UPDATE/DELETE 由数据库触发器拒绝。重复执行拒绝，撤权后不能重跑恢复。后续变更使用正常治理。DDL 失败必须先核对数据库实际状态，不能自动重跑。

应用重新启动后，必须在 IDEA DEBUG + npm dev 中校验当前主体权限、新建成功、登录及无角色授权边界。离线初始化提交与回滚验证不等于新建用户成功验收。近期认证缺失返回 428，页面提示本人完成验证，不制造认证因子或自动重试创建。
