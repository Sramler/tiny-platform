# tiny-platform 专题约束索引

按任务读取相应章节。以下条目从根入口迁出，详细裁决以链接的规则源和当前基线为准。

## 认证与账号

[认证规则](rules/91-tiny-platform-auth.rules.md)

- 认证来源按客户端契约区分。Web 固定使用 Session，Bearer 仅适用于已登记的客户端链路。
- 本人自服务（本人头像读取/上传/删除、资料读取/修改、密码状态读取、TOTP 管理及当前作用域本人登录历史）使用有效账号基线，不依赖角色到期状态；保留当前身份/作用域准入、原始凭据、PBAC 显式拒绝和验证码校验，详见规则源 91。
- 安全：RS256 JWT + JWK Set + MFA(TOTP)
- 密码与 TOTP 归属统一账号，材料固定 LOCAL/PASSWORD/GLOBAL 与 LOCAL/TOTP/GLOBAL，不再按 PLATFORM/TENANT 派生或使用作用域方法策略；绑定变更使全账号旧会话失效。业务作用域准入与 PBAC 仍独立校验，见规则源 91。
- Web 默认同源 BFF/HttpOnly Session：浏览器不保存或发送 access/refresh token，不使用 `/api` 伪前缀；memory/JDBC/Redis 只切换 Session 存储，不改变 Cookie/CSRF/失效语义
- 生产转发头由可信网关重写、Tomcat native 解析；业务与审计只读 `getRemoteAddr()`。本地双节点、网关契约测试和真实生产验收分开记账，不能用前两者替代生产证书、网络隔离及故障演练
- 新签发 access token 的 `authorities` / `roles` 与 `permissionsVersion` 必须来自同一份当前运行时授权快照；若可按当前 active scope 重载权威链，不得只刷新 `permissionsVersion` 而继续复用登录期 `SecurityUser` 快照，尤其 `PLATFORM` 作用域
- `permissionsVersion` 只表达授权快照漂移；用户禁用/删除、密码重置、TOTP 解绑/重绑等强制失效必须走 `tokenSecurityVersion` / `tokenNotBefore`，前端收到 `token_revoked` 不做 silent retry，直接清理运行态并重新登录
- 用户内置属性使用 `user.builtin`，由显式初始化回执建立，不按用户名/角色推导；列表与详情只读展示，禁止改名、删除和清除标识。正常安全禁用与 PBAC/MFA/审批保持独立，见规则源91。
- 本人头像读取、上传与删除使用统一账号自服务来源，限当前已准入作用域的本人对象；保留发布的显式拒绝和平台约束。头像输出检查点重新校验账号、资格、原始凭据及当前策略，读取他人头像不由此基线授予；头像预检和提交绑定相同原始认证、账号基线版本、作用域、动作集合及策略版本，保留修订号、配额和审计。
- 统一账号软删除与移除平台资格分离：独立删除权限、显式资源配置二次验证（未配置不追加）、目标修订号、幂等回执及全账号强失效；保留账号名和历史关联，禁止内置账号/本人删除及普通编辑恢复，详见规则源 91。
- 业务操作二次验证使用统一资源配置与独立挑战/回执，不复用登录MFA跳转、不自动重放；二次验证仅显式配置生效、未配置不预选验证方式或期限，必要凭据协议底线只读展示且不可由附加配置关闭；历史授权中的近期TOTP条件须经保留回执的前向迁移收敛，新增来源、基线模板及策略不能内嵌该要求，见规则源93。
- 统一账号表单按服务端目标对象编辑提示开放字段，未返回或不可用时只读；提示不替代最终保存鉴权，内置用户名/稳定编码保护与状态治理分开，授权上下文变化使旧表单和迟到响应失效，见规则源91。
- TOTP 绑定、激活、换绑和解绑的附加近期认证统一由显式资源安全配置与通用挑战/回执执行；未配置不要求近期密码或 TOTP。登录 MFA 配置、激活新因子的真实验证码、材料归属/世代、幂等审计及全账号会话失效独立保留。

## 授权、资源与治理

[授权规则](rules/93-tiny-platform-authorization-model.rules.md) · [权限规范](rules/92-tiny-platform-permission.rules.md)

- 历史 `@DataScope` 注解/ThreadLocal/Aspect 和默认 SELF 查询框架已退役；新增查询使用显式 PBAC 来源谓词与最终 PEP，构建时清理退休类型旧 `.class`，见规则源 93。
- 授权转换先核验真实Deployment数据源、数据库/namespace/UID/SQL transport并绑定摘要，不能将默认tiny_platform或历史快照当作实际tiny_web业务源；错目标拒绝，重新采集和完整审核，规则源93。
- 权限最终演进目标为 PBAC；目标契约、当前实现、实施状态和历史证据按权限文档地图分工。新增设计不得以旧架构为目标上限，不得将文档确立目标写成运行态已实现；规则源以 93 为准。
- PBAC 离线切换须绑定真实操作人、专用票据、服务器/部署 UID、全写入入口及连接排空；DDL 失败按隐式提交对账，禁止自动重试。旧 Session 无需反序列化即可删除，强身份失效、删除、技术审计及不可变回执同事务，实际 Cookie/Bearer 拒绝另验；规则源以 93 为准。
- PBAC 的 Workforce 依赖按授权来源/场景限定，不能将整套人员模型重构作为直接角色授权、平台审批和策略执行主线的全局前置；未迁移存量场景仍阻断全范围切换，见 `docs/TINY_PLATFORM_PBAC_TARGET_DESIGN.md` §2.5。
- 有限策略治理来源按不可变 provision 回执保护；普通角色、分配、绑定、条件、继承及工作流委派不得修改受管来源，必须走专用有限续期或永久撤销，见规则源 93。
- PBAC HTTP 元数据覆盖须同时验证真实 SecurityFilterChain 的认证/作用域准入矩阵；不能以 resolver 命中或独立 manager 单测代替实际接线验证，最终应用 PEP 另行验收。
- HTTP 业务绑定使用唯一注册目录供过滤链和载体治理共同消费；复用共性准入检查和模块类型化声明，不按业务数量机械新增 Manager/Metadata 对。未知或歧义拒绝，专用原始凭据与最终 PBAC 校验保留，详见规则源 93。
- HTTP API 部署资源属性由 `api_resource_binding` 持久仓储同源提供给过滤链和资源管理（无 Java 静态兜底）；退休 `adapter.web.pbac.*HttpMetadata` 不得回流。部署执行约束只读，加载/刷新须按适用作用域核对最终 OperationRegistry 执行点，坏引用整快照拒绝；requirements 独立治理，登记状态不代表业务授权，详见规则源 93。
- API 关联的业务动作、资源类型和属性类型只读复用最终 `OperationRegistry`；入口关联不等于复合命令完整检查。保留对象事实、内部/异步执行和模块冲突校验；可信认证属性直接使用领域声明，不合并不同近期性事实键，见规则源 93。
- HTTP 请求解析与认证/作用域检查统一由 `TinyAuthorizationManager` 执行，路由来自持久化目录；不保留独立 `HttpResourceAttributes` / `HttpResourceAdmission` 解析及检查层；不恢复 `HttpOperationBindings` 或模块 `*HttpBindings` 包装，保留通用认证与凭据执行器，详见规则源 93。
- 策略发布保存并重验双方独立原始认证与来源证明，撤权后重授不能复活旧提案；初始治理权限只授予明确指定的不同平台主体，不由旧审批或管理员身份推导，见规则源 93。
- 本地首份平台用户创建权益使用 `scripts/platform/bootstrap/PlatformUserCreateInitialization.java` 离线初始化：显式主体及单动作、停写排空、运行摘要、回滚验证与不可变唯一回执；不初始化审批人，不签发认证因子，不代替正常策略发布，详见规则源 93。
- 工作负载轮换、有限续期和永久撤销须保留当前授权集合及不可变回执，不延长原用户委托；离线工具依赖和实际 Java 可执行文件须完整绑定摘要，见规则源 93。
- 页面授权按完整必需 API 依赖闭包治理。界面操作的受管可选手势参与引用校验与版本管理，手势所需权限单独授予并在执行时校验。`URI_TEMPLATE_NOT_MATCHED`/`candidateCount=0` 是载体缺失或漂移，不等于用户缺权限，更不等于 token 问题
- 资源定义与业务权限独立保存；资源关联中的 API 用途及当前/独立动作必须核对真实当前作用域执行映射，不提供跳过鉴权开关。独立前置不从本功能自动授予或共享范围，历史未分类关系保留原语义，受管手势不可变；见规则源 93。
- `menu`、`ui_action`、`api_endpoint` 主键属于独立命名空间；聚合资源树只能递归 `directory/menu`，按钮和接口必须为叶子，禁止按裸 ID 跨载体继续查子节点
- 菜单结构/路由/显隐/排序/菜单权限 requirement 变化必须走 `runtime_version_signal` 的 `MENU_CONFIG` 版本域与 `/sys/menus/tree` ETag 校验；禁止使用无版本失效机制的浏览器本地菜单缓存作为权限或路由真相源
- 授权/控制面 DTO 或兼容写链一旦变更，必须同步后端 DTO、前端 TS 接口、表单透传与定向测试；不要只改服务层后宣称“任务已完成”
- 平台角色治理 `CARD-PR-01 ~ CARD-PR-08` 必须显式写清本卡负责与不负责的边界，尤其统一守卫回填、菜单回填、Liquibase include、real-controller 测试、启动验证不得默认外推到下一张卡或留给用户首次启动时发现
- `PATCH /sys/roles/{id}/permissions` 只接受明确的 `addPermissionIds/removePermissionIds`，执行目标角色及逐权限 grant/revoke 策略；禁止恢复 POST 全集替换、`/resources` 别名或将过滤后的可见集合当作完整绑定。角色属性 DTO 不接受 userIds/permissionIds，绑定变更走独立入口。
- 菜单控制面主入口是 `/sys/menus`，按钮/API 定义分别使用 `/sys/ui-actions`、`/sys/api-endpoints`；不要恢复 `/sys/resources` 聚合管理或旧运行时自省入口；按钮展示使用当前策略投影 `/sys/navigation/ui-actions`，不作为业务允许结论。各载体 requirements 独立授权，完整保留分组和否定，主键命名空间不得混用。
- 菜单 PBAC 写入使用 `MenuCommands` 和独立 requirements 控制面，完整保留分组及否定条件；同步前端 DTO/表单，禁止恢复旧字符串或单主权限写入。导航每次先执行当前 PBAC 再判断 ETag，CONDITIONAL 展示不等于业务授权
- 角色展示授权显式保存目录、页面、页签及按钮选择；选子补齐父链、选父不全选子、取消父项先确认受影响后代，后端同事务校验完整父链。运行时不补授父节点；`STRUCTURAL_ANCESTOR` 仅用于已显式授权目录的展示投影，并保留当前业务 PBAC、同作用域及显式拒绝检查，见规则源 93。
- 本地独立角色审批人一次性初始化：`scripts/platform/bootstrap/PLATFORM_ROLE_APPROVAL_INITIALIZATION.md`。显式审批主体与通用平台独立审批条件，永久回执关闭入口，不代替本人 TOTP 或正常审批；规则源 93。
- 初始平台管理员使用 `ROLE_SUPER_ADMIN`；本地已授权角色纠偏用 `scripts/platform/bootstrap/PlatformInitialRoleTransition.java`，原治理来源仅迁移给显式账号，先回滚对账再原子提交永久回执，不按账号名自动授予，也不绕过后续独立审批，见规则源 93。
- 资源标识与界面操作标识采用小写英文/数字、单短横线分段（1–100位）；不改变权限码、路由或执行检查点。更名须核对引用和冲突，保留载体ID与授权关系并更新MENU_CONFIG；历史回执不改写，详见规则源93。
- 角色分配同事务复核接收人资格、继承闭包和来源生效状态；不自动激活旧来源或扩展历史有限主体。部分受限范围需确认后手动再次提交，报告摘要漂移重验；报告不代替最终对象鉴权。审批撤销固定原分配ID及世代，到期不阻断回收，旧申请不得删除后来重授的分配；详见规则源93。
- 来源围栏只锁当前主体的角色继承闭包；资源分页只锁返回对象，菜单写入锁受影响拓扑与唯一性索引范围。共享业务动作配置使用同作用域动作锚点，保留锁后当前复核、对象鉴权和并发撤权保护，见规则源 93。
- 角色授权中的授予上限独立于业务使用范围，绑定不可变来源回执并与同一来源的治理允许共同校验；新治理来源显式选择，缺失不默认ALL，配置变更推进修订并失效旧证明，纯撤销独立校验；见规则源93。
- 独立 `*Metadata` 声明类已退役；业务模块直接在现有 `ExecutionContractProvider` 登记执行点与可信事实类型，不保留逐操作替身类或转发目录。执行处从当前 `OperationRegistry` 读取业务权限、资源和属性类型，可信对象事实由业务实现提供；配置变更走既有独立审批发布，不保留 Java 默认允许或迁移资源运行兜底，不复活旧来源。认证协议合并现有安全配置，编号审计值合并现有业务接口；源码和增量编译残留通过 `scripts/platform/verify-metadata-data-configuration.sh` 检查，见规则源93。
- 平台/租户普通角色创建为空角色，不自动授予导航、业务权限或成员；创建后走现有显式授权，已有角色关系保持。模板初始化未实现，不得用固定导航默认值替代，见规则源93。

## 租户与组织

[租户规则](rules/94-tiny-platform-tenant-governance.rules.md) · [授权规则](rules/93-tiny-platform-authorization-model.rules.md)

- 旧租户生命周期 authority Guard/路径白名单不得回流；平台目标租户治理交由最终 PBAC，冻结/下线租户准入仍阻断。退休源码/编译类门禁：`scripts/platform/verify-pbac-legacy-runtime-removal.sh`，见规则源 93。
- 平台代管租户成员读取须同事务验证目标租户目录 list/view 至少一个对象策略，再验证独立成员查询权限；启用、ACTIVE、未删除为目标租户硬边界，计数与输出使用当前加锁资料，旧载体条件不得代替复合 PEP，见规则源 93。
- 租户成员生命周期只修改目标成员资格，不得借租户权限改全局身份；关系修订号参与权限版本，恢复须重验配额和角色约束，退出不能由恢复命令复活。旧用户写入口在替换前仍须记为迁移缺口。
- 租户初始化向导当前态（CARD-TW-01~TW-04）必须保持：create 走 `TenantCreateWizard`、edit 走 `TenantForm`、确认步骤走 `POST /sys/tenants/precheck` dry-run、最终由 wizard 一次性 `POST /sys/tenants`、结果页成功后不自动关闭且详情跳转携带 `query.from`

## 调度、编号和后台委托

[授权规则](rules/93-tiny-platform-authorization-model.rules.md)

- 自动调度的长期执行须显式有限同意期限及固定工作负载，原始认证时间不续签；签名认证因子保留真实验证时间，刷新不得制造近期性。行政组织归属不充当授权锚点，运行作用域只接受 TENANT / PLATFORM；原生租户基线固定模板 ID/版本/摘要并原子保存显式条件与策略，见规则源 93。
- 调度任务/任务类型摘要与正文独立授权，编辑先读取受控详情；任务及任务类型命令重试仍验证当前权限和修订号。自动调度激活独立授权，定义管理不等于派发/Worker 执行许可，调度复合权限不能只映射已完成部分；规则源以 93 为准。
- 调度链版本按完整图命令、根/版本修订号和实际节点/边变更逐对象授权；发布独立验证归档/激活及引用对象读权。个人视口强制归属当前稳定主体，使用独立CAS命令，清空保留修订号；旧分步图 CRUD 与部分 status 更新不得回流，见规则源93。
- 图内任务委托绑定发布版本和任务双摘要，派生严格保持图关系；旧运行控制转换不得变为独立任务执行/物理控制许可，缺图范围事实保持 UNKNOWN 拒绝。单阶段持锁解析可复用，不跨事务缓存；规则源以 93 为准。
- 调度链根定义与版本/图/派发分别授权；根命令使用完整定义、持久回执及字符串修订号，自动激活独立裁决。Quartz 配置投影持久重试不代表 Worker 执行许可，有版本/运行引用的链根禁止级联删除；规则源以 93 为准。
- 编号定时发布提交须捕获原始持久委托；Worker 重验原凭据、原来源世代、当前用户/服务双策略及固定输入，原租约内原子发布与完成。交互型发布时间不得超原认证期限，撤销重授不续命；规则源以 93 为准。
- 编号模板派生须显式选择稳定模板 ID/版本，原子记录完整来源摘要；同名历史规则不自动认领。编号配额或有效订阅缺失不推定无限，浏览器确认与异步结果须绑定当前身份/作用域/授权版本；规则源以 93 为准。
- 后台生成、导出及委托的附加验证按资源配置执行，签名保留原独立回执并在各执行阶段重验；不固定TOTP或制造近期性，有限委托、原来源和用户/工作负载双策略保留，见规则源93。

## 技术栈和交付验证

[平台规则](rules/90-tiny-platform.rules.md) · [测试规则](rules/50-testing.rules.md)

- 表命名：单数（user/resource）
- 前端采用 Vue 3 和 Ant Design Vue。主题、页面及浮层的配色与验收见[系统外观与可读性](rules/30-antdv.rules.md#系统外观与可读性)。
- 真实 E2E 的多 API 等待必须逐端点可诊断；本地 dev-stack 与 Playwright 必须明确唯一服务生命周期拥有者；“最终 HEAD 全绿”证据必须对应交付 SHA
- 涉及 `db/changelog/**`、`db.changelog-master.yaml`、`api_endpoint` / `menu_permission_requirement` / `role_permission` 回填、权限/菜单 seed 或 DDL 的任务，完成条件必须包含一次真实 `SpringLiquibase` / 应用启动验证；只跑单测/集测不算完成。若环境前置不足，只能标“阻塞/未验证”，不得写“已完成，待用户启动验证”
- 字典中心只承载“展示可治理的稳定编码映射”和“可配置业务分类”；关键状态机、状态码 / 枚举码、主数据、系统配置、元数据和业务模型不得退化为普通动态字典。`workflow_model_status`、`workflow_runtime_state` 等影响后端逻辑的值必须由代码枚举固定，字典最多管理 label / color / sort / i18n 等展示属性
- Camunda 7 默认保持 Engine Only；原生 REST 只能通过显式 `camunda-rest` 构建 profile 进入运行时制品。Jackson 3 REST 收口必须同步移除 Jersey/Spring Boot 的 Jackson 2 桥接依赖并通过真实 HTTP JSON 往返验证，Spin 变量序列化另行验收
- Spring Boot 4 一方代码不得借可选 starter 的传递依赖取得 Jackson 实现；core/databind 使用 `tools.jackson.*`，只有 Jackson annotations 保持 `com.fasterxml.jackson.annotation`，并由源码扫描与 runtime dependency tree 双门禁防回流

## 按需验证入口

- 平台登录链快检使用 `scripts/platform/verify-platform-login-auth-chain.sh`。Tier2 real-link 前置可能调用测试账号凭据对齐脚本，运行前核对库、主体和允许的写入范围。
- 模板行数检查使用 `scripts/platform/verify-platform-template-row-counts.sh`，仅统计时无需开启最小行数门槛。
- 后端自举须显式指定 `PLATFORM_TENANT_CODE` 或 `E2E_PLATFORM_TENANT_CODE`。应用依赖仓库校验失败时，先按[测试手册](../../docs/TINY_PLATFORM_TESTING_PLAYBOOK.md)运行脱敏依赖诊断。默认业务验收入口与退出码遵循[测试规则](rules/50-testing.rules.md)。
