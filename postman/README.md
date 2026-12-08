# tiny-platform 全量接口资产

适用当前 `sb4` 工作区。接口按作用域 → 业务域 → 资源组织，覆盖所有仓库 Controller、当前主应用框架与安全过滤器端点、独立 tiny-web 接口，以及仓库全部 protobuf RPC。

工作区：[tiny-platform](https://go.postman.co/workspace/tiny-platform~27a95f80-a054-4a84-ae20-521cd44b7776/overview)（personal）。6 个集合、1 个开发环境；当前生成结果见 `inventory/coverage-report.json`，其中 HTTP 业务请求、用例步骤和 gRPC 方法分别统计。目录分类仅用于查找，不构成授权或 `api_resource_binding`。

## 覆盖证据

- Java AST 解析 1358 个源码文件、83 个 Controller 文件，提取 465 个显式方法/路径组合。
- `inventory/runtime-routes.json` 来自现有 IDEA DEBUG dev 实例的只读 Spring 路由和过滤器元数据，采集时间见文件。展开 `/error` 的 ANY 方法后为 463 个运行态 MVC 方法/路径组合。
- 448 条源码路由在主应用实际注册；其余 17 条分别为 5 条条件启用的幂等接口、10 条 Camunda 禁用时的回退路由、2 条独立 tiny-web 控制器路由。条件与来源逐项记录，不将这些接口称为当前服务可调用。
- 已补齐实际安全链的登录/退出、OAuth/OIDC、issuer 路径变体、Actuator 和错误路由。未启用的第三方扩展、静态资源和 GET 隐式 HEAD/CORS 预检不重复作为业务接口。配置中声明但运行态未注册的 Actuator heapdump 不冒充可用路由。
- 编号服务 16 个 RPC、可选调度示例 1 个 RPC 均作为原生 gRPC 请求保存。独立 tiny-web 与 gRPC 服务本次未启动。
- `inventory/collection-coverage.json` 记录源码路由到本地稳定请求 ID 的映射；`coverage-report.json` 为本地精确覆盖检查；`cloud-verification.json` 为云端逐项内容读回结果。云端可分配与本地不同的 ID。

## OAuth 与 OIDC 回归

在原「认证与本人会话」集合中运行相应的用例文件夹。用例运行指南提供原文件夹和 Runner 入口。

- **OAuth 资源受众隔离**。用 default 租户测试账号，在同一 issuer 分别申请平台和编号资源。把平台 Access Token、编号 Access Token、平台 ID Token 及其 sub 填入本地私有变量，运行 HTTP 断言。编号只读 gRPC 请求使用原「tiny-platform · gRPC」集合的 ListRegulatoryEntries。编号令牌预期 OK，平台令牌预期 UNAUTHENTICATED。
- **OAuth 机密客户端续签**。dev 测试客户端使用 client_secret_basic、PKCE 和回调 http://127.0.0.1:8765/callback。复制首次授权码交换的刷新令牌到本地私有变量，开启 allowWrites 后运行。用例轮转令牌并验证旧刷新令牌失效。运行后通过原 /oauth2/revoke 请求清理本轮令牌。
- **OAuth 改名后主体与续签校验**。在 tiny-platform dev 的 Runner 中运行整个文件夹。专用账号须已有 tiny-postman-regression 客户端的 openid 和 profile 同意记录。使用本地环境的 oauthRenameUsername、oauthRenameUserId、oauthRenamePassword、oauthRegressionClientSecret 和平台账号的 password。用例只对配置完整的本机专用改名测试账号执行写入。用例自动登录、改名、检查旧令牌和静默授权、恢复原名并结束会话。运行时须执行到最后的恢复步骤。

密码、客户端密钥、授权码及令牌仅在本机私有配置或一次性 Runner 环境中使用。已有平台和租户账号用于授权操作，不作为改名目标。

## 平台导出测试数据

从「tiny-platform · 平台控制面 → 导出测试数据」进入，按「数据维护」「生成与导出」「完整用例」查找请求。完整用例提供 100/101 行 Flow 的请求；运行完整链路时选择原 Native Flow 的同步或异步分支。原接口目录和已保存的 Runner 与 Flow 链接仍可使用。

「平台控制面 → 用例 · 100/101 行 AUTO 导出 Flow」串接生成、导出和批量删除。每次运行分别使用生成命令 ID 和导出命令 ID，按新批次的产品编码导出。100 行同步下载，101 行后台交付。校验工作簿及交付结果后，按本批 ID 和修订号执行正式批量删除，每组最多 64 条，最后回查本批剩余 0 条。运行账号需要具备生成、读取、导出和批量删除授权。

dev 的 `AUTO` 同步门槛为 100 行。日常快测使用具备下载权限的平台账号和相同的导出列，分别筛选 100 行验证直接下载、101 行验证自动转后台。复跑下述十万行正式边界用例时，可用启动参数 `--tiny.export.native.sync-max-rows=100000` 将验收实例切回正式门槛。

「100 行 · 同步下载」和「101 行 · 自动转后台」使用保存的固定行数，面向本机 dev，**Cloud Run** 保持关闭。2026-12-07 使用 Postman CLI 串接两条分支的请求并实跑，确认 Excel 分别包含 100 和 101 条数据。后台任务下载后进入 `DELIVERED`，两批样本的逻辑删除标记均已通过数据库回查。

在 Postman 桌面版打开[《用例运行指南》](https://go.postman.co/doc/20b6d176-1452-496a-a1ae-53644a2d53fa)，点击「打开 100,000 行同步下载 Runner」或「打开 100,001 行自动转后台 Runner」。Runner 选用原环境 `tiny-platform dev`，点击 **Start run** 即可。两档都已保存筛选条件，从列表第二页发起。同步用例筛选状态 `OK`，后台用例使用全部平台数据。

两个入口都使用原环境里的平台账号和同源 CSRF。登录后核对平台作用域，结束时注销并确认再次读任务返回 401。每份工作簿逐行读取 ID、产品编码和状态，按数值 ID 排序后将三个字符串编码为每行一个 JSON 数组，以 LF 结尾，按 UTF-8 计算 SHA-256。期望摘要取自 2026-12-07 的本机独立 MySQL 快照（水位 `299753`）。数据有变化时应重新核实快照，再更新对应期望。

通用小样本仍可从「平台控制面 → 用例 · 导出测试数据的全部筛选结果」运行，也可传入下表的迭代数据。

| Runner 数据文件 | 验证内容 |
| --- | --- |
| [小样本](validation/export-test-data-smoke.json) | 产品编码单筛、产品与状态组合筛选、无匹配记录。预期分别为 1、1、0 行，空文件仍有表头。 |
| [交付边界](validation/export-test-data-boundaries.json) | 列表停在第二页。筛选 `status=OK` 得到 100,000 行并直接下载，无筛选得到 100,001 行并自动转后台。 |

筛选导出用例通过迭代数据提供预期行数、交付方式和要验证的筛选条件。运行这个用例时，将 `tiny-platform dev` 的本机 **Value** 列里 `allowWrites` 临时改为 `true`，关闭自动跟随重定向以断言原始登录和注销响应，选中从空 Cookie jar 开始，完成后恢复原设置。

上表 JSON 可以在支持迭代文件的桌面 Runner 中选择，或传给 Postman CLI 的 `-d`。当前桌面免费方案会在选择数据文件时提示升级，默认一行样本无需该功能。两份文件均在迭代内设置 `allowWrites=true`。预期行数对应本机已发布的验收数据，运行时先核对列表总数。自定义数据行可设置 `productCode`、`status`、`expectedRows`、`expectedMode` 和零基页码 `page`。

异步分支用受理响应中的任务 ID 核对列表与详情，生成中刷新须返回 200，发布后下载同一任务并核对交付终态。同步和异步分支都解压实际收到的 XLSX，核对所选三列（ID、产品编码、状态）、数据行数、唯一 ID、各行筛选条件及提交前列表样本。

**2026-12-07 修复前。** 从[平台控制面导出用例文件夹](https://go.postman.co/workspace/tiny-platform~27a95f80-a054-4a84-ae20-521cd44b7776/folder/5197044-c2c249a8-c856-439c-9327-f931b3eb4bd4)在 Postman 桌面 Runner 复用 `tiny-platform dev` 的平台登录信息实跑。默认筛选命中 1 行，`AUTO` 选择同步交付。下载的 XLSX 为 3,663 字节，ID、产品编码和状态均与提交前列表逐值一致。注销后读取任务返回 `401`。本轮 9 项断言通过 8 项。唯一失败项是以 `delivery=MANUAL` 调用 `POST /export/prepare/async`，预期 `400`，实收 `500`，请求 trace ID 为 `bf2ceec46b533f203cd831a9a5a568a5`。

任务 `61711e0b-e2ed-49d7-92c8-b554869cad7f` 交付后已过期，数据库保留了任务和过期的下载记录。该任务的文件清单、文件对象、文件分块、有效下载和预留字节均为 0。100,000 与 100,001 行两档本轮仅在本机模拟后端用 Postman CLI 验证，连同 0 行和 1 行场景共通过 42 项断言。

**2026-12-07 后端修复。** 为 `MANUAL` 新增使用生产 MVC 异常处理器的回归测试。修复前同一测试期望 `400`、实际 `500`。修复后收到 `400 application/problem+json`，业务码 `40001`，且未调用导出确认或执行服务。控制器契约测试 27/27 通过。[后端回归用例](../tiny-export/tiny-export-web/src/test/java/com/tiny/platform/infrastructure/export/web/NativeExportControllerContractTest.java)

**修复后桌面复测通过，9/9。** 13:04:48 在原 `tiny-platform dev` 环境用同一文件夹运行默认一行样本，耗时 15.647 秒，失败和脚本错误均为 0。后端为重启后的 IDEA Debug `TinyPlatformBootApplication`（`dev`，PID 99130，端口 9000）。`MANUAL` 预检返回 `400`（trace `202071e290d4c7c24117d0b7ea60fbc8`），独立的 `AUTO` 预检返回 `200` 并选择同步。Runner 解压了实际下载的 3,663 字节 XLSX，唯一数据行的 ID、产品编码和状态与列表均相符。注销后读取任务返回 `401`。本轮覆盖一行同步交付。

最终任务 `ddb6d896-f4ae-4c46-aa40-75054330d7da` 于 13:05:43 回收。在重启前，旧 Debug 进程曾再次返回 `500`，该轮正常分支产生任务 `46ea291f-e2cb-4163-82d9-a62ff8471386`。数据库回查两笔任务均为 `EXPIRED / DELIVERED`，各导出 1 行。两笔任务的文件引用均已清空，文件清单、文件对象、分块、有效下载及预留字节均为 0，各保留一条已过期的下载审计。全库预留字节与测试前一致。

**2026-12-07 桌面边界复测通过。** 从置顶指南分别打开两档 Runner，使用同一 IDEA Debug 实例。100,000 行直接返回 XLSX，10/10 项断言通过。100,001 行返回 202，生成中反复从列表和详情跟踪同一任务，发布后完成下载、交付和注销，80/80 项断言通过。两个实际工作簿的 300,000 和 300,003 个数据单元格均与独立 MySQL 快照匹配。14:02:19 复核行数、水位及三列数据摘要均与运行前一致。[任务、文件摘要与清理记录](../docs/acceptance/poi-6-fesod-rc7-20261204/README.md#postman-export-boundaries-20261207)

## 平台角色赋权审批示例

- **Runner**。「认证与本人会话 → 用例 · 平台审批终态与会话隔离」使用 `tiny-platform dev` 和本机平台账号配置。将 `approvalEvidenceId` 指向 dev 中一笔已生效且由独立审批人处理的申请。现有 dev 的示例为 `256`。Runner 检查详情返回 `200`、终态为 `APPLIED`、申请人与审批人不同，注销后重读返回 `401`。
- **Flow**。「tiny-platform · 平台审批只读追踪」复用平台控制面集合的审批详情 GET。先在桌面版通过原登录请求建立具有审批读取权限的平台会话，再打开 Flow。在请求方块的 `id` 字段可更换审批编号，点 **Run** 查看状态。示例 `256` 显示 `APPLIED`，`258` 显示 `CANCELED`。两个编号均在本机 dev 实跑。
- **写入闭环 Runner**。「认证与本人会话 → 用例 · 平台角色审批写入与精确撤销」仅在本机 dev 使用专用目标 3290 和角色 4093。申请人使用现有 `password`，独立审批人和普通租户账号分别使用本机私有变量 `approvalReviewerPassword`、`approvalTenantPassword`。使用仅本机启用的 `approvalLifecycleEnabled`，可直接从首页指南打开 Runner。建立三个独立会话后，运行器才会发起申请。测试分配使用十分钟截止时间，验收后按来源 ID 和修订号正式撤销。
- **数据库回查**。运行 `node postman/validation/verify-approval-lifecycle-db.mjs` 检查基线。运行后把本轮日志中的「审批写入回查标识」作为唯一参数，核对 GRANT 和 REVOKE 均由独立审批人生效、对应分配已由正式精确撤销移除、测试账号无有效分配及待审批残留。
- 2026-12-04 从原云端集合运行真实 dev，44 次 HTTP 请求、4 条断言通过。申请 259 由 1481 发起、3289 批准，普通租户带有效 CSRF 审批返回 `403`。撤销申请 260 精确移除分配 4469（修订 1）。只读回查确认两笔均为 `APPLIED`，无有效测试分配或待审批残留。三个会话均已注销。

## 更新与同步

在仓库根目录执行以下命令。

```sh
scripts/postman/sync.sh preview
scripts/postman/sync.sh apply
```

`preview` 重新生成、校验并预览差异，也是默认模式。`apply` 重新生成并校验，然后更新现有集合并逐项读回。发布前先看预览。

可在模式后追加已绑定的集合目录名，把云端集合操作限定在该集合，例如 `scripts/postman/sync.sh apply 9c7a739a`。

HTTP 集合推送后，脚本按生成顺序读回各层目录和请求。若 Postman 移动实体后仍保留旧显示名，脚本先比对请求方法、URL 和脚本，再按云端实体 ID 更新名称。完成后再次读回，检查名称和顺序。

同步「认证与本人会话」集合时，`apply` 从云端集合读回结果校验「用例运行指南」的会话和 OAuth 链接，包括六个请求的逐步链接，以及顺序、并发和 OAuth 用例各自的文件夹与 Runner。链接或受同步管理的登录说明有变化时，按原文档 ID 更新并再次拉取核验。

`preview` 和 `apply` 都会先运行同步回归测试，覆盖步骤移动和回滚时的补偿改名、乱序、改名后读回失败，以及测试失败时 `apply` 在访问工作区前以非零退出码中止。测试使用模拟集合、CLI 响应和临时命令替身，无需网络或 Postman 凭据。

日常使用只需这两个命令。机器需要 JDK、Node.js 22 和 Postman CLI，并登录已绑定的 Postman 工作区。数据处理使用 Node.js 内置模块，无需安装 npm 包。

现有集合通过 `sync.sh apply` 同步。脚本先检查每个绑定 ID 确实属于目标工作区，然后在临时目录移除生成的实体 ID，并使用 `--no-prepare` 上传。Postman CLI 1.73.0 携带本地 ID 更新既有集合时曾返回 HTTP 400。此方式保留集合 ID。Postman 会重新分配集合内的请求和目录 ID，应以集合 ID 和资源路径定位。上传会用仓库生成的内容替换集合中的内容，云端手工编辑应先移入生成器或另存。生成阶段执行 AST 提取、运行态快照交叉检查、生成、覆盖核验与 lint；同步入口先运行解析和同步回归测试。运行态快照不是每次生成自动刷新；新增当前注册路由时应重新采集真实环境并保留采集时间，不能修改快照来掩盖不一致。

`inventory/generated-files.json` 防止手工修改的生成文件被覆盖。持久修改应进入生成器；手工补充场景放到单独集合，避免覆盖生成资产。同步覆盖有明确绑定的集合和 `tiny-platform dev` 环境。生成阶段扫描 HTTP、gRPC 请求及示例、脚本中的变量引用，并补齐本地环境模板。预览列出云端缺项，应用时向原环境追加空变量并读回核验，保留已有变量及其值。密码和令牌只填本地私有值。不要仅凭 CLI diff 的名称/ID 差异宣称丢失或执行破坏性同步，应使用读回核验。

`exports/*.postman_collection.json` 是 5 个 HTTP 集合的便携导入文件；原生 v3 `collections/grpc/` 包含全部 RPC。源码与 protobuf 是当前事实来源；Java 类型生成的请求体仅为编辑模板，未解析的结构、响应状态和响应 schema 不虚构成 OpenAPI 保证。登录契约随当前主应用代码生成。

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

主应用使用 `GET /login` 打开登录页，`POST /login` 提交登录表单。原 `POST /auth/login` 已移除，调用方需直接切换至 `POST /login`。独立 tiny-web 的 JSON 登录使用 `{{tinyWebBaseUrl}}/authentication/login`，它有自己的服务地址和请求格式。

打开「认证与本人会话」集合中的原始请求 `POST /login`。在本地私有变量填写 `username`、`password` 后点击 Send，前置脚本会自动请求同源 `GET /csrf`，登录无需开启 `allowWrites`。租户登录启用 `tenantCode` 表单项并填写实际值，平台登录保持该项禁用。完成所需 MFA 后使用同一 Cookie jar 请求 `GET /sys/users/current`。

登录请求保留原始 302，查看 `Location`。若跳转到 TOTP 页面，完成验证或绑定，再读取当前账号确认 Session。若返回 `/login?error=true`，检查账号、密码和作用域。若返回 403，先核对 Cookie 与 CSRF 请求头是否来自同一会话。

进入 TOTP 验证页后，页面流程向 `POST /self/security/totp/check-form` 提交表单，传入当期六位 `totpCode` 和站内 `redirect`。JSON 调用使用 `POST /self/security/totp/check`，只发送字符串 `totpCode`，并读取 `success`。两种方式均沿用密码登录时的 Cookie 和 CSRF。每次验证选择其中一种方式，保留验证码的前导零。

`GET /self/security/status` 返回当前会话的 MFA 状态，按 `requireTotp` 决定是否继续挑战。完成测试后，以同一会话的 CSRF 调用 `POST /auth/logout`。浏览器验收确认退出返回 `302 /login?logout`，旧 Cookie 无法继续访问当前用户接口。

管理本人 TOTP 时，先调用 `GET /self/identity/totp` 读取世代和修订号，再按需发起登记。绑定 URI 仅在登记成功时返回，用于现场生成二维码。激活登记或撤销凭据后，按 `requiresRelogin` 重新登录。集合中的 URI 和验证码都是占位符。不要保存或共享真实 URI、验证码或二维码。

2026-12-02 本地验证使用现有 IDEA dev 后端和 Vite 前端。Postman CLI 执行 `GET /csrf`，返回 200，通过 1 条断言。实际 HTTP 检查确认缺少 CSRF 返回 403，虚构账号带有效 CSRF 登录返回 302 错误跳转，随后同一 Cookie 读取当前用户返回 401。仓库的 `platform-vue-login.spec.ts` 通过真实平台登录、会话读回及带 CSRF 注销用例。真实成功登录由浏览器用例执行。

选择 `tiny-platform dev` 环境。主应用默认 `http://localhost:9000`；独立应用和 gRPC 地址默认空，必须填写实际服务地址。Web 使用 Session Cookie 和 CSRF；OAuth 客户端及 gRPC 凭据使用独立变量，不能将 Web 控制面统一改为 Bearer。用户名、密码、Cookie 和令牌不写入版本化文件或共享变量。

除 `POST /login` 外，HTTP 写请求及授权等敏感 GET 默认由 `allowWrites=false` 保护。编号和调度 RPC 写调用默认 `allowGrpcWrites=false`。只有准备好真实输入、修订号、明确执行范围和正式补偿后才临时开启。主应用 Web 写请求会在发送前取得当前 Session 的 CSRF token。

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
