# 93 tiny-platform 授权模型规范（平台特定）

## 适用范围

本地 PBAC 业务验收遵循规则 50 的 dev 契约：IDEA DEBUG + npm run dev + 实际本机 tiny_web；不得默认另建隔离库替代业务验收。测试数据须按基线恢复并查询确认，保留必要审计与正式结构迁移；独立 CI/破坏性测试不得改接 dev 库或冒充本地闭环。

- 适用于：角色模型、授权关系、Scope、Data Scope、菜单/资源授权、租户内与平台级控制面授权
- 典型文件：`**/auth/**`、`**/oauth/**`、`**/security/**`、`**/tenant/**`、`**/role/**`、`**/resource/**`、`**/menu/**`、`**/*AccessGuard.java`、`**/*.sql`、`**/*.yaml`
- 配套文档：`docs/TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md`（阅读入口与冲突裁决）、`docs/TINY_PLATFORM_AUTHORIZATION_MODEL.md`（模型与边界）、`docs/TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md`（当前完成度唯一真相源）、`docs/TINY_PLATFORM_AUTHORIZATION_LAYERED_MODEL.md`（功能权限/载体层/数据权限分层）、`docs/TINY_PLATFORM_SESSION_BEARER_AUTH_MATRIX.md`（**§8**：user 端点 **M4 读** vs **M4 写** 分口径）、`docs/TINY_PLATFORM_API_ENDPOINT_GUARD_COVERAGE.md`（`api_endpoint` 统一守卫证据等级）、`docs/TINY_PLATFORM_RBAC3_ORG_DATASCOPE_ALLOCATION_ER_MODEL.md`（组织/数据权限/划拨一体化目标态）、`docs/TINY_PLATFORM_LEGACY_COMPATIBILITY_INVENTORY.md`（遗留演进路径）、`docs/TINY_PLATFORM_PERMISSION_IDENTIFIER_SPEC.md`（权限码与控制面规范码）、`docs/history/implementation/TINY_PLATFORM_TENANT_GOVERNANCE_HISTORICAL_REPAIR_NOTES.md`（租户治理剩余修复基线）

## PBAC 演进目标与文档契约

- 授权任务先读文档地图、当前基线和状态索引，开发再按需读取执行入口及目标章节；`docs/history/authorization/**` 仅按历史问题检索片段，不默认全量加载。主文只维护现行行为、未闭环边界和验收链接；已取代阶段及过程日志归档，保留证据，不将归档视为验收通过或删除待办。

- 最终授权架构为 PBAC：RBAC 提供授权来源，ABAC 表达条件，统一策略决策与多入口执行；不以现有表/注解/Guard 的限制反推目标。
- 目标唯一来源：`docs/TINY_PLATFORM_PBAC_TARGET_DESIGN.md`；职责与裁决：`docs/TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md`；执行状态：`docs/TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md`。目标成立不表示运行时已实现。
- 新增能力必须保持 grant/action/resource 条件关联，默认拒绝，显式处理 DENY、属性缺失与执行义务；禁止独立拼接权限并集和范围并集扩权。
- 安全元数据分离动作定义、执行点绑定及策略绑定，绑定变更同样受授权治理。允许无注解接入，不强制命令总线；HTTP 预检不能替代对象与提交边界检查。
- HTTP 业务入口绑定采用下文 `api_resource_binding` 运行契约；固定负例测试应独立于被测目录构建预期。
- HTTP 方法、路径变量类型、执行点、目标表达式、作用域和原始凭据检查位置为部署约束，由正式迁移管理并在资源管理只读展示。requirements 仍由独立授权命令维护。不得依据 HTTP 方法推断风险等级或附加认证要求。
- HTTP 请求解析与认证/作用域检查统一接入 Spring Security `AuthorizationManager`（项目实现 `TinyAuthorizationManager`）；持久仓储提供同一种 Route，目录按记录的 bindingId 构建，不保留独立资源属性解析及入口检查类，不再维护第二套手写绑定清单。退休 `HttpOperationBindings` 和模块 `*HttpBindings` 包装不得回流；通用认证、作用域、原始凭据检查及异常映射是执行逻辑，不得以属性化名义删除或降级。
- API 资源管理中的动作、资源类型和条件属性类型必须由最终 `OperationRegistry` 按执行点只读投影，不另建可编辑副本；未知点明确未关联，单作用域不能借用另一作用域声明。入口关联不代表复合命令全部执行检查，也不代表已有授权。对象事实由实际业务执行处提供；现有业务模块的纯执行点/事实类型登记、内部/异步操作、类型校验和运行模块冲突断言继续保留，不保留 `application.pbac.*Metadata` 声明或逐类替身；退休 `TrustedRiskMetadata` 纯转发别名不得回流，直接使用领域可信事实声明。`totpRecency`、`recentTotp`、`trustedTotpRecency` 是不同事实契约，不得按名称相似合并或制造可信认证值。
- 设计必须明确动态失效、自然到期、多节点版本/新鲜度、动作一致性等级及故障行为；Session 共享与消息广播不等于撤权闭环。
- Workforce 依赖按授权来源和场景限定：直接角色授权、平台审批、策略/PEP 和集群能力不以整套人员模型重构为前置；仅人员关系派生场景依赖对应事实与撤销协议。不得用 user_unit 伪装任职，也不得忽略未迁移的存量授权以宣称全范围切换；边界以 PBAC 目标设计 §2.5 为准。
- 历史文档/旧阶段完成记录不得覆盖 PBAC 目标或替代 S01–S22 验收；每个契约仅在责任文档维护，其他文档引用。

- PBAC 实施按 `docs/TINY_PLATFORM_PBAC_IMPLEMENTATION_TASK_CARDS.md` 拆卡；不新增旧码 alias、旧 API/DTO 代理、双读双写、双引擎、旧 Guard 回退、运行时 Shadow 或长期迁移开关。开发可分卡，正式发布只保留 PBAC 决策；一次性数据转换、业务历史保留、停写切换和安全恢复必须设计。下文旧阶段兼容要求不作为 PBAC 实施要求。

- 独立有限策略治理来源由不可变 provision 回执确定受管角色身份；普通角色属性、成员分配、权限绑定、条件、继承/约束及工作流委派写入口必须在同一变更事务锁定角色并当前读取回执后拒绝修改。不能按名称前缀识别，也不能将删除重授写成无期限分配；只有专用有限续期或永久撤销命令可变更原来源，不恢复原提案或委托证明。

- 标准环境授权快照、转换及首发策略必须从真实Deployment的数据源配置核验数据库、namespace、Deployment UID及SQL transport，绑定目标摘要；禁止以脚本默认tiny_platform替代实际tiny_web，禁止只改旧快照database/SHA继续转换。目标不匹配或目标缺原生来源/策略前置时拒绝发布，历史非目标快照仅保留证据，不能记为当前覆盖。
- 受限授权快照及转换明细默认存放不入版本库的持久本机目录；父目录当前用户持有且0700，文件0600，拒绝符号链接目标和覆盖，完成文件及目录同步后才声明保存成功。不能依赖临时目录中的唯一快照作为切换或恢复证据；证据丢失时重新采集并重验摘要，不能沿用历史“文件已保存”声明。

- 租户生命周期不得通过 URL 白名单或 Authentication authority 字符串授予业务访问；当前租户冻结/下线仍由认证上下文边界阻断，PLATFORM 对目标租户的治理访问由原生 PBAC 查询/对象策略及生命周期事实决定。退休的 TenantLifecycleAccessGuard、TenantLifecycleReadPolicy、TargetTenantLifecycleReadGuard 不保留 Bean、接口、构造器兼容或旧 class。使用 `scripts/platform/verify-pbac-legacy-runtime-removal.sh` 防回流；认证协议路由与配额/执行租约等业务不变量不充当业务授权许可。
- 旧 RoleDataScope/RoleDataScopeItem 实体及仓储不得继续注册；历史表仅保留显式迁移证据或引用完整性保护，不参与当前业务授权。角色约束固定执行当前强制校验，不恢复 RBAC3 灰度开关、租户 allowlist 或旧全集替换 API。前端以当前身份响应的 authorities 展示业务权限。兼容旧响应时只取旧 permissions，不得从混合 authorities 恢复权限；静态业务页面也须符合当前已验证菜单投影，已登记详情/标签页关系不产生业务许可，实际操作仍由最终 PBAC PEP 裁决。

## 禁止（Must Not）

- ❌ 在没有统一模型和迁移计划的前提下，在业务模块中自行发明一套新的授权关系表或“伪 Scope”字段。
- ❌ 用角色名称、权限码前缀、组织编码字符串等约定俗成方式，替代正式的 Scope / Data Scope 模型。
- ❌ 在运行态同时维护两套权限真相源，例如一套来自 `resource.permission`，另一套来自临时 `permission` 表。
- ❌ 把 Data Scope 直接编码进角色码、菜单名、SQL 片段或控制器分支中。
- ❌ 将角色继承、互斥、先决条件、基数限制留给运行时“碰到再说”，而不在授权时显式校验。
- ❌ 在未定义当前租户成员模型之前，直接假设系统已经支持“一人多租户”。
- ❌ 新增逻辑不得依赖 `user.tenant_id` 做真实授权判断；应以 membership（tenant_user）、role_assignment、当前活动租户（activeTenantId/Token/Session）为准；仅数据归属、展示、审计可继续使用 user.tenant_id。
- ❌ 遇到 `api_endpoint requirement denied`、`URI_TEMPLATE_NOT_MATCHED` 或页面跳转 403 时，通过恢复浏览器 Bearer token、扩大过滤器豁免、绑定更大权限或改前端路由守卫来掩盖载体缺失。

## 必须（Must）

- ✅ 当前 tiny-platform 的运行态功能权限真相源以 `role_permission -> permission` 为准；载体已拆分为 `menu / ui_action / api_endpoint` 与 requirement。`resource` 表为已删除历史模型，不得恢复旧字符串 join 或无 requirement 回退。
- ✅ 新增授权模型能力时，必须更新 PBAC 目标设计及对应专题；实现基线变化同步 `AUTHORIZATION_MODEL`，实施证据同步任务清单。
- ✅ 目标态多租户授权采用 membership 模型；如从 `user.tenant_id` 迁移到 `tenant_user`，必须经过回填、兼容读取和双写阶段，不能一步删除旧字段。
- ✅ 若引入 Scope，必须通过正式授权关系表达，例如 `role_assignment` 的 `scope_type/scope_id`，而不是在 `user_role`、业务表或代码常量中临时拼接。
- ✅ 若引入 Data Scope，必须使用独立模型表达，并在查询层或统一过滤层计算，不得散落在各业务模块私有实现中。
- ✅ 角色继承、互斥、先决条件、基数限制必须在“授权/分配”阶段做校验，并返回明确错误。
- ✅ 涉及授权模型的数据库迁移必须给出历史数据回填、唯一约束、索引和回滚/兼容说明。
- ✅ 平台级授权与租户级授权必须显式区分，不得让普通租户入口默认继承平台管理能力。
- ✅ `scope_type=PLATFORM` 必须是一等作用域；默认租户最多只能作为迁移期的初始化模板或兼容承载，不得继续作为平台语义本身。
- ✅ 运行时 token 权限面必须与当前 active scope 下的权威授权结果一致；当 `role_assignment` / `role_hierarchy` / `role_permission` 变化会影响 `permissionsVersion` 时，`JwtTokenCustomizer`、`UserDetailsService` 等 token 生成链不得只刷新版本指纹而继续复用旧 `SecurityUser` snapshot。
- ✅ PBAC HTTP 元数据命中不等于 SecurityFilterChain 已接线；必须通过实际 AuthorizationFilter 验证已绑定入口的认证与作用域矩阵，发现落入 authenticated 通用准入须修复。该验证不代替最终应用 PEP、对象策略和业务提交测试。
- ✅ 新增或改名 `/platform/**`、`/sys/**` 控制面 API 时，只要目标路径应受统一权限链路治理，就必须在同一任务中同步补齐 `api_endpoint` 登记、`api_endpoint_permission_requirement` 回填、master include 或等价初始化链路，并补 real-controller 守卫/集成测试；禁止只改 controller/service/普通 MockMvc happy path 后宣称已闭合。
- ✅ 权限载体必须按“页面业务闭包”治理：盘点页面进入、布局/bootstrap、列表/统计/历史/详情、弹窗预载，以及 create/update/delete/trigger/retry/stop/pause/resume 等全部并发和延迟请求；每个 HTTP method + 精确 URI template 都必须有 `api_endpoint`、requirement、初始化/回填与允许/拒绝测试，不能只补首个报错接口。
- ✅ `api_endpoint` 403 必须先按守卫证据分类：`URI_TEMPLATE_NOT_MATCHED` 或 `candidateCount=0` 表示 method/template 载体缺失或漂移；载体已匹配但 requirement 不满足才表示当前身份授权不足。前者修载体/初始化，后者修授权或产品权限设计，禁止把两类问题统称为“token 问题”。
- ✅ 前端路由进入成功不代表页面授权闭合；任一并行、后台轮询、modal preload 或懒加载 API 的 403 都可能触发全局 `/exception/403`。修复时必须结合浏览器失败请求、后端同一 `traceId` 日志和页面接口清单定位实际拒绝端点。
- ✅ 权限初始化必须按依赖顺序执行并验证非零结果：先建立 permission，再建立全局 endpoint template/requirement，再为现存租户克隆/回填 permission 与 carrier，最后绑定 role；late-created tenant 必须走同一模板链。引用尚不存在 permission 的合法 SQL 产生 0 行也视为迁移失败。
- ✅ 通配权限与具体权限是两个独立标识，除非统一 matcher 有已测试的显式蕴含规则；不得假设角色持有 `scheduling:*` 就自动满足 `scheduling:console:view`，seed、requirement 与角色绑定必须使用同一规范码语义。
- ✅ 已执行的 Liquibase changeset 不得改写以补 endpoint/permission；必须追加幂等补偿 changeset，并同时验证 fresh DB、已执行库升级、现有租户回填和新租户克隆，避免 checksum 漂移与“新库绿、旧库仍 403”。
- ✅ `menu / ui_action / api_endpoint` 拆分载体迁移必须按依赖拓扑执行：先建立目标 scope 的 permission 与 menu，再复制/创建 ui_action，最后写 requirement 与 role_permission；凡通过 `JOIN target_menu` 复制按钮的 changeset，fresh DB 必须断言目标页面菜单、按钮及 requirement 行数均大于 0，并以真实浏览器验证动态路由已注册且页面业务接口确实发出。不得把“SQL 执行成功但 JOIN 结果为 0”视为载体闭包完成。
- ✅ 聚合 `menu / ui_action / api_endpoint` 为资源树时必须把载体类型视为节点身份的一部分：三个表的主键序列彼此独立，ID 相同不代表父子关系；只有 `directory/menu` 可以递归查询子节点，`ui_action/api_endpoint` 必须是叶子，并对菜单祖先环 fail-safe 截断。必须包含“按钮 ID 等于父菜单 ID”的回归样例，禁止只按裸 ID 跨载体递归。
- ✅ 若同一授权任务同时触及 `db/changelog/**`、`db.changelog-master.yaml`、`api_endpoint` / `menu_permission_requirement` / `role_permission` 回填、权限 seed、菜单 seed、DDL/nullability/unique/index/generated column，则同一任务还必须补至少一次真实 `SpringLiquibase` / 应用启动验证；只凭 controller/service/unit/integration test 通过不得标记为“已完成”。
- ✅ `/platform/**` 控制面不得把 `/sys/**` 或 tenant-only 控制面接口当作本域核心读写主链；若平台侧缺最小 lookup / query / action 能力，应补平台专用最小接口，而不是默认借道租户/系统控制面。
- ✅ `/platform/**` 页面、接口与前端权限守卫不得把 `system:*` 权限作为平台域核心能力的必备前置；若存在历史桥接，必须显式说明临时性质、风险、退出条件和后续收口卡片，否则视为不允许。
- ✅ 允许复用 service / repository / domain 逻辑，但 controller path、permission、menu、route、前端 API contract、AccessGuard 与 scope 判定必须平台/租户分流；涉及平台路径的 repository / query / constraint 记录时，必须显式支持 `tenant_id IS NULL`，禁止把 `NULL tenantId` 直接传进 tenant-only `= :tenantId` 查询后宣称完成。
- ✅ `roleIds`、`permissionIds`、`resourceIds` 等批量 replace 写入请求必须遵循“先校验、后去重、再落库”：`null`、`0`、负数、越界 ID、错作用域对象都必须 fail-closed 拒绝，不得通过静默过滤非法值制造部分成功。
- ✅ 平台授权治理任务必须显式收口隐藏跨域依赖：如果 `/platform/**` 页面或接口复用了 `/sys/**` lookup、`system:*` 权限或别的域的菜单/endpoint requirement，同卡必须把这种桥接写明为临时方案并补退出条件；若该桥接会导致“按钮可见但主链不可用”，则视为实现不合格。
- ✅ 平台授权治理任务若涉及运行态主链、统一守卫、初始化数据、菜单或迁移，只完成其中一部分不能宣称“任务已完成”；必须在交付中明确本卡已闭合哪些责任、哪些责任明确不在本卡范围，禁止把启动验证或初始化责任留给用户首次启动时兜底发现。
- ✅ 若平台模板与租户模板共表存储，必须使用独立的模板层级字段区分平台/租户模板，不能复用 `role_assignment.scope_type` 表达模板层级。
- ✅ 平台模板只允许平台控制面创建、修改和删除；租户侧最多只能读取平台模板或派生租户副本，不得直接更新或删除平台模板记录。
- ✅ 判断“当前是否已落地 / 是否已闭合 / 证据等级到哪一档”时，不得引用历史设计稿直接下结论；应按 `docs/TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md` 的裁决顺序，分别回到 `AUTHORIZATION_TASK_LIST`、`AUTHORIZATION_LAYERED_MODEL`、`API_ENDPOINT_GUARD_COVERAGE` 与 `RBAC3_ORG_DATASCOPE_ALLOCATION_ER_MODEL`。
- ✅ 涉及 **`GET /sys/users/current`** 与 **`POST /sys/users/current/active-scope`** 的产品语义、文档或测试时，必须区分 **M4 读** 与 **M4 写**（Session 权威落点、写后 `tokenRefreshRequired`），以 `docs/TINY_PLATFORM_SESSION_BEARER_AUTH_MATRIX.md` §8 与 `91-tiny-platform-auth.rules.md` 为准；不得将矩阵 §4 的 M4 行泛化为“所有 user 端点同一行为”。
- ✅ 调整 `resource.permission` / `required_permission_id` / carrier 写链等兼容收口语义时，必须同批同步后端 DTO、前端 TS 请求类型、表单/适配层透传规则与定向回归测试；禁止只改服务层而放任前端继续隐式携带旧绑定或漏传新字段。
- ✅ 人员关系与任职的新能力必须遵循 `docs/TINY_PLATFORM_PERSONNEL_RELATIONSHIP_ASSIGNMENT_REDESIGN.md` 及其四份专题设计：`user`、`tenant_user`、人员关系、组织成员关系、岗位任职和角色授权来源必须分层；不得继续向 `user_unit` 叠加员工类型、借调、外包、实习、岗位或授权来源字段，也不得新增依赖 `unitIds/primaryUnitId` 的正式写契约。
- ✅ 人员域国家、行业和客户差异必须遵循 `docs/TINY_PLATFORM_WORKFORCE_CORE_EXTENSION_ARCHITECTURE.md`：扩展使用命名空间、独立表、tenant capability、稳定 SPI、版本化事件和正式授权来源；禁止向人员核心表增加国家/行业/客户专属字段、在核心 Service 按 tenant/country 特判、用无结构 JSON 充当永久模型，或由扩展直接修改 `SecurityContext`/JWT authorities/`role_permission`。
- ✅ 人员域 Java 类、数据库表、REST/TS DTO 与文档术语必须遵循 `docs/TINY_PLATFORM_WORKFORCE_CANONICAL_DOMAIN_MODEL.md`：Person/User、OrganizationMembership/PositionAssignment、Position/Role、Principal/Source/Scope 必须分义；Department/BusinessUnit 等使用统一 OrganizationUnit + unit type/profile，禁止新增 Institution 平行树、`Employee extends User`、`Department extends OrganizationUnit` JPA 继承或 `scope_type=PERSON/POSITION`。
- ✅ 离职、退休、关系结束、岗位撤销和组织撤并必须遵循 `docs/TINY_PLATFORM_WORKFORCE_BUSINESS_RECORD_CONTINUITY.md`：历史 actor/subject 不得改写，current owner/assignee/custodian 必须通过可预检、可审批、可幂等执行和可对账的责任交接计划处理；未登记业务引用、未决在途任务或 orphan responsibility 必须阻断自动生效，禁止先撤权/删组织后再由各业务模块补数据。
- ✅ 人员核心实现必须先完成 `docs/TINY_PLATFORM_WORKFORCE_IMPLEMENTATION_TASK_CARDS.md` 的 `WF-00A～WF-00H/G0`，并遵循 Physical Data Model、Command/API Contract、Migration/Cutover Runbook、Acceptance/Security Matrix 四份实现契约；禁止在物理约束、状态矩阵、迁移异常和安全验收未冻结时先建正式表/API，再靠后续 changeset、DTO 兼容或 Service 特判补齐。
- ✅ 组织合并/拆分/迁移、部门撤销和岗位撤销必须通过可预检、可审批、可幂等执行、可对账的 change plan 处理 membership、position、assignment、role scope、Data Scope 和 active context；不得用普通 CRUD 直接覆盖 `parent_id/status` 或物理删除历史节点/岗位来冒充组织变更完成。
- ✅ 岗位和人员不得直接扩展为通用 `scope_type`；岗位任职应作为 `role_assignment` 的可追踪授权来源，人员应作为 principal 或 Data Scope 的 SELF/CUSTOM 目标。若未来确需新增业务空间 scope，必须先完成 JWT、Session、缓存、RBAC3、DataScope、审计和前端上下文的统一设计与迁移。
- ✅ 认证审计管理查询和CSV只返回 sessionReference 关联摘要，禁止返回原始 sessionId；租户与平台查询/导出分别注册独立动作，不允许旧管理查询/Guard回退。投影脱敏不等于历史存储清理或其他消费者迁移完成。
- ✅ 授权审计租户读取与平台治理必须分离 HTTP 域、动作和资源类型；平台治理投影保留真实租户归属/生命周期，不构成其他业务数据跨租户许可。读取不派生导出，count/汇总/分页先下推策略；有界CSV在当前授权事务内生成，禁止延迟发送捕获的旧行集，前端授权变化丢弃在途下载。
- ✅ 授权审计保留期清理使用独立 `audit:authorization:purge` 最终策略动作，精确当前作用域：平台只处理 tenant_id IS NULL，租户只处理自身；禁止无租户谓词的全局删除。范围来自可信上下文，保留期 1–3650 天、单事务最多 10000 行，超限整体拒绝，清理和结果审计同事务提交，客户端不得缓存清理成功响应。
- ✅ 权限目录读取、反向角色绑定读取和权限启停使用独立 PBAC 动作；基本权限 DTO 不隐式返回绑定计数/明细，启停不派生绑定变更。委派候选直接查询权限目录，禁止从菜单/按钮/API 载体聚合推导权限 ID；过滤后的可见绑定只用于明确增删。
- ✅ 角色属性生命周期通过 `access:role:create/update/delete` 最终策略边界执行；PUT 不更改角色 code，创建仅返回新 ID，更新/删除返回 204，不隐式读取或改变授权绑定。角色启停及风险/审批属性纳入授权版本指纹；物理删除必须检查授权及治理引用，不能级联删除授权历史。
- ✅ 用户侧角色绑定使用 `/sys/users/{id}/role-assignments` 明确 addRoleIds/removeAssignmentIds；命令授权与逐角色 grant/revoke 同时满足，单用户整批原子提交。禁止恢复旧 `/roles` 全集替换、用角色ID删除不可见来源，或以前端多用户循环模拟原子批量。
- ✅ 用户属性创建/更新 DTO 不接受 roleIds，不隐式替换角色分配；前端属性表单不得加载或提交角色绑定。角色变更必须走独立授权命令，旧空数组同样拒绝。
- ✅ 角色约束违规查询通过独立 PBAC 动作，在精确当前平台/租户范围内先过滤再计数分页；不得借约束编辑权限裸读仓库，前端权限版本变化必须丢弃旧查询响应。
- ✅ 平台及租户 PBAC 分配写链必须调用强制角色约束校验，不能由旧 RBAC3 灰度开关跳过；基数校验读取并锁定当前分配行；继承、互斥、先决及基数规则须读取当前锁定的脱管事实并持有到提交，不能复用旧 REPEATABLE_READ 快照或 JPA 缓存实体。查询超预算时整体拒绝。平台按角色 ID 的命令遇到目标角色非当前分配时拒绝，不删除再立即重建来源。
- ✅ 租户角色成员使用 `/sys/roles/{id}/members` 明确 addUserIds/removeAssignmentIds 增删；读取与逐成员 grant/revoke 分权，隐藏或未来分配不得被可见集合替换。新 PBAC 分配始终强制校验角色约束，不受历史灰度开关影响；不恢复 `/users` 全集替换或 user_unit 桥接。
- ✅ `PATCH /sys/roles/{id}/permissions` 只接受明确的 `addPermissionIds/removePermissionIds`，执行目标角色及逐权限 grant/revoke 策略；禁止恢复 POST 全集替换、`/resources` 别名或将过滤后的可见集合当作完整绑定。角色属性 DTO 不接受 userIds/permissionIds，绑定变更走独立入口。
- ✅ 菜单控制面主入口是 `/sys/menus`；新增或收口菜单 CRUD/tree/parent/校验接口时，不得继续恢复 `/sys/resources/menus*`，`menu.ts` 也不得再回指 `/sys/resources/check-*`。`/sys/resources` 聚合管理及运行时自省端点均不得恢复；按钮展示使用 `/sys/navigation/ui-actions` 的独立当前策略投影。
- ✅ 菜单 PBAC 写入口同步后端 `MenuCommands`、前端表单和 API 类型；访问需求仅经独立 requirements 控制面表达完整分组及否定条件，不恢复旧字符串或单主权限写入。按钮/API 定义分别经 `/sys/ui-actions`、`/sys/api-endpoints` 最终 PEP；独立 requirements 读写保留全部分组与否定，删除带要求的载体须同时满足要求变更策略，整批原子提交。不得恢复聚合写 DTO、混合命名空间删除或隐式角色赋权。
- ✅ 平台控制面相关测试除正向通过外，还必须补至少一条反向断言：确认未调用 `/sys/**` 旧入口、未依赖 `system:*` 权限、tenant scope 下会明确阻断；禁止把“仍然能借道旧接口完成操作”视为兼容成功。

- ✅ 租户用户列表以当前有效 membership 和独立 PBAC 查询策略在计数/分页前过滤，不回退 SELF/user_unit。租户成员治理不得借旧全局 User 写方法跨租户改变共享身份；写入迁移同步命令、表单、成员语义及强制失效。

- ✅ 平台租户用户代管 list/view 分权，保持精确 PLATFORM 授权域；目标租户必须启用、ACTIVE 且未删除。同一当前来源围栏内，目标租户目录 list/view 至少一个对象 PDP 允许后，仍须逐成员执行独立查询/对象策略，载体 requirements 不代替应用复合裁决。计数与输出使用当前加锁成员/作用域资料事实，不能复用旧 RR read view；目录基本记录的生命周期例外不得扩展到成员数据。不能复用租户权限或切换身份绕过。

- ✅ 平台租户基础目录 list/view 独立授权，策略先于计数和分页；基础生命周期治理例外不扩展到租户业务。详情拒绝不能回退列表快照，详情许可不派生模板差异或权限摘要。

- ✅ 租户授权摘要使用独立平台动作与当前目标事实，只统计同域角色/权限/引用；载体绑定计数使用完整 requirements 并按载体命名空间去重，不以 primary 字段或基础详情许可替代。

## 应该（Should）

- ⚠️ 实施顺序以 PBAC 目标设计 G0–G6 为准；存量角色与范围结构作为迁移输入。
- ⚠️ 当前 membership 已以 `tenant_user` 为运行态真相源；后续授权重构、数据权限扩面和会话改动不应再回退到 `user.tenant_id` 作为默认授权模型。
- ⚠️ 若未来明确支持“一人多租户”，应将 `tenant_user`、当前激活租户、claims/session、菜单下发、审计日志一起设计，不单点修改。
- ⚠️ 授权上下文应逐步从“只看 tenantId”升级为“tenant + 有效角色分配 + 组织单元 + 数据范围”的统一视图。
- ⚠️ 控制面接口、菜单管理、前端权限守卫和初始化数据应使用同一套授权模型术语，避免文档与代码语义漂移。
- ⚠️ 文档状态词建议固定理解为：`已落地` = 结构/基础能力已在库或已在运行态出现；`已闭合` = 当前主消费链与验证证据已收口；`待闭合` = 表结构/能力存在但运行时统一消费、证据等级或兼容清退仍未完成。
- ⚠️ 能力目录与数据执行可以分层，但最终决策必须保留同一授权来源的动作/对象条件关联；存量 `role_data_scope*` 不构成目标策略能力上限。
- ⚠️ 如采用平台模板派生租户副本的模型，应提前定义副本优先级、同步策略和回退策略，避免运行态模板选择不一致。

- ✅ PBAC 角色约束写入必须按原值/拟值、当前角色属性和近期认证策略执行，拥有当前事务并保持约束锁至提交；禁止旧编辑 Guard 和返回缓存绕过重鉴权。继承图检查预算耗尽必须拒绝，不能视作无环；修改审计必须与业务同提交。
- ✅ PBAC 角色约束规则读取使用独立动作及 kind/关联角色行策略，在限额前过滤；平台/租户八个读取入口不能回落旧 canViewRoleConstraints 或裸仓库列表，前端异步结果须绑定当前域和授权版本。
- ✅ 编号规则管理由平台适配器最终 PEP 执行；通用 starter 不得自动暴露原始管理 facade。发布必须鉴权被连带退役的旧版本。定时发布须同事务捕获原始持久委托，固定版本/完整定义/元素/租户/提交者/发布时间及来源世代；只保存稳定用户 ID 再读取当前 grant 不构成委托。当前交互型发布不得超出原认证期限，不自动续期或提升为自动调度同意。Worker 在有效原租约内重验原 strong/realm、原选定授权来源、当前用户/服务双 PDP 与输入摘要，发布、审计与完成标记同事务；来源撤销重授不能复活旧委托，历史发起者未知或近期认证未知不得猜测、继承或伪造。

## 可以（May）

- 💡 可以在后续阶段引入 `role_assignment`、`role_hierarchy`、`role_mutex`、`role_prerequisite`、`role_cardinality`、`role_data_scope`、`role_data_scope_item` 等正式模型。
- 💡 可以为高风险授权操作增加审计日志，例如角色分配、范围变更、数据权限变更。
- 💡 可以维护“已做 / 未做 / 待改进”的授权治理清单，用于分阶段推进与评审。

## 例外与裁决

- 权限码命名与规范码列表由 `92-tiny-platform-permission.rules.md` 与 `docs/TINY_PLATFORM_PERMISSION_IDENTIFIER_SPEC.md` 约束，本规范不重新定义权限码格式。
- 遗留角色码（如 ROLE_ADMIN/ADMIN）与规范权限码的演进关系、控制面 Guard 与规范码对应见 `docs/TINY_PLATFORM_LEGACY_COMPATIBILITY_INVENTORY.md` 与权限规范文档“控制面与平台级”小节。
- JWT / Session / claims / MFA 等认证链路要求由 `91-tiny-platform-auth.rules.md` 约束。
- 租户生命周期、治理审计、租户配额、租户控制面剩余修复基线由 `94-tiny-platform-tenant-governance.rules.md` 约束。
- 冲突时：`90-tiny-platform.rules.md` 优先级高于本规范；阅读入口与冲突裁决顺序以 `docs/TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md` 为准；最终授权目标以 `docs/TINY_PLATFORM_PBAC_TARGET_DESIGN.md` 为准，`AUTHORIZATION_MODEL` 仅为存量实现基线，当前完成度以 `docs/TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md` 为准。

## 示例

### 历史阶段示例（仅用于迁移溯源，不是 PBAC 实施顺序）

```text
阶段 1：保持 role_permission -> permission 作为功能权限真相源，新增 role_assignment 替换 user_role
阶段 1.5：为 resource 维护 required_permission_id，逐步退场历史 resource 权限字符串字段的 join
阶段 2：新增 role_hierarchy / role_mutex / role_prerequisite / role_cardinality
阶段 3：新增 organization_unit / user_unit，再扩展 scope_type=ORG/DEPT
阶段 4：新增 role_data_scope / role_data_scope_item，并在查询层统一下推数据过滤
```

### ❌ 反例

```text
在 user_role 上直接加 dept_id，当作部门 Scope 使用
在角色编码里写死 DEPT_SELF、ORG_ALL，代替正式数据权限模型
新建 permission 表，但运行态仍继续新增“历史 resource 权限字符串字段 = permission_code”的新主链路，长期双轨并存
```

- ✅ PBAC INTEGER 使用规范有符号64位十进制字符串传输，禁止浏览器浮点截断和 TEXT 隐式转换；比较条件须在注册类型、对象执行与 SQL 过滤中一致，缺失/无效值保持 UNKNOWN，否定不得扩大授权。

- ✅ PBAC 聚合指标按完整选择对象授权，全局和指定租户必须区分；租户过滤先于聚合/热点limit。内存与数据库实现不得忽略目标租户，HTTP指标入口最终查询须重验当前来源和策略，不能依赖旧运维注解。

- ✅ 幂等指标仅经最终 PBAC 查询服务读取；禁止恢复 `/console/metrics` 或 ConsoleService 的原始指标读取方法。其他 console 治理动作不得借指标读取授权放行。

- ✅ 同步 PBAC 决策审计须独立持久化并传播失败；采用专用有界连接池隔离主事务持有连接后的审计借用，禁止回退到主池嵌套借用或随业务回滚。PBAC_MUTATION 仍与业务同一事务，专用池不能替代主业务数据源，也不能作为全负载容量验收证据。

- ✅ 幂等控制台使用平台规则/记录/黑名单独立动作与最终PBAC服务；规则scope及token key不是授权Scope。列表先策略过滤后分页/count，批量逐对象全部授权后原子写入；拒绝旧运维Guard、裸ConsoleService CRUD、标量隐式转换和id重试别名。仅精确FAILED记录允许重试删除，变更审计与业务同提交。

- ✅ Token排障须使用独立PBAC动作和已验签的目标事实，不得引用旧审计Guard或从审计读取权限推导许可。响应只投影诊断字段，签发时权限快照不是当前授权；原始token不入决策审计，页面清空或上下文漂移须丢弃在途结果。

- ✅ 平台字典类型/项读写与覆盖摘要/明细必须使用独立 PBAC 动作和最终事务边界；原值/拟值来自锁定对象，列表先策略后 count/分页。禁止旧管理 Guard、裸管理 Service 和缓存成功响应绕过重鉴权。非空类型不级联删除，存在租户覆盖的基线项不直接删除，改值须保持稳定 baseline_item_id 关联及拟值授权；平台覆盖治理须保留真实归属事实且不派生租户写许可，前端上下文漂移丢弃在途结果与确认操作。

- ✅ 租户字典类型/自定义项与覆盖写入分权，覆盖命令仅接受基线 ID/标签；禁止运行时按 value 重建覆盖关系或按 created_by 名称猜测用户 ID。先策略过滤后命名空间/覆盖合并/count，孤立覆盖不自动激活，非空类型不级联删除；最终租户事务与浏览器上下文失效须闭合。

- ✅ 菜单属性管理与访问要求读取/变更必须分权；完整要求不能由过滤后的部分集合替换，逐条件执行原值/拟值授权。菜单删除不能绕过访问要求变更裁决，也不能按裸 ID 删除其他载体或隐式撤销角色授权。管理写入、稳定主体审计和 MENU_CONFIG 更新同事务；聚合资源入口禁止写菜单。管理 PEP 验收不代替运行时菜单投影、缓存重鉴权和全局切换验收。

- ✅ 菜单导航独立使用 `navigation:menu:read`；每次请求先完成当前来源、策略和数据投影检查，再判断 ETag，禁止恢复旧 MenuService 或服务端缓存旁路。业务需求缺少对象事实产生的 CONDITIONAL 仅用于导航展示，不得转为业务 ALLOW 或 allowedActions；否定需求只接受确定的 NO_SOURCE，策略拒绝不是无来源。
- ✅ 角色展示授权通过类型化 `MENU:<id>` / `UI_ACTION:<id>` 显式保存。配置时选子补父、选父不全选子、取消父项确认后移除依赖后代；服务器同事务校验完整父链、当前角色和逐权限 PBAC、业务条件、目录摘要及角色修订号，增减授权、审计、回执和 MENU_CONFIG 失效原子提交。运行时不得自动补授父目录；仅已显式选择且有当前允许子菜单的目录可生成 `STRUCTURAL_ANCESTOR` 展示投影，仍经显式 DENY/未知事实及平台约束检查。缺失、跨域或循环父链拒绝；目录展示不产生业务 ALLOW。已授权节点的父级或 requirement 变化须先撤销关联展示授权，不能悄悄改变既有角色含义。

- ✅ 界面操作与接口的关联保留用途。REQUIRED 参与角色组合及运行时展示前置检查；受管 OPTIONAL_GESTURE 参与有效性、引用保护及修订号校验，其业务动作只在手势执行时独立鉴权。普通关联编辑不得降级必需接口、移除或重建受管手势。已登记页签与操作的显示须读取当前页面投影，并与现有业务及对象条件交叉检查。
- ✅ 按钮投影必须保留授权来源关联、完整 requirements 分组/否定和当前策略拒绝；对象条件未知只能表达 conditional 展示提示，不能返回通用 API allowed 布尔值或作为业务 ALLOW。浏览器消费 actionKey，绑定主体/当前域并在版本变化、到期、重新聚焦时重查，旧响应不得恢复旧按钮。业务操作始终通过其最终 PEP。
- 资源定义新增/编辑不携带 requirements；业务权限在资源关联独立页签通过原 requirements 控制面治理。API 关联使用带版本的 links，显式用途、当前/独立动作关系及登记动作；当前动作须为资源完整分组共同要求的正向动作，并与当前作用域唯一实际执行映射一致。关联不得改写 API 执行绑定或关闭鉴权；辅助读取、参照查询、刷新不能关联写方法。受管手势不可变，历史 LEGACY 只原样保留；分类修改必须重新校验，关联与 requirement 的相互修改不得破坏已有当前动作关系。同一动作供不同入口复用一份范围，独立前置需显式授权，不自动继承本功能范围或随其撤销；完整分组、否定、固定条件及最终对象 PEP 保留。

- 租户生命周期命令须独立最终 PBAC、当前原值/拟值、近期认证及同事务审计；基础编辑不得以旧实体快照覆盖已提交状态。工作流内部调用也必须使用可信持久委托及原子回执，缺少协议的拒绝不等于流程能力完成。模板副本身份以显式基线来源为准，不按权限字符串/路径猜测。

- ✅ 租户资料更新使用独立 PBAC 最终命令，显式 expectedRevision + changes，未知字段拒绝；缺席不变、可空字段显式 null 清空。资料与生命周期写入推进同一修订号，旧弹窗不得覆盖新版本。用量事实、策略来源和目标状态锁定至提交，变更审计归属平台；工作流套餐和生命周期执行须可信持久委托与原子回执，不借线程身份或流程变量裸写。

- ✅ 编号台账 list/history/export/sequence 使用独立动作与精确 TENANT 最终查询；策略在限额前下推并逐行复核，历史 actor_id 仅为展示，不得推定为稳定主体或 SELF。导出在当前授权事务内有界生成并防 CSV 公式注入；前端作用域/授权版本变化清空旧台账、丢弃在途结果与下载，不恢复通用 JDBC 裸读 facade。

- ✅ 编号 generate/manual/reserve/bind/release/void/replace 使用独立最终动作，当前授权检查覆盖幂等重放与实际结果；命令拥有事务，任意外部事务不得沿用旧快照，审计和业务原子提交。稳定 actor 来自当前认证，不接受调用方 username/actorId 作为身份；组织编号属性不得回退 user_unit，缺少可信 Workforce 事实时仅拒绝依赖该事实的场景。监管编排须另行建立完整事务边界，不能因内部调用失败而放开任意事务加入。

- ✅ 监管编号 post/request/approve/reject/list 采用复合最终事务，连同编号分配、稳定四眼身份、请求摘要回执及审计链一起提交。历史字符串身份不得推定为稳定 requester；通用编号命令不得修改已入监管账的分配，REGULATED_LEDGER 规则不得从普通发号路径执行。账本与编号的租户、编号值、规则、业务引用及状态必须一致，冲销使用新的业务引用，不把旧分配重放为有效记账。

- ✅ 编号外部标识/业务关系是独立 PBAC 资源，引用业务 ID 不构成实体所有权或实体访问许可。注册、关联及两类读取独立分权；写入、完整主体绑定回执、outbox 和变更审计同事务，大小写变体或历史无摘要请求不得被重新认领。查询在行策略后执行结果数量/传输预算，JSON 元数据须正确转义，通用 starter 不暴露裸业务关系 facade。

- ✅ 编号模板治理将 quota:read、template:diff、template:derive 分权；派生命令显式选择字符串形式的稳定模板 ID/版本 ID，数字或额外字段拒绝。来源、版本及完整定义摘要与副本原子记录；同名历史规则不自动认领来源，不覆盖租户自建或已修改副本。批量按整批最终配额事实检查每个对象，全部授权后写入并按最终状态复核、同事务审计；缺失/停用订阅不能推定无限配额。差异按完整有界候选集过滤后统计，超限整体拒绝。浏览器选中项绑定当前身份、作用域和授权版本，漂移后清空并丢弃在途结果。

### 租户成员资格与身份安全边界

- 租户成员暂停/恢复/退出只修改目标 tenant_user，不得修改全局 user 安全状态或其他租户资格；全局身份治理使用独立平台或本人流程。
- 成员写命令要求稳定关系 ID 与显式字符串修订号；修订号参与权限版本，禁止以时间戳相同推定授权快照未变化。
- 恢复成员资格必须重验当前配额、角色约束和全局身份可用性；退出终态不得由恢复命令复活。审计与变更同事务，旧全局用户写入口不能作为兜底。
- 角色绑定不得隐式创建或恢复成员资格；初始化只创建不存在的关系，遇到暂停/退出/未知状态拒绝，已有活动关系不改修订号、默认标记或激活时间。成员状态检查须读取当前加锁数据库结果，不能复用持久化上下文中的旧实体状态。
- 成员批量命令必须显式提交每条关系 ID 与修订号，整批有界、拒绝重复，逐对象策略和恢复配额检查后同事务提交；任一对象失败回滚整批。不得以客户端循环单条请求模拟原子批量，不得恢复租户侧全局用户删除/启停路径。

- 调度运行排空控制 read/pause/resume 独立分权；平台与租户精确分域，不从 scheduling:* 动态展开未来动作。最终服务拥有事务，在当前运行根屏障与授权来源锁内执行策略、状态检查和回执；稳定主体 ID、原修订号、完整请求摘要、控制账本与变更审计同提交。旧用户名回执不得认领；旧混合 POST control 不保留兼容。HTTP 202 仅表达受理，PAUSING/PAUSED 与继承暂停事实必须保持真实；前端上下文变化清除旧控制状态与在途结果。
- ✅ 组织主数据读取使用 `workforce:organization:list/read` 独立最终策略；树先过滤可见行再组装，不为树完整性加载被拒绝祖先。组织 ID 以字符串传输，创建人历史字段不推断为 SELF 授权来源；查询审计同步完成后才返回。此读取契约不代表 user_unit、人员任职或组织结构变更已迁移，后者仍遵循 Workforce G0 和 change plan。
- ✅ 导出任务状态查询与生成/执行/下载独立授权；租户和平台查询使用 `/sys/export/tasks`、`/platform/export/tasks`，平台原生范围不隐含跨租户查看。查询先策略过滤再投影，不返回 file_path、query_params、worker_id、内部错误或下载地址；历史字符串请求人只作记录展示，不推断为稳定用户身份或 SELF 来源。旧 `/export/task` 查询、用户名/用户 ID OR 匹配与独立 DataScope 查询不得回流。
- ✅ 调度审计列表与详情分别授权，租户和平台使用 `/sys/scheduling/audits`、`/platform/scheduling/audits`，平台查询只包含平台原生记录。策略过滤必须先于 count/分页，列表不携带 detail；详情独立检查当前来源并限制输出大小。历史 performedBy/objectId 只作展示，不充当可信主体或 SELF 来源；旧 `/scheduling/audit/list`、通配权限放行与裸 Service 查询不得回流。前端作用域或授权版本变化立即清空列表和详情，并丢弃旧请求结果。
- ✅ 调度基础设施监控仅经独立平台动作和最终查询PEP读取；旧租户集群状态及通配不能换取平台运维权限。基础设施聚合与平台原生业务告警边界分开定义，策略/来源/期限及同步审计覆盖实际采样，不能只保护HTTP。前端上下文漂移及失败刷新清空旧采样，迟到响应不得复活数据。
- 调度任务与任务类型的列表/详情分别经当前来源、SQL 策略和对象 PEP；正文不得随列表泄露，编辑须独立读取详情，禁止恢复任务参数直读旁路。旧 createdBy/owner 展示字符串不得推定为稳定主体或 SELF 来源。
- 任务类型写命令要求显式 commandId 与字符串 expectedRevision（创建除外），回执重放重新验证当前授权和对象修订；未知字段、未注册执行器及引用中删除须拒绝。任务类型管理不授予任务派发或 Worker 执行权，未闭合的调度复合权限不得按已完成部分登记完整映射。

- 调度任务定义命令使用完整 definition、稳定 commandId 和字符串修订号，拒绝调用方主体/租户、旧 typeId 及部分更新；回执重放仍检查当前来源、策略、对象修订。启用自动调度或修改仍启用的自动任务，除定义写动作外还须独立 task:activate 裁决；停用不要求激活许可。激活裁决不替代派发及 Worker 的持久委托和执行时重验，不能将局部写入口验收记为整体调度切换。
- 原生角色授权来源必须显式关联 role_permission 行和原生条件文档；缺失条件不得默认为 ALL 或仅按旧权限字符串放行。原始来源世代、继承路径、条件修订及强身份版本参加持久委托重验；撤销后重新授予不能复活旧委托，permissionsVersion 漂移不能代替强身份失效。
- 异步执行须同时通过原始用户当前授权和已注册工作负载当前授权；工作节点随机 UUID 不能作为工作负载身份。交互委托须在原始认证期限内提交；自动调度须由近期真实认证及 TOTP 显式签发独立、有限的调度同意期限并绑定固定工作负载，不延长原认证时间、不将历史启用配置自动认领为同意。原始来源时间边界、强身份版本、当前策略和租约仍须有效；派生只能缩小原委托，重试不能重新捕获来源或续签期限。
- 认证因子近期性只来自可信 FactorGrantedAuthority 原始验证时间及其签名声明；刷新令牌须保留原时间，缺失、未来、冲突或未注册因子按 UNKNOWN。普通权限字符串、amr、auth_time 与刷新时的当前时间不得充当近期认证证据。
- 账号与组织的行政归属不等于人员任职或授权锚点。运行授权作用域只接受 TENANT / PLATFORM；旧 user_unit、ORG / DEPT 成员树不得桥接权限来源或权限版本。行政归属使用独立原生读写命令、当前条件、CAS、持久回执及同事务变更审计，主部门变更不能隐式撤销另一单位关系。
- 租户原生基线须完整显式 roles、carriers、policies，逐授权保存原生条件、逐载体保留 requirements 分组和否定，不能从载体推导角色授权。实例化锁定发布模板稳定 ID、版本和原文摘要，原子保存来源与结果；新租户策略只能追加到新作用域，不能替换既有策略或平台约束。初始身份只消费原提交者、流程定义、申请与租户绑定的一次性受限凭证，不借旧身份桥接和角色全集替换。
- 授权条件控制面独立于角色绑定管理，新增绑定须携带完整显式条件、CAS 修订及稳定命令 ID；批量增删须原子执行，不能用前端循环多个 PUT 模拟事务。直接角色授权按独立授权管理来源及当前管理策略校验目标角色、权限编码、拟授予条件摘要和是否全范围，并执行逐权限 grant/revoke PEP；不能要求管理员先持有同项业务使用权，也不能仅凭管理员角色名放行。缺少管理来源、策略或范围许可默认拒绝。工作流受限转授仍须保存并重验原业务动作来源范围与包含关系，未知包含关系按拒绝处理；管理权限不隐式转成业务执行权。
- 工作流入库与引擎变量禁止包含初始管理员明文口令或嵌套秘密；领域准备步骤在启动所属事务中产生绑定提交主体、申请、准确流程定义和目标租户的受限凭证句柄。模板须显式选择不可变已发布 ID/版本，角色授权与各载体 requirements 从完整原生快照派生，禁止旧角色资源关系推断。
- 调度链根定义的 list/read/create/update/delete/activate 按平台与租户原生作用域独立裁决；摘要不含 description/chainParams，编辑独立读取正文，写命令完整定义并携带 commandId/字符串修订号。链版本、图和派发不能继承根定义管理许可。根定义提交与配置投影 outbox 原子落库，Quartz 同步失败须保留持久重试；投影成功不授予执行权，删除有版本/运行引用的根须拒绝而非级联清理。
- 链版本与图以完整 typed JSON 命令演进，版本 list/read/create/update/publish/archive/delete 独立分权，实际节点/边差异逐对象授权；保留未变化关系ID。正文读取与写入都要求规范关系存储、明确 START/END 和控制连线，未知字段/超预算/条件无执行语义则拒绝，不保留旧部分 status 更新或节点/边 CRUD。写入要求根与版本字符串修订号、commandId、当前来源围栏、全部组合动作与引用对象读权，发布替换另验旧版本归档，启用且已配置的根发布另验 activate。
- 个人视口仅由当前稳定主体写入独立命令，以版本和视口修订号CAS；清空保留单调修订号，不更改业务版本/根修订号。视口来源/策略/回执重放重新验证，不能借版本更新保存视角。前端清理授权上下文变化后的图正文、个人视口定时任务和迟到结果；新建、发布、归档、删除确认和重试须绑定当前身份/作用域/授权版本。

- PBAC 前向迁移的查询约束由显式来源谓词、`SqlPolicyQueryCompiler` 和最终 PEP 承担。无业务消费者的 `@DataScope`/ThreadLocal/Aspect/缺少规则默认 SELF 框架已从源码退役，禁止以历史扩面指南重新引入。构建验收必须清理退休类型的旧 `.class`，不得只用增量编译证明旧链清零。

- 调度图内任务执行必须捕获明确的发布版本/任务上下文（`graph-task:<version>:<task>`），同时绑定任务及发布图摘要；派生严格核对原版本、任务和节点关系。图授权不得被用于独立任务启动。转换旧运行控制到任务执行时，缺 `RESOURCE.chain_id` 必须保持 UNKNOWN 拒绝；物理控制使用对应 `RESOURCE.chainId` 图范围，不得自动授予独立任务控制。解析结果只允许在同一持锁事务的单次校验阶段复用，禁止跨事务缓存或为旧无图上下文父 claim 增加兼容派生。
- PBAC 离线维护以真实操作人和专用变更票据绑定业务数据库、服务器、部署 UID、所有写入入口停写及数据库连接排空；维护连接必须唯一绑定并在提交前重验，不创建虚构运行主体或权限。SpringLiquibase 只运行冻结且摘要审核的完整资源；DDL 隐式提交失败必须对账，禁止自动重试或宣称事务回滚。
- 旧 Session 切换使用原生存储删除，禁止先反序列化旧认证上下文；Bearer 强失效使用当前原生强身份服务。强失效、会话删除、技术操作审计及不可变命令回执须同事务，重试核对原目标、操作人及来源摘要，不重复更新版本。离线切换不能替代实际集群旧 Cookie/Bearer 拒绝验证。
- 策略发布提案须同事务持久化原提议人的已验证身份、因子原验证时点、授权来源世代、条件和有效期；不得保存完整 Authentication、token、口令或 TOTP 秘密。独立审批须重验双方各自的原始证明和当前来源，来源撤销后重授、凭据轮换或强失效不能复活旧提案；审批人的认证不能替代提议人的认证。运行发布不得改变其自身控制权限策略。
- 首次策略治理权限须由明确指定的两个不同平台主体分别获得有限 propose/read 与 approve/read 来源；旧业务审批、平台资格或管理员角色不推导新权限。独立新增权益须与历史转换来源分开审计，不伪装成存量映射。
- 已明确授权的本地首次 `platform:user:create` 业务权益可使用离线 Java 初始化命令，禁止注册为 HTTP 或自动启动入口。只允许显式主体、已有平台角色及该单动作；绑定数据库/服务器 UUID、当前策略摘要、主体资格、操作人/票据、实际 Java 与完整运行依赖摘要，停止全部写入并排空连接。原生来源、追加策略和不可变唯一回执同事务；保留全部原策略和平台约束，先验证回滚。回执永久关闭入口，撤权后不得重跑恢复；初始化不签发认证因子，也不授予策略发布或角色审批权限。正常创建仍须有效原始认证、显式配置的二次验证及最终 PEP。
- 工作负载注册、轮换、续期和永久撤销使用有限来源及不可变命令回执，绑定真实目标、操作人、当前修订和完整授权集合。续期不得新增动作、扩大条件或延长原用户委托；已失效或已撤销主体不能隐式复活。维护工具运行前须校验完整依赖闭包、冻结资源及实际 Java 可执行文件摘要。

- 本机首个独立角色审批人可通过显式授权的 `PlatformRoleApprovalInitialization.java` 离线初始化；显式指定审批主体；通用范围为当前平台角色授权/回收，最终 PEP 拒绝非平台角色、受管治理角色、自己发起或本人受益的审批。禁止初始化业务批准或签发认证因子。来源、追加策略及不可变唯一回执同事务，停写排空、真实运行摘要、回滚验证及永久关闭要求与首份创建权益一致。受管角色不得由普通角色/条件/绑定/工作流入口修改；真实批准仍须独立主体近期认证和最终 PEP。
- 初始平台管理员的目标角色为 `ROLE_SUPER_ADMIN`，不得凭账号名称在运行时授予或恢复权限。已明确批准的本机初始角色纠偏可用 `PlatformInitialRoleTransition.java`：显式账号ID/用户名、来源角色/目标角色，绑定服务器、运行摘要、全部来源条件、现有绑定和策略摘要，停写排空并先完整回滚对账。旧治理来源迁入目标角色时必须额外限定原主体，保留原条件及其他目标角色持有者的原判断；旧绑定撤销留痕，不改他人绑定、原发布策略及审批结果。新绑定、条件与不可变唯一回执同事务，已受影响的继承/互斥/前置/人数约束须拒绝自动迁移，回执永久关闭入口。此流程不签发认证因子，不代替后续角色授权独立审批。

### 正式平台治理审批员

- 正式内置角色为 `ROLE_PLATFORM_GOVERNANCE_REVIEWER`；角色目录存在不等于有人可审批。首次初始化必须指定独立的实际审批账号，审批资格来自正式角色的当前有效分配；申请人、目标和角色不使用验收名单，并同事务写来源、策略、绑定和不可变回执。
- 历史迁移 441 按不可变回执角色 ID 将初始审批角色的配对条件演进为通用独立审批，后续 482 对审查过的历史来源移除了固定近期 TOTP 合取。当前附加认证遵循下文显式资源配置；继续保留作用域、显式拒绝、受管角色保护与独立审批。不重开初始化，不按账号名授予角色，审批账号无需是内置用户。
- 初始化后的业务完成标准为实际双方认证、申请APPLIED、独立reviewedBy、唯一有效角色绑定及目标当前授权读取；仅建立角色、显示按钮或待审批不得称为闭环。审批人禁用/撤权仍阻断，不得自动重建其授权。

- 多角色申请使用roleIds（1至20个唯一正整数），后端逐项授权和预检通过后在同一事务创建逐角色申请，失败整批回滚；不保留旧roleId请求载荷。各项独立审批/撤销，申请人只撤销本人PENDING；APPLIED权限回收另发REVOKE申请。REVOKE须显式携带与roleIds一一对应的assignmentTargets，固定原assignmentId及expectedRevision，不从审批时的当前同角色分配猜测目标；ID与世代使用十进制字符串避免前端精度丢失。已到期、未来生效或停用分配的回收不走新增激活预检，仍执行当前REVOKE对象鉴权、独立审批及精确来源复核。缺少精确证明的历史PENDING撤销申请仅允许拒绝/取消后重提，不能借新分配补证；历史已生效请求保留原幂等回执。

- 工作台 `/` 与个人页是账号基础能力分类，但展示入口必须由角色导航显式勾选并保存后生效，不得自动补授；菜单输出仍经过账号导航基线及发布策略的显式拒绝/平台约束，工作台内业务接口不因此获得权限。授权树不显示“基础能力”标签，允许显式选择；基础页面不要求另行授予技术性业务权限，写入仍校验目标角色管理权限、适用的资源安全配置和完整父链；普通菜单控制面不得创建、停用、改写或删除该保留页面。停用资源不等于无效数据：清理须同时核查同作用域有效替代项、子节点、按钮、requirements、API依赖、显式导航授权及转换回执，删除前保存完整原始记录；禁止批量启用或删除仍有引用的停用载体。

- 新建普通平台/租户角色统一为空角色：创建事务只保存角色定义和创建审计，不自动授予导航、业务权限、成员或授权来源，不按固定路径/标识补授；导航修订未建立时按0读取。创建后的展示与业务授权走现有显式授权入口，继续执行作用域、完整父链、对象鉴权、授予权及审计校验；已有角色授权保持，不因本次规则变更撤销。模板初始化只能作为另行明确选择并治理的能力，未实现时不得以固定默认节点替代。

- 已部署 HTTP 资源属性唯一运行源为 `api_resource_binding`；禁止恢复 `ApiResourceDeclarations` / `CoreApiResourceDeclarations` 或 Java/配置文件运行时静态兜底。缺表、空表或坏行整快照拒绝，读取失败不得沿用旧允许缓存。过滤链和管理读取共享目录，单次决策固定同一快照；实际 MVC handler 归属、认证协议、对象最终 PEP 独立保留。全局部署属性不由租户作用域 `api_endpoint` 的普通 CRUD/requirements 改写，资源登记不产生授权。 加载与刷新完整快照时，必须按适用作用域将执行点对照最终 `OperationRegistry` 核验，`SCOPE_ONLY` 等全部认证模式一致执行；未知执行点整快照拒绝，诊断包含绑定ID、方法/路径、作用域及执行点。非适用分支不当作执行入口；不增加静态兜底，也不替代实际MVC归属或最终对象PEP。

- HTTP 准入复用同一解析结果，不重复匹配请求，也不允许通过自定义 resolver/manager 旁路目录。认证截止点按登记契约区分，附加认证按资源配置执行，事务内对象检查和独立审批保留。快照读取和校验应复用编译后的路由匹配器。


## 业务操作独立二次验证（2026-10-24）

- 业务附加二次验证统一由资源管理的 scope/action 配置、共享执行 Gate 和独立挑战/回执协议处理；登录 MFA 与其分离，验证成功不修改原始因子时间、不自动重放业务命令，保留草稿并由用户再次确认提交。
- 业务附加二次验证仅由显式 scope/action 配置启用；未配置或关闭时不追加验证，不建立默认 TOTP/5分钟、全局回退或前端预选。旧命令门禁退役后，历史原生条件及生效证明中残留的正向近期TOTP要求须经显式审查的前向迁移收敛；保留历史回执，绑定目标部署、原摘要及来源世代，并生成新证明与版本信号，不能在运行时忽略原条件。策略提案/审批与普通账号创建、他人资料修改等不再复制前置 TOTP 门禁；创建仍须有效原始凭据及最终 PEP，配置启用时才执行独立近期验证。
- 统一账号删除、管理员重置他人密码同样由资源配置选择是否验证及 PASSWORD/TOTP，仅显式配置生效，不保留默认 TOTP/5分钟，不以旧命令中的 TOTP 检查作为不可关闭底线；真实旧密码、TOTP 首绑/换绑/解绑的材料协议、对象保护及强失效仍保留，资源页面只读说明这些操作协议。PASSWORD 独立验证不能制造真实 TOTP 事实或满足既有 TOTP-only 策略条件。
- 共享 Gate 必须真实接入提案及独立审批的执行链。回执绑定稳定原始认证身份、作用域、业务动作及配置修订，Session 空闲截止不作为身份相等字段，执行期限取捕获与当前最短值；审批人不能替换或续签提议人证明。先业务鉴权、后附加验证；缺权403，有权而缺证明428。禁止通过修改默认值或刷新认证时间延长旧证明。

- 资源载体 `menu/ui_action/api_endpoint.name` 与 `ui_action.action_key` 统一使用1–100位小写英文字母、数字及单个短横线分段，禁止点、下划线、大写及连续/首尾短横线；写入DTO、展示投影与前端表单使用一致契约。资源标识不是权限码、路由、组件名或业务执行检查点，禁止跨字段全局替换；存量更名须按命名空间/归属/稳定ID核查引用与碰撞，保留原主键、完整要求、展示授权和接口关系，更新MENU_CONFIG。历史不可变回执保留原文；历史平台专属模板的排除校验不得因改名失效。

- ✅ 正式角色来源与发布策略不得重复维护同一正向授权。经统一授予命令裁决的来源，同事务写入世代/修订/摘要/目标绑定的生效证明与不可变回执；对象、SQL、导航和委派共同消费。历史迁移完整保留当前同动作ALLOW集合及UNKNOWN/义务，凭来源证据归档当前重复规则，历史发布不改；无证明既有来源不自动激活。条件修改不得清除迁移限制，撤销重授不得复活旧来源。工作负载/本人基线仍遵循各自独立协议，DENY、平台限制、原凭据与最终PEP不弱化。
- ✅ 用户/成员新增角色、平台直分配及角色审批执行须在操作者授权和业务校验后，同事务复核接收人的资格、完整继承闭包和来源生效状态；分配关系不自动激活来源或扩展历史有限主体。确定全不可用的新增拒绝；部分受限或依赖对象条件时，返回绑定目标/作用域/策略版本/来源世代及条件修订的报告，用户确认范围后手动再次提交，摘要漂移重新核验。缺证明、未注册操作、非法来源和合法对象条件未知须明确区分，报告不代替最终对象PDP；撤销不因新增预检受阻。候选目录可展示需要确认的部分有效角色，不能因单个写入预检的范围确认结果而整体返回409，也不能自动确认或重放写请求。

- 业务附加认证要求不得写回角色来源、租户基线模板或发布策略的 `ENVIRONMENT.totpRecency` 条件；新写入拒绝并指向资源安全配置。已审查的历史迁移仅移除正向RECENT合取，歧义布尔形态、DENY、平台约束及其他对象/主体条件不自动改写；缺证明来源仍不激活。登录MFA、原始凭据、本人换密旧密码、因子绑定/解绑真实验证码等协议校验独立保留。

- ✅ 授权来源围栏按当前主体的分配及继承闭包锁定角色主键、继承边和来源；发现阶段不代表授权，锁后须复核当前分配与继承关系。资源集合先按策略分页，再锁定并复核返回对象及要求，禁止以整作用域载体数量限制单页读取。写入唯一性通过精确索引范围（含空键间隙）、菜单变更通过受影响祖先/子树锁校验；共享业务动作安全配置与 API 变更使用同作用域动作锚点协调，保留逐对象 PEP、当前读、撤权围栏及事务回滚。

- ✅ 角色授权管理中的独立授予上限绑定同一治理来源的不可变激活回执，按业务动作/资源类型保存显式条件；业务使用权、风险属性及proposedUnrestricted标志都不代替包含证明。来源须同时允许当前治理命令并覆盖拟授范围，禁止跨来源拼接。新治理来源必须明确选择上限，缺失/损坏回执不默认ALL；受限授予者不得创建或修改其他授予权。上限变更推进条件修订并重签来源回执，普通重存保留上限，旧证明不可复活；纯撤销仍走独立治理及REVOKE校验，不受新增范围门禁阻挡。模板和委托写链同样执行上限约束，历史广泛治理仅以前向迁移显式保留，不新增或激活来源。

- ✅ 后台生成、导出与委托执行的附加认证同样仅由资源安全配置启用，不保留 resolver 固定 TOTP 或无配置近期因子缩短委托期限。捕获并签名保存各动作独立验证回执；Worker 在已验证原始委托内重验当前配置修订、真实因子材料与原始身份及期限，缺失/过期/漂移拒绝，不能刷新验证时间或借用新 Session。人类回执不作为工作负载凭据，用户与工作负载策略、输入绑定、有限同意、原来源世代及物理执行围栏继续独立校验。旧委托没有独立回执时不能满足新启用的配置。

- 独立 `*Metadata` 声明及集中转发类退役，不能按原类数量另建 `*Contract` 替身。十个现有业务 `ExecutionContractProvider` 直接声明稳定执行点及可信事实类型；实际执行处直接从当前 `OperationRegistry` 读取动作、资源与属性类型，对象事实由业务实现提供。认证基础设施精确协议矩阵归现有安全配置，编号调用审计值归现有业务接口，不将运行上下文伪装成客户权限配置。`scripts/platform/retired-authorization-metadata.txt` 固定81个退休类型，源码及测试/维护工具不得引用；模块generate-sources只清理对应旧class，不删除无关target。客户业务权限、执行映射、租户模板适用性和账号基础权益由数据库版本化配置提供，不得恢复 Metadata 权限字面量、`CodeOwnedMetadataCatalog` 或 Java 默认允许。当前配置按策略头→配置头顺序在业务事务内读取，缺失/冲突/类型漂移拒绝；配置变更走既有提案、独立审批与发布事务，绑定原版本摘要、发布 epoch 和不可变回执，不重解释或复活旧来源。候选编译和运行编译分离，发布文档及冻结迁移输入不得成为运行时第二配置源；内部、异步及输出检查同样读取当前配置，保留真实 HTTP handler、凭据协议及最终对象鉴权。
