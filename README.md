# tiny-platform

tiny-platform 是一个面向业务应用的多租户平台。它采用模块化单体架构，由 Spring Boot 装配后端模块，Vue 管理端通过同源 Session 访问平台。项目包含身份与租户治理、策略授权（PBAC）、审计，以及可组合的调度、工作流、编号、字典、导出和幂等能力。

## 功能与状态

### 内置核心功能

- ✅ **身份认证与会话** · 支持 Web 登录、同源 Session、TOTP 多因素认证和 OAuth 2.0/OIDC。CI 覆盖登录、会话和 OAuth 客户端边界。[验证范围](docs/GITHUB_ACTIONS_REAL_E2E_GUIDE.md)
- **用户与租户治理** · 管理平台账号、租户成员及角色分配，支持租户创建、冻结和解冻。[租户治理](docs/TINY_PLATFORM_TENANT_GOVERNANCE.md)
- **授权与审计** · 管理角色、业务权限和菜单资源。PBAC 按作用域、业务动作和对象执行授权，管理员可查询认证与授权审计。[授权模型与验收](docs/TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md) · [审计模块](tiny-audit/)
- **任务调度** · 配置任务、任务链版本与节点依赖，手动触发并查看链和节点的运行历史。具备相应权限时，可停止或重试运行。[调度模块](tiny-scheduling/)
- **幂等治理** · 应用可接入幂等执行与令牌校验，减少重试或重复提交造成的重复处理。管理端提供规则治理与运行指标。[幂等组件](tiny-idempotent/) · [平台规则治理](tiny-idempotent-platform/)
- **业务编号** · 按租户配置和发布编号规则，支持发号、预留、绑定和作废，可通过 Spring Boot Starter 或独立 gRPC 服务接入。[编号模块](tiny-numbering/README.md)
- **工作流** · 提供 BPMN 模型设计、流程运行和任务处理，宿主可通过嵌入式 Camunda 7 集成流程能力。[工作流模块](tiny-workflow/README.md)
- **字典与导出** · 管理字典类型和字典项，为业务页面提供可复用的选项。导出任务中心支持查询异步任务进度和按权限下载结果。[字典模块](tiny-dict/) · [导出模块](tiny-export/)
- **数据权限｜未完成** · 部分场景已有行级或字段级控制。统一配置、行级与字段级约束组合，以及查询、写入和导出的一致性仍待完成和验收。[授权任务清单](docs/TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md)

### 常用示例

- ✅ **调度任务链与运行历史** · 隔离 MySQL 门禁验证示例任务、链版本、节点依赖、运行记录和任务历史。[调度示例门禁](.github/workflows/verify-scheduling-demo.yml)
- **任务处理器接入** · 通过 Java、Shell、HTTP 和 gRPC 回环演示了解任务处理器接入。[处理器示例](examples/scheduling-handler/README.md)
- **MySQL 卸数与交付** · 查看任务链如何串联数据导出、传输和交付回执。[MySQL 业务示例](examples/scheduling-mysql/README.md)
- **用量数据导出** · 导出任务中心提供同步与异步导出示例，展示请求参数、任务进度和下载条件。[导出示例页面](tiny-platform-ui/packages/export-ui/src/pages/export/ExportTaskExamples.vue)

### 安装与升级验证

- ✅ **MySQL 8.4 空库安装** · `fresh-install` 通过首次启动、重启及初始授权状态检查。[空库安装门禁](.github/workflows/verify-migration-smoke-mysql.yml)
- ✅ **既有数据库升级｜历史夹具已验证** · 在隔离 MySQL 8.4 上从迁移 `461` 重放至 `614`，覆盖旧权限迁移、拒绝跨租户引用和重启校验。具体部署需使用对应数据副本验收。[历史授权门禁](.github/workflows/verify-auth-db-residuals.yml)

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
