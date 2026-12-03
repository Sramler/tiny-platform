# GitHub Actions 验证与真实链路排障

## 选择门禁

- [前端授权](../.github/workflows/verify-webapp-auth.yml)覆盖模块检查、类型检查、单测和 mock 浏览器用例。
- [后端授权矩阵](../.github/workflows/verify-auth-backend.yml)覆盖认证、角色解析、OAuth 客户端与运行时边界。
- [MySQL 空库安装](../.github/workflows/verify-migration-smoke-mysql.yml)使用 `fresh-install` 验证首次启动、重启和初始授权状态。[调度示例](../.github/workflows/verify-scheduling-demo.yml)在空库安装后加载隔离夹具。
- [授权历史一致性](../.github/workflows/verify-auth-db-residuals.yml)使用原主 changelog 重放至 `461` 后的 CI 检查点，再运行只读断言。此结果覆盖该检查点。
  - 本地使用隔离 MySQL 26.10.0 和编号模块的历史夹具，从 `461` 检查点继续执行原主 changelog。`462–590` 已执行，`591` 遇到 `143` 留下的 `platform:user:view`、`platform:user:list` 及平台管理员种子绑定。
  - 实验中仅在隔离夹具内停用这两条权限并移除对应的无 PBAC 来源种子绑定后，`591–593` 执行成功。`594` 随后拒绝了仍启用的 `system:user:list`。
  - 复核 `593` 后的隔离夹具发现，租户旧权限仍被 `/system/user` 菜单、`GET /sys/users/{id}` 和 `user-view-authority`、`system-user-list-authority` 两个按钮引用。平台旧权限仍被平台作用域的 `/system/user` 菜单要求及一条 `ROLE_PLATFORM_ADMIN` 绑定引用。该绑定无 PBAC 来源和授权条件。
  - [594 的历史验收](acceptance/crud-read-action-split-20261122/README.md#2026-11-23-租户用户列表与详情标识-594)使用的是两条已停用且无权限 ID 引用的旧定义。当前夹具中的列表、详情和平台菜单要求需要分别核对。完整升级仍需与目标部署相符的隔离基线，并在 MySQL 8.4 上验收。
- [Web 真实链路](../.github/workflows/verify-webapp-real-e2e.yml)、[调度真实链路](../.github/workflows/verify-scheduling-real-e2e.yml)和[调度跨租户链路](../.github/workflows/verify-scheduling-real-e2e-cross-tenant.yml)通过手动或定时触发。各工作流文件定义自己的服务、凭据和前置数据。
- [BFF 与共享 Session](../.github/workflows/verify-bff-production-baseline.yml)包含独立的代理契约及 MySQL/JDBC、Redis Session 集群用例。

## 核对运行与排障

在 GitHub Actions 中先核对目标提交、触发事件和实际执行的 job。路径过滤后的推送结果只覆盖该提交已触发的工作流。定时和手动真实链路的证据应另外核对对应提交。

1. 检查 runner 的 MySQL、凭据和测试身份前置是否满足，核对工作流选择的 Liquibase 入口。
2. 区分依赖解析、SpringLiquibase 和应用 readiness。后端使用 `tiny-platform-boot`，Maven 从仓库根目录构建。依赖准备完成后再判断应用启动超时。
3. 后端使用 `/csrf` 核对 readiness。前端由 Vite 提供页面并把 API 转发给后端。浏览器断言失败时，结合前后端日志和 Playwright 产物核对实际请求及跳转。
4. 对失败重跑核对触发原因和目标 SHA。连续失败时，使用最早出现的迁移、服务启动或浏览器错误定位。

```sh
gh run list --branch sb4 --commit <sha>
gh run view <run-id> --log-failed
```

本地入口、凭据管理及隔离数据库约束见[测试手册](TINY_PLATFORM_TESTING_PLAYBOOK.md)。历史接入和故障演进见[旧工作流排障记录](history/implementation/GITHUB_ACTIONS_REAL_E2E_GUIDE.md)。
