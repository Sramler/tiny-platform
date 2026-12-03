# tiny-platform 后端模块化架构

tiny-platform 采用模块化单体。各业务模块在同一个 Maven reactor 中构建，通过端口、公开契约或事件协作。[`tiny-platform-boot`](../tiny-platform-boot/) 是平台生产启动和装配入口，持有运行配置与 Liquibase 主入口。[`tiny-platform-migration`](../tiny-platform-migration/README.md) 承担跨上下文的一次性数据迁移。

## 模块职责

- `tiny-platform-kernel` 提供受控共享契约。业务领域保留自己的模型和规则。
- `tiny-identity-access*` 负责身份、凭据、认证和 Session。 `tiny-tenant-management*` 负责租户生命周期、成员关系及活动作用域。 `tiny-access-control*` 承担授权决策、策略执行和菜单、UI Action、API Endpoint 等资源载体。
- `tiny-workforce`、`tiny-dict`、`tiny-numbering`、`tiny-workflow`、`tiny-scheduling` 和 `tiny-audit` 提供独立的业务能力。
- `tiny-web-api` 定义 Web 适配器使用的 HTTP 契约，`tiny-web-spring-boot-starter` 负责 Spring Web 装配。导出和幂等各自维护独立模块。 `tiny-web` 和独立编号服务仍有单独的启动入口。

## 依赖与数据边界

- 适配器和基础设施依赖应用及领域层。领域层保持纯 Java，应用层编排用例、事务和外部端口。
- 跨上下文访问走公开契约。数据库实体、Repository 和内部服务保留在所属上下文。
- 平台与租户各自拥有明确的数据作用域。浏览器使用同源 HttpOnly Session 与 CSRF，最终对象授权由后端执行。
- 新库通过 `fresh-install` 入口初始化，已有库沿原 Liquibase 主 changelog 升级。已执行 changeset 的标识、路径和校验和构成升级契约。

模块变更可运行 `bash scripts/verify-ddd-module-boundaries.sh`。本地验证见[测试手册](TINY_PLATFORM_TESTING_PLAYBOOK.md)，前端依赖见[前端模块化基线](TINY_PLATFORM_UI_MODULARIZATION.md)，授权规则见[授权文档索引](TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md)。

旧 OAuth 宿主的拆分、阶段设计与验收过程见[历史重构记录](history/implementation/TINY_PLATFORM_MODULAR_DDD_REFACTOR.md)。
