# 统一账号软删除实施与验收（2026-10-21）

状态：实现、真实 SpringLiquibase 启动、专用账号 Session 软删除闭环及临时来源永久撤销已验证。撤销后的在线控制面只读拒绝复验已通过；实际 Bearer 拒绝未执行，不能外推为全部认证方式验收。

## 问题与边界

原 `POST /platform/users/batch-delete` 移除平台资格，保留统一账号及其他作用域。它不能完成统一账号 CRUD 的删除语义。用户明确选择软删除，管理员与审批人账号不作为测试目标。

新增 `POST /platform/identities/{userId}/deletion`，输入仅包含命令 UUID 和从统一身份详情读取的字符串修订号。使用独立 `platform:identity:delete` 和 `platform:identity:read` 当前策略、平台作用域、原始凭据及近期 TOTP，拒绝本人及内置账号。页面要求输入准确用户名确认。

事务内设置 `user.deleted_at`、关闭四个账号安全标志、推进身份修订号和全账号 token 安全版本，保存命令回执及变更审计。相同命令重试仍检查当前授权与结果修订号。账号名和稳定编码继续占用，历史资格、角色关联和审计保留；本命令不删除业务历史、不改管理员/审批人，也不提供恢复或物理清除入口。

数据库触发器禁止内置账号软删除、墓碑清除、已删除账号改名和重新启用。常规平台/租户列表过滤墓碑；统一身份编辑、密码重置、资料操作及创建命令回放拒绝已删除对象。账号四个安全标志与全局 token 安全状态负责全作用域登录和存量凭据拒绝。

## 交付与验证

- 迁移：`459-unified-account-soft-delete.yaml`。新增墓碑、保护触发器、删除权限/API/按钮及依赖闭包；不自动授予角色或发布策略。
- 原平台资格移除功能保留独立语义。
- 首轮 Maven 编译成功；后端定向测试 17 项通过（删除内部调用与目标保护、HTTP 接线及现有身份控制器）。增补资料/创建回放过滤后，定向测试再次全部通过。
- 删除组件 4 项测试通过：精确确认、内置保护、上下文漂移、本人保护。
- 前端类型检查及规则构建/一致性校验通过。

## 真实启动核验（授权前基线）

用户重启 IDEA DEBUG 后只读核验实际 `tiny_web`：

- `databasechangelog`：`459-unified-account-soft-delete`，`EXECUTED`，2026-10-21 23:22:29。
- `user.deleted_at` 为 `datetime(6)`；`user_soft_delete_guard` 已存在。
- API 载体 22005：POST `/platform/identities/{userId}/deletion`，启用，独立删除 requirement 正确。
- 按钮 5810：`identity-delete`，启用；同组要求身份读取和删除两项权限，依赖身份 GET 与删除 POST 两个 API。
- 新权限角色绑定数为 0，迁移没有自动授予删除权限。
- `account-delete-admin` 已由本人登录，GET `/sys/users/current` 返回 200，实际主体 `platform_admin` / 1481 / PLATFORM；页面“删除统一账号”按钮数为 0。未执行实际账号删除。

## 授权范围与验收限制

用户明确同意由1481提案、3289独立审批的一次最多30分钟窗口，准备完成后计时，仅新增专用账号3295删除策略及必要导航。旧来源未复活。已验证实际页面删除、保存回执、列表过滤、密码重新登录拒绝及旧Cookie拒绝；实际Bearer、删除后的编辑/重置/恢复逐入口真实请求未执行，不将自动化保护测试替代这些真实链路证据。

## 真实业务验收（2026-10-21 23:49 上海时间）

- 专用账号：3295，`identity_accept_user_delete_1021_2a5499`；创建回执 `1fed252c-d2e9-45ed-9e17-0ff43f9f580a`。管理员1481和审批人3289的资料、密码均未修改。
- 正常业务角色4172限定主体1481、目标3295；授权申请9由3289独立批准。正式策略11→12仅追加 `account-soft-delete-1481-target-3295`，原策略及约束不变。
- 提案 `552a98b8-7d1d-43b7-a661-9ea0a456f59b`；摘要 `2a6ace4b505cd5ded39a19b01bb81223011b5c195e85be0f8e44f34c51793c65`；1481提交201，3289独立批准204。
- 测试账号真实密码登录成功，`/sys/users/current`返回200及主体3295；保留该浏览器旧Cookie后执行删除。
- 页面读取目标、输入完整账号名、确认删除，POST `/platform/identities/3295/deletion` 返回200、deleted=true、revision=2、四个账号状态标志false。删除命令回执 `047d4b85-0698-4e5f-b61e-46f02a3a1aa1`；数据库墓碑存在，修订号1→2。
- 删除后搜索列表行数0；旧Cookie请求返回401、`token_revoked`；原有效密码重新登录302到`/login?redirect=%2F&error=true`，登录失败。未签发实际Bearer，本次不宣称完成Bearer真实链路验收。
- 测试角色撤销申请10由3289独立批准，状态APPLIED（23:48:23）；角色分配查询无残留，角色4172停用204。物理删除因历史引用被400拒绝，遵循服务端要求保留停用角色和审批审计。
- 临时治理来源：4177/4244（1481）、4178/4245（3289）；provision回执 `be48c30d-3e5c-4eb8-982a-3731202244cd`；窗口截止2026-10-22 00:12:21上海时间。两次完整事务回滚验证通过。已于2026-10-21 23:51:09上海时间提前永久撤销，未等待自然到期。
- 截图：`output/playwright/account-delete-confirm-3295.png`、`output/playwright/account-delete-list-empty-3295.png`、`output/playwright/account-delete-login-denied-3295.png`。密码输入在截图前已清空。

## 永久撤销与最终残留核验

用户停止IDEA DEBUG后，冻结工具完成停写排空及摘要校验，在同一事务内撤销来源并保存不可变回执：

- 角色4177禁用，分配4244为REVOKED；回执 `fb1a13ad-823a-316e-a7a6-73b9ebe3055d`。
- 角色4178禁用，分配4245为REVOKED；回执 `ab510274-4c4c-308a-acb5-9d4a9706eced`。
- 两条回执时间为UTC 2026-10-21 15:51:09（上海23:51:09），原provision `be48c30d-3e5c-4eb8-982a-3731202244cd` 永久关闭。
- 角色4172禁用且分配数0；保留历史审批关联。账号3295仅保留软删除墓碑和必要历史、安全材料及审计，未物理清除历史。
- 本次生成的测试明文密码文件、含密码脚本和日志已删除。策略12保留正式发布记录及单目标策略；对应业务来源已撤销，不构成持续删除授权。
- 后端已由用户恢复；撤销后的在线控制面只读拒绝复验见下节。

## 恢复后撤权复验（2026-10-22，上海时间）

用户恢复IDEA DEBUG和前端后，在两个独立Chromium窗口重新完成本人登录。未重新授权，未修改账号，未提交新策略或审批命令。

- `account-delete-admin`：`/sys/users/current`返回200，实际主体1481 / platform_admin。
- `account-delete-reviewer`：同接口返回200，实际主体3289 / platform_governance_reviewer。
- 两个主体分别GET `/platform/policies`、`/platform/policies/proposals`、`/platform/policies/proposals/552a98b8-7d1d-43b7-a661-9ea0a456f59b`，均返回403；提案接口明确提示当前身份、授权或提案状态不允许操作。
- 两个浏览器访问策略发布页面均跳转 `/exception/403?from=/platform/policies`，提示服务端菜单未开放该页面。拒绝后再次读取当前用户仍为200及各自正确主体，排除了未登录401造成的假拒绝。
- 数据库再次核验：4177/4244、4178/4245仍为角色禁用、分配REVOKED；两份永久撤销回执仍存在。结合当前已认证会话的页面/API拒绝，确认本次临时治理来源撤销持续生效。
- 截图：`output/playwright/account-delete-admin-revoked-20261022.png`、`output/playwright/account-delete-reviewer-revoked-20261022.png`。
- 本轮只执行读取及页面导航，未调用提案提交/批准写接口；不能将只读403记录描述为写接口负向执行证据。实际Bearer链路仍未验证。

## 撤权后提交与批准写接口拒绝验证（2026-10-22，上海时间）

用户明确授权执行两次负向写请求。请求前通过`/sys/users/current`分别核验管理员1481和审批人3289，均为200；请求携带各自当前会话的正常CSRF令牌。未重新授权，未修改账号。

- 管理员POST `/platform/policies/proposals`：`expectedEpoch=12`，文档为原12版策略及约束不变、仅候选epoch=13，格式有效；返回403 Forbidden。requestId：`75e2d1730f4a4438ab3b278513b55b76`。
- 审批人POST `/platform/policies/proposals/552a98b8-7d1d-43b7-a661-9ea0a456f59b/approve`：携带该原提案正确`reviewedDigest=2a6ace4b505cd5ded39a19b01bb81223011b5c195e85be0f8e44f34c51793c65`；返回403 Forbidden。requestId：`305b3a73bae24a0bbdf1e7cb69379d48`。
- 审批使用已有APPLIED提案，当前实现先执行受权详情读取；本证据证明该批准写入口在当前撤权状态下拒绝，未创建新的PENDING提案来单独隔离审批状态条件。
- 两次请求前后：`pbac_policy_proposal`均为3条，按ID排序的ID/状态/摘要集合SHA-256均为`3ac8fbbf1935cb443723c8be9d46d0dc60c29a6abb8a197ab8125e61a578aa6a`；没有新增提案或提案状态变化。
- `pbac_policy_release`均为12条、最高epoch=12，全部版本/摘要集合一致；`pbac_policy_head`始终指向12。没有新增发布版本。
- 前后基线文件逐字节cmp通过：`.local/pbac/account-soft-delete/write-denial-before.txt`、`write-denial-after.txt`；请求证据：同目录`admin-write-denial.log`、`reviewer-write-denial.log`。这些为本机验收证据，不含密码、TOTP或CSRF令牌值。

撤权后的页面、读取接口及上述两项写入口均已取得实际403证据；实际Bearer认证链路仍不在本次验证范围内。

## 后续正式常态治理授权说明

2026-10-22用户另行明确批准日常治理岗位独立授权，旧临时来源仍永久关闭。正式来源4181/4182及实际双人流程详见`TINY_PLATFORM_STANDING_POLICY_GOVERNANCE_20261022.md`。该后续验收仅递增版本、内容不变地发布13版；本文件此前“版本仍12”及403结论均对应正式常态授权建立之前的历史时点，不代表当前正式岗位仍应被拒绝。
