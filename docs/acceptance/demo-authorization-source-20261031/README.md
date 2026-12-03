# 演示数据正式来源与500错误定位

2026-10-31，sb4 工作区。本轮不补业务权、不创建或激活来源、不修改账号。实际环境沿用原 IDEA dev DEBUG、5173前端和tiny_web。

## 原因与边界

1. 真实库14项 `platform/tenant:demo:usage:*` 权限定义存在，但在**全部角色及全部作用域**中均无 role_permission 绑定；因此也没有对应生效证明。旧 `system:export:view/manage` 同样没有角色绑定。这不是“有绑定但缺少激活证明”，不能把剩余65条未激活来源当作本模块缺口修复。
2. 461迁移明确声明 `Register finite existing NativeDemoUsageMetadata prepare/commit/status routes. No roles, policies or assignments.`，登记权限的描述为 `Existing code-owned action definition only; no permission grant`。该迁移只完善接口/动作定义，不承诺授予任何角色。现有证据不支持认定为迁移遗漏，不进行自动转换或补权。
3. `JdbcPlatformRoleGrantFence.executeComposite` 在当前来源无法覆盖请求动作集合时抛出 `SourceRejected`（IllegalStateException）；演示适配器原先直接传播，由全局运行时异常处理映射500。旧行为把访问拒绝错误表达为服务故障。

证据：`sources-before.tsv`（管理员角色及平台绑定）、`all-scope-source-and-history.tsv`（全部作用域绑定和正式迁移记录）。管理员角色名及页面展示入口不构成这些业务动作的执行许可。

## 最小修复

`NativeDemoUsageAuthority.execute` 在交互事务边界仅捕获平台/租户两种类型化 SourceRejected，转换为 AccessDeniedException，保留原因为cause；依旧在执行回调前拒绝，事务回滚。数据库、审计、编程错误等其他异常不降格为403；最终PDP、对象状态、CAS、独立二次验证及生成委托协议未改。没有新增允许策略或绕过来源检查。

## 自动化

Java21顺序执行：

`mvn -pl tiny-platform-boot -am -Dtest=NativeDemoSourceRejectionTest,NativeDemoUsageAuthorityVerificationTest,NativeDemoPreparedExpiryTest,NativeDemoSourceControllerContractTest,NativeExportControllerContractTest -Dsurefire.failIfNoSpecifiedTests=false test`

5类18项通过，见 `tests.log`。新测试覆盖两类来源拒绝转换、回调不执行、基础设施异常仍原样传播，以及真实MVC读取/新增修改删除prepare与commit的403响应。既有Gate执行、确认单期限、原导出控制器协议继续回归。MockMvc不代替本机真实链路验收。

## 实际验收及数据基线

`data-before.tsv`：演示数据0、确认单0、生成任务0、策略版本15、角色权限绑定935、生效证明870、账号17。验收只使用当前管理员1481原正式会话；没有任何合法演示动作来源，不能执行成功的增删改。

本轮将实际核对读取和增删改准备请求返回403且无业务写入。成功创建、保存回读、修改和删除的正向验收仍受“没有正式授权来源”阻塞，不能用MockMvc成功案例、测试伪造来源、直接改库或激活旧来源替代。需要已有经正式授权的执行主体才能继续正向链路；本任务明确禁止补权，因此不擅自扩大范围。

## 实际执行结果

原dev DEBUG于10:45:07完成启动，策略仍15；管理员1481重新完成原密码登录，未绑定因子。10:46:22在真实Session中首先核对当前主体200/1481/PLATFORM，再依次调用GET列表、POST prepare/create、prepare/update及prepare/delete，四项均403，错误码40301，非401、428或500。新增请求携带完整精确字段定义；修改/删除使用不存在的测试目标1，不会将实际已有对象作为可变夹具。由于来源门禁位于对象处理前，这些结果证明授权来源拒绝映射，不证明目标存在性或正向对象鉴权已验收。

`live-denials.txt`保存请求命令ID、状态、traceId/requestId。`data-after.tsv`与`data-before.tsv`逐字一致：数据0、确认单0、生成0、绑定935、证明870、账号17、版本15。没有本轮创建的业务数据需补偿；必要HTTP/认证/授权审计保留。

因此本轮关闭的是“无来源拒绝被误报500”的缺陷；缺少正式业务授权不是可自动修复的数据迁移问题。成功增删改/保存回读/删除清理未验收，明确保持未完成，不将403验收写成正向CRUD通过。

页面补充：当前会话访问已有目录登记的 `/export/testData` 返回前端404（路由未生成），不是本轮新增错误映射的500；前端 testData.vue 组件仍存在。导航投影读取结果见 `navigation-projection.txt`。未补展示入口，不宣称演示页面正向验收通过。

导航投影实际读取200，exportTestDataNavigation为空；该账号当前没有演示页面的运行时导航入口。没有用前端放行或补展示授权绕过。

后续用户已明确批准仅1481/精确专用测试编码的正式演示授权，并已通过正式原子命令新增五份来源完成正向CRUD与业务数据清理，见 `../demo-scoped-grants-20261031/README.md`。没有将本轮原“未授权”误认作迁移遗漏，也没有激活旧来源。删除后缺失详情拒绝修复的最后运行态复验仍需恢复原IDEA窗口。

2026-10-31 16:03：原DEBUG已重启，删除对象详情403/40301、列表200/0条及正式范围保留均已复验通过，最终收尾见 `../demo-scoped-grants-20261031/README.md`。此前窗口阻塞已解除。
