# 调度模块抽离落地说明

## 目标

调度能力采用“模块独立、默认进程内装配”的边界：复用 `tiny-numbering` 的 API/Core/持久化/Starter/UI
结构，并采用 `tiny-workflow` 的引擎适配思路。此次抽离不改变部署拓扑、数据库结构、权限决策链或
前端 Session 语义。

## 依赖方向

```text
tiny-scheduling-api
        ↑
tiny-scheduling-jpa
        ↑
tiny-scheduling-core
        ↑
tiny-scheduling-quartz ──> SchedulingDagExecutionPort <── OAuth host adapter
        ↑
tiny-scheduling-spring-boot-starter
        ↑
tiny-oauth-server

tiny-scheduling-ui ──> SchedulingUiHost <── OAuth Webapp
```

`SchedulingDagExecutionPort` 隔离 Quartz 与 OAuth 具体服务。`SchedulingUiHost` 注入 request、当前身份、
权限、活动租户和平台运行态路由函数，因此 UI 包不读取 token，也不复制 Session/CSRF 实现。

## 所有权

| 能力 | 所有者 |
|---|---|
| 调度 DTO、执行上下文 | `tiny-scheduling-api` |
| JPA Entity/Repository | `tiny-scheduling-jpa` |
| DAG 依赖与状态收敛 | `tiny-scheduling-core` |
| Quartz Job/Cron 恢复 | `tiny-scheduling-quartz` |
| 调度权限判断组件 | `tiny-scheduling-web` |
| 自动装配 | `tiny-scheduling-spring-boot-starter` |
| 页面、API TypeScript 契约、Cron 设计器 | `tiny-scheduling-ui` |
| SecurityUser/DataScope/租户冻结/幂等/ProblemDetail | OAuth 宿主适配层 |
| 平台作用域模块壳与动态菜单 | OAuth Webapp 平台控制面 |
| Liquibase 主链及权限/menu/api_endpoint seed | OAuth Server 数据库装配层 |

## 兼容约束

1. `tiny.scheduling.enabled=false` 可关闭 Starter 装配；默认启用。
2. 没有 `EntityManagerFactory` 的 Web 测试切片不会激活 JPA/Quartz 调度装配。
3. OAuth 主应用排除自身对 scheduling Repository 的重复扫描，Repository 由 Starter 注册。
4. 调度 UI 继续使用原路由和权限标识；平台作用域页面仍 fail-closed。
5. 本轮不移动或重写 changeSet，因此不产生数据库迁移顺序变化。

## 装配闭环

模块实现类不使用 `@Component`、`@Service` 或 `@Configuration` 参与宿主的宽包扫描；实体、Repository、
DAG 收敛服务和 Quartz 生命周期只允许由 `SchedulingAutoConfiguration` 注册。OAuth 中的 Controller、
执行器、Worker、DataScope 与租户治理适配统一受 `tiny.scheduling.enabled` 控制。因此设为 `false` 时，
Starter 与宿主适配层同时退出，不会遗留对 Repository 或 `QuartzSchedulerService` 的强制依赖。

OAuth 宿主若因适配代码需要编译 Quartz 类型，只直接依赖 `org.quartz-scheduler:quartz` API；
`spring-boot-starter-quartz` 的运行时装配所有权属于 `tiny-scheduling-spring-boot-starter`。

## 后续边界治理

当前 `tiny-scheduling-core` 仍直接依赖 `tiny-scheduling-jpa`，属于保持既有实现稳定的阶段性边界。
下一阶段如需支持非 JPA 持久化，应先在 core 定义 Repository Port，再由 JPA adapter 实现；在此之前
不得仅为分层命名进行大范围实体重写。
