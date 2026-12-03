# tiny-platform Testing Playbook

> 适用范围：tiny-platform 全仓库  
> 目标：把测试分层、E2E、认证、多租户、编排、CI 对接标准化，供人和 AI 工具共用。  
> 规则来源：以 [50-testing.rules.md](../.agent/src/rules/50-testing.rules.md)、[58-cicd.rules.md](../.agent/src/rules/58-cicd.rules.md)、[90-tiny-platform.rules.md](../.agent/src/rules/90-tiny-platform.rules.md)、[91-tiny-platform-auth.rules.md](../.agent/src/rules/91-tiny-platform-auth.rules.md) 为准。

配套模板：
- [TINY_PLATFORM_TESTING_PR_CHECKLIST.md](./TINY_PLATFORM_TESTING_PR_CHECKLIST.md)
- [TINY_PLATFORM_AI_TEST_TASK_TEMPLATE.md](./TINY_PLATFORM_AI_TEST_TASK_TEMPLATE.md)
- [testing-task-examples/README.md](./testing-task-examples/README.md)
- [TINY_PLATFORM_CI_WAIVER_POLICY.md](./TINY_PLATFORM_CI_WAIVER_POLICY.md)
- [TINY_PLATFORM_WAIVER_REVIEWER_TEMPLATE.md](./TINY_PLATFORM_WAIVER_REVIEWER_TEMPLATE.md)
- [GITHUB_ACTIONS_REAL_E2E_GUIDE.md](./GITHUB_ACTIONS_REAL_E2E_GUIDE.md)

## 1. 什么时候补什么测试

### 本地 dev 验收与收尾（2026-10-11，覆盖历史自举默认值）

本地业务验收使用 IDEA DEBUG 的 dev 应用、`tiny-platform-ui npm run dev` 及实际本机 `tiny_web`。先核实运行配置和数据源；不默认另建临时库或另启替代应用。单元/组件测试仍可单独运行，但不能替代真实本地业务结果。

IDEA 日常 DEBUG 关闭 Settings → Build Tools → Maven → Runner 的 **Delegate IDE build/run actions to Maven**，使用已导入的模块源码与 IDEA 增量 Make，不以前置 `install` 同步本地包。TinyPlatformBootApplication 的 Before launch 顺序为：在 `tiny-numbering/tiny-numbering-grpc-contract/pom.xml` 执行 Maven `generate-sources` → Build/Make → 原有调度 SSH 介质检查。生成任务只处理协议模块，不执行 compile/test/package/install；测试在独立验证阶段执行。`clean` 会删除生成目录，故不能移除生成任务、仅登记 generated source root，或提交手写协议类。新导入项目须确认生成目录已被 Maven 导入为源码根、模块依赖指向当前项目而非旧仓库 JAR。本机配置修改后须核验 IDEA 实际启动日志；命令行生成/编译成功不能代替 IDEA DEBUG 和业务验收。

验收前登记测试数据的精确 ID、原值、预期变更及恢复步骤。事务内操作回滚；浏览器/API 和异步任务已提交的写入须经业务接口补偿恢复、删除本轮新增数据，再查询确认无业务残留。保留必要审计及正式结构迁移；遇到并发基线漂移或恢复失败时，不覆盖其他人的数据，不报告完成。

禁止把会建删库、清表、create-drop 或故障注入的隔离测试改接 `tiny_web`。确需独立破坏性验证先说明确认，CI 使用明确独立环境；其结果与本地业务验收分开记账。默认不保留诊断库；清理结果以查询确认为准。

已删除的本地替代入口：`checkpoint-ui-session.mjs`、`verify-checkpoint-platform.mjs`、`verify-checkpoint-ssh-local.py`、`deploy/standard_cluster/verify-mysql-local.py`。不保留兼容包装，不按历史文档恢复。`verify-checkpoint-local.mjs` 是独立 JVM 崩溃组件探针，不是 dev 业务验收入口，未经上述隔离验证确认不得在本地运行。

规则/退休入口静态检查：`bash scripts/platform/verify-local-dev-test-contract.sh`。此检查不启动服务、不访问数据库，也不替代本地业务验收。

| 变更类型 | 最低要求 | 常见补充 |
| --- | --- | --- |
| 纯逻辑 / 工具类 / 校验函数 | 单元测试 | 参数化测试 |
| Vue 组件交互 / 表单 / 权限按钮 | 组件测试 | E2E |
| Controller -> Service -> Repository | 集成测试 | MySQL/Testcontainers |
| 鉴权 / 租户 / OIDC / MFA | 集成测试 + real-link E2E | 拒绝路径 |
| 编排 / 工作流 / 调度 / 统计 DAG | 拓扑语义测试 | real-link E2E |
| Liquibase / MySQL 方言 / 唯一约束 | 真实数据库验证 | migration smoke |
| 关键用户主路径 | smoke 或 E2E | shared-env smoke / nightly |

最低原则：
- 不允许只靠人工验证关闭 bug。
- 不允许只补 getter/setter 或只补“接口 200”型测试冒充回归。
- 风险越跨边界，测试层级越要往上提。

### 1.1 租户控制面与 `active-scope-changed`（2026-03-29）

- **正式边界**：无活动租户（`getActiveTenantId()` 为空）时，租户数据控制面**不得**因 `active-scope-changed` 重拉；判定统一用 `shouldReloadTenantControlPlaneOnActiveScopeChange()`（`activeScopeEvents.ts`），单测见 `activeScopeEvents.test.ts` 与租户字典 `dictType.test.ts` / `dictItem.test.ts`。
- **文档**：`TINY_PLATFORM_DATASCOPE_EXPANSION_GUIDE.md` §10–§11；构建链技术债全文 `TINY_PLATFORM_BUILD_TECH_DEBT_LEDGER.md`。

### 全新 MySQL 安装入口

从未初始化的 MySQL schema 使用 `SPRING_PROFILES_ACTIVE=<部署 profile>,fresh-install`。将 `fresh-install` 放在其他 profile 之后，使 SpringLiquibase 选用 `db/bootstrap/db.changelog-fresh-install.yaml`。此实例后续启动也使用该 profile。已有数据库继续使用原主 changelog。两个入口都会拒绝误切到另一条路径。

基线对应平台迁移 614。表定义对照同版已升级 dev 实例导出，去除了存量行、自增计数、Camunda 持有的表以及 Liquibase 记录。契约种子只包含操作定义、执行点、HTTP 绑定及命令分支、账号自助与导航基线定义，以及 default 租户、epoch 0 的策略头和初始 OIDC 用户水位 0。空库不会导入账号、凭据、角色分配、业务数据、已发布策略或历史迁移回执。初始账号和业务授权按正式部署流程另行建立。

使用 Camunda 的部署先在隔离的新库完成一次 engine schema 初始化。CI 首次启动显式设置 `CAMUNDA_BPM_DATABASE_SCHEMA_UPDATE=true` 和 `CAMUNDA_BPM_JOB_EXECUTION_ENABLED=false`，随后关闭自动建表并验证重启。两个启动都要求 `GET /csrf` 返回 200。

614 之后需要两条路径执行的 changeset 放入同一个稳定路径，从两个主 changelog 引用。重新发布基线前验证结构、契约目录、全新库、重启及既有库升级行为。历史迁移的正文、标识及校验和按原样保留。

调度示例门禁在全新安装完成后，从 `.github/scripts/fixtures/scheduling-demo.sql` 加载只用于展示检查的已结束运行。示例链、任务和任务类型均禁用，由 runner 销毁数据库。

授权历史一致性门禁使用独立的 `tiny_rollout_ci` 数据库。SpringLiquibase 显式启用 `authorization-rollout-ci` context，运行历史主 changelog 至 461 后的检查点，再执行现有只读数据断言。该检查点只在 CI context 生效，覆盖可从仓库重放的历史回填。同一门禁还在独立随机库用历史夹具重放 `461→614`，核对重启时迁移记录保持一致，并启动编号服务执行签名 TCP 验证。具体部署升级使用与该部署版本和数据相符的隔离副本验收。

### 1.2 `verify-platform-dev-bootstrap.sh`：环境前置与退出码（2026-03-30）

**前置条件（正式契约）**：

- 环境变量 **`DB_PASSWORD`**：连接本机 MySQL 用（脚本使用 `MYSQL_PWD`，密码不进 argv）；若未设置，脚本会把 **`E2E_DB_PASSWORD`** 作为兼容别名回填。
- **`mysql` 客户端** 在 `PATH` 中可执行。
- MySQL 服务可达，且存在 **`DB_NAME`**（默认 `tiny_web`）库；预检可用 `SKIP_DB_PING=1` 跳过（不推荐）。
- 如 `DB_PASSWORD` / `DB_*` / `MYSQL_*` 已在 login shell 中导出，可由脚本通过 **白名单环境变量**自动回填；`E2E_DB_*` 也可作为 `DB_*` 的兼容别名来源。读取方式仅限 login shell 子进程中的 `printenv`，**禁止** `cat ~/.zprofile` / `~/.zshrc` / `~/.bashrc`。

**结果解释**：

| 情况 | 含义 |
| --- | --- |
| **未执行** | 终端从未运行该脚本；PR/报告应写「未跑 dev-bootstrap」，**不得**冒充已验证。 |
| **exit 0** | 全链路通过（含模板行数、登录链等）。 |
| **exit 1** | 前置已满足，但某步失败（oauth 未就绪、模板仍空、子脚本非 0）。**需排查**，属有效门禁失败。 |
| **exit 2** | **环境前置未满足**（缺 `DB_PASSWORD`、无 `mysql`、连不上库）。**非代码回归结论**；助手应标注「环境未满足」，与 exit 1 区分。 |

**口令**：仅通过环境变量/本机 secret 注入，**禁止**写入仓库。

### 1.3 Maven：同模块禁止并发 `compile`/`test`（2026-03-30）

- **问题**：对 **`tiny-oauth-server` 同一 `target/`** 并发跑多个 Maven 进程，可能产生 `NoSuchFileException`、类文件半写入 → **误判为代码回归**。
- **性质**：**执行方式噪声**（见 `TINY_PLATFORM_BUILD_TECH_DEBT_LEDGER.md` §0、§2.1）。
- **要求**：同一模块 **顺序**执行；本地门禁可：`bash scripts/platform/mvn-platform-boot-gate-sequential.sh`（先 `compile` 再 `test`）。若刚跑过其他 Maven 目标、JaCoCo 报 `execution data does not match`，可 **`GATE_CLEAN_FIRST=1`** 再跑该脚本，或 **`mvn clean test`**。

### 1.3.1 Maven 仓库链路噪音（SB4 / Spring snapshot / Camunda fork，2026-04-17）

- **问题**：在 `sb4` / Boot `4.x-SNAPSHOT` / Camunda fork 相关构建中，日志或本地 Maven 仓库状态文件可能出现：
  - `camunda-nexus`
  - `camunda-public-repository`
  - `JBoss public`
  - `https://artifacts.camunda.com/artifactory/internal`
  - `https://artifacts.camunda.com/artifactory/public`
  - `https://repository.jboss.org/nexus/content/groups/public`
- **当前判定**：这类 `metadata 401` 或候选仓库痕迹，默认先按**仓库链路噪音 / 环境注入 / 历史解析痕迹**处理，**不能**直接下结论为“项目 POM 缺失仓库声明”。
- **项目主线路径**：
  - Spring snapshot：`spring-snapshots`
  - Camunda SB4 fork：受控 profile `camunda-github-packages` 下的 `github-camunda-fork`
- **排查命令**：
  - `bash scripts/platform/diagnose-sb4-maven-repository-chain.sh`
- **结果解释**：
  - 若 `effective settings` / `effective POM` 中没有 `camunda-nexus`，但本地仓库 `.lastUpdated` / `resolver-status.properties` 有其 `401` 痕迹：
    - 先归类为仓库链路噪音
  - 若 `_remote.repositories` 显示 Spring snapshot 实际成功来源仍是 `spring-snapshots`：
    - 不应把 `camunda-nexus` 视为当前依赖阻断主因
  - 只有当项目主线路径自身也解析失败时，才升级为真实依赖风险
- **冷仓注意**：
  - 本地能编译通过，不代表冷仓机器一定能直接拉 `github-camunda-fork`
  - 冷仓验证仍需明确 GitHub Packages 读取凭证
- **参考**：
  - `docs/TINY_PLATFORM_CAMUNDA7_SB4_GITHUB_PACKAGES_RUNBOOK.md` §4.1
  - `docs/TINY_PLATFORM_SB4_MAVEN_REPOSITORY_CHAIN_AUDIT_20260417.md`
  - `docs/TINY_PLATFORM_BUILD_TECH_DEBT_LEDGER.md` §2

### 1.4 Vite `build-only`：mixed import 门禁口径（2026-03-28）

- **命令**：`npm --prefix tiny-platform-ui run build-only`
- **期望**：构建 **exit 0**，且日志中 **不出现** `[plugin vite:reporter]` 下 “dynamically imported … but also statically imported” 行（同模块混用静态与动态 `import`）。
- **已收口策略摘要**：工具链（`logger` / `correlationId` / `tenant`）与 `auth` / `oidc` / `router` 的交叉引用已统一为静态导入或去掉无效动态边界；`correlationId` 不动态 `import('@/router')`（见 `TINY_PLATFORM_BUILD_TECH_DEBT_LEDGER.md` §1）。
- **回归**：相关单测至少包含 `src/utils/correlationId.test.ts`（401 跳转与 `fetchWithCorrelationId` 行为）。标准 tracing 与业务关联 ID 的边界见 `TINY_PLATFORM_TRACING.md`。

### 1.4.1 Vite 主入口、路由拆包与 Ant Design Vue（2026-03-28）

- **与 §1.4 的关系**：§1.4 管 **mixed import**；本节管 **入口 chunk 体积、拆包与 UI 库**（不同类问题，勿混写）。
- **命令**：`npm --prefix tiny-platform-ui run build-only`
- **期望**：主入口 `dist/assets/index-*.js` 为 **应用业务壳**（体积应远小于历史单文件 ~2.8MB）；`vendor-*` 为 `manualChunks` 拆出的依赖块；**不出现**新的 `plugin vite:reporter` mixed import 行。
- **路由与 vendor 策略摘要**：见 `TINY_PLATFORM_BUILD_TECH_DEBT_LEDGER.md` §1（路由异步组件 + `manualChunks`）。
- **Ant Design Vue 唯一主策略（策略 B）**：`unplugin-vue-components` + `AntDesignVueResolver`；**禁止** `app.use(整包 Antd)`；全局样式保留 `ant-design-vue/dist/reset.css`；`App.vue` **显式** `ConfigProvider` + `zh_CN`；`message` / `Modal` 等 **按文件** `import { message } from 'ant-design-vue'`。图标：`@ant-design/icons-vue` **禁止** `import *`（`Icon.vue` / `IconSelect` 用 `import.meta.glob` + 懒加载）；各页 **命名导入** `XxxOutlined` 保留。详情与体积对比见台账 §1。
- **可选产物分析**：`npm --prefix tiny-platform-ui run build:analyze` → `dist/bundle-stats.html`。
- **回归**：`src/router/lazy-routes.test.ts`（顶层路由保持异步组件）；涉及认证/租户/trace 时仍跑 `src/api/user.test.ts`、`src/utils/correlationId.test.ts`、`src/views/Setting.test.ts` 等定向单测。

### 1.5 本地自愈式 dev stack 入口（2026-03-30）

- **统一默认入口**：`bash scripts/platform/verify-platform-local-dev-stack.sh`
- **职责**：
  - 先调用 `verify-platform-dev-bootstrap.sh` 自愈并验证 DB + oauth-server
  - 再检查前端 `Vite`；未运行时自动启动并等待健康检查
- **使用顺序**：
  - 默认先跑 `verify-platform-local-dev-stack.sh`
  - 只有在明确不需要前端联动时，才降级到 `verify-platform-dev-bootstrap.sh`
  - 只有在纯 Maven 编译/定向测试门禁时，才单独运行 `mvn-platform-boot-gate-sequential.sh`
- **结果语义**：
  - `exit 0`：前后端 dev stack 就绪
  - `exit 1`：前置满足，但某个服务启动/校验失败
  - `exit 2`：本机环境前置未满足（例如 `DB_PASSWORD`、`npm`、`mysql` 缺失）
- **边界**：
  - 自动启动后必须二次健康检查，不能把“命令返回 0”当作通过
  - 若脚本自动拉起前端，仅清理自己拉起的进程，不干扰用户手工启动的现有服务
  - `verify-platform-dev-bootstrap.sh` 不再视为 tiny-platform 本地 AI 验证默认入口；它是“后端/数据库专用降级入口”

### 1.5.1 平台角色治理任务卡（CARD-PR-01 ~ CARD-PR-08）Liquibase 真跑门禁（2026-04-18）

适用范围：

- 平台角色 / 平台用户角色绑定 / 平台 RBAC3 / 平台角色审批相关实现卡
- 历史任务编号和过程见[平台角色治理任务卡](history/implementation/TINY_PLATFORM_PLATFORM_ROLE_GOVERNANCE_TASK_CARDS.md)

触发条件：

- 改动了 `db/changelog/**`
- 改动了 `db.changelog-master.yaml`
- 改动了 `api_endpoint` / `api_endpoint_permission_requirement`
- 改动了 `menu_permission_requirement`
- 改动了 `role_permission`
- 改动了权限 seed、菜单 seed、DDL、唯一键、索引、nullable、generated column

正式要求：

- 上述任一条件成立时，任务完成条件不再只是“单测/集测通过”，而是必须补至少一次**真实 `SpringLiquibase` 执行路径**验证。
- 推荐执行顺序：
  1. `bash scripts/platform/verify-platform-local-dev-stack.sh`
  2. 若明确不需要前端联动：`DB_PASSWORD='…' bash scripts/platform/verify-platform-dev-bootstrap.sh`
  3. 若脚本不适用，可直接启动 `OauthServerApplication` 或等价入口，让 `SpringLiquibase` 真正跑过
- 结果必须在交付中写清：
  - 执行命令
  - existing DB 还是 fresh DB 路径
  - 是“changeset 已执行并成功越过 Liquibase”还是“未执行/被环境阻塞”
- 涉及受保护 Controller 或 `api_endpoint` 时，还必须执行 `bash scripts/platform/verify-api-endpoint-controller-drift.sh`；该门禁使用真实 MySQL 比较 MVC method/template、scope 载体、主 permission 与 requirement，`exit 2` 仅表示环境前置不足。

补充边界：

- 只改源码里的 changelog，但没有确认运行时实际加载到新资源，不算“已验证”；如果启动路径使用 `target/classes` 或 jar，就必须确认对应资源也已同步。
- 对已经进入共享库/历史库的 changeset，禁止直接改旧正文后宣称修复完成；必须追加尾部 changeset，并验证旧库路径不会再启动失败。
- 若本地环境缺 `DB_PASSWORD`、`mysql`、JDK、可执行启动产物等前置，结论只能写“环境阻塞/未验证”，不得写成“已完成，待用户启动验证”。
- 对唯一键、nullable、generated column、表结构兼容性这类高风险迁移，除 existing DB 启动路径外，建议再补 fresh DB / migration smoke；如果当前没有执行，必须在剩余风险中明确说明。

### 1.6 从 GitHub Actions 修复记录沉淀的约束（2026-04-09）

以下约束来自近期 CI / real-link 修复，不再依赖口头经验：

- **Fresh DB / Liquibase**
  - `sqlFile` 路径必须使用 changelog-relative 口径，并在 fresh DB 路径验证；不能依赖本地工作目录或已初始化数据库“碰巧可用”。
  - 任何 startup workflow 若依赖 fresh baseline，必须先把迁移、schema health、依赖预热拆成显式步骤，再启动后端。

- **Workflow env / secret**
  - 多身份 real-link workflow（platform / tenant / readonly / bind / cross-tenant）必须在 job 内显式归一化环境变量，不能只依赖 `env:` 表达式在不同 trigger 下自动回退。
  - secret preflight 必须只校验该 workflow 真实会用到的 secret；校验过多会产生假红，校验过少会让失败延后到浏览器层。

- **real-link auth-state**
  - auth-state 生成器必须显式区分 platform login 与 tenant login，并用单测锁住 tenant code、TOTP secret/code、输出路径不串用。
  - 当 primary tenant 与 platform tenant 同值时，必须显式派生租户态 code，不能让 tenant real-link 误落入 platform scope。
  - **CARD-13E**：real-link 工具链须显式 **`E2E_PLATFORM_TENANT_CODE`**（`playwright.real.config.ts` 在未 `E2E_SKIP_REAL_SETUP` 时加载即校验；`real.global.setup.ts` 主链 `requireRealLinkPlatformTenantCode`）；`verify-platform-dev-bootstrap.sh` → `ensure-platform-admin.sh` 须能从 **`PLATFORM_TENANT_CODE` 或 `E2E_PLATFORM_TENANT_CODE`** 得到平台租户 code，禁止隐式 `default`。当前态补充：`verify-platform-dev-bootstrap.sh` 会在缺省时读取 `src/main/webapp/.env.e2e.local` 的 `E2E_PLATFORM_*` / `E2E_FRONTEND_BASE_URL`；`ensure-platform-admin.sh` 若未显式传 `PLATFORM_ADMIN_*`，会优先对齐 `E2E_PLATFORM_USERNAME` / `E2E_PLATFORM_PASSWORD`，避免平台自动化身份与本地 real-link 配置漂移。

- **E2E 断言稳定性**
  - 对 active-scope refresh、OIDC silent renew、菜单懒加载、壳页跳转等链路，优先断言 durable evidence：真实网络、稳定页面态、后续 API 200、modal 关闭、trace/storageState 收敛。
  - success toast、页面标题、过渡文案只能做辅助证据，不能单独作为唯一通过依据。
  - 对菜单驱动页面、动态路由页面，必须把“菜单点击进入”和“direct deep-link / 浏览器刷新进入”视为两个独立风险面；至少有一层自动化覆盖 direct deep-link / refresh，不能默认两者天然等价。

- **Vue Router guard / 动态路由**
  - async guard 必须统一使用一种风格：要么全 `next(...)`，要么全 return；禁止在同一 guard 中混用，否则会触发 `Invalid navigation guard`。
  - 动态菜单路由场景下，catch-all `NotFound` 不得直接无条件 redirect 到 `/exception/404` 抢先吞掉页面；应保留 guard 重试 `resolve` / `replace` 的机会，并用测试锁住“首次未命中 -> 加载菜单 -> 重试命中”的链路。

- **第三方组件运行时契约**
  - 遇到 Ant Design Vue / 其他第三方组件“单测通过、浏览器行为不对”时，先怀疑当前安装版本的真实 prop / event 契约与测试替身是否一致，再决定修法。
  - 修复第三方组件接入问题时，至少补一条运行时契约回归测试；如果问题只会在真实浏览器里暴露，还要补一次真实页面验证结论。
- `a-tabs` 若承载页面级 / 路由级状态，应优先使用 path 子路由（例如 `/platform/process/definition`），并采用 `:active-key` + `@change` 的受控写法，由路由作为唯一真相源；不要再用本地 `ref + watch` 复制一份 tab 状态，也不要通过上层 `router-view :key` 拼业务 `tab` query 来强制重挂载。
- 对路由驱动 tabs，回归至少覆盖：子路由 direct deep-link / 刷新进入、点击 tab 后路由更新到对应 path、平台页不透传租户上下文参数、隐藏重型 tab 不提前加载业务请求。只有纯展示偏好、筛选条件或临时 UI 状态才可考虑 query 参数；`query.tab` 不再作为页面级 tabs 的默认规范。

- **前端 CI 测试环境**
  - 共享测试 setup 中的浏览器 API shim（`matchMedia` 等）必须对 `restoreMocks/resetMocks` 稳定；不能在本地可过、CI 因监听器方法被还原而失败。
  - 菜单/路由驱动的 E2E 必须等待路由 ready，再点击或断言；不要在同一条用例中混用深链 `goto` 和菜单点击来赌时序。

### 1.7 认证桥接期门禁口径（2026-04）

适用范围：`user_authentication_method` 与 `user_auth_credential` / `user_auth_scope_policy` 并存阶段。

- **PR targeted regression（必跑）**
  - 认证读写链改动至少覆盖：
    - `UserAuthenticationMethodProfileServiceTest`
    - `MultiAuthenticationProviderTest`
    - `SecurityControllerTest` / `SecurityControllerRedirectTest`
    - 与写链直接相关的 `UserServiceImplTest` / `TenantServiceImplTest` / `SecurityServiceImpl*`（按改动范围选择）
  - 必须覆盖“允许路径 + 拒绝路径 + 平台/租户作用域差异”。

- **新模型运行时强约束（CARD-09A 数据面 + CARD-13A 读侧）**
  - production runtime 主链只允许读取 `user_auth_credential + user_auth_scope_policy`，不再允许旧表 fallback 参与鉴权。
  - `scope_key` 必须统一为：`GLOBAL` / `PLATFORM` / `TENANT:{id}`；读写、回填脚本、迁移脚本不得各写一套格式。
  - **读侧（CARD-13A 起）**：认证主链只查询与当前激活作用域一致的**单个** `scope_key`（平台登录 `PLATFORM`、租户登录 `TENANT:{id}`、仅全局会话 `GLOBAL`），**不再**在运行时做「先 `PLATFORM`/`TENANT` 再合并 `GLOBAL`」的桥接顺序。数据侧应在各 `scope_key` 上具备完整策略行；存量缺口用 Liquibase `135-duplicate-global-auth-scope-policy-card-13a`（或等价）与 `scripts/platform/verify-card-13a-global-auth-scope-policy-rollout.sh` 验收（口径见 `docs/TINY_PLATFORM_TENANT_GOVERNANCE.md` §3.1）。
  - 旧表 `user_authentication_method` 若仍存在，仅允许用于迁移、审计、历史对账，不得作为测试验证“主链读取正确性”的依据。
  - 回归时若发现认证主链重新读取旧表，应按阻断问题处理，而不是再补 compat/fallback 配置。

- **Nightly / real-link（后续补齐）**
  - 在进入 `CARD-09B` 物理删旧表前，至少保留 1 条平台 real-link 和 1 条租户 real-link 覆盖真实登录链路。
  - 该类用例要验证最终业务结果（能否登录、是否触发 MFA、是否拒绝跨租户/错误作用域），不只验证接口 200。
  - 当前已固定的最小真实链路证据：
    - `tiny-platform-ui/e2e/real/platform-vue-login.spec.ts`
    - `tiny-platform-ui/e2e/real/mfa-login-flow.spec.ts`
  - `tiny-platform-ui/e2e/real/tenant-create-wizard.spec.ts`（平台管理员向导创建租户主链）

## 2. tiny-platform 测试分层

### 2.1 单元测试

适合：
- 纯业务规则
- DTO 校验注解
- exception factory / errorCode 映射
- composable / store / adapter

要求：
- 不连真实外部依赖
- 失败时能直接定位到一个逻辑点
- 命名说明场景和预期

### 2.2 组件测试

适合：
- 按钮禁用态
- 表单校验
- 权限可见性
- 确认弹层
- 列表筛选、分页、弹窗流程

要求：
- 通过真实 DOM 交互驱动
- 不得绕过 disabled 按钮
- stub 必须保留 `disabled`、`loading`、`v-model`、confirm 语义

### 2.3 集成测试

适合：
- Controller 到 DB
- 事务、状态机、Repository 查询
- Spring 配置装配
- 多租户过滤和拒绝路径

要求：
- 尽量少 mock
- 明确事务边界和数据构造方式
- 依赖 MySQL 语义时不能只用 H2

### 2.4 E2E / Smoke

适合：
- 关键用户闭环
- 真实认证链路
- 真实租户上下文
- 编排型状态收敛
- 跨模块主路径

要求：
- 先定义环境等级
- 先定义 seed/reset
- 先定义身份来源
- 断言用户可观察结果

## 3. E2E 分类标准

### 3.1 `mock-assisted UI`

特点：
- 页面是真实页面
- 允许 mock first-party API
- 目标是验证前端交互和请求契约

适用：
- 页面回归
- 表单交互
- 按钮门禁
- 列表/弹窗行为

不适用：
- 验证真实认证
- 验证真实租户隔离
- 验证真实数据库约束
- 验证真实编排收敛

### 3.2 `isolated real-link`

特点：
- 前端、后端、数据库、认证链路都是真实的
- 环境可重置
- 允许隔离第三方外部依赖，但必须写清 mock 边界

适用：
- OIDC / MFA
- Session/JWT 切换
- 租户隔离
- 调度/工作流/统计 DAG
- 插件装载

强约束：
- 不得用 `page.route()` 替代 first-party 业务 API
- `storageState` 必须来自真实登录 setup

### 3.3 `shared-env smoke`

特点：
- 使用共享测试环境
- 只跑少量高价值路径
- 要尽量幂等和低副作用

适用：
- 只读验证
- 轻量写操作 smoke
- 发布后核验

### 3.4 `nightly/full-chain`

特点：
- 可以更慢
- 跨模块
- 覆盖真实长链路
- 必须有 trace、日志和 seed 产物

适用：
- 发布前全链路
- 插件编排
- 真实异步状态收敛

## 4. E2E 必填元信息

每条 E2E 或每个 E2E 套件至少写清：

- 环境等级：`mock-assisted UI` / `isolated real-link` / `shared-env smoke` / `nightly/full-chain`
- 依赖服务：前端、后端、数据库、Redis、OIDC、MQ 等
- 身份来源：测试用户、测试租户、测试 client、MFA secret 从哪里来
- seed/reset：用什么 SQL、fixture、脚本初始化和清理
- 允许 mock 的边界：哪些是 third-party，哪些绝对不能 mock
- 关键断言：用户看见什么、状态怎么变、哪些拒绝路径必须出现

如果这些信息写不清，这条 E2E 不能算“可维护”。

## 5. 认证与租户 E2E 标准

### 5.1 必测身份矩阵

至少覆盖：
- `e2e-user`：普通用户
- `e2e-tenant-admin`：租户管理员
- `e2e-deny`：已登录但无权限
- `e2e-cross-tenant-deny`：已登录但访问其他租户应失败
- `e2e-mfa-user`：启用 TOTP

### 5.2 必测主题

至少保留一条 real-link E2E 覆盖：
- 登录成功
- 登录拒绝
- MFA 二次验证
- 租户拒绝或跨租户拒绝
- Session / JWT / OIDC 相关真实链路中的至少一种

如果 real-link 依赖 setup helper 组装多身份环境变量或 auth-state，还必须补对应的单元回归测试，锁住：
- 身份切换时的环境变量覆盖顺序
- 主身份与次身份之间的 secret / one-time code 不串用
- storageState 输出路径与身份绑定关系

### 5.3 禁止做法

- 手写 JWT 冒充真实登录
- 直接写 cookie 或 `localStorage` 冒充认证完成
- 用个人账号或共享管理员账号跑自动化
- 把权限超大的单一 client 用到所有测试

## 6. 编排型业务测试标准

适用模块：
- scheduling
- workflow
- 统计 DAG
- 任务编排
- 有依赖图、状态机、异步收敛的业务

### 6.1 最低拓扑覆盖

至少覆盖：
- 并行分叉后归并
- 串行推进
- 失败后重试
- 取消或停止
- 暂停/恢复中的至少一条

### 6.2 最低作用域覆盖

如果系统存在层级操作，必须分别验证：
- 全局级
- 单次运行级
- 节点级

禁止把：
- 全局 stop 测成单次 run stop
- node retry 测成 run retry
- run 级操作误测为 DAG 级操作

### 6.3 断言要求

不要只断言“任务成功了”，还要断言：
- 节点释放顺序
- 中间状态
- 最终状态
- 失败收敛
- 历史/审计/统计是否一致

## 7. Vue 前端测试标准

### 7.1 组件测试必须验证

- 按钮可见性与禁用原因
- 加载态
- 错误提示
- 提交参数
- 路由跳转
- confirm 后才触发的动作

### 7.2 组件测试禁止

- `wrapper.vm` 直接改内部状态去覆盖用户不可达分支
- 手工 `$emit('click')` 到真实 disabled 的按钮
- 过度简化 Ant Design Vue stub，导致失真

### 7.3 什么时候升级成 E2E

出现以下任一情况，就不应只停留在组件测试：
- 真实登录或路由守卫参与
- 真实租户上下文参与
- 页面依赖后端状态收敛
- 页面语义依赖真实编排结果

## 8. 后端测试标准

### 8.1 Service / Repository

必须覆盖：
- 正常路径
- 边界条件
- 异常路径
- 权限/租户拒绝
- 并发或幂等中的至少一类

### 8.2 DTO / model / exception

允许补测试，但必须验证至少一项：
- 校验注解
- 默认值
- 序列化格式
- 生命周期回调
- errorCode 映射

不允许只测：
- getter/setter
- builder 存取
- 无语义的 `equals/hashCode`

### 8.3 MySQL / migration

以下变更必须有真实数据库验证：
- 唯一约束
- 索引
- JSON 列
- native SQL
- Liquibase/Flyway 迁移
- 方言相关锁和并发语义

## 9. CI 对接标准

### 9.1 本地

只跑快速链路：
- format
- lint
- typecheck
- unit
- 改动范围内的快速组件/集成测试

### 9.2 PR

必须：
- build / compile
- unit
- frontend typecheck
- changed-scope integration
- 必要时一条 smoke 或模块级 real-link E2E
- PR 描述通过 [validate-pr-description.yml](../.github/workflows/validate-pr-description.yml) 校验

豁免机制：
- 仅特殊场景可申请 PR 描述门禁豁免
- 需要在 PR 描述中填写“门禁豁免”章节
- 需要关联对应 waiver issue
- 需要维护者添加标签 `ci-pr-description-waived`
- 需要 reviewer 在 PR 评论或 APPROVED review 中显式写出 `Waiver-Approved: #issue`
- 需要写清豁免原因、补跑计划和批准依据

不应：
- 把 full-chain 全量 E2E 全塞进 PR 必跑
- 把需要专用测试身份、专用数据库、MFA secret 的 real-link 套件直接混进默认快速链路

### 9.3 Nightly / main

必须：
- 真实数据库兼容
- 较慢的集成/契约/安全扫描
- real-link 或 full-chain E2E
- trace / screenshot / 视频 / seed 日志

认证授权主线（当前最低建议）：
- 将 `e2e/real/active-scope-session.spec.ts` 纳入 Nightly real-link 门禁；该用例覆盖 BFF Session active-scope 写链：`tokenRefreshRequired=false`、不请求 `/oauth2/**`、写后仍由同一 HttpOnly Session 读取当前用户。
- 该用例应使用 globalSetup 派生的租户态 **Session-only** storageState（`e2e/.auth/scheduling-user.json`）；storageState 必须有 HttpOnly `JSESSIONID` 且不得出现 `oidc.user:*`、access/refresh token。平台态身份仍会因缺失租户 `activeTenantId` 造成前提错误。
- `platform-vue-login.spec.ts` 与 `session-management-pages.spec.ts` 负责锁定真实登录、Session id 轮换、同源业务闭包、无 Authorization/token storage、CSRF logout 和旧 Session 失效；不得再用 Bearer 兼容用例替代 Web 默认主链证据。
- Nightly real-link 运行前必须满足授权 schema 基线：数据库存在 `role_permission` 表；`ensure-scheduling-e2e-auth.sh` 不再回退 `role_resource`。若缺失基线，workflow 应在执行 E2E 前 fail-fast 并输出迁移提示。

建议：
- real-link E2E 使用独立 workflow，入口至少包含 `workflow_dispatch` 和 `schedule`
- workflow 开始时显式检查必需 secrets/自动化身份，缺失时快速失败并输出修复提示
- 对共享测试库中的历史兼容策略要有明确退役窗口；当 schema 基线在 CI 强制后，应移除旧模型 fallback 并保持文档同步。
- setup helper 的纯逻辑回归仍然留在普通 unit test 中，和 PR 一起跑

### 9.4 失败输出

必须让人看得出是：
- 代码失败
- 环境失败
- 身份/权限失败
- seed/reset 失败

## 10. AI 工具协作模板

适用于 Codex。

### 10.1 让 AI 补测试时，至少给出这 6 项

1. 改动目标
2. 风险边界
3. 需要补的测试层级
4. 是否需要真实链路
5. 身份与租户要求
6. 禁止偷懒的方式

### 10.2 可直接复用的提示词骨架

```text
请为 tiny-platform 的这次改动补测试，并遵守项目 testing playbook 与 .agent/src/rules/**：

变更点：
- ...

风险点：
- 权限 / 租户 / 事务 / 编排 / MySQL / OIDC / MFA / 插件

必须补的测试层级：
- 单元 / 组件 / 集成 / real-link E2E

额外要求：
- 不要为了 coverage 绕过真实 UI 可达路径
- 不要新增纯 getter/setter 测试
- 如果是编排型业务，必须覆盖并行归并、串行推进或失败重试中的相关场景
- 如果是 real-link E2E，不要 mock first-party API
- 如果改动涉及动态路由 / 菜单入口 / 路由守卫，必须单独说明菜单点击路径与 direct deep-link / 刷新路径各自如何验证
- 如果改动涉及第三方组件高阶行为（如 a-table 树表展开、受控弹层、表单 finish），必须说明测试替身如何保持与真实 props / emits 契约一致

交付物：
- 测试文件清单
- 执行命令
- 还未覆盖的剩余风险
```

## 11. 提交前检查单

- 测试层级是否和风险匹配
- 是否有真实拒绝路径
- 是否验证了租户边界
- 是否验证了用户可观察结果
- 是否验证了菜单点击路径和 direct deep-link / 刷新路径
- E2E 是否写清环境等级和 seed/reset
- 是否误用 mock 替代了真实链路
- 是否新增了低价值 coverage 测试
- CI 命令是否可执行

## 12. 推荐落地路径

1. 先补单元和组件测试，锁住纯逻辑和 UI 门禁。
2. 再补集成测试，锁住事务、Repository、权限、租户。
3. 最后补最少量但最高价值的 real-link E2E。
4. full-chain 场景下沉到 Nightly，不污染默认快速反馈链路。
