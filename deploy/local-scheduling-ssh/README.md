# IDEA 本地 SSH 脚本执行底座

本目录提供一个**开发环境单一镜像** `tiny-scheduling-ssh:local-dev-1`，不依赖 `examples`，
也不包含具体的卸载、对账或数据库业务脚本。镜像提供受限 SSH、POSIX `sh`、Perl、
Perl DBI/MySQL/Pg 驱动，以及 MariaDB、PostgreSQL、Redis 命令行客户端。
Oracle Instant Client/DBD::Oracle **未内置、未验证**；需要 Oracle 的场景必须先完成
相应软件授权、架构匹配和受控驱动注入，不能将其当作已支持的运行模式。

## 构建与启动

在项目根目录执行：

```sh
container system start
container build -t tiny-scheduling-ssh:local-dev-1 \
  -f deploy/local-scheduling-ssh/Containerfile deploy/local-scheduling-ssh
sh deploy/local-scheduling-ssh/ssh-medium.sh start
sh deploy/local-scheduling-ssh/ssh-medium.sh status
sh deploy/local-scheduling-ssh/ssh-medium.sh stop
```

`ssh-medium.sh` 为纯 POSIX `sh` 脚本。它启动独立 Linux 容器（不是 Kubernetes Pod），
只绑定本机 `127.0.0.1:12224`，生成临时 SSH 密钥并校验主机指纹。
再次执行同一配置的 `start` 会复用健康容器；配置变化或状态异常时必须先 `stop`。
`stop` 仅清理本脚本创建的容器与临时密钥，不停止 Apple container 系统。

连接资料保存在 `/private/tmp/tiny-scheduling-ssh-medium/connection.properties`（0600），
提供主机、端口、`scheduler` 用户、私钥路径及固定指纹。私钥不得放进任务参数或仓库。
核心 `SshJobExchange` 负责传输；镜像不注册 Java `JobHandler`。
远程 Shell 任务只经由 `SshJobExchange` 连接此介质；本机 `sudo`/`timeout` 执行器已移除。

## 业务脚本的只读接入

用 `--scripts-dir /绝对路径/脚本目录` 挂载预部署脚本，或设置
`TINY_SCHEDULING_SSH_SCRIPTS_DIR`。目录未指定时 SSH 仍可启动，但无业务脚本可执行。
远端命令仅允许 `tiny-job-<name>`，例如 `tiny-job-export_orders`；
镜像的 SSH `ForceCommand` 将它映射到只读目录中的 `export_orders.sh` 或
`export_orders.pl`。名称只能包含 ASCII 字母、数字、下划线和连字符，
不接受路径、参数或由任务输入拼接的任意命令。脚本从 stdin 读取平台 JSON 请求，
向 stdout 输出符合调度协议的 JSON 响应；具体数据库连接、参数校验、幂等和检查点
由受控业务脚本实现。数据库凭证由部署时注入，不写在镜像或任务参数中。

例如：

```sh
sh deploy/local-scheduling-ssh/ssh-medium.sh start \
  --scripts-dir /absolute/path/to/approved-jobs
```

## IDEA Before Launch

在 `TinyPlatformBootApplication` 的 Before Launch 中添加 **Run External tool**，
而不是 Add Tunnel for Debug。用于任务链 801 的开发验收工具设置：

```text
Program:   /bin/sh
Arguments: /Users/bliu/code/tiny-platform/deploy/local-scheduling-ssh/idea-before-launch.sh
Directory: /Users/bliu/code/tiny-platform
```

镜像构建成功后再绑定启动链。前置脚本固定挂载 `verification-jobs`，并真实执行
`tiny-job-verify-transport` 核对 SSH 指纹、白名单脚本和 JSON 回执；不通过即拒绝启动应用。
重复启动复用相同介质；仅首次发现同一镜像的旧介质完全没有脚本挂载时自动替换。
其他镜像或脚本挂载不一致时拒绝替换，以免 IDEA 重启中断正在运行的任务。
IDEA 停止 Java 应用不会自动停止介质，可单独运行 `stop`。
验证任务链 801 时，IDEA 的 Spring Boot 配置还需将 **Active profiles** 设为 `dev`；
仅添加 Before Launch 不会启用调度模块的 SSH 目标白名单。

## 平台任务链端到端验证（显式启用）

`verification-jobs/verify-transport.sh` 是只返回诊断 JSON 的白名单脚本，不连接数据库、
不卸载业务数据。仅在本地开发环境使用：

```sh
sh deploy/local-scheduling-ssh/ssh-medium.sh stop
sh deploy/local-scheduling-ssh/ssh-medium.sh start \
  --scripts-dir /Users/bliu/code/tiny-platform/deploy/local-scheduling-ssh/verification-jobs
```

若正在运行的 IDEA 仍缓存旧的无参数 `ssh-medium.sh start`，该命令现在会转入
`idea-before-launch.sh` 执行完整预检；重启 IDEA 后使用上面的直接配置。
仅检查容器/端口存活不能保证白名单脚本可执行。
应用启用 `dev` profile 后，调度模块按 `application-dev.yaml` 的部署白名单注册通用
`shell:localSshVerification` 目标。它通过 `SshJobExchange` 在每次执行时读取本地
0600 的 `connection.properties`；介质未启动不会阻止 Worker 注册，但该次执行会以
`SSH_PRE_SUBMIT_FAILED` 失败。连接目标、认证和远端命令均不能由任务参数覆盖。
生产环境默认不注册此开发目标；其他 SSH 目标应通过
`tiny.scheduling.ssh.targets.<id>` 的部署配置显式声明命令、运行域和参数白名单。

`seed-platform-verification.sql` **仅在本地开发库、且只执行一次**，创建手动触发的
平台任务和 `开始 → SSH 传输链路验收 → 结束` 任务链；脚本不触发运行。创建后在
「平台调度管理 → 任务链管理」手动执行一次，通过任务日志核对
`shell:localSshVerification`、Worker 和返回值
`{"transport":"SSH","verification":"ROUND_TRIP"}`。不要通过改写运行表模拟成功。
