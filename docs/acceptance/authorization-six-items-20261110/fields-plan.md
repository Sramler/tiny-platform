# 受限字段、范围与到期撤权：正式验收准备

状态：用户已明确批准本方案的一个专用账号、两个角色及一条虚构数据，见 [本轮授权范围](restricted-authorization-approval.json)。本方案已于21:01:07–21:22:03执行并清理，实际编号、固定期限和逐项证据见 [受限验收报告](restricted-acceptance.md)。下文保留准备方案，不将每个预期步骤视为已实测。审批使用现有正式 HTTP 及独立审批身份，不补审批页面展示入口，不将 HTTP 记作页面审批验收。字段实现及定向结果见 [field-coverage.md](field-coverage.md)，审批生命周期方案见 [lifecycle-plan.md](lifecycle-plan.md)。

## 已核对的前置与不能替代的证据

- 本机目标为 `tiny_web`、server UUID `dc67ad14-9914-11f0-8286-9863279b9310`。本轮只读盘点时 `demo_export_usage` 为 0 行；正式执行前再读一次并保存基线，不能据此删除后来新增的其他数据。
- 实际字段能力只有 PLATFORM/TENANT 的 demo usage create/read/update 共 6 动作、36 字段；create 仅写、read 仅读、update 读写。`metadata` 等是原子字段，不支持 JSON 子路径授权。其他业务、独立导出列权限和后台生成不是这 6 动作的隐式扩展。
- 1481 的当前候选来源包括 assignment 4212 / role 1040 的完整 read/update/create 字段，以及 list/delete；未发现 generate。主审已核对现有 create/delete/update 范围要求 `productCode=RV20261031DEMOAUTH`，因此必须沿用这个允许的产品码，不能换新码后为了测试放宽来源。候选来源盘点不替代当前正式 PEP。给 1481 叠加窄角色不能证明字段受限，因为宽来源仍可贡献字段。
- 审批同伴于 2026-11-10 19:06:50（上海时间）只读核对：无同时满足启用、未删除、ACTIVE 平台资格、全部作用域零 assignment 的现有主体。1784 无平台资格，3294 已停用/REMOVED，3295–3306 已停用或删除；历史停用空角色也不复用。不得复活这些主体或历史有限来源。
- 因而真实受限反例需要本轮明确批准的新主体 `T` 和新普通角色 `R`。普通角色先创建为空，再显式配置；**空角色不能直接完成正式 GRANT**：当前分配效果审查要求有 AVAILABLE/CONDITIONAL 的已激活来源，空 entries 不可确认（`JdbcRoleAssignmentEffects.java:107`、`RoleAssignmentEffects.java:21`）。第 2 项生命周期可共用本计划精确 read 来源。

## 已批准的范围（准备方案）

执行清单先冻结以下值；任何未绑定项保持准备状态，不发写请求：

| 名称 | 精确约束 |
| --- | --- |
| T | 本轮新专用统一账号及 ACTIVE 平台资格；记录稳定 ID。原账号、原角色、口令和原来源不变。新账号认证材料只交给正常认证流程，证据不保存凭据。 |
| R | 本轮新非 builtin、非受管、无继承的 PLATFORM / ONE_STEP 普通角色；只分配给 T。实际 code 遵守 `[A-Z][A-Z0-9_]{1,49}`，不复用退休 code。 |
| RUN / CODE | RUN 为本轮唯一标识；CODE 固定为现有允许的 `RV20261031DEMOAUTH`。productName 使用本轮唯一标记，metadata（由已有全字段身份设置时）保存 RUN。先确认同码 0 行；若不是 0，停止并重新核对精确范围。productName/metadata/RUN 不是当前 PBAC 可信属性，不能假装成为创建条件。 |
| D | 正式创建回执返回的唯一字符串 ID；保存其 revision 和定义摘要。read/update 最终条件同时绑定 D 与 CODE。 |
| G / V | 原有具备相关治理权的申请人、独立审批人；二者按现行分离规则选择，不能把 T 的业务角色变成治理来源。每次仍走当前最终 PEP。 |
| E / E_A / E_B | 预先固定 UTC 带 Z、秒精度的总截止 E（建议最长 30 分钟），以及第一分配自然到期 E_A 和可选替代分配截止 E_B；`E_A < E_B <= E`。这不是旧 916/920 的授权或旧期限。审批延迟不重算截止。 |
| A / g / B | 正式回执中的首分配 ID、当前 ASSIGNMENT generation、可选新分配 ID；全部按字符串保存。自然到期不会自动推进 g。 |
| R2 / A2 | 同一已批准范围内的一个辅助普通角色及其有限分配，只给 T、同一 D∧CODE 的 read 动作，用于跨来源字段反例与合法并集；不新建第二行、不给其他动作。 |

最小 read/update/到期子集只新建 **一个 T、一个 R、一条虚构数据 D**；完整已批准验收包另包含下文的同一 CODE 短暂 create 和一个辅助 R2（总计一个 T、两个角色、一条数据）。一次性说明这些阶段的精确动作、字段和总截止，执行中不再零碎扩权；批准未包含的阶段保持未验证。不给 T delete/clear/generate/export 或治理动作。既有 D 的批准不能推导未创建对象的权限。

## 一条虚构记录与来源配置

基础方案由当前已具备 create 与 delete 的 1481 通过正式 prepare/commit 创建。数据只用虚构值，例如：

```json
{
  "usageDate": "2026-11-10",
  "productCode": "<CODE>",
  "productName": "E2E_FIELD_<RUN>",
  "planTier": "standard",
  "unit": "COUNT",
  "usageQty": 1,
  "unitPrice": 1,
  "amount": 1,
  "currency": "CNY",
  "billable": true,
  "status": "UNBILLED",
  "description": "before",
  "apiKey": "fixture-marker-not-a-credential",
  "metadata": {"acceptanceRun": "<RUN>"}
}
```

这 11 个必填字段来自 [NativeDemoUsageDefinition.java:27](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/NativeDemoUsageDefinition.java#L27)。未提交可选字段由服务端补 null；不是要求调用者发送全部 36 个键。`apiKey` 只是无效标记，不放任何真实密钥。若当前 PEP 拒绝 1481 建立或清理这一记录，停止并报告，不补权。

在角色功能授权页面，对 R 原子保存以下独立来源。permission ID、navigation key、revision、catalogRevision 只能取当前正式 GET，不能沿用旧数据库 ID 或混用 menu/ui_action 命名空间。

| 动作 | 可信资源条件 | fieldRulesDocument |
| --- | --- | --- |
| `platform:demo:usage:list` | `native-demo-usage-dataset`：RESOURCE.id 等于 Text("dataset") 且 tenantId 等于 Text("PLATFORM") | 无字段能力，不提交虚假字段规则。list 本身不授予行读取。 |
| `platform:demo:usage:read` | `native-demo-usage-row`：RESOURCE.id 等于 Text(D)、productCode 等于 Text(CODE)、tenantId 等于 Text("PLATFORM")，三项 ALL | `{"readable":["productCode","productName","description"],"writable":[]}` |
| `platform:demo:usage:update` | 与 read 相同的精确行条件 | `{"readable":["productCode","productName","description"],"writable":["description"]}` |

上述是类型明确的条件内容，`conditionDocument` 必须由当前结构化条件编辑器/生产 codec 编码；不能把点号文本当属性名。可在当前 schema 确认支持后再增加 SUBJECT.id=Text(T)，但不假造 productName/creator 属性。[JdbcNativeDemoUsageRows.java:135](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoUsageRows.java#L135) 的事实与 SQL 映射只提供 id/tenantId/revision/productCode/status/billable/departmentId 等；RUN 仅用于回执对账。grantLimitsDocument 不凭空设 ALL，也不为 T 加入授予能力。list 与 row 的 resource/schema 不同，**不得把同一个行范围机械共享给 list**；read/update 可显式共用这一个行条件，但保留各自动作的字段读写规则。

真实页面路径是 `/export/testData`。只选当前 PLATFORM 页面、完整父链、`demo-usage-view` 与 `demo-usage-update` 手势，以及实际闭包所需上述 list/read/update；不选 create/generate/clear/delete/export。只读 SQL 曾见 menu 31→17 和 306→322 两条候选路由，实际 scope、节点 key 与可用分支以当前导航目录为准，不能靠裸 ID 选错分支。若真实页面有额外必需依赖超出这三动作，记录阻塞并审查，不能自动授予。

配置入口与 DTO：

- `GET /sys/roles/{R}/navigation-grants` 取三种当前修订和目录；`GET /sys/roles/{R}/permission-grants/{permissionId}` 取字段能力、类型化属性和来源修订。
- 页面“功能 / 数据范围 / 字段权限”修改暂存于 `NavigationGrantEditor`。通过 `PUT /sys/roles/{R}/navigation-grants` 一次提交 `commandId, expectedRevision, catalogRevision, expectedBusinessRevision, addKeys, removeKeys, businessConditions, removeBusinessPermissionIds, explicitBusinessPermissionIds, sharedScopes`。每个 businessConditions 项为 `{permissionId, expectedRevision, conditionDocument, fieldRulesDocument}`；新来源只在当前 GET 确认 absent 时使用 `ABSENT`。
- 合法字段名来自当前 GET 的 capabilities，拒绝未声明字段和重复字段，不填通配。服务端 [RoleNavigationGrantUseCase.java:24](../../../tiny-access-control-web-api/src/main/java/com/tiny/platform/accesscontrol/adapter/web/api/RoleNavigationGrantUseCase.java#L24) 与 [FieldRulesCodec.java:14](../../../tiny-access-control-jpa/src/main/java/com/tiny/platform/accesscontrol/infrastructure/jpa/pbac/FieldRulesCodec.java#L14) 是实际契约。

## 正式分配与页面 / HTTP 步骤

1. **仅草稿阶段可先做。** 以既有治理身份打开 R 的功能配置，逐项填入条件与字段，切换功能确认原输入仍在；取消后没有 PUT、没有 revision 改变。当前尚无 R 时只能复用已经完成的既有角色草稿证据，不创建“临时权限”来演示草稿。
2. **原子配置拒绝。** 针对本轮 R，保留一个完整有效草稿，在正式请求中使用过期的 `expectedRevision` 或 `expectedBusinessRevision`，验证 409、角色导航/业务来源/条件/字段规则全部保持原快照，页面草稿不清空且不自动重试；重新 GET 后由人手动确认再提交。实际 403/428 也应保留本次草稿，不能为了制造 403 改掉既有治理人的常态权限。当前页面处理见 [NavigationGrantEditor.vue:596](../../../tiny-platform-ui/packages/access-control-ui/src/pages/role/NavigationGrantEditor.vue#L596)。若主体或 scope 已改变，或重新读控制面返回 401/403，旧授权上下文草稿应失效；这与普通保存拒绝时保留草稿不是同一场景。
3. **有限 GRANT。** 用现有 `POST /platform/role-assignment-requests/precheck`，随后提交同一 `targetUserId:T, roleIds:[R], actionType:"GRANT", reason:RUN, requestedEndTime:E_A`；如预检要求部分范围确认，原报告 digest 原样进入显式提交，不能强行通过。独立审批人通过原 approve API，仅 comment/digest，不得改变申请已固定期限。记录 APPLIED 与实际 A/g/start/end，计时不因审批晚到重置。精确 DTO 见 [PlatformRoleAssignmentRequestController.java:100](../../../tiny-access-control-web/src/main/java/com/tiny/platform/application/controller/role/PlatformRoleAssignmentRequestController.java#L100)。
4. **非空受限查看。** T 正常登录 PLATFORM，加载页面，`GET /demo/export-usage?purpose=view&page=0&size=1&productCode=CODE` 只返回 D，总数为 1；详情 `GET /demo/export-usage/{D}` 中 definition 只有上述三个字段，apiKey/metadata 键不存在，不以 null 或空串泄漏存在性。`fieldAccess` 与返回键一致。使用未授权过滤字段如 status 时不泄漏匹配结果；可返回拒绝或无结果，按正式契约判定，不能以管理员替代 T。
5. **受限编辑。** 打开编辑需要 `GET /demo/export-usage/{D}/edit`；productCode/productName 只读、description 可写，隐藏字段不显示。仅将 description 改为本轮唯一 after 值；保存响应只含命令/修订/ID 回执，重新 GET 再看受限投影。浏览器实际保存调用 prepare 后立即 commit，[demoExportUsage.ts:40](../../../tiny-platform-ui/packages/export-ui/src/api/demoExportUsage.ts#L40)，不是只读 dry-run。
6. **越界保存与原子性。** 用同一 T 的正式 prepare/update 输入，分别加入 `apiKey` 的错误值、猜中的原值、`apiKey:null`，以及改变只读 productName；均不得提交成功，D 的 revision 和定义摘要保持原值，不能产生已应用 mutation receipt。未知字段应按 400 契约拒绝。真实 API 负向请求与浏览器正常表单分开记证；不能把浏览器没渲染输入框当服务端拒绝证据。可重现的前端 prepare/commit 失败应保留用户编辑内容且不自动重放；来源/身份版本失效时按产品安全契约关闭旧上下文。
7. **撤编辑保留查看。** 由 G 对本轮 R 原子移除 update 业务来源及 update 手势，保留 list/read/页面/父链/view。仅取消手势不算撤权。提前拿到的 update prepare 证明在撤权后 commit 必须拒绝且 D 不变；新的 GET edit/prepare update 也拒绝，GET read 与 purpose=view 仍 200 且字段不变。页面刷新后可独立查看，没有编辑入口。此处不能用重新登录或关闭 T 来掩盖撤权。
8. **自然到期。** 等待服务端时间越过已固定 E_A，原 Session 的 read/编辑请求应拒绝（必要的权限刷新不得续期 A），D 不变。列表是否 403 由 list 来源是否同一 A 决定；不能只凭菜单消失下结论。记录服务端时间与请求的最小元数据，不记录 Cookie、CSRF、完整 current-user 或全部权限。
9. **到期来源正式清理与防复活。** REVOKE 申请携带 `assignmentTargets:[{roleId:R,assignmentId:A,expectedRevision:g}]`，旧 role-only REVOKE 不充当该证据。按独立审批流程删除 A。若执行 replacement 检验，须在总 E 之前另正式申请 B，截止只能是预先固定 E_B；同审批人、同 comment 重放旧 APPLIED REVOKE 不能删除 B。随后精确撤销 B。不得在 E_A 已过后偷偷改回 E_A、续签或重新计 30 分钟。未来 start/status 来源当前没有正式 GRANT 创建入口，记录未验，不写库制造。

最小真实数据范围始终是 D∧CODE；列表 dataset 来源不能解除逐行范围。为了证明“已有其他数据不返回”而额外建第二行，属于单独夹具扩展；当前数据库为空时，只能证明一条受限非空行和错 ID 拒绝，不能声称已经做了两条真实行之间的隔离。

## 受限 create 的确认缺陷与追加验收范围

只读审查确认并在本轮修复了一个问题，不能用“只验编辑”掩盖：修复前创建抽屉对 create 字段编辑恒开放，发送全部 36 个键，包含用户没填的 metadata:null 和可选默认值。后端 [JdbcNativeDemoUsageRows.java:78](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoUsageRows.java#L78) 将缺省字段补 null，但要求写权的集合仅为 supplied keys 加实际非 null 字段。因此只具备 11 个必填字段写权的合法 create 本可通过，旧 UI 却增加 25 个字段要求并拒绝。

本轮最小修复使用 [testData.vue:306](../../../tiny-platform-ui/packages/export-ui/src/pages/export/testData.vue#L306) 的“添加可选信息”内容选择：[字段集合:850](../../../tiny-platform-ui/packages/export-ui/src/pages/export/testData.vue#L850) 初始只显示 11 必填；用户选中的可选控件才显示并随请求提交，[请求筛选:1281](../../../tiny-platform-ui/packages/export-ui/src/pages/export/testData.vue#L1281) 保证取消选择后无键，选中后清空仍提交对应 null/空值。该选择不是权限开关，也不从 read/update 推断 create；原可选默认值只在用户明确选择后显示并保存，避免界面显示默认却默默存 null。拟值依赖权限仍由现有 prepare 最终判定，拒绝保留草稿，不新增端点或绕过 PEP。

第一批定向回归为页面 14 + API 8 = 22 passed。随后审查确认并修复了命令重试及全局 403 跳页两个关联问题：页面保存持有原 input/preview/commandId，该阶段曾允许显式重放原commit，最终已由下述只读结果确认取代，不能作为当前操作说明；首次明确业务拒绝且从未 UNKNOWN 后，下一次用户手动“保存”使用新 ID 重新 prepare，即使内容未变，也不会反复撞过期确认。没有额外暴露准备协议的按钮，验证完成后也不自动提交。POST prepare/commit 的 create/update 业务 400/403/409 通过精确标记留页，401、作用域失效和授权刷新保持原安全处理，428 保持通用二次验证及手动再提交。拦截器复用 Problem 原因解析，覆盖 error/errorCode/code/extensions，并让具体原因优先于通用 type；真实 tenant_mismatch/decommissioned/frozen/invalid_active_scope 均保留全局处理。只为真实匹配的业务拒绝打私有标记，不把任意客户端 status=403 当作回滚证明。

提交超时、5xx、成功响应后上下文漂移、回执缺失或 commandId/对象/预期 revision 不匹配，均保留 UNKNOWN；后续 403 不能推翻先前未知结果。只能由用户手动重试冻结的原 commit，不重跑可能受旧 revision 阻断的 prepare，也不提交后来修改的草稿；原提交确认成功后仍保留新草稿，明确没有再次保存。inflight 禁止并发保存及修改；未知结果时不允许关闭/重开抽屉假装旧命令已结束。

最终回归于 2026-11-10 19:49:53 启动：`testData.test.ts` **17**、`demoExportUsage.test.ts` **20**、真实响应拦截器 `request.test.ts` **108**，合计 **145 passed**；`npm run type-check` 与限定 `git diff --check` 通过。抽屉测试模拟 Ant Design Vue 先 emit update:open(false) 再 close 的真实顺序，受控 open 在未知/在途时保持打开，空闲草稿正常关闭。日志 `/private/tmp/tiny-six-items-demo-draft-final.log`、JSON `/private/tmp/tiny-six-items-demo-draft-final.json`、类型检查 `/private/tmp/tiny-six-items-demo-draft-typecheck.log`。独立同伴已复核当前错误分类与命令状态，未发现新的阻断问题。这些组件/API/拦截器 mock 测试不替代下述真实受限来源和正式数据库验收。

**结果查询补充（实际HTTP已验，页面重载未验）：** 已实现 create/update 的独立只读结果查询。浏览器仅保存原 commandId，重载后查询原结果，不自动重放提交，不持久化敏感草稿。当前来源和对象鉴权仍须通过；来源撤销、对象不可读取或状态不一致时保留 UNKNOWN，不能将后续 403 当作原写入未发生。确认 APPLIED 才采纳原最小回执；同事务锁定准备记录且确认已过期、未消费、无回执时才可返回 NOT_APPLIED_FINAL。后端 48 项、前端 163 项回归及边界见 [结果查询证据](result-evidence.md)。517已由真实SpringLiquibase执行。实际APPLIED/UNKNOWN/NOT_APPLIED_FINAL、撤权403及过期commit403见受限验收报告；没有用故障注入或组件测试冒充真实断线/重载页面验收。

若真实验收同时覆盖受限 create，改为 **T 自己创建唯一那一行，1481 不先建第二行**，并另明确批准：

1. R 先具有 PLATFORM + 精确现有 CODE 的 create 来源，writable 仅上述 11 必填，readable 为空；不能使用未分配的 D，也不能把唯一 productName 当可信条件。页面若必须 list/read，read 也暂限定这个已确认 0 行的 CODE；禁止给所有行。执行前同 CODE 必须 0 行。
2. 填完 11 必填、未操作可选项，检查网络 payload 仅 11 键；正式创建成功后所有未选可选字段为 null。用户明确输入无权可选字段，应在 prepare 被拒绝并保留草稿；显式清空也是有意提交，不绕过写权。已失败准备不得产生 D 或已应用回执。
3. 正式一次成功后立即撤 create，将 read/update 收窄为真实 D∧CODE，再进入上文步骤。必要的隐藏标记由原已授权 setup 身份给这同一行补入，不能给 T 补可选写权。
4. **限制必须明示：CODE 条件不是一次性令牌，来源生效期间理论上允许创建多个同码对象。** 此方案只执行一次并在响应后立即撤权、核验同 CODE 恰好 1 行；如果批准要求服务端强制“最多一次”，当前来源契约不能假装满足，需另评审，不能借测试加协议。

## 同一批准包中的第二来源阶段

在主 R 有精确 read 的阶段，另建无导航、无继承、无治理动作的 R2，只授同一 PLATFORM / D∧CODE 的 `platform:demo:usage:read`，字段规则 `{"readable":["apiKey"],"writable":[]}`，分配对象仍为 T，固定截止不超 E_A/E，按正常预检、独立审批取得 A2。apiKey 只放前述无效标记。R2 从不扩大行范围；仅 R 维持页面父链/list/read。

1. 先将 R2 条件加入 `RESOURCE.billable = Flag(false)`，而实际 D 的 billable 固定 true，T 没有 billable 写权。当前 read 仍由 R 允许，但 R2 不适用于 D，apiKey 必须缺席。条件为 FALSE 不需要另一条数据。若正常激活预检不允许建立该来源，停止并记录，不绕过预检或写库。
2. 在用户已批准的同一包内，将 R2 同一精确 D∧CODE 的条件改为 `billable=true`，正常推进来源修订，不重签原分配、不延长期限。预期同一行合法来源并集返回 R 的三个字段加 apiKey；这一步明确新增的是这一个字段在这一个对象的读取权，不能称为纯拒绝测试。
3. 原子撤销 R2 的 read 来源或精确撤销 A2；同一 Session 重读 D，apiKey 再次缺席，其他三个字段保留。保留来源变更前后的 revision/hash 和最小响应键列表，不输出标记以外任何隐藏值。随后按上文撤 update、到期 A、精确撤销及可选 B 重放流程继续。

若同一批准不包含 R2 的正向 apiKey 阶段，仅执行明确批准的 FALSE 反例，不能自行切换为 true。角色 R2、来源和分配全部纳入下述补偿。这里不证明两个真实业务对象之间的隔离，后者需另批准第二条数据。

## 不在本包中冒充完成的场景

- 单 R/单来源不能替代上面的 R2 真实检查；不能给 1481 叠窄来源伪造受限反例。未批准或未成功完成 R2 时，该部分仍未验。
- 后台生成最终发布：1481 没有 generate，基础 R 也不授予。真实 Worker 非空发布、原委托撤销、发布瞬间字段变化另需明确的 generate/create 与 workload 范围，最多 `days=1, rowsPerDay=1`；不是普通创建或 UI 草稿能证明。本轮生产代码保持原来源与当前条件、proposed/actual 同源字段检查、原事务 marker 和真实期限，合法来源并集仍允许；27 项定向测试已通过，未外推为真实异步竞态验收。
- 导出使用独立 dataset/row/field 动作。read 字段隐藏不自动撤销 export 列许可；本计划不给 T export，不能据此声称“导出继承字段限制”或完成受限导出。
- TENANT 的对应 3 动作由现有定向测试覆盖；本轮 PLATFORM 的一次真实验收不代替真实租户场景，也不新建租户。

## 补偿顺序与结束判据

1. 停止提交新写与新分配；当前请求失败也读取服务器状态，不能仅靠客户端成功布尔值决定清理。取消本轮仍 PENDING 的申请；已 APPLIED GRANT 用精确 assignment ID/generation 正式 REVOKE，包含过期 A、A2 与任何 B；角色代码、主体 ID、申请/来源回执均须匹配本轮。
2. 由已存在且当前仍具备 delete 的 setup 身份重新读取 D 当前修订，只调用精确单行 delete 的 prepare/commit。严禁 clear 全表、SQL DELETE 或按模糊前缀批量删除。若字段步骤中途失败，仍检查同 CODE 的实际创建回执；只能清理已归属本轮且已授权的对象，不擅自删其他同码行。
3. 本轮 R / R2 的角色成员归零后，正式移除其专有业务来源、条件与导航选择；保留历史审批和不可变审计。因历史申请存在不能假定 role DELETE 可用，使用完整当前定义正式停用本轮角色，不能改旧角色。新 T 若明确包含关闭/删除授权，走正式身份生命周期退出平台/停用/软删除；否则如实列残留，不擅改账号或认证材料。
4. 未消费 prepare/拒绝/已完成命令、审批和审计按现有持久回执策略保留，不直接删表伪造零残留。检查没有有效 assignment、PENDING 审批、有效新业务来源或导航授权；本轮角色 disabled，本轮 D 不存在。新主体的最终状态逐项记录，不能把“无权限”写成“账号已清理”。
5. 用只读事务核对原受保护账号/角色/来源/业务基线未变；只输出 ID、scope、revision、数量、布尔与摘要。保存明确的未覆盖项、清理回执和服务端截止，凭据、完整用户资料、所有权限列表不入证据。

本轮新主体、新角色、受限字段、自然到期和精确撤销已执行并清理，见 [实际结果](restricted-acceptance.md)。未执行的表单负例、后台生成、TENANT及导出等仍按报告边界列未验证，不以许可或定向测试代替。
