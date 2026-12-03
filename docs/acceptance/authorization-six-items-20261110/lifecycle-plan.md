# 第 2 项：有限分配、到期与精确撤销的真实验收方案

状态：**本方案已获批准，正式HTTP验收及清理于2026-11-10完成**。实际编号、时间、回执与未验证分支见 [受限验收报告](restricted-acceptance.md)。下文保留准备方案，不等于全部预期场景已执行。验收使用最终启动后的原dev、正常前端及实际tiny_web，窗口内未重启、未直接写库。

历史准备模板为 [execution-manifest.template.json](execution-manifest.template.json)：授权记录为空、所有新对象与绝对时间未绑定、默认不可执行；该模板不包含网络执行工具。

当前工作边界是修复代码，以及使用既有权限做示例数据 CRUD、拒绝后保留草稿的验证。本文件中的新T/R/R2受限来源与生命周期已有 [本轮批准](restricted-authorization-approval.json)，按正式HTTP方式执行并清理；完整审批 UI 仍缺正式可用的受管导航治理能力或范围明确、另经批准的新来源。本轮不设计或默认为这些缺口新增授权机制。

## 1. 要证明的产品行为

临时分配到期后，原会话已不能再使用该来源的业务权限，但分配行仍保留；管理员仍能选择这条已到期的分配，经过独立审批正式撤销。后来重新授予同一个角色会产生另一条分配，旧撤销申请及旧来源编号不能删除新分配。

第 2 项单独的最小闭环是 **一个新专用平台主体 T、一个新普通角色 R、一条虚构业务行 D、两次分别批准的有限分配 A/B**。A 自然到期后精确撤销；随后授予 B，验证旧请求重放与旧来源请求均不删除 B，再立即精确撤销 B。与 [字段验收方案](fields-plan.md) 合并提交的批准包还明确包含其受限编辑/创建及辅助角色 R2 的跨来源反例；仍共用 T/D，不增加第二条数据。各扩展范围由字段方案逐项限定，不能由第 2 项 read 权利推导。

## 2. 已有主体与角色的只读盘点

2026-11-10 19:06:50（上海）在实际 `tiny_web` 以 `START TRANSACTION READ ONLY ... ROLLBACK` 检查，绑定服务器 UUID `dc67ad14-9914-11f0-8286-9863279b9310`。仅查看账号资格、关联数量和角色元数据，未读取密码或 TOTP 材料。

| 检查 | 当前事实 | 对方案的影响 |
| --- | --- | --- |
| 启用、未删除、平台档案 ACTIVE，且所有作用域均无角色分配的主体 | 0 个 | 没有可直接选用的干净专用平台主体 |
| 1784 | 无分配，但没有平台档案；属于既有 E2E 身份 | 不擅自改变既有账号资格 |
| 3294；3295–3306 | 前者禁用且平台资格 REMOVED；后者均已删除 | 不恢复历史测试账号 |
| 无成员、无权限绑定的非内置平台角色 | 查到 12 个，全部停用且都有审批历史 | 不重新启用旧测试角色；4201/4202 及其关闭来源尤其不得复用 |
| 1481 | 仍有现有广泛权限来源 | 不能给其叠加一个窄角色来证明受限主体的权限消失 |

在“保持已有账号不变、不复活旧来源”的边界下，需要新建 T/R；这是本次验收隔离的需要，并非产品撤销接口要求每次新建账号。执行前必须重新盘点，不能把这一快照当作未来当前态。

**空角色不足以验收。** 普通角色创建确实为空，但正式 GRANT 生效预检要求每个所选角色至少有一个 AVAILABLE/CONDITIONAL 来源；空角色的 `canConfirm=false`，不能靠确认摘要放行。最小 R 因而需要一个正式激活、限定 T 与 D 的业务读取来源。依据：`JdbcRoleAssignmentEffects.java:107–114`、`RoleAssignmentEffects.java:21–31`。

## 3. 已批准的对象与期限（准备方案）

- 操作者拟为现有管理员 **1481**；独立审批人拟为 **3289**。仅使用各自当前正式权限与真实 Session/CSRF；不新增治理权，不更改其账号、密码、TOTP 或原来源。任何当前 PEP 拒绝都停止对应步骤，不临时放宽策略。
- 新主体 T：一次创建、一次正常软删除；用户名用受控前缀 `rbac3_enforce_user_` 加本轮唯一后缀，不采用或重置同名既有账号。新密码仅在运行内存中使用，日志不记录。新账号仍具有正常本人基线权益，不能把“无角色”描述成“不能登录”。
- 新角色 R：`builtin=false, enabled=true, riskLevel=LOW, approvalMode=ONE_STEP`；code 符合 `[A-Z][A-Z0-9_]{1,49}`，无继承、导航、其他成员和治理权。最小业务动作为 `platform:demo:usage:read`，条件同时限定 `SUBJECT.id=T`、`RESOURCE.id=D`、`RESOURCE.productCode=CODE`；D 为本轮唯一虚构行。字段规则固定 `{"readable":["productCode"],"writable":[]}`，id/revision 为系统元信息。纯生命周期方案不授 list/update/create/delete/clear/generate/export；若与字段页面联验，额外闭包以字段方案另列的明确清单为准。
- D 由 1481 通过现有业务创建流程创建并最终删除；使用其既有来源允许的 **`CODE=RV20261031DEMOAUTH`**，不改为新的产品码或扩大 1481 的范围。`productName` 放入本轮唯一 RUN 标记，配合创建 commandId/回执/D 识别归属。当前 demo 表无行，执行前须确认同码仍为 0 行；清理只删除本轮回执绑定的 D，不按产品码批量删除。
- `productName`、creator/createdBy 不是当前 demo 可信策略事实：`JdbcNativeDemoUsageRows.java:135,140` 的对象事实及查询列映射没有这些键，不能靠臆造属性限定来源。RUN 标记只是验收证据，最终授权由精确 D∧CODE 约束。如果另行批准 T 的受限 create 阶段，创建前只能明确约束 T、PLATFORM 与此精确产品码，不能宣称服务端保证“只创建一次”；落库取得 D 后立即撤 create 并收窄读取来源，详见字段方案。
- 提议总窗口不超过 **30 分钟**，不是引用上一轮已结束的处置授权。全部离线准备完成后，在首次创建 T 前冻结 `T0`、`E_A=T0+10 分钟`、`E_B=T0+25 分钟`、`E_cleanup=T0+30 分钟`，保存 UTC 与上海展示值。A 的 `requestedEndTime=E_A`；B 的 `requestedEndTime=E_B`。B 是预先明确批准的第二次独立授予，不是续期 A。任何重试、重新登录、审批、重放都不得重算截止时间；超过阶段截止即停止该阶段新授权并进入清理。
- 创建账号、角色、唯一业务行和两次有限授予、两次撤销、必要负向调用及保留审计均需本轮明确授权。T/R/D 的实际编号只能在创建回包后补入同一冻结清单；不能扩大为任意账号、角色或业务行。
- 合并验收中的 R2 及其有限分配也必须记录精确 ID/世代，期限不越固定总窗口，按字段方案绑定对 D 为 FALSE 的来源条件。结束前走同样独立审批的精确撤销、清源、停用；不能因 R2 对 D 无效就遗漏实际角色分配的清理。此辅助角色不改变 A/B 的原期限或旧请求目标。

### 已证实的页面前置：当前不能直接完成 UI 申请和审批

[实际按钮投影](approval-ui-projection.txt) 显示，1481 读取审批列表成功，但 `/sys/navigation/ui-actions?pagePath=/platform/role-assignment-requests` 返回 `items=[]`。[导航只读证据](approval-navigation-readonly.txt) 对应 9430–9434 均未授予 role1040。后续同 UUID 只读检查确认：1481 和 3289 已有 `MENU:312→MENU:653` 父链，各自当前角色闭包没有这些审批按钮；role1040 的当前持有人有 **1481/4212 和 3287/4214**，均为无期限 ACTIVE 分配，导航修订为 26。

- 当前唯一接受 `assignmentTargets` 的正式页面是 `/platform/role-assignment-requests`。用户治理只支持 `addRoleIds/removeRoleIds` 或跳转此页；ONE_STEP 角色不可直接变更，不能借它替代到期来源的精确撤销。
- 真实 UI 发起需要申请人可见 **`UI_ACTION:9430 / submit`**；独立审批需要审批人可见 **`UI_ACTION:9432 / approve`**，并有该行当前 `allowedActions`。9430 是通用 GRANT/REVOKE 申请入口，不是“只新增精确撤销按钮”。9431 详情、9434 本人取消、9433 拒绝按确需的 UI 场景单独列入，不能批量默认补全。列表 200 也不证明后续对象预检或审批获准。
- **不向共享 role1040 补导航，不修改3287的展示资格。** 若选择完整 UI 验收，需另行明确批准、设计仅面向1481和3289各自的独立有限来源；来源/角色/期限/清理目标尚未绑定，本轮尚无该授权。不能声称“空的显示角色可直接分配”：新 GRANT 仍须通过生效预检。独立来源设计不得因此暗授治理权、修改原来源或账号；预检不可行时记录阻塞。
- 只读再核查确认：3289 的现有正式审批角色 **4091** 由 `pbac_role_reviewer_initialization` 的一份回执保护，当前唯一持有人为3289；其另一个当前角色4182属于受管治理来源。1481的4181也受管。`RoleNavigationGrants.java:63` 对纯导航变更同样调用 `ManagedGovernanceRoles`，因此不能通过普通页面给4091添加9432，不能把独占持有人当成可编辑证明。1481的另一个独占角色4089是本人账号基线，没有submit绑定；`RoleNavigationGrants.java:203–214` 要求目标角色自身完整的已激活业务组，不能仅往4089添加9430而借1040的业务权通过。
- **在当前不扩权、不改受管来源、不补共享1040的边界下，没有完整 UI 可执行路径。** 显示差异涉及1481的9430、3289的9432，但当前没有可用且满足该边界的普通目标角色。不能请求一个“只加导航即可”的不可执行批准；这是未闭环前置，不是可以立即提交的配置命令。不得直接SQL改导航、删除回执保护，或为补验收默认新建带治理权角色。
- 不增加显示来源时，可以选择使用真实 Session/CSRF 的现有正式 HTTP 入口，保留当前 PEP、独立审批和来源复核；结果只能记为 **HTTP 验收**，不能把浏览器控制台调用或脚本请求记为真实按钮/表单验收。本轮已明确选择该正式HTTP方式并执行；没有增加显示来源。
- 如另批新的显示来源，其有限授权及显式回收必须独立纳入清单；导航关系本身不会因测试主体 T 的分配到期自动撤回。不得把业务来源到期当作显示配置已清理。

## 4. 正式接口与执行顺序

### 准备与新建

1. 核对当前运行产物、服务器 UUID、`tiny_web`、515 真实 SpringLiquibase 执行证据、UTC/存储时区转换、1481/3289 的真实独立认证。先解决上节的 UI/HTTP 证据方式及相应授权前置，未解决不开始造数或计时。记录全部受保护既有授权和账号的基线摘要。只读确认所有创建/审批/撤销/清理入口有当前权限；预检并不保证未来提交一定允许。
2. `POST /platform/user-provisions` → **201**，原子创建全新统一账号、ACTIVE 平台档案和本地口令；返回 `userId` 字符串及修订。不要混用只建立已有账号平台档案的 `POST /platform/users`。

   ```json
   {"commandId":"<本轮固定 UUID>","username":"rbac3_enforce_user_<run>","userCode":"<本轮唯一编码>","profile":{"displayName":"授权生命周期验收 <run>","email":null,"phone":null},"initialPassword":"<仅运行内存提供>"}
   ```

3. `POST /sys/roles` → **201**；保存返回 R。正文仅含 `name/code/description/builtin/enabled/riskLevel/approvalMode`，不夹带成员或权限。回读确认创建时确实为空。
4. 先确认 `productCode=RV20261031DEMOAUTH` 的当前行数为 0；1481 经 `/demo/export-usage/prepare/create` → `/commit/create` 建立唯一虚构 D，`productName` 带唯一 RUN 标记；记录 D、固定 CODE、完整创建回执、当前修订。不得以 clear/generate 批量造数。复用字段方案的完整合法数据定义与正式确认流程，不为测试绕过字段校验。
5. 从当前权限目录解析唯一 `platform:demo:usage:read` 的权限 ID P，不能硬编码历史 P。`GET /sys/roles/R/permission-grants/P` 应为 `revision=ABSENT`，再 `PUT` 同入口，以 `commandId`、`expectedRevision:"ABSENT"`、字符串化的完整 `conditionDocument` 保存上述 T∧D∧CODE 条件。回读条件、来源激活回执、实际绑定及修订；这一步使用统一原生来源命令，不先授无限范围后再收窄。若联验字段，带明确 `fieldRulesDocument`，不丢失字段限制。T 在尚无分配时 `GET /demo/export-usage/D` 应 **403**。

### 有限分配 A、自然到期与正式撤销

6. 1481 使用同一正文依次 `POST /platform/role-assignment-requests/precheck` → **204**、`POST /platform/role-assignment-requests` → **200** 返回一条 PENDING 的 `G_A`：

   ```json
   {"targetUserId":123,"roleIds":[456],"actionType":"GRANT","reason":"<run>:A","requestedEndTime":"<固定 E_A，带 Z 或显式偏移>"}
   ```

   `123/456` 仅为 JSON 类型示意，执行时必须分别替换为冻结的 T/R。对象条件可导致 **409 `ROLE_ASSIGNMENT_REVIEW_REQUIRED`**；只有 `canConfirm=true`、人工核对当前完整报告后，才手动再次提交其 `activationReviewDigest`。申请与审批分别复核各自的当前报告；不自动确认，不将旧摘要套入新期限。`canConfirm=false` 则停止。
7. 3289 `POST /platform/role-assignment-requests/G_A/approve`，正文只有 `comment` 及确有需要的当前 `activationReviewDigest` → **200/APPLIED**。审批不能提交或修改期限。回读 A 的实际 `end_time` 等于 E_A，记录 A 的 **字符串 ID 与世代 gA**、审批人与请求人、审计/回执编号。T 同一真实 Session 读取 D 应 **200**，且输出符合已批准字段范围。
8. 到 E_A 后先保持 A 物理行存在，T 用原 Session 再读取 D 应 **403**。只读回查 A 的 id/end_time 与请求历史，证明“到期拒绝”发生在正式删除前；不能靠退出登录、停用账号或提前删来源制造此结果。
9. 1481 `GET /platform/roles/options?targetUserId=T&actionType=REVOKE&limit=500`，确认已到期 A 的 ID、世代、状态和起止时间。只有 UI 前置已获明确批准并实际满足时，才在页面选择来源、填写表单并提交；否则明确选定 HTTP 验收后保留回包证据，不声称完成页面步骤。使用下列正文分别预检、提交精确撤销 `Q_A`，预期 **204/200 PENDING**；REVOKE 不带 `requestedEndTime`。

   ```json
   {"targetUserId":123,"roleIds":[456],"actionType":"REVOKE","reason":"<run>:revoke-A","assignmentTargets":[{"roleId":456,"assignmentId":"<A>","expectedRevision":"<gA>"}]}
   ```

   `assignmentId/expectedRevision` 必须直接保留服务端十进制字符串，不能转 Number。1481 尝试自批 Q_A 应受控 **400 或由前置权限拒绝为 403**，不得删除 A；只有在确实到达独立审批守卫时才把它记为自批守卫证据。3289 使用固定评论正式审批 → **200/APPLIED**；回查仅 A 被删除，`Q_A` 仍永久绑定原 `(A,gA)`。当前 REVOKE 对象策略及受管来源保护持续生效。

### 新分配 B 与旧请求反例

10. 在 E_B 前，用相同 T/R 和预先冻结的 E_B 另行提交并由 3289 审批 `G_B`，取得新分配 `(B,gB)`，必须 **B≠A**。不要求 `gB>gA`：世代属于各自来源，两个新 ID 的初始世代可能相同。自然到期本身也不必推进 gA。
11. 3289 用原 Q_A、原评论重放 approve。当前权限仍允许时应 **200，返回原 APPLIED 结果且无新删除**；若当前 PEP 拒绝，只记拒绝证据，不把它冒充成功幂等重放。分别只读确认 B 的完整行、世代、期限与 G_B 审计不变，T 仍可按当前来源读取 D。
12. 1481 用旧 `(A,gA)` 再做 REVOKE 预检应 **409**；不能根据同一 roleId 自动改绑 B。再用 B 的 ID 与错误世代预检应 **409**。缺少 `assignmentTargets`、数字而非字符串 ID、REVOKE 夹带期限应 **400**。每次反例之后确认 B 未变，不把返回码当作唯一证据。
13. 立即按当前 `(B,gB)` 创建新 `Q_B` 并由 3289 独立审批，不等待 E_B；回查 B 已删除、T 原 Session 对 D **403**。第二次撤销只能针对 B，不重用 Q_A 或修改其持久目标。

## 5. 清理与失败处理

清理在异常路径同样执行，所有操作仍走当前正式权限。新授予只在冻结窗口内允许；取消、精确撤销、移除本轮来源和停用角色不因脚本窗口关闭而被客户端拦截。到期并不代表清理已完成。

1. 仅取消本轮本人 PENDING 申请：`POST /platform/role-assignment-requests/{id}/cancel` → **204**；或由独立审批人使用正式 reject。APPLIED 请求不能 cancel；必须对其仍存在的精确分配另发 REVOKE。超时/断线先按本轮编号回读提交结果，不盲目重建来源或重复创建账号。
2. 精确撤销所有本轮剩余 A/B。即使已过 end_time，仍使用读取到的 ID/世代走审批；不要调用旧 role-only 接口猜测目标，更不能直接 SQL 删除。若漂移/策略拒绝，保存实际残留并报告未闭环，不覆盖他人变更。
3. `PATCH /sys/roles/R/permissions` 用明确 `addPermissionIds:[]`、`removePermissionIds:[P...]` 清除本轮绑定；回查原生条件、当前激活来源、导航和分配均为零。不可变回执/来源修订墓碑保留。若有联验新增权限，仅移除清单内本轮绑定。
4. `PUT /sys/roles/R` 保持原 code/name/risk/approval 等定义，仅 `enabled=false` → **204**。**有审批历史的 R 不能物理 DELETE**：`JdbcRoleDefinitions.assertUnreferenced` 包含所有状态的 `platform_role_assignment_request`；正常终态是“无分配/无权限/已停用角色 + 保留历史”，不删审计绕过限制。
5. 1481 用当前 D 修订走 `/demo/export-usage/prepare/delete` → `/commit/delete`，只删除创建回执绑定的 D；回查 D 消失、固定 CODE 的行数回到基线。若出现他人新建同码行，仅记录漂移，不删除它。先完成 T 403 证据再删 D，防止把“行已删除”误当撤权效果。
6. `GET /platform/identities/T` 取得当前账号修订，再 `POST /platform/identities/T/deletion`，正文 `{"commandId":"<固定删除 UUID>","expectedRevision":"<当前字符串修订>"}` → **200**，核验软删除及旧 Session 失效。分配期限只约束角色权益，不自动删除账号，必须独立完成这一步；不删除或改写历史用户名与审计。
7. 最终只读核验：本轮无角色分配、PENDING 申请、业务行、当前原生来源或导航；R 停用、T 已软删除；保留创建/授权/审批/撤销/删除回执及必要版本信号。受保护既有行与基线一致；新审计、修订墓碑、停用 R 和删除后的 T 是明确留痕，不宣称全库零差异。

## 6. 本方案的证据边界和复用入口

- 正式 GRANT DTO 只有可选结束时间，没有未来 `startTime` 或分配 `status` 输入；因此本轮自然到期可真实构造，未来生效/DISABLED 分配不可用已提交 SQL 造夹具。其分支已有定向测试，不能写成这次 HTTP 已验证。
- 缺精确来源的历史 PENDING REVOKE 会受控 409，保留 cancel/reject；当前新接口不能再创建这种旧申请。只读盘点当前没有可安全使用的此类专用申请，故本轮不伪造历史数据。这一分支引用回归测试，不冒充真实旧申请验收。
- 同一目标/角色/动作的 PENDING 唯一约束限制并存撤销申请。本轮证明旧 **APPLIED** 重放和旧源预检不会误删 B；不能由此外推“旧 PENDING、外部并发删除重授”的真实并发结果。需要另行可控夹具或批准的并发验收。
- 双节点权限传播、长任务原委托与 >2^53 人造来源 ID 均不在本最小真实写入切片内；字符串边界由已有 DTO/序列化回归另计。
- 可复用 `docs/acceptance/authorization-product-review-20261105/http_session.py` 的真实 Session/CSRF 通道与只记录脱敏响应的方法。`docs/acceptance/configured-action-authorization-20261109/all-actions/execute-finite-disposition.py` **已退休且执行入口封闭**，只读借鉴其逐步 journal、精确清理回读模式，不能重开、改目标后执行或引用旧授权期限。
- 后续执行器必须先具备冻结清单、固定 deadline、逐请求 journal、拒绝后不自动重放、finally 清理及最终只读残留检查；当前仅制定方案，没有执行器成功证据。

代码定位：[新账号和删除入口](../../../tiny-identity-access-web/src/main/java/com/tiny/platform/application/controller/user/NativeIdentityController.java#L56)、[审批 DTO 与 HTTP 入口](../../../tiny-access-control-web/src/main/java/com/tiny/platform/application/controller/role/PlatformRoleAssignmentRequestController.java#L48)、[旧请求重放与审批](../../../tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/role/service/PlatformRoleAssignmentRequestServiceImpl.java#L303)、[精确来源复核及删除](../../../tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/role/service/RoleAssignmentSyncService.java#L173)、[历史角色删除保护](../../../tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/role/pbac/JdbcRoleDefinitions.java#L139)。这些源码描述当前实现，不替代将来实际 Session、审批、MySQL 和清理回执。
