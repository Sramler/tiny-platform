# 原调度委托过期的重试分类修复

记录时间：2026-11-09。本文接续 [只读问题分析](scheduling-reconciliation-review.md)，记录其“类型化过期处理”方案的实施进展；不改写原分析当时的状态。

**当前结论：代码已实施，前端 15 项、后端 19 项定向测试均通过。主执行者提供了 18:25:33 的原 dev [重启记录](continuation-restart.json)，但新过期分支尚无实际任务命中证据。实例 916、920 的结果接受与执行占用没有被处置。** 本文不把诊断性 `BLOCKED` 等同于执行成功、取消完成或调度授权整体闭环。

## 实际改动与安全边界

1. `DelegationAuthority.OriginalDelegationExpired` 携带原委托 ID、固定截止时间和观察时间。`JdbcDelegationAuthority` 仅在持锁加载原持久证据、核对完整绑定之后，由 `revalidate` / `revalidateAndReadFacts` 产生此类型；未找到证据、绑定不一致、普通拒绝和异常文本均不能形成该证明。
2. 固定截止时间取原 `expiresAt` 与相应协议截止时间中的较早值：交互委托检查原认证截止时间，自动调度检查原明确同意截止时间。自动调度不因旧交互认证时间单独失效，短 Worker 工作租约过期也不属于永久委托过期。
3. `HandlerExecutionService.reconcile` 对上述真实类型记录 `BLOCKED / ORIGINAL_DELEGATION_EXPIRED`，停止该条诊断的自动重试。远端查询或控制故障仍是临时观察失败，处理器不能通过抛出同名类型替平台证明委托过期。
4. 协调器必须拥有业务事务；若调用者已有事务，在首次 JDBC 访问之前拒绝。原业务事务实际回滚之后，才允许写协调诊断。
5. 诊断比较更新同时绑定作用域、实例、attempt、物理执行 epoch、协调修订号、`consumed=false` 和原租约中精确的 `delegationId`。更新零行只报告旧诊断失效，不覆盖新执行或新租约。
6. 本修复不修改处理器 `phase`、结果内容、`consumed`、实例 `execution_active`、任务启停、租约、来源或业务终态；不重新派发、不唤醒下游、不跳过当前对象校验和最终提交鉴权。

界面使用既有协调状态展示新增原因：“原执行委托已过期，已停止自动重试。原结果尚未被平台接受，执行占用保持不变。”没有增加操作按钮或放宽服务端动作集合。

## 文件与验证状态

| 文件 | 本轮作用 | 验证状态 |
| --- | --- | --- |
| `tiny-identity-access/src/main/java/com/tiny/platform/identityaccess/application/port/DelegationAuthority.java` | 类型化的原委托过期证明 | 后端定向回归通过 |
| `tiny-identity-access-jpa/src/main/java/com/tiny/platform/identityaccess/infrastructure/jpa/pbac/JdbcDelegationAuthority.java` | 原持久委托、绑定及截止时间核验 | 后端定向回归通过 |
| `tiny-identity-access-jpa/src/test/java/com/tiny/platform/identityaccess/infrastructure/jpa/pbac/JdbcDelegationAuthorityExpiryTest.java` | 7 项期限、绑定、原证据边界测试 | 7/7 通过 |
| `tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/service/HandlerExecutionService.java` | 回滚后诊断、异常分类、精确比较更新、事务所有权 | 后端定向回归通过 |
| `tiny-scheduling/tiny-scheduling-runtime/src/test/java/com/tiny/platform/infrastructure/scheduling/service/HandlerReconciliationBoundaryTest.java` | 12 项协调边界测试 | 12/12 通过 |
| `tiny-scheduling/tiny-scheduling-ui/src/components/ExecutionControlPanel.vue` | 过期原因与未接受结果的区别展示 | 前端定向测试通过 |
| `tiny-platform-ui/src/__tests__/module-pages/ExecutionControlPanel.test.ts` | 15 项控制面测试，含本轮过期展示案例 | 15/15 通过 |

前端命令（工作目录 `tiny-platform-ui`）：

```sh
PATH=/Users/bliu/.nvm/versions/node/v24.14.0/bin:$PATH npm run test:unit -- src/__tests__/module-pages/ExecutionControlPanel.test.ts
```

前端执行时间约 18:00:50，耗时 9.73 秒。后端 19 项（7 + 12）已包含在 `/private/tmp/tiny-authorization-continuation-final-tests.log` 的 90 项最终回归中，18:23:43 构建成功，失败、错误与跳过均为零。对应 Surefire 报告及源码 SHA、时间核对见 [独立测试回执](continuation-test-receipt.json)，不另加到整体通过数中。测试覆盖精确期限临界点、原绑定不匹配、普通拒绝不能分类为永久过期、短租约恢复、远端异常不能伪造过期、内部最终授权异常不被传输异常吞没，以及外层事务拒绝。

独立交叉审查确认上述分类、事务边界和 SQL 比较条件保持安全边界。后端测试使用模拟 JDBC/事务管理器，只证明定向逻辑与回滚顺序，**不能替代真实 MySQL 并发撤权、新旧 attempt/租约竞争或远端退出验收**。

## 真实候选核查

本轮仅读取原本机 `tiny_web`，未修改业务库。证据保留原始采集时间和服务器 UUID：

- [原实例及候选数量](scheduling-expiry-readiness.json)：`/rows/1` 是候选计数；`/rows/2`、`/rows/3` 分别为 916、920。
- [其余候选](scheduling-expiry-other-candidate.json)：`/rows/0` 是 871。

18:02:41 的快照中，共 3 条本地线程已退出、结果未消费的记录；其中仅 1 条任务仍启用，另外 2 条能匹配原持久委托且原固定期限已过。逐条状态如下：

| 实例 / 任务 | 实际状态 | 能否用于新增过期分支真实验收 |
| --- | --- | --- |
| 916 / 860 | GRPC async；实例 `RUNNING`、`execution_active=1`；处理器 `SUCCESS`、`local_exited=1`、`consumed=0`；任务停用；协调 `RETRY`，采集时 678 次 | 不能。当前任务有效性检查先拒绝，尚未进入原委托期限核验 |
| 920 / 864 | SHELL async；其余上述状态相同；任务停用；协调 `RETRY`，采集时 678 次 | 不能。与 916 相同的先行对象拒绝 |
| 871 / 807 | 任务启用，实例 `FAILED`；处理器 `UNKNOWN`；无原租约和原委托；已 `BLOCKED / MISSING_ORIGINAL_EXECUTION_CAPABILITY` | 不能。不存在能够证明固定期限的原能力 |

916、920 的原委托存在且身份对应一致，数据库期限字段已经过期，但这不改变当前拒绝链的先后顺序。不会为制造新分支命中而恢复已停用任务、重排对象检查、补写租约、续期来源或改时钟。871 仅作库存核查，没有被认领为可用测试数据。

因此当前没有可直接复用、且无需改变业务授权或任务状态的真实候选。最终重启后的读取只能检查这些历史记录未被错误消费或释放，不能冒充新增过期分支已在实际任务上命中。16 份历史专用任务继续按既有用户选择停用并保留执行历史。

## 916、920 正式收尾仍缺什么

现有 `HandlerControlService` 的独立终止命令可治理仍在执行的工作，但 `status` / `command` / `confirm` 会拒绝处理器已经 `SUCCESS`、`FAILED`、`CANCELLED` 的记录。其终止确认分支还会将处理器改为 `CANCELLED`、清空 `result_json` 并消费结果。因此不能直接用它收尾“处理器已成功、平台尚未接受”的历史记录，也不能把本地工作线程退出当作远端物理执行已退出。

最小正式处置流程需要同时具备以下契约；本轮未实施此新流程：

1. **独立处置权限。** 使用当前有效、对象范围明确的治理动作。可以评估复用现有独立 TERMINATE 的权限和来源机制，但必须先明确其治理语义是否包含“不接受已记录结果并结束执行占用”；不能仅凭权限名称推定，也不能借原执行权或恢复旧来源取得处置权。
2. **精确处置对象。** 命令绑定当前作用域、实例、任务、attempt、物理执行 epoch、原委托及原主体、不可变输入摘要、远端执行引用、原结果摘要、账本/控制修订号及幂等请求 ID。旧版本和错对象请求拒绝，幂等重试仍重验当前权力及同一请求内容。
3. **可信物理退出证据。** 按执行模式取得与同一执行引用和 epoch 对应的远端终态或正式控制确认。`local_exited=1` 只能证明本地调用线程结束，不能替代 GRPC/SHELL 远端退出；状态不明时仍保留占用，不能通过标记清账。
4. **独立的结果处置回执。** 保留原始 SUCCESS 观察、结果摘要及拒绝接受原因，另记“结果未接受、治理处置完成”。不能覆盖为远端失败、清空原结果、提交原业务结果或推进下游。
5. **原子最终确认。** 在受控事务中再次核验当前独立权限、对象版本、物理证据与不可变输入，以精确比较更新和幂等回执完成审计、执行占用释放及对应旧工作租约失效；任何比较失败全部回滚。原执行委托始终保持失效。

可复用的实现基础是现有独立控制鉴权与有限控制委托、命令 ID/期望版本、原执行输入绑定、远端控制观察协议，以及事务和审计基础设施。缺失的是面向“已完成但未消费结果”的正式命令及状态语义、保留原结果的处置回执、逐模式可信退出证明，以及对应的最终 PEP、界面能力展示和真实并发验收。现有终止 SQL 与 `finalizeTermination` 不能未经改造直接调用。

该流程完成后仍需验收：有权处置、无权/跨范围拒绝、旧修订拒绝、重复请求幂等、原结果不可改写、处置与结果接受/撤权竞争的原子性。现有类型化诊断修复不代替这些标准。
