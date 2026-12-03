# UI 330 访问权限读取拒绝追踪

2026-11-05，只读核查；未补权、未变更账号。

请求 `GET /sys/ui-actions/330/requirements`，主体1481，PLATFORM，trace `748780bd6a61a6473c2b619b388e8e63`，requestId `fe2d4d3918674376bbd88300fe52c168`。

实际日志 `/private/tmp/tiny-authorized-dev-backend-final-499-500.log`：

- 17:33:16.034 `Secured GET`：HTTP认证/作用域准入通过。
- 17:33:16.062 `Current carrier source required`，实际cause为 `JdbcPlatformRoleGrantFence.SourceRejected: No current platform authority source`。
- 调用链：`UiActionController.requirements:25` → `PbacCarrierAdministration.requirements:173` → `CarrierTransaction.execute:43/run:54` → `JdbcPlatformRoleGrantFence.executeComposite:100`。

源围栏读取当前有效来源后，未找到请求动作 `access:ui-action:requirements:view` 的有效来源，先行拒绝。它没有进入 `CarrierTransaction.current`、对象最终PEP或其 `audit.accept`，因此此请求无对象授权决策审计并非日志筛选遗漏。`current-after-500/snapshot.json`亦显示角色1040有requirements:change绑定52043/20709，但无requirements:view绑定；change不能推导view。

结论：此次403为正确的安全拒绝，不是HTTP载体缺失、账号未登录或未执行鉴权。现有WARN/请求日志可追溯，但来源前置拒绝未进入结构化授权决策审计，仍为审计覆盖缺口。不可将其伪写为对象策略DENY或NO_COMPLETE_AUTHORIZATION，也不能宣称完整审计闭环。

最小后续方案：使用现有审计通道单独记录来源校验拒绝阶段，包含实际主体、作用域、动作、稳定原因及trace；保留与对象策略结果的区别，失败事务回滚后事件仍须可靠持久化。此记录不授权实现任何补权或放宽来源校验。

## 已实施与待实际回读

现已补独立 `PBAC_SOURCE_PRECONDITION` 事件：`NOT_APPLICABLE / SOURCE_PRECONDITION_REJECTED`，记录已验证主体、作用域、实际业务动作及已观察的策略版本；不虚构对象决策、执行点或 grant/policy ID。复用 `AuthorizationAuditService` 的独立持久审计写入及 trace，来源事务回滚后记录，审计故障仍拒绝。多执行点删除动作不会因审计猜选执行点变为500。

定向测试 `CarrierSourceRejectionAuditTest` 3项（来源拒绝/无业务执行/回滚后一次审计、审计故障拒绝、多点删除正确记录动作）及真实Controller `ApiEndpointVerificationParameterTest` 1项（缺action400、有效action200、鉴权拒绝403）通过。日志 `/private/tmp/carrier-source-parameter-tests.log`，2026-11-05 17:52:11 `BUILD SUCCESS`。缺参使用精确异常映射，不扩大通用异常处理。

尚待最终后端重启后的真实330请求与审计回读；上述单测不代替该实际验收。
