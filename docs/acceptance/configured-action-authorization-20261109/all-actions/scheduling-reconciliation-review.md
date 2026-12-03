# 调度结果协调的当前缺口与安全收尾边界

本记录为 2026-11-09 的只读交叉检查，未修改生产代码、任务、委托、授权或执行账本。类型化过期处理只是候选修复，尚未实施，也不能据此宣称四模式调度已经完整验收。

## 已观察状态

以 [当前只读快照](scheduling-pending-current-read.json) 为准：

| 实例 | 对应任务 | 当前实例状态 | 处理器结果与协调状态 |
| --- | --- | --- | --- |
| 916 | 860 | RUNNING，execution_active=1 | GRPC async；handler SUCCESS、local_exited=1、consumed=0、RETRY，快照时重试 648 次 |
| 920 | 864 | RUNNING，execution_active=1 | SHELL async；handler SUCCESS、local_exited=1、consumed=0、RETRY，快照时重试 648 次 |
| 924 | 860 | CANCELLED，execution_active=0 | 2026-11-07 已以 DISPATCH_TARGET_UNAVAILABLE 终止；不能再按旧记录描述为当前 PENDING |

16 份专用测试任务均已停用，自动调度也为关闭。历史 `scheduling-final-readback.json` 中 8 个实例只有 6 个 SUCCESS、2 个 RUNNING；保留原文件不改写。处理器执行成功、平台结果接受成功、授权边界验收成功是三个不同事实，不能相互代替。

## 当前两条 RUNNING 并不能直接归因为委托过期

当前恢复链是：

1. `HandlerExecutionService.recoverExecutionLease` 读取原账本租约；短租约过期或 Worker 变化时调用 `SchedulingInstanceAuthorization.claim`。
2. `claim` 先调用 `current(instance)`，其 `bindings` 先进入 `SchedulingInstanceResourceResolver.current`。
3. `SchedulingInstanceResourceResolver.current` 对已停用或缺失的任务抛出 `AccessDeniedException("Native execution task disabled or missing")`。
4. 只有上述当前对象检查通过，才会继续 `SchedulingDelegatedExecution.claim` → `DelegationAuthority.revalidate` → `JdbcDelegationAuthority.requireAlive`。

因此，本轮任务已停用的状态及主验收观察的 `AccessDeniedException` 与对象检查先行阻断相符。不能将当前 916/920 的直接异常写成 `Delegation expired`；当前只读快照也不包含委托期限证明。本记录未保存完整运行栈，不能替代针对异常的运行日志证据。

代码依据：

- `tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/service/HandlerExecutionService.java`：`reconcile`、`recoverExecutionLease`、`consume`。
- `tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/delegation/SchedulingInstanceAuthorization.java`：`bindings`、`current`、`claim`。
- `tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/delegation/SchedulingInstanceResourceResolver.java`：`current` 的任务有效性检查。
- `tiny-identity-access-jpa/src/main/java/com/tiny/platform/identityaccess/infrastructure/jpa/pbac/JdbcDelegationAuthority.java`：`requireAlive`。

## 可以独立修复的重试分类

现有协调器仅将缺少原执行能力判为 `BLOCKED`；所有其他 `RuntimeException` 都进入 `RETRY`。原委托已过有效期时，`requireAlive` 抛普通 `IllegalStateException`，在确实走到此处的场景中，已经不可恢复的原始期限也会反复重试。

最小方案是由委托领域接口提供带原 `delegationId` 的类型化过期结果，仅由持有原持久证据的适配器在期限判定处产生。协调器可将该明确结果记录为 `BLOCKED / ORIGINAL_DELEGATION_EXPIRED`，停止无意义重试。必须满足：

- 只适用于原 `expiresAt`、交互认证截止时间或明确同意截止时间，不能把可续的十秒 Worker 租约等同于原委托失效。
- 保留当前对象、原绑定、凭据、来源及最终鉴权顺序；不为了取得过期原因而跳过任务有效性检查、重排安全校验或跨模块直查委托表。
- 事务失败后仅更新协调诊断。以实例、attempt、执行 epoch、协调修订和原 delegationId 做比较更新，不能用旧失败覆盖新执行。
- 现有 SQL 的 `authorization_lease IS NULL` 仅适合“缺少能力”分支；过期分支必须检查对应的非空原委托，不能直接复用。
- 不修改 `phase`、`consumed`、`execution_active`、租约、结果内容或业务实例终态；不续期、不重新派发、不唤醒下游。
- 临时数据库故障、远端查询失败、普通 `AccessDeniedException` 不得通过字符串匹配或统一捕获直接判为永久过期。

该方案只修复可证明的过期重试分类。它不会自动解决当前“任务已停用先行拒绝”的两条实例，更不等于业务终态收尾。

## 现有协议为何不能直接完成收尾

`consume` 会调用 `TaskWorkerService.completeHandler`；成功分支会写任务成功状态并可能推进下游，提交前还会执行 `FINAL_COMMIT`。原执行授权失效时不能因为处理器结果为 SUCCESS 就绕过此检查。

现有独立 TERMINATE 来源能够取消执行，而不复活原执行来源；但 `HandlerControlService.status`、`command` 和 `confirm` 对处理器已为 SUCCESS/FAILED/CANCELLED 的账本分别显示“执行已结束”、拒绝命令或将控制标记 REJECTED。因此不能把当前两条“处理器已完成、平台尚未接受”的结果冒充正在运行的远端任务，通过现有终止接口强行收尾。

完整产品收尾仍缺少正式的“结果已记录但不再允许接受”的处置协议。至少需要明确：

1. 使用哪一个独立、当前有效的治理业务动作，允许谁对哪些实例处置；不从原执行权限推导，也不复活旧来源。
2. 命令绑定实例、作用域、attempt、执行 epoch、输入摘要、原结果和账本修订；重复请求幂等，变更后拒绝旧请求。
3. 保留可信原始 SUCCESS 观察和原授权失效原因，明确表达“平台未接受该结果”；不得伪造成功、删除历史或倒写为远端失败。
4. 证明同一执行已物理退出且没有未知远端执行，才允许释放执行占用；`local_exited` 单独不能被解释为所有远端执行都已终止。
5. 处置不得提交原业务结果、重新执行任务或触发下游；若设计允许接收既有结果，应另有明确授权和业务幂等证明。
6. 当前鉴权、事务、并发对账、审计回执及界面可见状态必须一起落地，并补真实拒绝与回滚验收。

目前这些约束尚未形成可调用的正式处置命令。本轮可以准确报告与停止已证明无效的重试，但不能把诊断性 BLOCKED 等同于成功、取消完成或整个调度授权闭环完成。
