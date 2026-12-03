# Vue Web 启动与 Session 认证编排

## 最终边界

Vue Web 固定使用同源 `HttpOnly Session + CSRF`。浏览器不加载 OIDC client，不持有 access/refresh token，不注册 OAuth callback 或 silent-renew 页面，也不注入 `Authorization`。

CLI、移动端、第三方和服务间调用继续由后端 `/oauth2/**` 提供 OAuth2/OIDC Bearer；该协议能力不进入 Vue 构建产物。

## 启动顺序

```text
main.ts
  -> /bootstrap
  -> authBootstrap: GET /sys/users/current (credentials: include)
  -> securityBootstrap: GET /self/security/status
  -> permissionBootstrap: GET /sys/menus/tree
  -> 注册动态业务路由
  -> redirect 到净化后的内部目标
```

登录页、`/bootstrap`、TOTP 安全流程页和异常页属于启动守卫 bypass。业务页在 boot 未 ready 时统一回到 `/bootstrap?redirect=...`，不得在 router guard 内请求菜单或重建权限。

## 登录和工作台的等待反馈

提交有效的登录表单后，按钮立即显示“正在登录…”。获取本次 CSRF 和提交原生表单共用一个提交状态，连续点击或按回车只提交一次。获取 CSRF 失败后可以在原表单重试。

启动页按实际执行阶段显示“正在核验身份”“正在检查安全设置”“正在加载菜单”。需要设置、选择或完成两步验证时，加载动画停止，页面给出对应操作提示。

工作台的幂等指标汇总和热点排行分别请求，各有 15 秒时限。任一项超时或服务暂时不可用，页面保留侧栏和另一项的结果，可点击对应卡片的重试按钮。权限拒绝会收起受限指标，会话失效仍交由全局认证流程处理。

## 请求契约

- GET/HEAD/OPTIONS 携带 Session Cookie（`credentials: include`）。
- POST/PUT/PATCH/DELETE 先读取当前 Session 对应的 CSRF token，再携带 Cookie 与 CSRF header。
- Axios/fetch 包装器必须删除调用方误传的 `Authorization`。
- 401 清理前端运行态并回登录页；`stale_permissions` 不刷新 token、不静默重试。
- active scope 切换后重读 `/sys/users/current` 并重建菜单/权限运行态。

## 验证

```bash
bash tiny-oauth-server/scripts/verify-web-session-only-boundary.sh
cd tiny-platform-ui
npm run type-check
npm run test:unit
npm run build-only
```

真实联动默认执行 `bash tiny-oauth-server/scripts/verify-platform-local-dev-stack.sh`。

### 2026-10-19 服务不可用恢复入口

`/exception/503` 独立于业务布局与菜单引导。网络连接失败使用 `reason=connection`，不显示伪造的 HTTP 503；真实网关502/504保留响应状态。异常页只提供重试，不再通过首页/上一页反复进入故障链。恢复目标仅允许站内业务路径，排除异常、登录、安全验证、bootstrap和后端认证入口；原查询参数保留。

重试调用完整认证、安全状态和菜单/PBAC引导，不重放业务命令。每次认证恢复读取服务器当前会话，不能复用失败后被吞掉的初始化结果；认证读取有8秒中止边界。服务仍不可用留在异常页；确定无会话才进入登录，继续携带原目标。页面跳转不提供未提交表单恢复能力。

本地实际验证：停止原IDEA DEBUG PID20224，9000无监听，独立异常页可显示；点击重试后留在原异常地址，显示服务仍不可用。恢复原IDEA DEBUG PID23677后重试进入带 `/system/role` redirect 的登录页；platform_admin完成本人TOTP后实际回到角色页并展示列表。中间一次认证窗口回到login，原因未证实，未计为成功，重新登录后完成末步核验。未写业务数据或权限，无业务测试数据待清理。54项相关定向测试通过；最终503/request复验另41项通过（以实际日志为准），类型检查通过。

### 2026-11-27 角色列表读取超时与恢复

角色列表和页面按钮读取的客户端时限为 30 秒。列表超时会清空旧数据，管理员可在角色页重试。按钮读取仍按服务端返回的身份、作用域和有效期决定可见性。其他需要进入恢复页的 Axios 请求超时时使用 `reason=timeout`，显示“请求超时”。

顶栏使用最近一次经服务端核验的 Session 身份显示当前用户。可见页面每 15 秒复核一次身份，同一时间只发起一次后台复核。如果 20 秒仍无法完成当前身份复核，应用会清除已加载的授权并进入恢复页。首次进入和点击恢复页重试的认证时限仍为 8 秒。

本机 Chrome 使用同一平台会话从原异常页点击“重试”，菜单读取返回 304（8.553 秒），角色列表返回 200（4.132 秒），按钮读取返回 200（5.680 秒）。页面显示 10 行角色，每行可见“编辑”和“展示与业务授权”。随后两次后台身份复核均返回 200，浏览器保持在 `/system/role`。

### 2026-11-28 登录等待与工作台局部恢复

Chromium 使用测试浏览器内的模拟响应完成了以下操作。

- 延迟本次登录的 CSRF 响应后，按钮立即显示“正在登录…”。再次点击和按回车期间，登录请求数为 0。放行后浏览器只提交一次原生表单，保留租户和 CSRF 字段，并进入两步验证页。
- 指标汇总首次返回 503，工作台仍展示热点排行。点击“重试指标汇总”后显示 18 个通过请求。汇总共请求 2 次，热点共请求 1 次。
- 热点请求发生网络错误时，汇总仍显示 18 个通过请求，从侧栏可直接进入幂等治理页。

本机 dev Chrome 另行验证了从工作台根路径进入正式登录页。该浏览器当时没有有效会话，本轮未测量真实账号从登录到工作台的总耗时。

### 2026-11-28 优化前后对照

使用 11 月 27 日留存的生产模式前端构建与本次生产模式构建，在 Chromium 153.0.8010.12 中运行相同的模拟服务。每次打开全新的浏览器上下文，点击平台登录，等页面显示“暂不设置，继续访问”后自动点击。两版都执行了可选两步验证页面的状态读取。提交前 CSRF 固定延迟 800 ms，菜单 300 ms，健康场景的汇总与热点分别为 160 ms 和 120 ms。每版预热一次，正式样本交替运行。

下表以点击登录为起点，单位为毫秒，每格列出三次健康样本和中位数。

| 观测点 | 旧版三次 | 旧版中位数 | 新版三次 | 新版中位数 |
| --- | --- | ---: | --- | ---: |
| 登录按钮禁用且文案变为登录中 | 807、809、808 | 808 | 1、1、1 | 1 |
| 工作台出现且侧栏有可见宽度 | 1961、1952、1959 | 1959 | 1946、1965、1953 | 1953 |
| 工作台同时显示正确汇总值与热点 | 2145、2136、2143 | 2143 | 2124、2144、2131 | 2131 |

按钮的 DOM 状态提前约 807 ms 更新。工作台和完整指标的两组样本区间都重叠，本次健康样本不足以证明端到端提速。

| 场景 | 旧版 | 新版 |
| --- | --- | --- |
| 汇总首次返回 503，每版三次 | 3/3 跳转到异常页，侧栏和卡片重试均不可用 | 3/3 保留热点并在工作台重试成功。汇总请求两次、热点一次，随后均能从侧栏进入治理页 |
| 汇总在 6 秒后正常返回，每版一次 | 超过原来的 5 秒时限，跳转到异常页 | 工作台在点击后 1994 ms 可用，8019 ms 时两项指标均已显示 |

此次共 14 份正式样本。超时的判断和页面恢复行为可以据此复核。真实 dev 登录入口已返回 200，但现场缺少符合项目自动化规则的专用非 CI 身份，真实后端端到端耗时仍缺少同条件对照。[原始样本](../../../docs/acceptance/login-ux-20261128/samples.ndjson) · [比较脚本](../../scripts/compare-login-ux.mjs)

复跑时保留旧产物，在 `tiny-platform-ui` 执行下列命令，分别传入已留存的旧构建和独立的新构建目录。

```bash
npm run build-only -- --outDir "$NEW_DIST"
node scripts/compare-login-ux.mjs "$OLD_DIST" "$NEW_DIST" 3
```

本次两份 `index.html` 的 SHA-256 分别为旧版 `1da0bcb67f4b6b6033cd84be44808996895eb9e2a0d8b647a282b10b8f7732f2` 和新版 `20d33704f42ab888af5412a9becca50d6602e2e105fbb143edb66067e848fc97`。

### 2026-11-28 本机 dev 登录到工作台的后端耗时

取 11 月 27、28 日的 dev 请求日志，按请求和链路标识去重，分别统计同一路径、方法及状态码。两天的样本包含后台刷新。并行请求存在时间重叠，各行耗时不能相加得到登录总耗时。

| 请求与响应 | 样本数 | 中位数 | 最大值 |
| --- | ---: | ---: | ---: |
| `POST /auth/login` 302 | 5 | 1.96 s | 4.43 s |
| `GET /self/security/status` 200 | 31 | 1.48 s | 2.50 s |
| `GET /self/identity/totp` 200，进入两步验证设置页时 | 6 | 4.00 s | 4.36 s |
| `GET /sys/users/current` 200 | 128 | 2.05 s | 16.37 s |
| `GET /sys/menus/tree` 304 | 24 | 7.13 s | 13.36 s |
| `GET /metrics/idempotent` 200 | 4 | 5.47 s | 11.18 s |
| `GET /metrics/idempotent/top-keys` 200 | 4 | 5.60 s | 7.94 s |

**先校准 dev 耗时。** 在同一 dev JVM 短时开启 JFR，连续四次本机公开 `GET /csrf` 分别耗时 983、1088、1062、1122 ms。请求线程在 Logback 控制台输出栈中有四次超过 10 ms 的文件写，合计 3642 ms。另一组三次耗时 969、140、2230 ms，其中最快一次没有超过 10 ms 的写。dev 配置开启 Spring Security TRACE 并同步输出控制台。可在同一登录流程、相同日志输出目标下单独调低诊断日志级别做对照，保留决策审计。以上占比只适用于这四个请求。[dev 日志级别](../../../tiny-platform-boot/src/main/resources/application-dev.yaml) · [Logback 配置](../../../tiny-platform-boot/src/main/resources/logback-spring.xml)

**P1 · 菜单直接影响进入业务区。** 11 月 28 日 14:30 的菜单请求 7.986 s 后返回 304。代码在生成已授权菜单后才比较 ETag。该时段只有一次菜单请求，同一主体的菜单审计有 31 条候选决策、1 条列表范围决策、25 条页面决策和 3 条祖先目录决策，每条都同步写入独立的自动提交连接。31 个候选按执行分支对应 93 次带共享锁的读取，这是根据代码计算的次数。首批决策首末相隔 1.574 s，列表范围决策至第二批首条相隔 1.703 s，第二批首末相隔 1.039 s。审计按时间和主体关联，缺少逐 SQL 耗时。优先批量读取候选菜单和作用域条件，保留逐项授权、到期及撤权检查、锁定顺序和审计证据。[菜单查询](../../../tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/menu/pbac/MenuQueries.java) · [菜单投影和 ETag](../../../tiny-access-control-web/src/main/java/com/tiny/platform/application/controller/menu/runtime/MenuRuntimeTreeService.java)

11 月 27 日出现两次证明到期的菜单 403（7.941、8.215 s），另一次菜单 500（15.374 s）有 `Invalid snapshot freshness contract` 堆栈。菜单的预检查和执行器构造快照分别取时钟，过期可能落在两次检查之间，普通参数异常会错过现有的一次重建。适合用可控时钟覆盖这个边界，区分到期与非法策略代次。验收时同时检查菜单 200/304、无权页面不可见及到期响应，不单独追求 304 速度。[快照时效检查](../../../tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/application/pbac/PbacExecutionService.java) · [菜单事务](../../../tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/menu/pbac/MenuTransaction.java)

**P1 · 同账号并发时的数据库锁等待。** 11 月 27 日白天有 8 条按主键校验账号状态的 `FOR UPDATE`，扫描一行，耗时 1.16–3.61 s，几乎全部为 MySQL 记录的锁等待。11 月 28 日的应用堆栈进一步定位到 `GET /self/authorization/events` 在进入事件流前复核原凭据时取得同一类排他锁。凭据校验使用独立事务。历史记录无法还原当时的持锁者。11 月 27、28 日另有约 769、920 s 的等待跨越 macOS 睡眠和唤醒，单列处理。应在清醒环境记录等待事务与持锁事务，比较同账号串行及并行请求，验证共享读与停用、撤权并发的语义，再决定哪些只读校验可缩小锁范围。[原凭据复核](../../../tiny-identity-access-jpa/src/main/java/com/tiny/platform/identityaccess/infrastructure/jpa/pbac/JdbcCredentialAuthenticationAcceptance.java) · [账号行锁](../../../tiny-identity-access-jpa/src/main/java/com/tiny/platform/identityaccess/infrastructure/jpa/pbac/JdbcVerifiedCredentialFence.java)

**P2 · 工作台指标。** 11 月 28 日 14:30 两项指标从进入 HTTP 授权管理器到安全过滤链放行为 1.931、0.947 s，从放行到写响应头为 2.428、2.557 s。前段存在一个同步区，每次在里面读取、校验完整 HTTP 执行绑定；当前有 438 条路由。未取得这两次请求争抢该同步区的直接证据。后段各自锁定角色授权来源，按当前主体的 12 个候选角色及 208 个不同权限计算，每项指标仅这一段即有 269 条 SELECT。同一连接、同一组 208 个主键的五组无锁对照，逐个读取中位数 38.50 ms，批量为 1.18 ms。两项指标聚合 SQL 在 MySQL 摘要中的最大执行时间分别为 1.442 和 2.294 ms。下一步应分别测量进入同步区的等待、绑定装载、授权来源锁定和指标聚合。改动按相同策略版本及撤权后请求核对授权结果。[HTTP 绑定加载](../../../tiny-access-control-web/src/main/java/com/tiny/platform/accesscontrol/adapter/web/pbac/TinyAuthorizationManager.java) · [授权来源读取](../../../tiny-identity-access-jpa/src/main/java/com/tiny/platform/identityaccess/infrastructure/jpa/pbac/JdbcPlatformRoleGrantFence.java) · [指标实现](../../../tiny-idempotent/tiny-idempotent-web/src/main/java/com/tiny/platform/application/idempotent/pbac/PbacIdempotentMetricsQueries.java)

**P2 · 当前身份；随后排查登录提交和安全状态。** 多次当前身份请求从过滤链放行到写响应头耗时 1.22–1.49 s。当前接口为了返回 `hasAvatar` 会执行完整的本人头像读取，存在头像时还会创建及关闭输出租约。应先给身份组装和头像读取分别计时，再评估复用相同对象授权的元数据查询。同期安全状态四次请求放行到写响应头仅 81–225 ms；登录提交只有五个成功重定向样本，暂不能把耗时归到密码校验或 TOTP 查询。本轮现场浏览器已回到登录页，授权菜单使用已有真实请求记录；没有新的已登录端到端对照。[当前身份](../../../tiny-identity-access-web/src/main/java/com/tiny/platform/application/controller/user/UserController.java) · [头像读取](../../../tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/user/pbac/JdbcNativeAvatarCommands.java)

登录提交耗时最长的一次为 4.429 s。按同一请求线程的同步日志，进入认证提供方到记录保存 Session 安全上下文经过 2.632 s，随后到写响应头又经过 1.577 s。11 月 28 日 14:30 的一次成功提交总计 1.842 s，相应两段为 1.220 s 和 0.549 s。后续计时应同时覆盖认证、Session 建立与登录成功后的响应处理。

### 2026-11-28 后端优化及吞吐复测

- 菜单按批锁定候选项与其条件，按层级读取显式角色选择。每个对象仍作授权判定并写审计，读取中证明到期使用现有的一次重建。31 个候选的锁定查询从 93 次降至 2 次。相同平台和租户主体分别返回完全相同的 84 项与 48 项显式选择。[菜单与授权来源的 MySQL 对照](../../../docs/acceptance/login-ux-20261128/backend-read-benchmark.md)
- HTTP 路由加载在同步区外完成，每次仍核对现行数据库绑定和操作目录。相同内容复用解析及校验结果。指标的角色来源按有序主键批量锁定权限。相同实例、4 并发下，路由绑定读取从 124.18 提升至 398.21 次/秒，完整角色来源锁定从 45.94 提升至 110.95 次/秒。[六轮原始数据](../../../docs/acceptance/login-ux-20261128/backend-read-samples.tsv)
- 已有凭据复核使用共享账号行锁；密码认证、刷新等写入边界保留原锁语义。真实 InnoDB 两个共享读可同时返回，另一个事务申请排他锁仍须等待。全局和当前作用域的令牌失效状态在一次精确读取中取得，缺少记录时执行原有初始化，再重新读取。当前身份仅查询头像是否存在，保留对象授权、摘要完整性与作用域匹配，返回布尔值无需下载租约。[凭据复核](../../../tiny-identity-access-jpa/src/main/java/com/tiny/platform/identityaccess/infrastructure/jpa/pbac/JdbcCredentialAuthenticationAcceptance.java) · [失效状态回归](../../../tiny-identity-access-spring/src/test/java/com/tiny/platform/core/oauth/security/TokenSecurityStateServiceTest.java)
- dev 默认用 INFO 记录 Spring Security，逐过滤器 TRACE 可通过标准日志级别单独开启。dev、prod、默认日志输出各自只匹配一组根 appender，含 Spring 配置扩展的 Logback 文件随应用启动加载。授权决策审计继续同步落库。[日志配置回归](../../../tiny-platform-boot/src/test/java/com/tiny/platform/core/oauth/logging/LogbackProfileTest.java)

### 11 月 29 日的 HTTP 对照与剩余慢请求

在本机同一 JDK 21、同一份后端代码、同一 `tiny_web` 和 9000 端口顺序启动两个 dev DEBUG 进程，两次控制台均写入本地普通文件。两组只改变 Spring Security 日志级别与 Logback 配置。每组先请求一次公开 `GET /csrf` 并预热 32 次，再用 4 并发测 3 轮，每轮 32 次，同时校验 HTTP 200 和有效 CSRF 响应。下表的 p50、p95 和每秒请求数均取各轮结果的中位数。[逐轮结果](../../../docs/acceptance/login-ux-20261128/http-startup-samples.tsv) · [k6 入口](../../../scripts/platform/bench-dev-startup.js)

| dev 日志配置 | 成功次数 | 每秒完成请求数 | p50 | p95 |
| --- | ---: | ---: | ---: | ---: |
| 原配置 | 96/96 | 414.41 | 8.74 ms | 10.63 ms |
| 新配置 | 96/96 | 582.49 | 5.31 ms | 8.22 ms |

在这个短时公开接口负载下，吞吐增加 40.6%，p95 下降 22.7%。先前在原 IDEA 控制台测得每秒 1.69–1.97 次，日志输出设备不同，那两轮仅作为本机卡顿现象留存。另测 32 个未登录启动流程，均依次得到身份 401、CSRF 200。已登录身份、菜单 200/304 和指标接口仍缺专用非 CI 身份的同条件 HTTP 对照，当前数字不能外推到登录或业务 TPS。

1. **先看菜单。** 历史 24 个 304 的中位数为 7.13 秒，进入工作台可见业务区直接依赖菜单。候选读取、角色继承查询和证明到期分支已经修正。一个 7.986 秒请求关联到 60 笔独立审计事务，决策生成到各自 binlog 提交时间戳累计 224.387 ms。提交后的刷盘、JDBC 返回和线程恢复缺少该请求的分段计时。[审计对账](../../../docs/acceptance/login-ux-20261128/backend-read-benchmark.md#一个真实菜单请求的审计提交时间)
2. **再看身份和安全状态共用的过滤器。** 身份 200 的历史中位数为 2.05 秒。两次安全状态 200 分别耗时 1317、1804 ms，按各自 traceId 和 requestId，进入租户上下文过滤器到进入下一个过滤器分别经过 1054、1342 ms；授权放行到写响应头分别为 83、275 ms。凭据共享读和失效状态合并查询已实施，这两段历史计时还包含 dev 同步日志。待用同账号并发请求测改后等待。
3. **随后看工作台两项指标。** 历史中位数为 5.47、5.60 秒。MySQL 中两条聚合语句的最大执行时间分别为 1.442、2.294 ms。组件对照已验证 HTTP 路由加载和授权来源锁定的提速，11 月 29 日上午的完整接口结果见下节。
4. **单列两步验证设置页。** 六次 `GET /self/identity/totp` 成功读取的中位数为 4.00 秒。一个 4075 ms 样本中，租户上下文过滤器占 455 ms，进入下个过滤器至入口授权管理器占 1073 ms，随后到授权放行占 946 ms，放行至响应头占 1548 ms。此窗口的 4 次安全状态读取和 3 次身份读取均无同路径在途重叠，跨越首次启动、两步验证设置和返回工作台等阶段，尚无依据移除其中某次安全复核。
5. **最后深挖登录提交。** 五次成功重定向的中位数为 1.96 秒。一个 1842 ms 的成功请求中，进入认证提供方到记录 Session 保存为 1220 ms，随后到响应头为 549 ms。现有记录无法将这 1220 ms 单独归到密码校验、TOTP 或某条 SQL。

后端顺序门禁首轮通过 216 项；头像和日志的最终定向复跑通过 28 项，菜单继承边并发上限修正后的定向复跑通过 20 项，复跑包含首轮已有用例。MySQL 对照使用只读查询和回滚事务。此次没有运行会建删库的头像 MySQL 集成用例。

复测结束后保留最新 dev DEBUG 进程。IDEA 启动前的本地调度 SSH 环境已按项目脚本恢复。IDEA 启动及重新附加调试会话超时，最终由命令行启动同一应用。已从浏览器使用的本地 5173 同源代理确认页面和 CSRF 返回 200、访客身份读取返回 401。

后续核对发现两处事务内重复读取。非空菜单投影在取得已加锁、逐项通过授权的页面定义后，又分别查询页面引用目标和旧权限声明。现在从同一次定义读取携带这两项信息，每次非空投影少两条 SELECT。权限要求仍从当前关联表读取，旧字段声明了权限却缺少关联时仍拒绝。该减少量位于候选资源读取之后，与前述 93 次降至 2 次对应不同的查询。[页面定义读取与回归](../../../tiny-access-control-spring/src/test/java/com/tiny/platform/infrastructure/menu/pbac/MenuQueryBatchTest.java)

工作台汇总、热点和 MQ 查询现在直接使用当前事务中已校验的策略包。用本机 epoch 30 的 105 条策略、0 条平台约束交叉比较，四个 JVM 的正式样本共 2,304 笔事务，全部成功并回滚。复用一次编译消除了重复校验，但整段持锁读取的吞吐、p95 均未表现出稳定提升。全局编译器的另一种目录读取方案亦未采用。[策略读取对照及原始数据](../../../docs/acceptance/login-ux-20261128/backend-read-benchmark.md#策略读取和编译)

11 月 29 日 00:21，以上菜单与指标变更经 86 项定向回归后加载到本机 dev，通过 5173 同源代理复核 CSRF 200 和访客身份 401。门禁覆盖策略拒绝时不执行指标聚合、缺失页面要求时拒绝、引用目标独立查看鉴权以及删除含要求页面的独立改权检查。

### 2026-11-29 真实平台登录和工作台请求

09:26 在同一台机器、同一 `tiny_web` 上观察到更新后 dev 进程的完整登录窗口。选取 11 月 27 日和 28 日各一次走过相同两步验证设置页的窗口作对照。按已登录请求的主体和平台作用域核对，三次工作台均读取汇总与前 5 个热点。09:26:18 的后续查询取前 10 个热点并读取 MQ，属于幂等治理页面，已从工作台样本中剔除。[38 条脱敏请求及时间线](../../../docs/acceptance/login-ux-20261128/authenticated-workbench-samples.tsv) · [工作台请求参数](../../src/views/HomeView.vue)

| 服务端观测点 | 11/27 15:22 | 11/28 14:30 | 11/29 09:26 |
| --- | ---: | ---: | ---: |
| 提交前最后一次 CSRF 读取，200 | 897 ms | 1,002 ms | 3 ms |
| 登录提交，302 | 1,188 ms | 1,842 ms | 266 ms |
| 当前身份，200，每个窗口内各次的范围 | 1,848–2,787 ms | 2,831–2,852 ms | 43–168 ms |
| 安全状态，200，每个窗口内各次的范围 | 678–1,726 ms | 1,317–1,504 ms | 25–29 ms |
| 两步验证设置状态，200 | 3,744 ms | 4,075 ms | 75 ms |
| 授权菜单树，304 | 7,052 ms | 7,986 ms | 286 ms |
| 工作台指标汇总，200 | 4,952 ms | 5,009 ms | 129 ms |
| 工作台热点，200 | 4,290 ms | 4,134 ms | 130 ms |
| 从菜单请求开始至两项指标均完成 | 12.14 s | 13.26 s | 0.52 s |
| 从登录 POST 开始至两项指标均完成 | 29.94 s | 32.43 s | 3.12 s |
| 从提交前的 CSRF 读取开始至两项指标均完成 | 30.97 s | 33.50 s | 3.15 s |

每条请求用同一 trace 关联过滤器的第一条同步请求标记与 HTTP 审计耗时，按起点加耗时估算完成时刻。两个指标并行，用最后完成的时刻计算窗口。11 月 29 日它们在同一毫秒开始，约 130 ms 后均已完成。当天这次登录链上的身份、安全状态、菜单及指标没有 4xx 或 5xx。菜单三个样本都重新计算授权并命中 ETag，首次无缓存加载的 200 响应仍缺新版现场样本。[计时起点](../../../tiny-audit/tiny-audit-spring/src/main/java/com/tiny/platform/core/oauth/filter/HttpRequestLoggingFilter.java) · [HTTP 审计耗时](../../../tiny-audit/tiny-audit-spring/src/main/java/com/tiny/platform/core/oauth/interceptor/HttpRequestLoggingInterceptor.java)

登录页提交前会再读取 CSRF。表中取每次 POST 前最近一次成功的 CSRF 请求，两者按顺序和时间关联。时间线以 POST 为零点，负数表示在提交之前。整个窗口包含页面跳转及两步验证交互。服务器没有测量鼠标点击时刻和屏幕完成绘制时刻。三次均为实际使用，日志输出设备、缓存和机器负载未固定。旧版还有两组相同查询参数的工作台读取，11 月 27 日 14:13 的汇总和热点分别耗时 11,182、7,936 ms，14:20 分别为 5,930、6,918 ms。新版目前只有一组相同参数的成功读取，尚不能计算已登录业务的稳定 p95 或持续 QPS/TPS。[登录表单提交](../../packages/identity-ui/src/pages/Login.vue)

### 同分钟的慢 SQL 归属

菜单约在 09:26:07.494 完成，两张工作台指标卡的 HTTP 请求约在 09:26:07.729 全部完成。本机 MySQL 已启用文件慢日志，阈值为 1 秒。09:26 这一分钟唯一的慢 SQL 在 09:26:22.625 才开始。当时另有一个无查询参数的 `GET /platform/audit/authorization/summary`，约从 09:26:22.433 持续到 09:26:25.921，返回 200，耗时 3,488 ms。慢 SQL 与授权审计页调用的事件类型、结果分组查询一致，时间也完整落在该 HTTP 请求内。MySQL 慢日志未记录 HTTP trace，归因使用查询形态和时间窗口两项证据。[审计页调用](../../packages/audit-ui/src/pages/audit/AuthorizationAudit.vue) · [服务端分组查询](../../../tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/audit/pbac/JdbcAuthorizationAuditQueries.java)

| 现场证据 | 结果 |
| --- | --- |
| 审计汇总慢 SQL | 耗时 3.288 秒，整条语句检查 2,211,781 行，输出 30 个分组。慢日志记录的 `Lock_time` 为 0 |
| 原查询的普通 EXPLAIN | 审计表全表扫描，估计读取 1,725,856 行。租户表走主键，分组使用临时表 |
| 同一查询增加已有的起止时间条件 | 1 小时和 24 小时窗口的计划均改走 `idx_aal_created` 范围扫描。这里只检查计划，未测这两个窗口的耗时 |

同页审计列表返回 200，耗时 862 ms。审计页会同时加载列表和汇总，应优先处理耗时 3,488 ms 的全历史汇总，并核对结果总数、分组及可见数据范围。指定时间段可利用已有索引，缩短统计周期会改变全历史总数。登录菜单及工作台两项指标在各自的现场窗口内均未命中 1 秒慢日志阈值。该阈值覆盖不到多次短查询的累计耗时，数据库本次也没有保留可供回溯的逐事务锁等待历史。

### 612 审计汇总索引实测

11 月 29 日，在正在提供服务的本机 `tiny_web` 通过 SpringLiquibase 执行 612，用时 8.116 秒。新增索引按 `event_type, result, tenant_id, result_reason` 排列，覆盖分组、租户归属和判定来源拒绝所需的字段。索引采用在线构建。现有 dev 进程可直接使用，平台与租户查询仍执行原来的行级策略、贡献租户锁定和生命周期校验。[正式迁移及回滚](../../../tiny-platform-boot/src/main/resources/db/changelog/612-authorization-audit-summary-index.yaml)

取同一条已落盘的全历史平台汇总 SQL，在同一个只读一致性快照中对照。对照组仅添加 `IGNORE INDEX (idx_aal_summary)`，确认选择了原全表扫描及临时表分组计划。实测组执行原样 SQL，优化器自动选择新索引并取消临时表分组。两组各预热一次，随后交替执行三对查询并回滚只读事务。[八次查询耗时](../../../docs/acceptance/login-ux-20261128/audit-summary-index-samples.tsv)

| 查询指标 | 原计划 | 自动选择新索引 |
| --- | ---: | ---: |
| 三次实测中位耗时 | 2,860.865 ms | 1,499.000 ms |
| 三次查询累计完成数 / 累计时间 | 0.346 次/秒 | 0.667 次/秒 |
| 慢日志中每次实际检查行数 | 2,211,955 | 2,211,955 |

每次均返回 30 组，合计 2,028,929 条事件。逐组核对事件类型、结果、数量、来源拒绝数，八份结果完全相同。规范化排序的完整分组摘要 SHA-256 为 `e3792e6e173207934b254f83bb660859dfdff7b654d6ffa5c00ae324eaee62fc`。[可复算的 30 组计数](../../../docs/acceptance/login-ux-20261128/audit-summary-groups.tsv)

耗时中位数下降 47.6%。新增索引在本机分配约 117 MiB，审计写入需同步维护该索引。全历史查询仍要遍历全部可见记录。以上计时为 SQL 客户端至数据库往返，未计入 HTTP 授权、来源锁定和序列化。

再用两个并发连接各持有只读一致性快照。四轮依次使用原、新、新、原计划，每轮同时开始两次汇总，计时至两次都完成。8 次均成功，逐组比较结果及摘要与串行实测一致。按每种计划的总完成数除以总耗时，吞吐从 **0.6854 提升至 1.3290 次汇总/秒**。四轮的全机 CPU 繁忙度为 32.7% 至 34.5%，同时存在其他进程。实测覆盖双并发，表中数据可复算；更高并发及审计写入吞吐未测。[四轮并发对照](../../../docs/acceptance/login-ux-20261128/audit-summary-concurrency.tsv)

真实表的事件类型和结果按不区分大小写的排序规则分组。只读核对全表，未发现同一组中存在字节拼写不同的事件或结果。另按租户、时间和事件条件做八组普通 `EXPLAIN` 对照，租户及分钟窗口仍可使用原有索引，单独按事件类型查询可使用新索引。该对照仅核对执行计划。本机使用 16 KiB InnoDB 页、Dynamic 行格式和 utf8mb4，四列最大索引数据宽度约 2,376 字节；其他部署需满足相应索引长度上限。

表内列出优化器在审计事件表上的访问路径。分钟窗口为本机 09:26 至 09:27，租户条件使用同一个租户。单独按事件类型查询时，行数为计划估算值，未计入基准耗时。

| WHERE 条件 | 忽略新索引 | 自动选索引 |
| --- | --- | --- |
| 租户 | `idx_aal_scope_retention` | `idx_aal_scope_retention` |
| 分钟窗口 | `idx_aal_created` | `idx_aal_created` |
| 租户与事件类型 | `idx_aal_scope_retention` | `idx_aal_scope_retention` |
| 租户、事件类型与分钟窗口 | `idx_aal_tenant_event` | `idx_aal_tenant_event` |
| 事件类型与分钟窗口 | `idx_aal_created` | `idx_aal_created` |
| 租户与分钟窗口 | `idx_aal_scope_retention` | `idx_aal_scope_retention` |
| 事件类型为 PBAC_DECISION | 全表扫描，约 173 万行 | `idx_aal_summary`，约 86 万行 |
| 事件类型为 PBAC_SOURCE_PRECONDITION | 全表扫描，约 173 万行 | `idx_aal_summary`，约 21 行 |

顺序构建门禁通过，构建目录中的主清单包含 612，资源内容与源码一致。汇总分类、可见租户锁定、HTTP 权限绑定与控制器四组既有回归共 20 项通过，无跳过。当前已归档的审计汇总 HTTP 3.488 秒来自迁移前。登录表单预填共享人工管理员 `platform_admin`，本轮未用该账号发起并发请求；工作台已登录持续吞吐尚待专用 dev 身份实测。

同日只读核对 `tiny_web` 的 135 个角色及正式来源。平台指标读取权 `platform:idempotent:metrics:read` 有两条现行来源，均为平台内置管理员角色。有效继承未带来其他平台角色，自定义角色无此权限。两条来源涉及六个具备平台资格、账号状态可用的主体。现有项目记录未将其中任何一个标为可做 dev 工作台负载测试的专用身份。

CI 的真实浏览器任务使用每轮独立启动的 MySQL。专用测试身份和登录状态由自动化管理。本机 dev 的持续吞吐测量需要在本机生效的专用身份。工作台并行读取指标汇总和前 5 个热点，后端用 `RESOURCE.globalAggregate` 区分全平台与指定租户，用 `RESOURCE.view` 区分汇总、热点和 MQ。候选授权条件为全平台汇总，且视图属于 `summary`、`top-scopes` 两项。已将该条件与后端声明的属性类型一起送入实际角色表单校验器，校验通过。此项记录只覆盖授权配置的可表达性。计算工作台吞吐时，两项响应都成功且内容有效才计一次刷新，分别报告成功请求数/秒与完成刷新数/秒。[CI 运行环境](../../../.github/workflows/verify-webapp-real-e2e.yml) · [工作台调用](../../src/views/HomeView.vue) · [指标服务鉴权](../../../tiny-idempotent/tiny-idempotent-web/src/main/java/com/tiny/platform/application/idempotent/pbac/PbacIdempotentMetricsQueries.java)

### 11 月 29 日热点排行查询

在现有平台管理员会话中正常刷新工作台，Chrome 网络记录显示身份 200（75 ms）、安全状态 200（36 ms）、菜单 304（150 ms）、指标汇总 200（65 ms）和热点排行 200（66 ms）。从身份请求发出到两项指标下载完成共 420 ms，随后确认页面显示链路概览和热点区。样本为已登录后的单次刷新，菜单命中缓存验证。点击登录到工作台的浏览器计时及持续吞吐仍待测。

此前热点接口为填写响应中的统计窗口，先计算通过、重复、成功、失败等六项总数，随后再查询排行。现在热点行和窗口起止来自同一次取时，访问数据库一次即可返回原有的八个字段。按一次工作台刷新计算，汇总和排行合计从三条指标查询降至两条。两条 HTTP 请求仍各自鉴权。[指标服务](../../../tiny-idempotent/tiny-idempotent-core/src/main/java/com/tiny/platform/infrastructure/idempotent/metrics/IdempotentMetricsService.java) · [热点 HTTP 接口](../../../tiny-idempotent/tiny-idempotent-web/src/main/java/com/tiny/platform/application/controller/idempotent/controller/IdempotentMetricsController.java)

本机 `tiny_web` 在同一只读一致性快照内比较旧查询组合与单独的排行查询。每个窗口先预热，再做 32 对交替测量，逐对核对前五项的名称、数量和顺序。11 月 29 日 09:09–10:09 窗口没有记录，SQL 往返中位耗时从 0.419 ms 降至 0.199 ms。另取 9 月 21 日 16:02–17:02 的非空窗口，含 15 条分钟桶记录，均返回相同的 5 项。该窗口的中位耗时从 0.273 ms 降至 0.145 ms，节省 0.128 ms。这次对照计量指标查询本身，HTTP 请求还包含会话、授权、审计与序列化。[64 对原始计时](../../../docs/acceptance/login-ux-20261128/hot-scope-db-samples.tsv)

JDK 21 顺序构建及 36 项定向测试通过。其中工作台条件用例以真实授权执行器校验全平台汇总、热点两项允许，MQ 和指定租户的汇总、热点被拒，并断言两项成功请求只调用一次汇总和一次排行。该用例使用测试授权来源。[授权回归](../../../tiny-idempotent/tiny-idempotent-web/src/test/java/com/tiny/platform/application/idempotent/pbac/IdempotentExecutionContractTest.java)

本机原 dev DEBUG 以相同启动参数和更新后的模块构建目录重启，SpringLiquibase 报告数据库已是最新。通过浏览器使用的 `localhost:5173` 代理复验，访客 CSRF 请求返回 200 且响应含令牌，访客热点请求返回 401。本轮未使用人工管理员会话压测，已登录工作台的持续 HTTP QPS 和刷新 TPS 仍待专用身份实测。
