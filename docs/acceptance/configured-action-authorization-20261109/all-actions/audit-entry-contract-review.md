# 审计查询 API 执行契约补齐

仅补充模块执行契约中的实际动作检查集合，业务权限码继续来自当前 `OperationRegistry` 数据配置；没有新增来源、修改授权或执行审计导出。

## 已核对范围

| 领域 | 平台与租户分别核对的入口 | 执行检查 |
| --- | --- | --- |
| 授权审计 | `list`、`summary`、`by-event`、`by-user`、`export` | 每个入口只选择其自身配置动作；查询变体共享配置的读取动作，导出使用独立导出动作 |
| 认证审计 | `list`、`summary`、`export` | 同上；导出没有隐式追加读取权，也没有放开读取对象范围 |

合计 16 个执行点。`self-authentication-audit.list` 与 `authorization-audit.purge` 本轮不标为完成契约；没有把其他动态流程、后台导出或异步执行误标为单动作。

代码依据：

- [授权审计查询服务](../../../../tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/audit/pbac/JdbcAuthorizationAuditQueries.java) 的公开方法 → `execute(domain, suffix)` → 当前作用域 `registry.requireExecutionPoint` → 对应来源围栏 → SQL 策略谓词 → 输出前及提交前新鲜度复核。
- [认证审计查询服务](../../../../tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/audit/pbac/JdbcAuthenticationAuditQueries.java) 相同链路；本人历史基线分支保持原样。
- 两类 `export` 均在同一同步事务内读取并生成 CSV，不是另行派发后台任务；导出所需来源是导出动作本身。生命周期、配额、已下线租户导出的既有认证/说明条件没有因声明完整动作契约而取消。
- [HTTP 控制器](../../../../tiny-audit/tiny-audit-web/src/main/java/com/tiny/platform/application/controller/audit/AuthorizationAuditQueryController.java) 与 [认证审计控制器](../../../../tiny-audit/tiny-audit-web/src/main/java/com/tiny/platform/application/controller/audit/AuthenticationAuditQueryController.java) 直接调用对应查询；没有额外隐藏的前置业务动作调用。

## 变更和验证边界

[IdentityAccessOperationContracts](../../../../tiny-identity-access/src/main/java/com/tiny/platform/authorization/contracts/IdentityAccessOperationContracts.java) 为上述 16 点声明 `withPrimaryChecks`，使 API 补充访问要求保存及新关联检查能够拒绝“代码未执行的额外权限条件”。该声明不授予权限、不替代 SQL 对象范围、当前主体/作用域检查或最终执行。

- [AuditEntryChecksTest](../../../../tiny-identity-access/src/test/java/com/tiny/platform/authorization/contracts/AuditEntryChecksTest.java)：4 项定向测试，验证动作来自配置、导出和读取/对侧作用域不混用、不能添加未执行的读取或否定条件、未核对的入口仍保持未核对状态。
- [AuditEntryDispatchTest](../../../../tiny-identity-access-management/src/test/java/com/tiny/platform/infrastructure/auth/audit/pbac/AuditEntryDispatchTest.java)：16 个公开服务入口，核对实际选择的来源动作与契约一致，缺来源在数据查询前拒绝；没有数据库或新增授权。

上述 20 项测试已在主任务 2026-11-09 20:34:54 的最终统一运行中通过，日志与逐份 Surefire SHA 见[最终测试回执](next-continuation-test-receipt.json)。真实库 API requirements 漂移通过[只读探针](entry-contract-after.json)复核；重启后读取及实际保存拒绝由主任务统一验收。不能将静态契约和定向测试等同于真实数据范围、并发撤权或导出验收完成。查询服务中既有全租户共享锁和已下线租户导出条件均未在本轮更改，不以新增契约声称它们已经收敛。
