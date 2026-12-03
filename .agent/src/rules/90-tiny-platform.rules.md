# 90 tiny-platform 平台特定规则（最高优先级）

## 适用范围

- 适用于：tiny-platform 全仓库

## 禁止（Must Not）

- ❌ 弱化安全/权限/多租户边界（任何"先放开再说"的临时方案必须被禁止）。
- ❌ 推翻既有模块边界做无收益的"架构大改"。
- ❌ 查询业务数据时缺少 `tenant_id` 过滤（导致跨租户数据泄露）。
- ❌ 在业务表中创建不包含 `tenant_id` 的唯一性约束（应使用 `tenant_id + 业务字段` 联合唯一）。
- ❌ 默认把 `main` 当作 tiny-platform 日常开发主线。
- ❌ 默认把整条 `sb4` 同步到 `sb3`，或用整线 merge 代替维护回补。

## 必须（Must）

- ✅ 标准语义优先。接口、权限标识和数据模型涉及已有标准定义的概念时，沿用该标准在适用场景中的含义与行为。标准未定义的业务概念，复用平台已有术语，确需新增时在对应领域规则中明确含义和边界。变更已发布的契约时，须验证现有调用方和历史数据在迁移后仍可正确识别和使用。
- ✅ 模块化 DDD 重构必须遵循 `docs/TINY_PLATFORM_MODULAR_DDD_REFACTOR.md`：一级业务模块按限界上下文划分，依赖保持 `adapter/infrastructure -> application -> domain`，最终由 `tiny-platform-boot` 装配；禁止新增 `common/base/expand` 大杂烩或让领域层依赖 Spring/JPA/Web/Boot。
- ✅ 平台特定规则优先级最高：与通用规则冲突时按裁决原则处理。
- ✅ 新增权限标识、权限字典、菜单资源权限、`hasAuthority` / `@PreAuthorize` 命名必须遵循 `92-tiny-platform-permission.rules.md`，不得继续扩散历史别名风格。
- ✅ 涉及认证授权/租户隔离：必须明确数据隔离维度与权限决策链路。
- ✅ Web 控制面默认采用同源 BFF/HttpOnly Session：浏览器不持有/发送 access token 或 refresh token，不使用 `/api` 伪前缀；Session 存储实现可在 memory/JDBC/Redis 间配置，但不得改变 Cookie、CSRF、认证和强制失效语义。
- ✅ 页面权限必须按完整 API 依赖闭包治理；出现 `api_endpoint requirement denied` 时先区分“method/template 载体未匹配”和“载体匹配但权限不足”，不得通过恢复浏览器 token、扩大豁免或逐个补首个 403 反复修洞。
- ✅ 多租户数据隔离：所有业务表必须包含 `tenant_id` 字段；所有业务查询必须包含 `tenant_id` 过滤条件。
- ✅ 租户 ID 传递：从请求头（`X-Tenant-Id`）或 Token Claims（`tenant_id`）获取，存入 `SecurityContext` 或 `ThreadLocal`。
- ✅ 租户级别唯一性：使用 `UNIQUE KEY uk_表名_tenant_id_业务字段 (tenant_id, 业务字段)`。
- ✅ 涉及认证、权限、租户隔离、插件边界、数据库迁移的改动，必须提供自动化回归验证，至少覆盖允许路径、拒绝路径和跨租户误用路径。
- ✅ 涉及 `tenant_id` 过滤、租户级唯一约束、权限判定缺陷的修复，必须补回归测试，防止再次出现越权或串租户。
- ✅ 涉及前端主入口路由 path/name 收口时，必须同步处理兼容 alias、菜单/跳转影响与全局硬编码引用核查；不得只改页面标题或单一路由声明后宣称已完成语义收口。
- ✅ `/platform/**` 控制面不得默认把 `/sys/**` 或 tenant-only 控制面接口当作核心读写主链；若平台侧缺最小 lookup / query / action 能力，必须优先补平台语义下的最小接口，而不是继续借道租户/系统控制面。
- ✅ `/platform/**` 页面、接口与前端权限守卫不得把 `system:*` 权限作为本域核心能力的必备前置；若存在历史桥接，必须明确标注为临时方案，并给出退出条件与后续收口任务。
- ✅ 允许复用 service / repository / domain 逻辑，但 controller path、permission、menu、route、前端 API contract 与 scope guard 必须保持平台/租户分流；涉及平台路径时，`tenant_id IS NULL` 必须被显式建模或校验，禁止把 `NULL tenantId` 直接塞进 tenant-only 查询宣称完成。
- ✅ 字典中心只承载“展示可治理的稳定编码映射”和“可配置业务分类”；关键状态机、状态码 / 枚举码、主数据、系统配置、元数据和业务模型不得退化为普通动态字典。`workflow_model_status`、`workflow_runtime_state` 等影响后端逻辑的值必须由代码枚举固定，字典最多管理 label / color / sort / i18n 等展示属性。
- ✅ 平台治理任务卡若触及 `db/changelog/**`、`db.changelog-master.yaml`、`api_endpoint` / `menu_permission_requirement` / `role_permission` 回填、权限/菜单 seed 或 DDL，完成条件必须包含一次真实 `SpringLiquibase` / 应用启动验证；只跑单测、组件测试或静态检查不得标记完成。
- ✅ 平台治理任务卡交付必须显式说明“本卡负责什么、不负责什么”，尤其统一守卫回填、菜单回填、Liquibase include、real-controller 测试、启动验证这些责任不得默认外推到下一张卡或留给用户首次启动时发现。
- ✅ 当前仓库分支治理默认口径是：`sb4` 为业务主干，`sb3` 为维护线，`main`/`master` 仅为历史入口；除非用户明确要求，助手不得默认把提交、PR、workflow 目标指向 `main`。
- ✅ 需要进入 `sb3` 的修复，必须先在 `sb4` 收敛，再通过 `cherry-pick -x` 或专用 backport 分支选择性回补；不得默认创建整线 `sb4 -> sb3` 同步 PR。
- ✅ 调整分支治理、AI 执行边界、PR 模板或自动化 workflow 时，必须在同一变更中同步更新 `AGENTS.md`、`.agent/src/rules/**`、相关文档与 workflow，防止 Codex / CI 读取到分裂规则。
- ✅ tiny-platform 本地业务验收默认使用 IDEA DEBUG 的 dev 后端、npm run dev 前端及实际本机 tiny_web，测试数据按规则 50 恢复并核验；禁止默认另建测试库或另启替代应用。dev-stack/bootstrap 仅用于明确要求的环境自举；不得把环境前置不足的 exit 2 记为代码失败。
- ✅ 凡仓库内已有脚本、编译命令、数据库查询或自动化测试能够直接产出结论，助手必须优先**自行执行并报告结果**；不能把“请用户先手工启动数据库/前端/后端、手工查库、手工跑脚本”作为默认工作流。
- ✅ 只有在环境前置缺失、权限不足、存在明确破坏性风险，或仓库内确实没有可自动化路径时，助手才可以请求用户介入；此时必须明确指出缺的前置条件，而不是笼统地让用户“先操作一下再说”。
- ✅ 涉及调度、工作流、任务编排、统计 DAG 等编排型能力时，测试必须覆盖拓扑语义而不仅是接口可用性：至少包含并行分叉后归并、串行推进、失败后重试/取消/暂停恢复中的相关场景。
- ✅ Camunda 7 在 tiny-platform 中默认保持 Engine Only；原生 Camunda REST 必须通过显式 `camunda-rest` 构建 profile 才能进入运行时制品，不得因 starter 在 classpath 上而隐式暴露。Camunda REST 的 Jackson 3 升级必须同时清除 `spring-boot-jackson2`、`jersey-media-json-jackson` 以及 Jackson 2 core/databind/dataformat/datatype（Jackson 3 官方 `com.fasterxml.jackson.annotation` 不在禁止范围），并完成真实 HTTP JSON 往返验证；Spin 迁移必须单独验收变量序列化兼容性。
- ✅ Camunda fork 制品不得覆盖既有版本；REST/Jackson/Spin 兼容边界发生变化时必须发布新的不可变 fork 版本。tiny-platform 切换版本前必须依次通过 fork REST 随机端口测试、Spin 完整模块测试、默认/REST 依赖树门禁，以及 `-Pcamunda-rest` 下真实 MySQL 应用级 E2E；条件跳过不能记为通过，E2E 结束后必须校验部署、流程定义和运行实例无残留。
- ✅ 一方代码不得依赖可选集成 starter 的传递依赖获得基础 JSON API；Spring Boot 4 一方实现与测试统一使用 `tools.jackson.core` / `tools.jackson.databind`，仅 Jackson annotations 继续使用官方 `com.fasterxml.jackson.annotation` 命名空间。移除 starter 后必须同时跑主代码编译、测试编译、受影响行为测试和运行时依赖树门禁。
- ✅ 调度/工作流前端测试必须区分 DAG 级、run 级、node 级操作语义，禁止把全局操作误测为单次运行操作，或把单次运行操作误测为全局操作。
- ✅ 涉及平台控制面主链的测试，除正向通过外，还必须补至少一条反向断言：确认未调用 `/sys/**` 旧入口、未依赖 `system:*` 权限、tenant scope 下会明确阻断，而不是静默回落到租户/系统控制面。
- ✅ 真实认证链路、MFA、租户上下文、run 级/节点级调度操作的 E2E 必须优先使用专用自动化身份和专用测试租户，不允许用开发者个人账号或伪造权限状态替代。
- ✅ tiny-platform 的 E2E 必须按环境等级明确分类，至少区分：本地 mock-assisted UI、隔离环境 real-link、共享环境 smoke、Nightly/full-chain；不同等级的断言、seed/reset、允许的 mock 边界必须清楚说明。
- ✅ 当测试目标涉及 Session/JWT 切换、OIDC、MFA、租户上下文、真实数据库约束、插件装载、调度编排等平台能力时，必须保留至少一条 real-link E2E，不得全部退化为 mock-assisted 测试。
- ✅ 平台级 E2E 必须优先验证最终业务结果与边界安全：权限拒绝、跨租户拒绝、审计留痕、状态收敛、插件生效/失效，而不是只验证请求成功。
- ✅ first-party 业务 API 在 real-link E2E 中不得再被 `page.route()` 或等价手段整体替代；确需隔离第三方依赖时，必须明确限定 mock 边界并说明原因。
- ✅ 平台级 real-link CI 一旦引入第二租户、第二身份、首绑用户或其它动态创建的测试主体，必须在 fresh DB 上验证“身份/租户 bootstrap -> 真实登录 -> 业务回归”的完整链路，不能只依赖本地已预热数据库。
- ✅ 多租户 OIDC / OAuth2 / 调度等平台能力在测试环境中如果允许 late-created tenant 或运行时补创建租户，必须补回归测试或兼容策略，确保不会因为启动时 registry、cache 或 delegate 尚未预注册而直接阻断真实链路。
- ✅ 共享测试库中的集成测试临时账号清理必须使用“受控前缀白名单 + `_user_` 结构约束”；禁止依赖模糊用户名匹配删除账号，避免误删 Seed/E2E 固定资产。
- ✅ 涉及测试账号命名治理时，必须明确“现状兼容口径（白名单）”与“未来推荐规范（统一模板）”并行策略；新增临时账号前缀时，必须同步更新清理脚本与统计校验脚本。

## 应该（Should）

- ⚠️ 新增平台能力先给最小可运行版本（MVP），再逐步扩展。
- ⚠️ 租户级别资源限制：按租户设置配额（如用户数、存储空间、API 调用次数）。
- ⚠️ 租户数据迁移：提供租户数据导出/导入工具，支持租户间数据迁移。
- ⚠️ 插件化架构：模块边界清晰（auth/dict/workflow/plugin/tenant），接口定义明确。
- ⚠️ 认证方式切换（Session/JWT）、租户切换、插件装载/卸载建议提供端到端或集成冒烟场景。
- ⚠️ 调度模块应保持一套稳定的前后端联动用例矩阵，至少包含：并行归并、串行推进、run 级停止、run 级重试、node 级 trigger/retry/pause/resume、跨租户拒绝。
- ⚠️ 平台级 E2E 建议维护统一用例矩阵，至少覆盖：认证登录、MFA、租户拒绝、权限拒绝、关键写操作、关键只读查询、一个跨模块编排流程。
- ⚠️ Nightly/full-chain E2E 建议复用专用测试租户、专用 OAuth client、固定 seed 脚本和固定环境开关，避免各模块各自发明一套初始化方式。

## 例外与裁决

- 系统表：系统表（如 tenant、system_config）可不包含 tenant_id，但必须明确标注。
- 第三方集成：第三方系统集成可暂时放宽多租户隔离，但必须明确标注风险并制定迁移计划。
- 冲突时：本规范优先级最高，任何规则冲突时平台特定规则优先。

## 示例

### ✅ 正例

```java
// 查询时包含 tenant_id 过滤
@Service
public class UserService {
    public List<User> getUsers() {
        Long tenantId = TenantContext.getCurrentTenantId();
        return userRepository.findByTenantId(tenantId); // ✅ 包含 tenant_id 过滤
    }
}

// 租户级别唯一性约束
CREATE TABLE `user` (
  `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
  `tenant_id` BIGINT NOT NULL,
  `username` VARCHAR(50) NOT NULL,
  UNIQUE KEY `uk_user_tenant_username` (`tenant_id`, `username`) -- ✅ 租户级别唯一
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

### ❌ 反例

```java
// 错误：查询缺少 tenant_id 过滤、唯一性约束不包含 tenant_id
@Service
public class UserService {
    public List<User> getUsers() {
        return userRepository.findAll(); // ❌ 缺少 tenant_id 过滤，可能泄露跨租户数据
    }
}

CREATE TABLE `user` (
  `id` BIGINT AUTO_INCREMENT PRIMARY KEY,
  `tenant_id` BIGINT NOT NULL,
  `username` VARCHAR(50) NOT NULL,
  UNIQUE KEY `uk_user_username` (`username`) -- ❌ 唯一性约束不包含 tenant_id，不同租户无法使用相同用户名
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```
