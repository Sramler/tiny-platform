# 资源管理展示授权与配置入口验收（2026-10-24）

**2026-10-24 八项展示授权阶段状态（12:32）：已完成。** 用户确认1040共享角色范围后，修正导航保存额外固定TOTP门槛，仍由当前发布策略和真实认证事实裁决。八项展示增量已真实保存并回读，四页签及关联读取通过；业务权限/条件/账号角色绑定不变，策略版本13、提案4、发布13。下文早期“待确认/待验证”均为时间点过程记录，以最终验收段落为准。

## 原因与本轮边界

真实 tiny_web 库核查：platform_admin（1481）的正式生效角色1040有资源页签所需的 access:menu:read、access:ui-action:list、access:api-endpoint:list，但没有四个 TAB 9419–9422 的显式导航选择。故资源页投影为空。角色权限配置 UI_ACTION 5794（permissions）已正式展示授权，后端读写用例与编辑器存在；入口仅在勾选行后工具栏出现，名称“配置权限”无法提示它包含展示配置，属于可发现性问题。

历史记录的“入口未显示”不能推导为接口或组件缺失。本轮不复活临时治理来源、不增加业务权限、不修改账号。

## 产品、交互与用户使用论证

- 产品职责：资源管理定义目录、页面、页签、按钮与 API 的关联；角色配置选择可见入口。展示选择仍须匹配已有业务授权与授予权，最终业务执行独立裁决。
- 交互可发现性：每个角色行提供“展示与业务授权”，复用既有 permissions 投影与同一编辑器；保留选中一行后的工具栏入口，不要求用户猜测先勾选。
- 配置理解：导航分区改为“目录、页面、页签与按钮”，说明展示不会自动授予业务权限。业务权限与数据范围保持独立分区。
- 用户反馈：资源页明确区分展示权限加载中、读取失败可重试、成功但无页签三种状态；空状态引导联系角色授权负责人，不提供绕过权限的配置捷径。
- 安全与维护：行入口与批量入口同一 guard、同一命令；保留父链、双版本、逐权限授予校验、受管来源保护、审计及菜单版本信号。没有第二套快捷授权逻辑。

## 最小展示补齐计划

目标为正式角色1040（共享角色，当前 ACTIVE 主体为1481、3287、1、1299），新增 UI_ACTION:9419、9420、9421、9422、9649、9651、9663、9665；既有父目录和页面已选择。四个读取按钮分别为页面访问要求、页面接口关联、按钮接口关联和 API 反向引用。命令不得附带 businessConditions，不改变角色权限绑定、授权条件、角色分配或发布版本。

未选择 menu-edit/menu-api-dependencies-change（缺 access:menu:update）、ui-action-edit/requirements（缺 view）、api-endpoint-edit/requirements（缺 view）。本轮不通过自动新增这些业务权限使入口全部亮起。

## 自动化与实际验收

前端4文件28项测试通过，涵盖不预选角色直接打开目标角色编辑器、展示撤销后入口隐藏且保存失效，以及已有导航草稿与资源页投影。证据 frontend-tests.log。本轮仅改前端，无数据库结构迁移或后端重启要求。

实际角色行入口已经通过 Vite 热更新可见，打开1040编辑器后 GET navigation-grants 成功；初次读取受5秒网络超时影响跳503，后端实际13330ms返回200，未提交写入；再次正常读取成功后通过搜索缩小树，完成8项草稿选择。该瞬时超时仍是使用体验风险，不能描述为后端不可用或权限不足。

保存前证据 navigation-draft.png，授权基线 authorization-before.json。浏览器工具要求提交新增治理入口时确认，已准备好具体草稿并请求一次保存确认；尚未提交，后续保存回读和四页签验收结果继续追加。


### 提交前范围复核

最终关联核查发现1040为共享角色，不是1481专属。八项展示选择若保存，会影响该角色的四个当前主体，投影仍由各主体当前业务PBAC裁决。先前保存确认问题未说明该共享影响，已由新问题替代；在确认真实范围前不提交。不通过直接修改用户、复制业务绑定或新建个人来源规避范围问题。

首次类型检查发现行槽 record 的宽类型不能直接传入强类型参数，已将模板调用收敛为显式 `{ id: record.id }`，保存目标与同一guard不变；最终 vue-tsc 全量类型检查通过（frontend-typecheck.log）。


### 在途投影读取失败的交互修复

进一步复核时浏览器再次被全局网络处理跳转503，未保存草稿已丢失；不宣称草稿仍留在页面，待范围确认后重新读取最新修订并重建相同8项增量。此次发现 `/sys/navigation/ui-actions` 虽已选择局部处理403，其超时和502/503/504仍会触发全局跳转，使该路径可丢失编辑草稿。已把精确路径、GET和显式opt-in三者同时满足的投影失败交给既有投影消费者，失败仍抛出并清空展示键；401强失效和其他接口、方法、未opt-in请求继续原处理。没有修改认证、请求自动重放、写权限或延长有效期。真实超时的全部端点归因尚未完整采集，不能将一次导航读取13秒与所有后续503混为同一原因。

最终回归：6个前端测试文件87项通过，包含新增的投影超时/5xx局部拒绝、路径/方法/opt-in边界及既有401强失效。尚无导航PUT提交，保存回读与四页签正向验收待真实共享角色范围确认后继续。

## 用户确认后的实际保存尝试（12:16）

用户已同时确认八项展示选择和1040共享角色影响范围。恢复正常登录后，重新读取当前导航快照，重建同样八项选择，点击“保存本次配置”。后端12:16:27返回403，原因为 `Recent TOTP required for navigation grants`，traceId `900be5c02899e5e672b60587e1b9a398`；无业务条件新增。前端在原编辑器展示近期验证提示，未跳转403，草稿仍在。截图 `navigation-recent-totp-required.png`，HTTP及拒绝原因 `navigation-save-rejected.log`。

提交后四表基线与提交前完全一致（`authorization-after-rejected-save.json`），没有导航或业务授权写入。已保留原草稿，在同一Chrome会话新开本人TOTP验证页，等待本人完成后再次明确保存；不会签发因子、代填验证码或绕过检查。四页签正向及保存回读未完成，不记为通过。

## 二次验证边界纠正

用户明确要求本次导航展示保存暂不增加二次验证门槛，且不得修改账号/绑定因子。代码核查发现 `JdbcRolePermissionChanges.execute` 仅对 `mutate=false`（导航授权）在最终PBAC之前固定要求近期TOTP，业务权限命令反而正常由发布策略裁决。当前版本13中相应平台角色CHANGE、逐权限GRANT/REVOKE规则不引用totpRecency，平台约束为空；这次403来自额外代码门槛，不是已发布策略要求。只读策略证据见 navigation-authentication-policy-before.json。

修正移除此额外门槛，保留真实 `RecentAuthenticationFacts`、原始凭据围栏、当前作用域和角色来源、全部最终策略与逐权限授予检查、提交前期限、父链/CAS、审计。不制造RECENT，不因账号未绑定TOTP自动放行，不修改发布版本或角色业务权限。若已发布规则要求RECENT，无因子或过期仍由最终PEP拒绝；显式DENY不变。

设计口径：操作策略决定是否要求二次验证及可接受的认证强度/因子；账号认证来源与已绑定因子决定可完成的验证方式。要求的因子不可用时应提示受控补齐/其他明确允许方式，不能默默降级。当前代码仅保留TOTP事实接口，并未实现完整按操作配置认证方式/因子选择的资源管理UI；本轮不把该设计写成已实现。策略发布、密码重置及其他专门近期认证检查未修改。


## 最终真实验收结果

- 现有 IDEA dev DEBUG PID 52171 于12:26:07启动成功，端口9000；没有替代服务或数据库。见 restart-policy-auth.log。
- 12:27:59 导航PUT返回200，traceId `b606d26e4a0d5095c3b0a11a38727e85`；随后GET返回200，traceId `69f53095700f268212c1ac4c1347bbe8`。
- 不可变命令回执 `d86b90bc-6077-48bf-a1cf-74d4b1117c7f`，角色1040、操作者1481、结果修订16。见 navigation-save-receipt.tsv。
- 编辑器逐项重新查询八个节点，当前授权复选框均已选且只读，本次配置一致、保存按钮无变更禁用。见 navigation-ui-readback.json、navigation-saved-readback.png。
- 资源层级：四个TAB均可见，完整菜单树及UI目录加载；图内资源页访问要求显示两个正式权限和分组、处于只读状态。截图 resource-four-tabs.png、resource-requirements-read.png。
- 目录与页面：菜单列表正常加载，未补授创建、编辑或删除按钮。截图 resource-menu-tab.png。
- 页签与按钮：目录正常加载，查询9419的正式注册名称后，调用接口抽屉列出 `GET /sys/menus/tree/all`、`GET /sys/ui-actions`；展开菜单树接口可见 `Menu`、`menu.carrier.tree-all`、`access:menu:read`、作用域及凭据检查位置。截图 ui-action-api-association.png。
- 后端API接口：列表正常加载，查询584后可打开“关联资源”，反查显示资源层级、目录与页面和对应按钮的页面/页签归属。截图 resource-api-tab.png、api-reverse-associations.png。
- 页面关联：资源管理页面显示“已声明无需接口”，其页签/按钮API依赖单独读取，未把子项依赖冒充页面直接依赖。截图 resource-page-associations.png。

对应真实请求：`/sys/roles/{id}/navigation-grants` PUT/GET、`/sys/navigation/ui-actions`、`/sys/menus/tree/all`、`/sys/menus`、`/sys/ui-actions`、`/sys/api-endpoints`、`/sys/menus/{id}/requirements`、`/sys/menus/{id}/api-dependencies`、`/sys/ui-actions/{id}/api-dependencies`、`/sys/api-endpoints/{id}/dependents` 均有200证据，见 runtime-requests.log。没有保存业务访问要求或API关联；这些读取通过不等于获得对应写权限。

数据库对账：导航385→393，新增恰为UI_ACTION 9419、9420、9421、9422、9649、9651、9663、9665，删除0。role_permission 930、role_assignment 43、pbac_grant_condition 930及其摘要不变；策略epoch13、提案4、发布13。见 navigation-delta-confirmed.json、authorization-after.json、navigation-and-policy-after.tsv。保留正式展示授权及必要审计，无测试账号或业务对象新增，不需要删除正式配置。

## 最终测试与遗留设计边界

前端6文件87项通过、全量vue-tsc通过；后端4类17项通过、失败/错误/跳过0。新增4个真实服务+最终PDP定向测试证明：未要求TOTP时正常认证可进入导航校验；角色策略要求TOTP、逐权限授予策略要求TOTP、发布显式DENY分别仍拒绝。首次测试将条件不匹配误期待为DENY，已按最终PEP实际NOT_APPLICABLE拒绝语义修正断言；没有修改执行器使测试通过。DDD边界门禁通过。见 frontend-tests.log、frontend-typecheck.log、backend-tests.json、backend-tests.log、ddd-boundary.log。

仍未宣称完成的产品能力：按业务操作配置验证要求/可接受认证方式的统一UI尚未实现；本次使用现有发布策略及真实认证事实。当前载体目录只支持注册名精确查询，部分注册名为技术摘要，按actionKey查询会得到空集，后续应支持标题/actionKey且保持相同读权。资源树还显示停用历史载体的父链异常提示，本轮未重新启用、删除或补授这些历史资源。角色共享影响已明确告知并获得用户确认；本轮只在管理员会话正向验收，没有登录其他三主体冒充逐账号已验收。

## 业务操作二次验证配置（2026-10-24，实施中）

本次从资源管理 API 的结构化业务操作入口配置附加验证要求。配置键为当前作用域与规范业务动作，不属于菜单、按钮的业务授权，也不能覆盖业务执行中已有的强制安全条件。同一动作关联的多接口共享配置；平台与各租户独立。资源登记仍来自已部署执行绑定，不能通过浏览器创造业务动作。

配置读取使用现有 `access:api-endpoint:list`，配置变更使用现有 `access:api-endpoint:requirements:change` 最终 PBAC；检查具体 API 及同作用域已登记动作，配置修订号 CAS，完整记录变更前后审计。不写角色权限、分配、条件或账号数据。关闭附加验证不表示取消既有的账号删除、密码重置或策略发布强制安全检查。

配置包括 `required`、`methods`（PASSWORD/TOTP，任一满足）、`maxAgeSeconds`（启用时 30–1800 秒，关闭时方法为空且有效期为 0）。初始无配置时不新增验证门槛。认证方式根据当前认证提供方、真实原始认证、可用 LOCAL/GLOBAL 凭据及 TOTP 已激活状态求交集；未接入的联合认证二次认证适配器不能通过回退密码放行，无可用因子明确拒绝，也不引导强制绑定。

验证使用 `/self/security/operation-verification` 独立协议，保留原登录 MFA 和认证时间。服务端会话保存绑定账号、作用域、动作、配置修订、原始凭据快照的新证明；最终执行时重验凭据世代、强失效版本和期限。挑战最多 120 秒，数据库原子消费防止跨节点并发重复使用，取消时清理；密码和动态码不作为回执或验收证据保存。策略提案另将本人验证证明随原始来源证据保存，审批时重验提案人和审批人各自证明，不借用另一方会话，提案期限不超过验证期限。

前端收到 `428 / OPERATION_VERIFICATION_REQUIRED` 时拒绝原请求、保留表单并打开独立弹窗；验证成功只提示再次确认，不重放请求。验证失败、配置冲突仍保留草稿；账号或作用域切换清空旧上下文。配置编辑器只在当前作用域展示。个人验证与配置接口的局部错误处理限精确路径和方法，401/强失效仍走全局退出。

接口契约与证据目录：`docs/acceptance/operation-verification-20261024/`。当前验收状态以该目录证据及下方追加结果为准，尚未以代码编译代替真实启动或页面验收。


### 二次验证新请求误拒绝修复（2026-10-24 13:39，在线验收未闭环）

- 实际请求记录：13:32:46 获取新挑战，13:32:53 提交返回 403；13:33:26 再次获取，13:33:31 提交仍返回 403，不能归因于 120 秒挑战过期。
- 原因：Session 准入为每次请求计算空闲截止时间 `authorityUntil`；独立验证错误地将包含该动态期限的完整 Snapshot 作为认证身份相等条件。密码验证时间及失败计数均未变化，验证尚未进入密码匹配阶段。
- 修复：稳定认证字段（主体、作用域、安全版本、失效时间、原始认证绝对期限和因子证明）保持逐项精确匹配；动态空闲期限独立检查。回执最终期限取捕获时期限、当前期限和配置有效期的最小值，不能借 Session 滑动续长回执。原始凭据与材料锁定校验保留。
- 刷新挑战先等待旧挑战取消完成，再获取新挑战，避免并行 Session 属性写回覆盖。
- 定向结果：NativeOperationVerificationTest 9 项通过；OperationVerificationHost 5 项通过。真实 SpringLiquibase 已执行 470-operation-verification-presentation（13:39:04）。
- 待完成：本人真实密码验证、手动恢复临时配置并回读、最终展示边界及全量回归。当前测试配置仍为 revision=1、PASSWORD、60秒、启用；未绕过验证直接清理，也未修改账号或扩大授权。

- 13:43:26 真实独立密码验证 POST 返回 200，随后挑战取消 DELETE 204；未自动重放原业务 PUT。截图：`docs/acceptance/operation-verification-20261024/step-up-password-success.png`。测试配置仍为 revision=1，恢复保存待当次确认。
- 页面短暂不可用进一步核实为一次导航读取耗时 6066ms 超过前端 5000ms 超时；重新读取后四页签恢复，后续投影耗时约 175–200ms。未据此更改授权。


### 本轮恢复闭环（2026-10-24 13:48）

- 用户明确确认恢复测试前状态后，13:46:53 恢复 PUT 先返回 428，草稿保持未启用；13:47:07 独立密码验证 POST 200，未自动重放业务请求；13:47:22 手动再次保存 PUT 200；13:48:14 GET 回读 200。
- 数据回读：`scope_owner_id=0`、`access:api-endpoint:requirements:change`、revision=2、verification_required=false、accepted_methods为空、max_age_seconds=0。保留修订记录与审计；本轮 subject 1481 的挑战记录为0。
- 展示边界补齐：编辑器同时要求现有 `api-endpoint-requirements-change` 展示选择与 `access:api-endpoint:requirements:change` 业务能力；缺少展示选择时字段只读、保存按钮不展示且程序触发表单提交也不写入。当前1040未选该写入口，实际页面为只读，未补授导航或业务权限。
- `authorization-after.json` 与 `authorization-before.json` 四项计数及 SHA256 完全一致：role_permission=930、role_assignment=43、role_navigation_grant=393、pbac_grant_condition=930。未修改账号、密码或因子绑定。
- 最终定向后端回归通过；前端编辑器/独立验证弹窗共8项测试通过。结构迁移469/470均由实际dev应用 SpringLiquibase执行。
- 证据路径：`docs/acceptance/operation-verification-20261024/step-up-password-success.png`、`config-restored-readback.png`、`backend-final.txt`、`frontend-final.txt`、`typecheck-final.txt`、`authorization-after.json`。前面的“待恢复”描述为过程记录，最终恢复结果以本节为准。


### 通用二次验证接入收敛（2026-10-24，本轮最终产品口径）

本节覆盖前面保留固定近期TOTP的历史过程说明。用户最终明确：从始至终只有显式配置才生效，不保留TOTP/5分钟默认、预选或隐式回退。未配置/关闭表示不追加业务二次验证；启用必须明确选择PASSWORD、TOTP或任一满足，并填写有效期。现有PBAC显式条件及权限未变更，验证成功不能制造真实TOTP事实。

- 后端统一由scope/action配置、共享Gate及独立挑战/回执执行；策略发布注入正式共享provider，消除手工new导致的no-op接线。普通用户管理、统一账号删除及管理员重置密码移除专用近期TOTP门禁，统一进入最终PEP后的附加验证。
- 提案回执使用稳定原始认证身份比对，期限取捕获与当前最短值。审批阶段持久提议人的回执过期/配置变化返回403，不能提示审批人验证来续签；当前操作者缺证明返回428。
- 用户命令缺少已绑定的可信风险provider时拒绝，防止内部REQUEST调用绕过配置。真实旧密码、TOTP首绑/换绑/解绑材料协议、对象/内置账号保护、CAS、幂等、独立审批、审计与会话强失效保留。资源页面只读说明这些操作协议，不再声明删除/重置有固定TOTP底线。
- 前端保留草稿，验证成功后由用户再次确认；不自动重放。未配置methods为空、期限0，不再以`|| 300`替换期限。未获展示写入口时仍只读，不补授权限。
- 提议中的471默认迁移在真实库执行前已撤回；数据库核验applied471=0，不建立全局默认表、不添加配置行。
- 定向回归：后端68项、前端10项、type-check、build-only、DDD边界、Session-only与规则生成校验通过。实际重启与回读结果追加于下文。
- 证据：`docs/acceptance/operation-verification-unification-20261024/`。未执行真实提案、审批或用户写命令；其成功/拒绝行为用隔离mock测试，不借真实业务变更验收。


#### 重启后实际验收与残留核对

- 现有 IDEA dev DEBUG 于16:39:56启动成功，实际tiny_web；本轮无新DDL/seed，未执行471默认迁移。
- 提案20705、审批20708、重置22004、删除22005的配置GET均200；均无配置行，页面开关关闭、不预选方法、不自动填300秒。当前角色未授展示写入口，仍为只读，未扩展授权。
- 截图：`proposal-unconfigured.png`、`approval-unconfigured.png`、`reset-unconfigured.png`、`deletion-unconfigured.png`，位于本轮证据目录。删除页最终展示“操作协议说明”，仅说明本人/内置账号保护与强失效，与是否验证分离。
- 最终72项后端定向测试、10项前端测试、类型检查及构建通过。构建与类型检查最终顺序复核，避免工作区包dist生成期间的声明文件竞态；失败的中间运行不作为交付证据。
- 提案4、发布13、最大epoch13；账号16、identity_revision合计19、软删除1，与基线一致。现有二次验证配置仅保留此前已恢复的access:api-endpoint:requirements:change revision2关闭行；本轮无新增配置，挑战0。
- 授权四表摘要与基线一致；所有成功/拒绝业务命令路径通过定向测试，本轮真实环境只执行登录和读取，不以实际创建、改密、删除或发布改变业务数据。
- 最终证据目录：`docs/acceptance/operation-verification-unification-20261024/`；`status.json`、`backend-results.json`、`runtime-readback.txt`、`authorization-before.json`、`authorization-after.json`保存结果。


### 交互闭环修复与实际配置矩阵（2026-10-24）

三个 worker 分别修复用户命令草稿、策略提案/审批草稿与资源配置编辑器，并交叉检查公共验证入口。本轮仅修复前端交互，继续使用现有 IDEA dev DEBUG、Vite 和实际 tiny_web；没有新增迁移或重启替代服务。

- 统一只识别结构化 `428 / OPERATION_VERIFICATION_REQUIRED`，保留原操作上下文。验证完成不重放查询或写命令，须再次手动确认。用户编辑、删除及密码重置分别保留合法草稿；密码仅留组件内存，关闭、身份/权限变化和不确定写结果清除敏感内容。
- 提案/审批等待验证期间暂停定时、焦点和联网刷新，避免正在核对的提案、摘要及基础版本被后台替换。权限拒绝、版本冲突等清除旧审批上下文。
- 配置编辑器提交期间锁定输入；409 保留草稿，先读取并对比当前配置，再明确采用新修订号，最后手动保存。离开页签/页面或关闭抽屉有草稿提示，草稿不写浏览器持久存储。撤销读取权限立即隐藏内容，恢复后必须重新读取；不得直接提交旧草稿。
- 资源查询遇到验证要求时明确提示查询条件已保留、验证后再次点击查询，不再误报普通查询失败。多个 API 共用业务动作的配置影响范围给出说明。

实际安全读取动作 `access:api-endpoint:list`（API 21283）配置矩阵：PASSWORD/60秒启用后无证明428，密码验证200，接口与实际查询按钮200；验证前后请求计数均1，手动再次查询才发出下一次请求。改为30秒后旧版本证明428，新证明200，并自然等待有效期过期后428。PASSWORD或TOTP/45秒使用已绑定PASSWORD验证200；改为仅TOTP后PASSWORD证明428，接口与页面均明确没有可用绑定因子，取消挑战204。旧修订号保存409。

本轮测试后通过正式API恢复未启用：`required=false, methods=[], maxAgeSeconds=0, revision=5`，接口200、实际按钮无验证弹窗并正常查询。原基线没有该配置行（revision0）；正式保存保留关闭状态修订墓碑以维持CAS/审计，不通过SQL删除。既有 `access:api-endpoint:requirements:change` revision2关闭配置未变化。挑战残留0，独立API验收会话注销并删除临时认证文件。

最终前端10文件139项测试、类型检查、构建及DDD/Session边界检查通过。账号16、identity_revision合计19、软删除1；提案4、发布13、epoch13，四张授权表前后摘要完全一致；未修改账号或扩大权限。

验收边界：当前账号无已激活TOTP，本轮验证其不可用拒绝，未宣称TOTP成功，也未替用户绑定因子。现有展示授权使配置写表单只读，因此实际配置变更经已有正式业务权限的独立API会话执行，未补展示授权。用户/提案实际写操作未执行；其草稿与手动提交由组件测试覆盖。截图、脱敏HTTP结果、数据库基线及测试日志位于 `docs/acceptance/operation-verification-ui-closure-20261024/`，其中 `status.json` 记录实际验收与限制。


### 二次验证配置实际页面闭环补验（2026-10-24 21:30–21:54）

本轮按现有正式权限补齐配置展示入口并实际操作页面。两个 worker 分别核查展示/业务边界和表单/挑战流程，最终交叉核对证据。原编辑器复用“保存API访问要求”展示节点，额外要求未授予的 `requirements:view`，与验证配置实际依赖的 list + requirements:change 不一致。新增独立 `api-endpoint-operation-verification-change` 展示节点，不补无关业务权限。

- 新471迁移只登记节点、已有权限requirements、父链和GET/PUT验证配置API依赖；不新增permission、role_permission、角色分配或用户数据。旧复用节点关联的两条验证配置API精确解绑，若旧节点已有展示授权则HALT；历史470不改。真实SpringLiquibase于21:30:21执行，现有IDEA dev DEBUG于21:30:56启动成功，实际tiny_web。
- 经用户当次确认，正式页面仅为角色1040新增 `UI_ACTION:9858`，父链9858→9422→318已齐全；平台角色仍按作用域和各主体当前PBAC过滤。未勾选旧9662或新增view权限。导航393→394，业务权限/角色分配/条件三表摘要完全不变。
- 实际页面以安全读取动作 `access:api-endpoint:list` 验收：原revision5关闭→PASSWORD60 revision6保存，独立验证后手动读取200→PASSWORD30 revision7保存、验证后手动回读200→PASSWORD或TOTP45 revision8保存、以当前可用PASSWORD验证回读200→仅TOTP45 revision9保存。仅TOTP回读按预期428，页面明确提示无可用已绑定因子并取消挑战，不伪造TOTP成功。
- 列表动作通过原表单关闭并保存、回读200，恢复revision10 OFF。未扩展账号认证因子；TOTP-only不能成功回读属于预期拒绝，其保存值由成功响应后的表单和只读数据库相互核对。
- 保存动作 `access:api-endpoint:requirements:change` 原revision2关闭→页面启用PASSWORD60 revision3并回读。原表单取消开关、点击保存返回428；关闭草稿仍在。21:51:21密码验证200后，没有再次发出配置PUT，数据库仍revision3/PASSWORD60；21:52:00人工再次点击保存才PUT200，revision4 OFF，随后手动回读200。请求按requestId去重，挑战GET/POST/DELETE与业务PUT分别记账。
- 最终两动作均恢复 `required=false, methods=[], maxAgeSeconds=0`。仅保留正常修订号与审计，不倒退版本或删除记录。挑战残留0；账号16、identity_revision合计19、软删除1；提案4、发布13、epoch13均与基线相同。没有账号、密码、提案或发布写操作。
- 最终定向前端32项、目录契约12项通过，独立worker复跑Editor13+Host5共18项通过；类型检查和生产构建通过。没有新增默认方法或有效期。

证据目录：`docs/acceptance/operation-verification-page-20261024/`。`status.json`记录矩阵和限制；`http-results.json`及`save-no-replay-http.json`为脱敏请求证据；`database-before/after.txt`、`authorization-before/after.json`核对恢复及权限边界。截图包括`password30-readback.png`、`either45-readback.png`、`totp45-unavailable.png`、`save-draft-challenge.png`、`save-verified-no-replay.png`、`list-off-readback.png`、`save-off-readback.png`。本节补齐此前仅通过API执行配置、页面只读的验收缺口。


### 策略与用户页面二次验证复核（2026-10-24 22:47起）

本轮以“不扩大权限、不修改账号”为硬边界，分别由策略worker和用户worker核查，随后交叉审查。提案/审批由最终业务授权后的共享Gate读取scope/action显式配置，再经全局OperationVerificationHost；用户创建、编辑、重置、删除也使用相同结构化428协议。TOTP首绑/换绑/解绑等凭据协议的材料校验仍独立保留，不能混同业务附加二次验证。

实际页面发现并修复一个真实缺口：PolicyProposals的watch每次构造新数组，同身份的新认证快照也会误触发clear。改为canonical JSON值比较，仍包括主体、作用域、权限版本及排序后的真实权限集合。补同值新快照（包括完成因子变化）保留候选/审阅上下文、真实权限/版本变化清稿测试；也纠正此前测试使用authorities而运行时实际读取permissions的夹具。没有移动职责、放宽真实撤权清理或重放请求。

修复后真实提案页面复验：现有版本13、下一版本候选仅复用原策略内容；首次POST被显式PASSWORD60配置阻断为428。494,634字符候选在挑战打开及密码验证200后均保留；手动提交按钮可用，提案仍4、发布仍13，未自动提交。为避免新增业务提案，未再次提交有效候选，随后清空草稿。

本轮实际验收仍有以下明确限制，不能写成全部通过：

- 审批队列四项全部APPLIED，PENDING为0，没有合法可批准提案，故实际审批428/手动发布未执行；17→19项策略组件测试覆盖同id/digest手动再次点击与草稿安全边界，不以单测冒充实页审批。
- 用户1495编辑首次PUT真实返回403，发生在配置Gate之前。当前已发布 `account-administration-1481-platform-identity-update` 明确要求ENVIRONMENT.totpRecency=RECENT；当前操作者无已激活TOTP，PASSWORD独立验证不能制造此事实。创建、重置和删除也有已发布显式TOTP条件；不删除条件、不授权限、不绑定因子来绕过验收。该用户资料未改变。用户实际428及成功写回读未完成，66项组件测试覆盖相关手动提交流程。
- OFF后通过六项配置GET回读确认不追加配置要求；为遵守账号不变及不制造提案/发布的边界，没有执行OFF后的成功业务写。配置OFF不会取消已发布PBAC中的显式TOTP条件。

测试使用独立Postman Session，未读取浏览器Cookie；临时修改的提案和用户编辑配置均通过正式API按CAS恢复关闭（revision5和revision2，methods空、age0），其余四项原未配置状态未修改。保留正常修订墓碑与审计，不raw-delete。最终挑战0，独立API会话及私有认证/候选文件清理。账号16/revision合计19/软删除1、提案4/发布13/epoch13及四张授权表摘要均与基线一致。

19项策略+66项用户测试通过；另一worker独立复跑19项策略测试并审查稳定watch边界，类型检查及构建通过。本轮仅前端逻辑修复，无新迁移或后端重启。证据目录：`docs/acceptance/operation-verification-business-pages-20261024/`；status明确标为部分实际验收、恢复完成，不将受限路径标通过。


### 后端 API 资源详情抽屉（2026-10-24）

按用户要求由三个 worker 分工实现列表入口、详情布局，并独立交叉审查。API 列表移除“＋”展开，改用“资源详情”打开右侧抽屉；复用已有 list 投影，不额外要求详情权限或增加 API 请求。只读基本信息、部署约束及业务动作属性与二次验证配置表单明确分区；配置只显示当前作用域，按动作去重。宽度随视口约束，长路径独占整行，表单纵向布局。身份、作用域或列表权限失效会关闭；正常认证快照刷新不丢草稿。

实际 Chrome / IDEA dev / tiny_web 验收确认：API 列表不再有展开列；operation-verification-put 详情与只读属性一致；二次验证配置读取为 OFF；未提交 PASSWORD/60 草稿重新打开后恢复，保存被阻断，需读取最新 revision4、明确保留草稿并核对，再手动提交。清洁状态关闭和重新打开通过。实页还发现全局暗色媒体查询导致白底抽屉浅色文字，已修复三个面板的主题文字颜色，并重新截图确认。

验收边界：脏草稿关闭确认的取消/接受分支遭遇原生确认框自动化及 HMR 页面重载干扰，未取得可连续复核的实页证据，不标通过；相关分支由组件测试覆盖。本轮没有再执行密码挑战及配置 PUT；验证成功不重放、手动保存由共享编辑器定向测试及上一节 operation-verification-page-20261024 的真实 428→验证200→人工保存200 证据支持，不冒充本轮新执行。

最终四文件46项测试通过，独立 worker 同样复跑46项通过；类型检查和生产构建通过（随后仅修复文字色，46项再回归）。无后端/迁移变更，无需重启。只读对账确认四张授权表数量及摘要完全相同，账号16、identity_revision合计19、软删除1、提案4、发布/epoch13不变；四项二次验证配置及修订号10/4/2/5与基线完全一致。本轮未写配置、未改账号、未扩大授权。

证据：`docs/acceptance/api-resource-detail-drawer-20261024/` 的 status.json、database-before/after.txt、authorization-before/after.json 和测试日志。最终截图为 drawer-final-readonly.png、drawer-final-layout.png；draft-restored-read-required.png 为草稿恢复及保存阻断证据。


### API 独立二次验证配置入口（2026-10-24 深夜至 10-25）

列表操作独立为“资源详情 / 二次验证配置 / 关联资源”。资源详情彻底只读，配置表单提取为 HttpOperationVerificationPanel；复用已有 api-endpoint-operation-verification-change 展示节点及 list + requirements:change，不新增业务或展示授权。按钮/API关联详情也不再内嵌配置表单。配置按当前作用域的已登记动作去重，多动作明确选择，并提示配置由关联该动作的按钮和接口共享。

配置抽屉自动 GET，显示加载与失败重试；恢复草稿自动读取最新值供对比，不覆盖草稿，不自动 PUT。恢复草稿与真实409文案区分；明确更新修订号后仍由用户手动保存。普通认证快照不清稿，身份/作用域/配置权限/展示权限失效关闭；异步离开确认绑定世代、目标和当前权限，撤权重授及目标变更后回原值不能复活旧确认。新配置流程使用应用内确认弹窗，保留“继续编辑 / 保留草稿并离开”，其余原路径不改。关闭状态的dirty比较按实际payload methods=[]/age0规范化，避免隐藏输入误报修改，再次启用仍保留内存值。

真实页面确认：platform_admin原会话出现独立按钮；资源详情内配置编辑器数为0；配置抽屉无需点击读取即显示OFF。编辑PASSWORD/60但不保存，关闭弹窗点击继续编辑后值仍在；再次关闭并保留草稿离开后抽屉消失；重开自动回读revision4 OFF，PASSWORD/60草稿不被覆盖且保存禁用；明确更新修订号后提示尚未保存，保存按钮可用，没有自动提交。截图记录自动加载、只读详情、离开确认、自动对比和明确rebase。

本轮没有配置PUT，未执行新的密码挑战及成功保存；验证后不重放/手动再次提交由共享Editor/Host测试与此前 operation-verification-page-20261024 真实428→密码200→人工保存200证据支持，不记为本轮新执行。最后另开标签页遇到既有bootstrap菜单上下文漂移fail-closed门禁；不为验收放宽认证逻辑，该临时页已关闭。

最终类型检查和构建通过。类型检查期间发现现有numbering-ui构建声明dist/types/module.d.ts缺失，通过该包tsconfig.build正常重新生成声明后复跑通过，未改编号源码。无后端/数据库迁移变更，无重启。账号16/revision合计19/软删除1、提案4/发布及epoch13、四项配置及修订号10/4/2/5、四张授权表数量与摘要均与基线一致。

证据目录：`docs/acceptance/api-verification-config-drawer-20261024/`。截图 readonly-details.png、config-auto-loaded.png、draft-leave-confirm.png、draft-restored-auto-compare.png、draft-rebased-manual-save.png；status.json明确实页范围及限制，database/authorization before/after保留只读对账。

最终冻结代码由独立审查 worker 统一复跑7文件64项通过（final-tests.log），覆盖Carrier28、只读详情、新配置面板、Editor、业务属性、应用内确认helper及全局验证Host；未发现阻断缺陷。


### 二次验证完整表单与关闭入口（2026-10-25）

点击独立配置按钮后自动读取并完整展示当前状态、可接受方式和有效期；开关仅控制配置是否生效，不再控制表单展开。未配置方式保持未选，有效期0显示空值“未配置”，不补默认值。关闭状态可编辑输入且纳入草稿保护；切换开关保持内存输入，启用时才要求30–1800秒及至少一种方式。保存关闭状态仍沿用现有API规范化methods=[]/age0，页面明确说明；未改后端配置语义。详情与配置抽屉均移除底部关闭按钮，保留右上角×及现有应用内离开确认。

实页通过：OFF自动显示完整表单；编辑PASSWORD/90后ON/OFF字段不消失；×取消离开保持草稿，确认离开后重开自动GET并展示revision4 OFF对比，PASSWORD90草稿完整保留，保存禁用至明确确认。随后仅在内存将测试草稿恢复原OFF/空方式/空期限，×正常关闭，未保存配置。详情只读区域存在且底部关闭按钮数0。截图为off-complete-form.png、off-draft-restored.png。

四文件55项测试、类型检查和生产构建通过。测试覆盖未配置空值、OFF字段展示和编辑、状态切换、OFF原生表单校验不阻塞、草稿保护、顶部关闭，以及验证完成后不自动重放。未重复真实密码挑战/配置写入，不以组件测试冒充该实页链路。只读数据库前后对账完全一致，配置修订10/4/2/5和发布版本13未变；无权限或账号写入。证据目录：docs/acceptance/verification-complete-form-20261025/。


### 菜单与资源字段规范（2026-10-25）

统一界面语义：name显示“资源标识”，title显示“资源名称”，列表和表单优先展示资源名称；资源标识不是权限标识，新增提示说明修改前应核对引用。不批量改写存量值、不增加新的编码正则或破坏历史标识。API的method/uri分别为“请求方法 / 接口路径”；UI_ACTION展示“所属页面路由 / 所属页面 / 所属页签”和“界面操作标识”；菜单url为“导航路由”，component为“页面组件”，redirect为“默认跳转路由”，区分目录导航地址与可访问页面。菜单的单值permission只显示“访问要求摘要”，为空明确引导查看完整访问要求，不将其视为没有权限条件。

同步列表、筛选、表单、只读详情和接口关联表字段；缺失展示名称回退标识，缺路径显示—。API关联详情已只读，修正旧“展开即可配置”的文案，指向独立配置入口；反向关联提示改为按显式配置执行二次验证，不误称固定TOTP。页签/按钮pagePath仍为现有协议字段，本轮未移除，选择所属页面自动填入并提示一致性；未做后端模型或数据库迁移。

16文件144项测试通过，覆盖菜单树展开列随资源名称列优先调整、表单同名字段提交映射不变及原安全/关联回归；类型检查、生产构建通过。实页从原503经独立标签和既有可选“暂不设置”流程恢复，未绑定或变更认证因子。资源层级、API、页签按钮、菜单列表和新建菜单表单字段已核验，新建表单取消且未提交。无账号、权限、路由、API映射或配置写入。

证据目录：docs/acceptance/resource-field-names-20261025/；api-columns.png、menu-columns.png、menu-form.png和status.json及测试日志。存量资源自身展示名称仍保持原值，不将本轮字段文案规范宣称为存量命名已全面治理。


### 存量展示名称治理（2026-10-25）

本轮盘点实际tiny_web的menu106、ui_action604、api_endpoint1844，共2554条。问题来源主要是历史seed直接复制权限码作为title、英文HTTP业务动作后缀、中英文技术词拼接，以及同一通用标题掩盖不同接口用途。通过scripts/platform/resource-display-names-reviewed.json形成1107条逐归属审核规则，命中12条菜单、34条页签按钮、1061条API。未采用运行时字符串翻译或通配替换，不改历史迁移；新增472正式数据迁移及可重现生成器resource_display_names.py。

示例：“Permission 主数据列表”→“查询权限主数据列表”，“流程模型-create”→“创建流程模型”，“租户成员 suspend”→“暂停租户成员资格”，“platform:scheduling:task:list”→“平台查询任务列表”，“新增API接口”→“新增后端接口”，“平台 RBAC3 约束”→“平台角色约束”。字典、菜单/载体管理、审计等泛称按真实method和URI细化为列表/详情/创建/保存/删除等用途；平台用户与租户用户查询、单项与批量授权条件保存也分别明确。保留“后端 API 接口”及带中文说明的BPMN/XML标准术语；回读title不再含权限码或未翻译英文动作。

匹配同时绑定载体命名空间、resource_level、具体tenant_id（含NULL归属或模板）、原稳定name、路径、API method或界面action_key，以及精确oldTitle。只SET title及updated_at；客户自定义标题或其他字段漂移不命中。盘点发现3组租户已先行使用规范标题，故不使用跨租户通配，避免反向恢复时误改原已规范化记录。回滚也绑定相同身份及精确newTitle，不自动覆盖后续自定义名称。仅治理已审核现存记录，不宣称未来新租户或客户自定义资源会自动改写。

生成器6项测试通过。真实tiny_web事务内应用1107条、反向恢复1107条、最终ROLLBACK通过，保护摘要与基线一致。通过原Maven process-resources构建复制资源，重启原IDEA dev DEBUG；真实SpringLiquibase回执472-reviewed-resource-display-names为EXECUTED，数据库记录执行时间2026-10-25 11:40:32，新DEBUG进程63423在9000恢复。菜单与UI名称变化只递增6个既有作用域的MENU_CONFIG信号，未触动权限版本域或策略发布。

回读全部2554条，恰好1107条title变更，其他身份、路由、接口method/URI、启停及关联字段完全一致。menu/ui_action/api_endpoint的非title与updated_at字段，以及permission、role_permission、role_assignment、role_navigation_grant、pbac_grant_condition、三类requirements、两类API依赖、api_resource_binding、policy release/proposal共16张表的保护摘要与迁移前完全相同；账号数、身份修订、软删除汇总相同，发布及epoch仍13。额外核验当前grant condition中title引用为0，活动epoch13策略文档无title引用，避免展示改名改变现有条件语义。

实页使用原正式platform_admin会话权限，重启后常规登录恢复，仅选择既有可选“暂不设置”流程，未绑定因子、改密码或加权。API列表展示新中文名称；按原pbac-platform-scheduling-task-list查询后详情仍显示原GET /platform/scheduling/tasks及platform:scheduling:task:list；UI按钮按原标识回读“新增后端接口”，所属页面及页签不变；左侧导航与菜单树显示“平台角色约束”，原platformRoleConstraints、/platform/role-constraints、启停状态保留。菜单按标识过滤时本次未返回该子节点，重置并展开完整树后回读成功；本轮仅做标题治理，未调整筛选/父链呈现逻辑，不把该筛选路径记为通过。

证据目录docs/acceptance/resource-display-names-20261025/：inventory-before/after.txt为全量元数据回读，planned-changes.json与verification.json为逐行变更核验；protected-before/after/after-online.json与protected-after-rollback.json为保护摘要；rollback-check.json、generator-tests.log、resources-build.log、migration-receipt.txt和title-policy-dependency-check.txt记录执行与安全边界。截图api-names-after.png、api-code-name-detail-after.png、button-name-after.png、menu-name-after.png。status.json明确范围、回执与限制。

### `-authority` 载体引用核查与有限归档（2026-10-25）

真实 tiny_web 盘点122个name/action_key含`-authority`节点，全部为UI_ACTION按钮，未发现带此标识的TAB；不是给页签和按钮统一追加的必需命名规范。分别核查同作用域页面/页签父链、role_navigation_grant、完整访问要求（group/negated）、API依赖和转换回执。13条仍是有效字典/租户操作入口，4条停用字典节点仍有显式展示引用，均原样保留；另外85条包含已退休复合能力或跨页面旧声明，当前没有完成可靠替代证明，保留停用状态并列入classification.json，不能仅靠后缀或权限名称批量删除。本轮只收敛证明完整的20条，不宣称剩余102条均冗余或已全面清零。

20条来自PLATFORM/NULL及TENANT/1各10条：system-menu-list-authority、system-resource-list-authority，menu-create/edit/delete/batch-delete-authority，resource-create/edit/delete/batch-delete-authority。旧节点没有展示授权、子节点、API关联或删除初始化引用，只有一条未取反的停用system:*访问要求，原转换回执明确RETIRE_NO_ALLOW。菜单管理由原create/edit/delete入口承接；资源管理原泛化CRUD已拆为目录页面、页签按钮、API各自操作，读取由现行四页签承接。这是历史功能归属说明，不代表新旧业务权限等价，不将旧权限或展示授权迁移到新载体，不合并不同页面的现行按钮。

新增473-unreferenced-authority-carriers.json及可重现生成器resource_authority_retirement.py、有限审核清单resource-authority-retirement-reviewed.json。自然键绑定原作用域、精确name/action_key/page_path；仅处理已停用、无外部引用、已转换退休的来源；每个替代入口必须唯一，保留同作用域有效页面/页签父链、有效访问要求及API关联。任何不满足条件的记录跳过，不自动修补父链或启用旧权限。完整定义（全部字段）、访问要求（含主键、创建/更新人和时间、分组、排序、否定）先写入resource_lineage_repair_receipt，再从管理载体及其要求表移除。原转换回执和权限主数据保留；历史carrier_id可通过归档查询原始记录。反向恢复只恢复原停用记录、精确原主键及要求，不覆盖已占用ID/自然键，不转授导航；归档回执保留。回滚用于经复核的维护恢复，不自动执行或覆盖后续配置。

46项资源生成/关系回归通过，其中新增6项；实际tiny_web单事务验证归档20→完整恢复20→最终ROLLBACK，全量定义和要求摘要一致。额外5种真实库漂移场景（源启用、否定要求、替代项停用、替代API缺失、源路径变化）均不进入清理集合，最终回滚。期间发现跨历史表排序规则不同，使用精确二进制比较修复后验证通过；没有提交失败实验。原IDEA dev DEBUG经重启恢复为PID69057；真实SpringLiquibase回执为2026-10-25 12:27:04 EXECUTED，checksum 9:0feed7a296f14b0aa71faacff5f112fe。只递增PLATFORM/NULL和TENANT/1的MENU_CONFIG，不触动权限版本域。

正式执行后ui_action604→584、相应requirements仅减少预定20条；以现存数据加20份归档重建迁移前摘要完全一致。其余14张保护表（含permission、角色权限/分配/导航/条件、菜单/API requirements、两类API依赖、API部署绑定、策略发布/提案）摘要保持一致；账号数16、身份修订合计19、软删除1未变，提案4、发布及epoch13未变。实页结束后再次保护摘要与迁移后完全一致。未新增展示选择，未修改管理员、审批人或其他账号，未执行任何业务写操作。

实际页面使用原正式platform_admin权限常规登录恢复，会话未绑定或改动认证因子。资源管理四页签可见且分别完成数据读取；资源层级保留目录→页面→页签→按钮关系，不再包含清理的菜单/资源旧占位；页签与按钮按resource-create-authority精确查询为空；现行“新增页签或按钮”仍归属资源管理/页签与按钮，调用接口抽屉保留GET菜单树、GET按钮列表、POST按钮创建三条原关联。API详情保留pbac-ui-action-1、POST /sys/ui-actions、access:ui-action:create和ui-action.create执行检查点；页面访问要求完整读取access:api-endpoint:list和access:ui-action:list的原分组/否定状态，未保存。目录与页面列表正常加载。HTTP读取状态与request_id保存在http-read-acceptance.tsv；只验证配置读取，不将未调用的业务写接口记为本轮执行通过。

证据目录：docs/acceptance/authority-carrier-consolidation-20261025/。classification.json逐节点列出四类处理结论；inventory/relations和all-authority-requirements-before保留原引用；rollback-check、negative-guard-check、post-verification及protected快照记录恢复/保护验证；migration-receipt、resources-build和resource-regression-tests记录正式启动与测试。截图：resource-tree-after.png、retired-carrier-absent.png、successor-api-dependencies.png、successor-api-detail.png、page-requirements-after.png、menu-tab-after.png。status.json明确本轮只归档20条及其余85条替代证明限制。

### 全部剩余停用载体逐项复核与归档（2026-10-25，承接473）

用户截图表明473仅清理了20条菜单/资源旧占位，不能代表旧authority载体已收敛。本轮以迁移后真实tiny_web为新基线，完整盘点剩余停用menu22、ui_action118、api_endpoint264，共404条，并保存逐行源定义、完整requirements及父链、API依赖、导航授权、转换/修复回执。`review-results.csv`与`resource-retired-carriers-reviewed.json`对每条给出归档或保留结论、现行入口/接口参考、明确非等价关系及代码/部署证据；本轮无“尚未核查”记录。

归档400条：菜单22、按钮114、API264。截图中的平台dict-item-list-authority/dict-item-edit-authority，以及scheduling-authority-read/manage-config/operate-run/view-audit/view-cluster-status/wildcard已归档退出管理表；有效字典create/delete及租户生命周期入口原样保留。旧复合权限、全局账号生命周期、隐式DataScope、组织成员、调度定义/运行控制不能等价替换为某个新按钮：记录的是已退休来源与当前独立业务流程，绝不迁移权限或展示选择。API按真实部署绑定归一化模板核对：无部署路由的旧DAG/分步图/无运行ID控制等接口，使用当前定义/版本完整命令与具体运行实例接口；组织/行政归属、显式来源条件、demo prepare/commit分别记录其协议变化。错作用域平台/租户载体只记录边界依据，不把对域接口作为可转移授权。异常页由前端静态路由承载，旧停用菜单删除不删除该路由；流程、调度旧页面与当前页签归属分别核实。

只保留4条仍有显式导航引用的TENANT/1停用字典节点64/66/68/70，维持原主键、字段、要求和角色引用，不为“清零”将无效旧展示选择转授到启用节点。全部13条有效authority入口保持不变；所以最终全库仍有17条含authority标识的节点，这是13条有效入口+4条被引用的历史节点，并非遗漏清理。PLATFORM资源列表不再含截图里的旧查看/编辑及调度占位。没有隐藏过滤旧数据或改名冒充收敛。

新增474-reviewed-retired-carriers.json，含不可变归档结构与数据两个changeset；新`resource_carrier_archive`按载体命名空间+原ID保存当前完整定义、完整requirements（主键、来源归属、分组、排序、否定、创建/更新人及时间）、原API依赖空集、现行参考与退休证明。UPDATE/DELETE触发器保护回执不可变，原转换/修复回执保留。旧载体及其专属requirements在同一数据事务移除，权限主数据、角色权限/分配/条件、导航授权和有效API依赖不动。生成器`resource_carrier_archive.py`及有限审核清单可重现迁移；源定义和要求使用规范JSON文本摘要精确匹配，防止日期内部类型导致误判。新引用、启用状态、要求或替代项漂移均跳过，父页面有任何未进入清理集合的子按钮则也跳过。API存在当前兼容作用域部署绑定时不得清理。维护反向恢复只还原原停用记录及原要求，不覆盖占用的ID/自然键，不删除不可变归档、不恢复业务授权；它不是自动重放/重授入口。

验证通过：资源关系/生成器53项（新增7项）、前端静态路由/载体/资源树59项。真实tiny_web连接私有临时归档表中执行400条归档→六张源表全字段精确恢复→最终ROLLBACK；原16张保护表摘要一致。5种真实库负向漂移（源启用、要求变化、新子节点、替代项停用、新API依赖）均阻止归档并最终回滚。开发过程中发现并修复临时表重复引用、恢复SQL括号和JSON日期内部类型比较问题，最终冻结清单重新完整验证400条命中与恢复，未将早先空命中实验记为通过。

原IDEA dev DEBUG重启后，真实SpringLiquibase执行：474-reviewed-retired-carriers-archive于2026-10-25 12:55:46 EXECUTED，checksum 9:f159e40d700328a33d715ab87726dd5b；474-reviewed-retired-carriers于12:55:59 EXECUTED，checksum 9:e883e5efb57a36255f116d5d77b150a9。新DEBUG PID74265在9000监听。结构DDL与数据事务独立记录，正式归档400条；现场UPDATE和DELETE尝试均被归档触发器以45000拒绝。仅相关PLATFORM、TENANT/1、TENANT/3的MENU_CONFIG递增，API部署绑定及权限版本域不变。

最终menu106→84、ui_action584→470、api_endpoint1844→1580；对应要求完整归档26/114/273条。剩余所有源记录全字段逐行一致；存续API依赖全部仍指向存在载体，没有新增悬空边。六张源表以“现存+不可变归档”重建原摘要完全一致，其余10张保护表摘要完全一致；permission1597、导航授权394保持原值，账号16/身份修订合计19/软删除1不变，提案4、发布及epoch13不变。实页结束再核验保护摘要与迁移后完全一致，未修改账号、密码或因子，未启用旧资源、增加业务/展示权限。

实际页面验收使用原正式platform_admin常规登录恢复；原标签在重启后出现会话/加载超时，新建独立验收标签后沿既有可选“暂不设置”流程返回，不新绑定认证因子。四个资源页签可见并完成读取。页签按钮普通列表仅显示有效字典/租户等原入口；dict-item-list-authority与scheduling-authority-read精确查询为空，旧scheduling-controller-dag-list API精确查询为空。有效dict-item-create-authority仍有原GET/POST /platform/dict/items关联；现行编辑字典项仍在平台字典管理/字典项页签。现行GET /platform/scheduling/chains资源属性保持PLATFORM及platform:scheduling:chain:list，部署检查点不变。目录与页面展开系统管理父链正常，直接打开静态/exception/404正常呈现。资源列表、菜单树、接口关联等真实HTTP读取返回200（菜单ETag读取可为304），request_id及查询条件保存；本轮没有执行业务新增、修改、删除命令，不将只读元数据验收冒充业务写入测试。

证据目录：docs/acceptance/retired-carriers-completion-20261025/。review-results.csv为404条逐项结论，inventory-before/after.json及bindings-before.json为实际盘点；rollback-check、negative-check、immutable-archive-check、post-verification、inventory-verification及protected快照保存精确恢复、保护及无悬空边核验；migration-receipt、resources-build、resource-regression-tests、frontend-tests与http-acceptance保存正式执行证据。截图buttons-cleaned.png、retired-dictionary-absent.png、retired-scheduling-absent.png、valid-dictionary-dependencies.png、dictionary-edit-successor.png、retired-api-absent.png、current-scheduling-api-detail.png、menu-tree-after.png、static-exception-after.png；status.json明确400条归档、4条必要引用保留及只读验收范围。

### 有效入口与保留历史节点的标识后缀规范（2026-10-25，承接474）

用户13:14截图指出：归档冗余载体之后，当前有效节点仍带`-authority`，资源标识命名尚未达到预期。本轮保留有效入口及必要引用，同时规范全部剩余17条`ui_action.name/action_key`；不是删除有效入口或只在前端裁剪字符串。新增475-normalize-presentation-identifiers正式迁移及有限清单resource-identifier-names-reviewed.json、生成器resource_identifier_names.py。13条有效节点按业务操作命名，例如dict-item-create、dict-type-delete、tenant-edit、tenant-freeze；TENANT/1四条停用但仍被引用的旧节点使用retired-dict-type-create等，原ID64/66/68/70和停用状态保持不变。现行租户字典节点5818–5821的name同时移除历史.lineage462标记，以标准动作标识代替。所有权限标识、主键、父链、展示选择、完整requirements、API映射和启停状态不变，当前资源表name/action_key中`-authority`数量为0。

核查一方Java/Vue/TS运行代码未发现这些资源旧标识的硬编码消费者；当前发布epoch13和授权条件递归语义检查中RESOURCE.name、RESOURCE.actionKey/action_key属性和旧authority值引用均为0。初步按JSON通用name字段查找得到的359条并不是资源name条件，已在诊断文件说明，以递归属性检查为准。当前资源/API关联清单core/support与core-parent-pruning同步使用新actionKey，迁移前清单副本保存于manifests-before；已执行历史迁移、400条归档原文及既有不可变回执保留原始名称，不改写历史证据。

58项资源/生成器回归通过，其中新增5项覆盖字段边界、停用历史与有效节点分开、命名碰撞整批阻断、反向精确身份保护和迁移可重现。真实tiny_web事务验证17条变更后后缀数量0，再反向恢复原name/action_key摘要并最终ROLLBACK；命名碰撞为0。迁移475由原IDEA dev DEBUG重启执行：2026-10-25 13:19:18 EXECUTED，checksum 9:3be9b7a3bfacfd0ec41547f03d7d439f，PID77722在9000恢复。仅PLATFORM/NULL和TENANT/1的MENU_CONFIG递增。实际库完整资源/API闭包命令verify-resource-api-dependencies.sh通过：mapped530、unmapped0、errors0，未改写API依赖。

正式回读470条按钮，只有预定17条name/action_key及updated_at变化，所有其他字段逐行一致；其余15张保护表及账号、非MENU_CONFIG版本域摘要一致。角色导航授权394、权限及条件保持原值，提案4、发布epoch13未变，账号16/身份修订合计19/软删除1未变。页面结束后再核验保护摘要一致，没有修改账号、密码、认证因子或业务授权。

实际页面常规登录恢复后，截图对应的“页签与按钮”普通列表显示dict-type-create、dict-item-create、tenant-edit等无后缀标识；字典项新增仍归属/platform/dicts且启用，调用接口抽屉保持原GET/POST /platform/dict/items，未提交业务新增或配置。已保存新列表和接口回读截图，保留验收标签供查看。证据目录docs/acceptance/resource-identifiers-20261025/：identifier-mapping.csv逐条列旧新标识；inventory-before/after、verification、protected快照、rollback-check、policy-reference-check.json、api-closure/report.json、migration-receipt、tests、HTTP读取证据及status.json；截图identifiers-after.png、api-dependencies-after.png。


### 全量资源标识与界面操作标识规范统一（2026-10-25，迁移476）

用户指出资源标识存在短横线、点号和驼峰混用。本轮统一当前menu/ui_action/api_endpoint的name及ui_action.action_key格式：1–100位小写英文字母、数字与单短横线分段，不允许点号、下划线、连续或首尾短横线。不将权限码、路由、组件名或业务执行点混为资源标识；例如identity-global-read是接口资源标识，identity.global.read仍是原业务执行点，platform:identity:read仍是权限标识。

实际tiny_web逐项盘点2134条载体（menu84、ui_action470、api_endpoint1580），确定177条name变更：菜单21、界面操作15、接口141；所有action_key原已符合规范，本轮无需改变。有限清单resource-identifier-standard-reviewed.json明确原ID、所属作用域、旧新名称、路径和方法；同载体/同作用域/同租户归属内规范化碰撞0，迁移前整批检查碰撞并HALT。迁移仅按完整身份条件更新name及updated_at，保留原主键、title、action_key、权限、启停状态、父链、展示选择、接口及requirements关联。未启用停用载体，也未更改不可变归档、已执行迁移和历史回执。

资源标识格式统一为domain ResourceIdentifier值校验，MenuCommands与CarrierCommands写入入口及PbacUiActionNavigation展示投影复用；前端MenuForm与ResourceForm使用统一规则、错误提示并保留输入，不静默转换用户输入。平台控制面实际name消费者、调度核验脚本和幂等治理E2E fixture同步规范名称；旧idempotentOps只保留于历史模板排除规则，防止平台控制面被复制到普通租户，不形成授权别名。按177条旧名称检查代码与配置引用，业务执行点、前端内部页签协议及不可变历史证据分类保留，见reference-inventory.txt和reference-classification.md。

回归：后端9项、前端54项、资源生成器及关联回归63项通过，TypeScript类型检查及规则构建校验通过。真实库事务先应用177条，核验全部资源name/action_key格式有效，再反向恢复原摘要并最终ROLLBACK；16张保护表与基线一致。原IDEA dev DEBUG重启后真实SpringLiquibase于2026-10-25 14:09:35执行476-unified-resource-identifiers，EXECUTED，checksum 9:920175f90de2fd81a5044876158108fe，PID84405在9000监听。MENU_CONFIG按受影响归属递增，其余版本域不变。

迁移后全量2134条资源名称及界面操作标识均符合规范，invalidCurrentNamesOrActionKeys=0。逐行对比确认仅177条name和更新时间变化，所有其余载体字段、API部署属性、权限条件、关联、转换与lineage元数据不变。实际资源/API闭包核验mapped530、unmapped0、errors0；权限1597、展示授权394、提案4、发布epoch13不变，账号16/身份修订合计19/软删除1不变。页面结束后16张保护表摘要与迁移后仍完全一致。

实际页面沿已有常规登录和可选暂不设置流程进入，不新增或修改认证因子。四个资源页签成功读取；按钮精确查询platform-identity-password-reset后回读原GET/POST /platform/identities/{userId}/password-reset关联。API精确查询identity-global-read详情展示新name及原GET路径、identity.global.read执行点、platform:identity:read权限。目录与页面展开系统管理，platform-users、platform-policy-proposals、idempotent-ops显示新名称及原路由；幂等治理真实导航及统计读取正常。资源列表、展示投影、菜单和接口关联读取HTTP200（ETag命中可304），证据含request_id。本轮不执行用户修改/重置或资源新增写入；表单与DTO格式拒绝由定向测试验证，未为演示写入入口增加展示授权。租户专用identity-tenant-user-create不出现在PLATFORM列表符合原作用域隔离，全量规范已通过库内逐行对账。

证据目录：docs/acceptance/resource-identifier-standard-20261025/。identifier-mapping.csv列177条迁移；inventory-before/after、verification、protected-before/after/after-online、rollback-check、policy-reference-check、api-closure/report.json、migration-receipt.txt及http-acceptance.txt保存数据与实际读取证据。截图buttons-final.png、button-api-association.png、api-detail.png、menu-identifiers.png、navigation-idempotent.png。status.json明确验证范围与限制，最终验收标签保留在资源管理。


### 新增/编辑标识与冲突门禁复核（2026-10-25）

核查范围为目录、页面/菜单、页签、按钮和API的正式新增/编辑入口，不新增或扩大展示与业务授权。目录和页面统一POST/PUT /sys/menus，使用MenuCommands.Definition；页签与按钮统一POST/PUT /sys/ui-actions，使用CarrierCommands.UiAction；API统一POST/PUT /sys/api-endpoints，使用CarrierCommands.ApiEndpoint。以上新增/编辑均由DTO调用domain ResourceIdentifier校验name；页签/按钮还校验actionKey，禁止点号、驼峰、下划线、重复及首尾短横线，长度1–100。前端MenuForm/ResourceForm同源校验，资源层级编辑复用同一表单，无新的写入旁路。

查重规则保留并补齐：同载体、同tenant_id、同resource_level内name唯一；目录/页面共享menu空间，页签/按钮共享ui_action空间；编辑排除当前ID，停用记录继续占用标识。页签/按钮同page_path内action_key不得重复；API同method+URI模板不得重复，参数名称变化（{id}/{itemId}）不产生新接口身份，不同HTTP方法允许同路径。本轮将Carrier查重SQL补齐显式resource_level条件，与当前写入归属一致。目录/页面标识或路由冲突、页签/按钮标识或同页操作键冲突、API标识或模板冲突均返回409及明确原因；格式错误保持400。保留原RR事务、FOR UPDATE锁、PBAC、父链和引用保护、部署绑定、审计与末尾授权新鲜度校验。未新增数据库唯一索引或DDL，未向真实业务库注入并发写入。

CarrierManagement、ResourceHierarchy和菜单管理统一处理409提示，原草稿保持可编辑，用户修正后手动保存，不自动重放、不因冲突强制重载。新增应用查重测试覆盖停用记录重复、编辑自身不误报、页签/按钮同页操作键、跨页面复用操作键、API等价模板与不同方法；真实Controller MockMvc发送14个POST/PUT非法标识请求，全部400且业务service零调用。后端12项、前端80项、TypeScript类型检查通过；前端覆盖目录/页面新增与编辑、页签/按钮标识拒绝及409草稿保留无重放。

原IDEA dev DEBUG已重新启动，PID89375在9000监听，原实际tiny_web不变。实际platform_admin普通登录恢复后，资源管理四个页签可见，按钮列表正常显示规范标识，相关资源及导航读取200。没有为实库写入演示扩大既有新增/编辑展示入口；本轮格式及重复拒绝由Controller/应用函数/组件定向测试验证，不将只读页面验收写成真实新增/编辑成功。最终16张资源/权限/关联/发布保护表摘要、账号身份修订及非菜单版本域与本轮前基线一致，发布epoch13、提案4不变，未修改账号、权限或资源数据。

证据目录docs/acceptance/resource-write-validation-20261025/：entrypoint-review.txt、write-entrypoints.txt、backend-tests.log、frontend-tests.log、type-check.log、protected-before/after/after-online.json、runtime-read-acceptance.txt、runtime-resource-list.png及status.json。


### 专用测试资源真实新增/编辑/冲突验收（2026-10-25，部分通过、阻塞已清理）

本轮使用原IDEA dev DEBUG、Vite5173及实际tiny_web，通过正常已有platform_admin账号独立Session与CSRF、Postman真实HTTP进行测试，不修改账号业务信息、认证因子、角色分配或权限。角色1040直接来源有资源create/edit/delete等，但不存在access:menu:update及access:ui-action:view；发布epoch13存在相应历史ALLOW也不能代替有效来源。页面缺少可用写入表单，不绕过展示门禁、不补展示授权。普通登录审计及lastLogin相关记录属于正常认证，不是用户资料编辑。

测试前保存16张保护表摘要，唯一前缀verify-resource-20261025-1455。实际创建隐藏目录4544、隐藏页面4545、页签9860、按钮9861均200；没有配置requirements、API依赖或导航授权。目录及页面通过GET /sys/menus/tree/all回读，重名POST均409；PUT目录/页面均403 Current menu source required，故不能标记编辑通过。页签/按钮PUT属性均204，库内回查两者title为已编辑；页签按name的授权列表GET200也读到已编辑值，单条详情GET均403 Current carrier source required。页签及按钮重名POST均409。

API新增前按method+标准化URI（忽略路径参数命名）逐项比对api_resource_binding及现有PLATFORM api_endpoint，没有可独立新增的未登记业务路由。使用现有`GET /platform/identities/{userId}`模板的新测试名称POST返回409；唯一测试URL的未部署接口POST返回403 Only an exact code-owned business HTTP binding in the current scope is mutable。没有删除或改写现有API来腾出测试位置，没有注册虚构业务接口。因此专用API新增、编辑、保存回读仍未完成。

一次页签冲突测试构造错误：自身actionKey在排除自身ID后可合法复用，改名返回204，不算冲突验收；已用PUT204恢复本轮原测试名称。后续列表请求遇到事务deadline500，未自动将其记为通过。当前页面未到达可写表单，实际UI冲突草稿保留未完成；此前组件测试不得替代本轮真实页面证据。本轮不宣称五类CRUD闭环通过。

清理：独立验收Session失效时首轮DELETE401无变更；按原凭据正常重新登录后，依次DELETE按钮9861、页签9860、页面4545、目录4544全部204。真实库按四个ID及完整测试前缀复查均0。最终menu84、ui_action470、api_endpoint1580；16张保护表及账号身份修订、非MENU_CONFIG版本域与测试前完全一致，permission1597、role_navigation_grant394、提案4、发布epoch13不变。MENU_CONFIG正常随正式创建/编辑/清理递增，技术审计保留。没有新增授权或改动既有账号、资源、关联。

证据docs/acceptance/resource-live-crud-20261025/：plan.json为精确测试ID与清理顺序；requests.jsonl记录实际请求体与响应（不含登录凭据）；request-statuses.json、cleanup.json、residual-check.txt、protected-before/after.json、inventory-after.json、current-direct-sources.txt、published-resource-policies.json及status.json明确部分通过和剩余阻塞。继续全闭环需先解决现有维护入口及授权契约缺口，并确定不影响既有载体的已部署API测试候选；本轮未为此扩大授权或直接启用旧权限。


### 编辑/详情403根因更正与边界复核（2026-10-25）

本轮核查证实：此前将403推测为“权限标识与执行链路不一致”不准确，没有证据支持通过重命名或别名映射修复。实际PLATFORM权限access:menu:update（20636）、access:ui-action:view（20679）、access:api-endpoint:view（20721）均已启用，但当前role1040对应role_permission绑定均0；menu:create/read、ui-action:list/edit、api-endpoint:list均各有1条绑定。未增加来源，未启用旧权限。

链路一致性：API589 PUT /sys/menus/{id}的访问要求为access:menu:update，持久HttpResourceAttributes执行点menu.carrier.update，MenuMetadata.action及PbacMenuAdministration.update/菜单前端update检查均一致。API21247 GET /sys/ui-actions/{id}要求access:ui-action:view，持久执行点ui-action.view，CarrierMetadata及PbacCarrierAdministration.detail使用独立view；API21295详情同理使用access:api-endpoint:view/api-endpoint.view。列表与详情、创建与更新是现有模型中的独立能力；发布ALLOW不代替当前角色实际来源。不能以菜单create/read替代update，也不能以载体list/edit替代view，否则会绕过独立能力边界。

前端资源管理额外通过resourcePresentationKey将业务权限与显式展示选择相交。CarrierManagement内部authorization.allows先检查businessAuthorization，再检查ui-action-create/edit等展示键；详情预读还要求独立view。MenuManagement创建/编辑同样要求menu-create/menu-edit展示选择。当前八项及后续已确认的展示选择属于读取/配置特定入口，不包含上述通用写入入口。全新Chrome资源页实际仍只有查询和读取操作，已保存current-entrypoints.png；没有用DOM或别名绕过展示门禁。

因此本轮没有改动生产代码或授权映射，不把有效权限缺少角色绑定错误地当作代码缺陷，也不静默补授权。实际页面冲突后的草稿保留仍未完成，受缺少现有写入展示入口及相关独立业务来源限制；之前的组件测试不得冒充实页证据。MenuResourceAttributesTest、CarrierParentRulesTest、CarrierTransactionFreshnessTest、MenuTransactionFreshnessTest定向回归通过。没有再创建测试资源；原四个测试资源仍残留0，16张保护表及账号身份修订、非MENU_CONFIG版本域与上一轮清理后完全一致。

证据docs/acceptance/resource-permission-rootcause-20261025/：permission-catalog.txt、source-comparison.txt、http-binding-comparison.txt、controller-entrypoints.txt、current-entrypoints.png、existing-boundary-tests.log、protected-after.json及status.json。后续若坚持不改变任何实际来源和展示选择，只能保持这些403及入口不可见，不能宣称完整写入验收通过；是否调整能力划分或走正常授权治理属于独立产品/治理决定。

### HTTP 授权入口收敛（2026-10-25，代码回归）

项目 HTTP 授权入口统一命名为 TinyAuthorizationManager，实现 Spring Security AuthorizationManager<RequestAuthorizationContext>。独立 HttpResourceAttributes、HttpResourceAdmission、PbacHttpBindingCatalog 已移除；路由解析与入口认证/作用域检查合并到同一入口，认证状态使用 Spring Security AuthenticatedAuthorizationManager，最终事务内对象授权及原始凭据校验仍保留。无旧类转发别名。api_resource_binding 持久列及 HttpResourceView 的 credentialAdmission 外部字段保持原契约，不修改权限、账号、路由和关联数据。

最终定向回归112项通过（HTTP模块79、Boot真实过滤链及归属测试33），日志：acceptance/http-authorization-consolidation-20261025/tiny-manager-tests.log。规则生成及一致性校验通过。此前额外选择的 WorkflowCancellationSecurityChainIntegrationTest 中3项隔离库场景因沙箱网络拒绝连接失败，未执行数据库写入，未提权重跑建库场景；该失败日志单独保留为final-tests.log，不作为通过证据。本节仅确认代码回归，重启后实际页面及接口验收尚未完成。

### 认证实现继续收敛（2026-10-25）

本轮合并的是实际重复调用，不做包迁移或批量术语改名：JdbcVerifiedCredentialFence.lock 直接返回已经过材料校验的有效期，原始认证重验、OAuth刷新和调用方事务内重验删除第二次 JdbcCredentialRealmProofFence.lock；强版本、原始材料世代、作用域、撤销检查和提交前有效期校验保留。登录与作用域切换共用账号状态持锁检查，原 tenant→user→strong-state 锁顺序及目标资格校验保留。RecentAuthenticationFacts 与原始认证风险提供者统一使用显式期限计算近期性。NativeAvatarAuthority 删除无调用方的旧近期密码/TOTP命令门禁。

核查更正：现有 sensitiveTotp 的许多消费点是在生成已发布策略引用的事实，不是强制操作门禁；不能机械删除配置或事实字段。业务附加二次验证仍仅由资源 scope/action 配置启用，未配置不追加、不预选；因子变更协议的真实密码、现有因子和材料世代校验仍保留。本轮未调整已发布策略、账号或验证配置。授权来源证明的跨模块职责和各业务执行器仍需按真实调用链逐项评估，本轮不宣称全部认证授权架构完成收敛。

最终59项定向测试通过，含强版本撤销、材料世代、材料到期返回值、提交前过期拒绝、近期性精确边界、资源操作验证及真实SecurityFilterChain。未执行会建删库的隔离MySQL测试，纯测试不冒充真实数据库事务验收。现有IDEA dev DEBUG已重启，PID15174，9000端口；真实SpringLiquibase确认无changeset待执行。实际platform_admin密码登录成功，沿现有可选MFA“暂不设置，继续访问”流程访问资源管理，不变更因子；资源层级及API列表加载成功。GET /sys/users/current、/sys/api-endpoints、/sys/api-endpoints/{id}/operation-verification均200，配置抽屉显示未启用、方式与期限未配置；本轮仅读取，未保存配置或业务命令。

实际tiny_web服务器UUID dc67ad14-9914-11f0-8286-9863279b9310；16张保护表、账号身份修订及非菜单版本摘要与验收前完全一致。策略版本13、提案4。证据：acceptance/authentication-consolidation-20261025/ 下 final-tests.log、test-summary.json、implementation.txt、startup.txt、runtime.txt、http-database-receipts.txt、protected-before/after.json、verification-config.png。此前HTTP入口收敛的重启后页面读取缺口随本轮一并完成；本轮不覆盖写入、实际刷新、作用域切换和并发事务的真实数据库全链路验证。

### 资源列表行高统一（2026-10-26）

页签与按钮、后端API接口共享的CarrierManagement行内操作此前使用默认32px按钮，区别于资源层级、菜单、角色列表的24px小尺寸按钮，导致行高被撑大。本轮仅将七个行内操作按钮统一为size=small，沿用全局表格padding，不写死行高，不修改抽屉、工具栏、权限或数据。

CarrierManagement现有30项组件回归通过。真实dev页面分别读取资源层级、页签与按钮、API列表，对各自前五个可见数据行测量：首行56px，其余57px，行内按钮均24px，三个列表一致；截图确认API操作区未换行。未提交任何业务写入。证据：acceptance/resource-row-density-20261026/measurements.json、ui-actions.png、api.png、tests.log。

### 资源列表分页与角色管理统一（2026-10-26，实际验收待重启）

CarrierManagement两个页签移除自制上一页/下一页，使用与角色管理相同的Ant Design分页、右对齐56px底栏、共N条、页码及10/20/30/40/50条每页选择。更换每页条数回到第一页，查询条件保留，加载/无读取权限时不可翻页。GET /sys/ui-actions及/sys/api-endpoints新增显式paged=true响应content/totalElements；默认响应仍为原数组，其他消费者不变。计数与内容同事务、共用当前PBAC SQL谓词、作用域及查询条件，内容逐对象最终校验及审计继续执行；未新增HTTP路径或业务授权。

前端31项测试通过；后端载体与归属回归27项通过，最终Controller改为唯一GET映射后的19项回归通过；额外分页HTTP契约及谓词一致性测试通过。证据：acceptance/resource-pagination-20261026/ 下ui-tests.log、backend-tests.log、final-backend-tests.log、pagination-contract-tests.log、protected-before.json。IDEA控制连续timeout/noWindowsAvailable，无法自动重启原dev DEBUG；已请求用户重启，不启动替代服务。当前不能宣称实际分页与每页条数验收完成，待现有DEBUG重启后继续实页检查及数据基线对比。未修改账号、策略或授权数据。

#### 分页重启后实际验收补齐（2026-10-26）

用户重启原dev DEBUG后，使用现有platform_admin会话完成真实页面验收：页签与按钮可见总数202，20条首页与第二页各20条且ID集合不同；第二页切换50条后回到第一页，真实加载50条。API可见总数280，20条首页与第二页各20条且ID不同；切换10条后回到第一页并加载10条。API精确查询permission-management-list-get后总数1、第一页仅1条，清空查询恢复280条；验收后API每页条数恢复20。分页使用相同组件、页码、条数选择与角色管理底栏布局，截图已目视检查。只读列表请求均200；16张保护表、账号身份修订及版本摘要与验收前完全一致。未修改权限、账号或业务数据。

证据：acceptance/resource-pagination-20261026/live-pagination.json记录各步骤完整行ID与分页状态；ui-actions-live.png、api-live.png为实际截图；live-http.txt为后端GET回执；protected-after.json与protected-before.json完全一致。本段补齐上一节的重启后实际验收缺口。

### 查询表单与分页省略号纠偏（2026-10-26）

上一轮只统一分页组件，未完整复用角色管理查询表单及分页内部布局，不能称为视觉完全一致。本轮CarrierManagement两个页签将临时查询工具条改为行内Form：资源标识（精确查询）、资源状态（既有enabled过滤）、主色搜索和重置；新增/删除与列表标题放入独立工具栏，表单padding24px、按钮间隔8px与角色管理保持一致。输入宽度260px，避免精确查询提示被截断；状态选择使用Select支持的字符串选项，在API边界转为boolean。

实页定位原省略号容器及省略号y=820，而页码y=788，偏移32px。限定在本列表分页内统一根、分页项及item-link的flex居中，并固定内部容器为相同32px布局；未以负margin或隐藏省略号掩盖。最终两页签实测页码、省略号均y=788、height32。API精确搜索返回1条；停用条件查询为空，重置恢复280条；按钮列表恢复202条。32项组件测试通过，含真实可见输入/选择/搜索/重置行为。前端热更新完成实际验收，不需后端重启；无资源、配置、权限或账号写入。

证据：acceptance/resource-query-layout-20261026/ 下tests.log、measurements.json、api.png、ui-actions.png。

### 角色与资源列表整体布局统一（2026-10-26）

对上一轮仅补局部样式的结果继续纠偏：资源Carrier外层残留24px padding，叠加内部查询表单24px，造成查询区、数据宽度和分页落点与角色页不一致；工具栏在无可见写按钮时只有42px，角色页为51px。删除resource.vue中Carrier专用外层24px/移动16px padding，表单/工具栏/分页统一由management-list-layout.css提供，并由角色及Carrier两个组件共同引用，避免两份尺寸继续漂移。保留资源页必要46px页签栏；工具栏最小51px、表格边框及表头48px与角色页口径一致，数据区flex占余量、底部12px间距，分页分隔线恢复。未改变字段含义、权限或数据。

实际同视口测量：角色及两个资源页签查询区均81px/padding24px，工具栏51px/padding8px24px，分页区57px/padding12px24px、控件32px；三处分页区y均799，左右边界均x216/width1448。资源查询起点较角色低46px，仅来自资源页签栏；资源数据区515px对角色561px，差值也为46px。各项JSON几何断言通过。资源32项及角色8项组件回归通过；实际页面截图已并排目视检查，未提交业务写入。

证据：acceptance/resource-list-layout-20261026/ 下measurements.json、status.json、api.png、ui-actions.png、role.png、tests.log、role-tests.log。

### API 操作列精简为查看图标与更多（2026-10-26）

仅调整CarrierManagement的API分支：保留带EyeOutlined图标、aria-label=查看及悬停/键盘聚焦提示的查看入口；其余二次验证配置、关联资源、编辑属性、访问要求、删除放入标准Dropdown/Menu，继续逐项使用原业务权限与展示选择。无可用项时不渲染更多，删除放在底部危险色并在存在其他操作时加分隔。UI_ACTION分支不变。配置列宽从420改为140（当前1448px表格按比例分配后实测184px）；首行仍57px，释放空间给资源标识与接口路径。

34项组件测试通过，Dropdown测试保留真实触发/overlay语义，覆盖默认收起、权限隐藏、无可用项隐藏、删除先确认不提交、上下文变更拒绝、配置草稿关闭/替换及撤权保护。实际platform_admin页面仅显示查看图标与更多；菜单依现有权限只有二次验证配置和关联资源，未增加编辑/删除来源。查看提示实际显示“查看”，点击打开只读详情；更多分别打开既有配置及关联抽屉，关联资源实际读到“配置角色权限”。临时修改未保存的配置草稿后关闭触发离开确认，“继续编辑”保留草稿；已将草稿还原至未启用后关闭，全程未保存配置。删除入口的确认在测试中验证，未在实库执行删除；验证后手动保存原流程未改。

实际证据：acceptance/api-row-actions-20261026/list.png、more-menu.png、draft-guard.png、measurements.json、tests.log、protected-after.json、status.json。无授权或账号写入。


### 2026-10-26：超级管理员资源新增入口展示授权

用户明确确认后，通过正式角色授权界面为ROLE_SUPER_ADMIN（1040）补齐平台UI_ACTION 9646、9653、9658三个新增展示入口。原三个create业务权限和完整父链已存在，不增加业务权限、角色成员或租户节点。数据库回读created_by=1481、保存时间14:48:56，三条均落库。实际管理员页面三个新增按钮均可打开对应空白表单，未提交资源创建，关闭后无测试资源残留。证据见`docs/acceptance/resource-create-navigation-20261026/result.txt`及三份表单截图。


### 2026-10-26：目录页面与无路由页签按钮边界收敛

目录/页面新增显式选择类型，不再按组件文本推断提交类型；保持既有目录布局组件与缓存配置。页签定义为无独立路由的页内切换，和按钮一起强制归属页面，只读继承页面路径；按钮可归属同页面直接页签。DTO与最终父链校验均拒绝孤立资源，保留作用域、路由一致性、循环和子项保护。不调整既有类型编码、ID、路由或授权。77项前端回归及最后27项表单回归通过，13项后端测试通过；实际表单展示核验和原IDEA dev DEBUG重启成功。真实资源提交未执行，验收边界及截图见`docs/acceptance/resource-page-tab-boundary-20261026/result.txt`。


### 2026-10-26：修复资源查询页面筛选误设必填的500

前轮将写入必须归属页面的限制误改到CarrierCommands.Query，导致不传parentMenuId的列表构造失败。已恢复查询页面筛选可选，非空仍须正数；新增编辑及最终父链归属要求保持。新增回归并执行两个Controller的MockMvc绑定、分页、查询谓词及父链测试，共14通过。现有IDEA dev DEBUG重启后实际Chrome列表成功读取页签按钮202条/API280条，不再500。记录与截图见`docs/acceptance/resource-query-optional-owner-fix-20261026/`；未改变权限、账号或资源数据。

### 2026-10-26 导航字段条件与语义

- 共用 MenuForm 将负向“侧边栏隐藏”改为正向“导航显示”，仍反向映射已有 hidden；不新增导航字段，不改变路由、授权与页签模型。
- 父级字段明确为“父级目录／页面”；导航开启时显示导航图标配置，关闭时保留原图标值；页面缓存仅页面表单展示，列表中目录显示“不适用”。
- 明确导航显示仅决定侧边栏入口，仍需展示授权；隐藏入口不撤销页面访问权限。未新增有路由页面自动页签化能力。
- 三个菜单测试文件 28 项通过，覆盖正向开关到 hidden 的保存载荷及原图标值保留。
- 实际 Chrome /system/resource 验证目录无缓存项、隐藏导航收起图标配置、切换页面显示缓存项；列表列名为“导航显示／页面缓存”。仅操作未提交表单并取消，没有保存业务数据、修改账号或授权。
- 证据：`docs/acceptance/navigation-field-semantics-20261026/tests.log`、`page-form.png`。

### 2026-10-26 页面呈现方式落地

- 新增 menu.presentation（PAGE 独立页面 / TAB 路由页签），目录固定 PAGE 且界面显示“不适用”。存量数据默认 PAGE，不修改主键、路径、权限或授权。MenuCommands、持久写入、查询 DTO、运行时树与前端类型/表单/列表同步。
- TAB 必须为页面并指定已启用的独立父页面；拒绝目录父级、页签嵌套及将仍有路由页签的父页面改为目录/页签。既有父链、同作用域、显式导航引用保护继续执行；presentation 纳入拓扑变更保护，保存仍更新 MENU_CONFIG。
- BasicLayout 的 RoutePageTabs 根据当前服务器授权树生成页面组及页签，父页面为首项，点击切换到各自独立路由。父子必须分别通过当前授权；父缺失不推导授权。未授权/停用子页不生成页签。
- hidden 仅控制 Sider 展示，不再排除已授权页面的路由注册和访问判定。服务端仍执行显式展示选择、完整父链、业务要求与 PBAC；隐藏目录生成结构投影时保留 hidden，不反向显示。
- 无路由的 ui_action TAB 继续保持原模型。本轮没有自动转换任何存量页面，也不自动给新增页签授予角色展示权限。
- 验证：后端 13 项通过；前端六文件 38 项通过，补充保存载荷测试后 MenuForm/RoutePageTabs 14 项通过（合计 39 个不同前端用例）；vue-tsc --build 通过；tiny-platform-boot 全依赖 compile 通过。
- 实际 IDEA dev DEBUG 重启执行 SpringLiquibase：477-page-presentation 于 2026-10-26 16:17:01 EXECUTED；数据库 tiny_web，server_uuid dc67ad14-9914-11f0-8286-9863279b9310。迁移前后菜单 84、展示授权 397；迁移后全部 84 行 PAGE。
- 实际 Chrome platform_admin 验收：资源管理列表展示呈现方式；页面表单展示两选项，TAB 显示父页面提示并限制候选；目录不提供该配置。表单取消未保存，无新增测试资源、账号修改或权限扩展。
- 验证边界：真实库完成结构迁移和列表读取，真实页面完成配置交互；新增 TAB 的实际保存回读及带正式展示授权的运行时切换未在本轮真实环境执行，相关路径由后端/组件测试验证，不冒充真实端到端验收。
- 证据目录：`docs/acceptance/page-presentation-20261026/`（测试/编译/类型检查日志、list.png、route-tab-form.png）。

### 2026-10-26 目录呈现语义补正

- 目录列表的呈现方式从“不适用”改为“导航分组”；共用新增/编辑表单固定只读展示“导航分组”，说明侧边栏显隐仍由导航显示控制。
- 页面继续选择独立页面/路由页签；目录的存储约束和既有字段保持不变，导航分组由目录类型派生，不新增重复配置或权限。
- 菜单两文件 26 项测试通过；实际 Chrome 核验系统管理、个人页、异常页、高级工具目录均显示导航分组，新增目录表单只读展示，无呈现方式切换控件；取消未保存，无业务数据变更。
- 证据：`docs/acceptance/page-presentation-20261026/directory-tests.log`、`directory-navigation-group.png`。本条替代上一条记录中目录显示“不适用”的界面说明（页面缓存对目录仍为不适用）。

### 2026-10-26 表单冗余说明及标签截断修正

- 移除顶部目录/页面说明提示；目录的导航分组由类型决定，移除重复只读呈现方式表单项，列表仍显示导航分组。页面的可编辑呈现方式保持。
- 权限编码标签缩短为“权限编码”，派生/只读说明移至字段下方；开启 label-wrap 并允许标签自然换行，避免长标签被控件裁切。
- 26 项菜单测试通过。实际 Chrome 核验新增目录表单无顶部提示及呈现方式项，滚动至下半部确认权限编码、导航显示等标签完整；未提交，未改数据或权限。
- 证据：page-presentation-20261026/menu-form-labels-tests.log、menu-label-fix.png、menu-permission-label-fix.png。本条替代前条目录表单固定显示导航分组的说明。

## 2026-10-26 用户治理与资源管理页签迁移为路由页面

本轮按用户确认，将用户治理两个页签、资源管理四个页签从 `ui_action` 转入 `menu`（含资源管理租户模板，共10条），不是仅在列表中隐藏原节点。其余无独立路由的页内页签仍使用 `ui_action`。

- 478 正式迁移保留原数字ID、名称、作用域、访问要求的分组/否定、接口依赖和原11条角色展示选择；载体命名空间由 UI_ACTION 改为 MENU，58个按钮转接对应新页面。业务权限、策略和账号不变。
- 旧定义、要求、依赖、展示选择和按钮原归属完整写入不可变归档。逆向恢复也保留归档，重新执行需人工对账，不自动覆盖证据。
- 新页面类型 PAGE、呈现 TAB、侧边栏隐藏；父页面继续提供导航入口。资源管理新增 `/system/resource/tree|menus|ui-actions|api-endpoints`；用户治理保留现有 `/platform/users/governance|tenant-stewardship`。
- 运行时从当前菜单投影展示路由子页签，容器只进入当前可见的第一个子页；原页面内重复页签移除。按钮使用各子页面路径读取投影，切换仍经过草稿离开保护。
- 用户治理子路由不再由父路由可见直接放行；按钮投影支持侧边栏隐藏父页面，并在原授权事务内验证父页面完整要求及显式选择/拒绝，未放宽事务所有权检查。
- 停止原DEBUG且连接排空后，真实 tiny_web 事务内正向/逆向及外层ROLLBACK验证通过，八张相关表摘要保持一致。实际 SpringLiquibase 于 2026-10-26 21:57:56 执行478；10条目标页面、58个按钮父级、11条展示选择和10条归档一致，悬空引用0。
- 页面验收曾发现嵌套菜单授权事务导致500；已改为当前事务内复用统一要求分组判定，未禁用事务保护。最终实际页面结果见本节后续补记。

证据目录：`docs/acceptance/route-page-migration-20261026/`。

最终验收补记：

- 前端相关测试64项通过（原组合执行63项中一个旧“强制默认跳转”断言更新后，router独立18项全过；共享路由分组新增1项通过）；后端13项通过，vue-tsc通过。保留初次失败日志说明设计变更与修复，最终结果由对应复跑日志证明。
- 实际浏览器：资源管理四个子路由均可加载；“目录与页面”展开资源管理和用户治理后，显示六条“路由页签／页面”记录和独立路径；原 `platform-users-list` 在“页签与按钮”查询0条。API列表原“查看／更多”及新增入口正常。
- 用户治理实际进入 `/platform/users/governance`，平台用户列表及新增按钮正常；切换 `/platform/users/tenant-stewardship`，显示“请选择租户”及代管页面，不再渲染重复内层页签。未执行账号写入。
- 对比不可变归档：缺失访问要求0、缺失接口依赖0、缺失角色展示选择0；保留原业务权限、页面操作的最终后端检查、账号及认证配置。
- 本轮没有新建测试资源，只有正式迁移与必要登录/读取审计，无需清理业务测试数据。其他模块的无路由页内页签没有迁移。
- 额外实际读取：迁移后的“目录与页面”页面关联抽屉正常返回 `GET /sys/menus` 与 `GET /sys/menus/tree/all`；访问要求抽屉正常返回原 `access:menu:read`、组0、未取反。仅查看并关闭，未保存配置。

### 2026-10-26 路由子页签卡片样式

- 按 Ant Design Vue Tabs 卡片式容器示例，RoutePageTabs 使用原生 type="card"；移除原下划线式的自定义粗体和 tab padding，保留组件默认卡片边框、圆角和选中状态。页签栏顶部16px、左右24px，与内容左边距对齐。
- 仅调整共享路由子页签外观，原服务端展示投影、路由守卫、离开草稿确认不变；不改顶部工作区标签或授权数据。
- 定向 RoutePageTabs 测试3项通过，git diff --check通过。实际 Chrome 从资源层级切换目录与页面，路由与选中卡片同步，列表和原操作加载正常。截图：acceptance/route-page-migration-20261026/card-tabs.png。

- 22:40 边距反馈修正：移除路由页签栏额外的顶部16px和左右24px内边距，卡片与容器左上边界对齐，内容区保留自身留白。实际页面热更新核验正常，git diff --check通过；截图 acceptance/route-page-migration-20261026/card-tabs-spacing.png。本次仅CSS调整，未重复执行功能测试。

### 2026-10-26 目录与页面编辑授权补齐（阻塞）

用户确认1040角色（1481、3287）增加access:menu:update（20636）及展示入口9647，随后明确允许平台范围全部目录与页面。正式页面提交 /sys/roles/1040/permission-grants 返回403：Recent TOTP required for atomic source predicate governance；traceId=2baf1f2b524cf64b9f86371ce60a3862。只读数据库核对role_permission目标绑定0、role_navigation_grant目标绑定0，无部分保存。尚未补齐，不得记为完成；保留现有验证门禁，未修改账号或通过SQL补授。


### 2026-10-26 授权条件保存二次验证接线修复（在线验收进行中）

- 删除 `JdbcGrantConditionCommands` 单项与原子批量命令中重复的固定近期 TOTP 门禁；写入口强制要求可信验证提供者绑定，最终 `PbacExecutionService` 根据当前作用域/业务动作的显式配置执行通用二次验证。配置服务继续检查证明、配置修订和事务提交期限；原 PBAC 条件、授予权、受管来源保护、修订号、幂等回执及来源提交检查保留。TOTP 属性作为策略事实仍保留，不改写现有策略。
- 角色授权页面识别结构化 428，保留选择和条件草稿，提示验证后再次手动保存，不自动重放。
- 定向 Maven 两项测试通过（验证不可替代业务权限、缺少可信提供者时单项/批量命令拒绝）；角色授权前端两文件 14 项测试通过（含二次验证后手动再次提交）。
- 本段不代表角色 1040 的两项授权已经保存，实际结果以下续记为准。


### 2026-10-26 目录与页面编辑入口补齐（正式保存及页面验收通过）

- 经用户确认的范围：ROLE_SUPER_ADMIN（1040，当前平台主体 1481、3287），新增且仅新增 `access:menu:update`（20636）及 `UI_ACTION:9647 / menu-edit`。业务条件经单独明确允许为当前平台范围全部目录与页面，最终对象权限、租户隔离和受管节点保护仍执行。
- 原 IDEA dev DEBUG 已重启，管理员重新登录；通过角色管理正式页面保存。数据库只读回读：`role_permission.id=52149`，role=1040、permission=20636、condition=`{"kind":"constant","value":true}`、revision=0；展示回读 role=1040、carrier_type=UI_ACTION、carrier_id=9647、created_by=1481。没有 SQL 补授、旧权限启用、账号资料或因子修改。
- `/system/resource/menus` 实际列表操作列出现“编辑”；点击“系统管理”目录后受控详情正常读取，编辑抽屉展示 system、/system 及现有配置。未改字段，更新按钮保持禁用，随后取消关闭。此次不声称执行了目录内容更新。
- 截图：`docs/acceptance/menu-edit-20261026/edit-entry.png`、`docs/acceptance/menu-edit-20261026/edit-form.png`。
- 自动化：Maven `GrantConditionVerificationBindingTest,OperationVerificationExecutionTest` 两项通过；Vitest `role.test.ts,ResourceTransfer.test.ts` 14 项通过；`vue-tsc --noEmit` 通过。二次验证真实启用/方式切换并非本轮测试范围，本轮验证未配置时正式授权保存不再受固定 TOTP 门禁阻断。


## 2026-10-26 新建/编辑表单整合访问权限

- 目录与页面共用 MenuForm，复用 MenuRequirementsEditor；新建可关联已有业务权限，编辑自动读取完整访问要求与修订号，支持条件组和取反。删除原新建单权限字段。
- 资源信息和发生变更的完整 requirements 通过现有 MenuCommands.Mutation 一次提交，后端既有事务及独立 requirements:change 检查保持不变；未修改关联时不发送 requirements，避免覆盖。此功能不创建或重命名共享权限主数据，也不自动授予角色。
- 409 时保留草稿并阻止继续提交旧修订号；需显式读取最新要求后重新编辑确认。原二次验证与手动提交链保留。
- 验证：MenuForm.test.ts、MenuRequirementsEditor.test.ts 共 24 项通过；npm run type-check 通过。覆盖新建联合提交、编辑完整条件与修订号、冲突草稿保留。
- 实际 Chrome / IDEA dev 页面：系统管理编辑表单自动读取原有权限关联；新建表单展示访问权限并可添加条件。两个表单均取消退出，没有提交真实资源或授权变更。截图：docs/acceptance/menu-permission-form-20261026/edit.png、create.png。
- 验收边界：本次未执行实际新增/修改的数据库保存回读；联合提交通过组件测试验证，不能据此宣称真实写入闭环完成。

### 访问权限列表编辑

将散排列控件改为带表头的行内编辑列表：业务权限、条件组、取反、操作。支持添加与移除行，空权限使用选择提示，未配置时显示空态；只读时不显示操作列。保存协议、独立权限检查及冲突草稿逻辑不变。24 项定向测试及类型检查通过；实际编辑表单已读出已有权限并展示四列，未保存真实变更。截图：docs/acceptance/menu-permission-form-20261026/list-edit.png。

### 2026-10-27 访问权限独立页签

新建/编辑表单拆为卡片式“资源信息”和“访问权限”页签，访问权限继续使用行内编辑表格。两个面板保持挂载，统一手动保存。24 项定向测试、类型检查通过。实际页面在访问权限添加未保存行，切换资源信息再切回仍保留两行（含原一行），随后取消，未写入资源或授权。截图：docs/acceptance/menu-permission-form-20261026/permission-tab.png。

### 2026-10-27 页签位置纠正

按用户明确反馈撤销表单顶层拆分，保留完整资源信息表单，仅在原访问权限位置（路由配置之后、导航与页面配置之前）内嵌卡片式访问权限页签与编辑表格。24 项定向测试通过，实际页面确认表格已读取；未提交任何资源或授权变更。截图：docs/acceptance/menu-permission-form-20261026/permission-inline-tab.png。

### 2026-10-27 访问权限页签操作栏

页签右侧新增增行、删除、编辑。嵌入表格增加单行选择，未选择时删除/编辑禁用；点击编辑解锁选中行，增行自动选中并进入编辑，删除仅移除选中草稿行。移除嵌入表格底部添加条件及行内移除入口，独立访问要求编辑器保持原操作。统一保存、权限检查及冲突控制保留。24 项测试及类型检查通过；实际页面验证编辑解锁、增行后删除回到原一行，取消退出未保存。截图：docs/acceptance/menu-permission-form-20261026/permission-toolbar.png。

### 2026-10-27 权限行多选与操作显隐

选择列改为复选框。未选择只显示增行；选一行显示编辑和删除；多行隐藏编辑并显示删除数量。批量删除只改变草稿，清空选择及编辑状态；工具栏保留最小高度。25 项定向测试和类型检查通过。实际页面验证单行编辑可见、多行编辑消失、删除（2）可见，批量删除后草稿无行并取消退出，未提交任何资源或权限变更。截图：docs/acceptance/menu-permission-form-20261026/permission-multiselect.png。

### 2026-10-27 页签、按钮及 API 表单内访问权限

ResourceForm 在资源信息内部增加访问权限卡片页签，复用载体访问要求编辑器。增行始终可按权限操作；单选显示编辑及删除，多选只显示删除数量。支持分组与取反，未修改要求不随属性覆盖；修改后携带原修订号统一手动保存。CarrierCommands 接收可选 requirements，创建/编辑在原事务内调用独立要求变更检查与 CAS，拒绝时不允许部分保存。409 保留草稿并标记要求版本冲突。

验证：前端 ResourceForm、CarrierRequirementsEditor、CarrierManagement 共 67 项测试通过；vue-tsc 通过；Maven CarrierCommandsTest、CarrierTransactionFreshnessTest 通过。真实 Chrome 验证两类新建抽屉显示内嵌页签，并验证 UI_ACTION 增行、单选工具栏及删除草稿；未提交资源、授权或账号变更。API 截图：docs/acceptance/carrier-permission-form-20261027/api-permission-tab.png。

验收边界：现有 UI_ACTION 列表没有编辑展示入口，本轮未补授权。新后端统一写入的真实保存回读、事务失败回滚仍未验收，不以 DTO/组件测试代替数据库闭环。

运行验证：通过 IDEA 现有 Restart Debug 重启 dev，09:54:09 日志确认 Started TinyPlatformBootApplication（35.799 秒）。未启动替代后端。

### 2026-10-27 访问权限统一编辑与只读详情收敛

目录/页面及页签/按钮/API 的原独立访问要求入口改为“访问权限详情（只读）”：使用文本展示权限、分组及取反，不提供添加、编辑、删除、保存。统一编辑入口为资源表单内访问权限页签；保留独立后端 requirements 权限、CAS 和审计能力，以及页面/API 关联功能。本轮未删除后端 requirements 接口或历史载体记录；两个权限编辑器的独立保存按钮、提交方法及写 API 导入已删除，改由统一资源表单组成命令；后端 requirements 独立授权执行能力保留。

CarrierManagement 将统一保存失败提示放入抽屉，并为未保存资源/权限草稿增加关闭确认。仅权限版本冲突标记要求编辑器冲突，普通资源标识冲突不再误锁权限草稿。只读视图拒绝编辑，即使操作者拥有 requirements:change。新增组件回归验证只读、权限行删除后 dirty、冲突禁止提交且保留草稿。

验证：五个定向前端文件 91 项通过，类型检查通过。实际 Chrome 确认目录页面只读详情没有编辑控件。API 当前“更多”仅显示二次验证配置与关联资源，没有编辑入口；不补授权、不绕过隐藏入口，因此真实 API 编辑保存回读和拒绝事务回滚仍未闭环。未创建测试资源、未修改资源要求、业务授权或账号。证据目录：docs/acceptance/access-permissions-consolidation-20261027/（readonly-details.png、api-available-actions.png）。

实际草稿验收补充：API 新建抽屉只增一条访问权限草稿（资源信息未改），关闭触发“放弃未保存的资源信息和访问权限？”；取消后行及选择仍保留，再确认放弃退出。未发出保存，列表仍为 280 条。截图 preserved-permission-draft.png。真实提交回读/拒绝回滚仍属上述未完成范围，不标记全链路验收完成。

### 2026-10-27 API 编辑入口缺失根因复核（只读）

本轮通过 login-shell 白名单 DB 配置连接实际 tiny_web，仅执行 SELECT/SHOW，不修改授权或账号。三层核查结论如下：

- 展示授权：PLATFORM ui_action 9659 的 action_key=api-endpoint-edit，enabled=1，父菜单9422，page_path=/system/resource/api-endpoints。role_navigation_grant 中该节点没有任何角色授权；角色1040在9658–9664范围仅有9658（新增）、9663（关联资源）。
- 按钮关联：9659关联21295（GET /sys/api-endpoints/{id}）与21301（PUT 同路径），两接口均启用；requirements 同组要求 access:api-endpoint:view 和 access:api-endpoint:edit。定义、路径及绑定未缺失。
- 业务及前端判断：1481当前有效分配为1040、4089、4181。1040已有list/create/edit/delete/requirements:change，但没有view（20721）及requirements:view（20745）；这两个平台权限已启用，但查询没有任何角色绑定。CarrierManagement 的编辑条件同时要求当前view、edit及api-endpoint-edit展示投影；getCarrier使用GET详情，editCarrier使用PUT，和后端绑定一致。不能以list/edit替代view。

与本记录2026-10-24“未选择api-endpoint-edit/requirements（缺view）”及此前403核查吻合，属于未授予的能力边界，而非此次页签重构造成的代码错配。未更改前端门禁、按钮定义或业务来源。新增三组合回归：无展示有view、已有展示无view、展示及view均有；仅最后一种展示编辑，关联资源不受误伤，检查阶段不发读写命令。连同ResourceForm及CarrierRequirementsEditor共69项测试通过。

闭环状态：现有权限下无法完成API编辑保存回读与真实拒绝回滚；明确未验证，不用组件测试冒充。草稿保留实际页面证据沿用上一节，未重复提交或新建测试数据。本轮不因验收需要新增view/requirements:view或导航授权；需由后续明确治理决策解决能力来源后才可继续成功写入验收。

### 2026-10-27 API 编辑补权提交准备（尚未写入）

用户明确确认角色1040新增20721（access:api-endpoint:view）、20745（access:api-endpoint:requirements:view）及展示入口9659、9661；当前角色影响主体为1481、3287、1、1299。提交前基线：181项业务权限、64个展示选择。

实际页面已将两项权限加入草稿（183项）。点击“保存业务权限”被前端完整条件校验阻止，提示“请逐项读取并明确选择新增权限的授权条件”，尚未提交授权命令。读取20721条件后，自动审批拒绝选择“所有数据”：已有确认未明确这两项新增读取权的数据范围。未绕过拒绝，未保存展示选择，未修改账号。下一步须明确新增读取权的数据范围后再通过正式页面提交；真实保存回读、拒绝回滚及编辑入口验收仍未完成。

### 2026-10-27 四项正式授权保存及运行态复核

用户明确确认新增两项读取权采用“所有数据（仍受当前 PLATFORM 作用域及策略限制）”。通过正式角色页面逐项读取条件并显式选择后保存，未直接写库。

实际 tiny_web 只读回执：角色1040的20721、20745于2026-10-27 11:26:53由1481创建；UI_ACTION9659、9661于11:28:26由1481创建。业务绑定总数181→183，展示选择64→66，与批准的四项一致。未修改账号、既有绑定条件或添加其他权限。

运行态复核：GET /sys/users/current 已包含 access:api-endpoint:view 及 access:api-endpoint:requirements:view。GET /sys/navigation/ui-actions?pagePath=/system/resource/api-endpoints 返回 policyEpoch=13，仍仅包含9658新增、9665关联资源、9858二次验证配置；不包含9659/9661。GET /sys/api-endpoints/21295 返回403，reason=NO_COMPLETE_AUTHORIZATION。实际列表“更多”仍仅显示二次验证配置和关联资源。

结论：四项正式授权已保存并回读，但最终授权尚不完整，不能宣称API编辑入口及统一保存闭环通过。后续需核查发布策略对新增读取动作的覆盖并按正式治理流程处理；不得再以补角色绑定、前端放开或绕过最终授权替代。未创建测试资源，真实统一保存回读、拒绝事务回滚仍未完成。

### 2026-10-27 最终授权拒绝定位与诊断收敛

真实决策记录 authorization_audit_log.id=971502：主体1481、PLATFORM、执行点api-endpoint.view、对象21295、策略版本13、NOT_APPLICABLE / NO_COMPLETE_AUTHORIZATION。按当前发布文档逐动作检索：PLATFORM仅有api-endpoint的list/create/edit/delete及requirements:change允许策略，没有access:api-endpoint:view及access:api-endpoint:requirements:view。角色1040新增来源52150/52151分别对应20721/20745，条件均为constant true、revision=0。故缺少对应发布策略已得到直接证据；不是前端判断、登录快照或按钮关联缺失。

确认的代码问题是诊断信息丢失：PolicyDecisionPoint在来源或策略缺失时统一调用rejected，清空另一侧已匹配证据。现改为在NOT_APPLICABLE结果中保留实际匹配grantIds/policyIds，仍保持相同拒绝reason、不执行obligations。没有用角色绑定代替发布策略，没有改ALLOW判定，没有增加授权、发布策略或放宽前端。

验证：mvn -pl tiny-access-control -Dtest=PolicyDecisionPointTest,PbacExecutionServiceTest test，22项通过（0失败/错误/跳过）。覆盖缺来源、有来源缺策略、拒绝不执行业务操作及审计行为；git diff --check通过。诊断改动尚未完成重启后的真实审计验证，不宣称已部署。

本轮约束下的验收边界：API编辑入口、统一保存回读与真实写入拒绝回滚仍被缺失的发布策略阻断，不能靠删去最终策略校验来完成。当前已验证实际GET拒绝；不得将其表述为写事务回滚验收。未新增测试资源或修改账号，正式授权及策略版本13保持不变。后续若要成功路径，需要单独明确既有来源对应的策略治理方案；本轮按“不继续补授权”要求未执行。


### 2026-10-27 角色来源与发布策略收敛：第一阶段拒绝闭环（整体未完成）

三名 worker 交叉检查确认：历史 human-finite-source 允许规则复制了当时的来源条件和主体集合，而角色条件保存只更新来源。PDP、SQL 查询及委派范围仍分别要求来源和发布 ALLOW 的交集；本阶段没有删除这些检查，也没有将原生角色来源自动转换为无条件 ALLOW。仅按历史策略名称批量删除会丢失独立对象限制、主体限制或义务，禁止这样迁移。

本阶段实现：JdbcGrantConditionCommands 在已通过治理权限检查后、写入之前，在同一锁定发布版本的事务中检查动作/资源类型/作用域是否具有 ALLOW 覆盖；单条、批量以及展示授权组合共用检查，撤销路径不增加这一限制。缺覆盖返回 PUBLISHED_ALLOW_COVERAGE_REQUIRED，不写入条件及成功回执。覆盖只证明存在候选规则，不保证条件匹配、对象允许或 DENY 不命中。角色页面保存失败显示持久错误，保留选择与条件，提交中禁止重复点击；成功文案明确仍受对象条件和当前策略约束。

自动验证：后端 GrantConditionPolicyCoverageTest、GrantConditionVerificationBindingTest、RoleNavigationCompositionTest、RoleNavigationGrantsTest 共18项通过。前端请求拦截、角色 API 和授权草稿组件3文件66项通过，vue-tsc通过。Mock事务测试不替代真实数据库回滚证明。IDEA原 dev DEBUG于12:47:00成功启动并加载后端改动。

真实验收首先发现全局403拦截仍跳到异常页，草稿留存失败（traceId=73ce12d801251745cb41893bf67f8027）。随后修复严格限定的PUT /sys/roles/{id}/permission-grants局部403处理：仍reject错误，不重放；其他路径及401强失效不变。热更新后重新验收通过：角色1040已有20721条件仅调整JSON空白，权限及范围语义不变，点击保存后仍停留/system/role，显示未保存及版本13缺access:api-endpoint:view覆盖，条件草稿完整保留，可手动重试。已关闭未提交抽屉，未留下测试资源。截图：docs/acceptance/grant-policy-convergence-20261027/coverage-denied-draft-preserved.png。

两次真实拒绝后只读核对tiny_web：来源52150/52151条件均仍为constant true、revision=0，单条回执20、批量回执16，pbac_policy_head.epoch=13，与测试前一致。本项证明角色命令拒绝无提交，不等同于API资源编辑事务回滚。未新增权限、发布策略、账号变更或测试资源。

未完成项：统一有效授权模型及历史规则迁移尚未实现；API编辑入口、统一保存回读及真实API写拒绝回滚仍未通过。下一阶段应统一PDP、SQL、委派和投影的来源/策略解释，保留所有适用条件的UNKNOWN拒绝及匹配义务并集；再按不可变来源证明逐条迁移历史重复允许表达。等价执行收敛不会令当前缺ALLOW的两项读取权自动生效，必须在统一授权生效流程中明确处理其治理状态，不能再次补角色权限或绕过策略。


### 2026-10-27 统一来源生效与历史策略迁移（运行结果见后续补充）

本次已超出上一阶段仅拒绝保存：角色来源以独立生效证明表达正向授权，当前证明绑定来源世代、条件修订/摘要和精确目标，并核对不可变回执。新授予在既有角色/逐权限/条件治理校验后同事务激活；现有来源修改继承历史限制，不默认清空。PDP、SQL、导航投影、委派范围及各模块候选检查统一消费证明。工作负载和账号自服务是独立协议，保留其必要策略；当前DENY、平台约束、UNKNOWN和义务继续执行。

历史清单证据支持479迁移计划：933条原来源不改，868条来源生成生效证明，65条缺覆盖旧来源保持未激活；52150/52151使用已有正式命令回执，不再补角色。491条已证明的角色ALLOW从当前包退役至历史，版本13原文保留，新版本14保留105条独立规则；每来源完整旧ALLOW联合条件/义务留于证明。迁移强绑定真实tiny_web、服务器UUID、版本13全文摘要、来源清单摘要及正式命令回执。480补充租户策略初始化回执，防空DENY片段重复初始化。

自动验证：70项定向测试通过；新增3888组合迁移前后outcome/reason/obligations/grantIds差分、18组合无来源/过期来源拒绝通过；15组合MySQL只读派生表SQL/PDP一致性通过。全模块编译与规则生成/校验通过。迁移测试曾因构造携带义务的DENY夹具失败，已改为合法DENY并保留ALLOW义务断言后重跑通过，不改运行校验。

迁移前只读基线：head13，role_permission933、condition933、单项命令回执20、批量回执16、user16、api_endpoint1580。IDEA自动重启两次未成功，原进程33319仍在运行；随后工具返回无可用窗口，已请求重启原dev DEBUG。此时未执行迁移，不把候选数量当作真实结果。API编辑、保存回读及拒绝回滚仍须继续实际验收，无新增授权绑定或账号修改。

### 2026-10-27 真实迁移及 API 闭环验收补充

实际 dev DEBUG 的 SpringLiquibase 已执行479/480全部6个changeset。head14；933条原来源中868条建立证明及不可变回执（含2条已有正式授予来源），65条无覆盖旧来源保持未激活。独立worker只读交叉检查：证明与回执差异0，摘要、条件修订、绑定/条件世代漂移0，6个不可变触发器存在。历史13保留596条规则，14保留105条；未误生成租户初始化回执。

版本14摘要：658ae1e87510eba6bba1ccaa81b74b5c06649dde735e3281ff583ccb3d136470。
迁移回执SHA256：a15f720da52e0b9c6b689ec890bee488443bc76e6151b4e91b14b704ea5c14d5。
版本13原文摘要保持1a9c16d836f1fffe36438e732621e63454900307365a9e4689b9ca83942a894e。

Chrome以platform_admin访问API页签，21295恢复编辑和访问权限详情；GET详情/requirements均200。没有新增角色绑定、展示授权或修改账号。

实际保存：暂改显示名称为“读取后端接口详情（验收回读）”，PUT204，trace e43eede025e2f6ae3f9737f420e879a2。随后唯一权限行分组0→1（权限20721/不取反不变，逻辑等价），统一保存PUT204，trace b912ed931b47880d7aacb060aed12af4；revision0→1。重新打开表单读回名称及分组1；详情GET200 trace b7fe1603f97826f62e8e2f8c59090735，requirements GET200 trace 61691030b1022b058782d33cfbb006fc。

真实拒绝：资源标识草稿改为已存在的permission-management-list-get，同时将分组改为2。PUT返回409，trace dc322950e225da71b858ed392cc50084；重名错误留在原表单，完整草稿保留，无自动重放。数据库标识仍pbac-api-endpoint-10、分组仍1、revision仍1，整笔拒绝没有部分提交。本项是冲突拒绝验证，不冒称权限DENY写场景。

恢复：手动保存原名称“读取后端接口详情”、原标识及分组0，PUT204，trace 8b919bb9cea70c1b3f26ad019cf78f1c。页面只读详情回读20721/group0/negated=false；数据库uri=/sys/api-endpoints/{id}、GET、enabled1均未变，revision正常递增为2，不回拨审计修订。没有创建测试资源。role_permission933、condition933、user16、api_endpoint1580与基线一致，保留必要审计和正式迁移。

截图：docs/acceptance/grant-policy-convergence-20261027/api-conflict-draft-preserved.png；docs/acceptance/grant-policy-convergence-20261027/api-requirements-restored.png。

本节更新此前等待启动/缺ALLOW阻塞的当前状态；历史诊断保留。不得将本次API定向验收外推为所有业务场景均已验收。

### 2026-10-27 剩余65条未激活来源逐项审查

三个worker分别从迁移证据、业务/载体引用和转换谱系进行交叉核查；主agent复核两份65项清单集合完全一致、引用JSON有效，并在实际tiny_web复查状态。65条不是停用角色/停用权限：角色及权限均enabled；未生效的直接原因是历史13没有同作用域/动作ALLOW，也没有479可接受的新正式授予回执。首发USER映射缺失不表示没有其他转换历史。

分组：24条PLATFORM工作流发起来源（8动作、5角色），41条TENANT:7的角色1397来源（编号、调度、人员组织）。全部49个独立动作仍能解析到OperationRegistry，全部65条绑定对应权限仍有启用载体requirements引用。平台workflow:start不是策略发布提案/审批的别名；同码平台和租户动作也不能跨作用域互换。角色1397无当前分配/租户基线回执，仍不能据此或bench命名认定可删除。

处置：确认可清理0条，保留未激活65条，激活0条、删除0条、替代授予0条。没有为凑清理数量删除有效动作、转换谱系或历史条件。若后续需要业务启用或租户生命周期清理，须另行建立对应治理证据；本轮不执行这些变更。

证据目录：docs/acceptance/grant-policy-convergence-20261027/。inactive-source-migration-review.md含逐项来源/权限/条件/迁移原因；inactive-source-reference-review.md含逐项载体计数和注册资源类型；inactive-source-carrier-references.json/tsv含具体载体ID、URI/路由、访问要求分组与查询SQL；inactive-registry.tsv含49项实际注册目录解析结果。转换谱系交叉结果另见inactive-source-lineage-review.md。

只读终态：head14、role_permission933、source_authorization868、未激活65、user16。没有执行授权写接口、数据库DML、账号修改或配置变更。该项是逐项审查验收，不冒充49个业务动作的实际执行成功验收。

### 2026-10-27 65条来源历史排除原因闭环与候选完整性修复

本轮三worker分别追溯原审核/转换谱系、历史主体链、479迁移及首发候选代码。最初只检查旧/tmp路径后误判原审核材料缺失；随后在deploy/standard_cluster/.local/pbac持久目录找到原semantic review、aggregation、首发source快照和human-component。审核摘要及source/fence/workload三项摘要与真实首发不可变回执一致，原文件未改写。

最终分类：41条TENANT:7来源获FINITE_NATIVE_EFFECTS语义审核，但当时41个actors集合均为空，角色1397无分配或继承、租户7无成员资格，因此首发未授予任何用户执行权；24条PLATFORM工作流原来源明确PRESERVE_PHASE_ONLY，仅保留流程阶段条件、不生成执行ALLOW。2820混入原584的FINITE分支，但共享union含PHASE_ONLY仍按原规则整组排除。故不能认定这65条是479漏迁，也不能笼统说它们从未有过授权记录；准确状态为“转换保留的来源，未被首次有限主体执行策略纳入”。

479遍历全部933来源，并未因assignment遗漏；它保持epoch13允许集合。直接给65条生成空限制证明会增加执行范围，未执行。8条1040工作流条件还有后续修改，不能回写初始条件。未重新补授权、未激活、未删除来源、未改账号。

确认并修复的流程缺陷是候选生成静默跳过后缺少完整排除证据。build_human_first_policy_candidate.py现在为每个aggregation条目和转换目标生成明确处理结果；未匹配来源阻止候选输出，错误清单另存受限sidecar。完整清单保留原审核、聚合和来源证据及摘要；合并阶段必须重算结论、比对实际capture，拒绝重复审核、未知disposition、跨scope匹配、重签伪造证据或候选不一致。merge_first_policy_components.py保留HUMAN覆盖证据，不再在合并产物中丢弃。原ALLOW逻辑、运行PDP、历史迁移及不可变intent schema不变；这是候选/合并工具的完整性修复，不宣称改动了运行授权或历史回执。

验证：python3 -m unittest test_human_first_policy_coverage test_merge_first_policy_components test_first_policy_source_rebinding test_first_policy_publication，共36项通过。实际持久历史快照离线重放：663个转换目标全部解释，405 included、250 noActors、7 semanticExcluded、1 mixedExcluded；生成405条候选策略和capability与历史产物完全一致。完整663条统计包含本次65条，不能混作65条分类数量。重放仅用历史action/resource投影，不冒称当前HTTP执行验收。

可复跑命令：python3 scripts/platform/pbac/verify_first_policy_historical_coverage.py --evidence-root deploy/standard_cluster/.local/pbac。脱敏结果：docs/acceptance/grant-policy-convergence-20261027/first-publication-coverage-replay.json。逐项原因与原证据摘要见first-publication-source-trace.md和inactive-source-migration-review.md。

终态只读核验：head14、绑定933、证明868、未激活65、账号16均不变。本次仅工具/记录变更，无DDL或后端运行代码变化，不需要重启或再次执行479。

### 2026-10-28 正式角色分配的生效范围闭环

多个worker核查并修复用户分配、角色成员、平台直分配及角色审批四链：新增关系前同事务核验接收人资格、继承闭包及来源证明；全不可用新增拒绝，部分受限返回绑定当前证据的范围报告，确认后由用户手动再次提交；审批执行重新计算，撤销路径保持。缺证明、未注册、非法来源、历史主体排除与对象条件限制分开显示，不自动激活旧来源。

后端66项、前端95项及类型检查通过；真实tiny_web只读效果检查通过。现有IDEA dev DEBUG已重启，最终PID44769，于20:57:47启动，Liquibase无新changeset。实际页面候选目录故障已修复，预检409（199eb83cede83044c14feab6ac3aaadb）→确认不重放→手动重新核验204（76a3ee75f26bb104c1495d3cb83a7c79）通过，目标/角色草稿保留，未提交申请，随后取消草稿。

终态head14、来源证明868、原绑定933、未激活65、角色分配43、角色申请10、账号16均不变。完整实现、命令、测试边界和截图见docs/acceptance/role-assignment-effects-20261028/README.md。没有通过实际新增关系扩权来验收；预检通过不表述为实际角色分配已提交。
