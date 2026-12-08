# 91 tiny-platform 认证授权规范（平台特定）

## 适用范围

- 适用于：`**/oauth2/**`、`**/auth/**`、`**/security/**`、认证授权相关代码
- 配套文档：`docs/TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md`（阅读入口与冲突裁决）、`docs/TINY_PLATFORM_AUTHORIZATION_MODEL.md`（授权模型主线）、`docs/TINY_PLATFORM_SESSION_BEARER_AUTH_MATRIX.md`（Session/Bearer 来源矩阵与冲突处理）、`docs/TINY_PLATFORM_BFF_SESSION_NORMALIZATION_TASKS.md`（BFF/Session/Cookie 契约、复盘与验收）、`docs/TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md`（当前完成度）、`docs/TINY_PLATFORM_TENANT_NAMING_GUIDELINES.md`（租户命名契约）

## 禁止（Must Not）

- ❌ 在令牌中写入密码或私钥，或在客户端的 ID Token 中写入资源服务专用的权限快照与内部凭据证明。
- ❌ 硬编码客户端配置（client_id, client_secret 必须从配置读取）。
- ❌ 混用不同的认证方式（JWT vs Session）在同一请求中。
- ❌ 跳过 MFA（多因素认证）验证（如配置了 TOTP 必须验证）。
- ❌ 自动化测试使用开发者个人账号、共享人工管理员账号或生产身份进行认证验证。
- ❌ Web Session-only 主链在浏览器 JavaScript、Pinia、localStorage、sessionStorage、URL、前端日志或可下载调试信息中保存 access token、refresh token、JWT 化 Session payload 或可复用凭证。
- ❌ 为兼容历史 Bearer，在同一次浏览器业务请求中同时发送 Session Cookie 与 `Authorization`，或在 Session 失效后静默退回 Bearer/silent renew。

## 必须（Must）

- ✅ OAuth2/OIDC Bearer 客户端（CLI、移动端、第三方、服务间或独立 OAuth 客户端）使用适合客户端类型的标准授权流程；该协议能力由后端 `/oauth2/**` 提供，不得据此把 OAuth browser client 引入 Vue Web。
- ✅ 签发用户访问令牌和 ID Token 时，平台用完整发行方 `iss` 和原始认证中已验证的稳定账号 ID 解析主体绑定，显式写入 `sub`。账号改名后沿用原绑定，同次授权的 UserInfo 与 ID Token 须返回相同的 `sub`。刷新时，已签令牌中的主体与绑定冲突则拒绝签发。存量绑定补录和首次分配条件见[OIDC 用户标识切换规则](../../../docs/TINY_PLATFORM_OIDC_SUBJECT_CUTOVER.md)。
- ✅ ID Token 面向发起认证的 OIDC 客户端。平台签发时确保 `aud` 包含该客户端的 `client_id`。RP 按已配置的完整 issuer 校验 `iss`，按自身注册信息校验 `aud` 和适用的 `azp`，并验证签名、有效期及本次请求携带的 `nonce`。RP 接收 UserInfo 时须比较其 `sub` 与已验证的 ID Token，主体不一致时丢弃 UserInfo。
- ✅ Access Token 面向资源服务。资源服务按部署配置校验受信发行方、有效期、预期受众和适用授权条件。新增资源受众或收紧受众校验时，须同步验证签发端、资源端及既有客户端的兼容性。业务权限声明按本项目 Access Token 规则处理。
- ✅ 主平台用户 JWT Access Token 按原授权请求绑定单一资源 `aud`。平台 HTTP 与编号 HTTP/gRPC 分别验证各自的受众。令牌交换和续签须保持原资源，资源切换须重新授权。ID Token 仍以发起认证的客户端为受众。
- ✅ 用户访问令牌的 `iss`、`aud`、`exp`、`iat`、`jti` 由框架初始化，平台将 `exp` 限制在本次认证或刷新授权的有效期内。令牌还携带账号与授权信息，包括 `userId`、`username`、`authorities`、`roles`、`activeScopeType`、`permissionsVersion`、`tokenSecurityVersion`、`tokenNotBefore`，租户作用域另含 `activeTenantId`。新签发的用户访问令牌用 `authorities` 表达业务动作。ID Token 和访问令牌的 `amr` 只映射实际验证过的方式，本地密码用 `pwd`，TOTP 用 `otp`。旧令牌显式包含 `permissions` 时，该集合限定业务动作，空值不得回退。
- ✅ 新签发 access token 的 `authorities` / `roles` 与 `permissionsVersion` 必须尽量同源于当前 active scope 的运行时授权快照；当 `UserDetailsService` 或等价权威链可用时，不得优先信任登录期残留的 `SecurityUser` / session snapshot，尤其 `PLATFORM` 作用域。
- ✅ 若 `role_assignment` / `role_hierarchy` / `role_permission` 变化已能影响 `permissionsVersion`，token minting 也必须让权限 claims 同步反映当前结果；禁止出现“`permissionsVersion` 已更新但 JWT `authorities` / `roles` 仍是旧快照”的不一致。
- ✅ `permissionsVersion` 只表达授权快照版本，不得承担用户禁用、删除、密码重置、TOTP 解绑/重绑等安全撤销语义；这类强制重新登录必须使用独立的 `tokenSecurityVersion` / `tokenNotBefore` 安全状态信号。
- ✅ 后端请求链路必须先校验 token/session 安全状态，再校验权限快照漂移：`token_revoked` 代表不可静默自愈；Vue Web 遇到 `stale_permissions` 必须重读 Session principal 或重新登录，不得 silent renew；仅独立 Bearer 客户端可按 OAuth2/OIDC 协议刷新或重新签发 token。
- ✅ 菜单结构、路由字段、显隐、排序和菜单权限 requirement 的变化必须通过 `MENU_CONFIG` 运行态版本信号和 `/sys/menus/tree` 的 ETag / `X-Menu-Config-Version` 体现；不得把菜单配置变化塞进 `permissionsVersion` 或依赖无失效机制的浏览器本地缓存。
- ✅ 认证方式按客户端载体物理分轨：Vue Web 固定使用 BFF/HttpOnly Session + CSRF；CLI、移动端、第三方和服务间客户端继续使用后端 OAuth2/OIDC Bearer。
- ✅ Web BFF 如需调用下游 OAuth 资源，必须在服务端持有、刷新、轮换和撤销相应 token；浏览器 Cookie 只承载框架生成的不可读 Session 标识，不得把 JWT、refresh token 或序列化认证快照直接写进 Cookie。
- ✅ Web Session Cookie 必须统一声明 `HttpOnly`、`Path=/`、适合部署拓扑的 `SameSite`，生产 HTTPS 必须 `Secure`；Domain、代理转发头与外部 scheme/host 的推导必须与可信网关配置一致，不得依靠浏览器端修补跨域 Cookie。
- ✅ 登录成功、权限提升、active scope 切换等会改变认证边界的操作必须防 Session fixation：轮换 Session id，并保证旧 id 不可继续使用；登出、用户禁用、密码重置、TOTP 变更等强制失效必须同时清理服务端 Session/token 材料和浏览器 Cookie。
- ✅ 改动登录、注销或 `user_session` 会话登记相关逻辑时，即使对外契约未变，执行任务的 AI 也必须在交付前确认本机 dev 后端运行的是本次变更，然后从仓库根目录执行 `node postman/validation/verify-workbench-concurrency.mjs`。使用 `tiny-platform dev` 和原 Postman 并发用例，保留单轮用例。环境准备及执行由 AI 负责，按 [Postman 运行说明](../../../postman/README.md#并发用例五轮真实后端回归)使用本地凭据。
- ✅ 交付时报告五轮通过数、断言通过数、每轮共同重叠时间和退出码，并核对每轮空 Cookie jar、只登录一次、同会话三个 GET 均为 `200` 且完成后才注销、注销后为 `401`、后端无 `uk_user_session_session_id` 冲突，以及 MySQL 只读核验每个会话恰有一条 `LOGGED_OUT` 登记。环境或凭据受阻时报告具体阻塞及未验证项，执行失败时报告失败轮次和检查项。
- ✅ 多阶段认证（如 PASSWORD -> TOTP）不得使用 `HttpSession.getCreationTime()` 代替认证完成时间；Session 必须按 active scope 持久化完整认证时的 `tokenSecurityVersion` 快照，后续强制失效以版本不一致 fail-closed。旧 Session 可以 `tokenNotBefore` 做一次性兼容校验，通过后必须补写版本快照。
- ✅ `memory` / `jdbc` / `redis` Session 存储切换只能改变持久化实现，不能改变 Cookie 名称、认证/CSRF 语义、超时和强制失效契约；`memory` 仅允许 dev/test 单实例，生产必须使用 JDBC/Redis 或明确等价的共享存储并验证多节点切换。
- ✅ 显式启用 Spring Session JDBC/Redis 时，必须通过框架 repository customizer 同步统一 Session timeout；不能仅修改容器 timeout 并假设共享存储自动继承。使用非默认短 TTL 验证真实空闲过期，停掉页面轮询，不能用默认 30 分钟相同值掩盖配置未生效。
- ✅ 同源生产网关必须重写而不是追加客户端传入的转发头；Tomcat 使用 native + 明确可信代理范围，业务/审计只能消费容器归一后的 `getRemoteAddr()`。不得自行取 `X-Forwarded-For` 第一个值；后端端口的网络隔离需独立验收。
- ✅ 生产启动须拒绝 memory、非 Secure/HttpOnly Cookie、宽松 SameSite 和明显信任全部代理的配置；Session 日志不得打印可复用 Session id。
- ✅ 网关与 Vite 的真实路径分流须覆盖 SPA/API 同路径冲突、GET/HEAD HTML 导航、JSON/fetch、写请求和下载；禁止将未知业务 API 错误回落为 SPA HTML。
- ✅ 登录/MFA 限流必须写明共享范围：单台 Nginx 的 shared-memory zone 只覆盖其 workers，不等于跨网关分布式限流；多网关需重新设计聚合预算并验收。认证响应含错误/429 必须 no-store。
- ✅ 双节点安全回归必须使用本次自有临时数据库、独立 Redis namespace 和专用身份；仅终止自有进程，精确回收测试 key，并验证临时库/namespace 无残留。禁用用户、重置密码、TOTP 变更不能操作开发者个人身份；禁止 FLUSHDB/FLUSHALL。
- ✅ 退出/MFA 轮换/TOTP 变更的失效回归必须保留变更前真实 Cookie，在另一节点重放并断言拒绝；仅断言当前 Cookie jar 清空后的匿名请求失败，不能证明服务端旧会话已失效。
- ✅ 验收记录必须区分「真实网关 + stub upstream 契约」「真实应用 + JDBC/Redis 双节点」「生产 HTTPS 浏览器/部署验收」。前两者全绿不能勾选生产证书、Secure Cookie 浏览器行为、网络隔离、滚动升级兼容与故障演练；部署探针缺真实登录态必须显式未完成，不得假绿。
- ✅ 浏览器必须通过同源真实领域路径访问 BFF，接口公共契约不得为了代理方便统一伪造 `/api` 前缀；本地 Vite 与生产网关必须对 `/auth`、`/csrf`、`/sys`、`/self` 及各业务根路径保持一致映射。
- ✅ Web Session-only 模式下，启动恢复以 `credentials: include` 调用 `/sys/users/current` 为准；业务写请求必须携带 CSRF token，不能因移除 Bearer 而关闭或缩小 CSRF 防护范围。
- ✅ `CookieCsrfTokenRepository` 用于 SPA 时必须显式配置与当前 Spring Security 版本匹配的 request handler：Cookie 中的 plain token 与 `/csrf` envelope 暴露的 XOR/BREACH token 都必须经过对应解析器后再由 `CsrfFilter` 比对；不得关闭 CSRF 或扩大 ignore matcher 来兼容其中一种客户端。
- ✅ 前端不得把 CSRF token 作为跨 Session 的永久模块缓存；登录成功、MFA 完成、Session fixation 轮换、active identity 替换和登出都可能改变 Cookie/token 对，unsafe 请求应刷新或使用与当前 Cookie 明确绑定的 token，并只允许并发请求去重。
- ✅ Web Session-only 模式下，前端可保存非凭证型的当前用户/权限展示快照，但该快照不得作为可发送的 Bearer token，不得进入 localStorage，也不得替代后端权限守卫。
- ✅ PASSWORD 和 TOTP 由账号级 `user_auth_credential` 持久化，材料格式及校验见下文“账号级 TOTP”。
- ✅ 安全策略：JWT 使用 RS256 算法，密钥使用 JWK Set；支持 MFA（TOTP）。
- ✅ OAuth2 客户端的令牌期限由 RegisteredClient 配置，刷新遵循客户端授权类型、当前凭据状态及吊销语义。Web Session 的生命周期单独校验。
- ✅ 涉及角色、作用域、租户成员关系或数据权限的认证/会话改动，必须与 `docs/TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md` 指向的当前真相源保持一致，不能只改 claims 或只改数据库结构。
- ✅ 经过真实认证链路的自动化测试必须使用专用测试身份，至少区分：普通用户、租户管理员、无权限或拒绝身份；启用 MFA 时还必须具备 MFA 测试用户。
- ✅ 测试身份必须与测试租户、测试 client、权限集合一起受控初始化，保证可重复执行与可回收。
- ✅ 自动化认证测试所需密码、client secret、TOTP secret 必须从受控配置注入，不能写入测试代码和仓库明文。
- ✅ 当 E2E 目标是验证 Web 登录、登出、MFA、Session 轮换、租户上下文或权限漂移时，必须覆盖真实 Session 认证步骤，不能用伪造 token、手写 cookie、手写 `storageState` 替代；OAuth2/OIDC Bearer 客户端另走后端协议测试。
- ✅ 如需在非认证主题的 real-link E2E 中复用登录态，`storageState` 或 session 预置必须来自单独的真实登录 setup 步骤，并明确标注生成来源与适用场景。
- ✅ 认证相关 E2E 必须显式断言用户可观察结果和安全结果，例如登录成功后的身份状态、MFA 二次校验、拒绝页面、租户上下文、cookie/session 或 token 切换结果。
- ✅ 认证 E2E 所使用的测试身份/client 必须最小权限化，并严格区分 Web Session 与 API/OIDC Bearer 测试目标；不得用一个超大权限 client 混测所有场景。
- ✅ 认证 real-link 中涉及多身份或多租户 auth-state 生成时，环境变量覆盖顺序必须显式定义，并用自动化测试锁住：次身份不能继承主身份的 TOTP code、TOTP secret、client 或 auth-state 输出路径。
- ✅ 平台身份、租户身份、readonly 身份、bind 身份的 auth-state / setup helper 必须显式区分 `login mode` 与 tenant code 归属；不得因 fallback 把 tenant 登录误导向 platform scope，或把 platform 管理调用错误复用为 tenant 身份。
- ✅ 首绑 TOTP / post-login 安全中心 / MFA 继续跳转类 E2E 必须按真实浏览器会话契约工作：使用页面真实渲染结果或 `credentials: include` 的 first-party 请求；不得读取或写入 access/refresh token。
- ✅ 涉及后端 Session / Bearer 同时存在、`activeTenantId` 来源裁决、`activeScopeType/id` 成对解析、`prompt=none` 行为的改动，必须与 `docs/TINY_PLATFORM_SESSION_BEARER_AUTH_MATRIX.md` 保持一致；该后端矩阵不得被误解为 Vue Web 的 Bearer 兼容轨。
- ✅ Vue Web 认证是不可切换的同源 HttpOnly Session + CSRF：不得提供 Session/Bearer 构建变量或运行时开关，不得依赖 OIDC browser SDK，不得注册 OAuth callback/silent-renew 页面，不得持有 access/refresh token，不得注入 `Authorization`。
- ✅ Vue Web 的单元测试、Mock E2E 与 real-link fixture 必须使用扁平 Session principal / HttpOnly Session storageState；除专门验证“检测并拒绝 token 存储”的负向测试外，不得伪造 JWT、`access_token`、`refresh_token` 或 `oidc.user:*`。
- ✅ 后端 RegisteredClient 不得使用 `vue-client`、Vue callback 或 silent-renew URI；公共 CLI/移动端的 authorization_code + PKCE/refresh_token 与服务间 client_credentials 必须使用独立 client、独立回调和独立协议门禁。
- ✅ 服务间 confidential client 未注入独立 secret 时必须保持未注册/不可用；禁止仓库内置默认 secret 或以 `{noop}` 保存 client secret，注入的原始 secret 必须经统一 `PasswordEncoder` 哈希后持久化，历史默认客户端行须通过迁移清理。
- ✅ real-link 首屏认证依赖必须逐端点验证 `/csrf`、`/sys/menus/tree`、`/self/security/status`，并输出具体失败端点；不得仅用聚合 Promise 或 network-idle 把 `Failed to fetch` 竞态作为可忽略噪声。
- ✅ 全量 real-link 套件的 readonly 身份是必选验收项；缺少 `E2E_USERNAME_READONLY` / `E2E_PASSWORD_READONLY` / `E2E_TOTP_SECRET_READONLY` 必须 fail-fast，不得以 `test.skip` 把权限拒绝链伪装成全绿。
- ✅ 前端启动/认证恢复必须遵循 `/bootstrap` 编排口径：`main.ts` 只挂载应用，`/bootstrap` 统一执行 `authBootstrap -> securityBootstrap -> permissionBootstrap`；`authBootstrap` 只以 `credentials: include` 读取 `/sys/users/current`。
- ✅ `/bootstrap`、登录页、安全流程页和异常页必须是启动守卫 bypass 路由；TOTP bind/check/skip 完成后回流 `/bootstrap?redirect=...`，重新读取 Session principal、检查安全状态并加载权限菜单；redirect 必须经过内部路径净化。
- ✅ 菜单权限加载与动态路由注册必须集中在 permission bootstrap；菜单为空、无效 URL、缺失组件、重复 path 或注册失败时默认 fail-closed 阻断业务区，不得进入“半登录半可用”状态。
- ✅ **M4（Bearer + Session 一致）在 user 端点上分两种正式语义，不得混用**：`GET /sys/users/current` 为 **M4 读**（只读快照，不改 Session scope）；`POST /sys/users/current/active-scope` 为 **M4 写**（会话 active scope **持久化以 Session 为权威落点**，成功返回 `bearerAuthorizationRequired` 及 `newActiveScopeType`／`newActiveScopeId`；Session 写入不改写 JWT，显式作用域不一致按 M5 拒绝）。默认不得假设“矩阵 §4 的 M4 放行 = 所有 `/sys/users/**` 同一口径”；须按 `docs/TINY_PLATFORM_SESSION_BEARER_AUTH_MATRIX.md` **§8**。
- ✅ PBAC 原生作用域切换与目标域重新认证是认证准入命令：POST `/sys/users/current/active-scope` 及 `/reauthenticate` 不依赖旧 `system:user:edit` 或 api_endpoint requirement；真实链必须验证原始 REQUEST 主体、当前强制失效状态、目标域凭据/成员资格及 Session CSRF。Bearer 与 Session 不一致仍拒绝，重新认证不能延长原始登录期限。必须以旧载体明确 DENIED 的安全链测试证明原生准入独立生效。
- ✅ CLI、移动端、第三方与服务间客户端继续由后端 `/oauth2/**` 独立提供 OAuth2/OIDC Bearer；其刷新、`prompt=none` 与作用域切换后的重新授权 只在后端协议/客户端测试中验证，不得复用 Vue Web 包或 Web real-link 作为兼容轨。
- ✅ 涉及前端启动链路、Session principal、CSRF、TOTP 跳转或菜单权限加载的变更，至少应补前端路由/认证定向测试，并执行 Web Session-only 边界门禁、`npm run type-check`、相关 `vitest`、`npm run build-only`；涉及后端 TOTP redirect 时同步执行 `mvn -pl tiny-identity-access-oauth-server -Dtest=SecurityControllerRedirectTest test`。
- ✅ 本地认证、租户及平台模板业务验收沿用测试规则 50 的现有 dev 环境。登录链专项快速门禁使用 `scripts/platform/verify-platform-login-auth-chain.sh`；涉及环境自举的场景遵循测试规则 50 和测试手册。
- ✅ 受保护 Controller/API 载体闭包必须以 `scripts/platform/verify-api-endpoint-controller-drift.sh` 的真实数据库结果为准；业务映射缺载体不得用目录通配豁免绕过，精确自服务/lookup 豁免必须同时锁定 HTTP method 与 path pattern。
- ✅ 如需读取本机已导出的数据库密码、启动命令或路径，只允许通过 login shell 子进程读取**白名单环境变量**；`DB_*` 为 dev/bootstrap 主变量，`E2E_DB_*` 可作为兼容别名回填，不得打印或上传 `~/.zprofile`、`~/.zshrc`、`~/.bashrc` 全文。
- ✅ `verify-platform-dev-bootstrap.sh` / `verify-platform-local-dev-stack.sh` 返回 `exit 2` 时，只能记为“环境前置未满足”，不得写成认证链路失败或代码回归。

## 应该（Should）

- ⚠️ 用户访问令牌的作用域扩展沿用 `activeScopeType`，租户作用域采用 `activeTenantId`。协议认证字段及其取值见[身份契约](../../../docs/TINY_PLATFORM_SESSION_BEARER_AUTH_MATRIX.md#85-字段与错误码摘要)。
- ⚠️ 客户端配置：使用配置文件（`application.yaml`）管理客户端信息（client_id, redirect_uris, scopes, grant_types）。
- ⚠️ 权限传递：当前用户与令牌诊断接口用 `authorities` 返回业务权限，用 `authenticationMethods` 返回经验证据支持的认证方式；角色码独立在 `roles`。权限码命名遵循 `92-tiny-platform-permission.rules.md`。
- ⚠️ 刷新策略：Refresh Token 使用后轮换（旧 Token 失效，返回新 Token）。
- ⚠️ 建议维护认证自动化身份矩阵，明确每个测试身份的租户归属、权限级别、是否启用 MFA、适用的 Session / JWT / OIDC 场景。
- ⚠️ 测试环境如需固定 TOTP secret 或固定 client secret，必须限定在隔离测试环境，并记录用途与轮换方式。
- ⚠️ 认证相关 real-link E2E 建议将登录 setup、身份初始化、用例执行拆分，避免每条用例重复走全量初始化。
- ⚠️ 后端 OIDC 授权码/MFA 协议场景建议保留独立客户端级 E2E；它不得复用 Vue Web bundle、路由或存储作为 OAuth 客户端实现。

## 可以（May）

- 💡 认证上下文：记录认证方法（`amr`）、认证时间（`auth_time`）、设备信息（`device_id`）。
- 💡 Token 黑名单：支持 Token 撤销（Redis 黑名单或数据库标记）。
- 💡 为自动化测试提供一键初始化脚本，批量创建测试用户、测试租户、测试 client 与测试认证方式。

## 例外与裁决

- `/oauth2/authorize`、`/oauth2/token` 以已发布的 OAuth 2.0 规范及适用扩展为基线，OIDC 认证以 [OpenID Connect Core 1.0 Errata 2](https://openid.net/specs/openid-connect-core-1_0.html) 为基线。[OAuth 2.1](https://datatracker.ietf.org/doc/draft-ietf-oauth-v2-1/) 作为演进参考。
- [OIDC Core Errata 3 草案 36](https://openid.net/specs/openid-connect-core-1_0-36.html#History) 提出的唯一受众为完整 OP issuer，适用于 `private_key_jwt`、`client_secret_jwt` 和 Request Object。采用前须核对实际客户端注册、协议能力和兼容性，并对确切 issuer、路径差异及多受众补充验收。ID Token 和 Access Token 继续按各自的受众契约验证。
- 接入文档以客户端实际注册的认证方式为准。Discovery 的 `token_endpoint_auth_methods_supported` 描述服务端公布的能力，客户端仍须按自身注册使用对应方式。
- 当前各 issuer 共享客户端注册表。协议 `client_id` 在该表内唯一，按原值精确匹配。内部注册主键 `oauth2_registered_client.id` 只用于关联授权和同意记录。若改为发行方独立注册，须同时迁移唯一约束和仓库查找条件。跨层映射见 [OAuth 与 OIDC 字段语义](../../../docs/TINY_PLATFORM_OAUTH_FIELD_SEMANTICS.md)。
- 平台 OAuth 授权同意按完整 issuer、内部注册主键及经过验证的稳定账号 ID 绑定。账号改名不改变已有稳定绑定。历史同意缺少可信归属时，按客户端配置重新征求同意。
- 第三方认证（如 LDAP、SAML）可扩展 `MultiAuthenticationProvider`。
- 冲突时：安全规范（40-security）优先于本规范。

## 示例

### ✅ 正例：分别验证 Session 和 Bearer

Vue 的启动流程读取 `/sys/users/current` 的 Session principal。Bearer 声明从实际注册客户端及后端签发代码核验，见 `docs/TINY_PLATFORM_SESSION_BEARER_AUTH_MATRIX.md`。浏览器会话和 OAuth2 协议分别测试。

### ✅ 正例：认证自动化身份矩阵

```text
- auth-e2e-user: 当前租户普通用户，验证基础登录和受限访问
- auth-e2e-tenant-admin: 当前租户管理员，验证管理能力
- auth-e2e-deny: 已认证但缺少目标权限，验证 403 / 拒绝路径
- auth-e2e-cross-tenant: 登录成功但访问其他租户资源应失败
- auth-e2e-mfa: 启用 TOTP，验证二次认证流程
```

### ❌ 反例

```java
// 错误：泄漏敏感信息、缺少必要字段
{
  "userId": 123,
  "password": "encrypted-password", // ❌ 不应包含密码
  "allPermissions": ["...100+权限..."] // ❌ 不应包含完整权限列表
}
```

## 账号级 TOTP（2026-10-12 收口）

- TOTP 绑定统一 user 身份，材料唯一保存为 LOCAL/TOTP/GLOBAL；PLATFORM/TENANT 是访问上下文，禁止派生独立 TOTP 材料或按作用域切换密钥。
- PASSWORD/TOTP 材料均固定 LOCAL/GLOBAL，不再读取 user_auth_scope_policy，不按 PLATFORM/TENANT 派生或回退；密码有效性由账号状态和材料 expiry 决定，TOTP 另校验 activated。切换作用域仍验证目标成员资格、原始凭据世代和强失效状态，不续签因子验证时间。
- 每账号只允许一个待绑定流程；激活须校验同一账号材料 ID/世代及新因子的真实验证码；绑定、激活、换绑及解绑的附加近期认证仅由显式资源安全配置执行，未配置不追加密码或 TOTP 门禁。绑定变更强制全账号会话失效。
- NONE/OPTIONAL/REQUIRED 决定 MFA 流程，OPTIONAL 未绑定可暂缓；业务操作要求近期二次认证的策略仍独立生效。
- 迁移保留现有密钥、凭据 ID 和启用状态；多材料冲突必须停止，不得任意选择、复制或启用。旧待绑定基线不匹配时取消，不能借旧二维码覆盖现有凭据。

- 账号创建、租户初始身份、离线身份初始化必须写入 GLOBAL 密码；平台/租户资格和资料仍分别建立。本人改密验证原始账号密码/材料世代，强失效覆盖全账号。旧租户密码读取/重置接口退出，租户角色不能修改统一账号密码。迁移遇多材料或禁用策略冲突必须停止；材料摘要、来源/策略转换和技术回执须原子提交，禁止通过新增 realm 兼容分支掩盖旧写链。
- 本人基础能力（本人头像读取/上传/删除、资料读取/修改、密码状态读取、TOTP 读取/绑定/激活/解绑及当前作用域本人登录历史）由有效账号提供 `account-self-service:v4` 来源，不依赖平台或租户角色及其有效期。仍须持锁核验当前账号、已准入作用域资格、原始凭据及强失效状态，并经 PBAC 本人对象条件、发布的显式拒绝、平台约束及审计；本人资料修改仅允许当前身份资料的显示名、邮箱、电话，保留修订号CAS、幂等回执和审计；不得扩展到用户名、密码修改、他人管理或业务审批。TOTP 写入保留本人原始凭据有效性及激活验证码校验；附加二次验证统一使用资源配置与通用挑战/回执，不自动重放。

### 内置账号标识

- `user.builtin` 是持久化、只读的账号属性；普通账号创建默认为 false，禁止按用户名、角色码或客户端输入认定内置账号。
- 初始治理主体通过显式初始化回执补齐标识；初始化写入和回执须同事务，已有主体由正式迁移回填。用户列表、详情及身份定义响应展示该字段，写 DTO 不接受它。
- 内置账号不得改名、修改稳定用户编码、删除或清除标识；应用最终命令与数据库约束共同保护。内置不授予业务能力，不跳过 PBAC、MFA、独立审批；账号禁用、锁定和凭据失效仍执行正常安全流程。

- 本人头像读取、上传与删除使用统一账号自服务来源，限当前已准入作用域的本人对象；保留发布的显式拒绝和平台约束。头像输出检查点重新校验账号、资格、原始凭据及当前策略，读取他人头像不由此基线授予；头像预检和提交绑定相同原始认证、账号基线版本、作用域、动作集合及策略版本，保留修订号、配额和审计。

- 统一账号删除使用独立 `platform:identity:delete` 最终策略、统一资源安全配置、目标身份修订号及命令回执；仅显式启用配置才要求二次验证，未配置或关闭时不追加 TOTP/PASSWORD 近期性门禁；不得用移除平台资格权限替代。软删除保留用户名、稳定编码和历史关联，禁止删除内置账号或本人；同事务关闭账号全部登录标志并推进全账号强失效版本。数据库墓碑不可经普通启用/编辑恢复，普通平台/租户用户列表排除墓碑；恢复与物理清理不属于该命令。

- 统一账号编辑展示须消费受控详情的对象级提示，不能只凭入口权限开放字段；提示在当前来源围栏中按已知目标事实投影，未知拟值保持条件性，不是业务允许结果。缺少提示、对象不适用或授权上下文漂移时保持只读，迟到响应不能恢复编辑；内置用户名和稳定编码不可编辑，其他状态按正式策略判断。最终保存仍独立执行原值/拟值PDP、修订号及安全配置，不接收客户端提示作为授权证明。
