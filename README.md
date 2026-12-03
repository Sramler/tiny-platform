# tiny-platform

tiny-platform 是一个面向业务应用的多租户平台。它采用模块化单体架构，由 Spring Boot 装配后端模块，Vue 管理端通过同源 Session 访问平台。项目包含身份与租户治理、策略授权（PBAC）、审计，以及可组合的调度、工作流、编号、字典、导出和幂等能力。

## 仓库入口

- [tiny-platform-boot](tiny-platform-boot/) 是后端启动模块，负责运行配置、模块装配和 Liquibase 迁移。
- [tiny-platform-ui](tiny-platform-ui/) 是 Vue 管理端，按业务模块组织页面和路由。
- [tiny-scheduling](tiny-scheduling/) 和 [tiny-workflow](tiny-workflow/) 分别提供任务链调度和基于 Camunda 7 的流程能力。
- [tiny-numbering](tiny-numbering/) 提供编号规则与发号能力。[examples](examples/) 提供调度接入示例。
- [postman](postman/README.md) 提供已整理的 HTTP 请求、会话用例和 gRPC 方法。

## 本地开发

默认开发分支为 `sb4`，`sb3` 接收选择性回补。后端使用 JDK 21、Maven 和 Spring Boot 4。前端可使用 Node.js 22.22.2 或更新的 22.x 版本，配套 npm 10 或更高版本。GitHub Actions 的真实数据库门禁使用 MySQL 8.4。

1. 从根目录导入 Maven 项目。首次拉取 Camunda fork 依赖时，按 [GitHub Packages 指南](docs/TINY_PLATFORM_CAMUNDA7_SB4_GITHUB_PACKAGES_RUNBOOK.md) 配置 Maven。
2. 执行 `bash scripts/platform/bootstrap/prepare-local-jwt-keys.sh` 生成本机开发用 JWT 密钥。按 [测试手册](docs/TINY_PLATFORM_TESTING_PLAYBOOK.md) 配置数据库，然后在 IDEA 中使用 `dev` profile 启动 `TinyPlatformBootApplication`。
3. 从仓库根目录启动 Vue 管理端。开发代理默认指向 `http://localhost:9000`。

   ```sh
   npm --prefix tiny-platform-ui install
   npm --prefix tiny-platform-ui run dev
   ```

新建的空 MySQL schema 使用 `fresh-install` profile 初始化，已部署数据库使用原升级入口。两条路径的配置、Camunda 首次初始化和验证步骤见 [测试手册](docs/TINY_PLATFORM_TESTING_PLAYBOOK.md)。

## 验证与协作

从[文档总入口](docs/README.md)查阅架构、开发、测试和部署指南。

```sh
bash scripts/verify-ddd-module-boundaries.sh
bash scripts/platform/mvn-platform-boot-gate-sequential.sh
npm --prefix tiny-platform-ui run type-check
```

- [模块架构](docs/TINY_PLATFORM_MODULAR_DDD_REFACTOR.md) 和 [前端模块化](docs/TINY_PLATFORM_UI_MODULARIZATION.md) 说明模块职责与装配方式。
- [授权文档索引](docs/TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md) 和 [租户治理](docs/TINY_PLATFORM_TENANT_GOVERNANCE.md) 说明平台与租户的权限边界。
- [AGENTS.md](AGENTS.md) 汇总项目协作与测试规则。[部署配置](deploy/) 和 [GitHub Actions 指南](docs/GITHUB_ACTIONS_REAL_E2E_GUIDE.md) 提供部署及流水线入口。
