# tiny-platform 平台标准版

> 当前集群已升级到 [标准版扩展](../standard_extend/README.zh-CN.md)：两个应用实例共用 tiny_web。
> 本目录保留单实例部署、公共镜像构建及访问脚本。不要直接运行本目录 deploy.sh，除非明确要退回单实例；扩展发布使用 standard_extend/deploy.sh。

## 当前默认运行方式

平台标准版采用 All-in-One 单节点部署，UI 与后端同一个 JAR，MySQL 独立持久化。按用户要求恢复集群后台执行；本地环境不变。标准版使用集群 `tiny_web` 和原受限账号 `tiny_clone`，不再启用 `clone-paused`；Spring 定时回调、Camunda JobExecutor 和 Quartz 按正常配置启动。两套数据库独立，但复制的任务若调用同一外部服务，仍可能产生重复外部操作。

部署命令：`sh deploy/standard/deploy.sh local-20260908-static-root-1 standard`。standard 是脚本默认模式；clone 仅保留为显式暂停后台的诊断模式，fresh 是原空库环境。下文 clone 部署记录属于历史阶段，不是当前默认指令。这里“标准版”是部署方案名称，不代表多节点高可用或完整生产验收；部署目录已改为 deploy/standard；内部构建及运行 profile 保留 all-in-one，以兼容现有镜像。

## 前端资源目录简化（2026-09-08）

前端资源直接打入 `BOOT-INF/classes/static/`，下含 `index.html`、`assets/`、`favicon.ico`、`preboot.js`，不再包含 `static/dist/`。Maven targetPath、嵌入式资源读取、FrontendProperties 默认值和 prod 的 GET 页面转发统一使用新路径。浏览器业务路由不变，登录 POST 仍采用重定向，不放宽静态文件写请求或业务 API 权限。旧编译目录可从 `/tmp/tiny-static-layout.5Z1Cpu/dist` 恢复；旧镜像保持不动。

当前部署镜像为 `local-20260908-static-root-1`（clone 模式）。JAR 检查确认不存在旧 static/dist，定向测试和实际启动通过；后续部署使用 `sh deploy/standard/deploy.sh local-20260908-static-root-1 clone`。

## 编号 UI 生产包修复（2026-09-08）

编号页面在开发环境消费 Vue 源码，宿主自动导入插件能解析 Antd；生产消费预编译模块，不能依赖宿主再次处理 SFC。现已在编号页面显式按需导入使用的 Antd 组件，不注册整包 Antd。编号模块 `build` 加入 `verify-built-page.mjs`，直接渲染发布 JS 与真实 Antd，检查卡片/表格、未解析组件和关闭抽屉泄漏，避免只用开发源码或 stub 验收。

构建顺序必须为：编号模块 build → 主前端 build → Maven all-in-one 打包 → 应用镜像。只重建 Maven 不会更新预编译 UI。编号模块 5 项测试、类型检查、生产包渲染验证及主前端类型检查/构建通过，后端定向测试打包通过。修复镜像版本为 `local-20260908-numbering-ui-1`，继续使用 clone 模式。

该版本已部署成功。Chrome 刷新后重新登录，真实登录已正确重定向至 TOTP 绑定页（保留编号页面 return path），未出现此前 POST forward 403。浏览器视觉验收因需要用户完成 MFA 而暂停，未代为绑定或跳过；编号组件渲染结论来自发布 JS 的真实 Antd 渲染测试，不能表述为已完成登录后浏览器验收。

## 登录 POST 转发修复（2026-09-08）

当前镜像：`tiny-platform-app:local-20260908-login-fix-1`，使用 clone 模式部署。登录成功处理器不再将 POST forward 到 `/dist/index.html`：TOTP 绑定/验证跳转到逻辑页面并携带安全处理后的 redirect 参数，普通成功登录同样重定向。GET 页面控制器的静态 forward 配置保留，开发环境 Vite 导航保留。不扩大 API 白名单、不关闭 CSRF/MFA、不更改账号密码。

认证链路 Tier1 门禁通过；串行构建通过，登录成功处理器 10 项测试通过，覆盖生产绑定/验证/普通成功均重定向、不 forward、不增加 TOTP 因子。真实应用启动成功；真实用户密码及 MFA 浏览器完整流程仍需验收，不能以页面返回 200 替代。再次部署该版本使用 `sh deploy/standard/deploy.sh local-20260908-login-fix-1 clone`。

## 本地数据克隆进度（2026-09-08）

宿主 `tiny_web` 的完整一致性备份已导入集群独立 `tiny_web`，宿主源库与集群原 `tiny_platform` 均未覆盖。备份为 `.local/backups/tiny_web-source-20260908143958.sql`（约 6.3 GB，含敏感数据，禁止提交或分享）。导入成功，核对为 146 张表、340 条迁移记录、1 个 platform_admin、3 个例程、2 个审计触发器、3 个流程实例。保留全部演示数据；尚未执行逐表行数/业务内容比对。源库定义者 root@127.0.0.1 映射为集群已有 root@localhost，未给应用 root 权限。克隆数据来自该备份时点，后续宿主写入不会自动同步。

经用户明确批准，已完成框架表名大小写规范化，并创建 `tiny_clone@10.244.0.0/255.255.0.0`：仅有 tiny_web 的 SELECT/INSERT/UPDATE/DELETE，无 DDL/SUPER/GRANT OPTION。来源按实际 Calico IPPool 10.244.0.0/16 限制（节点声明的 podCIDR 与实际分配不同，不能只依据该字段）。凭据仅存受限 `.local/clone-auth` 和 Kubernetes Secret `tiny-clone-auth`；未扩大原 tiny@% 权限。实际数据库连接已验证为 tiny_clone、来自 10.244.113.29、访问 tiny_web。应用使用复制的业务用户与原密码凭据，未重置 platform_admin 密码；该账号存在且启用。

镜像 `tiny-platform-app:local-20260908-clone-1` 已构建归档，4 项定向测试通过，并已切换运行，真实 SpringLiquibase/应用启动成功。`clone-paused` profile 禁用 Spring @Scheduled 回调、Camunda JobExecutor 和 Quartz 自动启动，并拒绝启用后两者的覆盖配置；这是后台暂停模式，不是只读 API 模式，手工触发业务操作仍可能执行。运行日志确认 Quartz NOT STARTED，未启动 Camunda JobExecutor；Worker 构造器的“启动”日志仅表示 Bean 创建，不代表定时轮询恢复。尚未做真实密码/MFA 登录及业务端到端验收。

`clone-local-db.sh` 拒绝覆盖已有克隆库；`normalize-clone-tables.sh` 只处理独立克隆库的 ACT/Liquibase 表名，不授予权限。`prepare-clone-account.sh` 为已授权的一次性账号准备，拒绝覆盖已有账号。后续部署须用 `sh deploy/standard/deploy.sh local-20260908-clone-1 clone`，保留最后的 clone 参数。回退旧空环境可用 `sh deploy/standard/deploy.sh local-20260908-1 fresh`（不删除克隆数据）；两种模式的数据不自动同步。Pod 重建后需重启 `access.sh` 的失效转发。集群 MySQL 数据卷导入后约使用 13 GB / 20 GB，包含导入产生的日志；未擅自清理日志或数据。

面向 Apple container 的 tiny-aio 单节点开发环境：UI 构建产物打入 `tiny-platform-boot` 可执行 JAR，只运行一个 Java 应用容器，无 Nginx、独立 UI 镜像或前端运行进程；MySQL 独立 StatefulSet/PVC，不混入应用镜像。不是多节点生产发布。

Spring Boot 直接终止 TLS 并提供同源 UI/API。为满足现有 prod 安全校验，采用 `server.request.header.forwarded.strategy=web-server` 转发头处理，但 internal-proxies 和 trusted-proxies 均设为 `(?!)`（不匹配任何地址），直接访问时不信任客户端转发头。浏览器不使用 Bearer，不增加 `/api` 前缀。后端 `prod` profile、JDBC Session、Secure Cookie、原有密码/TOTP 账号锁定保留；没有额外网关 IP 限流，不能宣称等价于 `deploy/bff` 生产边界。

`all-in-one` profile 只公开打包静态文件和已知页面的 GET/HEAD 文档导航；JSON、写请求和未知 API 路径保留原安全链，禁止全局 404 回退 index。前端页面本身不是权限边界，业务 API 的登录、MFA、权限和租户隔离不变。

## 构建与部署

使用现有 Java 21、Maven、Node/npm、Apple container、kubectl、OpenSSL；不增加 Helm、Vagrant 或宿主后台服务。先审查当前工作区改动；本地候选制品不能替代发布门禁。

```sh
# 仓库根目录；构建跳过测试不代表测试通过
npm --prefix tiny-platform-ui run type-check
npm --prefix tiny-platform-ui run build-only -- --outDir ../output/tiny-aio-ui
mvn -B -pl tiny-platform-boot clean
mvn -B -pl tiny-platform-boot -am -Pall-in-one -DskipTests package
sh deploy/standard/prepare.sh
sh deploy/standard/build.sh local-20260908-1
sh deploy/standard/deploy.sh local-20260908-1
sh deploy/standard/access.sh
```

浏览器入口为 `https://localhost:9443`，登录页面为 `/login`；`/auth/login` 是表单 POST 处理端点，All-in-One 仅为误用的 GET/HEAD 请求兼容跳转到 `/login`，不会放宽登录或 CSRF 校验。`access.sh` 只监听宿主回环，终端退出则转发停止。证书为本次环境生成的 90 天自签名证书，浏览器信任需显式配置；不会自动修改系统信任库。命令行验证用 `curl --cacert deploy/standard/.local/tls/tls.crt https://localhost:9443/login`，不要关闭 TLS 校验。

`prepare.sh` 不覆盖已有私钥，`.local` 被 Git 忽略且使用受限权限；其 kubeconfig 有管理员权限，不得分享。镜像不得包含该目录的密钥或 kubeconfig：构建上下文仅限 `.local/app`。`all-in-one` Maven profile 排除内置签名密钥与开发/测试 profile；数据库密码必须注入，不再提供硬编码回退。`all-in-one` Maven profile 仅打包 index、assets、favicon 和 preboot.js，不打包 public/user.json 等调试文件。

应用数据库只访问集群中已有的 `tiny_platform` 库，使用 `mysql-auth/app-password`，不读取宿主个人数据库。首次启动由真实 Liquibase 执行迁移；成功启动不等于登录、租户隔离和全部业务已验收。不要在未核对种子账号与安全状态前对外开放。

镜像归档在 `sourceCode/tiny-aio-media/tiny-platform-版本/`，版本目录存在时拒绝覆盖。回滚可重新应用旧版本 Deployment，但不能回滚数据库 schema；迁移前数据库备份与兼容性审查另行执行，禁止以删库作为回滚。

## 验证状态

2026-09-08：后端/UI 合并打包、UI 类型检查、UI 生产构建、嵌入式 UI 路由定向测试和 Web Session-only 静态门禁通过。单 Java 镜像 `tiny-platform-app:local-20260908-1` 已导入集群并归档。默认宿主 dev-stack 门禁因未注入宿主 DB_PASSWORD 返回环境缺口（exit 2）；本任务不使用宿主库。

经明确批准执行 `migrate-once.sh`，Liquibase 迁移已成功完成（包括 243 的两个审计触发器及 244～246）。迁移前备份位于 `.local/backups/before-243-20260908142236.sql`；备份包含业务数据，应限制访问，不得提交。命令行 Liquibase 的资源搜索路径已补齐 numbering JDBC 模块，未修改既有 changeset 或手工标记迁移成功。

迁移账号 `tiny_migrate_243@127.0.0.1` 已撤销全部高权限并锁定，仅保留审计表的 TRIGGER 权限，作为两个触发器的 DEFINER；不可直接删除该账号，否则触发器执行可能失败。普通应用账号 `tiny` 未获得 SUPER，`log_bin_trust_function_creators` 仍为 0。临时密码文件已删除。使用普通账号在事务内验证 UPDATE 和 DELETE 均返回 `regulatory audit is immutable`，回滚后测试残留为 0。脚本拒绝复用已有迁移账号，不得通过直接解锁重复运行。

Camunda 初始缺表问题已在用户批准后处理：运行 `init-camunda-once.sh`，使用当前制品中的 `7.24.0-tiny-sb4-jackson3-01` 引擎和普通数据库账号创建 43 张引擎表。初始化前备份为 `.local/backups/before-camunda-20260908142739.sql`。临时启用 schema-update=true、禁用 JobExecutor；不使用 create-drop，不提升数据库权限。脚本退出后恢复暂停状态并移除这两个临时参数。初始化启动曾因原有 prod 转发头校验失败，因此脚本返回非零；数据库表已创建，随后修正部署的代理信任配置并完成正常启动验证，不能将该次初始化脚本报告为全绿。

正常部署保持源码中的 schema-update=false，JobExecutor 已启动；真实 SpringLiquibase/应用启动成功，应用与 MySQL 均为 1/1。已启动宿主回环 HTTPS 转发：登录页返回 200，未认证的 `/sys/users/current` 返回 401。自签名证书未加入系统信任库。真实账号登录、MFA、租户隔离和工作流业务操作尚未验收，不能把基础 HTTP 验证等同于完整业务可用。

`init-camunda-once.sh` 只用于明确批准的初始化，要求应用先暂停；不要作为每次部署步骤运行。它的建表开关允许引擎更新已有表，并非数据库事务回滚机制，操作失败必须先检查表状态，禁止盲目重试或删库。
