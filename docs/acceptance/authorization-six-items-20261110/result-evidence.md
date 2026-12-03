# create/update 未决结果确认：最终定向门禁证据

本记录只统计 2026-11-10 20:29:16 完成的最终成功 Maven 运行，以及 20:24:14 开始的最终前端运行。首次失败的测试夹具运行、之前的调度/字段门禁不累加到本表。完整文件摘要与报告对应关系见 [manifest.json](result-evidence/manifest.json)。

| 后端最终测试类 | Tests | Failure/Error/Skip |
| --- | ---: | --- |
| NativeDemoUsageHttpAuthorizationTest | 9 | 0/0/0 |
| NativeDemoUsageAuthorityVerificationTest | 2 | 0/0/0 |
| NativeDemoPreparedExpiryTest | 3 | 0/0/0 |
| NativeDemoCommandResultStoreTest | 6 | 0/0/0 |
| NativeDemoCommandResultTest | 9 | 0/0/0 |
| NativeDemoUsageControllerTest | 9 | 0/0/0 |
| NativeDemoCommandResultConfigurationMigrationTest（517） | 6 | 0/0/0 |
| SchedulingResultDiscardConfigurationMigrationTest（513 回归） | 4 | 0/0/0 |
| **本次合计** | **48** | **0/0/0** |

8 份实际 Surefire XML 已归档到 [result-evidence](result-evidence/manifest.json) 所列文件；归档移除了 JVM properties 与控制台输出，只保留测试名称、时间和结果。manifest 同时记录原始 XML 与脱敏归档 XML 的 SHA-256，原始最终日志为 `/private/tmp/six-items-command-result-tests-final.log`，没有混入首轮失败报告。

前端最终为 **163/163**：API 27、真实组件控件 19、真实 request interceptor 117；`npm run type-check`（`vue-tsc --build`）exit 0。[前端摘要](result-evidence/frontend-summary.json) 保留原 JSON 报告的摘要与逐文件计数，[类型检查日志](result-evidence/typecheck.log) 保留实际命令输出。生产代码、相关测试、配置迁移与测试配置输入共 29 个文件的内容 SHA-256 已绑定在 manifest；这不是未提交工作树对应某个交付 Git SHA 的声明。

本次实现限定为 `GET /demo/export-usage/commands/{create|update}/{commandId}/result`。517 的四个 `.result` 执行点分别映射现有平台/租户 create/update 动作；不新建业务权限、不授角色、不激活来源。最终查询仍走当前身份/作用域、当前来源围栏和当前对象 PEP。准备行、回执、当前对象依次使用当前锁定读；APPLIED 校验已消费准备结果与独立回执、原命令、动作、对象 ID 和历史修订的一致性，返回最小历史回执，不把历史修订装作当前可写修订。

只有锁定的 READY 原命令无回执、无已消费结果，并已达到不可变 `expires_at` 时，才返回 NOT_APPLIED_FINAL。原准备缺失、当前对象已删除或当前授权不允许时保持拒绝，不能推导“未执行”。其余未决状态保留 UNKNOWN。结果查询不会调用 prepare/commit 或业务 mutation fallback；到期检查不续签旧来源。

前端在首次 commit 发出前，把命令 UUID 保存到稳定主体/作用域/动作的 sessionStorage 键；不存草稿、preview、来源证明或凭据。持久化失败不发送 commit。刷新恢复和手动“检查保存结果”只发 GET；当前授权版本变化不会藏起旧命令。APPLIED/NOT_APPLIED_FINAL 经匹配验证后才能移除待确认标记；403、428、未知结果、迟到的跨身份响应均不触发新命令或自动写重放。结果 GET 的局部业务错误处理不会被当作原提交已回滚的证明，真实身份/作用域失效仍走全局处理。

**尚未验收：**本记录生成时，517 的真实 SpringLiquibase/应用启动、当前正式会话的真实结果 GET、撤权后 403 与原命令标记保留，以及 MySQL 两事务 commit/result 互斥尚未完成。当前存储与编排测试使用 mock；它们证明调用与 SQL 契约，不能替代真实数据库竞争证明。此前管理员 D11 的新建/编辑/删除 UI 闭环不包括本次新增结果查询，也不能替代受限字段/范围/到期来源的真实验收。

真实验收应沿本轮已批准的专用 T/R/R2/D 和绝对期限：对已知 create/update commandId 查询 APPLIED；更新 D 后确认只返回原历史回执；撤销相应来源后确认 403 且 marker 不清；另一个只准备未提交的原命令在原 expiresAt 后才允许得到 NOT_APPLIED_FINAL，原 commit 继续拒绝。若采用两连接精确 prepared 行锁的只读回滚验证，应明确它只证明 SQL 锁等待，不单独证明业务提交/回滚全链。任何新增数据、来源或时间窗口须受原批准范围约束。

## 后续真实证据（21:42）

517/518正式启动、APPLIED/UNKNOWN/自然过期NOT_APPLIED_FINAL、撤权403及原过期commit403已经完成，见[受限验收](restricted-acceptance.md)。上述“本记录生成时”缺口按此后续证据更新，未通过项不外推。

[本机MySQL只读行锁回执](result-mysql-readonly-lock-final.json)在真实tiny_web/固定server UUID上通过：仅使用已结束本轮D12的三份保留准备命令；两连接按主键和主体命令唯一键双向加锁，共六次NOWAIT冲突均为3572，无关命令立即可锁，释放后相同记录可锁。两连接始终回滚，第三新连接确认三条准备/两条回执摘要及D12不存在状态不变。没有DML、DDL、权限或账号变更。

此证据证明现有SQL谓词落在同一行锁，不证明真实认证HTTP提交与结果查询的时间竞争；也未模拟断网、伪造pending存储或使用已关闭测试身份。执行脚本与九项离线保护测试分别见[result_mysql_readonly_lock.py](result_mysql_readonly_lock.py)、[测试日志](result-mysql-readonly-lock-offline-tests.log)。
