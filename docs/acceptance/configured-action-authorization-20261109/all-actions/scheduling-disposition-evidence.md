# 调度 916 / 920：正式处置可行性核查

本次仅只读核对代码和已有证据，没有重发任务、重授权限、写业务库或补写终态。结论：**现有 TERMINATE 不能直接安全处置这两份已经观察到 SUCCESS、但未被业务消费的历史结果；仍保留未完成状态。**

## 实际证据与限制

- [最终读回](continuation-closure-readback.json)：916 / 920 仍是 `RUNNING`、`execution_active=1`、handler `SUCCESS`、`local_exited=1`、`consumed=0`；专用任务已经停用。不能把重试诊断修复写成终态处置完成。
- [历史原始读回](../../authorization-product-review-20261105/all-actions/scheduling-final-readback.json) 的 `/2/result/events` 与 `/6/result/events`：916 收到 `grpc-protobuf-loopback` 成功结果及回调；920 收到 `whitelist-process` 成功结果及回调。920 的启动文案虽然称 SSH，实际结果和当前示例实现为本地白名单进程；不能由模式名称推定真实 SSH 控制证明。
- [JobHandlerDemoRuntime](../../../../examples/scheduling-handler/src/main/java/com/tiny/platform/examples/schedulinghandler/JobHandlerDemoRuntime.java) 返回普通 `JobHandler`，不是 `JobControlHandler`；运行状态在进程内 `jobs` 中，丢失后查询返回 `UNKNOWN / DEMO_STATE_MISSING`。SHELL 使用 `ProcessBuilder` 和 `waitFor`；没有持久化、绑定原执行世代的独立退出回执。当前源码不能自行证明历史部署的精确制品版本。
- [TaskExecutionGuard](../../../../tiny-scheduling/tiny-scheduling-jpa/src/main/java/com/tiny/platform/infrastructure/scheduling/service/TaskExecutionGuard.java) 的 `active(false)` 按原租约、attempt、epoch 记录本地工作线程退出；存在未消费 handler 记录时故意保留占用。该字段不等于任意远端业务进程退出。
- [HandlerControlService](../../../../tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/service/HandlerControlService.java) 的 `status` / `command` / `dispatch` / `confirm` 拒绝无控制能力的处理器及已经终态的 handler。现有 TERMINATE 成功路径把 handler 改为 `CANCELLED`、清空结果并消费，然后释放实例占用；不能仅删除前置拒绝来处置原 SUCCESS 账本。
- [控制接口](../../../../tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/controller/HandlerControlController.java) 的 GET 只返回平台本地状态，不远程查询历史退出；POST 需新独立控制命令。生产 [RemoteControlJobHandler](../../../../tiny-scheduling/tiny-scheduling-executors/src/main/java/com/tiny/platform/infrastructure/scheduling/executor/transport/RemoteControlJobHandler.java) 验证完整 `ControlObservation`，不能追溯套用到旧示例处理器。

## 最小正式契约仍缺什么

1. 当前操作人的独立终止权限、精确对象范围和最终提交复核；[SchedulingHandlerControlAuthorization](../../../../tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/delegation/SchedulingHandlerControlAuthorization.java) 可复用来源捕获及阶段重验，但不能从“目录有 TERMINATE 动作”推定当前主体对旧对象已有有效来源。
2. 原实际执行器签发并持久化的退出证明，绑定 instance、attempt、physical epoch、handler、远端执行标识及输入摘要。`local_exited`、收到 SUCCESS、发出取消、旧 worker 消失均不可通用替代。缺失或 UNKNOWN 时继续保留占用。
3. 独立“放弃结果”回执，保留原观察结果，不把放弃伪装成成功接受或远端取消；绑定结果摘要和账本修订。自有事务中执行精确 CAS、审计、幂等、旧回调隔离及匹配世代租约失效，再释放对应占用。现有简单 TERMINATE 结果覆盖路径不满足此项。

若后续复用 TERMINATE 的业务语义，必须显式约定其包含“停止执行并放弃未接受结果”，并逐对象重验现有授权条件；不能恢复原执行委托或启用任务。对于 916 / 920，尚未找到足够的历史退出证明，不得现在制造回执或自动清账。现有成功事件是有价值的历史观察，但本次核查不能把它升级成未曾登记的终止协议。
