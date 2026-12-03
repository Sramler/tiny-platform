> 历史归档（2026-11-02）：正文保留归档前记录，只有相对链接按位置修正。不是当前实现、待办或可直接执行的运维指令；按需读取。当前入口：[授权文档地图](../../../TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md)。

# Tiny Platform 授权模型与重构方案

> 文档治理状态：实现基线与阶段迁移记录；适用分支：`sb4`；校准日期：2026-09-20。
> 本文维护存量实现和旧阶段决策；§4/§5 的旧目标不得作为 PBAC 能力上限。新增设计以 PBAC 目标为准，实际完成度须关联任务清单与证据。
> 统一入口：[权限文档地图](../../../TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md)；最终演进目标：[PBAC 目标设计](../../../TINY_PLATFORM_PBAC_TARGET_DESIGN.md)。

> 状态：授权模型与边界基线文档  
> 适用范围：`auth / oauth / security / tenant / menu / resource / role / user / scheduling / dict`  
> 配套规则：`.agent/src/rules/91-tiny-platform-auth.rules.md`、`.agent/src/rules/92-tiny-platform-permission.rules.md`、`.agent/src/rules/93-tiny-platform-authorization-model.rules.md`

---

## 2026-10-31 增量：独立授予上限

角色授权管理为独立授予权来源显式配置广泛或按业务动作/资源类型限定的条件上限；上限与来源激活回执不可变关联，最终治理命令要求同一来源同时允许本次命令并覆盖拟授条件。业务使用权不推导授予权，纯撤销仍独立裁决。新来源无隐式ALL；历史广泛来源经484前向迁移显式保留，不激活旧来源。实现与真实验收边界见[授予上限验收记录](../../../acceptance/grant-authority-limits-20261031/README.md)。

### 后台资源验证与实际授予收尾

后台生成、导出及委托的附加验证复用资源安全配置和原始独立回执，不再由resolver固定要求TOTP或无配置缩短期限；持久委托保存原回执，各阶段重验当前配置、原材料、来源和期限，保留用户/工作负载双PDP、输入及物理执行围栏。专用受限主体的真实授予、混合批次回滚和演示后台生成证据及清理见[收尾记录](../../../acceptance/grant-and-generation-closure-20261031/README.md)。该记录明确区别其他业务未实测及自然角色到期边界。

## 1. 目的

本文件用于回答四件事：

1. 当前 tiny-platform 的授权模型和运行时边界到底是什么；
2. 存量 `RBAC3 + Scope + Data Scope` 如何作为 PBAC 迁移输入；
3. 哪些约束属于必须长期保持的模型约束，不能在模块实现里被破坏；
4. 存量与 PBAC 目标的差距及迁移边界；最终契约引用 PBAC 目标设计。

本文件是“存量授权实现基线与阶段迁移记录”，与其它文档的职责关系如下：

- `TINY_PLATFORM_PERMISSION_IDENTIFIER_SPEC.md`：只定义权限码命名与迁移规范；
- 本文件：记录存量角色、授权关系、作用域、数据权限和会话上下文基线；
- `TINY_PLATFORM_AUTHORIZATION_LAYERED_MODEL.md`：给出功能权限层、载体层、数据权限层的分层总图与当前过渡口径；
- `TINY_PLATFORM_SESSION_BEARER_AUTH_MATRIX.md`：定义 Session / Bearer 认证来源、active scope 成对解析与冲突处理矩阵；
- `TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md`：维护当前完成度、优先级和真实剩余项；
- `TINY_PLATFORM_MODULE_GAP_ANALYSIS.md`：保留模块视角盘点，不再作为并行状态真相源；
- `TINY_PLATFORM_AUTHORIZATION_NEXT_PHASE_AND_IMPROVEMENTS.md`：维护中长期路线图与后续改进方向；
- `TINY_PLATFORM_LEGACY_COMPATIBILITY_INVENTORY.md`：维护遗留兼容与收口台账。
- `TINY_PLATFORM_TENANT_GOVERNANCE.md`：维护租户生命周期、治理动作、平台模板与治理审计的专题约束；
- `TINY_PLATFORM_TENANT_NAMING_GUIDELINES.md`：维护 `activeTenantId/recordTenantId/executionTenantId/createdTenantId` 的命名拆分契约；
- `TINY_PLATFORM_RBAC3_ENFORCE_ROLLOUT_SOP.md`：维护 RBAC3 从 dry-run 到 enforce 的灰度、观测与回滚操作手册。
- `TINY_PLATFORM_DATASCOPE_EXPANSION_GUIDE.md`：维护 `@DataScope` 扩面准入条件、接入步骤、禁止事项与验证清单。

如需理解历史阶段，请阅读（新增实现先读 PBAC 目标设计）：

- [TINY_PLATFORM_AUTHORIZATION_PHASE1_TECHNICAL_DESIGN.md](./TINY_PLATFORM_AUTHORIZATION_PHASE1_TECHNICAL_DESIGN.md)：第一阶段主交付的字段级技术设计、迁移顺序和运行时改造范围。
- [TINY_PLATFORM_AUTHORIZATION_LAYERED_MODEL.md](./TINY_PLATFORM_AUTHORIZATION_LAYERED_MODEL.md)：当前推荐的功能权限 + 数据权限分层总图，以及 `resource.required_permission_id` 过渡方案。

当前“做到了哪一步、下一步先做什么”的判断，应以 [TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md](./TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md) 为准；本文件不再独立维护逐项执行口径。

> **（CARD-14E）** 涉及认证读链、`scope_key`、历史上「`PLATFORM`/`TENANT` 与 `GLOBAL` 的合并读序」、`default` / `platformTenantCode` 是否表达平台语义：若下文某节未逐句标注「历史/桥接期」，**当前运行态**以 [TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md](./TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md)、[TINY_PLATFORM_TESTING_PLAYBOOK.md](../../../TINY_PLATFORM_TESTING_PLAYBOOK.md) §1.7、[TINY_PLATFORM_TENANT_GOVERNANCE.md](../../../TINY_PLATFORM_TENANT_GOVERNANCE.md) §3.1 为准（**CARD-13A** 起只读**单** active `scope_key`；平台主语义 **`PLATFORM` scope**；active 工具链不隐式 `default`，见 **CARD-13E**）。

---

## 2. 为什么现在补文档和 `.agent` 规则是合理的

合理，而且应当先做。

原因：

1. 当前仓库已经开始做权限治理，但治理点分散在调度、菜单、租户、用户管理等模块，尚未形成统一授权模型。
2. 现有规范主要覆盖“权限码怎么命名”，没有回答“角色如何分配”“Scope 如何表达”“Data Scope 如何计算”。
3. 如果没有统一文档和 `.agent` 规则，后续人和 AI 很容易在不同模块里继续发明各自的授权结构，形成第二轮历史包袱。
4. 当前系统已经进入“控制面 RBAC 收口期”，此时补模型文档成本最低，收益最高。

结论：

- 先补文档和 `.agent` 规则是合理且必要的；
- 但不应直接跳到“大表重构 + 全量替换”，而应先把目标模型、边界和分阶段策略写清楚。

---

## 3. 当前实现基线

### 3.1 当前已经存在的核心能力

当前 tiny-platform 已具备以下授权基础：

1. **租户隔离基础**
   - 运行时已有 `TenantContext`，请求处理按当前租户执行。
   - 多数核心表已经补 `tenant_id`，并持续收口租户隔离。

2. **用户、角色、能力、载体四层模型**
   - **当前核心关系（运行态）**：`user -> tenant_user -> role_assignment -> role -> role_permission -> permission`；
   - 载体层当前已完成 split：活动 schema / 运行时以 `menu / ui_action / api_endpoint` 与 `*_permission_requirement` 为准；`resource` 兼容总表已通过 Liquibase 131 物理删除；
   - carrier 表的 `required_permission_id` 负责显式绑定 `permission`；
   - `resource.permission` 仅保留为历史迁移期口径与旧文档字段来源，不再构成当前数据库字段或运行时 join 事实；
   - requirement 层已落地：`menu_permission_requirement / ui_action_permission_requirement / api_endpoint_permission_requirement` 已建表，当前菜单运行时已消费 requirement；
   - **不再使用** `role_resource` 表（Liquibase 117 已删除）。

3. **权限码规范化**
   - 运行态已统一到 `role_permission -> permission` 与规范权限码；`resource.permission` 仅为历史迁移术语；
   - 已开始清理历史 `menu:view`、`user:update`、`scheduling:read` 等旧值。

4. **控制面 RBAC 收口**
   - 调度、租户管理、菜单管理、用户管理等模块已开始通过 `@PreAuthorize + AccessGuard` 做后端硬约束；
   - 前端页面已逐步按 authority 隐藏/禁用操作。

5. **平台入口与租户入口分离**
   - 部分平台级控制面能力已从普通租户入口中隔离出来；
   - 新租户 bootstrap 也开始避开平台专用资源。

### 3.2 当前实现的真实结构

当前已经不再是 `user_role -> role -> role_resource` 的旧模型，而是：

- **membership + role_assignment 主链已落地**
- **权限主数据以 `permission` 为表级真相源；角色绑定以 `role_permission` 为关系真相源**
- **carrier split 已落地到当前态**：`menu / ui_action / api_endpoint` 表、`required_permission_id` 显式绑定、`*_permission_requirement` 与管理面主要读链已就绪；`resource` 兼容表已退场，但 `/sys/resources` 与 `Resource` 兼容聚合 facade 仍在运行态承接控制面
- **requirement 层已落地最小语义**：三张 `*_permission_requirement` 表 + compatibility group 回填 + `AND/OR/negated` evaluator；当前菜单运行时已消费 requirement
- **RBAC3 / 组织部门 / 数据范围 / 审计基座已进入运行态**

**主授权关系（permission 重构收口后）**：角色到可授权能力的关系以 **`role_permission → permission`** 为关系表真相源；菜单/接口/按钮等载体通过 **`menu / ui_action / api_endpoint.required_permission_id`** 与 `*_permission_requirement` 进行显式绑定。`resource.required_permission_id` / `resource.permission` 仅应视为历史迁移阶段名词，不再代表当前数据库表结构；但 `/sys/resources` compatibility facade 当前仍复用这些字段名做 carrier 聚合与控制面 DTO 语义。遗留表 **`role_resource` 已由 Liquibase 117 删除**、兼容总表 **`resource` 已由 Liquibase 131 删除**；迁移与验证见 [PERMISSION_REFACTOR_LIQUIBASE_117_RUNBOOK.md](../../../PERMISSION_REFACTOR_LIQUIBASE_117_RUNBOOK.md) 与 [TINY_PLATFORM_RESOURCE_RETIREMENT_PLAN.md](../../../TINY_PLATFORM_RESOURCE_RETIREMENT_PLAN.md)。

历史叙述（表仍存在时的结构示意）：

```text
user
  -> tenant_user
  -> role_assignment(scope_type/scope_id)
  -> role_hierarchy(optional expansion)
  -> role
  -> role_resource   -- 已废止：由 role_permission 替代，117 后表删除
  -> legacy resource permission string
```

其中，用户列表与资源列表已开始叠加 `role_data_scope` 的模块级解析结果。

当前 `SecurityUser` / JWT / Session 的授权契约是（09C3/09C4 后）：

- 新签发 `authorities` 以 permission/factor/scope 为主，不再把 `role.code` 作为**新签发 token**的主链 authority 输出
- `roleCodes` 作为显式字段保留，仅供少量合法角色码消费者（如 workflow bridge）
- （更新：CARD-15B 已完成）`SecurityUser.buildAuthorities(...)` 已不再在 Session carrier 中保留 `role.code` authorities；`JwtTokenCustomizer.resolveRoleCodes(...)` 也只接受显式 `roleCodes`
- 不再把 `role.name` 放入 authority / JWT / Session
- claims 已包含 `permissions`、`roleCodes`、`activeTenantId`、`activeScopeType`、`permissionsVersion`、`tokenSecurityVersion`、`tokenNotBefore`
- `permissionsVersion` 只表达授权快照漂移；`tokenSecurityVersion` / `tokenNotBefore` 独立表达用户禁用、删除、密码/TOTP 安全状态变化后的强制失效

**User 控制面与 M4（Bearer + Session 一致）的读/写分口径**：矩阵 **M4** 描述的是过滤器层对「Bearer 与 Session 成对一致」的放行；**同一矩阵行不等价于** `GET /sys/users/current`（只读）与 `POST /sys/users/current/active-scope`（会话 active scope 写）的**同一套**产品语义。**读**仅返回当前快照；**写**以 **HttpSession** 为权威落点，Bearer 写成功后须按响应 `tokenRefreshRequired` / `newActiveScope*` 处理 token 刷新，避免写后显式 JWT claims 与 Session 漂移触发 **M5**。正式契约见 [TINY_PLATFORM_SESSION_BEARER_AUTH_MATRIX.md](../../../TINY_PLATFORM_SESSION_BEARER_AUTH_MATRIX.md) §8。

这意味着当前模型已经进入“作用域授权 + 数据范围逐步接入”的阶段，而不只是控制面功能访问。

### 3.3 当前已做 / 未做 / 待改进

#### 已做

| 项 | 当前状态 |
| --- | --- |
| 租户上下文 | 已有 `TenantContext` |
| 用户、角色、资源 | 已有基础模型 |
| `tenant_user` | 已实现并作为租户 membership 真相源 |
| `organization_unit` / `user_unit` | 已实现 |
| `role_assignment` | 已实现并作为运行态授权主来源 |
| `role_hierarchy` / `role_mutex` / `role_prerequisite` / `role_cardinality` | 已实现，含控制面与 enforce/dry-run |
| `role_data_scope` / `role_data_scope_item` | 已实现 |
| 角色-权限关系 | 已有 `role_permission`；主授权关系为 `role_permission → permission`（`permission_code` 与历史 `resource` 权限字符串命名口径对齐）；运行态权限由 `role_permission → permission` 计算 |
| 权限码规范 | 已有专门规范文档与迁移收口 |
| 控制面 RBAC | 菜单、资源、用户、角色、租户、组织、数据范围、审计、RBAC3 页面均已接入 Guard |
| 平台入口隔离 | 已用 `TenantContext.isPlatformScope()` 收口大部分平台控制面 |
| 按模块的数据权限过滤框架 | 已实现，`user` / `resource` / `menu` / `org` / `scheduling` / `export` / `dict` 已接入运行态；资源控制面 **树/top/child** 读与分页读一致在库侧按 `created_by` 收缩；**dict** 租户控制面列表按 `created_by` 用户名与可见用户集收缩，平台字典行只读展示。**正式边界**：调度 `SchedulingService.getDagRuns`（DAG 运行历史）**不**挂 `@DataScope`，为租户内运维/排障视图，见 `TINY_PLATFORM_DATASCOPE_EXPANSION_GUIDE.md`「运行历史契约」。 |

#### 未做

| 项 | 当前状态 |
| --- | --- |
| 平台模板层级（`role_level` / `resource_level`） | 已实现字段、平台 scope 读写切换和显式模板初始化入口；剩余缺口是只读治理与租户副本派生生命周期 |
| 平台模板只读 + 租户副本派生策略 | 未完全落地 |
| ORG/DEPT scope 的更广泛业务消费 | 未完全落地 |
| 更多业务模块接入 `@DataScope` | 已扩到 `user/resource/menu/org/scheduling/export/dict`，但仍未覆盖全部核心业务 |

#### 需要继续改进

| 项 | 改进方向 |
| --- | --- |
| 平台模板与历史租户回填 | **当前态**：新租户与 carrier 派生以 `tenant_id IS NULL` 平台模板为主链；仅历史缺模板环境可按**显式**配置的 `platform-tenant-code` 做一次回填（CARD-13C），不再把 `default` 当作隐式入口；real-link 须显式 `E2E_PLATFORM_TENANT_CODE`（CARD-13E） |
| JWT / Session 最小契约 | 长期逐步缩到 `permissions` 为主，减少对 `role.code` 的兼容依赖 |
| 数据范围接入面 | 在 `user` / `resource` / `menu` / `org` / `scheduling` / `export` 基础上继续扩展到更多核心业务查询 |
| 组织/部门 scope | 在更多运行态授权与查询场景真正消费 `scope_type/scope_id` |
| authority 组成 | 长期应减少对 `role.code` 这种兼容 authority 的依赖 |
| 菜单/资源/权限初始化 | 继续消除历史命名漂移，并保持文档/seed/前端常量一致 |

---

## 4. 存量模型：`RBAC3 + Scope + Data Scope`（非最终目标）

### 4.1 最终目标为 PBAC，现状用于迁移评估

PBAC 统一管理和执行策略，RBAC3 提供角色与约束基础，ABAC 表达主体、对象、动作和环境条件。完整目标见 [PBAC 目标设计](../../../TINY_PLATFORM_PBAC_TARGET_DESIGN.md)。不能因现有表或 Guard 的能力有限而收窄目标。

保留 membership、role_assignment、租户隔离、载体分离和独立安全失效机制；重构分离聚合造成的授权关联丢失、隐式 SELF、分散硬编码判断及无界旧缓存。以下组件列表用于存量迁移定位，不要求 PBAC 沿用同样物理模型。

审批申请迁移切片已增加统一 PBAC 应用执行与队列 SQL 策略过滤：`PlatformRoleApprovalMetadata` 定义动作和类型化属性，拥有事务内 PEP 保护当前授权事实，查询在分页/count 前执行同一策略谓词。实现与历史全队列授权的区别、验证边界见 [实施证据第十六批](./TINY_PLATFORM_PBAC_IMPLEMENTATION_EVIDENCE.md)；这不代表其余存量入口已切换，完整状态只维护在 [任务清单](./TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md)。

### 4.2 存量阶段组件

以下为旧阶段规划清单，不能据此判定当前完成度：

1. **主体**
   - 初期：`USER`
   - 后续可扩展：`POST`、`GROUP`

2. **角色**
   - 平台角色、租户角色、组织角色、部门角色
   - 角色模板和角色授权关系要分离

3. **授权关系**
   - 统一使用 `role_assignment`
   - 至少包含：
     - `principal_type`
     - `principal_id`
     - `role_id`
     - `tenant_id`
     - `scope_type`
     - `scope_id`
     - `start_time`
     - `end_time`
     - `status`

4. **角色治理**
   - `role_hierarchy`
   - `role_mutex`
   - `role_prerequisite`
   - `role_cardinality`

5. **数据权限**
   - `role_data_scope`
   - `role_data_scope_item`
   - 按模块分别计算，不搞一条万能规则

6. **组织与部门**
   - `organization_unit`
   - `user_unit`

### 4.3 关于 `permission` 表的取舍

当前仓库实现已经引入并落地独立 `permission` 与 `role_permission`：

说明：

1. `permission.permission_code` 的命名口径直接复用历史 `resource` 权限字符串字段（由旧字段抽取并同步初始化）。
2. 运行态权限的主判定链路为：`role_permission → permission`，并以 `permission_code` 作为 authority 的能力标识。
3. `resource` 表已删除；旧字段仅用于理解历史迁移，不得恢复为运行态授权链。

结论：本项目当前阶段应以 `permission / role_permission` 作为运行态权限主链路表述口径。

---

## 5. 存量阶段决策（按当前专题与 PBAC 目标校正）

### 5.1 一人多租户：目标改为 membership 模型

已确定：

- tiny-platform 的目标态采用“平台账号 + 租户成员关系”模型；
- 用户可加入多个租户，并在不同租户下拥有不同授权关系；
- 后续授权模型以 `tenant_user`（或 `user_tenant`）为租户成员载体。

同时明确迁移策略：

1. **不能一步删除 `user.tenant_id`**
   - 当前代码和数据仍广泛依赖 `user.tenant_id`；
   - 需要先新增 `tenant_user`、回填历史数据，并进入一段双写/兼容期。
2. **逐步迁移读路径**
   - 登录、用户查询、角色加载、菜单下发、审计逐步改读 `tenant_user`；
3. **最后再废弃 `user.tenant_id`**
   - 只有当运行态和迁移脚本都不再依赖 `user.tenant_id` 时，才允许下线。

结论：

- `tenant_user` 是已定方向；
- `user.tenant_id` 是过渡兼容字段，而不是长期真相源。

### 5.2 PLATFORM 作用域是一等公民，不再由默认租户逻辑承载

已确定：

- `scope_type=PLATFORM` 必须作为正式作用域进入授权模型；
- 平台级角色、平台级授权、平台级控制面不再以“默认租户就是平台”作为逻辑语义；
- **（历史）** 曾允许业务租户行（含 `code=default`）承担初始化/模板数据承载。**（当前态）** 运行态平台身份不得以「默认租户即平台」判定；须以 `activeScopeType=PLATFORM` 与显式平台模板载体为准；`platformTenantCode` 仅作 **bootstrap / 历史缺模板** 显式配置边界（见任务清单 CARD-13C/E、`TINY_PLATFORM_TENANT_GOVERNANCE.md`），**不是**请求路径上的平台语义来源。
- 平台级角色模板和资源模板可继续与租户级模板共表存储，但必须通过独立字段区分模板层级，例如：
  - `role_level`
  - `resource_level`
  - `owner_scope_type`

实现约束：

- 平台级 `role_assignment` 应使用 `scope_type=PLATFORM`；
- 平台级授权不应要求业务层先切入某个租户；
- 平台控制面与租户业务数据面必须审计分离。
- 平台模板只允许平台控制面创建、修改和删除；租户侧只能读取平台模板，或基于平台模板派生租户级副本，不能直接修改平台模板行。
- 若采用共表存储且平台模板使用 `tenant_id IS NULL`，则必须同步补齐：
  - 数据库唯一约束策略，不能直接沿用当前 `(tenant_id, code)` 的唯一键假设；
  - 租户请求对平台模板行的更新/删除防护；
  - Service 层对“平台模板只读、租户模板可写”的统一校验。

推荐派生策略：

1. 平台模板由平台控制面维护；
2. 租户如需自定义平台模板能力，应创建一条 `tenant_id` 非空的租户副本；
3. 运行态引用时优先使用租户副本，其次回退到平台模板。

#### 5.2.1 单入口登录与平台作用域判定（新增约束）

为兼顾统一入口与安全边界，登录策略明确为：

1. 前端可保持单一 `/login` 入口；
2. 运行态 `activeScopeType` 不得由普通请求参数直接驱动；
3. 平台作用域必须由后端受信链路判定（认证上下文/JWT/Session）；
4. 平台登录必须校验主体是否存在 `scope_type=PLATFORM` 的有效 `role_assignment`；
5. 平台作用域下默认不绑定业务租户上下文，`activeTenantId` 应为空或缺失。

实现口径：

- `platform_admin` 一类平台身份应使用 `role_assignment(scope_type=PLATFORM, tenant_id=NULL, scope_id=NULL)`；
- 不再依赖 “`activeScopeType` 请求参数 + 后置兜底校验” 作为长期方案；
- 登录入口可以统一，但作用域决策必须后端单点收敛，避免前端可构造输入扩散成运行态事实。

### 5.3 运行态 Authority / JWT / Session 最终契约

已确定：

- 运行态授权契约应尽量精简，只保留鉴权和数据过滤所需信息；
- `role.name` 这类展示值不得继续进入 JWT / Session / authority 契约。

建议契约：

- **必须保留**
  - `sub` / `userId`
  - `active_tenant_id`
  - 规范权限码集合 `permissions`
- **按需要保留**
  - 显式 `roleCodes`（仅供少量合法角色码消费者，如 workflow bridge；不作为通用鉴权输入）
  - `active_org_id`
  - `active_dept_id`
  - `active_role_assignment_ids`
  - `permissions_version`
- **必须移除**
  - `role.name`
  - 其他纯展示用途字段

说明：

- Session 与 JWT 的载体形式可以不同，但语义必须一致；
- 新签发 JWT / Session 的 `authorities` 应以 permission/factor/scope 为主，不再承担 `ROLE_*` 主链输出；
- （更新：CARD-11D 已完成）旧 token / session 的 `ROLE_*` 解码兼容已下线，运行时输入只认显式 `roleCodes` 与规范权限码契约；
- 前后端都只应消费规范权限码，不消费角色展示名。

### 5.4 Role 的定位：角色模板与授权单元分离

已确定：

- `role` 是角色模板，不直接代表某次授权；
- `role_permission` 表达“角色模板拥有哪些功能权限”（`permission.permission_code` 延续历史 `resource.permission` 命名口径，但不再依赖 `resource` 表存在）；
- 新增的 `role_assignment` 表达“谁在什么作用域下拥有哪些角色模板”。

因此：

- `role` 负责权限集合与治理属性；
- `role_assignment` 负责主体、租户、作用域、生效时间等运行态授权信息；
- 用户、岗位、用户组等主体的扩展都应优先通过 `role_assignment.principal_type` 完成。

### 5.5 会话上下文与切换机制

已确定：

- 后续运行态上下文不能只保留 legacy `tenantId` 视图；
- 必须升级为“授权上下文”，至少包含：
  - 当前活动租户
  - 当前主组织 / 主部门
  - 当前有效角色分配

建议实现：

1. 登录后，用户选择或恢复上次使用的当前租户/组织上下文；
2. 切换上下文时，由后端刷新 Session 或签发新 JWT；
3. 所有数据过滤与控制面鉴权均以当前活动上下文为准，而不是以“用户曾拥有的所有上下文”直接并行生效。

### 5.6 数据权限合并：存量限制与目标替代

存量 DataScope 按 module/accessType 合并允许范围，存在缺少规则返回 SELF 的行为；这是待迁移实现限制，不是最终授权契约。

PBAC 的唯一合并契约见 [目标设计 D01–D03 与 §2](../../../TINY_PLATFORM_PBAC_TARGET_DESIGN.md)：保持 grant、action 与 resource predicate 的关联；适用 DENY 不被其他允许分支绕过；无匹配允许默认拒绝；自助访问必须显式授权。不能先合并所有动作、再合并全部范围而产生跨角色授权拼接。

### 5.7 “阶段 0”重命名与第一阶段主交付

已确定：

- 原文档中的“阶段 0”继续表示**基线收口**，不是大规模模型重构；
- 你提出的那组核心改造，不再命名为“阶段 0”，统一命名为**第一阶段主交付**。

第一阶段主交付至少包括：

1. 引入 `tenant_user` membership 模型并完成历史数据迁移与兼容；
2. 引入 `role_assignment`；
3. 平台作用域与默认租户语义拆分；
4. JWT / Session 契约收口；
5. 所有控制面管理接口补齐方法级 RBAC；
6. 菜单与权限下发策略统一；
7. 授权审计与必要缓存策略。

### 5.8 organization_unit 的规划

已确定：

- 组织与部门使用单表树模型 `organization_unit`；
- `unit_type` 至少区分 `ORG` 与 `DEPT`；
- 组织树严格限定在租户内；
- 用户必须有且仅有一个主部门，同时可以拥有多个兼职部门；
- 组织管理员与部门管理员使用统一的角色模板体系，通过 `role_assignment.scope_type/scope_id` 区分具体管理范围，而不是复制角色模板。

下一阶段人员关系与任职目标态已重新设计，详见 `TINY_PLATFORM_PERSONNEL_RELATIONSHIP_ASSIGNMENT_REDESIGN.md`。目标态明确：

- `user` 是认证主体，`person` 是自然人身份，`tenant_user` 只表达租户成员资格；
- `organization_membership` 独立表达人员的主行政部门、跨部门、借入、项目和委员会成员关系；
- `position_assignment` 表达主岗、兼任、借调、代理等任职，并引用有效 membership；
- 岗位和人员不扩展为 `scope_type`，岗位任职作为角色授权来源，组织/部门仍是授权空间；
- 组织合并/拆分/迁移和岗位撤销必须使用可预检、可审批、可对账的 change plan，不允许直接覆盖历史关系；
- 新正式契约不兼容 `user_unit` 写方式，但实施必须按 expand-switch-contract 切换，M2 主读链闭合前不得删除旧表；
- 本段是目标态，不改变当前运行态仍由 `organization_unit + user_unit` 提供组织归属与 DataScope 锚点的事实。

人员域扩展总原则以 `TINY_PLATFORM_WORKFORCE_CORE_EXTENSION_ARCHITECTURE.md` 为最高层契约：核心只承载身份、人员关系、组织归属、任职和权限五类稳定事实；国家、行业和客户差异必须通过独立扩展数据、能力声明、稳定 SPI、版本化事件和正式授权来源接入，禁止向核心表增加专属字段或在授权主链加入客户/国家条件分支。

人员域对象和英文命名以 `TINY_PLATFORM_WORKFORCE_CANONICAL_DOMAIN_MODEL.md` 为唯一来源：Person 不等于 User，OrganizationMembership 不等于 PositionAssignment，Position 不等于 Role，PositionAssignment 是授权 Source，OrganizationUnit 是目标 UNIT Scope；中文“机构”必须按实际语义映射为 LegalEntityProfile、BRANCH 或普通 OrganizationUnit，不新增模糊 Institution 核心实体。

离职、退休、岗位撤销和组织撤并后的单据连续性以 `TINY_PLATFORM_WORKFORCE_BUSINESS_RECORD_CONTINUITY.md` 为准：历史 actor/subject 不改写，current owner/assignee/custodian 显式交接；计划变化在同一生效点完成交接与撤权，紧急安全事件必须先强制失效账号和 Token，再由受控共享队列承接在途业务。

人员模型进入实现前还必须完成四份实现级契约：`TINY_PLATFORM_WORKFORCE_PHYSICAL_DATA_MODEL.md`、`TINY_PLATFORM_WORKFORCE_COMMAND_API_CONTRACT.md`、`TINY_PLATFORM_WORKFORCE_MIGRATION_AND_CUTOVER_RUNBOOK.md`、`TINY_PLATFORM_WORKFORCE_ACCEPTANCE_AND_SECURITY_MATRIX.md`。它们分别裁决物理约束、命令/API、迁移切换和安全验收；未完成 `WF-00A～WF-00H/G0` 不得直接创建正式表或公开 API。

### 5.9 RBAC3 角色治理契约（role_hierarchy / role_mutex / role_prerequisite / role_cardinality）

> 本小节用于在实现前“写死” RBAC3 相关概念的语义与约束，避免后续出现语义不完整或各模块各自发明的实现。

#### 5.9.1 约束对象与载体

- 所有 RBAC3 约束（继承、互斥、先决条件、基数）默认挂在 **角色模板层（`role`）**，而不是挂在单条 assignment 上：  
  - `role_hierarchy`：描述角色模板之间的“权限包含”关系；  
  - `role_mutex`：描述两类角色模板在同一主体+作用域下**不得共存**；  
  - `role_prerequisite`：描述在分配某角色前，主体必须已拥有的其他角色集合；  
  - `role_cardinality`：描述某角色或某类角色的基数限制。  
- 运行态检查统一通过 **当前主体在某作用域下的 `role_assignment` 集合 + 角色模板上的约束** 完成。

#### 5.9.2 语义边界

- `role_hierarchy`（角色继承）：
  - 表达 **权限包含关系**，而不是 UI 分组；  
  - 若 `A > B`，则 A 至少拥有 B 的全部权限点，展开顺序为：  
    - `role_assignment` 中显式分配的角色模板；  
    - 加上从这些模板按层级向下展开得到的所有子角色模板；  
  - 不允许形成环：`role_hierarchy` 必须是有向无环图（DAG），不允许“自指”或环路。
- `role_mutex`（角色互斥）：
  - 为 **强互斥约束（MUST NOT 共存）**，而不是建议性告警；  
  - 若 `A` 与 `B` 互斥，则同一主体在同一 `(scope_type, scope_id)` 下不得同时拥有 `A` 与 `B`；  
  - 互斥关系默认对所有 `scope_type` 生效（PLATFORM/TENANT/ORG/DEPT），如需例外必须在约束模型中显式表达。
- `role_prerequisite`（先决条件）：
  - 表达“分配某角色前必须已拥有的角色集合”；  
  - 缺失先决条件时，**不得自动补齐授权**，而是直接拒绝该次分配；  
  - 用于描述例如“仅允许已是租户成员管理员的用户被赋予某高级平台角色”等场景。
- `role_cardinality`（基数限制）：
  - 默认语义为“**同一主体在同一作用域下**，最多拥有 N 个给定类型（或集合）内的角色”；  
  - 全局“最多 N 个持有者”的场景需要单独设计字段与告警/审批流程，本阶段默认不实现全局基数限制。

#### 5.9.3 检查时机与裁决顺序

- **保存约束配置时**（创建/修改 `role_hierarchy` / `role_mutex` / `role_prerequisite` / `role_cardinality`）：
  - 必须校验配置本身的一致性：  
    - 无环（hierarchy）；  
    - 无自互斥、无明显自相矛盾的组合；  
    - 先决条件不会形成不可满足的闭环依赖。  
  - 不允许保存明显自相矛盾的约束，防止运行态进入“永远不可达”的状态。
- **分配/撤销角色时**（写 `role_assignment`）：
  - 这是 RBAC3 的“强制执行点”，必须按 **统一裁决顺序** 检查：  
    1. `role_mutex`：若新 assignment 导致互斥冲突，直接拒绝本次操作；  
    2. `role_cardinality`：若违反基数限制，拒绝本次操作；  
    3. `role_prerequisite`：若先决条件不满足，拒绝本次操作；  
    4. `role_hierarchy`：用于展开权限与辅助诊断（如必要，可在此处提示潜在冗余分配）。  
  - 检查失败时必须 **fail-closed**：拒绝写入新的 assignment，而不是尝试自动改写/撤销旧授权。
- **运行时授权决策**（读取 `role_assignment` 计算 `permissions`）：
  - 默认假设存量数据已通过上述写时检查保持一致；  
  - 可以做轻量的“防御性复查”（例如：检测到互斥状态时拒绝访问并打审计日志），但不得在此阶段“悄悄修正” assignment 集合。

#### 5.9.4 错误反馈与审计

- 发生 RBAC3 约束冲突时，API 层必须：
  - 返回明确的错误码和 HTTP 状态，例如：  
    - `409 CONFLICT` + `ROLE_MUTEX_CONFLICT`；  
    - `409 CONFLICT` + `ROLE_PREREQUISITE_MISSING`；  
    - `409 CONFLICT` + `ROLE_CARDINALITY_EXCEEDED`；  
  - 同时写入审计日志，至少包含：  
    - `actorUserId`（谁在操作）  
    - `targetUserId`（目标主体）  
    - `scope_type` / `scope_id`  
    - `roleId` 或角色集合  
    - 违反的约束类型与关键字段（如互斥对端 roleId、缺失的先决角色列表）。

#### 5.9.5 默认启用策略与兼容期

- 默认策略：
  - RBAC3 约束检查在后端实现后，应立即在 **新建/修改角色约束** 以及 **新建 assignment** 时启用；  
  - 对历史 assignment 数据，允许通过 **只读审计脚本** 先发现潜在冲突，再逐步清理。
- 兼容期建议：
  - 可通过配置开关或按租户/租户组分批启用严格检查：  
    - 第一阶段：仅对新租户、新创建角色启用 RBAC3 检查；  
    - 第二阶段：对已通过审计清理的租户启用强约束；  
    - 最终阶段：在全平台强制执行 RBAC3，历史异常数据需在切换前清理完毕。  
  - 无论是否启用严格模式，都不得引入“静默忽略约束”的代码路径。

---

## 6. 待定决策（必须在实现前明确）

以下事项方向已明确，但实现契约尚未完全定死：

1. **平台级角色/资源的物理存储方案**
   - 统一放在现有 `role/resource` 表中并加层级字段；
   - 还是引入独立的平台模板层。

2. **JWT 中是否显式存 `active_role_assignment_ids`**
   - 若存：运行时更快，token 失效策略更复杂；
   - 若不存：每次请求要回库展开授权关系。

3. **权限变更后的失效策略**
   - JWT、Session、菜单缓存、前端本地状态如何同步失效。

4. **Data Scope 是仅挂角色模板，还是允许 assignment override**
   - 当前文档默认挂模板；
   - 如需 assignment 覆盖，必须单独设计优先级。

5. **最小审计字段**
   - 至少需要明确是否固定记录：
     - `active_tenant_id`
     - `scope_type`
     - `scope_id`
     - `role_assignment_id`
     - `permission_code`

6. **控制面 RBAC 收口剩余例外点**
   - `RoleController` 与 `ResourceController` 的管理型接口已纳入显式 `@PreAuthorize` / AccessGuard，不能再笼统表述为“整组 controller 未收口”；
   - 若继续评估剩余收口，应聚焦 `ResourceController` 的运行时自省接口（如 `/runtime/ui-actions`、`/runtime/api-access`）这类 `isAuthenticated()` 自服务端点，以及是否需要进一步拆分证据等级。

7. **平台模板派生的生命周期**
   - 平台模板更新后，已有租户副本是否跟随同步；
   - 租户副本与平台模板的差异如何审计；
   - 是否允许租户回退到平台模板默认配置。

---

## 7. 当前阶段不建议做的事

1. **不建议重新引入第二套权限目录真相源**
   - `permission` 表已经是当前运行态真相源；
   - 后续不应再把历史 `resource` 权限字符串、menu 字符串或 API 元数据重新做成并行权限目录。

2. **不建议把 `DENY` 作为第一阶段必做能力**
   - 先把 ALLOW-only 的功能权限、Data Scope 和授权关系模型做稳。

3. **不建议在第一阶段同时引入 `POST/GROUP` 主体授权**
   - 主体先收敛到 `USER`，避免范围失控。

4. **不建议为每个组织/部门复制一套角色模板**
   - 应通过 `scope_type/scope_id` 复用模板，而不是复制角色。

5. **不建议一步删除 `user.tenant_id`**
   - 必须经过 `tenant_user` 回填、双写、读路径切换后再下线。

---

## 8. 重构方案（完整路线）

### 阶段 0：现状收口

目标：

- 先把当前 RBAC0/RBAC1 模型收口，不再继续漂移。

应完成：

1. 控制面剩余模块的 RBAC 补齐；
2. 历史 `resource` 权限字符串与 `permission_code` 的命名口径继续统一；
3. 平台级入口、租户级入口、普通用户入口分离；
4. 统一“权限来源于角色+资源”的口径。

### 阶段 1：第一阶段主交付

目标：

- 完成从“单租户用户 + user_role”向“membership + role_assignment + 平台/租户分离”的第一轮跃迁。

实施细节见：

- [TINY_PLATFORM_AUTHORIZATION_PHASE1_TECHNICAL_DESIGN.md](./TINY_PLATFORM_AUTHORIZATION_PHASE1_TECHNICAL_DESIGN.md)

应完成：

1. 新增 `tenant_user`，并把现有 `user.tenant_id` 数据回填到 membership；
2. 保留 `user.tenant_id` 作为兼容字段，进入双写/兼容期；
3. 新增 `role_assignment`，初期至少支持：
   - `principal_type=USER`
   - `scope_type=PLATFORM`
   - `scope_type=TENANT`
4. 将现有 `user_role` 平滑迁移到 `role_assignment`；
5. JWT / Session 契约去掉展示值，切到 `active_tenant_id + permissions`；
6. 所有控制面管理接口补齐方法级 RBAC；
7. 菜单下发与后端鉴权统一按规范权限码执行；
8. 授权审计至少记录当前活动上下文和关键权限决策。

### 阶段 2：补 RBAC3 角色治理

目标：

- 把角色治理从“平面角色列表”升级为“可治理角色体系”。

新增结构：

- `role_hierarchy`
- `role_mutex`
- `role_prerequisite`
- `role_cardinality`

关键原则：

1. 角色约束在“授权时”校验；
2. 冲突必须明确报错；
3. 不在运行时做模糊容错。

### 阶段 3：补 Scope（组织/部门）

目标：

- 让角色不只是“属于某租户”，而是“在某个范围生效”。

新增结构：

- `organization_unit`
- `user_unit`

扩展 `role_assignment.scope_type`：

- `PLATFORM`
- `TENANT`
- `ORG`
- `DEPT`

运行时需要新增统一授权上下文：

- 当前租户
- 当前主组织/主部门
- 当前有效角色分配

### 阶段 4：补 Data Scope

目标：

- 把“能不能操作功能”与“能看哪些数据”分离。

新增结构：

- `role_data_scope`
- `role_data_scope_item`

推荐数据范围枚举：

- `ALL`
- `TENANT`
- `ORG`
- `ORG_AND_CHILD`
- `DEPT`
- `DEPT_AND_CHILD`
- `SELF`
- `CUSTOM`

落地原则：

1. 按模块分别计算；
2. 查询条件通过统一构造器生成；
3. 不允许各业务模块自己拼一套数据范围解释逻辑。

---

## 9. 实施拆解（建议顺序）

### 第一批：文档与规则先行

1. 完成本文件；
2. 补 `.agent` 授权模型规则；
3. 明确权限码规范与授权模型规范的边界；
4. 明确当前阶段“`permission / role_permission` 已落地并作为运行态主链路”；
5. 明确已定决策、待定决策和当前阶段不建议项。

### 第二批：控制面与权限模型收口

1. 补齐 `role` / `resource` 控制面 RBAC；
2. 收口 authority 组成与资源初始化；
3. 建立权限/角色/资源治理的统一口径。

### 第三批：membership + 授权关系升级

1. 新增 `tenant_user`
2. 回填 `user.tenant_id`
3. 新增 `role_assignment`
4. 从 `user_role` 迁移
5. 保持运行态兼容
6. 增加分配审计

### 第四批：RBAC3 约束

1. `role_hierarchy`
2. `role_mutex`
3. `role_prerequisite`
4. `role_cardinality`
5. 分配接口与管理页面校验

### 第五批：组织/部门 Scope

1. `organization_unit`
2. `user_unit`
3. 当前授权上下文扩展
4. 组织/部门角色授权

### 第六批：Data Scope

1. `role_data_scope`
2. `role_data_scope_item`
3. 查询层过滤器
4. 模块级接入

---

## 10. 当前项目的结论

> **（CARD-14E）** 本章为**模型层结论快照**；逐项是否“已/未”完成以实现为准，见 [TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md](./TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md)。

### 10.1 已经完成的部分

- 权限码规范已统一到 `permission` / 规范权限码体系；
- `role_assignment -> role_permission -> permission` 已成为当前运行态功能权限真相源；
- `menu / ui_action / api_endpoint` 与 `*_permission_requirement` 已进入运行态；
- 多租户隔离基础存在；
- 控制面 RBAC 已在多个模块推进；
- 平台控制面与普通租户入口开始分离。

### 10.2 尚未完成的部分

- **（CARD-14E 口径）** 运行态已与「`default` 租户即平台语义」拆离（任务清单 CARD-11C/13C/E 等）；剩余主要是 **平台模板治理**（副本差异审计、回退/同步产品策略），**不是**把 `default`/租户 code 恢复为平台身份判定。
- ORG/DEPT scope 的运行态消费还没有覆盖到所有核心业务
- `@DataScope` 已接入 `user` / `resource` / `menu` / `org` / `scheduling` / `export`，但尚未覆盖更多业务查询
- **（历史表述，已过时）** 本文曾写 “JWT / Session 仍保留 `role.code` 兼容 authority”。**（当前态）** 新签发契约已收缩（任务清单 09C3/09C4、CARD-11D）；解码边界以任务清单与 `TINY_PLATFORM_SESSION_BEARER_AUTH_MATRIX.md` 为准。
- **角色/资源模板层级**：`role` 表、`resource` 表的 `role_level`、`resource_level` 字段已落地，平台 scope 下的角色/资源管理已切到 `tenant_id IS NULL` 模板行；`/sys/tenants/platform-template/initialize` 已补显式初始化/回填入口；`TenantBootstrapServiceImpl` 已补平台模板快照合法性校验与“目标租户存在副本时拒绝重复派生”保护。剩余缺口主要是副本差异审计、回退与同步策略。

### 10.3 最需要改进的部分

1. 不要继续让各模块各自发明授权结构；
2. 不要在业务模块里手写“伪数据权限”；
3. 继续完成 `ui_action/api_endpoint` 的统一运行时消费与 requirement-aware 审计；
4. 继续完成平台模板语义拆分，并把 `@DataScope` 扩到更多业务查询。

---

## 11. 对后续实现的硬约束

1. 新增授权模型能力必须先更新本文件和对应 `.agent` 规则。
2. 历史文档中若仍出现 `resource.permission`，只能按迁移期名词理解；新增运行时逻辑必须以 `role_permission -> permission` 和 `*_permission_requirement` 为准，不得重新引入对 `resource` 表的依赖。
3. 角色继承、互斥、先决条件、基数限制必须在授权时校验。
4. Data Scope 必须按模块建模，不得以“角色名约定”代替。
5. `tenant_user` 的引入必须同步改登录态、claims、菜单、审计，不允许只改表不改运行时。
6. 平台控制面不得继续长期依赖“默认租户即平台”的语义假设。
7. 平台模板只允许平台控制面维护；租户侧最多只能读取或派生租户副本，不得直接更新或删除平台模板行。

---

## 12. 关联文档

### 页面与按钮的 API 依赖维护（2026-10-15，工作区实现）

资源管理使用 `menu` 保存目录/页面，`ui_action.parent_menu_id` 指向所属页面，`api_endpoint` 独立保存接口。页面直接依赖使用 `menu_api_dependency`，按钮调用接口使用 `ui_action_api_dependency`；两者均为多对多关联，引用接口 ID，展示 HTTP 方法及路径模板，不按名称或裸跨表 ID 猜测对应关系。

`GET/PUT /sys/menus/{id}/api-dependencies` 与 `GET/PUT /sys/ui-actions/{id}/api-dependencies` 分别维护两类关系。读取与写入执行所属载体的现有 PBAC，关联接口另经当前接口 list 对象策略校验；关系不产生接口执行许可，不替代接口最终 PEP。修改使用独立修订号，旧版本拒绝覆盖；被引用接口及尚有关联的页面/按钮须先解除关系才能删除。

`dependency_declared=false` 表示尚未维护，显式声明且空集合表示无需接口；读取被拒绝不能当作空关联。按钮列表按页面过滤，但仅返回当前 PBAC 可见集合。声明反映维护者核对的依赖，不等同于真实流量追踪，也不证明所有代码调用均已覆盖。

迁移文件为 `442-resource-api-dependencies.yaml`，本机 tiny_web 的实际变更回执时间为2026-10-15 21:29:14。2026-10-15 本地 IDEA DEBUG（PID51045）+ npm run dev 验收：临时隐藏停用页面4412、按钮5722的关联新增/修改/重读/解除成功（写入204）；页面及按钮均完成真实表单保存，按钮抽屉重读正确。平台关联租户接口20118和读取租户页面7返回403，拒绝后原关联不变。旧版本和引用删除被阻断但错误映射为500，已补控制器范围异常处理器。重启后 PID54115 于22:32:00启动完成，临时页面4413、按钮5723的旧版本提交及带关联删除均实测409；旧版本拒绝后重读确认原关系不变。

两轮临时资产均通过业务接口解除关联并删除，返回204；最终数据库核验页面4412/4413、按钮5722/5723均不存在，两张关联表恢复0条；原资源页面318仍为revision=0、declared=false，未改变原有访问要求或角色策略。保留必要审计及运行版本变化。真实验收发现并修复按钮入口字符串ID未转换问题，热更新后已验证按钮关联读取和保存。本次页面/按钮/API关联的本地维护闭环、跨租户拒绝、版本冲突及清理验收完成；不代表全平台现有页面的接口依赖已全部补录。

- [TINY_PLATFORM_PERMISSION_IDENTIFIER_SPEC.md](../../../TINY_PLATFORM_PERMISSION_IDENTIFIER_SPEC.md)
- [saas-multi-tenant-issues-analysis.md](../../../saas-multi-tenant-issues-analysis.md)
- [SCHEDULING_SAAS_GOVERNANCE_FINAL_REPORT.md](../../../legacy-oauth-host/reference/SCHEDULING_SAAS_GOVERNANCE_FINAL_REPORT.md)

本文件负责“授权模型与实施路线”，权限码命名仍由权限标识规范负责，自动化约束则以 `.agent/src/rules/**` 为准。

### 调度监控迁移边界（2026-10-07）

调度基础设施监控的目标契约统一引用 [PBAC目标设计](../../../TINY_PLATFORM_PBAC_TARGET_DESIGN.md)“调度基础设施监控查询边界”。当前工作区已用 `/platform/scheduling/cluster`、精确平台动作及最终应用PEP替换旧Quartz状态接口，普通租户不继承平台基础设施能力；前端API/外层标签/在途响应保护同步替换。运行验收及切换状态只按任务清单和实施证据登记，不因本说明或源码存在认定全平台已切换。

### 调度执行器目录迁移边界（2026-10-07）

工作区执行器发现入口已分别改为 `/platform/scheduling/executors` 与 `/sys/scheduling/executors`，作用域必须精确匹配当前主体，逐描述符策略决定返回集合。旧 `/scheduling/executors` 已退役。当前目录读取采用来源/发布围栏、同步决策审计及返回/提交期限校验；可信属性来自内部执行器注册表，不从名称推断能力。前端目录选择不构成任务创建或执行许可；配置/派发执行边界、持久化来源条件仍按任务清单继续迁移。验收记录见实施证据第138批。

### 调度任务类型查询迁移边界（2026-10-07）

工作区任务类型list/read采用 `/sys/scheduling/task-types` 与 `/platform/scheduling/task-types` 独立入口；旧列表/详情Controller及SchedulingService裸查询退役。SQL策略过滤先于计数和分页，列表摘要/详情正文分离，读事务固定同一快照并执行当前来源及到期检查。任务类型创建、更新、删除已迁移为独立命令，使用当前授权重试、对象修订及事务回执（第140批）；旧任务配置页面入口不因查询替换被认定为全链路PBAC。createdBy历史用户名不转换为主体ID，来源条件转换仍按任务清单阻断整体切换。验收证据见第139批。

### 调度任务查询迁移边界（2026-10-07）

工作区任务 list/read 使用 `/sys/scheduling/tasks` 与 `/platform/scheduling/tasks`，旧列表、详情和 `/scheduling/task-param/{taskId}` 直读入口及裸 Service 查询退役。策略在 count/分页前下推，列表只投影摘要；详情独立读取 description、params、paramSchema、retryPolicy，正文字段原始字节总量上限为 128 KiB（不等于含 JSON 转义的整包字节数）。平台只查原生范围，typeId/createdBy/owner 只作原记录事实，不赋予关联对象或稳定身份权限。浏览器编辑先读取详情，身份/作用域/授权版本变化清空旧数据，旧详情请求不能覆盖新建意图。任务写入、触发、运行日志、链编排和 Worker 持久授权委托仍为后续迁移边界，完整验收按任务清单与证据登记。

### 2026-10-15 平台用户治理与租户代管展示收口（运行验收未完成）

- 前端共享 `/sys/navigation/ui-actions?pagePath=/platform/users` 当前 PBAC 投影控制页签及新增、查看、修改状态、角色读取/变更、申请、审批查询和账号定义操作；不再用 PLATFORM 作用域直接展示写按钮。平台用户继续使用 `platform:user:read`，租户代管继续使用既有 list/view 动作及目标租户复合 PEP。
- 443 迁移仅补展示载体和 requirements：菜单为 `platform:user:read` 或（`platform:tenant:list` 且 `platform:tenant:user:list`）；14 个按钮/页签载体不增加角色来源或业务策略。仅有租户代管能力时从共享入口转到代管页签。未实现的导出占位移除；用语及图标见权限标识规范。
- 43 项前端定向测试及 vue-tsc 通过，覆盖无投影拒绝、代管单独入口、上下文切换和投影过期。真实 tiny_web（服务器 UUID dc67ad14-9914-11f0-8286-9863279b9310）事务内执行迁移 DML 成功并 ROLLBACK，14 个载体残留 0；修复跨表 path 比较的 collation 差异。未新增测试库或账号；AUTO_INCREMENT 序列可能因回滚产生空洞。
- **未完成项**：443 尚未经过 IDEA DEBUG 应用的 SpringLiquibase 正式执行；旧 PID 54115 仍运行。真实 platform_admin 请求投影返回 403 `Current UI projection source required`（traceId a765eb7260ce0fe487e93364516ce17c）。当前平台域没有 navigation:ui-action:read 的 role_permission 来源，发布策略亦未覆盖此动作。不能把该失败归咎于未插入载体，也不能用 authority/角色名兜底。
- 当前策略发布来源中，e2e_admin 提案与 platform_admin 审批的期限均已至 2026-10-12 13:43:00；不能因 status=ACTIVE 就视为当前有效。后续须走正式治理续期/授权及独立策略发布，补齐受限展示读取来源和策略，再执行 IDEA 重启与实际页面验收。角色赋权审批员不自动拥有策略发布审批权限。

### 2026-10-16 角色授权树现状核验（未完成）

`ResourceTransfer.vue` 当前读取 permission 定义，并按 moduleCode 分组，不是目录/页面/按钮授权树。本轮移除模块标题的级联授权及撤销，树使用严格勾选，防止点击分类造成整组动作变更；5 项组件测试通过。既有显式增减和新增权限条件要求保留。

真实库核查：平台用户菜单295的父目录312（/system）引用 system:tenant:list；菜单295具有 platform:user:read 或 platform:tenant:list AND platform:tenant:user:list 两个 requirement 分组。因此不可直接把现有 requirement 并集当成承载依赖授权。正式载体选择存储、后端依赖闭包校验和替换 STRUCTURAL_ANCESTOR 尚未实现；不得宣称角色授权树闭环或真实 IDEA 验收已完成。目标契约见 PBAC_TARGET_DESIGN 的2026-10-16小节。

### 2026-10-16 显式角色展示授权实施（源码已接线，运行验收进行中）

本节取代上面“存储尚未实现”的源码状态；不代表真实启动及业务验收通过。

- `GET/PUT /sys/roles/{id}/navigation-grants` 提供类型化完整目录，存储使用 `role_navigation_grant`、`role_navigation_revision`、`role_navigation_receipt`。命令显式增减、完整父链校验、CAS、当前 PBAC、近期认证、审计与菜单版本失效同事务；不改变业务 grant 条件。
- 配置界面选子补父、选父不全选子，取消父项先展示后代影响。页签/按钮由 `parent_ui_action_id` 建模，同页同域无环；运行时只投影完整显式选择链，并继续验证每层 PBAC。结构祖先不再补授未选目录。
- 444 为正式向前迁移：一次性把已有角色 requirement 完整分组对应的展示资格及必要目录物化为显式选择；不新增业务 role_permission、grant condition 或账号分配。后续新增角色不自动获得展示节点。
- 444 策略转换仅移除五项平台用户/租户成员读取动作的旧 subject ID 包装，保留原资源条件、所有拒绝、平台约束及当前角色来源校验；发布新版本并保存不可变前后摘要回执。不是按新增用户 ID 补策略，不续期旧有限治理来源。
- 新版导航读取仍是账号基础能力，内部技术动作不再要求逐账号授予角色；443 已在此前本地启动执行。两个对比账号的业务角色绑定已生效，当前任务验证其显式展示链与正常/越权请求。

本轮验证记录（2026-10-16）：完整 `tiny-platform-boot -am test` 定向门禁通过（38 项，未跳过所选测试）；撤权后清理失效展示选择新增测试后，相关服务8项通过。前端本轮44项定向测试通过，vue-tsc通过；规则生成与校验通过。真实 tiny_web 只读事务预检通过（先修复 menu/ui_action resource_level 的 UNION collation 差异），未写入授权。迁移前 role_permission=895、menu=381、ui_action=184、policy epoch=7。

**本地运行验收进度（2026-10-16，IDEA DEBUG 重启后）**：444 六个 changeset 均为 EXECUTED，策略转换回执为 7 → 8，role_permission 仍为895。真实 localhost:5173 页面验证：3290只显示平台用户治理页签，可查询及查看详情，无写入按钮；直接 GET /sys/tenants 返回403（traceId ce37906160b7ad9a640c3f20c8c7924a）。3291只显示租户用户代管页签，选择 default 后可读取成员且只显示详情操作；直接 GET /platform/users 返回403（traceId e101c87b1970075cb892cddda02afb6b）。两账号均通过正常 OPTIONAL 登录流程进入。

真实授权编辑器验收发现HTTP序列化省略根目录的null parentKey，前端严格匹配null导致空树；已将接口类型同步为可省略字段、根匹配按空值处理，10项定向测试及vue-tsc通过，npm run dev热更新实际树展示正常。管理员完成本人TOTP后，通过页面正式PUT保存删除4093的多余MENU:646；GET重读修订号2，保留MENU:312、MENU:295和UI_ACTION:5760/5761/5762。该变更是用户要求的持久导航范围收敛，不修改业务来源。实际表单确认了选父不全选子、取消父项列出四个依赖项并在确认后移除草稿；未提交的操作以重新读取清除。

补认证后的实际请求验证：仅移除MENU:312被“Missing selected parent”拒绝，提交旧修订0被“Navigation authorization changed”拒绝，两次均未改变修订2或已选集合，但被通用异常处理误报500。角色控制器已增加专用400/409处理，2项真实MVC请求测试通过（无跳过），模块构建通过，尚待IDEA重启后复验状态码。

UI_ACTION:5762通过正式PUT撤销成功（200、修订3），GET确认不存在；随后正式PUT恢复成功（200、修订4），同一恢复命令重放200且修订不增加。数据库只读核验4093最终为MENU:312/295及UI_ACTION:5760/5761/5762，4092为MENU:312/295及UI_ACTION:5752/5753；role_permission仍895。保留三条正式回执及审计，临时撤销已补偿，无临时账号、业务授权或测试数据库新增。管理员实际tablist包含平台用户治理、租户用户代管。

**本项本地验收闭环（2026-10-16）**：用户以原配置重启IDEA DEBUG并完成本人TOTP后，真实PUT缺父链返回400、旧修订返回409；GET确认修订仍4、五项选择不变。代管对比账号重新登录后，左侧只保留系统管理→平台用户治理，页面只展示租户用户代管页签，多余租户管理菜单已消失；直接请求平台用户列表及角色导航授权接口均返回403。最终截图为output/playwright/role-navigation-tenant-final.png。此结论限于本节角色展示授权任务，不外推为PBAC全部14项或集群验收完成。

### 2026-10-16 租户侧显式授权树补齐（待运行迁移及写入验收）

- 租户角色与平台角色复用 `/sys/roles/{id}/navigation-grants`，服务按当前作用域和目标角色归属校验，不通过前端传入租户切换授权。目录、页面和页签/按钮保存仍执行完整父链、分组要求、原子修订校验及现有 PBAC/近期 TOTP。
- 本轮发现并修复租户用户/角色页面仅凭列表读取或租户身份展示写按钮的问题。用户查看、角色配置、成员入口和导出，角色新增、修改、删除、用户配置和权限配置改用当前后端操作投影；投影撤销时关闭对应表单、取消未完成导出，最终业务 PEP 不变。
- 445 迁移补齐现有业务动作的展示载体及 requirements，仅给已显式选择承载页面且已有完整业务权限分组的角色物化新节点，不新增业务授权或账号绑定。用户配置保留“读取已有成员”与“读取授予候选”的独立分组，不能把不同分组的部分权限拼成允许。
- 显式导航修订加入当前有效角色的 `permissionsVersion`，按 tenant_id 隔离；与现有前端授权重查配合，使菜单撤权也能触发重新加载。按钮投影继续有界有效期及定期重查，导航展示不是业务授权结论。
- 本轮自动验证：boot 定向测试38项通过；前端原34项通过，另新增租户角色表单撤权关闭用例（角色页7项通过）；vue-tsc通过。真实 dev 只读核验：default/admin 读取租户角色21授权树200（347节点、36选择、revision=1）；读取平台角色4093授权树403，traceId `0dbeaa2a8a76c418fd0bd1d4081e9900`。
- **尚未完成**：445 尚未由 IDEA DEBUG 的 SpringLiquibase 执行，新版页面及撤权/恢复未做真实运行验收。当前租户 admin 的统一账号 TOTP 未启用，写入验收需本人完成绑定验证，不以密码登录代替。未创建测试账号或数据库，role_permission基线895；本轮尚无已提交业务测试写入。

445 首次 IDEA DEBUG 启动暴露 ui_action 与 menu/role 的列排序规则不同（0900_ai_ci/general_ci），导致首条 DML 失败，应用未启动。已对跨表 resource_level、page_path、role_level 比较使用 BINARY 精确匹配。修复后在真实 tiny_web 对整份纯 DML 执行 START TRANSACTION/ROLLBACK 验证通过：事务内14个展示载体，回滚后0，role_permission仍895；未修改 DATABASECHANGELOG 或整库排序规则。资源同步成功后仍需 IDEA 原配置启动验证，事务回滚验证不替代 SpringLiquibase 启动验收。

2026-10-16 12:36:44，445 经原 IDEA DEBUG 的 SpringLiquibase 正式执行，12:37:04 应用启动成功。租户 admin 已完成真实 PASSWORD+TOTP；角色21导航revision=2、42个选择，实际角色列表及配置权限授权树正常显示。撤销 UI_ACTION:5797 的正式PUT发现自锁：导航只读校验先用 FOR UPDATE 锁住目标条件，独立当前来源读取连接随后对同一条件 FOR SHARE，被自己的事务阻断。已将导航证明读取改为 FOR SHARE，正常条件写入仍 FOR UPDATE；28项定向测试及模块构建通过，修复尚待 IDEA 重载。失败请求回滚已核验：revision仍2、5797仍存在，未产生部分撤权；业务授权仍895。不能据此宣称动态撤权/恢复已完成。

12:44:29 原 IDEA DEBUG 再次启动后，自锁不再出现；真实PUT进一步发现旧实现对42个保留节点重复执行授予证明，导致来源短期窗口耗尽。修正为仅对真正新增节点执行授予证明，对撤销节点执行撤销PEP；完整结果父链、目录修订、角色变更PEP和原子事务仍由原路径校验。来源窗口过期/撤销转为AccessDenied，避免500。修复编译及定向测试通过，等待方法体HotSwap后复验，不宣称动态撤权成功。当前真实用户列表及本人详情正常，按钮投影为create/edit/view/roles；平台用户接口、平台角色4093导航读取均403。两次失败写入均未提交：角色21 revision=2、选择42，role_permission=895。

**后续真实验收更新（2026-10-16）**：修复生效后，正式 PUT 撤销角色21的 `UI_ACTION:5797` 成功（200，revision 2→3），查看按钮消失；正式 PUT 恢复成功（200，revision 3→4）。导航修订变化触发现有 `TenantContextFilter` 的 Session 权限版本校验，旧会话以 `stale_permissions` 失效，不能将此记录为不中断会话的动态刷新。用户重新完成真实租户登录及 TOTP 后，`/system/user` 的新建、编辑、查看按钮恢复，本人详情可正常打开。

最终接口重读：租户角色21授权树200，357个目录节点、42个已选节点、revision=4；42个选择与撤销前基线一致。读取平台角色4093授权树、平台用户列表均403。实际 tiny_web 再核验业务 role_permission 仍895；仅保留正式导航变更回执及审计，没有新增测试账号或数据库。目录分支整体撤销/恢复本轮尚未实际执行，不以按钮撤销结果替代该场景；也不外推为全部PBAC任务或集群验收完成。

### 2026-10-16 持锁授权来源期限修正（待 IDEA 运行验收）

实际撤销租户角色21的系统管理完整分支（30个节点）返回500，traceId `1a5175e14257f252ccd173af876f9beb`；原因是来源栅栏使用 `observedAt + 1s` 作为提交期限。失败已回滚，重读仍为revision=4、42项选择。该固定期限不是角色有效期，也不是TOTP近期性。

平台及租户 `Jdbc*RoleGrantFence` 改用本次来源集合的最早真实 `endsAt`，保留观察时钟倒退拒绝、回调结束和beforeCommit检查。来源锚点/范围锁、凭据强失效锁及原始有效期、策略头锁、逐权限PDP、近期TOTP截止时间仍独立执行；没有延长业务授权、TOTP或事务超时。无来源拒绝，真实到期抛SourceRejected。目录撤销合并重复权限证明，但每个不同权限仍进入最终撤销PDP，目录-only/no-op仍执行角色CHANGE裁决。

13项定向测试通过（来源期限3项、导航授权10项），覆盖超过1秒但未到期、最早真实到期边界、时钟倒退、空来源、整分支去重与目录-only拒绝。本段仅记录源码和定向测试状态；实际IDEA重启、完整目录撤销/恢复仍需验证，不以测试通过代替运行验收。

**运行更新**：已自动处理IDEA的Stop and Rerun确认，原DEBUG配置于14:02:15启动成功（PID20570），没有install或替代服务。用户完成default/admin真实TOTP后，系统管理目录30个已选节点整支撤销返回200，revision4→5，剩余12项。旧Session返回401并退出；重新认证后左侧仅剩高级工具及流程/调度分支，用户页按钮投影200且items为空，直接访问`/system/user`被动态路由阻断为404（关联ID `e96353bfba1d4b17ba06e67ef645712e`）。这不是业务API权限撤销，也不是服务端API返回403的证据。

同一正式接口恢复30项返回200，revision5→6，实际请求超过1秒仍可提交；数据库逐项对账42项与基线一致，role_permission仍895，导航回执仅新增revision5/6两条，保留必要审计，没有新增账号或数据库。恢复又触发原Session失效；最后的恢复后页面/按钮截图验收等待本人再次TOTP，当前已无待补偿授权撤销。证据：`output/playwright/tenant-branch-direct-denied.png`、`tenant-branch-restoration-baseline.json`。

**本项验收闭环**：用户完成恢复后的TOTP，真实`/system/user`恢复系统管理完整导航、用户列表及新建/编辑/查看按钮；按钮投影200，动作create/edit/view/roles；点击本人查看正常打开详情。最终证据`output/playwright/tenant-branch-restored-final.png`。至此本地IDEA DEBUG + npm run dev下本次完整目录分支撤销、旧会话拒绝、重新认证后的菜单/按钮消失、页面直达阻断、正式恢复及数据对账完成。失效方式仍是Session权限版本变化后重新登录，并非无感刷新；本结论不外推为全部PBAC14项或集群验收通过。

### 2026-10-16 导航授权变更保留 Session 的本地验收（平台、租户通过）

`TenantContextFilter` 在原始凭据/强失效校验后，按当前作用域重新加载用户、角色及权限版本；使用新 SecurityContext 保存当前授权，保留原始认证证明及因子验证时间。重载期间版本再次变化返回409 `authorization_refresh_required`，不销毁会话、不执行请求；账号失效仍返回401 `token_revoked`。前端通过响应变更提示、既有可见页面周期重查和窗口激活重查刷新路由及按钮，不自动重放业务写入。前端周期重查当前为15秒，不宣称服务端推送或零延迟显示。

原IDEA DEBUG于14:30:48实际启动。default/admin在同一次登录中对角色21的系统管理30节点完成撤销/恢复（revision6→7→8）。发现删除动态路由后已渲染页面仍存留，修正App权限刷新后重新匹配当前路由；继续真实复验至revision12：原用户页面自动清退至404，当前主体接口仍200且为admin，菜单无系统管理，按钮投影items为空；恢复后用户页面、新建/编辑/查看按钮正常，42项显式选择与原基线逐项一致。恢复全程未重新输入密码或TOTP。密码因子仍为06:32:25.929857Z、TOTP仍为06:32:39.711494Z，没有制造近期性。导航撤销不等同业务API授权撤销，不将页面404记录为业务API403。

测试：TenantContextFilterTest 65项、前端认证/请求/重查54项、页面权限加载及重查14项通过；实际tiny_web的role_permission总量仍895（角色21为156）。未新增测试账号或数据库，仅保留正式回执和审计；恢复证据`output/playwright/seamless-tenant-recovery.json`，截图`seamless-tenant-denied.png`、`seamless-tenant-restored.png`。

平台侧首次恢复发现新增用户节点UI_ACTION:5754的导航范围证明将运行时近期TOTP当作永久来源条件。已修正为仅在导航证明中合取真实认证状态，不修改持久业务来源；业务PEP仍独立重验，12项定向测试通过。IDEA DEBUG于15:10:23实际启动加载修复。用户完成认证后，先恢复原11节点至revision4，再在同一次登录中完成完整撤销及恢复revision4→5→6：41项→30项→41项，两次写入200；撤销后当前主体仍200，已打开页面清退，直接访问平台用户页被路由守卫403阻断；恢复后平台用户治理及租户用户代管两个页签、查询/新增/详情等按钮正常。密码因子始终为07:25:11.066096Z、TOTP始终为07:25:19.308188Z，测试循环未重新登录或验证。

平台41项、租户42项均与原基线逐项一致；`role_permission`总数895（角色1040为176、角色21为156）未改变。受限恢复记录`output/playwright/seamless-platform-recovery.json`已标记`restored=true`、revision6，无待恢复测试撤销；截图`seamless-platform-denied.png`及`seamless-platform-restored.png`。本项证明导航授权变更无感刷新和恢复，不将前端路由403当成业务API权限撤销证据，也不代替全部PBAC或集群验收。强失效仍由既有认证校验及定向测试覆盖，本轮没有修改真实账号密码、TOTP或禁用状态。

### 2026-10-16 SSE 权限重查通知（实现及定向测试，实际运行验收待重启）

新增同源Session端点`GET /self/authorization/events`，复用真实认证/作用域准入，不单独授予技术性业务权限。事件只包含`recheck`和空对象，不包含用户、租户、权限及允许结果。前端每个App实例按账号和作用域建立一个EventSource，切换及退出关闭旧连接；收到提示后先读取当前身份，再读取PBAC菜单/按钮和重匹配当前路由。通知期间已有请求未结束时保留一次后续重查，避免丢失变更；不重放业务写入。

`MENU_CONFIG`及成功PBAC变更审计使用既有`runtime_version_signal`持久化版本；同事务更新、提交后发布本节点事件，回滚不通知。服务端按有订阅的作用域每2秒检查共享版本及策略epoch，覆盖其他节点和漏掉的进程内提示；不声称已完成真实双节点验收。没有写入信号的时间到期或其他授权来源变更仍由现有15秒浏览器权威重查兜底，后续业务请求始终独立PBAC。暂不宣称所有写入入口均已通知化。

单节点最多256条连接、每Session最多4条；15秒心跳，60秒结束连接后由EventSource重新经过认证链建立，失败由轮询兜底。不长期占用事务或数据库连接，不保存浏览器Token；网关使用`X-Accel-Buffering: no`。完整boot编译、8项前端测试和类型检查通过；实际IDEA仍需加载新控制器，再验证SSE到达、撤权/恢复、断线重连及数据补偿，当前没有新增测试授权变更。

17:29:20 IDEA DEBUG启动后，真实SSE请求通过认证链，但首条事件未及时到达。定位到`HttpRequestLoggingFilter`的响应缓存阻塞流式flush；已对精确GET事件端点透传响应，仍保留请求审计。12项日志过滤器测试通过（包含请求尚未结束时客户端已收到事件的断言）。该方法体修复待IDEA重载；尚未开始本轮授权撤销，不能将控制器单测通过当作整应用SSE已通过。

**实际运行更新（18:01:20 IDEA DEBUG）**：加载流式透传修复后，真实 `GET /self/authorization/events` 返回200及text/event-stream，首条recheck约48ms到达；平台角色1040撤销11个导航节点时，通知约471ms到达。首次验收发现首次订阅通知与bootstrap竞争，前端现仅在启动完成后处理通知，启动期间由自身权威读取负责；新增对应时序测试，前端9项定向测试和类型检查通过。

平台第二轮同会话撤销/恢复revision8→9→10成功，原页面自动清退至403，恢复后重新访问平台用户治理正常，两个页签及详情/申请角色授权等按钮重新出现，未因授权变化重新登录。最终41项与原基线一致，恢复记录标记restored=true、revision10。role_permission总量895，角色21为156、1040为176，均未变化，无待补偿撤销。截图：`output/playwright/sse-platform-denied.png`、`output/playwright/sse-platform-restored.png`。后端通知测试5项覆盖作用域隔离、连接上限、提交/回滚及共享版本变化；此处共享版本测试不代表真实双节点验收。租户侧本轮SSE专属撤销/恢复尚待实际认证验证，先前无感刷新结果仍按前节记录。

实际EventSource连接在服务器约60秒结束后自动重连，第二条recheck距第一条约63.1秒（含浏览器重连等待），无需重新登录。临时测量连接收到第二条消息后关闭。平台验收已结束并正常退出账号，现切换default/admin完成密码登录，租户SSE验证等待本人TOTP；当前平台41项已恢复，租户42项未作本轮修改。

**租户SSE运行闭环**：default/admin真实TOTP后，在同一Session撤销角色21系统管理30节点，revision12→13、42→12，HTTP200；实际SSE通知约643ms到达，已打开/system/user自动清退至404，当前主体仍200，按钮投影200且items为空。正式恢复请求的浏览器CDP等待超时，未盲目重试；立即权威重读确认已提交revision14、42项，与原基线逐项一致，恢复文件`sse-tenant-recovery.json`标记restored=true。重新访问/system/user正常加载系统管理目录、用户列表和新建/编辑/查看按钮，投影create/edit/view/roles恢复，未再次登录或输入TOTP。截图`sse-tenant-denied.png`与`sse-tenant-restored.png`。

最终平台41项、租户42项均已恢复；role_permission总895、角色21为156、1040为176，保持基线。无新增账号、数据库或待恢复授权，仅保留必要回执、审计和运行版本信号。本轮证明本地单节点SSE通知触发PBAC重读与导航撤销/恢复，页面路由拒绝不是业务API权限撤销证明；仍不外推为真实多节点或全部授权变更入口推送验收。账号禁用、密码/TOTP变更的强失效代码路径保留，本轮未修改真实凭据进行破坏性验收。

### 2026-10-18 工作台基线及停用菜单残留核查（待实际启动验收）

工作台现状存在静态路由 `/` 可访问、menu 1/307 却停用的漂移。本次实现将其纳入账号导航基础页面，保留账号/作用域准入及发布策略检查，不授予页面内业务接口。授权树显示启用及基础页面说明，只读勾选，不产生角色导航增量。

停用来源：迁移178停用旧平台流程和调度入口并引入平台控制台；迁移370仅隔离重复调度历史菜单。实际 tiny_web 查到302条停用历史候选，完整引用和同域有效保留项筛选后301条可清理，1条有引用保留。转换载体回执命名空间为小写 `menu`，与 role_navigation_grant 的大写 `MENU` 不同，清理分别校验。448迁移保存完整原始menu JSON后删除确认无引用的重复项，其他停用资源不批量启用。创建来源含历史初始化记录（created_by为空），仅凭时间不能进一步认定具体重复写入程序。

整应用Maven定向构建通过；前端14项定向测试通过。448尚未由实际IDEA DEBUG的SpringLiquibase执行，实际页面与清理结果尚未验收；不得将本段记为已完成。

2026-10-18 14:50:48–49：实际 IDEA DEBUG 的 SpringLiquibase 已执行448，301条无引用重复菜单已归档清理。随后真实菜单请求403，traceId `678c33790f2206b8b3c509b257653494`，原因 `Invalid or unregistered navigation requirement`：工作台1/307仍关联已停用的 `dashboard:entry:view`（权限1/69，requirement1/47）。该数据迁移遗漏不是账号缺权。追加449精确归档并移除这两类旧正向依赖及旧主权限字段，不启用旧权限，不改发布策略或角色来源。真实 tiny_web 事务回滚验证：删除2条依赖、清理2条旧主字段、回滚后2条依赖恢复；整应用构建通过。449仍待原IDEA DEBUG启动加载，菜单恢复尚未宣称验收通过。

2026-10-18 本地实际验收补充：449于14:57:23经原IDEA DEBUG启动的SpringLiquibase执行。15:03:14 platform_admin 的 GET /sys/menus/tree 返回200（traceId `751349244a4dabbb6a1e30f4d5c54e59`）。npm run dev 实际浏览器访问 `/` 工作台正常，进入 `/system/role` 的平台审计员1378配置权限，左右工作台节点均启用、只读勾选，说明“登录账号基础页面，无需角色授权”，保存按钮禁用，无授权增量。数据库核验工作台1/307启用且旧主权限字段为空；301条清理回执均存在、对应menu残留0；2条旧依赖回执存在。本轮未新增测试账号或提交测试角色授权。平台实际页面已验证；租户工作台数据库状态同步正确，但本轮未切换租户账号进行浏览器验收，不外推为租户浏览器验证完成。

### 2026-10-18 所有既有角色的账号页面显式授权补齐（450，尚待 IDEA 启动生效）

用户明确要求补齐所有角色工作台、个人页选择，并移除配置权限中的“基础能力”标识。450 为既有角色一次性补齐同作用域 `/`、`/profile`、`/profile/center`、`/profile/setting`；缺少目录定义的作用域创建对应节点。只新增缺失的显式 MENU 选择，记录 `account_page_grant_backfill_receipt`，递增角色导航修订及 MENU_CONFIG；不修改业务权限、来源或发布策略，不自动恢复日后的主动撤销。

实际 dev tiny_web 单事务回滚验证：45 个角色、158 条新增选择，每个角色四个节点完整。前端 14 项测试、整应用构建及 RoleNavigationCatalog 9 项测试通过。正式应用启动迁移及页面重读尚未验证，不能视为数据库补齐已生效。

450 实际生效核验：2026-10-18 15:48:43 原 IDEA DEBUG 的 SpringLiquibase 执行两个 changeSet 成功，15:49:05 应用启动完成。只读对账收据 158 条、45 个角色；所有角色均有同作用域四个页面节点，无缺口。npm dev 实际页面核验 ROLE_SUPER_ADMIN 当前授权与本次配置均勾选工作台、个人页、个人中心、个人设置，草稿侧可操作，未展示“基础能力”；`/profile/setting` 正常打开。此次验收未提交额外角色修改，不存在待恢复测试授权。

### 2026-10-18 新建普通角色的默认导航选择（实现待运行验收）

`JdbcRoleDefinitions.create` 在现有 PBAC 角色创建裁决后，于同一事务调用 `RoleInitialNavigation`，按当前 PLATFORM/TENANT 精确作用域解析工作台、个人页、个人中心和个人设置，保存四条显式 MENU 选择、revision=1 与真实创建人；创建审计的 `initialNavigationKeys` 保存清单。节点重复、缺失、停用或父链不完整导致创建整体回滚。不增加业务权限或用户分配；update/read 不调用初始化，后续取消保持有效。正常删除未被业务引用的角色时同步清除其导航选择，避免默认选择的外键阻断清理。

这项实现覆盖平台/租户常规角色创建服务，不等同于工作流委托产生的受管技术角色或租户模板物化流程。IDEA 运行进程尚需加载新类，真实创建、重新读取及取消后编辑不回填的业务验收尚未完成。

新建角色本地真实验收已完成：2026-10-18 15:58:53 原 IDEA DEBUG 启动，npm dev 下 platform_admin 创建临时角色 `IT_NAV_INIT_OCT_R`（4094）。创建后四条显式 MENU 选择、revision=1、created_by=1481 均实际落库；配置权限重读呈现默认勾选。通过正式页面取消个人设置并保存，再编辑角色描述，重新打开配置权限，个人设置仍未勾选，未被初始化补回。随后通过角色删除接口清理，数据库核验 role、role_navigation_grant、role_navigation_revision、role_permission、role_assignment 均零残留；保留一条导航命令回执及正常审计。16 项定向测试、整应用构建通过。此次真实浏览器验收为平台侧，租户侧采用相同创建事务并由定向测试验证精确作用域写入，未将其记为租户 UI 实测。

租户 UI 验收补齐（2026-10-18）：沿用 15:58:53 启动的原 IDEA DEBUG(dev) 与 npm dev，同一内置浏览器切换 default/admin（TENANT/1）。通过角色管理新建 `IT_NAV_TENANT_OCT_R`（4095），数据库确认四条 MENU 选择分别为 1/3/12/13，revision=1、created_by=1，全部同租户。实际授权树四项默认勾选；取消个人设置并保存后修改角色描述，再打开授权树并点击重新读取，个人设置均保持未选中。数据库确认剩余三项、revision=2、跨作用域选择为0。最后通过正式角色删除流程清理；role、role_navigation_grant、role_navigation_revision、role_permission、role_assignment 残留均0，保留一条正常导航命令回执和必要审计。页面查询确认无临时角色后已重置查询。本次未改既有角色，未新增用户或权限策略。

### 2026-10-18 HTTP 准入与绑定目录收敛（本地读取验收通过）

本次采用 Spring Security 7.1.1 官方自定义 `AuthorizationManager` + `.access(...)` 接入方式：`DefaultSecurityConfig` 保留认证协议和 ERROR 的原顺序，业务请求统一交给 `PbacHttpBindingCatalog`。过滤链与 `CodeOwnedCarrierHttpBindingOwnership` 消费同一目录声明，不再各自维护逐模块 matcher/manager 对。目录未匹配、歧义或空裁决拒绝；入口准入成功只表示继续执行应用 PEP，不构成业务 ALLOW。

简单路由收敛为模块拥有的 `AccessControlHttpBindings`、`SchedulingHttpBindings`、`AuditHttpBindings`，使用公共 `HttpOperationBindings` 解析精确方法、路径与正整数对象 ID。共性认证与精确 PLATFORM/TENANT 准入由 `ScopeAdmissionAuthorizationManager` 复用。复杂对象映射、原始认证材料和认证期限检查保留专用实现，不把模块边界合并成业务 switch，也不把客户端传入的动作码作为授权依据。最终 PBAC、近期 TOTP、独立审批、租户隔离及提交时重验保持原有执行位置。

旧策略发布入口仅检查 PLATFORM 字符串，本次统一拒绝 PLATFORM 携带 tenantId/scopeId 的异常上下文；这是按既有精确作用域契约收紧，不声明逐输入完全等价。测试固定声明准入矩阵，覆盖真实 Session/Bearer 过滤链，不从被测目录生成全部期望。增量编译的孤立 HTTP `.class` 通过现有退休守卫按源码归属检查，避免删除源码后 IDEA 仍加载旧适配器。

官方参考：[自定义授权数据库或策略服务接入](https://docs.spring.io/spring-security/reference/servlet/authorization/authorize-http-requests.html)、[授权架构与委派](https://docs.spring.io/spring-security/reference/servlet/authorization/architecture.html)。这不是恢复此前标记“当前不采用”的 V4/CAM 整体重构方案。本次不调整数据库授权来源或发布策略，实际构建及运行证据在任务清单登记。

接入约定：已有声明模块新增接口时，在所属声明表加入一条 `exact(scope, method, path, executionPoint, resource)` 或 `ids(scope, method, template, executionPoint)`，复用该模块在 Catalog 的既有登记；只有新增模块才增加一次 Catalog 登记。复杂业务解析器返回 invocation 与显式 scope，避免再按动作名前缀推导作用域。执行点必须由所属模块注册并实际进入最终 PEP；增加固定的允许/拒绝测试，运行 Controller 唯一性测试及真实过滤链测试。无需新增同名 Manager/Metadata 对，也无需修改 `DefaultSecurityConfig` 的业务请求清单。

### 2026-10-18 凭据迁移适配器归位验证

原 boot 中三项跨上下文迁移移入 `tiny-platform-migration`，实现包改为 `com.tiny.platform.migration`，SQL/策略转换方法体不变，无旧包兼容类。保留现有 changeset 身份，精确登记旧校验和。12 项迁移测试及整应用构建通过，DDD 门禁通过。IDEA DEBUG PID 31477 于 22:48:47 启动，实际 SpringLiquibase 在 dev/tiny_web 校验成功、Run=0；重启前后回执、凭据世代、安全版本、策略 head、历史执行时间和校验和一致。用户完成原账号 TOTP 后，npm dev 认证审计与个人设置正常，`/self/identity/credential`、`/self/identity/profile`、`/self/identity/totp`、`/self/security/status` 与认证审计列表/汇总均 HTTP 200，菜单条件读取 304。未重放已执行迁移、未变更密码/TOTP、未新增测试业务数据。本轮证明模块归位及已迁移 dev 升级启动，不冒充新空库迁移验收。

### 2026-10-18 剩余 HTTP 准入复核（二次收敛，本地读取验收通过）

复核基线为 `adapter.web.pbac` 的 6 个 `*AuthorizationManager`、32 个 `*HttpMetadata`，不是 application/domain 中的动作目录。二次收敛后为 2 个具名准入 Manager、30 个 HTTP Metadata；`PbacHttpBindingCatalog` 本身也实现 AuthorizationManager，因此按接口实现计数是 3 个，不能漏计目录。53 个绑定分组保持不变，执行点名称、对象键、最终 PEP 及数据库授权未调整。

- `NativeExport` / `NativeDemoUsage` / `NativeAvatarEntry` / `NativeIdentityEntry` 四个 Manager 合并为 `RequestCredentialAuthorizationManager`：共同验证认证主体、REQUEST 原始凭据、相同主体与精确作用域。原 CurrentActorResolver 的 ID 解析已确认委托 CurrentSubjectIdentity，复用不改变主体来源。
- 显式 `DeadlineBoundary` 保留既有区别：导出/示例为 HTTP_AND_FINAL_PEP，头像/身份为 FINAL_PEP。后者不代表无需期限检查，原 `JdbcVerifiedCredentialFence`、`JdbcAccountSelfServiceFence` 和命令提交/输出检查点仍负责实际期限。未制造近期认证、续签凭据或把 HTTP 准入变成最终业务 ALLOW。
- `TenantBusinessAuthorizationManager` 删除：原重复工作流动作名单移除，作用域与每条执行点绑定一起声明，复用 `ScopeAdmissionAuthorizationManager`。引擎信息仅 PLATFORM；部署列表/删除、定义删除和租户用户读取仍仅 TENANT；原允许双域的工作流入口保持双域。不是按前缀推断未来动作权限。
- `OrganizationCommandHttpMetadata` / `OrganizationQueryHttpMetadata` 删除，改由 WorkforceHttpBindings 的 COMMAND / QUERY 两组声明复用精确路径与 Long ID 校验。模块对象策略没有进入通用解析器。

本次逐组保留依据及后续界限（列名省略 HttpMetadata 后缀）：

| 原 HTTP Metadata | 本次结论与保留依据 |
| --- | --- |
| OrganizationCommand、OrganizationQuery | 已改为 Workforce 模块声明，无旧类兼容。 |
| OrganizationAffiliation | 保留 unit/user 复合键以及双对象写入映射，不能用单个 ID 替代。 |
| NativeAvatar、NativeIdentity | 保留本人/他人对象及账号操作的精确映射；原始凭据准入已统一，身份入口的各自作用域显式返回。 |
| NativeExport、NativeDemoUsage | 保留 prepare/commit 与 UUID 输出任务映射、活动作用域执行点；凭据算法不再重复。 |
| ChainRunControl、SchedulingChainVersion、ExportTaskQuery | 保留路径决定的精确作用域与父/子对象投影；只解析事实，不裁决对象所有权。 |
| SchedulingRuntime、SchedulingDispatch | 保留执行日志、链、运行与节点的目标 ID 选择，读取与执行保持独立。 |
| NumberingBusinessFlow、NumberingRule | 保留业务类型/业务 ID 和规则编码/版本复合键，不降级为通用裸 ID。 |
| NumberingAllocation、NumberingGovernance、NumberingLedger、NumberingRegulatory | 小型固定领域映射，无独立认证算法；可在后续编号模块内部改为声明表，但不合并分配、账本、监管审批的最终权限。 |
| Carrier、Menu、UiActionNavigation | 保留独立载体命名空间、requirements/依赖与运行导航区别；不能按裸 ID 合并资源模型。 |
| PlatformDictionary、TenantDictionary | 公共 CRUD 外仍有平台 overrides 与租户 overlays/current/候选等不同契约；不建立可混用的全域字典管理器。 |
| TenantMembership、TenantBaselineSelection、TenantNativeEntry | 保留成员状态、模板版本选择和租户初始化工作流入口的不同对象语义。 |
| PolicyPublication、TokenInspection | 保留 UUID 提案和 Token 诊断入口；发布双方原始来源与独立审批仍由应用层执行，解析器不读取策略或凭据材料。 |
| IdempotentConsole、IdempotentMetrics | 保留规则/黑名单/记录与只读采样的领域枚举；无需分别新增 Manager。 |
| TenantBusiness、PlatformRoleApproval | 仍包含多个子领域的 HTTP 绑定，不能称为职责彻底单一。前者本次消除了重复作用域裁决；后者仍聚合平台用户、角色审批及目标租户治理。下一步适合按声明归属拆分，而不是再新增逐入口 Manager，或将目标租户复合 PEP 搬到路由层。 |

框架依据采用固定版本 [Spring Security 7.1.1 authorize-http-requests](https://github.com/spring-projects/spring-security/blob/7.1.1/docs/modules/ROOT/pages/servlet/authorization/authorize-http-requests.adoc) 的自定义 AuthorizationManager + `.access(...)`，以及 [7.1.1 授权架构](https://github.com/spring-projects/spring-security/blob/7.1.1/docs/modules/ROOT/pages/servlet/authorization/architecture.adoc) 的委派协议。框架不要求每个业务接口配一套类，也不保证组合器替项目完成“唯一绑定、歧义拒绝、最终对象 PBAC”。本次未引入 CAM 大重构或数据库可编辑执行点绑定。

验证：79 模块 reactor 构建成功，110 项定向测试通过（web 78、真实 DefaultSecurityConfig Session/Bearer 过滤链 17、控制器绑定唯一性 1、TOTP 控制器 10、用户真实控制器 4）。DDD 与旧授权/孤立编译类门禁通过。首轮误选的 ApiEndpointControllerMappingDriftIT 因沙箱禁止数据库连接未能执行，不计入通过；实际 dev 运行验证仍待原 IDEA DEBUG 重启。无数据库授权写入或临时账号/角色产生，不以本次测试替代完整业务端到端矩阵。

二次收敛运行补验（2026-10-18 23:06–23:08）：原 IDEA DEBUG PID 33577 于 23:02:34 启动成功，SpringLiquibase Run=0、Previously run=517；前端 localhost:5173 的 Vite 进程 PID 26516。platform_admin 既有登录会话实际访问个人中心、个人设置安全页、用户治理和角色管理正常；日志确认 GET /self/identity/profile、/self/identity/credential、/self/identity/totp、/platform/users、/sys/roles 均200，未设置头像的 /sys/users/current/avatar 返回204；无 Cookie 的 /sys/roles 返回401。退休源码/孤立编译类守卫再次通过。本轮只读，不创建账号/角色、不改授权/密码/TOTP，无业务测试数据待恢复；保留正常访问审计。此次证据限平台登录后的读取与匿名拒绝，不替代租户写入、导出及其他最终 PEP 的完整端到端验收。

### 2026-10-18 HTTP 子领域绑定拆分（实际运行验证未完成）

退休 TenantBusinessHttpMetadata、PlatformRoleApprovalHttpMetadata；分别归入 WorkflowHttpBindings、TenantUserHttpBindings、PlatformUserHttpBindings、RoleApprovalHttpBindings、TenantGovernanceHttpBindings。统一 PbacHttpBindingCatalog 从53组变为56组，继续复用现有两个具名 Manager。此次是 Web 适配层声明按职责拆分，不宣称完成物理 Maven 模块搬迁。

保持原 HTTP 方法、路径、执行点、对象键和逐入口作用域；目标租户成员复合对象键仍为 tenant:user。最终应用 PBAC、原始认证与 TOTP、独立审批和租户隔离不迁移到 HTTP 解析层。增加模块唯一归属、固定作用域拒绝、复合对象键/context-path 和非法ID测试。

113项定向测试通过（Web81、Boot32），79模块 reactor 构建成功，DDD与退休编译类门禁通过。IDEA自动重启未生效，仍是旧PID33577；坐标操作返回noWindowsAvailable，已请求使用原配置重启。不得把旧进程页面结果记为本次验证。未执行授权或业务数据写入，无测试数据待恢复。

2026-10-18 23:26–23:32 子领域拆分运行补验：用户重启原 IDEA DEBUG，日志确认23:26:57启动成功；npm dev 下 platform_admin 的用户治理、租户目录、角色审批列表和授权审计实际展示正常，/platform/users、/sys/tenants、/platform/role-assignment-requests 读取200。直接导航 /sys/users 被浏览器 ERR_BLOCKED_BY_CLIENT 拦截，未记为真实403，跨域拒绝现有证据为定向安全链测试。无业务写入和测试数据补偿项。

同轮修复 BasicLayout 将 !loaded 当作 loading 的状态错误：后端不可用导致授权运行态清空后，原页面无限显示菜单加载。现在仅实际 loading 显示加载动画；未加载成功且非请求中显示通用失败和重试，重试重新执行认证/安全/菜单引导，业务区仍阻断。15项前端定向测试通过，包括失败终止转圈、重试目标保持和验证成功恢复内容；实际授权审计恢复展示已核验。本轮未再次停止后端重现停机过程，失败状态由组件测试验证。

2026-10-18 23:35–23:37 真实隔离与停机补验（进行中）：在现有platform_admin浏览器会话通过同源fetch访问 /platform/users?page=0&size=1 返回200、/sys/users返回403，/sys/users/current确认PLATFORM主体1481。后端拒绝traceId=ecb557840219ec5ca973783f39f121a8。CDP捕获直接文档导航/sys/users失败的blockedReason=inspector、type=Document，属于验收浏览器导航拦截，不能等同业务API响应。未关闭该保护。

原IDEA DEBUG PID37141于23:36:50收到停止，9000无监听；原授权审计页真实显示“页面加载失败，请重试”，停机时点击重试仍阻断业务区且无持续spinner。截图/tmp/pbac-backend-stopped.png。自动Stop工具调用超时，实际由用户在IDEA停止。后续启动重试恢复和TENANT反向隔离仍待实测；本条不宣称全闭环。

23:38停机恢复续验：原IDEA DEBUG新PID38704于23:38:28启动。保持原失败页未刷新，点击“重试”实际请求/sys/users/current返回401（traceId=64ad13d407be9f519054b7d50c981502），随后跳转/login，符合内存Session重启失效；未停留在加载中。已使用default/admin完成租户密码认证，剩余租户正反向接口与登录后恢复待本人TOTP完成。

23:40 完成此次实际范围：用户完成default/admin TOTP，/sys/users/current确认TENANT、activeTenantId=1；同一正常Session查询/sys/users?page=0&size=1为200（traceId=728f25d68f010efa9c4369b960f02937），/platform/users为403（9fefdeba0f17a5ddc20224ef7128e8ab），/platform/role-assignment-requests为403（8f28c3bb611eece404c2251f7496b557）。/system/user真实展示租户用户列表（UI请求traceId=6083be08325b5e6fa532dc546de81fc1），截图/tmp/pbac-tenant-restored.png。此次补齐平台→租户及租户→平台的真实拒绝、实际停止IDEA后失败提示、原页重试进入认证和认证后业务恢复。重启造成内存Session失效，故恢复包含正常登录/TOTP，不宣称原Session跨重启存活。未修改权限、角色、成员或数据库测试记录；只保留正常登录/访问审计。临时Network观察已关闭。

### 2026-10-18 HTTP 解析复用（实际范围已补验）

HTTP Metadata 的 servlet/context-path 解析统一使用 HttpOperationBindings.path；菜单、载体、平台/租户字典及类型化路由复用规范正整数 Long ID 校验。TenantMembership 的八个入口改为同源类型化 Route 声明，由 PbacHttpBindingCatalog.declaredBinding 同时取得执行点、对象键和 TENANT 约束。保留导出字符串键、策略 UUID、编号 Integer 键及链版本复合键的领域规则；不新增 Manager，不迁移最终应用 PBAC、原始认证/TOTP、独立审批或租户隔离职责。

115 项定向测试通过（Web83、Boot32），日志 /tmp/pbac-http-parser-confirm.log。中间一次构建因测试运行时 ClassNotFound 失败，随后同一顺序 reactor 命令重跑通过；不将中间失败记为通过。原 IDEA DEBUG 已触发重启，新 PID40578 于23:50:20开始启动，实际登录后接口补验尚未完成。本轮无业务数据或授权写入。

2026-10-18 23:51–23:53 本轮 HTTP 解析收敛实际补验完成：原 IDEA DEBUG PID40578 于23:50:54启动成功，npm dev PID26516/5173。default/admin 的 TENANT 会话实际展示 /system/user 用户列表，GET /sys/users?page=0&size=1 为200（d2fd8395fa180cf01cb4ff0664501892），/sys/menus/tree为200；/platform/users和/platform/role-assignment-requests均403。/sys/tenant-memberships 的0、01、9223372036854775808对象ID均403。合法成员列表入口通过HTTP绑定后由最终PBAC以 Current membership list authority required 拒绝（416364076d440bed561174a667dc86a2）；不能把此项记为成员列表允许用例，也未为验收追加权限。

切换platform_admin并由用户完成本人TOTP后，角色页真实展示正常；/platform/users为200（c7c69521adada4bb86ec393a04a9bf65）、/sys/roles及/sys/menus/tree为200。反向/sys/users为403（52da865cecd3215bb99f8db6013febd3）、/sys/tenant-memberships为403（772545594e0c5a973e7ba649973dc8bc）；/sys/menus/{id}/requirements分别使用0、01、9223372036854775808均403（溢出样本fed93b6ec1c5482177452c68e07d5a0b）。响应与实际后端请求日志核对；无授权、角色、成员或凭据写入，无新增业务测试数据待清理，保留登录/访问审计。此轮为HTTP解析、正常读取及作用域拒绝验收，不替代所有领域写入或成员生命周期允许链验收。

### 2026-10-19 HTTP 原生入口与目录拒绝复核

双 worker 复核发现六类原生 Metadata 仍直接读取 requestURI，未覆盖 context-path；部分数字对象键只校验位数，仍可接受 Long 溢出值。本轮 NativeAvatar、NativeIdentity、NativeDemoUsage、NativeExport、TenantBaselineSelection、TenantNativeEntry 统一复用 HttpOperationBindings.path，Long 对象入口复用 positiveLong，保留 UUID、作用域、执行点及凭据语义。

CodeOwnedCarrierHttpBindingOwnership 移除 resolve 前置判断，直接调用目录 authorize，让未知和歧义绑定统一拒绝，避免歧义先抛出普通运行时异常。两处 Controller 集成测试改为与生产一致的 anyRequest().access(catalog)，不再由旧 resolver matcher 提前筛选。未新增 Manager，最终应用 PBAC、TOTP 和独立审批不变。

顺序 reactor 测试 136 项全部通过、无跳过（Web86、Identity Web14、Boot36），日志 /tmp/pbac-native-binding-review.log；退休授权运行态门禁通过。新增测试覆盖 context-path/servletPath、规范 Long ID、UUID 方法约束及真实 MVC 载体未知/歧义拒绝。IDEA 自动重启未生效，仍是 PID23677，故尚不宣称新代码实际运行验收完成。未写入业务或授权测试数据。

保留的维护性缺口：PlatformUserHttpBindings、RoleApprovalHttpBindings、TenantGovernanceHttpBindings 仍存在重复正则/数字解析，但已拒绝 Long 溢出；后续可在保持对象键与模块职责的前提下改为类型化声明。调度复合对象键、导出字符串键、策略 UUID 等为必要领域差异，不应机械合并。ScopeAdmission 与 RequestCredential 两类 Manager 分别承担作用域和原始凭据准入，不能以减少类数量为由取消后者的期限检查。

15:52 实际补验：用户重启原 IDEA DEBUG，新 PID26939 于15:51:04启动成功，前端5173由Node PID20261监听。当前 platform_admin/PLATFORM 浏览器会话工作台正常展示；同源请求本人资料 /self/identity/profile 为200、本人头像为204（当前无头像）、/platform/users?page=0&size=1为200；反向租户用户 /sys/users?page=0&size=1 为403。头像数字对象键0、01、9223372036854775808均403，溢出样本后端traceId=a60aceb827e18760f9b1af9f11604699。未改变授权、凭据或业务数据，无新增测试记录待清理。此次实际范围为新进程的平台读取及拒绝链；非根context-path、歧义目录和租户正向原生入口由本轮定向测试覆盖，不冒充实际部署或租户会话验收。


## 2026-10-27 正式角色来源生效模型（真实迁移已验证）

运行确认：实际SpringLiquibase已完成479/480，head14、868证明与回执、65未激活，历史13完整保留。API编辑、访问权限保存回读、409冲突拒绝无部分提交及草稿保留通过，测试配置已恢复。详见资源导航验收记录末节；下文计划数量现已获真实库核验。

新增 `pbac_source_authorization` 当前生效证明及不可变 receipt。角色来源读取须同时匹配 role_permission、条件修订/摘要、两类来源世代、目标作用域/动作/资源类型及 receipt；不存在或漂移则不产出可用来源。证明与用户可编辑条件采用独立编解码，不能在条件 JSON 中声明自己已生效。

正式角色新授予由同事务命令生成来源与证明；历史来源修改保留迁移限制，并追加回执、CAS替换当前证明。旧 PUBLISHED_ALLOW_COVERAGE_REQUIRED 阶段性拦截退出。PDP、SQL、导航和范围委派使用 typed SourceAuthorization；当前 DENY 与平台约束仍执行。账号基线及工作负载是独立来源协议，不能把它们的 ALLOW 盲删。

479 是一次目标绑定迁移：真实库/服务器、版本13文档、来源清单和正式命令回执须全部匹配；保留933条原来源，计划868条生效证明、65条未生效。版本14归档491条已证明的人类重复允许规则，保留105条独立规则，版本13保留原文。两项 API 读取来自已有正式授予回执，不新增 role_permission。未完成真实 SpringLiquibase/页面验收前不得把这些计划数量写成运行态结果。


### 2026-10-31：执行契约注册归属收敛（阶段记录，已由后续数据配置取代）

移除 `CodeOwnedMetadataCatalog` 集中动作清单与同义重复兜底。十个业务契约模块以纯 `OperationContractProvider` SPI 提供唯一模块贡献，运行态、正式迁移及离线初始化统一经 `OperationContracts` 严格聚合；重复模块、动作或执行点均拒绝。独立编号宿主仅依赖纯业务 API 获取完整发布策略类型，不因类型可发现而推导其他业务处理器已安装。

必要的 Metadata 仍保存动作常量、对象属性类型与最终执行点，不以资源管理配置替代对象 PEP。HTTP 绑定继续核对实际 MVC handler，未扩大授权或修改账号。完整契约基线、测试及在线验收见 `docs/acceptance/operation-contract-ownership-20261031/README.md`。


### 2026-10-31：Metadata 授权配置数据化（当前实施）

79份Metadata及PolicyPublication不再声明客户权限码，仅保留稳定执行点、可信对象事实、类型契约及显式配置查询。十个ExecutionContractProvider不贡献权限/ALLOW；operation_definition、operation_execution_binding、operation_configuration_head提供实际运行配置。系统账号基础权益从account_baseline_head/rule读取，原Java基线规则删除；当前有效账号资格及必要凭据协议仍由业务实现验证。

485以411动作/520执行点及4组24条基线规则等价转换，不授予角色、不激活历史来源。运行态无Java/JSON兜底；早期历史迁移使用独立冻结输入，不依赖尚未建立的新表。当前配置在既有策略发布的JSON提案中作为schema2 configurationChanges治理，保留schema1历史读取，现有独立审批、源证明、事务发布及审计保持。读取完整当前配置仅产生草稿，不自动提交。

治理变更必须验证执行契约、原修订号及摘要；发布同事务推进policy epoch并记不可变回执。权限动作的已用来源/历史/验证/工作负载引用不能靠重新映射重解释，模板适用性扩大没有执行作用域能力证明时明确拒绝。此边界不代表支持任意跨业务或跨作用域改绑。对象条件、显式拒绝、撤权检查及凭据协议不弱化。实际测试与迁移验收状态见docs/acceptance/metadata-data-configuration-20261031。
