> 历史归档（2026-11-02）：正文保留归档前记录，只有相对链接按位置修正。不是当前实现、待办或可直接执行的运维指令；按需读取。当前入口：[授权文档地图](../../../TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md)。

# Tiny Platform 权限/授权可执行任务清单

> 按「本周/本迭代」可拆分的具体任务，含涉及文件与修改要点。  
> 来源：`TINY_PLATFORM_AUTHORIZATION_NEXT_PHASE_AND_IMPROVEMENTS.md`。  
> 本文件是“当前完成度、优先级、剩余执行项”的唯一真相源。

---

## 2026-10-27 正式角色来源统一生效（真实迁移及API定向闭环已验收）

- 角色写命令同事务保存来源生效证明与不可变回执，已移除阶段性发布ALLOW覆盖拦截。历史限制随条件修改保留；无证明旧来源不隐式激活。
- PDP、SQL、导航、委派及各模块前置消费typed证明；当前DENY、平台约束、凭据/作用域/时限及对象检查保留。工作流授予与租户模板来源同步；旧离线provision工具在新模型明确拒绝继续写入，撤销保留。
- 479迁移准备：严格绑定tiny_web/head13/来源清单/正式回执，计划868证明、65未激活；发布14退役491角色重复ALLOW，保留105独立规则及完整历史13。480记录租户策略初始化回执，空DENY片段也防重复初始化。
- 自动验证：70项定向测试通过；3888组合迁移差分及18组无/过期来源测试通过；15组合真实MySQL只读SQL/PDP对比通过；全模块编译与规则build/validate通过。测试/构建日志见/tmp/source-authorization-*.log。
- 实际SpringLiquibase已执行479/480，head14、868证明/回执、65未激活；摘要、修订和世代交叉检查通过。API编辑入口、PUT204保存及GET200回读、PUT409冲突拒绝无部分提交和草稿保留已验收。测试配置已恢复，未新增绑定或修改账号。详见资源导航验收记录末节；不外推所有业务场景。

## PBAC 演进状态（2026-10-11）

### 2026-10-28 角色分配生效范围闭环

四条正式分配链已统一接收人/继承闭包/来源证明复核；全不可用新增拒绝，部分受限需确认摘要并手动再次提交，审批执行重验，撤销不受阻。候选目录保留可确认的部分有效角色，避免单项409令目录失败。后端66项、前端95项及类型检查通过；原dev DEBUG已重启，真实页面预检409→手动确认→手动重新核验204通过，未提交申请或新增关系。65条保持未激活，head14/绑定933/证明868/分配43/申请10/账号16不变。完整证据见 `docs/acceptance/role-assignment-effects-20261028/README.md`。

### 2026-10-27 未激活来源复核补充

历史原因现已闭合：原持久审核/聚合/首发快照摘要与回执匹配；41条租户7来源当时actors为空且无分配/继承/成员资格，24条工作流来源明确PRESERVE_PHASE_ONLY（混合union同样排除）。不是479漏迁，不自动生成生效证明。已修复首发候选静默排除的可追溯性缺陷，完整覆盖清单在生成及合并阶段校验、保留；36测试通过，真实历史重放405条策略及capability完全一致。head14和65未激活状态不变。见验收记录末节及first-publication-source-trace.md。

65条已逐项交叉核查：24条平台工作流发起、41条租户7业务来源。角色/权限均启用，49个动作均有注册定义，全部有启用载体引用；没有证实可删除或可直接替代的来源。保留未激活65、清理0、激活0，head14不变。逐项条件、原因、资源引用和转换谱系见 `docs/acceptance/grant-policy-convergence-20261027/inactive-source-*-review.md`。未激活不等同于停用或历史垃圾；业务启用、租户生命周期清理不属于此次只读审查的已完成范围。

### 2026-10-18 HTTP 准入重复实现收敛

**后续 DDD 门禁修复（2026-10-18）**：三项跨上下文 Liquibase 迁移 `AccountPasswordMigration`、`PlatformGovernanceReviewerMigration`、`RoleBasedPresentationPolicyMigration` 已移入 `tiny-platform-migration`，boot 仅装配。迁移方法体逐文件比对不变；没有旧包转发类。原 437/441/444 changeset 身份保留，仅登记实际 dev 的精确旧校验和，禁止通配、清空校验和或重跑。12 项迁移测试、79 模块 reactor 构建及 DDD 门禁通过；门禁补充禁止迁移模块反向依赖 boot、业务模块依赖迁移模块，以及旧 boot 编译类残留。日志 `/tmp/pbac-migration-tests-r2.log`、`/tmp/pbac-migration-ddd-final.log`。

原 IDEA DEBUG 新 PID 31477 于 22:48:47 启动，classpath 包含新模块，dev/tiny_web 的 SpringLiquibase 校验通过（Run 0 / Previously run 517）。重启前后不可变回执数量、策略 head、凭据数量/世代合计、安全版本合计及三项 changelog 校验和/执行时间/顺序完全一致，未重复转换；基线文件 `/tmp/pbac-migration-{before,after}-state.tsv`。npm dev 页面与原密码认证正常，TOTP 仍要求本人验证；登录后页面复验另记。未修改业务凭据、授权或产生待清理测试业务数据。此项解除上文记录的 AccountPasswordMigration DDD 阻断，不表示此前所有 PBAC 场景均已完成。

- 三个 worker 分别负责共性准入/模块声明、唯一目录接线/过滤链测试、独立安全复核。`adapter.web.pbac` 中 AuthorizationManager 从 53 个收敛至 6 个，HttpMetadata 从 53 个收敛至 32 个；删除 48 个旧 Manager、21 个 Metadata，新增一个公共 ScopeAdmission Manager。原始凭据和复杂对象解析保留专用实现；并非将业务最终 PEP 合并为 HTTP 放行。
- `PbacHttpBindingCatalog` 成为过滤链与载体绑定治理共同登记来源；访问控制、调度和审计的简单路由使用模块声明与精确作用域，未知/歧义默认拒绝。`DefaultSecurityConfig` 不再逐模块重复登记。契约和接入方法见 [实现基线](./TINY_PLATFORM_AUTHORIZATION_MODEL.md) 文末；原 V4/CAM 未来方向文档仍不作为当前实施基线。
- 代码基线：`sb4` / HEAD `b7b781d5` 的既有脏工作区，不宣称提交 SHA 全绿。JDK 21 离线 reactor `mvn -o -pl tiny-platform-boot -am -Dtest=<web 全部测试类>,DefaultSecurityConfigUserEndpointIntegrationTest,PbacControllerBindingUniquenessTest -Dsurefire.failIfNoSpecifiedTests=false test` 于 22:35:31 成功；web 86 项、真实 Session/Bearer 过滤链及 Controller 绑定唯一性 18 项均通过、零跳过。另最终 PDP/执行服务/近期认证/来源期限 30 项通过。日志 `/tmp/pbac-binding-final-r4.log`、`/tmp/pbac-binding-core-tests.log`。过滤链探针只证明 HTTP 准入；最终业务裁决由单独核心测试及以下真实读取验收覆盖，不外推全业务写入验收。
- 实际原 IDEA DEBUG 于 22:36:39 启动成功，PID 29707，dev / 本机 tiny_web，SpringLiquibase 正常读取 changelog；前端沿用 `npm run dev`。用户完成 platform_admin TOTP 后，实际页面角色列表、用户治理双页签、默认租户成员（4 条）、认证审计列表/汇总正常；请求日志对应 `/sys/roles`、`/platform/users`、`/sys/tenants`、`/sys/navigation/ui-actions`、`/platform/audit/authentication` 及 `/summary` 为 200。匿名 `/sys/roles` 为 401。日志实际显示使用新 Catalog。未提交用户/角色/策略变更，无本轮测试业务数据待清理；保留正常登录及读取审计。
- 退休源码/孤立编译类守卫、本地 dev 测试契约、规则构建/校验通过。独立安全复核未发现具体放宽。DDD 边界门禁仍报告既有 `tiny-platform-boot/.../migration/AccountPasswordMigration.java` 非装配代码，未在本次顺带搬迁，不能声称所有门禁全绿。本轮第一次整应用测试曾遇到字典 DTO 编译不可见，源码存在且未修改；后续单独编译及完整 reactor 复验通过，不将未确认的临时原因写成源码缺陷。

最终目标与 D/S/G 定义统一引用 [PBAC 目标设计](../../../TINY_PLATFORM_PBAC_TARGET_DESIGN.md)，文档职责引用 [统一入口](../../../TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md)。以下状态不继承旧 RBAC 阶段的“已完成”。

- **PBAC-DOC：文档治理收口**：确立目标，统一入口及专题归属，纠正 requirement 回退、模块最大范围与隐式锚点等冲突，历史记录就地归档，规则源同步。校验记录见本节末尾。
- **旧授权运行链退役补核（2026-10-11，本地）**：删除生命周期 authority/URL 白名单及其 Guard/接口、无消费者的 AuthenticationAuthoritySupport、4 个旧数据范围 JPA 实体/仓储、角色约束灰度/租户 allowlist 与旧全集替换入口，不保留构造器或运行兼容分支。角色约束固定执行当前强制校验；认证协议、冻结租户写约束、配额和 Worker 租约仍保留，不充当业务许可。前端空 permissions 不再回退 authorities，静态业务路由须满足当前已验证菜单，详情/标签页只沿明确页面关系派生。原生 PBAC 动作编码仍可作显示提示，最终许可由服务端 PEP 决定。78 项后端定向、6 项真实 MySQL、23 项前端定向测试及完整类型检查通过；删除无引用实体后又完成全 reactor 编译与 IDEA Build/DEBUG。最终 PID **20488**、`dev/tiny_web`、epoch **1**、前端 `npm run dev`；真实平台用户/租户/角色页面分别显示 5/5/13 条，租户用户查询 200，匿名 401，跨域/伪造作用域/旧资源入口 403，未在当前菜单开放的策略页直达 403。退役类型及 `.class` 防回流、DDD、Session 边界和规则生成校验通过。受限证据 `.local/pbac/dev-acceptance-20261011/legacy-retirement-acceptance.json`（含脏工作区与源码摘要），Guard/路径分类见同目录 `legacy-route-guard-audit.json`。范围为主应用依赖闭包；独立 `tiny-web` 旧示例不在运行依赖中，未删除。存量表只保留迁移证据/引用保护；本项不代表 14 项、完整动作矩阵或集群验收完成。
- **G0：待完成**。目标方向已确立；动作一致性等级、Δ、性能预算、事务时点、引擎/查询子集等仍需冻结，不能因文档收口标 G0 完成。
- **G1–G6：部分实施，完整阶段验收待完成**。交付边界只引用目标设计 §7；不得复制另一套阶段定义。
- **S01–S22：完整场景验收待执行**。测试预期只维护于目标设计 §6；新增证据须登记场景 ID、代码 SHA（脏工作区需注明）、命令、环境、结果及工件位置。已有 Session 或旧 RBAC 测试不抵作 PBAC 场景通过。

- **本地 dev 当前态**：按用户要求，后端以 IDEA DEBUG 的真实 `TinyPlatformBootApplication`、前端以 `tiny-platform-ui npm run dev` 验收，连接本机 `tiny_web`。2026-10-11 已从 `standard_cluster.tiny_web` 同步，原本地库已加密备份；228 张表校验一致，导入时包含 1 个转换批次、5 个工作负载、98 条工作负载授权、SELF 与有限治理回执各 1 个。同步是已转换数据库的复制，不是本地再次执行原迁移的证据。受限回执：`.local/pbac/dev-sync-20261011/receipt.json`。
- **本地策略已激活，业务验收尚未完成**：实际 IDEA classpath 校验通过后，本地首次发行至 epoch **1**，候选包含 **577** 条有限策略；候选摘要 `7205ff37e06fcfc9aa2683e30b9bffd27724f968e635f5aef86e8f994e9477e6`。来源、运行时及发布回执分别为 `.local/pbac/dev-acceptance-20261011/{sources.json,publication-runtime.json,publication-receipt.json}`。平台与 default 租户独立浏览器已完成部分真实读验收；平台有限角色写入切片通过，不外推所有写操作、独立审批、动态撤权或异步委托闭环。
- **standard_cluster 当前态与 dev 分开记账**：同步前集群实际 `tiny_web` 已完成至 428 的结构迁移、存量转换及上述工作负载/治理登记；同步回执记录集群源 head 为 **0**。集群尚未首次策略发行、尚未恢复主业务部署，不能将本地 epoch 1 或浏览器结果解释为集群切换通过。本轮先完成本地业务验收，再安排集群多节点、故障及容量验收。
- **本批发现的真实产品缺口**：平台账号创建没有完整的身份、平台资料/作用域资料、初始平台凭据及受治理 SELF 来源闭环；不得先建不可用身份、借租户凭据接口或 head0 维护工具拼接绕过。受限代码路径审查见 `.local/pbac/dev-acceptance-20261011/platform-account-provisioning-review.json`。缺少按钮投影来源时仍拒绝投影，前端已修正为保留有权读取的页面并隐藏受控操作；不自动新增来源或放宽后端授权。平台分页 total 类型和 workspace 热更新问题已修复并经真实浏览器复验。
- **平台档案一致性修复（本地）**：`JdbcPlatformUserMutations` 在最终 CREATE 裁决通过后，同事务补齐缺失的 PLATFORM 展示资料；保留已有资料，重复创建或禁用档案不复活，不新增密码、角色或 SELF 来源。6 项定向 MySQL 回归全部通过（无跳过），包含立即可查询、重复拒绝、审计失败双表回滚及原认证期限检查；日志为 `.local/pbac/dev-acceptance-20261011/platform-profile-regression.log`。随后经 IDEA Build/DEBUG，PID 94576 于 15:43:47 启动成功；真实平台密码登录后平台用户页面与列表 HTTP 200。真实主库创建成功链尚未验收，不以临时库回归替代；用户选择跳过 TOTP，涉及近期 TOTP 的成功场景仍未通过。
- **证据边界**：本批平台/租户只读回执为 `.local/pbac/dev-acceptance-20261011/{platform-read-acceptance.json,tenant-read-acceptance.json}`；临时空角色创建/修改/删除及数据库零残留见 `platform-role-write-acceptance.json`；14 卡及 S01–S22 待验收清单为同目录 `card-evidence-audit.json`。工作区含未提交改动，真实运行 classpath/Registry 工件不能当作最终提交 SHA 或全部场景通过证明。此前 r19/r20、自有临时库和双节点批次的命令、SHA 与结果继续引用[实施证据](./TINY_PLATFORM_PBAC_IMPLEMENTATION_EVIDENCE.md)，不替代本批 dev 或最终集群验收。

- **独立平台测试身份真实 MFA（2026-10-11 补充）**：按用户指定创建本地 `totp`，使用项目已有 Java 原生认证 bootstrap 初始化独立 TOTP 夹具，无业务角色/权限。IDEA DEBUG + Vite 下真实密码登录进入两步验证页，正确动态码页面提交成功，数据库记录 `LOGIN/MFA/success=1`；错误六位码返回 401 且仍要求 TOTP，格式错误返回 400；认证成功后平台管理接口仍 403。本批没有跳过 TOTP。证据 `.local/pbac/dev-acceptance-20261011/totp-account/acceptance.json`。这是测试凭据初始化及真实 MFA 登录证据，不是在线平台账号创建或首次 SELF 扫码绑定验收，也不能替代独立策略审批。实际创建同时发现 bootstrap 和全局原生创建缺少 `failed_login_count=0`，均已修复；全局创建在 NOT NULL/无默认值真实库测试通过（1 项，无跳过）。

- **无菜单授权页面（本地）**：用户明确本批仅完善页面、暂不赋权。菜单 HTTP 403 以结构化状态识别为 `menu_forbidden`，提示核对账号和作用域授权，清除旧菜单、ETag 与动态路由并保持业务区阻断；401、网络及 5xx 不误判为授权拒绝。`totp` 真实 MFA 会话下，“重新检查授权”重新请求菜单并返回 403，“切换账号”真实退出后当前用户接口返回 401。6 文件 34 项定向测试、类型检查、生产构建及 Session 边界门禁通过；证据 `.local/pbac/dev-acceptance-20261011/totp-account/menu-forbidden-acceptance.json`。未新增业务权限，不构成授权后进入或撤权场景通过。

- **第一组顺序验收（01/02/04/06/08，2026-10-11 补充）**：当前 IDEA 注册证据包含 80 个模块、406 个动作、514 个执行点和 9201 个属性声明；403 个 MVC 注册与既有 r25 清单无新增、删除、重复或条件变化。注册一致不代替当前准入/最终 PEP 验收。PDP 10 项及真实 MySQL 查询编译 9 项通过。实际租户浏览器列表两页各 2 条、空尾页、总数 4 与四个详情一致；跨租户角色 404，平台接口及退休资源入口 403。发现并修复租户用户导出遗漏 ACTIVE/加入/退出时间及作用域资料硬边界，ID-only 投影也保留成员到期时间；2 项真实 MySQL 回归通过。导出缺少来源原返回 500，现仅将来源拒绝映射为 403，IDEA Build/DEBUG PID 3109 真实请求复验为 403，未新增授权，不能记为导出成功。证据为 `.local/pbac/dev-acceptance-20261011/{group1-kernel-query.log,group1-export-member-boundary-r4.log,group1-idea-request-acceptance.json,action-boundary-inventory.json}`。工作区基于 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b` 且有未提交改动；逐动作预算、完整允许/拒绝矩阵、导出成功及并发边界尚未闭合，第一组未记完成，尚未转入第二组闭环。

- **第一组真实入口补验**：修复普通 API 请求被缓存为登录目的地的问题，仅保留 OAuth 授权导航续接，17 项登录定向测试通过；真实未登录 `/sys/users/current` 401 后平台登录返回首页。角色不可变编码现使用业务校验错误，仍先执行 PBAC 再做锁内校验；3 项真实 MySQL 定向回归覆盖原值/拟值策略、拒绝无写入、当前撤权及 HTTP 400/403 顺序。IDEA PID 5014 下自有空角色创建 201、改编码 400 且原值不变、删除 204 后查询 404；角色 4086/4087 主库残留为 0。当前平台角色 13 条、租户目录 5 条、平台用户 5 条的全部分页、总数及详情一致。工件 `.local/pbac/dev-acceptance-20261011/group1-platform-request-acceptance.json` 保留失败与复验，编译期间共享 classpath 导致的请求失败已明确作废，不充当代码或验收结论。用户选择先继续可验证场景，管理员近期 TOTP 成功链继续待验，`totp` 不赋业务权限。

- **第一组输入边界补验**：平台用户查询的非法分页/排序/状态/文本改为明确业务校验错误，保留内部失败语义及合法 `userId/updatedAt` 排序白名单。1 项真实 MySQL/controller 定向测试通过；IDEA PID 6142 下非法排序、size=101、未知状态均 400，合法排序 200。同实例退休资源入口、未注册平台入口以及携带伪造租户/权限头的跨域请求均 403。当前生产源码扫描未检出 `@PreAuthorize`、`@DataScope`、`FilterInvocationSecurityMetadataSource` 或 `FilterSecurityInterceptor`；文本扫描不代替实际内部执行与插件激活矩阵。证据仍归同一 `group1-platform-request-acceptance.json`，第一组未关闭。

- **第一组动作边界索引收口**：已合并 80 模块、406 动作的静态边界索引，逐模块关联当前注册动作、执行器来源摘要、事务/授权点/期限引用，并保留审批查询仓储、业务回调叶子分支和其他未深审例外。汇总为 `.local/pbac/dev-acceptance-20261011/group1-consolidated-status.json`，绑定 IDEA PID 6142；目录无缺项不等于逐动作业务运行通过。平台用户、角色和菜单读取各 10 次串行小样本全部 200，仅作 DEBUG 环境观察，不构成生产 p95/p99/QPS 或全动作预算。第一组仍缺预算冻结、完整当前矩阵、并发排序及需要近期 TOTP/实际来源的成功链；第二组尚未按本次顺序启动闭环。

初始文档治理历史记录（2026-09-20）：当时只修改文档与规则，未修改运行时、数据库或接口；下列记录不覆盖后续实施和启动验收。工作区含既有未提交变更，不代表运行验收：

- `python3 scripts/platform/verify-pbac-doc-contract.py`：通过，检查目标/入口/专题与历史文档引用、D/S 定义和已知冲突。
- `bash .agent/build/build.sh --target cursor`：通过，从规则源生成产物。
- `bash .agent/build/validate.sh --target cursor --cursor-format mdc`：通过，23 份规则数量、frontmatter 与重建一致性校验通过。
- `bash scripts/platform/verify-authorization-doc-current-state-drift.sh`：退出码 2，环境无 `rg`，该启发式扫描未完成；以上专用检查不冒充其全量扫描结果。
- 未运行数据库、E2E、集群或压测；本次没有运行时变更，S01–S22 保持待执行。

第二批执行层验证：25 项定向测试通过；最终制品本地 dev-stack 部署验证通过（非 PBAC 业务切换验收），源码与制品指纹见证据文档。

第三批发布与快照验证：34 项定向测试（含 6 项真实 MySQL）通过；完整应用启动执行 279 号迁移、本地前后端验证通过；未激活 PBAC 业务授权，发布控制面及可信业务事实适配仍待完成。

本批领域代码与验证范围见 [首批实施证据](./TINY_PLATFORM_PBAC_IMPLEMENTATION_EVIDENCE.md)。证据文档记录命令与结果，不独立维护卡片完成状态。

## PBAC 直接演进执行卡状态

任务规格唯一来源：[PBAC 实施任务卡](../../../TINY_PLATFORM_PBAC_IMPLEMENTATION_TASK_CARDS.md)。已完成拆卡及无历史代码兼容约束同步；运行实现状态如下。审批切片已在隔离实际服务中执行 PBAC 并完成双节点验证，主业务集群尚未全范围切换。旧阶段兼容要求只描述旧迁移过程，不适用于 PBAC 新实施。

- **PBAC-01：当前 IDEA 目录已盘点，逐动作契约及最终预算待闭合。** 本地实际 80 模块、403 MVC、406 动作、514 执行点；源码执行器审阅和预算适用性单独记账，不能以目录无漂移认定 G0 完成。
- **PBAC-02：原生动作/执行点及元数据已集成，当前完整准入矩阵未关闭。** 既有 59 resolver/manager 对、53 manager 由代码拥有目录治理；当前 IDEA 注册与历史 r25 无意外漂移，已验证部分真实平台/租户、未知及退休入口拒绝。历史整应用准入证据不自动替代当前交付制品全矩阵。
- **PBAC-03：实际集群来源转换已执行，本地已同步；业务来源场景验收未闭合。** 保留原 source/action/scope/predicate/validity、独立来源 UNKNOWN 拒绝及来源世代；不桥接 user_unit。本次源 user_unit=0，未来人员派生能力不作为直接授权全局前置。
- **PBAC-04：策略内核与 SQL 子集已集成，完整当前业务场景待闭合。** 本批重新执行 PDP 10 项、SQL 子集真实 MySQL 9 项全部通过；否定/未知、类型、来源关联与义务测试不外推为所有 IDEA 业务入口已验收，不放宽 100k SQL/10k 参数预算。
- **PBAC-05：本地首次发行 epoch 1 已完成，集群首次发行及故障验收待执行。** 本地 577 条有限策略与实际 IDEA 运行时绑定；集群 head 仍为 0。本地热变更、撤权及独立发布闭环仍需当前业务证据。
- **PBAC-06：运行旧授权兜底已退役。** 第一方业务原生 HTTP/应用边界接入，未知业务默认拒绝；旧过滤器、专用资源服务及无消费者旧 guard 已删除。完整应用接线通过，仍需当前主业务全范围验收。
- **PBAC-07：平台审批和控制面已有真实库验证，本地有限角色写入切片通过。** 当前来源、独立审批、修订与审计组件证据保留；本地真实不同主体审批/MFA 闭环及平台账号完整创建链仍待完成，不能用角色写入代替。
- **PBAC-08：查询/字段/对象写入及复合边界已集成。** 过滤先于计数分页；平台成员读同时执行目标租户目录及成员策略，目标启用/ACTIVE/未删除为硬边界，当前资料锁与计数/输出一致性真实验证。
- **PBAC-09：调度、工作流、导出/生成持久授权已集成。** 原始委托、不重签、逐阶段重验；导出/生成真实双节点四场景通过。本地已同步工作负载登记，但实际队列、Worker 执行、撤权与输出闭环仍须验收；旧载荷只认可原维护回执的逐对象处置，不转换为虚构证明。
- **PBAC-10：前端契约和投影已集成。** 1056 测试及真实生产构建通过，当前身份/作用域/授权版本变化清空在途结果；本地 IDEA + Vite 平台/租户真实读页面已部分通过，投影无权不阻断有权列表的修复已复验；动态失效、完整页面依赖及最终集群 UI 制品仍待验收。
- **PBAC-11：正式集群容量/故障矩阵进行中。** 已有真实双节点执行撤权与全组成临时库 HTTP 热态测量；memory/较小内存基线不外推正式 JDBC Session/目标资源契约，冷热/风暴及完整故障验收继续执行。
- **PBAC-12：集群实际存量转换已执行，本地已导入转换及治理回执。** 当前对象为实际 `tiny_web` 的 417 原来源及完整原载体，旧 `tiny_platform` 205/69 不构成本卡当前缺口。同步校验包含转换批次、五工作负载及 SELF/治理回执；本地不得重复转换或将导入当作重跑迁移。正式切换与全场景不扩权验收尚未闭合。
- **PBAC-13：本地已激活 PBAC 并开始真实业务验收，集群主业务切换未完成。** 本地采用 IDEA DEBUG + npm run dev，平台/default 租户分别验收；先补齐产品链路、写入/拒绝、撤权及异步业务证据，再做集群首次发行、新制品部署和多节点验收。不得滚动保留旧授权代码，也不得以本地通过代替集群通过。
- **PBAC-14：可信认证风险与补认证闭环正式验证通过，主集群验收待执行。** point/query 共用原认证风险 PIP，真实密码/OAuth 验证 30 分钟及 TOTP 5 分钟仅决定 RECENT/EXPIRED/UNKNOWN，并按实际策略依赖约束期限，不将基础授权统一缩短。HTTP/gRPC/Doc3/逐行与输出检查消费原主体/作用域/材料世代和 strong state；手工 PDP 已收口，异主体缺原证明保持 UNKNOWN。正式策略激活→真实 HTTP 补认证→同业务重新裁决、撤权后补认证不能恢复等五场景通过，属 Boot 508 批次；后续 67 项认证顺序/取消链为独立证据。r19 实际主应用完整 master 接线通过；主业务部署风险、长会话和失效故障仍待切换后验证。外部设备供应方未配置，该能力未启用，依赖其属性的策略拒绝激活，不宣称设备集成完成。


具体命令、SHA、环境及失败修复记录统一见实施证据；以上均不代表 14 项已经全部闭环。剩余顺序为补齐本地产品链路与 IDEA/Vite 业务验收、冻结最终工件与预算/风险契约，再完成集群首次发行、主业务部署及多节点/故障/容量验收。

### 早期批次卡片记录（历史，不覆盖上述当前状态）

> 本节及后续第 126–143 等早期批次中的旧 `tiny_platform` 205 来源/69 映射缺口、旧目录数量和当时“下一步”仅保留历史追溯，已被实际 `tiny_web` 来源重审取代。不得据此报告当前还有 69 项待映射，也不得将其测试/转换结果替代当前主库切换证据。

- **PBAC-01**：进行中。2026-10-08 文本复扫 562 处注解命中（非独立入口数）；实际 MVC/安全链盘点 **401 个入口 / 315 个 PBAC HTTP 绑定 / 63 个旧载体过滤器入口 / 51 个 PreAuthorize 入口**，计数重叠，动作目录 **252**。PBAC HTTP 绑定通过实际 AuthorizationFilter 认证/作用域矩阵，不等同于所有最终 PEP 已覆盖；逐动作一致性等级、预算和发布边界仍待冻结。最新盘点及冻结文件见证据§143–145。
- **PBAC-02**：部分实现（不可变动作/执行点 Registry 与类型化属性 schema、发布复杂度上限；平台审批切片 HTTP 已接入；全平台模块注册与启动覆盖校验未完成）。建立稳定动作目录与安全元数据。
- **PBAC-03**：部分实现；平台直接角色/继承授权读取与审批对象 PIP 已加入，按 assignment 保留来源与有效期，真实 MySQL 与双节点撤权组件检查通过；租户及人员关系派生授权、提交时事实一致性未闭合。直接角色授权、继承与可信业务属性独立推进。仅组织成员/任职/代理派生授权依赖对应 Workforce 模型与撤销协议。2026-10-01 主库只读聚合盘点：USER/TENANT/ACTIVE 分配 2 条、ALL/READ 范围 7 条、user_unit 0 行（非切换时原子快照）。standard_cluster 的 user_unit 和目标表缺失不构成全局阻塞，不引入旧模型桥接；逐场景核对存量使用情况，整套 Workforce 不默认纳入本轮。
- **PBAC-04**：部分实现（纯对象级内核及策略包校验已通过定向单测；已补平台禁止约束、主体/对象属性比较及策略包持久化；可信平台策略来源与业务运行时接入未完成）。实现统一策略内核。
- **PBAC-05**：部分实现（MySQL 不可变发布、原子激活、独立当前版本读与 JDBC 快照适配已通过真实数据库测试；已补同库策略提交围栏和 standard_cluster 双节点组件验证；已有发布日志按 epoch 重放端口；新增平台策略提案/读取/独立审批 API 与前端，当前来源重验、摘要/期限绑定和原子激活已通过真实 MySQL 及双向跨节点撤权（第三十五批）；已补持久化消费游标及同事务投影确认、失败重放和双节点接续（第三十三批）；实际投影消费者、身份/授权事实加载及完整集群业务验收未闭合）。落地策略发布及最小跨节点失效。
- **PBAC-06**：部分实现。任务类型、任务定义及链根定义的独立查询、严格写命令、最终 PEP、当前授权回执与自动激活分权已落地，链根具备持久配置投影，链版本/完整图命令与旧分步入口退役已完成阶段验证，见证据§139–145；派发与 Worker 持久委托、身份408统一安装及原生导出/工作流取消仍未闭合。以下为此前切片记录：组织 list/tree/read 已切至独立最终查询，隐藏祖先不回补、审计与授权到期检查通过371项真实库、366启动、standard_cluster两节点各371项及双向撤权；前端24项和构建通过，组织写入及成员关系不并入完成（证据§118）。调度运行排空控制 read/pause/resume 已通过366项真实库、364/365启动、standard_cluster两节点各366项及双向重放撤权，前端33项和生产构建通过；该阶段任务定义/排队主体尚未迁移（后续任务定义见§141–142，排队主体仍待完成）（证据§116）。成员原子批量和旧四条全局用户生命周期入口退役通过358项真实库、363真实启动、standard_cluster两节点各358项及批量双向撤权；前端18+7项与生产构建通过（证据§114）。租户成员五类生命周期入口已通过354项真实库、361/362真实启动及standard_cluster两节点各354项，跨节点撤权、修订号与全局身份隔离通过；前端16项和生产构建通过，旧用户入口退役另行验收（证据§113）。编号治理三个入口的显式模板来源、整批最终配额、严格 ID 与原子审计通过341项真实库、359/360启动及真实安全链；standard_cluster两节点各341项及双向撤权通过，前端15项及生产模块自动重建链通过（证据§111）。编号业务关系四类读写已迁移为独立最终边界，稳定主体/完整回执、策略先于限额、JSON预算及原子outbox/审计通过329项真实库、357/358实际启动和真实安全链；standard_cluster两节点各329项及四类双向撤权通过（证据§110）。监管编号五个入口已迁移到复合最终事务、稳定四眼身份、完整回执和审计链，通用编号监管旁路关闭；319项完整真实库、355/356真实启动及安全链通过，standard_cluster两节点各319项和双向监管撤权通过（证据§109）。首次集群触发器建库权限失败已修复验收设施并重验，未放宽业务账号权限。编号七类最终写命令及四个 HTTP 写入口通过 307 项真实库、354 启动和实际安全链，standard_cluster 两节点各 307 项及双向重放撤权通过（第 108 批）。独立服务器/gRPC 与人员派生属性仍待闭合。编号台账四个读入口、独立导出及旧裸读退役通过 298 项真实库、353 启动和真实安全链；standard_cluster 两节点各 298 项及双向台账撤权通过，见实施证据第 107 批。编号模板治理和独立服务接线继续迁移。租户资料写入已改为独立最终命令、显式字段和修订校验，旧 Service 写入口退役；290项完整真实库、53项前端、352实际启动和真实安全链通过，standard_cluster两节点各290项及资料双向撤权、资源清理通过（证据§106）。租户生命周期已改为独立最终命令，批量删除原子授权/提交，近期 TOTP 和平台归属审计纳入同事务边界；279项真实库和37项前端、351实际启动及真实安全链通过，standard_cluster两节点各279项及生命周期双向撤权、资源清理通过（证据§105）。租户授权摘要已独立分权并按完整 requirements 聚合，旧 Repository/Service 退役；269项真实库、8项前端、350实际启动及真实链准入通过，双节点恢复验收已在§105各279项和摘要双向撤权通过（证据§104）。平台租户基础目录 list/view 已分权并在计数/分页前执行策略，旧裸列表退役，264项真实库、40项前端、349实际启动和真实授权链通过，standard_cluster 两节点各264项及目录双向撤权通过（证据§103）。平台代管租户用户 list/view 已拆为独立当前策略，保留平台域并校验目标租户/成员；旧 Service 和并集守卫退役，259项真实库、22项前端、348实际启动及生产授权链通过，standard_cluster 两节点各259项及代管读取双向撤权通过（证据§102）。租户用户列表已使用独立 access:user:list 和当前 membership，计数/分页前下推策略，删除旧 SELF/user_unit 列表回退；253 项真实库、实际 347 启动及 HTTP 准入验证通过，standard_cluster 两节点各253项及用户列表双向撤权通过（证据§101）。按钮/API载体已拆为16个精确入口，定义与完整requirements分权，旧聚合API/Guard/DTO退役，239项真实库及双节点撤权通过（实施证据§99）；运行时按钮投影已接入独立当前策略与相关来源，旧资源自省入口/豁免/并集判定退役；前端动作键及上下文/期限保护通过，246项真实库及双节点撤权通过（实施证据§100），完整页面/浏览器动态能力仍未闭合。平台申请 list/detail/submit/approve/reject/cancel 六个入口已接入应用级 PBAC，并用 Spring Security AuthorizationManager 绑定 HTTP 执行点；内部服务调用同样经过实际 PEP。五个存量入口删除旧注解裁决，新增详情直接使用查询策略且没有旧 Guard；变更入口删除可能绕过重新鉴权的幂等响应缓存，无旧权限 fallback；策略发布四个入口也已接入精确 HTTP metadata 与应用级 PEP；平台角色目录独立查询已移除旧 OR Guard 并在查询限额前下推策略；平台及租户PBAC分配均强制校验角色约束，基数和四类约束读取当前锁定事实而非旧事务快照/JPA缓存；平台用户档案/角色读取分权，角色写入改为明确增删及逐角色委派；按角色ID操作遇到该角色非当前分配时拒绝，不提前激活或删除未来/过期/禁用来源，档案生命周期按原状态/拟状态/可信近期 TOTP 裁决，预检与正式写入均走最终 PEP；旧角色 `/resources` 混合载体接口及调用已退役，权限绑定写入改为 PATCH `/permissions` 明确增删，并逐权限独立 grant/revoke 裁决，绑定读取已按独立策略过滤；移除角色属性表单的隐式绑定替换；平台/租户角色基础读取已使用独立动作及 SQL 策略过滤，不包含权限绑定，移除三个旧读取注解；角色属性创建/修改/删除已接入原值/拟值策略与同事务审计，删除旧CRUD守卫及响应缓存，不隐式改变绑定，角色治理属性已纳入会话版本；权限目录、反向角色绑定及权限启停已拆分为独立策略，删除隐式绑定数量/详情及旧权限守卫，委派选择器直接读取权限目录；授权审计保留期清理已拆为当前作用域的独立策略命令，删除旧全局清理方法，限定期限/行数并同事务审计；授权审计查询/导出已分离平台治理和租户入口、SQL策略下推与同步有界响应；认证审计管理查询/导出已按相同当前策略契约分域迁移，Session字段只返回关联摘要并清理旧查询/Guard；租户角色成员旧全集替换已移除，读取/候选/明确增删及逐成员 grant/revoke 使用当前策略，强制角色约束、近期认证与同事务审计已通过真实库和双节点撤权验证；个人登录历史已按稳定主体ID、精确当前域和独立策略迁移，前端权限漂移清空旧结果，真实库/HTTP/双节点撤权通过；用户属性roleIds隐式写链、无生产消费者的旧同名DTO及重复校验器、用户侧旧/roles全集替换已移除，新增单用户分配ID增删和逐角色关系策略、强制约束/同事务审计，真实库及双节点撤权通过；角色约束违规查询已使用独立策略、精确所有域和过滤后计数分页，删除旧违规 Guard/注解，前端独立读取与版本竞态保护已验证；八个角色约束规则读取入口已迁移到独立读取动作及相关联行属性过滤，旧读取 Guard/裸列表接口退役，双节点撤权与实际安全链准入矩阵通过；16个规则写入入口已采用原值/拟值及当前角色事实的最终策略，同事务变更审计和近期认证期限校验通过，删除最后的RoleManagementAccessGuard与响应缓存，前端旧确认/迟到写响应受上下文约束；幂等指标3个入口及治理控制台11个入口已采用独立最终查询/写入策略，移除旧运维Guard和裸CRUD，批量原子拒绝、严格载荷、同事务变更审计与双节点撤权通过；Token排障已移除失效审计Guard引用并采用独立动作、验签目标事实和安全投影，撤权/过期/审计失败拒绝以及前端清空后丢弃迟到响应通过；其余入口、统一全平台元数据注册及完整替换仍待完成。 平台字典19个入口已完成10动作最终读写/覆盖治理、原值拟值、原子批量及严格DTO，旧平台管理Service/Guard退场；真实载体/启动和双节点验证见第九十四批，租户字典23个入口已切到11动作最终事务边界，旧Service/Guard退役，覆盖按稳定基线ID、创建者按稳定用户ID，严格覆盖命令/菜单版本及双向撤权通过，见第九十五批。 编号规则14入口已迁移到八动作最终查询/写入及独立审计策略，发布连带退役检查、稳定发起者定时执行重鉴权/租约隔离/同事务完成通过真实库、实际启动和双向撤权；通用starter原始管理facade退役，见第九十六批。 菜单管理 12 个 HTTP 入口最终 PEP 与独立完整访问要求已完成定向和双节点验证，旧菜单管理写链及资源聚合写旁路已移除；运行时菜单投影和资源聚合读取不在本批完成范围，见证据第九十七批。 菜单导航已使用独立最终 PBAC，每请求重新判断 ETag，否定条件与业务对象授权隔离，旧菜单 Service/服务端缓存已移除；未来生效/自然到期和菜单专属双向撤权通过，见第九十八批。
- **PBAC-07**：部分实现（审批赋权与申请状态已改为同一事务，删除独立事务执行器及吞异常返回 FAILED 的写分支；真实 MySQL 回滚、重试及前端失败交互已验证）。已补平台目标用户锁与当前锁定读，审批按单项意图更新，平台角色控制面删除全集替换并使用明确增删，保留未提及分配来源/有效期；三个对象变更已增加真实 PEP、同事务策略/事实锁及提交前到期复核；真实 MySQL 验证撤权、停用、旧事务快照、自审、策略发布与业务提交串行化、HTTP 拒绝和内部调用。已增加批准时独立的角色委派 grant/policy 检查，授予和回收分动作、按真实目标角色裁决，不以审批权限推导委派能力。已补队列独立授权及分页/count 的平台边界、类型化提交提案及目标/角色/动作策略范围；真实数据库旧快照、停用目标、HTTP/内部调用已验证。已实现先重新鉴权的待审批自然键重复提交与原处理人终态重放，不重新执行角色增删；通用请求键协议尚未实现。已补审批/提交同事务 before/after 业务审计、终态 REPLAY 标识与失败回滚测试；其余委派控制面/角色内容治理、字段/归属 proposedAfter 授权和全链路审计关联仍未闭合；已补真实 JPA/MySQL 决策审计、回滚保留和审计失败阻断。范围事实锁的容量预算未验收，不能标全链路通过。
- **PBAC-08**：部分实现。审批队列已接入类型化 SQL queryPlan，固定平台边界及逐对象策略在分页/count 前共同下推；PDP 的批量判定复用同一对象内核并限制同主体/动作/时点与 200 对象预算。真实 MySQL 已覆盖策略过滤、总数/分页、缺失属性拒绝及外层旧快照；不支持的属性/行级义务拒绝编译。角色属性及平台档案写入已提供原值/拟值约束；通用字段读写投影、其余proposedAfter、批量业务入口接入及其他业务查询迁移仍待实施，不能将当前查询子集外推为全范围完成。
- **PBAC-09**：部分实施。租户生命周期与套餐变更连接器尚缺可信持久委托与原子执行回执；旧直接 Service 调用已改为明确拒绝，不能把拒绝测试当作流程能力迁移完成。租户工作流的任务读取/领取/完成、实例读取/启动/挂起/激活/删除、实例与任务历史读取、定义摘要/XML/删除、部署摘要/非级联删除以及平台/租户内容绑定部署创建、模型摘要/内容读取、创建/编辑、校验/删除及模型部署、BPMN 内容工具已接入独立动作和应用最终 PEP；列表在数据库分页/count 前做策略过滤，来源/对象/策略及提交时新鲜度受事务围栏保护。任务拒绝另需实例删除授权，启动绑定真实定义，XML 按部署文件授权；旧 BPMN 权限表达式与相应裸读取/旧 Guard/响应幂等缓存已从这些入口删除。任务、实例、定义和部署已提供当前对象操作投影。最新 standard_cluster 两节点各 97 项及部署查询/删除、模型查询/写入共享库双向撤权通过，真实制品启动通过；详见实施证据第二十五至五十批；六十一批删除未注册身份提供者/工厂/插件及其裸RoleService查询，并用两节点工作流回归及制品检查验证。**未完成**：平台工作流运行入口及其余运维，以及导出的行级/字段策略、异步执行/恢复/下载重新鉴权；全平台迁移和容量验收未完成。
- **PBAC-10**：部分实施。平台审批和策略提案页面、工作流任务/实例/定义/部署/模型摘要页面已消费服务端对象操作投影；当前作用域/权限版本变化清理陈旧列表与弹窗，写入确认检查代次，逐项批量遇拒绝停止并报告部分成功，迟到 XML 不能恢复已关闭预览。平台用户页面读写使用服务端当前裁决，角色编辑仅发送明确增删；档案状态纳入平台权限版本。审批页面队列准入使用服务端查询，提交前预检精确提案、候选和预检结果有代次保护，正式提交重新鉴权。Session 主体及菜单请求有代次保护，策略 epoch 纳入权限版本，App 可见页面每 15 秒校准并在焦点/重连时刷新，失联清空权限投影，不自动重放业务写入。菜单及按钮内容已迁移当前 PBAC 查询（证据§98、§100）。**未完成**：其余控制面全契约、真实浏览器长会话/补认证验收；已有单测、构建和隔离集群证据不替代这些验收。详见实施证据第三十五、三十六、三十八、四十一至四十三、四十六批。
- **PBAC-11**：部分实现。任务定义写入最新 standard_cluster 冻结验收和独立激活/回执撤权矩阵见证据§142。standard_cluster 双节点组件策略发布/撤权、自审拒绝、数据库失联拒绝/恢复已验证；截至第106批的历史隔离应用验收为平台审批、用户读取/档案生命周期及角色增量/预检、角色基础读取、权限绑定读取/增删委派、角色属性生命周期、权限目录/反向绑定/启停、审计保留期及授权/认证审计读取与导出、个人登录历史、租户角色成员/用户角色明确增删和平台非当前来源保护及角色约束违规及规则读写及幂等指标及幂等控制台/Token排障及平台/租户字典和编号规则及菜单管理及按钮/API载体管理与按钮投影及租户用户列表/平台代管读取及租户目录/授权摘要/生命周期/资料修订各 290 项（含独立审计池配套验证）、策略发布各 12 项、工作流各 97 项。平台审批、角色目录、用户查询/档案生命周期及角色增量/预检、角色属性生命周期、策略发布及工作流部署查询/删除与模型查询/写入均验证了共享库双向跨节点撤权：保留观察节点认证上下文，另一节点提交撤销后，当前调用拒绝且无业务写入，临时资源清理通过。**未完成**：所有业务入口、真实浏览器长会话、负载/容量预算及完整故障矩阵；主业务部署未切换。详见实施证据第三十五、三十九、五十至第一百零六批。 组织查询补充生产时钟与真实审计的100/1000行各5次探针，两节点各372项通过；仅小样本正确性证据，不代表完整容量预算或故障矩阵通过（证据§119）。
- **PBAC-12**：部分前置实现。最后一份受限转换包使用252动作目录，已登记73权限记录/86关系，仍69项权限映射缺口；第145批源码能力尚未重生成转换目录。7条来源条件尚待完整转换，无扩权对账、冻结快照、可恢复转换尚未完成，不能切换。受限包及历史目录演进见实施证据，当前第145批状态见本节首项。以下为历史推进记录：已有只读关系快照、摘要及新增/删除/变更对账工具；9 项 Python 测试与本机真实 MySQL 合成数据验证通过。用户于 2026-10-01 专项批准受限快照导出，当日采集结果为：187 个权限、9 个角色、205 条角色权限关系、2 条活动租户授权分配，关联 53 个权限码，包含 scheduling:*；角色继承及 user_unit 均为 0。当日快照曾保存在本机0700目录内的0600文件中；2026-10-07核实原临时路径已不存在，不能作为当前可用切换证据。采集工具现默认使用不入Git的持久受限目录，拒绝不安全父目录、符号链接和覆盖，并同步文件及目录；离线工具28项通过；2026-10-07专项授权后集群恢复基线通过，持久目录真实复采摘要一致，sourceUnchanged=true。当时以183动作目录核对，为54权限记录/63关系已映射、88权限缺映射，见实施证据第123批。在线采集未冻结写入，不能替代切换窗口原子快照。已补环境/快照/目录摘要绑定的显式动作映射门禁及受限输出；初始空映射检查为全部角色关系引用的142个权限；现已核对角色CRUD四种旧动作、五个平台审批原名动作及违规/规则读写动作，及五个平台用户旧动作，对24个权限记录/26条关系生成明确有限映射；随后依据不可变载体迁移及已验证的编号最终入口新增9条精确规则，再补7条编号规则生命周期及原审计读取对应，该阶段累计33条规则对54个权限记录/63条关系生成有限映射，剩余88个权限仍无映射；2026-10-07追加四条租户生命周期及一条角色目录精确规则后，共38条规则覆盖59个权限记录/68条关系，剩余83个权限无映射，原子证据入口及离线31项验证见第124批，不能与活动分配关联的53个动作混淆。第127批补齐调度审计同码按所属作用域精确映射，当前187动作目录下40规则覆盖60权限记录/69关系，剩余82权限缺映射；35项离线测试通过。第128批继续核对审计、菜单及平台字典/幂等治理，当前53规则覆盖73权限记录/86关系，剩余69权限缺映射，36项离线测试通过。映射工具不是转换器或不扩权证明；实际映射、数据条件转换、无扩权证明、转换执行/恢复和正式切换仍待实施，见实施证据第二十四、三十四、四十、六十二、七十六、七十九、八十一、八十三、第一百一十二及第一百一十五批。
- **第126/127批补充**：调度审计平台/租户列表与详情、菜单要求及版本失效、前端契约和旧入口/常量清理已完成本切片验证。最终本地应用387项、前端35项、真实SpringLiquibase/制品启动、实际过滤链门禁通过；standard_cluster 两节点各387项、共享库双向各50项及清理通过，主业务部署未切换。存量作用域映射经第128批补充后当前剩69权限缺口。详见实施证据第126–128批；此补充不改变各卡整体完成状态。
- **第129批补充**：修复平台调度外层旧入口阻断PBAC审计、旧通配展示审计标签的缺口；27项前端测试、构建/类型检查、本地dev-stack及模拟响应的真实浏览器入口/撤权卸载检查通过。后端和集群未变更、主部署未切换；见实施证据第129批。
- **第130批补充**：调度E2E初始化改用新审计list/read，迁移门禁移除对新动作的历史禁用断言；修复菜单初始化幂等性及重复拒绝，真实MySQL临时表验证通过。只读完整冒烟发现本机tiny_web有228条历史菜单重复，明确失败，待核对来源及requirements后治理；未执行集群赋权或正式切换。
- **第131批补充**：追加370隔离无requirements且无子项引用的历史菜单副本，保留记录及有效授权；388项真实库、实际SpringLiquibase/dev-stack和调度冒烟通过，本机第130批阻断解除。standard_cluster主库只读发现2组重复，未修改主部署；隔离双节点各388项及双向撤权验收通过、临时资源清理完成，见实施证据第131批。
- **第132批补充**：监控页绑定当前身份/作用域/授权版本，清空失败刷新及上下文变化前的旧数据，丢弃迟到响应；18项前端、构建/类型及模拟响应真实浏览器通过。监控后端仍待最终PBAC入口替换。
- **第133批补充**：平台集群监控已替换为独立动作、HTTP元数据及最终查询PEP，旧接口/Guard/API函数/常量退役；395项真实库、25项前端、构建、371真实启动、安全链及模拟响应浏览器通过。188动作目录下54映射规则仍有69权限缺口，未提升租户监控权限；standard_cluster两节点各395项及监控双向撤权检查通过、临时资源清理完成，主部署未切换。
- **第134批补充**：受限动作映射包完整携带7条来源数据条件及逐角色授权边关联，禁止跨角色合并、READ推导WRITE或缺规则推定无条件。44项离线测试通过；69权限映射缺口和运行时来源条件转换仍未闭合，见证据§134。
- **第135批补充**：策略发布/角色审批同步失效、同版本权限投影撤销、混合平台域拒绝及迟到提交竞态修复；策略页精确深链补齐。86项前端/代理测试、生产构建/vue-tsc及模拟响应真实浏览器通过，见证据§135。主部署与整体验收状态不变。
- **第136批补充**：转换包增加逐分配/继承路径/有效角色条件追溯，拒绝跨域、环、深度和展开预算溢出，未知来源保留缺口。53项离线测试通过；真实快照2条分配已追溯，69权限映射缺口不变，运行时及正式切换仍未完成，见证据§136。
- **第137批补充**：受限转换包精确关联租户成员，保留暂停/退出状态与时间，缺失记缺口、重复拒绝、未引用关系保留。57项离线测试通过，快照2条分配无成员关联缺口；69权限映射缺口及正式切换状态不变，见证据§137。
- **第138批补充**：平台/租户执行器目录替换为独立动作、HTTP元数据和逐对象最终查询PEP，旧接口退役；372实际启动、401项真实库、实际安全链通过，standard_cluster两节点各401项与共享库双向执行器撤权通过并清理。前端统一任务页和任务类型页同步失效，54项前端及构建通过；190动作目录仍有69项映射缺口，见证据§138。目录可见不等于任务配置/派发许可，主集群未切换。
- **第139批补充**：任务类型list/read替换为平台/租户独立HTTP及最终SQL/对象PEP，过滤先于计数分页，摘要/正文分离，旧读入口退役；527项后端（含408项PBAC真实库）、42项前端、构建、373真实启动及实际安全链通过。standard_cluster两节点各408项及平台/租户任务类型双向撤权通过，临时资源已清理；194动作目录仍有69项映射缺口。任务类型写入、任务/派发主链及整体切换仍待完成，见证据§139。
- **第140批补充**：任务类型create/update/delete六个独立动作完成最终事务PEP、修订与当前授权重试，旧写链和DTO退役；538项后端（含417项PBAC真实库）、前端42项及补充TaskType13项、构建、374/375真实启动和实际安全链通过。standard_cluster两节点各417项、平台/租户写入双向撤权及清理通过。目录200动作；69项映射缺口完整分类为8组，62项离线测试通过，分类不等于转换。任务/链主链、Worker委托、整体切换仍未闭合，见证据§140。
- **第141批补充**：任务list/read已替换为平台/租户独立查询及最终SQL/对象PEP，旧列表、详情和参数直读退役，前端编辑改为独立详情并丢弃失效响应。537项后端（含425项PBAC真实库）、65项前端、构建、376真实启动与真实安全链通过；standard_cluster两节点各425项、平台/租户任务查询双向撤权和临时资源清理通过。实际目录204动作，69项映射缺口仍阻断整体转换；任务/链写入、派发和Worker持久授权委托仍待完成，见证据§141。
- **第142批补充**：任务 create/update/delete 已使用严格完整命令、当前/拟变更 PEP、修订 CAS 和重试重授权；自动调度单独检查 activate，允许有权停用。旧任务写入口/DTO/裸服务退役，377–379 真实启动、540 项后端（含435项PBAC）、68项前端及首轮 standard_cluster 两节点各435项通过。追加旧正文预读预算及两阶段共享库撤权后，本地436项及最终standard_cluster两节点各436项通过；写回执、独立激活双向撤权和自有资源清理通过；目录212动作、69项映射缺口，链写入/派发/Worker委托仍阻断主业务切换，见证据§142。
- **PBAC-13**：待实施。全入口替换、清零与正式切换。
- **PBAC-14**：部分前置实现，用户已明确纳入本轮范围。已修复 MFA 时间保真并提供 RECENT/EXPIRED/UNKNOWN 事实计算；补认证后重载授权已回归。平台审批执行、队列查询和 allowedActions 已消费 totpRecency，覆盖仅因子名不算近期认证、到期拒绝、补认证不恢复已撤销来源等真实 MySQL 反例；全域策略/HTTP/长会话消费者尚未接入，PBAC-13 依赖未闭合，不能标整卡完成；外部设备风险服务未指定。

拆卡校验（2026-09-20，含既有未提交变更的工作区）：文档专项检查通过（32 份文档，含 PBAC-01–14 规格/状态索引）；规则构建及 23 份生成物一致性校验通过。未执行运行时迁移或 S01–S22。

下一步执行：PBAC-01 先登记直接授权与平台审批切片的来源/属性/预算；PBAC-03 继续补齐租户授权来源与身份/授权提交围栏；PBAC-02/04/05/06 继续元数据、策略和执行接入。人员关系派生授权单列依赖，不暂停独立主线；PBAC-12/13 对未迁移存量逐项阻断全范围切换。依赖裁决统一引用目标设计 §2.5。

继续闭合 PBAC-01；已加入的领域内核用于验证契约，不解除后续卡依赖门禁。顺序及依赖只维护在任务卡。PBAC-14 已按用户要求纳入实施；最终验收环境为 `standard_cluster`。每卡完成时在此补充证据链接，不能仅改变状态词。

## 0. 文档职责与读取顺序

- `TINY_PLATFORM_AUTHORIZATION_MODEL.md`
  负责存量实现基线与阶段迁移记录；最终模型、术语和授权目标统一维护于 PBAC 目标设计。
- `TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md`
  负责当前完成度、优先级、执行顺序和真实剩余项；做完/未做/进行中的口径以本文件为准。
- `TINY_PLATFORM_MODULE_GAP_ANALYSIS.md`
  负责模块视角盘点，已降级为附录型参考文档；不再独立维护并行完成状态。
- `TINY_PLATFORM_AUTHORIZATION_NEXT_PHASE_AND_IMPROVEMENTS.md`
  负责路线图、后续阶段与改进方向，不直接承担当前执行状态维护。
- `TINY_PLATFORM_PLATFORM_USER_MANAGEMENT_AND_IMPERSONATION_DESIGN.md`
  负责下一版本“平台用户管理 + 租户用户代管 + impersonation”专题设计；当前属于 vNext 设计稿，不代表运行态已实现。
- `TINY_PLATFORM_LEGACY_COMPATIBILITY_INVENTORY.md`
  负责兼容/迁移台账，用于说明遗留来源、收口结果和后续下线策略。
- `TINY_PLATFORM_TENANT_GOVERNANCE.md`
  负责租户生命周期、治理动作、平台模板与治理审计的专题约束；不独立维护授权主线完成度。
- `TINY_PLATFORM_TENANT_NAMING_GUIDELINES.md`
  负责 `activeTenantId/recordTenantId/executionTenantId/createdTenantId` 的命名契约与切片迁移说明。
- `TINY_PLATFORM_RBAC3_ENFORCE_ROLLOUT_SOP.md`
  负责 RBAC3 enforce 灰度发布、观测和回滚 SOP，不作为 RBAC3 建模真相源。
- `TINY_PLATFORM_DATASCOPE_EXPANSION_GUIDE.md`
  负责 `@DataScope` 扩面准入条件、接入步骤和验证清单，不独立维护扩面完成状态。
- `TINY_PLATFORM_PERSONNEL_RELATIONSHIP_ASSIGNMENT_REDESIGN.md`
  负责下一阶段人员、组织成员、岗位、任职、组织合并/拆分、岗位撤销与授权来源的破坏性重设计；当前是目标态与迁移任务基线，不代表运行态已经替换 `user_unit`。
- `TINY_PLATFORM_WORKFORCE_CORE_EXTENSION_ARCHITECTURE.md`
  负责人员域核心字段准入、扩展包、租户能力、SPI、事件/API/迁移契约和反补丁门禁，是人员专题的最高层架构契约。
- `TINY_PLATFORM_WORKFORCE_CANONICAL_DOMAIN_MODEL.md`
  负责人员域规范英文术语、聚合关系、OrganizationUnit 类型/Profile 模式以及 Java/数据库/REST/TypeScript 命名，是实现前必须冻结的对象模型。
- `TINY_PLATFORM_PERSONNEL_IDENTITY_AND_WORKFORCE_MODEL.md`
  负责 Person/User、租户成员、法人、人员关系、入转调离、强制失效与隐私边界。
- `TINY_PLATFORM_ORGANIZATION_CHANGE_GOVERNANCE.md`
  负责组织类型能力矩阵、结构版本、引用注册、合并/拆分/移动/撤销的治理协议。
- `TINY_PLATFORM_POSITION_ASSIGNMENT_LIFECYCLE.md`
  负责岗位、编制边界、任职状态机、借调/代理、汇报线、岗位撤销与在途业务。
- `TINY_PLATFORM_WORKFORCE_DERIVED_AUTHORIZATION.md`
  负责岗位策略、RoleAssignmentSource、多来源撤权、DENY、active context、版本信号与授权解释。
- `TINY_PLATFORM_WORKFORCE_BUSINESS_RECORD_CONTINUITY.md`
  负责离职、退休、岗位撤销和组织撤并后的历史参与者、在途单据、待办转派、业务责任、归档保管和访问连续性。
- `TINY_PLATFORM_WORKFORCE_IMPLEMENTATION_TASK_CARDS.md`
  负责将人员核心模型拆成可独立交付的 Wave/Gate/任务卡，是后续实现顺序与每卡完成条件的执行基线。
- `TINY_PLATFORM_WORKFORCE_PHYSICAL_DATA_MODEL.md`
  负责人员核心最终物理表、字段、复合租户约束、索引、时间、删除和投影设计。
- `TINY_PLATFORM_WORKFORCE_COMMAND_API_CONTRACT.md`
  负责状态转换矩阵、REST/DTO、错误码、权限码、幂等和事务/Saga 边界。
- `TINY_PLATFORM_WORKFORCE_MIGRATION_AND_CUTOVER_RUNBOOK.md`
  负责迁移异常、映射、Expand/Backfill/Switch/Contract、回滚和生产执行清单。
- `TINY_PLATFORM_WORKFORCE_ACCEPTANCE_AND_SECURITY_MATRIX.md`
  负责容量目标、威胁模型、标准验收数据、Session/Bearer、安全和完成裁决。

建议读取顺序：

1. 先看 `TINY_PLATFORM_AUTHORIZATION_MODEL.md` 理解模型与边界
2. 再看 `TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md` 判断当前真实状态与下一步
3. 需要模块视角时再看 `TINY_PLATFORM_MODULE_GAP_ANALYSIS.md`
4. 涉及租户生命周期或平台模板治理时再看 `TINY_PLATFORM_TENANT_GOVERNANCE.md`
5. 验证执行口径（dev-bootstrap exit 码、Maven 同模块勿并发）见 `TINY_PLATFORM_TESTING_PLAYBOOK.md` §1.2–§1.3 与 `TINY_PLATFORM_BUILD_TECH_DEBT_LEDGER.md` §0
6. 涉及 `tenantId` 语义拆分时再看 `TINY_PLATFORM_TENANT_NAMING_GUIDELINES.md`
7. 涉及 RBAC3 enforce 灰度操作时再看 `TINY_PLATFORM_RBAC3_ENFORCE_ROLLOUT_SOP.md`
8. 涉及 `@DataScope` 是否可扩面、如何扩面时再看 `TINY_PLATFORM_DATASCOPE_EXPANSION_GUIDE.md`
9. 需要路线图或遗留背景时再看 `NEXT_PHASE` / `LEGACY_COMPATIBILITY`
10. 涉及下一版本的平台用户管理、租户用户代管或 impersonation 方案时，再看 `TINY_PLATFORM_PLATFORM_USER_MANAGEMENT_AND_IMPERSONATION_DESIGN.md`
11. 涉及人员关系、组织/部门成员、岗位任职、组织重组或岗位撤销时，再看 `TINY_PLATFORM_PERSONNEL_RELATIONSHIP_ASSIGNMENT_REDESIGN.md`
12. 进入上述专题实现时，先读 `TINY_PLATFORM_WORKFORCE_CORE_EXTENSION_ARCHITECTURE.md` 和 `TINY_PLATFORM_WORKFORCE_CANONICAL_DOMAIN_MODEL.md`，再按主设计的“配套专题与裁决顺序”读取对应专题设计，不得只读取任务卡后自行补语义。
13. 涉及离职、退休、组织/岗位撤并或职责交接时，必须额外读取 `TINY_PLATFORM_WORKFORCE_BUSINESS_RECORD_CONTINUITY.md`；实施拆分与发布门以 `TINY_PLATFORM_WORKFORCE_IMPLEMENTATION_TASK_CARDS.md` 为准。
14. 实施任一 WF 卡前必须读取其引用的 Physical/API/Migration/Acceptance 实现契约；G0 未完成不得创建正式数据库、DTO 或公开 API。

---

## 0.1 平台作用域认证拆分（CARD-01 ~ CARD-05）状态

> 来源：`docs/TINY_PLATFORM_PLATFORM_SCOPE_CURSOR_TASK_CARDS.md`  
> 口径：这里记录“当前已落地现状”，不把目标态写成已完成。

- **CARD-01（已完成）**：`UserAuthenticationMethodProfileService` 已移除 `PlatformTenantResolver` 依赖；平台态不再回退 legacy platform tenant 行。
- **CARD-02（已完成）**：新表 `user_auth_credential` / `user_auth_scope_policy` 已落库，且已补 `scope_type` + `scope_id` CHECK 约束。
- **CARD-03（已完成）**：认证关键写链已双写新模型；`unbindTotp` 删除链已补桥接删除并有回归测试锁定。
- **CARD-04（已完成）**：认证读链已切为新模型优先；`scope_key` 读写契约已统一为 `GLOBAL` / `PLATFORM` / `TENANT:{id}`。（桥接期曾固定「读侧 `PLATFORM`/`TENANT` 与 `GLOBAL` 的合并顺序」；**CARD-13A** 起运行时只读当前激活作用域对应的单个 `scope_key`，见 `docs/TINY_PLATFORM_TENANT_GOVERNANCE.md` §3.1。）
- **CARD-05（已完成）**：文档与门禁口径已同步到桥接态现状，不再把目标态冒充现状。

第二阶段收口状态（对应 `docs/TINY_PLATFORM_PLATFORM_SCOPE_CURSOR_TASK_CARDS.md` 的 `CARD-06 ~ CARD-09B3`）：

说明：这些剩余卡片是“PLATFORM 正确模型 7 件事”里的第二阶段收口动作，主轴是第 3 项（认证域去 `tenant_id` 语义），并同时落实第 6 项（迁移兼容壳降级/清零）与第 7 项（真实链路门禁同步）。

补充口径：这里的“认证域去 `tenant_id` 语义”指的是把语义迁到 `user_auth_credential + user_auth_scope_policy` 新模型，而不是继续在 `user_authentication_method` 旧表上追加 `scope_type / scope_id / scope_key` 演进。

1. **CARD-06（已完成）数据回填与对账**：backfill / dry-run / apply / reconcile 已跑通；当前证据为 `projected_credential_upserts=15`、`projected_scope_policy_upserts=19`、`conflict_groups=0`、`user_auth_credential=15`、`user_auth_scope_policy=19`、`legacy vs new-model diff = empty`。
2. **CARD-07A（已完成）命中观测固化**：旧表 fallback 的命中入口、scope/provider/type 维度和调用形态已完成观测固化。
3. **CARD-07B（已完成）fallback 收窄**：fallback 已收窄到显式异常场景，正常平台态/租户态认证链默认走新模型。
4. **CARD-07C（已完成）受控环境默认关闭 fallback**：受控环境下已具备 fail-fast 阻断与可审计异常信息。
5. **CARD-08A（已完成）平台真实认证链**：平台 real-link 已验证新模型下平台态链路与最终业务结果。（当时门禁口径可含跨 `scope_key` 合并；**CARD-13A** 后读侧已改为单 `scope_key`，与 §3.1 一致。）
6. **CARD-08B（已完成）租户真实认证链**：租户 real-link 已验证平台/租户边界不串用与最终业务结果。
7. **CARD-09A（已完成）零 runtime 依赖旧表**：production runtime 主链已停止读取旧表；旧表仅保留迁移、审计、历史对账用途。
8. **CARD-09B1（已完成）下线 inventory 与 drop 前置确认**：已产出可执行 inventory 与 09B2/09B3 分工，见 `docs/TINY_PLATFORM_USER_AUTHENTICATION_METHOD_LEGACY_TABLE_INVENTORY.md`。
9. **CARD-09B2（已完成）代码/脚本/测试残留清理**：在不 drop 表的前提下，已清掉主路径对旧表 JPA/主链依赖；`tiny-web` 密码读取已切到新模型查询。
10. **CARD-09B3（已完成）旧表物理下线**：已补 Liquibase `134-drop-user-authentication-method.yaml`；`schema.sql` / `data.sql` 与 `tiny-web` 侧 schema/seed 已同步新模型；桥接迁移期正式结束。
11. **工具链一致性**：后续 SQL / 脚本 / 迁移代码必须复用统一 `buildScopeKey(...)` 规则，禁止再发明 `scope_key` 字符串形态；该约束适用于 `CARD-06 ~ CARD-09B3` 全阶段。

第三阶段收尾建议（对应 `docs/TINY_PLATFORM_PLATFORM_SCOPE_CURSOR_TASK_CARDS.md` 的 `CARD-09C1 ~ CARD-09C4`）：

1. **CARD-09C1（已完成，含 follow-up）角色码 authority 消费点 inventory**：已盘清 runtime / JWT / Session / downstream（含 `tiny-web`）对 `ROLE_*` authority 的 keep-list、migrate-list、test-only list，见 `docs/TINY_PLATFORM_ROLE_CODE_AUTHORITY_CONSUMER_INVENTORY.md`。
2. **CARD-09C2（已完成）合法消费者迁到显式 `roleCodes`**：`SecurityUser`/JWT 已补 `roleCodes` 显式契约，`CamundaIdentityBridgeFilter` 与 `tiny-web` 的角色码消费已优先读取显式 roleCodes（保留 authorities 兼容作为 09C3 前过渡）。
3. **CARD-09C3（已完成）authority 收缩**：新签发 JWT `authorities` 已收缩为非 `ROLE_*`（permission/factor 等）为主，`role.code` 不再作为主链 authority 输出；旧 token 读取兼容保留在 converter，合法角色码消费者继续走显式 `roleCodes`。
4. **CARD-09C4（已完成）文档与测试收尾**：核心授权文档与主要通用测试样例已同步到 09C3 后契约（新签发 authorities 以 permission/factor/scope 为主、`roleCodes` 仅供少量合法消费者、旧 token 仅解码兼容）；角色码相关断言保留在显式 roleCode/seed/展示类测试中，不再用 `ROLE_ADMIN` 模拟一般权限。

第四阶段兼容壳收口建议（对应 `docs/TINY_PLATFORM_PLATFORM_SCOPE_CURSOR_TASK_CARDS.md` 的 `CARD-10A ~ CARD-10D`）：

说明：这组卡不再处理“主授权模型是否成立”，而是处理主线已经稳定后仍然保留的兼容壳。目标是把兼容边界写清楚、观测清楚、退出条件写清楚，禁止其继续扩散到新业务。

冻结边界：`tiny-web` 已视为冻结中的历史模块，不再作为权限/认证模型继续演进的承载体；这组卡默认只处理 `tiny-oauth-server` 主线兼容壳。`tiny-web` 若出现编译/启动/阻断性问题，仅接受最小生存修复，不纳入长期收敛主线。

1. **CARD-10A（已完成）JWT / Session 解码兼容窗口固化**：已固化 `SecurityUser` / JWT 旧快照解码兼容边界（仅解码兼容，不影响新签发契约），并补旧 payload / 旧 JWT 最小回归。
2. **CARD-10B（已完成）`roleCodes` 消费者最后一层 fallback 收窄**：`CamundaIdentityBridgeFilter` 继续以显式 `roleCodes` 为第一入口；`ROLE_* authorities` fallback 已收窄为“仅 legacy carrier 缺失 roleCodes 时兜底”，并补 MFA session / JWT / 普通 session 回归。
3. **CARD-10C（已完成）平台 `default/platformTenantCode` 兼容壳降级**：已将 `PlatformTenantResolver` 及相关调用点口径固化为“仅 bootstrap / 历史入口兼容”，并在主线代码注释中明确“新业务禁止依赖”。
4. **CARD-10D（已完成）carrier requirement fallback 收口**：保留兼容 fallback 的同时补充显式观测（compatibility fallback 日志）与审计 reason 断言，明确其仅为迁移期兼容，不得作为新业务默认接入方式。

第五阶段兼容代码移除建议（对应 `docs/TINY_PLATFORM_PLATFORM_SCOPE_CURSOR_TASK_CARDS.md` 的 `CARD-11A ~ CARD-11D`）：

说明：这一阶段不再以“固化兼容边界”为目标，而是以“在证据充分的前提下真正删除兼容代码”为目标。删除顺序按风险从低到高推进：先删 carrier fallback，再删 `ROLE_*` fallback，再退役 `default/platformTenantCode` 兼容壳，最后移除 JWT / Session 旧快照解码兼容。

冻结边界：`tiny-web` 继续视为冻结中的历史模块，不纳入这一阶段长期收敛主线；若因主线删除兼容产生阻断，只接受最小生存修复。

1. **CARD-11A（已完成）移除 carrier requirement fallback**：`CarrierPermissionRequirementEvaluator` 已删除 requirement 缺失时按 `fallbackPermission` 放行的主链兼容路径；requirement 缺失统一 fail-closed，并通过审计 reason `REQUIREMENT_ROWS_MISSING_FAIL_CLOSED` 显式诊断。
2. **CARD-11B（已完成）移除 `ROLE_*` 最后一层 fallback**：`CamundaIdentityBridgeFilter` 已删除 `ROLE_* authorities` 反推角色码路径，主线仅消费显式 `roleCodes`（principal/details/JWT claim）；legacy JWT 缺失 `roleCodes` 时不再回退角色 authority。
3. **CARD-11C（已完成）退役平台 `default/platformTenantCode` 兼容壳**：`TenantContextFilter` 已移除按 `PlatformTenantResolver` 推断平台 scope 的主链逻辑；`MenuServiceImpl` 写侧不再回退 `default/platformTenantCode`，改为要求显式 `activeTenantId`；运行主链平台语义仅认 `PLATFORM` scope。
4. **CARD-11D（已完成）移除 JWT / Session 旧快照解码兼容**：`SecurityUser @JsonCreator` 已移除“`roleCodes` 缺失时从 `authorities` 反推 `ROLE_*`”兼容；`TinyPlatformJwtGrantedAuthoritiesConverter` 已拒绝旧 `ROLE_*` authority claim 解码（仅保留 scope + 非 `ROLE_*` authorities + permissions），旧混合态快照改为显式不支持。

第六阶段剩余兼容壳清理建议（对应 `docs/TINY_PLATFORM_PLATFORM_SCOPE_CURSOR_TASK_CARDS.md` 的 `CARD-12A ~ CARD-12D`）：

说明：这一阶段继续删除“已不再承担主链职责，但仍容易误导后续开发”的残留兼容壳。优先处理 deprecated 构造器/legacy bridge、`PlatformTenantResolver` 运行时残留、`SecurityUser` 构造器层隐式 roleCodes 恢复，以及核心入口中的旧模型措辞。

1. **CARD-12A（已完成）删除 deprecated 构造器与 legacy bridge 接口**：`DefaultSecurityConfig`、`TenantContextFilter`、`MenuServiceImpl`、`ResourceServiceImpl` 中的 legacy bridge 构造路径已清理，`ResourceRepository` 兼容接口已删除；测试装配统一切到当前主构造器。
2. **CARD-12B（已完成）把 `PlatformTenantResolver` 降到纯 bootstrap / 运维工具**：运行时代码中的 `PlatformTenantResolver` Bean 已移除；平台主链只认 `PLATFORM` scope，剩余兼容仅体现在 bootstrap 配置口径与历史文档。
3. **CARD-12C（已完成）删除 `SecurityUser` 构造器层隐式 `roleCodes` 恢复**：`SecurityUser` 构造器不再从 `authorities` 隐式恢复 `roleCodes`；主链若需要角色码必须显式传入。
4. **CARD-12D（已完成）清理旧模型措辞与运行时代码注释残留**：高频入口文档、运行时代码注释和 Javadoc 已切到“认证凭证 + 作用域策略 / carrier 主链 / 显式 roleCodes”当前口径。

第七阶段剩余主线兼容代码移除建议（对应 `docs/TINY_PLATFORM_PLATFORM_SCOPE_CURSOR_TASK_CARDS.md` 的 `CARD-13A ~ CARD-13E`）：

说明：这一阶段不再处理“历史壳是否还会误导”，而是继续删除仍留在 `tiny-oauth-server` 主链中的少量兼容行为。目标是让认证桥接、carrier compatibility 治理、平台 `default/platformTenantCode` bootstrap 兼容配置，以及 API/角色层的历史别名从“仍可工作”推进到“明确退场”。

冻结边界：`tiny-web` 继续视为冻结中的历史模块，不纳入这一阶段主线收口；backfill / reconcile / inventory 等迁移审计材料也不在本阶段删除范围内。

1. **CARD-13A（已完成）删除认证桥接 fallback 主路径**：`UserAuthenticationMethodProfileService` 已改为只读取当前激活作用域对应的 `scope_key`（PLATFORM / GLOBAL / TENANT:{id}），不再跨作用域合并或 `findEffectiveMethodProfile` 第二段回退；`UserAuthenticationMethodMerge` 已删除（运行时不再需要合并器）。**升级数据收口**：Liquibase `135-duplicate-global-auth-scope-policy-card-13a` 将 CARD-06 回填产生的 `scope_key=GLOBAL` 行复制到各 `TENANT:{id}` 与 `PLATFORM`；上线验收可运行 `scripts/platform/verify-card-13a-global-auth-scope-policy-rollout.sh`（或 `scripts/sql/verify-card-13a-global-auth-scope-policy-gaps.sql`）确认缺口为 0。
2. **CARD-13B（已完成）删除 carrier compatibility 运行时兜底**：`ApiEndpointRequirementDecision` 已改为未注册/歧义 endpoint 统一 fail-closed；`CarrierPermissionReferenceSafetyService`（原 `CarrierCompatibilitySafetyService` 命名）不再维护 compatibility group 回填；carrier requirement 已成为唯一正式判定入口。**升级数据（与 RBAC3 / `api_endpoint` 守卫一致）**：Liquibase `136-backfill-role-constraint-api-endpoints` 为角色约束控制面路径补登记（历史基线示例为 `tenant_id=1`）；`137-backfill-role-constraint-api-endpoints-all-scopes` 按 `tenant` 表与 `permission(tenant_id IS NULL)` 平台模板**幂等**补全其余租户与 PLATFORM 载体上的同批 `api_endpoint` / `api_endpoint_permission_requirement`，避免非默认租户或 PLATFORM 作用域下仍被统一守卫 fail-closed。
3. **CARD-13C（已完成）退役 `platformTenantCode/default` bootstrap 兼容配置**：`PlatformTenantProperties` / `IdempotentProperties` 已移除 `default` 默认值；`TenantBootstrapServiceImpl` 改为仅在显式配置 `tiny.platform.tenant.platform-tenant-code` 时才允许历史模板回填；新环境默认不再把 `default` 当 bootstrap 入口。
4. **CARD-13D（已完成）删除 API/角色层历史别名与 compat flags**：角色约束控制面已要求显式 `system:role:constraint:*` 权限；`RoleController` 与 `RoleService` 仅保留 `permissionIds` 写入路径（`updateRolePermissions`）；`freeze-compat-role-ids` 已从 `RoleConstraintServiceImpl` 删除。
5. **CARD-13E（已完成）清理 active tooling 的 `default` 隐式平台入口与当前态文档残留旧口径**：`real.global.setup.ts` 已导出 `requireRealLinkPlatformTenantCode`，派生租户/bind/readonly/governance 路径不再 `?? 'default'`；`globalSetup` 主链路要求显式 `E2E_PLATFORM_TENANT_CODE`。`ensure-platform-admin.sh` 不再默认 `PLATFORM_TENANT_CODE=default`，须显式传入（种子若真用 `code=default` 可写 `PLATFORM_TENANT_CODE=default`）。`verify-platform-dev-bootstrap.sh` 在调用 ensure 前从 `PLATFORM_TENANT_CODE` 或 `E2E_PLATFORM_TENANT_CODE` 回填；`verify-real-e2e-derived-assets.sh` 在主租户已配置时缺少平台码则失败。Vitest 覆盖缺失 `E2E_PLATFORM_TENANT_CODE` 的 fail-fast。当前态：`TenantServiceImpl` 新租户初始管理员赋 **`ROLE_TENANT_ADMIN`**；认证读链见 **CARD-13A** 单 `scope_key` 口径（任务清单 §CARD-04 / 租户治理文档）。

第八阶段剩余 bootstrap / 安全承接 / API 兼容边界收口建议（对应 `docs/TINY_PLATFORM_PLATFORM_SCOPE_CURSOR_TASK_CARDS.md` 的 `CARD-14A ~ CARD-14C`）：

说明：本阶段已收口以下三类兼容边界（`CARD-14A ~ CARD-14C`，2026-04）：
1. bootstrap / dev 自愈的 `platformTenantCode` 历史入口（文档与异常文案明确「bootstrap-only」；模板已存在时不读取该配置；`PlatformTemplateDevAutoBootstrapRunner` 在模板齐全时 debug 跳过）。
2. carrier 权限引用安全检查服务重命名为 **`CarrierPermissionReferenceSafetyService`**，去除 `compatibility` 主命名误导。
3. **`POST /sys/roles/{id}/users`** 仅接受 JSON 对象 `{ userIds, scopeType?, scopeId? }`；裸数组返回 **400**（`BusinessException` / `VALIDATION_ERROR`）；`role.ts` / `role.vue` / 相关单测已切换。

冻结边界：`tiny-web` 继续视为冻结历史模块；历史迁移脚本仍按迁移材料保留。

1. **CARD-14A（已完成）收紧 bootstrap-only 平台租户兼容入口**：`PlatformTenantProperties`、`TenantBootstrapServiceImpl`、`PlatformTemplateDevAutoBootstrapRunner` 注释与 `IllegalStateException` 前缀标明 **【bootstrap 历史入口，非运行时平台语义】**；`TenantBootstrapServiceImplTest` 断言同步。
2. **CARD-14B（已完成）去掉 carrier 安全承接中的 compatibility 语义**：`CarrierPermissionReferenceSafetyService` 替代 `CarrierCompatibilitySafetyService`；`MenuServiceImpl` / `ResourceServiceImpl` 与测试、集成测试 import 已更新。
3. **CARD-14C（已完成）删除 RoleController 用户分配裸数组请求体兼容**：`RoleController`；`RoleControllerTest` 负责裸数组 **400** 断言，`ApplicationControllerCoverageTest` / `RoleControllerRbacIntegrationTest` 负责回归；前端 `role.ts`、`role.vue`、`crudIdempotency.test.ts`。

第九阶段当前剩余 runtime / 文档兼容收口建议（`CARD-14F ~ CARD-15D`）：

说明：截至 2026-04，主授权模型、平台 scope 与 carrier requirement 主线已经闭合，但仓库里仍有两类开放项：
1. 文档/历史材料把桥接期或历史快照写成当前态；
2. 少量 runtime facade / tooling compat 仍在活跃代码中，而不是只留在历史材料里。

这组卡按“先纠偏当前态真相源，再删除活跃兼容代码”推进。

1. **CARD-14F（已完成，高）当前态漂移收口**：`docs/TINY_PLATFORM_PERMISSION_IDENTIFIER_SPEC.md`、`docs/TINY_PLATFORM_AUTHORIZATION_MODEL.md`、`docs/TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md`、`docs/TINY_PLATFORM_LEGACY_COMPATIBILITY_INVENTORY.md` 已按当前态改写高风险句，不再把 `resource.permission`、`roleCodes <- ROLE_*`、requirement fallback 等桥接期口径冒充现状。验收补充：`bash scripts/platform/verify-authorization-doc-current-state-drift.sh` 当前 summary 为 `current_truth_review=0`、`other_review=0`。
2. **CARD-14G（已完成，中）历史计划 / 兼容评估归档硬化**：`docs/TINY_PLATFORM_AUTHORIZATION_LEGACY_REMOVAL_PLAN.md`、`docs/PERMISSION_REFACTOR_COMPATIBILITY_LAYER_ASSESSMENT.md` 等历史计划/评估文档已补统一页眉与表前说明，明确“历史快照 / 非当前运行态真相源”；未把历史表格整表刷成 DONE。正式执行卡见 `docs/TINY_PLATFORM_PLATFORM_SCOPE_CURSOR_TASK_CARDS.md` 第 15 节。
3. **CARD-14H（已完成，中）历史设计长文页眉 + 指针**：`docs/TINY_PLATFORM_AUTHORIZATION_PHASE1_TECHNICAL_DESIGN.md`、`docs/tiny-platform-saas-overall-design.md`、`docs/TINY_PLATFORM_MODULE_GAP_ANALYSIS.md` 等历史设计长文已补统一页眉与指向 `TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md` / `TINY_PLATFORM_TENANT_GOVERNANCE.md` 的当前态指针；正文仅保留最小必要历史标注。正式执行卡见 `docs/TINY_PLATFORM_PLATFORM_SCOPE_CURSOR_TASK_CARDS.md` 第 15 节。
4. **CARD-14I（已完成，低）漂移守卫**：已新增 `scripts/platform/verify-authorization-doc-current-state-drift.sh` 与 ignore/allow 机制，启发式扫描 `resource.permission`、`PLATFORM > GLOBAL`、`新模型优先 + fallback`、`ROLE_*` 控制面兜底、`default` 平台语义等高风险关键词；默认提醒，不进入重 CI。正式执行卡见 `docs/TINY_PLATFORM_PLATFORM_SCOPE_CURSOR_TASK_CARDS.md` 第 15 节。
5. **CARD-15A（已完成，P1）退役 `/sys/resources` compatibility facade 主链**：`ResourceController`、`ResourceServiceImpl`、`ResourcePermissionBindingService`、`MenuServiceImpl`。`15A-1/15A-2` 已把资源写链提升为显式 `requiredPermissionId` 主入口；`15A-3` 已删除 `/sys/resources/permission/{permission}`；`15A-4` 已删除重复 `/sys/resources/menus*` 并把 `/sys/menus/check-*` 下沉到 menu carrier；`15A-5` 已把菜单写链收口到显式 `requiredPermissionId`。新增收口：`15A-6` 已把 permission lookup 从 `/sys/resources/permission-options` 拆到 `/sys/permissions/options`（`PermissionLookupController/Service`），资源/菜单表单改用独立 `permission.ts`；`15A-7` 已清理资源管理页 no-op 查询壳，并移除前端本地未使用的 `resourceList()/ResourceQuery`；`15A-8` 已收紧后端读侧契约（`ResourceRequestDto` 移除 `permission` 查询参数，`ResourceServiceImpl` 删除各 carrier 的 `query.getPermission()` 过滤与相关辅助分支）。当前 `/sys/resources` 仅承担 carrier 聚合读写与 runtime 自省端点，不再承担 permission 目录 lookup 或 permission 字符串查询语义。正式执行卡见 `docs/TINY_PLATFORM_PLATFORM_SCOPE_CURSOR_TASK_CARDS.md` 第 14 节。
6. **CARD-15B（已完成，P1）切断 `roleCodes <- ROLE_*` runtime compat 尾巴**：`SecurityUser.buildAuthorities(...)` 不再把 `role.code` 作为一般 authorities 输出，`JwtTokenCustomizer.resolveRoleCodes(...)` 仅接受显式 `roleCodes`，不再从 `ROLE_* authorities` 恢复角色码；相关 JWT / Session 测试已补齐。正式执行卡见 `docs/TINY_PLATFORM_PLATFORM_SCOPE_CURSOR_TASK_CARDS.md` 第 14 节。
7. **CARD-15C（已完成，P2）清理 active tooling / bootstrap compat 尾巴**：`scripts/e2e/ensure-scheduling-e2e-auth.sh`、`src/main/webapp/e2e/README.md` 等已统一到显式 `E2E_PLATFORM_TENANT_CODE` + `ROLE_TENANT_ADMIN` 当前态；缺平台租户或模板角色时直接 fail-fast，不再回退 `default` 模板来源或 `ROLE_ADMIN`。正式执行卡见 `docs/TINY_PLATFORM_PLATFORM_SCOPE_CURSOR_TASK_CARDS.md` 第 14 节。
8. **CARD-15D（已完成，P3）历史 schema / 示例归档减噪**：`schema.sql`、`menu_resource_data.sql` 等历史样例已补归档标识与当前真相源指针，减少被误读成当前活动 schema / seed 真相源。正式执行卡见 `docs/TINY_PLATFORM_PLATFORM_SCOPE_CURSOR_TASK_CARDS.md` 第 15 节。
9. **CARD-16A（已完成，P1）租户治理闭环（Tenant Control）**：保持后端主入口为 `/sys/tenants`，新增 `GET /sys/tenants/{id}/permission-summary`（permission 读侧聚合），并复用 `GET /sys/tenants/{id}/platform-template/diff` 的 `PlatformTemplateDiffResult` 契约接入前端平台详情可视化。前端新增 `/platform/tenants` 与 `/platform/tenants/:id` 路由，详情页展示基础信息、生命周期、权限摘要及 `MISSING_IN_TENANT / EXTRA_IN_TENANT / CHANGED` 差异，字段差异口径覆盖 `enabled/title/path/uri/method/requiredPermissionId/sort`。冻结/解冻/下线、创建后 bootstrap、软删语义保持既有契约不变。补充收口：`CARD-16A-2` 已通过 `141-backfill-tenant-read-api-endpoints.yaml` 为 `permission-summary` / `platform-template/diff` 补齐 unified `api_endpoint` 回填，且 `diffPlatformTemplate(...)` 已对齐 `TenantLifecycleAccessGuard` 目标租户生命周期只读守卫。
10. **CARD-17B（已完成，P1）平台审计聚合页 + Token decode 只读工具**：前端新增 `/platform/audit` 聚合现有 `AuthenticationAudit` / `AuthorizationAudit`（复用原查询字段与 `audit.ts` 契约）；新增 `/platform/token-debug` 只读 decode 页面，展示 `authorities`、`permissions`、`roleCodes`、`permissionsVersion`、`activeScopeType`、`activeTenantId` 与 raw claims。后端新增 `POST /sys/platform/token-debug/decode`（`PlatformTokenDebugController`），复用 `JwtDecoder` + `TinyPlatformJwtGrantedAuthoritiesConverter`，仅解码展示，不做签发/刷新/改写；并补 `PlatformTokenDebugControllerTest` 与前端 `TokenDebug.test.ts`。
11. **CARD-16C（已完成，P1）平台字典管理（Platform Dict）**：保持后端主入口为 `/platform/dict/*`，在不改现有 CRUD 契约前提下新增只读覆盖关系接口：`GET /platform/dict/types/{dictTypeId}/overrides`（租户覆盖摘要）与 `GET /platform/dict/types/{dictTypeId}/overrides/{tenantId}`（基线差异明细，状态 `INHERITED/OVERRIDDEN/ORPHAN_OVERLAY`）。前端新增 `/platform/dicts` 页面，复用 `views/dict/dictType.vue`、`views/dict/dictItem.vue` 的平台模式能力完成平台字典 CRUD，并在“租户覆盖关系”页签展示平台基线与租户 overlay 差异，明确 inherited / overridden 标识，且不提供租户写链入口。补充收口：`CARD-16C-2` 已通过 `142-backfill-platform-dict-api-endpoints.yaml` 为 `/platform/dict/*` 控制面补齐 unified `api_endpoint` requirement，并把 `DictPlatformAccessGuard` 明确收紧到 `TenantContext.isPlatformScope()`。
12. **CARD-16B（已完成，P1）平台权限主数据（Permission Control）**：后端新增 `/sys/permissions` 主数据控制面接口（`GET /sys/permissions`、`GET /sys/permissions/{id}`、`PATCH /sys/permissions/{id}/enabled`），并在 `RoleController` 增加 `/sys/roles/{id}/permissions` 读写主契约（`/resources` 仅兼容入口）。权限生效口径保持 fail-closed：`permission.enabled=false` 或 unknown permission 均不进入 JWT 权限集合，API 鉴权拒绝，`permissionsVersion` 指纹变化。前端新增 `/platform/permissions` 页面，支持按模块分组、enabled 切换、绑定角色查看和角色权限编辑。
13. **CARD-17A（已完成，P1）平台模板角色（Template Role）**：沿用现有模型 `role.tenant_id IS NULL + role.role_level=PLATFORM`，新增 `/platform/template-roles` 治理页实现模板角色 CRUD、权限绑定与派生影响最小可视化，并在页面显式声明“模板角色不能直接分配用户”。实现复用 `/sys/roles` 主链，不新增第二套模板角色底层模型；与租户模板差异认知通过 `/platform/tenants` diff 入口联动。当前“派生影响范围”区块仅展示**当前已加载租户样本数**（`tenantList size=200` 上限），不宣称为按模板角色计算的全量真实影响面。
14. **CARD-17X（已完成，P2）平台控制面前端 scope guard 收口**：新增 `usePlatformScope()` 复用 helper，`/platform/permissions`、`/platform/template-roles`、`/platform/audit`、`/platform/token-debug` 已统一按 `activeScopeType=PLATFORM` 做前端守卫；tenant scope 下不再误发平台控制面请求，而是展示明确提示并要求切回平台作用域。
15. **CARD-18A（已完成，P1）平台用户管理 Phase 1 skeleton**：新增 `platform_user_profile` 作为平台用户管理逻辑域载体，并通过 `143-platform-user-profile-and-api.yaml` 完成 schema、回填、平台权限码（`platform:user:list|view|create|edit|disable`）与 unified `api_endpoint` 主登记；再通过 `144-backfill-platform-user-api-endpoint-or-groups.yaml` 补齐与 `PlatformUserManagementAccessGuard` 一致的 OR requirement 组，避免统一守卫提前 403。后端新增 `/platform/users` 控制面接口（列表、详情、创建 profile、状态更新）以及 `PlatformUserManagementAccessGuard` / `PlatformUserManagementService` / `PlatformUserProfileRepository`。运行态同步收口：`AuthUserResolutionService.resolveUserRecordInPlatform(...)` 现在除现有 `PLATFORM` 角色赋权外，还要求 `platform_user_profile.status=ACTIVE` 才认定为可登录平台。前端新增 `/platform/users` 静态路由、`PlatformUsers.vue` 最小控制面与 `platform-user.ts` API，支持平台 scope 守卫、列表搜索、详情查看、平台档案启停与“为已存在 root user 补建 profile”的最小创建弹窗。补充收口：`145-backfill-platform-user-runtime-menu.yaml` 已把平台运行态菜单挂到 `/platform/users`，并补齐与 read guard 一致的 menu requirement OR 组，避免平台菜单继续误落到 tenant-only 的 `/system/user`。当前边界：该页只管理平台用户档案，不承载平台角色绑定、不复用 `/sys/users`、也不提供 platform -> tenant user bridge。

### 0.2 下一版本专题（设计已建立，尚未开卡）

- 主题：平台角色治理、平台用户角色绑定、租户用户代管、impersonation。
- 设计文稿：
  - `docs/TINY_PLATFORM_PLATFORM_RUNTIME_RBAC3_GOVERNANCE_DESIGN.md`
  - `docs/TINY_PLATFORM_PLATFORM_USER_MANAGEMENT_AND_IMPERSONATION_DESIGN.md`
- 执行卡：
  - `docs/TINY_PLATFORM_PLATFORM_ROLE_GOVERNANCE_CURSOR_TASK_CARDS.md`
- 执行纪律补充：
  - 平台角色治理 `CARD-PR-01 ~ CARD-PR-08` 若触及 `db/changelog/**`、`db.changelog-master.yaml`、`api_endpoint` / `menu_permission_requirement` / `role_permission` 回填、权限/菜单 seed 或 DDL，完成条件必须包含一次真实 `SpringLiquibase` / 应用启动验证；只报定向测试通过不算完成。
  - 平台角色治理卡的责任边界与偏差复盘以 `docs/TINY_PLATFORM_PLATFORM_ROLE_GOVERNANCE_CURSOR_TASK_CARDS.md` §2.3.1–§2.3.3 和 `docs/TINY_PLATFORM_TESTING_PLAYBOOK.md` §1.5.1 为准；未跑真实迁移/启动验证时，只能写“阻塞/未验证”，不得写“已完成待用户启动”。
- 当前实现边界：
  - `/sys/users` 继续是租户侧唯一主入口，`PLATFORM` scope 不得复用。
  - `/platform/users` Phase 1 skeleton 已落地，但当前创建仍是“给已存在 root user 补建 `platform_user_profile`”，不等同于完整平台身份建模，也未提供平台角色绑定 UI。
  - 当前平台登录已依赖 `role_assignment(scope_type=PLATFORM, tenant_id IS NULL)`，但控制面仍主要把这批角色呈现成“平台模板角色”；`/sys/role-constraints/*` 仍是 tenant-only，不构成平台 RBAC3 治理闭环。
  - 当前仓库尚无 platform -> tenant user 的 bridge layer 主链。
  - 当前仓库尚无 impersonation token / filter / audit 闭环。
- 建议执行顺序：
  1. 先统一平台角色语义，承认 `tenant_id IS NULL + role_level=PLATFORM` 就是一套平台角色，并补平台用户角色绑定、platform effective role hierarchy 展开与平台 RBAC3 控制面。
  2. 再补平台角色审批闭环（高风险角色不允许直写赋权）。**当前态（CARD-PR-07/08）**：后端 `/platform/role-assignment-requests` 与 `role.approval_mode` 分流已落地；前端 `/platform/role-assignment-requests` 审批页、`/platform/users` 详情内待审批摘要与菜单 OR 组、GET 列表 `api_endpoint` OR 组（`165-align-platform-role-assignment-requests-get-or-requirements.yaml`）已对齐，避免「菜单可见但列表 403」。
  3. 再做平台代管租户用户 bridge（显式 `tenantId`，禁止隐式切换）。
  4. 最后做 impersonation（短时、显式、可审计、不可嵌套）。

---

## 一、本周/本迭代可做（阶段 0 收口 + 小遗留）

### T1. 脚本与参考数据：规范码统一

| 任务 | 文件 | 修改要点 | 验证 |
|------|------|----------|------|
| T1.1 调度迁移脚本注释 | `scripts/platform/verify-scheduling-migration-smoke.sh` | 脚本中 IN 列表为「039 迁移后应不存在的历史码」，保留不改；仅补充注释说明用途。**已做** | 运行该脚本或相关 smoke 不报错 |
| T1.2 参考 SQL 注释 | `tiny-oauth-server/src/main/resources/menu_resource_data.sql` | 在文件头增加注释：**「资源 name 列为历史 key，鉴权以 permission 列为准」**。**已做** | 无功能变更，仅文档化 |

### T2. 前端菜单权限常量（已完成）

| 任务 | 文件 | 修改要点 | 验证 |
|------|------|----------|------|
| T2.1 菜单页权限常量集中 | `tiny-platform-ui/src/views/menu/Menu.vue` | 将 `MENU_MANAGEMENT_*_AUTHORITIES` 抽到 `src/constants/permission.ts`（或 `auth.ts`），与后端 `MenuManagementAccessGuard` 语义一致；或至少加注释「与后端 LegacyAuthConstants + system:menu:* 一致，勿扩散硬编码」。**已加注释**；抽常量可选后续做 | 菜单管理页读/增/改/删按钮权限行为不变；若抽常量，全局搜索 `ROLE_ADMIN.*ADMIN.*system:menu` 可一并收敛 |

**T2.1 状态（已完成）**：已新建 `src/constants/permission.ts` 作为前端权限标识唯一真相源，包含全部模块权限码和聚合数组。12 个 Vue 文件（user/role/menu/resource/tenant/HomeView + 6 个 scheduling）已改为 import 该文件的常量，不再硬编码字符串。三段式别名在 `permission.ts` 中标记 `@deprecated`。

### T3. 控制面 RBAC 查漏（本迭代可做）

| 任务 | 文件 | 修改要点 | 验证 |
|------|------|----------|------|
| T3.1 确认无未保护控制面接口 | 全仓库 `*Controller.java` | 检查用户/角色/资源/菜单/租户/调度/字典/导出相关 Controller：所有写操作与敏感读是否均有 `@PreAuthorize` 或等效 Guard | 无新增未保护接口 |
| T3.2 禁止新增依赖 tenant_id 授权 | — | 在 93 或 90 规则中已存在「禁止新增依赖 user.tenant_id 做真实授权判断」；本项为自查，不做代码改动的可选项 | Code Review 检查清单 |

**T3.1 核查结果（已做 + 已修复）**：  
- UserController、RoleController、ResourceController、MenuController、TenantController、IdempotentMetricsController、IdempotentConsoleController、PlatformDictController：均已 `@PreAuthorize` + 对应 AccessGuard。  
- SchedulingController：已 `@PreAuthorize` + schedulingAccessGuard（canRead/canManageConfig/canOperateRun/canViewAudit/canViewClusterStatus 等）。  
- ExportController：无类级 `@PreAuthorize`，在方法内使用 `assertCanExport(currentAuthentication())` 做导出权限校验，符合设计。  
- **DictController（租户字典）**：**已修复**。新建 `DictManagementAccessGuard`（8 方法：type/item × read/create/edit/delete），13 个管理端点加 `@PreAuthorize`；6 个查找端点（by code/map/label/current）保持已认证即可访问（全应用渲染依赖）。  
- **ProcessController（工作流）**：**已修复**。新建 `WorkflowAccessGuard`（4 方法：view/config/instanceControl/tenantManage），全部 20 个端点加 `@PreAuthorize`，`/health` 保持公开。  
- **TenantController**：**已升级**。`TenantManagementAccessGuard` 新增 `canRead/canCreate/canUpdate/canDelete` 细粒度方法（`system:tenant:list|view|create|edit|delete`），Controller 从类级 `canManage` 改为方法级细粒度守卫。

---

## 二、第一阶段主交付（按迭代拆分）

### T4. tenant_user 与回填

| 任务 | 文件/范围 | 修改要点 | 验证 |
|------|-----------|----------|------|
| T4.1 设计 tenant_user 表 | `db/changelog/` 新 changelog | 字段：tenant_id, user_id, status, is_default, joined_at, left_at, created_at, updated_at；唯一 (tenant_id, user_id)；索引 (user_id, status)、(tenant_id, status) | 迁移可执行 |
| T4.2 回填脚本 | 新 changelog 或独立 SQL | 由现有 user 表 (tenant_id, id) 生成 tenant_user 行，status=ACTIVE，joined_at/created_at 合理 | 回填后 tenant_user 行数与「当前有 tenant_id 的用户」一致 |
| T4.3 双写：用户创建/更新 | `UserServiceImpl` 等 | 创建/更新用户时，同步写入或更新 tenant_user（保证至少一条 ACTIVE membership） | 单元/集成测试 |

**T4 状态**：迁移 **041-add-tenant-user-and-role-assignment.yaml** 已包含 tenant_user / role_assignment 建表及从 user、user_role 的回填。UserServiceImpl.create / createFromDto 已通过 `roleAssignmentSyncService.ensureTenantMembership()` 在保存用户后写入 tenant_user；updateFromDto 在更新角色时通过 replaceUserTenantRoleAssignments 间接 ensureTenantMembership。T4.1–T4.3 已落地。

### T5. role_assignment 为权限主来源

| 任务 | 文件/范围 | 修改要点 | 验证 |
|------|-----------|----------|------|
| T5.1 权限展开优先 assignment | `EffectiveRoleResolutionService`、`SecurityUser` 构建链路 | 有效角色统一从 `role_assignment` 查，并按 `role_hierarchy` 展开；不再回退 `user_role` | 运行态权限仅由 assignment 链路计算 |
| T5.2 登录加载走 assignment | `AuthUserResolutionService`、加载用户与角色的入口 | 加载「当前租户下有效角色」时仅使用 membership + assignment | 登录后 JWT / Session 中权限与 assignment 一致 |

**T5 状态**：EffectiveRoleResolutionService 与 AuthUserResolutionService 已完全切到 `tenant_user + role_assignment` 主链；`user_role` 回退与 `allowLegacyFallback` 均已下线。当前运行态角色会继续叠加 `role_hierarchy` 展开，JWT / Session 中的权限与 assignment 链路保持一致。

### T6. JWT / Session 契约收口

| 任务 | 文件/范围 | 修改要点 | 验证 |
|------|-----------|----------|------|
| T6.1 移除 role.name 进入 JWT/Session | `JwtTokenCustomizer`、Session 写入处、`SecurityUser` | 不再把 role.name 放入 authorities/claims；新签发 authorities 收缩为 permission/factor/scope；`roleCodes` 走显式字段 | JWT 中无 role.name；新签发 authorities 不含 `ROLE_*` 主链输出 |
| T6.2 permissions 与 activeScopeType 稳定 | `JwtTokenCustomizer`、`TenantContextFilter`、前端解析 | 确保 claims 中 permissions、activeScopeType、activeTenantId 稳定且文档化 | 文档与实现一致；前端仅用 permissions + activeTenantId |

**T6.1 状态**：✅ 已完成 09C3/09C4 收口。当前新签发 JWT/Session authorities 已收缩为 permission/factor/scope，不再输出 `ROLE_*` 混合态；`roleCodes` 通过显式 claim/字段提供给少量合法消费者；`role.name` 不进入 authority/JWT/Session。

**T6.2 状态**：已在 `docs/legacy-oauth-host/reference/TOKEN_CLAIMS_ENTERPRISE_STANDARD.md` 中补充 §2.2 的 `activeScopeType` 及 §2.3「permissions / activeScopeType / activeTenantId 稳定契约」；实现与 `TenantContextContract`、`JwtTokenCustomizer.applyTenantClaims` 一致，前端可稳定使用 `permissions` + `activeTenantId`（可选 `activeScopeType`）。

### T7. 平台语义（可拆分）

| 任务 | 文件/范围 | 修改要点 | 验证 |
|------|-----------|----------|------|
| ~~T7.1 字典平台 tenant_id 统一~~ | ~~`DictTenantScope`、字典相关查询、迁移脚本~~ | ✅ 已完成：方案 B — `tenant_id IS NULL` 表示平台字典，与 role/resource 模式统一 | ~~行为不变或更一致~~ |
| T7.2 平台模板层级字段（后续） | role/resource 表、迁移 | 增加 role_level/resource_level 或等价字段区分平台模板与租户模板；第一阶段可只做设计/预留 | 见 Phase1 技术设计 |

**T3.2 状态**：已在 93 规则「禁止」中增加：新增逻辑不得依赖 `user.tenant_id` 做真实授权判断，应以 membership/role_assignment/当前活动租户为准。

### T3.F 冻结租户行为 + real-link E2E（本迭代已完成）

| 任务 | 文件/范围 | 修改要点 | 验证 |
|------|-----------|----------|------|
| T3.F1 冻结租户禁止登录 | `MultiAuthenticationProvider`、`TenantRepository` | 在用户名密码认证链路中，解析出 `activeTenantId` 后，若对应租户 `lifecycle_status=FROZEN`，直接抛出「租户已冻结」而非「用户不存在」，避免冻结场景被误判为账号问题 | 集成测试 `AuthenticationFlowE2eProfileIntegrationTest`：`tenantCode=bench-1m + e2e_admin` 在 ACTIVE 时登录成功，在 FROZEN 时返回「租户已冻结」 |
| T3.F2 冻结租户禁止写（统一守卫） | `TenantLifecycleGuard`、`SchedulingService`、`UserServiceImpl` 等写入口 | 在调度写、用户写等模块统一通过 `TenantLifecycleGuard.assertNotFrozenForWrite` 收口 FROZEN 租户的写保护，抛出 `RESOURCE_STATE_INVALID(409)` 等业务错误码 | real-link E2E：冻结后对 `/scheduling/task-type`、`/sys/users` 的写请求返回 403/409，且不会误写入 |
| T3.F3 real-link 冻结场景回归 | `tiny-platform-ui/e2e/real/tenant-lifecycle-freeze.spec.ts`、`playwright.real.config.ts`、`.env.e2e.local`、`scripts/e2e/ensure-scheduling-e2e-auth.sh`、`application-e2e.yaml` | 用例已落地：`ACTIVE→写成功→FROZEN→治理只读白名单仍 200、调度/用户写 403/409、冻结后登录拒绝→finally unfreeze`。入口 gate 已要求 **`E2E_PLATFORM_TENANT_CODE`**（与 CARD-13E / `openOidcDebug('primary')` 一致）；非默认租户（如 `bench-1m`）由环境注入。 | 本地与 CI：`npm run test:e2e:real -- e2e/real/tenant-lifecycle-freeze.spec.ts`（env 不全时 skip，非假绿）；全量 env 下 trace 确认冻结前后语义；`verify-scheduling-migration-smoke.sh` 对 039 残留否证见脚本内注释；测试结束后租户状态恢复为 ACTIVE。 |

**T7.1 状态（已完成）**：采用方案 B（`tenant_id IS NULL` = 平台字典）：数据库迁移 `101-dict-platform-tenant-null.yaml` 将 dict_type/dict_item 的 `tenant_id` 从 NOT NULL DEFAULT 0 改为 NULLABLE，平台数据 `UPDATE SET tenant_id = NULL WHERE tenant_id = 0`，唯一约束替换为 `COALESCE(tenant_id, 0)` 函数索引。Java 层 `DictTenantScope.PLATFORM_TENANT_ID` 常量移除，`isPlatformTenant()` 改为检查 `null`；Repository 新增 `*TenantIdIsNull` 系列方法；JPQL 查询 `tenantId = 0` 替换为 `tenantId IS NULL`。前端 `dictType.vue`/`dictItem.vue` 的平台判定从 `=== 0` 改为 `== null`。init SQL (`init_default_dicts.sql`) 同步更新。71 个回归测试全绿。

**T7.2 状态**：设计/预留已在 `docs/TINY_PLATFORM_AUTHORIZATION_PHASE1_TECHNICAL_DESIGN.md` 中完成：§2.2 平台作用域与模板层级、role/resource 表增加 `role_level`/`resource_level` 的迁移示例与约束（PLATFORM 时 tenant_id IS NULL、平台模板只允许平台控制面维护等）。实现留待第二阶段与 TenantBootstrap「平台模板 + 租户派生」一并落地。

---

## 三、后续阶段

### 阶段 2：RBAC3 约束（已完成）

- **模型与 dry-run**：已接入 RBAC3 Phase2 表（051–055）到 `db.changelog-master.yaml`；`RoleConstraintServiceImpl` 实现 dry-run 的 `role_hierarchy` 展开、`role_mutex`/`role_prerequisite`/`role_cardinality` 检测并写入 `role_constraint_violation_log`；`RoleAssignmentSyncService` 在写入前调用校验 hook；已补 MySQL 集成测试覆盖互斥/先决条件/基数三类违例入库。
- **enforce 模式**：`tiny.platform.auth.rbac3.enforce` 开关 + `tiny.platform.auth.rbac3.enforce-tenant-ids` 租户灰度允许名单。enforce 阻断 + allowlist 旁路均有集成回归用例，违例日志使用 `REQUIRES_NEW` 事务确保阻断时仍持久化。
- **控制面 API**：`/sys/role-constraints/*` 提供规则 CRUD（hierarchy/mutex/prerequisite/cardinality）+ `/violations` 分页查询。写侧防呆（环检测、self-mutex、非法 cardinality 等）已集成到 `RoleConstraintRuleAdminService`。
- **权限与观测**：新增 `system:role:constraint:view|edit`、`system:role:constraint:violation:view` 权限码并 seed 到 `data.sql`；`RoleManagementAccessGuard` 提供 `canViewRoleConstraints/canManageRoleConstraints/canViewRoleConstraintViolations` 守卫方法。
- **运维治理**：`role_constraint_violation_log` 已追加索引（056 changelog）；提供 30 天 retention 清理脚本和 SOP（`docs/TINY_PLATFORM_RBAC3_ENFORCE_ROLLOUT_SOP.md`）。

### 阶段 2.5：权限标识符与控制面加固（已完成）

- **DictController RBAC 加固**：新建 `DictManagementAccessGuard`，13 个管理端点加 `@PreAuthorize`；权限码 `dict:type:list|create|edit|delete`、`dict:item:list|create|edit|delete`。
- **ProcessController RBAC 加固**：新建 `WorkflowAccessGuard`，20 个端点加 `@PreAuthorize`；权限码 `workflow:console:view|config`、`workflow:instance:control`、`workflow:tenant:manage`。
- **TenantManagementAccessGuard 细粒度化**：从 `canManage`（仅 ADMIN）升级为 `canRead/canCreate/canUpdate/canDelete`（`system:tenant:list|view|create|edit|delete`）。
- **写操作权限码全量 seed**：`data.sql` 新增 45 条 type=2 资源记录，覆盖 user/role/menu/resource/tenant/dict/scheduling/workflow 全部写操作权限码，全部授予 `ROLE_ADMIN`。非 admin 用户可通过角色分配获得细粒度写权限。
- **前端权限常量抽取**：新建 `src/constants/permission.ts` 作为唯一真相源，12 个 Vue 文件改为 import 常量。
- **双码收敛**：三段式别名（`system:user:assign-role`、`system:role:assign-permission`）在后端 Guard 和前端 `permission.ts` 中标记 `@deprecated`，新 seed 只使用四段式规范码。
- **回归验证**：88 个测试（60 controller/guard + 28 RBAC constraint）全绿，后端编译 + 前端 TypeScript 类型检查零错误。

### 阶段 3：组织/部门（已完成）

- **数据库迁移**：`061-organization-unit.yaml`（组织/部门树表，单表自引用，`(tenant_id, code)` 唯一）、`062-user-unit.yaml`（用户归属表，主部门标记，`(tenant_id, user_id, unit_id)` 唯一）、`063-role-assignment-extend-org-dept-scope.yaml`（扩展 `role_assignment` CHECK 约束支持 `ORG/DEPT` scope_type）。
- **Domain 层**：`OrganizationUnit` + `UserUnit` 实体，`OrganizationUnitRepository` + `UserUnitRepository`。
- **Service 层**：`OrganizationUnitService`（树 CRUD + 环检测 + 删除前检查）、`UserUnitService`（归属 CRUD + 主部门唯一性）。
- **scope_type 扩展**：`RoleConstraintRuleAdminService` 接受 `ORG/DEPT`；`RoleConstraintServiceImpl` 基数检查支持 ORG/DEPT scope（通过新增 `countActiveUsersForRoleInScope` + `findActiveRoleIdsForUserInScope` 查询方法）。
- **Controller + 权限守卫**：`OrganizationController`（`/sys/org/*`，12 个端点：树/列表/CRUD + 用户归属管理），`OrganizationAccessGuard`（canRead/canCreate/canUpdate/canDelete/canAssignUser/canRemoveUser）。
- **权限 seed**：`data.sql` 新增 7 条 `system:org:*` 权限码（list/view/create/edit/delete/user:assign/user:remove），授予 `ROLE_ADMIN`。
- **前端常量**：`permission.ts` 新增 `ORG_*` 常量和 `ORG_MANAGEMENT_*_AUTHORITIES` 聚合数组。
- **回归验证**：63 个测试全绿，后端编译 + 前端 TypeScript 类型检查零错误。

### 阶段 4：数据范围（已完成）

- **数据库迁移**：`071-role-data-scope.yaml`（角色数据范围规则表，`(tenant_id, role_id, module, access_type)` 唯一，scope_type 支持 ALL/TENANT/ORG/ORG_AND_CHILD/DEPT/DEPT_AND_CHILD/SELF/CUSTOM，access_type 区分 READ/WRITE）、`072-role-data-scope-item.yaml`（CUSTOM 明细表，`(role_data_scope_id, target_type, target_id)` 唯一，target_type 支持 ORG/DEPT/USER）。
- **Domain 层**：`RoleDataScope` + `RoleDataScopeItem` 实体，`RoleDataScopeRepository` + `RoleDataScopeItemRepository`。
- **数据范围解析器（阶段 4 原始落地）**：`DataScopeResolverService` — 根据用户有效角色 + 模块 + accessType，合并多角色取最宽覆盖，解析为 `ResolvedDataScope`（不可变值对象）。支持 ALL/TENANT（无过滤）、SELF（仅本人）、CUSTOM（从 `role_data_scope_item` 加载明细），以及 ORG/ORG_AND_CHILD/DEPT/DEPT_AND_CHILD（基于 `organization_unit` 树与 `user_unit` 归属做几何展开）。无规则时默认 SELF（最小权限）。
- **扩面补充（2026-03-28 active scope）**：请求级 `TenantContext.activeScopeType` / `activeScopeId` 与 `EffectiveRoleResolutionService` 联动，用于**有效角色集合**与（对已挂 `@DataScope` 的读路径）**数据范围几何**。**阶段 4 原始语义（TENANT）**：未显式 ORG/DEPT 时，ORG/DEPT 形 `role_data_scope` 的几何锚点为 **user_unit 主部门**。**ORG active scope**：ORG / ORG_AND_CHILD 形规则从 **活动组织** `activeScopeId` 起算。**DEPT active scope**：DEPT / DEPT_AND_CHILD 形规则从 **活动部门** `activeScopeId` 起算。**Contract B（正式契约）**：在 **ORG active scope** 下，纯 **DEPT / DEPT_AND_CHILD** 形规则仍锚 **主部门**（与 TENANT 一致），不是「活动组织内默认部门」；理由与变更门槛见 `TINY_PLATFORM_DATASCOPE_EXPANSION_GUIDE.md`。**勿误读**：「主部门」不是「所有子级规则一律只从主部门展开」的笼统口径，而是上列 TENANT / ORG / DEPT / Contract B 的分支语义。**调度运行历史（正式不接入 `@DataScope`）**：`SchedulingService.getDagRuns` / `DagHistory` 为租户内运维/排障视图，不按 active scope 收缩，见同指南「运行历史契约」。
- **菜单/资源控制面读链（2026-03-28 证据闭环）**：`MenuServiceImpl` 分页与 `list` 已 `@DataScope`（`DataScopeContext` + `created_by` 谓词）；`ResourceServiceImpl` 的 `findTopLevelDtos` / `findChildDtos` / `findResourceTreeDtos` 已与分页 `resources` 对齐，在 JPA 层追加相同 `created_by` 数据范围谓词并挂 `@DataScope`；前端 `Menu.vue`、`resource.vue` 监听 `active-scope-changed` 重拉。**解析层证据**：`DataScopeResolverServiceTest.resolve_menu_module_uses_scoped_effective_roles_when_dept_active_scope` 锁定 `menu` 模块在 DEPT active scope 下走成对有效角色解析。
- **字典（dict，2026-03-28 租户控制面闭环）**：`DictTypeServiceImpl.query` / `DictItemServiceImpl.query` 已 `@DataScope`（`created_by` 用户名 ∩ 可见用户集；平台字典行只读展示不收缩）。前端 `dictType.vue` / `dictItem.vue` 通过 **`shouldReloadTenantControlPlaneOnActiveScopeChange()`**（`activeScopeEvents.ts`）统一判定：在**已选活动租户**时监听 `active-scope-changed` 重拉；**无活动租户**时不跟 scope（平台/未选租户边界，**正式契约**）。证据：`DictTypeServiceImplTest` / `DictItemServiceImplTest`（无限制走分页仓库路径 + 受限过滤）、`DataScopeResolverServiceTest.resolve_dict_module_uses_scoped_effective_roles_when_org_active_scope` / `resolve_dict_module_uses_scoped_effective_roles_when_dept_active_scope`、`activeScopeEvents.test.ts`、`dictType.test.ts` / `dictItem.test.ts`。
- **运行时框架**：`@DataScope` 注解（标注 Service 方法，声明 module + accessType）、`DataScopeAspect`（AOP 切面，进入方法前解析并写入 ThreadLocal）、`DataScopeContext`（ThreadLocal 持有者）、`DataScopeSpecification`（JPA Specification 构建器，将 ResolvedDataScope 翻译为查询谓词，支持 unitField/ownerField 映射）。
- **管理 CRUD**：`DataScopeAdminService`（upsert + 明细替换 + 删除）、`DataScopeController`（`/sys/data-scope/*`，7 个端点）、`DataScopeAccessGuard`（canView/canEdit）。
- **权限 seed**：`data.sql` 新增 2 条权限码 `system:datascope:view|edit`，授予 `ROLE_ADMIN`。
- **前端常量**：`permission.ts` 新增 `DATASCOPE_*` 常量和聚合数组。
- **回归验证**：63 个测试全绿，后端编译 + 前端 TypeScript 类型检查零错误。

---

## 四、任务与文档的对应关系

| 本文任务 | 对应「下一阶段与改进」文档 |
|----------|----------------------------|
| T1 | §2.1 权限标识符层面（脚本、参考 SQL） |
| T2 | §2.1 前端 Menu.vue、§3.3 前端权限 |
| T3 | §1.1 阶段 0 收口 |
| T4–T7 | §1.2 第一阶段主交付 |
| 阶段 2 | RBAC3 约束（dry-run/enforce/控制面/灰度/SOP） |
| 阶段 2.5 | 权限标识符与控制面加固（Guard/seed/前端常量/双码收敛） |

完成 T1、T2、T3 后，可在 `TINY_PLATFORM_LEGACY_COMPATIBILITY_INVENTORY.md` 中更新对应项的收口状态。

---

## 五、第一阶段收口小结

- **阶段 0 / 本迭代**：T1.1、T1.2、T2.1（注释 + 常量抽取）、T3.1（核查 + 修复 DictController/ProcessController/TenantController）、T3.2（93 规则）已收口。
- **第一阶段主交付**：T4（tenant_user/role_assignment + 041 + membership 主链）、T5（assignment 主来源，不再 legacy 回退）、T6.1/T6.2（JWT 契约）、T7.1（字典 0 约定）、T7.2（设计预留）均已落地或文档化。
- **阶段 2 已完成**：RBAC3 全四类约束（hierarchy/mutex/prerequisite/cardinality）的 dry-run + enforce + 灰度 + 控制面 API + 权限守卫 + 运维 SOP 均已落地。
- **阶段 2.5 已完成**：权限标识符全面加固 — 无保护控制面归零、写操作权限码全量 seed、前端常量唯一真相源、双码收敛（deprecated 三段式）。88 个回归测试全绿。
- **阶段 3 已完成**：组织/部门树（`organization_unit` + `user_unit`）建表、Domain/Repository/Service、Controller + AccessGuard、scope_type 扩展 ORG/DEPT、role_cardinality 部门 scope 基数检查、7 条权限码 seed。63 个回归测试全绿。
- **阶段 4 已完成**：数据范围过滤框架（`role_data_scope` + `role_data_scope_item`），`@DataScope` 注解 + AOP 切面 + JPA Specification / 服务层 owner 谓词，管理 CRUD + AccessGuard。摘要口径：**原始落地**（TENANT 下 ORG/DEPT 形规则锚主部门 + 无规则 SELF）；**2026-03-28 active scope 扩面**（ORG 活动组织 / DEPT 活动部门为几何锚 + 有效角色成对解析；**Contract B**：ORG scope 下 DEPT 形仍锚主部门）；**调度运行历史**正式不接入 DataScope；**menu/resource/dict（租户态）** 控制面列表 query-time + 前端 scope 重拉已闭环。详见上节「扩面补充」与 `TINY_PLATFORM_DATASCOPE_EXPANSION_GUIDE.md`。63+ 回归测试全绿（随扩面递增）。
- **阶段 5 已完成**：授权审计框架（`authorization_audit_log`），16 种事件类型全覆盖，接入角色赋权 / 数据范围 / 组织 / 用户归属四大变更路径，独立事务写入 + retention 清理。66 个回归测试全绿。
- **阶段 6 已完成**：carrier requirement 层已落库并完成运行时闭环；`menu/ui_action/api_endpoint` requirement 表、compatibility group 回填、`CarrierPermissionRequirementEvaluator`、`ui_action` 统一运行时门控、`api_endpoint` 统一守卫与 requirement-aware 审计均已就绪并通过回归验证。后续只保留持续回归、覆盖证据维护与文档同步，不再作为主线阻断。
- **遗留彻底下线已完成**：见§六。
- **后续清理已完成**：`allowLegacyFallback` 已确认零残留、`user_role` 基线 SQL 已替换为 `tenant_user` + `role_assignment`、`user.tenant_id` 双写已移除（setter 标记 @Deprecated）、灰度验证脚本 `verify-authorization-model-rollout.sh` 已就绪、前端管理页面（组织/数据范围/授权审计/RBAC3 约束）已创建、`SecurityServiceImplTotpThrottleTest` 修复。660 个回归测试全绿。
- **T4/T5 回归测试（已补）**：`UserServiceImplTest.create_should_call_ensureTenantMembership_after_save` 校验 create() 后必调 ensureTenantMembership；`EffectiveRoleResolutionServiceTest` 已覆盖 assignment 主链与 `role_hierarchy` 展开，不再保留 legacy fallback 测试。

### 阶段 5：授权审计框架（已完成）

- **数据库迁移**：`081-authorization-audit-log.yaml`（授权审计日志表，字段覆盖 tenant_id, event_type, actor_user_id, target_user_id, scope_type, scope_id, role_id, module, resource_permission, event_detail(JSON), result, result_reason, ip_address, created_at；索引覆盖 tenant+event+time、actor+time、target+time、time）。
- **Domain 层**：`AuthorizationAuditLog` 实体、`AuthorizationAuditEventType` 常量类（16 种事件类型：ROLE_ASSIGNMENT_GRANT/REVOKE/REPLACE, DATA_SCOPE_UPSERT/DELETE/ITEM_REPLACE, CONSTRAINT_RULE_UPSERT/DELETE, CONSTRAINT_VIOLATION, ORG_UNIT_CREATE/UPDATE/DELETE, USER_UNIT_ASSIGN/REMOVE/SET_PRIMARY, ROLE_RESOURCE_ASSIGN）、`AuthorizationAuditLogRepository`（分页查询 + retention 清理）。
- **审计服务**：`AuthorizationAuditService` — 同步写入（`REQUIRES_NEW` 独立事务，确保业务回滚时审计仍持久化）、异步写入（`@Async`）、便捷方法 logSuccess/logDenied、IP 地址自动提取（`X-Forwarded-For` 优先）、actor_user_id 自动从 SecurityContext 提取。
- **接入点**：`RoleAssignmentSyncService`（角色赋权替换审计）、`DataScopeAdminService`（数据范围 upsert/delete 审计）、`OrganizationUnitService`（组织节点 create/update/delete 审计）、`UserUnitService`（用户归属 assign/remove/set_primary 审计）。
- **权限失效**：`PermissionVersionService` 已基于 `role_assignment.updated_at` + `tenant_user.updated_at` + 权限集 SHA-256 指纹自动感知授权变更，无需额外 bump 机制；JWT/Session 刷新时自动检测版本漂移。
- **管理接口**：`AuthorizationAuditController`（`/sys/audit/authorization/*`，4 个端点：分页列表、按事件类型过滤、按目标用户查询、retention 清理）、`AuthorizationAuditAccessGuard`（canView/canPurge）。
- **权限 seed**：`data.sql` 新增 2 条权限码 `system:audit:auth:view|purge`，授予 `ROLE_ADMIN`。
- **前端常量**：`permission.ts` 新增 `AUDIT_AUTH_*` 常量和聚合数组。
- **回归验证**：66 个测试全绿（含 `RoleAssignmentSyncServiceTest` 构造器适配），后端编译 + 前端 TypeScript 类型检查零错误。

---

### 阶段 6：载体 requirement 层（历史阶段完成，已被原生 PBAC 替换）

> 以下保留当时实现和证据，不是当前运行态：2026-10-09 工作树已退役 ApiEndpointRequirementFilter、其专用 ResourceService/Impl 和 CarrierPermissionRequirementEvaluator。当前原生 requirements 保留分组/否定并经策略执行；实际应用 r7 接线及 29 项安全链回归通过。主业务集群尚未切换，完整状态见 PBAC 主线与实施证据。

- **数据库迁移**：`123/124/125` 已完成显式绑定与 carrier split；`126-carrier-permission-requirement-tables.yaml` 已新增 `menu_permission_requirement`、`ui_action_permission_requirement`、`api_endpoint_permission_requirement` 三张组合需求表，并完成 compatibility group (`requirement_group=0`) 回填。
- **运行时求值**：`CarrierPermissionRequirementEvaluator` 已支持组内 `AND`、组间 `OR`、`negated=true` 排除条件；当前主链对 requirement 缺失统一 **fail-closed**（审计 reason 如 `REQUIREMENT_ROWS_MISSING_FAIL_CLOSED`），不再按 carrier 的单权限字段放行。
- **当前消费范围**：
  - 菜单运行时树：已改为按 requirement 求值；
  - `api_endpoint` 统一守卫：`ApiEndpointRequirementFilter` 已接入安全链路，已实现模板 URI 严格匹配与命中后 fail-closed；覆盖证据按“服务层 / 同路径 filter-chain / 真实模块 controller”分级，当前状态为：`tenant / user / role / menu / authorization audit / authentication audit / scheduling` 均已升级为真实模块 controller 证明，`resource` 已补静态 + 模板 URI 的真实 filter-chain 证明，`dict` 当前有意豁免且不纳入统一守卫（详见 `docs/TINY_PLATFORM_API_ENDPOINT_GUARD_COVERAGE.md`）；
  - `ui_action`：已闭合为统一运行时按钮/操作门控入口：后端 `findAllowedUiActionDtos(...)` 按 requirement 求值并记录 requirement-aware 审计；前端页面统一通过 `getRuntimeUiActions()` 返回的 allow 集合决定按钮可见性（允许额外更严格隐藏，但不允许放宽后端结论）。回归：`ResourceServiceImplTest.findAllowedUiActionDtos_should_support_and_or_and_negated_requirements_with_audit_details`。
- **门禁与治理**：rollout 脚本已要求 carrier 的 `required_permission_id` 与 requirement compatibility group 对齐；菜单删除最后一层载体时已按 carrier + requirement 全量引用检查是否撤销 `role_permission`。
- **阶段收口结论**：
  - `menu / ui_action / api_endpoint` 的 requirement runtime 已闭合：`menu` 运行时树、`ui_action` 统一运行时门控、`api_endpoint` 统一守卫均已进入同一 requirement 语义；
  - requirement-aware 审计已覆盖三类 carrier 的运行时决策，后端查询/导出与前端筛选参数保持一致；
  - `dict` 当前明确属于“有意豁免，不纳入统一守卫”的专题边界，原因与重新纳入触发条件见 `docs/TINY_PLATFORM_API_ENDPOINT_GUARD_COVERAGE.md`，不再作为阶段 6 阻断；
  - 后续仅保留持续回归、覆盖证据维护与文档同步，不再将 `api_endpoint` 守卫或 requirement-aware 审计记为未闭合主线事项。
- **兼容层清退（2026-03-26）**：
  - 已立即删除：`MenuServiceImpl.mergeTreeMenus(...)`、`MenuServiceImpl.resolveCurrentUsername()`、`MenuEntryRepository.findGranted*ByUsername*`、`ResourceRepository.findGrantedResourcesByUsername*`。
  - 已完成 runtime 迁移并收口：资源管理控制面的按钮门控改为运行时 `ui_action` requirement 求值，运行时 API 判断改为 `api_endpoint` evaluator，资源树/按类型列表/父级选择已改读 `menu / ui_action / api_endpoint`。
  - 2026-03-27 继续收缩：`MenuServiceImpl` 的父子校验、循环引用检查与递归删除子菜单已优先改读 `MenuEntryRepository`（carrier 读链）；删除链 direct-delete carrier，并继续用 `existsPermissionReference` 判定“最后载体撤权”。详见 `docs/TINY_PLATFORM_RESOURCE_RETIREMENT_PLAN.md`。
  - 2026-03-27（追加）：`MenuServiceImpl` 删除链已去掉对 `resourceRepository` 的任何前置读取与伴随删除；运行时删除链不再依赖 `resource` 表。
  - 2026-03-27（追加）：`RoleServiceImpl.updateRoleResources` 已从 `addRolePermissionRelationByResourceId` 收缩为按 `required_permission_id` 直接写 `role_permission`；并将 `resource` 读取从实体加载收缩为最小字段投影（`id/permission/required_permission_id`）用于兼容输入与租户范围校验。
  - 2026-03-27（追加）：`TenantBootstrapServiceImpl` 在复制平台模板角色授权时，已从按 `resourceId` 回放授权收缩为按目标资源的 `required_permission_id` 写入 `role_permission`；缺失绑定时 fail-closed 抛错。
  - 2026-03-27（追加）：`ResourceServiceImpl.delete` 的子节点枚举已从 `resource` 子表读取收缩为 carrier 读链（`menu_entry` + `ui_action_entry`）；运行时删除链不再依赖 `resource` 表。
  - 2026-03-27（追加）：`ResourceServiceImpl.findByRoleId/findByUserId` 已从 `resourceId -> ResourceRepository.findAllById` 收缩为 `role_permission(permission_id)` -> `menu/ui_action/api_endpoint(required_permission_id)` 组装返回，保持原对外资源 DTO/列表语义。
  - 2026-03-27（追加）：`RoleServiceImpl.updateRoleResources` 已从 `resource` 兼容投影读取收缩为按输入 `resourceIds` 直接读取 carrier（`menu/ui_action/api_endpoint`）并提取 `required_permission_id` 去重写入 `role_permission`；缺失/越界 id 与缺失绑定仍 fail-closed。
  - 2026-03-27（追加）：`RoleServiceImpl.updateRoleResources` 已补事务边界并调整为“先校验后删写”，避免 fail-closed 异常导致“旧授权已删、新授权未写”中间态。
  - 2026-03-27（追加）：`TenantBootstrapServiceImpl` 模板资源实体复制主读已从 `resource` 快照切到 carrier template snapshot（`menu/ui_action/api_endpoint` union -> `Resource` 风格快照），平台模板与 configured tenant 回填两条链路统一改走 carrier 主读。
  - 2026-03-27（追加）：`TenantBootstrapServiceImpl` 模板复制已不再写 `resource` 壳；复制直接落 carrier 表，授权回放仅依赖 carrier `required_permission_id`，缺失即 fail-closed，不再保留 resource fallback。
  - 2026-03-27（追加）：bootstrap 切片的 `toPermissionIdMap` 已补冲突防护：同一 resourceId 对应多个不同 required_permission_id 时直接 fail-closed，避免静默覆盖。
  - 2026-03-27（追加）：共享 ID 解耦冲刺包已落地 carrier 主键自增与显式 locator 字段（历史数据已回填）；但**运行时主线不再执行基于 locator 的 `resource` 兼容删除**，相关能力仅允许作为历史数据治理/运维脚本的输入维度（如需）。
  - 2026-03-27（追加）：compatibility group 回填已改成显式 carrier 输入（`carrierType/carrierSourceId/tenantId/requiredPermissionId`）；回填写入 requirement 表时不再读取 `resource.id` 作为外键锚点。
  - 2026-03-27（追加）：新增 `128-carrier-id-autoincrement-safe-migration.yaml`，在迁移期临时摘除 requirement 外键后启用 `menu/ui_action/api_endpoint.id` 自增并重建外键；新建 carrier 默认可与 compatibility resource 使用不同 id。
  - 2026-03-27（追加）：角色授权写入主契约已切到 `permissionIds`；`resourceIds` alias 已在 `CARD-13D` 删除，当前运行时只接受 `permissionIds`。
  - 2026-03-27（追加）：已补 bootstrap 主读迁移等价性回归：`BUTTON / API` 字段复制、树结构 parentId 回填、平台模板回填链路均通过；`resource` 在 bootstrap 中不再承担任何运行时读写职责。
  - 2026-03-27（追加，后续于 2026-04 继续收口）：资源管理控制面主读已迁到 `menu/ui_action/api_endpoint` 读模型组装；其中 `ResourceServiceImpl.resources/findDetailById/findByType(find menu)/findByName/findByUrl/findByUri/existsBy*` 继续保留为 resource aggregate facade，`findByPermission/findDtosByPermission` 已在 `CARD-15A-3` 删除；`resource` 不再承担控制面主读来源，阶段 1 正式关闭。
  - 2026-03-27（追加）：`ResourceServiceImpl` / `MenuServiceImpl` 的正常 create/update/updateSort/delete 已下线 bridge `sync/delete` 双写，改为 service 内 direct-write / direct-delete carrier；legacy `ResourceCarrierProjectionSyncService` 已退出运行时主线，剩余 `replaceCompatibilityRequirement` 与 `existsPermissionReference` 已迁入 `CarrierPermissionReferenceSafetyService`（CARD-14B 重命名）。
  - 2026-03-27（追加）：共享 ID 前置条件已继续清零一层：`RoleRepository.findResourceIdsByRoleId/findGrantedRoleCarrierPairs*` 已改为直接从 carrier union 反查，不再借 `resource.required_permission_id` 做 role_permission -> resourceId 映射；`TenantBootstrapServiceImpl.assertPermissionBindingsReady` 也已改为 carrier template snapshot 校验。
  - 2026-04-10（口径同步）：`resource` 兼容表已由 Liquibase 131 物理删除，不再属于活动 schema；`resource.permission` 仅作为历史迁移名词与旧文档口径保留。当前仍需保留的是 `CarrierPermissionReferenceSafetyService` 这类显式安全语义承接点，而不是 `resource` 表本身。**shared-id 运行时依赖已清零，legacy projection bridge 已退出主线，compatibility resource 主动保存与运行时删除链路已全部退出主线**。

## 六、遗留彻底下线（已完成）

> 目标：运行态不再兼容旧权限模型（不再读 `user_role`、不再依赖 `user.tenant_id` 授权），只做向前演进。

### 已完成项

- **`code='ADMIN'` 数据迁移**：`091-cleanup-legacy-admin-code.yaml` — 将历史 `code='ADMIN'` 角色记录迁移到 `ROLE_ADMIN`，删除旧记录。Seed 数据 (`data.sql`) 只使用 `ROLE_ADMIN`。
- **三段式权限别名移除**：后端 Guard 仅保留四段式规范码。前端 `permission.ts` 清理 deprecated 常量。
- **`TenantManagementAccessGuard.canManage()` 移除**：仅保留细粒度方法（canRead/canCreate/canUpdate/canDelete）。
- **~~`ROLE_ADMIN` 超级管理员兜底~~**：✅ 11 个 AccessGuard 全部移除 ROLE_ADMIN 兜底，改为纯细粒度权限码。`data.sql` 将全部权限码授予 ROLE_ADMIN 角色。
- **~~平台语义双轨统一~~**：✅ 字典模块从 `PLATFORM_TENANT_ID=0` 迁移到 `tenant_id IS NULL`（`101-dict-platform-tenant-null.yaml`），与 role/resource 统一。
- **~~`UserRepository.findByIdAndTenantId` 退场~~**：✅ 接口方法已移除，`UserServiceImpl.findById` 统一走 `tenant_user` membership。
- **~~`TenantBootstrapServiceImpl.bootstrapFromDefaultTenant` 重命名~~**：✅ 重命名为 `bootstrapFromPlatformTemplate`。
- **~~`LegacyAuthConstants` 删除~~**：✅ 运行时零消费者，类已物理删除。`SCHEDULING_ADMIN_AUTHORITIES` 重命名为 `SCHEDULING_PRIVILEGED_PERMISSIONS`。
- **~~平台判定从 DB 查询收口到 `TenantContext.isPlatformScope()`~~**：✅ 平台主链已统一为显式 `PLATFORM` scope；`TenantContextFilter` 在请求入口设置 `activeScopeType`，`TenantManagementAccessGuard`、`IdempotentMetricsAccessGuard`、`MenuServiceImpl` 不再每次请求查库。后续 `11C/12B` 已进一步移除运行时 `PlatformTenantResolver` Bean。
- **~~`User.java` 死代码清除~~**：✅ 注释掉的 `role.getName()` getAuthorities 代码已删除。
- **遗留注释清理**：Java 代码中对 `LEGACY_REMOVAL_PLAN.md` 的引用已替换为具体迁移编号（如 043/044/045/047/101），不再指向计划文档。
- **回归验证**：658 个非集成测试全绿（0 failures / 0 errors）。

---

## 七、代码基线校准后的优先待办（2026-03）

> 历史阶段记录，不代表当前实现。下列 DataScope、ORG/DEPT active scope、RBAC3 灰度与生命周期路径白名单均不得恢复；当前态只读本文开头 PBAC 演进状态。  
> 口径说明：优先级按 P0/P1/P2，工作量按 XS/S/M/L 估算。

| 编号 | 优先级 | 任务 | 文件/范围 | 主要改动点 | 验证 |
|------|--------|------|-----------|-----------|------|
| C1 | P0 | 运行时接入 `role_hierarchy` 展开（已完成，2026-03-19） | `infrastructure/auth/role/service/EffectiveRoleResolutionService.java`、`RoleHierarchyRepository.java`、相关测试 | 已在运行态按 `child -> parent` 展开用户有效角色，并补齐 `parent -> child` 的反向主体解析；`role -> role_permission -> permission -> resource` 权限展开链路与角色继承一致 | 仅分配子角色时，父角色资源权限会进入 JWT `permissions`；按父角色查询用户时也能看到子角色赋权主体；层级环不会导致死循环 |
| C2 | P0 | 核心业务查询接入 `@DataScope`（已完成，2026-03-19） | `UserServiceImpl.java`、`ResourceServiceImpl.java`、`OrganizationUnitService.java`、`UserUnitService.java`、`SchedulingService.java`、`ExportTaskService.java`、`MenuServiceImpl.java`、`DictTypeServiceImpl.java`、`DictItemServiceImpl.java`、`datascope/framework/*`、相关测试 | 用户列表已补齐 `SELF/ORG(DEPT)/CUSTOM` 运行态覆盖测试；资源列表已补 `resource.created_by` 并按创建者可见性接入 `@DataScope`；菜单管理列表已按 `resource.created_by` 接入 `menu` 模块数据范围；组织列表/树/成员查询已接入 `org` 模块数据范围；调度列表已接入 `scheduling` 模块 owner 维度过滤；导出任务管理列表已接入 `export` 模块 owner 维度过滤；字典管理查询已接入 `dict` 模块数据范围并补齐 overlay 可见性回退 | 用户、资源、菜单、组织、调度、导出任务、字典这 7 类查询都会随数据范围变化返回不同结果；管理员默认环境不会因缺少规则而把控制面意外收窄 |
| C3 | P0 | 补齐 `ORG/DEPT` scope 赋权入口（已完成，2026-03-19） | `UserController.java`、`RoleController.java`、`RoleAssignmentSyncService.java`、`webapp/src/api/{user,role}.ts`、`views/{user,role}/*.vue` | 已支持在用户/角色分配接口与前端交互中提交 `scopeType/scopeId`，可创建、查询、覆盖 ORG/DEPT scope 的角色分配；部门 scope 下仍保留 RBAC3 基数约束校验 | `User/Role` 控制器单测、Service 单测、RBAC 集成测试和前端 API 测试均已通过。 |
| C3.1 | P1 | ORG/DEPT active scope 主线（成对解析 + 读路径扩面 + query-time + 控制面证据，2026-03-28） | `TenantContextFilter.java`、`DataScopeResolverService.java`、`UserServiceImpl.java`、`MenuServiceImpl.java`、`ResourceServiceImpl.java`、`DictTypeServiceImpl.java`、`DictItemServiceImpl.java`、`SchedulingService` / `ExportTaskService`、`ExportTaskRepository`、`webapp` HeaderBar + `activeScopeEvents.ts` + `user.vue` + `Menu.vue` + `resource.vue` + `dictType.vue` + `dictItem.vue` + `ExportTask.vue` + `Dag.vue` + `DagHistory.vue` | **成对解析**：JWT/Session 不混拼 type+id；JWT 显式 type 时 session 仅残留 id（无 type）须与 JWT 可比 id 一致，否则冲突 fail-closed；冲突/孤儿 **fail-closed**；Bearer 路径 `invalid_active_scope` 同步清理 `SecurityContext`。**业务消费**：`DataScopeResolverService` 按 `TenantContext` 取有效角色 + ORG/DEPT 几何；**Contract B（正式）**：ORG active scope 下 ORG 形规则锚活动组织，DEPT 形规则锚主部门（见类 Javadoc + 扩面指南）。**第一批**：user/org + 用户页重拉；**第二批**：DAG 列表、导出任务列表 scope 切换后重拉；**第三批**：`findReadableTasks` 已下推 **`tenant_id` + owner OR** 的 JPA `Specification`（无 `activeTenantId` 时空列表）；`listDags` 仍为库侧 `Specification`。**第四批**：菜单/资源控制面 — `findTopLevelDtos`/`findChildDtos`/`findResourceTreeDtos` 与分页 `resources` 共享 `created_by` 谓词 + `@DataScope`；`Menu.vue`/`resource.vue` scope 切换重拉。**第五批（dict）**：`dictType.vue`/`dictItem.vue` 在已选活动租户时 scope 切换重拉；无活动租户时不跟 scope。**运行历史（正式不接入 `@DataScope`）**：`getDagRuns` 租户+DAG 校验、不读 `DataScopeContext`；`DagHistory` 页内说明 + 不监听 scope；见扩面指南「运行历史契约」。 | 回归：`ExportTaskServiceTest`、`ExportTaskServiceReadableQueryIntegrationTest`、`SchedulingServiceTenantScopeTest`（含 `listDags_contract_b_*`、`getDagRuns_contract_*`）、`DataScopeResolverServiceTest`（含 `resolve_contract_b_*`、`resolve_menu_module_*`、`resolve_dict_module_*`（ORG+DEPT））、`UserServiceImplTest`、`MenuServiceImplTest`、`ResourceServiceImplTest`、`DictTypeServiceImplTest`、`DictItemServiceImplTest`、前端 `Menu.test.ts`、`resource.test.ts`、`dictType.test.ts`、`dictItem.test.ts`、`ExportTask.test.ts`、`DagHistory.test.ts`、`Dag.test.ts` 等。 |
| C4 | P0 | 租户生命周期状态机 + 冻结/解冻专用 API/UI（已完成，2026-03-19） | `application/controller/tenant/TenantController.java`、`TenantServiceImpl.java`、`TenantLifecycleGuard.java`、`core/oauth/tenant/TenantContextFilter.java`、`core/oauth/tenant/TenantLifecycleReadPolicy.java`、`webapp/src/views/tenant/*`、`webapp/src/api/tenant.ts` | 已将 `ACTIVE/FROZEN/DECOMMISSIONED` 从普通字段升级为受控状态流转；新增 freeze/unfreeze/decommission 专用端点、细粒度权限码与前端按钮；`TenantLifecycleReadPolicy` 已统一收口 `FROZEN/DECOMMISSIONED` 下的平台治理只读白名单子集 | 只允许合法状态流转；`FROZEN` 阻断登录、写操作和租户作用域非登录入口；`DECOMMISSIONED` 阻断租户作用域入口，平台作用域仅允许显式白名单内的租户/审计治理只读 |
| C5 | P1 | 租户治理事件接入统一审计（已完成，2026-03-19） | `TenantServiceImpl.java`、`AuthorizationAuditEventType.java`、`AuthorizationAuditService.java` | 已为租户创建、更新、删除、冻结、解冻补充审计事件类型与埋点，事件写入统一授权审计表 | 授权审计页可按租户查询到租户治理事件；actor、tenant、result、resourcePermission 等字段已保留 |
| C6 | P1 | 认证审计查询 API + 管理页面（已完成，2026-03-19） | `core/oauth/service/impl/AuthenticationAuditServiceImpl.java`、`UserAuthenticationAuditRepository.java`、`AuthenticationAuditController.java`、`webapp/src/api/audit.ts`、`views/audit/AuthenticationAudit.vue` | 已补齐认证审计分页查询 API、权限守卫、前端页面与静态路由入口；支持按租户、用户、用户名、事件类型、结果、时间范围检索；并已补 summary 聚合接口、CSV 导出、页面概览卡片与共享事件类型常量；普通用户仍保留 `/sys/users/current/login-history` 仅查本人登录历史 | 后端 Controller/Service/RBAC/AccessGuard 测试、前端 API/页面测试、`build-only` 均已通过；页面权限码为 `system:audit:authentication:view` / `system:audit:authentication:export` |
| C7 | P1 | 推进 RBAC3 `enforce` 灰度（已完成，2026-03-19） | `RoleConstraintServiceImpl.java`、`RoleConstraintRuleController.java`、相关配置与文档 | 基于现有 `tiny.platform.auth.rbac3.enforce` 与 `enforce-tenant-ids`，已补充可读的阻断消息、前端分配操作错误提示和运维说明，不再停留在“只会写日志、不会解释”的状态 | 指定租户开启后违例赋权被阻断且消息可直接定位到互斥/前置/基数问题；未开启租户保持 dry-run |
| C8 | P1 | 收口“default 租户即平台模板”的遗留语义（已完成，2026-03-19） | `TenantBootstrapServiceImpl.java`、`PlatformTenantResolver.java`、`role/resource` 模板相关代码、`data.sql` | Bootstrap 已统一以 `tenant_id IS NULL` 的平台模板为来源；若历史环境缺模板，仅在首次 bootstrap 时按配置的平台租户回填一次模板，之后统一从模板派生 | 新租户 bootstrap 不再直接克隆 `default` 租户，模板选择规则稳定一致 |
| C9 | P1 | 为新增控制面页面补资源/菜单/授权绑定（已完成，2026-03-19） | `data.sql`、`menu_data_insert.sql`、`menu_resource_data.sql`、`webapp/src/constants/permission.ts` | 已为组织、数据范围、授权审计、RBAC3 约束 4 个页面补齐菜单型资源、参考脚本与 `ROLE_ADMIN` 默认绑定；相关权限常量已在前端统一维护 | 新环境初始化后，这 4 个页面可通过菜单下发访问，不需人工补库 |
| C10 | P1 | 修资源检索与同步文档漂移（已完成，2026-03-19） | `ResourceServiceImpl.java`、`webapp/src/views/resource/resource.vue`、`webapp/src/api/resource.ts`、`docs/TINY_PLATFORM_AUTHORIZATION_MODEL.md`、`docs/TINY_PLATFORM_LEGACY_COMPATIBILITY_INVENTORY.md` | 资源查询过滤已修复；并已同步校准授权模型、遗留清单、后续改进文档中的过期“未实现/兼容回退”描述 | 资源管理页搜索条件恢复可用；文档不再把 `tenant_user`、`role_assignment`、`DataScope` 框架等已落地能力写成未实现 |

补充推进记录：`TenantServiceImpl.create()` 已于 2026-03-19 完成“租户创建闭环”，新租户创建后会在同一事务中完成平台模板 bootstrap、初始管理员用户创建、`tenant_user` membership 建立、**`ROLE_TENANT_ADMIN`** 赋权以及 `LOCAL/PASSWORD` 认证方法写入；前端租户创建表单已补齐管理员字段并完成定向测试。

补充推进记录：用户管理已于 2026-03-19 完成“用户与组织/部门归属闭环”，`UserForm` 已支持邮箱、手机号、组织/部门多选和主部门设置；`UserServiceImpl.createFromDto/updateFromDto` 已通过 `UserUnitService.replaceUserUnits(...)` 同步 `user_unit`，并补齐创建链路的邮箱/手机号持久化。补充当前态边界：`/sys/users` 仍是租户侧控制面（TENANT/ORG/DEPT），`PLATFORM` token 不应直接访问该列表；真正的平台级用户管理需后续单独建模，而不是继续扩张现有 `/sys/users` 契约。

补充推进记录：租户治理专题已于 2026-03-19 完成一轮专项收口，当前已统一租户治理错误模型（`BusinessException` / `NotFoundException` + `ErrorCode`）、结构化治理审计 detail 及其筛选维度、第一阶段配额执行（初始管理员/用户创建、头像上传、导出文件落盘），并补齐 `includeDeleted` 管理入口和列表内只读详情抽屉。

### 建议执行顺序

1. 第一批：`C2`、`C4`
2. 第二批：`C7`、`C9`、`C10`
3. 结构治理项：`C8`

### 与现有文档的关系

- `C1/C2/C3` 对应授权模型中的运行态收口缺口，优先级高于新增概念设计。
- `C1` 已于 2026-03-19 完成，当前运行态的 effective role / effective principal 解析已与 `role_hierarchy` 一致。
- `C2` 已于 2026-03-19 完成，当前用户、资源、菜单、组织、调度、导出任务、字典都已接入运行态数据范围过滤；资源/菜单列表通过 `resource.created_by` 建立 owner 维度，调度列表通过 `createdBy(userId/username)` 建立 owner key 过滤，导出任务列表通过 `export_task.user_id/username` 建立 owner key 过滤，字典管理查询通过 `dict_type/dict_item.created_by` 建立 owner 维度，并修复了隐藏 overlay 遮挡平台基线的问题。
- `C3` 已于 2026-03-19 完成“赋权入口 + 管理面查询/覆盖闭环”；运行时权限展开仍需继续依赖 `C1/C2` 收口。
- `C4/C5/C6` 对应 `docs/TINY_PLATFORM_MODULE_GAP_ANALYSIS.md` 中的租户治理与审计短板。
- `C6` 已于 2026-03-19 完成“认证审计查询 API + 管理页面”，并追加补齐审计 summary 聚合接口、授权/认证审计页面概览卡片、CSV 导出、共享事件类型常量，以及当前登录用户的服务端会话管理（活跃会话查询、下线其他会话、指定会话强制下线）；后续如需进一步演进，可聚焦图表仪表盘和告警/风控联动，而不是重复补查询基座。
- `C7` 已于 2026-03-19 完成 enforce 灰度收口；当前剩余重点转向更广泛的业务接入与模板层级治理。
- `C8` 已于 2026-03-19 完成 bootstrap 模板收口；当前新租户统一从 `tenant_id IS NULL` 平台模板派生，历史环境只在缺模板时做一次回填。
- `C9` 已于 2026-03-19 完成初始化资源树补齐；组织、数据范围、授权审计、RBAC3 约束页面已具备菜单下发入口，不再需要手工补库。
- `C10` 已于 2026-03-19 完成资源检索与高频文档校准；后续重点转向平台模板层级和更多业务接入。
- `C10` 用于校准当前文档漂移，避免后续人或 AI 继续依据过时状态做判断。

### 当前真实剩余 5 项（2026-03-19）

1. 平台模板治理：**正式契约 B**（见 `TINY_PLATFORM_TENANT_GOVERNANCE.md` §3.2）— **不开放**租户副本「一键重建 / 回退」API；替代手段为 `initialize`（仅平台模板缺失时回填）、`diff`（治理前证据 + 审计）、新租户单次 bootstrap、人工/脚本修复。**不自动跟随**平台模板；重复派生仍 **fail-closed**（`TenantBootstrapServiceImpl` + `TenantBootstrapServiceImplTest`）。构建与技术债登记见 `TINY_PLATFORM_BUILD_TECH_DEBT_LEDGER.md`。
2. `ORG/DEPT` scope 扩到更多运行态：赋权入口已完成，但更多业务查询和权限解析仍主要围绕租户级链路。
3. `@DataScope` 继续扩面：`user` / `resource` / `menu` / `org` / `scheduling` / `export` 已接入，更多核心业务模块仍未消费运行态数据范围。
4. 模块差距文档继续校准：已完成第三轮收口，`docs/TINY_PLATFORM_MODULE_GAP_ANALYSIS.md` 已降级为模块盘点附录，并移除了并行优先级批次表、精确完成度百分比、精确端点数和精确事件类型数；后续仍需继续回收低频陈旧结论。
5. 长期能力仍未启动：策略中心（PBAC/OPA）、岗位/职级管理、租户合并/拆分/归档等属于下一阶段，不在本轮收口范围。

---

## 八、第一批任务拆解（C1 / C2 / C4）

> 用于直接拆 issue / 子任务。若资源有限，建议按 `C1 -> C4 -> C2` 顺序推进。

### C1. 运行时接入 `role_hierarchy` 展开

**目标**

- 让运行态有效角色解析不再只依赖直接分配角色；
- 层级继承结果应进入 `role -> role_permission -> permission -> resource` 权限展开链路；
- 避免“约束校验知道层级，鉴权运行时不知道层级”的语义分裂。

**代码落点**

- `tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/role/service/EffectiveRoleResolutionService.java`
- `tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/role/repository/RoleHierarchyRepository.java`
- `tiny-oauth-server/src/main/java/com/tiny/platform/core/oauth/model/SecurityUser.java`
- `tiny-oauth-server/src/test/java/com/tiny/platform/infrastructure/auth/role/service/EffectiveRoleResolutionServiceTest.java`

**子任务**

1. 在 `EffectiveRoleResolutionService` 中新增“直接角色 ID -> 递归/迭代展开父角色 ID”的私有逻辑或独立 helper。
2. 保证展开后的角色 ID 去重、稳定排序，并避免环导致死循环。
3. `findEffectiveRolesForUserInTenant` 改为按“展开后的角色集合”加载带 resources 的角色。
4. 补单元测试：
   - 直接角色为空时仍返回空；
   - 存在单层继承时返回父子角色；
   - 存在多层继承时返回完整闭包；
   - 存在环时不会死循环且结果稳定。
5. 评估 `findEffectiveUserIdsForRoleInTenant` 是否也需要“按层级反查主体”语义；若暂不做，文档注明边界。

**验收标准**

- 只给用户分配子角色时，父角色展开得到的规范 `permission_code` 会出现在 JWT `permissions` 中；
- 现有 AccessGuard 无需改动即可识别继承来的权限；
- 不引入新的权限真相源，仍以 `role_permission -> permission` 为准；旧 `resource` 权限字符串字段仅作为兼容字段保留。

**建议验证**

- 先跑：`EffectiveRoleResolutionServiceTest`
- 再补：登录发 token / SecurityUser authorities 相关测试

### C4. 租户生命周期状态机 + 冻结/解冻专用 API/UI

**目标**

- 将 `lifecycleStatus` 从“普通可写字段”升级为“受控状态流转”；
- 补齐冻结/解冻的专用后端入口和前端操作；
- 明确 `ACTIVE/FROZEN/DECOMMISSIONED` 的系统行为边界。

**代码落点**

- `tiny-oauth-server/src/main/java/com/tiny/platform/application/controller/tenant/TenantController.java`
- `tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/tenant/service/TenantServiceImpl.java`
- `tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/tenant/guard/TenantLifecycleGuard.java`
- `tiny-oauth-server/src/test/java/com/tiny/platform/infrastructure/tenant/service/TenantServiceImplTest.java`
- `tiny-oauth-server/src/test/java/com/tiny/platform/application/controller/tenant/TenantControllerTest.java`
- `tiny-platform-ui/src/views/tenant/Tenant.vue`
- `tiny-platform-ui/src/views/tenant/TenantForm.vue`
- `tiny-platform-ui/src/api/tenant.ts`

**子任务**

1. 在 `TenantServiceImpl` 中抽出状态流转校验方法，定义允许的转换：
   - `ACTIVE -> FROZEN`
   - `FROZEN -> ACTIVE`
   - `ACTIVE/FROZEN -> DECOMMISSIONED`（如业务允许）
2. 禁止通过通用 `update` 直接随意写任意状态值。
3. 在 `TenantController` 新增专用端点：
   - `POST /sys/tenants/{id}/freeze`
   - `POST /sys/tenants/{id}/unfreeze`
   - 如需要，可补 `POST /sys/tenants/{id}/decommission`
4. 前端 `Tenant.vue` 增加状态列、冻结/解冻按钮、二次确认交互。
5. `TenantForm.vue` 不再承担冻结/解冻职责，只保留基础资料编辑。
6. 明确 `DECOMMISSIONED` 的运行时策略：
   - 至少在登录与写操作层面阻断；
   - 若当前轮不做全链路阻断，必须在文档里注明“暂时边界”。
7. 历史生命周期路径白名单方案已退役：当前租户 `FROZEN/DECOMMISSIONED` 由上下文边界阻断；平台治理目标租户由 PBAC 查询/对象策略、生命周期事实及审计决定，不使用 `TenantLifecycleReadPolicy` 或 authority 字符串例外。

**验收标准**

- 非法状态流转会被明确拒绝；
- 冻结后的租户登录失败，写请求失败；
- 租户作用域在 `FROZEN/DECOMMISSIONED` 下不会因为平台治理需求被意外放开；
- 平台作用域对目标租户访问必须通过当前 PBAC 查询/对象策略并记录审计；
- 前端列表能直观看到状态并执行冻结/解冻；
- 通用更新接口不再承担状态机职责。

**建议验证**

- 先跑：`TenantServiceImplTest`、`TenantControllerTest`、`TenantControllerRbacIntegrationTest`
- 如已有 real-link/E2E，回归冻结场景

### C2. 核心业务查询接入 `@DataScope`

**目标**

- 让已存在的数据范围框架从“管理面能力”变成“业务运行态能力”；
- 优先选 2 个高价值列表查询接入，证明模型闭环成立；
- 先做 READ 场景，不在第一轮扩散到全部写逻辑。

**代码落点**

- `tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/user/service/UserServiceImpl.java`
- `tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/resource/service/ResourceServiceImpl.java`
- `tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/datascope/framework/DataScopeAspect.java`
- `tiny-oauth-server/src/main/java/com/tiny/platform/infrastructure/auth/datascope/framework/DataScopeSpecification.java`
- 相关 repository / specification 组装处
- 新增测试：建议放在 `infrastructure/auth/datascope/` 或对应 service test 中

**子任务**

1. 选定首批接入对象：
   - 用户列表查询
   - 资源列表查询
2. 为对应 Service 查询方法标注 `@DataScope(module = "...", accessType = "READ")`。
3. 将 `DataScopeContext` 解析结果真正下推到 JPA 查询条件中：
   - unit 维度字段映射
   - owner/user 维度字段映射
4. 对没有组织归属或没有规则时的默认行为做显式约定，保持最小权限原则。
5. 补测试覆盖：
   - `SELF`
   - `ORG`
   - `DEPT`
   - `CUSTOM`
   - 无规则默认 `SELF`
6. 若某查询当前缺少必要字段映射，先在文档记录“不适用原因”，不要硬塞错误过滤。

**验收标准**

- 同一租户下不同数据范围角色看到的列表结果不同；
- 无规则用户不会获得全量可见；
- `@DataScope` 不是只触发切面，而是真正影响最终 SQL / 查询谓词结果。

**建议验证**

- 新增针对 `UserServiceImpl` / `ResourceServiceImpl` 的数据范围测试；
- 必要时补集成测试，验证 ThreadLocal 清理与多请求隔离。

**当前进展（2026-03-19）**

- `UserServiceImpl.users(...)` 已在运行态消费 `ResolvedDataScope`，并补齐 `SELF`、单位范围（覆盖 ORG/DEPT 类场景）、`CUSTOM` 的服务层测试。
- `ResourceServiceImpl.resources(...)` 已从失真的自定义 JPQL 切到真实 `Specification` 条件检索，并通过新增 `resource.created_by` 建立 owner 维度，按创建者可见性接入 `@DataScope(module = "resource")`。
- `MenuServiceImpl.menus(...) / list(...)` 已接入 `@DataScope(module = "menu")`：菜单管理列表会按 `resource.created_by` 收敛到可见创建者集合；运行时菜单树仍只按规范 `permission_code` / `required_permission_id` 授权，不受 owner 过滤影响。
- `OrganizationUnitService` / `UserUnitService` 已接入 `@DataScope(module = "org")`：组织列表按可见 unit 过滤，组织树会保留可见节点的祖先路径，成员查询会按可见 unit / user 收敛。
- `SchedulingService.listTaskTypes/listTasks/listDags` 已接入 `@DataScope(module = "scheduling")`：运行态会把可见用户集合归一化为 `userId + username` 两类 owner key，再过滤 `createdBy`。
- `ExportTaskService.findReadableTasks()` 已接入 `@DataScope(module = "export")`：在库侧以 `Specification` 约束 `tenant_id` 与可见 owner（`user_id` / `username` OR），按 `createdAt` 降序；不再租户内全表加载后内存收敛（第三批，2026-03-28）。
- `DictTypeServiceImpl/DictItemServiceImpl` 已接入 `@DataScope(module = "dict")`：字典管理查询会保留平台字典可见性，并按 `created_by` 过滤租户自定义/overlay；隐藏 overlay 不再遮掉平台基线值。
- `data.sql` 与 `083-seed-admin-data-scope.yaml` 已为默认租户 `ROLE_ADMIN` 回填 `user/resource/menu/org/scheduling/export/dict` 的 `READ=ALL` 规则，避免无规则时默认退回 `SELF`。
- 已新增迁移 `102-resource-created-by.yaml`，会为存量资源回填 `created_by`，避免升级后运行态数据范围失效。
- 已新增迁移 `103-dict-created-by-backfill.yaml`，会为存量租户字典回填 `created_by/updated_by`，避免升级后字典管理数据范围失效。

- **第143批补充**：链根12动作/10HTTP入口、独立摘要与正文、完整命令/CAS/持久回执、独立激活与授权停用、同事务配置投影及引用删除保护已验证；448项真实库、11项严格命令/链语义、40项前端、380/381真实启动与实际安全链通过。standard_cluster两节点各448项及链根读写/回执/激活双阶段双向撤权通过并清理。224动作目录仍有69映射缺口，链版本/图及派发/Worker继续实施，主集群未切换；见证据§143。

- **2026-10-18 迁移模块归位页面复验补充**：用户完成原账号 TOTP 后，IDEA DEBUG PID 31477 + npm dev 的认证审计和个人设置正常；本人 credential/profile/totp/security-status 与审计 list/summary 均 200，菜单条件读取 304。前述“登录后页面复验另记”已补齐，无业务数据补偿项。迁移 SQL 未重跑，新空库执行不在本轮验收范围。

- 2026-10-18 HTTP 准入二次收敛：6 个具名 Manager → 2 个（另有 Catalog 实现），32 个 HTTP Metadata → 30 个。原始凭据共享校验、工作流逐绑定显式作用域和 Workforce 声明已接线；110 项定向测试、79 模块构建、DDD/退休类门禁通过。IDEA 自动重启操作未生效，运行验收待续；没有授权数据变更。逐组保留依据及仍存在的 TenantBusiness/PlatformRoleApproval 子领域聚合见授权模型同日“二次收敛”记录。

- 2026-10-18 23:08 二次收敛运行补验完成：IDEA DEBUG PID33577 + localhost:5173，platform_admin 个人设置/用户治理/角色列表实际读取200，空头像204，匿名角色接口401；旧编译类守卫通过。无业务测试数据变更。前述“运行验收待续”已由本条本地读取证据补齐，不扩大为全业务闭环声明。

- 2026-10-18 子领域绑定拆分：TenantBusiness/PlatformRoleApproval 两个混合解析器退休，平台用户、角色审批、租户治理、租户用户、工作流独立贡献到统一目录，未新增 Manager；113项定向测试及79模块构建通过，DDD/退休类门禁通过。IDEA自动重启受工具限制，当前真实页面及跨作用域拒绝复验未完成；无数据库业务写入或待恢复数据。详见授权模型同日记录。

- 2026-10-18 23:32 子领域拆分运行补验：原IDEA DEBUG23:26:57启动，npm dev平台用户/租户目录/审批列表/授权审计读取正常。浏览器直接访问租户API被客户端拦截，真实跨域403未计通过；安全过滤链拒绝测试已通过。修复BasicLayout失败状态持续转圈，15项前端定向测试通过。无业务测试数据写入。

- 2026-10-18 23:40 真实验收补齐：platform_admin平台查询200/租户用户接口403；default/admin租户查询200/平台用户及审批接口403。浏览器Document导航错误已定位为inspector拦截，同源真实API请求及后端日志交叉确认拒绝。原IDEA实际停止后页面显示失败与重试，启动PID38704后点击原页重试→旧Session401→正常登录/TOTP→租户页面恢复。未变更业务授权或创建测试数据，无补偿项；详细trace及截图见授权模型同日记录。

### 2026-10-28 并发角色读取死锁收口

- 已修复平台/租户来源fence的覆盖索引角色锁缺口：角色锚点读取非索引字段，在锁权限来源范围前锁住角色主键记录；保留原作用域范围、最终PDP及所有时效校验。
- 真实tiny_web平台/租户只读双连接回归修复前2项失败、修复后通过；与已有授权安全回归合计10项通过。未执行并发HTTP写入或修改授权。
- 原dev DEBUG重启后角色列表、1040导航回读均200；934绑定、869证明、43角色分配、版本14保持。证据见 `docs/acceptance/ui-action-edit-20261028/README.md` 的后续死锁修复节。

## 2026-10-31 验收增量

角色授予上限真实子集/越界/混合回滚/变更/撤销、后台资源验证的真实生成与配置恢复及专用资产清理已完成，详见[收尾验收](../../../acceptance/grant-and-generation-closure-20261031/README.md)。未新增正式管理员/审批人授权；不把演示生成成功外推为所有异步业务实测。自然角色分配到期未制造短期来源，仍仅有回归证据。


### 2026-10-31 执行契约注册收敛验收

已移除CodeOwnedMetadataCatalog全量兜底，十个业务纯API模块唯一贡献，运行/迁移/离线工具同源严格聚合。80个重复Spring注册方法及空Workflow配置删除；411条动作/资源/执行点/类型与原运行集合一致。最终75项定向测试通过，原IDEA dev真实启动、API详情/展示投影及页面只读验收通过，epoch15与既有授权不变。详见 `docs/acceptance/operation-contract-ownership-20261031/README.md`；必要Metadata/对象PEP保留，未扩权或修改账号。

### 2026-10-31 Metadata 客户配置数据化
79个Metadata仅保留执行契约与事实类型，运行时411动作/520执行点及4组24条基线规则改读数据库；485真实SpringLiquibase通过。管理员1481提案、审批人3289独立审批完成临时关闭版本16及恢复版本17，头像403→204，PENDING0，账号/授权/配置语义指纹恢复一致；118项后端与90项前端定向测试通过。原DEBUG恢复后四页签/API列表200，旧基线409保留草稿，管理员批准403、审批人提交403，均未新增提案，最终版本17/PENDING0。见 `docs/acceptance/metadata-data-configuration-20261031/README.md`。

### 2026-10-31 Metadata 独立类完整退休

接续配置数据化阶段，实际删除79个application.pbac Metadata及认证协议/编号审计两个独立Metadata，共81类；没有创建同名Contract替身。10个现有业务Provider唯一提供实现点/类型，数据库仍唯一决定客户授权映射。构建清理旧class与内部类，退休门禁及逐点等价通过。最终201项测试及package通过，72个项目JAR旧类残留0；原DEBUG27014启动、四页签/列表/详情200、头像204，版本17/PENDING0，八项账号/授权/配置指纹不变。交叉复核发现的Present辅助字段、初始化顺序及查询schema错选已修复并补测试。证据见 `docs/acceptance/metadata-retirement-20261031/README.md`。

### 2026-11-01 角色授权基础设施六项收敛

清理空装配和无调用认证辅助类；审批执行/审计9处错误执行目录改为读取当前注册表；角色/用户两视角共用对象授权、最终关系写入及关系查询；6装配类收敛1个并复用普通决策审计，保留独立变更证据。78项定向测试通过，原DEBUG32034启动、角色/审批列表与详情200，版本17/PENDING0，账号与授权指纹不变。本轮真实验收只读，未重新授权或执行账号写入。记录 `docs/acceptance/role-authorization-consolidation-20261031/README.md`。

## 2026-11-01：授权执行入口与结构化配置收敛

代码与定向回归通过：HTTP与对象检查分阶段，标准Spring对象适配器复用同一最终PEP；菜单、载体、租户关系三个实际事务接入公共可信端口。策略发布增加结构化规则和条件表单，保留高级文档、草稿和验证后手动提交。后端68项、前端35项及应用tsconfig类型检查通过。

实际前端及最终原IDEA dev DEBUG PID74475重启后只读检查通过（七个接口200），新对象适配器已加载，版本17、待发布0，本次前后八组数据指纹不变。本轮未新增真实授权写入，负向授权与提交过期由定向回归证明。范围与证据见[验收记录](../../../acceptance/authorization-entry-simplification-20261101/README.md)，接入说明见[授权执行入口](../../../TINY_PLATFORM_AUTHORIZATION_EXECUTION_ENTRY.md)。

## 2026-11-01：平台／租户创建空角色

已移除RoleInitialNavigation及创建时四节点自动导航授权；新角色仅有定义，后续走既有显式展示与业务授权。存量角色及授权不变，不新增模板能力。规则源与cursor产物已同步。后端47项、前端24项、类型检查及规则校验通过；原IDEA dev DEBUG PID95594下平台4189、租户4188均实际页面创建201，导航修订0、选择与业务权限为空、成员关系0；显式授权抽屉可读，正常删除204，五类残留0。12组存量指纹一致，版本17、PENDING0。见[验收记录](../../../acceptance/empty-role-creation-20261101/README.md)。

## 2026-11-01：个人中心与个人设置导航投影一致性

已修复菜单依赖投影只读取角色来源、遗漏已配置SELF_SERVICE基线的问题。保留显式导航父链、最终对象授权、DENY／平台约束，不增加前端豁免或实际授权。后端48项、前端路由22项通过；原IDEA dev DEBUG PID383下平台1481、租户1均实际打开两个页面，三项自服务读取各200。12组数据指纹不变。见[验收记录](../../../acceptance/profile-navigation-baseline-20261101/README.md)。

## 2026-11-01：个人设置TOTP状态展示一致性

修复等价主体快照刷新清空TOTP状态且不重读、读取失败误显示未绑定的问题。采用稳定身份上下文键、请求序号及未知状态，保留绑定／撤销协议。前端15项与应用类型检查通过，真实租户ACTIVE显示已开启／解绑，平台已停用状态仍显示绑定入口，12组指纹一致；未修改账号、认证因子或权限。见[验收记录](../../../acceptance/totp-status-presentation-20261101/README.md)。

## 2026-11-01：TOTP解绑近期密码提示

修复RECENT_PASSWORD_REQUIRED共用绑定文案及解绑缺少上下文错误展示。保留凭据协议、确认内容及手动提交，不重放或实际解绑。后端6项、前端10项与应用类型检查通过；实际确认框只读检查通过，12组指纹一致。公共服务端新消息未取得热替换回执，浏览器按错误码兼容旧消息；不将组件模拟428称为实际解绑验收。见[记录](../../../acceptance/totp-revoke-password-message-20261101/README.md)。


### 2026-11-01 TOTP 生命周期附加验证收敛

绑定、激活、换绑、解绑固定近期 PASSWORD/TOTP 门禁及专用异常退出，统一显式资源安全配置和全局通用挑战组件；登录 MFA 配置和必要凭据协议保留。自动化与真实只读页面证据见 `docs/acceptance/totp-configured-lifecycle-20261101/README.md`。未提交个人账号因子变更，真实写入闭环未标通过；未扩大授权、未修改账号或测试配置。


### 2026-11-01 本人登录历史账号基线收口

本人登录历史改用正式 SELF_SERVICE 数据配置，不复活过期角色4075/4080；限定当前作用域和当前主体的LOGIN记录，保留账号/资格/原始凭据围栏、显式拒绝、分页预算和审计。486前向迁移增加两条基线规则、推进基线修订及摘要并保存不可变回执。证据见 `docs/acceptance/self-login-history-baseline-20261101/README.md`，以该记录的实际启动和页面结果为准。


### 2026-11-01 租户本人登录历史真实验收补齐

default/admin主体1、租户1已完成真实登录MFA、页面读取与翻页；4页335条记录逐一核对全部属于当前租户本人。历史角色分配4197仍到期，有效角色继承链历史读取绑定0，接口仍200。指定他人/其他租户参数400、匿名401，12项不变量摘要全部一致；未修改账号或授权。证据见 `docs/acceptance/tenant-self-login-history-20261101/README.md`。


租户真实验收另修复Profile登录历史翻页总回首页：仅实际改变pageSize时重置current。8项前端测试、类型检查、构建及真实第2页/50条每页验收通过；不改变账号或授权。


### 2026-11-02 个人中心/个人设置本人能力复核

正式账号基线覆盖头像、资料、凭据状态、TOTP及本人登录历史；本人改密缺少正式来源，用户明确要求仅记录，不新增授权。修复平台NULL租户会话被遗漏以及会话迟到响应/失败展示，保留本人和精确作用域隔离。37项后端、25项前端及双作用域真实读取/页面验收通过；未修改账号或授权，写操作未对个人账号执行。证据见 `docs/acceptance/self-functions-review-20261102/README.md`。
