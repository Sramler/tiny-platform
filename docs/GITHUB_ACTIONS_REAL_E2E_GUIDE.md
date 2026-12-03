# GitHub Actions 验证与真实链路排障

## 选择门禁

- [前端授权](../.github/workflows/verify-webapp-auth.yml)覆盖模块检查、类型检查、单测和 mock 浏览器用例。
- [后端授权矩阵](../.github/workflows/verify-auth-backend.yml)覆盖认证、角色解析、OAuth 客户端与运行时边界。
- [MySQL 空库安装](../.github/workflows/verify-migration-smoke-mysql.yml)使用 `fresh-install` 验证首次启动、重启和初始授权状态。[调度示例](../.github/workflows/verify-scheduling-demo.yml)在空库安装后加载隔离夹具。
- [授权历史一致性](../.github/workflows/verify-auth-db-residuals.yml)在 MySQL 8.4 运行两项检查。
  - 在 `tiny_rollout_ci` 重放至 `461` 检查点并执行只读授权断言。
  - 用编号模块的历史夹具在独立随机库从 `461` 继续重放至 `614`，再次打开数据库核对迁移记录，并启动编号服务验证签名 TCP 调用。夹具提供 `462` 后需要的版本化历史输入，并重建 `591`、`602`、`609` 的历史前置配置。每个部署仍需使用与自身版本和数据相符的隔离副本验收。
  - `594` 将旧用户菜单要求迁移到同作用域的列表动作，将详情接口对齐到执行目录中的详情动作，并记录退役按钮的回执。门禁同时检查正常迁移、未知授权绑定拒绝和跨租户引用拒绝。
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
