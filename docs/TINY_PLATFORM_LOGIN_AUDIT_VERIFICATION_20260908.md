# 登录完成审计修复与验证

## 问题与修复范围

标准版浏览器登录已能进入 `/`，登录、跳过绑定提醒、当前用户和菜单请求的 HTTP 日志均已落库，追踪标识与应用日志一致。但跳过绑定提醒分支没有记录最终 `LOGIN` 成功事件，TOTP 绑定表单成功分支也有同类遗漏。

- `totp/skip`：仅在原有策略允许且会话升级成功后记录 `LOCAL / PASSWORD`，不冒充完成 TOTP 校验。
- `totp/bind-form`：绑定及会话升级成功后记录 `LOCAL / MFA`，保留原有 MFA 绑定事件。
- 拒绝跳过、绑定失败、会话升级失败不新增登录成功审计。
- 不修改 MFA 策略、CSRF、租户解析、数据库结构或历史审计。

## 本次自动化验证

```sh
MAVEN_TEST=SecurityControllerRedirectTest,CustomLoginSuccessHandlerTest bash scripts/platform/mvn-platform-boot-gate-sequential.sh
```

22 项测试通过，失败、错误、跳过均为 0；覆盖成功记录、拒绝不记录、绑定失败不记录、升级失败不记录及原有跳转回归。

## 验证边界

已部署镜像 `tiny-platform-app:local-20260908-login-audit-1`，标准扩展版滚动更新完成，应用 2/2、MySQL 1/1。两个实例均通过 `deploy/standard_extend/verify.sh`：GET readiness/liveness=200、POST probe=403、匿名 current-user API=401。

运行实例 JAR 与本次构建文件 SHA-256 一致：`f2b9abe91d2f68f08248663a607e43c49cb0f321327bfbc0449e23b6d145e1fa`。旧 Pod 退出后已重新建立 localhost:9443 转发；port-forward 不是负载均衡入口，本次不声明零中断。

修复后用户自行完成浏览器登录，助手仅只读核对日志与数据库，未自动操作人工管理员认证或调整 MFA。2026-09-08 19:31:05（北京时间）新增一条 `LOGIN / success=1 / LOCAL / PASSWORD`；本次 19:29:54—19:32:00 窗口内成功 LOGIN 数量为 1，无重复记录。

本次 `/auth/login`、`/self/security/totp/skip` 返回 302，`/sys/users/current` 两次返回 200，`/sys/menus/tree` 返回 304。五条关键 HTTP 请求均已落库，traceId/requestId 与应用日志逐条一致，trace_source 均为 micrometer。跳过提醒请求 requestId 为 `0e3ed468faff4be2b147a81c4fb8ae3d`。本次真实验收覆盖跳过可选绑定提醒分支；TOTP 绑定分支为定向测试覆盖，未通过更改人工身份安全配置进行实测。

回滚命令（不回滚数据库）：`sh deploy/standard_extend/deploy.sh local-20260908-standard-extend-1`。
