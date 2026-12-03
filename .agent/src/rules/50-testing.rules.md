# 50 测试规范

## 适用范围

- 适用于：`**/*Test.java`、`**/*Tests.java`、`**/*IT.java`、`**/__tests__/**`、`**/*.spec.{js,ts,jsx,tsx}`、`**/*.test.{js,ts,jsx,tsx}`、`**/*.cy.{ts,tsx}`、`**/*.e2e.{ts,tsx}`、测试相关文件
- 不适用于：CI/CD 编排、发布审批、部署策略（见 `58-cicd.rules.md`）

## 总体策略

### tiny-platform 本地 dev 验收（优先于历史自举/隔离库说明）

- 本地业务验收使用 IDEA DEBUG 启动的 dev 后端、`tiny-platform-ui npm run dev` 前端及 dev 实际配置的本机 `tiny_web`。先核验运行进程、profile、数据库名与服务器标识，不得只按脚本变量推定目标。
- 禁止默认创建 `tiny_web_*`、`tiny_ci_*`、`tp_example_*`、`tp_pbac_*` 等库替代 dev 验收；禁止另起 JAR/9010/5175 验收服务替代 IDEA 与正常前端。既有服务由唯一生命周期拥有者管理。
- 测试前记录本轮数据标识、原值、预期变更和恢复方式；已有业务数据不作为可随意清空的夹具。事务内测试使用事务回滚；HTTP/UI、跨事务、异步写入必须通过业务接口补偿恢复、清理本轮新增数据并查询核验，不能声称测试线程回滚覆盖已提交请求。
- 必要的安全/业务审计保留并标注测试来源；正式 Liquibase 结构迁移不作为测试数据回滚。并发修改导致基线漂移时停止恢复，禁止覆盖他人修改；恢复失败即验收未闭环，不得只因 finally 已运行而报告清理成功。
- 禁止将会建库/删库、清表、Hibernate create-drop、故障注入的独立 MySQL 测试直接改为连接 `tiny_web`。确需隔离环境的破坏性验证须先说明并取得针对性确认；CI 隔离测试必须明确独立环境，不能作为本地业务验收结果。
- 禁止默认保留诊断库或使用无限期 KEEP/RETAIN 开关规避收尾；例外须有明确范围、期限和精确清理回执。不得为执行清理脚本而重建已删除的旧测试库。

1. **分层测试**：按目标拆分单元、组件、集成、契约、端到端测试，避免所有验证堆在同一层。
2. **快速反馈优先**：默认本地和 PR 快速链路只跑可自举、可重复、定位清晰的测试。
3. **风险驱动自动化**：安全、权限、多租户、数据库迁移、插件边界等高风险变更优先自动化回归。

---

## 禁止（Must Not）

### 1) 分层与门禁

- ❌ 用一次手工验证替代应自动化回归的 bug 修复、核心业务逻辑或高风险变更。
- ❌ 将单元测试、集成测试、E2E 混成同一套大而慢且难定位问题的测试集合。
- ❌ 将依赖真实 MySQL / Redis / MQ / 外部网络的测试直接混入默认 `mvn test`、`npm run test`、`npm run test:unit` 等快速反馈链路。
- ❌ 因测试不稳定而长期保留 `@Disabled`、`it.skip`、`test.skip`、`test.only`、`describe.only`。

### 2) 数据与稳定性

- ❌ 使用生产数据或共享环境中的脏数据作为测试输入。
- ❌ 测试依赖当前时间、随机数、系统时区、系统语言、端口占用、共享外部状态而不做控制。
- ❌ 测试用例之间相互依赖（执行顺序影响结果）。
- ❌ 异步测试没有超时上限、结束条件或重试边界。
- ❌ 对同一 Maven 模块（如 `tiny-platform-boot`）并发执行 `compile`、`test`、`package` 等会共享 `target/` 的命令；这类 `NoSuchFileException` / 半写入 `.class` 属执行噪声，不得直接当作代码回归结论。
- ❌ 为了读取本地测试凭证或启动路径，直接 `cat ~/.zprofile`、`cat ~/.zshrc`、`cat ~/.bashrc` 或把 shell 初始化文件内容打印到日志。

### 3) 实现质量

- ❌ 只有“跑通”没有断言的测试。
- ❌ 测试代码承载复杂业务逻辑，导致测试本身难以审查和维护。
- ❌ 前端测试只保留快照而不验证关键交互、权限状态、表单校验、请求行为。
- ❌ 将 MySQL 方言兼容性、Liquibase/Flyway 迁移、索引/唯一约束行为只交给 H2、mock 或纯内存替代验证。
- ❌ 通过 `wrapper.vm`、`vm.$emit(...)`、直接调用私有方法、强行改内部状态等方式去覆盖真实用户在 UI 中不可达的分支；除非第三方组件限制导致无法用真实交互表达，并且测试中必须明确说明原因。
- ❌ 为了抬高 coverage 新增纯 getter/setter、纯 POJO、纯 Lombok/record 访问器测试；这类测试如果不验证校验约束、默认值、序列化、生命周期回调或兼容性契约，就不应添加。
- ❌ 端到端或组件测试绕过真实的禁用态、确认弹层、权限门禁、租户门禁，导致“测试可操作但用户不可操作”。
- ❌ 对 Ant Design Vue / 第三方组件写失真 stub：生产代码依赖的是顶层 props / emits / slot / render 回调，测试却简化成另一套结构（例如把 `a-table` 的顶层 `expand` / `expandedRowsChange` / `expandIcon` 语义偷换成自造 `expandable` 对象），导致单测通过但运行时失效。

### 4) E2E 设计与真实链路

- ❌ 将 UI 组件测试、接口集成测试、真实链路 E2E 混称为同一种“E2E”，导致环境、门禁、失败定位和维护责任不清。
- ❌ 在目标是验证真实前后端联动、真实认证链路、真实租户上下文、真实数据库语义时，继续用 `page.route()`、伪造 JWT、伪造 `localStorage/sessionStorage`、手工塞 `storageState` 来替代真实链路。
- ❌ E2E 没有明确说明自己属于哪一类：mock-assisted UI、isolated real-link、shared-env smoke、nightly/full-chain。
- ❌ E2E 依赖不可重置的共享脏数据、人工手工前置步骤、个人账号状态或不受控的外部环境漂移。
- ❌ 用“接口返回 200”代替对用户可观察结果的断言，如页面状态、列表变化、错误提示、最终状态收敛、审计记录或下载结果。
- ❌ 在真实链路 E2E 中只验证 happy path，不覆盖关键拒绝路径、失败路径、取消路径、幂等或重复点击路径。
- ❌ 在 tiny-platform 本地验证中，把脚本 **exit 2**（环境前置未满足）误报为“代码失败”；`verify-platform-dev-bootstrap.sh` / `verify-platform-local-dev-stack.sh` 的 `exit 2` 只能记为环境缺口。
- ❌ 修复真实页面的首个 401/403 后只重跑单用例或只确认页面能打开；串行套件的早期失败可能跳过后续接口，必须继续跑完目标模块和 full-chain 才能宣称闭环。
- ❌ 用放宽表格 locator、忽略隐藏测量行或只等待 DOM 渲染来掩盖页面业务 API 已 403；UI 定位器修复与认证/权限失败必须分别证明。
- ❌ Session-only real-link 的 setup、fixture 或 spec 从 `oidc.user:*` / storageState 提取 access token 后发送 Bearer，或在 token 缺失时 `skip`；控制面准备也必须使用独立的 HttpOnly Session 登录态与 CSRF，并在身份不完整时 fail-fast。

---

## 必须（Must）

### 1) 测试分层

- ✅ 单元测试：领域逻辑、工具类、Service 纯逻辑、前端 composable、Pinia store、表单校验函数必须优先使用单元测试验证。
- ✅ 组件测试：Vue 组件、复杂表单、权限驱动 UI、交互状态切换必须使用组件测试或前端单测覆盖关键行为。
- ✅ 集成测试：跨模块协作、数据库访问、控制器到持久层链路、Spring 配置装配等改动必须提供集成测试。
- ✅ 契约测试：API 响应结构、插件扩展点、消息体、第三方集成协议发生变化时，必须提供兼容性验证。
- ✅ 冒烟 / E2E：影响关键用户路径的改动必须补充冒烟或端到端验证，至少覆盖登录、权限校验、租户上下文、关键提交链路中的相关场景。

### 2) 变更与测试责任

- ✅ 修复 bug / 新增逻辑必须提供自动化测试；仅文档、纯文案、纯样式微调等低风险改动才可只写明确验证步骤。
- ✅ 涉及数据库查询、事务、MySQL 方言、Liquibase/Flyway 迁移、索引/约束行为的改动，必须提供真实数据库验证方案。
- ✅ 凡任务触及 `db/changelog/**`、`db.changelog-master.yaml`、`api_endpoint` / `menu_permission_requirement` / `role_permission` 回填、权限 seed、菜单 seed、DDL、唯一键、索引、nullable、generated column，完成条件必须至少包含一次真实 `SpringLiquibase` 执行路径验证（例如 `verify-platform-local-dev-stack.sh`、`verify-platform-dev-bootstrap.sh` 或直接启动应用让 Liquibase 跑过）；只跑单测/集测/静态检查不算完成。
- ✅ 涉及认证、权限、租户隔离、幂等性、插件边界的改动，必须至少覆盖“允许路径 + 拒绝路径 + 回归场景”。
- ✅ 测试类型必须与风险匹配：纯逻辑问题补单元测试，跨边界问题补集成测试，关键用户路径补冒烟/E2E。
- ✅ 每个缺陷关闭前都必须有可重复执行的回归验证，优先自动化而不是依赖口头确认。
- ✅ 一旦修改后端 DTO、兼容字段语义、写链主入口或接口请求契约，必须在同一变更中同步更新受影响的测试替身、现有定向测试、前端请求类型/适配层与最小组件测试；不得留下“主链已改、老测试仍红”或“运行时偷偷透传未声明字段”的状态。
- ✅ 同一修复若从 `sb4` 回补到 `sb3`，必须在 `sb3` 目标分支重新执行与改动范围匹配的最小验证；不能把 `sb4` 的通过结果直接当成 `sb3` 维护回补已验证。

### 3) 测试用例设计

- ✅ 测试命名必须清晰表达场景与预期，推荐格式：`方法或行为_场景_预期结果`。
- ✅ 测试结构必须遵循 AAA 或 Given-When-Then；每个测试方法只验证一个主要行为。
- ✅ 测试断言必须显式验证结果、异常、状态变化或副作用，不能只验证“无报错”。
- ✅ 用例至少覆盖正常路径、边界条件、异常路径；高风险逻辑还必须覆盖权限、租户、幂等、并发或重复提交等关键约束。
- ✅ 前端测试除断言渲染结果外，还必须验证事件触发、禁用态、加载态、错误提示、路由跳转或请求参数等关键行为。
- ✅ 组件测试必须优先通过用户真实可触发的路径驱动：点击、输入、选择、确认、路由跳转、请求回调；如果某个按钮在真实界面中是 disabled，测试应断言禁用原因，而不是手动触发其事件。
- ✅ stub / mock 必须保留关键交互语义，至少包括：`disabled`、`loading`、`v-model`、`confirm`、路由跳转、错误提示；不能把关键门禁语义在测试替身里抹掉。
- ✅ 如果页面依赖第三方组件的特定 props / emits 契约（如 `a-table` 的树形展开、懒加载、受控展开、`expandIcon` 回调），测试替身必须镜像**同一层级、同一命名、同一触发时机**；不能为了省事改成另一套测试专用接口。
- ✅ 为提升覆盖率新增的 DTO / model / exception 测试，必须至少验证以下之一：校验注解、默认值、格式化/序列化约定、实体生命周期回调、异常 errorCode 映射；不能只覆盖访问器。
- ✅ 对编排型业务（如调度 / 工作流 / 统计 DAG / 任务编排）必须覆盖拓扑语义，而不是只覆盖接口名：至少验证一条并行分叉后归并、一条串行推进，以及一条失败后重试 / 取消 / 暂停恢复路径，并断言节点释放顺序与最终状态。

### 4) 测试数据与环境

- ✅ 测试必须固定时钟、随机种子、时区、语言环境或显式隔离相关影响因素。
- ✅ 测试数据必须通过 Builder、Factory、fixture、`@Sql`、测试脚本等方式显式构造，并在测试后清理。
- ✅ 测试数据清理是**必要步骤**，不是可选收尾；凡测试、setup、seed、fixture、auth-state 生成器或辅助脚本向真实数据库、共享库、共享租户、对象存储、队列或本地共享状态写入数据，都必须提供对称清理，并把清理路径纳入测试实现或受控脚本。
- ✅ 清理必须自动化且可重复：优先在 `finally`、`@AfterEach`/`@AfterAll`、suite teardown、`globalTeardown` 或幂等 cleanup 脚本中完成；不能把“测试结束后人工清库”当作默认流程。
- ✅ 数据清理的范围必须覆盖**整个数据库模型中的测试副产物**，而不只是用户、角色或租户主表；凡测试写入的关联表、约束表、membership、权限绑定、运行态实例、历史表、审计日志、中间表、字典/配置投影或模块实例数据，都必须按外键依赖顺序纳入对称清理。
- ✅ 对共享真库/real-link 的残留治理，必须提供统一入口脚本用于审计与门禁；当前 tiny-platform 基线入口是 `scripts/platform/verify-test-db-residuals.sh`，它负责编排模块级 cleanup/verify 脚本，而不是要求使用者手工逐个脚本拼装。
- ✅ 长期保留的自动化身份必须显式进入 keep-set / allowlist（来自环境变量、受控配置或文档声明）；残留审计脚本不得把“当前仓库已知长期自动化身份”误报成 stale 数据，也不得因为本地未显式导出该身份就默认将其视为可回收。
- ✅ 只有在明确需要保留现场排查问题时，才允许通过显式开关跳过自动清理；默认必须清理，且跳过清理时必须在日志/输出中说明原因与保留范围。
- ✅ 默认快速测试链路必须可在干净工作区自举运行，不依赖开发者本地手工准备的数据库状态。
- ✅ 慢测试、外部依赖测试、真实基础设施测试必须通过 tag、profile、独立任务或独立 CI job 隔离。
- ✅ 数据库行为确实依赖 MySQL 方言时，必须使用真实 MySQL、Testcontainers 或 CI 提供的等价服务验证；H2 仅可用于方言无关场景。
- ✅ dev 验收与自举遵循本文件首节。后台编译和测试不得与 IDEA 同时改写共享 `target`。
- ✅ 需要读取本机已导出的凭证或路径时，只允许通过**白名单环境变量**读取（例如 `DB_PASSWORD`、`DB_HOST`、`DB_PORT`、`DB_NAME`、`DB_USER`、兼容别名 `E2E_DB_*`、`MYSQL_BIN`、`MYSQL_START_CMD`、`FRONTEND_START_CMD` 等）；读取方式应为 login shell 子进程中的 `printenv` 或等价白名单提取，不得打印 shell 配置全文。
- ✅ `verify-platform-dev-bootstrap.sh` / `verify-platform-local-dev-stack.sh` 的结果语义必须按退出码区分：
  - `0`：验证通过
  - `1`：前置满足，但验证失败
  - `2`：环境前置未满足（非代码失败）
  - 未执行：脚本未运行，不得写成“已验证”
- ✅ 若通过直接启动 `target/classes` / jar / IDE run configuration 验证 Liquibase，必须确认运行产物实际包含最新 changelog 资源；只改 `src/main/resources` 但未同步到启动产物，不得写成“已验证启动通过”。
- ✅ 同模块 Maven 门禁顺序执行；`scripts/platform/mvn-platform-boot-gate-sequential.sh` 针对 `tiny-platform-boot`。其他模块明确选择实际 Maven 模块。需重新生成覆盖率证据时，只清理本轮受管产物。

### 5) 测试身份与账号

- ✅ 集成测试、冒烟测试、E2E、需要经过真实认证链路的自动化测试，必须使用专用自动化账号、专用测试租户、专用 OAuth 客户端或等价测试身份。
- ✅ 自动化测试身份必须与测试目标匹配，至少覆盖：普通用户、租户管理员、无权限或拒绝用户、跨租户拒绝用户；启用 MFA 的场景还必须覆盖 MFA 用户。
- ✅ 测试账号、测试密码、TOTP secret、client secret、测试租户 ID 等敏感值必须来自测试环境种子数据、CI secret 或受控配置，不能硬编码在测试代码和仓库明文文件中。
- ✅ 自动化测试身份必须可初始化、可重置、可重复使用；测试结束后不应留下污染后续执行的状态。
- ✅ 禁止使用开发者个人账号、共享人工管理员账号、生产账号或生产租户进行自动化测试。
- ✅ 集成测试临时账号必须与 Seed/E2E 账号命名空间隔离；清理资格由“受控前缀白名单 + `_user_` 结构约束”决定，禁止用模糊匹配推断删除资格。
- ✅ 涉及真实 MySQL 的集成测试在创建临时账号时，必须在 `finally` 做回收；共享库清理脚本仅作为兜底，不可替代测试内清理。
- ✅ 维护测试账号命名与清理规则时，必须区分“现状兼容口径”和“未来推荐规范”；新增前缀时需同步更新测试代码、清理脚本与统计校验脚本。

### 6) E2E 设计要求

- ✅ 每条 E2E 必须明确所属层级，至少标明以下之一：`mock-assisted UI`、`isolated real-link`、`shared-env smoke`、`nightly/full-chain`。
- ✅ E2E 必须在用例文件、README、测试命令或配置中说明以下信息：环境来源、身份来源、数据 seed/reset 方式、依赖的后端/数据库/认证链路、允许的 mock 边界。
- ✅ 真实链路 E2E 必须优先验证用户最终可观察结果：页面状态变化、权限拒绝、租户隔离、提交成功后的列表/详情变化、任务最终状态、审计/历史记录，而不是只断言网络请求发出。
- ✅ 当目标是验证真实前后端联动、真实认证、真实租户、真实数据库语义时，必须走真实链路；此时对 first-party 业务 API 不得再用 `page.route()` 替代。
- ✅ E2E 所需 seed/reset 必须幂等、可重复执行；测试运行前后的环境状态必须可预测。
- ✅ 涉及长流程、异步编排、状态机收敛的 E2E，必须断言中间关键状态与最终状态，而不是只等待最后一个 toast。
- ✅ E2E 必须对关键高风险路径补拒绝场景或失败场景，至少覆盖权限拒绝、租户拒绝、重复提交、取消/回滚/恢复中的相关一类。
- ✅ 如果使用 `storageState`、cookie 预置、session 预置，它们必须来源于真实登录 setup，而不是手写伪造状态；当测试目标本身是登录/MFA/OIDC 时，必须直接覆盖真实登录步骤。
- ✅ 真实认证链路的 helper、setup script、seed script、auth-state 生成器一旦引入多身份、多租户、TOTP/MFA 环境变量覆盖，必须补单元回归测试，至少锁住：主身份与次身份 secret / one-time code 不串用、输出状态文件不串用、缺失配置时失败信息明确。
- ✅ 首绑 MFA、post-login 安全中心、OIDC callback 相关 real-link 测试必须遵循真实页面契约：优先通过页面可见信息或浏览器已认证 session 调 first-party API，不能假设 `localStorage` 中的 OIDC token 一定已经存在。
- ✅ 如果本地 real-link / smoke / dev-stack 验证需要自动拉起 MySQL、后端或前端，脚本必须在拉起后做**二次健康检查**；“启动命令返回 0”本身不算验证通过。
- ✅ 本地验证必须明确唯一的服务生命周期拥有者：若 dev-stack 脚本在退出时自动清理它启动的后端/前端，后续 Playwright 不得继续设置 `E2E_SKIP_WEBSERVER=true` 假设服务仍存活；应显式保持服务进程，或让 Playwright 自行托管并重新执行 readiness。`connection refused` 必须先归类为编排/环境失败，不能伪装成业务回归。
- ✅ real-link `globalSetup` / seed / helper 若会通过 `/sys/tenants` 或等价入口动态创建生成型测试租户（如 `E2E租户(...)`）与 `e2e_init_*` 初始管理员，必须提供**对称治理链**：跑前幂等清理、跑后 teardown 回收、失败时 `fail-on-stale` 审计；不能只做创建不做回收。
- ✅ 双租户 real-link 必须比较“派生后的实际主租户 code”与第二租户 code 并 fail-fast，不能只比较原始 `E2E_TENANT_CODE`；两套 storageState 指向同一租户时不得报告跨租户隔离已验证。
- ✅ 可重复 E2E 的测试数据生成必须同时满足数据库唯一键、字段长度和清理命名约束；清理后会重建的资源不得跨测试运行复用同一个幂等键，派生用户名不得因截断公共前缀而碰撞。
- ✅ 自动治理的删除范围必须保守且可解释：优先针对“生成型租户 + `e2e_init_*` + keep 用户挂在生成型租户上的 stale membership”执行自动清理；固定 real-link 身份（长期保留的 `e2e_*` 主账号）默认不纳入自动删除，除非文档与脚本显式声明。
- ✅ real-link E2E 的最终通过依据必须优先使用稳定证据：真实网络链路、持久化后的 API 结果、稳定页面状态、modal/路由收敛、trace 或 storageState；短暂 toast、壳页标题、瞬时文案只能作为辅助信号，不能单独充当唯一成功断言。
- ✅ 通过菜单、路由壳、懒加载页面进入目标页的 E2E，必须显式等待菜单/路由 ready，再执行点击、跳转或断言；不要在同一用例里混用“直接深链 `goto`”与“菜单点击”去赌时序。
- ✅ 页面进入会并发等待多个关键 API 时，每个 method/path 必须有独立、有限的等待边界和可读失败信息；禁止只用一个无端点上下文的 `Promise.all(waitForResponse...)` 一直耗尽整条 test timeout。失败输出至少要能区分“未发出”“已发出未响应”“返回非 2xx”，并指出具体 endpoint。
- ✅ Token -> Session/Cookie、认证守卫或 endpoint requirement 改动的真实 E2E 必须覆盖：真实登录（含需要时的 MFA）→ `HttpOnly` Session Cookie → `/sys/users/current`/菜单 → 目标业务页全部关键请求 → 至少一个业务结果 → logout 后旧 Session 拒绝；同时断言业务请求无 `Authorization`、storageState 无 access/refresh token、unsafe method 有 CSRF。
- ✅ 真实页面权限回归必须在网络层先断言没有预期外 401/403 和 `/exception/403` 跳转，再断言表格、弹窗或业务结果；Ant Design Table 行定位必须排除 `tr.ant-table-measure-row`、`[aria-hidden=true]` 等测量/隐藏行，但不得用该排除规则绕过空数据或接口失败。
- ✅ 403 回归必须保留并关联三类证据：浏览器失败 method/path 与 trace/截图、后端同一 `traceId` 的守卫 reason/candidate 信息、数据库中对应 `api_endpoint`/requirement/permission/role binding 记录；没有这些证据不得猜测是 token、路由或缓存问题。
- ✅ 新增或修改受 `ApiEndpointRequirementFilter` 保护的 Controller mapping、`api_endpoint` 或 requirement 时，必须运行 `bash scripts/platform/verify-api-endpoint-controller-drift.sh`；未登记映射、同 scope 运行时等价重复、缺主 permission/requirement 均须 fail-closed，精确基础设施豁免必须锁定 method + path，禁止扩大为目录通配。
- ✅ 数据库迁移、权限 seed 或 endpoint carrier 在应用启动后发生变化时，必须重启后端或执行受控缓存失效，并确认当前进程使用预期 commit、profile、配置与最新 changelog；旧进程/旧 `target/classes` 的结果不得作为当前代码结论。
- ✅ 本地 full-chain 与 GitHub Nightly/fresh DB 是两份独立证据：本地必须证明开发拓扑真实可用，CI 必须证明干净环境可自举；任一未执行、exit 2、被 skip 或红灯时都不得报告“全量真实 E2E 全绿”。

### 7) 前端测试要求

- ✅ 前端业务逻辑必须尽量下沉到 composable、store、service 或纯函数中，保证可测试性。
- ✅ 修改 composable、Pinia store、路由守卫、权限判断、复杂表单状态机、请求适配层时，必须补前端自动化测试。
- ✅ 关键页面交互不能只依赖 `vue-tsc`、ESLint 或人工点点看；类型正确不等于行为正确。
- ✅ 前端异步测试必须控制定时器、网络请求和异步刷新机制，避免依赖真实后端或偶发时序。
- ✅ 前端组件测试应优先断言“用户看到什么、能点什么、点了以后会发生什么”，而不是断言组件私有实现细节。
- ✅ 使用 Ant Design Vue、Element Plus 等组件库时，测试替身必须保留组件的关键禁用/确认/表单提交语义；如果替身过度简化导致路径失真，应改用更真实的 stub 或补 E2E。
- ✅ 修复第三方组件接入问题时，至少要补一条“运行时契约回归测试”：锁住真实 prop / event 接法、关键请求是否发出、关键状态是否收敛；如果该问题只能在真实浏览器里暴露，还必须补一次真实页面验证结论。
- ✅ 前端测试依赖 `matchMedia`、`ResizeObserver`、`IntersectionObserver`、`scrollTo` 等浏览器 API 时，必须在共享 setup 中提供对 `restoreMocks` / `resetMocks` / `unstubAllGlobals` 仍稳定的 shim；不能让第三方库在 CI 中因为监听器方法被还原而间歇失败。

### 8) 测试审查清单

- ✅ 新增测试是否覆盖真实可达路径，而不是测试专用捷径。
- ✅ 新增测试是否验证了业务约束、权限、租户、状态机、拓扑语义或兼容性契约，而不是只验证访问器。
- ✅ 新增测试失败时是否能清楚说明哪条业务语义被破坏。
- ✅ coverage 提升是否来自高价值路径，而不是低价值机械覆盖。
- ✅ 若本次改动触及 Liquibase / seed / `api_endpoint` / `menu_permission_requirement` / `role_permission` / DDL，是否已经跑过至少一条真实 `SpringLiquibase` 执行路径，而不是只停留在定向测试。
- ✅ E2E 是否写清了环境类别、seed/reset、身份来源和允许的 mock 边界。
- ✅ 真实链路 E2E 是否避免把 first-party API mock 掉之后仍宣称“端到端验证通过”。
- ✅ 测试写入过的共享数据、真实库数据、派生租户、临时账号、临时角色或 auth-state 副产物，是否已经在测试实现、suite teardown 或受控 cleanup 脚本中被自动回收，而不是依赖人工事后处理。
- ✅ 清理是否覆盖了测试触达的**整条数据链**：不仅删除主体记录，还同步删除关联关系、运行态实例、历史/审计、约束/中间表、派生配置与本地共享状态，避免留下“主表删了但子表/投影还在”的隐性残留。

---

## 应该（Should）

### 1) 覆盖范围

- ⚠️ 关键业务逻辑、Controller、Repository、前端 composable / store / 权限控制代码应保持高覆盖，建议核心路径覆盖率达到 80% 以上。
- ⚠️ 覆盖率只作为辅助信号，不应替代测试分层和关键场景验证。
- ⚠️ 对 bug 修复应优先补“先失败后通过”的回归测试。

### 2) 组织方式

- ⚠️ 单元测试应明显多于集成测试，集成测试应明显多于 E2E，保持测试金字塔。
- ⚠️ 使用参数化测试、表驱动测试覆盖多输入场景，避免复制粘贴大量相似测试。
- ⚠️ 使用测试数据工厂、测试 DSL 或公共 fixture 减少样板代码。
- ⚠️ E2E 应按“最快冒烟 -> 模块关键链路 -> 真实长链路”分层，不要把所有场景都堆到最慢的 full-chain 套件里。

### 3) 前端专项

- ⚠️ Vue 组件测试优先覆盖用户可观察行为，而不是组件私有实现细节。
- ⚠️ 表单、上传、权限控制、租户切换、长列表筛选等关键页面建议提供组件测试或 E2E 测试。
- ⚠️ 前后端接口变化频繁的模块建议补充契约测试或 Mock Server 校验，降低联调回归成本。
- ⚠️ 对复杂组件优先抽出可单测的纯逻辑，再用组件测试覆盖入口和关键交互，避免为了覆盖 UI 分支去绕过真实用户路径。
- ⚠️ 前端测试中的 stub 应尽量最小但语义真实；一旦 stub 让测试可以执行用户实际做不到的动作，应视为无效测试信号。
- ⚠️ 对表格树形展开、路由懒加载、受控弹层、表单提交这类高风险 UI 行为，建议同时保留“组件层契约测试 + 至少一次真实浏览器验证”，不要只信任其一。

### 4) 测试身份治理

- ⚠️ 自动化测试身份建议使用稳定命名和固定职责，如 `e2e-user`、`e2e-tenant-admin`、`e2e-mfa-user`、`e2e-cross-tenant-deny`。
- ⚠️ 测试身份矩阵建议集中维护在种子脚本、fixture 或文档中，避免各测试文件各自散落创建。
- ⚠️ 启用 MFA、OIDC、Session / JWT 切换的模块，建议提供一键初始化测试身份和测试租户的脚本。
- ⚠️ 建议维护独立文档统一定义测试账号分层（Seed/E2E/Integration）、历史兼容前缀白名单、推荐新命名模板及收敛策略。

### 5) 数据库与外部依赖

- ⚠️ Repository/JPA/MyBatis 查询正确性测试，优先使用与生产方言接近的验证方式，而不是默认依赖 H2 代理。
- ⚠️ 外部依赖测试应具备确定性：固定 profile、固定建库脚本、固定初始化方式、固定镜像版本。
- ⚠️ 长耗时测试应独立标记，避免拖慢默认开发反馈链路。

### 6) E2E 专项

- ⚠️ 真实链路 E2E 建议把鉴权 setup、seed/reset、运行用例拆开，避免把环境准备耦合进每条用例。
- ⚠️ 模块级 E2E 应优先覆盖“一个完整业务闭环”而不是大量互相重叠的 happy path。
- ⚠️ 共享环境 smoke 建议只覆盖只读或幂等路径；有副作用的写操作优先放在可重置的隔离环境中。
- ⚠️ 对认证、租户、工作流、调度、插件装载等跨边界场景，建议至少保留一条 real-link E2E，而不是只靠组件测试或 API mock。

---

## 可以（May）

- 💡 视觉回归测试：对高价值页面增加截图比对，但不能替代行为断言。
- 💡 契约测试：使用 Pact、OpenAPI diff、Schema 校验等方式保证接口兼容性。
- 💡 性能与容量 smoke：对热点接口、关键前端渲染路径增加轻量性能基线测试。
- 💡 基于属性的测试：对复杂规则引擎、表达式解析、校验器可使用 property-based testing。

---

## 例外与裁决

### 文档与低风险改动

- 文档、注释、纯文案、纯样式微调可不强制新增自动化测试，但必须提供明确验证步骤。

### 遗留模块

- 遗留代码允许渐进治理，但只要本次改动触达关键逻辑，就应补充当前改动范围内的最小回归测试。
- 已复现的线上缺陷在关闭前必须补回归测试，不能只依赖手工复测。

### 紧急修复

- 紧急修复可先走最小验证链路，但必须在合并后立即补齐自动化回归，并记录风险与回滚方案。

### 冲突裁决

- 平台特定规则（90+）优先于本规范。
- CI/CD 执行链路与质量门禁以 `58-cicd.rules.md` 为准。
- 测试规范与业务规范冲突时，优先保证安全、权限、多租户隔离不被弱化。

---

## 示例

### ✅ 正例：Java 回归测试（覆盖成功与失败路径）

```java
@Test
void createUser_whenTenantMismatch_throwsForbidden() {
    // Arrange
    Long requestTenantId = 100L;
    Long currentTenantId = 200L;
    CreateUserCommand command = new CreateUserCommand(requestTenantId, "alice");
    when(tenantContext.getCurrentTenantId()).thenReturn(currentTenantId);

    // Act + Assert
    assertThatThrownBy(() -> userService.createUser(command))
        .isInstanceOf(ForbiddenException.class)
        .hasMessageContaining("tenant");
}
```

### ✅ 正例：Vue 组件测试（断言用户可观察行为）

```ts
it('submits form after validation passes', async () => {
  const submit = vi.fn().mockResolvedValue(undefined)
  const wrapper = mount(UserForm, {
    props: { onSubmit: submit }
  })

  await wrapper.get('[data-test=username]').setValue('alice')
  await wrapper.get('[data-test=submit]').trigger('click')

  expect(submit).toHaveBeenCalledWith(
    expect.objectContaining({ username: 'alice' })
  )
  expect(wrapper.find('[data-test=error]').exists()).toBe(false)
})
```

### ✅ 正例：自动化测试身份矩阵

```text
- e2e-user: 普通用户，仅能访问当前租户普通资源
- e2e-tenant-admin: 当前租户管理员
- e2e-cross-tenant-deny: 登录成功但访问其他租户资源应被拒绝
- e2e-mfa-user: 必须经过 TOTP 流程
```

### ❌ 反例：只有执行没有断言，且依赖真实环境

```java
@Test
void testCreateOrder() {
    orderService.createOrder(command); // ❌ 没有断言
    // ❌ 依赖开发者本地数据库已有数据
}
```
