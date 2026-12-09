# 单据审批模型：结构校验不变量清单（草案）

> **状态：设计已拍板（A），按第 7 节顺序分步落地。2a / 2b / 3 / 4 / 5 步均已落地；
> 第 6 步的模型侧、后端侧、前端属性面板均已落地**（canonical 升级到 v4 骨架、恢复
> `discardFlow` 逻辑删除出口、移除 `platform-reviewer-id` / `platform-candidate-role-id`
> 配置锚点、审批人只由部署模型声明、设计器里可按「处理用户 / 候选组」配置）。
> 后端门禁 **74 用例零失败**（第 12 节），前端定向单测 **6/6 通过**（第 13 节）。
> **运行态已用新 class 重启验证**（14:39，PID 72941，v6 自动部署，3513 待办 200，
> 0 条启动异常）；库里唯一活跃 v4 实例按 14:33 拍板**不物理迁移**，靠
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
  所以「处理用户」第一版是带校验的文本输入，不是远程搜索下拉；若要做成搜索选择器，
  需要后端提供分页/全量选项或另加一个搜索 entry（第 9 章阶段 3 范围）。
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
- `createModeler.test.ts` 新增一例，验证示例值触发提示、非示例值不触发。

注：canonical 资源因注释字节变化，下次构建/重启会自动部署为 v7（合规，
仅注释差异）；库里 v6 已是当前可信定义，活跃 v4 实例仍不迁移。
