# 授权域标准化 / 规范化评审（架构 · 产品 UX · 测试）

> 文档治理状态：外部标准对照评审 / 差距清单；分支：`sb4`；评审日期：2026-12-10。
> 目标语义见[PBAC 目标设计](./TINY_PLATFORM_PBAC_TARGET_DESIGN.md)，当前基线见[授权模型](./TINY_PLATFORM_AUTHORIZATION_MODEL.md)，
> 分层契约见[分层摘要](./TINY_PLATFORM_AUTHORIZATION_LAYERED_MODEL.md)，读取顺序见[授权文档统一入口](./TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md)。
> 表结构与上手地图见[PBAC 表结构复杂度评审与上手地图](./TINY_PLATFORM_PBAC_SCHEMA_COMPLEXITY_REVIEW.md)。
> 本文只做**外部标准对照与成熟度评审**，不改变运行时授权语义、不构成实施授权、不新增裁决。
> 与[单据审批模型不变量清单 §17](./TINY_PLATFORM_DOCUMENT_APPROVAL_MODEL_INVARIANTS_DRAFT.md)
> 的流程 / PBAC 治理裁决无冲突：单一部署通道、禁止重复部署已有运行版本的 key、空库初始化 runbook、兼容入口已下线的结论均保持不变。

---

## 0. 结论先行

「标准化规范化产品」**不等于表少**。分水岭是三件事同时成立：

1. **语义可对照** —— 术语与组件切分能逐条对上外部规范，不靠项目内自造词汇解释；
2. **行为可解释** —— 有效权限是什么、从哪来、为什么被拒，都能答出来；
3. **变更可验证** —— 存在与实现独立的机器可读契约，并由 CI 门禁强制执行。

Zanzibar 用一张关系元组表支撑万亿级 ACL [R3]，本项目 `schema-v614.sql` 有 244 张表也能跑；**表数量不是规范化程度的判据**。

| 维度 | 成熟度 | 一句话判断 | 主要短板 |
|---|---|---|---|
| 架构 | **B** | 组件切分与策略版本化对齐 NIST / Zanzibar | 缺独立契约；新鲜度未按 API 敏感度分级；`pbac_` 前缀污染词汇表 |
| 产品 UX | **C+** | 前端一致性问题已系统性修复 | 缺有效权限解释器、试算与 403 语义 |
| 测试 | **B-** | 用例量与真跑强度领先 | 缺独立 oracle、BOLA 双主体夹具与发布门禁 |

评级是**规范化成熟度**，不是安全结论；本文不替代渗透测试、验收测试或 `scripts/platform/verify-pbac-doc-contract.py`。

三个维度的短板收敛到同一根因：**缺一份与实现独立、可被机器消费的授权契约**。补上它，同时补上「架构可对照」「UX 的数据来源」「测试 oracle」三处缺口，且**不需要改动任何表结构** —— 与上一份评审「先降认知成本、不改 schema」的结论一致。

---

## 1. 外部参照系

本文只引用外部规范与公开业界资料，不以项目内实现互为参照。编号在下文差距分析中复用。

| 编号 | 来源 | 核心要求 | 约束维度 |
|---|---|---|---|
| [R1] | [NIST SP 800-162《ABAC 指南》](https://nvlpubs.nist.gov/nistpubs/SpecialPublications/NIST.SP.800-162.pdf) | PDP / PEP / PIP / PAP / Context Handler 职责切分；**PAP 必须是「创建、管理、测试和调试」策略的 UI**；属性含义文档化；策略本身按对象保护；访问被拒要有沟通流程；缓存即陈旧窗口 | 架构 + UX |
| [R2] | [XACML 3.0 Core](http://docs.oasis-open.org/xacml/3.0/xacml-3.0-core-spec-os-en.html) / NIST NGAC | 参考架构、规则组合算法、Permit / Deny / NotApplicable / Indeterminate 四态 | 架构 |
| [R3] | [Google Zanzibar, USENIX ATC '19](https://www.usenix.org/system/files/atc19-pang.pdf) | 统一数据模型 + 配置语言；关系元组；**Zookie 新鲜度边界**；Check / **Expand（解释为何有权限）**；跨应用一致 UX | 架构 + UX |
| [R4] | [AWS 多租户 API 授权指导](https://docs.aws.amazon.com/prescriptive-guidance/latest/saas-multitenant-api-access-authorization/saas-multitenant-api-access-authorization.pdf) | 授权逻辑外部化到 Cedar / OPA；小而稳定的核心 API；统一词汇表；`tenant_id` 进 token 与策略上下文；TTL 与敏感度绑定 | 架构 + 测试 |
| [R5] | [RFC 9700 (BCP 240, 2025-01)](https://www.rfc-editor.org/rfc/rfc9700) | PKCE 全场景 + S256 + 降级防御、发送者约束、`aud` 限制、精确 redirect、弃用隐式 / 密码模式 | 架构 + 测试 |
| [R6] | [OWASP API Security Top 10 2023](https://owasp.org/API-Security/editions/2023/en/0x11-t10/) | API1 BOLA / API3 BOPLA / API5 BFLA；每个含对象 ID 的函数都要对象级检查；**写测试且失败不部署** | 测试 |
| [R7] | [OWASP 授权测试自动化 Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Testing_Automation_Cheat_Sheet.html) | 机器可读 authorization matrix（`roles` / `services` / `services-testing` 三节点）、每 POV 一个 test case、allowed / denied 期望码、失败定位到 service + POV + actual + expected、可渲染供审计 | 测试 |
| [R8] | [NN/g 渐进披露](https://www.nngroup.com/articles/progressive-disclosure/) + [复杂应用 8 准则](https://www.nngroup.com/articles/complex-application-design/) | 初始只显核心；**超过 2 层披露通常可用性差**；强信息 scent；减杂乱不减能力；主次信息不离开主屏 | UX |
| [R9] | [权限管理 UI 模式](https://identityforge.io/learn/permission-management-ui-patterns) | 必须回答四问：已分配什么 / **实际生效什么** / 从哪来 / 权威系统是否接受；界面不是授权证据；effective-access explainer、simulator、影响预估、直接 vs 继承区分 | UX |
| [R10] | [OIDF Conformance Suite](https://www.certification.openid.net/) | 外部一致性套件作为独立仲裁者，破除「自测与实现共享盲区」 | 测试 |
| [R11] | NIST SP 800-205（属性可信）/ SP 800-207（零信任）/ GB/T 43696-2024（国内零信任参考架构） | 属性来源可信度、持续验证、国内对标框架 | 架构 |

补充判据 [R1][R9]：AWS IAM Policy Simulator、Azure PIM、Zanzibar Expand 都是「可解释性」的成熟产品形态；NN/g 的 ≤2 层披露决定了「抽屉 / 侧栏」比「三级嵌套」更合适。

---

## 2. 判据与评级口径

「可对照 / 可解释 / 可验证」三条判据展开为可检查项：

- **可对照**：能否把 PDP、PEP、PIP、PAP、PRP 逐一指到具体类；策略版本能否指到单一 epoch；拒绝态能否映射到 Permit / Deny / NotApplicable / Indeterminate [R2]；术语是否跨模块一致 [R4]。
- **可解释**：给定一个用户和一个动作，能否回答「实际生效什么权限」「这条权从哪来」「为什么被拒」「换谁能做」[R3][R9]。
- **可验证**：是否存在实现之外的规格源；新增端点 / 字段 / 方法 / 租户维度时，是否**自动**产生应测组合；失败是否阻断发布 [R6][R7]。

评级口径：**B** = 主体对齐、有可指出缺口但无需重做；**C+** = 一致性已补齐、解释层缺失；**B-** = 执行强度足够、oracle 与门禁缺位。均非安全等级。

---

## 3. 架构维度（评级 B）

### 3.1 已符合

| 规范要求 | 项目对应 | 说明 |
|---|---|---|
| PDP / PEP / PIP / PAP 职责切分 [R1] | `PolicyDecisionPoint`、`SqlPolicyQueryCompiler`（PDP）；`TinyObjectAuthorizationManager`（Spring `AuthorizationManager<PbacExecutionService.Invocation>`，PEP）；`AuthorizationFacts`（PIP）；`PolicyProposals.vue` + 提案审批（PAP） | 组件可命名、可指到类 |
| 授权逻辑外部化、策略与业务解耦 [R4] | `pbac_grant_condition` 通用条件（恒真用 `{"kind":"constant","value":true}`）；`SqlPolicyQueryCompiler` 把条件编译成 SQL 谓词下推 | 不硬编码业务编码 / 租户条件 |
| 策略新鲜度显式建模 [R3] | `pbac_policy_head`（单行 epoch）+ `pbac_policy_release`（document / digest / actor） | 与 Zanzibar Zookie 同构；单次鉴权只读这两张表（见复杂度评审 §4） |
| 逐行数据隔离 / 防 BOLA [R6] | 「Object facts must come from row bindings, not query-wide constants」逐行绑定 | 列表 / 计数 / 详情 / 分页共用同一判据，天然行级隔离 |
| 会话与协议基线 [R5] | `user_session` + `user_token_security_state` + 认证作用域策略 | 已有会话安全版本与撤销能力 |

### 3.2 差距（按优先级）

1. **无与实现独立的机器可读契约**。`db/changelog` 共 568 个 yaml（含 master，业务 567），其中仅 **114** 个含建表 DDL；`db.changelog-master.yaml` 有 **594** 个 include 条目，各 yaml 内 `changeSet` 条目合计 **687**。绝大多数是权限 / 资源数据回填，**授权语义散在回填里**，审计要靠人读文档，无法被测试或外部仲裁者消费 [R1][R7]。
   > 口径说明：复杂度评审文档中的「594 个变更集」指 `include` 条目；本文按精确口径区分 include 与 changeSet。
2. **统一词汇表被前缀破坏** [R4]。`pbac_` 前缀卷入了导出、头像、TOTP、工作负载身份等 53 张非授权本体表（见复杂度评审 §2）；这是**规范化扣分，不是安全缺陷** —— 术语不跨模块一致，新人无法按命名空间判断职责。
3. **新鲜度未按 API 敏感度分级** [R4][R1]。当前按统一 `maxAge` / `validUntil` 设上界；高敏写操作与只读列表共用同一陈旧窗口，未把 TTL 与敏感度绑定。「缓存即陈旧窗口」应显式建模到契约层。
4. **会话与 release epoch 的绑定关系未写进契约**。`pbac_policy_consumer` 是发布投影的投递协议、`pbac_tenant_policy_initialization` 是租户只初始化一次的登记，二者**不参与**单次查询的授权新鲜度判定；但「会话重校验时是否必须对齐当前 epoch」在契约层没有成文规则，只能从代码推断。

### 3.3 组件 ↔ 规范映射

```text
PAP  策略提案 / 审批 / 编辑器        → PolicyProposals.vue, PolicyDocumentEditor.vue, PolicyConditionEditor.vue
PRP  不可变策略仓库                 → pbac_policy_head(epoch) + pbac_policy_release(document/digest/actor)
PDP  决策与编译                     → PolicyDecisionPoint + SqlPolicyQueryCompiler + JdbcPolicySnapshotSource
PIP  主体 / 资源 / 环境事实         → AuthorizationFacts、user_session、业务表行绑定
PEP  执行点                         → TinyObjectAuthorizationManager（门禁）+ 业务 SQL 谓词（数据）
缺口  Context Handler / 可解释 Expand → 无独立组件；拒绝态未透出结构化原因
```

---

## 4. 产品用户体验维度（评级 C+）

### 4.1 已做对

- 平台流程管理页签按 Camunda 因果链排布（`process_model` → `ACT_RE_DEPLOYMENT` → `ACT_RE_PROCDEF` → `ACT_HI_PROCINST` → `ACT_RU_TASK`），符合「系统与用户心智模型一致」[R8]；
- 流程定义名称 / 描述分列、草稿 1:n 用展开行而非嵌套表 —— 避免 NN/g 警告的 >2 层披露 [R8]；
- `computed(() => JSON.stringify([...]))` 稳定 watch 修掉内容区周期性自动刷新，主次信息不离开主屏 [R8]；
- 权限管理已有三个编辑器页面（`PolicyDocumentEditor.vue` / `PolicyConditionEditor.vue` / `PolicyProposals.vue`），PAP 的「创建与管理」形态存在 [R1]。

### 4.2 差距（按优先级）

1. **运行时 403 无语义**（最高优先）。`tiny-platform-ui/src/views/exception/403.vue` 的 `errorInfo` 只消费 `from` / `path` / `message` / `traceId` 四个 query 字段，描述写死为「抱歉，您没有权限访问该页面」；未定义[R1]要求的**被拒原因 / 你还能做什么 / 申诉或申请入口**三要素，也未区分[R2]的四态。
   - 观测口径：2026-12-10 运行时回归中，带会话探测已下线端点得到的是**空响应体 403**（携带 `denied-by=Authorization` 标记，门禁在控制器前拒绝）。该字面量在本次全仓 grep 中未命中源码，属**运行时观测值**，不作为源码结论；它说明问题在门禁层响应形态，而非前端页面渲染。
2. **缺即时试算 + expression trace + 发布影响预估** [R1][R9]。`SqlPolicyQueryCompiler` 已具备逐行谓词下推能力（复杂度评审 §4），但 `policies/` 下三个页面未命中 `simulate` / `试算` / `trace` / `影响预估` 等关键词；编译器能力未暴露到管理面。NIST 明确把「测试和调试」列为 PAP 的合规属性，而非可选增强。
3. **缺有效权限解释器 / provenance** [R3][R9]。`role_hierarchy`、`pbac_source_authorization*`、`pbac_delegation*` 都在，UI 未回答「这条权实际生效什么 / 从哪来 / 直接还是继承」。Zanzibar 的 Expand 与 AWS IAM Simulator 是这一能力的产品基准。
4. **草稿页与其余四页的分页行为不一致**。草稿页主表 `pagination=false`、无 `scroll.y`、分页非 sticky；其余四页有 `scroll.y=tableBodyHeight` + sticky 分页 + `showTotal` / `showSizeChanger`。违反「统一系统带来一致 UX」[R3][R8]；但简单套用固定 `scroll.y` 会与展开行形成嵌套滚动，需按 B 方案（抽屉 / 侧栏版本明细）一并设计。
5. **无「模拟某用户执行某动作」入口**（IAM Simulator / Azure PIM 形态）[R9]，排障只能靠真账号登录复现。

---

## 5. 测试维度（评级 B-）

### 5.1 强项

- 大量真实 MySQL 集成测试（`*MySqlIT`）、隔离空库完整真跑、幂等回执、epoch 发布与端到端 PBAC 用例；近期前端全量验证覆盖流程管理四页与 403 页面，非纯 MockMvc 空跑；
- [登录链路与权限模型测试矩阵](./TINY_PLATFORM_LOGIN_AUTHORIZATION_TEST_MATRIX.md)（178 行）已有明确分层：§1 范围与分层、§2.1 Script 门禁映射、§2.2 Session / Bearer 来源、§2.3 M4 读 vs 写、§2.4 CI 门禁映射（real-link）、§2.5 前端启动编排、§4 验收口径、§5 关联文档 —— 作为**人工执行清单**相当完整，也已有 CI 门禁映射意识。

### 5.2 差距

1. **矩阵不是 OWASP 意义的 pivot file** [R7]。178 行是给人读的执行清单，测试代码**不消费**它；新增端点 / 字段 / HTTP 方法 / 租户维度时需人肉补断言，无法自动派生应测组合。缺 `roles` / `services` / `services-testing` 三节点与「每 POV 一个 test case + allowed / denied 期望码 + 失败定位到 service + POV + actual + expected」。
2. **缺「双用户 × 双租户 + 对象 ID 重放」BOLA 夹具** [R6]。历史回归以单主体 + 补角色为主（如 3513 角色迁移），负向探针不成体系；API1 要求「每个含对象 ID 的函数都要对象级检查」，应成对构造跨租户 / 跨主体重放。
3. **规范校验器自身不过门禁**。`scripts/platform/verify-pbac-doc-contract.py` 当前有 2 条既存 FAIL：`PERMISSION_REFACTOR_PHASE_F_GRAY_REPORT.md` 与 `PERMISSION_REFACTOR_PHASE_F_GRAY_CHECKLIST.md` 前 500 字符内缺「历史 / 阶段记录（就地归档）」声明；已核对 HEAD 版本同样缺失、本次未改动这两文件，属**既存基线问题**，但「校验器自身失败却不阻断发布」与 [R6]「测试失败不部署」直接冲突。
4. **无策略差分 / 决策回归集**（`opa test` 式）：新旧 release 对同一批请求比对，验证发布不意外扩权或收权。
5. **协议侧无 [R5] 负向探针集合**：篡改 redirect、PKCE 降级、授权码 / refresh 重放、`aud` 越界等未成集。
6. **无外部仲裁者** [R10]：全部结论由项目内测试自证，自测与实现共享盲区。

### 5.3 现有矩阵 ↔ OWASP pivot 结构对照

| OWASP 节点 [R7] | 现有矩阵对应 | 缺口 |
|---|---|---|
| `roles`（POV 定义） | §2.2 Session / Bearer 来源、§2.3 M4 读写 | 无「双用户 × 双租户」POV 组合 |
| `services`（端点 / 动作清单） | §2.4 CI 门禁映射、§2.1 Script 门禁 | 由人工维护，非从注册端点自动派生 |
| `services-testing`（期望码） | §4 验收口径、§2 执行任务表 | 无 allowed / denied 结构化期望码，无失败定位四元组 |
| 渲染供审计 | §5 关联文档、§6 执行命令记录 | 人工记录，非由契约自动生成审计材料 |

---

## 6. 三维度收敛与最高杠杆

### 6.1 收敛关系

```mermaid
flowchart LR
    A["机器可读授权契约<br/>roles / services / services-testing<br/>POV + allowed·denied 期望码"] --> B["架构：语义可对照<br/>契约即外部规范锚点"]
    A --> C["UX：行为可解释<br/>解释器 / 试算 / 403 语义的数据来源"]
    A --> D["测试：变更可验证<br/>独立 oracle + CI 门禁"]
    B --> E["规范化程度提升<br/>不需要改动 schema"]
    C --> E
    D --> E
```

### 6.2 三件最高杠杆的事

| # | 动作 | 具体形态 | 验收判据（可复核） | 明确不做 |
|---|---|---|---|---|
| 1 | **把 178 行人工矩阵升级为机器可读 pivot** | `roles` / `services` / `services-testing` 三节点；每 POV 一条 case；allowed / denied 期望码；失败输出 service + POV + actual + expected；可渲染成审计材料 | 集成测试直接消费该文件；新增一个端点后自动产生应测组合，无需手写断言 | 不删现有矩阵，不改写历史执行命令记录 |
| 2 | **管理面补齐 PAP 合规属性** [R1][R9] | 有效权限解释器（provenance：直接 / 继承 / 委托）、即时试算 + expression trace、发布影响预估；复用 `SqlPolicyQueryCompiler` | 对任一 (用户, 动作) 能回答四问；试算结果与实际门禁决策一致 | 不改 `head` / `release` 读写契约；不新增授权来源 |
| 3 | **运行时 403 语义化 + 门禁闭环** | 拒绝响应带「原因 / 可替代动作 / 申请或申诉入口」；把矩阵 + 负向探针 + 双用户双租户 BOLA 夹具设为发布门禁；清零契约脚本 2 条既存 FAIL | 失败即阻断；门禁层不再返回空 403；校验器自身 PASS | 不放宽任何门禁；不给已下线端点加白名单；不回退 §17 裁决 |

### 6.3 顺序建议

先做 **#1**（一份契约同时补三处短板，且可与现有增量改动解耦），再做 **#3** 的门禁闭环与 403 语义（依赖 #1 提供 oracle），最后做 **#2** 的解释器与试算（依赖 #1 的 POV 定义，且是纯增量 UI 能力）。三者都不需要动表结构；若未来要做 receipt 合并，按复杂度评审 §6 的说法「只搭下一次大规模重构的车」，不与本轮混做。

---

## 7. 边界与禁区

- 本文是**外部标准对照与成熟度评审**，不声明运行时安全，不替代 `verify-pbac-doc-contract.py`、验收测试或渗透测试；[R1] 明确「缓存即陈旧窗口」，本文的评级不覆盖实际陈旧窗口测量。
- 不改变 `pbac_policy_head` / `pbac_policy_release` 的读写契约，不改变单行 epoch 指针语义，不改动单次鉴权读路径。
- 不触碰[不变量清单 §17](./TINY_PLATFORM_DOCUMENT_APPROVAL_MODEL_INVARIANTS_DRAFT.md) 的流程 / PBAC 治理裁决：单一部署通道、禁止对已有运行版本 key 重复部署、空库初始化只走治理轨、兼容入口已下线、`grant condition` 通用化、`Source` 仅 `SAVED_MODEL`、缺权限补角色而非绕过门禁，均保持不变。
- 不新增、不恢复 `/process/deploy*` 直传入孔；历史证据（`postman/**`、`docs/acceptance/**`、`test-support/**`）与历史 `ACT_RE_DEPLOYMENT` 行不改写。
- 外部资料为公开规范与业界实践的**对照基准**，不等于本项目已符合或必须全量实现；落地范围需另行评审，本文不构成实施授权。
- 数字锚定 `sb4` 分支 2026-12-10 静态快照；复核方法见第 8 节。

---

## 8. 复核方法

在仓库根目录执行以下只读统计，可复现本文的仓库内数字（不连数据库、不改文件）：

```python
import re, glob, pathlib
root = 'tiny-platform-boot/src/main/resources/db'
s = open(root + '/bootstrap/schema-v614.sql').read()
alln = re.findall(r'^CREATE TABLE `([A-Za-z0-9_]+)`', s, re.M)
pb = [n for n in alln if n.startswith('pbac_')]
print('总表 / pbac_ / receipt:', len(alln), len(pb), len([n for n in pb if n.endswith('_receipt')]))
ys = glob.glob(root + '/changelog/*.yaml')
print('yaml(含 master) / 含建表 DDL:', len(ys),
      len([f for f in ys if re.search(r'createTable:|CREATE TABLE ', open(f, errors='ignore').read())]))
print('master include:', len(re.findall(r'include:', open(root + '/changelog/db.changelog-master.yaml').read())))
print('changeSet 合计:', sum(len(re.findall(r'^\s*-\s*changeSet:', open(f, errors='ignore').read(), re.M)) for f in ys))
```

锚点核对（均为只读）：

- `tiny-access-control-spring/.../pbac/TinyObjectAuthorizationManager.java` —— PEP，实现 `AuthorizationManager<PbacExecutionService.Invocation>`；
- `tiny-access-control-jpa/.../pbac/JdbcPolicySnapshotSource.java` `load()` → `releases.readActive()`；
- `tiny-access-control-jpa/.../pbac/SqlPolicyQueryCompiler.java` —— 逐行谓词编译；
- `tiny-platform-ui/src/views/exception/403.vue` —— `errorInfo` 的四个字段；
- `tiny-platform-ui/packages/access-control-ui/src/pages/platform/policies/` —— 三个已有编辑器页面；
- `docs/TINY_PLATFORM_LOGIN_AUTHORIZATION_TEST_MATRIX.md` —— 178 行人工矩阵。

契约校验：`python3 scripts/platform/verify-pbac-doc-contract.py`。当前 2 条 FAIL 为 `PERMISSION_REFACTOR_PHASE_F_GRAY_{REPORT,CHECKLIST}.md` 缺历史声明，HEAD 版本同样缺失，属既存基线问题；本文与复杂度评审文档均自带「文档治理状态」标记并通过目标入口与相对链接检查。

---

## 9. 外部来源清单

1. NIST SP 800-162, *Guide to Attribute Based Access Control (ABAC) Definitions and Considerations* — https://nvlpubs.nist.gov/nistpubs/SpecialPublications/NIST.SP.800-162.pdf
2. OASIS XACML 3.0 Core Specification — http://docs.oasis-open.org/xacml/3.0/xacml-3.0-core-spec-os-en.html
3. Pang et al., *Zanzibar: Google's Consistent, Global Authorization System*, USENIX ATC 2019 — https://www.usenix.org/system/files/atc19-pang.pdf
4. AWS Prescriptive Guidance, *SaaS 多租户 API 访问授权* — https://docs.aws.amazon.com/prescriptive-guidance/latest/saas-multitenant-api-access-authorization/saas-multitenant-api-access-authorization.pdf
5. RFC 9700, *Best Current Practice for OAuth 2.0 Security* (BCP 240, 2025-01) — https://www.rfc-editor.org/rfc/rfc9700
6. OWASP API Security Top 10 2023 — https://owasp.org/API-Security/editions/2023/en/0x11-t10/
7. OWASP Cheat Sheet Series, *Authorization Testing Automation* — https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Testing_Automation_Cheat_Sheet.html
8. Nielsen Norman Group, *Progressive Disclosure* — https://www.nngroup.com/articles/progressive-disclosure/ ；*Complex Application Design* — https://www.nngroup.com/articles/complex-application-design/
9. Identity Forge, *Permission Management UI Patterns* — https://identityforge.io/learn/permission-management-ui-patterns
10. OpenID Foundation Conformance Suite — https://www.certification.openid.net/
11. NIST SP 800-205（属性可信）/ SP 800-207（零信任架构）/ GB/T 43696-2024（零信任参考架构）

---

## 附录 A：认证 → 授权 → 多用户协作运行方式（15 张范式表）

以下三图固化了上一轮对话中的运行方式说明，用于对照[R1][R3][R6]：这套链路**只需要十几张表**，与 `pbac_` 前缀下 70 张表的数量无关。

### A.1 认证：只产出可信主体

```mermaid
flowchart LR
    C["凭据<br/>credential"] --> V["校验 + 作用域<br/>PLATFORM / TENANT + tenant_id"]
    V --> S["会话状态<br/>session / token_security_state"]
    S --> O["可信主体 subject_id<br/>+ 作用域 + 会话有效性"]
    V -.-> L["认证留痕 auth_audit"]
    note1["不查角色 / 不查权限 / 不做 allow·deny"] -.-> O
```

### A.2 授权：四步求值，ABAC 条件编译进业务 SQL

```mermaid
flowchart TB
    P0["① 读取有效 release<br/>head(epoch) + release(document/digest)"] --> P1["② 取主体事实<br/>角色 / 作用域 / 环境 PIP"]
    P1 --> P2["③ 编译 grant_condition<br/>→ SQL WHERE 谓词（逐行绑定）"]
    P2 --> P3["④ 下推业务表逐行求值<br/>列表 / 计数 / 分页 / 详情共用判据"]
    P3 --> R["Permit / Deny<br/>（NotApplicable / Indeterminate 见 R2）"]
    note2["RESOURCE 事实必须来自行绑定<br/>而非查询级常量"] -.-> P2
```

### A.3 多用户协作：同一份 release，差异只在事实与行绑定

```mermaid
flowchart TB
    REL["同一份 release(epoch) + 同一条 SQL 形态"] --> A["用户 A：平台管理员<br/>作用域 PLATFORM"]
    REL --> B["用户 B：租户审批人<br/>作用域 TENANT t1"]
    REL --> Cc["用户 C：与 B 互斥角色<br/>受 role_mutex 约束"]
    A --> ROWS["同一张业务表<br/>逐行可见性由行绑定取值决定"]
    B --> ROWS
    Cc --> ROWS
    ROWS --> M["三种机制：角色关系（继承/互斥/前置/基数）<br/>委托（带期限与范围的临时转授权）<br/>逐行数据范围（同一表谁能看见哪些行）"]
```

范式表 ↔ 项目真实表名对照：认证 4 张（`user` / `user_auth_credential` / `user_session` / `user_authentication_audit` 等）、授权事实 7 张（`role` / `role_assignment` / `role_hierarchy`+`role_mutex`+`role_prerequisite`+`role_cardinality` / `permission` / `role_permission` / `api_endpoint_permission_requirement` / `pbac_grant_condition` / `role_data_scope`）、策略与协作 4 张（`pbac_policy_head` / `pbac_policy_release` / `pbac_delegation*` / `authorization_audit_log`）。项目把约束与 requirement 拆表后实表约 18 张 —— 仍是「十几张」。其余表按复杂度评审 §2 / §5 归入策略发布治理、命令回执与外围域，**不参与这三条链路的运行**。
