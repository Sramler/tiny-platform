# Shell 任务执行边界

当前 Shell 模式通过 `SshJobExchange` 连接远程 SSH 执行介质。调度模块负责连接、传输、状态与结果，不内置业务脚本或数据库操作；脚本由目标介质预部署并受白名单约束。配置与开发介质启动方式见 [`deploy/local-scheduling-ssh/README.md`](../deploy/local-scheduling-ssh/README.md)。

本机 `sudo`/GNU `timeout` 路径及 `tiny.scheduling.shell` 配置已移除。旧 `shellExecutor` 和 `shell:<脚本ID>:<SHA-256>` 标识不再注册；存量任务应迁移到已登记的 SSH handler 后才能执行。不要在页面输入脚本源码、任意路径或命令。
