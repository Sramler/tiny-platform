# 任务路由（当前实现）

任务新建/编辑的「高级配置」支持 FIRST、LAST、ROUND、RANDOM、CONSISTENT_HASH、LEAST_FREQUENTLY_USED、LEAST_RECENTLY_USED、FAILOVER、BUSYOVER。默认 FIRST；已有任务通过迁移 259 补齐。执行实例保存入队时的策略快照，后续修改不影响已入队实例。

## 执行边界

- 本平台是共享数据库的 Worker 拉取模型，不是 XXL-JOB 的 HTTP 推送模型。每个 Worker 每 5 秒登记心跳和本地处理器能力；默认 20 秒未更新则不参与路由（配置 `scheduling.worker.route-heartbeat-timeout-sec`，最小 10 秒）。优雅关闭注销节点。
- 使用 `scheduling.worker.name` 配置节点排序名，建议每个节点唯一。最终排序按名称、运行期 Worker ID。仅具有目标处理器和执行作用域权限的在线节点入选；Shell 沿用脚本的租户/平台白名单。
- 任务行锁内完成路由判断、实例抢占及派发计数更新。ROUND 按任务派发累计次数取模；LFU/LRU 按该任务在节点上的派发记录选择，不是全机 CPU 使用率。
- RANDOM 根据任务和派发序号计算伪随机选择，确保多个拉取节点对同一次派发取得相同选择，避免轮询频率影响概率。
- CONSISTENT_HASH 使用 SHA-256 和每节点 160 个虚拟节点。节点运行期 ID 参与哈希，进程重启会改变环；不保证重启后仍落在原服务器。
- FAILOVER 从具有有效心跳的候选节点中选择第一个。它不是远程 RPC 即时探测，也不保证宕机后立即切换；正在执行实例的恢复仍由已有租约恢复机制负责。
- BUSYOVER 跳过正在执行/预留同一任务的节点；全部忙碌时保留待调度。不绕过任务级 SINGLETON 限制；需要不同节点并行时应配置 PARALLEL。
- 没有合适节点时实例保持待调度，不在其他租户的脚本执行器上降级执行。
- 执行记录的 `routedWorkerId` 显示最近一次成功抢占的节点，不代表每次重试的完整节点轨迹。

## 尚未实现

SHARDING_BROADCAST（分片广播）不在可选项中。它需要分片实例、分片参数传递、汇总状态及重试/取消语义，不能按单节点路由实现或简单循环调用处理器冒充支持。

## 验证

算法测试：`TaskRouteSelectorTest`；任务表单测试：`SchedulingTask.test.ts`。真实双节点脚本：`node scripts/verify-task-routing.mjs <真实登录状态文件>`，要求本地 MySQL、两个具有 delayTaskExecutor 的在线 Worker 和数据库清理凭据。脚本只删除自行创建的数据；失败时不删除仍在执行的任务。

2026-09-10 本地验收：后端定向回归通过，任务表单 14 项通过；259/260 经真实 SpringLiquibase 启动成功。首次双节点测试发现既有锁字段与新表 collation 不一致，追加迁移 260 修复。修复后九种策略均通过双 Worker 验收，包括 ROUND/LFU/LRU 的 A→B→A、HASH 固定选址及 BUSYOVER 同任务重叠执行转移。故障转移此次验证了在线候选选择；强制宕机、心跳失效窗口及在途实例恢复尚未做故障注入验收。
