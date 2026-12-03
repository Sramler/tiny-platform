# Tiny Platform Session / Bearer 认证来源与冲突处理矩阵

> 文档治理状态：专题契约 / 存量接入基线；适用分支：`sb4`；校准日期：2026-09-20。
> 本文只维护其专题职责；PBAC 决策、元数据、动态失效和一致性契约引用目标设计，不在此另建裁决规则。存量接入不等于 PBAC 已验收。
> 统一入口：[权限文档地图](./TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md)；最终演进目标：[PBAC 目标设计](./TINY_PLATFORM_PBAC_TARGET_DESIGN.md)。

> 状态：运行态认证来源专题文档  
> 目的：统一回答“当前请求到底信 Session 还是 Bearer”“`activeTenantId / activeScopeType / activeScopeId` 从哪里取”“二者同时存在时如何裁决”。  
> 适用范围：`/login`、`/csrf`、业务控制面接口、`/oauth2/**`、OIDC 浏览器回调、静默续期、`TenantContextFilter` 所覆盖的请求主链。  
> 配套规则：`.agent/src/rules/91-tiny-platform-auth.rules.md`

---

## 1. 先看结论

1. tiny-platform 不是“浏览器永远只看 Session、API 永远只看 Bearer”的粗暴二选一模型。
2. 更准确的口径是：**先分请求类型，再分认证主体来源，最后分 active scope 成对来源**。
3. **认证主体来源** 与 **active scope 来源** 不是同一个问题，不能混成一句“当前请求走 JWT 还是 Session”。
4. 当请求上 **同时存在 Bearer 与 Session** 时，不做静默降级；只要二者对 active scope 的断言冲突，就必须 **fail-closed**。
5. 当前主线默认：
   - Web 前端控制面：以 **Session** 为主
   - API 客户端：以 **Bearer/JWT** 为主
   - active scope：遵循 `TenantContextFilter` 的**成对解析**，不是“有 token 就全看 token”
6. **M4（Bearer + Session 一致）不是“全端点同一口径”**：矩阵行 M4 只说明 **TenantContextFilter 是否放行**与 **active scope 成对来源**。**读接口**与**写接口**在 user 控制面上仍有独立契约，见 **§8**；不得推断为“只要 M4 一致，所有 `/sys/users/**` 行为都相同”。
7. **Web 控制面当前默认采用 BFF/Session-only 传输**：浏览器通过 HttpOnly Session Cookie 调用业务接口，不发送 Bearer，也不持有 refresh token；M2~M5 继续适用于 API 客户端、兼容调用和显式 Bearer 测试，不再是 Vue 控制面的默认请求形态。

### 1.1 Web BFF / Session-only 当前契约

- 登录表单成功后由服务端建立并冻结 HttpSession；前端 `/bootstrap` 使用 `GET /sys/users/current` 恢复身份与非凭证型权限展示快照。
- `/sys/**`、`/platform/**` 及业务控制面请求使用 `credentials: include`，不得注入 `Authorization: Bearer ...`。
- POST / PUT / PATCH / DELETE 必须先从 `/csrf` 获取 token 并携带响应指定的 header。
- access token / refresh token 不进入 localStorage；OIDC/JWT 能力继续服务于 API、CLI、移动端或 BFF 调用下游服务。
- 前端展示快照只用于 UI；真实授权仍由 Session `SecurityContext`、`TenantContextFilter` 与统一 API guard 决定。

---

## 2. 术语约定

### 2.1 认证主体来源

指当前请求的“已登录用户身份”从哪里来：

- **Session 主体**：来自 `HttpSession` + `SecurityContext`
- **Bearer 主体**：来自 `Authorization: Bearer ...` 对应的 JWT / `JwtAuthenticationToken`
- **匿名主体**：未建立可用登录态

### 2.2 active tenant / active scope

指当前请求用于授权、数据范围与控制面行为判定的运行态上下文：

- `activeTenantId`
- `activeScopeType`
- `activeScopeId`

其中 **`activeScopeType` 与 `activeScopeId` 必须成对解析**，禁止跨来源混拼。

### 2.3 成对解析

“成对解析”是 tiny-platform 当前正式契约：

- 要么整对来自 **JWT**
- 要么整对来自 **Session**
- 不允许出现“JWT 提供 `activeScopeType`，Session 提供 `activeScopeId`”这类混拼

---

## 3. 端点分类

在判断 Session / Bearer 之前，先区分请求落在哪条安全链上。

### 3.1 默认业务链

见 [DefaultSecurityConfig.java](/Users/bliu/code/tiny-platform/tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/config/DefaultSecurityConfig.java)：

- 典型端点：`/login`、`/csrf`、业务控制面接口、前端同源请求
- 主要特征：
  - 支持表单登录
  - 支持 Session
  - 也支持 `oauth2ResourceServer().jwt(...)`，因此业务接口并非“绝不接受 Bearer”

### 3.2 授权服务器链

见 [AuthorizationServerConfig.java](/Users/bliu/code/tiny-platform/tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/config/AuthorizationServerConfig.java)：

- 典型端点：`/oauth2/**`、`/.well-known/**`、`/connect/logout`、`/userinfo`
- 主要特征：
  - HTML 交互请求可跳登录页
  - 非 HTML 请求返回 `401` JSON，不强制走表单页
  - OIDC `prompt=none` / silent renew 场景属于该链路，不能按普通控制面 Session 页面理解

---

## 4. 认证来源矩阵

| 场景 | Bearer | Session 登录态 | JWT 显式 `activeScopeType` | 当前请求主体来源 | `activeTenantId` 来源 | active scope 成对来源 | 结果 / 拒绝语义 | 典型请求 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| M0 匿名请求 | 无 | 无 | 无 | 匿名 | header / issuer / 未认证推断（若适用） | 依据 `activeTenantId` 推断 `PLATFORM/TENANT`；无 ORG/DEPT 成对 | 公开端点可放行；受保护端点走 challenge / redirect / OAuth 错误 | `GET /login`、`GET /csrf`、未登录访问保护资源、`prompt=none` |
| M1 仅 Session | 无 | 有 | 无 | Session | 已认证主体 / Session | Session 成对 | 允许；若 active scope 非法则 **403** 或重定向到 `/login?...invalid_active_scope`，并清理 Session 安全上下文 | Web 控制面页面与同源 XHR |
| M2 仅 Bearer，JWT 显式带 scope type | 有 | 无或忽略 | 有 | Bearer/JWT | JWT / Bearer claims | JWT 成对；TENANT/PLATFORM 的 id 不回落 Session，ORG/DEPT 的 id 必须来自 JWT claim | 允许；若 type 非法、缺 id、跨租户、非成员，则 **401** `invalid_active_scope` + `WWW-Authenticate: Bearer error="invalid_token"` | API 客户端、携带显式 scope claims 的 Bearer 调用 |
| M3 仅 Bearer，JWT 未显式带 scope type | 有 | 无或可有残留 | 无 | Bearer/JWT | JWT / Bearer claims | Session 成对；若 Session 也没有显式 scope，则按 `activeTenantId` 推断 `PLATFORM/TENANT` | 允许；若 JWT 只带 `activeScopeId` 不带 type，则按孤儿声明拒绝 **401** | Bearer API，claims 仅带 `activeTenantId` |
| M4 Bearer + Session 并存，断言一致 | 有 | 有 | 分情况 | 当前请求按 Bearer 驱动处理；Session 视为并存态 | 先对齐 tenant，再冻结到 Session | 若 JWT 显式带 type，则用 JWT 成对；若 JWT 未带 type，则用 Session 成对 | 允许继续；不做冲突告警 | 浏览器带 cookie，同时前端请求又显式携带 Bearer |
| M5 Bearer + Session 并存，断言冲突 | 有 | 有 | 分情况 | 不可信，必须拒绝 | 视为冲突请求 | 不允许混拼 / 不允许不一致 | **fail-closed**：返回 **401** `invalid_active_scope`，重置 Session scope 为 TENANT，清理 `SecurityContextHolder` 与 Session 中的 `SPRING_SECURITY_CONTEXT` | Bearer 明示 ORG/DEPT，但 Session 残留不一致 id/type |

---

## 5. 裁决细则

### 5.1 `activeTenantId` 的优先级

当前实现见 [TenantContextFilter.java](/Users/bliu/code/tiny-platform/tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/tenant/TenantContextFilter.java#L167)：

1. 已认证主体解析出的 `activeTenantId`
2. Bearer claims 中的 `activeTenantId`
3. issuer path 中解析出的租户
4. Session 中冻结的 `activeTenantId`
5. 未认证请求的受控推断

补充：

- 一旦上游多个来源对 `activeTenantId` 断言不一致，请求会被拒绝，不做静默覆盖。
- `POST /login` 且未提交 `tenantCode` 的“平台登录尝试”会显式忽略会话残留租户，避免上次租户登录串到平台登录。

### 5.2 active scope 的成对解析

当前实现见 [TenantContextFilter.java](/Users/bliu/code/tiny-platform/tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/tenant/TenantContextFilter.java#L339)：

1. **有 Bearer，且 JWT 显式带 `activeScopeType`**
   - 整对来自 JWT
   - `TENANT` / `PLATFORM` 不读 Session id
   - `ORG` / `DEPT` 必须从 JWT 读取 `activeScopeId`
2. **有 Bearer，但 JWT 没显式带 `activeScopeType`**
   - 整对来自 Session
   - 若 Session 也未显式写 scope，则按 `activeTenantId` 推断为 `PLATFORM/TENANT`
   - JWT 单独携带 `activeScopeId` 但没有 type，视为孤儿声明，必须拒绝
3. **无 Bearer**
   - 整对来自 Session
   - 若 Session 未显式写 scope，则按 `activeTenantId` 推断 `PLATFORM/TENANT`

### 5.3 Bearer + Session 冲突时的处理

当前实现见 [TenantContextFilter.java](/Users/bliu/code/tiny-platform/tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/tenant/TenantContextFilter.java#L602)：

- Bearer 驱动请求遇到 active scope 非法或冲突：
  - 返回 **401**
  - 错误码：`invalid_active_scope`
  - `WWW-Authenticate: Bearer error="invalid_token"`
  - 若已有 `activeTenantId`，将 Session scope 重置到 `TENANT`
  - 清理 `SecurityContextHolder` 与 Session 中的 `SPRING_SECURITY_CONTEXT`

- Session 驱动请求遇到 active scope 非法：
  - HTML 页面：重定向到 `/login?...error=invalid_active_scope`
  - 非 HTML：返回 **403**
  - 同样清理 Session 安全上下文，并将 scope 回退到 `TENANT`

---

## 6. 特殊场景

### 6.1 `prompt=none` / silent renew

这类请求应视为 **OIDC 授权服务器链路**，不是普通控制面页面请求。

约束：

- 不应把 `prompt=none` 失败解释成“表单登录失败”
- 未建立可用登录态时，预期结果是 OAuth/OIDC 语义下的 `login_required`，而不是把请求强行改写成普通 `/login` 页面流程
- 排查时应优先看 `/oauth2/authorize` 链路，而不是先怀疑控制面 Session 页面

### 6.2 `/csrf`

- `/csrf` 是默认业务链里的公开端点
- 它常被前端用于建立 CSRF cookie / trace 上下文
- `/csrf` 成功不代表用户已登录，只代表默认链可达

### 6.3 页面请求与业务 API 请求不能只按 URL 想当然分类

不要使用下面这些错误简化：

- “浏览器请求一定只看 Session”
- “只要带 Bearer 就完全忽略 Session”
- “业务接口一定不会走 Session”
- “授权服务器端点一定只返回跳登录页”

应按本文件的三步判断：

1. 落在哪条安全链
2. 当前请求主体从哪里来
3. active scope 成对从哪里来

---

## 7. 对实现与测试的要求

1. 涉及 Session / Bearer / active scope 改动时，不得只改 claims 或只改 filter 文案，必须与本矩阵同步。
2. 新增认证相关测试时，至少应覆盖：
   - Session-only
   - Bearer-only（JWT 显式 type）
   - Bearer + Session 冲突 fail-closed
   - `prompt=none` / silent renew 的未登录行为
3. 文档、规则、测试矩阵若出现冲突，按以下顺序裁决：
   - 本文的认证来源矩阵
   - [TINY_PLATFORM_AUTHORIZATION_LAYERED_MODEL.md](/Users/bliu/code/tiny-platform/docs/TINY_PLATFORM_AUTHORIZATION_LAYERED_MODEL.md)
   - [TINY_PLATFORM_LOGIN_AUTHORIZATION_TEST_MATRIX.md](/Users/bliu/code/tiny-platform/docs/TINY_PLATFORM_LOGIN_AUTHORIZATION_TEST_MATRIX.md)

### 7.1 CI 门禁映射（把矩阵钉进可执行入口）

> 目标：避免“文档有矩阵、门禁无入口”。本节只给出 **最小高价值映射**：能阻断回归、且失败可定位。

| 矩阵场景 | 最小证据（测试/用例） | CI / 门禁入口 |
| --- | --- | --- |
| M0 匿名请求（含 `prompt=none` 未登录） | `AuthenticationFlowE2eProfileIntegrationTest.unauthenticatedPromptNoneShouldReturnLoginRequiredToRedirectUri`（integration） | 后端集成测试 job（PR/main） |
| M1 仅 Session | `DefaultSecurityConfigUserEndpointIntegrationTest.currentUserShouldAllowSessionOnlyRequestWithActiveScope`、`currentActiveScopeSwitchShouldSucceedWithSessionOnlyAuthentication`（integration）；real-link：`platform-vue-login.spec.ts`、`active-scope-session.spec.ts`、`session-management-pages.spec.ts` | 后端集成测试 job（PR/main）+ Nightly real-link |
| M2 仅 Bearer（JWT 显式 type） | `TenantContextFilterTest.*Bearer*explicit*`（unit） | 后端单测 job（PR/main） |
| M3 仅 Bearer（JWT 未显式 type） | `TenantContextFilterTest.shouldUseSessionPairedScopeWhenBearerOmitsActiveScopeType`、`shouldRejectOrphanBearerActiveScopeIdWithoutType_with401`（unit） | 后端单测 job（PR/main） |
| M4 Bearer + Session 并存且一致 | `DefaultSecurityConfigUserEndpointIntegrationTest.currentUserShouldAllowWhenBearerAndSessionScopeMatch`、`currentActiveScopeSwitchShouldSucceedWithM4BearerAndRequireTokenRefresh`（integration） | 后端 integration 兼容门禁；不得作为 Web 默认 real-link 身份 |
| M5 Bearer + Session 并存但冲突（fail-closed） | `TenantContextFilterTest.shouldReject401WhenBearerAndSessionActiveScopeConflict`、`shouldClearSessionSecurityContextOnBearerInvalidActiveScope`（unit/integration） | 后端单测 + 集成测试 job（PR/main） |

补充：
- real-link 用例 `e2e/real/active-scope-session.spec.ts` 必须从 **租户态 HttpOnly Session** 进入（默认使用 `e2e/.auth/scheduling-user.json`，本地可复用真实登录所得的既有租户会话），否则会因平台态缺失 `activeTenantId` 导致“用例前提不成立”的伪失败；该用例不得提取 access token 或发送 Bearer。

---

## 8. `UserController`：M4 **读** 与 M4 **写** 的正式契约（分口径）

> 前提：以下均在 **默认业务链**、且请求已通过 `TenantContextFilter`（含 M5 fail-closed）之后讨论。  
> **核心区分**：表 **§4** 的 M4 描述的是 **过滤器层** 的“Bearer + Session 成对一致”；**本节**描述的是 **user 控制面**上 **只读** 与 **会话状态写** 的差异——**二者不得混为一谈**。

### 8.1 正式语义：M4 在读接口上是什么

**端点：`GET /sys/users/current`（只读）**

| 维度 | 正式语义 |
| --- | --- |
| **契约类型** | 读当前用户快照；**不修改** Session 中的 active scope 键。 |
| **M4 含义** | 当过滤器判定 M4（Bearer 与 Session 对 `activeTenantId` + active scope **成对**一致）时，本接口**允许**返回 200；响应中 `activeTenantId` / `activeScopeType` / `activeScopeId` 与 `TenantContext` 一致。 |
| **主体** | Session 链：`SecurityUser`；Bearer 链：`JwtAuthenticationToken` 时仍受同一 `TenantContext` 约束。 |
| **permissionsVersion** | Session：`SecurityUser` 指纹；JWT：claim 优先，缺失时可由 `PermissionVersionService` 按当前 tenant+scope 权威解析（实现见 `CurrentActorResolver`）。 |
| **tokenSecurityVersion / tokenNotBefore** | JWT：必须来自当前 `user_token_security_state` 安全状态；Session：以 session creation time 对比 `tokenNotBefore`。该信号只表达强制失效/重新登录，不表达授权快照漂移。 |
| **常见误解** | ❌ “M4 一致 = 所有 user 接口都同等处理” — **否**；只读不写 Session scope。 |

### 8.2 正式语义：M4 在写接口上是什么

**端点：`POST /sys/users/current/active-scope`（会话状态写）**

| 维度 | 正式语义 |
| --- | --- |
| **契约类型** | **变更** 服务端 Session 中冻结的 `AUTH_ACTIVE_SCOPE_*`，并刷新 `UserDetails`；**不修改** JWT 本身。 |
| **session-first（持久化）** | **权威落点始终是 HttpSession**（`SESSION_ACTIVE_SCOPE_TYPE_KEY` / `SESSION_ACTIVE_SCOPE_ID_KEY`）。无论请求是否带 Bearer，**写入目标**都是 Session；**不是**“只写 JWT”。 |
| **M4 含义** | 在过滤器已通过 M4 的前提下，**允许**带 Bearer/JWT 完成同一次写；控制器比对已验证的账号 ID、原凭据的主体和目标作用域重新读取的账号 ID。 |
| **Bearer 或 JWT 主体写** | `bearerAuthorizationRequired: true`，并带 `newActiveScopeType` 与 `newActiveScopeId`。Session 写入不改写 Access Token。后续请求若仍携带显式不一致的 scope，按 M5 拒绝。客户端通过独立 OAuth2/OIDC 链路取得适用凭据。 |
| **纯 Session 主体写** | `bearerAuthorizationRequired: false`，由原会话流程承接后续请求。 |

原会话有效时，目标租户不存在、停用、成员资格无效或缺少目标作用域资料均返回 `403 TARGET_SCOPE_UNAVAILABLE`。弹窗保留原作用域，管理员可以直接选择其他目标。目标凭据需要重新验证时返回 `409 TARGET_REAUTHENTICATION_REQUIRED`。密码验证失败返回 `403 TARGET_VERIFICATION_FAILED`，换目标或关闭弹窗会清除挑战和已输入的密码。原会话过期或凭据被撤销仍进入 401 处理。提交后响应丢失时，客户端重新读取服务端会话再进入业务区。

2026-11-23 在 dev 浏览器复验了从默认租户切换到无成员资格的租户 5。目标返回 403，原身份和菜单仍返回 200，未发起 OAuth 请求。[验收记录](acceptance/identity-controls-20261123/README.md)

### 8.3 实现者的默认口径

1. **`/sys/users/current`**：按 **只读 + M4 读契约**（§8.1）理解；不要要求“写后 refresh”。
2. **`/sys/users/current/active-scope`**：默认理解为 **会话 active scope 变更写接口**；持久化 **session-first**（§8.2）；M4 写响应通过 `bearerAuthorizationRequired` 指示后续 Bearer 授权要求。
3. **禁止**：从“§4 表格里 M4 放行”直接推出“所有 `/sys/users/**` 都可无差别带 Bearer”——须先区分 **读 / 写** 与本节。

### 8.4 Vue Web 与 API 客户端的最终边界

- **Vue Web**：固定使用 HttpOnly Session + CSRF；`switchActiveScope` 成功后重读 `/sys/users/current`，后续仍使用 HttpOnly Session。
- **Vue Web 禁止项**：认证模式开关、OIDC browser SDK、OAuth callback、silent renew、access/refresh token 存储或解析、`Authorization` 注入。
- **API 客户端**：CLI、移动端、第三方与服务间 Bearer 读取 `bearerAuthorizationRequired`，通过各自 OAuth2/OIDC 客户端处理后续授权；不得把该逻辑放回 Vue 包。
- 实现参考：`tiny-platform-ui` 中 `auth/auth.ts`、`api/user.ts`、`layouts/HeaderBar.vue`。
- **自动化证据**：Web 边界门禁、`auth/auth.test.ts`、`layouts/HeaderBar.test.ts`、后端 Session/Bearer 矩阵测试。
- **现行本地 real-link 复验（2026-11-19）**：`active-scope-session.spec.ts` 使用 Chrome 和真实租户 HttpOnly Session。提交显式 `scopeType: TENANT` 与当前租户 ID，返回 HTTP 200、`bearerAuthorizationRequired: false` 和目标作用域。随后仅凭 Session Cookie 重新读取 `/sys/users/current`，主体及租户作用域一致。发起切换至读回期间未请求 OAuth2/OIDC 端点。该用例覆盖同租户重新设定作用域，证据见[本地浏览器复验](acceptance/self-functions-review-20261102/README.md#2026-11-19-纯-session-作用域切换复验)。
- **请求头负向回归**：同日使用本机 Chrome 重新登录后复跑，浏览器上下文监测覆盖写入至独立回读，两个身份端点均无 `Authorization` 请求头，OAuth2/OIDC 请求为 0。见[复跑记录](acceptance/self-functions-review-20261102/README.md#同日复跑请求头与-oauth2-负向断言)。
- **历史跨租户拒绝复验（修复前）**：纯 Session 从 `default`（1）请求切换到无有效成员资格的现有租户 `gray-mid-tenant`（5），实际返回 `401 / token_revoked`。随后同一 Cookie 回读身份、权限版本、权限列表及菜单均与原租户快照一致，OAuth2/OIDC 请求为 0。当时 `tiny_web` 无同时拥有两个 ACTIVE 租户成员资格的主体，跨租户成功和切回尚无真实结果。见[跨租户验收记录](acceptance/self-functions-review-20261102/README.md#跨租户作用域验收)。
- **跨租户正向验收前置**：正式命令 `POST /sys/tenant-memberships/join` 可为已有普通账号建立当前租户的成员资格和作用域资料。迁移 534/535 已在本机生效，调用需要独立的 `identity:membership:join` 及对象鉴权。本机目前没有该动作角色绑定，且第二租户缺少符合 dev 验收范围的治理会话。现有租户缺少平台独立审批签发受限治理身份的入口。跨租户成功与切回仍无真实结果。见[治理会话预检](acceptance/self-functions-review-20261102/README.md#第二租户专用治理会话预检)。 [迁移 536](acceptance/self-functions-review-20261102/README.md#委派回执结构迁移)已在本机执行，回执表为空，平台审批签发和精确撤销写入仍待接入。
- **成员管理双入口复跑**：迁移 537–541 已在本机运行。专用账号在同一 Chrome Session 实测租户 1 → 3 → 1，身份、菜单及权限均从服务端重新读取。租户 1 的工作台与专用角色读取权在租户 3 消失，切回后恢复。目标租户成员移出后，旧 Session 读取本人和菜单均返回 401，重新登录来源租户成功。切换及移出期间 OAuth2/OIDC 请求数为 0。[双入口实际验收](acceptance/self-functions-review-20261102/README.md#双入口验收续跑基线)
- **邀请接受与切换**：无业务菜单的租户会话可通过启动页接受本人的邀请。Chrome 实测返回 201，切入新租户返回 200 且 `bearerAuthorizationRequired=false`。其他账号接受及本人重复使用均返回 403。[邀请与清理记录](acceptance/self-functions-review-20261102/README.md#双入口验收续跑基线)
- **历史 isolated real-link 抽样**：`e2e/real/active-scope-session.spec.ts`（Playwright **chromium** + globalSetup 生成的 `scheduling-user` HttpOnly Session storageState）：`POST /sys/users/current/active-scope` 曾断言旧响应字段 `tokenRefreshRequired: false`，不请求 `/oauth2/**`，写后 `/sys/users/current` 的用户名与 active scope 仍由同一 Session 正确承接；浏览器不读取、保存或发送 access/refresh token。

### 8.5 字段与错误码（摘要）

**`GET /sys/users/current`**

| 业务含义 | 当前用户和令牌诊断的 JSON 字段 | 新签发的用户访问令牌 |
| --- | --- | --- |
| 指定作用域的业务权限，例如 `system:user:list` | `authorities` | `authorities` |
| 本次登录实际使用的认证方式 | `authenticationMethods`，例如 `["password", "totp"]` | `amr`，例如 `["otp", "pwd"]` |
| 当前作用域的角色编码，例如 `["ROLE_TENANT_ADMIN"]` | `roles` | `roles` |
| 业务权限快照版本 | `permissionsVersion`（当前用户响应可为 `null`） | `permissionsVersion` |

用户访问令牌采用 RFC 9068 的可选 `roles` 声明。本项目在已支持角色信息的身份接口中也使用该名称，返回角色编码的字符串数组。Session 从当前作用域的用户主体读取角色；Bearer 及令牌诊断从已验签令牌读取角色。没有角色时返回 `[]`。角色编码保留原值，Camunda 在工作流边界沿用既有的组名映射。[RFC 9068 §2.2.3.1](https://www.rfc-editor.org/rfc/rfc9068.html#section-2.2.3.1)

先部署兼容读取器，再切换签发端和接口。新签发的用户访问令牌及新版接口只写 `roles`。旧令牌及旧版身份接口仍可在缺少 `roles` 时读取原 `roleCodes` 数组。如果 `roles` 已存在但为空或格式无效，角色结果为空。业务权限、认证因子和 OAuth scope 均不能补出角色。服务端既有 Session 的内部序列化字段继续使用其持久化格式。

当前用户接口返回当前作用域的展示快照。令牌诊断接口返回被检查令牌签发时的快照。业务操作仍由后端结合目标对象和当前策略裁决。

账号即使已绑定动态验证码，仅使用密码登录时，当前用户接口仍返回 `authenticationMethods: ["password"]`，新签发的 JWT 返回 `amr: ["pwd"]`。验证 TOTP 对应 `otp`。只有原始验证证据能确定具体方式时才加入 `amr`，无法映射出任何值时省略该可选字段。资源服务按原始凭据证明执行认证检查，因此已签发令牌中的旧拼写不影响判定。OAuth `scope` 表达客户端获准的访问范围。[RFC 8176 §2](https://www.rfc-editor.org/rfc/rfc8176.html#section-2)

OIDC ID Token 向客户端证明本次登录，使用发行方的固定 `sub`，保留框架生成的 `iss`、`aud` 及适用的 `nonce`、`sid` 等声明，并从原验证记录生成 `auth_time` 和可选的 `amr`。资源服务所用的 `authorities`、`roles`、活动作用域、权限版本及 `verified_factors` 放在用户访问令牌中。外部客户端若原先从 ID Token 读取项目扩展字段，需要切换到受支持的身份或资源接口。既有签名令牌在其剩余有效期内按既有格式处理。[OpenID Connect Core §2](https://openid.net/specs/openid-connect-core-1_0.html#IDToken)

OIDC 刷新沿用原登录的 `auth_time`。签名 JWT 对外使用 Unix 时间戳（秒）；Spring 生成刷新后的 ID Token 时使用日期对象。读取旧授权记录时，仅在刷新所用的内存对象中转换历史值，保留原签名及持久化元数据。格式错误或晚于原签发时间的值会导致刷新被拒。

HTTP 审计的 `userId` 记录平台稳定用户 ID。已认证的 Session 从主体或 MFA 详情取值，用户 Bearer 从已签名的 `userId` 取值。请求缺少可确认的平台用户 ID 时，该字段留空，请求结果仍记入审计。

受保护资源在 MVC 内判定已认证 Bearer 凭据失效时，返回 401 和 `WWW-Authenticate: Bearer error="invalid_token"`。已确认授权不足时，403 挑战可带 `insufficient_scope`；对象权限没有对应的 OAuth scope 时省略 `scope` 参数。浏览器 Session 继续使用原有错误处理。[RFC 6750 §3](https://www.rfc-editor.org/rfc/rfc6750.html#section-3)

**OIDC 账号关联。** 新版本以发行方和内部账号 ID 查询持久绑定。已签发的公开 `sub` 优先从历史签发回执恢复，新账号首次签发时取得固定 UUID。现存账号缺少历史证据时需要补录。客户端以 `(iss, sub)` 关联账号，并核对 UserInfo 和同次授权 ID Token 的 `sub` 完全一致。正式改名后使用新凭据登录，原绑定继续有效。[OpenID Connect Core §5.7](https://openid.net/specs/openid-connect-core-1_0.html#ClaimStabilityAndUniqueness) · [614 迁移及现场覆盖](acceptance/stable-subject-account-idempotency-20261203/README.md)

**幂等操作人。** 新版本对已认证用户的 HTTP 操作按活动作用域、内部账号 ID、HTTP 方法、路径和请求键去重。Session 与用户 Bearer 共用这份占用。仍有效的旧键可以拦截重试，保留原到期时间。切换前排空旧写入并核对旧键归属。[升级和回退步骤](TINY_PLATFORM_IDEMPOTENCY_KEY_CUTOVER.md) · [交叉重试验收](acceptance/stable-subject-account-idempotency-20261203/README.md)

新版接口和用户访问令牌只写一份业务权限。兼容已签发的旧令牌时，若存在 `permissions`，只使用其中的规范业务动作，即使为空也不从旧 `authorities` 补回。滚动发布先升级 Web 客户端及 Bearer 消费端，再升级身份接口和签发端。旧版 Web 收到新接口时可能隐藏功能按钮，应刷新到新版。

**`POST /sys/users/current/active-scope` 成功时**

- `bearerAuthorizationRequired`、`newActiveScopeType` 和 `newActiveScopeId`。现行 Maven 控制器用例分别断言纯 Session 为 false、Bearer 为 true，且响应无旧字段 `tokenRefreshRequired`。历史 Playwright 结果保留旧字段证据；现行用例按新字段复验。

**相关错误**

- `token_revoked`：用户 token/session 安全状态已过期；前端不得 silent retry，必须清理运行态并重新登录。
- `stale_permissions`：权限快照漂移；Vue Web 重读 Session principal，仍失败则回登录；只有独立 Bearer 客户端可按 OAuth2/OIDC 协议刷新或重新签发 token。
- `bearer_subject_user_mismatch`：主体 `userId` 与绑定用户不一致。  
- 历史码 `active_scope_switch_requires_session_principal`：**保留兼容**；当前主线以 §8.2 **M4 写及后续 Bearer 授权信号**为准。

---

## 9. 当前审计结论

基于当前实现，以下矩阵只描述后端同时服务不同客户端类型时的请求裁决，不代表 Vue Web 可以选择 Bearer。后端正式口径不是简单的：

- A：只有 Bearer
- B：只有 Session
- C：Bearer + Session

而应该是：

1. 区分认证主体来源与 active scope 来源
2. 对 Bearer + Session 并存再拆成“一致”和“冲突”两类
3. 对 `prompt=none` / silent renew 单独按授权服务器链处理

一句话：

**后端是“请求主体来源 + active scope 成对来源 + 冲突 fail-closed”的矩阵模型；Vue Web 则固定为 HttpOnly Session + CSRF。**
