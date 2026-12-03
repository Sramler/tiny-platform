# 历史近期TOTP要求收敛与管理员普通账号治理验收

2026-10-31，上海时间。用户明确授权：历史授权中的近期TOTP要求统一收敛到资源安全配置，未配置不生效；保留内置账号、本人保护及对象鉴权；完成管理员停用/删除普通账号、清理测试账号3296。没有要求或执行TOTP绑定。

## 原因

仅移除命令里的固定TOTP门禁并不完整。479迁移将历史ALLOW集合保存在来源生效证明中，14份当前证明还保留 `ENVIRONMENT.totpRecency=RECENT`，5份原生条件也保留同类要求。它们仍参与最终PDP及认证事实截止时间计算，因此即使资源安全配置关闭，账号停用等操作仍会被拒绝。

当前发布版本14的业务策略及平台约束中没有该要求。具体残留不在资源安全配置，而在来源条件/证明；不能通过重复补授权、绑定因子或在运行时忽略条件解决。

## 修复及正式迁移

- 482前向迁移绑定真实 `tiny_web`、服务器UUID、版本14及摘要、14个来源的原证明/条件摘要、来源世代与修订号。只移除已审查的正向RECENT合取；主体、对象、作用域、独立审批、业务状态及义务保留。含TOTP的歧义Any/Not/其他比较、DENY和平台约束不自动改写。
- 14份证明追加新不可变回执，5份原生条件按CAS更新，历史证明/发布记录保留。当前证明数870、缺少证明的来源65，迁移前后相同；没有激活旧来源，没有添加业务动作或拓展主体/对象范围。移除附加认证限制是本次用户明确授权的安全语义变更。
- 原IDEA DEBUG先停止，确认其他 `tiny_web` 连接数0，冻结迁移资源摘要后恢复。SpringLiquibase执行482三个changeset，均 `EXECUTED`。完整DML演练后回滚，复核旧证明/条件、回执与发布数量、策略头恢复，再在同一受控事务正式执行。DDL是正式结构迁移，不将MySQL DDL宣称为已随演练回滚。
- 策略版本14→15作为授权版本失效信号，业务策略数组和平台约束与版本14完全一致。不是重新发布放行策略来重复授权。
- 新角色来源、策略提案/审批及租户基线模板拒绝内嵌 `totpRecency`，指向资源安全配置；来源条件编辑器不再暴露该属性。独立审批条件生成不再硬编码TOTP。读取历史回执的codec保持可读，不改写历史。
- 二次验证仍由现有scope/action资源配置及通用挑战/回执执行；缺少/关闭配置不追加验证。没有自动开启PASSWORD、TOTP或预设5分钟。登录MFA、原始凭据、换密旧密码、因子变更真实验证码等协议未修改。

证据：`reviewed-manifest.json`、`baseline-inventory.json`、`pre-start-drain.tsv`、`frozen-migration-sha256.json`、`migration-readback.tsv`、`final-invariants.tsv`、`actual-startup.json`。

## 管理员正式权限与展示

前一阶段通过正式 `PUT /sys/roles/1040/permission-grants` 原子保存：

- `platform:identity:update`：绑定52094，原生条件revision1；迁移后新证明 `grant:3ac3de84-7ddd-3204-a648-f4031960d7b3`。
- `platform:identity:delete`：新增绑定52156，revision0；正式证明 `grant:5bf71d36-b9a0-3d0c-85ae-d5f0e53920a0`，本次未重授。

两项条件均限定SUBJECT.id=1481、PLATFORM、非本人、非内置账号；没有给共享角色1040的其他持有人自动新增业务能力。锁定账号的builtin/owner事实进入最终对象裁决；测试确认普通他人允许、内置或本人拒绝。保留全账号强制失效及软删除硬保护。

发现删除展示节点 `UI_ACTION:5810` 尚未选择，父链已选择。通过正式导航接口仅增加此节点，revision23→24，保存200，traceId `143f3fce49acb62ea8eaad74dae75751`。独立回读selected=true，实际 `/sys/navigation/ui-actions` 同时返回identity-edit、identity-delete；页面显示删除入口，管理员本人行没有删除按钮。未额外增加业务权限或修改账号绑定。

证据：相邻 `platform-account-administration-20261031/` 内的原始授权命令/响应，以及本目录 `navigation-command.json`、`navigation-response.txt`、`final-http-readback.txt`、`page-check.txt`、`platform-users-after.png`。

## 实际停用、删除及清理

真实原IDEA dev DEBUG PID6096、dev，策略版本15；原npm dev前端及真实tiny_web。实际登录主体1481，管理员TOTP材料 `activated=false`，没有绑定或验证TOTP。资源配置没有变化：停用动作仍关闭、空方式、0秒、revision2；删除动作没有配置。

1. `GET /platform/identities/3296`：200，确认专用账号 `rbac3_dryrun_user_rv` / `RV20261030ABCFED`、非内置、未删除、revision1。
2. 正式 `PUT /platform/identities/3296` 仅将enabled改为false：200，revision2，traceId `a6e1d455cefa1dc077b6fb4e0fa6dfcd`。独立GET回读200、enabled=false、revision2。没有428/TOTP提示。
3. 正式 `POST /platform/identities/3296/deletion`：200，revision3、deleted=true，所有启用/有效标记false；traceId `3a21d53bd639842e74f0b18b9c458d48`。独立GET仍200并显示deleted=true、revision3。
4. 数据库回读3296 `enabled=0 / deleted_at非空 / identity_revision=3`；全账号强失效GLOBAL token_version=3，cutoff更新。成员3715保持LEFT，测试角色4184/4185、相关有效分配及来源均0。必要历史身份、账号名、成员关系、凭据和审计按软删除契约保留，不冒称物理删除。
5. 管理员1481与审批人3289仍enabled=1、deleted_at=NULL、identity_revision=1，未修改其账号或认证因子。普通账号管理正式授权保留。

本次实际写入验收走真实认证浏览器会话调用正式业务HTTP接口，不把它称为3296的页面按钮点击验收：3296此前已退出唯一租户且无平台资格，平台资格列表不是全局身份目录。截图证明管理员现有平台用户页面/入口可用；3296的清理结果以独立HTTP及数据库回读为准。3296旧会话在2026-10-30已失效且夹具已清理，本次未伪造旧会话，强失效以实际持久状态与回归验证记录。

命令与回执：`disable-command.json` / `disable-response.txt`、`disabled-readback.txt`、`delete-command.json` / `delete-response.txt`、`final-http-readback.txt`、`final-account-cleanup.tsv`。操作人1481、目标3296、结果修订分别2/3均有 `pbac_identity_command_receipt` 记录。

## 测试与边界

11类63项定向Maven测试通过，失败/错误/跳过均0，79模块BUILD SUCCESS。包括迁移精确变换/歧义拒绝、独立审批和撤销、发布入口防回流、模板防回流、账号目标事实及普通/内置/本人PDP、配置未启用、配置启用后缺证明拒绝、方式/修订/期限/原始身份不匹配及配置存储、真实Controller契约。`tests.json`；日志 `/tmp/legacy-totp-convergence-final-tests.log`。

规则源及AGENTS同步，生成规则通过正式build/validate，无手改生成物。日志 `/tmp/legacy-totp-rules-build.log`、`/tmp/legacy-totp-rules-validate.log`。`final-source-sha256.json`绑定最终源码。

本次没有临时启用或关闭资源安全配置，因此无需“恢复测试配置”；最终配置与基线一致。没有通过配置关闭原始凭据、对象鉴权、内置/本人保护或登录MFA。没有对管理员、审批人发出破坏性负向写请求；其拒绝边界由真实来源条件及PDP回归核对，避免为了测试而冒险修改受保护账号。
