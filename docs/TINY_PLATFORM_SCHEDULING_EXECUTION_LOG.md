# 任务日志（2026-09-13）

## 入口与边界

- 平台调度管理新增“任务日志”页签：`/platform/scheduling/task?panel=logs`。
- 任务列表“执行记录”携带 taskId 跳转；租户入口 `/scheduling/log`。
- 任务日志记录执行事实，审计日志记录配置操作，两者不替代。
- “任务链运行历史”负责 Run 的整体状态、版本和节点控制；节点“查看日志”跳转统一任务日志并携带 instanceId/attempt，直接打开相应尝试。移除原独立文本日志弹窗，不改变历史数据或执行语义。
- 数据来自现有 instance/history 和新增 `scheduling_execution_log`，不读取任意服务器文件。
- GET `/scheduling/execution-log` 支持任务、任务链、模式、状态、Worker、来源和入队时间筛选，最多每页 100 条。
- GET `/scheduling/execution-log/{instanceId}?attempt=1&after=0` 按尝试与递增游标读取，每批 200 条。详情沿用控制面读取权限、运行态租户边界和 scheduling 数据范围；平台域 NULL 不代表所有租户。

## 状态与内容

路由到 Worker 只记为 ROUTED；当前尝试已有开始历史才显示 DISPATCHED，不代表业务成功。业务结果独立显示 SUCCESS/FAILED 等实例状态。

过程事件包括执行开始、Handler 提交/受理/结果、回调、轮询状态变化、失败重试和完成。异步受理不当作成功。重试详情可分别查询每次尝试的结果和输出。

BEAN 可调用 `JobExecutionLog.info("业务步骤完成")`；通用 JobHandler 使用 `invocation.log("业务步骤完成")`，后者捕获提交时的实例及尝试上下文，可供异步业务持有。不要输出密码、令牌、个人敏感信息或完整请求体；内置脱敏是纵深防御，不是业务敏感数据识别器。

Shell 的合并 stdout/stderr 按行接入同一通道，沿用执行器输出/超时限制。HTTP/gRPC 记录通用执行生命周期与显式业务输出，不自动抓取远端任意日志。日志上下文固定实例和尝试，避免旧异步输出误归入新重试。

每条内容经过敏感键脱敏和既有日志响应截断；存储按每次尝试计数限制写入，OUTPUT 900 条、生命周期保留至 1000 条。该计数限流不是并发写入下的严格配额。当前不自动按保留天数删除日志；生产规模的归档/保留期治理另行实施。

前端支持增量读取、自动刷新、下载已加载日志；下载不代表尚未加载的全部日志。历史执行只展示已有结果，不回填不存在的过程事件；无法确定的历史触发来源显示 UNKNOWN。

## 验证记录

- 真实 SpringLiquibase 启动执行 273：日志表、实例触发来源和查询索引、读取 API 权限载体。
- Maven reactor install 通过；HandlerExecutionRealIntegrationTest、ShellTaskExecutorTest、TaskExecutorServiceExecutionContextTest 共 19 项通过，包含真实 MySQL 回滚验证日志租户/尝试/游标隔离及脱敏。
- ExecutionLog 与 SchedulingTask 前端定向测试共 19 项通过。
- `scripts/verify-job-handler-demo.mjs` 真实 Session + 页面创建/触发 + 新日志 API + 数据库验证：四模式同步/异步及失败重试/恢复，共 10 条链路通过。本轮自有临时任务及关联执行日志已清理，保留的用户示例未删除。
- Playwright 实际打开日志页并切换历史实例 1058 的第 2 / 第 1 次尝试，接口均返回 200。
- 完整前端类型检查仍有既存 Task.vue SelectValue 和 Sider.vue url 类型错误；本次 ExecutionLog 没有类型错误。不能以本次定向验收代替全仓类型检查通过。
- 尚未补齐受限租户角色的真实浏览器端到端矩阵；现有真实库测试覆盖日志存储隔离，不应外推为所有授权组合已验收。

复验：在注入真实本地数据库和 Session 登录态后，运行 `node scripts/verify-job-handler-demo.mjs tiny-platform-ui/e2e/.auth/platform-admin-user.json`。该脚本只删除本轮创建的确切任务关联数据。
