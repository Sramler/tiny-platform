# 单据审批模型：结构校验不变量清单（草案）

> **状态：设计已拍板（A），按第 7 节顺序分步落地。2a / 2b / 3 / 4 / 5 步均已落地；
> 第 6 步的模型侧、后端侧、前端属性面板均已落地**（canonical 升级到 v4 骨架、恢复
> `discardFlow` 逻辑删除出口、移除 `platform-reviewer-id` / `platform-candidate-role-id`
> 配置锚点、审批人只由部署模型声明、设计器里可按「处理用户 / 候选组」配置）。
> 后端门禁 **74 用例零失败**（第 12 节），前端定向单测 **6/6 通过**（第 13 节）。
> **运行态已用新 class 重启验证并收敛部署通道**（最新一次 2026-12-10 00:42 由
> IDE 重启，PID 61180，9000 LISTEN；启动日志 0 条 `STARTER-SB021`，
> `camunda.bpm.auto-deployment-enabled: false` 在该进程生效，见 §17.8；此前
> 00:27 为 PID 55981、23:47 为 PID 40986、21:16 为 PID 92509、18:37 为
> PID 43954、14:39 为 PID 72941，v6 自动部署、3513 待办 200、0 条启动异常）；
> §17 的 P0/P1 修复已在该重启后的运行时完成回归，见 §17.6；收敛后的完整回归
> 见 §17.8。库里唯一活跃 v4 实例按 14:33 拍板**不物理迁移**，靠
> `reviewerDeclaration()` 回退到带声明的 v6 生效。
> `assignee="3513"` 按 14:41 拍板**保留为示例默认值**（面板提示 + XML 注释已标注，
> 理由见 12.4 / 13.6）。仅剩 11.1 末尾死代码清单复核后的单项可选清理（见 12.5）。
> **拍板（2026-12-09 10:02）**：属性面板「指定人员」生成 `camunda:assignee`（选 A）。
> 已落地：2a（assignee / candidateUsers / `platform-role:<id>` 解析与部署期规则）、
> formKey 与 10.3 修订、2b（v4 骨架校验 SPI 按 processKey 分发 + 接入部署期门禁）、
> 第 3 步（`verifiesDefinition` 换 v4 骨架判据，59 用例 + 运行态 v3/v4 对照，第 9 节）、
> 第 4 步（assignment 校验职责前移到 `create` listener，第 10 节）、
> 第 5 步（删字节锁 + 收口双判据窗口 + 删 lifecycle/legacy 分支，第 11 节）、
> 第 6 步后端/模型（第 12 节）。
> 上位文档：[TINY_PLATFORM_BPMN_MODELER_DEEP_INTEGRATION_DESIGN.md](TINY_PLATFORM_BPMN_MODELER_DEEP_INTEGRATION_DESIGN.md)
> 本文只针对 `tiny_demo_usage_approval` 这一个流程，是上位设计第 10 章「校验门禁」在该流程上的具体化。
> 第 0–11 节的行号与实证锚定提交 `b96fde5b`；第 12 节起以当前工作区为准。实证对象为
> `processes/` 下各版模型、`DemoUsageApprovalWorkflowAdapter`、`ProcessModelBusinessValidationService`。

> **修订（2026-12-09 09:45）：收敛到 v4 主线。**
> 运行态实测：`ACT_RE_PROCDEF` 里 v1/v2/v3/v4 均已部署，但 `ACT_RU_*` 中
> `tiny_demo_usage_approval` **只有 1 个运行实例，且是 v4**；v1(6)/v2(1)/v3(1)/v4(3)
> 的其余 11 个都只是已完结的历史实例。因此**版本识别不再是 P0**，历史兼容从
> 「必须保留的运行时分支」降级为「可清理项」。本文其余部分按 v4 主线重写：
> 承重不变量 = v4 骨架，旧版本只作为清理/迁移对象出现。

---

## 0. 结论先行：v4 是唯一主线，字节锁只剩两个职责

`verifyDefinition`（adapter L327-348）把部署模型与 classpath 四份文件逐字节比对，
返回 `boolean lifecycle`。原本可视为三个职责：

1. **防篡改** —— 模型被改后拒绝执行（安全）。**仍需保留，但改由结构校验承担。**
2. **版本识别** —— `lifecycle` 决定提交/撤回走哪条代码分支。**当前运行态已无对象**：
   只有 v4 有活跃实例，v1/v2/v3 全是已完结历史，运行时不会再遇到它们。
   故该职责应连同 legacy 分支**一起删掉**，不需要显式版本标记（见第 2 节）。
3. **契约对齐** —— 保证 v4 模型里的节点 id、变量名与代码里的字符串常量一致（可运行性）。
   **这是 v4 主线真正要保的部分**，即第 1 节的全部内容。

另一个实证：`ProcessModelBusinessValidationService` **已经实现**（不是待办），
且已有部署前门禁 `/process/models/{id}/validate`。所以结构校验应**接入既有校验链**，
而不是在 adapter 里另写一个校验器。adapter 只保留「运行时最小校验」。
**2b 已按此落地**：新增 `WorkflowModelInvariantSource` / `WorkflowModelInvariantResolver`，
按 `process@id` 分发；`tiny_demo_usage_approval` 的 v4 骨架声明由独立
`DemoUsageApprovalModelInvariants` 组件提供，不写进 adapter。

**唯一基准模型**：`processes/demo-usage-approval-return-withdraw.xml`（v4）。
下文所有「承重」判定以它为骨架；其余三份是历史部署，不是校验基准。

---

## 1. 承重不变量（改动即坏，P0）

### 1.1 身份与部署属性

| 项 | 期望值 | 依赖 |
|---|---|---|
| `process@id` | `tiny_demo_usage_approval` | `KEY`（adapter L39），`verifyDefinition` L328 |
| `@isExecutable` | `true` | Camunda 部署前提 |
| `process@tenantId` | 与发起命令的 tenant 一致 | `verifyDefinition` L328 |
| `camunda:historyTimeToLive` | 当前为 `30` | 历史留存；变更需评估审计期限，不建议列为自由项 |

### 1.2 节点 id：代码用字符串硬查，改名即 rejected

| id | v4 结构 | 代码依赖 | 删/改后果 |
|---|---|---|---|
| `opened` | startEvent | 监听器 L370 | 开立被拒 |
| `awaitSubmission` | receiveTask | `activityId(WAITING)` L234；监听器 L376 | 提交时 signal 找不到 execution |
| `review` | userTask | `taskDefinitionKey(REVIEW)` L351；监听器 L402、L416 | 找不到待办任务 |
| `decision` | exclusiveGateway | 网关条件承载点 | 决策分支失效 |
| `awaitResubmission` | receiveTask | `activityId(WAITING_AFTER_RETURN)` L241 | 退回后重提走错 execution |
| `approved` | intermediateThrowEvent | 状态映射 L382、终态校验 L361 | 单据不落 APPROVED |
| `returned` | intermediateThrowEvent | 状态映射 L383、L361 | 单据不落 RETURNED |
| `withdrawn` | intermediateThrowEvent | 状态映射 L384 | 撤回后状态不回 OPEN |
| `withdrawRequested` | boundaryEvent@`review` | `messageEventReceived` L149/L164 | 审核中撤回失效 |
| `withdrawReturned` | boundaryEvent@`awaitResubmission` | 状态映射 L384 | 退回后撤回状态不回 OPEN |

**要点**：代码按 **id** 识别节点（历史上 v1 把终态写成 endEvent、v2+ 改成
intermediateThrowEvent，id 未变），所以清单约束 id 存在与出口正确，不约束节点类型。
`submitted`（v1 起点）不在 v4 骨架内，随 legacy 分支一起删（第 2 节）。

### 1.3 流程变量与网关条件

| 变量 / 条件 | 期望 | 依赖 |
|---|---|---|
| `documentDecision == 'APPROVE'` | 必须存在 | `DECISION` L46、网关 `approvedFlow`、历史 transition 同名（P0 契约） |
| `documentDecision == 'RETURN'` | 必须存在 | 同上，网关 `returnedFlow` |
| **不得新增 `documentDecision` 分支** | 只有 APPROVE / RETURN | 否则绕过 `REVIEW_DECISIONS` 白名单（adapter L51-55、L470-480） |
| `documentReturnReason` | 由监听器 `setVariable` 写入 | L410，网关不消费，属数据落点 |
| `documentDiscard` | **v4 无消费者，是死变量** | 见第 5.2 节，逻辑删除功能在 v4 上失效 |

v4 的 `decision` 网关**只有 APPROVE / RETURN 两条条件分支**；任何第三条
`documentDecision` 分支都必须被部署期校验拒绝。`WITHDRAW` 是 v1 旧语义，不进 v4。

### 1.4 消息与边界事件

| message name | 常量 | 用途 | 依赖 |
|---|---|---|---|
| `demo_usage_document_withdraw` | `WITHDRAW_MESSAGE` L43 | 审核中撤回 | boundaryEvent `withdrawRequested`，`attachedToRef=review`；L149/L164 |
| `demo_usage_document_withdraw_returned` | `RETURN_WITHDRAW_MESSAGE` L44 | 退回后撤回 | `messageEventSubscriptionName(...)` L149、`messageEventReceived` L164 |

**v4 修复要点（不能回退）**：`withdrawReturned` 必须是
`boundaryEvent attachedToRef=awaitResubmission cancelActivity=true`。
v3 曾把它写成 `intermediateCatchEvent`，导致退回后撤回路径失效——这正是 v4 存在的理由。

### 1.5 监听器：全部必须指向同一个 bean

`delegateExpression="${demoUsageApprovalWorkflow}"`，事件与节点绑定如下：

| 节点 | 事件 |
|---|---|
| `opened` | executionListener@`end` |
| `awaitSubmission` | executionListener@`end` |
| `review` | taskListener@`create` / `assignment` / `complete` / `delete`（四个必须齐全） |
| `approved` / `returned` / `withdrawn` | executionListener@`start` |
| `withdrawReturned` | executionListener@`end` |

监听器缺失不会在部署期报错，只会在运行期表现为「状态不推进」或「授权未校验」，
属于**最危险的静默失效**，必须列为部署期硬校验。

### 1.6 拓扑可达性（保证状态机闭环）

```
opened → awaitSubmission → review → decision
decision ──APPROVE──→ approved（终）
         └─RETURN───→ returned → awaitResubmission → review（重提）
withdrawRequested (boundary@review)            → withdrawn → awaitSubmission
withdrawReturned  (boundary@awaitResubmission) → awaitSubmission
```

校验要点：每个终态可达、每个等待节点有出口、`review` 有且仅有一个入口与一个出口到 `decision`。

---

## 2. 版本识别分支：直接删，不必显式化（清理项）

`lifecycle` 布尔值原本在 adapter 里控制四处分支（L197-199 提交、L159-164 撤回、
L172/L182 生命周期等待、L124/L142/L158 版本判定）。**但运行态只有 v4 活跃实例**，
`lifecycle=false` 的分支在当前库里已无可达输入，属于死代码。

因此**取消原草案的 `tp:lifecycleVersion` 方案**——为一个不存在的兼容需求引入模型扩展属性，
既增加 schema 负担，又会把「版本」概念重新写进模型。收敛后的清理范围：

| 清理对象 | 位置 | 说明 |
|---|---|---|
| 四份白名单文件对比 | `verifyDefinition` L331-344 | 换成 v4 骨架的结构校验 |
| `LEGACY_RESOURCE` / `REVIEWED_RESOURCE` / `RESOURCE` 常量 | L45-49 | 只保留 v4 一份基准 |
| `boolean lifecycle` 及其分支 | L124/142/158/172/182/197-199 | 全部按 v4 语义直写 |
| `"submitted"`（v1 startEvent）兼容 | L370 | 只认 `opened` |
| `WITHDRAW` 决策分支 | v1 网关 | v4 网关只有 APPROVE/RETURN |
| `if (instanceId != null && !lifecycle) throw rejected()` | L198 | 该限制只针对 legacy 实例 |

**前置条件（已实测满足）**：`ACT_RU_EXECUTION` / `ACT_RU_TASK` 中无 v1/v2/v3 实例，
也无挂起（suspended）实例。若将来在别的环境执行同一清理，必须先跑这句检查再删。

**历史数据不受影响**：单据流转历史读的是 `ACT_HI_*` 已落库记录与
`documentHistory`，activity id 是数据而非模型引用；删除旧模型副本不会让历史变不可读。
`ACT_RE_PROCDEF` 里 v1-v3 的旧定义是否物理删除，是数据库清理事项（有历史实例引用时
Camunda 会拒绝 deleteDeployment），**不与本次代码改造捆绑**。

**顺序约束**：必须先落地第 1 节的 v4 骨架校验（接入既有校验服务），再删字节锁；
否则会出现「锁已拆、门未补」的空窗。

**被漏掉的第二处依赖（第 8.5 节详述）**：`WorkflowDirectAssignment.verifiesDefinition()`
（adapter L318）指向同一个 `verifyDefinition`，被 `DirectAssignmentAuthority.definitions()` /
`owns()` 用来判定「哪些已部署定义算可信、可直指派」。字节锁因此不只是「流程能不能跑」的门禁，
还是 **PBAC 授权来源的可信根**。换成结构校验后，任何结构合规的模型都会被视为可直指派，
授权面随之扩大 —— 该 SPI 必须与锁同步改造，并在改造前后对比授权集合。

---

## 3. 允许变化的配置（属性面板的空间）

以下是本次改造要**放开**的部分，即「审批人由模型声明」：

| 设计意图 | 模型属性 | 平台动作 |
|---|---|---|
| 角色 / 候选组 | `camunda:candidateGroups` | PBAC 解析 `role_assignment`，产生候选任务 |
| **写死的人员（拍板 A）** | `camunda:assignee="3513"` | 引擎建任务时写入 assignee；PBAC `grant()` 直指派 |
| 运行时求值 | `camunda:assignee="${...}"` | 引擎求值后写入；平台侧保障非提交人 |
| ~~写死的多人候选~~ | ~~`camunda:candidateUsers`~~ | **第一版不支持**，校验服务部署期明确拒绝（第 8.6 节） |

按拍板 A，上位设计 10.3 已同步改为「候选组 **或** `camunda:assignee`」，
并明确第一版拒绝 `camunda:candidateUsers`；否则设计态本地规则会把合法模型判错。

**约束**（部署期校验，不是运行时才报；已按第 8 节 Camunda 7 官方语义修正）：

1. **只**禁 `camunda:assignee` 与 `humanPerformer` 共存 —— 这是 Camunda 引擎自身的唯一硬约束。
   `candidateUsers` 与 `candidateGroups` **允许共存**（官方明确 "can both be defined for the same
   User Task"）。`assignee` 与候选列表共存引擎也允许，但「有 assignee 的任务只出现在该人的
   个人任务列表」，候选列表被语义遮蔽 —— 平台侧定 warning 即可，**不宜定 error**。
   原草案「三选一」是与引擎语义冲突的过度约束，已作废。
   **平台第一版另有一条产品约束**：`candidateUsers` 一律 error（第 8.6 节拍板 A），
   原因是 PBAC 授权链不支持用户候选，与引擎是否允许共存无关。
2. 引用必须可解析：角色码能在当前 scope 查到、人员账号存在且有效。
   Camunda 引擎**不校验**用户/组存在性（官方："does not check whether a provided user is
   known by the identity component"），所以这条是平台必须补的门禁，不能指望引擎。
3. 运行时仍须校验 **不是提交人本人**（现有 `reviewer == command.actorId()` L276 的防自审），
   且在当前作用域有办理资格 —— 不能因为模型写了 id 就绕过 PBAC。
   官方常用范式 `camunda:initiator="starter"` + `camunda:assignee="${starter}"`
   会把任务直接派回发起人，**在本项目必须列为禁用范式**。

---

## 4. 与既有设计 / 实现的冲突点（需拍板）

这几条不是新问题，是**本次改造会撞上的既有实现**，必须先对齐：

| # | 冲突 | 实证 |
|---|---|---|
| 4.1 | **角色码命名不兼容** | 既有校验服务 `toRoleCode()`（L243-246）把 `candidateGroups` 转成 `ROLE_<GROUP>` 并查角色表，文档第 7.4.2 节约定 `ROLE_PLATFORM_ADMIN` → group `PLATFORM_ADMIN`。但单据 adapter 用的是 `platform-role:<数字 roleId>`（L209），`DirectAssignmentAuthority` L79/L155 也是按这个前缀 JOIN `role_assignment`。两种约定无法互通。 |
| 4.2 | **写死人员是校验盲区** | `UserTaskReference`（L293-299）只解析 `candidateGroups` / `formKey`，**没有 `candidateUsers`**；且 L88-90 在无 `tp:*` 元数据时，缺候选组只报 warning。即「只写 candidateUsers 的模型」既不被解析、也不校验人员有效性 —— 正是第 3 节第 2 条要补的缺口。 |
| 4.3 | **权限表达式已废弃** | 校验服务 L79-82 明确拒绝 `tp:startPermission` / `tp:approvePermission` / `tp:managePermission`，要求「迁移到 PBAC 策略」。所以审批权限不能写回 BPMN，模型只声明「谁」，不声明「有什么权限」。 |
| 4.4 | **formKey 会被校验链拦住** | 校验服务对每个 userTask 无条件检查 `formKey`（L95-102）：有 `tp:*` 元数据时是 **error**，无 `tp:*` 时是 **warning**（原草案写「立刻报 error」不准确）。但上位设计 10.2 规定「warning 默认阻断部署」，所以实际仍会拦；且无 `tp:*` 时还会额外产生「未声明业务元数据」「未配置候选组」两条 warning。2026-12-09 已在 `review` 节点补 `camunda:formKey="forms/document/review"`，formKey 缺失项消除；但无 `tp:*` 时「未声明业务元数据」「未配置候选组」两条 warning 仍在。 |

**第 4.1 的裁决方向已由运行态实证给出**：`DirectAssignmentAuthority.candidates()`
（L78-86）的 SQL 硬编码 `link.GROUP_ID_ = CONCAT('platform-role:', ra.role_id)`，
并要求 `t.ASSIGNEE_ IS NULL`、`t.OWNER_ <> actor`。因此若把单据改成 `ROLE_PLATFORM_ADMIN`
去对齐校验服务，PBAC 候选任务查询会全部落空、待办页变空、授权来源消失。
**应扩展校验服务认识 `platform-role:<id>`**（部署期门禁，改动小），而不是改单据去动运行态授权链。
详见第 8.4 节。

---

## 5. v4 主线：清理清单 + 一个真实功能缺口

### 5.1 可清理项（不再是兼容对象）

| 项 | 处理 |
|---|---|
| `legacy.xml`(v1) / `demo-usage-approval.bpmn`(v2) / `-reviewed.xml`(v3) | 删掉白名单引用与 `verifyDefinition` 里的字节对比；`ACT_RE_PROCDEF` 旧定义是否物理删除属数据库清理，另议 |
| `BpmnValidationHelper.fixBpmnValidationErrors` 兜底 | 改为「语义等价类」判定，不再做字节相等 |
| `bpmndi` / `*_di` 图形信息 | 纯展示，**完全忽略**，不构成不变量 |
| `isInterrupting` / `cancelActivity` 显式与否 | Camunda 默认值差异，属格式噪声，规范化后等价（v4 的 `cancelActivity=true` 语义仍须保留） |
| 代码里 `"submitted"` 与 `WITHDRAW` 分支 | 随 legacy 分支一起删 |

### 5.2 v4 主线上的真实失效：逻辑删除 `discard()`

静态实证（建议实跑一单确认）：`discard()`（L119-130）执行

```java
engine.signal(waitingExecution(engine, instanceId), Map.of("documentDiscard", true));
if (engine.createProcessInstanceQuery().processInstanceId(instanceId).count() != 0) throw rejected();
```

但 v4 的 `awaitSubmission` **只有一条出口** `awaitReview → review`，没有 `draftDecision` /
`discardFlow` / `discarded`，也没有任何条件消费 `documentDiscard`。signal 会把流程推进到
`review`，实例不结束 → `count() != 0` → 抛 `rejected()`。

Camunda 7 官方 Receive Task 语义确认了这一推断：无 `messageRef` 的 receiveTask 只由
`runtimeService.signal(executionId)`「继续」，signal **不消费变量**；变量只有在 outgoing
sequenceFlow 的 `conditionExpression` 里被引用才会生效。v4 那条出口无条件，故
`documentDiscard` 必然无人消费。官方对「按条件撤离等待态」的两种标准做法是
`messageRef` + `messageEventReceived`（本项目撤回路径已在用 boundary message），
或加一条带 `conditionExpression` 的网关出口 —— 后者正是 v2 `draftDecision` 的写法，
所以裁决 A 不只是「并回旧分支」，而是符合 Camunda 范式的修法。

即 **v4 上逻辑删除是坏的**，`documentDiscard` 是死变量（L199 提交路径还发 `false`）。
这是 v4 主线自身的功能缺口，比 v1-v3 兼容重要得多，应在本次改造中一并裁决：

| 选项 | 做法 |
|---|---|
| A | 把 v2 的 `draftDecision` + `discardFlow` + `discarded` 并回 v4，补齐逻辑删除 |
| B | 产品不需要逻辑删除 → 删 `discard()` 入口与 `documentDiscard` 相关代码 |
| C | 保留现状标记为已知限制（不推荐，会被后续误当成不变量继承） |

无论选哪个，`documentDiscard` 都不该继续作为「发了没人消费」的变量留在提交路径里。

---

## 6. 建议的校验分层

| 层 | 时机 | 内容 | 落点 |
|---|---|---|---|
| L1 模型准入 | 保存草稿 / 部署前 | 第 1 节全部 v4 骨架不变量 + 第 3 节**修正后**的互斥与引用可解析规则 + 第 4 节冲突项 | 复用 `ProcessModelBusinessValidationService` / `/process/models/{id}/validate` |
| L2 运行时 | 提交 / 审批 / 撤回 | 人员有效、非提交人、PBAC 授权、决策值白名单；**外加 assignment 校验职责迁移（8.3）** | adapter 现有逻辑 + 一处必要改造，非零改动 |
| L3 运行期状态推导 | 监听器回调 | 按 activity id 映射单据状态 | 保持不变 |

**原「版本识别层」已取消**：运行态只有 v4，理由见第 2 节，不再需要模型里携带版本标记。

**L2 不能「保持不变」（第 8.3 节）**：`assignment` taskListener 目前承担防自审与
「平台期望审批人 == 任务实际 assignee」两道校验，且依赖 `TaskService.setAssignee`
（adapter L211）在 adapter 取到 task **之后**才触发。模型改为声明 `camunda:assignee` 后，
官方 Task Listener 生命周期规定 assignment 事件在 `create` 之后由引擎立即触发 ——
此时 `invocation.taskId` / `invocation.reviewer` / `AuthorizedWorkflowTask.current()`
都尚未就绪，`notify()` 会直接 `rejected()`；L201 的 `getAssignee() != null → rejected`
也会立刻拦下。因此这部分校验职责必须前移到 `create` listener 或平台侧显式校验，
「让模型生效」不是删一个 if 就完事。

**不要**把 L1 全部塞进 adapter：adapter 是业务流程实现，不是模型校验器；
既有校验服务已经有 error/warning 分级、scope 过滤和角色仓库注入，重复实现会分叉。

---

## 7. 决策记录与实施顺序（v4 主线版 · 2026-12-09 10:02 已拍板）

**所有决策已收口，不再有待拍板项：**

| # | 事项 | 结论 | 依据 |
|---|---|---|---|
| 1 | 属性面板「指定人员」 | **`camunda:assignee`（用户拍板 A）** | 第 8.6 节；PBAC `grant()` 直指派现成支持 |
| 2 | 逻辑删除 | **按 A 补一条带 `conditionExpression` 的网关出口** | 第 5.2 节 + 官方 Receive Task 语义 |
| 3 | 角色码 | **扩展校验服务认识 `platform-role:<id>`**（已落地） | 第 8.4 节 PBAC SQL 硬编码 |
| 4 | formKey | **已完成**（主模型 `review` 已补） | 上位设计 8.1 / 8.2 / 10.3 |
| 5 | assignment 校验职责 | **已落地：前移到 `create` listener**，保持两条上下文分支可用（第 10 节） | 第 8.3 节 |
| 6 | `verifiesDefinition` 可信根 | **以 v4 骨架校验结果为准**，不按 key 全放行 | 第 8.5 节 |

`candidateUsers` 第一版**不开放**：校验服务部署期明确拒绝（避免 PBAC 盲区）；
上位设计 10.3 已改为「候选组 **或** `camunda:assignee`」，并新增 assignee 共存 / 防自审 / formKey 三条规则。

**实施顺序**（与上位设计第 17 章一致，按 v4 主线 + 第 8 节增量）：

| 步 | 内容 | 状态 |
|---|---|---|
| 1 | 裁决逻辑删除（= A） | 已裁决，**代码仍待改**（需重部署 v4 + 迁移活跃实例，见 11.5） |
| 2a | 校验服务解析缺口：assignee / 拒绝 candidateUsers / `platform-role:<id>` + 单测 | **已完成**（本轮，32 用例通过） |
| 2b | v4 骨架校验 SPI（照 `WorkflowTaskDecisionSource` 模式按 processKey 分发）+ 单测 | **已完成**（本轮，51 用例通过） |
| 3 | 同步改造 `WorkflowDirectAssignment.verifiesDefinition()`，对比改造前后授权集合 | **已完成**（第 9 节，59 用例 + 运行态 v3/v4 对照） |
| 4 | 迁移 `assignment` listener 校验职责 + 单测 | **已完成**（第 10 节，68 用例 + 引擎探针 + 运行态对照） |
| 5 | **再**删 `verifyDefinition` 字节锁与 `lifecycle` / legacy 分支 | **已完成**（第 11 节，71 用例 + 模型声明 assignee 端到端 + 运行态对照） |
| 6 | 最后开放属性面板配置（candidateGroups / assignee） | **下一步** |

顺序不可颠倒：第 5 步之前必须先完成 2b/3/4，否则出现「锁已拆、门未补、授权面已放大」的空窗。
2a 只动 `tiny-access-control-jpa` / `tiny-workflow-spring` / 单测；后续补 formKey 时同时改了主模型，
并在字节锁白名单里保留改前字节快照（`demo-usage-approval-v2.xml`），使库中 v2 历史实例不失配。
2b 只动 `tiny-workflow-api`（SPI + Resolver + 单测）、`tiny-workflow-spring`（校验服务接线）、
`tiny-platform-boot`（v4 骨架声明 + 单测）；**未碰 adapter、字节锁判据、模型资源与运行态**。
骨架声明按 v4 基准校验 process 身份、10 个节点 id、10 条拓扑边、APPROVE/RETURN 两条网关分支、
两个 message、监听器 bean 与事件绑定、两个 boundaryEvent 的 attachedToRef；
`bpmndi` 图形信息与属性顺序忽略，故 `BpmnValidationHelper` 规范化后的等价模型同样通过。

次要项：`ACT_RE_PROCDEF` 里 v1-v3 旧定义是否物理删除，属数据库清理，与代码改造解耦。

---

## 8. Camunda 7 官方语义对照（2026-12-09 补充）

参考来源（Camunda 7.24 manual，与项目 `7.24.0-tiny-sb4-jackson3-01` 对齐）：

- [User Task](https://docs.camunda.org/manual/7.24/reference/bpmn20/tasks/user-task/) —
  assignee / candidateUsers / candidateGroups / 表达式 / task listener / IdentityService
- [Task Listener 生命周期](https://docs.camunda.org/manual/7.24/user-guide/process-engine/delegation-code/) —
  create → assignment → update → complete / delete 的触发时机
- [Receive Task](https://docs.camunda.org/manual/7.24/reference/bpmn20/tasks/receive-task/) —
  `runtimeService.signal()` 语义

### 8.1 对照表：草案里被推翻 / 补强的结论

| 草案条目 | 官方语义 | 项目实证 | 结论 |
|---|---|---|---|
| 第 3 节「三选一」 | `candidateUsers` + `candidateGroups` **允许共存**；唯一硬约束是 `camunda:assignee` 不可与 `humanPerformer` 共存 | — | **推翻**，改为只禁前者；共存定 warning |
| 第 3 节「引用可解析」 | 引擎 **不校验** user/group 是否存在（为对接外部身份系统） | `UserTaskReference`(L294-298) 无 `candidateUsers` 字段 | 平台门禁是必需项，不是增强项 |
| 第 3 节 表达式 | 官方一等公民：`${starter}`、`${ldapService.findManagerForEmployee(emp)}`、`candidateUsers="${ldapService.findAllSales()}"`（返回 String 或 `Collection<String>`） | adapter 目前读 yaml，无表达式 | 表达式是「运行时算人」的正解，但 `${starter}` 违反防自审，须禁用 |
| 第 4.4 formKey | `camunda:formKey` 是原生属性；7.24 另有 `formRef` / `formRefBinding` / `formRefVersion` | 校验服务 L95-102 按 `tp:*` 分级 error/warning；上位设计 10.2 warning 也阻断 | 「立刻报 error」措辞已修正；formKey 已于 2026-12-09 补齐 |
| 第 5.2 discard | signal 只「继续」，变量需被 outgoing `conditionExpression` 引用才生效 | v4 `awaitSubmission` 唯一出口无条件 | 静态推断成立，A 方案符合 Camunda 范式 |

### 8.2 官方四种指派形态与本项目落点

| 设计意图 | 官方 XML | 平台动作 | 本项目现状 |
|---|---|---|---|
| 一个固定的人 | `camunda:assignee="kermit"` | 引擎建任务时写入 assignee | adapter L211 `TaskService.setAssignee`，后置指派 |
| 几个固定的人 | `camunda:candidateUsers="kermit, gonzo"` | 引擎写 `ACT_RU_IDENTITYLINK`(USER_ID_) | **PBAC 不支持**（L78 `USER_ID_ IS NULL`） |
| 一个角色 / 组 | `camunda:candidateGroups="management"` | 引擎写 identitylink(GROUP_ID_) | adapter L209 `platform-role:<roleId>`；PBAC L79 支持 |
| 运行时求值 | `camunda:assignee="${...}"` / bean 调用 | 引擎求值后写入 | 未使用 |

官方示例里的 group 用业务名（`management`、`accountancy`），由 IdentityService 解析；
本项目按数字 roleId JOIN `role_assignment`，跨环境不稳定，但**不能单方面改** —— 见 8.4。
另据官方：有 assignee 的任务「不出现在其他人的任务列表」，只进该人的个人任务列表。

### 8.3 `assignment` 事件时序：最大的隐藏阻塞（新增）

官方 Task Listener 生命周期明确：

> The **assignment** event ... 1. When a task with an `assignee` explicitly defined
> in the process definition has been created. In this case, the *assignment* event
> will be fired **after the create** event.

即模型声明 `camunda:assignee` **会**触发 assignment listener（原担心「不触发」是错的），
但触发时机是「任务刚创建、create 之后」，早于 adapter 的 `submit()` 取到 task 与
设置 `invocation.taskId` / `invocation.reviewer`。项目 `notify()` 两条分支分别依赖：

- `AuthorizedWorkflowTask.current()`（PBAC `CLAIM` / `ASSIGN_CANDIDATE` 上下文，L396-398），
- `invocation.taskId` 与 `invocation.reviewer`（L420-421）。

模型声明 assignee 时二者都未就绪 → 必然 `rejected()`；且 L201
`if (task.getAssignee() != null) throw rejected()` 会先拦下。
**结论**：「让模型生效」必须同时迁移 assignment 校验职责，不能只删 L201。

（官方另有一条相关约束：在 TaskListener 内部用 `delegateTask.setAssignee(...)` 赋值
**不会**再触发 assignment / update 事件，这是为避免事件循环刻意设计的。）

**2026-12-09 第 4 步实测补证**：用真实 Camunda 7.24 部署一个声明
`camunda:assignee="8"` 的极简模型，探针记录到 `create=8 → assignment=8` ——
create 事件里 assignee 已可见，assignment 紧随其后，与官方语义一致。
因此把校验前移到 `create` 是正确落点，详见第 10 节。

### 8.4 角色码：实证给出单向答案

`DirectAssignmentAuthority.candidates()`（L69-86）SQL 要点：

```sql
JOIN ACT_RU_IDENTITYLINK link ON ... AND BINARY link.TYPE_=BINARY 'candidate'
  AND link.USER_ID_ IS NULL
JOIN role_assignment ra ON BINARY link.GROUP_ID_=BINARY CONCAT('platform-role:',ra.role_id)
WHERE ... AND t.TENANT_ID_ IS NULL AND t.ASSIGNEE_ IS NULL
  AND t.OWNER_ IS NOT NULL AND BINARY t.OWNER_<>BINARY ?   -- 防自审
```

外加 L69 `if (subject.tenant() != null ...) return List.of()` —— 候选组路径**仅支持 PLATFORM**。
所以 `platform-role:<数字 roleId>` 是运行态授权链的既定格式；若按草案原建议把单据改成
`ROLE_PLATFORM_ADMIN` 去对齐校验服务，`WorkflowTaskQueryExecutor` 的 personalInbox
（L85-89、L165-168）会拿不到 `directDefinitions` 与候选授权，待办页变空。
**应改部署期门禁（扩展 `toRoleCode()` L243 认识 `platform-role:<id>`），不改运行态 SQL。**

### 8.5 字节锁是 PBAC 的可信根（草案原漏项）

`WorkflowDirectAssignment.verifiesDefinition()`（adapter L318）→ 同一个 `verifyDefinition()`，
被 `DirectAssignmentAuthority.definitions()`(L40-45) 与 `owns()`(L47-50) 用来过滤
「哪些 `ACT_RE_PROCDEF` 版本算可信、可直指派」。因此字节锁承担的不只是防篡改：
它是 **personalInbox 合成授权来源的可信根**。改为结构校验后，任何通过 v4 骨架校验的
模型都会进入 `directDefinitions`，授权面从「四份白名单」扩大到「所有结构合规模型」。
改造时必须同步替换该 SPI 的判据，并在改造前后对比授权集合（尤其是属性面板开放后）。

### 8.6 「写死人员」与上位设计的冲突（新增，需拍板）

上位设计第 8.1 节把 `candidateUsers` / `candidateGroups` / `formKey` 列为第一批字段，
第 8.2 节明确「不使用 `tp:*`」；但第 10.3 节本地规则写的是
「用户任务若需要处理人，则**必须配置候选用户或候选组**」—— 不认可 `camunda:assignee`。

用户已明确「设计的时候审批可能是角色 or 直接写死的人员」。两条实现路径各有代价：

| 路径 | 符合上位设计 | PBAC 待办 | 代价 |
|---|---|---|---|
| `camunda:assignee`（单人固定） | ❌ 与 10.3 冲突 | ✅ 走 `grant()` 直指派 | 需解 8.3 时序；需修改 10.3 规则 |
| `camunda:candidateUsers`（候选用户） | ✅ | ❌ L78 排除 USER_ID_ 非空 | 需扩展 SQL、授权来源与防自审谓词 |

**已拍板：`camunda:assignee`（A）**。因此后续要改的是 assignment 时序（8.3）与
上位设计 10.3 规则，PBAC 候选用户 SQL **不需要动**；`candidateUsers` 由校验服务在
第一版明确拒绝，待 PBAC 支持用户候选后再开放。

---

## 9. 第 3 步：`verifiesDefinition` 换判据（已拍板并落地，2026-12-09）

### 9.1 边界：只换「可信根」的判据，不拆锁

`WorkflowDirectAssignment.verifiesDefinition()`（adapter L321-328）是 PBAC 直指派的可信根，
被 `DirectAssignmentAuthority.definitions()`(L40-45) 与 `owns()`(L47-49) 调用。
**只改这一处**，新增私有 `verifiesSkeleton(definition, tenant)`；`verifyDefinition()` 字节锁本体
（L330-353）及其另外 6 个调用点（L113/127/145/161/200/298，即 `lifecycle` 版本识别）
**一个都不动**，那是第 5 步。模型资源、`DirectAssignmentAuthority` 的 SQL 与调用链也不动。

配套接线（照 `WorkflowTaskDecisionResolver` 的既有先例）：

| 文件 | 改动 |
|---|---|
| `WorkflowAutoConfiguration` | 新增 `WorkflowModelInvariantResolver` bean（`ObjectProvider<WorkflowModelInvariantSource>` → `orderedStream()`，L35-41 同款） |
| `ProcessModelBusinessValidationService` | 由「自己 new Resolver」改为注入该 bean；**保留单参构造器**兼容既有 13 个用例 |
| `DemoUsageApprovalWorkflowAdapter` | 注入同一个 Resolver bean，`verifiesDefinition()` 改调 `verifiesSkeleton()` |

这样部署期门禁与运行期可信根**共用同一份 v4 骨架声明**，不会出现两套规则漂移。

### 9.2 新判据（大白话：从「对指纹」改成「查关键螺丝」）

```
verifiesSkeleton(definition, tenant):
  definition 为空 / KEY 不符 / tenant 不符            -> false
  !resolver.declares(KEY)                             -> false   // 硬断言：换 process@id 不能绕过
  读 ACT_GE_BYTEARRAY 的部署字节 -> namespace-aware DOM 解析（禁 DOCTYPE / 外部实体）
  resolver.validate(KEY, doc) 错误列表为空             -> true
  任何读取 / 解析异常                                  -> false   // 安全默认，绝不抛到查询事务里
```

**不复用 `ProcessModelBusinessValidationService` 的通用校验**：运行时拿不到 `scopeType` /
`tenantId`，通用规则要查 `RoleRepository`，且 `tp:*` 元数据、表单注册中心等当前是 warning，
会把合法运行定义误拒。通用校验留在部署期 `/validate`，运行期只查骨架。

### 9.3 改造前后授权集合对比（本地库实测，2026-12-09）

集合定义：`DirectAssignmentAuthority.definitions(jdbc, tenant)` =
`{ ACT_RE_PROCDEF.ID_ | KEY_=tiny_demo_usage_approval ∧ TENANT_ID_<=>tenant ∧ verifiesDefinition(...) }`，
`owns()` 是同一判据的单点判定。它就是 personalInbox 合成 grant 的 `processDefinitionId` 全集，
决定**待办列表可见性 / 任务 complete 授权 / 已结束任务 `WorkflowTaskEnded` 信号**。

库里 4 个定义（tenant 均为 NULL），逐版跑 v4 骨架判据的实测结果：

| 版本 | PROC_DEF_ID_ 尾段 | 字节来源 | len | 改造前 字节锁 | 改造后 v4 骨架 | 差异 |
|---|---|---|---|---|---|---|
| v1 | `:1:6b476eb8` | `legacy.xml` | 2502 | ✗ 明确 `return false` | ✗ 16 错 | 一致（都拒） |
| v2 | `:2:f59fe771` | 改前主模型快照 `v2.xml` | 7368 | ✓ PREVIOUS 白名单 | ✗ 7 错 | **移出** |
| v3 | `:3:1d50482c` | `reviewed.xml` | 11750 | ✓ REVIEWED 白名单 | ✗ 2 错 | **移出** |
| v4 | `:4:dc2fd5fe` | `return-withdraw.xml` 规范化后 | 12027 | ✓ normalized 分支 | ✓ PASS | 保留 |

- **改造前集合 = {v2, v3, v4}；改造后集合 = {v4}。当前数据是收缩 2 个，不是放大。**
  （这是方案阶段库内 4 个定义的实测；落地后重启自动部署出 v5，运行态最终为
  `{v2,v3,v4,v5}` → `{v4}`，见 9.5。）
- v1 缺 5 个节点 / 2 个 message / 7 条边，网关还多一条 `WITHDRAW` 分支；
  v2 缺 `awaitResubmission`、`withdrawReturned`、`withdraw_returned` message 与 4 条边（没有退回重提+撤回返回）；
  v3 只有 2 个错 —— `withdrawReturned` 写成 `intermediateCatchEvent` 而非 `boundaryEvent`、
  且缺 `execution:end` 监听，正是 v4 修掉的那个 bug。骨架判据准确地只认 v4。

**8.5 说的「授权面放大」是规则层面，不是当前数据**：

| | 改造前 | 改造后 |
|---|---|---|
| 判据 | 部署字节 ∈ 6 份 classpath 白名单文件 | `declares(KEY)` ∧ 骨架 0 error |
| 新增一个合法模型 | 必须改 Java 代码加白名单字节 | 只要 `process@id=KEY` 且承重结构不变，**自动进入集合** |
| 图形坐标 / 属性顺序 / 格式噪声 | 改一个字节就拒 | 忽略（规范化等价模型也通过） |
| 审批人配置 `assignee` / `candidateGroups` | 改了字节即拒 | 允许变化，并**直接决定** `grant()` / `candidates()` 的授权面 |
| 换 `process@id` | 不匹配 `KEY_`，进不了候选集 | 同样进不了，且 `declares()` 硬断言再兜一层 |

结论：授权不再由「平台代码审定的字节」决定，而由「模型结构合规 + 谁能部署这个 key」决定。
第 6 步开放属性面板后，能在面板上改审批人的人，就在改 PBAC 直指派的授权面。因此 9.4 的
前置条件必须成立，否则这一步是把安全边界交出去。

**顺带查出一个分叉**：当前 canonical `processes/demo-usage-approval.bpmn`（7408，已补 formKey）
跑骨架是 **FAIL(7)** —— 它仍是 v2 骨架。第 3 步不会部署它，不阻塞；但第 6 步开放属性面板前
必须把它升级到 v4 骨架，否则 canonical 与唯一主线长期分叉。

### 9.4 兼容与风险

1. **双判据窗口**：第 3 步后，adapter 生命周期仍按字节锁（v2/v3/v4 都是 `lifecycle=true`），
   PBAC 只认 v4。这是有意的中间态，**第 5 步删锁时必须一起收口**，不能长期留。
2. **v2/v3 历史任务行为回归（已拍板接受）**：`WorkflowTaskCompletionExecutor.checkEnded` →
   `maySeeEndedTask` 用 `definitions.contains(procDefId)` 判定。v2/v3 移出集合后，这两个
   已完结实例的任务再被点开时不再返回 `WorkflowTaskEnded`，会落到 `AccessDeniedException`。
   v1 本来就不在集合里；活跃实例只有 v4，不受影响。
   建议**接受**：v2/v3 实例已完结、无待办，管理台列表走角色权限路径不受 personalInbox 集合影响；
   旧定义也不该继续享有「直指派可信」地位。若要保，得加一次性部署白名单，等于把字节锁换个地方
   留着，与第 5 步目标冲突。
3. 性能：`definitions()` 每次待办 / 完成查询对 4 个定义各读一次字节 + 解析 DOM，当前量级可忽略；
   需要缓存时按 `(definitionId, deploymentId)` 缓存布尔（Camunda 部署资源不可变），不要按 tenant 缓存结果。
4. XML 安全：字节来自 `ACT_GE_BYTEARRAY`，仍必须禁用 DOCTYPE / 外部实体，与 2b 校验服务同一套 parse 设置。

### 9.5 验收结果（2026-12-09 10:31–10:50）

- 定向门禁（`DemoUsageApprovalDefinitionTrustTest`, `DemoUsageApprovalWorkflowTest`,
  `DemoUsageApprovalModelInvariantsTest`, `WorkflowModelInvariantResolverTest`,
  `ProcessModelBusinessValidationServiceTest`, `ProcessModelServiceTest`,
  `ProcessModelTemplateRuntimeIntegrationTest`, `WorkflowModelDeploymentDispatchTest`,
  `DirectAssignmentAuthorityTest`）→ **BUILD SUCCESS，59 用例零失败**
  （boot 53 + api 3 + spring 1 + camunda7 2）。新测试 `DemoUsageApprovalDefinitionTrustTest` 6 例：
  v4 / normalized v4 通过；v1 / v2 / v3 / canonical 拒绝；key / tenant 不符、
  `declares=false`、null resolver、null / 畸形 / 抛异常字节一律 false；并断言
  改造前 `{v2,v3,v4}` → 改造后 `{v4}`。
- **完整 Spring 上下文启动测试 `TinyPlatformBootStartupTest` 失败，但与本次改动无关**：
  H2 缺 `pbac_policy_head` 表（`BadSqlGrammarException`），堆栈中没有任何 Resolver 相关
  bean 报错，该测试在 `b96fde5b` 之前就是历史失败项。改用真实 dev 后端重启验证接线（下条）。
- 真实 dev 后端用新 classpath 重启：`Started TinyPlatformBootApplication in 30.128 seconds`，
  日志无 `UnsatisfiedDependencyException` / Resolver 报错，health 401（需认证），
  `WorkflowModelInvariantResolver` bean 成功注入 adapter 与校验服务。
- 3513 登录 + `assignee=3513&status=assigned` 待办 → **200**（当前库无活跃单据任务，返回空页）。
- **运行态授权集合对照**（同一会话、同一 actor、同一已结束任务形状）：

  | 任务 | 定义 | complete 结果 | 含义 |
  |---|---|---|---|
  | `06a43f5e…` | v3 | **403** `Current native workflow authority required` | v3 已移出集合 |
  | `cbc539a2…` | v4 | **409** `WORKFLOW_TASK_ENDED`「该待办已结束」 | v4 仍在集合内 |

  与 9.4.2 预测的回归完全一致，直接证明新判据在运行态生效。
- **重启后库里新增 v5**：`tiny_demo_usage_approval:5:b2933f76…`，字节 = canonical 主 bpmn
  （7408 / md5 `5f72017f…`），是应用启动时自动部署产生；骨架判据 **FAIL(7)**。
  因此运行态真实集合为：改造前字节锁 `{v2,v3,v4,v5}` → 改造后骨架 `{v4}`（收缩 3 个）。
  v5 同时证明「新部署不会自动放大授权面」这道防护确实起作用，也再次坐实 9.3 末的
  canonical 分叉 —— 第 6 步前必须把主模型升级到 v4 骨架。
- **未手动重新部署、未改库、未动模型资源**；v5 是应用启动自动部署，非本次代码写入。
- 改动文件（未提交 git）：`WorkflowAutoConfiguration`（新增 Resolver bean）、
  `ProcessModelBusinessValidationService`（注入共享 bean，保留单参构造器）、
  `DemoUsageApprovalWorkflowAdapter`（`verifiesSkeleton` + `parseSafely` + 8 参 `@Autowired` 构造器）、
  新增 `DemoUsageApprovalDefinitionTrustTest`。
  **字节锁 `verifyDefinition` 本体与 6 个 `lifecycle` 调用点一个未动**（第 5 步）。

### 9.6 拍板结果

用户 2026-12-09 10:36 拍板「两项都按建议来」：

1. **接受 v2/v3 移出授权集合** —— 已按此实现，运行态 v3 403 即预期行为。
2. **运行期判据只跑骨架 SPI，不跑通用校验** —— 已按此实现。

登记但不必现在拍：第 6 步前把 canonical 主模型升级到 v4 骨架（9.3 末，v5 已坐实）。
第 4 步（第 10 节）与第 5 步（第 11 节）均已于 2026-12-09 完成；按表继续：6 开放属性面板。

---

## 10. 第 4 步：assignment 校验职责前移到 `create`（已落地，2026-12-09 11:35）

### 10.1 改了哪几行

只动 `DemoUsageApprovalWorkflowAdapter.java` 三处，新增一个单测类：

| 位置 | 改动 |
|---|---|
| `submit()`（L210-240，改动落在 L222-239） | 删掉 `if (task.getAssignee() != null) throw rejected()` 硬拦；`invocation.taskId` 改为「create 已发布则复核、legacy 无 create 监听器则回退到后置发布」；指派拆成三分支：角色候选组 / 模型已声明 assignee（不再重复 `setAssignee`）/ 无声明（保持后置指派） |
| `notify(DelegateTask)` 分支 B（L494-501） | `create` 事件提前发布 `invocation.taskId`，并当场校验「平台期望审批人 == 模型 assignee + 非提交人」；`create` 只允许发生一次 |
| 新增 `verifyReviewerDeclaration(...)`（L522-529） | 静态纯函数，承载上述规则，便于不启引擎单测 |
| 新增 `DemoUsageApprovalAssignmentTimingTest` | 9 例：纯规则 3 例、listener 时序 5 例、真实引擎探针 1 例 |

**未动**：`verifyDefinition()` 字节锁本体与 6 个 `lifecycle` 调用点、`verifiesSkeleton()` 判据、
PBAC 分支 A（`active == null`）、模型资源、Spring 接线。

### 10.2 大白话：为什么非要移到 create

模型一旦在属性面板里写「处理用户 = 3513」，引擎建任务时会在 **create 之后立刻触发
assignment**（8.3 已实测）。原来 adapter 要等 `signal()` 返回、查到任务、才发布
`invocation.taskId` 并 `setAssignee()` —— 这时 assignment 早就来了，`notify()` 拿不到
taskId 直接判「越权」，流程挂掉；`submit()` 里那句「有 assignee 就拒绝」还会先拦一道。
所以不是删一个 if，而是把「这个人能不能审」的判定提前到 create 那一刻做。

### 10.3 一个必须兼容的历史事实

`processes/` 下 5 份模型里，**只有 `demo-usage-approval-legacy.xml` 的 `review` 节点没有
`create` taskListener**（其余 4 份都有，v4 骨架声明也把 create 列为必需）。第一版改造假设
「create 一定触发」，导致 3 个既有用例被拒。修成：

```java
if (invocation.taskId == null) invocation.taskId = task.getId();  // legacy 回退
else if (!Objects.equals(invocation.taskId, task.getId())) throw rejected();
```

这同时保住了「合规模型走新路径、legacy 走原路径」两条分支，且不放宽任何校验：
create 之前到达的 assignment 仍被拒（单测覆盖）。

### 10.4 验收实录（2026-12-09 11:31–11:34）

- 定向门禁 **BUILD SUCCESS，68 用例零失败**（boot 62 / api 3 / camunda7 2 / spring 1），
  含 `DemoUsageApprovalWorkflowTest` 5 例全绿 —— 真实 Camunda 引擎的
  SUBMIT / RETURN / APPROVE / WITHDRAW / 重提交状态机无回归。
- **真实引擎探针**（`engineFiresAssignmentAfterCreateWithAssigneeAlreadySet`）：部署声明
  `camunda:assignee="8"` 的极简模型，记录到 `create=8 → assignment=8`。
  实证 8.3 的官方语义在本 fork（Camunda 7.24）成立，且 create 时 assignee 已可见。
- 单测覆盖：合法/空/不一致/防自审/非 SUBMIT/非 review 节点、角色模式 + 模型声明冲突、
  create 重复、create 之前的 assignment 仍拒绝、无声明仍走后置指派。
- dev 后端用新代码重启成功（30.0 秒，health 401，无 bean 接线错误）；
  3513 待办接口 200；v3 已结束任务 403 / v4 已结束任务 409 —— 第 3 步判据未被破坏。
- 重启未产生新版本（库里仍 v1-v5），模型资源一个字节没改。

### 10.5 边界：这一步还不是「面板配置生效」

**当前 5 份模型全部没有声明 `camunda:assignee` / `candidateGroups`**，配置里也仍有
`platform-reviewer-id` 作为「平台期望审批人」的一致性锚点。因此：

- 第 4 步只证明「模型一旦声明处理人，时序不再误拒、校验能前移就位」，
  真实链路仍走「无声明 → 后置指派」的旧路径。
- **模型声明 assignee 的端到端链路在第 5 步后已跑通**：新增
  `DemoUsageApprovalModelDeclaredAssigneeTest` 部署一份字节全新的合规 v4 变体，
  `open → submit → complete(APPROVE)` 全链路通过（第 11 节）。
- 第 6 步开放属性面板时，还要去掉配置锚点，让审批人真正只由模型决定。

按表继续：**6 开放属性面板（含 11.5 的三项前置）**。

---

## 11. 第 5 步：删字节锁、收口双判据窗口（已落地，2026-12-09 11:52）

用户 2026-12-09 11:38「继续」= 直接动代码，未再单独出方案。

### 11.1 改了哪几行

只动 `DemoUsageApprovalWorkflowAdapter.java` + 测试；模型资源、Spring 接线、
`verifiesSkeleton()` 判据本体、`DemoUsageApprovalModelInvariants` 一个字节没动。

| 位置 | 改动 |
|---|---|
| 常量段 L51-59 | 删掉 5 个白名单常量（`LEGACY_RESOURCE` / `RESOURCE` / `PREVIOUS_RESOURCE` / `REVIEWED_RESOURCE` / `RETURN_WITHDRAW_RESOURCE`）；删 `Arrays` / `ClassPathResource` imports |
| `verifyDefinition()`（原 L404-427） | 整段逐字节比对删除，改为一行委托 `verifiesSkeleton(...)`；生命周期与 PBAC 直指派**共用同一判据**，第 9 节登记的「双判据窗口」就此收口 |
| `findDefinition()` | 从「取最新版本」改为「按版本倒序取第一个结构合规的定义」。库里 v5（canonical 主模型，v2 骨架，FAIL(7)）不会遮蔽合规的 v4 |
| `advance()` WITHDRAW 分支 | 删 `boolean lifecycle` 与 `if (lifecycle) ... else ...`，恒走 v4 的 message 中断路径；`Result(..., true)` |
| `submit()` | 删 `if (instanceId != null && !lifecycle)` 限制，恒走 `engine.signal()`；清掉无人消费的 `documentDiscard=false`；`Result(..., true)` |
| `definition()` | 改为判据 false 即 `rejected()` |
| `notify(DelegateExecution)` | 删 `"submitted"`（v1 startEvent）兼容，只认 `opened` |
| `DemoUsageApprovalWorkflowTest.EngineFixture` | 默认部署从 legacy 改为规范化 v4；改用 8 参构造器注入带 `DemoUsageApprovalModelInvariants` 的 Resolver（7 参是空 resolver，`declares()` 为 false 会全拒） |
| 3 个既有用例 | 按 v4 语义调整（详见 11.3） |
| 新增单测 | `DemoUsageApprovalModelDeclaredAssigneeTest`（2 例）+ 1 个 `v4DiscardIsBlocked...` 用例 |

**保留未删**（刻意，避免牵动 `Invocation` 状态机）：`Result.lifecycle` 字段
（`JdbcNativeDemoUsageRows.transitionHeld` L394 真实消费它，决定首次提交是否写
`OPEN_DOCUMENT` 绑定实例）、`notify(DelegateTask)` 的 `EVENTNAME_COMPLETE`/WITHDRAW
分支（v4 路径不可达的死代码）、`discard()` 里的 `documentDiscard=true`（逻辑删除 A 待改）。

### 11.2 大白话：拆掉这道墙之后什么变了

以前部署的模型必须和 classpath 里四份文件**逐字节一样**才被信任。属性面板改一个
审批人 → 字节变了 → `open()` / 提交 / 撤回全被拒。现在只查「关键螺丝」（节点 id、
连线、网关分支、message、监听器、process 身份），图形坐标、属性顺序、审批人是谁
随便变。**这就是「从写死到动态配置」真正落到模型的那一步**：面板里填的
`camunda:assignee` 现在能被后端吃下去并跑完整条审批链。

还有一层：以前生命周期判据（字节锁）和 PBAC 授权判据（骨架，第 3 步改的）是两套，
会不一致。现在两套合并成同一个 `verifiesSkeleton()`，不会再出现「流程能跑但待办
看不见」或反过来的分裂。

### 11.3 测试为什么也要改（不是掩盖回归）

`EngineFixture` 原来默认部署 legacy 模型，5 个用例里有 3 个专门测 legacy/v2/v3 的
「版本识别」行为。第 5 步删掉 `lifecycle` 分支后这些模型在新判据下本就不该被信任，
所以按 v4 主线重写：

| 原用例 | 改为 |
|---|---|
| `reviewedDeploymentKeepsOneInstance...`（断言 version=3） | `nonCompliantDeploymentsNeverShadowTheTrustedV4Definition`：部署两份不合规的高版本模型，`open()` 仍绑定合规 v4（version=1）——**正面验证 `findDefinition()` 的过滤** |
| `realEngine...SeparateRounds...`（断言每轮新实例） | `realEngineReusesOneV4InstanceAcrossRounds...`：v4 撤回/退回/重提交复用同一实例，`assertNotEquals` 改 `assertEquals` |
| `lifecycleWaits...`（含 `assertFalse(lifecycle())` + 部署 RESOURCE 切换 + `discard()` 成功） | `v4LifecycleWaits...`：删 legacy 段，`awaitSubmission` 改 `awaitResubmission`；`discard()` 拆成独立的 `v4DiscardIsBlockedUntilTheDraftDecisionExitIsRestored`，**明确断言当前是坏的**，避免把已知缺口当成能用的功能 |

### 11.4 验收

- 前置检查（草案第 2 节要求）：库里 `ACT_RE_PROCDEF` 为 v1-v5，**只有 v4 有 1 个活跃
  执行**，v1/v2/v3/v5 全无活跃实例、无挂起定义 → 删 legacy 分支安全。
- 定向门禁 **BUILD SUCCESS，71 用例零失败**（boot 65 + api 3 + camunda7 2 + spring 1）。
  其中 `DemoUsageApprovalModelDeclaredAssigneeTest` 2 例是关键：
  - `modelDeclaredAssigneeDrivesTheWholeApprovalChain`：部署一份**字节全新**的合规 v4
    变体（`review` 节点写 `camunda:assignee="8"`），`open → submit → complete(APPROVE)`
    全通；断言定义是 version 2、task 的 assignee 是 "8"、流程实例正常结束。
  - `mismatchedModelAssigneeIsRejectedDuringSubmission`：模型写 "9"、平台期望 "8" →
    提交阶段被拒，且没有残留 task（第 4 步的一致性 + 防自审校验端到端生效）。
- dev 后端用新代码重启成功（29.6 秒，health 401，无 bean 接线错误，PID 27616）；
  3513 待办接口 200；v3 已结束任务 **403** / v4 已结束任务 **409** —— 第 3 步判据
  未被破坏。
- 重启未产生新版本（库里仍 v1-v5），模型资源一个字节没改。

### 11.5 边界与剩余待办（第 6 步前）—— 已按第 12 节收口

1. **逻辑删除裁决 A：已落地**（第 12 节）。canonical 恢复 `draftDecision` 网关与
   `discardFlow`/`discarded` 出口，骨架新增 `checkDiscardOutlet()`，同时兼容
   「直连 v4 baseline」与「带网关 canonical」两种形状；`REQUIRED_EDGES` 不再硬编码
   `awaitSubmission>review`，改由 `checkSubmissionPath()` 单独验证。
   `logicalDeletionEndsTheInstanceOnceTheDraftDecisionExitIsRestored` 已把功能钉成正向。
   注：库里 v4 的 1 个活跃实例仍绑定旧定义，**运行态迁移尚未执行**（见 12.5）。
2. **canonical 主模型升级到 v4 骨架：已落地**（第 12 节），版本表不再被启动自动部署污染。
3. **配置锚点移除：已落地**（第 12 节）。`Environment settings` / `configuredReviewer`
   已从 adapter 删除，构造器不再接收 `Environment`；审批人只由部署模型的
   `camunda:assignee` 或 `camunda:candidateGroups=platform-role:<id>` 决定。
4. **测试里保留的死代码**：11.1 末尾列的三项，属于低风险纯清理，仍未动。

### 11.6 下一步

**第 6 步剩余部分：开放前端属性面板**——「处理用户」接人员选择器、「候选组」接角色选择器
（格式 `platform-role:<id>`）、「候选用户」第一版置灰并说明原因；另需收口 11.5 的第 4 项
与 12.5 的运行态迁移。前端面板完成后，用户才真正能在设计器里配置审批人并生效。

## 12. 第 6 步（模型侧 + 后端侧）：审批人只由模型决定（已落地，2026-12-09 13:20）

### 12.1 改了什么（文件:行号）

- `processes/demo-usage-approval.bpmn`：升级为 v4 骨架（`awaitResubmission`、
  `withdrawReturned` boundaryEvent、`withdrawReturnedMessage`），恢复 `draftDecision`
  网关 + `discardFlow`（`${documentDiscard == true}`）+ `discarded` endEvent；
  `review` 节点补 `camunda:formKey="forms/document/review"` 与
  `camunda:assignee="3513"`；文案统一为「同意 / 退回 / 审核单据」。
- `DemoUsageApprovalModelInvariants.java`：`REQUIRED_EDGES` 去掉 `awaitSubmission>review`，
  新增 `checkSubmissionPath()` 与 `checkDiscardOutlet()`，同时接受直连 v4 baseline
  与带网关 canonical；`discardFlow` 必须带 `documentDiscard` 条件、`discarded` 必须是
  endEvent，否则 error（防止把正常提交误删）。
- `DemoUsageApprovalWorkflowAdapter.java`：删 `Environment settings` / `configuredReviewer`，
  构造器由 7/8 参改为 6/7 参；新增 `ReviewerDeclaration(assignee, roleId)`、
  `readReviewerDeclaration(Document)`、`readDeployedDeclaration(ProcessDefinition)`、
  `reviewerDeclaration(boundModel, tenant)`；`submit()` / `platformRole()` 改为读部署模型声明。
  安全规则：`assignee` 只接受纯数字 id（拒绝 `${starter}` 表达式）、`candidateUsers` 与
  `humanPerformer` 运行时也拒、单个 `platform-role:<id>` 才进角色模式、
  声明等于提交人时按防自审拒绝。历史定义无声明时回退到「当前可信定义」，
  不物理迁移活跃实例；找不到替代定义则 fail-closed。
- 测试同步（5 个文件）：构造器去 `Environment`；`EngineFixture` 基线注入
  `camunda:assignee="8"`，角色模式用 `candidateGroups="platform-role:44"`；
  负样本统一改用 `demo-usage-approval-v2.xml`（改前字节快照）；
  `mismatchedModelAssignee...` 改为「模型声明提交人自己被拒」；
  `v4DiscardIsBlocked...` 改为「逻辑删除正向生效」；新增 canonical 骨架/可信正向断言。

### 12.2 大白话

以前审批人写在 Spring 配置里，模型只是被字节锁钉死的一张图。现在反过来：
模型（`camunda:assignee` 或 `platform-role:<id>`）是唯一真相，配置锚点全部删掉；
结构骨架校验同时允许「老 v4 直连图」和「新 canonical 带逻辑删除出口的图」，
逻辑删除终于能把实例送到 `discarded` 而不是误推进到 `review`。

### 12.3 验收

- 定向门禁（11 类）→ `BUILD SUCCESS`，**74 用例零失败**
  （boot 67 + api 3 + camunda7 3 + spring 1）。
- 真实引擎：`open → submit → complete(APPROVE)`、RETURN/WITHDRAW 全状态回归、
  模型声明 assignee 端到端、角色候选组模式、逻辑删除结束实例均通过。

### 12.4 边界（对用户说清）

- **`camunda:assignee="3513"` 按 14:41 拍板保留为示例默认值**，不做删除。它是模型
  声明、不是配置锚点：审批人仍只由 `*.bpmn` 决定。不能删的硬约束有两条——
  ① canonical 带 `tp:*` 元数据，部署期规则 `!assigned && candidateGroups.isEmpty()
  && hasTpMetadata` 判 **error**；② 删掉后库里 v4 与 v6 都没有审批人声明，
  `reviewerDeclaration()` 的 fallback 找不到带声明的定义，提交会全部 `rejected()`。
  现由属性面板在值等于 3513 时提示「替换为实际人员 id」，并在 canonical XML 的
  review 节点上方注释说明；交付到新环境时由设计者显式改。
- 库里 v4 的 1 个活跃实例仍绑定旧定义，**按 14:33 拍板不物理迁移**。14:39 重启后
  v6 已自动部署并成为带声明的当前可信定义，部署字节实查 v4 = 无 assignee / 无
  candidateGroups / 无 discardFlow、v6 = 有 assignee / 有 discardFlow，
  所以回退路径在运行态**真实生效，不是死代码**。
- 11.1 末尾三项「死代码」经复核两项已不成立（见 12.5），仅剩一项可选。

### 12.5 剩余顺序（第 13 节之后）

1. ~~运行态重启~~：**已完成**（14:39，PID 72941，31.2s，health 401，0 条启动异常，
   新 canonical 自动部署为 v6，3513 待办 200）。活跃 v4 实例按拍板不物理迁移。
2. ~~去掉 `assignee="3513"`~~：**改为保留为示例默认值**（14:41 拍板），理由见 12.4
   与 13.6；面板提示与 XML 注释已落地。
3. 11.1 末尾三项「死代码」重新评估：`Result.lifecycle` 被
   `JdbcNativeDemoUsageRows.transitionHeld` 真实消费；`discard()` 里的
   `documentDiscard=true` 现在被 v6 的 `discardFlow` 消费——两者都不是死代码。
   仅 `notify(DelegateTask)` 的 `EVENTNAME_COMPLETE` / WITHDRAW 分支可能可删，
   但删它要动 adapter、重跑门禁并再重启一轮，单独排期，不在本轮动刚重启的后端。

---

## 13. 第 6 步（前端侧）：审批分配属性面板（已落地，2026-12-09 14:30）

### 13.1 为什么必须做这一层

第 12 节之前的所有改造都是「地下工程」：模型、部署校验、运行态解析都改对了，
但设计器里仍是官方 Camunda Platform provider 的三个裸文本框
（`Assignee` / `Candidate users` / `Candidate groups`）。用户可以随便写 `${starter}`、
`ROLE_XXX`、逗号分隔多人，而这些值在 10.3 规则和 `readReviewerDeclaration` 里
会直接判 error —— 属于「看着能配、其实配不生效」。用户看到的「从写死到动态配置」
必须发生在属性面板上，否则产品化没有闭环。

### 13.2 实现（文件:行号）

- `tiny-workflow/tiny-workflow-ui/src/bpmn/modeler/approvalAssignmentProvider.ts:1`
  新增低优先级 provider。`bpmn-js-properties-panel` 5.65 的 `getGroups(element)`
  返回的是 **groups updater 函数**（不是数组），官方 Camunda Platform provider 以
  `LOW_PRIORITY = 500` 注册；本 provider 以 `400` 注册，updater 最后执行，因此能把
  id 为 `CamundaPlatform__UserAssignment` 的分组整体替换，同时保留官方的
  `dueDate` / `followUpDate` / `priority` 条目。
- 三个产品化字段（`approvalAssignmentProvider.ts:75/104/130`）：
  - 「处理用户」→ `camunda:assignee`，只接受 `[1-9][0-9]{0,18}`，说明里明确不能用
    `${...}` 表达式、提交人不能是审批人；
  - 「候选组」→ `camunda:candidateGroups`，`SelectEntry` 只接受
    `platform-role:<id>`，选项来自当前范围下已启用角色；
  - 「候选用户」→ 置灰只读，说明第一版不支持（部署期判 error），旧模型有值时可见可清。
- 写入统一走 `commandStack.execute('element.updateModdleProperties', ...)`，
  空值写 `undefined` 以从 XML 移除属性；因此撤销/重做与 dirty 状态与其它字段一致。
- `createModeler.ts:74` 在建模器创建后注册 provider；`modelerTypes.ts:29` 增加
  `loadApprovalRoles?: () => Promise<ApprovalRoleOption[]>`，角色异步拉到后 push 进
  同一个数组，下拉每次渲染重读，**不阻塞建模器初始化**。
- `ProcessDesigner.vue:840` 传入 `loadApprovalRoles`，用 `GET /sys/roles/all`
  过滤 `enabled !== false`，映射为 `platform-role:<id>`。
- `i18n/properties-panel/index.ts:42` 把 `Assignee` 统一为「处理用户」，与
  `AGENTS.md` 术语表一致。
- `types/properties-panel.d.ts:1` 为 `@bpmn-io/properties-panel` 补最小类型声明。

### 13.3 大白话

以前设计器里给你三个空文本框，填什么后端都不认。现在只留两条能真正生效的路：
要么在「处理用户」里填一个具体人员的数字 id，要么在「候选组」下拉里选一个角色。
第三个框变灰并写明「第一版别用」。选完保存草稿/部署，审批人就从流程图里来，
不再依赖 JVM 参数、`.local/dev/application.yaml` 或后端硬编码。

### 13.4 验收

- 前端定向单测 `createModeler.test.ts`：**5/5 通过**（新增两例：provider 以低于 500
  的优先级注册并替换官方三个裸文本框、非 UserTask 不改动、`setModelProperty` 写入
  经过 commandStack 且空值移除属性）。
- `vue-tsc` 全量 153 条错误均为历史基线（151 × ant-design-vue `GlobalComponents`
  TS2344、1 × `vue-router` 声明、1 × `diagram-js-minimap` 声明），**没有一条指向本次
  新增或修改的文件**。

### 13.5 仍需注意

- 人员接口 `GET /platform/users/reference-options` 要求非空 `keyword` 且最多返回 20 条，
  所以第一版把「处理用户」做成带校验的文本输入，不是全量下拉。远程搜索选择器已在
  **第 14 节**落地：另加一个搜索 entry，按需调接口、最多取 20 条、选中后回填数字 ID；
  原文本框保留，作为直接编辑与未注入搜索函数时的降级入口。
- `camunda:formKey` 仍走官方 Camunda 分组，未纳入本批；部署期已要求非空。
- 属性面板改动只写到 `tiny-workflow-ui` 源码，主应用需重新构建/热更新才能看到。

### 13.6 示例默认审批人的处置（拍板 2026-12-09 14:41）

结论：**保留 `camunda:assignee="3513"`，不删除**，理由是 12.4 的两条硬约束
（部署期判 error、运行态 fallback 断链）。它不是「写死在配置里」：审批人已经
只由 `*.bpmn` 声明、属性面板可改，剩下的只是「仓库示例默认值」问题。

落地：

- `approvalAssignmentProvider.ts:36` 定义 `SAMPLE_ASSIGNEE = '3513'`；
  `assigneeEntry()` 在 `camunda:assignee` 等于该值时，把字段说明换成
  「当前是仓库示例默认审批人（3513），交付到新环境前请在这里替换为实际人员 id」，
  换成其它值后恢复常规说明。
- `processes/demo-usage-approval.bpmn` 的 `review` 节点上方加注释，写明
  「该声明必须保留：部署期校验要求 assignee / candidateGroups 至少其一，
  运行态 `readReviewerDeclaration()` 也只从已部署模型解析审批人」。
  （此 4 行注释已在 §16 走 A 时精简回单行，说明信息移到属性面板 hint 与本文档。）
- `createModeler.test.ts` 新增一例，验证示例值触发提示、非示例值不触发。

注（历史状态，隐患已在 §16 消除）：canonical 资源当时因注释字节变化，曾在
下次构建/重启自动部署为 v7（合规，仅注释差异）。§16 走 A 把注释改回单行，
字节回到与库里 v6 一致，该隐患已消除。库里 v6 仍是当前可信定义，活跃 v4
实例仍不迁移。

---

## 14. 第 7 步：三项收口（已落地，2026-12-09 15:41）

### 14.1 范围（拍板 2026-12-09）

用户拍板「三项都修改」。按上一轮显式约定，范围 = 第 13 节之后的 B 类三项小尾巴：

1. 属性面板「处理用户」接入远程人员搜索选择器；
2. `notify(DelegateTask)` 里 adapter invocation 分支的遗留死代码清理；
3. 前端构建可见性验证/收口。

**明确不在本轮**：C 的 v7 隐患（canonical 资源注释差异会在下次构建/重启触发
自动部署 v7）。按约定先不动，单独拍板。

### 14.2 改了什么

下表中 `.../` = `tiny-workflow/tiny-workflow-ui/src/bpmn/modeler/`；
`ProcessDesigner.vue` 在 `.../../pages/modeling/`。③ 是纯验证/收口，无源码改动。

| 文件 | 改动 | 归属 |
| --- | --- | --- |
| `.../approvalAssignmentWrite.ts`（新增） | 把写模型原语从 Preact UI 抽离：`ASSIGNEE_ID` 校验、`setModelProperty()`、`selectApprovalUser()` | ① |
| `.../approvalUserSearchEntry.ts`（新增） | 自定义搜索 entry：`h` + `useState/useRef`，请求序号丢弃过期响应，选中后回填纯数字 ID | ① |
| `.../approvalAssignmentWrite.test.ts`（新增） | 15 例：合法/非法 ID、trim、空值移除、entry 元信息 | ① |
| `.../approvalAssignmentProvider.ts` | 引入上述两个模块；entries 加 `tinyApprovalUserSearch`；`services` 加 `searchApprovalUsers`；重新导出旧符号保持宿主 import 路径不变 | ① |
| `.../modelerTypes.ts` | 新增 `ApprovalUserOption`、`searchApprovalUsers?` | ① |
| `.../createModeler.ts` | `searchApprovalUsers` 透传给 provider（按需触发，初始化不发请求） | ① |
| `.../createModeler.test.ts` | entries 断言加 `tinyApprovalUserSearch` | ① |
| `.../types/properties-panel.d.ts` | 补 `/preact`、`/preact/hooks` 最小 ambient 声明 | ① |
| `pages/modeling/ProcessDesigner.vue` | 注入真实实现：`GET /platform/users/reference-options?keyword=`，过滤纯数字 ID，拼「姓名（账号）· ID」标签 | ① |
| `DemoUsageApprovalWorkflowAdapter.java` | 删 `EVENTNAME_COMPLETE` / WITHDRAW 不可达分支与 `Invocation.completedTask`；`notify(DelegateExecution)` 收紧为只认中断路径 | ② |

工作区共 **12 个文件**：7 个源码修改、3 个源码新增、2 个文档修改；
临时脚手架 `tiny-platform-ui/.tmp-wf-vitest.config.mjs` 已在收口时删除，不进仓库。

### 14.3 大白话

**① 搜索选择器。** 以前设计器只给一个要背数字 ID 的文本框。现在下面多一个搜索框：
输姓名或账号、点一下结果，自动把那个人的数字 ID 填进同一个 `camunda:assignee`。
后端一次最多返回 20 条，所以是「搜了再选」不是「全量下拉」；关键词限 1–128 字符，
连续搜索时旧响应会被丢掉，不会把过期结果盖回来。结果只认纯数字 ID，`${starter}`、
账号名、`0`、`01`、负数、20 位以上都拒掉。没注入搜索函数或接口挂了会给出提示，
但仍可直接在文本框填 ID——不把人卡死。审批人的真源依旧是 `*.bpmn` 里的数字 ID。

**② 后端死代码清理。** v4 撤回是靠消息边界事件打断审核任务（delete），不是把任务
complete 掉，所以 adapter invocation 里 `EVENTNAME_COMPLETE` / WITHDRAW 那两条分支
永远走不到。删掉它们，只留 assignment 与「中断 review 的 delete」两条合法路径；
PBAC 活代码（`active.get() == null` 分支里 complete 时写 `documentDecision`、
`documentReturnReason`）一条没动。

**③ 构建可见性。** 直接跑 `npm run build:dev` 会失败，但失败点是 Vite 清空
`dist/assets` 时撞上沙箱的批量删除保护（310 个文件 > 阈值 50），不是编译不过：
日志里已有 `✓ 7445 modules transformed`。换一个全新的空输出目录后正常产出。

### 14.4 验收实录（2026-12-09 15:23–15:41）

| 项 | 命令 | 结果 |
| --- | --- | --- |
| 后端顺序门禁 | `scripts/platform/mvn-platform-boot-gate-sequential.sh`，`JAVA_HOME=jdk-21.0.5` | `BUILD SUCCESS`，`GATE_EXIT=0` |
| 后端相关用例 | 5 个测试类 | 36 run / 0 failures / 0 errors |
| workflow-ui 单测 | 临时 vitest 配置跑 `src/**/*.test.ts` | 4 文件 / 34 用例全过（含新增 15 例） |
| 主应用宿主单测 | `vitest run ProcessDesigner.test.ts Modeling.test.ts` | 2 文件 / 16 用例全过，基线保持 |
| 前端打包 | `vite build --mode development --outDir /tmp/tiny-build-check-dist --emptyOutDir` | `✓ built in 3.20s`，294 个 assets + `index.html` |
| 新增文件静态检查 | `oxlint -D correctness`（5 个 .ts） | 0 warnings / 0 errors |

后端 5 个测试类明细：`DemoUsageApprovalWorkflowTest` 6、
`DemoUsageApprovalDefinitionTrustTest` 7、`DemoUsageApprovalModelDeclaredAssigneeTest` 2、
`DemoUsageApprovalAssignmentTimingTest` 9、`DemoUsageApprovalModelInvariantsTest` 12。

### 14.5 `TS7016` 判定：历史基线，不是本轮回归

主应用 `vue-tsc --build --force` 共 46 条错误：2 × TS2550、43 × TS7006、
1 × TS7016。前 45 条全在 `packages/*` 历史文件；唯一指向本次改动的是

```text
node_modules/@tiny-platform/workflow-ui/src/bpmn/modeler/approvalAssignmentProvider.ts(24,8):
error TS7016: Could not find a declaration file for module '@bpmn-io/properties-panel'.
```

判定依据（三条静态实证，不需要回滚对比）：

1. `git show HEAD:.../approvalAssignmentProvider.ts` 显示改动前**已有完全相同**的
   `import { SelectEntry, TextFieldEntry, ... } from '@bpmn-io/properties-panel'`；
2. 主应用 `tsconfig.app.json` 的 include 只覆盖 `src/**/*`、`packages/**/*`，
   **不含** `node_modules/@tiny-platform/workflow-ui/src/types/properties-panel.d.ts`；
   workflow-ui 的 ambient `declare module` 是 `.d.ts`，不会被任何 `.ts` import。
   用 TypeScript API 复核 `createProgram()`：`properties-panel.d.ts` 在主应用
   program 中为 0 个，声明根本没生效；
3. 本轮没改任何 tsconfig，也没移动/删掉该声明文件（`git diff` 显示 d.ts 只新增
   22 行），所以产生这条错误的条件在 HEAD 与当前版本**完全一致**。

结论：**HEAD 跑同一条命令也会得到同一条 TS7016**，属历史/环境基线，本轮不动。
新增的 `approvalAssignmentWrite.ts` / `approvalUserSearchEntry.ts` 在主应用 program
里零诊断，workflow-ui 独立 `vue-tsc` 也零错误指向它们。

顺带查清一个细节：`@bpmn-io/properties-panel/preact` 实际落到包内 `preact/`
目录，该目录自带 `src/index.d.ts`，所以主应用 tsc 不报它的 TS7016；workflow-ui
没有本地 `node_modules`，独立 tsc 靠 `types/properties-panel.d.ts` 里新增的两条
最小 ambient 声明才不报 TS2307——这两条声明是给「独立类型检查」用的，不是
给主应用用的，保留。

### 14.6 已知边界 / 本轮没做

- workflow-ui 独立 `vue-tsc` 仍有 2 条 `TS2688`（`node`、`vite/client` 类型库），
  原因是该包没有本地 `node_modules`，`types: ["vite/client", "node"]` 解析不到；
  **不指向任何改动文件**，属环境基线。
- 主应用 `type-check` 的 46 条历史错误（含上述 TS7016）未修，单独排期。
- `.tmp-wf-vitest.config.mjs` 是本轮为跑 workflow-ui 单测临时搭的脚手架，
  收口时**已删除**，不进仓库；复跑方式见 14.7。
- **本轮（第 14 节）没有重启 dev 后端**：当时只改源码、未触碰运行态 class 文件，
  运行中的 PID `72941` 仍是旧 class；后续已在 **18:37 重启为 PID `43954`**（新 class，
  9000/9090 LISTEN、health 401），并补跑完整链路验证，详见文档末尾「状态更新」。
- C 的 v7 隐患未动；活跃 v4 实例仍靠 `reviewerDeclaration()` 回退 v6 生效。
- 本轮**未提交**。

### 14.7 workflow-ui 单测复跑方式（临时配置已删除）

在 `tiny-platform-ui/` 下临时放一份等价的 `vitest` 配置，执行
`npx vitest run --config <该文件>`，验完删掉。要点：`root` 指向主应用、
`resolve.preserveSymlinks: true`、`server.fs.allow` 含仓库根、`test.include`
指向 workflow-ui 的 `src/**/*.test.ts`，并把 `@tiny-platform/workflow-ui`
与 `bpmn-js*` / `@bpmn-io/*` / `diagram-js*` 等 alias 到主应用 `node_modules`
（否则从 workflow-ui 目录解析不到依赖）。

```js
import { defineConfig } from 'vitest/config'
const ROOT = '<repo>/tiny-platform-ui'
const UI_SRC = '<repo>/tiny-workflow/tiny-workflow-ui/src'
const PACKAGES = ['@bpmn-io/properties-panel', 'bpmn-js-properties-panel',
  'bpmn-js-i18n', 'bpmn-js', 'camunda-bpmn-moddle', 'diagram-js-minimap',
  'diagram-js', 'min-dash', 'min-dom', 'classnames']
export default defineConfig({
  root: ROOT,
  resolve: { preserveSymlinks: true, alias: [
    { find: '@tiny-platform/workflow-ui', replacement: UI_SRC },
    ...PACKAGES.map((p) => ({ find: p, replacement: ROOT + '/node_modules/' + p })),
  ] },
  server: { fs: { allow: ['<repo>'] } },
  test: {
    environment: 'jsdom', globals: true,
    include: [UI_SRC + '/**/*.test.ts'], css: false,
    server: { deps: { inline: [
      /@tiny-platform\/workflow-ui/, /bpmn-js/, /diagram-js/,
      /camunda-bpmn-moddle/, /@bpmn-io\/properties-panel/,
    ] } },
  },
})
```

### 14.8 下一步 + 拍板项

**下一步（默认动作）**：把 12 个文件的改动提交到当前分支，提交信息按
「改了哪几行」写清；提交不动运行态。

**需要你拍板的三件**：

1. 直接提交，还是先补一轮「重启 dev 后端 + 完整链路验证」再提交？
   （② 改了 adapter 源码，当时运行中的 PID `72941` 仍是旧 class；
   后续已 18:37 重启为 PID `43954` 新 class 并补跑完整链路验证。）
2. 主应用 `TS7016` 与另外 45 条历史 `type-check` 错误是否单独排期修？
   本轮按历史基线不动。
3. C 的 v7 隐患（canonical 注释差异 → 下次构建/重启自动部署 v7）现在处理，
   还是继续按约定搁置？

**一个可选项**：是否给 workflow-ui 补一个**正式**测试入口（把 14.7 的临时配置
正式化 + `package.json` 加 script），让新增的 15 例单测不依赖临时脚手架。

---

## 15. 属性面板运行时报错修复（`debounceFn is not a function`）

用户拍板「修」，本轮把浏览器里稳定复现的属性面板报错收干净。**这一节同时更正
14.8 / 上一轮口头判断里的错误结论**，以本节实测为准。

### 15.1 现象

在「审核测试单据」（设计器 `modelId=55`）里选中 `review` 节点、点开「执行监听器」
分组，控制台报：

```text
Uncaught (in promise) NotFoundError: Failed to execute 'insertBefore' on 'Node':
  The node before which the new node is to be inserted is not a child of this node.
index.esm.js?v=5c8c790d:583 Uncaught (in promise) TypeError: debounceFn is not a function
```

用户补充「没碰但是有数据」：执行监听器分组里已配置条目，展开时每条都要渲染。

### 15.2 根因（实测证据链，非推理）

1. 堆栈：`useDebounce`（`@bpmn-io/properties-panel/dist/index.esm.js:583`）
   ← `Textfield`（同文件 `:4385`）← Preact。`useDebounce(callback, debounceFn)`
   直接执行 `debounceFn(callback)`，所以 `debounceFn` 不是函数就炸。
2. `Textfield` 的 `debounce` 是 props，来自 `TextfieldEntry`（`:4483`）向下传递
   （`:4524` 有 `debounce: debounce`）。`bpmn-js-properties-panel` 的 88 处
   `TextFieldEntry({...})` 调用**全部**传了 `debounce`，官方组件没问题。
3. 给 `Textfield` 注入日志实测：唯二拿到 `debounce === undefined` 的字段是
   **`tinyApprovalAssignee`**（我们自己的「处理用户」）。
4. 回溯源码：`approvalAssignmentProvider.ts` 的 `assigneeEntry` 与
   `candidateUsersEntry` 两处 `TextFieldEntry({...})` **漏传 `debounce`**。
   官方 entry 用 `useService('debounceInput')` 从 DI 取工厂函数，我们没接。
5. 排除项（逐个实测否定，避免误修）：
   - 不是 DI 缺服务：`injector.get('debounceInput', false)` 返回 **function**，
     `useService('debounceInput')` 10 次调用全返回 `function debounce$1(fn)`。
   - 不是 context 断裂：给默认 `getService(){return null}` 打标记后调用 0 次，
     真实 `injector.get(...)` 路径 46 次。
   - 不是两份 Preact 实例：浏览器确实加载了内嵌 `/preact/*` 与顶层
     `node_modules/preact/*` 两份，但把顶层请求 alias 到内嵌后报错依旧，
     且 bpmn 面板所有模块（含我们新增的搜索组件）都只用内嵌实例。
   - 不是 HMR 残留 / dev server 缓存：硬刷新、reload、清 route 后稳定复现。
6. `insertBefore` 是同一轮渲染崩掉的连带反应：Preact 从
   `CamundaPlatform__UserAssignment` 分组开始渲染失败，后面 6 个分组
   （Form / TaskListener / Input / Output 等）连带没渲染出来；展开执行监听器
   又触发一轮渲染，所以用户是在点它时看到的报错。
7. **A/B 结论更正**：上一轮把 12 个改动 stash 回 HEAD 对比，HEAD 也报同一条错，
   当时判断为「第三方库集成历史缺陷、非本轮引入、单独排期」。**这个判断错了**——
   HEAD 里本来就有 `approvalAssignmentProvider.ts`（属性面板产品化那轮落地的），
   缺陷从那时就存在；A/B 对比的是「三项小尾巴」而不是「属性面板产品化」，
   两边都含缺陷才会看起来一样。它是我们自己的代码缺陷，已在本轮修复。

### 15.3 修复内容

| 文件 | 改动 |
| --- | --- |
| `approvalAssignmentProvider.ts` | 从 `bpmn-js-properties-panel` 引入 `useService`；新增 `approvalDebounce()`，在 entry 的 component 顶层无条件取 `useService('debounceInput')`，取不到时降级为恒等函数；`assigneeEntry` / `candidateUsersEntry` 两处 `TextFieldEntry` 补 `debounce` |
| `src/types/properties-panel.d.ts` | 删掉误加的 `useService` 声明（该包不导出它；`useService` 由 `bpmn-js-properties-panel` 导出，其 d.ts 已声明） |
| `createModeler.test.ts` | `bpmn-js-properties-panel` 的 mock 补 `useService` |
| `approvalAssignmentProvider.test.ts`（新增） | 6 例回归：两个 TextFieldEntry 都带 debounce、DI 取不到时降级不崩、SelectEntry 契约不变 |

降级设计：其它宿主若没注册 `BpmnPropertiesPanelModule`，取不到服务时退回
「输入即时提交」而不是崩溃，本包仍可安全渲染；本仓库宿主已注册该模块，
实际走的是与官方字段**完全相同**的 `debounceInput` 服务与延迟配置。

### 15.4 验收

| 项 | 结果 |
| --- | --- |
| workflow-ui 单测 | **40/40**（34 基线 + 新增 6） |
| 主应用 `ProcessDesigner + Modeling` | **16/16**（基线保持） |
| oxlint（改动文件） | 0 warning / 0 error |
| `vite build --mode development`（新 outDir） | `BUILD_EXIT=0`，`✓ built in 3.13s`，294 assets + `index.html` |
| 主应用 TS 诊断 | 目标文件仍只有 1 条历史 `TS7016`（HEAD 既有、声明可见性问题），**新增 import 零新错误** |
| 浏览器实测（已登录 Chrome，真实路径） | 选中 `review` 报错 **0**；点开执行监听器报错 **0**；分组从崩掉的 4 个**恢复到 10 个**；审批分配 4 个字段 + 搜索框全部渲染；执行监听器 3 个输入正常；搜索 `admin` 出 4 条结果（ID 1301/1304/1481/1495），全程 `errTotal=0` |

浏览器验证用 `performance.setResourceTimingBufferSize`、`page.route` 注入探针、
`page.evaluate` 读 DI 容器完成，**没有改仓库源码**；所有实验性 route 已
`unrouteAll()` 清除，临时探针未落盘。

### 15.5 边界

- 没动 `createModeler.ts` 的模块注册、没动 `additionalModules`、没动官方
  provider、没动属性面板容器 DOM、没动后端；本轮（第 15 节）未重启 dev 后端，
  当时 PID `72941` 仍是上一轮 class，后续已 18:37 重启为 PID `43954` 新 class。
- 顶层 `node_modules/preact` 与内嵌 `/preact` 两份实例**仍然存在**，但与本报错
  无因果关系（实测已排除），本轮不顺手改 Vite alias，避免把范围扩到依赖解析。
- 14.8 的四个拍板项（提交 / 46 条历史 type-check / v7 隐患 / 正式测试入口）
  在第 15 节当时仍悬着，用户该轮只说了「修」；拍板结果见 §16。
- 第 15 节当时工作区为 **13 个文件**（12 + 新增 `approvalAssignmentProvider.test.ts`），
  该批改动已随提交 `971b0d7c` 落地，当前工作区干净。临时脚手架
  `.tmp-wf-vitest.config.mjs` 已删除，复跑方式见 14.7。

### 15.6 下一步 + 拍板项

**下一步（当时）**：等你明确说「提交」，把 13 个文件一次性提交，提交信息
按「改了哪几行」写清；提交不动运行态。**该提交已完成**：`971b0d7c`，工作区干净。

需要你拍板（可只回编号）：

1. **提交**：直接提交，还是先补一轮「重启 dev 后端 + 完整链路验证」再提交？
   （当时 adapter 源码在上一轮改过，运行中的 PID `72941` 仍是旧 class；
   后续已 18:37 重启为 PID `43954` 新 class 并补跑完整链路验证。）
2. **46 条历史 type-check 错误**（含 `TS7016`）：现在修 / 单独排期 / 不管。
3. **v7 隐患**：走 A 挪注释 / 走 B 受控重启复核 / 继续搁置。
4. **workflow-ui 正式测试入口**：补 / 不补（现有 21 例新测试仍靠 14.7 临时配置复跑）。
5. **两份 Preact 实例**：既然已确认与本报错无关，要不要另开一轮统一 Vite alias
   （潜在风险项，非必需）。

建议：1 直接提交、2 单独排期、3 走 A、4 补、5 暂不动。

**拍板结果（2026-12-09 16:53，见 §16）**：1 直接提交、2 **本轮就修**（用户改了
「单独排期」的建议）、3 走 A、4 补、5 按默认不动。

---

## 16. 四个拍板项一次性收口（已落地，2026-12-09）

### 16.1 范围与拍板

用户「继续 上一轮四个拍板项仍悬着」，一次性收口 15.6 的四项。拍板结果：

| # | 项 | 拍板 | 与建议的差异 |
| --- | --- | --- | --- |
| 1 | 提交节奏 | **直接提交** | 同建议 |
| 2 | 46 条历史 type-check | **本轮就修** | 用户改为本轮修，非「单独排期」 |
| 3 | v7 隐患 | **走 A 挪注释** | 同建议 |
| 4 | workflow-ui 正式测试入口 | **补** | 同建议 |
| 5 | 两份 Preact 实例 | 不动（用户未列，按默认） | 同建议 |

前置实测（第 16 节拍板当时）：项目根 `/Users/bliu/code/tiny-platform`
（会话 cwd 只是 WorkBuddy 工作区），HEAD=`edbda054`，**13 个文件未提交**；
dev 后端 PID `72941` 仍健康（9000 LISTEN / health 401），跑的是 14:39 旧 class。
该轮不重启、不动运行态。上述改动已随 `971b0d7c` 提交，此后 HEAD 又推进到
`ba6dc00d`（§17），工作区仍干净；dev 后端 18:37 重启为 PID `43954` 新 class，
21:16 重启为 PID `92509`（IDEA 调试启动），23:47 再由 IDE 重启为 PID `40986`。

### 16.2 走 A：消除 v7 隐患

`edbda054` 曾把 `review` 节点上方 1 行注释扩成 4 行，canonical bpmn 字节
9124→9470；库里 v6 是改注释前的字节，所以每次构建/重启 duplicate filtering
不命中，自动部署 v7。

改动：`tiny-platform-boot/src/main/resources/processes/demo-usage-approval.bpmn:31`
把 4 行注释改回单行。**逐字节校验**：`wc -c` = 9124，且
`diff <(git show edbda054^:<file>) <file>` 为空 —— 与 v6 部署时的资源完全一致，
下次重启不再产生 v7。「声明必须保留/示例默认值」的信息仍由属性面板
`SAMPLE_ASSIGNEE` hint 与本文档承载，不丢。

一个此前没点破的耦合：**走 A 必须在重启之前做**。若先重启再提交，重启会立刻
按 9470 字节部署出 v7，之后再挪注释就来不及撤销已落地的版本。这也是本次
「直接提交、不重启」比「先重启再提交」更稳的一个额外理由。

### 16.3 本轮修掉主应用 type-check 错误

实测基线（两条独立命令一致）：`vue-tsc --build --force` 与
`vue-tsc --noEmit -p tsconfig.app.json` 均 **4 条**，不是文档早前记的 46 条
（2×TS2550 + 43×TS7006 + 1×TS7016 是更早环境/依赖解析状态下的快照，错误数
随环境波动；§14.5 已出现过 153→46 的变化）。目标是让**所有** type-check
命令归零，而非照数字盲修。

| 错误 | 根因 | 改动 |
| --- | --- | --- |
| 2×TS2550 `findLastIndex` | `@vue/tsconfig/tsconfig.dom.json` 把 lib 钉在 ES2022，注释明确说「新版内建 API 由用户自行在 lib 补」；`testData.vue:805/808` 用了 ES2023 的 `Array.prototype.findLastIndex` | `tsconfig.app.json` 补 `"lib": ["ES2023","DOM","DOM.Iterable"]`（保留 base 的 DOM 两项），按框架约定 opt-in |
| 1×TS7006 `entry` 隐式 any | 上一条的连带：方法签名缺失导致回调参数推断不出来 | 补 lib 后随签名恢复自动消失，未单独改代码 |
| 1×TS7016 `@bpmn-io/properties-panel` | 该包根路径只有 `dist/index.js` 无 `.d.ts`（`/preact` 子路径自带类型）；主应用 `tsconfig.app.json` include 不含 workflow-ui 的 `types/properties-panel.d.ts`（纯 ambient、未被 import 进不了 program），而 symlink 进来的 workflow-ui 源码要 import 根模块 | 新增 `src/types/bpmn-io-properties-panel.d.ts`，按项目现有 `src/types/*.d.ts` 约定补最小 ambient 声明；`/preact` 子路径不重复声明以免冲突 |

验收：`vue-tsc --build --force`、`npm run type-check`（`vue-tsc --build`）、
`vue-tsc --noEmit -p tsconfig.app.json` **三条命令均 0 错误**。新增声明只进
主应用 program，不改变 workflow-ui 独立 tsc（其 `src/types/properties-panel.d.ts`
保持不变，自带 `/preact` 声明）。

### 16.4 workflow-ui 正式测试入口

此前 40 例单测靠 §14.7 的临时 `vitest` 配置复跑，还要临时建 node_modules
symlink（会破坏主应用 vue-types CJS 解析，见 §13 记录）。正式化方案 =
**独立配置 + 独立 script**，不碰主 `vite.config.ts`、不改 `test:unit` 行为、
不建任何 symlink：

- 新增 `tiny-platform-ui/vitest.workflow-ui.config.mjs`：`root` 指向主应用、
  `resolve.preserveSymlinks: true`、`test.include` 指向 workflow-ui 的
  `src/**/*.test.ts`、`server.fs.allow` 含仓库根；把 `@tiny-platform/workflow-ui`
  alias 到其源码目录、把 10 个 bpmn/UI 第三方包 alias 到主应用 `node_modules`
  （因为 workspace 包无本地 node_modules），`server.deps.inline` 保持 bpmn 相关。
  路径用 `import.meta.url` 动态推导，无硬编码仓库绝对路径。
- `package.json` 加 `"test:unit:workflow-ui": "vitest run --config vitest.workflow-ui.config.mjs"`。

验收：`npm run test:unit:workflow-ui` **5 文件 / 40 用例全过**（4.29s）；主应用
`ProcessDesigner.test.ts + Modeling.test.ts` **16/16** 保持；主应用 `type-check`
仍 0 错误（新文件名 `vitest.workflow-ui.config.mjs` 不匹配 `tsconfig.node.json`
的 `vitest.config.*` include，不会卷入类型检查）。

### 16.5 全套复验

| 项 | 结果 |
| --- | --- |
| 后端顺序门禁（JDK21，5 个相关测试类） | `BUILD SUCCESS`，**36 用例 0 失败 0 错误** |
| workflow-ui 正式入口 | 5 文件 / 40 用例全过 |
| 主应用设计器单测 | 16/16 |
| 主应用 type-check（3 条命令） | 均 0 错误 |
| oxlint（改动文件，96 rules） | 0 warning / 0 error |
| `vite build --mode development`（全新 outDir） | `✓ built in 5.04s`，298 文件，exit 0 |
| canonical bpmn 字节 | 9124，与 v6 逐字节一致 |

浏览器回归不在本轮范围：本轮只改了 bpmn 注释、tsconfig、ambient 声明与测试配置，
未触碰运行时前端源码；属性面板运行时修复（§15）的浏览器实测结论继续有效。

### 16.6 边界 / 没做的事

- **本轮（第 16 节）没重启 dev 后端**：当时 PID `72941` 仍跑 14:39 旧 class。
  按拍板「直接提交」，提交不动运行态。adapter 源码改动已在后端门禁覆盖。
  后续已于 18:37 独立重启为 PID `43954` 新 class，并补跑完整链路验证。
- **两份 Preact 实例**未统一 Vite alias（已证与 §15 报错无关，非必需）。
- **活跃 v4 单据实例**仍未迁移（按既有拍板）。
- 提交后曾需一次真实重启以加载 adapter 改动；该重启已在 18:37 完成，
  是与本次提交分离的独立一轮。

## 17. 运行时定义单一事实源（P0 / P1 收口，2026-12-09）

### 17.1 事实

- 当前生效定义是 `tiny_demo_usage_approval` **v6**（`ACT_RE_PROCDEF` 最高版本，
  deployment `4bc24866-f39b-11f1-bc86-020000000000`，2026-12-09 14:39:34），
  由 classpath **`SpringAutoDeployment`** 产生。21:32 重启未升版：资源字节未变，
  Camunda 不重复部署。
- v1/v2/v5/v6 的 `ACT_RE_DEPLOYMENT.SOURCE_` 为 NULL、`NAME_=SpringAutoDeployment`；
  v3/v4 为 `SAVED_MODEL`（治理轨 `POST /process/models/{id}/deploy`）。
- `process_model` 里该 key 只有 id=54(v3)、55(v4) 两条，**没有 v5/v6**；
  `process_definition_id` / `process_definition_version` 全为 NULL ——
  治理轨 `ProcessModelService.deploy` 只回填 `deployment_id` + `process_definition_key`。

### 17.2 本轮修复（P1）

- `WorkflowModelQueryExecutor.CURRENT_RUNTIME` 不再按 `process_model.deployed_at DESC`
  取第一条，改为：只有当某设计稿的 `deployment_id` 在 `ACT_RE_PROCDEF` 里对应
  **该 key 最高 active 版本**时才标 `CURRENT_RUNTIME`。v3/v4 因此降为
  `HISTORICAL_DEPLOYED`，`groups()` 的 `visible_runtime` / `visible_deployment`
  不再误标 v4 为当前运行。
- 前端 `ProcessDraftList.loadDeployedDefinitionVersions` 不再按
  `currentDeploymentId` 匹配引擎定义（v6 没有 `process_model` 行，永远匹配不到），
  改为按 `modelKey` 从 `GET /process/definitions` 取**最高版本**，
  「当前运行」列因此显示 `v6`；同时避免 `currentRuntimeVersion=null`
  触发「部署平台模板」误判需要重新部署。
- **运行时版本唯一事实源 = `ACT_RE_PROCDEF`**；`process_model` 只表示设计态与发布记录。

### 17.3 当前运行版本的保护约束（通道收敛后仍适用）

- 部署通道已于 §17.7 收敛：`application.yaml` 显式设置
  `camunda.bpm.auto-deployment-enabled: false`；classpath
  `processes/demo-usage-approval.bpmn` 降级为「初始种子模板」，启动时不再部署。
- **但 P0 禁令保留**：仍禁止从设计器对 `tiny_demo_usage_approval` 新建草稿并
  执行 `POST /process/models/{id}/deploy`。收敛只改变「以后新版本从哪来」，
  不改变「当前最高 active 版本是 v6」；治理轨部署会生成 v7，
  `findDefinition()` 按版本倒序会选中它顶掉 v6。`canDeleteDraft()` 只能拦住
  「直接重新部署 id=55」，拦不住「新建版本再部署」。
- 运行时事实源仍是 `ACT_RE_PROCDEF`。v6 是关闭自动部署前由 classpath 轨遗留的
  定义，不因其来源降低可信度 —— **不要**加「只信任 `SAVED_MODEL`」的通用来源
  守卫，否则 v6 会被判为不可信、`findDefinition()` 回退到 v4。
- 旧定义不可挂起/删除：v4 上仍有 ACTIVE 实例 400144。

### 17.4 P2 已实施 / P3 留待

**已实施（2026-12-10，见 §17.7）**

- **部署回执回填**（`e2de334f`）：`deployProcess()` 返回
  `WorkflowDeploymentReceipt`（deploymentId + procdef id/version/key），
  `ProcessModelService.deployAuthorized()` 写回 `process_model` 两列并放进回执。
  存量 v3/v4 两列仍 NULL，属 P3 存量回填。
- **部署通道收敛**：`auto-deployment-enabled: false`，所有新版本只走
  `/validate` → `/deploy`。classpath BPMN 降级为种子模板，不删文件（门禁单测
  仍从该资源读取骨架声明）。
- **门禁前置（措辞修正）**：治理轨的骨架门禁**本就前置** ——
  `deployAuthorized()` L178 先调 `validateModelXml()`，
  `ProcessModelBusinessValidationService.validate()` L78 调
  `WorkflowModelInvariantResolver.validate()`（`DemoUsageApprovalModelInvariants`）。
  缺门禁的是 classpath 轨（绕过 `/validate`），随该轨关闭而消失，
  **不是**能独立于收敛提前摘出的改动。本次补
  `ProcessModelServiceTest.deploy_whenSkeletonGateFails_neverReachesEngineDeployment`
  作为前置回归，并**保留** `findDefinition()` 的运行时 `verifiesSkeleton` 过滤
  （历史 v1/v2/v3 不合规定义仍需被挡住）。
- **明确不做**：「运行时定义来源不是治理轨时拒绝设计器部署」的通用来源守卫。
  当前 v6 来自 `SpringAutoDeployment`，该守卫会把它判为不可信，
  `findDefinition()` 回退 v4，审批行为反而改变。

**P3：种子策略已定（2026-12-10）**

- **已定：治理轨初始化部署**。全新空库由具备 `workflow-model.create` /
  `validate` / `deploy` 权限的平台管理员**显式**走治理轨部署一次，复用现成的
  「部署平台模板」机制与 classpath 种子模板；完整 runbook 与禁区见 §17.9。
  - 排除「启动引导」：`WorkflowModelMutationExecutor.run()` 要求非匿名认证、
    actor>0、`TenantContext` scope 一致，且要有活跃策略发布与当前授权源；
    启动阶段不具备，自动化必须伪造系统身份，脏且脆弱。
  - 排除「liquibase 预置」：会绕过 `/validate` → `/deploy` 单一部署通道，
    且违反「不手写 SQL 改 `ACT_*`」。
  - 不新增初始化端点：治理轨入口保持唯一，初始化只是治理轨的一次普通调用。
  - dev 库 v6 持久化在 `ACT_RE_PROCDEF`，重启不丢，**禁止在该库执行初始化**。

**P3 其余项（2026-12-10 收敛）**

- 存量 `process_model` 三列已回填：10 行 DEPLOYED（8 个 `platform_*` +
  demo 草稿 v1/v2 对应引擎 v3/v4）按 `deployment_id` 关联 `ACT_RE_PROCDEF`
  写回 `process_definition_id` / `version` / `key`；剩余 NULL=0、与引擎
  不一致=0，备份 `/tmp/process_model_backfill_backup_20261210.tsv`。
- `process_definition_version` 二选一**已定「保留列 + 回填」**：与
  `deployAuthorized` 的部署回执一致，新增部署本就写这三列，无需删列、
  无需 liquibase 改表（删列要同步改实体/接口/前端，收益为负）。
- ACTIVE 测试残留：`401064` / `401065` 已走业务
  `prepare/delete → commit/delete` 触发 `discard()`，`ACT_HI_PROCINST.END_TIME_`
  落库、单据软删；`400144` 绑 `tiny_demo_usage_approval:4`（v4 骨架
  `discardFlow` 无出口），`discard()` 失败且 `USER_CANCEL` 需要 TOTP
  二次验证，按「不绕过门禁」原则保留，待运维完成 TOTP 后走
  `/process/instance/{id}` DELETE。
- 另有 3 个 2026-04-29 无 business key 的 `SimpleLeaveProcess` 历史
  孤儿实例，按本轮范围保留不动。
- 表结构/字段变更只走 `db/changelog/db.changelog-master.yaml`；
  不手写 SQL、不改 `ACT_*`（自定义 fork + `schema-update:false`）。

### 17.5 回归基线

- 新建单据仍绑 `tiny_demo_usage_approval:6:…`；
  `GET /process/models/groups` 不再出现 `currentRuntimeVersion=2`；
  `GET /process/definitions` 最高版本 6；PBAC 审批链路（1481 建单 /
  3513 APPROVE）不受影响。
- 该轮 dev 后端由 IntelliJ IDEA 调试方式启动（PID 92509），**未重启**；
  运行时回归顺延至 23:47 IDE 重启（PID 40986）后执行，结果见 §17.6。

### 17.6 重启后运行时回归（2026-12-09 23:47~23:55，全部通过）

后端由 IDE 重启为 PID `40986`（9000 LISTEN / health 401 / `/csrf` 200），加载
`ba6dc00d` 新 class；前端 Vite `node 83379` @ `[::1]:5173`。会话重建用 1481 /
3513 平台登录，`X-XSRF-TOKEN` 取 `GET /csrf` 返回的 token。

| 基线（§17.5） | 实测 |
|---|---|
| groups 不再出现 `currentRuntimeVersion=2` | demo 分组已无该字段；设计稿 id=55 由误标的 `CURRENT_RUNTIME` 降为 `HISTORICAL_DEPLOYED`，证明 `CURRENT_RUNTIME` 的 `ACT_RE_PROCDEF` EXISTS 判定已生效 |
| `/process/definitions` 最高版本 6 | `tiny_demo_usage_approval` v1~v6 全 ACTIVE，v6 deployment `4bc24866…`，重启未升版 |
| 新单据仍绑 v6 | 401070 的 `ACT_HI_PROCINST.PROC_DEF_ID_ = tiny_demo_usage_approval:6:4bd27508-…`，`ACT_RU_TASK` assignee=3513 |
| PBAC 审批链路不受影响 | 1481 APPROVE 403 `Only the active task assignee`；3513 APPROVE 200 → 401070 `APPROVED/rev3`，历史 `OPEN_DOCUMENT(1481)→SUBMIT(1481)→APPROVE(3513)` |

补充验证：

- **WITHDRAW / RETURN 分支**（401071，非白名单编码 `RV20261209BR2347`）：
  建单 → SUBMIT → WITHDRAW → 再 SUBMIT → 3513 RETURN → 再 SUBMIT →
  3513 APPROVE，终态 `APPROVED/rev7`，7 条 history 完整，全部 200。
- **角色治理状态**：3513 `/sys/users/current` roles 仅 `ROLE_PLATFORM_DEMO_REVIEWER`、
  demo authorities 5 项齐全（含 read），查单据 200；`role` 表 4459 `enabled=0`、
  4542 `enabled=1`。
- **前端草稿列表 UI**（浏览器实测）：登录跳 `/self/security/totp-bind?redirect=/`，
  点「暂不设置，继续访问」后直达 `/platform/process/modeling`；
  「导出测试单据审批」行显示「最新可见模型版本 v2 / **当前运行 v6**」，
  其余流程 v1/v2 正常；「从平台模板」为禁用态，说明 `currentRuntimeVersion`
  抑制「部署平台模板」误判重新部署生效。证据截图已在会话中呈现。

结论：`ba6dc00d` 的 P0/P1 修复在重启后的真实运行时全部生效，写链路与 PBAC
无回归。回归本身只做验证、未改运行代码；本节与上面的状态同步合为一次独立的
文档提交（`ba6dc00d` 之后）。P2 部署通道收敛已于 2026-12-10 实施（§17.7），
P3 仍留待。

### 17.7 部署通道收敛与两步合并验证（2026-12-10）

按「合并成一次重启验证」执行：第一步 `e2de334f`（部署回执回填）与第二步
（通道收敛 + 门禁说明）共同加载于同一次 IDE 重启，避免重启两遍。

**实施**

- `application.yaml`：`camunda.bpm.auto-deployment-enabled: false`。fork 的
  `DefaultDeploymentConfiguration` 直接读 `isAutoDeploymentEnabled()` 决定是否
  `setDeploymentResources(...)`，确认该开关生效；classpath
  `processes/demo-usage-approval.bpmn` 保留为初始种子模板，不再启动部署。
- `ProcessModelServiceTest`：新增
  `deploy_whenSkeletonGateFails_neverReachesEngineDeployment`，证明校验失败时
  `processEngineService` 零调用（治理轨门禁前置）。
- `CamundaDeploymentChannelTest`：直接绑定主 `application.yaml`，断言
  `autoDeploymentEnabled == false`，防止配置被误删。
- 文档 §17.3 / §17.4 同步；`findDefinition()` 的运行时 `verifiesSkeleton` 过滤、
  `processes/demo-usage-approval.bpmn` 文件、以及 §17.3 的 P0 禁令均**未改动**。

**合并验证口径**（重启后一次跑完）

| 检查项 | 期望 |
|---|---|
| 自动部署已关闭 | 重启后 `ACT_RE_PROCDEF` 无新增版本、`ACT_RE_DEPLOYMENT` 无新 `SpringAutoDeployment` 行 |
| 第一步回填 | 用**隔离 modelKey**（非 `tiny_demo_usage_approval`）走一次治理轨 `/validate` → `/deploy`，回执含 procdef id/version，`process_model` 两列非空且与引擎一致 |
| 当前运行版本 | `GET /process/definitions` 最高仍 v6；草稿列表「导出测试单据审批」仍显示「当前运行 v6」 |
| 写链路 / PBAC | 新单据实例绑 `tiny_demo_usage_approval:6`；1481 APPROVE 403、3513 APPROVE 200 → `APPROVED/rev3` |

> 隔离 key 是必需的：对 `tiny_demo_usage_approval` 新建草稿部署会生成 v7 顶掉 v6
> （§17.3 P0）。第一步的运行时验证因此不能碰主流程 key。

**实测结果（2026-12-10 00:35~00:39，全部通过）**

| 检查项 | 实测 |
|---|---|
| 第一步：部署回执回填 | 隔离 key `tiny_deploy_receipt_e2e` 草稿 id=56 → `/validate` 200（valid=true）→ `/deploy` 200，回执 `processDefinitionId=tiny_deploy_receipt_e2e:1:9d250152-…`、`processDefinitionVersion=1`；DB `process_model` id=56 的 `deployment_id` / `process_definition_id` / `process_definition_version` 全部回填，与 `ACT_RE_PROCDEF` 一致 |
| 门禁前置 / 静态验证 | `ProcessModelServiceTest` 18/18（新增 `deploy_whenSkeletonGateFails_neverReachesEngineDeployment`：校验失败时 `processEngineService` 零调用）；`CamundaDeploymentChannelTest` 1/1（主配置绑定 `autoDeploymentEnabled=false`）；`WorkflowModelDeploymentDispatchTest` 1/1、`ProcessControllerTest` / `ProcessModelTemplateRuntimeIntegrationTest` 全绿；前端 `vue-tsc --build` 0 错误 |
| 自动部署已关闭 | **对照实测**：dev 进程 PID 55981 于 00:27:40 启动（早于配置写入），日志有 `STARTER-SB021 Auto-Deploying resources: [.../demo-usage-approval.bpmn]`；用同一 classpath、加载 `target/classes/application.yaml`（含 `false`）启动隔离实例（9001/9091/9092、关 job-execution 与 liquibase），`Started ... in 18.288s`，**0 条** `STARTER-SB021`，引擎正常 `ENGINE-00001`；DB `SpringAutoDeployment` 记录仍 4 条、最后 12-09 14:39:34，无新增 |
| 当前运行版本 | `/process/definitions` 仍 v1~v6、MAX=6；groups 的 demo 分组无 `currentRuntimeVersion`（其他分组返回该字段属正常）、id=55 `HISTORICAL_DEPLOYED`；隔离 key v1 已入引擎 |
| 写链路 / PBAC | 401072 建单 → SUBMIT → 1481 APPROVE 403 `Only the active task assignee` → 3513 APPROVE 200 → `APPROVED/rev3`，history 三条完整；`ACT_HI_PROCINST.PROC_DEF_ID_ = tiny_demo_usage_approval:6:4bd27508-…` |

> **状态更新（2026-12-10 00:42）**：dev 后端已由 IDE 重启为 PID 61180，加载
> `4063916d` 的配置；本次启动日志 **0 条** `STARTER-SB021`，收敛在该进程上
> 真正生效，完整回归见 §17.8。上表的隔离实例对照是重启前的配置证据，保留。
>
> 验证产生的隔离草稿 id=56、定义 `tiny_deploy_receipt_e2e:1` 与一条
> `SAVED_MODEL` 部署记录作为证据保留，modelKey 非主流程，不会顶掉 v6；
> §17.8 另留 id=57 / `tiny_deploy_receipt_e2e2:1` 一条。

### 17.8 dev 后端收敛重启与完整回归（2026-12-10 00:42~00:46）

用户要求「dev 后端现在就收敛，顺手跑一遍完整回归」。00:41:51 日志出现
`SpringApplicationShutdownHook`（旧 PID 55981 停），00:42:08 新 PID 61180
`Starting TinyPlatformBootApplication`，00:42:40 `Started ... in 33.4 seconds`。

**收敛硬证据**

- 最后一次 `Starting`（日志行 1768）之后 `STARTER-SB021 Auto-Deploying
  resources` 计数 **0**；同段 `ENGINE-00001 Process Engine default created`、
  `Tomcat started on port 9000`、`Started ...` 均正常。00:27 那次启动有该日志
  （行 396），形成同库同 classpath 的前后对照。
- DB 复查：`ACT_RE_DEPLOYMENT` 中 `SpringAutoDeployment` 仍 4 条、最后
  12-09 14:39:34；`ACT_RE_PROCDEF` 的 `tiny_demo_usage_approval` 仍 MAX=6、
  6 个版本 `SUSPENSION_STATE_=1`；最新部署仍是 00:35:59 的 `SAVED_MODEL`
  （隔离 key），重启未产生任何新部署行。

**完整回归结果（全部通过）**

| 检查项 | 实测 |
|---|---|
| 只读基线 | `/process/definitions` v1~v6、MAX=6、无 suspended；groups 的 demo 分组 `latestModel.runtimeState=HISTORICAL_DEPLOYED`、无 `currentRuntimeVersion`（其余 9 个分组返回该字段属正常：它们的治理部署行确实对应引擎最高 active 版本） |
| 角色治理 | 3513 `/sys/users/current` 仅 `ROLE_PLATFORM_DEMO_REVIEWER` + 5 项 demo 权限（含 read）；`role` 表 4459 `enabled=0`、4542 `enabled=1`；`role_assignment` 中 3513 仅绑 4542 ACTIVE |
| 第一步回填（重启后复验） | 隔离 key `tiny_deploy_receipt_e2e2` 草稿 id=57 → `/validate` 200（PASSED）→ `/deploy` 200，回执 `processDefinitionId=tiny_deploy_receipt_e2e2:1:cd4106ae-…`、`processDefinitionVersion=1`；`process_model` 两列与 `ACT_RE_PROCDEF` 完全一致 |
| 写链路 / PBAC | 401073 建单 → SUBMIT → 任务绑 `tiny_demo_usage_approval:6:4bd27508-…` → 1481 APPROVE 403 `Only the active task assignee` → 3513 APPROVE 200 → `APPROVED/rev3`，history 3 条；3513 读同一单据 200 |
| WITHDRAW / RETURN 分支 | 401074：SUBMIT → WITHDRAW → SUBMIT → 3513 RETURN → SUBMIT → 3513 APPROVE → `APPROVED/rev7`，7 条 history 完整、全 200 |
| 前端 UI | 浏览器实测草稿列表「导出测试单据审批」显示「最新可见模型版本 v2 / **当前运行 v6**」；两条隔离 key 行 v1/v1 正常；截图 `/tmp/tcb_converged_draft_list.png`（临时文件，不入仓库） |

结论：`4063916d` 的收敛配置、`e2de334f` 的回执回填、以及 `ba6dc00d` 的
P0/P1 修复在重启后的真实运行时全部生效，写链路与 PBAC 无回归。本轮只做
运行态验证与文档同步，未改运行代码；工作区干净、HEAD=`edc3ddea`。

**P3 种子策略已定、其余项已收敛**（§17.4 / §17.9）：初始化部署确定为
「治理轨初始化部署」，runbook 见 §17.9；存量 `process_model` 三列已回填、
`process_definition_version` 定为保留列、2 个 demo ACTIVE 实例已作废
（400144 因 v4 骨架 + TOTP 门禁保留）。dev 库仍有 v6 持久化在
`ACT_RE_PROCDEF`，不受影响，且**禁止执行初始化 runbook**。

### 17.9 空库初始化 runbook：治理轨初始化部署（2026-12-10 拍板）

**适用范围**：仅 `ACT_RE_PROCDEF` 中目标 key **无任何版本**的全新空库。
收敛后冷启动不自动部署任何流程定义，必须由平台管理员显式执行一次治理轨
部署；dev 库已有 v6 与 8 个 `platform_*` 定义，**禁止执行本 runbook**
（重复执行会生成新版本顶掉当前运行版本，§17.3 P0）。

**环境前置（2026-12-10 隔离空库演练补充）**

- Camunda 引擎表结构必须已存在，且 `ACT_GE_PROPERTY` 需含 `schema.version=fox`、
  `schema.history`、`next.dbid` 等元数据行；只有空表结构而无元数据会触发
  `ENGINE-03055 Version mismatch ... db version is 'null'`，实例无法启动。
- 从零跑全套 Liquibase 会在 `462-resource-presentation-lineage-repair`、
  `463-resource-api-dependency-closure` 等「历史数据修复」changeset 的
  `sqlCheck` precondition 上 HALT（空库没有历史菜单/权限数据）。即全新空库
  **不能只靠当前 changelog 从零初始化**，需由运维提供已执行基线
  （导入 `DATABASECHANGELOG` 或等价基线快照），让实例跳过修复类 changeset。
- 演练环境构造：克隆 dev 库完整表结构 + 非流程业务数据，排除全部 `ACT_*`
  数据与 `process_model`，补回 `ACT_GE_PROPERTY` 元数据并保留
  `DATABASECHANGELOG` 全部已执行记录；全程不碰 dev 库。

#### 0) 前置检查（返回任何行就停止）

```sql
SELECT KEY_, MAX(VERSION_) FROM ACT_RE_PROCDEF
 WHERE KEY_ IN ('tiny_demo_usage_approval','platform_tenant_onboarding',
   'platform_tenant_plan_change','platform_tenant_suspend_restore',
   'platform_permission_publish','platform_role_baseline_change',
   'platform_connector_publish','platform_template_publish','platform_config_change')
 GROUP BY KEY_;
SELECT COUNT(*) FROM process_model WHERE status='DEPLOYED';
```

两个查询都必须为空 / 0。若已有定义，说明不是空库：要走普通治理轨升级
（新建草稿版本 → 部署，会升版本），**不要**做初始化。

#### A) 平台治理流程：复用「部署平台模板」

- 入口：流程建模 → 流程草稿 → 「部署平台模板」按钮（存在可部署模板时可用）。
- 行为：`deployPlatformTemplates()` 对 8 个内置 `platform_*` 模板逐个
  「创建草稿 → `/validate` → `/deploy`」，与手工治理轨调用完全等价。
- 幂等：`templateNeedsRuntimeDeployment()` 跳过已有当前运行版本的模板；
  回归用例 `ProcessDraftList.test.ts`
  `skips governed-rail redeployment when every platform template already has a runtime version`
  钉死「已有运行时版本时零 create / validate / deploy 调用」。
- 预期：`process_model` 8 行 DEPLOYED、8 个 key 各 v1、
  `ACT_RE_DEPLOYMENT` 对应行 `SOURCE_=SAVED_MODEL`。
- **模板 XML 必须取前端当前生成器** `platformDraftTemplates.ts` 的
  `PLATFORM_DRAFT_TEMPLATES[].bpmnXml`（只含 `tp:businessModule` /
  `tp:roleCodes`）。**禁止复用 dev 库 `process_model.bpmn_xml` 的历史行**：
  其中残留 `tp:startPermission` / `tp:approvePermission` /
  `tp:managePermission`，会被 `ProcessModelBusinessValidationService` 判为
  「BPMN 不再承载权限表达式」，`/validate` FAILED、`/deploy` 400。
  演练首次即因取错数据源在 8 个模板上全部失败，换当前前端模板后 8/8 通过。

#### B) demo 审批流程：classpath 种子模板走治理轨

内置模板清单不含 `tiny_demo_usage_approval`，需单独用 classpath 种子模板
`tiny-platform-boot/src/main/resources/processes/demo-usage-approval.bpmn`
（process id = `tiny_demo_usage_approval`）走一次治理轨。

`DemoUsageApprovalModelInvariantsTest.canonicalSeedTemplatePassesGovernedRailValidation`
已钉死：**原始 XML 不需要 `fixBpmnValidationErrors`**，同时通过
`BpmnValidationHelper.validateBpmnXml` 与 `ProcessModelBusinessValidationService.validate`
（含 v4 骨架门禁），因此 `/validate` 会返回 PASSED。

```bash
BASE=http://127.0.0.1:9000
JAR=/tmp/bootstrap.cookies
SEED=/Users/bliu/code/tiny-platform/tiny-platform-boot/src/main/resources/processes/demo-usage-approval.bpmn

# 1) 会话：凭据由运维注入 BOOTSTRAP_USER / BOOTSTRAP_PASSWORD，勿写入仓库
T=$(curl -s -c "$JAR" "$BASE/csrf" | python3 -c 'import json,sys;print(json.load(sys.stdin)["token"])')
curl -s -b "$JAR" -c "$JAR" -X POST "$BASE/login" -H "X-XSRF-TOKEN: $T" \
  --data-urlencode "username=$BOOTSTRAP_USER" --data-urlencode "password=$BOOTSTRAP_PASSWORD" \
  --data-urlencode "_csrf=$T" -o /dev/null
T=$(curl -s -b "$JAR" -c "$JAR" "$BASE/csrf" | python3 -c 'import json,sys;print(json.load(sys.stdin)["token"])')

# 2) 用种子模板创建草稿
python3 - "$SEED" > /tmp/bootstrap-model.json <<'PY'
import json,sys
bpmn=open(sys.argv[1],encoding="utf-8").read()
print(json.dumps({"modelKey":"tiny_demo_usage_approval","name":"导出测试单据审批",
 "description":"governed-rail initial seed","bpmnXml":bpmn},ensure_ascii=False))
PY
ID=$(curl -s -b "$JAR" -c "$JAR" -X POST "$BASE/process/models" \
  -H "Content-Type: application/json" -H "X-XSRF-TOKEN: $T" \
  --data-binary @/tmp/bootstrap-model.json | python3 -c 'import json,sys;print(json.load(sys.stdin)["id"])')

# 3) 治理轨：/validate -> /deploy
curl -s -b "$JAR" -c "$JAR" -X POST "$BASE/process/models/$ID/validate" -H "X-XSRF-TOKEN: $T"
curl -s -b "$JAR" -c "$JAR" -X POST "$BASE/process/models/$ID/deploy"   -H "X-XSRF-TOKEN: $T"
```

预期：`/deploy` 回执带 `processDefinitionId=tiny_demo_usage_approval:1:…`
与 `processDefinitionVersion=1`（§17.7 第一步回填）；`process_model` 两列非空；
部署记录 `SOURCE_=SAVED_MODEL`。

#### 隔离空库演练结果（2026-12-10 01:25~01:27，全部通过）

| 检查项 | 实测 |
|---|---|
| 冷启动 | 9001 隔离实例 `Started in 25.3s`，`STARTER-SB021`=0；部署前 `ACT_RE_PROCDEF` / `ACT_RE_DEPLOYMENT` / `process_model` 均为 0；Liquibase `Run: 0 / Previously run: 729` |
| A) 8 个平台模板 | 当前前端模板 XML 逐个 create → `/validate` PASSED → `/deploy` 200，各 v1，回执带 `processDefinitionId` / `processDefinitionVersion` |
| B) demo 种子 | classpath `demo-usage-approval.bpmn` 原样 `/validate` PASSED → `/deploy` 200，`tiny_demo_usage_approval:1:…` |
| 部署来源 | `ACT_RE_DEPLOYMENT` 9 条全部 `SOURCE_=SAVED_MODEL`，无 SpringAutoDeployment |
| 回填 | `process_model` 9 行 DEPLOYED，三列全部非空且 `process_definition_version=1` |
| 幂等 | `GET /process/models/groups` 9/9 有 `currentRuntimeVersion=1` → `templateNeedsRuntimeDeployment()` 判定 8 个模板全部跳过；按 §17.3 P0 **不做重复部署**，零调用由 `ProcessDraftList.test.ts` 钉死 |
| 写链路 | 单据 `401075` 建单 → SUBMIT 全 200，实例绑 `tiny_demo_usage_approval:1:…`，活跃任务 assignee=3513 |

证据：`/tmp/bootstrap_e2e_evidence.txt`、`/tmp/bootstrap_e2e5.log`、
`/tmp/bootstrap_templates_current.json`。演练结束后隔离库已 drop、9001
实例已停止，dev 库未受影响。

#### 验收清单

- `GET /process/definitions`：9 个 key 各 v1，无 suspended。
- `GET /process/models/groups`：各分组 `currentRuntimeVersion=1`、
  demo 分组不出现误标（§17.2 的 `ACT_RE_PROCDEF` 事实源口径）。
- 建单 → SUBMIT → 审批链路可用，实例绑 `tiny_demo_usage_approval:1:…`。
- 任一步失败：不要重复建单；草稿已存在则复用其 id 从失败步骤继续。

#### 禁区

- dev 库（已有 v6）执行本 runbook；对任何已有定义的 key 重复执行。
- 用 liquibase / 手写 SQL 预置 `ACT_RE_PROCDEF`；改 `ACT_*`。
- 用隔离 key 代替主流程 key 做初始化（那样审批链路仍然找不到定义）。

### 17.10 MANUAL_UPLOAD 直传入口收口与兼容入口下线（2026-12-10）

**裁决（2026-12-10 11:22，用户「不保留兼容」）**：按方案 1 落地，§17.7
「单一部署通道」为唯一口径；设计文档 §474/§475/§1718 的 `/process/deploy*`
兼容约定一并废止。方案 2（保留端点、只加门禁）**不采用**——端点存在本身
就是一个可绕过 `/validate` 骨架门禁、`deployAuthorized()` 授权与
`process_model` 三列回填的旁路。执行前置条件「先写兼容迁移计划」已由
设计文档 **§12.1.1** 满足。

**发现（`cb65fe29`）**：平台流程管理「流程部署」页（`Deployment.vue`）带
「部署流程文件」上传按钮，经 `deploymentApi.deployProcess()` 直传
`POST /process/deploy`（`ProcessController.deploy` 用
`WorkflowDeploymentCommand.Source.MANUAL_UPLOAD`）。该路径不经过骨架门禁、
授权与三列回填，可生成无设计态记录的部署版本，是可用旁路而非死按钮。

**第一轮收口（仅前端 UI 层，`cb65fe29`）**

- `Deployment.vue`：移除 `<a-upload>` 及 `beforeUpload` / `handleUpload` /
  `fileList` / `UploadFileLike` / `UploadOutlined`，改为治理轨提示
  （「部署须经『流程建模』→ 校验 → 部署」）。
- `Deployment.test.ts`：三个上传用例收敛为
  `never exposes the manual upload entry nor reaches the direct deploy endpoint`。

**第二轮：兼容入口彻底下线（本轮）**

| 层 | 处置 |
|---|---|
| 后端端点 | 删除 `ProcessController.deploy` 与 `DeploymentRequest`；`POST /process/deploy`、`/process/deploy-with-info` 均无映射；控制器只保留部署记录查询/删除 |
| 来源枚举 | 删除 `WorkflowDeploymentCommand.Source.MANUAL_UPLOAD`，`Source` 仅剩 `SAVED_MODEL`；引擎 `RESOURCE.source` fact 与 `ACT_RE_DEPLOYMENT.SOURCE_` 恒为 `SAVED_MODEL` |
| 旧设计器 | `ProcessDesigner.vue` 的「部署流程」由直传改为 `createModel/saveModel` → `validateModel` → `deployModel`；成功后用回执设置 `deployedBase`、清空草稿指针，再次部署须走「从运行版本创建修订稿」 |
| 前端 API | 删除 `deploymentApi.deployProcess`；`deploymentApi` 仅保留部署记录查询与删除 |
| PBAC | 新增 `db/changelog/631-retire-process-deploy-compat.yaml` 幂等删除 `/process/deploy` 的 `api_endpoint` / `api_endpoint_permission_requirement` / `api_resource_binding`，以及平台 `process-deployment-create` UI action 及其依赖；`workflow:deployment:create` 权限**保留**（`303` 同时绑定 `/process/models/{id}/deploy`） |
| 单测 | `ProcessControllerTest` 改为断言无映射 + `DeploymentRequest` 不存在 + `Source` 仅 `SAVED_MODEL`；`ProcessDisabledFallbackControllerTest` 改测 `POST /process/models`；`WorkflowTaskClaimPbacMySqlIT` 改用 `SAVED_MODEL`；前端 `Deployment.test.ts` / `Definition.test.ts` / `processIdempotency.test.ts` 移除 `deployProcess` |

**文档统一**：设计文档 §12.1.1 为兼容迁移计划（§1718 前置要求），
§40–47 / §468 / §474–475 / §1715 / §1718 / §1873 已改为单一治理轨口径；
本节由「待裁决」改为「已裁决：方案 1」。两份文档不再冲突。

**保留（历史证据，不改写）**

- `postman/**`、`docs/acceptance/**`、`test-support/**`、迁移
  `506-api-dependency-classification.json` 中的 `/process/deploy` 记录是历史快照，
  保留作为证据链，**不代表当前运行时接口**。
- 已执行的 `db/changelog/175`、`303`、`630` 不修改（Liquibase checksum 约束），
  由 `631` 以幂等 DELETE 覆盖。
- 历史 `ACT_RE_DEPLOYMENT.SOURCE_='MANUAL_UPLOAD'` 行保留不改写；禁止据此
  把当前 v6 判为不可信并回退 v4（§17.3）。

**验证（2026-12-10 11:42）**

| 检查 | 结果 |
|---|---|
| 前端类型检查 | `tiny-platform-ui` 的 `vue-tsc --build` **0 错误** |
| 前端全量单测 | `vitest run` **227 文件 / 2204 用例全过**（流程相关 7 文件 74 用例全过） |
| 后端定向测试 | `mvn -pl tiny-workflow/tiny-workflow-web -am clean test -Dtest=ProcessControllerTest,ProcessDisabledFallbackControllerTest` → **22 tests / 0 failures / BUILD SUCCESS** |
| 无映射回归 | `POST /process/deploy` 与 `/process/deploy-with-info` 均 404；`DeploymentRequest` 类型与 `deploy` 方法不存在；`Source.values()` 仅 `SAVED_MODEL` |
| 631 SQL | YAML 语法校验通过；在 dev 库以 `START TRANSACTION … ROLLBACK` 实跑：幽灵 `api_endpoint` 6→0、`api_resource_binding` 1→0、平台 `process-deployment-create` UI action 1→0；`workflow:deployment:create` 6 行与治理轨 `/process/models/{id}/deploy` 6 行均**保留**；回滚后基线不变 |
| 历史数据 | dev 库 `ACT_RE_DEPLOYMENT.SOURCE_='MANUAL_UPLOAD'` 为 0 行，不做来源守卫（§17.3） |

> **生效边界**：`631` 是新增 changeset，将在 dev 后端**下次重启**时对库生效；
> 本轮未重启 dev（PID 61180 仍在运行），也未改写任何 DB 行。若需立即生效，
> 按 §17.8 的收敛重启流程执行一次并复核 6/1/1 → 0。
> 单独 `-pl tiny-workflow/tiny-workflow-api install` 会因本地 ~/.m2 旧
> `tiny-access-control` jar 缺 `ExecutionContract` 编译失败（既存环境基线），
> 后端测试必须用 `-am` reactor。

**禁区（长期）**

- 禁止在 UI 或控制器上重新暴露任何 `/process/deploy*` 直传入口。
- 禁止在 `WorkflowDeploymentCommand.Source` 重新加入 `MANUAL_UPLOAD` 或任何
  调用方可选来源；部署来源只能由服务端确定为 `SAVED_MODEL`。
- 禁止对已有运行版本的 key 重复部署（§17.3 P0）。

### 17.11 平台流程管理页签顺序（2026-12-10 讨论结论）

页签显示顺序的唯一事实源是 `PlatformProcessModule.vue` 的 `definitions`
数组（`modeling → deployment → definition → instance → task`）。该顺序是
Camunda 数据链的因果顺序：`process_model`（设计态草稿）→
`ACT_RE_DEPLOYMENT` → `ACT_RE_PROCDEF`（运行时事实源）→
`ACT_HI_PROCINST` → `ACT_RU_TASK`。

**「流程定义」是部署后引擎注册的可执行版本，不是「定义流程」这个设计
动作**，因此它必须排在「流程部署」之后；先建模、后定义，两者隔着一层
部署。当前顺序与 §17.7 的治理轨同向，**保持不动**。

其余三处顺序巧合一致但均无语义：`platformRuntime.ts` 的
`PLATFORM_PROCESS_TABS`（仅 `includes` 白名单）、`menuVisibility.ts` 的
tab 数组（仅生成 `detailParents` Map）、DB `menu` 表 `/process` 下 5 个
TENANT 级旧页面子菜单（另一套页面）。默认落点是 `definition`
（`PlatformProcessModule.vue:80` 及 `inferPlatformProcessTabFromPath` /
`buildPlatformProcessTabPath` 兜底），与数组首位 `modeling` 不一致，属
可用但非缺陷；若要改须同步这三处与相关单测，并接受平台侧与租户侧
菜单顺序分叉。
