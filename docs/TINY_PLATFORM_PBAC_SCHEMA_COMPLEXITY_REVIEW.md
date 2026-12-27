# PBAC 表结构复杂度评审与上手地图

> 文档治理状态：架构评审 / 上手地图；分支：`sb4`；评审日期：2026-12-10。
> 目标语义见[PBAC 目标设计](./TINY_PLATFORM_PBAC_TARGET_DESIGN.md)，当前基线见[授权模型](./TINY_PLATFORM_AUTHORIZATION_MODEL.md)，
> 分层契约见[分层摘要](./TINY_PLATFORM_AUTHORIZATION_LAYERED_MODEL.md)，读取顺序见[授权文档统一入口](./TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md)。
> 本文只做**静态结构盘点与认知成本评审**，不改变运行时授权语义、不构成实施授权。
> 与[单据审批模型不变量清单 §17](./TINY_PLATFORM_DOCUMENT_APPROVAL_MODEL_INVARIANTS_DRAFT.md)
> 的流程 / PBAC 治理裁决无冲突：未新增、未回退任何部署通道或兼容入口，未改写历史证据。

---

## 0. 结论先行

`pbac_` 前缀的表确实有 70 张，学习成本也确实高，但两个常见判断都不成立：

1. **「70 张 PBAC 表」不成立**。`pbac_` 不是模块边界，而是「经过 PBAC 治理轨改造过的写命令」的命名空间。70 张里只有 **17 张**属于授权 / 策略本体，另外 **53 张**是导出、头像、TOTP、工作负载身份、身份改密、一次性迁移等外围域。
2. **「RBAC3 + ABAC 结合导致 70 张表」不成立**。教科书形态十张表足够。多出来的复杂度来自四个与 RBAC3 / ABAC 正交的维度：授权来源可证明、策略不可变发布、命令幂等可重放、多租户双层 + 历史迁移。

单次鉴权的数据库读路径只有 **`pbac_policy_head` + `pbac_policy_release` 两张表**。上手闭包是「2 张表 + 3 个概念（release / source proof / command receipt）」，不是 70 张。

**一句话**：如果目标只是「RBAC3 + ABAC 能鉴权」，这套表是过度的；如果目标是「每次授权都能证明来源、可重放、不可篡改、可定位到任意 epoch」，复杂度基本必然，只是其中约 30~35 张属于可降低的偶然复杂度（命名污染 + 回执复制 + 迁移遗留），且它们不参与读路径。

---

## 1. 盘点口径与数据来源

事实源：`tiny-platform-boot/src/main/resources/db/bootstrap/schema-v614.sql`（当前 `sb4` 基线快照）。

| 指标 | 数值 |
|---|---|
| `CREATE TABLE` 总数 | **244** |
| `pbac_` 前缀表 | **70**（28.7%） |
| 不带 `pbac_` 前缀、但名称命中授权域的表 | **38**（按名称匹配的近似口径） |
| `*_receipt` 幂等回执表 | **23**（横跨各域） |
| `db/changelog/*.yaml` | 568 |
| 其中含建表 DDL 的 yaml | **114**（其余以权限 / 资源数据回填为主） |
| `db.changelog-master.yaml` 的 include | 594 |

**口径注意**：早期用「表名全小写下划线」正则统计会得到 231 张，漏掉 13 张大写表名（11 张 `QRTZ_*` + 2 张 `SPRING_SESSION*`）。本文统一按 `CREATE TABLE \`([A-Za-z0-9_]+)\`` 统计为 244 张。70 张 `pbac_` 全部小写，两种口径一致。

生产代码引用核对：遍历全仓 `src/main` 下的 `.java/.kt/.ts/.vue/.xml/.yaml/.yml`，排除 `src/test` 与 `src/main/resources/db/`，按单词边界匹配表名。**70 / 70 全部被引用**，不存在纯摆设的死表；且多数带 `FOR UPDATE` / `revision` CAS 语义。因此「减表」的收益是认知层的，风险是破坏可重放治理链。

---

## 2. 前缀不是模块边界：授权域实际跨两个命名空间

### 2.1 真实授权域 ≈ 55 张，不是 70 张

不带 `pbac_` 前缀的 38 张（RBAC3 约束、资源载体、执行点、菜单需求都在这一侧）：

```
role, role_permission, permission, role_assignment,
role_hierarchy, role_mutex, role_prerequisite, role_cardinality,
role_data_scope, role_data_scope_item, role_constraint_violation_log,
role_navigation_grant, role_navigation_revision, role_navigation_receipt,
role_navigation_lineage_receipt, standalone_role_action,
platform_role_assignment_request,
resource_backup, resource_carrier_archive, resource_operation_lock,
resource_dependency_prune_receipt, resource_lineage_repair_receipt,
resource_field_display, api_endpoint, api_endpoint_permission_requirement,
api_resource_binding, api_resource_execution,
menu, menu_api_dependency, menu_function_module_binding,
menu_permission_requirement, menu_usage_reference,
ui_action_permission_requirement,
tenant_membership_delegation_receipt, tenant_membership_delegation_revocation,
user_session, user_authentication_audit, authorization_audit_log
```

带前缀的 17 张（策略发布、grant 条件、源授权证明、委托、源版本）：

```
pbac_policy_head, pbac_policy_release, pbac_policy_consumer,
pbac_policy_proposal, pbac_policy_proposal_original_proof,
pbac_first_policy_intent, pbac_policy_governance_recovery_receipt,
pbac_grant_condition, pbac_grant_condition_receipt,
pbac_grant_condition_batch_receipt, pbac_grant_limit_receipt,
pbac_source_authorization, pbac_source_authorization_receipt,
pbac_source_authorization_migration,
pbac_delegation, pbac_delegation_claim,
pbac_authorization_source_revision
```

结论：**「授权域」≈ 17 + 38 = 55 张**，且两侧必须合起来看；只看 `pbac_` 前缀会漏掉 RBAC3 与资源载体，把前缀当模块又会误把导出 / 头像算进权限模型。

### 2.2 70 张按真实域拆解

| 域 | 张数 | 说明 |
|---|---:|---|
| 授权 / 策略本体 | 17 | 策略发布 7、grant 4、源授权 + 委托 5、源版本 1 |
| 原生导出子系统 | 12 | 作业 / 分片 / 产物 / 水位 / 下载 / 容量，与授权模型无关 |
| 身份 · 头像 · 权限转换 | 16 | 头像 4、原子权限转换 6、身份凭据 / TOTP / OAuth / 会话 6 |
| 租户 / 平台 / 角色初始化与基线 | 12 | 一次性初始化、评审人维护、provision intent / credential |
| 工作负载身份与授权源 | 9 | principal / grant / source 提案审批撤销 |
| 人策略治理回执 | 3 | human policy governance / self entitlement |
| 导航策略升级 | 1 | `pbac_navigation_policy_upgrade` |
| **合计** | **70** | 其中 23 张 `*_receipt` 横跨前五个域 |

这些外围表被统一挂 `pbac_`，是因为都复用了同一套「命令幂等 + 源授权证明 + 回执」写协议。命名把不同域焊在一起，是上手成本的第一来源，也是最容易消除的一层。

---

## 3. 复杂度来自四个正交维度，不是「RBAC3 + ABAC」

| 维度 | 解决什么问题 | 主要载体 | 是否 RBAC3 / ABAC 要求 |
|---|---|---|---|
| a. 授权事实 | RBAC3 五种约束（层次 / 互斥 / 前置 / 基数 / 数据范围）+ `grant_condition` 逐行编译成 SQL 谓词 | `role*` / `permission` / `resource*` / `api_*` / `pbac_grant_condition` | 是 |
| b. **来源可证明** | 「谁有权授这条权」：`generation` CAS、源授权证明、委托链、工作负载授权源 | `pbac_source_authorization*` / `pbac_delegation*` / `pbac_authorization_source_revision` / `pbac_workload_source*` | **否** |
| c. **不可变发布** | `head`(epoch 指针) + `release`(document / digest / actor)，提案审批、租户初始化、consumer 投影 | `pbac_policy_head` / `pbac_policy_release` / `pbac_policy_proposal*` / `pbac_tenant_policy_initialization` / `pbac_policy_consumer` | **否** |
| d. **命令治理** | `command_id` + `payload_hash` + `result_revision` + `FOR UPDATE` 重放幂等 | 23 张 `*_receipt` | **否** |

外加一次性迁移遗留（`pbac_conversion_*`、`*_migration`、`*_initialization`、`*_upgrade`、`*_transition`）。

b / c / d 都不是 RBAC3 或 ABAC 的要求，而是「可审计、可重放、不可否认」的要求。另注意：594 个变更集里只有 114 个 yaml 含建表 DDL，其余绝大多数是权限 / 资源数据回填——**学习成本的大头在数据语义，不在表结构**。

---

## 4. 成本是分形的：一次鉴权只读 2 张表

代码锚点：

- `tiny-access-control-jpa/.../pbac/JdbcPolicySnapshotSource.java` `load()`（L40–56）：
  `PolicyRelease release = releases.readActive()`，随后二次读 epoch 防止「加载事实期间发布态变化」；
  `release.compile(registry, capabilities)` 得到本次执行的策略。
- `JdbcPolicyReleaseStore.readActive()`：`SELECT epoch FROM pbac_policy_head WHERE id=1` + 按 epoch 读 `pbac_policy_release` 的 `document/digest/actor_id`。
- `SqlPolicyQueryCompiler.compile()`（L46–63）：把 grants / policies / constraints 编译成 SQL 谓词，
  「Object facts must come from row bindings, not query-wide constants」，下推到业务表逐行求值。
- `PolicyDecisionPoint.usesPublishedAllow()` 决定是否走已发布的 ALLOW 策略。

时序：

```text
pbac_policy_head (单行 epoch)
      → pbac_policy_release (不可变策略文档，内联 grants/policies/constraints)
      → release.compile() 编译为 SQL 谓词
      → 业务表行逐行绑定求值
```

一次请求**不** JOIN `role_permission` / `resource` / `api_endpoint`，**不**读其余 68 张。
`pbac_policy_consumer` 是发布投影的投递协议，`pbac_tenant_policy_initialization` 是租户只初始化一次的登记，二者都不参与单次查询的授权新鲜度判定（与设计文档既有结论一致）。

因此分形结论：新人需要背的是 L0（2 张表）+ L1（授权事实，跨前缀约 15 张）+ 三个概念；L2 以下只在改授权、发策略、排障回放时才需要。

---

## 5. 哪些是本质复杂度，哪些是偶然复杂度

**删不掉的（只要保留「策略不可变 + 来源可证明」两个约束）**：
`pbac_policy_head` / `pbac_policy_release`、source proof 一组、`pbac_delegation*`、 `pbac_grant_condition`、`pbac_authorization_source_revision`。

**可降低的（约 30~35 张）**：

1. **23 张 `*_receipt` 结构同构**：核心列都是 `command_id` + `subject_id` + `payload_hash` + `result_revision` + `created_at`，只是 domain 字段不同。属于模式复制而非领域必需，长期可收敛成 1~2 张通用命令回执表或 outbox 模式。
2. **`pbac_export_*` 12 张**：完整的原生导出作业子系统（prepared command / job / sheet / manifest / artifact / chunk / watermark / download / capacity / row revision / retention receipt），纯命名污染。
3. **一次性迁移遗留**：`pbac_conversion_*`、`*_migration`、`*_initialization`、`*_upgrade`、`*_transition` 长期留在主 schema 当包袱，应冷归档而非继续参与日常认知。

**但不建议现在动 schema**：70 / 70 全在生产代码被引用，且带 CAS / 幂等 / 审计链语义。改名或合并的收益是认知层的，风险是破坏可重放治理；单独为「减表数」做 migration 不划算。

---

## 6. 降成本建议（不碰运行时，按优先级）

1. **写「授权域地图」并按 L0–L5 分层**（本文即该地图的落地）：
   L0 读路径 2 张 → L1 授权事实（跨前缀 ~15 张）→ L2 策略发布 7 张 →
   L3 命令回执（一种模式，23 张横跨各域）→ L4 外围子系统 27 张 → L5 迁移冷区。
   文档成本远低于重构成本。
2. **建统一视图** `v_pbac_command_receipt` 覆盖同构回执表，让排障从「猜哪张表」变成「查一个入口」；只读，不改动写路径。
3. **新代码禁止给非授权域表加 `pbac_` 前缀**：导出用 `export_`、头像用 `avatar_`、TOTP / 凭据用 `identity_`。老表保持不动，避免破坏可重放治理。
4. **补两张时序图**（单次鉴权时序、epoch 发布时序）比让新人读 594 个变更集有效；专题验收里说明「本次改动落在哪一层」。
5. **合并 receipt 只搭下一次大规模重构的车**，不单独立项；届时需同步回执视图、幂等测试与归档清单。

---

## 7. 边界与禁区

- 本文是**静态盘点与评审**，不声明运行时安全，不替代 `scripts/platform/verify-pbac-doc-contract.py` 或验收测试。
- 不改变 `pbac_policy_head` / `pbac_policy_release` 的读写契约，不改变 `head` 单行 epoch 指针语义。
- 不触碰[不变量清单 §17](./TINY_PLATFORM_DOCUMENT_APPROVAL_MODEL_INVARIANTS_DRAFT.md) 的流程 / PBAC 治理裁决：单一部署通道、禁止重复部署已有运行版本的 key、空库初始化 runbook、兼容入口已下线的结论均保持不变。
- 历史证据（`postman/**`、`docs/acceptance/**`、`test-support/**`）与历史 `ACT_RE_DEPLOYMENT` 行不改写。
- 表数量随版本演进会变；本文数字锚定 `schema-v614.sql`，复核方法见第 8 节。

---

## 8. 复核方法

在仓库根目录执行以下只读统计，可复现本文全部数字（不连数据库、不改文件）：

```python
import re, glob
root = 'tiny-platform-boot/src/main/resources/db'
s = open(root + '/bootstrap/schema-v614.sql').read()
alln = re.findall(r'^CREATE TABLE `([A-Za-z0-9_]+)`', s, re.M)
pb = [n for n in alln if n.startswith('pbac_')]
print(len(alln), len(pb), len([n for n in pb if n.endswith('_receipt')]))
ys = glob.glob(root + '/changelog/*.yaml')
print(len(ys), len([f for f in ys if re.search(r'createTable:|CREATE TABLE ', open(f).read())]))
```

生产代码引用核对：遍历 `src/main` 下 `.java/.kt/.ts/.vue/.xml/.yaml/.yml`，排除 `src/test` 与 `src/main/resources/db/`，按 `\b表名\b` 计数；预期 `pbac_` 表命中 70 / 70。

---

## 9. 附录：70 张 `pbac_` 表完整清单（按域）

**授权 / 策略本体（17）**
`pbac_authorization_source_revision`, `pbac_delegation`, `pbac_delegation_claim`,
`pbac_first_policy_intent`, `pbac_grant_condition`, `pbac_grant_condition_batch_receipt`,
`pbac_grant_condition_receipt`, `pbac_grant_limit_receipt`,
`pbac_policy_consumer`, `pbac_policy_governance_recovery_receipt`,
`pbac_policy_head`, `pbac_policy_proposal`, `pbac_policy_proposal_original_proof`,
`pbac_policy_release`, `pbac_source_authorization`,
`pbac_source_authorization_migration`, `pbac_source_authorization_receipt`

**原生导出（12）**
`pbac_export_artifact`, `pbac_export_artifact_chunk`, `pbac_export_capacity`,
`pbac_export_dataset_watermark`, `pbac_export_download`, `pbac_export_job`,
`pbac_export_manifest`, `pbac_export_prepared_budget`, `pbac_export_prepared_command`,
`pbac_export_retention_recovery_receipt`, `pbac_export_row_revision`, `pbac_export_sheet`

**身份 / 头像 / 权限转换（16）**
`pbac_avatar_command_receipt`, `pbac_avatar_legacy_retirement`,
`pbac_avatar_prepared_budget`, `pbac_avatar_prepared_command`,
`pbac_conversion_batch_receipt`, `pbac_conversion_carrier_receipt`,
`pbac_conversion_grant_lineage`, `pbac_conversion_lock`,
`pbac_conversion_navigation_receipt`, `pbac_conversion_retirement_receipt`,
`pbac_identity_command_receipt`, `pbac_identity_migration_receipt`,
`pbac_oauth_client_format_migration_receipt`, `pbac_session_cutover_receipt`,
`pbac_totp_enrollment`, `pbac_verification_convergence_receipt`

**租户 / 平台 / 角色初始化与基线（12）**
`pbac_governance_reviewer_upgrade`, `pbac_initial_role_transition`,
`pbac_member_read_carrier_migration`, `pbac_platform_create_initialization`,
`pbac_platform_delete_initialization`, `pbac_platform_user_delete_receipt`,
`pbac_role_reviewer_initialization`, `pbac_role_reviewer_maintenance`,
`pbac_tenant_baseline`, `pbac_tenant_policy_initialization`,
`pbac_tenant_provision_credential`, `pbac_tenant_provision_intent`

**工作负载身份与授权源（9）**
`pbac_workload_governance_receipt`, `pbac_workload_grant`, `pbac_workload_principal`,
`pbac_workload_source`, `pbac_workload_source_approval_receipt`,
`pbac_workload_source_grant`, `pbac_workload_source_head`,
`pbac_workload_source_proposal`, `pbac_workload_source_revocation_receipt`

**人策略治理回执（3）**
`pbac_human_policy_governance_lifecycle_receipt`, `pbac_human_policy_governance_receipt`,
`pbac_human_self_entitlement_receipt`

**导航策略升级（1）**
`pbac_navigation_policy_upgrade`
