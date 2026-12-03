# tiny-platform 全量接口资产

适用当前 `sb4` 工作区。接口按作用域 → 业务域 → 资源组织，覆盖所有仓库 Controller、当前主应用框架与安全过滤器端点、独立 tiny-web 接口，以及仓库全部 protobuf RPC。

工作区：[tiny-platform](https://go.postman.co/workspace/tiny-platform~27a95f80-a054-4a84-ae20-521cd44b7776/overview)（personal）。6 个集合、1 个开发环境；520 个 HTTP 接口请求、9 个会话用例步骤和 17 个 gRPC 方法。目录分类仅用于查找，不构成授权或 `api_resource_binding`。

## 覆盖证据

- Java AST 解析 1358 个源码文件、83 个 Controller 文件，提取 465 个显式方法/路径组合。
- `inventory/runtime-routes.json` 来自现有 IDEA DEBUG dev 实例的只读 Spring 路由和过滤器元数据，采集时间见文件。展开 `/error` 的 ANY 方法后为 463 个运行态 MVC 方法/路径组合。
- 448 条源码路由在主应用实际注册；其余 17 条分别为 5 条条件启用的幂等接口、10 条 Camunda 禁用时的回退路由、2 条独立 tiny-web 控制器路由。条件与来源逐项记录，不将这些接口称为当前服务可调用。
- 已补齐实际安全链的登录/退出、OAuth/OIDC、issuer 路径变体、Actuator 和错误路由。未启用的第三方扩展、静态资源和 GET 隐式 HEAD/CORS 预检不重复作为业务接口。配置中声明但运行态未注册的 Actuator heapdump 不冒充可用路由。
- 编号服务 16 个 RPC、可选调度示例 1 个 RPC 均作为原生 gRPC 请求保存。独立 tiny-web 与 gRPC 服务本次未启动。
- `inventory/collection-coverage.json` 记录源码路由到本地稳定请求 ID 的映射；`coverage-report.json` 为本地精确覆盖检查；`cloud-verification.json` 为云端逐项内容读回结果。云端可分配与本地不同的 ID。

## 更新与同步

在仓库根目录执行以下命令。

```sh
scripts/postman/sync.sh preview
scripts/postman/sync.sh apply
```

`preview` 重新生成、校验并预览差异，也是默认模式。`apply` 重新生成并校验，然后更新现有集合并逐项读回。发布前先看预览。

可在模式后追加已绑定的集合目录名，把云端集合操作限定在该集合，例如 `scripts/postman/sync.sh apply 9c7a739a`。

HTTP 集合推送后，脚本按生成顺序读回各层目录和请求。若 Postman 移动实体后仍保留旧显示名，脚本先比对请求方法、URL 和脚本，再按云端实体 ID 更新名称。完成后再次读回，检查名称和顺序。

同步「认证与本人会话」集合时，`apply` 从云端集合读回结果校验「用例运行指南」的 10 个链接，包括原六步的逐步链接，以及顺序和并发用例各自的文件夹与 Runner。链接有变化时，按已绑定文档 ID 更新并再次拉取核验。原有说明沿用云端版本。

`preview` 和 `apply` 都会先运行同步回归测试，覆盖步骤移动和回滚时的补偿改名、乱序、改名后读回失败，以及测试失败时 `apply` 在访问工作区前以非零退出码中止。测试使用模拟集合、CLI 响应和临时命令替身，无需网络或 Postman 凭据。

日常使用只需这两个命令。机器需要 JDK、Node.js 22 和 Postman CLI，并登录已绑定的 Postman 工作区。数据处理使用 Node.js 内置模块，无需安装 npm 包。

现有集合通过 `sync.sh apply` 同步。脚本先检查每个绑定 ID 确实属于目标工作区，然后在临时目录移除生成的实体 ID，并使用 `--no-prepare` 上传。Postman CLI 1.73.0 携带本地 ID 更新既有集合时曾返回 HTTP 400。此方式保留集合 ID。Postman 会重新分配集合内的请求和目录 ID，应以集合 ID 和资源路径定位。上传会用仓库生成的内容替换集合中的内容，云端手工编辑应先移入生成器或另存。生成阶段执行 AST 提取、运行态快照交叉检查、生成、覆盖核验与 lint；同步入口先运行解析和同步回归测试。运行态快照不是每次生成自动刷新；新增当前注册路由时应重新采集真实环境并保留采集时间，不能修改快照来掩盖不一致。

`inventory/generated-files.json` 防止手工修改的生成文件被覆盖。持久修改应进入生成器；手工补充场景放到单独集合，避免覆盖生成资产。同步覆盖有明确绑定的集合和 `tiny-platform dev` 环境。生成阶段扫描 HTTP、gRPC 请求及示例、脚本中的变量引用，并补齐本地环境模板。预览列出云端缺项，应用时向原环境追加空变量并读回核验，保留已有变量及其值。密码和令牌只填本地私有值。不要仅凭 CLI diff 的名称/ID 差异宣称丢失或执行破坏性同步，应使用读回核验。

`exports/*.postman_collection.json` 是 5 个 HTTP 集合的便携导入文件；原生 v3 `collections/grpc/` 包含全部 RPC。源码与 protobuf 是当前事实来源；Java 类型生成的请求体仅为编辑模板，未解析的结构、响应状态和响应 schema 不虚构成 OpenAPI 保证。此任务录入现有接口，没有改动接口实现。

## 调用与凭据

在集合中打开要测试的请求，选择开发环境，检查 `baseUrl` 与已登录会话的主机一致。根据请求说明在 Params、Headers 或 Body 中填写实际值，再点击 Send。Examples 中的虚构数据用于阅读和对照；实际发送内容以请求编辑器为准。无会话的接口可以直接验证，例如 `GET /csrf`。受保护的接口先完成下方登录与作用域检查。

例如，测试租户用户资料时，在本地变量中填写从当前租户用户列表取得的 `userId`，然后发送 `GET /sys/users/{userId}/profile/edit`。如需验证保存，将其返回的 `revision` 填入本地 `profileRevision`，编辑 PUT 请求的 `profile`，针对可恢复的测试用户临时启用 `allowWrites` 后发送。模板会提供命令 UUID，前置脚本会获取同一会话的 CSRF。重试同一提交时使用原 UUID。

### 从登录开始

在原有「tiny-platform · 认证与本人会话」集合中，运行「用例 · 平台登录到工作台并注销」文件夹并选择 `tiny-platform dev`。Runner 使用已有的本地账号变量登录一次，六步共用同一个 Cookie jar。登录和注销前自动获取 CSRF，依次验证 `platform_admin`、`PLATFORM`、无需 TOTP、菜单树可加载和注销后身份接口返回 `401`。登录响应若跳转到登录或 TOTP 页面，用例会失败并停止该次运行。

同一集合里的「用例 · 登录后并发读取工作台接口」验证同一会话的并发读取。选择 `tiny-platform dev` 运行。登录后脚本同时发出当前用户、MFA 状态和菜单树三个 GET 请求，并分别断言返回 `200`。Runner 等待三个响应后执行注销，再验证当前用户接口返回 `401`。

### 并发用例五轮真实后端回归

在仓库根目录运行：

```sh
node postman/validation/verify-workbench-concurrency.mjs
```

运行前启动 IDEA DEBUG dev 后端，准备 Node.js 20+、Postman CLI 和 MySQL 客户端。通过本地进程环境提供 `POSTMAN_DEV_PASSWORD`（dev 测试账号 `platform_admin` 的密码）和项目的 `DB_*` 或 `E2E_DB_*` 连接变量。脚本默认使用 `http://localhost:9000` 和 `logs/tiny-platform.log`，可用 `POSTMAN_DEV_BASE_URL`、`POSTMAN_BACKEND_LOG` 和 `MYSQL_BIN` 指定本机地址、日志或客户端。运行期间请独占 dev 后端的登录及工作台流量，以免其他会话混入日志。

脚本运行原集合的仓库导出，每轮启动新的 Postman CLI 进程并传入空 Cookie jar。它核验 8 条 Postman 断言，从后端日志确认一次登录、三个 `200` 请求有共同重叠且注销在读完之后、注销后返回 `401`，并检查本轮无会话唯一键冲突。MySQL 只读事务以本轮前的登记基线和日志时间核对唯一新增会话、该会话的记录数和注销状态。任一检查失败都会返回非零退出码。

按用户实际调用顺序验收接口：获取 CSRF → 提交登录 → 按需完成 MFA → 读回当前账号和活动作用域 → 调用该作用域下的业务接口 → 注销并验证旧会话失效。平台与租户使用各自的会话验证。业务接口的请求示例应说明前置步骤和每个 ID 的获取方式，给出实际 HTTP 字段的类型、必填性、取值及成功和关键失败响应。已保存示例和实际运行通过的用例分别记录。

打开「认证与本人会话」集合中的原始请求 `POST /auth/login`。在本地私有变量填写 `username`、`password` 后点击 Send，前置脚本会自动请求同源 `GET /csrf`，登录无需开启 `allowWrites`。租户登录启用 `tenantCode` 表单项并填写实际值，平台登录保持该项禁用。完成所需 MFA 后使用同一 Cookie jar 请求 `GET /sys/users/current`。

登录请求保留原始 302，查看 `Location`。若跳转到 TOTP 页面，完成验证或绑定，再读取当前账号确认 Session。若返回 `/login?error=true`，检查账号、密码和作用域。若返回 403，先核对 Cookie 与 CSRF 请求头是否来自同一会话。

进入 TOTP 验证页后，页面流程向 `POST /self/security/totp/check-form` 提交表单，传入当期六位 `totpCode` 和站内 `redirect`。JSON 调用使用 `POST /self/security/totp/check`，只发送字符串 `totpCode`，并读取 `success`。两种方式均沿用密码登录时的 Cookie 和 CSRF。每次验证选择其中一种方式，保留验证码的前导零。

`GET /self/security/status` 返回当前会话的 MFA 状态，按 `requireTotp` 决定是否继续挑战。完成测试后，以同一会话的 CSRF 调用 `POST /auth/logout`。浏览器验收确认退出返回 `302 /login?logout`，旧 Cookie 无法继续访问当前用户接口。

管理本人 TOTP 时，先调用 `GET /self/identity/totp` 读取世代和修订号，再按需发起登记。绑定 URI 仅在登记成功时返回，用于现场生成二维码。激活登记或撤销凭据后，按 `requiresRelogin` 重新登录。集合中的 URI 和验证码都是占位符。不要保存或共享真实 URI、验证码或二维码。

2026-12-02 本地验证使用现有 IDEA dev 后端和 Vite 前端。Postman CLI 执行 `GET /csrf`，返回 200，通过 1 条断言。实际 HTTP 检查确认缺少 CSRF 返回 403，虚构账号带有效 CSRF 登录返回 302 错误跳转，随后同一 Cookie 读取当前用户返回 401。仓库的 `platform-vue-login.spec.ts` 通过真实平台登录、会话读回及带 CSRF 注销用例。真实成功登录由浏览器用例执行。

选择 `tiny-platform dev` 环境。主应用默认 `http://localhost:9000`；独立应用和 gRPC 地址默认空，必须填写实际服务地址。Web 使用 Session Cookie 和 CSRF；OAuth 客户端及 gRPC 凭据使用独立变量，不能将 Web 控制面统一改为 Bearer。用户名、密码、Cookie 和令牌不写入版本化文件或共享变量。

除 `POST /auth/login` 外，HTTP 写请求及授权等敏感 GET 默认由 `allowWrites=false` 保护。编号和调度 RPC 写调用默认 `allowGrpcWrites=false`。只有准备好真实输入、修订号、明确执行范围和正式补偿后才临时开启。主应用 Web 写请求会在发送前取得当前 Session 的 CSRF token。

从「租户及业务控制面 → 身份与账号」集合中的 `GET /sys/users/current` 开始。使用本地已登录会话的 Cookie，确认账号和当前作用域。读取 `authorities` 获取业务权限，读取 `authenticationMethods` 确认此次认证实际使用的方式。`roles` 提供当前作用域的角色编码数组。在平台令牌诊断响应中，这三个字段描述被检令牌签发时的状态。[OpenAPI 契约](specs/identity-projections.openapi.json)

安装项目已有的前端依赖后，在仓库根目录执行 `node --test scripts/postman/identity-projections.test.mjs` 验证角色编码的唯一性和 Unicode 长度边界。

Bearer 客户端应同时读取 HTTP 状态和 `WWW-Authenticate`。原访问令牌已失效时，401 携带 `Bearer error="invalid_token"`。服务端判定业务操作缺少完整授权时，403 携带 `Bearer error="insufficient_scope"`。其他策略拒绝可以只返回 `Bearer`；具体原因见原响应体。ID Token 用于客户端验证登录，调用业务 API 使用 access token。新签发的用户 JWT 将可确认的密码和一次性密码验证分别编码为 `amr` 的 `pwd` 和 `otp`。

切换租户前，在本地变量中设置有资格访问的 `targetTenantId`，再临时启用写请求。切换平台时将请求体改为 `{"scopeType":"PLATFORM","scopeId":null}`。切换成功后再读一次当前账号，核对服务端作用域。切换接口保存了 200、403、409 示例，示例 ID 为虚构值。不要共享 Cookie 或将示例 ID 当作实际目标。

手工核对过的说明、示例和断言随 `scripts/postman/collections.mjs` 重新生成。自动提取的查询参数和请求头说明基于 Spring 声明。其他接口的 DTO 模板仍需按实际业务规则填写，尚未逐项补写响应示例。

写接口说明时，按调用方实际发送的位置说明字段：路径、查询、请求头、Cookie 或请求体。记录必填性、格式、默认值、取值来源和业务约束，并解释成功响应的主要字段和常见错误的处理方式。Spring 注入的 Servlet 对象、认证对象等不属于客户端参数。控制器和源码位置可用于追溯，放在调用说明后面。

## 已执行验证与边界

- 前端源码扫描核对了 215 处以 `/` 开头的直接 `request.get/post/put/delete/patch` 调用。对其中的动态路径按实际取值展开，覆盖导出预检的同步、异步两条路由，以及租户成员单项和批量的暂停、恢复、移除六条路由。
- 已从前端源码核对 `fetch`、`fetchWithAuth`、`fetchWithCorrelationId`、安全请求封装和 `EventSource` 调用涉及的 16 个方法与路径。匹配请求均已录入并保存响应示例，覆盖 CSRF、当前会话、退出、授权事件、登录历史、租户详情、菜单缓存、安全会话及头像读写。

- 原集合更新验证：认证集合从 51 项临时增加到 52 项，同时修改已有 `GET /csrf` 的说明。云端按原集合 ID 读回，两项变更均生效。随后用仓库基线批量更新 6 个原集合，创建 0、删除 0、失败 0。

- 本地覆盖核验包含 520 个 HTTP 请求和 17 个 gRPC 方法。HTTP 均含响应示例，gRPC 均含成功示例。结构校验扫描 539 个文件，0 错误、0 警告。见 [覆盖报告](inventory/coverage-report.json) 和 [示例缺口](inventory/example-gaps.json)。
- 云端按原集合 ID 读回核验了 537 个请求和 597 个示例。HTTP 示例核对名称、状态码、响应头和响应体。gRPC 示例核对请求消息、响应状态码和响应消息。见 [云端核验记录](inventory/cloud-verification.json)。
- 移除登录开关前的 HTTP 防写验证执行了 273 个前置脚本，实际请求 0，失败 0。
- 现有 dev `/csrf` 实际调用：200，1 个断言通过。
- Postman CLI 使用集合预填的 `example` 路径发送了 OAuth 授权服务器发现、受保护资源发现、OIDC 发现和 JWKS 四个请求，均返回 200，4 项断言通过。运行记录见 [discovery-variants-run.txt](validation/discovery-variants-run.txt)。
- 额外匿名 `GET /sys/users/current` 检查：10 秒请求超时 `ESOCKETTIMEDOUT`，1 个请求失败、1 个断言失败；未取得响应，不能断言匿名拒绝检查通过。原无超时限制的探测已终止，未改变服务配置。
- 未执行全量业务写入、全量权限矩阵或 gRPC 业务回归；全量录入和结构/内容核验不等于全量业务验收。
