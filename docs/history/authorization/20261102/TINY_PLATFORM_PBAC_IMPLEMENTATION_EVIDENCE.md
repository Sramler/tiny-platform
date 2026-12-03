> 历史归档（2026-11-02）：正文保留归档前记录，只有相对链接按位置修正。不是当前实现、待办或可直接执行的运维指令；按需读取。当前入口：[授权文档地图](../../../TINY_PLATFORM_AUTHORIZATION_DOC_MAP.md)。

# PBAC 首批领域内核实施证据

> 状态：部分实施证据，不是 PBAC 发布验收；日期：2026-09-20；分支：sb4。
> 上位目标：[PBAC](../../../TINY_PLATFORM_PBAC_TARGET_DESIGN.md)；状态唯一入口：[任务清单](./TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md)。

## 2026-10-11 本地平台高权角色申请最小闭环

### 2026-10-12 platform_admin 本人 TOTP realm 范围修复

离线限定修复 `scripts/platform/bootstrap/PlatformTotpRealmRepair.java`：明确本机 tiny_web/server UUID、主体 1481、已有角色 4080、四个现存来源 51735–51738 及原始精确条件；绑定运行时依赖摘要、主体资格、策略头摘要与 0600 计划，IDEA 停止及数据库连接排空后执行。只在本人/PLATFORM/ownedBySubject 条件内增加 PLATFORM 凭据 realm，与 GLOBAL 现有 realm 并列；非管理员通配、非用户权限提升，其他主体与租户不可匹配。原始四个来源及四条 ALLOW 策略一起更新，来源 revision 0→1，策略 epoch 2→3，结果摘要 `8e4856429f0dea788ff8db80e58583181031b2e7a19cf72609ad13488093958b`；保留其余策略与平台约束，追加技术审计并绑定操作人/票据/计划摘要。

先执行 verify-rollback，确认四个来源 revision 全部恢复 0、策略头仍 2、技术审计 0 条，再正式提交；提交核验四行 revision 1、策略头 3、审计 1 条。此证据仅证明限定来源/策略修复已落库，真实验证码激活及新认证仍待本人完成，不宣称 TOTP 全链通过。此调整不是 PBAC 必须 GLOBAL→PLATFORM，而是补齐当前原生绑定实现创建当前 scope 凭据的授权范围。

### 2026-10-12 OPTIONAL 推荐绑定与暂不设置

迁移前 HEAD 的 CustomLoginSuccessHandler 有 OPTIONAL 推荐绑定分支，当前启动器仅处理 REQUIRED/已激活挑战，遗漏推荐分支。本轮恢复 `totp_bind_recommended`、绑定页“暂不设置，继续访问”与安全的原目标回跳。点击时重读服务端安全状态，仅显式 OPTIONAL、未激活且不要求验证可用；NONE 不推荐，REQUIRED 与已激活待验证不能跳过。不制造认证因子、不放宽业务 PEP。

本次暂不设置仅记录当前标签页内主体/作用域/授权版本的提醒选择，登录提交及授权重置清除；不恢复以 MFA_REMIND 凭据保存偏好的旧写链，也不声称已恢复历史跨会话偏好。IDEA DEBUG 71036 + npm dev 真实 platform_admin 暂不设置后进入 `/profile/setting`，刷新仍停留该页。4 个测试文件共 37 项通过，类型检查通过。TOTP 激活来源/策略仅 GLOBAL 与实际 PLATFORM 的范围缺口仍独立存在，本节不代表激活成功。

### 2026-10-12 TOTP 可读账号标签

设置 URI 从内部作用域/用户 ID 改为数据库当前用户名及平台/租户编码标签；UTF-8 百分号编码防止账号特殊字符改变 URI 结构，issuer 保持 TinyPlatform，显式 SHA1/6 位/30 秒。平台页面增加账号标识及 iPhone 密码 App 关联说明。后端标签 2 项、绑定页 12 项、类型检查通过。IDEA DEBUG 71036 + npm dev 真实平台 setup 返回 200，解码标签为 `/TinyPlatform:platform_admin（平台）`，issuer 正确，iPhone 说明可见；只输出标签与非秘密参数，未保存密钥或二维码。未验证 iPhone 实机的条目匹配/自动填充，不声称扫码会自动创建网站账号。

### 2026-10-12 待激活 TOTP 页面恢复

用户两次请求 409（10:36:41、10:36:49）：已有 PENDING 注册，刷新页面丢失内存二维码后新 setup UUID 被拒绝。修复为同主体同作用域、近期密码、当前来源/策略、精确注册修订及当前目标凭据世代验证后的显式继续绑定；保存独立命令回执及审计，沿用原二维码、原到期时间，不延长窗口或生成第二密钥。前端按 PENDING 展示继续绑定，409 给出状态刷新提示。

全模块 compile、12 项绑定页测试、type-check 通过。IDEA DEBUG PID 69717 + npm dev 真实 platform_admin 登录后，继续绑定实际返回 200，二维码可见；刷新后再继续绑定同样返回 200。原注册 `214319e1-07f0-4c8f-82da-ffd92442d9d3` 修订仍为 1，原有效期 10:44:46.389386 保持不变。未读取/保存密钥或截图、未代填验证码或激活。

### 2026-10-12 TOTP 设置的近期密码挑战

生成二维码已有 setup 来源；控制面要求最近 5 分钟原始密码验证，过期此前使用普通拒绝导致全页 403。新增 typed `RecentPasswordRequired`，TOTP Controller 返回 no-store 428 / RECENT_PASSWORD_REQUIRED，绑定页保留上下文并提示重新登录，不放宽时限、不增加权限。全模块 compile、11 项绑定页测试和 type-check 通过。IDEA DEBUG PID 68559 与 npm dev 下重新真实登录 platform_admin 后，实际 POST `/self/identity/totp/enrollments` 返回 200，停留绑定页；待激活二维码仅留浏览器内，未读取/保存 URI、密钥或截图，未代填验证码或激活。过期挑战分支由定向测试验证，重启使旧会话失效，未将其冒称本轮真实过期请求复验。

### 2026-10-12 设置页 JSON 可空字段契约修复

死锁修复后仍出现加载失败，浏览器证据为 `Identity authorization context changed` 与 `Invalid absent enrollment`，对应接口实际均 200。运行序列化省略 null：PLATFORM 的 tenantId、ABSENT TOTP enrollment 的可空 ID/时间缺席。前端 `nativeIdentity.ts` 对契约允许的缺席可空字段进行 null 归一化，仍严格拒绝租户上下文缺失、主体/权限版本漂移及不一致的凭据世代/注册状态。

原 IDEA DEBUG 66143 与 npm dev 5173 下真实 platform_admin 设置页复验：稳定停留 `/profile/setting`，用户名已加载，加载失败提示数量 0，采集期间浏览器 error 数量 0。`native-identity.test.ts` 与 `Setting.test.ts` 共 14 项通过，type-check 通过。此次不修改 MFA 状态、身份资料或授权；上一节曾观察到的认证页跳转不作为这次失败的根因。

### 2026-10-12 设置页并发读取死锁修复

真实 trace `11477dff32a7118758a3ff9995c44867` 与 InnoDB 10:19:02 死锁记录一致：资料 GET 持有凭据共享锁后请求资料排他锁，凭据 GET 持有资料共享锁后请求凭据排他锁，形成循环等待。`JdbcNativeIdentityProfiles` 和 `JdbcNativeIdentityPasswords` 将读取路径（含凭据 scope policy）改为同事务 `FOR SHARE`；修改路径仍使用 `FOR UPDATE`，来源围栏、最终策略与审计保持原样。

全模块 compile 通过，IDEA DEBUG 重启 PID 66143，沿用 npm dev 5173。真实 platform_admin 密码登录后打开 `/profile/setting`，10 轮成对并发请求 `/self/identity/profile` 与 `/self/identity/credential`，20 次全部 200；另核验两接口均为 JSON、PLATFORM 上下文，请求期间未跳转 500；随后认证编排转入 `/self/security/totp-bind`，因此不声明设置页完整交互已验收。InnoDB 最新死锁时间仍为修复前 10:19:02。本轮未修改用户资料、密码或角色，未创建数据库；此结果覆盖设置页读取，不外推为所有身份写入并发场景已验收。

### 2026-10-12 平台创建权益一次性初始化已执行

经本轮用户明确授权，在 IDEA 应用停止、tiny_web 连接排空后，通过离线 Java 单动作初始化工具为主体 1481、既有角色 1050 建立 `platform:user:create` 来源条件及专用 ALLOW 策略。所有其他策略和平台约束保持原样；没有授予其他角色持有人，也没有伪造 MFA。计划 SHA256 `8649ee000f5d7141816be6a1f04e9bdafacbeaff2106d70568f487e6513f1d36`；运行文件摘要包含于本机 0600 计划 `.local/pbac/platform-create-initialization/plan.json`。

同一事务的来源/策略头/永久回执回滚验证通过；正式提交 epoch 1 → 2，结果摘要 `bc77136d0efa9637e57398a7c25d48cb62d1e06cdb30426a1e59cab1237a8dea`。重复 apply 明确拒绝 `Initialization permanently closed`。不可变回执表 `pbac_platform_create_initialization` 永久关闭该入口；不是独立审批人初始化，也不是普通发布权限。

IDEA DEBUG 后端 PID 50307 + 既有 npm dev 的真实浏览器验证：platform_admin 当前权限包含 `platform:user:create`；新建表单实际提交返回 428 / RECENT_TOTP_REQUIRED，原路由保留并显示二步验证入口。检查测试目标 `pbac_create_user_20261012_0009` 在 user 表为 0 行。安全状态返回 totpBound=true、totpActivated=false，管理员本人尚未激活/完成真实 TOTP，因此创建成功与新账号登录尚未验证，不能报全业务闭环。全模块 compile、28 项前端定向测试及类型检查通过。补认证入口按当前 activated 状态区分激活页与验证页，离开前清除初始密码和确认密码；不会把未激活的用户送入只能验证已有因子的死路。

用户随后明确暂不能完成管理员 TOTP，继续其他部分。补充实际 MVC 契约回归：平台创建返回 201 与当前 PLATFORM 上下文、拒绝夹带 roleIds、近期认证缺失返回 428/RECENT_TOTP_REQUIRED 且无成功版本回执或密码输出。`NativeIdentityControllerTest` 共 12 项通过，零失败、错误和跳过；日志 `.local/pbac/platform-create-initialization/controller-tests.log`。这些测试使用模拟应用端口，仅证明 HTTP 契约，不证明真实创建事务或新账号登录成功。历史 `NativeIdentityCommandsMySqlIT` 会创建临时 `tp_pbac_*` 库，本轮未执行，也未直接改连 dev 库。

### 同日平台新建用户命令（历史阶段记录；来源缺口已由上节初始化补齐）

后续命名修正：运行动作统一为 `platform:user:create`，无 provision 别名。432 前向迁移清理了无来源、无 requirement 引用的停用同名历史目录，再将 431 的新动作更名，保留当前载体引用；存在旧授权、命令回执或发布策略时 HALT，禁止盲目改写。tiny_web 于 23:51:00 执行成功。真实来源绑定仍为 0，补权尚未完成，不能将改名宣称为 403 已修复。

新建表单已改为用户名、显示名、初始密码及确认密码，一次调用 `POST /platform/user-provisions`。独立动作 `platform:user:provision` 在原生身份事务中创建 user、platform_user_profile、user_scope_profile、平台 PASSWORD credential、scope policy 及命令回执；不创建角色绑定，不借用“给已有身份补档案”的权限。命令重放核对主体、作用域、载荷、资料修订、凭据世代及密码匹配；审计随事务提交。实际原子回滚及成功登录仍需真实业务验收，不能只由代码推断通过。

验证：Maven 全模块 compile 通过；前端平台用户 26 项定向测试及 vue-tsc 通过；IDEA DEBUG PID 46061 在 23:38:24 启动成功，SpringLiquibase 431 在 tiny_web 于 23:38:03 执行。现有 npm dev 浏览器能打开新建表单。运行缺口：新动作 role_permission 来源绑定为 0，尚未完成来源及发布策略配置，故未宣称 platform_admin 已成功创建账号；原有近期 TOTP 要求未绕过。

本次用户明确目标为操作人 `platform_admin`（1481）向账号 `totp`（3287）申请 `ROLE_SUPER_ADMIN`（1040）。`totp` 是账号名；不能与 MFA 因子混为一谈。

- 修复用户列表及详情入口：有申请能力但没有直接 delegation 能力时，展示可点击的“申请角色授权”，携带目标用户进入审批页；不调用普通角色直绑接口。
- 审批队列读取拒绝不再关闭独立申请入口；仅精确队列 GET 可在页面内处理 403，仍拒绝 Promise、清空记录。写入、审批及其他端点继续使用原拒绝处理。
- 实际 IDEA DEBUG Java PID 39208（JDWP、IntelliJ captureAgent）及既有 npm/Vite dev 5173 验证：从 `totp` 行点击入口，抵达 `?targetUserId=3287&status=PENDING`。
- 真实浏览器填写并提交申请成功；本地 `tiny_web.platform_role_assignment_request` 新申请 **2**：target 3287、role 1040、GRANT、PENDING、requested_by 1481、reviewed_by NULL。该目标角色的 `role_assignment` 数量 **0**，没有提前生效。申请人页面显示详情及撤销，不显示通过。
- 定向前端测试 75 项通过（请求拦截、审批 API/页面、平台用户页面），`vue-tsc --build` 通过。申请 2 是用户指定的真实申请，保留待审批，不作为临时数据删除。

边界：本证据只闭合高权角色发起申请至待审批。普通角色 delegation 来源/策略、一次性独立审批人初始化及独立审批后生效仍未完成；不能将本记录表述为整体 PBAC 或高权授权生效验收。

## 实施边界

已加入 tiny-access-control 的不可变模型、精确动作/执行点 Registry、纯对象级 PDP 和不可变策略包校验。Grant 保留 source/action/scope/resource predicate/有效期；不使用旧码别名、通配匹配、隐式 SELF 或旧裁决回退。

本批仅验证核心语义，未接入运行时 Spring Bean/HTTP 链，不构成双引擎或在线 Shadow。现有运行时尚未替换，不能认为旧链已删除。以下缺口阻止 PBAC 上线：完整动作与属性 schema、平台强制策略分层、持久化与发布、权威版本/可信事实加载、查询/字段执行器、真实业务 PEP、前后端切换和旧消费者清零。义务当前只校验已注册能力并返回 ID，没有实现字段脱敏器。

纯策略语言当前仅含 Text/Flag、Equal/All/Any/Not/Constant；不是任意表达式解释器，也没有 SQL 编译能力。PDP 要求可信适配器提供事实与当前时间，不能以此证明多节点撤权或业务提交线性化。

## 定向验证

命令：`mvn -pl tiny-access-control -am test -Dtest=PolicyDecisionPointTest,PolicyBundleTest,PermissionRequirementEvaluatorTest -Dsurefire.failIfNoSpecifiedTests=false`。

结果：15 tests，0 failures，0 errors，0 skipped。新增 PDP/Registry 9 项、Bundle 3 项、现有 requirement 回归 3 项。覆盖 S01/S02/S03/S05/S06/S10/S13 的部分纯领域反例；不等于完整 S 场景通过。

测试报告：`tiny-access-control/target/surefire-reports/`（构建工件，重跑可覆盖）。离线首次运行因 Maven 插件缓存来源不匹配失败；联网重跑通过。

## 部署验证

第一次沙箱内外前置检查 MySQL 不可达（exit 2）；确认独立 MySQL 3306 实例运行后重跑，既有 dev-stack 完整通过。随后使用以下命令强制重建本次制品，避免复用旧进程：

`FORCE_START_OAUTH_SERVER=1 FORCE_START_FRONTEND=1 bash scripts/platform/verify-platform-local-dev-stack.sh`

包含本批代码的 boot JAR SHA256：`76c21cd94350d0d7dfff6f2768230258a31be78f3d18bd63c27ecc8dd8669f81`。已校验嵌套 tiny-access-control JAR 的四个新增主类与当前编译字节一致。

最终运行结果：exit 0。Session-only 边界、后端真实启动、平台模板（role=7、menu=39、ui_action=63、api_endpoint=289）、认证定向测试与前端 HTTP 健康检查通过。Tier 2 MockMvc E2E 未启用，真实浏览器业务操作未验收。脚本退出时清理其启动的进程，不是常驻部署。此部署证明制品启动及既有认证链兼容性，不证明 PBAC 接管业务授权；未作生产部署、PBAC 数据转换或集群压测。

## 版本与来源

代码基线 HEAD：`b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`；工作区含既有未提交变更，不能将其称为 HEAD 独立验证。

- `tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/OperationRegistry.java`：SHA256 `91ad4fd6c82d9346843b3edacb64723bf045c044c0a1ea8786414849d7376fb1`。
- `tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyBundle.java`：SHA256 `b6eba8c051bb1ddd19a632d7028c57cb6c6a0dd6a7ca1515b4e38d9d988bf7cb`。
- `tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyDecisionPoint.java`：SHA256 `07fd4d0e2b1af227ce29250b438fe40fd1fae5376619314f40ec4df03908a900`。
- `tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyModel.java`：SHA256 `e3ee28f830b1e2ecaf438bbdd9475ac71ec6f6c8f5f3a46ffeb061ed297aef02`。
- `tiny-access-control/src/test/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyBundleTest.java`：SHA256 `7b608df06f4cea5446214d0bcad0befa297c5eeeeb188815b3cd2345c6d073a6`。
- `tiny-access-control/src/test/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyDecisionPointTest.java`：SHA256 `0740d9a27a35dbfd01e85e0ddb1ab4c415967d3c937fb90359e72fed2e095b18`。

## 第二批：平台禁止约束与应用执行边界

本批修改 `PolicyModel / PolicyDecisionPoint / PolicyBundle`，加入独立 PlatformConstraint（只有禁止效果），平台约束对各租户生效且不能被租户 ALLOW 覆盖；缺少其必要属性仍拒绝。Bundle 发布构造校验动作/资源类型与重复约束 ID。

新增 `tiny-access-control/.../application/pbac/PbacExecutionService.java`：调用方只传执行点和资源 ID，SnapshotSource 从可信运行态解析主体、scope、对象事实、授权和激活版本。服务验证执行点绑定、对象 ID、动作、类型、激活 epoch 精确一致及快照有效期，使用 Clock 而非传入 Request.now；同步前置义务和授权审计必须成功，耗时后再次检查有效期才执行业务回调。审计含主体、作用域、资源、策略版本和裁决。

该执行器只支持同步前置检查型义务，不提供字段脱敏/响应转换/写字段裁剪；这些不得伪装成 precondition 注册。SnapshotSource 当前仅为端口，尚无数据库适配器，也没有将其装配到现有 controller；平台策略的来源权限、发布存储与业务事务必须后续闭合。有效期校验只约束传入快照，不能证明撤权事件已到达或保证提交时强一致；C-STRICT 必须接入权威读和事务排序/围栏。

测试命令：`mvn -pl tiny-access-control -am test -Dtest=PolicyDecisionPointTest,PolicyBundleTest,PbacExecutionServiceTest,PermissionRequirementEvaluatorTest -Dsurefire.failIfNoSpecifiedTests=false`。部署使用与首批相同的强制重建 dev-stack 入口。定向测试最终结果：25 tests、0 failures、0 errors、0 skipped（PDP/Registry 9、Bundle 4、应用执行服务 9、旧 requirement 回归 3）。本批仍不标记完整 PBAC 卡或 S 场景完成。最终强制重建部署 exit 0：Session-only、后端启动、平台模板检查、认证 Tier1 回归及前端 HTTP 健康检查通过；Tier2 和真实浏览器业务 E2E 未启用。最终 boot JAR SHA256 为 `18c71838c0f19ef55b54a29c973f52ef1d451d9992d6968e84e8b8d8eeb7e0d7`，已核对嵌套 PBAC 类与最终编译字节及审计主体字段一致。前一轮启动发生在审计字段最终补齐前，不充当最终制品证据。脚本退出清理自启进程，PBAC 尚未接管业务授权。

第二批最终源码指纹（先前首批指纹保留为历史证据）：

- `tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/OperationRegistry.java`：SHA256 `91ad4fd6c82d9346843b3edacb64723bf045c044c0a1ea8786414849d7376fb1`。
- `tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyBundle.java`：SHA256 `e80174581fa2827bc40d2b37a654dab28a2c129ee41e6797d6c2c61a0ab11cf7`。
- `tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyDecisionPoint.java`：SHA256 `34cba84619c9bd5423b947bfc43de861262f08fdd4c6c9c2c3b5c83b307351da`。
- `tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyModel.java`：SHA256 `b5564c03d3a0ec939a0f99b92cc2e6037c1ec9b517907859e4379d88a5a775f8`。
- `tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/application/pbac/PbacExecutionService.java`：SHA256 `13ad1cef316dee0830b0679bceeed7f1eed110d94db5a0aefb924ef3682d1c15`。
- `tiny-access-control/src/test/java/com/tiny/platform/accesscontrol/application/pbac/PbacExecutionServiceTest.java`：SHA256 `0f220c2b212b4116ef479f656d11cd4152c2aab63fd4e14025b726cd4d79760f`。
- `tiny-access-control/src/test/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyBundleTest.java`：SHA256 `de3a92a2afc7df5ff81821632e6b33f7c647e718a8735315f98a7d166aaf456f`。
- `tiny-access-control/src/test/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyDecisionPointTest.java`：SHA256 `d0ee271109b0bb06a3888b669bc2644346949127d951c15d94a151754c7e5f23`。


## 第三批：真实 MySQL 发布与快照链

新增 `PolicyRelease`、`PolicyReleaseCodec`、`JdbcPolicyReleaseStore`、`JdbcPolicySnapshotSource`。迁移 `279-pbac-policy-release.yaml` 已纳入 master：`pbac_policy_release` 保存完整不可变包与摘要/发布人；`pbac_policy_head` 保存单一平台发布流的激活 epoch，初始为 0（没有可放行策略）。当前为全量跨租户发布包；不是每租户单独发布，尚无对外发布 API。

发布前校验动作、资源、义务、平台约束与 JSON；使用白名单 kind，拒绝未知/缺失字段、重复键、尾随内容，限制 1 MiB、10000 条策略与 64 层 JSON。以上是当前实现上限，不是已验证的生产容量承诺。编解码只使用 Jackson 3，实现依赖在 POM 显式声明。

发布在独立事务中锁定 head，比较 expectedEpoch，插入包并更新激活指针；失败全部回滚。读取使用独立 READ_COMMITTED 事务，避免继承业务 REPEATABLE_READ 旧视图；无本地允许缓存。SnapshotSource 在可信事实加载前后读取版本，版本变化拒绝，快照有效期取配置窗口和事实有效期的较早值。撤权在一次执行之后发生仍需业务事务围栏，本批不证明提交时强一致。

真实数据库测试用两个独立 adapter 实例和真实 JDBC 连接模拟消费者，未声称是两个生产 JVM 或网络分区演练。覆盖发布后另一实例停止执行、并发发布唯一胜者、旧事务快照不能掩盖新版本、包写入后激活失败的原子回滚、损坏/不兼容文档拒绝，以及事实加载期间发布导致混合快照的拒绝。每项测试仅创建并清理自有随机 `tp_pbac_*` 库；执行真实 SpringLiquibase，含首次迁移与重复启动。

最终定向命令：`mvn -pl tiny-access-control-jpa -am test -Dtest=PolicyReleaseCodecTest,PolicyDecisionPointTest,PolicyBundleTest,PbacExecutionServiceTest,PermissionRequirementEvaluatorTest,JdbcPolicyReleaseStoreMySqlIT -Dsurefire.failIfNoSpecifiedTests=false`。

结果：34 tests、0 failures、0 errors、0 skipped；其中 6 项真实 MySQL 测试，3 项 codec 测试，其余 25 项内核/执行层回归。默认测试发现规则不运行 `*MySqlIT`，真实数据库测试需显式指定和 DB_* 白名单环境变量。

边界：数据库存储到 SnapshotSource 再到执行服务已由集成测试贯通；TrustedFacts 的身份、成员、grant 和业务对象加载仍需真实业务适配，HTTP/平台审批等入口未切换。未提供旧权限回退、旧码 alias 或在线双引擎。发布入口的管理员授权与审批未实现，不得直接将 repository 方法暴露成可调用 HTTP API。未执行 PBAC 业务切换或已有授权数据转换。

最终强制重建 dev-stack exit 0：后端真实启动、279 号 SpringLiquibase 升级、认证 Tier1 和前端 HTTP 健康验证通过，Tier2/真实浏览器业务 E2E 未启用。只读核对 `DATABASECHANGELOG` 目标记录为 1，head epoch=0、release rows=0，测试临时库残留为 0。最终 boot JAR SHA256：`bfe17a3a4e3dcafece0b3a287ec7c09d462812a11d02ba9afc6b02ce4c8c5b20`；已核对嵌套发布存储/快照/codec 字节及迁移文件一致。脚本退出清理自启进程，不是常驻生产部署。仅迁移新增空的全局存储结构，不对现有或新租户种入允许策略；已有业务仍由未切换的原链处理。

第三批源码与迁移指纹：

- `tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyRelease.java`：SHA256 `1d9236fe2a123f87d8d0af45d3591921e20b5406e434fd52b79ad25d65672e6e`。
- `tiny-access-control-jpa/src/main/java/com/tiny/platform/accesscontrol/infrastructure/jpa/pbac/JdbcPolicyReleaseStore.java`：SHA256 `fcbc50f70d9d26d9d6eae53c201932b2eb1fa1cf5610f0b129faa2ff61b0a271`。
- `tiny-access-control-jpa/src/main/java/com/tiny/platform/accesscontrol/infrastructure/jpa/pbac/JdbcPolicySnapshotSource.java`：SHA256 `f593a12c9e83bc9bc64df47b4d309c9a39de003afc0ccc1ffe7c94561b510529`。
- `tiny-access-control-jpa/src/main/java/com/tiny/platform/accesscontrol/infrastructure/jpa/pbac/PolicyReleaseCodec.java`：SHA256 `f5ee8073fce48cf7eeddfb2d545137172721e9fc4d7c37ae4877ecc831c1dc45`。
- `tiny-access-control-jpa/src/test/java/com/tiny/platform/accesscontrol/infrastructure/jpa/pbac/JdbcPolicyReleaseStoreMySqlIT.java`：SHA256 `4726df4980eca441bf64981f9e925d66c43ba6cca11314964261e7e588a85d4f`。
- `tiny-access-control-jpa/src/test/java/com/tiny/platform/accesscontrol/infrastructure/jpa/pbac/PolicyReleaseCodecTest.java`：SHA256 `4d32c344cc78b857980877cc1aad8ab9b74b3268e8fd1fd4264210233670a3cd`。
- `tiny-oauth-server/src/main/resources/db/changelog/279-pbac-policy-release.yaml`：SHA256 `c82fa3a30a0adb6d439c3e7e85b9625d238d286061b9bb6a941cf5e0cb6dfb78`。


## 第四批：主体与对象属性关系

新增 `Same(left, right)` 条件及持久化白名单 `kind=same`，允许用两个可信属性表达关系，不将具体用户 ID 写入策略。例如平台禁止约束可比较 `subject.id` 与 `resource.requestedBy` 以禁止自审；仅申请人撤销可将同一关系放入允许条件。适配器仍必须从认证身份与数据库加载事实，不能接受请求体自行声明这些属性。

两侧缺失或类型不一致均返回 UNKNOWN，取反也不转为允许。定向测试覆盖同人拒绝、不同人允许、单侧/双侧缺失、类型不匹配、取反、JSON 往返及缺失操作数拒绝。沿用第三批测试命令：36 tests、0 failures、0 errors、0 skipped，其中 6 项真实 MySQL 回归；新增关系条件本身由领域及 codec 测试验证，未声称已贯通审批 HTTP。

业务调查发现 `PlatformRoleAssignmentApplyExecutor` 以 REQUIRES_NEW 写角色，审批服务在外层事务写申请状态。首个完整切片必须处理赋权与申请状态的原子性，以及撤权/策略变更的提交围栏；当前轮未改动该事务链，也未移除旧业务 Guard。PBAC-07 仍待实施，不能将关系谓词完成记为审批切换完成。

本轮强制重建 dev-stack exit 0：后端 `/csrf`、模板数据、认证 Tier1、前端 `/login` 均通过；Tier2 和真实审批浏览器 E2E 未执行。启动脚本退出后清理自启服务。boot JAR SHA256 `484b9dfb06291349da4d1f47009555ec0745585e43d9c59a7d993e5b52ff9c29`，已核对嵌套 `PolicyModel$Same` 与 codec 条件白名单类与本轮编译字节一致。本轮无数据库迁移变更。文档契约检查 32 份通过，工作区 `git diff --check` 通过。


## 第五批：属性 schema、策略提交围栏与 standard_cluster 组件验收

用户指定 `standard_cluster` 为最终验收环境，并要求实施至 PBAC-14。此处只记录已经执行的组件证据，不把它等同于全业务切换。

- `AttributeSchema`：模块拥有 TEXT/FLAG 属性定义。策略和平台禁令发布时拒绝未知属性、字面量类型错误、跨类型关系；直接 Java AST 同样受 24 层/512 节点限制。运行执行层校验事实类型与 grant 条件，错误拒绝业务回调。深度和节点数是当前实现防护上限，不是生产容量承诺。
- `JdbcPolicyCommitFence`：必须在同数据源的可写业务事务中获得当前 head 共享锁，与发布独占锁排序，直到业务事务提交才释放。拒绝无事务、只读事务和旧 epoch；REPEATABLE_READ 旧快照不绕过当前锁定读。它只约束策略发布，尚未覆盖身份、grant、对象写链，不能声明全部撤权提交强一致。
- `scripts/platform/pbac/inventory.py`：可重复输出源码 SHA、行号、注解种类的 JSON 台账。当前 646 处文本命中，包括 247 处 PreAuthorize、32 处 DataScope、9 处 Scheduled。类级映射/注释/方法可能重复计数；这不是 646 个独立端点，也不是最终 PEP 覆盖证明。

定向命令：`mvn -pl tiny-access-control-jpa -am test -Dtest=AttributeSchemaTest,PolicyReleaseCodecTest,PolicyDecisionPointTest,PolicyBundleTest,PbacExecutionServiceTest,PermissionRequirementEvaluatorTest,JdbcPolicyReleaseStoreMySqlIT -Dsurefire.failIfNoSpecifiedTests=false`。结果 43 tests、0 failures、0 errors、0 skipped，包含 9 项真实 MySQL。新增 fence 测试验证发布不能越过已持锁业务提交及旧快照拒绝。开发中因测试夹具未注册 suspended 属性、随后漏限定类型名曾失败，已修正后重跑以上命令通过。

集群命令：`sh deploy/standard_cluster/verify.sh`、`python3 deploy/standard_cluster/verify-pbac-components.py`。基线通过：tiny-aio 与 tiny-worker-01 各一个 Ready 应用副本、MySQL、VXLAN、网关/TLS 和节点指标通过。

组件脚本创建两个独立 JVM Pod，分别固定在 A/B，使用当前编译的 PBAC 类、独立临时库及仅该库权限的用户，在真实集群 MySQL 上执行 SpringLiquibase。A 发布 epoch=1 后 B ALLOW；B 同人自审 DENY；A 发布 epoch=2 后 B DENY；仅移除 B 测试 Pod 的数据库网络授权标签，B 无法读取权威状态且业务回调为零；恢复网络后 B 仍以 epoch=2 DENY。临时 Pod/Secret/库/用户清理成功。未修改原业务 Deployment、业务数据库或网络策略。

本次 payload SHA256 `67ce4c32ae24b8660fc97c3e0e9f8694d2ea6a523627542e623821b7b68f41da`。组件日志 `/tmp/pbac-standard-cluster-components.log`，基线日志 `/tmp/pbac-standard-cluster-baseline.log`，单测/真实 MySQL 日志 `/tmp/pbac-fence-tests.log`。脚本使用运行镜像的 JRE，第三方库取本地 boot JAR，第一方类取本轮 Maven 输出；这是组件载荷验收，不能冒充同一最终业务镜像部署验收。授权 grant 与对象由明确测试夹具提供，真实业务 PIP 未接入。

后续风险源核对发现，当前 MFA authority 合并与 JSON 恢复可能合成 issuedAt，序列化还会忽略 factor authority。本轮未修改该链；在以 MFA 时效作为可信风险事实前，必须先验证并修复时间保真，不能将读取/恢复时间当补认证时间。


## 第六批：持久发布重放与可信 MFA 时间

发布事件复用已与 head 同事务提交的不可变发布日志，新增 `readPublicationsAfter(cursor, limit)`，按 epoch 有界重放；拒绝超前游标、无效批量和日志缺口，回滚发布不出现在日志中。未引入第二份授权真相源。消费者持久游标、SSE/前端和生产订阅链尚未实现。

`PbacExecutionService` 执行补认证/审批义务后重新加载权威快照；主体切换或新增未履行义务拒绝，补认证成功不能抵消期间撤权。最终核心回归 46 tests（其中 10 项真实 MySQL）、0 failures/errors/skipped。日志 `/tmp/pbac-final-core-tests.log`。

修复 `AuthenticationFactorAuthorities`、MFA token promotion 和 Jackson 3 Session 序列化：读取/角色刷新/JSON 恢复不再制造新的因子验证时间；只有明确完成验证的 provider 或补认证事件写入时间。保留因子时间但不保留已撤销的旧权限；反序列化不得因存在 completedFactors 而提升 authenticated=false。删除反序列化原始 token payload 的 debug 输出。没有可信时间的因子仍可表达因子存在，但不能表达近期认证；旧 Session 缺时间需要重新认证，不能合成当前时间兜底。

新增 `RecentAuthenticationFacts` 输出 RECENT/EXPIRED/UNKNOWN，时间到期边界排他，未认证、无时间或未来时间为 UNKNOWN。它目前是可信事实计算基础，尚未成为全部业务策略的 PIP，也未实现设备风险服务。

认证定向命令：`MAVEN_TEST=AuthenticationFactorTimestampTest,RecentAuthenticationFactsTest,MultiFactorAuthenticationTokenTest,MultiFactorAuthenticationSessionManagerTest,MultiAuthenticationProviderTest,PartialMfaFormLoginIntegrationTest,TenantContextFilterTest bash scripts/platform/mvn-platform-boot-gate-sequential.sh`。79 tests、0 failures/errors/skipped。OIDC fixture 改用真实已验证因子时间，断言保留原 auth_time；不得把因子字符串合成为“刚验证”。日志 `/tmp/pbac-mfa-time-tests.log`。

standard_cluster 最新组件载荷 SHA256 `c45590a63bf73d78f5c2504603bdc3d02dcfe67e7925ced13cc4ad1bfb6cd30c`。A 序列化合成 MFA 会话、B 恢复并刷新角色后，原验证时间及到期状态保持；策略允许、自审拒绝、跨节点撤权、数据库失联拒绝、恢复后仍拒绝均通过。日志 `/tmp/pbac-standard-cluster-components-final.log`。此处使用合成主体和 test-only main，不提供登录或业务授权旁路，不能替代真实浏览器与审批全链路验收。

前置事实：只读集群 tiny_web 查询确认 permission 357 行，存在 role_assignment、role_data_scope、user_unit，目标 organization_membership、position_assignment 表不存在。PBAC-03 任务卡要求新人员模型作为明确前置依赖，禁止旧模型桥接；本轮已向用户确认是否将必要 Workforce 前置实现与数据迁移纳入，不自行宣称该依赖已解决。此查询不枚举个人数据、不修改业务表。

第六批完整 reactor package 成功（该构建跳过测试，测试证据以上述两条定向命令为准）。最终 boot JAR SHA256 `5a05b891bead130d0c0fbfd4a92025277f5949402862b220b8225a07e55b3ae2`；核对嵌套 schema、PEP、fence、publication store、MFA fact/time 六个关键类与本轮编译输出字节一致。未将此制品切换到现有业务 Deployment。standard_cluster 组件验证后自有资源清理成功，原双节点基线复检通过（`/tmp/pbac-standard-cluster-after.log`）。


## 第七批：纠正 Workforce 全局前置表述

用户确认按场景限定依赖落地。第六批末尾的“必要 Workforce 前置实施范围待确认”属于当时判断，已由本节纠正，不再作为当前全局阻塞。

目标设计 §2.5 统一边界，PBAC-01/03/08/12/13 任务卡、当前状态清单、规则源及 AGENTS 高频入口同步：直接角色授权、继承、平台审批和 PBAC 基础链独立推进；只有消费组织成员/任职/代理派生授权的场景依赖对应事实模型与撤销协议。不将 user_unit 伪装为任职，不默认扩大到整套 Workforce 重构；未迁移的存量授权和入口仍阻断全范围切换。新增文档守卫防止恢复全局阻塞或遗漏存量切换门禁。

本批仅修正文档、规则和文档校验脚本，不改变业务运行态、数据库或接口，不将既有组件测试重复记为新部署验收，也不改变 PBAC 各卡实际完成状态。

第七批校验：`verify-pbac-doc-contract.py` 检查 32 份文档通过；规则 build 与 validate 通过，23 份生成物一致；`git diff --check` 通过。


## 第八批：当前平台授权来源、审批事实与双节点撤权

新增 `PlatformRoleGrantReader` 端口及 `JdbcPlatformRoleGrantReader`：从当前 USER/PLATFORM 分配读取有效授权，沿已启用平台角色继承，保留每一 assignment 的来源、起止时间，精确大小写匹配动作。拒绝继承环及深度溢出，租户角色/权限、停用角色、撤销或自然到期分配均不作为平台 grant。该适配器尚未注册到业务运行时；不将旧 user_unit 解释为任职。

新增 `PlatformRoleApprovalFacts`：从认证上下文确定主体与平台 scope，从当前数据库读取账号/平台档案状态、审批申请、角色以及当前 grants。调用者只能传执行点和对象 ID，不能提交可信属性；认证时缓存的 authorities 不能挽救已撤销分配。`AuthorizationFacts` 移至应用端口，JDBC 快照加载器不再拥有业务事实 DTO。审批事实尚无提交锁/版本围栏，不把一秒快照上限说成撤权提交强一致。

真实 MySQL 授权来源测试 5 项通过；审批 PIP 定向测试 5 项通过；核心、发布存储与来源联合回归 51 项通过（其中 15 项真实 MySQL）。命令分别为 `mvn -pl tiny-identity-access-jpa -am test -Dtest=JdbcPlatformRoleGrantReaderMySqlIT -Dsurefire.failIfNoSpecifiedTests=false`、`mvn -pl tiny-oauth-server -am test -Dtest=PlatformRoleApprovalFactsTest -Dsurefire.failIfNoSpecifiedTests=false`。联合回归日志 `/tmp/pbac-direct-grants-regression.log`，PIP 日志 `/tmp/pbac-platform-facts-tests.log`。使用独立测试库并清理，来源测试的最小表夹具不替代完整迁移验收。

`python3 deploy/standard_cluster/verify-pbac-components.py` 通过，载荷 SHA256 `1871d604e54cbce725cceb2fd2062b688a4f38470aa781917e546830f08b0409`。本批测试 grant 已改由真实 JDBC 角色来源读取：A 撤销分配后 B 返回 NO_COMPLETE_AUTHORIZATION，恢复分配后 B ALLOW；A 发布禁止策略后 B DENY，B 数据库失联不执行回调，恢复后仍 DENY。MFA 时间跨节点、自审拒绝一并通过；自有 Pod/Secret/库/用户清理成功。日志 `/tmp/pbac-platform-grants-cluster.log`。每条探针命令使用新 JVM，不证明常驻消费者缓存失效；对象和账号仍为夹具，业务 HTTP 未切换，原 Deployment 未替换。

新增 `tiny-platform-boot/src/main/resources/pbac/platform-role-approval-candidate.json` 作为可校验的外部策略候选，不在 Java 注解内编码对象条件，也不自动发布。表达审批/拒绝的申请人及目标人与审核人分离、仅 PENDING 可变更、撤销仅申请人、批准需角色启用。仍要求有效 grant；额外宽泛 ALLOW 不能覆盖平台禁止条件。候选只覆盖三个对象动作，尚无列表/提交、授权上限、MFA 义务及完整切换覆盖，不能作为全平台发布包直接激活。

策略候选验收命令：`mvn -pl tiny-platform-boot -am test -Dtest=PlatformRoleApprovalPolicyTest -Dsurefire.failIfNoSpecifiedTests=false`，6 项通过，0 failures/errors/skipped；日志 `/tmp/pbac-approval-policy-tests.log`。本批共 62 项定向测试（联合回归 51、PIP 5、策略文档 6）通过。standard_cluster 清理后 `sh deploy/standard_cluster/verify.sh` 复检 exit 0，日志 `/tmp/pbac-direct-grants-cluster-baseline.log`；文档契约 32 份通过，`git diff --check` 通过。工作区仍含既有未提交变更，组件指纹不代表已交付业务镜像或交付 SHA。


## 第九批：审批赋权事务收口（2026-09-30）

模块拆分后，审批服务位于 `tiny-access-control-spring`。本批删除 `PlatformRoleAssignmentApplyExecutor`，审批直接调用 REQUIRED 事务的 `RoleAssignmentSyncService`，角色分配与申请 APPLIED 状态一起提交/回滚；不再捕获赋权异常后返回成功 HTTP 响应中的 FAILED。前端移除该成功响应分支，接口失败保持审批弹窗并展示错误，成功后才关闭并重载。历史 FAILED 行的展示不删除，不新增兼容写链。

验证：`mvn -pl tiny-platform-boot -am test -Dtest=PlatformRoleAssignmentRequestServiceImplTest,PlatformApprovalAtomicityMySqlIT,PlatformRoleApprovalFactsTest,PlatformRoleApprovalPolicyTest,JdbcPolicyReleaseStoreMySqlIT -Dsurefire.failIfNoSpecifiedTests=false`，33 tests、0 failures/errors/skipped。新增 3 项真实 MySQL 用生产审批服务与 Spring 事务代理，repository/赋权服务为向自有 fixture 表写入的测试替身，验证角色写入后申请保存异常整体回滚、赋权中途异常回滚、成功及重试不重复写入。它证明服务事务边界，不替代生产 JPA 实体及完整赋权/审计集成验收。10 项既有发布存储真实 MySQL 测试一并通过，并纠正测试中迁移文件已移至 boot 的路径。日志 `/tmp/pbac-atomicity-20260930.log`。

`npm --prefix tiny-platform-ui run test:unit -- packages/access-control-ui/src/pages/platform/role-assignment-requests/PlatformRoleApprovals.test.ts`，5 项通过。新增实际按钮/弹窗确认交互验证失败保留弹窗和成功重载，旧测试的直接 vm 调用改为点击。日志 `/tmp/pbac-approval-ui-20260930.log`。DTO 结构未变，失败语义已同步前端。

`bash scripts/platform/verify-platform-local-dev-stack.sh` exit 0，应用启动、认证 Tier1 与前端健康通过；Tier2 未运行，不视为真实审批 HTTP 通过。日志 `/tmp/pbac-dev-stack-20260930.log`。

首次验收因 MySQL/容器服务未运行出现连接拒绝，属于环境前置。启动既有实例并恢复 standard_cluster 后，定位 Worker 启动 network unit 用旧 .6 下一跳覆盖动态路由；运行态恢复为当前 A 地址 .2，worker.sh 增加等待网络 unit 就绪后再覆盖路由，避免启动竞态。未重新初始化节点或迁移业务库。

剩余：本批未接通 PBAC 应用/HTTP PEP，未实现授权上界及身份/授权撤销提交围栏。不同申请对同一目标全量角色替换的并发控制仍需处理；审批事务修复不代表 PBAC-07 完整验收。未将本轮制品替换现有集群业务 Deployment。

本轮集群组件载荷 SHA256 `59283eeadda3cfe6058db8c10ba7df7c589b0288963cfd40e80f66a34536cc9e`；MFA、直接授权撤销、策略撤销、失联与恢复检查全部通过，自有 Pod/Secret/库/用户清理成功（`/tmp/pbac-components-20260930.log`）。恢复后 `sh deploy/standard_cluster/verify.sh` exit 0，两个业务副本 Ready、指标与网关基线通过（`/tmp/pbac-cluster-20260930.log`）。组件探针不覆盖本批审批事务，也不能冒充新业务镜像的 HTTP 验收。

本轮工作区基准 HEAD `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`，含大量既有未提交变更，不是本轮交付 SHA。dev-stack 重建 boot JAR SHA256 `ebbc9ae6083f02fccffd36f214e3f98a661d054ce0cb809958871d94c972cfd4`；未发布该制品至主集群 Deployment。文档检查修复模块拆分后断链并通过 32 份文档检查，worker.sh 语法检查与 git diff --check 通过。


## 第十批：目标授权串行化与分配来源保留（2026-09-30）

审批不再先读角色集合后全量替换，改为 `applyUserPlatformRoleChange`：在拥有的写事务中锁定目标 user 行，再用 `FOR UPDATE` 当前读获取平台授权，校验 proposed roles，只增删申请中的角色。没有现存角色时也有 user 行作为锁锚点；等待锁前已有 REPEATABLE_READ 快照时，仍以当前锁定读得到最新角色。平台用户管理的显式角色替换也使用同一目标锁，按差异增删，不重建仍有效且保留的分配。重复 GRANT 不延长现存有效分配；明确新增的角色可替换其自身无效/未来行，不触及其他角色。删除已无调用的 `deleteUserAssignmentsInPlatform` 全量删除仓储方法及审批中的 read/compute/replace 逻辑。

`mvn -pl tiny-platform-boot -am test -Dtest=RoleAssignmentSyncServiceTest,PlatformRoleAssignmentRequestServiceImplTest,PlatformApprovalAtomicityMySqlIT,PlatformRoleMutationMySqlIT,PlatformUserManagementServiceImplTest -Dsurefire.failIfNoSpecifiedTests=false`：41 tests、0 failures/errors/skipped。日志 `/tmp/pbac-mutation-20260930.log`。其中新增 6 项 `PlatformRoleMutationMySqlIT` 使用生产 UserRepository、RoleAssignmentRepository 和 RoleAssignmentSyncService，Spring JpaTransactionManager、真实 MySQL 自有库；约束/审计服务 mock。验证两事务并发等待和旧快照后的当前约束输入、原分配整行不变、重复授予不续期、差异替换/清空、约束拒绝和目标不存在。Hibernate 仅在自有库生成测试实体结构，不作为生产 Liquibase 迁移证据。本轮无生产 schema 变更。

开发中纠正两项测试问题后全量重跑通过：JPA 与 JDBC 时间转换导致直接按 Java 时间比较错误，改为比较变更前后数据库整行；批量修改误改租户用例 saveAll 次数，恢复其原断言。未调整生产时区或租户实现。

边界：锁协议覆盖本批平台角色变更服务入口，不声称覆盖所有授权写入者或已建立全平台撤权围栏。真实 PEP、授权上界、策略/身份/对象统一提交时点、HTTP/内部调用替换仍未接通。不同请求的目标角色写入不丢更新，不能等同于完整 PBAC-07 或 S01–S22 完成。

第十批完整启动验证：`bash scripts/platform/verify-platform-local-dev-stack.sh` exit 0，应用启动、认证 Tier1、前端健康通过，Tier2 未执行。日志 `/tmp/pbac-mutation-stack-20260930.log`。重建 boot JAR SHA256 `80fe4b641416b93106d27e10a6b9bae34841859151d42c2700e54b1c1b6d2bc0`，已核对嵌套 RoleAssignmentSyncService、RoleAssignmentRepository、UserRepository 与本轮编译输出字节一致，已删除的 PlatformRoleAssignmentApplyExecutor 不在制品内。32 份文档检查和 git diff --check 通过。工作区仍含既有未提交变更；本轮未替换 standard_cluster 业务镜像，也未将上一批组件测试重新计为本批业务验收。


## 第十一批：实际审批 PBAC 执行与提交保护（2026-09-30）

新增应用端口 `PbacOperationExecutor`，平台申请 approve/reject/cancel 在拥有的 REPEATABLE_READ 事务中调用 `JdbcPlatformRoleApprovalExecutor`，不接受调用者传入身份、授权或对象属性。执行器使用当前账号/平台档案、申请对象与当前数据库 grants；Session/Bearer 共用 `CurrentSubjectIdentity`，Bearer 审计不再丢失用户 ID。策略 head/release、平台角色/继承/权限及主体/目标授权事实锁保持到提交，申请 FOR UPDATE；JPA 实体刷新避免一级缓存与已校验对象不一致。当前 grants 使用独立 READ_COMMITTED 连接读取已提交状态，平台档案用当前锁定读，防止外层旧快照恢复已撤销授权或停用身份。提交前用原受保护 before-state 复核自然到期，超时整笔回滚。

HTTP 三个 POST 的代码元数据只绑定路径、动作及对象 ID，Spring Security AuthorizationManager 校验认证/平台入口；最终对象裁决位于应用事务。删除三个方法的旧 `@PreAuthorize`、旧 guard 方法及重复 guard 类，并从旧 API requirement filter 精确排除已绑定动作，不保留旧 authorities fallback。删除三个方法的 `@Idempotent`，避免命中响应缓存跳过服务重新授权；候选策略只允许 PENDING，因此已 APPLIED 的重试当前会拒绝，不能沿用旧业务单测的幂等成功结论。列表/提交继续作为明确未迁移入口，不宣称该域或全平台切换完成。

配置 `PlatformRoleApprovalPbacConfiguration` 注册强制应用 PEP，显式 DATETIME 存储时区；策略候选不自动发布，head=0 时拒绝而非回退。审计通过已有服务记录 epoch、主体/scope、对象、执行点、命中 grants/policies/obligations 与决策时间。当前候选只覆盖三个对象动作，缺授权上界及 MFA 义务，不可作为全平台发布包激活。注册表也仅覆盖三个操作，跨模块统一发布仍待完成。

验证命令：

- `mvn -pl tiny-platform-boot -am test -Dtest=PlatformApprovalPbacExecutionMySqlIT,PlatformRoleApprovalHttpMetadataTest,PlatformRoleAssignmentRequestServiceImplTest,PlatformRoleAssignmentRequestApiEndpointGuardRealControllerIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false`：32 tests，0 failures/errors/skipped，日志 `/tmp/pbac-execution-http-20260930.log`。其中新增 12 项真实 MySQL 使用实际审批服务、实际 PEP、实际 JPA repositories 与事务代理；角色约束及审计为显式 mock，账号/授权等部分表为最小 fixture。覆盖三类操作、Bearer、内部调用、撤权及停用后的旧事务快照、缺策略拒绝、自审、提交前到期回滚、策略发布等待提交；standalone MockMvc 真实服务拒绝返回 403，未验证浏览器登录/CSRF 全链。7 项旧 controller 测试的变更动作改为 HTTP admission 口径，mock 服务不能作为 PBAC 业务证据。
- `mvn -pl tiny-platform-boot -am test -Dtest=AuthorizationAuditServiceTest,PlatformRoleApprovalFactsTest,PlatformRoleApprovalPolicyTest,JdbcPolicyReleaseStoreMySqlIT,JdbcPlatformRoleGrantReaderMySqlIT,PbacExecutionServiceTest -Dsurefire.failIfNoSpecifiedTests=false`：42 tests，0 failures/errors/skipped，日志 `/tmp/pbac-execution-regression-20260930.log`。审计测试验证 Bearer 主体记录，不能替代真实持久审计验收。
- 本批首次真实业务回归含既有原子性 3 项、目标授权变更 6 项通过，日志 `/tmp/pbac-execution-tests-20260930.log`；与以上重复的测试不重复计数。开发中补齐共享主体解析的显式 JWT JOSE 依赖，修正 Bearer 测试夹具的认证状态后重跑通过。

事务保护采用有界平台范围锁（每类最多 10000 行，查询 5 秒，授权快照 1 秒）；超界/超时拒绝，不视为容量达标。锁范围较大，连接池与 p95/p99、所有写入者锁序、并发撤权和发布完整故障矩阵仍需验收。当前测试只证明该审批切片，不证明全平台一致性、授权上限、字段/查询、工作流或正式切换。

第十一批启动验收：`bash scripts/platform/verify-platform-local-dev-stack.sh` exit 0，完整重建、应用启动、认证 Tier1 和前端健康通过（Tier2 未运行）；日志 `/tmp/pbac-execution-stack-20260930.log`。boot JAR SHA256 `f415eda589b8c8c0966d49ece8b24484fcbb3926c8fb91e48df59405824652b4`，已核对应用端口、实际审批服务、事务 PEP、生产配置、当前 grant reader、HTTP AuthorizationManager 六个关键类与当前编译输出字节一致；删除的重复 guard 不在制品中。工作区基准 HEAD `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`，含大量未提交变更，不代表交付 SHA。

`sh deploy/standard_cluster/verify.sh` exit 0，两节点 Ready、原业务副本及网关/指标基线通过；日志 `/tmp/pbac-execution-cluster-baseline-20260930.log`。本批没有替换主集群业务镜像，未将旧组件探针重复记作本批真实审批部署验收。文档契约 32 份及 `git diff --check` 通过。


## 第十二批：审批中的独立委派上限与持久决策审计（2026-09-30）

批准申请必须先通过申请对象的审批裁决，再按锁定申请的 GRANT/REVOKE 检查角色对象的 `platform:role:delegation:grant` / `platform:role:delegation:revoke`。新增内部执行点和 `resource.roleId` 类型化事实；角色 ID、目标用户和动作来自数据库对象，不来自调用者可信属性。两次裁决共用受锁保护的发布 epoch，分别读取当前 grants，并分别执行提交前有效期复核。只有审批能力、缺委派策略或目标角色不符合策略时拒绝；不从权限并集、持有角色或旧审批权限生成委派能力。不增加别名、开关或旧权限 fallback。

生产候选 JSON 不新增默认委派 ALLOW，数据库也不自动给既有审批角色增加委派 grant。正例测试只在自有测试库显式配置委派动作与目标角色 2 的策略；缺任一项时角色写入和申请终态都不提交。当前定义角色对象级授权上限，不等同于角色内容版本治理、提交来源上限或全平台委派控制面已完成。目标契约统一于 PBAC 目标设计 §2.6。

`PlatformRoleApprovalDecisionAudit` 从生产配置提取为同步适配器。真实业务 IT 的 PBAC 决策审计改用生产 AuthorizationAuditService、真实 JPA repository 和 REQUIRES_NEW 事务，记录 epoch、角色对象、主体、执行点、命中的 grant/policy 与义务。验证拒绝审计在外层业务回滚后仍保留、数据库审计写入异常阻断业务，以及批准成功对应申请/委派两条不同决策记录。ALLOW 是一次授权决策，不代表业务已提交；角色变更成功审计与 RBAC3 约束在该 IT 中仍为明确替身，不能外推完整持久业务审计。

验证：`mvn -pl tiny-platform-boot -am test -Dtest=PlatformApprovalPbacExecutionMySqlIT,PlatformRoleApprovalFactsTest,PlatformRoleApprovalPolicyTest,PlatformRoleApprovalHttpMetadataTest -Dsurefire.failIfNoSpecifiedTests=false`，36 tests，0 failures/errors/skipped；日志 `/tmp/pbac-delegation-tests-20260930.log`。其中 20 项实际服务/PEP/JPA/MySQL，新增委派缺 grant、缺 policy、越目标角色、独立回收、委派自然到期、持久审计和审计故障反例；委派到期用 500ms 时间推进且审批 grant/1s 快照仍有效，确认回滚是第二次授权到期引发。7 项候选策略测试包括无默认委派授权；其余 PIP/HTTP 共 9 项。最小身份/授权表仍用 fixture，生产迁移不由 Hibernate fixture 代替；本批没有生产 DDL 变化。

明确剩余：列表/详情/提交及其来源上限、幂等返回的重新鉴权、完整 before/after、角色内容变更治理、委派控制面、查询/字段/工作流、动态消费者和全入口正式切换。范围锁及连接池尚未通过容量门禁。PBAC-07 保持部分实现，PBAC-01–14 不因本批测试全部完成。

第十二批启动验证：`bash scripts/platform/verify-platform-local-dev-stack.sh` exit 0，重建、应用启动、认证 Tier1、前端健康通过；Tier2 未运行。日志 `/tmp/pbac-delegation-stack-20260930.log`。boot JAR SHA256 `86a1dba51cf13a2c8bf31fd272a80725183f344a20bdeafd5ca362ea595905e2`，已核对事务 PEP、事实注册表、持久决策审计适配器、生产配置四类与当前编译输出字节一致。工作区仍为含大量未提交变更的 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b` 基准，不是交付 SHA。

`sh deploy/standard_cluster/verify.sh` exit 0，原双节点/副本/网关/指标基线通过；日志 `/tmp/pbac-delegation-cluster-baseline-20260930.log`。未替换主集群镜像，未把基线检查或旧组件探针记为本批委派业务部署验收。32 份文档契约及 `git diff --check` 通过。


## 第十三批：列表/提交执行边界与可信提案（2026-09-30）

平台申请五个现有入口 list/submit/approve/reject/cancel 均接入拥有事务中的 PBAC；HTTP 只承担认证/平台作用域与元数据绑定。删除列表/提交旧 `@PreAuthorize`、旧队列 OR 权限 guard 方法、提交的幂等响应缓存注解；API requirement filter 对这五个精确入口不再执行旧裁决。角色目录 lookup 仍为独立未迁移入口，不声称该控制面全部完成。新增 RoleAssignmentRequestAuthorization 类型化端口，Proposal 只表达目标/角色/动作的未可信意图，不接受身份、grant 或外部可信属性。

队列必须有当前 list grant 和队列 ALLOW，其他动作不能替代；固定平台边界在 JPA search 中以角色 tenantId=null/roleLevel=PLATFORM 过滤，分页与 count 同谓词。队列 schema 不注册对象角色属性，错误对象谓词发布编译失败，不偷偷忽略谓词或分页后过滤。前端查询入口同步要求 list，submit-only 不加载队列或角色 options；菜单旧 OR 组和全前端 PBAC 投影仍留在最终切换治理范围，不能将本批页面验证外推到全部投影。

提交在角色/目标/身份事实锁和同一发布 epoch 下加载可信数据，当前 submit grant 与策略可共同限制 roleId、targetUserId、assignmentAction。生产候选不默认提供提交 ALLOW，不自动赋予 submit/delegation grants；正例仅在自有 fixture 发布角色 2/目标 10/GRANT 的允许规则。主体和目标的状态分别表达，停用目标不会被误记为主体停用。新增目标角色当前锁定读：即使外层 RR 已建立旧快照，也不能因漏看目标新角色而重复提交。成功只创建 PENDING，不写角色；真实提交 HTTP 撤权返回 403。

GRANT 拒绝停用角色/目标；REVOKE 在独立回收授权下仍可清理存量角色，避免因停用导致无法撤权。域服务同步区分授予/回收，不把停用禁止新增授权误用于删除授权。反例测试发现 assignmentAction 缺失时，All 条件中的 false 可掩盖 unknown；已在外部候选加入显式已知动作约束，缺失/未知动作不成为 ALLOW，随后完整重跑通过。未改变 PDP 三值逻辑。

定向验证：`mvn -pl tiny-platform-boot -am test -Dtest=PlatformApprovalPbacExecutionMySqlIT,PlatformRoleApprovalPolicyTest,PlatformRoleApprovalFactsTest,PlatformRoleAssignmentRequestServiceImplTest,PlatformRoleApprovalHttpMetadataTest,PlatformRoleAssignmentRequestApiEndpointGuardRealControllerIntegrationTest,PlatformApprovalAtomicityMySqlIT -Dsurefire.failIfNoSpecifiedTests=false`，66 tests、0 failures/errors/skipped；日志 `/tmp/pbac-proposal-tests-20260930.log`。其中实际服务/PEP/JPA/MySQL 31 项，包含原审批保护、队列边界/count、无列表 grant、旧快照、提案范围、提交撤权、目标停用和授权回收。RBAC3/角色变更成功审计和提交域服务中的档案 exists 为明确替身；PIP 的目标账号/档案状态及 PBAC 决策审计使用真实数据库。fixture 实体由 Hibernate 在自有库建表，不替代生产完整 Liquibase 链验收；279 号策略表迁移通过真实 SpringLiquibase，本批无生产 DDL 变化。

`npm --prefix tiny-platform-ui run test:unit -- packages/access-control-ui/src/pages/platform/role-assignment-requests/PlatformRoleApprovals.test.ts`：6 项通过，日志 `/tmp/pbac-queue-ui-20260930.log`。5 项 controller 测试仅验证 HTTP admission，服务 mock，不计实际 PBAC 业务证据；真实服务拒绝采用 standalone MockMvc，未覆盖浏览器认证/CSRF 全链。

仍未完成：详情与逐对象 queryPlan、幂等结果重新鉴权、完整 before/after、角色内容治理/委派与发布控制面、持久业务成功审计、MFA 义务/动态消费者、字段/工作流、全入口转换与正式切换及容量门禁。锁范围和独立连接读取延续上一批预算，不因新增入口宣称性能达标；PBAC-07 仍为部分实现。

第十三批启动验证：`bash scripts/platform/verify-platform-local-dev-stack.sh` exit 0，完整重建、应用启动、认证 Tier1 和前端健康通过；Tier2 未运行。日志 `/tmp/pbac-proposal-stack-20260930.log`。boot JAR SHA256 `a80e1a5882ac5544bfd67435d70c3f0e4df5b1a469f0e489ca80ac744743c8bb`；已核对类型化端口、请求服务、角色当前读、查询 repository、事务 PEP、HTTP metadata 六类及外部策略 JSON 与当前编译/源码一致。工作区基准 HEAD 仍为 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`，含大量未提交变更，不是交付 SHA。

`sh deploy/standard_cluster/verify.sh` exit 0，原双节点、副本、网关与指标基线通过（`/tmp/pbac-proposal-cluster-baseline-20260930.log`）；本批未替换主集群业务镜像，基线不是新 PBAC 业务部署验收。32 份文档契约和 `git diff --check` 通过。

## 第十四批：审批领域幂等与重放重新鉴权（2026-09-30，非 PBAC-14 完成）

待审批申请使用目标用户/角色/动作/PENDING 的自然键。同一申请人及相同规范化 reason 重复提交返回现有申请，不插入第二条；不同申请人或内容返回冲突。查询使用当前 FOR UPDATE 并 refresh，仍由 PEP 的目标用户锁串行化并发提交。没有恢复 Controller 响应缓存或旧注解链。

三个终态动作在每次调用中重新执行当前 PBAC：候选约束允许 PENDING 或同一动作的终态且 RESOURCE.reviewedBy 等于当前主体；reviewedBy 只取受锁保护的数据库事实，终态缺失处理人时 fail closed。服务层同时要求 approve/reject 的规范化意见一致，cancel 保留申请人限制。重放不写状态/时间、不调用角色增删；批准重放仍检查独立 delegation grant/policy。当前授权或策略发生撤销时，即便历史执行成功也拒绝返回。该实现是领域自然幂等，不承诺跨通用 Idempotency-Key 或终态申请再次提交的历史结果重放。

定向验证命令：`mvn -pl tiny-platform-boot -am test -Dtest=PlatformApprovalPbacExecutionMySqlIT,PlatformRoleApprovalPolicyTest,PlatformRoleApprovalFactsTest,PlatformRoleAssignmentRequestServiceImplTest,PlatformRoleApprovalHttpMetadataTest,PlatformRoleAssignmentRequestApiEndpointGuardRealControllerIntegrationTest,PlatformApprovalAtomicityMySqlIT -Dsurefire.failIfNoSpecifiedTests=false`。74 tests、0 failures/errors/skipped，日志 `/tmp/pbac-replay-all-tests-20260930.log`。实际服务/PEP/JPA/MySQL 38 项，其中新增 7 项验证同内容返回、重新鉴权与撤权、不同内容/申请人冲突、两个并发相同提交只产生一条申请、重放不恢复已回收角色、独立委派撤权、拒绝/撤销终态重放及新策略拒绝。候选策略 9 项包含终态缺失处理人拒绝与同动作/处理人/当前 grant 条件；原事务 fixture 同步保存 reviewedBy，仍不作为真实 PBAC 证明。其余替身边界延续第十三批，未将 HTTP admission mock 测试计为实际业务授权。

本批没有生产 DDL 或权限 seed 变更；未发布候选策略到主集群，未自动补提交或委派 grant。全平台控制面、查询/字段/工作流、动态消费者、容量门禁、业务成功审计及正式转换/切换仍未闭合，PBAC-07 保持部分实现。

第十四批启动验证：`bash scripts/platform/verify-platform-local-dev-stack.sh` exit 0，完整构建、真实应用启动、认证 Tier1 和前端健康通过，Tier2 未运行；日志 `/tmp/pbac-replay-stack-20260930.log`。boot JAR SHA256 `67348c103b8d682cbfff0653d64e55e28dcbc729b4b7e79f3d82b79c010a7cf0`；已逐字节核对请求 repository、请求服务、事务 PEP、事实注册表四类与编译输出及候选 JSON 与源码一致。工作区基准仍为 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`，未提交工作区不是交付 SHA。

`sh deploy/standard_cluster/verify.sh` exit 0，现有双节点/副本/网关/指标基线通过，日志 `/tmp/pbac-replay-cluster-baseline-20260930.log`。没有替换主集群镜像，未将现有基线或旧组件探针算作本批重放业务部署验收。32 份权限文档契约及 `git diff --check` 通过。

## 第十五批：业务同事务审计与真实业务集群探针（2026-09-30）

新增 PlatformRoleApprovalMutationAudit，在最终 PBAC 已允许且事实锁已持有的 callback 内获取申请及目标/角色平台分配的 before/after；强制 flush 业务变更后，通过 AuthorizationAuditService.logPbacMutation 的 MANDATORY 事务保存 PBAC_MUTATION。成功审计与业务同提交/同回滚，REPLAY 与 SUCCESS 分开；PBAC_DECISION 仍独立保存，不把 ALLOW 当作业务成功。提交、批准、拒绝、撤销均接入，队列查询不记成变更。证据限制 1000 行/1 MiB，超限拒绝而非截断。没有增加生产 DDL，没有将审计记录冒充 proposedAfter 策略检查。

本地定向命令沿用第十四批并增加 `AuthorizationAuditServiceTest`，81 tests、0 failures/errors/skipped；日志 `/tmp/pbac-mutation-audit-tests-20260930.log`。其中实际服务/JPA/PEP/MySQL 41 项，新增成功 before/after 与 REPLAY、审计数据库拒绝后业务回滚、提交前授权过期后业务和成功审计回滚三项。角色约束与旧角色变更审计的 fixture 替身边界仍明确保留，不外推为全控制面验收。

入口扫描发现原实现只匹配顶层 Maven 模块，漏掉嵌套 workflow 等模块；已改为递归源码目录并排除 target/build/test，新增结构回归测试。`python3 scripts/platform/pbac/inventory.py --output /tmp/pbac-entrypoint-inventory-20260930.json`：743 处注解文本命中（含 288 PreAuthorize、32 DataScope），非独立入口或剩余任务数量，仍非运行时 PEP 覆盖证明。`python3 -m unittest discover -s scripts/platform/pbac -p test_inventory.py` 通过。

`bash scripts/platform/verify-platform-local-dev-stack.sh` exit 0，完整构建、真实应用启动、认证 Tier1 和前端健康通过，Tier2 未运行；日志 `/tmp/pbac-mutation-audit-stack-20260930.log`。boot JAR SHA256 `b1dc6896c6269b54cbfdbb5466cdf2e8d5c6e4eaa15758ba97975018c24fc644`，已逐字节核对新增 mutation audit、事务 PEP、配置和审计服务四类。基准 HEAD 仍为 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`，包含未提交工作区，不是交付 SHA。

新增 `python3 deploy/standard_cluster/verify-pbac-business.py`，使用最近成功的 Maven 实际业务测试 classpath 及当前编译输出。依赖按原顺序传递，同名不同坐标 JAR 不合并；每节点运行实际审批测试夹具。随机数据库命名空间限定临时用户权限，Pod 无 service-account token，测试后清理 Pod/Secret/用户/自有库。夹具迁移改从制品 classpath 读取，消除本地仓库路径依赖，连接增加有界超时；修改后 41 项本地数据库测试再次通过（`/tmp/pbac-cluster-fixture-tests-20260930.log`）。这仍是隔离业务服务验收，不是主业务部署切换，也不等于常驻缓存消费者或容量验收。

集群探针暴露首响应使用 JVM 纳秒、重放使用数据库归一化时间的差异；已在提交/批准/拒绝生成 DTO 前 flush 并 refresh，返回持久化结果，而非放宽重放相等断言。新增秒级 DATETIME 列场景验证时间精度及完整 DTO 重放一致；修复后实际 MySQL 42 项、请求服务 9 项、事务原子性 3 项全部通过（`/tmp/pbac-stored-result-tests-20260930.log`）。测试按 JPA 读取契约比较，避免将原生 JDBC 时间映射与 ORM 映射混作同一表示。前端四个写操作同时移除旧响应键参数，API 重复调用/撤权传播及页面交互共 8 项通过（`/tmp/pbac-mutation-audit-ui-20260930.log`）。

最终 `python3 deploy/standard_cluster/verify-pbac-business.py` exit 0：tiny-aio、tiny-worker-01 各执行 42 项实际应用服务/PEP/JPA/MySQL 场景，合计 84 次通过；日志 `/tmp/pbac-business-cluster-20260930.log`，载荷 SHA256 `d4780dbfd7808b6630cc21b2c9e041233b939ca2553eb1bd293eb70faa185e86`。两个节点使用同一工件，各场景使用隔离临时库；不是两个常驻业务节点共享授权缓存的一致性实验。临时 Pod、Secret、用户和数据库已清理。真实授权查询、发布锁、角色变更及 PBAC 双类审计均执行；保留前述 RBAC3/旧角色变更审计等替身限制，不标全平台验收通过。

时间精度修复后的最终启动：`bash scripts/platform/verify-platform-local-dev-stack.sh` exit 0，构建、真实应用启动、认证 Tier1、前端健康通过，Tier2 未运行（`/tmp/pbac-final-audit-stack-20260930.log`）。最终 boot JAR SHA256 `3487c6f699e211ac27a24923f31ee4689cc3b395f44758edda66b344f3703457`，请求服务、mutation audit、事务 PEP、配置和审计服务五类与当前编译输出逐字节一致。`sh deploy/standard_cluster/verify.sh` exit 0，隔离验收后主业务双节点/网关基线保持健康（`/tmp/pbac-final-business-cluster-baseline-20260930.log`）；主业务镜像未替换，PBAC-13 尚未执行。32 份文档契约、入口扫描回归及 `git diff --check` 通过。


## 第十六批：审批队列逐对象查询计划与批量内核（2026-10-01）

平台审批动作/schema 移入纯应用模块 `PlatformRoleApprovalMetadata`；管理模块只负责可信 PIP。队列由 subject-only 整队列许可改为受控行属性的 SQL 策略计划，删除旧 repository search 与旧 executeQueue 路径。`SqlPolicyQueryCompiler` 保留来源/动作/条件关联、平台/租户围栏、DENY 和 UNKNOWN；参数绑定及二进制文本比较避免 SQL 注入和 MySQL 默认排序规则扩大匹配。Java 空白规则、无效布尔值、缺失属性及不可编码 Unicode 明确处理，未支持的属性/义务拒绝编译。当前发布契约支持审批行属性子集，不声称任意 Java 属性都能下推。

实际仓储在拥有事务中对 count/page 使用相同谓词和当前锁定读；受控排序、稳定 ID 次序、最多 200 行。类型化标量结果避免一级缓存旧对象及逐行 refresh；角色/策略/身份事实锁保持到提交，查询返回及提交前检查有效期。`QUERY_FILTER_REQUIRED` 审计只表示允许执行受过滤查询，不宣称每行命中全部候选策略。批量内核最多 200 对象，复用单对象 PDP，禁止混用主体、动作、时点或非对象属性快照；业务批量 PEP 接入另验。

本地验证：`/tmp/pbac-query-final-tests-20261001.log`，99 项定向测试通过（其中 SQL 编译器真实 MySQL 6 项，实际审批/查询服务 45 项）；随后增加查询完成后外层事务提交前到期测试，`/tmp/pbac-query-commit-tests-20261001.log` 实际服务 46 项通过。批量快照边界最终回归 2 项通过，日志 `/tmp/pbac-batch-final-tests-20261001.log`；前端 API/审批页 8 项通过，日志 `/tmp/pbac-query-ui-tests-20261001.log`。这些测试计数有重叠，不能累加为独立覆盖数。文档契约检查 32 份通过。本批没有新增生产 DDL。

查询等价验证包含 60 组确定性布尔 AST、跨租户/大小写/缺失值/Unicode/注入文本、自然生效与失效边界；实际服务验证范围过滤先于分页/count、缺失处理人拒绝、外层 RR 和一级缓存旧快照不复活旧对象。角色事实范围锁与 SQL 扫描容量尚须压测；本批不覆盖字段投影、proposedAfter、导出与全入口切换。

本批完整 dev-stack 验证通过：使用独立后端 9011/前端 5181 端口，真实应用启动与 SpringLiquibase、平台模板、认证 Tier1 和前端健康检查通过；Tier2 未启用。日志 `/tmp/pbac-query-stack-20261001.log`，boot JAR SHA256 `d24d4fbb4a1ac8355ab5196d5b0c82fb96d867b23cbe344aa788b6e8af52bcd5`。初次强制启动因 9000 已有服务而退出，未替换该服务；最终验证使用独立端口，脚本退出清理自有进程。

standard_cluster 查询切片验收：两个节点各 46 项实际服务场景通过，包含查询范围/分页/count、旧快照和提交前到期；组件载荷 SHA256 `dfcf7f9fd7966e5d8a0ab403278bf2c7b591a8d4316c3d3cc23ae2208e1c1488`，日志 `/tmp/pbac-query-cluster-20261001.log`。本轮隔离 Pod、Secret、数据库用户和数据库均清理成功；这些各节点独立夹具结果不单独证明共享数据库的跨节点状态传播。


## 第十七批：同库双向节点撤权（2026-10-01）

扩展 `deploy/standard_cluster/verify-pbac-business.py`，默认在各节点场景之后执行同库交握；`--cross-node-only` 单独执行该专项。A 在同一 JVM 中创建真实应用 fixture，读取允许结果并保留认证上下文；B 以限定本次数据库命名空间的账号提交授权来源 REVOKED。A 在提交确认之后再次调用真实查询及审批服务，两者拒绝，申请保持 PENDING 且目标赋权为零。交换 A/B 重复同一场景，两个方向均通过。

本地实际服务 46 项回归通过，日志 `/tmp/pbac-shared-prepare-tests-20261001.log`；集群专项日志 `/tmp/pbac-shared-cluster-20261001.log`，载荷 SHA256 `5e16b1995ce69aeca386f8a70f73e3b5076fc4cb606d309f12b591d494eca5be`。本轮两个方向均使用真实 JDBC/MySQL 当前授权读取和实际应用 PEP，未重建观察节点认证对象；临时 Pod/Secret/数据库账号/数据库清理成功。此项补充 S11 的业务切片证据，不替代真实登录/BFF、发布事件乱序丢失、长时缓存、容量和主部署切换验收；撤权写方是 test-only JDBC 操作，应用夹具使用测试时钟。

文档同步删除目标 S01–S22 中第二份“当前证据”状态，保留验收规格；运行完成度只在任务清单维护，实际记录只在本文件追加。文档守卫新增相应防回流检查。


## 第十八批：审批对象操作投影（2026-10-01）

`RoleAssignmentRequestAuthorization.projectActions` 只允许在对应执行器的活动授权查询回调内调用，限制唯一 ID 数量不超过 200。当前查询先通过 SQL 策略过滤，再一次性读取返回行的可信对象/角色/目标账号事实；每种动作读取一次当前 grants，使用同一 `evaluateBatch` 内核判定。批准投影还需独立 delegation grant/revoke 的 ALLOW，不能以拥有批准权限推导可委派。查询拥有事务的返回/提交新鲜度检查覆盖投影计算；投影是展示信息，不替代变更时重新授权。

响应 DTO 和前端 TS 新增必需 `allowedActions`。批准/拒绝/撤销行按钮删除旧权限字符串和申请人私有判断；没有服务端允许投影就不显示。身份/作用域/permissionsVersion 变化清空行和打开的表单并重新加载；请求代次阻止晚到旧响应恢复按钮。变更响应返回空动作集，列表重新加载取得当前展示；未增加历史 DTO 兼容构造器。页面准入、提交与角色候选仍需统一 PBAC 展示投影，策略 epoch 到浏览器的完整动态信号仍未交付，不能据此宣称 PBAC-10 整卡完成。

定向后端最终 64 项通过（实际应用/MySQL 50、service 9、real-controller 5），日志 `/tmp/pbac-projection-final-tests-20261001.log`。新增四项实际数据库断言覆盖独立委派撤销、当前申请人/终态、目标平台身份缺失及发布 DENY；前端最终 11 项通过，日志 `/tmp/pbac-projection-final-ui-tests-20261001.log`，包含无旧批准权限字符串时采用服务端投影、对象拒绝隐藏按钮、晚到允许结果不覆盖新拒绝。`npm --prefix tiny-platform-ui run type-check` 最终通过，日志 `/tmp/pbac-projection-final-typecheck-20261001.log`。本批没有生产 DDL。

第十八批最终部署验证：完整 dev-stack 通过（独立 9011/5181、真实 SpringLiquibase/应用启动、平台模板、认证 Tier1 与前端健康；Tier2 未启用），日志 `/tmp/pbac-projection-stack-20261001.log`。boot JAR SHA256 `1fe42e942a11b5fe637e1cd5ad8d19cff6b9f7593a806e3746cb43c1ea90da20`。standard_cluster 两节点各 50 项业务测试及同库双向撤权均通过，日志 `/tmp/pbac-projection-cluster-20261001.log`，载荷 SHA256 `f982d9cd2f60e3a18f4f5f8669ad85dcd4658872ba5a2b6e5884ad0db61a317b`；自有资源清理成功。未替换主业务部署或激活其授权策略。


## 第十九批：策略一致的审批详情与真实载体门禁（2026-10-01）

新增 GET `/platform/role-assignment-requests/{id}`，独立执行点 `role-approval.detail` 复用读取动作和对象查询谓词；`QueryAuthorization` 携带不可替换的 invocation，repository 校验详情 ID 与计划绑定相同。直接 ID 访问不能绕过列表范围，隐藏对象与不存在对象使用相同业务错误。HTTP AuthorizationManager/元数据、应用事务、审计 ID、前端 API/详情弹窗同批接入，前端重新请求授权后的详情，不拿列表缓存冒充详情。身份/版本切换会关闭并清理详情，晚到请求不得恢复旧对象。

新增 285 号接口 carrier/requirement 迁移并接入 master；迁移前强制确认唯一启用的平台读取权限，不能无声跳过。真实 SpringLiquibase 夹具验证精确路径、平台边界、权限引用和重复执行；完整 dev-stack 在实际库执行该 changeset（Run: 1），载体数由 396 增至 397，应用启动、认证 Tier1、前端健康检查通过。日志 `/tmp/pbac-detail-stack-20261001.log`；Tier2 未启用。

定向后端最初 72 项通过（实际服务 52、service 9、HTTP 元数据 6、real-controller 5）；加入迁移验证后实际服务最终 53 项通过，日志 `/tmp/pbac-detail-tests-20261001.log`、`/tmp/pbac-detail-final-tests-20261001.log`。前端最终 12 项及类型检查通过，日志 `/tmp/pbac-detail-final-ui-tests-20261001.log`、`/tmp/pbac-detail-final-typecheck-20261001.log`。Ant Design 插槽泛型暴露的类型错误已修复为详情函数接收 ID。

真实库全量 Controller/API 漂移门禁先暴露 E2E profile 缺少 PBAC stored-time-zone；已在 E2E profile 明确配置与其 JDBC 一致的 Asia/Shanghai，不增加未知时区默认回退。重跑 1 项真实库门禁通过，日志 `/tmp/pbac-detail-controller-drift-final-20261001.log`，该门禁包含真实完整应用上下文启动。最终后端 package 与前端生产构建均通过，日志 `/tmp/pbac-detail-package-20261001.log`、`/tmp/pbac-detail-ui-build-20261001.log`。最终 boot JAR SHA256 `2ff518383941b60a3b76c03c137cd04af5599541c940137c63be907a3840e428`；已逐字节核对封装的 E2E profile 和 285 migration 与验证源码一致。UI dist 共 204 文件，按排序相对路径及逐文件 SHA256 生成紧凑 JSON 的摘要为 `d20dbab83fec4949005e91e5ee0b4f92899dc83fd144dbb9b3a57bf6573d323b`。

standard_cluster 两节点各 53 项真实服务/迁移场景及同库双向撤权通过，日志 `/tmp/pbac-detail-cluster-20261001.log`，载荷 SHA256 `035807e0b770fd16a0ded28c212207c11992437b05c07096a99a4d525352094a`；自有资源清理成功。主业务部署未替换，不把探针验收写成全平台正式切换。

同日主库聚合盘点：2 条 USER/TENANT/ACTIVE 分配、7 条 ALL/READ 数据范围、user_unit 0 行、role_hierarchy 0 行、role_permission 205 行，pbac_policy_head 尚不存在。可重复命令 `python3 deploy/standard_cluster/inventory-pbac-authority.py`，初始采样 `/tmp/pbac-authority-inventory-20261001.json`。这是非原子只读聚合盘点，不包含个人身份数据；切换时须停写/重新校验，不把当前零人员关联推断为未来不需 Workforce 能力，也不把不存在 PBAC 表的主库当成已迁移。


## 第二十批：工作流任务对象级执行授权（2026-10-01）

新增 `workflow:task:complete` / `workflow-task.complete`，与 task claim 独立。完成 PEP 在自有 REPEATABLE_READ 事务中锁定当前 `ACT_RU_TASK` 行，要求当前主体属于活动租户、是有效且未挂起任务的 assignee；可信 task facts、当前租户角色授权来源、策略 release 与 Camunda 命令在同一事务/授权围栏中。完成用例的变量校验、平台流程拒绝状态更新、实例终止、常规任务完成及业务请求收尾均由 PEP callback 包围；上下文来自被锁定行，非请求值。拒绝/完成 endpoint 使用精确 HTTP metadata 和 AuthorizationManager admission，不再经过旧 `workflow:instance:control` 注解；claim/complete 均移除响应缓存幂等注解，避免重放缓存跳过当前对象授权。

新增 287 Liquibase changeset，为平台/租户分别创建完成 permission 和唯一 carrier requirement，不从旧权限回填 `role_permission`。真实 MySQL suite 12 项通过，包含 claim 原有授权来源/策略/撤权/时效用例、completion 独立授权、错 assignee 与 DENY 拒绝且不调用引擎写、迁移重复执行及不自动赋权。采用真实 MySQL、SpringLiquibase 与 JDBC 事务；Camunda TaskService 使用同库 JDBC mutation double，尚不是真实 Camunda Engine 生命周期端到端测试。HTTP 元数据 3 项和 ProcessController 21 项通过；`mvn -pl tiny-platform-boot -am -DskipTests compile` 通过。工作区基线含既有未提交改动。

限制：PBAC-09 仍未完成。任务/实例列表、定义/历史查询、启动/挂起/激活/删除、部署/租户管理和导出入口仍使用工作流粗粒度 Guard、导出权限字符串及 `@DataScope`；它们不能由 claim/complete 用例代表。导出异步任务的执行器重启恢复必须捕获并重新校验当前主体授权，下载必须重新校验任务资源，数据提供器查询要支持策略下推/字段投影。尚未运行本地 dev-stack、SpringLiquibase 全量启动或 standard_cluster 新 PBAC 载荷验收；主集群未变更。


## 第二十一批：真实 Camunda 完成链修复与部署验收（2026-10-01）

纠正第二十批 callback 闭环的证据边界：原测试中的 TaskService 是 JDBC double，Controller/adapter 组合未被真实引擎覆盖；本批发现并修复完成回调再次调用 `completeTask` 导致递归进入 PEP、自有事务检查失败的问题。新增仅在当前线程/授权事务回调有效的 `WorkflowTaskCompletion`，绑定唯一任务且只能完成一次；Controller 直接调用该命令。完成上下文现在通过当前锁定的流程定义取得真实 key，并拒绝缺失/跨租户定义，避免空 key 跳过业务变量校验。授权拒绝传播为 AccessDenied，不再被 Controller 统一包装成 400。

`WorkflowTaskClaimPbacMySqlIT` 扩展至 19 项，其中真实 Camunda 场景在临时 MySQL 库部署 BPMN，验证认领审计失败后 assignee 回滚、成功认领、引擎完成后业务行写入失败时两者一起回滚、重试成功时一起提交。内部调用与 HTTP admission 统一要求 TENANT scopeType、scopeId 与 activeTenantId 一致，缺失或错配作用域均在引擎写之前拒绝。其余场景包括真实 Controller + adapter + PEP 的组合、过期回调/重复执行拒绝、缺失及跨租户定义拒绝。业务服务在该场景中仍使用写入真实业务探针表的 test double；这不是全部真实业务监听器、平台域流程或 HTTP 登录端到端验收。数据源沿用应用 READ_COMMITTED 连接配置，PEP 显式使用 REPEATABLE_READ；未关闭 Camunda 隔离级别检查。MySQL 元数据查询限定当前临时库，避免探测到其他库的 Camunda 表而跳过建表。RR 下引擎并发容量/死锁重试仍需专项验证。

本地命令 `mvn -pl tiny-platform-boot -am -Dtest=WorkflowTaskClaimPbacMySqlIT,ProcessControllerTest,TenantBusinessHttpMetadataTest -Dsurefire.failIfNoSpecifiedTests=false test`：19 + 21 + 3 共 43 项通过；日志 `/tmp/pbac-real-engine-tests.log`。代码基线 SHA `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b` 加既有及本批未提交变更，不能称为干净 HEAD 全绿。

完整部署验证命令 `OAUTH_PORT=9011 FRONTEND_PORT=5181 FORCE_START_OAUTH_SERVER=1 FORCE_START_FRONTEND=1 bash scripts/platform/verify-platform-local-dev-stack.sh`：退出码 0，重新构建不可变 boot JAR、实际启动应用并执行 286/287 changeset、认证 Tier1、前端 HTTP 健康检查通过。日志 `/tmp/pbac-workflow-dev-stack-20261001.log`；应用日志 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.0DQCqw`。Tier2/浏览器业务流程未运行；不以健康检查替代业务权限验收。

新增 `WorkflowTaskPbacClusterProbe` 和 `verify-pbac-business.py --workflow-only`，复用限定本次随机数据库命名空间的账号、临时 Pod 与清理协议，将同一编译载荷发送到 standard_cluster 两个节点，运行真实工作流/MySQL 场景。最终两个节点 tiny-aio / tiny-worker-01 各 19 项全部通过，退出码 0，自有 Pod、Secret、账号和数据库清理确认成功；独立库场景不证明跨节点共享任务竞争或工作流会话失效传播，不能复用审批同库撤权证据冒充。

最终工作流集群载荷 SHA256 `528f1456e89bfa566709c8040161354122ea2a1df50682046a9a19aceae33302`；日志 `/tmp/pbac-workflow-cluster-20261001.log`。本批 boot JAR SHA256 `d06b3fb53d03e81f853a0315188c729c436ecdc7786ae2c42642e12a44ebe765`。PBAC 文档专项检查通过（32 份）；当前态启发式扫描退出码 0、仍列出 3 条需人工判断的既有命中，不把扫描成功写成零命中。主集群业务部署及策略未切换。


## 第二十二批：任务列表 SQL 策略下推与分页（2026-10-01）

迁移 `GET /process/tasks` 到 `workflow:task:read` / `workflow-task.list`。删除该入口的旧 WorkflowAccessGuard 注解和 adapter 的无界 Camunda TaskQuery；内部调用同样经过 `WorkflowTaskQueryExecutor`。主体和作用域来自当前认证与 TenantContext，客户端只能传搜索条件和分页，不能提供授权 tenant/subject。发布、当前来源和任务查询由自有事务包围；查询必须具备当前读取授权来源与 ALLOW 策略，DENY/UNKNOWN 使用统一 SqlPolicyQueryCompiler 下推。固定租户谓词与用户筛选只做交集，count/page 共用谓词及稳定排序；size 上限 200。不支持的字段/义务仍拒绝编译，不退回内存过滤或旧权限放行。

派生列将 Camunda 大写物理列映射到代码所有的小写安全绑定，不放宽编译器标识符限制。租户内引擎行使用 FOR SHARE 当前读取，保护计数/分页直到响应事务提交；真实 MySQL 并发用例验证转派等待提交、随后旧主体查询不再返回该任务。该锁范围与 count 全量扫描成本尚未做容量验收，不能据此宣布性能预算满足。事务仍受授权来源有效期/提交新鲜度限制。共享来源围栏新增 `SourceRejected`（IllegalStateException 子类）区分“无当前授权来源”与数据库/装配错误，任务查询将前者映射为权限拒绝。

API 直接切换为 `WorkflowTaskQuery` 与 `WorkflowTaskPage(content,totalElements,number,size)`，不提供数组或 `assignee=*` 兼容接口。Vue API/任务页同步服务端分页和筛选，删除客户端全量过滤/排序、错误的已完成运行任务筛选；任务自处理判断使用稳定用户 ID。身份/作用域/权限版本变化清理数据和详情，请求代次防止晚到旧响应恢复数据，组件销毁后不再恢复刷新。对象 allowedActions 投影、真实历史任务页及完整动态策略信号仍不属于本次已验证能力。

288 迁移登记独立读取 permission、精确 endpoint 与 requirement，覆盖已有租户/平台载体，不从旧角色复制授予；平台载体登记不表示平台执行器已支持该租户查询入口。真实 SpringLiquibase 夹具验证重放及不自动赋权。首轮完整 dev-stack 实际执行 288（应用日志 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.EaCR3g`），后续最终制品复验另记。主集群策略和业务部署未切换。

本地定向命令 `mvn -pl tiny-platform-boot -am -Dtest=WorkflowTaskClaimPbacMySqlIT,ProcessControllerTest,TenantBusinessHttpMetadataTest -Dsurefire.failIfNoSpecifiedTests=false test`：25 + 21 + 4 共 50 项通过，日志 `/tmp/pbac-task-query-tests.log`。新增真实 Controller/adapter/PEP 组合的 DENY/未知事实、筛选参数化、分页/count、撤权、过期、外部事务拒绝与并发转派场景；真实 Camunda 生命周期中也查询实际引擎表。夹具仍包含测试时钟和部分业务服务替身，不称全浏览器 E2E。

前端 `npm --prefix tiny-platform-ui run test:unit -- src/api/process.test.ts src/__tests__/module-pages/Task.test.ts`：18 项通过，覆盖服务端总数、分页请求、晚到响应拒绝，日志 `/tmp/pbac-task-query-ui-tests.log`。`npm --prefix tiny-platform-ui run type-check` 和 `run build-only` 均通过，日志 `/tmp/pbac-task-query-typecheck.log`、`/tmp/pbac-task-query-ui-build.log`。代码为基线 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b` 加未提交工作区变更，不表示干净 HEAD 全绿。

共享来源回归 `mvn -pl tiny-identity-access-jpa -am -Dtest=JdbcTenantRoleGrantReaderMySqlIT -Dsurefire.failIfNoSpecifiedTests=false test`：10 项通过，日志 `/tmp/pbac-task-query-source-tests.log`。最终前端 `npm --prefix tiny-platform-ui run build`（含 type-check）及上述 18 项测试通过；刷新后已不可见对象和失败请求会清理旧详情。

最终 `python3 deploy/standard_cluster/verify-pbac-business.py --workflow-only`：tiny-aio 与 tiny-worker-01 各 25 项通过，退出码 0；自有 Pod/Secret/数据库账号/数据库均清理确认。载荷 SHA256 `e0aa5b85f1a28a40bb193d49bd407dc80c34eed09e7e5b743a325a0432f2b881`，日志 `/tmp/pbac-task-query-cluster-20261001.log`。这是每节点隔离库的工作流查询/执行场景及库内竞争，不是两节点共享同一任务转派、真实登录/BFF 或主部署切换验收。

最终 boot JAR SHA256 `045d59291955c643aebc6038549ac5aedb4aac656bef729cda3cc4159ccb1171`。完整 dev-stack 复验退出码 0，实际启动最终制品、认证 Tier1 和前端健康检查通过（Tier2 未启用）；日志 `/tmp/pbac-task-query-stack-20261001.log`，使用 9011/5181 独立端口；正式平台/租户策略转换、全入口清零、导出和全容量/故障场景继续按任务清单记账，本批不宣布 PBAC-09 或 PBAC-13 完成。


## 第二十三批：删除实例任务读取旁路（2026-10-01）

删除 `GET /process/instance/{instanceId}/tasks`、ProcessEngineService/getInstanceTasks、Camunda adapter 未限定租户的 TaskQuery 与前端 instanceApi.getTasks。未新增旧 URL 转发或数组响应兼容层。实例弹窗改用统一 `/process/tasks`，携带 processInstanceId/page/size 意图筛选，应用 PEP 与 SQL 策略继续限定当前租户和可读任务；已获准查看流程实例不代表获准读取其全部任务。增加服务端分页总数、切换实例/关闭弹窗/身份权限变化后的请求代次控制，丢弃晚到旧结果；变更任务的晚到成功响应也不能重开已失效弹窗。

新增 289 changeset，只删除旧路径 GET 的 api_endpoint_permission_requirement 和 api_endpoint，保留统一任务读取载体、其他 method 及原有 role_permission。真实 SpringLiquibase 用例覆盖重复执行、平台/租户旧载体清理及不改变授权关系。实例 ID 的缺失/跨租户/不匹配查询均不能扩大 SQL 读取范围；不存在与仅属于外租户实例返回相同空页。

后端 `mvn -pl tiny-platform-boot -am -Dtest=WorkflowTaskClaimPbacMySqlIT,ProcessControllerTest,TenantBusinessHttpMetadataTest -Dsurefire.failIfNoSpecifiedTests=false test`：27 + 22 + 4 共 53 项通过，日志 `/tmp/pbac-instance-task-tests.log`。新增 MVC 映射测试确认旧 URL 无 Controller（standalone MockMvc 404，非完整生产过滤链状态码承诺），真实 MySQL 组合覆盖实例筛选和迁移。前端 `npm --prefix tiny-platform-ui run test:unit -- src/api/process.test.ts src/api/processIdempotency.test.ts src/__tests__/module-pages/Instance.test.ts`：17 项通过，日志 `/tmp/pbac-instance-task-ui-tests.log`。组件测试通过真实点击/分页事件验证统一查询、总数与权限变化后晚到响应丢弃；Ant Design 按钮替身传递原生事件以覆盖 .stop 修饰符，不通过内部组件变量驱动操作。

工作区基线 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b` 加未提交变更；本批仍仅迁移任务读取，不表示流程实例/定义/历史、导出、平台域工作流或全平台正式切换完成。

真实库 Controller/载体漂移门禁首次暴露 Camunda 禁用时 WorkflowTaskPbacConfiguration 仍被根组件扫描加载的问题。移除其组件扫描入口，仅由有 ProcessEngine/启用条件的 WorkflowAutoConfiguration 导入（保留 @Bean 注册，无业务授权 fallback）。自动配置回归 3 项验证启用时三个 PEP 装配、禁用时不装配，以及扫描 adapter 包不能意外激活配置。最终后端定向合计 56 项通过；同一命令增加 `WorkflowAutoConfigurationTest`，日志仍为 `/tmp/pbac-instance-task-tests.log`。`bash scripts/platform/verify-api-endpoint-controller-drift.sh` 重跑通过，1 项真实 MySQL/完整 Spring 上下文测试，日志 `/tmp/pbac-instance-task-controller-drift.log`；该 E2E profile 关闭 Camunda，不把此门禁外推为引擎业务执行验收。前端最终 `npm --prefix tiny-platform-ui run build`（含类型检查）通过，日志 `/tmp/pbac-instance-task-ui-build.log`。

最终 `OAUTH_PORT=9011 FRONTEND_PORT=5181 FORCE_START_OAUTH_SERVER=1 FORCE_START_FRONTEND=1 bash scripts/platform/verify-platform-local-dev-stack.sh` 退出码 0：重建启动最终制品、认证 Tier1 与前端健康检查通过（Tier2 未启用），日志 `/tmp/pbac-instance-task-stack-20261001.log`。289 已在首轮真实应用启动执行成功，日志 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.yEgvrR`；最终装配复验应用日志 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.TLllkP`。最终 boot JAR SHA256 `b96fb0d3c28ef2d19947da019c79ecdbe46ca8b2feff2ece042fc5327bcd559d`。

最终 `python3 deploy/standard_cluster/verify-pbac-business.py --workflow-only`：两个节点各 27 项通过，退出码 0，临时 Pod/Secret/账号/数据库清理成功。载荷 SHA256 `f2169257ba721063c77cb8801264389d3120da20658b12ad305151a79eab074b`，日志 `/tmp/pbac-instance-task-cluster-20261001.log`。仍为节点隔离业务夹具，不是主业务部署或策略切换；无新的全平台完成声明。PBAC 文档专项检查与 `git diff --check` 通过。

## 第二十四批：一次性转换前的关系快照与漂移对账（2026-10-01）

新增 `scripts/platform/pbac/authority_snapshot.py`、`deploy/standard_cluster/snapshot-pbac-authority.py`：对白名单 9 张来源表在单个 READ ONLY / REPEATABLE READ 一致快照内读取关系与有效期；验证所有表存在且使用 InnoDB，拒绝部分输出、重复主键、未知字段和摘要不匹配。读取字段不含姓名、密码、令牌；明细仍含敏感主体 ID，因此只写独占创建的 0600 文件且拒绝覆盖。输出摘要/count 不打印身份或关系明细。比较工具按主键报告新增/删除/变更数量，对跨环境/库快照拒绝比较；发现漂移时 CLI exit 1。

该工具是来源证据准备，不生成策略、不把旧范围枚举转成 ALLOW、不停写、不变更集群。身份安全状态、租户生命周期、RBAC3 约束、执行点、队列、策略等价及停写证据明确不在快照覆盖内，输出始终 `cutoverReady=false`；哈希一致不能充当无扩权证明或切换许可。当前仍缺显式转换映射、执行/恢复工具与全入口切换验收。

`python3 -m unittest discover -s scripts/platform/pbac -p 'test_*.py'`：9 项通过（含原 inventory 用例）。`python3 scripts/platform/pbac/verify_authority_snapshot_mysql.py`：本机真实 MySQL 自有随机库验证 SQL、稳定快照、撤权变化、删除变化，全部通过并清理数据库；该脚本只写合成数据，不读取 standard_cluster 明细。未改业务代码或 changeset，本批未重跑应用构建/启动；上一批制品证据不扩大为本批工具集群验收。

standard_cluster 现有脱敏汇总盘点成功：USER/TENANT/ACTIVE 分配 2、ALL/READ 数据范围 7、role_permission 205、user_unit 0、role_hierarchy 0，盘点列出的 PBAC/人员目标表未出现。仍为非原子汇总，不能替代转换快照。

详细集群快照导出被自动审批拒绝，理由为敏感授权关系导出到本地目的地尚无明确授权；未绕过拒绝，已向用户请求针对 `/tmp/pbac-authority-20261001-a.json` 和 `b.json` 的明确授权。详细快照集群验证尚未完成，主业务部署未切换。本批为现有基线加未提交工作区变更，不宣称 PBAC-12/13 或整体迁移完成。

## 第二十五批：任务来源撤权的统一拒绝语义（2026-10-01）

`WorkflowTaskClaimExecutor` 与 `WorkflowTaskCompletionExecutor` 在自有事务退出后，仅将 `JdbcTenantRoleGrantFence.SourceRejected` 映射为 `AccessDeniedException`。此前该来源拒绝会穿过适配器，被 Controller 的通用 catch 转为普通 400；现在沿已有权限异常路径传播，与查询执行器保持一致。未改变当前来源读取、事务围栏、租户隔离或引入旧授权 fallback；数据库连接/事务/新鲜度错误不冒充“无权限”。

补强领取撤权用例，经实际 Controller/adapter/PEP 验证权限异常；新增完成撤权用例，保留原认证上下文、撤销 role_assignment 后调用实际 Controller，验证权限异常、未完成引擎任务、未调用业务服务且数据库任务仍存在。该组合不是完整 Servlet 过滤链 HTTP 状态码验收。

定向命令：`mvn -pl tiny-platform-boot -am -Dtest=WorkflowTaskClaimPbacMySqlIT,ProcessControllerTest,TenantBusinessHttpMetadataTest -Dsurefire.failIfNoSpecifiedTests=false test`，28 + 22 + 4 共 54 项通过，日志 `/tmp/pbac-revocation-denial-tests.log`。首轮沙箱运行因 JDBC 连接受限未完成，获工具权限后重跑成功，不将首轮环境失败记为代码问题。未改 schema/seed/前端，本批不重复宣称 SpringLiquibase 升级或前端交付；未重建部署主业务制品。

重新运行入口文本 inventory：738 处命中，其中 PreAuthorize 283、DataScope 32、Scheduled 17；扫描含注释和类级映射，不能当成独立接口数量或运行态 PEP 覆盖证明。PBAC-01 的动作预算与完整入口登记继续未闭合。来源快照工具 9 项测试、32 份 PBAC 文档检查通过。

`python3 deploy/standard_cluster/verify-pbac-business.py --workflow-only` 最终退出码 0：tiny-aio 与 tiny-worker-01 各 28 项通过，自有临时资源清理完成；日志 `/tmp/pbac-revocation-denial-cluster-20261001.log`，载荷 SHA256 `c9402528e7d82c7ae2513ca6e2b02abc4ae289543b7463077a90f1e3f7bc7d11`。使用当前编译类及独立合成数据，不导出主库授权关系；仍为每节点隔离夹具，不是主业务切换或跨节点共享同一任务并发验收。基线加未提交工作区变更，无干净 HEAD 全绿声明。

## 第二十六批：实例挂起／激活的应用级 PBAC（2026-10-01）

新增 `WorkflowInstanceMetadata`，登记独立的 `workflow:instance:suspend`、`workflow:instance:activate` 与最终执行点；事实 schema 只使用当前主体 ID、引擎根执行的流程定义 ID 和挂起状态。`WorkflowInstanceStateExecutor` 在自有 RR 事务内读取当前策略、授权来源并锁定 ACT_RU_EXECUTION 根行；当前 TENANT 主体、租户一致性、根执行身份和前置状态均强制检查。每次请求重新授权，挂起只接受 active，激活只接受 suspended；未知状态、子执行、跨租户和无当前来源拒绝。引擎命令、审计、新鲜度与提交在同一事务边界，拒绝加入外部事务。

Camunda adapter 的两个状态方法改为调用 PEP，内部调用不再直接绕过授权。精确 POST HTTP metadata 接入现有 admission manager；两个 Controller 方法删除旧 WorkflowAccessGuard 注解及响应幂等缓存，保留权限异常传播。前端对应 API 删除幂等响应请求配置，URL/请求体不变，不提供旧动作 alias 或旧 Guard 回退。重复同方向操作会重新检查状态并拒绝，不重放旧成功结果。

追加 290 changeset 及 master include，为已有租户和平台载体登记两项独立权限和 requirements，不复制旧 role_permission。平台载体存在不表示本执行器支持 PLATFORM 作用域；该执行器明确 tenant-only。迁移夹具覆盖初次执行和重复执行、不自动赋权；完整新租户初始化和全范围转换仍依赖 PBAC-12/13，不把本批视为全平台切换。

后端最终 `mvn -pl tiny-platform-boot -am -Dtest=WorkflowTaskClaimPbacMySqlIT,WorkflowAutoConfigurationTest,ProcessControllerTest,TenantBusinessHttpMetadataTest -Dsurefire.failIfNoSpecifiedTests=false test`：35 + 3 + 22 + 5 共 65 项通过，日志 `/tmp/pbac-instance-state-tests.log`。新增场景覆盖专属授权、撤权、DENY、跨租户、子执行、未知状态、缺失身份/不匹配及平台作用域、外部事务拒绝、审计失败、引擎命令后到期回滚、两个并发挂起竞争。真实 Camunda 验证流程及待办挂起、再激活并继续完成任务；合成并发夹具证明第二个请求等待根行锁后读取新状态，不双重调用引擎，不外推为所有引擎并发事件验收。

前端 API/实例页 17 项测试通过：`npm --prefix tiny-platform-ui run test:unit -- src/api/processIdempotency.test.ts src/api/process.test.ts src/__tests__/module-pages/Instance.test.ts`，日志 `/tmp/pbac-instance-state-ui-tests.log`；`npm --prefix tiny-platform-ui run build`（含类型检查）通过，日志 `/tmp/pbac-instance-state-ui-build.log`。

完整 `OAUTH_PORT=9011 FRONTEND_PORT=5181 FORCE_START_OAUTH_SERVER=1 FORCE_START_FRONTEND=1 bash scripts/platform/verify-platform-local-dev-stack.sh` 退出码 0，日志 `/tmp/pbac-instance-state-stack-20261001.log`。实际应用启动在 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.A7FHbM` 中确认 290 两条 changeset 成功；后端启动、认证 Tier1 与前端健康通过，Tier2 未启用。boot JAR SHA256 `242e8e8cd922a842af885ee0bff7abd2e70e2334f50ccf0f2586b6d8761b0594`。`bash scripts/platform/verify-api-endpoint-controller-drift.sh` 通过，日志 `/tmp/pbac-instance-state-controller-drift.log`，其关闭 Camunda 的测试 profile 不代替真实引擎测试。

源码复扫 736 处注解文本命中（PreAuthorize 281、DataScope 32、Scheduled 17）；不是独立入口数。实例列表仍返回旧查询/变量投影，启动、删除、定义/历史及导出尚未迁移，前端 allowedActions 与全量动态信号未闭合。此批不宣布 PBAC-09/13 或整体迁移完成；工作区为既有基线加未提交变更。

standard_cluster 最终 `python3 deploy/standard_cluster/verify-pbac-business.py --workflow-only` 退出码 0；tiny-aio 与 tiny-worker-01 各 35 项通过，自有 Pod/Secret/账号/数据库清理确认。载荷 SHA256 `11b2fe2df539bdb8234bac4953852d966166d0dd51ea2f93a294c8c66a436846`，日志 `/tmp/pbac-instance-state-cluster-20261001.log`。这是每节点独立数据库的当前编译代码和合成业务验收，未执行主库明细导出、主部署切换或跨节点共享同一实例竞争；正式转换与整体迁移继续按任务清单阻断。文档专项及 `git diff --check` 通过。

## 第二十七批：运行实例及历史读取统一策略查询（2026-10-01）

新增 `WorkflowInstanceQuery/Page` 与 `WorkflowHistoryQuery/Page`，以及实例、历史查询执行器。`GET /process/instances`、`/process/history/instances`、`/process/history/tasks` 改为精确 HTTP metadata + 应用级 PBAC；删除旧注解、adapter 的无界引擎 list 和 Map 拼装。运行实例仅查询当前租户根执行，按引擎定义归属校验并排除未知状态；独立读取动作的当前 grants/policy、固定租户与意图筛选在 count/page 前共同下推，稳定排序和分页预算与来源新鲜度受执行器约束。

列表 DTO 不含流程变量，删除逐实例 `getVariables` 读取；历史 DTO 不含变量、业务载荷或删除原因。历史实例的 actor 属性来自 START_USER_ID_，历史任务来自 ASSIGNEE_；两类历史资源使用独立动作，不从运行实例或任务读取权限推导。历史查询保留历史定义 ID/key，不 join 当前流程定义，从而不因定义删除而丢失可授权的历史记录。历史实例区分正常完成与终止；界面“已结束”查询映射 ended=true，不冒称全部正常完成。

实例页与 TS/API 同步分页契约，删除旧数组/字段别名归一化与租户目录预载；当前租户来自后端认证上下文，客户端筛选只收窄。页面按服务端总数分页；身份、作用域、权限版本变化清理实例、详情和选择并重新加载，请求代次及销毁标识阻止晚到旧响应恢复。历史读取同样使用服务端分页。配置化字段义务仍不在本批支持子集内，不以固定摘要 DTO 宣称 PBAC-08 全部完成。

新增 291/292 changeset 及 master include：为现有租户和平台载体登记运行实例读取与两个历史读取动作，替换精确 requirements，不复制旧角色授权。平台载体登记不表示 tenant-only 执行器支持 PLATFORM。

本地定向后端 41 + 22 + 7 + 3 共 73 项通过，命令为 `mvn -pl tiny-platform-boot -am -Dtest=WorkflowTaskClaimPbacMySqlIT,WorkflowAutoConfigurationTest,ProcessControllerTest,TenantBusinessHttpMetadataTest -Dsurefire.failIfNoSpecifiedTests=false test`，日志 `/tmp/pbac-history-tests.log`。真实 Camunda 夹具启用 full history，并显式携带主体 7、租户 1 的引擎认证，不关闭 tenant check；验证真实运行实例摘要、完成后的历史实例和历史任务。其他真实 MySQL 场景覆盖 SELF 条件、跨租户/子执行/未知事实、分页/count、撤权、独立历史权限、被删除定义的历史可读性、参数化过滤和无角色授予回填。历史参数旧测试与引擎缺失租户认证问题已修正后重跑通过。

前端 API/实例页 21 项通过，日志 `/tmp/pbac-history-ui-tests.log`；生产构建及类型检查通过，日志 `/tmp/pbac-history-ui-build.log`。新增真实交互回归覆盖运行分页、结束历史查询、总数和权限变化后的旧响应丢弃。集群及启动证据待本批后续验证记录，不把本地通过写作整体验收完成。

第二十七批后续验收：完整 dev-stack 退出码 0，日志 `/tmp/pbac-instance-history-stack-20261001.log`；实际应用日志 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.XquzQ4` 确认 291、292 两类历史读取 changeset 全部成功。boot JAR SHA256 `c0bfcd65892eaf6c4ba6062dccbea541bd787b288e00621a729fd90ee74d84d2`；认证 Tier1 与前端健康通过，Tier2 未启用。真实库 Controller/载体门禁退出码 0，日志 `/tmp/pbac-history-controller-drift.log`。

`python3 deploy/standard_cluster/verify-pbac-business.py --workflow-only` 退出码 0：tiny-aio、tiny-worker-01 各 41 项通过，临时 Pod/Secret/账号/数据库清理成功。载荷 SHA256 `27bfbb4e9a95a1a3ae45b69b938639ea7fbb522d8de7bed962885ca86a56addb`，日志 `/tmp/pbac-history-cluster-20261001.log`。仍为两节点各自隔离合成数据夹具，不是主业务部署或策略转换。后续删除链变更不包含在此载荷和 JAR 证据内，须另行验证。

## 第二十八批：实例删除与任务拒绝的独立授权（2026-10-01）

新增 `workflow:instance:delete` / `workflow-instance.delete`，复用当前实例事实与来源围栏；普通删除要求自有事务、当前 TENANT 主体、根执行归属和合法状态，再执行引擎删除。Controller 与 adapter 删除旧 Guard 和直接 runtimeService 调用，前端/API 删除响应幂等配置，每次请求重新授权。293 changeset 登记独立 DELETE 载体，不从旧实例控制或任务完成授权复制授予。

任务拒绝不再调用裸 `ProcessEngineService.deleteInstance`，改用 `WorkflowTaskCompletion.terminateInstance()`：命令只在当前线程的授权回调有效，绑定原任务的实例、主体和租户，只能消费一次；在同一事务内额外检查实例删除来源及策略。任务完成权限不蕴含删除整个流程的权限。终止失败或重复消费会标记回滚且不能被业务回调吞掉后返回成功。业务写入失败与引擎删除共同回滚，流程历史保留。普通实例删除仍禁止外部事务，只有包内任务命令拥有受约束的同事务组合入口。

本地后端定向 45 + 22 + 7 + 3 共 77 项通过，日志 `/tmp/pbac-instance-delete-tests.log`；前端 API/实例页 21 项通过，日志 `/tmp/pbac-instance-delete-ui-tests.log`。覆盖独立删除权限缺失、撤权、跨租户、命令逃逸、终止后业务失败回滚及吞异常不能提交。真实 Camunda 验证终止后运行实例/任务消失，历史状态保留；本地引擎两参数 deleteProcessInstance 使用 internallyTerminated，已按本地源码修正断言为 INTERNALLY_TERMINATED，历史投影将内部/外部终止均标为 terminated。

完整 dev-stack 退出码 0，日志 `/tmp/pbac-instance-delete-stack-20261001.log`；实际应用日志 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.IhOsBJ`，最终 boot JAR SHA256 `1a7a5234ea3c68580908de68925e2a56269e8c7d33ff3f2f54242c3e6ddb8efc`。认证 Tier1 与前端健康检查通过（Tier2 未启用）；集群与载体检查结果另补，主业务未切换。

第二十八批后续验收：Controller/载体真实库门禁退出码 0，日志 `/tmp/pbac-instance-delete-controller-drift.log`。standard_cluster 的 tiny-aio、tiny-worker-01 各 45 项通过，运行器退出码 0，临时 Pod/Secret/账号/数据库全部清理；载荷 SHA256 `9a1e13bd7b37c4fa2a93e307b50221265133e9af7d2ef0c0654e0307dac74ce8`，日志 `/tmp/pbac-instance-delete-cluster-20261001.log`。这是双节点隔离夹具验收，主业务仍未切换。

## 第二十九批：流程启动事务 PEP 与 BPMN 权限表达式退役（2026-10-01）

新增 WorkflowDefinitionMetadata 与 WorkflowProcessStartExecutor：当前 TENANT 身份、来源围栏和策略发布围栏内锁定租户下最新可用定义，以确定的 definition ID 启动引擎，不在执行时按 key 再解析。命令绑定线程和事务、只能消费一次，失败不能被业务回调吞掉后提交；临时引擎认证使用可信用户和租户，并恢复之前的认证。真实引擎验证启动人历史归属及启动后业务失败整体回滚。

ProcessEngineService 删除传入任意租户的 startProcessInstance，改为 executeProcessStart 授权回调；Controller 内申请创建、引擎启动、关联实例共用事务，删除旧 Guard、响应幂等缓存与 markStartFailed 非原子补偿。前端启动契约同步移除响应幂等缓存。客户端 tpBusinessRequestId 不作为关联真相源；平台业务变量中的 tpProcessKey、tpWorkflowStatus、tpStartedBy 由服务器覆盖。294 changeset 只登记动作和 HTTP 载体，不复制历史角色授权。

删除 ProcessModelRuntimeBusinessAccessService 及其 workflow:* 放行；BPMN 业务校验拒绝 tp:startPermission/approvePermission/managePermission，模板停止生成这些字段，权限解析 DTO 与旧测试移除。候选角色、表单和连接器格式校验仍是业务校验，不能替代 PBAC。历史 BPMN 权限约束须通过显式离线策略转换保留，不能直接忽略或自动广泛授权；主业务切换仍受 PBAC-12 转换验收约束。

Camunda 独立 smoke 使用其自有部署的引擎基础设施接口；模板运行测试明确为引擎/业务变量测试，不冒充业务授权验收。最终应用级授权由真实 MySQL/Camunda 夹具承担。TENANT 执行器拒绝 PLATFORM，平台流程授权尚未完成。

本地定向后端 90 项通过（48 个真实 MySQL/Camunda 场景、19 Controller、7 metadata、3 自动配置、1 adapter、5 BPMN 校验、6 业务变量、1 模板运行），日志 `/tmp/pbac-start-final-tests.log`。新增真实引擎启动回滚夹具曾与历史权限主键冲突，修正后全量重跑通过。前端 API、实例页、草稿页 36 项通过，日志 `/tmp/pbac-start-ui-cleanup-tests.log`；生产构建与类型检查通过，日志 `/tmp/pbac-start-ui-build.log`。独立模板包测试不在当前 vitest include 内，36 项不包含该文件；草稿页测试实际覆盖生成模板业务元数据。启动、载体及集群证据另补，不宣称整体完成。

第二十九批后续验收：完整 dev-stack 退出码 0，日志 `/tmp/pbac-process-start-stack-20261001.log`，真实应用日志 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.dspmxB` 确认 294 changeset 成功；boot JAR SHA256 `0235906887c1731f8244204250e3f64095193ca9d58b04a3e1c1ceb3a07eb514`。认证 Tier1 与前端健康通过，Tier2 未启用。真实库 Controller 载体门禁退出码 0，日志 `/tmp/pbac-start-controller-drift.log`。模板包使用临时 workspace-root vitest 配置实际执行，3 项通过，日志 `/tmp/pbac-start-template-ui-tests.log`，临时配置已清理。初次沿用 UI root 无法加载外部模块测试，修正 root 后通过，不计入原 36 项。

第二十九批 standard_cluster 验收：tiny-aio、tiny-worker-01 各 48 项通过，临时 Pod/Secret/账号/数据库清理成功；载荷 SHA256 `a313286d0e2f091b8b9c2329c2ddedbccf061e48e3cc1f92a77f03f1583a35dc`，日志 `/tmp/pbac-process-start-cluster-20261001.log`。仍为各节点自有隔离库夹具，主业务未切换。其后的任务辅助读取收口不包含在该载荷内。

## 第三十批：任务辅助读取绑定最终授权命令（2026-10-01）

从 ProcessEngineService 和 Camunda adapter 删除 getTaskContext、hasOpenTasks 两个未受最终 PEP 保护的公共读取入口。Controller 改用 WorkflowTaskCompletion.hasRemainingTasks，仅允许在当前线程、当前事务、成功消费任务命令后查询绑定实例，租户来自已授权任务，不接受调用者传入其他实例或租户。查询使用参数化当前锁定读；查询失败及提前调用均标记回滚，不能吞异常后提交。任务上下文仍由 PEP 在可信定义校验后提供。

本地 WorkflowTaskClaimPbacMySqlIT 50 项、Controller 19 项、引擎模板变量回归 1 项，共 70 项通过，日志 `/tmp/pbac-bound-task-read-tests.log`。新增跨实例/跨租户排除、回调外命令逃逸、未完成命令即读取及吞异常回滚反例；真实 Camunda 完成与业务回滚使用新读取链。集群结果另补；本批不变更数据库迁移。

第三十批双节点各 50 项通过且测试资源清理成功，载荷 SHA256 `fb7c5fd525c1d393c85e6424cc5856b4bca09fcbe01b65afb63afee2b8e1fd2d`，日志 `/tmp/pbac-bound-task-read-cluster-20261001.log`。随后补充启动引擎当前身份读取失败也标记事务回滚，防止业务回调吞掉该异常；本地真实 MySQL 场景增至 51 项并通过，定向总数 71 项，日志 `/tmp/pbac-bound-task-read-tests.log`。该后续修复不包含在 50 项集群载荷内，纳入下一批重新验收。

## 第三十一批：定义文件读取与单定义删除（2026-10-01）

新增 WorkflowDefinitionExecutor 和两类独立动作。XML 读取的资源类型为 workflow-definition-artifact，可信属性是部署 ID、资源名；执行资源身份使用部署 ID 长度前缀与资源名无歧义组合。一个 BPMN 文件可包含多个流程定义，因此 XML 策略不接受单个 processKey/processDefinitionId 条件，避免凭一个定义的权限读取整个共享文件。文件最多 4 MiB；跨租户、撤权、缺失事实与策略不匹配均在读取前拒绝。

定义删除只作用于经锁定及授权的 definition ID，使用 Camunda byIds(...).delete()，禁止 cascade。运行实例存在时返回业务冲突，真实引擎还保留自身的非级联约束。修复旧代码按定义 ID 删除整个 deployment 的范围扩大，真实引擎验证同部署兄弟定义保留。删除 API 不再接受 cascade 布尔参数，Controller 删除旧 Guard/响应缓存并传播拒绝；定义页单行、批量及详情删除均调用定义 API，不再误用部署 ID/API。批量仍为逐项独立请求，不宣称原子批量操作。

295 changeset 注册 XML/删除独立载体，不拷贝旧角色权限。权限 catalog 的动作标识不承担资源 schema 或最终裁决。平台定义尚未接入本 TENANT 执行器；定义列表、部署、运维等旧入口仍需继续迁移。

本地后端 86 项通过（56 个真实 MySQL/Camunda 场景、19 Controller、8 metadata、3 自动配置），日志 `/tmp/pbac-definition-tests.log`；新增文件资源 schema 拒绝、部署条件不匹配、读取预算、撤权、跨租户、单定义非级联、迁移不扩权及真实引擎兄弟定义保留反例。前端 API/定义页 17 项通过，日志 `/tmp/pbac-definition-ui-tests.log`，包括定义页删除不调用部署删除的回归；生产构建和类型检查通过，日志 `/tmp/pbac-definition-ui-build.log`。

初次真实启动已应用 295 两个 changeset；后续 XML 资源模型修正后，最终代码重新启动、载体和集群验收结果另补，不复用中间制品证据。

第三十一批最终启动与载体验收：dev-stack 退出码 0，日志 `/tmp/pbac-definition-stack-final-20261001.log`，最终启动日志 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.2c75yx`；最终 boot JAR SHA256 `bf22324bc81bff2016b9678b62c84bc813fb8d2a68d4399072042b8eda59734c`。295 两个 changeset 的首次实际成功记录位于 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.ccPLsX`。认证 Tier1 和前端健康通过，Tier2 未启用。Controller 载体门禁退出码 0，日志 `/tmp/pbac-definition-controller-drift.log`。集群结果待本批后续记录。

第三十一批 standard_cluster 两节点各 56 项通过，运行器退出码 0，临时 Pod/Secret/账号/数据库清理成功；载荷 SHA256 `a4109fc7cc0f121d68ff9ec1d11a4c48e759f1e02451b3e1c653970093a6c373`，日志 `/tmp/pbac-definition-cluster-20261001.log`。这是隔离测试载荷，不是主业务部署。

## 第三十二批：流程定义列表策略分页（2026-10-01）

新增 WorkflowDefinitionQuery/Page 与 WorkflowDefinitionQueryExecutor。GET /process/definitions 改为精确 security metadata 和最终应用 PEP，删除旧 Guard 与客户端 recordTenantId 参数；主体和租户仅来自可信当前上下文。策略、租户、合法引擎状态和名称/Key 查询条件共同在 count/page 前下推，按 key、版本及 ID 稳定排序，页大小最多 200。定义与部署归属共同校验；删除 adapter 无界 list 与逐行部署时间查询。XML 内容使用上一批的独立文件资源授权，列表权限不蕴含 XML 读取或删除。

前端/TS 同步服务端页结构，不保留旧数组兼容，不再预载引擎租户目录。权限/身份/作用域信号变化清空数据、选择、详情及总数，请求代次和销毁标识阻止旧响应恢复。296 changeset 注册独立定义读取动作及载体，不拷贝历史授予。

后端定向 89 项通过（59 个真实 MySQL/Camunda 场景、19 Controller、8 metadata、3 自动配置），日志 `/tmp/pbac-definition-query-tests.log`；包含策略过滤后总数及分页、跨租户/未知状态排除、参数化查询、独立来源与撤权、迁移不扩权、真实引擎部署时间投影。前端 18 项通过，日志 `/tmp/pbac-definition-query-ui-tests.log`，覆盖服务端总数及权限版本变化后的晚到响应。新增宿主依赖导致初次测试缺少配置，补齐真实 host 契约夹具后通过；未修改运行时为缺失 host 静默放行。真实启动、构建及集群结果后补。

第三十二批本地运行验收：dev-stack 退出码 0，日志 `/tmp/pbac-definition-query-stack-20261001.log`，应用日志 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.Xhi3aN` 确认 296 changeset 实际成功。boot JAR SHA256 `0e768fbf193822491a322c1d838105f3a580efae47b5b9fac492701cc60b621a`；认证 Tier1、前端健康通过，Tier2 未启用。Controller/载体真实库门禁退出码 0，日志 `/tmp/pbac-definition-query-controller-drift.log`。前端生产构建和类型检查最终通过，日志 `/tmp/pbac-definition-query-ui-build.log`；初次类型检查发现部署 DTO 必填时间被误改为可选，已恢复，定义列表 DTO 删除自己不返回的旧 deploymentTime 字段，使用 created，不影响部署契约。集群结果另补。

第三十二批 standard_cluster 最终验收：tiny-aio、tiny-worker-01 各 59 项通过，运行器退出码 0；临时 Pod/Secret/账号/数据库清理成功。载荷 SHA256 `b572d99a8ad5b8e81883efef2bbf2401cfce1ef3291f2370f34b759f84db12c2`，日志 `/tmp/pbac-definition-query-cluster-20261001.log`。该载荷覆盖本轮工作流累计实现，不代表 PBAC-01–14 全范围验收；主业务授权未切换。前端最终移除定义 DTO 的旧 deploymentTime 字段后，生产构建及类型检查再次通过。文档契约 32 份与 git diff --check 通过。

截至本批，仍有平台流程、部署/运维、其他业务模块 PEP、字段与 proposedAfter、发布/动态信号完整链、容量故障矩阵及全量关系转换/切换等未闭合范围。2026-10-01 源码扫描为 728 处注解命中，其中 PreAuthorize 273、DataScope 32；这不是独立入口数量或全部遗留裁决数量。授权关系明细快照的明确授权已再次提出，尚无答复，未执行明细导出。不能将已通过的隔离集群夹具写成全量迁移完成。


## 第三十三批：策略日志事务消费与真实入口盘点（2026-10-01）

本批推进 PBAC-01/05/10/11，不将组件能力或 HTTP 绑定探针记为全平台切换完成。工作区仍含大量既有未提交修改，证据对应以下工件，不声称最终交付 HEAD 全绿。

- `JdbcPolicyReleaseStore.consumePublications` 使用稳定消费者 ID、持久化 epoch、游标行锁和当前 head 共享锁；先校验完整批次的连续性、摘要、文档 epoch 与注册 schema，再执行投影。投影写入和游标在同一数据源事务中提交，失败整批回滚；跨节点相同消费者串行处理。回调仅适用于同库事务投影，外部消息发送仍需要 outbox，消费游标不能作为最终授权依据。
- 新增 297 号迁移 `pbac_policy_consumer`，追加主 changelog，不修改已执行迁移。现有业务菜单/按钮等投影尚未接入此消费协议，不能据此标 PBAC-05/10 完成。
- `JdbcPolicyReleaseStoreMySqlIT` 17 项通过；新增跨实例恢复、投影/游标回滚、并发消费、坏摘要、日志缺口与超前游标反例。真实自有库执行 SpringLiquibase，并验证重复迁移。命令：`mvn -pl tiny-access-control-jpa -am test -Dtest=JdbcPolicyReleaseStoreMySqlIT -Dsurefire.failIfNoSpecifiedTests=false`；日志 `/tmp/pbac-consumer-mysql-20261001.log`。首轮旧 changeset 数量断言因新增迁移失败，修正为 2 后完整重跑通过。
- 完整应用验证：`OAUTH_PORT=9011 FRONTEND_PORT=5181 FORCE_START_OAUTH_SERVER=1 FORCE_START_FRONTEND=1 bash scripts/platform/verify-platform-local-dev-stack.sh` exit 0；日志 `/tmp/pbac-consumer-stack-20261001.log`。实际应用日志 `tiny-oauth-verify-boot.log.5yqrNo` 确认 297 执行成功。JAR SHA256 `a5fdda9a05ce78f7a26e1ab54a4e775db13a2aef7b1deb1162a9bc240b53513a`。
- `python3 deploy/standard_cluster/verify-pbac-components.py` exit 0，`tiny-aio` 消费 epoch 1、`tiny-worker-01` 接续 epoch 2，再于新 Java 进程确认无重复；原撤权、自审、MFA 和断联拒绝检查通过。payload SHA256 `9859a3ecff427e17022ec72788d903e43a2fc0a025a8b65cf9ddcf0068f39a17`，日志 `/tmp/pbac-consumer-cluster-20261001.log`。自有 Pod/Secret/数据库/用户清理成功。使用集群临时库，未改主业务授权。
- 真实 MVC 门禁新增 `target/pbac-http-entrypoints.json`：321 个注册入口、7 个 HTTP metadata 探针命中、282 个仍经过旧 requirement filter、261 个带 PreAuthorize；数字重叠。`bash scripts/platform/verify-api-endpoint-controller-drift.sh` exit 0，日志 `/tmp/pbac-runtime-entry-inventory-20261001.log`。报告包含 handler、模板、方法与匹配动作；显式标记非最终执行证明。此 e2e 配置关闭 Camunda，仍需启用工作流的注册盘点以及消息、定时任务、内部入口清单。
- 前端共享 Session 刷新加入请求代次与登出失效保护；迟到响应、迟到 JSON 解析、旧请求网络错误均不能覆盖新主体，登出失败也不能恢复旧主体。`auth.test.ts` 与 `HeaderBar.test.ts` 共 15 项通过，日志 `/tmp/pbac-auth-refresh-tests-20261001.log`；UI 生产构建/类型检查通过，日志 `/tmp/pbac-auth-refresh-ui-build-20261001.log`。这些改动发生在上述 JAR 启动验证之后，前端证据单列，不将其描述为该启动验证已经覆盖的浏览器行为。


## 第三十四批：受限快照授权与当前安全事实（2026-10-01）

用户已专项批准只读导出 standard_cluster 的授权关系明细，仅用于本机受限快照转换和不扩权对账。已执行 `snapshot-pbac-authority.py`，输出目录 0700、文件 0600；未导出口令或令牌，未变更主集群授权。摘要 `ab232d815b67e05bac0b1af829b19fe9357a0f1106574778c81b0713e647d20a`；权限 187、角色 9、角色权限 205、角色分配 2、角色继承 0、数据范围 7、范围明细 0、租户成员 2、user_unit 0。两条分配关联 53 个权限码，包含 scheduling:*，不能将通配码转换成无条件全动作允许。存量写入未冻结，正式切换仍须重新捕获与核对。该明确授权取代第三十二批“尚无答复”的当时状态。

租户用户详情将撤权来源拒绝正确映射为 AccessDeniedException。平台审批目标安全标志和角色启用状态改为 SQL CAST 后精确判定 0/1，防止 JDBC 将非法 TINYINT(1)=2 转为 true。最终定向平台审批真实 MySQL 62 项通过，日志 `/tmp/pbac-publication-audit-tests-20261001.log`；该轮发布夹具有一个边界审计 epoch 断言失败，不能把整轮写成成功，修正后发布夹具另行重跑。此前广义 PBAC 回归 206 项通过，日志 `/tmp/pbac-full-selected-regression-20261001.log`，不覆盖其后新增策略发布代码。

Session 刷新保护同步接入 App 运行态失效事件；跨页登出与身份撤销清除主体并增加刷新代次。auth/HeaderBar 最终 16 项通过，日志 `/tmp/pbac-auth-refresh-tests-20261001.log`；前端生产构建及类型检查通过，日志 `/tmp/pbac-auth-refresh-ui-build-20261001.log`。范围不外推为全平台策略动态感知完成。

## 第三十五批：策略提案、独立审批与控制面页面（2026-10-01）

新增 JdbcPolicyPublicationService、精确 HTTP security metadata/AuthorizationManager 和 `/platform/policies/proposals` 四个端点，读取、提案、审批使用三个独立平台动作。真实应用服务从当前身份与当前角色来源取证，HTTP 不接受授权证据。提案固定基准 epoch、规范化文档摘要、发起人和期限；审批重新锁定提案及当前策略头，并重验独立发起人/审批人的当前授权、摘要和有效期，原子更新提案与发布记录。候选策略不能修改自己的控制面授权规则。没有旧 Guard、权限字符串 fallback、幂等响应缓存或自动批准重试。

队列有独立读取授权、分页上限和服务端 allowedActions；页面、详情及提案表单同步 TS/DTO，long 以字符串输出。身份/版本变化清理页面，代次保护迟到响应，焦点/在线与可见页面轮询重新拉取投影。前端不通过权限码自行推导批准能力。页面仍依赖待全局迁移的菜单准入链，不能据此标 PBAC-10 完成。

298–300 追加迁移包含提案表、独立权限/API 载体和平台菜单，未复制角色授予，菜单变化更新 MENU_CONFIG。完整真实启动 `verify-platform-local-dev-stack.sh` exit 0，日志 `/tmp/pbac-publication-stack-20261001.log`，应用日志 `tiny-oauth-verify-boot.log.u924WX` 确认三个 changeset 成功；认证 Tier1 与前端健康通过，Tier2 未启用。其后拒绝审计修复需重新打包验证，不能复用首次启动制品证据。

首次定向后端 27 项通过（业务 MySQL 11、领域 7、metadata 3、安全配置 6），日志 `/tmp/pbac-policy-proposals-tests-20261001.log`；其中同基准 epoch 并发审批只允许一次激活，另一请求返回版本冲突。前端页面/API/模块注册 53 项通过，日志 `/tmp/pbac-policy-proposals-ui-tests-20261001.log`；生产构建/类型检查通过，日志 `/tmp/pbac-policy-proposals-ui-build-20261001.log`。

首次 `standard_cluster --publication-only` 两节点各 11 项通过，临时资源清理成功，日志 `/tmp/pbac-publication-cluster-20261001.log`；payload SHA256 `192c1a83066f6946800a34c8f969bccadf1d99659031e8e714629d62e9718640`。该轮是各节点隔离业务验证，尚不含其后新增的拒绝审计与共享库双向撤权握手。主业务部署及授权尚未切换。

第三十五批后续：实际 MVC/载体漂移门禁 exit 0，日志 `/tmp/pbac-publication-controller-drift-20261001.log`；325 个注册入口、11 个 PBAC HTTP 绑定探针命中、282 个旧过滤器入口、261 个 PreAuthorize，仍是 e2e 关闭 Camunda 的范围，计数重叠。首次拒绝审计回归 27 项最终通过，日志 `/tmp/pbac-publication-audit-tests-final-20261001.log`；身份/作用域边界在读取策略前拒绝时审计 epoch=0（未观察策略），不是 epoch=1。

策略发布第二轮双节点各 11 项通过，并在共享库做双向撤权握手：A 保留认证上下文，B 撤销审批来源，A 的详情投影不再包含 approve，实际审批拒绝且 proposal/head 不变；反向再执行一次。日志 `/tmp/pbac-publication-shared-cluster-20261001.log`，payload SHA256 `cd1bf04ca76fe55fcae9c5f32a641ef3c2f486db66a4aa6337cca5c2573148db`；该轮审计为夹具回调，其后的真实 JPA 持久化验收另行记录，不能混用工件。


第三十五批真实审计补验：将策略发布审计接入真实 AuthorizationAuditService/JPA/MySQL 后发现发布存储与审计事务管理器混用，批准时发生连接绑定冲突。已让应用组合根向 JdbcPolicyReleaseStore 注入同一个 PlatformTransactionManager，独立 JDBC 夹具仍可使用其 JDBC 适配器构造方式；没有权限回退。拒绝审计在业务事务回滚后持久化，未观察策略的边界拒绝记 epoch=0；审计写入失败阻断发布。暂停中断的测试不计成功；恢复后 `/tmp/pbac-publication-resumed-tests-20261001.log` 共 45 项通过，其中发布真实 JPA/MySQL 12 项。

最终 `standard_cluster --publication-only`：tiny-aio、tiny-worker-01 各 12 项通过，包含真实 JPA 审计、拒绝保留及持久化故障；共享库双向撤权握手通过，临时 Pod/Secret/用户/数据库清理成功。日志 `/tmp/pbac-publication-durable-cluster-20261001.log`，payload SHA256 `d1cc2836c43683a8836c8e0af0b94afcd24a0988f02fa4472631f6b982f2d5f0`。完整应用启动最终通过，日志 `/tmp/pbac-policy-epoch-stack-20261001.log`，boot JAR SHA256 `c9b8aad7188c297649f52eee58981158fe21ba7e6355032ac6e643ebc216766a`；包含下批后端版本信号改动。主业务授权仍未切换。

## 第三十六批：策略版本信号与前端自动校准（2026-10-01）

新增 PolicyEpochReader，只用于失效信号，不提供授权结论。JdbcPolicyReleaseStore 从独立当前事务读取权威 head，旧 RR 事务不能掩盖后续发布；不存在 head 或存储不可用直接失败，不缓存旧 epoch。未初始化的合法 head=0 只表示尚无策略，不构成业务授权。PermissionVersionService 的平台和租户指纹均纳入 epoch，因此只修改策略而未改角色关系时也能触发版本变化；tokenSecurityVersion 的强制失效职责保持独立。

前端 App 对已登录且可见的页面每 15 秒重新读取 Session 当前主体，焦点、在线恢复和可见性恢复立即校准；每次最多一个请求，8 秒超时，卸载取消。版本/主体变化清理并重载菜单路由，失败清空权限投影但保留用于重新校准的 Session 身份，不自动重放业务写入。菜单 bootstrap 增加请求代次，重置后迟到成功/失败均不能恢复旧菜单或覆盖新请求。当前菜单内容仍依赖待迁移的菜单授权查询，不能把动态信号接通记为全平台策略投影完成。

后端定向 62 项通过（领域 7、存储 MySQL 18、权限版本 16、metadata 3、安全配置 6、发布 JPA/MySQL 12），日志 `/tmp/pbac-policy-epoch-signal-tests-20261001.log`。前端 23 项通过，覆盖版本变化、失联、重连、并发信号、超时、迟到主体/菜单及提案页面，日志 `/tmp/pbac-runtime-revalidation-ui-tests-20261001.log`；生产构建及类型检查通过，日志 `/tmp/pbac-runtime-revalidation-ui-build-20261001.log`。前端校准实现晚于上述完整启动中的后端打包，UI 构建独立记账；尚未追加真实浏览器长会话验收与容量预算验证。


第三十六批补充回归：`mvn -pl tiny-platform-boot -am test '-Dtest=*Pbac*Test,*Pbac*IT,*Policy*Test,RecentAuthenticationFactsTest,PermissionVersionServiceTest' -Dsurefire.failIfNoSpecifiedTests=false` 通过，20 个测试类共 241 项，失败/错误/跳过均为 0，日志 `/tmp/pbac-full-regression-resumed-20261001.log`（运行完成于 2026-10-02）。这覆盖策略事务管理器及版本信号改动，不覆盖随后第三十七批部署查询代码。

## 第三十七批：部署摘要策略分页与旧附带读取清退（2026-10-02）

`GET /process/deployments` 改为独立 workflow:deployment:read 动作、精确 HTTP metadata 与 WorkflowDeploymentQueryExecutor。租户/主体来自可信活动上下文；请求只携带名称、来源和有界分页。当前角色来源、策略头和提交时新鲜度参与同一事务，策略与租户条件在 count/page 之前下推，排序使用部署时间和 ID。新增 WorkflowDeploymentQuery/Page，返回部署 ID/名称/真实来源/租户/时间摘要；不附带流程定义明细、实例统计或 XML，也不再根据名称猜测部署人、环境、版本和标签。

删除 adapter 无界 Camunda list、N+1 定义/实例查询及其推测性展示辅助函数；Controller 删除旧 Guard 和吞掉拒绝的 catch 分支。前端同步服务端页结构和总数，删除记录租户选择及引擎租户预载、附带定义/统计字段和未实现的下载占位按钮；身份/版本变化清理选择和详情，迟到响应不能恢复旧数据。部署创建、删除及平台流程仍待独立迁移，不能将部署读取完成外推为整个部署管理闭合。

301 迁移登记独立权限及载体，不复制旧授予。后端定向 92 项通过（工作流真实 MySQL/Camunda 62、Controller 18、HTTP metadata 9、自动配置 3），日志 `/tmp/pbac-deployment-query-tests-20261002.log`；包括当前来源撤销、跨租户、SQL 参数化、条件过滤后 count/page、独立动作要求、迁移不扩权和真实 Camunda 表查询。前端 15 项通过，日志 `/tmp/pbac-deployment-query-ui-tests-20261002.log`；生产构建及类型检查通过，日志 `/tmp/pbac-deployment-query-ui-build-20261002.log`。

完整真实应用启动通过：`/tmp/pbac-deployment-query-stack-20261002.log`，应用日志 `tiny-oauth-verify-boot.log.I9sqRM`，boot JAR SHA256 `83e459e5f709c687a802cbca15b32003ccb30449cd9479acfb7a3e4a3176a781`。standard_cluster 两节点各 62 项通过、临时资源清理成功；日志 `/tmp/pbac-deployment-query-cluster-20261002.log`，payload SHA256 `32ebb9d19da9765b6bc50248ee770e74c0d34fc73417c177a0027c8d78e3f482`。仍为自有隔离数据库及测试载荷，主业务未切换。

## 第三十八批：部署删除最终 PEP 与操作投影（2026-10-02）

部署删除使用独立 workflow:deployment:delete 动作和应用级 WorkflowDeploymentDeletionExecutor；可信当前租户/主体、当前来源、策略头、部署和定义归属均在事务边界校验。删除锁定部署及定义，存在运行实例或业务历史即拒绝，最终仅调用非级联删除；移除 Controller 旧 Guard、响应幂等缓存和吞掉拒绝的分支。API 不再接受 cascade。基础设施 smoke 的自有临时部署清理使用引擎接口并校验部署归属，不能作为业务授权入口。

部署列表根据同一当前策略及独立删除来源投影 allowedActions；读取权限不授予删除。前端按钮和批量选择消费服务端投影，版本变化和新分页结果清理选择；实际删除仍独立重新鉴权。302 迁移登记权限与载体，不复制旧授予。

后端定向 98 项通过（真实 MySQL/Camunda 67、Controller 18、HTTP metadata 10、自动配置 3），日志 `/tmp/pbac-deployment-delete-tests-20261002.log`；覆盖无删除来源、跨租户、撤权、自然到期后的引擎写入回滚、运行实例/历史保留及真实引擎非级联删除。前端 17 项通过，日志 `/tmp/pbac-deployment-delete-ui-tests-20261002.log`；生产构建/类型检查通过，日志 `/tmp/pbac-deployment-delete-ui-build-20261002.log`。

完整真实启动 exit 0，302 changeset 成功，认证 Tier1 和前端健康通过；日志 `/tmp/pbac-deployment-delete-stack-20261002.log`，应用日志 `tiny-oauth-verify-boot.log.xrIXAN`，boot JAR SHA256 `729b477fff3e373c264f0dea2bea7baeda31092d9df031420e19a8f1a8721005`。首次集群测试载荷在本机构建输出更新时缺少 SecurityUser，未运行业务断言即失败；临时资源清理成功，不计验收通过。打包器增加 classpath 及必要类完整性检查，待构建完成后重新生成载荷。重试 standard_cluster 两节点各 67 项通过，临时 Pod/Secret/用户/数据库清理成功；日志 `/tmp/pbac-deployment-delete-cluster-retry-20261002.log`，payload SHA256 `548c3f4895a8e50b215bf2c11b0801c316ea0ad00b622a0eb79a1a7183f7eb6f`。

本批仍为隔离测试库/载荷验收。部署创建、模型操作、平台流程和运维入口仍待迁移；主业务未切换，PBAC-09/13 及全部 14 项尚未闭合。

第三十八批补验：真实数据库/Controller 映射漂移门禁 exit 0，日志 `/tmp/pbac-deployment-delete-controller-drift-20261002.log`；e2e 默认关闭 Camunda，不能把该门禁等同于工作流真实 Controller 全覆盖，工作流行为由定向 Controller 与真实引擎测试分别记账。

## 第三十九批：平台来源规范值与工作流跨节点撤权（2026-10-02）

平台授权来源的主体类型、作用域类型、分配状态及直接/继承角色级别改为二进制精确比较，避免 MySQL 大小写不敏感/尾随空格比较将非规范值视为有效来源。原有 enabled=TRUE SQL 比较继续只接受数值 1；增加 -1/2 拒绝回归。真实 MySQL 来源 7、平台审批 62、策略发布 12 共 81 项通过，日志 `/tmp/pbac-platform-source-canonical-tests-20261002.log`。

工作流集群探针增加共享库双向撤权握手：保留观察节点的登录上下文和查询/删除执行器，另一节点提交来源撤销后，观察节点的部署查询与删除均拒绝，删除引擎没有被调用，部署仍保留；交换节点后重复。该握手是实际数据库/应用级最终 PEP 验证，删除引擎使用断言用替身来证明拒绝发生在副作用前，真实引擎生命周期由同轮 67 项夹具另行覆盖。

工作流本地 67 项通过，日志 `/tmp/pbac-workflow-shared-probe-tests-20261002.log`。standard_cluster 两节点各 67 项和双向握手通过，清理成功，日志 `/tmp/pbac-workflow-shared-cluster-20261002.log`，payload SHA256 `3e9e3ebdb7c413580b21af92c021e90d637bea75d9a0186657d27a96072f1456`。最新平台审批两节点各 62 项及共享库双向撤权通过，清理成功，日志 `/tmp/pbac-platform-canonical-cluster-20261002.log`，payload SHA256 `21b5d672ba4ea0f833ed09f9f7173496874b75e72f7c2dd066566307fe6011c1`。此前第三十八批 boot JAR 不包含本批平台 SQL 收紧，不混用制品证据。主业务仍未切换。

第三十九批制品补验：包含平台来源精确比较的完整 dev-stack 启动通过，日志 `/tmp/pbac-canonical-source-stack-20261002.log`，boot JAR SHA256 `bd533601ddd61dc6f6116aecf7e560704fe0bb10d9f9ffd8e59fc823e039fb79`；认证 Tier1 与前端健康通过，Tier2 未启用。

## 第四十批：存量动作显式映射门禁（2026-10-02）

新增 `scripts/platform/pbac/conversion_mapping.py` 离线门禁。显式映射同时绑定环境、数据库、原关系快照摘要和目标动作目录摘要；每条持久化角色权限关系必须保留来源关系标识并有明确有限目标列表，跨作用域/悬空关系、未知目标、目标通配符、重复目标及无证据说明均拒绝。旧通配码不能自动包含目录未来新增动作，失效来源也不会被映射工具改为启用。输出仅为动作关系映射证据，不生成策略或写入授权，始终保留 cutoverReady=false；数据条件、来源期限、语义不扩权、完整 PEP、身份状态、队列、停写及恢复仍是独立门禁。

实际 Spring Controller 漂移测试增加当前上下文 OperationRegistry 导出：`tiny-platform-boot/target/pbac-operation-catalog.json`。真实数据库门禁通过，日志 `/tmp/pbac-conversion-catalog-drift-20261002.log`。e2e 默认关闭 Camunda，当前导出 11 个动作，只代表该测试上下文，不能视为全生产目录。

使用已获批准的 standard_cluster 受限快照执行空映射缺口检查：205 条角色权限关系中，142 个被角色引用的权限尚未登记显式映射，映射关系数 0、cutoverReady=false。142 是全部持久化角色关系口径，53 是两条活动主体分配关联动作口径，不能混用。目录、映射草稿及含 ID 的缺口结果保存在原 0700 快照目录内的三个 0600 文件：`operation-catalog-e2e-20261002.json`、`action-mapping-draft-20261002.json`、`action-mapping-gaps-20261002.json`，未写入仓库、未输出关系明细、未执行集群授权变更。

`python3 -m unittest discover -s scripts/platform/pbac -p 'test_*.py'` 共 17 项通过，包含 8 项新映射测试；校验来源篡改、环境混用、目录变化、缺失/未知/重复映射、范围混用、停用状态保留、0600 和拒绝覆盖。文档门禁 32 项及 git diff --check 通过。PBAC-12 仍是部分前置完成，实际转换/不扩权/恢复/切换未完成。

## 第四十一批：任务操作按对象投影与批量交互收口（2026-10-02）

WorkflowTaskPage.Item 增加不可变 allowedActions。任务查询在当前策略头和来源围栏内，分别读取 claim/complete 的独立当前来源，再用真实任务指派人、定义 ID、未分配/挂起事实逐对象裁决；读取不授予写入，未知必要事实、挂起和他人持有任务不投影写动作。动作来源围栏也参与提交时到期校验，投影不是后续写请求的授权凭据，实际领取/完成仍走原最终 PEP。

任务页和实例任务弹窗同步消费服务端操作集合，移除按空 assignee/当前用户自行推断权限的按钮逻辑；任务页也删除为此额外加载当前用户的请求。选择框及批量按钮受逐对象投影限制，批量请求按独立事务顺序执行，权限视图变化或首个拒绝时停止，不自动重放，明确报告已处理数量并刷新。完成操作投影不保证所有变量组合都可执行：拒绝结果仍须由最终执行器校验独立实例删除权限；没有将 complete 投影等同于所有 proposedAfter 允许。

后端真实 MySQL/Camunda 69 + Controller 18 共 87 项通过，日志 `/tmp/pbac-task-projection-tests-20261002.log`；覆盖独立来源、只读不扩权、撤销来源、他人任务、挂起、DENY 和必要事实缺失。前端新增动作/选择框变化和批量拒绝停止回归，第一次扩展表格 stub 后两条旧分页测试把按钮文本算入行名而失败，已改为断言专用行名元素；最终 14 项通过，日志 `/tmp/pbac-task-projection-ui-tests-verified-20261002.log`，生产构建/类型检查通过，日志 `/tmp/pbac-task-projection-ui-build-final-20261002.log`。

standard_cluster 两节点各 69 项及既有部署查询/删除共享库双向撤权握手通过，临时资源清理成功，日志 `/tmp/pbac-task-projection-cluster-20261002.log`，payload SHA256 `8a0812026ad7f6aef8e691558ff1bcf2838d1b00e2ab7fdfb1643fbd21d3086a`。完整实际应用启动及认证 Tier1/前端健康通过，日志 `/tmp/pbac-task-projection-stack-20261002.log`，boot JAR SHA256 `2459a207b38bf3ad8ae1fb3742ad9780fcd50ed29196c8c7cf8db2e07c0062b1`。未执行浏览器长会话和容量验收；主业务未切换。

## 第四十二批：实例操作投影与确认时动态失效（2026-10-02）

实例列表增加不可变 allowedActions，暂停/激活/删除分别需要独立当前来源和对象策略；状态只限制动作适用性，不再被前端当成权限。当前动作来源围栏与查询同事务提交，策略重新发布、DENY 和删除来源撤销会改变操作投影。历史查询结果保持只读展示，不提供运行实例写动作。

实例页按钮、选择框及批量按钮同步新 DTO。确认框捕获本次对象集合及请求代次，确认时重新检查当前行投影和代次；授权刷新后旧确认框不能发送请求。批量变更由并发 Promise.all 改为逐个最终 PEP 请求，首个失败或视图变化即停止，报告已完成数量后刷新，不自动重放成功写入。

后端真实 MySQL/Camunda 70 + Controller 18 共 88 项通过，日志 `/tmp/pbac-instance-projection-tests-20261002.log`；覆盖只读不扩权、状态与独立动作、来源撤销及新发布 DENY。前端最终 16 项通过，日志 `/tmp/pbac-instance-projection-ui-tests-verified-20261002.log`；初次失败涉及真实节流时钟与失败用例未卸载的监听器残留，已显式推进时钟及自动卸载。初次打包后并行类型检查发现表格 Record 行类型不匹配，修复后完整构建/类型检查 exit 0，日志 `/tmp/pbac-instance-projection-ui-build-final-20261002.log`。

standard_cluster 两节点各 70 项及既有共享库双向撤权握手通过，临时资源清理成功；日志 `/tmp/pbac-instance-projection-cluster-20261002.log`，payload SHA256 `6eee649cd9e54470d63c99ea625681a1cfddd557ad4bc5a67004a2da14769725`。完整启动、认证 Tier1 和前端健康通过，日志 `/tmp/pbac-instance-projection-stack-20261002.log`，boot JAR SHA256 `487bcd1ef9423e799a82999a7b4db7c9b08b2113074144ddd0c97b5790eff1b3`。主业务仍未切换，定义/部署创建、模型和其他控制面投影继续按未完成范围处理。

## 第四十三批：定义操作投影与 XML 预览失效（2026-10-02）

流程定义摘要增加独立 XML/删除/启动操作投影。XML 使用部署 ID + 文件名的 artifact 资源事实，不能用流程 key 授权同文件内其他内容。启动接口仍按 key 选择最新版，并在后端事务内绑定精确定义 ID；因此只对该 key 最新且未挂起的定义投影 start，前端明确标注“启动最新版”。新版本部署后的实际启动仍重新取当前定义并执行最终 PEP，页面投影不作为执行授权。

定义页面预览与删除消费独立投影，删除确认时检查当前代次，批量删除逐个执行并报告部分成功；保存结果页后续启动也必须匹配当前列表中允许启动的最新版。删除只有占位提示的编辑控件和未调用后端却报告成功的暂停/激活控件。摘要详情本身不读取 XML；预览抽屉只有 read-xml 时请求，启动按钮另看 start，关闭/对象变化/卸载及权限刷新后迟到 XML 不能恢复画面。

后端真实 MySQL/Camunda 71 + Controller 18 共 89 项通过，日志 `/tmp/pbac-definition-projection-tests-20261002.log`；新增同 key 新旧版本、不同文件内容、独立删除来源撤销和最新版本挂起回归。前端 24 项通过，日志 `/tmp/pbac-definition-projection-ui-tests-final-20261002.log`；新增预览 suite 首次直接引用仓库外包路径导致依赖解析失败，改用项目实际安装包路径后通过；覆盖无 XML 权限不请求、关闭后的迟到响应丢弃、XML 不授予启动、撤权清理以及删除确认代次。完整构建/类型检查通过，日志 `/tmp/pbac-definition-projection-ui-build-final-20261002.log`。

standard_cluster 两节点各 71 项及既有共享库双向撤权握手通过，临时资源清理成功；日志 `/tmp/pbac-definition-projection-cluster-20261002.log`，payload SHA256 `34d769672d9a4856d07e2a22367c1e696bbe8f5fa6ab0ca611f5ccd669b1e246`。完整启动、认证 Tier1 和前端健康通过，日志 `/tmp/pbac-definition-projection-stack-20261002.log`，boot JAR SHA256 `0999e5795873bf99e94f376c6f911f12bee8798a5189abc45d2d968c3ab7a7d2`。容量/浏览器长会话和主业务切换仍未完成，不据此关闭 PBAC-09/10/13。


## 第四十四批：内容绑定的部署创建与平台来源围栏（2026-10-02）

新增 `workflow:deployment:create` 最终 PEP，手工创建及保存模型部署均走它；租户、主体和平台作用域从服务端认证/上下文取值，客户端只能提交 XML 和名称。规范化后的 BPMN SHA256、名称和服务端来源进入策略事实，摘要也是审计关联资源；4 MiB 内容预算，拒绝旧 `tp:*Permission` 内嵌授权表达式。删除旧多参数部署重载、`/process/deploy-with-info` 和这些创建路径的旧 Guard/响应幂等缓存，上传由错误的 FormData/XML 混用改为明确 JSON。禁止输入 tenantId/deployer/source 等额外字段；上传读取期间上下文变化则取消发送。模型部署与引擎创建使用同一 writable RR 事务，模型保存失败和提交前过期均回滚引擎写入。

新增平台当前授权来源围栏，锁定平台关系图、当前身份/profile 和分配，并用独立当前读取得来源；要求同数据源事务、严格状态、来源有效期和提交前新鲜度。该围栏本身不是授权许可，调用者还必须锁定策略头、绑定对象事实并执行 PDP。平台来源数据库 10 项通过，日志 `/tmp/pbac-platform-source-fence-tests-final-20261002.log`。

后端 122 项通过（工作流真实 MySQL/Camunda 76、Controller 16、模型服务 13、HTTP metadata 11、BPMN helper 3、自动装配 3），日志 `/tmp/pbac-deployment-create-complete-tests-20261002.log`。覆盖内容变化拒绝、撤权、平台停用、真实引擎事务回滚、审计失败、旧 route 无映射、额外授权字段拒绝及迁移不复制旧 grant。首轮一个断言误将 PDP 拒绝类型写成 Spring 来源拒绝，修正预期后通过。前端 11 项通过，日志 `/tmp/pbac-deployment-create-ui-tests-verified-20261002.log`；初次类型检查发现旧 API 测试仍引用删除的重载，同步后完整类型检查/构建通过，日志 `/tmp/pbac-deployment-create-ui-build-verified-20261002.log`。

standard_cluster 两节点各 76 项及既有部署查询/删除共享库双向撤权通过，临时资源清理成功，日志 `/tmp/pbac-deployment-create-cluster-20261002.log`；payload SHA256 `d4c2653596a163d54d1b609e6408326254b0c807502f02f3b66dbf8f2231a890`。真实启动应用 303 changeset、认证 Tier1、前端健康通过，日志 `/tmp/pbac-deployment-create-stack-20261002.log`；boot JAR SHA256 `472397defbf31a048adca5faa3031ae0ae3361a4beba9ca71f0f0934d4bd7705`。真实 Controller/API 载体漂移门禁通过，日志 `/tmp/pbac-deployment-create-controller-drift-20261002.log`（e2e 配置禁用 Camunda，不能代替完整工作流 HTTP 验收）。

边界：模型的创建/读取/编辑/校验/删除和列表投影仍需迁移，当前批次只闭合其引擎部署路径。BPMN 业务校验不等价于任意代码执行沙箱；不得将当前内容授权称为脚本/连接器安全隔离。尚未完成全量不扩权映射、容量/长会话验收或主业务切换，不关闭全部 14 项。


## 第四十五批：模型校验/删除的最终 PEP（2026-10-02）

`workflow:model:validate` 与 `workflow:model:delete` 分离，模型服务通过 `WorkflowModelMutations` 应用端口进入最终执行器。执行器独占 writable RR 事务，锁定策略头、当前平台/租户授权来源和精确模型行；以模型 ID/key/status/deployed 等可信事实裁决，再执行模型写入，提交前复核有效期。删除旧粗粒度 Guard、删除响应幂等缓存；校验记录的操作者从当前认证主体取得，不接受调用者传入名称。已部署或已有引擎引用的模型不得被重新校验改回草稿/已校验状态。

同时修正上批模型部署对 `AuthorizationRejected` 的包装，原策略拒绝保留给 PBAC HTTP handler，不保存模型。H2 模板测试改用明确的测试引擎适配端口，保留模型校验和变量传递验证；不再手工构造缺少最终 PEP 的生产适配器，也不称该 H2 用例为授权验证。真实授权、数据源事务与引擎回滚继续由 MySQL 套件负责。

后端 112 项通过（MySQL/Camunda 80、模型服务 15、模型 Controller 4、HTTP metadata 12、H2 模板业务变量 1），日志 `/tmp/pbac-model-mutations-tests-final-20261002.log`。模型校验/删除新增其他动作不能代替、跨租户/平台、对象条件拒绝、来源撤销、平台身份停用、业务失败/审计失败/到期回滚及外层事务拒绝。模型数据库新增用例验证 SQL 回调与来源/对象围栏；不把它称为所有 JPA 模型生命周期场景已覆盖。前端 API/草稿页 29 项通过，日志 `/tmp/pbac-model-mutations-ui-regression-final-20261002.log`；完整构建通过，日志 `/tmp/pbac-model-mutations-ui-build-20261002.log`。

standard_cluster 两节点各 80 项、既有部署查询/删除共享库双向撤权及资源清理通过，日志 `/tmp/pbac-model-mutations-cluster-20261002.log`；payload SHA256 `38df18fad760955a6dda82b6eca220a93de64dbc5d29f2cab165984ab9db6f2f`。真实启动应用 304 的两个 changeset、认证 Tier1 和前端健康通过，日志 `/tmp/pbac-model-mutations-stack-20261002.log`；boot JAR SHA256 `e67eaad4da6f3ad6d0c845f529d6f2f5c039878117bc6f4ce651dbefb8a779c8`。真实 Controller/API 漂移门禁通过，日志 `/tmp/pbac-model-mutations-controller-drift-20261002.log`，仍受 e2e 禁用 Camunda 的范围限制。

模型的摘要/内容读取、创建/编辑、页面操作投影与分页尚待收口；其余控制面、存量转换、容量/故障/浏览器长会话及正式切换仍未完成。共享撤权握手仍针对部署查询/删除，不外推为新增模型动作的跨节点交互专测。


## 第四十六批：模型摘要/内容分权、查询下推与页面动态失效（2026-10-02）

模型列表和分组使用独立 READ，完整 XML/SVG 使用 CONTENT；摘要不选择正文和校验内容。查询在数据库分页/count 前下推作用域及策略，只对可见版本分组；隐藏运行版本不外泄其 ID，也不把旧可见版本误报为当前运行版本。使用现有作用域复合索引条件并保留严格比较，锁定行数上限 10000、页大小上限 100；这些预算不等于容量验收。独立内容、校验和删除来源用于逐对象 allowedActions，最终写入仍重新鉴权。模型页服务器分页、延迟版本查询、旧确认拒绝和设计器迟到正文丢弃均同步实现。

后端 117 项通过，日志 `/tmp/pbac-model-query-tests-20261002.log`；最终索引改动的真实 MySQL/Camunda 85 项回归通过，日志 `/tmp/pbac-model-query-indexed-tests-20261002.log`。前端最终 35 项及完整类型检查/构建通过，日志 `/tmp/pbac-model-query-ui-tests-delivery-20261002.log`、`/tmp/pbac-model-query-ui-build-delivery-20261002.log`。

standard_cluster 最终两节点各 85 项、既有部署查询/删除共享库双向撤权及临时资源清理通过，日志 `/tmp/pbac-model-query-indexed-cluster-20261002.log`；payload SHA256 `0ad2b6c6df6b597531b4934ccb1f5b51ba837a8961f7e7277a9587fa5613e5d5`。305 迁移真实启动通过，最终索引版启动、认证 Tier1 和前端健康通过，日志 `/tmp/pbac-model-query-indexed-stack-20261002.log`；boot JAR SHA256 `d9cf0273051e2766b6debe92d919a7d2a2f2a45ac8f3493b33ca8e8f5d39345e`。Controller 漂移门禁通过，日志 `/tmp/pbac-model-query-controller-drift-20261002.log`，e2e 禁用 Camunda，不能外推完整工作流 HTTP 证明。均为脏工作区制品证据，非最终 HEAD 全绿。

模型创建/编辑、完整 JPA 生命周期和其余控制面仍待收口；共享撤权握手仍针对部署查询/删除，未替代模型跨节点交互专测。未完成容量、浏览器长会话、存量转换或主业务切换。


## 第四十七批：模型创建/编辑的拟保存内容授权与真实 JPA（2026-10-02）

创建/编辑分别使用独立动作与类型化 WorkflowModelDraft，服务内部调用同样进入拥有 writable RR 事务的最终 PEP。服务端解析唯一 BPMN process id，拒绝不同 modelKey、超预算内容及无效 Unicode；策略绑定实际持久化的名称、XML/描述/SVG 摘要。编辑锁定当前行并要求 lockVersion，只允许相同 key 的未部署 DRAFT/VALIDATED；归档模型也不能经校验恢复。删除调用者传入 actor、旧 Guard 和创建/编辑响应幂等缓存，无旧码 fallback。saveAndFlush 保证响应携带真正递增的 JPA 版本。

后端最终 123 项通过（MySQL/Camunda 89、模型服务 17、Controller 4、HTTP metadata 12、H2 1），日志 `/tmp/pbac-model-draft-tests-final-20261002.log`。新增随机隔离 MySQL 中真实 JpaTransactionManager、仓库和代理服务测试，验证拟保存条件、摘要精确绑定、版本冲突、来源撤销及审计失败回滚。测试初次被自动审批要求证明隔离范围；核验每项随机 tp_pbac_UUID 数据源和 @AfterEach 清理后获准运行；后续用量限制导致一次未执行，恢复原审批路径后最终通过。前端 35 项和完整构建通过，日志 `/tmp/pbac-model-draft-ui-tests-20261002.log`、`/tmp/pbac-model-draft-ui-build-20261002.log`。

standard_cluster 两节点各 89 项、既有部署查询/删除双向撤权握手和自有资源清理通过，日志 `/tmp/pbac-model-draft-cluster-20261002.log`；payload SHA256 `ee761b46f47ea42143b2792ba5f36415913d1c15b7301f0e5507b0e5cf1e662d`。真实启动应用 306 迁移、认证 Tier1、前端健康通过，日志 `/tmp/pbac-model-draft-stack-20261002.log`；boot JAR SHA256 `3d784aae05d428305283e20f4c9e55413838c73685f3d819503390fbb99fe648`。Controller 漂移通过，日志 `/tmp/pbac-model-draft-controller-drift-20261002.log`，仍受 e2e 禁用 Camunda 的边界限制。

本批 proposed 字段是模型写动作的有限类型化 schema，不等于通用字段义务/proposedAfter 全域完成。模型部署仍需独立模型权限及行锁（底层引擎创建已迁移）；模型创建/编辑按钮的完整意图预检、其他控制面、存量转换及主业务切换尚未闭合。均为脏工作区制品证据。


## 第四十八批：模型部署与引擎创建双重授权及同事务（2026-10-02）

保存模型部署改为独立 workflow:model:deploy，精确模型行在当前来源/策略围栏内锁定；只有未部署 DRAFT/VALIDATED 可继续。服务独占 writable RR 事务，内部调用不能绕过，操作者由当前认证取得；同事务调用底层 workflow:deployment:create 内容 PEP，两个独立来源缺一不可，不以模型权限推导引擎创建权限。重复部署同一版本明确拒绝。

后端 125 项通过（工作流真实 MySQL/JPA/Camunda 91、模型服务 17、Controller 4、HTTP metadata 12、H2 1），日志 `/tmp/pbac-model-deploy-tests-20261002.log`。新增真实 JpaTransactionManager 下模型和 Camunda 联合用例：只有任一来源都拒绝；引擎创建后授权到期，模型状态/部署引用和引擎写入一起回滚；成功后同版本再次部署不能产生第二个部署。辅助测试端口仅连接真实创建执行器，不替代生产 PEP。前端协议未变，沿用第四十七批验证，不重复声明新浏览器证据。

standard_cluster 两节点各 91 项、既有部署查询/删除跨节点双向撤权和资源清理通过，日志 `/tmp/pbac-model-deploy-cluster-20261002.log`；payload SHA256 `6838836a68db5dcf0ce15745f7b930f4dba2ef45b83d37d32f2325959cb349fc`。真实启动应用 307 迁移、认证 Tier1 和前端健康通过，日志 `/tmp/pbac-model-deploy-stack-20261002.log`；boot JAR SHA256 `1bc5957344dd5ac0da9d7be494056aaf913d5a89eb46873e7d0944fcbbdbf625`。Controller 漂移通过，日志 `/tmp/pbac-model-deploy-controller-drift-20261002.log`，仍不覆盖 e2e 禁用的 Camunda HTTP 全链。模型完整意图按钮投影、平台工作流运行入口、内容工具、引擎管理及其余模块继续迁移；主业务未切换。


## 第四十九批：BPMN 内容工具与启用工作流的真实入口盘点（2026-10-02）

内容校验/规范化分别使用 workflow:content:validate/normalize，先按原始内容 SHA256、可信主体/作用域和当前来源/策略裁决，再解析 XML。输入/输出预算 4 MiB，拒绝 DTD/ENTITY 和无效 Unicode；内容工具权限不授予持久化或部署。删除两个 Controller 的 canConfig 和 ProcessEngineService 上未受保护的裸验证方法，同步类型化响应。后端 141 项通过（MySQL/Camunda 95、ProcessController 16、模型服务 17、HTTP metadata 13），日志 `/tmp/pbac-content-tests-20261002.log`；前端 API 14 项及完整构建通过，日志 `/tmp/pbac-content-ui-tests-20261002.log`、`/tmp/pbac-content-ui-build-20261002.log`。

standard_cluster 两节点各 95 项、既有部署查询/删除跨节点双向撤权及临时资源清理通过，日志 `/tmp/pbac-content-cluster-20261002.log`；payload SHA256 `833336b5ed483bec148163491cec9c6668c1c2c09ed7e50b3d64ac7b1f869257`。308 迁移真实启动、认证 Tier1、前端健康通过，日志 `/tmp/pbac-content-stack-20261002.log`；当批内容代码 boot JAR SHA256 `7cc1194918e9a9a416b265e24cc83eb42a5ea4aced073387857062e97feb1275`。常规 Controller 漂移通过，日志 `/tmp/pbac-content-controller-drift-20261002.log`。

新增 VERIFY_WORKFLOW_CONTROLLER=1 真实 MVC 门禁，启用 Camunda 并关闭验证实例作业执行。首次运行暴露 e2e 原有 schema-update:create-drop，尝试创建历史表/索引并因已存在失败；没有将该失败记录为通过。已将真实库 e2e 配置及脚本固定 schema-update:false。只读核查关键表 ACT_GE_PROPERTY/ACT_RU_EXECUTION/ACT_HI_PROCINST 创建时间仍为 2025-12-26，运行/历史行数可读（3/5）；没有完整 DDL 前快照，不能据此证明所有索引完全未变。安全配置复验通过，日志 `/tmp/pbac-workflow-enabled-controller-drift-safe-20261002.log`。新增配置随后制品构建还须纳入指纹，不称前述 JAR 为最终 HEAD 全绿。

启用工作流的盘点为 355 个 MVC 入口、37 个 PBAC HTTP 匹配、285 个旧载体过滤器命中、264 个 PreAuthorize（计数重叠）；当前 Registry 有 36 个动作。工件 `target/pbac-http-entrypoints-workflow.json` 与 `target/pbac-operation-catalog-workflow.json`，均只证明实际注册/匹配，不证明每个最终 PEP，cutoverReady=false。普通 e2e 输出仍单独保留。脚本同时修正 macOS Bash 3 nounset 对空数组展开的兼容问题。


## 第五十批：引擎信息独立授权、旧工作流 Guard 退场与模型跨节点撤权（2026-10-02）

引擎信息使用平台专属 workflow:engine:read，最终执行器锁定当前平台来源/策略并只返回 engine/version。删除已配置 dbIdentityUsed:false 的 Camunda 身份租户 CRUD、前端裸 API 和 WorkflowAccessGuard；平台自身租户治理保留。309 移除对应旧载体并建立新动作，不复制存量 grant。旧关系仍是全量转换输入，不能据此宣称全平台清零。

后端最终 129 项通过（真实 MySQL/JPA/Camunda 97、ProcessController 18、HTTP metadata 14），日志 `/tmp/pbac-engine-tests-final-20261002.log`。前端 33 项及完整类型检查/构建通过，日志 `/tmp/pbac-engine-ui-tests-20261002.log`、`/tmp/pbac-engine-ui-build-20261002.log`。首轮测试策略 schema 与 action 不匹配，修正独立动作测试夹具后复验通过。

standard_cluster 两节点各 97 项；部署查询/删除和新增模型查询/写入均通过共享库双向撤权握手，观察端保留认证上下文，撤销提交后拒绝后续调用且模型状态不变；临时资源清理成功。日志 `/tmp/pbac-engine-cluster-20261002.log`，payload SHA256 `7cdbdb377a86078c2e1c01443c2a9f0784af979e807aeed784592b12612b7c4a`。模型握手使用真实最终 PEP 的 SQL 回调；完整 JPA/引擎生命周期另见第四十七、四十八批，不将握手称为浏览器或全部 HTTP 场景。

309 真实 SpringLiquibase 启动、认证 Tier1、前端健康通过，日志 `/tmp/pbac-engine-stack-20261002.log`；boot JAR SHA256 `3277ace73bba62ac37cea08d25f4badad8fd24b5105043f4622ffd4d3ef498da`。清理 web 模块旧字节码后检查实际 JAR：不包含 WorkflowAccessGuard.class，内嵌 e2e 配置为 schema-update:false。启用 Camunda、关闭作业和 DDL 的真实 MVC 门禁通过，日志 `/tmp/pbac-engine-controller-drift-20261002.log`：353 个入口、38 个 PBAC HTTP 匹配、282 个旧载体过滤器命中、261 个 PreAuthorize，计数重叠且不替代最终 PEP 证明。

上述均为脏工作区制品证据。其他控制面、平台工作流运行入口、全量授权转换、容量/故障/浏览器长会话和主业务切换继续推进，未关闭全部 14 项。


## 第五十一批：平台角色目录独立查询与混合策略包（2026-10-02）

GET /platform/roles/options 使用独立 platform:role:catalog:read，由 Identity Management 的 JdbcPlatformRoleCatalogExecutor 执行当前平台来源/策略/对象围栏，类型化策略在 limit 之前下推。仅平台实际角色可见，租户角色和平台承载的租户模板排除；读取不推导提交、审批或委派能力。关键词最多 128 字符、limit 1–500，来源围栏和提交到期检查生效。删除三个旧 canReadRoleCatalog、专用 PlatformRoleApprovalAccessGuard、裸候选 Repository/实体及旧实现；310 替换载体 OR requirements，不复制角色权限。

修复审批执行器使用本模块 Registry 编译全局策略包的问题：整包编译使用聚合目录，执行点仍限制在审批域；新增包含目录及审批策略的真实回归。模块边界门禁发现初稿 Identity Spring 对 Access Control JPA 依赖不符，已将执行器移至跨领域 Management，未放宽这条依赖限制。更新门禁中已退役审批事实/独立事务类断言，以及实际归属 Scheduling Runtime 的 TaskChainPolicy 路径；最终边界门禁通过，日志 `/tmp/pbac-role-catalog-boundaries-20261002.log`。

后端综合 104 项通过，日志 `/tmp/pbac-role-catalog-tests-delivery-20261002.log`；最终模块归属后 71 项通过（真实 MySQL/JPA 70、前置拒绝 1），日志 `/tmp/pbac-role-catalog-modular-tests-20261002.log`。覆盖分页前过滤、作用域、撤权/停用、审计故障、到期、外层事务拒绝、真实 HTTP、迁移不复制关系；HTTP 初次夹具遗漏异常转换过滤器而失败，补入 Spring Security ExceptionTranslationFilter 后通过。

最终 standard_cluster 两节点各 70 项，审批查询/写入和平台目录共享库双向撤权通过，临时资源清理成功；日志 `/tmp/pbac-role-catalog-modular-cluster-20261002.log`，payload SHA256 `2c2a1059eb30505da9d691db05963556eb47a902c4d8218cd06091304d4efcb6`。310 首次真实启动见 `/tmp/pbac-role-catalog-stack-20261002.log`；最终重建、真实启动、认证 Tier1 和前端健康通过见 `/tmp/pbac-role-catalog-modular-stack-20261002.log`；boot JAR SHA256 `a599c738fb3c2dfc601e6a093be2788592a64ac3a9e82ae9beb843c7a4daf514`，包内旧目录实现/仓库/实体/Guard 均为零。

启用工作流且禁用 DDL/作业的真实 MVC 门禁通过，日志 `/tmp/pbac-role-catalog-controller-drift-20261002.log`：353 入口、39 PBAC HTTP 匹配、281 旧载体过滤、260 PreAuthorize（重叠计数）。本批未变更前端协议，不将启动健康视作完整浏览器验收。审批页面准入与提交预检、其余控制面和全量转换/正式切换继续实施；上述为脏工作区制品证据，全部 14 项尚未闭合。


## 第五十二批：审批申请无写入预检与页面当前授权感知（2026-10-02）

新增 POST /platform/role-assignment-requests/precheck，绑定同一提交动作的独立执行点；可信目标/角色/操作事实、当前来源、TOTP 时效和业务前置与正式提交复用。预检只返回 204，不生成申请或角色关系，不颁发可复用授权凭证；正式提交仍在自己的事务内重新裁决。预检仅记录决策审计，业务变更审计仍留在真正写入路径。311 登记精确 POST 载体，不复制权限关系。

审批页面删除缓存权限字符串对队列准入与提交能力的推断，队列以实际服务端查询结果为准；打开申请表单只是准备意图，精确提案通过预检后才能提交。候选读取、表单预检、查询及变更反馈均有上下文代次保护，权限版本/主体变化立即关闭旧弹窗、清空候选和许可；200 ms 输入防抖，迟到许可不能恢复按钮，写入失败不自动重放。目录读取失败与提交权限不足不再混为一个错误提示。

后端 104 项通过（真实 MySQL/JPA 74、服务 9、HTTP metadata 7、策略 9、真实 Controller 5），日志 `/tmp/pbac-approval-precheck-tests-20261002.log`。新增预检无业务写入、预检后撤权、条件/业务状态变化及真实 HTTP 用例；初次编译发现抽取验证函数后的局部变量遗漏，已以共享 PreparedProposal 收口后复验。前端 19 项及完整类型检查/构建通过，日志 `/tmp/pbac-approval-precheck-ui-tests-final-20261002.log`、`/tmp/pbac-approval-precheck-ui-build-20261002.log`；同步删除旧 API 测试对已退役响应缓存的断言。

standard_cluster 两节点各 74 项，审批查询/写入、目录和申请预检均通过共享库双向撤权；自有临时资源清理成功。日志 `/tmp/pbac-approval-precheck-cluster-20261002.log`，payload SHA256 `1880e803b6c1a9dd16d2b496674654784f90b14aac3493aa2e06f649046d45a3`。311 真实 SpringLiquibase、应用启动、认证 Tier1 及前端健康通过，日志 `/tmp/pbac-approval-precheck-stack-20261002.log`；boot JAR SHA256 `58e24254694f6f5116a80a882adc706a1f0ef4d9ec3cfa686c5d943981a32580`。启用工作流、禁用 DDL/作业的真实 MVC 门禁通过，日志 `/tmp/pbac-approval-precheck-controller-drift-20261002.log`：354 入口、40 PBAC HTTP 匹配、281 旧载体过滤、260 PreAuthorize，计数重叠。模块边界及 32 文档门禁通过。

仍是脏工作区制品及隔离应用证据，未替代真实浏览器长会话、容量/故障矩阵、全量关系转换与主业务切换。平台用户等控制面及全局菜单投影继续迁移；不关闭全部 14 项。

## 第五十三批：平台用户档案与角色读取分权（2026-10-02）

`platform:user:read` 与 `platform:user:roles:read` 分别绑定列表/详情和绑定读取；最终应用查询使用当前平台主体、来源及发布事务围栏。对象条件在 SQL 分页/count 前下推，角色绑定独立过滤，档案 DTO 不再携带角色。移除三个 GET 的旧注解与 `canRead` 判断；前端从服务端获得可见结果，角色读取拒绝不会伪装为“没有绑定”，权限版本/作用域变化清理投影并丢弃迟到响应。载体 312 不复制旧授权。

本地定向数据库/服务/HTTP 测试 115 项及收尾 85 项通过，日志 `/tmp/pbac-platform-user-read-tests-verified-20261002.log`、`/tmp/pbac-platform-user-read-tests-delivery-20261002.log`；前端 22 项及构建通过，日志 `/tmp/pbac-platform-user-read-ui-tests-final-20261002.log`、`/tmp/pbac-platform-user-read-ui-build-final-20261002.log`。standard_cluster 两节点各 80 项和查询共享库双向撤权通过，清理通过，日志 `/tmp/pbac-platform-user-read-cluster-20261002.log`，payload SHA256 `3511dd4d19aff57fce6c0d4d314243e7a2d0cbbd6324f14f66e94135a3103e8f`。312 的真实应用启动与下一批合并验收，不能将本批查询过滤与旧全集角色写入组合部署为完整角色治理。

## 第五十四批：明确角色增删意图与逐角色委派（2026-10-02）

删除 `PUT /platform/users/{id}/roles` 全集替换契约和对应服务方法；新 `PATCH` 只接受 `addRoleIds/removeRoleIds`，禁止重复、交叉、非法 ID、空变更和超过 50 项变更。预检使用 `POST /platform/users/{id}/roles/precheck`，没有授权租约或业务写入。新增 `platform:user:roles:change` 的目标/内容摘要策略，再逐角色执行独立 grant/revoke 委派策略；严格平台来源、当前角色状态、目标状态、近期 TOTP 与提交时有效期共同约束。ONE_STEP 角色必须走审批；RBAC3 校验完整最终有效集合，未提及的隐藏/未来绑定保留原 ID 与期限。正式写入和 before/after 审计同事务，审计失败回滚，证据最大 1 MiB。313 清退旧 PUT 载体、不创建权限别名或复制旧关系。

前端仅计算可见初始集合与用户选择之间的明确差异；提交先预检，正式写入再次鉴权，不从过滤后角色数推断完整绑定状态。权限版本变化或关闭编辑器后，迟到预检不能触发写入；移除旧更新权限字符串对角色编辑的裁决。审批角色候选不可直接操作。

真实 MySQL 测试发现 JVM 时区与连接时区不同时 JPA Timestamp 导致 8 小时偏移；角色分配的 LocalDateTime 改为直接 JDBC 时间映射，锁定查询以显式 DATETIME 转换保持相同墙上时间。新增增量路径使用 PEP 时钟及配置存储时区；不宣称其他旧写链的所有时钟已完成治理。回归覆盖保留隐藏未来行、预检无写入、ONE_STEP 拒绝、预检后撤权、审计回滚和并发旧快照；日志 `/tmp/pbac-role-delta-mysql-verified-20261002.log` 共 99 项通过，HTTP/服务追加 31 项通过（`/tmp/pbac-role-delta-web-tests-20261002.log`）。前端 24 项及完整构建通过，日志 `/tmp/pbac-role-delta-ui-tests-final-20261002.log`、`/tmp/pbac-role-delta-ui-build-20261002.log`。

standard_cluster 两节点各 83 项通过；角色增量及预检、用户查询、审批/目录/申请预检均通过共享数据库双向撤权，自有资源清理通过。日志 `/tmp/pbac-role-delta-cluster-20261002.log`，payload SHA256 `49c6726b41870a544cb972c12703c8d774970d2865d690018a5d9982a588211a`。312/313 真实 SpringLiquibase、应用启动、认证 Tier1、前端健康通过，日志 `/tmp/pbac-role-delta-stack-20261002.log`，boot JAR SHA256 `a70b855f201e6f180135364426a0c27da48ea3ddf5f12117ac2d554d0ac80081`。启用工作流、关闭 DDL/作业的真实 MVC 载体检查通过：355 入口、45 PBAC HTTP 匹配、277 旧载体过滤、256 PreAuthorize（重叠计数）；日志 `/tmp/pbac-role-delta-controller-drift-20261002.log`。DDD 边界、文档契约与 diff 校验通过。以上均为脏工作区制品证据，未执行主业务授权切换或全量场景验收。

## 第五十五批：平台档案生命周期、拟变更状态与版本感知（2026-10-02）

平台用户创建和状态变更改为 `platform:user:profile:create/status`，最终事务 PEP 使用当前来源、真实目标身份、原状态、拟变更状态及显示名摘要。状态转换可由策略区分启用/停用，独立于档案读取及角色委派；创建/状态接口返回 204，不附带个人资料，不复制角色。删除 PlatformUserManagementAccessGuard、两处旧 PreAuthorize 和可能跳过重新鉴权的响应幂等缓存；前端同步 void 契约，以服务器最终裁决为准，作用域/版本变化后的迟到响应不恢复旧投影。裸详情 repository 查询退役。314 注册独立动作并替换载体 requirement，不复制旧授权。

生命周期变更支持可信 TOTP 的 RECENT/EXPIRED/UNKNOWN 策略事实，并将证明自然到期加入提交前围栏。before/after 变更审计同事务，审计失败或提交前证明到期回滚。显示名最多 64 字符，与真实列一致。平台档案状态和更新时间纳入权限版本；平台停用改变平台信号，不连带撤销租户成员身份。

最终真实 MySQL 86 项通过（包含拟变更策略拒绝、写权限不派生读取、来源撤权、审计失败、TOTP 到期及 314 无授权复制），日志 `/tmp/pbac-profile-mutation-delivery-20261002.log`；权限版本 17 项、真实 HTTP/Controller 18 项通过，日志 `/tmp/pbac-profile-mutation-verified-20261002.log`；最终 HTTP metadata 10 项及档案状态查询服务 1 项通过（`/tmp/pbac-profile-mutation-final-compile-20261002.log`）。前端 24 项及完整构建通过，日志 `/tmp/pbac-profile-mutation-ui-tests-20261002.log`、`/tmp/pbac-profile-mutation-ui-build-20261002.log`。

standard_cluster 最终两节点各 86 项、平台档案生命周期/角色增量/预检/查询等共享库双向撤权通过，自有资源清理通过。日志 `/tmp/pbac-profile-mutation-cluster-delivery-20261002.log`，payload SHA256 `651150ce392593081f1af38a2d423a0c1d0ad83bba892ecaa82c69990c7578df`。314 真实 SpringLiquibase 于初次启动成功执行（`/tmp/pbac-profile-mutation-stack-20261002.log`）；输入边界收尾后的最终启动、认证 Tier1 与前端健康再次通过（`/tmp/pbac-profile-mutation-stack-delivery-20261002.log`），boot JAR SHA256 `b2e6aa423bd561769d5df8904996ab4ebe40972d8395aa1a1c4c4c71c2856c0f`。启用工作流、禁用 DDL/作业的 MVC 载体检查通过：355 入口、47 PBAC HTTP 匹配、275 旧载体过滤、254 PreAuthorize（重叠计数，`/tmp/pbac-profile-mutation-controller-drift-20261002.log`）。本批仍为脏工作区隔离验收；不替代全平台切换、浏览器长会话和容量/故障矩阵。

## 第五十六批：角色载体 ID 混用接口退役（2026-10-02）

删除 GET/POST `/sys/roles/{id}/resources`、Service/Repository 的跨 menu/ui_action/api_endpoint 裸 ID 聚合查询、前端历史 API 导出；角色权限仍走明确的 `/permissions` 和 permissionIds。315 清理模板及租户的旧载体/requirement，不改 role_permission，不建立别名或转发。AGENTS 与规则源 93 同步新入口并由构建脚本生成 Cursor 产物，生成/校验通过。角色主 CRUD、成员/权限委派的完整 PBAC 迁移继续实施，本批退役不表示这些入口已迁移。

反向 HTTP 测试发现全局异常处理把未找到的静态资源/路由误报 500，已返回通用 404；旧工作流幂等注解测试仍要求已退役方法的响应缓存，已改为禁止 ProcessController 上的响应缓存注解，防止跳过当前 PEP。相关后端 61 项通过（`/tmp/pbac-role-resources-retirement-tests-final-20261002.log`），前端 15 项与完整构建通过（`/tmp/pbac-role-resources-retirement-ui-20261002.log`、`/tmp/pbac-role-resources-retirement-ui-build-20261002.log`）。真实 MySQL 86 项通过，包含315清除两种作用域旧载体及授权关系数量不变（`/tmp/pbac-role-resources-retirement-mysql-20261002.log`）。

standard_cluster 两节点各 86 项及共享库双向撤权通过，临时资源清理通过；日志 `/tmp/pbac-role-resources-retirement-cluster-20261002.log`，payload SHA256 `992b64032120cce674a74a0d931471a429bc34cc314216a16c339b691554e239`。315 真实应用启动迁移、认证 Tier1、前端健康通过，日志 `/tmp/pbac-role-resources-retirement-stack-20261002.log`；实际升级库只读聚合确认旧资源载体数为 0。boot JAR SHA256 `edf55f618303c2b2106946e7d5f212143bbc0183233be1c08068562f2e39ffb6`。启用工作流且禁用 DDL/作业的真实 MVC 检查通过：353 入口、47 PBAC HTTP 匹配、273 旧载体过滤、252 PreAuthorize（重叠计数），日志 `/tmp/pbac-role-resources-retirement-controller-drift-20261002.log`。DDD、文档契约与 diff 检查通过；仍是脏工作区制品，不声明全范围切换完成。


## 第五十七批：平台/租户角色基础查询与当前授权感知（2026-10-02）

`access:role:read` 绑定角色 list/detail/options，应用查询独立重验身份、精确管理作用域、当前平台或租户成员授权来源和策略发布；角色条件在分页/count 前下推，禁止从角色读取权限取得权限绑定。查询拥有事务、锁定来源/对象并在审计与提交前复核自然到期；可见 options 超过 500 条明确拒绝。删除三个 GET 的旧 PreAuthorize 与 RoleManagementAccessGuard.canRead。316 为平台模板和现有租户建立独立载体，不复制旧授权、不改变写入端点。

角色页面不再以登录期权限字符串阻止查询，权限版本/主体/作用域变化清空列表、选择与弹窗，迟到列表/候选响应失效；写按钮仍保持当前未迁移写链的拒绝边界。角色列表统一 page/size；模板角色候选改用明确的有界 options。通用 OAuth 异常处理扩展到 AccessDeniedException，应用最终 PEP 拒绝返回403。读取迁移不代表角色 CRUD、权限/人员全集替换、工作流基线发布已经完成迁移，主业务尚未切换。

定向后端35项通过（`/tmp/pbac-managed-role-read-web-20261002.log`）；真实 MySQL89项、HTTP元数据2项、保留写守卫1项通过（`/tmp/pbac-managed-role-read-mysql-20261002.log`）。覆盖平台策略分页、独立调用、撤权/到期、跨租户/成员撤销及316重复执行不扩权。前端15项和完整类型检查/构建通过（`/tmp/pbac-managed-role-read-ui-final-20261002.log`、`/tmp/pbac-managed-role-read-ui-build-final-20261002.log`），包含授权变化后迟到响应不能恢复旧作用域数据。

standard_cluster 两节点各89项、角色基础查询及既有控制面共享库双向撤权通过，自有资源清理通过；日志 `/tmp/pbac-managed-role-read-cluster-20261002.log`，payload SHA256 `5bb2299b4dfd8470769aa850a3ece0caf23013e0bd7c4de97870b98f4174d095`。316真实SpringLiquibase、应用启动、认证Tier1和前端健康通过（`/tmp/pbac-managed-role-read-stack-20261002.log`），boot JAR SHA256 `5e3e172fe75e749acfc783f69233d0c98e77da3bdd753b22812a81c69408a089`。启用工作流、禁用DDL/作业的MVC检查通过：353入口、50个PBAC HTTP匹配、270个旧载体过滤、249个PreAuthorize（重叠计数，`/tmp/pbac-managed-role-read-controller-drift-20261002.log`）。以上为脏工作区隔离验收证据，未替代全平台主业务切换和完整14项闭环。


## 第五十八批：角色权限明确增删与独立委派（2026-10-02）

角色权限写契约改为 `PATCH /sys/roles/{id}/permissions` 的 addPermissionIds/removePermissionIds，旧 POST 全集写入与删除全部绑定的 Repository 方法退役。`access:role:permissions:change` 对目标角色、状态、风险/审批模式和变更摘要裁决，再逐权限执行 `access:permission:grant/revoke`。同动作只读取一次当前来源快照，每个权限仍独立 PDP；跨租户、停用对象授予、授权到期、审计失败均拒绝，未提及绑定保留。支持同一可写 RR 外层事务组合，不使用独立业务提交；角色权限 before/after 审计以真实作用域和 roleId 同事务持久化。

角色属性 DTO/表单移除隐式 userIds/permissionIds，HTTP 拒绝退役字段；创建不再复制客户端 id。工作流角色基线仅传明确权限增删，弃用旧 permissionIds 变量，不把禁用角色等同于清空全部绑定。此处只收口委派调用及组合事务，未声明整个工作流业务连接器/异步执行授权已经迁移。严格 HTTP 解析拒绝小数、字符串 ID 和混入的全集字段。角色主 CRUD 和权限绑定读取仍待独立 PBAC 迁移。

前端资源树按载体类型区分 ID，相同裸 ID 不混选；仅从可见初始集合计算明确差异，隐藏绑定保留，读取失败不能提交。权限版本变化关闭并清空旧编辑器，迟到数据不能恢复许可；移除权限 PATCH 的响应幂等缓存。平台权限页同样只提交可见项增删。AGENTS/规则源93更新并生成校验通过。

后端阶段性123项通过（包含95项真实数据库及严格HTTP/Controller检查，`/tmp/pbac-role-permission-delta-final-20261002.log`）；追加真实 Controller→RoleService→JDBC PEP 与共享同动作来源优化后，最终真实数据库96项通过（`/tmp/pbac-role-permission-delta-delivery-20261002.log`）。前端25项、上下文收尾5项及最终完整构建通过（`/tmp/pbac-role-permission-delta-ui-final-20261002.log`、`/tmp/pbac-role-permission-delta-ui-context-20261002.log`、`/tmp/pbac-role-permission-delta-ui-build-final-20261002.log`）。

standard_cluster 两节点各96项、权限委派及既有控制面共享库双向撤权通过，自有资源清理通过；日志 `/tmp/pbac-role-permission-delta-cluster-20261002.log`，payload SHA256 `4877718a8830bf52d48006f74c74f73ba0f17dfd086799febe1f88bd942fa923`。317真实SpringLiquibase、应用启动、认证Tier1和前端健康通过（`/tmp/pbac-role-permission-delta-stack-20261002.log`），boot JAR SHA256 `5176f1c3f9c37288a3c73a53c811578e997699f4901805b7d0547f41e395577c`。工作流启用且关闭DDL/作业的MVC检查通过：353入口、51 PBAC HTTP匹配、269旧载体过滤、248 PreAuthorize（重叠计数，`/tmp/pbac-role-permission-delta-controller-drift-20261002.log`）。仍是脏工作区隔离验收，未切换主业务授权，不关闭全部14项。


## 第五十九批：角色权限绑定独立读取与裸查询清退（2026-10-02）

GET `/sys/roles/{id}/permissions` 改为 `access:role:permissions:read`，独立于角色基础读取和权限委派。最终应用查询要求当前来源、精确平台/租户作用域及策略发布，按角色/权限属性在SQL中过滤绑定，持有来源与目标范围锁并复核自然到期。返回值明确是可见绑定，不是完整替换集合；已与上一批明确增删接口联验，移除可见项不删除隐藏绑定，读取权限不派生委派能力。

移除旧 canAssignPermissions 读取裁决、旧包重复 RoleManagementAccessGuard、未被业务调用的 ResourceService.findByRoleId 裸载体查询及单角色裸绑定 Repository 查询；测试统一规范包 Guard，保留 CRUD/人员/约束守卫继续逐项迁移。前端打开权限编辑器不再依赖旧按钮权限字符串，实际读取与写入由当前 PEP 裁决；失败禁止提交。318更新平台模板及现有租户GET载体，不复制授权。

后端190项通过：98项真实数据库/HTTP应用链、40项角色/资源服务、4项HTTP元数据及48项Controller/保留约束守卫等（`/tmp/pbac-role-permission-read-verified-20261002.log`）；前端9项和完整构建通过（`/tmp/pbac-role-permission-read-ui-20261002.log`、`/tmp/pbac-role-permission-read-ui-build-20261002.log`）。标准集群两节点各98项，读取/委派及既有控制面共享库双向撤权通过，自有资源清理通过（`/tmp/pbac-role-permission-read-cluster-20261002.log`），payload SHA256 `27c2c9654d102bc02b43ae9b8a4d53ae6dd8da0371959832f632a65ec493b202`。

318真实SpringLiquibase、应用启动、认证Tier1和前端健康通过（`/tmp/pbac-role-permission-read-stack-20261002.log`），boot JAR SHA256 `2845f6d3365361c962aa7065aee5b345a8b62e899d421e01fca6044f0dc69acd`。工作流启用且关闭DDL/作业的MVC检查通过：353入口、52 PBAC HTTP匹配、268旧载体过滤、247 PreAuthorize（重叠计数，`/tmp/pbac-role-permission-read-controller-drift-20261002.log`）。运行产物中旧重复Guard class已不存在。仍为脏工作区隔离验收，不代表全平台或14项已闭环。


## 第六十批：角色属性生命周期、策略前后值与动态版本（2026-10-02）

角色创建/修改/删除通过 `access:role:create/update/delete` 最终应用 PEP：当前平台或租户成员授权来源、精确作用域、当前策略发布及可信 TOTP；锁定目标属性并同时提供原值/拟变更值。角色 code 不可变，属性变更不隐式分配用户或权限；创建仅返回201和新ID，更新/删除204，不暗含读取许可。删除检查授权、继承、互斥、先决条件、基数、数据范围及审批引用，有引用拒绝物理删除。输入捕获、业务变更和持久化审计共享可写RR事务；到期、审计失败或外层失败均回滚。工作流角色基线组合改用ID/void契约，但整个业务连接器与异步授权仍未完成迁移。

删除三个旧CRUD注解与旧Guard方法、角色属性DTO的客户端id及响应幂等缓存；HTTP拒绝id/userIds/permissionIds。前端只投影属性字段，编辑禁改code，主体/作用域/权限版本变化清空编辑状态并丢弃迟到响应。角色enabled/builtin/riskLevel/approvalMode/updatedAt进入授权版本指纹，避免绑定未变时角色治理属性变化不能触发会话刷新。319更新平台模板及现有租户三个载体，不复制旧授权。

后端最终接入143项通过（6服务、5HTTP元数据、132宿主，其中104真实MySQL/HTTP，`/tmp/pbac-role-definition-final-20261002.log`）；补充18项版本与1项HTTP幂等边界通过（`/tmp/pbac-role-definition-version-20261002.log`）。版本快照补入真实数据库后104项再次通过（`/tmp/pbac-role-definition-delivery-20261002.log`），覆盖作用域隔离、成员撤销、原值/拟值约束、TOTP到期及同事务审计。前端15项及缓存契约3项通过，完整类型检查/构建exit0（`/tmp/pbac-role-definition-ui-final-20261002.log`、`/tmp/pbac-role-definition-ui-cache-20261002.log`、`/tmp/pbac-role-definition-ui-build-final-20261002.log`）。

最终 standard_cluster 两节点各104项及角色属性、既有控制面共享库双向撤权通过，临时pods/secret/user/databases清理通过（`/tmp/pbac-role-definition-cluster-final-20261002.log`），payload SHA256 `21a59ddec78d5e48e2ad304e880a9d846d64c58cfd54acf53280e06728ff8d96`。319真实SpringLiquibase执行成功，最终JAR启动、认证Tier1与前端健康通过（`/tmp/pbac-role-definition-stack-20261002.log`、`/tmp/pbac-role-definition-stack-final-20261002.log`），最终JAR SHA256 `0d54cc426427edbef85d0ce07d8be0b239980d55f8d5c60c09703896e57597f6`。实际MVC检查353入口、55 PBAC绑定、265旧过滤、244 PreAuthorize（重叠计数，`/tmp/pbac-role-definition-controller-drift-20261002.log`）。DDD、文档契约、diff及规则生成校验通过。基准HEAD仍为b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b，证据对应脏工作区制品，未切换主业务，不将局部验收记为14项全部闭环。


## 第六十一批：未注册身份插件及裸角色查询清退（2026-10-02）

源码及注册检索确认 CamundaIdentityProvider、CamundaIdentityProviderSessionFactory、CustomIdentityPlugin 只由彼此和自身单测引用，没有组件、Bean或SPI注册。删除三类及随之失效的提供者测试，同时删除它们独占的公共 RoleService.findById 裸角色查询；保留仍有运行消费者的 CamundaIdentityBridgeFilter。Camunda适配模块不再直接依赖Access Control Spring角色服务，改为实际使用的Access Control JPA策略适配依赖；DDD守卫禁止退役插件回流。历史文档中的当前态引用同步清理，不将静态删除误报成所有工作流授权均完成。

后端106项通过（97真实MySQL工作流、3身份桥、6角色服务，`/tmp/pbac-identity-adapter-retirement-20261002.log`）。standard_cluster两节点各97项，工作流查询/删除和模型查询/变更共享库双向撤权及临时资源清理通过（`/tmp/pbac-identity-adapter-retirement-cluster-20261002.log`），payload SHA256 `c16b5318424e02145cd8653c7e9acbd2228bb3731d47f4b7577ba473ca1c8dd5`。实际制品启动、认证Tier1和前端健康通过（`/tmp/pbac-identity-adapter-retirement-stack-20261002.log`）；检查嵌套模块JAR确认退役类不存在、现有身份桥仍在，JAR SHA256 `fa2ea59c0c13ca7d0fc6ac0064757423d19c39dd55954b660d4784891cfb3659`。DDD/文档/diff通过；HTTP端点未变。本批仍是脏工作区隔离证据，主业务未切换。

## 第六十二批：受限存量快照的明确动作映射草案（2026-10-02）

新增 `scripts/platform/pbac/role_definition_action_rules.json`，仅登记已核对的 system:role:create/edit/delete/batch-delete 到 access:role:create/update/delete。规则扩展按完整旧码精确匹配，显式有限目标列表，不按前缀或新目录自动展开；重复来源、未知目标、无证据规则拒绝，未使用的规则也先校验。映射仍绑定环境、原始关系摘要和目标动作目录，不写数据库、不证明策略或数据条件等价。

Python19项通过（`/tmp/pbac-action-mapping-draft-tests-20261002.log`），覆盖旧通配不随新增动作扩张及规则精确匹配。对用户已授权的0600快照生成同目录内三个0600文件：operation-catalog-role-definitions-20261002.json、action-mapping-role-definitions-20261002.json、action-mapping-role-definition-gaps-20261002.json。结果：8个被引用权限记录、8条关系有明确动作映射，尚缺134个权限记录映射，cutoverReady=false。快照文件SHA256为 `7d80e1b4115c409ba189895df99a848afc5b4da216c06473f0dc0fe7dc11fc6c`（文件字节摘要，与工具内部关系sourceSha256不同）。未映射全部权限、未转换数据条件、未执行转换，不能关闭12/13项；正式切换必须重新冻结写入并采集原子快照。


## 第六十三批：权限目录、反向绑定与启停独立策略（2026-10-02）

权限 list/detail/options 通过 access:permission:read 最终查询策略，反向角色绑定另走 access:permission:roles:read；基本 DTO 不再夹带绑定数量或明细。精确平台/租户作用域和当前来源围栏、SQL 策略过滤、查询预算、审计及提交前到期校验同时生效。角色委派选择器直接读取权限目录，不再从 menu/ui_action/api_endpoint 载体树推导可委派权限；仅提交明确可见增删，隐藏绑定保留。前端上下文变化及取消详情使迟到响应失效。

权限启停通过 access:permission:status:update 对锁定原值/拟值、内置属性和可信 TOTP 裁决，业务更新与审计同事务，不隐式读回或改变绑定；PATCH 返回204，拒绝未知字段。删除旧 PermissionManagementAccessGuard 及两套裸权限 Repository/Entity。320/321 为平台模板和既有租户建立独立载体，不复制授权。

后端113项真实数据库/HTTP应用测试及17项HTTP/元数据测试通过（/tmp/pbac-permission-control-final-20261002.log），前端9项及完整类型检查/构建通过（/tmp/pbac-permission-control-ui-delivery-20261002.log、/tmp/pbac-permission-control-ui-build-final-20261002.log）。standard_cluster 两节点各113项、目录/反向绑定/启停及既有控制面共享库双向撤权通过，自有资源清理通过（/tmp/pbac-permission-control-cluster-20261002.log），payload SHA256 `9d9f6898cf16fa9d7bbc87d3381bfd56d8c5469f93d8b559e57e673e61cd7876`。

320/321 真实 SpringLiquibase、应用启动、认证Tier1与前端健康通过（/tmp/pbac-permission-control-stack-20261002.log）。制品检查退役权限类不存在，JAR SHA256 `4ee18d10a7df4502295b107161a7975ba2bf96a897bd072598dc41e80b30462f`。工作流启用、DDL/作业关闭的MVC检查通过：354入口、60 PBAC绑定、261旧过滤、240 PreAuthorize（重叠计数；/tmp/pbac-permission-control-controller-drift-20261002.log）。证据仍对应脏工作区制品，主业务未切换，不将局部验收当作14项闭环。


## 第六十四批：授权审计保留期清理的作用域隔离（2026-10-02）

发现原 purge 服务按时间全局删除日志，未限定租户。改为独立 audit:authorization:purge 当前作用域最终命令：平台只清理平台记录，租户只清理自身；拒绝客户端 tenantId/未知及重复参数，HTTP保留期非法值返回400。原裸 Service/Repository 全局删除和旧 canPurge 守卫移除，不保留回退。当前来源、策略发布、可信 TOTP/期限受提交围栏保护；清理结果审计与业务同事务，审计失败、外层失败及自然到期均回滚。保留期1–3650天、最多10000行、500行分块；超预算整体拒绝。323作用域/时间/ID索引限定扫描和锁范围，容量SLO仍待全平台验收。

前端清理说明明确当前作用域，不跟随平台租户查询筛选；删除旧权限字符串和响应幂等缓存，授权上下文变化关闭弹窗并丢弃迟到成功提示。322更新平台模板及已有租户载体，不复制授权。启动载体门禁同步新动作；集群验收包显式包含322/323。初次集群包漏带迁移、初次启动门禁仍期待旧动作，均已修复并重跑；失败运行临时资源已清理。

最终后端139项通过：118真实MySQL/实际HTTP应用链、12 Controller边界、8保留审计读/导出Controller与Guard、1精确HTTP元数据（/tmp/pbac-audit-retention-verified-20261002.log）。覆盖跨租户、未知/重复参数、认证到期、源撤权、同事务审计、10001行拒绝及501行分块。前端12项通过，含清理在途授权变化（/tmp/pbac-audit-retention-ui-context-20261002.log）；完整类型检查/构建exit0（/tmp/pbac-audit-retention-ui-build-final-20261002.log）。

standard_cluster 两节点各118项及审计清理/既有控制面共享库双向撤权通过，自有资源清理通过（/tmp/pbac-audit-retention-cluster-final-20261002.log），payload SHA256 `6d3251b61d17c5ce8da3db66a853a55b9e919e54d6cfe78ea48b5ff86ded0177`。322/323真实SpringLiquibase成功，最终启动/模板闭包/认证Tier1/前端健康通过（/tmp/pbac-audit-retention-stack-20261002.log、/tmp/pbac-audit-retention-stack-final-20261002.log），JAR SHA256 `ab9daa7648d9bdd6dbaddafaebd32470e945845c15ba8d87a463e4a914f86cf0`。实际MVC检查通过：354入口、61 PBAC绑定、260旧过滤、239 PreAuthorize（重叠计数；/tmp/pbac-audit-retention-controller-drift-20261002.log）。DDD/文档/diff通过。清理测试仅使用自有合成日志，未调用主业务库清理；审计查询/导出仍待迁移，主业务未切换，14项未全部闭环。


## 第六十五批：授权审计查询与独立同步导出（2026-10-02）

授权审计分为租户 /sys/audit/authorization 与平台 /platform/audit/authorization；使用不同动作/资源类型和精确HTTP域准入，内部调用仍重验当前身份、作用域、来源和发布。平台治理投影保留实际归属租户和当前生命周期，租户不能使用平台治理投影。列表/count、汇总、按事件/用户查询都先下推策略；JSON筛选按真实键值匹配，不将requirementGroup=1误匹配10。未知生命周期不返回，DECOMMISSIONED导出行需近期TOTP和理由/工单，省略租户过滤也不能绕过。

导出独立授权，在同一当前授权事务内同步生成有界CSV，生成和提交前复核期限；超行数/字节预算、审计失败或到期不交出响应。记录导出理由/工单、请求租户、行数与epoch，PREPARED不代表网络下载成功。文本公式前缀转义与16MiB响应预算同时应用；保留认证审计CSV回归。删除AuthorizationAuditService的裸查询/内存汇总、Repository裸查询、旧AuthorizationAuditAccessGuard和对应生命周期白名单；保留写审计与其他未迁移审计能力。新的真实SQL/HTTP测试替代旧载体Guard测试。

平台授权审计页面全部调用平台专用API，包括保留期清理；前端基本字段nullability与Long scopeId同步。权限上下文变化清空列表/统计/弹窗并使在途导出失效，迟到Blob不触发下载。324增加平台治理载体并替换租户查询载体，不复制授权，平台新载体仅在平台建立；尚未完成的平台模板整体分层/菜单PBAC仍按剩余卡处理。

后端146项通过，包括124项真实MySQL/实际HTTP，3写审计、3HTTP元数据、12审计Controller、4保留生命周期守卫（/tmp/pbac-audit-query-delivery-20261002.log）。前端18项和完整类型检查/构建exit0（/tmp/pbac-audit-query-ui-final-20261002.log、/tmp/pbac-audit-query-ui-build-20261002.log）。standard_cluster两节点各124项，审计读取/导出及既有控制面共享库双向撤权通过，临时资源清理通过（/tmp/pbac-audit-query-cluster-20261002.log），payload SHA256 `5d0f17aaf60ae724511f5e902e90cafc81db6833851e34136acf22e04daaf8e2`。

324真实SpringLiquibase、实际应用启动、模板闭包、认证Tier1和前端健康通过（/tmp/pbac-audit-query-stack-20261002.log），JAR SHA256 `6d0bcb10633e908aedc115b60a2a86519533a5b0b6122ec358468351c0349bc1`，制品无退役授权审计Guard。实际MVC检查通过：360入口、72 PBAC绑定、255旧过滤、234 PreAuthorize（重叠计数；/tmp/pbac-audit-query-controller-drift-20261002.log）。DDD/文档/diff通过。认证审计、其他控制面、全域字段治理、异步下载与容量/正式切换仍待完成；这些证据仍为脏工作区隔离验收，不关闭全部14项。


## 第六十六批：认证审计管理查询/导出及会话投影（2026-10-02）

工作区基线 HEAD `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`，含既有未提交变更；本批覆盖 S03/S05/S07/S10/S11/S12/S15/S18/S21 的认证审计管理子集，不是最终 HEAD 或全部场景完成声明。

新增 AuthenticationAuditQueries、AuthenticationAuditReadMetadata、JDBC 最终查询 PEP 与精确 HTTP metadata，平台 `/platform/audit/authentication` 与租户 `/sys/audit/authentication` 各自 list/summary/export。先按当前来源/发布/生命周期及行策略过滤，再分页、计数和汇总；用户名精确匹配，导出独立授权，DECOMMISSIONED 行要求可信近期 TOTP 与理由/工单。预算沿用授权审计查询，超限/到期/审计失败不返回准备好的响应。CSV改为当前事务内生成的有界同步字节，PREPARED审计不宣称传输成功。

SQL明确列投影，原始 session_id 不进入 JDBC 返回集；JSON/CSV只返回 SHA-256 sessionReference，无sessionId别名。前端 TS/展示同步，平台页面调用独立平台API，身份/作用域/权限版本变化清空数据并丢弃在途下载。删除旧 AuthenticationAuditAccessGuard、管理 search/summarize 服务和无消费者查询，清理旧生命周期 allowlist 和前端权限常量；个人登录历史仍有独立旧仓储消费者，历史存储仍保留原始字段，未冒充全域字段治理完成。

后端146项通过：130真实MySQL（含6新增认证审计反例）、6实际适配Controller、4写审计、2HTTP元数据、4保留生命周期守卫；日志 `/tmp/pbac-authentication-query-delivery-20261002.log`。前端审计14项通过，完整类型检查/构建通过，日志 `/tmp/pbac-authentication-query-ui-all-20261002.log`、`/tmp/pbac-authentication-query-ui-build-20261002.log`。初次6个新用例因夹具复制了旧资源类型而拒绝发布，修正为独立认证事件资源后全绿，没有放宽编译校验。

standard_cluster 两节点各130项、共享库认证审计查询/导出双向撤权及既有控制面回归通过，临时pods/secret/user/databases清理通过；日志 `/tmp/pbac-authentication-query-cluster-20261002.log`，payload SHA256 `d4d309f71caebe772a6cc4f2478e8811c6731cae3beed77848eb3429506a37f1`。325真实SpringLiquibase、实际应用启动、模板闭包、认证Tier1及前端健康通过；日志 `/tmp/pbac-authentication-query-stack-20261002.log`，JAR SHA256 `026c9a364071942440e5d26bf16dceacfee82cf539716afe567d15ba563793c1`，制品不含旧认证审计Guard。新增权限不复制授予；主业务集群未切换。

实际MVC检查通过：363入口、78 PBAC HTTP绑定、252旧过滤器、231 PreAuthorize（重叠计数）；日志 `/tmp/pbac-authentication-query-controller-drift-20261002.log`。继续迁移其他控制面、个人历史、菜单及异步执行消费者，并完成存量授权转换/不扩权对账、容量与正式切换；全部14项仍按唯一任务清单验收。


## 67. 租户角色成员明确增删与强制约束（2026-10-02）

工作区基于 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`，包含未提交修改，不是最终HEAD全绿。退役 `/sys/roles/{id}/users` GET/POST及角色侧全集替换服务；新增 members GET/PATCH、member-candidates GET。HTTP精确元数据准入，应用查询/命令最终裁决；直接TENANT范围，未引入ORG/DEPT旧模型桥接。读取不推导授予，前端支持仅授予权限；撤回使用可见分配ID，隐藏/未来分配不受影响，切换上下文丢弃旧弹窗结果。

强制约束不受旧灰度开关控制。真实MySQL使用实际角色基数仓库验证超额拒绝、撤回后新增的原子替换与未来分配保留；另覆盖逐成员拒绝无部分提交、近期TOTP到期、同事务审计失败回滚、旧HTTP入口404、伪造范围/旧载荷拒绝。后端173项通过（含137项真实MySQL）；日志 `/tmp/pbac-role-member-delivery-final-20261002.log`。前端17项加RoleForm定向1项通过，完整类型检查/构建通过；日志 `/tmp/pbac-role-member-ui-final-20261002.log`、`/tmp/pbac-role-member-form-final-20261002.log`、`/tmp/pbac-role-member-ui-build-20261002.log`。

standard_cluster 两节点各137项、共享库双向远程撤权后成员读取/候选/变更拒绝通过；自有pods/secret/user/databases清理通过。日志 `/tmp/pbac-role-member-cluster-20261002.log`，payload SHA256 `9cb5f12398ffb911c9f6dda99501fe5559d0c05b9cdf23f5ad4d6b928c3cd9fd`。326真实SpringLiquibase迁移、应用启动、模板/认证Tier1与前端健康通过；日志 `/tmp/pbac-role-member-stack-20261002.log`，JAR SHA256 `fd50715102395bd62a94f4130521a40deff4c2b55592bb91c6f83961ac9c25a9`。新增权限未复制授予，主业务集群未切换。

实际MVC/数据库载体无漂移：364入口、81 PBAC绑定、250旧过滤器、229 PreAuthorize（重叠计数）；日志 `/tmp/pbac-role-member-controller-drift-20261002.log`。DDD、文档契约32项、规则生成/校验和diff检查通过。用户侧角色全集替换、约束控制面、个人登录历史和其余业务消费者仍需迁移；存量转换、容量、风险来源及全范围切换不能由本批证据替代。


## 68. 个人登录历史的当前主体与独立策略（2026-10-02）

基于 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b` 的脏工作区。`/sys/users/current/login-history` 使用 `account:login-history:read` / `self-login-event` 最终查询端口；删除按用户名查主体后裸读仓库的链路及旧过滤器认证豁免。固定本人/LOGIN/精确域谓词与策略共同参与count及分页；平台本人历史不跨租户。响应不含Session/JTI字段，管理审计权限不推导个人历史权限；客户端不接受userId/tenantId筛选，权限变化丢弃在途数据并清空历史。

后端160项通过，含141项真实MySQL：稳定用户ID、本人/租户/平台隔离、独立权限、分页预算、提交到期、审计失败、真实HTTP伪造参数400与撤权403。日志 `/tmp/pbac-self-login-delivery-final-20261002.log`。初轮HTTP参数拒绝错误地映射500，已改统一校验异常后复验；没有放宽授权。前端2项竞态/拒绝回归及完整类型检查/构建通过，日志 `/tmp/pbac-self-login-ui-20261002.log`、`/tmp/pbac-self-login-ui-build-20261002.log`。

standard_cluster 两节点各141项和个人历史共享库双向远程撤权通过，自有资源清理通过，日志 `/tmp/pbac-self-login-cluster-20261002.log`；payload SHA256 `4de94a1834572754409642a9c43908caf5dee62800f2a5489e68b1e8508afa5d`。327实际SpringLiquibase、应用启动、认证Tier1/模板/前端健康通过，日志 `/tmp/pbac-self-login-stack-20261002.log`；JAR SHA256 `d502f005dc638c7f95f7d263e34cdd231205104d06b1569a77c92b7753441ae6`。新增权限未复制授予，主业务集群未切换。

实际MVC与载体检查通过：364入口、82 PBAC绑定、250旧过滤器、229 PreAuthorize（重叠）；日志 `/tmp/pbac-self-login-controller-drift-20261002.log`。文档契约32项、DDD与diff检查通过。所有14项状态仍以任务清单为准，剩余业务迁移/转换/容量/正式切换不由个人查询验收代替。


## 69. 用户属性与角色分配写链分离（2026-10-02）

同一脏工作区，基准HEAD仍为 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`。用户属性DTO移除roleIds并拒绝未知字段（空roleIds同样拒绝），创建/更新服务删除隐式角色全集替换；前端UserForm移除角色选择、角色预载和roleIds提交。此证据只覆盖属性写链分离，不覆盖当时仍待迁移的独立用户角色入口。

39项后端回归、2项前端表单回归、完整类型检查/构建、实际前后端启动通过；日志 `/tmp/pbac-user-profile-role-separation-backend-20261002.log`、`/tmp/pbac-user-profile-role-separation-ui-20261002.log`、`/tmp/pbac-user-profile-role-separation-ui-build-20261002.log`、`/tmp/pbac-user-profile-role-separation-stack-20261002.log`。JAR SHA256 `0ffafd36bed1a456af094b9de90ae11e62c9b733488e237f5cac7ce10207a4e7`。本批无新增数据库迁移和集群验收，不借用上一批集群结果宣称最终制品已集群验证；规则生成/校验、DDD通过。


## 70. 用户侧角色明确增删及HTTP准入补齐（2026-10-02）

同一基准HEAD的脏工作区。退役 GET/POST `/sys/users/{id}/roles` 及UserService旧替换/直接查询方法，新增 role-assignments GET/PATCH 与 role-candidates GET。命令独立 `access:user:roles:change`，读取/逐角色grant/revoke共用角色成员关系策略；按显式分配ID撤回，隐藏/未来分配保持原样，50项上限、强制不变量与同事务审计。用户表单已不隐式赋权，独立分配弹窗只处理单用户，不再用多用户循环伪装原子批量；独立查询拒绝及上下文变化时丢弃旧数据。

复查发现第67批角色成员Metadata虽被盘点但DefaultSecurityConfig未显式绑定其AuthorizationManager，当时落入authenticated准入，最终应用PEP仍执行。本批已补齐角色成员和用户角色的显式HTTP管理器绑定；第67批证据不能解释为当时已验证实际SecurityFilterChain的完整接线。

后端179项通过（含145项真实MySQL），覆盖隐藏未来分配、查询过滤、部分grant拒绝整批回滚、外来分配ID拒绝、旧入口404、旧载荷/伪造范围400、撤权403、近期TOTP到期和同事务审计回滚。日志 `/tmp/pbac-user-role-delta-delivery-final-20261002.log`。前端19项及完整类型检查/构建通过，日志 `/tmp/pbac-user-role-delta-ui-20261002.log`、`/tmp/pbac-user-role-delta-ui-build-20261002.log`。

standard_cluster 两节点各145项及共享库用户角色读取/候选/变更双向远程撤权通过，临时资源清理通过；日志 `/tmp/pbac-user-role-delta-cluster-20261002.log`，payload SHA256 `1d8aaa27afa1f85166d7fe12f9103653729e0e1cb5964650253b9d1f3b0158c1`。328实际SpringLiquibase、应用启动、认证Tier1/模板与前端健康通过；日志 `/tmp/pbac-user-role-delta-stack-20261002.log`，JAR SHA256 `601341f3927f6a4eb4bb3e26692d48d6bcef7f1111a6c1ad66eb9b7ec5351572`。实际MVC载体检查通过：365入口、85 PBAC绑定、248旧过滤器、227 PreAuthorize（重叠），日志 `/tmp/pbac-user-role-delta-controller-drift-20261002.log`。主业务集群未全范围切换。

租户初始管理员初始化仍使用旧专用分配同步链，用户有效角色展示消费者、角色约束控制面及其余业务迁移仍待处理；不把本批直接租户分配验收等同于这些链路或全部14项完成。规则生成/校验、DDD、32项文档契约与diff检查通过。


## 71. 实际 HTTP 安全链接线矩阵（2026-10-02）

同一基准 HEAD 的脏工作区。新增测试专用准入期望清单，通过实际匹配的 SecurityFilterChain / AuthorizationFilter 验证每个已绑定 PBAC 的 MVC 入口；生产仍使用明确的管理器绑定。矩阵发现并补齐平台审批预检、平台用户查询/创建/启停与角色查询/变更等 9 个遗漏绑定。遗漏时最终应用 PEP 仍执行，但 authenticated 准入不能算完整 HTTP 接线。

85 个入口 × 4 种作用域状态 × 2 种认证状态，共 680 组实际链路检查通过；365 个 MVC 入口、85 PBAC 绑定、248 旧过滤器、227 PreAuthorize 为重叠计数。日志 `/tmp/pbac-http-admission-matrix-final-20261002.log`。实际前后端启动、认证 Tier1 与模板检查通过，日志 `/tmp/pbac-http-admission-stack-20261002.log`；JAR SHA256 `1b2be7f0f3e18c672509b5098fbbf137c53363497e8e1d827ab23d44fb7b0e26`。规则生成/校验、DDD、32 项文档契约及 diff 检查通过。

此矩阵验证 HTTP 准入接线，不替代最终应用 PEP、完整 MFA 场景或路径模糊测试。本批未另跑集群，不将第 70 批 payload 当作本批最终制品的集群证据。主业务集群未全范围切换，全部 14 项状态仍以任务清单为准。


## 72. 平台角色命令保护非当前授权来源（2026-10-02）

同一基准 HEAD 的脏工作区。平台按角色 ID 的预检、直接增删和审批执行在目标用户锁内同时读取当前及全部来源，目标角色存在非当前分配时整批拒绝。禁止将未来分配删除后立即授予，也禁止撤回当前角色时误删未来、过期或禁用来源；原始分配 ID、状态及有效期保持原样。当前角色的正常显式增删及未涉及角色保持原契约。此修复没有新增历史兼容入口，不替代待完善的分配级平台治理命令。

9 项角色分配服务测试与 146 项真实 MySQL 测试通过，新增反例涵盖未来、过期、禁用三种来源 × grant/revoke × 预检/直接变更/审批执行，并验证失败后记录完全不变。日志 `/tmp/pbac-platform-source-boundary-verified-20261002.log`。首次沙箱运行因不能连接本机 MySQL 失败，获工具许可重跑后通过，未将环境失败算作代码通过。

standard_cluster 两节点各 146 项、共享库双向远程撤权及临时 pods/secret/user/databases 清理通过，日志 `/tmp/pbac-platform-source-cluster-20261002.log`；payload SHA256 `bf61082dfd79c7ab4878aac0a6d0804807295282045e4c4a79572b2c4fa87667`。实际前后端启动、模板与认证 Tier1 通过，日志 `/tmp/pbac-platform-source-stack-20261002.log`；JAR SHA256 `35fc01c39d830e858908c00f6d8e15a20ea597bafa493518bb39fc9c6cab82cb`。本批无新增迁移或前端传输契约变化。DDD、文档契约及 diff 检查通过。

平台约束控制面、全业务入口、授权转换与正式切换仍未闭合；主业务集群未全范围切换，本批隔离验收不关闭全部 14 项。


## 73. 平台强制角色约束与当前基数读取（2026-10-02）

同一基准 HEAD 的脏工作区。平台预检、直接增删及审批执行改用强制角色约束入口，与租户 PBAC 分配一致，历史 RBAC3 灰度开关不能跳过约束。入口仅接受精确 PLATFORM/TENANT 事实，展开角色仍须属于当前域。强制基数检查使用有限额的当前锁定读，按主体去重计数；超过 10000 行整体拒绝。审批单次写入复用同一观察时间，不在插入时另取时钟。

测试夹具的平台分配写链从约束 mock 切为真实服务及真实 JPA 仓库。关闭旧开关时平台基数超额在预检/直接变更/审批执行均拒绝，释放名额后成功。另以真实 REPEATABLE_READ 事务先建立旧快照，再从独立连接提交新分配，证明普通查询仍看不到新行、强制校验却看到并拒绝超额。

本机 148 项真实 MySQL 加 24 项角色服务/约束单测通过，日志 `/tmp/pbac-platform-mandatory-current-20261002.log`；相关审批服务 9 项、原子性 3 项及并发角色写入 6 项通过，日志 `/tmp/pbac-platform-mandatory-related-20261002.log`。standard_cluster 两节点各 148 项、共享库双向撤权与自有资源清理通过，日志 `/tmp/pbac-platform-mandatory-cluster-20261002.log`；payload SHA256 `eda37ca6def827d92759c3a96076ee198d231b21f5274124a69e11bade74ad78`。

实际应用及前端启动、模板与认证 Tier1 通过，日志 `/tmp/pbac-platform-mandatory-stack-20261002.log`；JAR SHA256 `aec9abbfc866ac7dd71bdc37d4a03b8c6ea1b4a43a8ac7283f833540b5d295e1`。规则生成/校验、DDD、文档及 diff 检查通过。本批没有 DDL 或前端传输契约变化；角色约束控制面、完整并发容量/故障矩阵、全域转换与正式切换仍待闭合，主业务集群未全范围切换。


## 74. 清除未使用的隐式赋权用户传输模型（2026-10-02）

同一基准 HEAD 的脏工作区。删除无生产调用方的 application.oauth.model.UserCreateUpdateDto 及其配套 PasswordConfirm/PasswordConfirmValidator；该 DTO 仍带 roleIds，容易被误用而恢复已退役的属性表单隐式赋权。保留实际 API 使用的 infrastructure.auth.user.dto.UserCreateUpdateDto 与其密码校验器，原测试改为验证实际模型。DDD 门禁改为要求规范模型存在、三项退役类不存在。

清理 Identity Spring 模块构建输出后重新编译，33 项现有用户服务/Controller/模型密码校验回归通过，日志 `/tmp/pbac-user-dto-retirement-20261002.log`。实际前后端启动、模板和认证 Tier1 通过，日志 `/tmp/pbac-user-dto-stack-20261002.log`；JAR SHA256 `adb0bc73fb794720a6d30b7b576b3d93d8c97fc16cead395be28abb01e155fca`。逐个检查可执行 JAR 内一方模块，确认退役类不残留。DDD、文档契约及 diff 检查通过。

本批无数据库或前端契约变化，未另跑集群，不将第 73 批 payload 视为本批最终制品的集群证据。全业务 PBAC 迁移、转换与正式切换仍未完成。


## 75. 角色约束违规查询的最终 PBAC（2026-10-02）

同一基准 HEAD 的脏工作区。平台及租户 GET /role-constraints/violations 接入独立动作 access:role-constraint:violations:read、精确 HTTP metadata/AuthorizationManager 及最终 SQL 查询 PEP。移除两处旧授权注解和旧 Guard 的违规读取分支；平台只读 NULL 所属域，租户只读可信当前域，策略先过滤再计数分页。支持类型化主体/作用域/违规类型与编码谓词，限制分页、偏移和排序，拒绝外层事务旧快照，审计失败或提交到期不返回结果。Access Control Spring 显式声明 Jackson 3 依赖。

前端同步独立动作投影，平台/租户权限版本变化丢弃旧响应。租户仅违规读取用户不再被约束规则读取权限挡住，也不会请求角色或约束规则列表。188 项后端通过，含 152 项真实 MySQL；日志 `/tmp/pbac-violation-delivery-final-20261002.log`。新增四项查询反例后续针对夹具修复复验通过，日志 `/tmp/pbac-violation-focused-shared-fix-20261002.log`。前端 15 项与完整类型检查/构建通过，日志 `/tmp/pbac-violation-ui-final-20261002.log`、`/tmp/pbac-violation-ui-build-final-20261002.log`。

standard_cluster 两节点各 152 项通过，首次共享撤权因夹具表扩展后按位置插入失败、资源清理成功；该轮不计整体通过。修复完整初始化顺序后，独立重跑共享库双向撤权，违规查询及既有消费者拒绝已提交远程撤销，自有资源清理通过。单场景日志 `/tmp/pbac-violation-cluster-20261002.log`，payload SHA256 `d8710957f2c1498807eae27b829ad93b8b9488f6a8c47351be06a21e1aa2ea87`；最终共享日志 `/tmp/pbac-violation-cluster-shared-verified-20261002.log`，payload SHA256 `1a4a4264bd74cf322fe9a3ba7956eec3ef2d58357693ded118cca88d6a7275d0`。两组证据用途分开，未把失败轮次或不同 payload 合并成同一制品全绿声明。

329 真实 SpringLiquibase 执行成功（2026-10-02 19:07），后端、模板、认证 Tier1 和前端启动通过；日志 `/tmp/pbac-violation-stack-20261002.log`。直接依赖声明后的最终启动日志 `/tmp/pbac-violation-final-stack-20261002.log`，JAR SHA256 `ce81b8ec4e652117f72bc70b1b2dae76d6c9bec36e1306677641c5d7291f024f`。实际 MVC/载体与安全链接线验证通过：365 入口、87 PBAC 绑定、696 组准入检查、246 旧过滤器、225 PreAuthorize（重叠），日志 `/tmp/pbac-violation-controller-drift-20261002.log`。规则、DDD、文档与 diff 检查通过；新增权限不复制授予，约束规则控制面及主业务全范围切换仍未完成。


## 76. 更新受限动作映射草稿（2026-10-02）

离线规则统一为 scripts/platform/pbac/reviewed_action_rules.json，原第 62 批 role_definition_action_rules.json 的四条精确规则原样保留；新增五个保持原名的平台审批动作，以及旧 system:role:constraint:violation:view 到独立违规查询动作。禁止按通配符、菜单或新增动作目录自动补权限；这些规则仅建立动作对应关系，尚不证明对象/数据条件或授权来源等价。

对已批准的 standard_cluster 受限快照及最新真实应用动作目录生成新草稿：15 个权限记录、16 条关系已有显式动作映射，127 个被关系引用的权限仍缺映射。目录/映射/计划保存在 `/private/tmp/tiny-pbac-action-review-20261002-q_kuqj95`（0700 目录、0600 文件），不写数据库。原快照文件 SHA256 `7d80e1b4115c409ba189895df99a848afc5b4da216c06473f0dc0fe7dc11fc6c`。

动作目录规范摘要 `b59f28a8d6fd593b0b2d57dfdb00173604e754892f10a68ad26bd30a85677642`，映射规范摘要 `148eeaa54487ae5c9453710ed51cfc318cd8bebf3d8c96448a90ebe6c186e9cb`。10 项转换映射测试通过，日志 `/tmp/pbac-reviewed-action-tests-20261002.log`。cutoverReady 仍为 false，未冻结写入、未进行转换执行；无扩权证明、恢复演练与正式切换门禁不能由此草稿替代。


## 77. 强制角色约束使用当前锁定事实（2026-10-02）

PBAC 强制分配校验从 JDBC 当前共享锁定行构造独立约束快照，覆盖继承、互斥、先决条件和基数；不复用旧 Repeatable Read 视图或 JPA 一级缓存实体。每类每域最多 10000 条，超过预算拒绝，锁保持至变更事务结束。原租户索引仍保留；本批不新增 DDL，也不将历史初始化写链标为已退役。

154 项真实数据库场景、6 项并发角色写入和 24 项服务单测通过（`/tmp/pbac-constraint-current-facts-final-20261002.log`），新增反例验证旧 JPA 实体缓存不能掩盖已提交的约束收紧，以及读取后另一连接修改约束须等待事务结束。standard_cluster 两节点各 154 项、共享库双向撤权和自有资源清理通过，日志 `/tmp/pbac-constraint-current-cluster-20261002.log`，payload SHA256 `cca44074fbe89a082b5069783363e246308ca25972fd47544b877aca1224193e`。

真实前后端启动、模板与认证 Tier1 通过，日志 `/tmp/pbac-constraint-current-stack-20261002.log`，JAR SHA256 `d77a42d37cd4702ab024feb2b2cba4017ebc23e99a48791f0176adf2e6bd3f54`。规则生成校验、DDD、文档契约和 diff 检查通过。锁竞争容量与全量故障矩阵仍另行验收；此证据对应本批脏工作区制品，未进行主业务全范围切换。


## 78. 角色约束规则查询移除旧读取裁决（2026-10-02）

平台/租户 hierarchy、mutex、prerequisite、cardinality 八个 GET 入口使用 `RoleConstraintReadService` 最终查询 PEP。动作 `access:role-constraint:read` 保留 kind、roleId、relatedRoleId 等同行属性关联，SQL 过滤先于 1000 行预算；精确当前域、来源围栏、事务归属、审计及提交前有效期校验保持拒绝优先。旧 `canViewRoleConstraints` 和 AdminService 八个原始列表方法已删除，16 个规则写入口仍待迁移。新增 330 只登记读取动作与载体，不复制旧授予。

前端使用新读取动作，规则和角色候选响应绑定用户/域/授权版本，权限漂移或卸载后迟到响应不可恢复旧结果。角色候选额外要求其自身目录读取动作，仅获准读取约束不会自动请求角色目录。

本机 158 项真实 MySQL、38 项相关服务/Controller 测试通过，日志 `/tmp/pbac-constraint-read-final-verified-20261002.log`；最初控制器测试因配置直接调用 Bean 方法生成不同 mock 而失败，修正注入和 reset 后重跑通过。前端 17 项通过 `/tmp/pbac-constraint-read-ui-final-20261002.log`，最终构建退出 0，日志 `/tmp/pbac-constraint-read-ui-build-final-20261002.log`。

standard_cluster 两节点各 158 项、共享库双向远程撤权、自有资源清理通过，日志 `/tmp/pbac-constraint-read-cluster-20261002.log`；payload SHA256 `11135e457db2a69671006c79c644eb56a9836e0fcfe991cceb448fffbe774151`。逐条核对日志中约束查询和违规查询的远程撤权成功标记均出现两次；驱动脚本中对应两项断言已分别表达。

330 于 19:52:33 实际 SpringLiquibase 成功，首轮真实前后端启动通过 `/tmp/pbac-constraint-read-stack-20261002.log`，后端 JAR SHA256 `c688b9ad077a590633d4517d44c9cec11ba7a139d0cafd66bcc7f468eea0af07`。工作流启用且验证实例关闭作业/DDL 的真实 MVC 检查通过 `/tmp/pbac-constraint-read-controller-drift-20261002.log`：365 入口、95 PBAC 绑定、760 组实际 AuthorizationFilter 准入矩阵、238 旧过滤器、217 PreAuthorize（计数重叠）。最终页面依赖调整后的启动亦通过 `/tmp/pbac-constraint-read-stack-final-20261002.log`，后端 JAR 摘要保持一致。规则/DDD/32 文档契约通过；不是全平台正式切换或容量验收。

## 79. 规则读取动作纳入离线转换草稿（2026-10-02）

新增 `system:role:constraint:view` 到 `access:role-constraint:read` 的显式对应，仅表示原八个规则读取入口的动作关系，不包含规则修改、违规读取或跨租户治理。使用已获专项授权的原受限快照及本轮真实应用动作目录生成新草稿，未重导出集群关系，也未写入授权。

输出 `/private/tmp/tiny-pbac-action-review-20261002-ns6u5hu9`，目录 0700，catalog/mapping/plan 均 0600，已核验。17 个权限记录 / 19 条关系已映射，125 个被关系引用的权限仍无映射。目录规范摘要 `900cc105253a676c951203bb1f4caa378336b8bac14fe0f475d36bc45dc12756`，映射规范摘要 `5b21b63c868e2debcd895e1d273ec5b2812511f3af75790df01efb74bcabdfee`。10 项映射测试通过 `/tmp/pbac-constraint-read-mapping-tests-20261002.log`。cutoverReady=false；数据条件、来源有效期、不扩权证明和正式转换/恢复仍未闭合。


## 80. 角色约束写入最终 PBAC 与旧 Guard 退役（2026-10-02）

平台/租户四类规则 POST/DELETE 共16个入口接入 `RoleConstraintMutationPolicy`，动作 `access:role-constraint:update`。原值/拟值、角色与关联角色、内置/风险属性、可信近期认证参与策略；当前角色归属、当前约束快照和授权来源持锁至提交。每个命令拥有当前事务，拒绝借用外层旧事务，变更审计通过 MANDATORY 与业务同提交。删除不存在的关系也执行最终鉴权。移除相关 PreAuthorize/Idempotent、最后的 `RoleManagementAccessGuard`、无用测试 Bean 及旧 Guard 测试；原有平台/租户循环写入反例迁移到实际 PBAC 数据库夹具。DDL331登记新动作与载体，不复制权限。

继承图旧检查存在200节点耗尽后误报无环的问题，已改为拒绝；最终策略执行使用当前锁定图并同样限制可达节点预算。新增201条边的真实反例确认没有新关系写入。基数命令仅支持精确 PLATFORM/TENANT 域，ORG/DEPT 场景不通过旧模型桥接，仍须独立语义迁移。前端新写动作、旧确认不可跨授权版本提交、表单关闭与迟到写响应保护同步完成。

165项实际 MySQL +35项 Controller +3项服务测试通过，日志 `/tmp/pbac-constraint-mutation-full-verified-20261002.log`；写入夹具实际执行159归一化唯一键迁移，包含原值/拟值拒绝、跨域、四类创建/删除、循环、审计失败、TOTP到期回滚及同事务审计、同幂等键撤权后拒绝。关联 Guard 注册清理的另11项回归通过 `/tmp/pbac-constraint-guard-retirement-related-20261002.log`。前端19项通过 `/tmp/pbac-constraint-mutation-ui-20261002.log`，完整构建退出0 `/tmp/pbac-constraint-mutation-ui-build-20261002.log`。

standard_cluster 两节点各165项、共享库双向约束读写撤权及既有消费回归、自有pods/secret/user/databases清理通过，日志 `/tmp/pbac-constraint-mutation-cluster-20261002.log`，payload SHA256 `54deeb601e8962f5ea4cbac099a57d0744b845b9961b6e760843580d486641ce`。331于20:27:02实际SpringLiquibase成功，真实前后端、认证Tier1、模板闭包启动通过 `/tmp/pbac-constraint-mutation-stack-20261002.log`，JAR SHA256 `9668164976046dcb6a502b93030eb47b598187227360e0069ef5cf117e8e63b5`；检查所有一方嵌套JAR，确认旧Guard class不存在。

真实MVC/安全链通过 `/tmp/pbac-constraint-mutation-controller-drift-20261002.log`：365入口、111 PBAC绑定、888组准入矩阵、222旧过滤器、201 PreAuthorize，计数重叠。规则、DDD、文档契约通过；DDD原先强制要求已退役Guard的所有权断言已替换为禁止回流与禁止约束注解/响应缓存。以上是本批脏工作区证据，不是完整负载/故障矩阵或主业务全量切换。

## 81. 规则写入动作的受限转换草稿（2026-10-02）

补充旧 `system:role:constraint:edit` 到新 `access:role-constraint:update` 的明确对应；不赋予目录读取或跨域能力，不掩盖未迁移ORG/DEPT语义。使用同一已获批准的关系快照和本轮真实动作目录，19个权限记录/21条关系明确映射，123个被引用权限仍缺映射。

新目录 `/private/tmp/tiny-pbac-action-review-20261002-up5c7sph` 的0700及三个JSON的0600已核验。目录规范摘要 `6c93f4d58047bf0a3c6bec12dee5fe8b4787622d576dd5df60ccbe6cea895138`，映射规范摘要 `42dad4fd3aa5192ef0706531c0ed865b98cd55555f0d1ebcfebe9306281f9aff`；10项映射测试通过 `/tmp/pbac-constraint-mutation-mapping-tests-20261002.log`。cutoverReady仍为false，未向集群写入转换授权；动作对应不能代替不扩权证明、来源/有效期、数据条件、停写与恢复验收。


## 82. 整数策略与对象/SQL 一致性（2026-10-02）

新增 INTEGER、Compare/CompareAttributes 及 LT/LTE/GT/GTE；64 位整数用规范十进制字符串传输，拒绝格式/范围错误和隐式标量转换。角色约束当前/拟定基数正式登记为 INTEGER，SQL 绑定经过格式及边界校验，无效事实保持 UNKNOWN。前端策略编辑器提供准确整数示例，传输不经过 JavaScript Number。

本机 346 项通过（核心41、存储/编译30、平台业务166、工作流97、发布12），日志 `/tmp/pbac-integer-policy-full-20261002.log`；覆盖真实 MySQL 对象决策与列表/count/分页等价、64位边界、超出JS精度、脏值和否定条件。首次扩大编译暴露 Jackson 3 不存在旧枚举配置项，改用 LogicalType.Enum coercion 后重跑通过。前端21项及构建退出0，日志 `/tmp/pbac-integer-policy-ui-20261002.log`、`/tmp/pbac-integer-policy-ui-build-20261002.log`。

standard_cluster 平台业务两节点各166项及双向共享库撤权通过，日志 `/tmp/pbac-integer-policy-cluster-20261002.log`，payload `7142251fba889507c8541bd0074b9b42e286110ac65a15772c930cc9304c8d45`。工作流两节点各97项及双向撤权通过，日志 `/tmp/pbac-integer-policy-workflow-cluster-20261002.log`，payload `b93b10a653a4bc7c34ef92c4c62c2261df30b2827fd1f8de850c0ab15bc85883`。以上自有资源清理通过。

策略发布首次两节点各12项通过后，驱动误将平台角色约束标记用于发布观察者，断言失败并完成清理；该轮不计完整通过。修正为按场景分支验证后，全量重跑两节点各12项、双向撤权及清理通过，日志 `/tmp/pbac-integer-policy-publication-cluster-verified-20261002.log`，payload `6da351cd1f001685fe75e25f44d0c311a1fb97f46c6e6e76de28213fdafa7e50`。

真实默认前后端启动、认证Tier1和模板检查通过，日志 `/tmp/pbac-integer-policy-stack-20261002.log`，JAR SHA256 `784066d244a40c177a65d3aba5c2cae7135e7fe0781077e4f81bd9d0eeb69c57`。规则生成/校验、DDD、32文档契约、diff 检查通过。证据为本批脏工作区制品；未宣称全14卡或主业务切换完成。

## 83. 平台用户动作精确映射草稿（2026-10-02）

核对基线 b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b 的 PlatformUserManagementAccessGuard、Controller 与 PlatformRoleLookupController，新增五个旧动作的有限对应：list/view 对应独立档案与已分配角色读取；create 对应既有身份的平台档案创建；edit/disable 原来是同一 OR 集，对应状态、角色增量和角色目录三个独立动作。此对应不证明 PLATFORM 来源、审批、逐角色委派或数据条件等价，也不授予租户权限。

已批准快照的新草稿位于 `/private/tmp/tiny-pbac-platform-user-mapping-20261002-0tke14lg`，目录0700、三个JSON文件0600已验证；24个权限记录/26条关系有明确动作映射，剩余118个被关系引用的权限未映射。目录规范摘要 `6c93f4d58047bf0a3c6bec12dee5fe8b4787622d576dd5df60ccbe6cea895138`，映射规范摘要 `1aa1d68daf5f222fa8ee0ef3ad519c8d11be9013e536c5618108d9aebcfd7c9e`。10项工具测试通过 `/tmp/pbac-platform-user-mapping-tests-20261002.log`。未重新导出、未写入集群授权，cutoverReady=false。


## 84. 审计保留期接入数值范围（2026-10-02）

retentionDays 从 TEXT 改为 INTEGER，移除数字文本事实，不保留隐式转换。实际删除策略可表达 90≤retentionDays≤365，反例9/89/366/999均拒绝且历史与变更审计不变，100天允许且不删除其他租户。cutoff仍为时间文本，不宣称支持时间范围表达式。

173项本机测试通过（167项实际MySQL业务及6项整数/Schema测试），日志 `/tmp/pbac-retention-integer-20261002.log`。standard_cluster两节点各167项、双向撤权及自有资源清理通过，日志 `/tmp/pbac-retention-integer-cluster-20261002.log`，payload `8b4bbba5cfec123aa3353e09e155376f0fc88cc29e8c6c58a9f37441bfb6d50b`。

## 85. 拒绝接入现存继承环（2026-10-02）

最终角色约束 PEP 区分 DFS 当前路径与已完成节点：除了新增边构成的环，也拒绝拟关联祖先中的既存环，保留200节点预算。菱形共享祖先仍允许；鉴权后的删除循环边和修复后新增均验证通过。基数命令同时拒绝不适用的关联角色及删除命令中的拟定上限，避免不可执行字段成为策略事实。

168项真实MySQL业务加3项服务测试通过 `/tmp/pbac-constraint-graph-integrity-20261002.log`。新增反例通过独立连接植入可达旧环，最终写入拒绝且无新边；修复删除后允许。集群结果和合并制品启动见下续记。

## 86. 幂等指标内存租户过滤缺口（2026-10-02）

迁移前检查发现 memory 指标虽接收 activeTenantId，但计数和热点列表使用全局分钟桶。改为分钟/租户复合桶，先按目标租户过滤再汇总与热点排序/limit；无租户参数仍表示显式全局统计。所有指标事件保持当前上下文归属，窗口清理覆盖所有分区。此修复不表示幂等控制面已接入 PBAC，旧 HTTP Guard 仍待替换。

5项指标服务和2项Controller测试通过 `/tmp/pbac-metrics-memory-scope-20261002.log`，新增跨两个租户及平台、空租户、热点limit、事件种类和窗口过期验证。指标本地内存统计不是集群全局统计；未将此测试当作PBAC授权验收。


84–86 合并制品续记：第85批 standard_cluster 两节点各168项、共享库双向撤权及清理通过 `/tmp/pbac-constraint-graph-cluster-20261002.log`，payload `66335dae9cc27737e60ebe7f81b8ce840c367eb8b224e63e4147b818f0171799`。此payload包含保留期及继承图修复，不包含随后第86批指标内存修改；不得混称同一制品。包含84–86的最终真实前后端启动、认证Tier1、模板检查通过 `/tmp/pbac-retention-graph-metrics-stack-20261002.log`，JAR `db6c85a1df661fd9d9bbb3ad2c2d8372f893a5007a45dbdb1410d00dfc50ad36`。DDD、32文档契约、diff检查通过。全部记录对应脏工作区；主业务全范围迁移、14卡与正式切换仍待闭合。


## 87. 幂等指标三个入口的最终 PBAC 查询（2026-10-02）

summary/top-keys/mq 采用独立 `platform:idempotent:metrics:read`，在 `PbacIdempotentMetricsQueries` 内封闭实际读取，使用精确 PLATFORM 主体、当前来源/策略围栏、目标租户生命周期、全局标记、统计类型和可信近期认证。限制热点1–100，先租户过滤后统计；拒绝外层旧事务，审计失败和返回/提交前到期均不返回数据。移除指标Controller旧运维注解及继承的通用异常处理，避免撤权被转成500。332登记平台动作/三个载体与指标菜单要求，发出MENU_CONFIG，不复制授予。

前端 Home/Overview 使用独立动作，租户目录仍须自己的读取权限。主体/作用域/版本漂移与卸载使旧异步结果失效；指标权限不附送租户目录查询。15项前端测试及完整构建退出0，日志 `/tmp/pbac-idempotent-metrics-ui-verified-20261002.log`、`/tmp/pbac-idempotent-metrics-ui-build-20261002.log`。182项后端测试通过 `/tmp/pbac-idempotent-metrics-verified-20261002.log`，初轮真实HTTP因旧异常处理返回500、聚合覆盖测试mock配置失败，修复后全量重跑通过。

集群初轮两节点各171项通过，但共享夹具在角色权限表变为生成列后仍显式写该列，初始化失败并清理。调整初始化顺序后，本机171项通过 `/tmp/pbac-idempotent-metrics-final-20261002.log`，以最终同一payload完整重跑两节点各171项、所有共享消费者双向撤权及清理通过 `/tmp/pbac-idempotent-metrics-cluster-final-20261002.log`，payload `d94c25339ab581514c3bc4a84ab84b63b8b7b928532b7696c6a47516acc8dd5a`，指标撤权成功标记出现两次。失败轮次未抵作通过。

332于21:31:47真实SpringLiquibase成功，前后端/认证Tier1/模板检查通过 `/tmp/pbac-idempotent-metrics-stack-20261002.log`，JAR `dcdd4ea5c26e2a96052bb0193420b28a1991cbf3846a7dada914383c966bf007`。实际接线检查通过 `/tmp/pbac-idempotent-metrics-controller-drift-20261002.log`：365 MVC、114 PBAC绑定及912组AuthorizationFilter矩阵、219旧过滤器、198 PreAuthorize（计数重叠）。规则构建/校验、DDD、32文档契约及diff通过。旧 `/console/metrics` 另行清退，其他幂等运维仍待迁移；不能宣称整模块或主业务切换完成。


## 88. 清退重复指标读取旁路（2026-10-02）

删除 `/console/metrics` 与 ConsoleService 的两个原始指标方法及指标依赖，不保留别名、转发或旧权限兼容。333删除旧API载体和requirements；边界门禁禁止方法与路由回流。最终指标PEP对空/未知租户生命周期均明确拒绝，不再让空生命周期触发通用空指针错误。

187项后端通过 `/tmp/pbac-idempotent-alias-retirement-20261002.log`（171真实MySQL业务、7指标/Console控制器、4应用控制器、5指标服务），含旧URL404、未知生命周期拒绝。standard_cluster两节点各171项、所有共享消费者双向撤权及自有资源清理通过 `/tmp/pbac-idempotent-alias-cluster-20261002.log`，payload `a6f06d4e440cd6b598dffa3504e2f405d9edcd473a8c19cdddcea7ad42b09a36`。

333于21:43:50真实SpringLiquibase成功，默认前后端启动、认证Tier1及模板检查通过 `/tmp/pbac-idempotent-alias-stack-20261002.log`，JAR SHA256 `34ce8bdd1aaa053e49c5585b0ac8dc2843da95bae3caf8c6a8fdb15072cdbe04`。真实载体/安全接线复验通过 `/tmp/pbac-idempotent-alias-controller-drift-20261002.log`，仍365/114/912/219/198（MVC/PBAC/准入矩阵/旧过滤器/PreAuthorize，计数重叠；条件装配的旧别名不在当前MVC数量中，另由真实404和源码门禁证明退役）。规则、DDD、32文档契约及diff通过；不是全平台完成声明。

## 89. 人员专题中隐式数据范围语义纠正（2026-10-02）

重新执行原先因环境缺rg未完成的启发式权限文档漂移检查，发现人员关系重设计中把 ADMINISTRATIVE 定义成兜底DataScope。已改为人员名册/展示默认组织及显式策略可用的可信事实，明确无隐式授权来源、无组织锚点回退，并引用PBAC目标§2.5限定Workforce依赖。

最终启发式扫描 `/tmp/pbac-authorization-doc-drift-verified-20261002.log`：current_truth_review=0、other_review=2。逐项复核剩余两条：Camunda命令的default是构建模式参数；数据治理文档原文明确禁止隐式default，两者都不是平台租户回退授权。本批未添加历史豁免或扩大ignore。32文档契约与diff通过；启发式结果不替代运行时或全14卡验收。


## 90. 幂等失败重试的原子状态约束（2026-10-02）

重试删除从裸key删除改为精确key且状态严格等于FAILED的原子条件删除，拒绝大小写折叠误命中、SUCCESS/PENDING/PROCESSING/未知/空状态和重复删除。此为后续Console迁移的业务安全约束，不代表其余Console入口已接入PBAC。

181项本机测试通过 `/tmp/pbac-idempotent-retry-state-20261002.log`（172真实MySQL业务、4应用控制器、5Console控制器）。standard_cluster两节点各172项、共享库双向撤权及自有资源清理通过 `/tmp/pbac-idempotent-retry-cluster-20261002.log`，payload `137d7ca30262635894bf8146b90e7e314f609ae42bb746e67f5f6508565c6b06`。默认真实前后端启动、认证Tier1和模板检查通过 `/tmp/pbac-idempotent-retry-stack-20261002.log`，JAR SHA256 `3cac0cd3508872121148e6749f2e0779cce42293da221ac83efc32b9ebc6fd3b`。均为脏工作区制品，未进行主业务授权切换。


## 91. 独立决策审计的连接池隔离（2026-10-02）

同步决策审计从主池REQUIRES_NEW改为同数据库的专用有界池与独立自动提交，避免业务事务占满主池时递归借用。默认4连接、可配1–32，借用与语句超时均5秒；该池不注册为DataSource，不替换主池，关闭时清理。无法装配受支持的数据源则启动失败，不隐式回退。PBAC_MUTATION仍使用原业务事务/JPA及MANDATORY语义；决策写失败继续阻断执行。

本机188项通过 `/tmp/pbac-audit-pool-20261002.log`（审计服务3、策略发布12、真实平台业务173）。新增真实MySQL并发用例以2条主池连接同时开启事务、1条审计池连接写ALLOW/DENY，两个外层事务回滚后审计均保留；审计约束失败向外传播。已有业务审计失败整体回滚、拒绝审计持久化及当前策略围栏用例继续通过。此为连接借用边界验证，不宣称生产容量或数据库锁竞争均已验收。

standard_cluster两节点各173项及全部共享消费者双向撤权、清理通过 `/tmp/pbac-audit-pool-cluster-20261002.log`，payload `140fcfd47b35cc8906261c485d113d930d742dec2301ea0f72bd7f3fe0e1c38a`。策略发布两节点各12项、双向撤权及清理通过 `/tmp/pbac-audit-pool-publication-cluster-20261002.log`，payload `a9e32a9b5254f8011109ac73cc974a3df8d0decb756890dcfbbfde006cc7d817`。

真实默认前后端启动、认证Tier1、模板检查通过 `/tmp/pbac-audit-pool-stack-20261002.log`，JAR `d0dd0b871d15d8b0adafe06216787c887993f3307220dfa4b547f0fc53619bd0`；启动日志确认主池和专用池独立生命周期。DDD、32文档契约、规则构建/校验通过。制品为本批脏工作区，不是主业务切换或全14卡完成声明。


## 92. 幂等控制台11个治理入口的最终PBAC（2026-10-02）

规则/记录/黑名单使用10个独立动作，11个HTTP入口和直接调用均经PbacIdempotentConsole；精确PLATFORM主体、当前来源/策略围栏、近期认证事实和返回/提交前期限检查包围数据库操作。列表先行策略后count/分页并保留原业务过滤；写入锁定原值、构造拟值，批量逐对象授权后整批修改。严格DTO拒绝未知属性、隐式标量转换、分数/字符串ID和旧id重试别名。精确FAILED重试约束从第90批原始仓库操作迁入最终执行器。

删除ConsoleService裸CRUD、旧Guard及无消费者的旧写DTO/异常类；运行时黑名单匹配仓库仅保留匹配功能。控制台在启用且database存储时确定性装配，不再依赖组件扫描顺序的ConditionalOnBean。创建只回新ID、其他写入204，变更审计使用MANDATORY与业务同提交。仓库未发现这些Console操作的前端API/表单消费者；现有幂等指标页面继续使用独立metrics动作，不附送治理权限。

本机183项通过 `/tmp/pbac-console-full-verified-20261002.log`（177真实MySQL业务、4应用控制器、2严格命令/退役路径测试）；先前两轮仅因新增测试时钟/泛型/Mockito引用编译失败，修正后重跑，失败轮不计通过。覆盖隐藏行不计入分页/count、proposedTTL、整批拒绝无部分写、审计失败/过期回滚、精确FAILED重试、实际HTTP撤权403和拒绝旧载荷。standalone业务测试不代替实际安全链接线。

standard_cluster两节点各177项、全部共享消费者双向撤权及清理通过 `/tmp/pbac-console-cluster-20261002.log`，新增控制台读写撤权标记两次；payload `9474bf68ae79ffa13c4bb557bb22da339e7e48f97d4245772ae9d20da0c106ac`。

334载体迁移于22:43:12真实SpringLiquibase成功，默认前后端、认证Tier1及模板检查通过 `/tmp/pbac-console-stack-20261002.log`，JAR `d5d6c245c86438c2fec587052c62c821ba1138ac2a1dc313b28562386baed09a`；JAR核对旧Guard和ConsoleService均为0。真实载体/安全链检查通过 `/tmp/pbac-console-controller-drift-20261002.log`：376 MVC、125 PBAC绑定、219旧过滤器、198 PreAuthorize，计数重叠；11个新增控制台载体均经实际AuthorizationFilter准入矩阵。DDD移除旧Guard必备断言并增加禁止回流，32文档契约、规则构建/校验和diff检查通过。证据为本批脏工作区制品，全14卡和主业务切换仍未完成。


## 93. Token排障独立PBAC与失效引用门禁（2026-10-02）

原Token排障注解仍引用已退役的两个审计Guard。改为独立platform:token:inspect、精确HTTP metadata和PbacTokenInspectionService最终执行：先检查当前PLATFORM主体/来源，再验签并以目标userId/作用域/租户/issuer构造策略事实。有效期取当前来源、近期认证及token到期最小值；响应只含明确诊断投影，任意自定义claim不回传。签发快照不宣称当前权限，审计只记录SHA-256指纹。335更新API/菜单requirement并发MENU_CONFIG，不复制审计读取授予。

前端独立准入、输入编辑/清空、授权上下文变化及卸载使在途结果失效。6项测试和完整构建退出0 `/tmp/pbac-token-ui-20261002.log`、`/tmp/pbac-token-ui-build-20261002.log`。后端180项真实MySQL业务及1项控制器测试通过 `/tmp/pbac-token-inspection-verified-20261002.log`，另2项控制器/真实日志脱敏器测试通过 `/tmp/pbac-token-log-redaction-20261002.log`，其中控制器用例为补充后重跑，不重复累计独立场景数。实际HTTP使用临时RSA密钥签名JWT验证允许、篡改签名400、撤权403及不返回自定义claims。首轮发现无效Token变成500及到期拒绝异常类型断言不符，修正并完整重跑；控制台参数错误同步明确400，不回退旧异常继承链。

standard_cluster两节点各180项、共享消费者双向撤权和清理通过 `/tmp/pbac-token-cluster-20261002.log`，Token排障撤权标记两次，payload `ffb85433001fd9bb2b8f55aa3905c241ef10f0b0c91a4b6a81a896fa600ad485`。335于23:03:48真实SpringLiquibase通过，默认前后端、认证Tier1及模板检查通过 `/tmp/pbac-token-stack-20261002.log`，JAR `5a913c8f87a85214e5846eb0260d3232cd7d9d9c8355b35bb6fdaee5f3e29ffd`。

真实载体门禁新增已注册Controller的@bean.method引用存在性检查（不等同于表达式语义/全部内部入口验证）。首次因依赖模块testCompile找不到当时的编译类失败，未运行到接线断言；源码及class随后确认存在，本机另有IDE/Maven服务但未证明因果。顺序重跑 `/tmp/pbac-token-controller-drift-retry-20261002.log` 通过：376 MVC、126 PBAC绑定、219旧过滤器、197 PreAuthorize，重叠计数。DDD、32文档契约、规则生成/校验及diff通过。所有证据对应脏工作区隔离验收，主业务切换及全14卡仍未完成。

## 94. 平台字典最终PBAC边界与载体闭包（2026-10-03）

平台字典19个HTTP入口改为精确metadata与最终PbacPlatformDictionaryService，删除旧DictPlatformAdminService/Impl、DictPlatformAccessGuard及其旧测试。类型与项各read/create/update/delete、覆盖summary/read共10个动作；当前PLATFORM主体和来源、策略发布、对象锁及原值/拟值共同参与决策。查询策略下推先于count/分页/map；覆盖摘要按完整类型/租户聚合授权，明细可按值过滤，保留ownerTenantId/ownerLifecycle。内置锁定类型不可写，非空类型不级联删除，有租户覆盖的基线项不直接删/改值；批量全部授权后提交，变更审计MANDATORY同事务。创建仅返回ID，更新删除204，严格命令拒绝客户端归属、内置字段和隐式类型转换。

本地完整业务187项通过 `/tmp/pbac-dictionary-full-final-20261003.log`。此前185项及12项字典命令/Controller测试通过 `/tmp/pbac-dictionary-full-20261003.log`，随后新增的新库/升级载体2项已纳入187项，不能重复累计。两种载体场景实际SpringLiquibase生成10动作/19API且未复制授予。前端21项通过 `/tmp/pbac-dictionary-ui-20261003.log`，完整构建退出0 `/tmp/pbac-dictionary-ui-build-20261003.log`；独立动作控制读写，身份/作用域/权限版本变化清空抽屉和旧结果、丢弃延迟请求，确认弹窗提交前重验上下文，项及覆盖治理不隐式借用类型读取许可。

336于09:42:26真实应用SpringLiquibase成功，默认前后端、认证Tier1及模板检查通过 `/tmp/pbac-dictionary-stack-20261003.log`；JAR `21184a700f3dbbb7d8ece67402fc41a7bc2a38046c907e74ef7a7de57c0d3969`。真实Controller/载体和实际AuthorizationFilter门禁通过 `/tmp/pbac-dictionary-controller-drift-20261003.log`：376MVC、145PBAC绑定、200旧过滤器、178PreAuthorize，计数重叠，cutoverReady=false。DDD、32文档契约、规则构建/校验及diff通过。

集群首次 `/tmp/pbac-dictionary-cluster-20261003.log` 在第一节点退出137，未取得OOM计数，不能认定具体原因；自有资源已清理。临时探针保持768Mi限额，将堆512Mi降为384Mi并增加有界memory.events失败诊断。第二次发现最近定向2项报告与全fixture执行数不一致，未记成功；新增打包前全fixture用例数校验并完整本地重跑。最终 `/tmp/pbac-dictionary-cluster-final-20261003.log` 两节点各187项及字典等共享消费者双向撤权通过，payload `c5da9de9d4a653f6ed8bfa0e09331f180eea15b55228b3a59b3e589630c7274a`；最终自有pods/secret/user/databases清理标记通过。此为脏工作区隔离业务验收，非生产容量或最终HEAD全绿证据；租户字典入口、全14卡与主业务切换仍未完成。


## 95. 租户字典最终 PBAC、稳定创建者与覆盖关系（2026-10-03）

租户字典 23 个 HTTP 入口使用精确 TENANT metadata/AuthorizationManager 与最终 PbacTenantDictionaryService。类型/自定义项八个动作和覆盖 create/update/delete 分权；覆盖读取受项读取对象策略约束。删除旧 DictTypeService/DictItemService、实现、DictManagementAccessGuard 和旧 DictTenantScope；相应旧单元/H2场景由真实 MySQL 的跨租户过滤、元数据继承、拟值/撤权/事务审计/批量原子性与严格命令场景替代。创建仅回 ID，其他写入 204，命令不接受归属、内置标记及任意扩展字段。

337 增加稳定创建者 ID，历史 created_by 保留而不猜测回填。338 一次性将精确匹配的旧覆盖转为 baseline_item_id，未匹配仍为孤立记录；运行时不按 value 重建身份。平台基线改值可在拟值授权后保留关联，受覆盖引用的删除仍拒绝。这是第九十四批“覆盖项不可改值”的后续目标收口，不改写其已验收历史制品。覆盖写入只改 label，当前基线的值/描述/状态/排序由服务端派生；孤立覆盖不因同值新基线出现而激活。

已通过真实 MySQL 的 6 个租户业务场景 `/tmp/pbac-tenant-dictionary-ownership-20261003.log`、稳定身份 SpringLiquibase 测试 `/tmp/pbac-tenant-dictionary-http-20261003.log`、新旧库载体迁移 2 场景 `/tmp/pbac-tenant-dictionary-carrier-20261003.log`、控制器 35 场景 `/tmp/pbac-tenant-dictionary-controller-20261003.log`、23 入口及覆盖严格命令 3 场景 `/tmp/pbac-tenant-dictionary-boundary-20261003.log`。定向报告不作为集群全 fixture 制品。前端 32 测试通过 `/tmp/pbac-tenant-dictionary-ui-full-20261003.log`；完整构建退出 0 `/tmp/pbac-tenant-dictionary-ui-build-20261003.log`。覆盖 API/命令分离、作用域/版本漂移丢弃旧结果，类型与项读取独立，不隐式派生覆盖写许可。

默认前后端环境通过 `/tmp/pbac-tenant-dictionary-stack-20261003.log`，337/338/339 于 10:38:41 实际 SpringLiquibase 成功，应用启动成功；JAR `14875de182d8cce68d966218c8528baf1fb4f5f5b56a29cf03eaac0e057836e6`。32 文档、DDD、规则生成校验和 diff 检查通过。一次创建日志报磁盘空间不足，随后只读检查有可用空间并成功重试，未删除快照/日志。完整业务回归 197 个真实 MySQL 场景及 41 个字典命令/控制器场景通过 `/tmp/pbac-tenant-dictionary-full-20261003.log`，包括变更审计真实同事务回滚。真实安全链接线通过 `/tmp/pbac-tenant-dictionary-drift-20261003.log`：381 MVC、168 PBAC 绑定、187 旧过滤器、165 PreAuthorize，计数重叠、cutoverReady=false。standard_cluster 两节点各 197 项、包括租户字典在内的共享消费者双向撤权及自有资源清理通过 `/tmp/pbac-tenant-dictionary-cluster-20261003.log`，payload `5aec5b9fa23e07256e30c24ff6527da0af3d46438366c02771811fc156a66fe3`。证据对应本批脏工作区冻结制品；主业务授权未全量切换，14 卡未全部闭合。

## 96. 编号规则最终 PBAC 与定时发布重新鉴权（2026-10-03）

编号规则 14 个 HTTP 入口绑定精确安全元数据和 PLATFORM/TENANT 准入，最终 PbacNumberingRuleAdministration 拥有查询、对象及提交事务边界；移除旧注解。八个动作包含独立 numbering:rule:audit:read。查询在分页/限额前下推策略，读取与写入精确限定当前归属；写入鉴权原值和拟值，同事务审计。发布同时校验被连带退役的旧版本。严格 JSON 边界拒绝未知归属字段、缺失锁值、数字字符串、小数及未知结构化元素字段。通用 starter 不再自动提供原始管理 facade；独立宿主必须提供最终授权适配器，缺少定时执行授权器时拒绝执行。

340 保存稳定发起用户 ID 和领取租约令牌，历史任务保持发起者未知，不按用户名猜测。任务执行从数据库加载权威目标，忽略领取对象携带的租户/规则/版本，重验当前角色来源、策略、租约和自然期限；不创建 SecurityContext 或 MFA。发布、稳定发起者变更审计与 COMPLETED 标记同事务。旧租约不能发布、完成或失败新领取任务。平台模板定时发布仍受领域禁止约束，本批不新增该功能。

当前完整真实 MySQL 回归 209 项（含本批 12 项）和 4 项编号请求/控制器/HTTP 元数据测试通过 `/tmp/pbac-numbering-full-current-fixed-20261003.log`；DDD、规则生成/校验、32 文档契约及 diff 检查通过。跨节点 fixture 组装时修复隔离表与共享表的角色权限字段差异，失败报告不作为验收。真实默认前后端启动通过 `/tmp/pbac-numbering-stack-20261003.log`；340/341 于 11:30:02 实际 SpringLiquibase 成功，JAR `05ad8d01ac9f55df9db4702c8e229d08f6da3fd80ef306da98d5661f9f87a204`，启动日志 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.Fbfm6f`。已应用的 340/341 不再修改。

真实 MVC/AuthorizationFilter/载体漂移门禁通过 `/tmp/pbac-numbering-drift-20261003.log`：381 MVC、182 PBAC 绑定、173 旧过滤器、151 PreAuthorize，计数重叠、cutoverReady=false。集群首轮漏装编号 SQL 资源而失败，自有资源已清理；补齐资源后的 standard_cluster 验收通过 `/tmp/pbac-numbering-cluster-retry-20261003.log`：tiny-aio/tiny-worker-01 各 209 项，全部共享消费者双向撤权，包括编号查询、发布和已领取任务重验发起者；自有 pods/secret/user/databases 清理通过，payload `bdf05f182f4b2c1451afd8619e48b101e7b772c39fc0a0d9d18d26d7bcc1827f`。证据为本批脏工作区冻结制品，不是最终 HEAD 全绿；主业务授权未全量切换，14 卡未全部闭合。


## 97. 菜单管理最终 PEP、完整访问要求及载体去歧义（2026-10-03）

菜单管理 12 个 HTTP 入口接入最终 `PbacMenuAdministration`，使用六个独立动作，精确区分平台/租户，查询策略先于分页和叶子标记计算。属性与访问要求分权，集合和条件以可信 projectionKind 区分；完整要求逐项读取/鉴权，修改支持显式 requiredPermissionId/group/negated，拒绝标量强制转换及旧 DTO。重命名、组合属性修改、递归删除均不能绕过原要求保护。批量/递归操作原子提交，稳定主体审计和 MENU_CONFIG 同事务回滚。删除不跨 menu/ui_action/api_endpoint 主键空间，不隐式移除角色授权。旧菜单管理 Service 方法、Guard、注解和写响应缓存已移除；资源聚合写链拒绝菜单，按载体类型删除，阻断旁路及裸 ID 误删。

前端属性编辑省略访问要求，独立编辑器读取完整条件组并显式替换；读失败不变成可编辑空集合，授权上下文漂移丢弃响应与确认意图。29 个前端定向测试通过 `/tmp/pbac-menu-ui-complete-tests-20261003.log`，完整类型检查与构建通过 `/tmp/pbac-menu-ui-final-build-20261003.log`。菜单 DTO/HTTP 定向、资源旁路 34 项及完整数据库回归日志见 `/tmp/pbac-menu-http-fixed-20261003.log`、`/tmp/pbac-menu-full-20261003.log`。最终真实 MySQL 全量 220 项（本批新增 11 项）通过 `/tmp/pbac-menu-compensated-mysql-20261003.log`，无失败/错误/跳过。本批覆盖 S05/S07/S08/S11/S12/S15/S21 的菜单管理子场景，不表示这些全局场景验收已全部闭合。

342 新建动作/精确载体、保留既有菜单条件组和取反语义、规范化根 parent_id=0，不复制角色授权。首次真实过滤链检查发现 197 已登记 `{id}`，与新 `{parentId}` 等价而重复；失败证据 `/tmp/pbac-menu-final-drift-20261003.log` 不算验收。342 已于 12:31:24 执行，不改其 checksum；追加 343 清除已被规范模板替代的旧载体及其 requirements，升级夹具包含这一真实漂移。343 于 12:40:03 经真实 SpringLiquibase 成功，默认前后端启动/登录链通过 `/tmp/pbac-menu-compensated-stack-20261003.log`，启动日志 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.XWteIt`，JAR `a64c48fd8cfa5d0cf0b50d63c2adbcb140d520ed0e245c9f4cd888a7205ec63f`。342/343 均已应用，不再修改。

生产 MVC/AuthorizationFilter/载体去歧义复验通过 `/tmp/pbac-menu-compensated-drift-20261003.log`：383 MVC、194 PBAC 绑定、163 旧过滤器、141 PreAuthorize（重叠计数），cutoverReady=false。修复后 standard_cluster 通过 `/tmp/pbac-menu-compensated-cluster-20261003.log`：tiny-aio/tiny-worker-01 各 220 项、既有共享消费者双向撤权通过，自有 pods/secret/user/databases 已清理。冻结 payload `7605debe17b3fdd637c98d3a8fa2d92828021b4f395d83ff17f6c1d2981596b2`。初轮 payload `df5c43130ba9437b70c80f0c7a8d580cfbff35297d38f8d08a18242af67a4adc` 虽双节点业务通过，不替代 343 修复后证据。DDD、规则生成/校验及 32 文档契约通过。

边界：本批是菜单管理面；运行时 `/sys/menus/tree` 的 PBAC 展示投影、ETag/缓存重鉴权、资源聚合读取整体替换及菜单专属跨节点动态投影仍待后续实现。既有共享消费者撤权不能冒充菜单运行时投影验收。证据对应基于 b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b 的脏工作区冻结制品，不是最终 HEAD 全绿。主业务集群未全量切换，14 卡仍未全部闭合。


## 98. 独立导航 PBAC、每请求重算及双向撤权（2026-10-03）

`GET /sys/menus/tree` 接入独立 navigation:menu:read/menu-navigation/menu.navigation.tree，最终 PbacMenuNavigation 执行当前来源、所有域、策略查询及逐行判断。菜单管理权限不隐式取得导航能力。依赖读取保留来源/动作/作用域/时间关联；有条件的业务能力仅投影 CONDITIONAL 展示状态，不成为业务 ALLOW。已知策略拒绝不能被否定需求解释为无来源；缺失/禁用/未注册需求默认拒绝。旧 MenuService/Impl 和服务端菜单缓存已删除，DDL 344 只建能力与载体，不补授角色。

每次先重新计算导航再处理 If-None-Match；ETag 纳入 epoch、当前菜单内容、主体/作用域及版本。真实 MySQL 验证撤权、自然到期、未来生效、否定条件与对象策略隔离；前端身份/作用域变化丢弃在途结果，拒绝时不回退旧缓存。完整 229 个 MySQL 场景通过 `/tmp/pbac-navigation-repaired-mysql-20261003.log`，包含本地共享撤权夹具回归；导航 HTTP/Controller/序列化及 ETag 定向通过 `/tmp/pbac-navigation-full-20261003.log`、`/tmp/pbac-navigation-frozen-mysql-20261003.log`。前端 9 项通过 `/tmp/pbac-navigation-ui-20261003.log`，类型检查和完整构建通过 `/tmp/pbac-navigation-ui-build-20261003.log`。

默认前后端启动通过 `/tmp/pbac-navigation-stack-20261003.log`，344 于 13:10:33 实际 SpringLiquibase 成功；启动日志 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.W60Cy5`，JAR SHA256 `b8b5b91fa0cc051c43f7d304a4393cf61a17d382095f129f29c42b56846773de`。344 已应用，不修改 checksum。生产 MVC/AuthorizationFilter/载体门禁通过 `/tmp/pbac-navigation-drift-20261003.log`：383 MVC、195 PBAC 绑定、163 旧过滤器、141 PreAuthorize（重叠计数），cutoverReady=false。DDD、规则生成/校验和 32 文档契约已通过。

standard_cluster 最终通过 `/tmp/pbac-navigation-final-cluster-20261003.log`：tiny-aio/tiny-worker-01 各 229 项，菜单管理及最终导航加入共享数据库双向撤权，两个方向均通过，临时 pods/secret/user/databases 清理通过；冻结 payload SHA256 `2c96d50d3bf1306dfada791433b1a4c9f6d181990c6bd785af62e457b299c706`。初轮 `/tmp/pbac-navigation-cluster-20261003.log` 在共享夹具新增列后使用旧位置插入而失败，随后本地完整回归发现控制行创建窗口的并发等待问题；两项均修复并复验，失败运行不计验收，初轮自有资源也已清理。

本批覆盖导航的动态感知、否定语义、自然边界和双向撤权子场景，不替代其他业务域、全平台 UI allowedActions、容量测试或主业务切换。证据对应基于 b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b 的脏工作区冻结制品，不是最终 HEAD 全绿；资源控制面后续代码仍在迭代，14 卡未全部闭合。

## 99. 独立按钮/API 载体管理与完整 requirements（2026-10-03）

本批替换资源聚合管理：`/sys/ui-actions`、`/sys/api-endpoints` 分别拥有定义与 requirements 控制面，共 14 个动作、16 个 HTTP 执行点。定义 DTO 不接收所有者、历史 permission 字符串或绑定字段；同数值 ID 不跨命名空间。列表在分页前执行 SQL 策略，写入检查原状态/拟状态；完整 requirements 保留分组和否定，并独立逐项授权。带要求的删除额外检查 requirements change，批量删除整批回滚；稳定主体审计及 MENU_CONFIG 版本同事务。删除 `ResourceManagementAccessGuard`、聚合管理 API/Service 方法及四个无生产消费者的旧 Resource 请求 DTO，不自动复制角色授权。

验证：

- `/tmp/pbac-carrier-current-full-20261003.log`：完整 `PlatformApprovalPbacExecutionMySqlIT` **239/239**，以及 DTO/旧运行时保留链/HTTP/模型/幂等契约回归通过；包含同 ID 隔离、策略下推、拟 URI 拒绝、独立完整绑定、否定条件、自然到期、等价模板冲突、批量回滚、审计失败和 fresh/upgrade 345。
- `/tmp/pbac-carrier-final-stack-20261003.log`：后端、前端实际启动及登录链通过。345 已于 13:57:21 应用；第一次启动后旧模板检查仍要求被删除的聚合入口而失败，已改为核验 14 动作、16 精确绑定与退役路由为零，再次完整 dev-stack 退出 0。检查不代替 PBAC-12 角色授权对账。
- `/tmp/pbac-carrier-current-drift-20261003.log`：实际生产 SecurityFilterChain 的认证/作用域矩阵通过；启用工作流后 **384 MVC / 211 PBAC 绑定 / 148 旧载体过滤器 / 126 PreAuthorize**，计数重叠，`cutoverReady=false`。
- 前端载体 API/表单/完整 requirements/权限上下文测试通过；追加切换载体时丢弃旧搜索结果测试 4/4，`/tmp/pbac-carrier-current-ui-build-20261003.log` 类型检查及完整构建退出 0。身份/作用域切换再切回不会恢复旧确认意图。
- `/tmp/pbac-carrier-cluster-20261003.log`：`standard_cluster` 的 tiny-aio、tiny-worker-01 各 **239/239**，共享库双向远端撤权包含载体定义、删除、完整要求读取；脚本退出 0，自有资源清理通过。冻结夹具 payload SHA-256：`56f16a3a5ec4bd68a28b1d932d698c86f7e898807a64a0f9df790ffbb774ed56`。
- 模块边界、32 份权限文档契约、规则生成及生成物一致性校验通过。

证据基于 `sb4` 基线 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b` 及未提交工作区，集群证据对应上述冻结载荷；不是最终交付 HEAD 全绿。当前正在继续运行时按钮投影清退，须另行验证。存量角色映射、菜单依赖转换、其余业务入口、浏览器及容量/故障矩阵未全部闭合，主业务部署未切换，14 项仍未全部完成。

## 100. 当前策略按钮投影与旧运行时自省清退（2026-10-03）

新增独立 `navigation:ui-action:read` / `/sys/navigation/ui-actions`，以当前稳定主体、精确域、当前策略和相关联来源生成 actionKey/conditional 展示投影，附 actorId/tenantId/policyEpoch/validUntil。查询策略在返回载体前下推，完整分组/否定、源到期、未知对象条件、显式策略拒绝分别处理；无要求不生成操作提示，缺失/跨域/未注册元数据拒绝，不返回业务 allowed。服务拥有新事务，身份/来源/策略及期限围栏覆盖提交。

删除两个 `/sys/resources/runtime/*` Controller、旧过滤器豁免及 authority-union 自省方法、无消费者引用安全 Service 和旧菜单/角色页自省调用。用户/租户页改用动作键与绑定上下文的投影；身份/作用域/权限版本变化、到期和聚焦重查，旧在途响应不能复活旧提示。移除未使用的通用 API allow 探针；业务执行仍需对象最终 PEP。旧授权转换与各页面业务闭包另验，不隐式为角色新增投影权限。

- `/tmp/pbac-ui-projection-current-full-20261003.log`：完整真实 MySQL **246/246**，HTTP 6 项、过滤器 11 项、保留旧过滤消费者 5 项和幂等契约通过。覆盖当前来源撤销、显式拒绝/否定、条件未知、行策略、原子审计、fresh/upgrade 346、错误租户、缺失要求与旧路径拒绝。
- `/tmp/pbac-ui-projection-ui-final-20261003.log`：前端 **46/46**；`/tmp/pbac-ui-projection-ui-build-final-20261003.log` 类型检查/构建退出 0。先前构建因测试夹具 id 必填类型不匹配失败，修正后通过，不计失败运行。
- `/tmp/pbac-ui-projection-stack-20261003.log`：真实前后端启动退出 0；346 于 **14:19:47** 应用，制品于 14:19:55 启动。JAR SHA-256 `69ad9d5bb5c0936746f11252a42566dd898d57a820c4231d6682c47fc6000a12`。
- `/tmp/pbac-ui-projection-drift-20261003.log`：生产授权链准入矩阵与真实库载体门禁通过，**383 MVC / 212 PBAC HTTP / 148 旧载体过滤器 / 124 PreAuthorize**，计数重叠，cutoverReady=false。
- `/tmp/pbac-ui-projection-cluster-20261003.log`：standard_cluster 两节点各 **246/246**，保留登录态的观察节点在另一节点撤权后拒绝按钮投影，两个方向均通过；脚本退出 0，自有资源清理通过。冻结 payload SHA-256 `de8a35eec838ed668179b484474186d67b251b04e1c561730022b5093b0d9d5e`。
- DDD 边界、文档契约和规则生成校验通过。real-link 页面依赖测试已更新，但本批未执行真实浏览器长会话；没有容量验收结论。

基线仍为 `sb4` / `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b` 加未提交工作区，以上运行证据对应冻结载荷，不是后续变更的最终 HEAD 全绿。主业务部署未切换，14 项未全部闭合；租户用户列表正在下一批继续迁移。


## 101. 租户用户列表最终策略与分页前过滤（2026-10-03）

`GET /sys/users` 迁移到 `access:user:list` / `tenant-user.list`，精确 TENANT 作用域，以当前有效 membership、相关联角色来源和当前策略构造查询。同一策略先过滤 COUNT 与分页，再逐行最终执行；读取与提交受当前事实锁、策略及自然到期围栏保护。排序/过滤/响应有界，不返回凭证；旧 UserService.users、列表 @DataScope、SELF/user_unit 回退与列表 Guard 删除。前端切换主体/作用域/授权版本后清空并丢弃旧响应。

- `/tmp/pbac-user-list-full-20261003.log`：完整真实 MySQL **253/253**，用户服务 11 项、控制器 12 项、实际 PBAC HTTP 4 项及保留平台守卫 2 项通过。专项覆盖策略先于计数/分页、成员失效、撤权、错误域、审计不可用、证明到期、字段白名单及 fresh/upgrade 347。
- `/tmp/pbac-user-list-ui-current-20261003.log`：前端 **10/10**；`/tmp/pbac-user-list-ui-current-build-20261003.log` 类型检查及完整构建退出 0。测试夹具补齐卸载，避免旧 wrapper 响应共享上下文干扰下一测试。
- `/tmp/pbac-user-list-stack-20261003.log`：默认前后端启动及登录链通过；347 于 **14:33:15** 经真实 SpringLiquibase 应用，应用于 14:33:23 启动。JAR SHA-256 `46b970ab286ac3fd165370453b5bb498801cf1cc3146fa91cd0844fc27f1d985`。347 已应用，不再修改 checksum。
- `/tmp/pbac-user-list-drift-20261003.log`：生产授权链准入矩阵及真实库载体通过，**383 MVC / 213 PBAC HTTP / 147 旧过滤器 / 123 PreAuthorize**，计数重叠，cutoverReady=false。
- DDD 边界、32 文档契约及规则生成/一致性校验通过。`/tmp/pbac-user-list-cluster-20261003.log`：standard_cluster 两节点各 **253/253**，租户用户列表加入双向跨节点撤权，保留认证上下文的观察者在远端提交后拒绝读取；脚本退出 0，自有资源清理完成。冻结 payload SHA-256 `6815fe6ad788a00548fdc6b84f8c2cfa3c8b740e8f6c8325f6e3bfa040061fe1`。

本批不授予存量角色新能力，不迁移用户全局生命周期写入。租户成员与全局身份写边界必须分别实现，不能沿用跨租户修改共享 User 的旧方法。证据基于 sb4 / b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b 加脏工作区；不是最终 HEAD 全绿。主业务部署未全量切换，14 卡尚未全部闭合。


## 102. 平台租户用户代管独立查询与详情分权（2026-10-03）

`/platform/tenants/{tenantId}/users` 及用户详情分别使用 `platform:tenant:user:list/view`，保持 PLATFORM 授权域；当前来源与策略、目标租户生命周期、有效成员及全局用户事实处于同一持锁事务。对象事实包含目标租户 ID，SQL 在计数/分页前过滤；同一身份属于多个租户时不能扩大指定目标租户策略。审计对象使用租户 ID + 用户 ID（或 query），避免跨域混淆。冻结/下线/未知目标状态拒绝，不切换到租户身份。

删除旧 PlatformTenantUserManagementService/Impl、权限并集代管 Guard 和 Controller 注解；新接口不代理旧 Service。前端列表/详情分权，授权或目标租户变化使在途结果失效，详情按钮不从列表许可推导；响应禁止缓存。348 仅建立两项平台动作和精确载体，不复制角色授予。

- `/tmp/pbac-platform-tenant-user-current-full-20261003.log`：完整真实 MySQL **259/259**，控制器 3 项通过。包含本批 6 项（fresh/upgrade 348、查询/详情分权、共享身份跨租户对象隔离、生命周期/错误域、撤权/成员失效/审计及期限），共享撤权夹具已加入平台代管读。先前 258 项成功报告不替代补齐目标租户审计和共享身份场景后的本报告。
- `/tmp/pbac-platform-tenant-user-ui-current-20261003.log`：前端 **22/22**，包括切换目标后迟到详情不得复活；`/tmp/pbac-platform-tenant-user-current-ui-build-20261003.log` 完整类型检查和构建退出 0。
- DDD 边界、32 文档契约及规则生成一致性通过；旧 DDD 文件存在性规则已改为新最终 PEP 存在且旧 Service 不得恢复。
- 348 于 **14:45:14** 经真实 SpringLiquibase 成功应用，初轮默认前后端启动通过 `/tmp/pbac-platform-tenant-user-stack-20261003.log`。实际授权链首次检查发现新路径漏接 PBAC HTTP 管理器（错误域落入通用 authenticated），失败证据 `/tmp/pbac-platform-tenant-user-drift-20261003.log`；已补 DefaultSecurityConfig 精确方法/路径匹配，正在复验及重新启动制品。最终对象 PEP 已拒绝错误域，但不能以此抵作 HTTP 接线通过。修复后 `/tmp/pbac-platform-tenant-user-fixed-drift-20261003.log` 退出 0：383 MVC / 215 PBAC HTTP / 145 旧过滤器 / 121 PreAuthorize，cutoverReady=false。`/tmp/pbac-platform-tenant-user-final-stack-20261003.log` 重新构建启动和前后端验证退出 0，应用于 14:47:40 启动，JAR SHA-256 `2e51f166cac2d1a8cb65c8e8df6b5f0ce8fb6b1a299b23983e25c95ace84eb36`。348 已应用，不改 checksum。`/tmp/pbac-platform-tenant-user-cluster-20261003.log` 退出 0：standard_cluster 两节点各 **259/259**，平台代管列表/详情加入双向跨节点撤权，观察节点保留认证上下文且在远端提交后拒绝；自有资源清理完成。冻结 payload SHA-256 `cf00a5c269e756d4ba706ad57193c55b945dee4621dac91a0759cfdb5bdb45ca`。

仍为 sb4 / b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b 加未提交工作区；主业务部署未全量切换，14 卡尚未全部闭合。


## 103. 平台租户基础目录最终查询与独立详情（2026-10-03）

`GET /sys/tenants` 与 `/{id}` 分别使用 `platform:tenant:list/view`，最终 JdbcTenantDirectory 实现独立 TenantQueryUseCase；旧 TenantService 的裸列表、query 和详情 DTO 读取删除。行策略先过滤再计数/分页，来源/策略/目录锁覆盖提交；无界分页、任意字段排序、超预算或审计故障拒绝。平台基础治理仍可在策略范围内读取冻结/下线租户，不向普通业务接口扩散例外。HTTP 平台准入同时拒绝带租户 ID 或 scopeId 的歧义 PLATFORM 上下文。

前端新读动作分权，授权上下文变化丢弃列表/详情旧响应；详情失败不回退列表快照，摘要/模板读取失败不遮蔽独立获准的基础详情。写入、权限摘要和模板差异尚有各自迁移工作，不由本批代替。

- `/tmp/pbac-tenant-directory-full-20261003.log`：完整真实 MySQL **264/264**，HTTP 4 项、控制器 13 项、平台元数据 10 项通过。本批 5 个数据库专项包含计数前过滤、独立详情、冻结/下线基本治理、显式 includeDeleted、分页/排序/字面筛选边界、错误域/审计/过期，以及 fresh/upgrade 349。新共享夹具已覆盖目录读取的远端撤权。
- `/tmp/pbac-tenant-directory-ui-current-20261003.log`：前端 **40/40**，包括切域后丢弃在途列表、辅助读取失败时保留独立基本详情。`/tmp/pbac-tenant-directory-current-ui-build-20261003.log` 类型检查和完整构建退出 0。
- DDD、32 文档契约和规则生成/一致性通过。首次定向编译缺少 SQL 编译器导入、HTTP 测试缺少 EnableWebSecurity、旧辅助读取断言误改均已修复；失败运行不计验收。
- `/tmp/pbac-tenant-directory-stack-20261003.log` 默认前后端启动及登录链退出 0。349 于 **14:58:07** 实际 SpringLiquibase 成功，应用于 14:58:14 启动，JAR SHA-256 `0475bdee3bcb995349da61ffb5772bcb1f0cf4c0ee5915dac89a1f1d994e5ec6`。349 已应用，不修改 checksum。`/tmp/pbac-tenant-directory-drift-20261003.log` 实际授权链及载体门禁退出 0：383 MVC / 217 PBAC HTTP / 143 旧过滤器 / 119 PreAuthorize（重叠计数），cutoverReady=false。`/tmp/pbac-tenant-directory-cluster-20261003.log` 退出 0：standard_cluster 两节点各 **264/264**，目录读取双向远端撤权通过，自有资源清理完成。冻结 payload `9bb39a97e5af189d2bdbb13635701ad4b757b8ea8911cbe01ca40f6cbaa6fbe5`。

证据仍对应 sb4 / b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b 加未提交工作区；主业务未全量切换，14 卡未全部闭合。


## 104. 租户授权结构摘要的独立最终查询（2026-10-03）

`GET /sys/tenants/{id}/permission-summary` 使用独立 `platform:tenant:authorization:summary`，基础详情许可不派生摘要许可。当前来源、策略、目标租户及聚合事实在有界事务中锁定，精确 PLATFORM 域且目标必须 ACTIVE。菜单、按钮、接口分别计数，按完整 requirements 判断是否配置访问要求；同号主键不跨载体合并，外域关系不计入。该摘要描述授权结构，不代表任一主体的有效授权。

旧 TenantService 聚合方法、Repository/Projection 以及旧 Controller 注解读取退役。前端独立许可门控，保留上下文漂移丢弃在途结果；350 仅建立独立动作及精确载体，不为存量角色新增授予。

- `/tmp/pbac-tenant-summary-full-20261003.log`：完整真实 MySQL **269/269**，HTTP 6 项及保留控制器/服务测试通过。新增 5 项覆盖完整 requirements、同号载体、跨域污染、不同目标与生命周期、撤权、事务所有权、审计失败、证明到期及 fresh/upgrade 350。初次专项仅过期异常类型断言错误，修正后 `/tmp/pbac-tenant-summary-core-current-20261003.log` 通过。
- `/tmp/pbac-tenant-summary-ui-20261003.log`：前端 **8/8**；`/tmp/pbac-tenant-summary-ui-build-20261003.log` 类型检查及完整构建退出 0。DDD、32 文档契约和规则生成/一致性通过。
- `/tmp/pbac-tenant-summary-stack-20261003.log`：默认前后端启动及登录链退出 0。350 于 **15:07:50** 经真实 SpringLiquibase 应用，应用于 15:07:58 启动。JAR SHA-256 `f5f95864c921324972b8876cc92bd03d3917158f74e59db73f33a4aa0e80aaea`；350 已应用，不再修改 checksum。`/tmp/pbac-tenant-summary-drift-20261003.log` 真实授权链和载体门禁退出 0：383 MVC / 218 PBAC HTTP / 142 旧过滤器 / 118 PreAuthorize，计数重叠，cutoverReady=false。
- `/tmp/pbac-tenant-summary-cluster-20261003.log` 首轮 standard_cluster 失败：探针顺序执行完整夹具时发生 Java heap space，堆限制 384 MiB，cgroup oom/oom_kill 均为 0，自有资源已清理。冻结 payload SHA-256 `db2349dfb29fe48cfc2721c78ec23ebea987d5f6c31f392243ca2295e9aeff57`。该轮不是通过证据；改为每 JVM 至多 64 场景且逐段/逐项计数核对后重验，不提高内存限制，不作为业务容量验收。后续恢复验收见§105：两节点各279项及摘要双向跨节点撤权通过，资源清理通过。

证据对应 sb4 / b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b 加脏工作区；容量、全入口替换及主业务切换仍未完成，14 卡未全部闭合。


## 105. 租户生命周期最终命令与原子批量（2026-10-03）

冻结、解冻、下线及软删除使用独立 `platform:tenant:*` 动作和应用最终 PEP。精确 PLATFORM 域、当前主体来源、近期可信 TOTP、策略发布与目标状态锁定到提交；下线不可恢复，批量最多 100 个独立目标，先逐对象授权再整批写入。审计失败或证明到期整体回滚。平台变更审计归属平台，目标租户记录在结构化明细中。

旧 TenantService 生命周期方法、旧控制器注解及对应私有守卫退役。普通资料编辑在持有目标锁后重新加载脱管实体，防止 Hibernate 一级缓存和 MySQL RR 快照覆盖并发冻结/下线。真实竞态测试曾发现 `refresh(PESSIMISTIC_WRITE)` 后读取旧快照，已修正并回归。

前端批量删除发送一个原子命令，长整型 ID 保持字符串；确认时重验身份上下文和能力，迟到响应不能恢复旧页面。页面接入既有 TOTP 二次验证入口，返回后重新确认，不自动重放写入。工作流生命周期连接器旧隐式执行已明确拒绝；可信持久委托及原子回执尚缺，不能将拒绝当作流程能力完成。

- `/tmp/pbac-tenant-lifecycle-audited-current-full-20261003.log`：完整真实 MySQL **279/279**，相关 HTTP、服务和工作流编排测试通过，整体退出 0。新增覆盖状态机、撤权、目标隔离、近期认证、审计及期限失败、批量原子性、并发资料编辑、平台审计归属和 fresh/upgrade 351。前轮审计 JSON 字符串断言未考虑 MySQL 格式规范化，改为结构化解析后回归通过。
- `/tmp/pbac-tenant-lifecycle-ui-stepup-20261003.log`：租户前端 **37/37**；`/tmp/pbac-tenant-lifecycle-ui-delivery-build-20261003.log` 类型检查及构建退出 0。DDD、规则生成及一致性检查通过。
- `/tmp/pbac-tenant-lifecycle-stack-20261003.log`：默认前后端启动及登录链退出 0。351 于 **15:45:35** 经真实 SpringLiquibase 应用，应用于 **15:45:53** 启动。JAR SHA-256 `77811208810346a5275868442bec6ef3cd8a0ee5f009ae6041afadad7718d280`；351 已应用，不再修改 checksum。`/tmp/pbac-tenant-lifecycle-drift-20261003.log` 真实授权链和载体门禁退出 0：384 MVC / 223 PBAC HTTP / 138 旧过滤器 / 114 PreAuthorize，计数重叠，cutoverReady=false。`/tmp/pbac-tenant-lifecycle-cluster-20261003.log` standard_cluster 退出 0：tiny-aio 与 tiny-worker-01 各 **279/279**，授权摘要及生命周期共享库双向跨节点撤权通过，本次 pods/secret/user/databases 全部清理。冻结 payload SHA-256 `400841754ba3f0ce55350703a938d54cff9a94afd7f2e485f4c561e96823ef44`。采用原 384 MiB 堆预算分 JVM 执行，每组/总数/场景去重核对，不是容量或主业务切换验收。

证据对应 sb4 / b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b 加未提交工作区。主业务未全量切换，14 卡未全部闭合。


## 106. 租户资料显式增量、修订冲突与最终授权（2026-10-03）

`PUT /sys/tenants/{id}` 使用独立 `platform:tenant:profile:update`。请求只接受字符串 `expectedRevision` 与 `changes`，拒绝旧扁平 DTO；缺席字段保留、显式 null 仅清空可空字段。策略读取修改前后字段、是否存在和是否改变；只更新白名单列，不接受生命周期、主体或角色绑定。近期 TOTP、当前来源/策略、目标及成员/头像/导出用量锁定在自有事务中，修订不匹配、配额低于用量、审计失败或证明到期均拒绝。资料及生命周期写入统一推进新增 `profile_revision`。

旧 TenantService.update、旧 HTTP 注解/响应缓存和私有更新守卫退役。资料编辑采用读取时修订号，明确筛选可提交字段，授权上下文变化及迟到响应受代次约束。工作流套餐变更旧隐式调用明确拒绝；与生命周期一样，可信持久委托及原子回执尚缺，不是流程能力完成证据。

- `/tmp/pbac-tenant-profile-core-current-20261003.log`：首批 6 项真实库通过。首次仅测试缺少 HashMap 导入，修复后通过。
- `/tmp/pbac-tenant-profile-current-20261003.log`：资料专项 **11/11**，包括修订冲突、平台事务审计、352 fresh/upgrade；受影响 HTTP、租户服务及工作流编排通过。前轮工作流拒绝测试仍保留公共 save stub，移除该测试不使用的 stub 后通过。
- `/tmp/pbac-tenant-profile-ui-complete-20261003.log`：**53/53**，含租户组件及根 API 契约。新增测试实际点击编辑/保存，修正按钮替身的事件透传；根 API 测试同步资料修订参数和生命周期无响应缓存契约。`/tmp/pbac-tenant-profile-ui-build-current-20261003.log` 类型检查和构建退出 0。
- `/tmp/pbac-tenant-profile-rules-20261003.log` 规则生成及一致性退出 0；`/tmp/pbac-tenant-profile-ddd-20261003.log` 模块边界通过；32 文档契约通过。
- `/tmp/pbac-tenant-profile-full-20261003.log` 完整真实库 **290/290**，整体退出 0，包含并发编辑修订拒绝及共享库资料撤权。`/tmp/pbac-tenant-profile-stack-20261003.log` 默认前后端和登录链退出 0；352 于 **16:25:54** 经真实 SpringLiquibase 应用，应用于 **16:26:12** 启动，352 不再修改 checksum。JAR SHA-256 `12da0081205a6c2a09b957d100a12fd165736148a06efc4ea301de7911e0e67e`。`/tmp/pbac-tenant-profile-drift-20261003.log` 实际安全链和载体门禁退出 0：384 MVC / 224 PBAC HTTP / 137 旧过滤器 / 113 PreAuthorize，计数重叠，cutoverReady=false。`/tmp/pbac-tenant-profile-cluster-20261003.log` standard_cluster 退出 0：tiny-aio 与 tiny-worker-01 各 **290/290**，资料命令及既有入口共享库双向跨节点撤权通过，本次 pods/secret/user/databases 全部清理。冻结 payload SHA-256 `baaad48327615ac8b46b4d00329a7a89d3ce0841df72b4f6be6e76d8ccab7ca5`。仍是隔离应用验收，不替代容量和主业务切换。

证据对应 sb4 / b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b 加未提交工作区。主业务未全量切换，14 卡未全部闭合。

## 107. 编号台账独立动作、策略分页与导出（2026-10-03）

编号台账四个 GET 入口使用 `numbering:allocation:list/history:read/export` 与 `numbering:sequence:read`。精确 TENANT 当前主体、来源及策略在自有事务内验证；SQL 在分页前下推策略，实际返回行逐条最终校验。历史关联同时验证 allocation/history 租户归属。每页最多 200 行，历史/导出及锁定事实最多 10000 行，响应最多 1 MiB，超限整体拒绝。旧 actor_id 仅展示，不推定为稳定身份或 SELF；数据量预算不是容量验收。

导出独立授权，在当前事务生成并中和 CSV 公式前缀；旧 Controller 分页拼接导出、四条读注解和 `JdbcNumberingLedgerFacade` 默认裸读实现已移除。前端独立判断列表、流水和导出能力，租户、身份、授权版本或所选规则变化清除旧行并丢弃迟到结果；未自动重新执行请求。353 只更新动作及四个载体完整 requirements，不派生角色授权。编号写入、监管及业务关系仍需单独迁移。

- `/tmp/pbac-numbering-ledger-wired-20261003.log`：最终查询及接线 4/4；`/tmp/pbac-numbering-ledger-migration-20261003.log`：6/6，包含 353 fresh/upgrade 与重复执行。先前夹具缺少 sequence_state.created_at、SQL 策略绑定使用大写 alias 的问题已修复，未放宽编译器标识符校验。
- `/tmp/pbac-numbering-ledger-full-20261003.log`：完整真实库 298/298，退出 0；共享夹具补明确 permission.tenant_id 后 `/tmp/pbac-numbering-ledger-current-full-20261003.log` 再次 298/298、退出 0。包含真实 Controller 最终查询、导出独立拒绝、未知 HTTP 路径/方法/ID 拒绝、审计失败及自然到期拒绝。
- `/tmp/pbac-numbering-ledger-ui-test-current-20261003.log`：3/3 实际页面交互；首轮图标组件注入失败，隔离无关组件后通过。`/tmp/pbac-numbering-ledger-ui-build-20261003.log` 类型检查及构建退出 0。DDD、32 文档契约、规则生成及一致性通过。
- `/tmp/pbac-numbering-ledger-stack-20261003.log` 默认前后端启动和登录链退出 0。353 于 **17:04:51.077** 经真实 SpringLiquibase 执行，应用 **17:05:11.001** 启动；353 已应用，不再修改 checksum。JAR SHA-256 `bd4dd029fea3ef8342e4422d5f7a043a3a168ad225a03c7b3b0ce3fd365d29f2`。
- `/tmp/pbac-numbering-ledger-drift-20261003.log` 真实 SecurityFilterChain 准入矩阵及数据库漂移通过：384 MVC / 228 PBAC HTTP / 133 旧过滤器 / 109 PreAuthorize，计数重叠，cutoverReady=false。
- `/tmp/pbac-numbering-ledger-cluster-20261003.log` standard_cluster 退出 0：tiny-aio、tiny-worker-01 各 298/298，台账历史/导出及既有业务双向跨节点撤权通过，pods/secret/user/databases 清理完成。冻结 payload SHA-256 `2f81ab8a7f9ed13c600bc2f506c5d744bdd8138298a810341f570bcf8d761b3d`，冻结时共享夹具使用 normalized_tenant_id；后补 tenant_id 的源码对应上述本地全量回归，不能混写为同一 payload。

证据对应 sb4 / b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b 加所述批次未提交工作区。后续编号写入在开发，不属于本批证据；主业务未全量切换，14 卡未全部闭合。

## 108. 编号写入最终命令、稳定身份与幂等重鉴权（2026-10-03）

`NumberingFacade` 七类命令由 `PbacNumberingAllocationCommands` 拥有事务，分别注册 generate/manual/reserve/bind/release/void/replace；四个 HTTP 写入口接入实际准入链并移除旧权限注解。通用 starter 不再自动提供裸 `DefaultNumberingService` facade，平台组合根仅将领域实现封装在最终命令内部。当前租户、稳定主体、来源及策略重验覆盖普通写入、幂等重放、拟变更和实际结果，业务及强制审计原子提交；任意外部事务被拒绝，不能借既有快照执行。

人工登记覆盖调用方 actorId，替换生成沿用最终命令建立的可信调用上下文；操作人按稳定 user ID 持久化。编号属性改用当前 tenant/member 的 JDBC 事实，不再将 ID 当 username，不再读取 user_unit；仅依赖组织属性的规则在可信 Workforce 适配器缺席时拒绝。监管编排的完整授权事务、独立服务器/gRPC 认证接线和人员派生场景不在本批完成范围，不能将拒绝视为这些业务已完成。替换状态按领域模型“原编号 VOIDED + replacement 关系”校验，未引入不存在的 REPLACED 状态。

- `/tmp/pbac-numbering-allocation-core-current-20261003.log`：4/4 真实库；首轮将原编号状态误断言为 REPLACED，修正拟变更和关系断言后通过。
- `/tmp/pbac-numbering-allocation-wired-20261003.log`：9/9 真实库及 8/8 编号领域测试，包含伪造 actor 覆盖、当前租户/对象策略、重放撤权、序列及分配回滚、近期证明到期、强制事务审计、真实 Controller、稳定属性和 354 fresh/upgrade。
- `/tmp/pbac-numbering-allocation-full-20261003.log` 完整 307/307、退出 0，含新增编号写入共享连接撤权。DDD、32 文档契约及规则生成一致性通过。本批未改变前端写契约，不以旧页面测试冒充新监管页面验收。
- `/tmp/pbac-numbering-allocation-stack-20261003.log` 默认前后端启动与登录链退出 0；354 于 **17:30:20.925** 经真实 SpringLiquibase 执行，应用 **17:30:37.342** 启动。354 已应用，不再修改 checksum。JAR SHA-256 `69fc13f7abab37ead3f8656c30d86b3cdfa07b3d7e6274b63cf4af11b3025fa0`。
- `/tmp/pbac-numbering-allocation-drift-20261003.log` 真实安全链和载体门禁退出 0：384 MVC / 232 PBAC HTTP / 129 旧过滤器 / 105 PreAuthorize，计数重叠，cutoverReady=false。
- `/tmp/pbac-numbering-allocation-cluster-20261003.log` standard_cluster 退出 0：tiny-aio、tiny-worker-01 各 307/307，编号写入同一请求的双向跨节点撤权拒绝及既有业务验证通过，本次 pods/secret/user/databases 已清理。冻结 payload SHA-256 `c7494cb000bf702196c4567e21c526a8ce0706a986be3ac57a296f9e1781b3c6`。

证据对应 sb4 / b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b 加本批未提交工作区；后续监管实现不属于该 payload。主业务未全量切换，14 卡未全部闭合。

## 109. 监管编号复合最终事务、稳定四眼身份与审计保护（2026-10-03）

监管 post/request/approve/reject/list 五个入口改为独立 PBAC 动作及最终复合事务，覆盖编号、监管账本、审批回执、审计链和强制变更审计。HTTP 使用真实准入链，删除旧注解和裸监管 bean。请求者/审批者来自当前稳定 user ID；历史展示姓名不转换为身份，未知历史请求者拒绝审批。幂等重放重验当前来源、完整请求摘要与主体。冲销修复为新业务引用的新编号，账本与分配的租户、编号、规则、业务引用和状态一致。通用编号命令拒绝监管账本分配与 REGULATED_LEDGER 发号旁路。查询先策略后限额，现有预算不构成大租户容量通过声明。

- `/tmp/pbac-numbering-regulatory-integrated-20261003.log`：监管 11 项与编号写入 9 项通过；`/tmp/pbac-numbering-regulatory-full-20261003.log` 首次全量 318/318。新增不可修改审计断言后 `/tmp/pbac-regulatory-trigger-local-20261003.log` 12/12，`/tmp/pbac-regulatory-trigger-full-20261003.log` **319/319、退出 0**，18:19:45 完成。
- `/tmp/pbac-numbering-regulatory-stack-20261003.log` 默认前后端启动及登录链退出 0。真实 SpringLiquibase 执行 355 **18:02:14.856**、356 **18:02:14.943**，应用 **18:02:25.968** 启动；355/356 已应用，不修改 checksum。JAR SHA-256 `3a0a0f7f0cb1b3bd95734b695cf638fbc1d097ef776ffdd122f5e59de1046ee5`。
- `/tmp/pbac-numbering-regulatory-drift-20261003.log` 真实 SecurityFilterChain 认证/作用域矩阵及真实库漂移通过：**384 MVC / 237 PBAC HTTP / 124 旧过滤器 / 100 PreAuthorize**，计数重叠，cutoverReady=false。盘点保留于 `/tmp/pbac-numbering-regulatory-http-inventory-20261003.json`。
- 首次 `/tmp/pbac-numbering-regulatory-cluster-20261003.log` 因开启 binlog 的 MySQL 限制受限账号创建原始 243 审计触发器而失败，不能记通过，资源已清理。验收设施随后将两个固定触发器交由宿主管理连接仅在本轮随机数据库代建；夹具精确校验原 SQL 及实际触发器，仍执行原始 SpringLiquibase 243，无 checksum 改写、markRan 或全局权限/配置放宽。`/tmp/pbac-trigger-provisioner-unit-20261003.log` 4/4 验证数据库边界和固定 DDL，真实夹具验证 UPDATE/DELETE 均被触发器拒绝。
- 恢复后的 `/tmp/pbac-regulatory-trigger-cluster-20261003.log` **退出 0**：tiny-aio、tiny-worker-01 各 **319/319**，监管读取与请求重放的双向跨节点撤权拒绝通过，既有场景及临时资源清理通过。冻结 payload SHA-256 `e9e4fe600dde5745dbeead1dbe38a4bc7a853d5f52388f434d6e3ee165192862`。
- DDD、32 文档契约和规则生成一致性通过。监管没有现有前端页面，本批不声称浏览器全平台闭包通过。

证据对应 sb4 / b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b 加本批未提交工作区，后续业务关系代码不属于该 payload。业务主集群未全量切换，14 卡仍须其余入口、人员派生场景、数据转换与容量/故障验收闭合。

## 110. 编号业务关系最终授权、完整回执与原子 outbox（2026-10-03）

外部编号注册、业务关系关联、外部编号读取、关系读取使用四个独立动作及最终 PBAC 事务。引用的业务类型/ID 仅表示不透明关联，不授予所引用实体的访问许可。写入保存当前稳定 actor 和完整请求摘要；同请求不同载荷、大小写变体及历史无摘要回执均不能认领或重放。业务记录、outbox 和强制变更审计同事务。通用 starter 裸 facade bean 退役，四个 Controller 注解移除、响应 no-store。修复 JDBC 元数据 JSON 的控制字符/Unicode 转义。

查询先执行对象策略再计数/限额，SQL 在传输 JSON 前检查保守响应预算；完整候选锁定最多 10000 行，结果最多 200 行、预算 1 MiB，超预算拒绝。该有限规模实现仍需整体容量验收。

- `/tmp/pbac-business-flow-core-20261003.log` 9/9；新增过滤边界测试首次将 DENY 错配为平台域，按租户域修正后 `/tmp/pbac-business-flow-bounded-20261003.log` **10/10**，证明 205 条不可见记录不占可见结果限额。未放宽查询限额。
- `/tmp/pbac-business-flow-full-20261003.log` **329/329、退出 0**，18:37:31 完成，含同请求撤权、跨租户、引用读写分权、原子回滚、历史回执拒绝、实际 Controller、357/358 fresh/upgrade。DDD、32 文档契约、规则生成一致性及受限触发器设施 4 项测试通过。本批无现有业务关系前端页面修改，不冒充全平台浏览器闭包验收。
- `/tmp/pbac-business-flow-stack-20261003.log` 默认前后端启动及登录链退出 0；真实 SpringLiquibase 执行 357 **18:39:02.267**、358 **18:39:02.327**，应用 **18:39:10.604** 启动。357/358 已应用，checksum 不再修改。JAR SHA-256 `a19594a2d61d263448d57e820d81b7bb5c86ea6d4d8393e93f7504e833ef2033`。
- `/tmp/pbac-business-flow-drift-20261003.log` 真实安全链及载体门禁退出 0：**384 MVC / 241 PBAC HTTP / 120 旧过滤器 / 96 PreAuthorize**，计数重叠，cutoverReady=false。快照 `/tmp/pbac-business-flow-http-inventory-20261003.json`。
- `/tmp/pbac-business-flow-cluster-20261003.log` standard_cluster **退出 0**：tiny-aio、tiny-worker-01 各 **329/329**，业务关系四类读写/重放的双向跨节点撤权通过，既有业务场景和 pods/secret/user/databases 清理通过。冻结 payload SHA-256 `b995bf5fceb7ae2e28f22fd3d83d3c18f26241cadaa93a5d66f9f99ee1098329`。

证据对应 sb4 / b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b 加本批未提交工作区；后续模板治理实现不属于本 payload。14 卡尚未全部闭合，业务主集群未全量切换。

## 111. 编号模板显式来源、整批最终授权与前端上下文收口（2026-10-03）

编号配额读取、模板差异、选定模板派生采用三个独立动作及最终事务。模板与版本 ID 为严格字符串载荷；数据库保存显式来源和完整定义摘要，不以同名编码推定继承来源。历史同名无来源记录报告冲突，不自动认领。派生对整批最终配额和对象事实重新授权，全部业务记录及强制审计原子提交；幂等重放仍验证当前权限和完整定义。缺失或停用订阅不回退无限配额。旧裸治理 facade 与三个旧注解已删除，真实 HTTP 准入链接入并返回 no-store。

前端独立处理配额、差异及派生权限，显式选择模板；身份、租户、作用域或授权版本变化清空治理/规则/版本/审计/编辑状态并销毁本页面确认框，丢弃迟到结果。审计读取使用独立权限。生产构建曾读取旧编号包 dist，现宿主任何 Vite build 在解析模块前先重建编号包及验证真实 Ant Design 渲染；宿主构建和类型检查改为顺序执行，修复重建清理声明文件与并行检查的竞态。

- `/tmp/pbac-numbering-governance-full-current-20261003.log` 完整真实库 **341/341、退出 0**，19:24:16 完成；包括严格 HTTP 载荷、来源冲突、完整定义摘要、重放撤权、配额、整批最终事实、审计回滚、自然到期和 359/360 fresh/upgrade。早期共享夹具对所有版本作单行断言的问题已改为精确租户/规则/版本。
- `/tmp/pbac-numbering-ui-context-current-20261003.log` **15/15** 页面交互通过。`/tmp/pbac-numbering-governance-build-chain-current-20261003.log` 宿主自动重建编号模块、真实组件渲染、宿主打包和顺序类型检查全部退出 0；初次并行类型检查失败不计通过。
- `/tmp/pbac-numbering-governance-stack-20261003.log` 默认前后端启动及登录链退出 0；359 于 **19:31:38.167**、360 于 **19:31:38.205** 经真实 SpringLiquibase 完成，应用 **19:31:46.268** 启动。359/360 已应用，不再修改 checksum。JAR SHA-256 `07e55a31d234b27d3e23a70b60f464eefddaebba9a737e7cf6268d155b006da7`。
- `/tmp/pbac-numbering-governance-drift-20261003.log` 真实安全链及载体门禁退出 0：**384 MVC / 244 PBAC HTTP / 117 旧过滤器 / 93 PreAuthorize**，计数重叠，cutoverReady=false；快照 `/tmp/pbac-numbering-governance-http-inventory-20261003.json`。
- `/tmp/pbac-numbering-governance-cluster-20261003.log` standard_cluster **退出 0**，两节点各 **341/341**，治理三类操作及既有业务双向跨节点撤权通过，临时 pods/secret/user/databases 清理通过。冻结 payload SHA-256 `fc797cff98b19f23d81a5f9901f5bc0273c1d14f8d788b7f210a68d7fab032ab`；后补宿主构建链属于前端独立证据，不混入该后端 payload。
- 初始自动审批拒绝了未验证的大范围替换命令，该命令未执行。随后隔离候选通过 7 项真实库测试，并提供逐文件摘要与备份后，同一预期改动获自动审批通过；当前无该项审批阻塞。备份仅覆盖该次 18 文件补丁，不代表全库迁移恢复验证。

证据对应 sb4 / b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b 加本批未提交工作区。编号历史模板来源转换、独立 gRPC、整体容量和其余业务入口仍需完成；14 卡未全部闭合，业务主集群未全量切换。

## 112. 已迁移编号动作的受限离线映射（2026-10-03）

依据不可变载体迁移 228/233/238/241/244/283 与第 107–111 批最终入口，补充 9 条精确来源规则：编号读取拆为列表/历史/导出/序列；业务引用读写分别拆为两个动作；治理读取拆为配额/差异、派生使用显式模板选择；监管读取改为列表，post/request 原名保留，旧 approve 对应 approve/reject 两条原有路径。目标为显式有限集合，不随未来动作注册自动扩大。

`/tmp/pbac-numbering-mapping-test-current-20261003.log` **11/11** 通过，包含真实规则集有限拆分、来源作用域保留及新增目标不自动获得授权。对既有批准快照重新生成受限草稿：26 条规则，40 个权限记录、42 条角色关系已有动作对应，**102 个权限仍无对应**。输出 `/private/tmp/tiny-pbac-numbering-mapping-20261003-qnb5a_4b` 目录 0700、三个 JSON 文件 0600；仅日志输出汇总，不输出关系 ID。

目录摘要 `3bb93a9f63e74eef9b48dbc6cb56cca61669293a4b87cee256dbc94220ec0e67`，映射摘要 `9f933487e9b237c9669d7dbb92618ea849707af37ec70fc95797fd3c0a3b1b72`。平台历史边不会自动转换为租户授权；作用域可执行性、原数据条件、来源有效期、模板来源及语义等价仍为切换阻塞。这不是转换执行、不扩权证明或冻结窗口快照，cutoverReady=false，未修改集群授权。

## 113. 租户成员生命周期与全局身份隔离（2026-10-03）

成员 list/read/suspend/resume/remove 使用独立 PBAC 动作、稳定成员关系 ID 和字符串修订号。暂停与退出不修改全局身份或其他租户；恢复重验身份、配额、角色约束与当前策略。列表在策略过滤后分页，写入和稳定主体审计同事务；成员修订号参与权限版本。浏览器上下文漂移清空列表和确认状态，丢弃在途响应。

- `/tmp/pbac-membership-full-current-20261003.log` 完整真实库 **354/354、退出 0**，20:19:22 完成；权限版本独立回归 **19/19**。覆盖对象策略、独立读取、自然到期、配额、角色约束、审计原子性及迁移预检。
- `/tmp/pbac-membership-ui-regression-20261003.log` **16/16**；`/tmp/pbac-membership-ui-build-final-20261003.log` 模块与宿主构建、类型检查退出 0。未以组件测试冒充浏览器验收。
- 首次启动发现本地库一条既存孤立成员关系，361 的第一条 DDL 已执行而后续约束失败。经精确快照、摘要复核及批准，仅删除该孤立关系并撤销本次新增列；未关闭外键。受限备份 `/private/tmp/tiny-pbac-orphan-repair-20261003-1dh7_lth/orphan-membership.json`，SHA-256 `a27356598059e4e02e757791d2a0e6734ed65d726f129dac3ef3099f473bda63`。当时尚未成功应用的 361 改为孤立关系预检和单条原子 ALTER；负向真实库测试验证预检失败无半成品。
- `/tmp/pbac-membership-stack-recovered-20261003.log` 真实启动退出 0：361 **20:14:23.236**，362 **20:14:23.308**，应用 **20:14:31.239**。两迁移此后不可修改。JAR SHA-256 `839a7111fc805021e96ec81675de7085b4cf32f3401deef3da8c9fa527ec7400`。
- `/tmp/pbac-membership-drift-20261003.log` 真实安全链门禁退出 0：**389 MVC / 249 PBAC HTTP / 117 旧过滤器 / 93 PreAuthorize**，计数重叠，cutoverReady=false。
- `/tmp/pbac-membership-cluster-20261003.log` standard_cluster 两节点各 **354/354、退出 0**；成员列表、读取、暂停的跨节点撤权拒绝及临时资源清理通过。冻结 payload SHA-256 `3abf1c6df72c84201afe115a416b2775320ca401c1095101c518045733f6749c`。该包不包含后续批量操作和旧用户入口退役。

DDD、规则生成校验、文档契约 32 项与前端边界门禁通过。证据对应既有 sb4 基线加未提交工作区；旧用户写入、存量授权转换和其余业务仍待收口，不代表 14 卡或全局切换完成。

## 114. 原子成员批量命令与全局用户旧生命周期入口退役（2026-10-03）

新增成员批量 suspend/resume/remove，显式提交每项稳定关系 ID/字符串修订号，最多 50 项，重复项及未知字段拒绝。整批拥有事务，任一修订号、对象策略、配额或审计失败全部回滚；各对象授权期限在整批提交前再次检查。浏览器通过一次批量请求提交，确认内容绑定身份/作用域/授权版本，漂移后丢弃旧确认及响应。

移除旧 DELETE `/sys/users/{id}`、POST `/sys/users/batch/enable|disable|delete`，同步删除 Controller、Service、Guard、前端 API 和按钮；迁移 363 删除两域旧载体和要求，添加三个租户批量载体，不复制角色授权。其余用户创建/修改仍待迁移，不据此宣称全局身份治理完成。

- `/tmp/pbac-membership-batch-full-current-20261003.log` 最新完整真实库 **358/358、退出 0**，20:47:58 完成；包含批量回滚、配额、重复/本人/外部事务拒绝、严格 HTTP、迁移复跑和共享批量撤权夹具。
- `/tmp/pbac-membership-retirement-http-current-20261003.log` **退出 0**：UserControllerTest 13 项、幂等适配回归 2 项、旧授权调用已退役路径 1 项、共享真实库夹具 1 项；未将未执行的嵌套旧测试计入结果。
- `/tmp/pbac-membership-batch-ui-current-20261003.log` **18/18**，真实 Ant Design 选择与一次批量提交通过；`/tmp/pbac-membership-retired-api-ui-20261003.log` **7/7**。初次宿主构建发现旧测试导入已退役 API，修正后 `/tmp/pbac-membership-batch-build-current-20261003.log` 生产构建与类型检查 **退出 0**。
- `/tmp/pbac-membership-batch-stack-20261003.log` 默认前后端启动验收 **退出 0**；363 于 **20:42:44.073** 经 SpringLiquibase 成功，应用 **20:42:51.862** 启动。迁移此后不可修改。运行 JAR SHA-256 `e38b28f3bf568a470e6573c07310fd5f7be966ec17d20c7975c8c774e7151cf7`。
- `/tmp/pbac-membership-batch-drift-20261003.log` 真实安全链门禁 **退出 0**：**388 MVC / 252 PBAC HTTP / 113 旧过滤器 / 89 PreAuthorize**，计数重叠，cutoverReady=false；快照 `/tmp/pbac-membership-batch-http-inventory-20261003.json`。
- standard_cluster 两节点各 **358/358、退出 0**，成员批量双向远端撤权拒绝及临时资源清理通过。冻结 payload SHA-256 `53c2590f6f873870bbe816ab147be288049008ca1841723e78884d330e7f5457`，日志 `/tmp/pbac-membership-batch-cluster-20261003.log`。

规则生成/校验、DDD 与文档契约通过。证据为 sb4 既有基线加未提交工作区，不是最终提交 SHA 全绿或业务主集群切换。

## 115. 编号规则存量动作映射补齐（2026-10-03）

补充七条编号规则原名动作 read/create/update/preview/publish/delete/retire；读取按不可变迁移 235 原本覆盖的审计路径显式拆为 read 与 audit:read。与 230/231/341 载体和第 96 批最终 PEP 对应，目标集合固定，不隐含未来动作，也不将平台来源改成租户来源。

`/tmp/pbac-numbering-rule-mapping-test-20261003.log` **11/11** 通过，实际规则集测试覆盖读取有限拆分、发布/创建不派生其他能力。沿用此前批准的快照与固定目录，输出受限草稿 `/private/tmp/tiny-pbac-numbering-rule-mapping-20261003-1xvumvw2`，目录 0700、文件 0600。累计 **33 条规则 / 54 个权限记录 / 63 条关系，88 个权限记录尚无对应**。

目录 SHA-256 `3bb93a9f63e74eef9b48dbc6cb56cca61669293a4b87cee256dbc94220ec0e67`，映射 SHA-256 `d9754d05815c9f52060c26848333770d389c3cbc334c36579fa521f46a5ab584`。未写入任何授权；条件、来源有效期、排队执行、身份状态及不扩权核对仍须完成，cutoverReady=false。

## 116. 调度运行排空控制最终 PBAC（2026-10-03）

运行控制按 read/pause/resume 独立动作及精确平台/租户作用域执行。HTTP 使用 GET control 与 POST control/pause、control/resume，旧混合 POST control 退役。应用端口不接受调用方主体或租户，事务内先锁定当前域父链与根屏障，再锁定当前授权来源、读取控制事实并裁决；控制回执绑定稳定用户 ID、原修订号与完整请求摘要，账本和审计一起提交。历史用户名回执不可认领；重放重新检查当前授权。202 保持“受理”语义，PAUSING/PAUSED 和继承暂停事实保持真实。原始存储方法收为包内实现。

前端读取/暂停/恢复独立显隐，身份/作用域/权限版本漂移清除弹窗及在途结果。运行 ID 与控制修订号按规范字符串往返，拒绝不安全数字和越界值；旧 action 字段不再发送。

- `/tmp/pbac-run-control-full-20261003.log` 完整真实库 **366/366、退出 0**，21:14:57 完成。定向 `/tmp/pbac-run-control-shared-20261003.log` **9/9**，覆盖回执、策略 DENY、全局/租户隔离、自然到期、审计回滚、继承排空、载体及共享撤权；HTTP 契约 2 项另验。初次读取使用空文本属性被引擎拒绝，修复为固定摘要后重验通过。
- `/tmp/pbac-run-control-ui-identifiers-20261003.log` **33/33**；`/tmp/pbac-run-control-ui-build-final-20261003.log` 生产构建与类型检查退出 0；DDD、前端边界、规则生成/校验与文档契约通过。
- `/tmp/pbac-run-control-stack-20261003.log` 默认前后端启动退出 0。364 **21:16:03.451**、365 **21:16:03.490** 经 SpringLiquibase 成功，应用 **21:16:11.030** 启动，迁移此后不可修改。JAR SHA-256 `3939401a47003784e462c4319c4109f4913a9a6702a4e7efd1424a6216f931c0`。
- `/tmp/pbac-run-control-drift-20261003.log` 真实安全链退出 0，**389 MVC / 255 PBAC HTTP / 111 旧过滤器 / 87 PreAuthorize**，计数重叠，cutoverReady=false。后续兜底控制器注册修复另见 117，不并入本包计数。
- `/tmp/pbac-run-control-cluster-20261003.log` standard_cluster 两节点各 **366/366、退出 0**；控制读取、暂停重放和恢复的双向远端撤权拒绝及临时资源清理通过。冻结 payload SHA-256 `d107bf3e3e2ebe1f035a1ee834050c92c70adffb137866c72b7ba67a6569bd06`。

磁盘空间不足时，核对摘要及无活动 JVM 后删除本任务第 113 批旧临时 JAR 副本；保留其测试日志和摘要、授权快照及后续制品。调度定义、执行器控制、任务主体及排队授权仍待迁移，不以本切片代表整个调度模块或全部 14 卡完成。

## 117. 流程停用响应的注册边界（2026-10-03）

真实启用 Camunda 的盘点发现 ProcessDisabledFallbackController 同时存在：组件扫描期间的 ConditionalOnMissingBean 在引擎适配器注册前成立。改为只在 `camunda.bpm.enabled=false` 显式关闭时注册，与正常 ProcessController 的启用条件互补；缺省或启用状态不以兜底掩盖引擎装配问题。

`/tmp/pbac-workflow-fallback-condition-20261003.log` **3/3、退出 0**，覆盖启用/关闭/缺省注册和原有 503 响应。真实应用门禁新增互斥断言：`/tmp/pbac-workflow-fallback-enabled-drift-20261003.log` 和 `/tmp/pbac-workflow-fallback-disabled-drift-20261003.log` 均 **退出 0**。启用模式 **379 MVC / 255 PBAC HTTP / 101 旧过滤器 / 87 PreAuthorize**；关闭模式 **361 / 228 / 111 / 87**，保留 10 条停用响应映射。两份快照位于 `/tmp/pbac-workflow-fallback-enabled-http-inventory-20261003.json` 和 `/tmp/pbac-workflow-fallback-disabled-http-inventory-20261003.json`。

这 10 条映射的移除是启用模式下的配置纠错，不是新增业务 PEP 或“完成 10 个授权入口”。本改动发生在第 116 批冻结之后，不将其冒充为该集群包内容。两模式 cutoverReady=false。

## 118. 组织主数据查询最终边界（2026-10-03）

工作区基线仍为 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`，含既有未提交变更。组织 list/tree/read 改由 `OrganizationQueries` 最终端口执行，HTTP 仅验证认证与精确 TENANT 准入。列表/树与详情分别消费 `workforce:organization:list/read`；锁定当前发布、授权来源和租户对象，SQL 在结果限额前下推策略，逐可见对象复验后同步批量审计，提交前检查来源和近期认证到期。审计不可用、超时或预算溢出均不返回数据。

移除 `OrganizationUnitService` 的旧 DataScope list/tree/getById 实现及其旧树祖先回补测试；新树只组装可见行，不加载被拒绝祖先。创建人不作为 SELF 来源，不扩展 user_unit。旧组织写入、组织成员与任职仍待 Workforce/change plan 迁移；此次仅同步既有写载体 parentId 的字符串传输与 ORG/DEPT 枚举，未将其计为 PBAC 写入闭合。

前端树节点 ID 保持字符串，独立读取权限不派生旧成员关系权限；身份/租户/作用域/授权版本改变清除树、选择、表单和确认框并丢弃旧请求。表单销毁后不得继续发送尚未发出的异步写请求。依赖列表的作用域选择器与用户表单同步读取前提；用户表单缺少组织查询权限时不提交隐藏绑定，现有数字型旧组织关系编辑器仍限定安全整数，未冒充新 Workforce 契约。

- `/tmp/pbac-org-query-real-20261003.log` 定向 **5/5**；`/tmp/pbac-org-query-full-20261003.log` 完整真实库 **371/371、退出 0**，21:54:27 完成。覆盖 SQL DENY、隐藏祖先、独立动作、跨租户、外部事务、到期、审计失败、非法树及迁移无赋权。
- `/tmp/pbac-org-ui-test-final-20261003.log` **24/24**，包含实际 Ant Design 树组件；`/tmp/pbac-org-ui-build-final-20261003.log` 生产构建及类型检查通过，后续表单销毁检查另经 `/tmp/pbac-org-ui-types-final-20261003.log` 类型验证。未将组件测试写成浏览器 E2E。
- `/tmp/pbac-org-query-stack-20261003.log` 默认前后端启动退出 0；366 于 **21:55:51.680** 经 SpringLiquibase 成功，应用 **21:55:59.558** 启动，此后 366 不可修改。运行 JAR SHA-256 `c5f5cd4396ac4de30c4137e7f615652446f3fa264e75fffd26e03e682d121959`。
- `/tmp/pbac-org-query-drift-20261003.log` 启用 Camunda 的真实安全链通过，**379 MVC / 258 PBAC HTTP / 98 旧过滤器 / 84 PreAuthorize**，计数重叠；快照 `/tmp/pbac-org-query-http-inventory-20261003.json`，cutoverReady=false。
- `/tmp/pbac-org-query-cluster-20261003.log` standard_cluster 两节点各 **371/371、退出 0**；组织 list/tree/read 双向远端撤权拒绝和临时资源清理通过。冻结 payload SHA-256 `203310bd050f7f23637fbf97aa6a42ad40c15c54e1bd964dff9b3e00b9a47042`。
- DDD、UI 模块边界、规则生成/一致性与 32 份文档契约通过。因磁盘不足，核对哈希且确认无活动进程后清理本任务 114、116 批旧运行 JAR 副本，保留日志、摘要、受限快照及当前制品。

生产时钟容量小样本在本包冻结后新增，单列后续证据，不计入此 371 项集群结果；导出执行主体和逐批授权仍待迁移，不以组织查询通过推算其他领域或 14 卡全部完成。

## 119. 组织查询生产时钟与持久审计探针（2026-10-03）

本批只追加测试及组织表单销毁防护，未修改 366 迁移或组织服务授权预算。`organizationQueryProductionClockAndDurableAuditProbe` 通过实际配置工厂构造生产 `Clock.systemUTC()` 查询服务，分别读取 100/1000 行各 5 次，使用真实审计事务，断言 10 条审计落库且租户/操作者正确，最后撤权确认拒绝。此探针不覆盖并发、大租户、网络分区、风暴或完整 p95/p99/吞吐预算，不能标 PBAC-11 完成。

- `/tmp/pbac-org-real-clock-20261003.log` 定向通过；首轮 100 行 min/median/max=29/34/78 ms，1000 行=43/54/67 ms。
- `/tmp/pbac-org-production-clock-full-20261003.log` **372 项真实库 + 2 项父节点 ID 契约测试、退出 0**，22:09:31 完成；本轮同样 5 个样本，100 行=20/24/25 ms，1000 行=35/39/41 ms。小样本数值不外推到生产容量。
- `/tmp/pbac-org-ui-complete-20261003.log` **27/27**，增加实际 Ant Design 表单字符串父节点传输及销毁后不发请求反例；`/tmp/pbac-org-ui-complete-build-20261003.log` 生产构建和类型检查通过。
- `/tmp/pbac-org-clock-cluster-20261003.log` standard_cluster 两节点各 **372/372、退出 0**，包括生产时钟与实际审计探针；双向远端撤权及资源清理通过。冻结 payload SHA-256 `63e0b4a8e17de9040ceae5c98cdcd016760749a7b4da42899f455277896d0c4a`。集群输出只记录场景通过，以上毫秒数来自本机日志，不冒充节点分位数。

此包冻结后的导出查询代码另行验证，不并入 372 项结果；14 卡及主业务全范围切换仍未闭合。

## 120. 导出任务查询迁移与集群验收阻断（2026-10-07 核实）

导出任务 list/read 已拆分 TENANT 与 PLATFORM 独立动作和 HTTP 元数据，应用查询执行当前策略、作用域围栏、数据库过滤及同步审计。返回值仅包含状态投影，历史 requester 只作展示，不作为 SELF 授权事实；不返回存储路径、请求参数或工作节点信息。旧任务读取入口已移除，367 迁移不自动赋权。导出生成、异步恢复、行级/字段执行约束和下载重新鉴权仍属未完成范围。

2026-10-07 重新读取本地 Surefire XML，`PlatformApprovalPbacExecutionMySqlIT` 为 **378 tests / 0 failures / 0 errors / 0 skipped**。历史临时日志部分已不存在，不能将此次报告读取记作重新执行。前端及实际启动的既有结果仍需按原制品证据核对，不能冒充本日重跑。

本日执行 `python3 deploy/standard_cluster/verify-pbac-business.py`，在读取业务 deployment 前失败，未进入双节点测试、未创建验收资源。日志 `/tmp/pbac-export-query-cluster-20261007.log`。Apple container 服务及两个节点原先停止；恢复启动后，控制节点 etcd 报 **walpb: crc mismatch**，API 因此仍不可用。当前没有本批双节点通过证据。控制面恢复涉及近期 Kubernetes 配置丢失风险，专项恢复授权待确认，不删除或重建集群数据。

PBAC-09/11/12/13 与 14 卡整体仍未闭合，主业务部署未全范围切换。

本日补充重跑：`/tmp/pbac-local-stack-20261007.log` 本地前后端启动及登录快速链通过，应用于 12:17:40.827 启动；`/tmp/pbac-http-drift-20261007.log` 真实库及安全链漂移门禁退出 0，盘点 **381 MVC / 262 PBAC HTTP / 96 旧过滤器 / 84 PreAuthorize**，计数重叠，`cutoverReady=false`，快照 `/tmp/pbac-http-inventory-20261007.json`。离线转换工具测试 `/tmp/pbac-offline-conversion-tests-20261007.log` **20/20**，不构成转换执行或不扩权证明。

`/tmp/pbac-current-full-20261007.log` 本日真实库全量重跑 **378/378、0 failure/error/skipped、BUILD SUCCESS**，12:24:14 完成。未外推为集群验收。

控制节点内部受限目录 `/var/backups/pbac-etcd-20261007/original` 已保留原目录副本（约438MiB）；backend SHA-256 `3bcefc2dbb021742bc190daa25ddd478f4f252ac7e3d109ad6e976de4fa6caf6`。此为故障状态副本，不声称健康集群在线一致性快照。已有 etcdutl 3.7.0 工具读取 backend：revision=743836、556键。仅在独立 `candidate` 目录恢复并提高修订号及标记压缩后，再检查为 revision=1000743836、557键（恢复元数据变化）；实际 `/var/lib/etcd` 未替换，候选读取检查不等于运行控制面恢复通过。实际替换专项授权仍待确认。

此前受限授权快照的原临时路径在本日检查已不存在；历史采集记录仍保留，但不能继续声称该文件当前可用。集群恢复后须在已有专项导出授权范围内重新采集并限制文件权限，正式切换仍须停写窗口的原子快照和不扩权对账。

## 121. 转换证据持久保管与失败关闭（2026-10-07）

授权来源采集默认输出到 `deploy/standard_cluster/.local/pbac/`，已有目录规则排除Git；每次生成独立文件名。采集前验证目标父目录由当前用户持有且0700，拒绝目录符号链接和已存在/悬空文件链接。共享 `restricted_evidence.py` 使用目录描述符固定写入位置、0600排他创建并执行文件及目录同步；转换映射工具使用同一写入机制。发生写入失败不保留不完整文件，不修改已有目标或不安全父目录的权限。

`/tmp/pbac-offline-tests-20261007-current.log` **28/28**，包括不安全目录和悬空输出链接在访问集群前拒绝、拒绝覆盖和链接、完整JSON及权限验证。规则源93已同步，经正常生成/一致性校验通过；CLI帮助和Git忽略规则检查通过。尚未重新采集业务授权明细；集群控制面替换被自动审批拒绝，专项恢复授权待答复。此批只闭合证据保存机制，不代表PBAC-12转换执行或整体切换完成。

## 122. 移除角色同步的成员隐式创建与复活（2026-10-07）

`RoleAssignmentSyncService` 的角色绑定不再隐式创建成员资格，必须读取已经存在的活动成员。初始化遇到已有活动关系只返回，不重写修订号、默认标记或激活时间；暂停、退出、未知状态及不一致的退出时间均拒绝。状态使用 `TenantUserRepository` 的原生标量加锁查询，避免JPA复用旧托管实体；用户锚点与关系锁保持在同一事务内。新用户的明确初始化仍可创建首次关系，此处没有新增恢复路径或旧授权回退。

新增真实库反例：在可重复读事务中先持有ACTIVE托管实体，另一连接提交LEFT后，初始化和角色绑定均拒绝；数据库仍保留LEFT及修订号7。补暂停/未知/小写状态拒绝、缺少关系不创建和已有ACTIVE关系不重写默认标记/时间/修订号。角色约束测试的正向fixture现在明确先初始化成员，不再依赖角色绑定的隐式副作用。

- `/tmp/pbac-membership-bypass-real-20261007.log`：11项角色同步测试及1项真实MySQL/JPA反例通过。
- `/tmp/pbac-membership-bypass-full-20261007.log`：**379/379真实库场景、0 failure/error/skipped**，附11项角色同步测试，13:01:17 BUILD SUCCESS。
- `/tmp/pbac-membership-bypass-unit-final-20261007.log`：最终服务测试 **11/11**；去掉无效对象断言后补验证真实查询调用，生产代码未再修改。
- `/tmp/pbac-membership-bypass-stack-20261007.log`：本地前后端实际启动和登录快速链退出0；应用13:03:31.493启动。打包JAR SHA-256 `221a3f25303e8a9ceecedcb6ec2895900511f601953c0a9571c963e4b85a7839`；角色同步及成员repository的打包class与当前编译输出逐字节一致。
- DDD边界、规则生成/一致性校验通过。本批没有新增生产DDL或修改已应用迁移。

本批关闭成员自动复活旁路，不代表旧角色派生、全局用户写入口、初始管理员完整授权协议或Workforce迁移已完成。standard_cluster本批尚未验收：控制面实际数据替换被自动审批拒绝，理由为用户的继续指示未专项授权可能丢失配置/中断服务的恢复操作；原件及候选保持不变，专项授权待答复。14卡及全范围业务切换仍未闭合。

## 123. 专项授权后恢复集群与重新采集持久证据（2026-10-07）

用户回复“可以”，批准此前明确列出的控制面恢复操作及配置丢失/服务中断风险。停止kubelet与控制组件后，原活动目录保留为`/var/backups/pbac-etcd-20261007/live-before-replacement`，将已独立校验的candidate复制到活动目录并重新启动。原始故障副本和原活动目录均保留；未删除MySQL数据或重建业务数据库。此条更新120–122批“授权待答复”的后续状态，不改写此前拒绝记录。

`/tmp/pbac-cluster-recovered-baseline-20261007.log`：`sh deploy/standard_cluster/verify.sh`退出0。两节点Ready、两应用副本各1/1、MySQL及示例SSH副本1/1；VXLAN、网关后端策略、指标与可信TLS登录基线通过。工作节点地址为192.168.64.3；恢复期间CNI的Unauthorized和旧Pod Unknown随后自行恢复，不降低认证或网络策略。

依据已有受限导出专项授权，采集并再次只读复采比较，摘要`ab232d815b67e05bac0b1af829b19fe9357a0f1106574778c81b0713e647d20a`一致，`sourceUnchanged=true`。首份文件为`deploy/standard_cluster/.local/pbac/authority-20261007T052828Z-81aa5b16fe35420f9db04b24a1c5ca19.json`，目录0700、文件0600、不入Git；新文件取代已经丢失的历史临时文件作为当前规划证据。187权限、9角色、205角色权限关系、2分配、7数据范围关系、2成员关系，继承及user_unit为0。在线一致性采集未冻结写入，不能作为正式切换窗口快照。

以当前启用工作流的183动作目录和33条已核对精确规则，重新生成同目录受限catalog/mapping/mapping-gaps证据：54权限记录、63关系有有限映射，88被引用权限仍无映射，`cutoverReady=false`。未写入任何转换授权。双节点379项业务验收另行记录，不能由恢复基线或快照一致性代替。

## 124. 租户生命周期与角色目录的精确动作对应（2026-10-07）

逐条读取历史HEAD `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`的TenantManagementAccessGuard、TenantController、RoleManagementAccessGuard及RoleController，核对原动作与当前最终入口。新增四条`system:tenant:freeze/unfreeze/decommission/delete`到同名`platform:tenant:*`生命周期命令的单动作对应；`system:role:list`仅对应`access:role:read`，不包含成员/权限绑定、约束目录或变更操作。

`/tmp/pbac-lifecycle-mapping-tests-20261007.log`离线工具**31/31**，包含生命周期命令在目录扩展后仍保持单动作、PLATFORM归属和原关系身份的反例。当前38条精确规则针对123批快照生成新的0600映射及缺口文件：59权限记录、68关系已对应、83被引用权限仍缺映射，`cutoverReady=false`。未修改运行授权、未把命令对应当作对象/数据条件等价证明；旧用户全局启停/删除不能直接映射成新的租户成员命令。

本批新增`draft_action_mapping.py`可执行入口：同一0600文件原子保存摘要绑定的映射和评估，防止独立文件混用。对123批真实受限快照实际执行，输出59/68/83，返回1并保留缺口证据；拒绝覆盖、CLI不输出关系ID的反例通过。退出1在此是预期的转换阻断，不能报作切换通过。命令已纳入standard_cluster手册。

## 125. 恢复后的379项双节点验收与离线身份校验（2026-10-07）

`/tmp/pbac-current-cluster-20261007.log`：`python3 deploy/standard_cluster/verify-pbac-business.py`退出0，tiny-aio及tiny-worker-01分别**379/379**。冻结payload SHA-256 `34d8b73a28ccf40eee549cb6becad6b2c8a850213434bd775e7ee0fd472f87eb`，包含120批导出任务查询和122批成员旁路反例。每个方向48项共享库远端撤权检查均通过（共96个通过标记），包括平台/租户导出查询、组织查询、成员生命周期及批量命令。自有临时Pod、Secret、数据库用户和数据库清理通过。

这是独立应用/最终PEP真实库场景在集群两节点执行，以及保留认证JVM观察另一节点已提交撤权的证据；未更新主业务deployment，不代表全入口切换、负载容量或生产故障矩阵验收。源代码和离线工具后续修改不并入这一冻结包。

`authority_snapshot.py`现在对在线解析和离线compare使用同一关系结构/身份校验：必须是完整表集合及行数组，主键为正的有符号64位整数，拒绝bool、字符串、越界ID、重复ID及错误行形状；schemaVersion必须为整数1。即使重新计算关系摘要，也不能绕过该校验。`/tmp/pbac-snapshot-validation-tests-20261007.log`离线工具**33/33**，当前真实受限快照在新校验下通过。保留源状态和业务异常供后续语义门禁判断，不把结构合法等同于策略等价。

本条关闭120/122批缺失的当前双节点验证证据及集群恢复阻断。83权限映射缺口、数据条件转换、其余旧业务入口及14卡整体仍未闭合；未声明PBAC-13或全量迁移完成。

## 第一百二十六批：调度审计独立列表/详情与菜单闭包（2026-10-07）

基线 HEAD `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`，含既有未提交改动，不是该 SHA 的干净交付。租户 `/sys/scheduling/audits` 与平台 `/platform/scheduling/audits` 分别提供 list/read 动作和最终应用 PEP；平台只查原生记录。当前来源、策略和近期 TOTP 事实受事务围栏保护；SQL 在 count/分页前过滤，列表不带 detail，详情独立授权且限制 65536 字节。历史 performedBy/objectId 不充当当前主体或 SELF。字符串 ID 保留大整数精度，前端身份、作用域和授权版本变化清空旧状态并丢弃迟到响应。

删除旧 `/scheduling/audit/list`、Service 裸查询、canViewAudit 和前端旧审计权限常量；368 登记新载体且不增加角色绑定，369 转换菜单要求，保持分组、否定和同作用域关系，并递增 MENU_CONFIG。不是给旧 scheduling:* 自动展开新权限。源码和规则、目标契约同步；其他调度配置、派发及执行授权继续单独迁移。

- 定向回归 438 项通过，其中原 PBAC 应用夹具 386 项，日志 `/tmp/pbac-scheduling-audit-full-20261007.log`；补齐菜单后最终应用夹具 387/387，失败/错误/跳过均为 0，日志 `/tmp/pbac-scheduling-audit-final-20261007.log`。覆盖策略过滤先于分页/count、列表/详情独立来源、跨域拒绝、提交前到期、审计失败、旧快照、超大详情、字符串大整数和旧入口退役；菜单迁移验证分组/否定/作用域、授权关系不增及重跑不重复 bump。S03/S05/S07/S10/S11/S15 的本切片证据，不代表全部业务场景通过。
- 前端 35/35，日志 `/tmp/pbac-scheduling-audit-ui-20261007.log`；最终生产构建与 vue-tsc 通过，日志 `/tmp/pbac-scheduling-audit-ui-build-final-20261007.log`。组件/API 测试不冒充真实浏览器长会话验收。
- 最终完整 dev-stack exit 0，日志 `/tmp/pbac-scheduling-audit-final-stack-20261007.log`；SpringLiquibase 实际执行368、369，最终 boot JAR SHA256 `7bf753570be8fff049fb1330e059ef4ae3ffc069f97de11c4a8730440b76d9a3`。认证 Tier1 与前端健康通过，Tier2 未开启。制品内13个调度审计class与当前编译输出及两份迁移文件逐字节一致；最终真实过滤链/载体门禁 exit 0（`/tmp/pbac-scheduling-audit-final-drift-20261007.log`），384个MVC入口/266个PBAC HTTP绑定/95个旧载体过滤器入口/83个PreAuthorize，计数重叠。
- 集群最终两节点各387项通过，共享库双向各50项撤权标记通过（共100项，包含平台/租户调度审计），脚本exit 0且临时Pod/Secret/账号/数据库清理通过；载荷 SHA256 `d3e25d3fdd480f96d8b58ce7705816f92ec2a38edcb3ef7a42fbaae46fd5efb9`，日志 `/tmp/pbac-scheduling-audit-final-cluster-20261007.log`。前一386项中间产物验收已主动中断，不能算双节点通过；中断后独立核实探针Pod/Secret及临时数据库/账号均为零。后续探针期限按冻结场景数有界计算，业务授权新鲜度期限未变。`sh deploy/standard_cluster/verify.sh` exit 0（`/tmp/pbac-scheduling-audit-cluster-baseline-20261007.log`），主业务部署未替换。
- 以真实 Registry 的187动作重算受限映射，38规则仍覆盖59权限记录/68关系，83权限缺映射；结果保存于受限目录 `action-mapping-audit-20261007.json`（0600），未写集群授权，不是不扩权证明。

规则生成一致性、DDD边界、32份文档契约和`git diff --check`通过。

剩余范围不变：其余旧业务入口、来源谓词/数据条件转换、正式切换、全容量与完整故障及真实浏览器验收尚需完成。本批不宣布14卡闭环或全业务部署切换。

## 第一百二十七批：存量动作按所属作用域显式映射（2026-10-07）

离线规则支持声明 sourceScope=PLATFORM/TENANT；同一旧权限码可在不同所属作用域映射到不同目标动作。未限定作用域的规则与限定规则不得重叠，重复/未知作用域拒绝。输出仍逐持久化权限 ID 和角色关系绑定原快照/环境/目录摘要，不自动扩大动作或迁移作用域，不提供运行时旧码兼容。

依据基线 HEAD 中 SchedulingService.listAudits 的 tenantPredicate（平台NULL仅查平台原生记录）与新最终入口，新增两条 `scheduling:audit:view` 精确映射，分别对应平台/租户的 list/read。35项离线测试通过，日志 `/tmp/pbac-scoped-mapping-tests-20261007.log`；新增反例验证同码跨作用域分离、缺失一侧规则不回退、规则重叠双向拒绝。

真实已授权快照与187动作目录重算：40条规则覆盖60个权限记录/69条关系，82个权限仍缺映射；`draft_action_mapping.py` 按缺口约定 exit 1，cutoverReady=false。受限结果 `deploy/standard_cluster/.local/pbac/action-mapping-audit-scoped-20261007.json`，未修改集群授权。不是数据条件转换、无扩权证明或正式切换，不能关闭PBAC-12。

## 第一百二十八批：审计、菜单及平台运维动作映射收敛（2026-10-07）

逐项读取基线 HEAD 的 AuthorizationAudit/AuthenticationAudit Controller 与 Guard、MenuManagementAccessGuard、IdempotentMetrics/Console Controller 与 Guard、PlatformDictController 与 DictPlatformAccessGuard，并对照当前 OperationRegistry、Metadata 及324/325/332/334/336/342迁移。新增13条明确规则：审计read/export分别按平台/租户分域；菜单list、delete、batch-delete对应原功能（原delete守卫明确同时接受两种删除码）；平台字典与幂等治理仅匹配PLATFORM所属权限，目标为经审查的有限动作集合。没有按通配或名称相似自动扩展未来动作。

36项离线测试通过（`/tmp/pbac-reviewed-domain-mapping-20261007.log`），新增反例验证查看不派生导出/清理、平台运维权限在租户下仍缺映射、未来新增能力不进入转换目标。真实受限快照与187动作目录重算：53规则覆盖73权限记录/86关系，69权限缺映射。`draft_action_mapping.py` 按缺口约定exit 1，cutoverReady=false；受限结果 `deploy/standard_cluster/.local/pbac/action-mapping-reviewed-domains-20261007.json`（0600）。

尚未转换授权、角色条件和委托任务，未执行数据写入，不能将有限动作对应当作不扩权证明。组织写入、用户/成员语义改变、平台工作流及剩余调度动作等缺口保持显式阻断，不能通过删除关系或复制平台/租户授权消除。

## 第一百二十九批：平台调度外层审计入口与动态卸载（2026-10-07）

发现第126批内部审计组件之外，`PlatformSchedulingModule` 仍先按旧调度配置权限阻断整个页面，且无条件提供审计标签。现按当前精确 `platform:scheduling:audit:list` 投影独立提供审计标签；旧通配、租户审计动作及仅详情动作不替代平台列表动作。当前路由对应标签失权时卸载组件，不回退挂载其他配置页面；切换离开PLATFORM同样卸载。其他尚未迁移的配置标签保留其现有边界，不将本批描述为全部调度迁移完成。

- 外层组件、审计组件与API契约定向27项通过：`/tmp/pbac-platform-audit-entry-tests-20261007.log`。包含单独审计来源、旧码拒绝、撤权及作用域切换。
- 生产构建及vue-tsc通过：`/tmp/pbac-platform-audit-entry-build-20261007.log`。完整本地dev-stack通过：`/tmp/pbac-next-stack-20261007b.log`。
- Playwright CLI实际浏览器验证通过：有效菜单投影和单独平台审计权限经启动门禁打开 `/platform/scheduling/audit`，不显示配置标签；更新当前身份版本并发出focus事件后，在同一路由卸载审计内容并显示缺权限状态。脚本及截图保存于本机 `output/playwright/pbac-audit-entry.cjs`、`pbac-audit-revoke.cjs`、`pbac-audit-revoked.png`。身份、菜单、审计API使用模拟响应，不能替代真实服务授权、集群撤权传播或长会话容量验收。初次空菜单夹具被启动门禁正确阻断，补入有效菜单后验证通过。
- 本批仅修改前端外层接入及测试，无数据库、后端或集群授权写入；第126批后端/standard_cluster证据不冒充本批前端部署证据。主业务部署未切换，14卡未全部闭合。

## 第一百三十批：调度测试初始化及迁移门禁跟进PBAC（2026-10-07）

修正E2E初始化两处仍创建 `scheduling:audit:view` 的权限列表，改为租户审计list/read两个明确动作；平台域不复用这两个租户动作。仅测试初始化逻辑变化，未对现有角色执行新授权。迁移冒烟不再把368重新定义的 `scheduling:audit:list` 当作禁止残留历史码，权限及审计菜单期望更新为新动作；保留旧授权关系作为一次性转换输入，未直接删除。E2E说明同步。

继续核对发现菜单验收仍用已改名的schedulingChain/ChainHistory；改用实际规范名schedulingDag/DagHistory并要求唯一。初始化曾对菜单执行缺乏对应唯一约束的 `ON DUPLICATE KEY UPDATE`，无法保证重复执行不插入。现按同租户规范名读取后创建或更新，根菜单或历史菜单多行时在修改菜单前明确拒绝，不用LIMIT 1隐藏歧义。

验证：两脚本bash语法、git diff检查通过。直接抽取当前Java初始化方法编译，在真实MySQL连接局部临时表执行首次创建、重复幂等、另一租户隔离及重复拒绝，全部通过；日志 `/tmp/pbac-menu-seed-check-20261007.log`，业务表未写入。完整E2E初始化未执行，不能视作整套E2E通过。

真实库只读迁移冒烟已通过新审计权限检查，但最终exit 1，准确报告本机tiny_web默认租户有228条schedulingDagHistory菜单：`/tmp/pbac-audit-migration-smoke-final-20261007.log`。没有自动删重或覆盖requirements；此为存量数据治理缺口，不是可忽略的通过结果，也不外推为standard_cluster同样存在重复。未变更changeset、未部署或转换集群授权。整体14卡仍未闭合。

## 第一百三十一批：重复历史菜单隔离迁移与真实启动（2026-10-07）

基线HEAD仍为 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`，工作区含既有未提交改动。本机228条同名历史菜单经只读核对，其中227条没有requirements，1条有明确同租户查看要求，均无子菜单。追加370号迁移仅停用同域/同父级/同组件/同权限、已存在唯一明确授权载体旁边的无requirements副本；带子菜单或按钮引用不处理，复杂授权及歧义保留供治理。不删除记录、不合并requirements、不改变角色授权；递增MENU_CONFIG。不得修改已执行370的checksum。

初始化及冒烟按启用菜单判断唯一，停用副本不会被重新挑选或复活；已停用任务类型菜单不再作为启用入口强制要求。完整冒烟的其他约束保留，不以删减重复断言通过门禁。

- 完整PBAC应用真实MySQL夹具388/388，失败/错误/跳过均0，`/tmp/pbac-history-quarantine-full-20261007.log`。新增SpringLiquibase反例覆盖带否定要求、子菜单、按钮引用、不同租户/父级的记录保留、行数/授权不变、重复执行；首次定向测试因夹具已有requirements被错误固定计数而失败，已改为比较迁移前后总数后完成全量回归。
- 本地完整dev-stack exit0，`/tmp/pbac-quarantine-stack-20261007.log`。实际SpringLiquibase于16:30:55成功执行370，boot日志 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.b3xLOO`；JAR SHA256 `361e16716117d85a9d9aadeef553c11f2179c4117510399f36896efc09824779`。
- 迁移后真实只读调度冒烟exit0，`/tmp/pbac-quarantine-smoke-20261007.log`，关闭第130批本机重复菜单阻断。最终初始化方法抽取编译后，在连接局部MySQL临时表验证首次创建、重复幂等、租户隔离及启用副本重复拒绝通过，`/tmp/pbac-menu-seed-final-20261007.log`；未执行整套E2E身份初始化。
- standard_cluster 基础验证exit0，`/tmp/pbac-quarantine-cluster-baseline-20261007.log`。只读聚合核对其主库仍有2组启用历史菜单重复，不能将本机治理结果写成主集群已迁移。双节点隔离夹具验收exit0，两节点各388项及共享库双向撤权检查通过，自有Pod/Secret/账号/数据库均已清理。载荷SHA256 `f2403f38a279542d631d994d8fa7276512e51ee0ca52e2f1de17d63221f40fef`，日志 `/tmp/pbac-quarantine-cluster-20261007.log`。主业务部署未替换。

此批解决验证链数据治理，不代表其余调度业务PEP、数据条件转换、正式切换或全部14卡完成。


## 第一百三十二批：集群监控页面陈旧数据清理（2026-10-07）

集群监控组件将请求绑定稳定用户ID、作用域、活动租户、授权版本及当前权限投影；上下文变化同步清空数据并递增请求代次。离开平台域不再发起监控刷新，旧请求成功/失败/finally均不能覆盖新上下文；刷新失败不保留此前基础设施信息。销毁时使在途响应失效。该页面后端仍是旧集群监控入口，本批不宣称其已迁移为PBAC最终PEP。

18项定向前端测试通过，`/tmp/pbac-cluster-ui-context-20261007.log`，包括失败清空、跨域迟到响应、授权版本竞态及平台外层页回归；生产构建与vue-tsc通过，`/tmp/pbac-cluster-ui-build-20261007.log`。Playwright CLI真实浏览器以模拟身份/菜单/监控响应验证：首次显示采样后，422失败响应使旧采样清空，仍停留原页面且显示加载失败。脚本 `output/playwright/pbac-monitor-entry.cjs`、截图 `output/playwright/pbac-monitor-failed-refresh.png`。最初503夹具触发全局异常页，组件内提示断言未完成；改用422后断言通过，不把503导航冒充组件分支验证。专用浏览器及Vite已关闭。

此为PBAC-10动态前端失效的局部补强，不是后端监控动作替换、真实长会话全矩阵、主集群部署或整体迁移完成证据。

## 第一百三十三批：平台调度监控最终PEP与旧接口退役（2026-10-07）

基线HEAD仍为 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`，包含既有未提交工作区。监控迁至 `/platform/scheduling/cluster` 与独立 `platform:scheduling:cluster:read`；HTTP metadata和实际AuthorizationManager只处理精确PLATFORM准入，最终查询在自有RR事务内固定当前发布与角色来源，使用稳定主体/近期TOTP事实并检查返回及提交期限，同步决策审计覆盖实际采样。对象是整体基础设施选择；平台业务告警/积压保持NULL原生范围，不伪称节点行级过滤。

删除旧Controller方法、旧Guard方法/常量、前端旧API函数及权限常量；内部基础设施采样不再提供public裸查询。前端使用精确新动作，API和组件均绑定当前身份/作用域/授权版本，拒绝旧通配、租户上下文及迟到响应。371登记平台载体、退役旧载体，平台菜单要求转换保持分组与否定，递增菜单版本；不增加角色绑定。旧租户粗粒度Quartz状态不再作为租户能力保留，不将租户权限提升为平台基础设施许可。E2E初始化和只读反例同步，整套真实E2E未运行。

- 首轮定向查询与旧Controller/Guard回归通过，`/tmp/pbac-cluster-query-targeted-20261007.log`；中间完整394项通过，随后补实际采样器和菜单迁移反例，最终完整 **395/395**，失败/错误/跳过0，`/tmp/pbac-cluster-query-final-20261007.log`。覆盖当前来源撤销、策略DENY、采样前拒绝、租户/外层事务拒绝、审计失败、采样期间到期、旧HTTP退役、平台原生告警、无隐式授权及requirements保留。S03/S05/S10/S11/S15本入口证据，不代表所有业务场景通过。
- 前端25项通过，`/tmp/pbac-cluster-query-ui-complete-20261007.log`；生产构建和vue-tsc通过，`/tmp/pbac-cluster-query-ui-build-20261007.log`。最终Playwright真实浏览器使用模拟身份/菜单/采样响应验证新动作页面入口、失败刷新清空，以及刷新为仅旧通配后在原路由卸载监控页；脚本 `output/playwright/pbac-monitor-final-entry.cjs`，截图 `pbac-monitor-final-failed-refresh.png`、`pbac-monitor-final-revoked.png`。不是后端真实授权或容量证据；专用浏览器/Vite已清理。
- 完整dev-stack exit0，`/tmp/pbac-cluster-query-stack-20261007.log`；371于17:08:10通过真实SpringLiquibase执行，日志 `/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.WRc67j`。JAR SHA256 `e5fef32cb87a8ee90c1ea2a312afcae3b54863d4947fbbb22711a2673c4b25af`，制品内370/371与源码逐字节一致。真实库只读核对新平台载体1、旧接口载体0、新动作角色绑定0。
- 实际SecurityFilterChain/Controller载体门禁exit0，`/tmp/pbac-cluster-query-drift-20261007.log`：384 MVC /267 PBAC HTTP绑定/94旧过滤器/82 PreAuthorize，计数重叠；注册动作188。DDD、规则生成一致性、32份文档和diff检查通过。
- standard_cluster最终隔离验收exit0，两节点各395项通过，包含新监控在内的共享库双向撤权检查通过，临时Pod/Secret/账号/数据库清理完成。载荷SHA256 `c3c77bd1dafe3458ac8bb1c97a63853a2a7a94fb241e4a06c30fb04657f0b7a5`，日志 `/tmp/pbac-cluster-query-cluster-20261007.log`；主业务部署未切换。
- 离线映射54条明确规则，新增监控只接受PLATFORM所属源；36项离线测试通过。当前真实受限快照的该旧权限没有可映射的平台来源，因此188动作目录下仍为73权限记录/86关系已映射、69缺映射，exit1且cutoverReady=false；结果 `deploy/standard_cluster/.local/pbac/action-mapping-cluster-20261007.json`（0600，父目录0700）。没有为减少缺口而改写来源域或创建角色授权。

其余调度配置/派发、组织写入、异步导出委托与产物、来源/数据条件转换及正式切换继续待实施；本批不宣布14卡闭环。

## 第一百三十四批：来源数据条件受限转换证据（2026-10-07）

沿用第133批工作区基线，不修改运行时、DDL或集群授权。动作映射包新增 `sourceConditions`：逐条保留角色/模块/READ或WRITE/范围类型及自定义目标，与原始授权边逐角色关联。候选条件不按权限码前缀匹配、不跨角色合并；缺规则保留逐执行点核对旧SELF语义的缺口，ALL/READ不生成WRITE或无条件ALLOW。非CUSTOM历史目标也保留，悬空/跨租户/重复元组/未知范围及非法ID拒绝。

`python3 -m unittest discover -s scripts/platform/pbac -p 'test_*.py'`：44项通过，日志 `/tmp/pbac-source-condition-tests-20261007.log`。包含同权限不同角色范围隔离、READ不推导WRITE、模块不猜测、CUSTOM及历史目标保留、悬空/错域/重复/摘要漂移拒绝，空表不算转换完成；现有受限CLI和映射用例同步通过。

使用已授权受限快照和188动作目录执行 `draft_action_mapping.py`，仍为73权限记录/86关系映射、69权限缺口，完整保留7条数据条件；输出 `deploy/standard_cluster/.local/pbac/action-mapping-source-conditions-20261007.json`。exit1表示缺口仍在；`dataConditionConversionComplete=false`、`cutoverReady=false`。此为PBAC-12转换输入和完整性门禁，不能替代运行时条件存储/读取/治理、可信对象属性、转换等价证明与停写切换。

## 第一百三十五批：策略发布与角色审批上下文失效闭环（2026-10-07）

沿用第133批HEAD及既有未提交工作区，仅修改前端控制面和本地深链代理，不修改数据库或主集群。策略发布页同步监听当前身份、完整作用域、授权版本及有效权限投影；变化立即清空草稿、审阅、旧动作和忙碌状态。旧提交/审批的迟到结果、错误及finally不得改变新上下文的状态。平台角色审批同样监听权限投影，保留字符串身份变化，不再以Number转换后的用户ID作为失效依据；旧行的审批/取消事件须再次匹配当前队列投影。两页拒绝含租户或scopeId的混合PLATFORM上下文。

真实浏览器首次打开 `/platform/policies` 发现Vite深链矩阵遗漏而转发后端失败；已补精确页面路径，proposals查询及approve子路径继续代理后端。浏览器随后因Ant按钮插入空格而定位超时，按实际快照修正后重跑通过，未将失败尝试算作成功。

- 最终4份定向测试 **86项通过**：策略发布组件/API、平台角色审批和开发代理矩阵，日志 `/tmp/pbac-publication-approval-final-tests-20261007.log`。新增反例覆盖同版本权限投影变化、同tick旧确认、混合平台域、旧请求完成不能解锁新提交。
- 最终生产构建及vue-tsc exit0，日志 `/tmp/pbac-publication-approval-final-build-20261007.log`。
- Playwright CLI实际页面以模拟身份/菜单/策略响应验证直接深链、已审阅文档与草稿，以及保持permissionsVersion不变的权限撤销：旧正文、草稿与批准按钮清空。脚本 `output/playwright/pbac-policy-context.cjs`，截图 `output/playwright/pbac-policy-context-revoked.png`。专用浏览器与Vite已关闭。此为浏览器消费侧证据，不替代后端真实会话、多节点撤权或主集群切换。

本批补PBAC-10动态感知缺口；PBAC-12的69项权限映射缺口、来源条件转换和PBAC-13正式切换状态不变，未宣称14卡全部完成。

## 第一百三十六批：逐来源继承追溯与转换完整性门禁（2026-10-07）

沿用第133批HEAD及既有未提交工作区。本批为PBAC-12离线转换输入门禁，不修改运行时或集群授权。受限映射包新增 `sourceLineage`，每条分配保留原主体、作用域、状态及起止时间，分别记录每条继承路径、有效角色原状态、角色权限关系和该有效角色的数据条件候选。不得把子角色ALL与父角色权限拼接，也不得合并同一主体两条分配的有效期。菱形继承保留各路径及相同原始关系ID，只作证据而不生成重复授权。

所有继承子图（包括未分配或停用角色）检查悬空、跨域、环和32层深度；展开预算10000路径，超限拒绝而不截断。未知主体/ORG等来源完整保留为未解析缺口，不伪装直接USER/TENANT来源；身份、成员资格、冻结时点和时区等仍须独立验证。

- `python3 -m unittest discover -s scripts/platform/pbac -p 'test_*.py'`：**53项通过**，日志 `/tmp/pbac-source-lineage-tests-20261007.log`；新增分配状态/有效期隔离、父子条件归属、菱形路径、无用子图环、跨域/悬空引用、未知来源保留、平台原生范围及复杂度超限反例。
- 已授权快照重算输出 `deploy/standard_cluster/.local/pbac/action-mapping-source-lineage-20261007.json`，父目录0700、文件0600。2条分配可追溯、0条来源类型待解析，7条数据条件仍保留；动作映射仍73权限记录/86关系、69权限缺口。exit1表示门禁仍未通过，`sourceResolutionComplete=false`、`dataConditionConversionComplete=false`、`cutoverReady=false`。0条未知来源不等同于当前身份与条件语义已验证。

未修改数据库或执行停写切换；本批不能替代真实运行来源条件、异步委托、全入口替换及14卡整体闭环。

## 第一百三十七批：转换来源与租户成员资格关联（2026-10-07）

本批继续PBAC-12受限转换证据，不修改运行时或主集群。每条直接租户分配通过精确 `(tenant_id,user_id)` 关联快照中的成员记录，完整保留成员状态、加入/退出时间；不按ACTIVE筛选后丢弃暂停/退出历史，不复用同一用户其他租户的成员资格。缺失成员记为 `membershipGaps`，重复关系拒绝；未被当前直接来源引用的成员仍保留，平台原生来源明确为NOT_APPLICABLE，不借租户成员关系。

- 离线测试 **57项通过**，`/tmp/pbac-source-membership-tests-20261007.log`。新增同用户不同租户/同租户不同用户隔离、暂停状态和时间保留、缺关系不补建、重复关系不择优、非法主体/归属ID拒绝。
- 重新生成受限包 `deploy/standard_cluster/.local/pbac/action-mapping-source-membership-20261007.json`（0600，父目录0700）。已授权快照2条分配均找到精确成员，membershipGapCount=0；7条数据条件及69项权限映射缺口不变。CLI exit1，所有完成/切换标记仍false。该结果仅证明快照内关系可关联，不证明成员当前有效、用户安全状态、时区及停写时点已验证。

旧菜单create/edit捆绑访问要求、组织读取还包含成员查询等来源语义仍需完整对应，未为降低69项缺口而只映射部分能力或扩大要求变更权限。未运行本批数据库迁移或集群部署；14卡状态不变。

## 第一百三十八批：平台/租户执行器目录最终PEP（2026-10-07）

基线HEAD仍为 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b`，包含既有未提交工作区。新增精确平台/租户执行器目录动作与 `/platform/scheduling/executors`、`/sys/scheduling/executors`，HTTP元数据及实际AuthorizationManager匹配精确原生作用域。最终查询在自有RR事务中固定当前发布与角色来源，注册表先按租户过滤，再按描述符的标识、模式、结果模式和查询/取消能力执行逐对象策略；拒绝对象不返回，未知事实/非法schema/重复ID/超过128条预算失败关闭。同步记录对象决策，返回及提交检查当前来源/TOTP期限。空目录不生成虚假的对象ALLOW审计；来源条件持久化仍未解决，不把当前Constant(true)来源适配宣称为完整ABAC转换。

旧 `/scheduling/executors` 及服务裸目录入口退役；372删除旧载体并登记独立新权限/载体/requirements，不隐式增加角色绑定。E2E账号初始化显式列出对应域的新目录权限；未运行整套真实E2E。任务类型页及实际统一任务页同步清空身份/作用域/授权版本/权限投影变化前的目录与表单，拒绝旧响应；统一任务页不再按标识前缀猜测执行器能力。目录可见不等于任务配置或派发允许，后者仍需独立迁移。

- 新增6项真实MySQL定向测试通过，随后完整 **401/401**，失败/错误/跳过0，`/tmp/pbac-executor-targeted-20261007.log`、`/tmp/pbac-executor-full-20261007.log`。覆盖逐对象DENY过滤、来源撤销、成员暂停、错域/外层事务、审计失败、授权到期、非法目录、HTTP no-store/旧路径404、迁移无隐式赋权及重复执行。S03/S05/S10/S11/S15仅此入口证据。
- 前端最终4份测试 **54项通过**，`/tmp/pbac-executor-ui-complete-20261007.log`；生产构建与vue-tsc通过，`/tmp/pbac-executor-ui-complete-build-20261007.log`。包含API错域/迟到拒绝和两个目录消费者的同步失效及旧响应竞争。
- 真实dev-stack exit0，372于21:27:35由SpringLiquibase成功执行，应用启动成功，`/tmp/pbac-executor-stack-20261007.log`、`/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.vCbB46`。JAR SHA256 `f88d4511e7ba92798dd382cd9c29e06b4f6811ee461ed41ee0cefd030d4196d0`。实际SecurityFilterChain/Controller门禁通过，`/tmp/pbac-executor-drift-20261007.log`：385 MVC、269 PBAC HTTP绑定、93旧载体过滤器、81 PreAuthorize，计数重叠；动作目录190。
- standard_cluster隔离验收exit0，两节点各401项、共享库双向执行器来源撤销及既有撤权矩阵通过，临时Pod/Secret/账号/数据库清理完成。载荷SHA256 `a5968263708730e8df73f9f15049ed57841218a2c27ce8318bb08274140c9bcf`，日志 `/tmp/pbac-executor-cluster-20261007.log`。首次打包门禁误判依赖JAR里的SecurityUser缺失，在创建集群资源前退出；修正为检查实际打包的class和JAR内容后重验，不跳过完整性门禁。
- Playwright CLI实际统一任务页以模拟身份/菜单/目录响应验证新目录选项、同版本权限投影撤销使弹窗关闭、重新打开无旧执行器。脚本 `output/playwright/pbac-executor-entry.cjs`、`pbac-executor-revoke.cjs`；截图 `pbac-executor-catalogue.png`、`pbac-executor-revoked.png`。最初夹具遗漏旧任务页入口权限导致受控拒绝；补齐夹具后通过，未称任务页主链已迁移。Ant Select输入层点击被遮挡，改用可见外层控件完成。浏览器/Vite已清理。此证据不替代后端真实授权验收。
- 57项离线测试、DDD边界、32份文档契约和diff检查通过。190动作目录重算受限包 `deploy/standard_cluster/.local/pbac/action-mapping-executor-20261007.json`：仍73权限记录/86关系、69权限缺口，2条来源/0成员关联缺口/7条条件保留，CLI exit1、cutoverReady=false；未将旧复合调度权限仅部分映射而假称转换完成。

主业务部署未切换。其余配置/派发、组织写入与成员模型、异步委托、运行时来源条件、完整不扩权转换/恢复及全场景性能故障验收继续待完成；本批不标记14卡整体闭环。

## 第一百三十九批：任务类型列表与详情最终PEP（2026-10-07）

沿用第138批HEAD及既有未提交工作区。任务类型读取替换为平台/租户独立list/read动作与 `/platform/scheduling/task-types`、`/sys/scheduling/task-types`，HTTP元数据和真实AuthorizationManager仅做精确作用域准入。最终查询采用当前来源/发布围栏和自有RR事务，SQL策略先于计数、排序及分页，返回对象再次决策；稳定主体和近期TOTP事实参与策略，返回和提交检查期限。列表不包含描述/参数Schema正文，详情正文64KiB预算，分页size≤200、offset≤100000、过滤字符串≤64，未知或不支持条件失败关闭。createdBy保持历史原值，不自动推断稳定主体或旧SELF等价。

删除旧GET `/scheduling/task-type/list`、`/scheduling/task-type/{id}`及SchedulingService裸查询，保留尚待迁移的配置写入口；旧守卫测试转移到仍存在的任务读入口，新查询由独立真实库和安全链测试覆盖。373只退役旧读载体，登记四个新载体及权限，不隐式绑定角色。E2E初始化显式列出新域权限，读取用例更新新路径/详情封装，只读旧权限反例明确不蕴含新动作；整套真实E2E未运行。

前端列表和详情使用当前域路径并绑定完整上下文，详情独立读取后才打开编辑表单，清除旧行/总数/选择/表单，拒绝迟到结果和较早详情竞争；详情ID保持字符串并拒绝不安全数字，表单不再读旧snake_case字段。配置写链不因读链替换而宣称PBAC完成。

- 最终完整后端 **527/527**，失败/错误/跳过0，其中PBAC真实MySQL **408项**（新增7项）；日志 `/tmp/pbac-tasktype-full-20261007.log`。覆盖DENY过滤先于分页与总数、独立详情来源、跨租户/平台隔离、来源撤销、外层事务/审计失败/到期/正文预算、字符串大ID、HTTP no-store/旧路由退役、fresh/upgrade幂等迁移无隐式角色赋权。第一次定向7项中6项通过，1项超限夹具先触发TEXT列限制，改为JSON正文超限后完整回归通过。S03/S05/S10/S11/S15仅本入口证据。
- 前端最终 **42项**通过，`/tmp/pbac-tasktype-ui-final-20261007.log`，含旧详情迟到不复活弹窗、权限投影变化清空行、域/版本失效、精确大ID及幂等回归；最终构建/vue-tsc通过，`/tmp/pbac-tasktype-ui-build-20261007.log`。没有以模拟或真实浏览器替代本批后端验收。
- dev-stack exit0，373于22:01:58成功执行，应用实际启动成功；日志 `/tmp/pbac-tasktype-stack-20261007.log`、`/var/folders/y_/g1xl45ms3xs2r0jr54b8sp500000gn/T/tiny-oauth-verify-boot.log.UVRi4x`。制品SHA256 `6239009481415c21e8653eb7c052a4decd58570c48a3d4e4404eb8a20821e8db`，373源码与制品逐字节一致。
- 真实SecurityFilterChain/Controller载体门禁exit0，`/tmp/pbac-tasktype-drift-20261007.log`：387 MVC/273 PBAC HTTP绑定/91旧过滤器/79 PreAuthorize，计数重叠；注册动作194。DDD、32份文档契约及diff检查通过。
- standard_cluster隔离验收exit0，两节点各408项、共享库双向平台/租户任务类型撤权及既有撤权矩阵通过，临时Pod/Secret/账号/数据库已清理；主业务部署未替换。载荷SHA256 `ac7f1e9cfd6708b37c57e362118c838a2aa02333c822d6bbd4f7b120597ea32d`，日志 `/tmp/pbac-tasktype-cluster-20261007.log`。
- 新194动作目录的受限包 `deploy/standard_cluster/.local/pbac/action-mapping-tasktype-20261007.json`仍73权限记录/86关系、69权限缺口，2来源、0成员关联缺口、7条件保留。CLI exit1、cutoverReady=false；旧复合调度权限不能仅映射部分读取后记为完成。

主业务集群未切换，来源条件转换、任务类型写入及其余调度主链、异步委托、全部场景和容量故障验收继续待实施。14卡未整体闭环。

## 140. 任务类型最终写入、当前授权重试与映射缺口分类（2026-10-07）

任务类型 create/update/delete 改为平台/租户六个独立动作和 HTTP 元数据入口。应用命令拥有来源/策略围栏、对象锁、修订号比较、当前及拟变更事实授权和同事务回执；重试仍重新授权，不使用响应缓存绕过 PEP。严格命令 UUID、字符串修订号、字段白名单和当前注册执行器，拒绝调用方身份字段。删除引用保护由查询与真实 FK 共同保证。旧任务类型写 Controller、SchedulingService 裸写与旧 DTO 退役；前端同步命令 ID、修订号、独立动作和上下文失效。

- `/tmp/pbac-tasktype-write-full-final-20261007.log` 后端 **538/538**，含 PBAC 真实 MySQL **417/417**。覆盖当前策略拒绝重放、撤权、审计失败回滚、跨域、并发修订、引用保护、HTTP 与 fresh/upgrade。不计初次过期用户接口反射断言失败；修正后完整重跑通过。
- `/tmp/pbac-tasktype-write-ui-20261007.log` 前端 **42/42**；补充旧通配权限拒绝、未知结果重试复用 UUID 后，`/tmp/pbac-tasktype-write-ui-extra-20261007.log` TaskType **13/13**。构建与顺序类型检查通过，见 `/tmp/pbac-tasktype-write-ui-build-20261007.log`。
- `/tmp/pbac-tasktype-write-stack-20261007.log` 默认前后端验证通过。真实 SpringLiquibase 374 **22:47:58.216**、375 **22:47:58.272** 完成，应用 **22:48:05.674** 启动；374/375 已应用，不再修改。底层日志 `tiny-oauth-verify-boot.log.ksyQdv`。
- `/tmp/pbac-tasktype-write-drift-20261007.log` 实际 SecurityFilterChain 与真实库载体通过：**390 MVC / 279 PBAC HTTP / 88 旧过滤器 / 76 PreAuthorize**，计数重叠；目录 **200 动作**。冻结盘点 `/tmp/tasktype-write-pbac-http-entrypoints-workflow.json`，只证明接线，不能外推所有最终 PEP。
- `/tmp/pbac-tasktype-write-cluster-20261007.log` standard_cluster 两节点各 **417/417**，平台/租户任务类型读写共享库双向撤权通过，临时 pods/secret/user/databases 已清理；冻结 payload SHA256 `68de7aa73670bf046be078c0eb7077e4266ff83c540a8aca7326fe2af0b3a3d2`。
- 受限离线包 `action-mapping-tasktype-write-20261007.json` 仍为 **73 权限 / 86 关系已登记、69 权限缺口**，保留 7 条来源条件、2 条来源和 0 成员关联缺口。新 `scripts/platform/pbac/mapping_backlog.py` 对全部缺口生成同源摘要绑定的受限队列：工作流业务委托24、差量及载体拆分15、身份与成员资格10、组织及数据条件6、调度主链5、租户创建初始化5、导航闭包3、退役租户基础设施访问1。没有未分类项，也没有自动补权或丢弃已停用关系。队列 `mapping-backlog-tasktype-write-20261007.json` 仅分类，不证明转换；62 项离线测试通过，两个 CLI 因缺口未关闭均按契约 exit 1。

证据对应 sb4 基线加本批工作区；后续任务查询改动不属于上述冻结 payload。任务/链定义、派发及 Worker 持久授权委托、完整来源条件转换仍未闭合，主业务集群未切换，14 卡未全部完成。

## 141. 调度任务查询主链、参数旁路退役与盘点目录收敛（2026-10-07）

场景关联：本批为 S03/S04/S07/S11/S12、S13 的自然到期及 S15 的已提交撤权观察提供调度任务查询局部证据；第140批另提供 S08 写对象变化证据。均不替代上述场景的全业务、Workforce、排队执行或故障矩阵验收。

任务 list/read 使用平台与租户四个独立动作及最终查询事务，来源/策略围栏、SQL 过滤、逐对象授权、同步审计和期限检查覆盖查询结果。SQL 过滤先于 count/分页，typeId 仅作本域筛选；旧 SchedulingController 列表、详情、任务参数直读和 SchedulingService 裸查询退役。摘要不携带 description/params/paramSchema/retryPolicy，详情单独授权，正文原始字节总量上限 128 KiB（不是 JSON 整包字节数）。历史 createdBy/owner 不推定为稳定授权主体。

前端任务编辑先获取受控详情，禁止将摘要缺失字段写回；独立 task:read 控制查看/编辑，旧通配不放行详情。身份、作用域、授权版本变化清空列表/详情/表单，分页和详情迟到响应均被丢弃，旧编辑也不能覆盖后续新建意图。任务写入、触发、运行记录及链编排仍单独记为迁移缺口。

- `/tmp/pbac-task-query-full-current-20261007.log` **537/537**，含 PBAC 真实库 **425/425**。前次完整 536/536 已通过；补充共享调度简化表无主键时的重复装载防护后，完整重新验证。旧控制器裸读测试由最终 PEP/HTTP/迁移用例替代，剩余旧 Guard 回归保留在链读取入口。
- `/tmp/pbac-task-query-ui-current-20261007.log` **65/65**；`/tmp/pbac-task-query-ui-build-final-20261007.log` 生产构建及类型检查通过。此为组件/API 证据，不冒充浏览器全链路或后端授权证据。
- `/tmp/pbac-task-query-stack-20261007.log` 默认前后端和认证链通过。376 于 **23:10:02.746** 经真实 SpringLiquibase 执行，应用 **23:10:10.259** 启动；376 已应用，不再修改 checksum。
- 最初盘点器遗漏新解析器，初次统计不计作最终覆盖证据。已收敛到 PbacHttpAdmissionExpectations 单一解析目录，拒绝多重命中，并继续逐入口检查真实 SecurityFilterChain。`/tmp/pbac-task-query-drift-current-20261007.log` 通过：**391 MVC / 283 PBAC HTTP / 85 旧过滤器 / 73 PreAuthorize**，计数重叠；**204 动作**。冻结 `/tmp/task-query-pbac-http-entrypoints-workflow.json` 和目录，不外推所有最终业务入口。
- standard_cluster 首轮 `/tmp/pbac-task-query-cluster-20261007.log` 两节点各 **424/424**、任务查询双向撤权和清理通过。最终 `/tmp/pbac-task-query-cluster-final-20261007.log` **退出0**，tiny-aio与tiny-worker-01各 **425/425**，平台/租户任务查询及既有业务共享库双向撤权通过，本轮临时pods/secret/user/databases已清理。冻结payload SHA256 `eeb5e1b58ae91ca01badd2abc241c698bbfcc90c37c6a02629446196ef52a789`。
- `action-mapping-task-query-20261007.json`、`mapping-backlog-task-query-20261007.json` 均为受限目录内 0600 文件（目录0700），绑定源快照、204动作目录、映射规则及分类摘要。仍 **73 权限记录/86关系已登记、69缺口**；分类8组、0未分类不等于转换完成，两CLI因缺口保持exit1。62项离线测试通过，未改变主集群授权关系。
- 模块边界、规则源生成/一致性、32文档契约通过；启发式文档扫描 current_truth_review=0、other_review=3。三条复核分别为既往修复记录、禁止隐式default的说明和Camunda构建参数，无当前隐式授权回退；未扩大ignore。

证据对应 sb4 基线 b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b 加未提交工作区。任务与链定义写入、派发/Worker可信持久委托、其他业务入口和完整来源条件转换仍阻断整体切换；69项映射缺口未关闭，14卡未全部完成，主业务集群未切换。


## 142. 任务定义最终写入、自动激活分权与持久回执（2026-10-08）

任务定义 create/update/delete 已替换为平台/租户六个独立命令入口；完整 definition、命令 UUID 和字符串 expectedRevision 为唯一写契约，不接受旧 typeId/concurrencyPolicy、身份字段或部分更新。当前及拟变更对象分别执行策略，当前来源/发布围栏、自有 RR 事务、对象锁、CAS、同步审计和提交期限贯穿同一事务。持久回执只提供幂等关联，重试仍检查当前来源、策略和实际修订；删除由引用检查及 FK 共同保护。旧任务写 Controller、服务裸写与 DTO 已退役。

自动调度另需本域 scheduling:task:activate：保存 enabled=true 且 autoScheduleEnabled=true 的定义以及回执重放都重新授权；有 update 权限但已失去 activate 权限时仍可停用。NONE/CRON/FIX_RATE、时区、重试、JSON 结构与字节预算严格验证；NONE 不接受自动开关或残留配置。激活权限不代表派发或 Worker 的持久委托已实现。

任务页同步完整命令、精确动作投影、独立详情、修订号、同输入 UUID 重试及身份/作用域/权限版本变化后的失效处理。旧通配投影不放行新写操作；迟到响应不能关闭后续编辑或报告旧操作成功。E2E 初始化及任务脚本已同步新命令，整套真实浏览器和脚本 smoke 本批未运行，不宣称这部分已验收。

- `/tmp/pbac-task-write-full-final-20261008.log` 首轮后端 **540/540**，含 PBAC 真实库 **435/435**，失败/错误/跳过 0。单独严格命令解析 **8/8**，`/tmp/pbac-task-write-contract-20261008.log`。覆盖修订并发、撤权和新策略拒绝重放、正文/枚举/结构、引用、错域、审计失败和授权到期。
- 前端五份组件/API 测试 **68/68**，`/tmp/pbac-task-write-ui-final-20261008.log`；生产构建和 vue-tsc 通过，`/tmp/pbac-task-write-ui-build-final-20261008.log`。这是组件/API 证据，不替代浏览器与真实授权全链路。
- 默认 dev-stack `/tmp/pbac-task-write-stack-final2-20261008.log` exit 0，377/378/379 已由真实 SpringLiquibase 应用，不修改 checksum。379 于 **00:24:11.769** 完成，应用 **00:24:19.102** 启动；底层日志 `tiny-oauth-verify-boot.log.Eriyg2`。中间构建缺少括号的失败不作为通过证据，修正后重新运行成功。
- `/tmp/pbac-task-write-drift-20261008.log` 实际 SecurityFilterChain/Controller/真实库载体通过：**394 MVC / 289 PBAC HTTP / 82 旧过滤器 / 70 PreAuthorize**，计数重叠；注册 **212 动作**。冻结目录 `/tmp/task-write-pbac-operation-catalog-workflow.json`。模块边界、规则生成/校验、文档契约及 62 项离线测试通过。
- 第一轮 standard_cluster `/tmp/pbac-task-write-cluster-20261008.log` exit 0，tiny-aio 和 tiny-worker-01 各 **435/435**，既有共享库双向撤权矩阵通过，临时 Pod/Secret/账号/数据库已清理。冻结 payload SHA256 `eac26cfb4af59bc07d6dd7c05b37de9429b22678918e1b8cd677d4cb4f1f558c`。该载荷先于任务命令正文预读预算及新增跨节点写回执/独立激活撤权场景，不能外推后续改动。
- 追加正文读取预算及共享库写命令场景后，`/tmp/pbac-task-write-complete-20261008.log` 完整 **436/436**，失败/错误/跳过 0。更新/删除先锁定并读取数据库端正文长度，超过 128 KiB 时不传输正文、不落回执、不变更修订。共享库测试先仅撤销平台/租户 activate，验证保留会话的新激活/回执重放拒绝且有权停用；再撤销角色来源，验证 create/update/delete 和持久回执重放均拒绝，任务修订与回执数不再改变。该本地共享库结果不代替后续两节点验证。
- 正文预算保护后的本地实际重启 `/tmp/pbac-task-write-stack-budget-20261008.log` exit 0，Liquibase 已是最新，应用 **00:56:55.454** 启动、认证链和前端就绪通过。制品 SHA256 `7a03323d48b9cdda60bf72496c6af25bbc40ba3bc36ddadcb21da312db2895db`，底层日志 `tiny-oauth-verify-boot.log.8Hxhrk`。文本复扫 `/tmp/pbac-task-write-source-inventory-20261008.json` **563处**，仅源码文本命中，不作为独立入口或最终授权覆盖数量。
- 最终 standard_cluster `/tmp/pbac-task-write-cluster-final-20261008.log` **exit 0**，tiny-aio 与 tiny-worker-01 各 **436/436**，平台/租户任务写入及持久回执、独立激活的共享库双向撤权均通过；独立激活撤销后仍可授权停用。两节点互换观察者/撤权者后再次通过，临时 Pod/Secret/账号/数据库全部清理。最终冻结 payload SHA256 `cfaeac4c182207707f7487af2385c255a9570a29e1bd29bada9811cecdc0cf2b`，覆盖本批正文预算与新增跨节点场景；这是隔离应用验收，不是主业务切换或容量验收。
- 212 动作受限包 `action-mapping-task-write-20261008.json`、`mapping-backlog-task-write-20261008.json` 仍为 **73 权限记录 / 86 关系已登记、69 权限缺口**，7 条来源条件、2 条来源、0 成员关联缺口。两 CLI 保持 exit 1；未将旧调度复合许可仅按已完成部分映射，不隐式补权。

本批证据对应 sb4 基线 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b` 加既有未提交工作区。主业务部署未切换；链定义/版本/图写入、派发与 Worker 持久委托、其他未替换入口、全部来源条件及 69 项转换仍需闭合，14 卡未全部完成。

## 143. 调度链根定义、独立正文、激活与持久配置投影（2026-10-08）

链根定义已替换为平台/租户原生 list/read/create/update/delete 和独立 activate，共12动作、10个HTTP绑定。列表不含 description/chainParams；详情独立授权，编辑重新读取受控正文。写入只接受完整13字段 definition、稳定命令UUID和字符串修订号；主体及租户来自当前可信上下文，不接受身份注入、部分更新或旧DTO。当前/拟值、对象CAS、持久回执重放和同步审计都受当前来源及策略围栏约束。旧五个链根入口及服务裸写、SchedulingChainCreateUpdateDto、TaskChainPolicy.apply 已删除，无运行兼容入口。

enabled 且配置 Cron/固定间隔时，创建、修改及回执重放另验当前 chain:activate；撤销激活许可后仍可在具有 update 权限时停用。定义提交、回执与 Quartz 配置投影 outbox 原子落库；投影失败保留持久重试，缺根或停用时移除配置，多个ACTIVE版本拒绝投影。配置投影不提供派发/Worker执行授权。删除有版本/运行引用的根被应用检查及FK拒绝，不级联删除业务历史。正文在数据库端预读长度，超过64KiB则拒绝传输和落回执。

- `/tmp/pbac-chain-root-mysql-20261008.log`：首轮链根9项真实数据库及既有调用点共 **61/61**，失败/错误/跳过0。补充DENY、分页前过滤、当前授权到期及UUID换载荷后，`/tmp/pbac-chain-root-shared-20261008.log` **12/12**；双阶段本地共享库撤权独立验证 `/tmp/pbac-chain-root-shared-final-20261008.log` **1/1**。最终冻结切片完整回归 `/tmp/pbac-chain-root-complete-20261008.log` **448/448**，失败/错误/跳过0。该报告对应本批冻结切片，不包含随后开始的链版本/图及复合来源围栏改动。
- `/tmp/pbac-chain-root-parser-final-20261008.log`：严格命令7项及链参数/业务日期4项，**11/11**。前端组件/API **40/40**，`/tmp/pbac-chain-root-ui-final-20261008.log`；生产构建及vue-tsc通过，`/tmp/pbac-chain-root-ui-build-final-20261008.log`。覆盖完整命令、稳定UUID、无损ID/修订、旧配置及通配不投影为创建权、身份/作用域/同版本权限变化后丢弃迟到响应。拥有的E2E创建夹具及初始化动作已同步，但整套真实浏览器链编排/派发未验收。
- 本机历史版本/运行孤儿引用预检均为0。默认前后端 dev-stack `/tmp/pbac-chain-root-stack-20261008.log` **exit0**，真实SpringLiquibase执行380/381：**08:44:44.373 / 08:44:44.499** 完成；两迁移已应用，不改checksum。实际不可变运行副本 `/private/tmp/tiny-platform-runtime.ofvoho2I/application.jar` 与构建制品SHA256相同：`27523db4ab3739111cddb8cd6f0e69b18ed078bd68992e14e92bc19c02586ad5`。底层日志 `tiny-oauth-verify-boot.log.XSvGIT`；认证链及前端健康通过。
- `/tmp/pbac-chain-root-controller-drift-final-20261008.log` **exit0**，工作流启用的真实SecurityFilterChain、MVC与真实库载体门禁通过：**399 MVC / 299 PBAC HTTP / 77旧过滤器 / 65 PreAuthorize**，计数重叠；注册 **224动作**。文本复扫 `/tmp/pbac-chain-root-source-inventory-20261008.json` **562处**，不作为独立入口或最终PEP覆盖计数。规则源生成/一致性及32文档契约通过。
- `standard_cluster` `/tmp/pbac-chain-root-cluster-20261008.log` **exit0**：tiny-aio及tiny-worker-01各 **448/448**；互换观察者和撤权者后，链根查询/写入/持久回执及独立激活双阶段共享库撤权均通过。激活撤销后新激活和原回执重放拒绝，授权停用成功；角色来源撤销后读写及原回执均拒绝，修订/回执计数不变。临时Pod/Secret/账号/数据库全部清理。冻结payload SHA256 `7de989c006d7d332cd2b5eb5ea45b94b0206439cda77eb49a4758c523393fb94`。这是隔离应用验收，不是主业务切换、生产故障或容量验收。
- 当前224动作目录生成受限 `operation-catalog-chain-root-20261008.json`、`action-mapping-chain-root-20261008.json`、`mapping-backlog-chain-root-20261008.json`，目录0700、文件0600；仍 **73权限记录/86关系已登记、69缺口**，7来源条件与2分配来源关联完整、0成员关联缺口。两CLI因缺口保持exit1，未写转换授权。62项离线测试通过 `/tmp/pbac-chain-root-offline-20261008.log`。

证据对应sb4基线 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b` 加冻结的未提交工作区切片及上述制品/载荷摘要，不能称最终HEAD全绿。链版本/图、派发/Worker持久委托、其他现有入口、完整来源条件转换和69项映射仍继续实施；14卡未全部闭合，主业务部署未切换。

## 144. 链版本/执行图原生命令基础（实施中，2026-10-08）

本节记录尚未接线的实现基础，不计入已部署动作或已迁移入口。新增版本/节点/边/个人视口28动作元数据；完整图命令使用字符串根/版本修订号、规范UUID和 typed JSON，拒绝旧 status 部分更新及身份字段。复合来源围栏一次锁定同作用域来源并要求所有动作存在，保留逐授权关联；两项真实数据库用例通过 `/tmp/pbac-chain-graph-source-fence-20261008.log`。当前完整 PBAC MySQL 源用例数已增至450，但没有将450描述为完整集群已通过。

图变更计划包括 START/END 坐标和 CONTROL 连线；按稳定节点编码/连线身份保留未变化关系的数据库ID，独立执行版本及逐节点/连线PEP。网关只接受执行器支持的声明条件和标量比较，发布时要求声明分支与实际出线一致；普通边 condition 尚无执行语义，禁止带 condition 发布。规范排序防止 MySQL JSON 对象顺序变化或图关系加载顺序制造虚假变更。关系存储是包内实现，要求事务和实际图差异与已授权计划完全匹配；没有新增公开裸写入口。

`/tmp/pbac-chain-graph-mysql-r4-20261008.log` **BUILD SUCCESS**：严格命令9项、图变化4项、独立PEP4项，共 **17/17**；独立真实MySQL关系存储 **3/3**。验证稳定ID、跨作用域拒绝、未规范化定义拒绝及错误授权计划不写库。测试仅使用自有事务回滚夹具，后续只读核查 chain/task 残留均0。这些测试不替代真实SecurityFilterChain接线、命令回执、Liquibase启动、双节点或主业务切换验收；之后新增生命周期实现也不包含在该测试报告内。

尚需完成版本生命周期事务命令/持久回执、完整引用对象PEP、独立自动调度激活、个人视口命令、前后端接线和旧入口退役，随后继续派发/Worker持久委托及69项完整转换。主业务仍未切换，14卡仍未全部闭合。


第144批继续实施记录：版本生命周期事务、完整引用对象PEP、回执重放重授权和个人视口命令已接入源码。382 状态迁移于 2026-10-08 10:21:14 经真实 SpringLiquibase 执行，应用于10:21:26启动完成（`/tmp/pbac-chain-version-state-stack-20261008.log`）；该启动早于后续版本/视口 HTTP 接线，不能证明后续接线已运行。383 视口回执与384独立权限/API载体迁移尚未在主本机应用启动验收；384不自动给角色绑定新权限，也不把旧复合权限映射为已实现子集。

`/tmp/pbac-chain-version-viewport-mysql-20261008.log` BUILD SUCCESS，严格图/生命周期/个人视口运行时27项与原生命令真实MySQL7项全部通过，无跳过。验证完整图CAS与UUID、旧回执撤权拒绝、发布独立激活/归档、更换发布版本逐转换重授权、任务引用读取权、逐子对象权限、审计不可用回滚、视口强制归属当前用户及清空后单调修订号。此日志早于后续版本序号耗尽守卫；新完整回归正在执行，结果另记。原生个人视口不会递增业务版本/根修订号。

前端移除父页面旧分步版本/节点/边表单，编辑器改为受控完整图命令、独立发布/归档/删除、字符串大ID和当前上下文校验；个人视口使用独立命令与修订号，身份变更取消延时写入。`/tmp/pbac-chain-version-ui-unit-r4-20261008.log` **42/42**通过，包含完整图、失败UUID复用、发布权隔离、身份漂移清理、个人视口和删除命令；这不替代真实浏览器或真实安全链验收。后台旧图入口退役仍待完成，派发/Worker委托及69项转换仍阻断主业务切换；14项未声明闭合。


第144批启动/入口验证续记：`/tmp/pbac-chain-version-native-stack-20261008.log` exit0，383/384/385于11:17:13真实SpringLiquibase成功，应用11:17:21启动完成，认证Tier1与前端HTTP健康通过。385对应源码退役14个旧版本/节点/边HTTP入口和公开服务方法、3个旧DTO；不增加旧码转发或角色自动映射。保留符合目标的运行统计/控制基础，后者尚未整体迁移，不因图入口退役而记派发完成。

`/tmp/pbac-chain-version-legacy-retirement-20261008.log` BUILD SUCCESS：后端原有控制器/实际API守卫、租户隔离、幂等和模型回归56项，版本生命周期6项（包含INT版本序号耗尽拒绝）。`/tmp/pbac-chain-version-controller-drift-20261008.log` 2项真实应用上下文门禁通过：**401** MVC入口、**315**原生PBAC HTTP绑定、**63**旧requirement filter、**51**PreAuthorize，后两者存在交叠，不作加总；实际AuthorizationFilter逐入口认证/作用域矩阵无漂移。252动作元数据已注册；查询内完整对象PEP与异步Worker另行验收。

随后收紧正文读取规范化检查，`/tmp/pbac-chain-version-query-normalization-20261008.log`运行时28项、2项真实MySQL通过。`/tmp/pbac-chain-version-shared-20261008.log`3项真实MySQL通过，扩展共享库协议：平台/租户各自的版本查询、完整图变更、视口、新写入和原回执重放均拒绝已提交远端授权来源撤销，数据修订与回执数保持原值。该日志仅为本机跨连接协议验证，不代替standard_cluster两节点；当前最终源码主套件459项正在回归。

运行历史页改为独立受控完整图读取，清理身份/授权变化后的旧图和丢弃迟到正文；六组真实E2E夹具改为原生命令构造完整图（未宣称E2E已执行）。`/tmp/pbac-chain-version-ui-unit-r6-20261008.log` **53/53**通过；`/tmp/pbac-chain-version-ui-build-r2-20261008.log`生产构建与type-check exit0。14卡、69映射缺口和主业务切换仍按未闭合处理。

第144批最终验证：`/tmp/pbac-chain-version-final-regression-20261008.log` BUILD SUCCESS，主真实库459项、版本/图/视口运行时28项、独立真实MySQL图存储4项、原控制器/隔离/模型56项通过。`/tmp/pbac-chain-version-final-stack-20261008.log` exit0，最终源码对应应用启动成功。`/tmp/pbac-chain-version-cluster-20261008.log` exit0，tiny-aio、tiny-worker-01各459项通过，双向跨节点版本/图/个人视口及回执重放撤权通过，自有pods/secret/user/databases清理完成。冻结验收payload SHA256为`ce23dbb48be5369af64813ca0bf557f4e09e8432f8c94b6739de8ff458a7f9eb`；该payload不是主业务部署切换证据。

## 145. 完整主链并行实施与本地集中验收（进行中，2026-10-08）

用户要求改为本机MySQL完整实现/整体验收，再冻结同一制品做standard_cluster验收，并明确授权并行推进。源码责任分为授权来源/条件转换、调度派发/Worker委托、工作流及最终业务命令；集成、共享CurrentAuthority和验收由主任务统一负责。Maven仍顺序执行，不按每个子功能重复集群部署。主业务未切换，14项未全部闭合。

`/tmp/pbac-source-final-tests-20261008.log`真实MySQL7项通过：原始授权来源世代、撤销/重新授予、持久委托/派生、重试与原子回滚。386原生条件/来源世代/持久委托的27个触发器在自有MySQL库预验通过并清理（`/tmp/pbac-source-migration-precheck-20261008.log`）；未据此宣称真实SpringLiquibase启动完成。共享服务主体注册与条件表389、调度租约387、工作流委托388和生产共享CurrentAuthority正在集成。首轮跨模块编译暴露SchedulingService缺Autowired导入，已交对应分支处理；尚无完整主链构建或验收通过声明。

第145批本地集成续记：`/tmp/pbac-parallel-native-source-integration-r2-20261008.log`跨模块编译与11项定向验证通过；`/tmp/pbac-condition-dto-tests-20261008.log`来源/委托真实MySQL7项、范围包含3项、DTO2项通过。`/tmp/pbac-scheduling-delegation-tests-r5-20261008.log`运行时9项及真实InnoDB租约2项通过，验证接管后旧epoch拒绝、提交期间过期回滚并清理自有库。`/tmp/pbac-scheduling-graph-durable-it-r1-20261008.log`共享生产CurrentAuthority真实MySQL3项通过，覆盖用户与工作负载双重授权、令牌失效与撤销重授、目标变更与服务凭据变更；同轮Graph3因JPA夹具缺edge_type失败，不能将该轮记为完整调度通过，修正后正在重验。前端原生条件18项通过且typecheck通过，调度完整build/typecheck r3通过。这些证据不替代最终源码、完整应用启动、场景验收或主业务切换。

本地集中验收续记：`/tmp/pbac-workflow-native-async-r5-20261008.log` BUILD SUCCESS，API4、事务插件4、业务协议8、原生资产真实MySQL4、实际Camunda持久异步事务2共22项通过；异步事务验证失败回滚与同一任务重试。这些证据不等于八个业务族全部最终执行通过，平台任务/历史接线和最终业务适配器仍继续验收。

`/tmp/pbac-native-provision-factors-consent-20261008.log` BUILD SUCCESS，原生委托真实MySQL8、策略初始化真实MySQL1、模板校验4、JWT定制15/可信因子3/转换器5、共享生产授权与条件真实MySQL5、租户初始身份及凭证消费真实MySQL3，共44项通过，无失败或跳过。验证刷新保留原始因子时间、原始授权与服务授权共同裁决、强撤销、条件范围及批量回滚、策略追加保留既有范围和平台约束、身份/凭证消费共同回滚。初始身份存储测试使用明确的事务权限回调，不替代完整创建入口的最终PDP验收。

`/tmp/pbac-scheduling-graph-consent-capacity-r10-20261008.log`实际MySQL图功能与真实时钟容量7项通过；AUTO3项因夹具缺真实TOTP安全拒绝，修正夹具后`/tmp/pbac-scheduling-explicit-consent-future-r11-20261008.log`3项通过。32/64/128任务加START/END共34/66/130节点实际完整提交分别262/361/659ms，未放宽1秒来源新鲜度约束；这不是更大规模、并发负载或集群性能保证。显式AUTO同意期限可覆盖原交互认证过期后的执行，认证时间未被续签；同意过期拒绝且没有新增执行。395经真实SpringLiquibase验证，未自动认领历史自动配置。

`/tmp/pbac-workflow-native-platform-admission-r2-20261008.log`原生租户存储5项和模板4项通过，包含398真实SpringLiquibase、模板固定ID/版本/原文摘要、显式FALSE条件、独立载体命名空间、requirements分组与否定、来源快照及变更审计失败回滚。升级后的旧流程关键链6项通过；新增平台6项中1项异常类型断言尚待修正，不记该套件全通过。398已加入master，完整创建/审批执行入口尚未接完，不因基线存储验收而声明租户开通完整完成。

第145批 gRPC 与集中验收补记（2026-10-08）：编号 gRPC 合同模块显式注册 protobuf 生成源码目录；传输端点由显式配置装配三个 Authorized* 最终授权端口，启用却缺少任一授权端口时启动失败。移除该服务的旧业务权限注解，业务授权由原生命令端口承担，传输层仍拒绝未认证调用。`/tmp/pbac-grpc-numbering-transport-r3-20261008.log` BUILD SUCCESS，装配3项及真实TCP传输2项通过；IDEA Maven 同步后该文件 Problems 显示 No problems。传输测试使用测试身份拦截器和授权端口替身，**不证明生产 JWT、租户上下文和当前授权来源的完整 gRPC 接线**。

生产源码 `@PreAuthorize` 排查结果保存于 `/tmp/pbac-remaining-preauthorize-20261008.txt`：8处业务注解仍在租户创建/初始化/读取、用户创建/更新及 Handler 控制入口，另有2处 OAuth scope 示例注解；3处为注释文本。剩余业务入口必须有最终对象策略、持久异步授权和实际调用链验证，不能仅删除注解结案。

集中门禁 r7（`/tmp/pbac-strong-prepared-baseline-r7-20261008.log`）未通过：测试编译仍调用旧调度查询接口并缺少断言导入。已修正调用，r8正在执行，结果尚未计入完成状态。强凭据新增门禁针对原认证证据、真实183安全状态表、已提交重置与并发提交屏障；未知旧Session不得通过读取当前数据库状态自动认领可信凭据。404模板读取已接入真实SecurityFilterChain及旧载体守卫的原生分流，但实际安全链与完整应用启动仍须验收。14卡未闭合，69项转换缺口及主业务切换仍未宣布完成。

第145批 r8 结果：`/tmp/pbac-strong-prepared-baseline-r8-20261008.log` **BUILD FAILURE**。强凭据上下文3、状态摘要1、真实MySQL重置/提交屏障4及TenantContextFilter56，共64项通过。404模板读取3项因夹具动作未注册报错；PREPARED确认3项中2项通过，引擎启动失败回滚1项实际状态为SUBMITTED而非PREPARED，作为生产事务问题修复，不调整断言掩盖。该轮不能记总体通过。

第145批 r9：`/tmp/pbac-prepared-baseline-r9-20261008.log` **BUILD FAILURE**。原生模板读取真实MySQL3项、同事务管理器约束5项、工作流请求单测12项通过。Prepared3项业务断言已执行，但清理时先关闭EntityManagerFactory、再关闭依赖同JpaTransactionManager的引擎导致3项ERROR，仍不能记该套件通过；修正生命周期顺序后复验。生产引擎配置现在明确要求与业务域使用相同DataSource及事务管理器，拒绝第二事务管理器提前提交造成的假回滚。

第145批 r10：`/tmp/pbac-prepared-atomic-r10-20261008.log` **BUILD SUCCESS**，PREPARED真实Camunda/MySQL3项全部通过，无跳过。覆盖固定原始输入与精确流程定义、原授权来源撤销后确认拒绝、引擎启动失败时确认记录/引擎创建共同回滚且重试不续期证据。修正只调整测试资源关闭顺序，不降低回滚断言。399可冻结；同轮不代表400完整租户开通、其他工作流家族、双节点或整体切换验收。

第145批来源与作用域补记：r11的两类真实授权来源读取各10项通过；整轮因Controller测试泛型断言编译失败，不能记整轮通过。r12的原Factor保留定向1项通过，整轮因Graph测试包名缺com编译失败。r13在新增Session签收helper的lambda变量重名处编译失败，均已修正。

`/tmp/pbac-source-scope-runtime-r14-20261008.log`整体 **BUILD FAILURE**；明确目标scope凭据验收真实MySQL6项、Session状态2项、Controller切换3项通过。原生组织任职6项及持久委托2项通过；持久委托第三项的GLOBAL重置已正确拒绝，但旧断言仍期待AccessDeniedException，实际为专用VerifiedCredentialContext.Rejected，已修正该强失效断言（赋权ABA仍期待权限拒绝）。原生调度查询真实MySQL3项全部通过，包含403实际SpringLiquibase、策略来源条件先COUNT/分页过滤、正文独立读权及原请求强制失效；不替代完整日志/统计/集群安全链验收。

显式scope验收以固定原REQUEST、真实PASSWORD因子原issuedAt、当前GLOBAL/原scope状态及目标成员/profile锁验证为依据；目标cutoff晚于原因子时拒绝，不刷新因子时间，不由未知Session自动认领。Controller保留typed因子原时间，只在明确target验收后签收目标Session状态。当前仍须补ambient事务拒绝验证，避免独立JDBC管理器与外层业务管理器混用。

第145批 r15/r17/r18补记：r15明确scope真实MySQL7项、外层JPA事务拒绝1项及委托强失效1项通过；401六项夹具因外键建立后的主键ALTER报错，改为在397前建完整真实组织基线，保留外键全过程。r17原生组织六项全部通过，401已加入master。r17的grpc装配4项、传输2项、切换3项及Handler Controller2项通过；完整Graph20项中17通过、2项真实SQL引用不存在的child_chain_id及1项reconcile未恢复scope报错，按实际childRun关联及完整scope恢复修复。

`/tmp/pbac-native-standalone-owner-r18-20261008.log`整体 **BUILD FAILURE**。共享code-owned metadata4项及JWT/factor23项通过；真实签名gRPC/native编号业务/当前来源2项通过，覆盖业务策略拒绝PERMISSION_DENIED及准入后GLOBAL强撤销UNAUTHENTICATED，未使用替身授权端口。修复的原生调度读2项、Handler pause/resume及持久lease续租4项通过，证据期限未续签。独立编号服务编译尚未抵达（反应堆在boot失败停止），因此不算standalone启动验证。

400完整租户开通真实异步引擎3项中2项通过；原生配额从不可变业务输入重建为BigDecimal，已改用精确整数解析并保留1..Integer.MAX_VALUE范围。审计失败共同回滚后重试已完成创建，但新管理员立即读取无有效来源。只读MySQL常量实验确认DATETIME(6)写入真实DATETIME(0)会舍入到未来一秒；041的成员joined_at及角色start_time为秒精度，原生初始化已改这些有效起点为UTC_TIMESTAMP()，不睡眠、不放宽当前来源判断，待复验。400尚未加入master或宣布完整通过。

第145批 r19：`/tmp/pbac-onboarding-standalone-r19-20261008.log` **BUILD SUCCESS**。400真实租户开通自身3项及继承15项共18项通过，无失败/跳过；审计失败共同回滚、原请求重试及新管理员立即按原生来源读取均通过。DATETIME(0)有效起点改秒精度，不放宽未来起点检查。独立编号服务及依赖编译通过，但本轮未执行其启动测试；r20另行运行完整master/真实standalone应用启动。直接租户HTTP及身份写入口迁移仍未闭合，不能据此宣称14项完成或主业务已切换。

第145批 r20：`/tmp/pbac-standalone-full-start-r20-20261008.log` **BUILD FAILURE**。实际SpringResourceAccessor按classpath枚举选中编号模块同名局部master（17个changeset），未执行平台完整master，局部014引用前置台账缺失；这不是平台完整迁移验收结果。测试资源定位已改为优先真实平台源码资源的getResource/getResources，不伪建表、不跳过迁移、不改冻结历史checksum；r21重验中，standalone仍未验收。

第145批 r21/r22：standalone r21正确解析完整master后，因独立module测试classpath不含调度模块387真实资源而在解析阶段失败，未完成完整迁移/启动；正在扩展测试至真实各模块资源根，禁止伪造DDL。Handler独立清理r22在TaskExecutionGuard引用不存在的physical epoch getter处编译失败，未执行三个新场景，交所属批次同步域契约；405仍未冻结/include。这两轮均不能记验收通过。

第145批 r23：`/tmp/pbac-handler-independent-cleanup-r23-20261008.log` **BUILD SUCCESS**，405独立终止清理真实MySQL3项通过，无失败/跳过。原执行来源撤销后，当前TERMINATE自身来源/策略/workload允许完成取消与租约释放，不复活原执行；旧物理epoch不能确认新段退出。补齐真实域accessor，保持epoch断言。旧runtime public read清退及完整Graph套件仍在收口，405尚未加入master。

第145批 r24：`/tmp/pbac-standalone-full-start-r24-20261008.log` **BUILD FAILURE**。真实模块资源补齐后，全master实际执行至336；menu.permission真实NOT NULL与336置NULL的carrier分离语义冲突，属fresh完整迁移生产前置缺陷，非gRPC代码编译失败。正在补真实前置迁移/核验include，不允许测试手工ALTER或改冻结336校验。完整master及standalone应用仍未验收通过。

第145批 r25：`/tmp/pbac-scheduling-full-native-r25-20261008.log`整体 **BUILD FAILURE**。完整Graph真实MySQL22项及日志3项通过，HTTP4因Mockito subclass不能mock final JdbcSchedulingRuntimeCommands上下文失败。已改Controller依赖frameworkless RuntimeCommands port并保留final实际实现，不为测试弱化生产类；四项尚待重验。

第145批 r26/r27：r26实际平台fullmaster执行443项、总446项（既有条件过滤3项），406与400真实SpringLiquibase成功；测试夹具误写已退役user.password列失败，按真实结构修正。`/tmp/pbac-standalone-full-start-r27-20261008.log` **BUILD SUCCESS**，StandaloneNumberingApplicationMySqlIT实际1项通过，无跳过：完整master、独立TinyNumberingServerApplication真实SpringBoot/JPA/native Authorized三端口/生产JWT admission、真实签名TCP写入及GLOBAL强失效拒绝均通过。没有替身授权端口，不用platform boot启动替代standalone。该证据不替代标准集群/当前所有功能验收或主业务切换。

第145批 r28/r29：r28在frameworkless TenantProvisionSubmission误用Jackson注解处编译失败，未执行用例；严格web DTO承担unknown字段拒绝，纯端口record无Jackson依赖后重验。`/tmp/pbac-native-tenant-handler-http-r29-20261008.log` **BUILD SUCCESS**，共享metadata4、Tenant Controller4/实际旧载体filter-controller链10/native准入5、真实MySQL Handler6、原生调度HTTP4、幂等门禁1共34项通过，无跳过。Tenant Controller四个旧注解及直接bootstrap/旧服务DTO删除；create返回202 PENDING_APPROVAL，最终mutation仅审批后400执行，不能称提交已创建租户。真实DefaultSecurityConfig/nativefilter/准入矩阵已接新三路；完整production过滤链与409实际migration/native差异查询仍另验，未由这些分层用例替代。

第145批 r30/r31/r32：r30完整Handler真实MySQL35项通过（Graph继承23项+Handler自身12项）；baseline diff夹具缺182版本表重命名导致失败，补真实迁移后r31差异4项及角色成员7项共11项通过。角色成员仅服务端生成的当前start_time按真实DATETIME(0)精度写入，不截断用户指定时间。409已加入master；`/tmp/pbac-full-master-409-r32-20261008.log` BUILD SUCCESS，真实完整SpringLiquibase及standalone原生TCP gRPC用例1项通过。408前端独立API/过期上下文拒绝契约3项通过（`/tmp/pbac-native-identity-ui-contract-20261008.log`），页面与生产408尚未完成，不表示身份迁移闭环。以上不替代最终集群或69项转换验收。

第145批408前端阶段：`/tmp/pbac-identity-ui-combined-r4-20261008.log`用户表单/列表、自助设置、用户API及native上下文契约27项通过；`/tmp/pbac-native-scope-ui-r3-20261008.log`15项通过，含目标realm409后实际目标密码重认证编排、密码清空及刷新Session。`/tmp/pbac-identity-ui-types-r5-20261008.log`完整tsconfig.app无类型错误。初轮旧fixture缺当前authorization context和新profile响应导致失败，更新真实协议后通过；原型类型检查发现create-only分支旧mode判断已修正。前端newcommands限TENANT/PLATFORM、字符串ID/null成对；不再提交共享flags或以旧用户PUT改密码。生产408尚未落批，管理员凭据/平台身份页面仍待完成，不能以此宣布14卡闭环。

第145批408管理员前端阶段：新增CredentialEditor（exact TENANT凭据独立READ→generation替换）及GlobalIdentityEditor（PLATFORM共享身份独立READ→revision更新/独立创建），实际用户drawer与平台页已接线。`/tmp/pbac-identity-editors-ui-20261008.log`两组件6项通过，验证GLOBAL凭据拒绝、读取前禁止替换、过期authorization响应丢弃、TENANT禁止共享身份编辑和新命令无profile/password/roleIds混写；`/tmp/pbac-global-identity-ui-20261008.log`既有平台页与native API25项通过。后端408仍隔离草稿，前端不构成生产切换。standard_cluster只读盘点确认两app跨tiny-aio/tiny-worker-01，仅静态RWO MySQL卷、无RWX；407发布文件需真正共享private store，不能同名hostPath或每节点tmpdir冒充共享。

第145批COVER r33–r36：r33首批8项中7通过，AUTO执行+覆盖两个注册owner被原单owner限制拒绝；改为每个distinct owner均验证同一完整闭包，r34 AUTO/跨actor SELF/最终audit故障整批回滚3项及metadata4项通过。r35局部SQL重复读取优化后4项通过，但32目标真实1070ms超原1s围栏而安全拒绝，不能作为稳定32容量证据。新COVER直接收敛MAX_TARGETS=16，>16整批拒绝，未加兼容/拆批/延长围栏。r36真实Clock16连续3次严格COMMITTED，759/522/431ms、每次1571条SQL；17目标budget拒绝1项，共4通过。`/tmp/pbac-native-cover-r36-20261008.log` BUILD SUCCESS。该耗时为本机owned库场景，非集群SLO或生产容量承诺；当时405/410完整回归及master/include尚未完成；后续完成情况见下方r37/r38，集群验收仍未完成。

### 第 145 轮补充：最终 COVER 索引及完整迁移启动

- `/tmp/pbac-handler-cover-full-r37-20261008.log`：Handler/COVER 两个完整测试类共 70 次执行通过，无跳过；包含重复执行的继承图测试，不表示 70 个新增独立场景。
- `/tmp/pbac-final-cover-master-r38-20261008.log`：纳入 405/409/410 和最终 COVER 索引后，隔离 MySQL 完整 SpringLiquibase、独立编号应用启动及真实 TCP gRPC 1 项通过；16 目标 COVER 实时容量重复 3 次均提交成功，耗时 803/593/508 ms，每次 1571 SQL。
- 16 目标为当前明确单批上限；本地结果不能替代 standard_cluster 并发和数据库往返验收。普通 manual 委托受原认证/近期因子期限约束，不能以 AUTO 有限 consent 外推任意长 manual 作业。
- 408 身份/凭据及 407 导出仍在整组接线阶段，未生产激活；14 项尚未闭环、69 项映射缺口尚未重新转换，主业务授权未切换。

- 408 租户普通人员 UI 收口为 `ScopedUserSummary`（稳定字符串 ID、用户名/编码、作用域显示名称、成员资格和当前有效状态），删除普通列表与表单中的共享账号标志、失败计数和最后登录时间；独立资料及凭据控制面保持单独读取授权。`/tmp/pbac-scoped-user-types-r40-20261008.log` 实际应用 vue-tsc 通过；`/tmp/pbac-scoped-user-ui-r42-20261008.log` 两个 UI 类 13 项通过。后端 408 仍为隔离整组草稿，不代表运行态切换。

- 408 作用域重认证提示现绑定发起请求时的主体、作用域和授权版本及目标；异步 409 返回时已换身份/目标不会开启旧挑战。`/tmp/pbac-scope-stale-context-r45-20261008.log` HeaderBar 9 项通过，`/tmp/pbac-scope-scoped-types-r44-20261008.log` 完整前端类型检查通过。`/tmp/pbac-doc-contract-r46-20261008.log` 32 份权限文档契约通过。

- 当前一方生产源码 `@PreAuthorize` 执行注解盘点：共 4 处，2 处为待 408 原生替换的 `UserController` create/update，另外 2 处位于默认关闭、仅 `tiny.oauth.sample-messages-enabled=true` 注册的 OAuth scope 示例 `MessagesController`。其余文本命中为注释；不能把注释或关闭示例算作业务迁移完成，也不能宣称业务 2 处已退役。清单 `/tmp/pbac-remaining-preauthorize-20261008.txt`。

- 408 凭据 UI 响应契约新增实际状态/代际校验：ABSENT 只接受 null credentialId 与 generation=0；已有材料要求正规范十进制 ID/代际，所有稳定 ID 不超过 Long 上限，sharedAcrossScopes 与 GLOBAL realm 必须一致。`/tmp/pbac-credential-view-r50-20261008.log` API、自助和管理员凭据 12 项通过；`/tmp/pbac-identity-types-r49-20261008.log` 实际完整前端类型检查通过。后端整组与真实权限执行验证仍待完成。

- 408 HTTP 契约草稿隔离编译 r52 通过（使用 r38 真实 reactor classpath，10 个原生契约/Controller/准入源文件）；r51 Jackson 3 原始字符串 ID 保留及 4 个类型转换拒绝通过，r53 实际新 Controller DTO 的密码日志隐藏和 4 个类型转换/未知共享字段拒绝通过。产物仍仅 `/tmp/pbac-identity-408-draft`，这不是生产 Spring Bean 接线、真实 SecurityFilterChain 或数据库命令验收，不能用于宣称 408 已闭合。

- 配额缺失无限漏洞已修复：成员恢复拒绝缺失/负数 quota，0/满额拒绝且状态/修订不变；`/tmp/pbac-membership-explicit-quota-r55-20261008.log` 实际 MySQL 配额、真实角色不变量和跨租户/全局身份边界 3 项通过。通用新增用户/租户存储守卫同样拒绝 null/负数/零 quota，并以差值计算避免加法溢出；`/tmp/pbac-explicit-resource-quota-r56-20261008.log` 4 项通过。测试正向 quota 均显式设置，不把 fixture 缺省视无限。
- 408 已完整编写的四个命令组件及原凭据锁验证与 HTTP 契约共 19 份源码隔离 javac r57 通过；仍未生产安装或真实 MySQL 命令/认证链验收，不表示该卡完成。

第145批接口契约补记：`/tmp/pbac-native-http-isolated-r60-20261008.log` 对408草稿控制器实际执行8项MockMvc验证，覆盖严格JSON类型、独立命令入口、当前作用域及强失效后回执；不代表生产SecurityFilterChain或408迁移已验收。`/tmp/pbac-identity-types-r62-20261008.log` 应用完整vue-tsc通过；`/tmp/pbac-profile-scope-ui-r63-20261008.log` HeaderBar与UserForm共12项通过。修复作用域字符串ID比较，作用域displayName编辑不再被旧共享身份只读行为限制；可空profile读取与写入DTO分开。408、407及存量转换仍实施中，69项映射缺口未减少，未切换主业务。

408期限契约补记：REQUEST允许authorityUntil小于原authenticationUntil，持久Session原证据与每次请求idle收紧区分；`/tmp/pbac-credential-context-r65-20261008.log` 5项隔离实际断言通过，含嵌套/线程清理、严格作用域、有限deadline及Java序列化，不代表JDBC/Redis真实存储完成。Document3草稿保留原authenticationUntil，交互委托expiresAt仍取当前请求/因素/来源期限最小值；AUTO显式consent单独保存。`/tmp/pbac-doc-contract-r64-20261008.log` 32份文档契约通过，启发式当前态漂移扫描current_truth_review=0，其他命中3项需按历史上下文审阅。

第145批身份/TOTP补记：`/tmp/pbac-user-scope-isolated-compile-r4-20261008.log` 14份最新408源隔离编译通过，`/tmp/pbac-user-scope-isolated-run-r4-20261008.log` UserController20项实际MockMvc/Session保存恢复/Java序列化断言通过，目标角色重载按原请求与目标期限最小值执行，持久token保留原canonical证明，details无密码材料；不代表生产filter或JDBC/Redis存储验收。TOTP前端退休旧prebind/bind-form/skip写入：`/tmp/pbac-native-totp-owner-ui-r67-20261008.log` API/Setting12项通过，`/tmp/pbac-native-totp-types-r68-20261008.log` 应用types通过；`/tmp/pbac-native-totp-ui-r3-20261008.log` TotpBind9项通过及`/tmp/pbac-native-totp-ui-types-r4-20261008.log` 完整types通过。显式setup才产生私密本地QR，当前actor/scope/version变化或过期立即清URI，activation/revoke强失效后登录；408后端仍未安装/真实启动，不能宣称全闭环。

第145批认证验证补记（继续实施，非闭环声明）：`/tmp/pbac-native-user-details-r72-20261008.log` 5 项真实自有 MySQL 原生作用域用户读取验证通过，`/tmp/pbac-native-user-details-unit-r73-20261008.log` 2 项必需依赖及作用域拒绝验证通过；该组使用最小诊断表，不是408迁移验收。`/tmp/pbac-native-identity-http-r77-20261008.log` 10 项实际 MockMvc 验证通过，区分原证据401、策略403、明确CAS冲突409，审计基础设施异常不伪装为冲突。`/tmp/pbac-factor-verification-r79-20261008.log` 8 项实际 MockMvc 与真实 SessionManager 验证通过：实际验证码端口返回的原始证明才可提升、原绝对期限保留、错误验证码或缺失 Session 原证明不能提升、严格JSON及旧控制写/跳过入口404。测试发现表单参数依赖编译参数名，草稿已显式指定@RequestParam名称。`/tmp/pbac-factor-redirect-r81-20261008.log` 3 项实际表单重定向验证通过，内部authorize保留、外站和协议相对路径回退根路径；测试不恢复旧bind/skip入口。以上408源与测试仍处暂存草稿，真实生产FilterChain、OAuth签发/刷新、JDBC/Redis Session及应用启动未全部验收，69项缺口未减少，主业务未切换。

408共享Session补记：`/tmp/pbac-original-session-r82-20261008.log` 两项实际存储验证通过，使用两个独立Spring Session JDBC仓库（自有随机MySQL库、真实schema-mysql.sql）及两个独立Redis仓库（专有临时Redis进程）。完整SecurityContext/认证token/原始Snapshot经过真实存储序列化保存恢复，原材料代际、VerificationOrigin、作用域和绝对期限不变，details无密码，错误主体/作用域读取拒绝；访问更新时间不修改原证据，另一仓库删除可见，SQL属性和专有Redis命名空间无残留，临时服务与自有数据库均清理。此项是实际共享存储能力验证，不是两个完整应用节点Cookie/CSRF/FilterChain验收；真实OAuth及408生产安装仍待完成。

第145批审计/整组编译补记：`/tmp/pbac-408-bulk-compile-r84-20261008.log` 最新114份canonical身份迁移草稿及实际审计源码隔离javac通过（排除演练/探针副本），不等于全reactor testCompile通过。`/tmp/pbac-audit-reactor-r85-20261008.log` 实际审计reactor compile BUILD SUCCESS；`/tmp/pbac-audit-tests-r86-20261008.log` AuthorizationAuditServiceTest 5项全部通过、零跳过，新增实际服务调用验证tenant-provision独立委托审计域可接受、未知域拒绝及flush基础设施失败不能返回成功。定向测试未代理真实事务，不能替代400实际Bean/数据库提交验证。

408原生认证补记：登录失败草稿不再写shared user失败次数/锁状态，native realm verifier独占材料失败窗口；请求局部失败处理器不共享可变redirect URL，失败审计不把未认证userId/provider当可信来源，不输出异常中的凭据或账号存在信息。`/tmp/pbac-login-failure-r87-20261008.log` 8项通过（含64并发独立redirect）；仍草稿待统一安装。119份canonical草稿及编号standalone强制当前凭据acceptance接线隔离编译r88通过。编号原生JWT准入增加current材料/策略/generation重验，不重铸VerificationOrigin。真实完整master+显式408演练`/tmp/pbac-native-jwt-admission-r90-20261008.log`前2项通过（实际密码verifier证明保存、材料代际/策略撤销拒绝），第3同秒强失效失败：183历史token_not_before列为DATETIME(0)，.800秒写入舍入下一秒，使.900秒真实proof predates cutoff。此失败未通过手工ALTER测试绕过；需正式前向迁移DATETIME(6)并重验，不能宣称编号认证完整验收。测试Jwt.builder仅表示decoder输出，未验证签名/完整TCP。

第145批原生凭据与真实签发补记（2026-10-08）：408 草稿将 `user_token_security_state.token_not_before` 正向提升为 DATETIME(6)，保留 UTC 语义和历史值；真实主 changelog 后执行实际408的同秒撤销场景通过 `/tmp/pbac-native-jwt-same-second-r94-20261008.log`。配置 Asia/Shanghai 的用户作用域加入/退出与租户到期边界6项通过 `/tmp/pbac-native-user-details-r95-20261008.log`，该组为最小诊断库，不代替生产迁移。必填依赖/错域前置2项通过 `/tmp/pbac-native-details-unit-r102-20261008.log`。

真实 Spring Authorization Server 授权码及刷新签发器、RSA 签名/解码、实际 JDBC 授权保存3项通过 `/tmp/pbac-native-oauth-issuer-r101-20261008.log`，覆盖轮换与原始期限、校验后保存前强制撤销拒绝、凭据代次撤销拒绝刷新并保持原授权证据。首轮发现 claims 的不可变 ListN 无法由受限 Jackson 3 授权映射器重载；生产草稿只将签发集合规范为 ArrayList/LinkedHashMap，未扩大多态类型白名单。该验证为完整主 changelog 加实际408的显式预演，当前权限投影是独立 SQL 测试端口；客户端已认证对象为测试入口，未验证 HTTP 客户端认证、实际生产角色解析器或集群接线。作用域隔离用例只改变当前路由上下文，不能外推为新作用域重新认证的完整验收。

UserController 草稿移除兼容构造和可选字段注入，唯一10参构造的21项测试通过 `/tmp/pbac-user-mandatory-run-r1-20261008.log`。源码批量编译通过 `/tmp/pbac-native-oauth-issuer-compile-r101-20261008.log`；上述408/411/412草稿尚未作为完整生产批次安装，69项映射缺口及全范围切换状态没有因此关闭。

真实签发补强：`/tmp/pbac-native-oauth-issuer-r104-20261008.log` 三项再次通过。作用域隔离现使用实际 `JdbcCredentialRealmVerifier.verifyPassword` 和 `JdbcActiveScopeCredentialAcceptance`，验证目标 B 的成员资格、配置及凭据，安装返回原证明并创建独立 B 授权；随后原 A 刷新仍签发 A，当前 B 路由被恢复，旧刷新令牌重放被拒绝。该证据替代 r101 仅变更路由上下文的有限场景，仍不外推实际 HTTP/集群切换。

精度迁移完整复验：`/tmp/pbac-native-jwt-all-r105-20261008.log` 实际主 changelog 加408预演的3项全部通过，覆盖有效当前凭据、材料代次/策略撤销拒绝、同秒强制撤销旧证明拒绝与实际重新验证新 Origin 放行；不再仅以 r90 前两项和 r94 单项累计作完整结果。JWT 在该组表示解码器已验证输出，签名证据来自 r104 真实签发器，HTTP/生产完整认证链仍另行验收。

最新身份HTTP草稿复验：原生命令JSON入口10项与安全表单跳转3项在最新必填端口上通过 r107；`/tmp/pbac-factor-verification-r108-20261008.log` 9项通过，新增当前请求 authorityUntil 短于 canonical Session 180秒的验证，TOTP校验使用短期限，成功后 Session 保留原绝对认证期限，避免把空闲截止写成新的登录真相。均为实际 MockMvc/SessionManager 与显式可信端口替身，不代表最终 SecurityFilterChain。

工作流原生入驻真实审计事务：`/tmp/pbac-workflow-actual-audit-r116-20261008.log` 3项通过，实际Camunda引擎、同一EMF的AuthorizationAuditLog仓库、同一JpaTransactionManager及生产AuthorizationAuditService的Spring MANDATORY代理。验证原审批actor/scope持久保存、真实审计INSERT触发器失败时租户/凭据消耗/策略/引擎整体回滚且原命令重试成功、无所属事务拒绝审计。原独立决策writer明确不可用于该业务审计。父fixture是最小领域库，实际025b/133/183/408/081/400迁移范围，408路径使用明确打印的独立预演helper；非完整master/应用启动/集群验收。canonical helper仍要求正式408源路径；未增加隐式fallback。

当前用户投影补强：`/tmp/pbac-user-projection-r119-20261008.log` 22项通过，原必填构造/作用域切换21项保持通过，新增内部 `VERIFIED_CREDENTIAL:` 证明标记不进入返回 authorities/permissions 的合同。UserController已加入实际原生异常Advice作用域，凭据拒绝/JSON非法仍走typed4xx，基础设施错误不吞为成功。草稿未生产安装，真实FilterChain另行验收。

工作流完整命令身份负向验证：`/tmp/pbac-workflow-domain-identity-r118-20261008.log` 3项通过，实际持久请求与实际Camunda定义/实例中，资产、角色治理及租户命令错 definitionId/instanceId 均在授权端口或审计写入前拒绝；领域和引擎未被变更。使用最新实际三个Adapter源码，非替身声明。最小领域fixture加显式408预演，不能外推最终PDP成功路径或全master/集群验收。文档当前态启发式守卫 r120 exit0，仍报告需人工辨别的历史/语境命中，非整套文档全绿证明。


### 2026-10-09 统一仓库安装与 reactor 验证（尚未切换）

408 身份/原凭据来源及 411/412 载体、413 工作流取消/审批拒绝由各 owner 按精确清单安装，保留逐文件受限备份与摘要。413 共享审计/HTTP 元数据仅合并必要变更；其真实主安全链到最终 PEP 七场景、真实取消八场景及 JPA 拒绝 flush 场景已通过私有验收。随后 master 正式 include 408/411/412/413；此登记不代替新增 master 的真实 SpringLiquibase/应用启动验证。

- 首轮完整 reactor 编译发现跨 IAM 模块旧 `TenantInitialAdminProvisioningAdapter` 仍依赖已退役桥 writer；退休无消费者的旧 adapter/port，保留原生 400 初始化链。第二轮 **77 模块主源码编译通过**，日志 `/tmp/pbac-unified-reactor-compile-r2-20261009.log`。未运行主应用/未部署集群。
- 完整测试源码编译首轮发现 IAM JPA 新 MySQL 夹具缺少 Security crypto 与 AssertJ 显式测试依赖；补齐 BOM 管理的 test 依赖后，第二轮 **77 模块 testCompile 通过** `/tmp/pbac-unified-reactor-testcompile-r2-20261009.log`。
- 调度无业务消费者的旧 `SchedulingAccessGuard`、注册 Bean 和旧通配 UI 导出退役；平台调度链/任务/实例日志/运行历史分别消费精确平台动作投影。页面投影撤销时卸载旧内容，旧 `scheduling:*`、入口权限及租户动作不推导平台标签。独立标签门禁 **17 项通过** `/tmp/pbac-scheduling-platform-tabs-20261009.log`。
- 广域调度页面回归首轮发现旧 coarse 权限、数值 ID 断言及自动调度未选择有限期限等过时夹具。修正为独立动作、字符串稳定 ID、有限本地时间期限和新确认标题 slot；相关三页面 **43 项通过** `/tmp/pbac-scheduling-ui-unified-r3-20261009.log`，另外三页面/标签在 r2 中通过。非完整浏览器/集群证据。
- 授权转换工具全套 **83 项通过** `/tmp/pbac-conversion-all-20261009.log`；本机真实随机自有库快照稳定/撤权/删除检查及清理通过 `/tmp/pbac-authority-snapshot-mysql-20261009.log`。首次沙箱数据库连接失败、升级权限后复验通过；未采集新业务关系或写集群授权。
- 导出共享批量 resolver 与持久委托 one-pass facts 校验已落仓库，保留原始 Doc3/realm/strong 验证和逐 claim 双 PDP，缺 adapter 能力拒绝；实际 64×9字段×2sheet 三次发布通过，SQL 从 4230 降至 1085，仅为小样本阶段容量。最大容量、manifest 不可变证明、完整 407/414 安装和验收仍未闭合。

受限正式转换包仍有 69 项缺口。上述仓库安装/编译不意味着 14 卡完成、全入口清零或主业务切换；新增 master/full-app、存量转换及 standard_cluster 完整验收继续执行。

统一定向 Maven 复验补记：实际 master 包含 408/411/412/413，身份命令12、TOTP9、JWT准入3、真实OAuth签发3均通过；用户22、作用域过滤56、真实主安全链12、调度装配2、取消协议4均通过。Boot 汇总123项中12个错误均为取消 MySQL 夹具读取125迁移文件时依赖仓库根工作目录，零断言失败；已改为读取正式 classpath 资源，等待干净构建后复验，不能将本批声明整体通过。日志 `/tmp/pbac-unified-native-gate-20261009.log`。

全前端 workspace 类型检查第三轮通过 `/tmp/pbac-unified-ui-typecheck-r3-20261009.log`；前两轮发现取消 UI 安装到旧目录及旧 API 测试调用，已归位真实 workflow UI 模块并改为完整取消命令。无业务消费者的旧 DataScope 注解、线程上下文、切面、默认 SELF resolver 和 JPA specification 已退休；旧授权关系表暂保留作存量转换证据。规则源、入口与历史扩面指南同步，规则生成和校验通过，仍须 clean 构建确保退休 class 不进入制品。

干净构建与取消复验：初次 clean 已暴露最后一处退休 DataScope 测试 import，移除后全77模块 testCompile 通过 `/tmp/pbac-unified-clean-testcompile-r2-20261009.log`。随后取消真实主安全链7、原生SQL17、协议4共 **28项全部通过、零跳过** `/tmp/pbac-workflow-unified-clean-gate-20261009.log`，此前12个资源路径错误已闭合。安装后UI取消页面/API另有14项通过 `/tmp/pbac-workflow-installed-ui-20261009.log`。

原生自举最终真实验证 `/tmp/pbac-bootstrap-fullmaster-r166.log` 通过并清理自有随机库；正式入口 `scripts/platform/verify-native-authentication-bootstrap.sh`。原两个自举入口现采用原生精确 realm/policy，覆盖跨域拒绝、实际密码/TOTP、会员保留、同UUID冲突、策略禁用回滚、零业务角色/授权/载体增量。该证据不替代存量业务授权转换及集群启动。

真实整应用库存验收（2026-10-09）：正式主配置、e2e数据源、工作流启用、引擎job关闭；仅随机自有MySQL库预置当前解析引擎官方schema，应用schema自动变更关闭。完整SpringLiquibase及真实TinyPlatformBootApplication启动后 `ApiEndpointControllerMappingDriftIT#exportRuntimePbacEntryInventory` **通过** `/tmp/pbac-actual-app-workflow-inventory-r4-20261009.log`，finally清库。前三次分别发现事务final类代理、缺引擎schema和测试极简配置遮蔽主配置；修复真实代理类、显式自有引擎DDL、显式加载正式主配置后重验，不通过关闭事务或填虚假policy绕过。

真实Registry为355动作，MVC399、PBAC HTTP匹配368、PreAuthorize0；完整typed attribute schemas单独导出，保留简单catalog格式，受限副本 `deploy/standard_cluster/.local/pbac/pbac-operation-{catalog,schemas}-workflow-20261009.json`。未匹配31中仍含待迁移Demo/Export/Avatar，TOTP activation探针错误使用数值而非UUID已修待下批复验，其余公开/认证专用边界仍逐入口审查。库存不替代最终PEP与集群验收。DDD前向边界门禁通过 `/tmp/pbac-ddd-unified-r5-20261009.log`，租户workflow提交实现已移到真正workflow模块并经整App接线；生产UI构建通过 `/tmp/pbac-unified-ui-build-r2-20261009.log`，首轮PATH缺npm已修，Node22.19低于package声明范围需最终匹配版本验收。目标文档退休链接同步后PBAC文档契约通过 `/tmp/pbac-doc-contract-r2-20261009.log`。

工作流六族统一仓库复验 **25项通过** `/tmp/pbac-workflow-six-family-unified-20261009.log`：六族18、复合授权原来源条件持久化/撤销4、较宽RESOURCE条件拒绝2、真实RESTORE1，实际引擎END/同事务审计与业务效果；owned最小领域夹具，不替代全master或HTTP。

调度转换补充（2026-10-09）：旧运行控制仅允许DAG及图内节点，不能将其转为独立任务execute TRUE。原生图委托改为 `graph-task:<version>:<task>` 完整图上下文，任务/发布图摘要同时绑定，phase-local图解析仅在当前持锁事务复用；实际派生必须同version/task/图关系，不能将图父委托用于独立任务。单独原生 `task:<id>` 仍表示明确独立任务授权，图派生不兼容旧无上下文父claim。实际用户grant可限制 `NOT(RESOURCE.chain_id == "0")`，缺事实保持UNKNOWN拒绝。调度SQL新增范围正反/撤权及既有派发重试、停止、恢复 **5项通过** `/tmp/pbac-scheduling-context-unified-r3-20261009.log`。前两轮失败分别是严格TEXT禁止空字面量和过时测试仅构造裸FactorGrantedAuthority；改为非空0条件及显式owned原签发器的realm proof+同一verifiedAt，未弱化生产原来源/强状态校验。原受控测试issuer也改为初始化强状态后取验证时刻，禁止回填为更早因子。

前端运行版本复验（2026-10-09）：使用 bundled Node 24.19.0（满足仓库 engines）完整 UI Vite 构建通过 `/tmp/pbac-unified-ui-node24-build-20261009.log`；类型检查首轮遇到 numbering 包构建同时重写 dist 声明，改为先完成 numbering 完整构建与真实页面渲染验证 `/tmp/pbac-numbering-ui-build-node24-20261009.log`，再顺序执行全 UI 类型检查，第二轮通过 `/tmp/pbac-unified-ui-node24-types-r2-20261009.log`。该证据覆盖当前已安装代码，不包含仍在私有目录的 407/414/416。

导航转换依据补采（2026-10-09）：`snapshot-pbac-navigation.py` 在一个只读一致性事务内导出 menu、完整分组/否定 requirements 及 permission 定义；33/40/187 行，受限本机快照目录0700、文件0600，摘要 `205296bcb1fed5f48a1f4f1702a2e8ffd2e1ca38a1b5445351a2def93910db69`。仅用于明确有限菜单范围的语义审查，未转换、未冻结业务写入、未切换；正式转换前必须重新采集并校验漂移。

统一制品与集群组件复验（2026-10-09）：77模块 `package -DskipTests` 通过 `/tmp/pbac-unified-package-20261009.log`，该命令本身不提供测试成功结论。修复集群探针只收集旧模块及 Boot JAR 内旧一方实现的问题：递归当前根POM全部已编译模块、重复类拒绝、排除全部内置tiny-* JAR；显式原生来源条件由生产reader读取并解码，不回退TRUE。MFA双JVM序列化使用仅供序列化的fixture并保留原认证证明，不是登录成功证据。实际standard_cluster两节点来源撤权、策略撤权、消费重启、断网拒绝与恢复均通过 `/tmp/pbac-current-reactor-cluster-components-20261009.log`，finally自有Pod/Secret/database/user清理通过；载荷摘要 `902c17f8df2d2aa1a37d7825df34b4f825cb561cef8ca494979d462a29766434`。该范围仍是隔离组件验收，不是业务部署切换。

完整应用第二次验收（2026-10-09）：严格新鲜Surefire报告及catalog/schema/HTTP工件门禁实际运行通过 `/tmp/pbac-actual-app-workflow-inventory-r5-20261009.log`，完整SpringLiquibase和Camunda引擎启动、真实SecurityFilterChain准入矩阵执行，临时库清理通过。355动作/399MVC/369HTTP匹配/业务PreAuthorize0，新增匹配为TOTP enrollment UUID正确物化，未修改该端点授权。catalog/schema摘要保持上一轮一致；HTTP清单摘要 `a06097eb87f9fa5a800290f03c01278fef965437ca03a9ae9ee97ba03bac31b0`。还不覆盖407/414/416私有批次、内部/消息/定时入口或最终主业务切换。

完整领域回归与前向夹具修复（2026-10-09）：`PlatformApprovalPbacExecutionMySqlIT` 全481项执行428通过、19失败、34错误、零跳过，日志 `/tmp/pbac-unified-all-domain-mysql-20261009.log`。失败包括原生作用域档案表缺失、裸TOTP没有原realm证明、旧隐式无限制grant预期、未接持久调度委托及原生凭据拒绝类型变化；不得将本轮表述为全绿。补齐独立原生scope profile测试数据、固定原始PASSWORD+TOTP证明，并将原隐式grant正向夹具改为有限撤销/审计事务验证，保留隐式新增grant拒绝断言；生产校验未弱化。定向36项（组织/任职、角色绑定变更及用户查询）全部通过、零跳过 `/tmp/pbac-native-fixture-focused-r2-20261009.log`。其余调度、编号原委托接线和最终全481复验仍在推进，407/414/416及主业务切换不在此证据范围。

编号原生定时发布实际闭合补丁（417，2026-10-09）：发现仅记录requested_by并重新读取当前grant不能提供原始Worker委托。已将提交/执行接到真实DelegationAuthority：提交在同事务捕获固定版本/定义/元素/租户/提交者/发布时间及原始来源；发布时间必须位于原交互认证期限内，不自动续期或提升为AUTO_SCHEDULE。Worker通过持久Doc3一次重验原用户、原strong/realm、当前workload及当前策略，使用原选定来源，原租约/输入hash/1s来源期限参与最终原子发布与完成；不依赖ambient登录。417真实Liquibase首轮发现FK ascii字符集差异，修正后编号14项及生产时钟组织查询1项共15通过、零跳过 `/tmp/pbac-native-numbering-publication-r5-20261009.log`。新增ABA重授、版本篡改、workload撤权、strong重置、不可变授权行正反场景均通过。原模块编译发现不应依赖OAuth server Document实现，改为仅消费store已验证的端口Proof投影；未添加反向依赖。组织真实时钟100/1000行各5样本median38/63ms、max59/71ms，持久审计10条。417已正式include，完整master/实际App启动尚须本批后续验证；不替代集群部署。

417正式完整应用验收（2026-10-09）：`verify_runtime_inventory_mysql.py --workflow` 对包含417正式include的完整master实际执行SpringLiquibase与真正Boot/Camunda启动，通过 `/tmp/pbac-actual-app-numbering417-inventory-r6-20261009.log`，严格新鲜库存报告/工件门禁及finally自有库清理通过。动作注册目录不变，新增编号定时Resolver由真实DelegationAuthority发现；未匹配库存仍待407/414/416安装，不能宣称全PEP闭合。规则源93及AGENTS已补充原始持久委托与交互期限约束，生成与校验通过 `/tmp/pbac-numbering417-rule-{build,validate}-20261009.log`。


完整领域回归与实际接线补齐（2026-10-09）：统一486场景真实MySQL回归 `/tmp/pbac-unified-all-domain-mysql-r2-20261009.log` 为484通过、1失败、1错误、零跳过，不能记整体验收通过。已修正历史编号委托缺原主体时抛空指针为明确AccessDenied，成员修订列改走真实361迁移而非手工添加；共享撤权夹具接入真实持久自动调度授权，继续修复生成列建库差异。原生作用域切换/目标域再认证从旧ApiEndpointRequirementFilter精确POST路径退出，真实controller原始REQUEST/目标realm/强失效及CSRF检查保留。实际DefaultSecurityConfig 13项全部通过 `/tmp/pbac-native-final-three-boundaries-r1-20261009.log`，包含旧requirements明确DENIED仍按原生目标准入处理，并非虚设PBAC动作。真实WorkloadCredentialAuthenticator配置补入numbering-publication-worker及demo-generator的独立显式property；尚待本批配置测试与最终部署显式注册。standard_cluster验证打包器改为完整当前迁移资源树及boot/pbac必要测试辅助类，仍强制完整成功fixture报告，未执行新版集群业务验收。


原生安全链及共享撤权修正复验（2026-10-09）：`/tmp/pbac-native-final-three-boundaries-r9-20261009.log` **17/17通过、零跳过**。包括实际DefaultSecurityConfig安全链13项、明确独立Worker凭据配置2项、历史编号无原主体拒绝及完整共享撤权2项。共享场景接真实调度持久委托、原生强身份/来源及用户-workload双裁决；先正式361成员revision、387执行租约、390图委托再执行，两个scope显式独立有限grant和policyID，回执及撤权不再期望未授权add24。此前r1–r8各夹具建库/生成列/外键/重复策略/旧grant预期失败均未计成功；完整486重新运行 `/tmp/pbac-unified-all-domain-mysql-r3-20261009.log`，此时仍不能记完整领域门禁通过。


实际业务库绑定纠正（2026-10-09）：部署准备只读核对实际standard_cluster Deployment tiny-platform 2副本、image local-20260921-mysql-1，其SPRING_DATASOURCE_URL连接 **tiny_web**。此前snapshot工具硬编码tiny_platform，旧205RP/69权限及旧33menu/371API等转换覆盖仅为历史非目标证据，不能计为真实业务库迁移，不能替换database字段继续apply；没有执行业务授权转换。已新增business_database.py从真实Deployment解析数据库/namespace/UID/SQLhost并拒绝旧库、Secret引用、错误transport及缺失身份；6项自动测试通过，resourceVersion记录但不假作权限版本。actual authority/carrier/policy快照均新建0700目录下0600受限文件，不覆盖旧快照。真实tiny_web carrier snapshot carrier-authority-9917899e4a1f4147a015876ff0ec48db.json SHA05776b589d63e4f3767afc0b1516a629f37abb150e82e09e081cad1f11ffa719：380menu/104menuReq/357permission/158UI/992API/158UIReq/1053APIReq。真实authority新快照417RP/357permission/31role/12assignment/29hierarchy/7dataScope/7membership/user_unit0，仍须重新按原ID/原条件/原父链及最终目录完整审核。实际policy_head epoch0，无release，首次正式受治理发布属于切换前置；旧tiny_platform缺表结论不适用于实际业务库。各ownedMySQL/Maven/安全链测试结果独立有效，但不替代这一实际源转换门禁。


编号最终租户类型复验与原生浏览器确认装配（2026-10-09）：完整486项r3为479通过/4失败/3错误/零跳过，7项均因编号持久租户ID的字符串被补丁按Number读取。已改为只接受服务端存储的规范正整数字符串并严格Long边界检查，不从环境或请求推定；编号定时/历史/委托12项全部通过 `/tmp/pbac-numbering-origin-canonical-tenant-r1-20261009.log`，尚须共同安装后的全486轮复验。416头像/配额38文件已安装，10共享文件精准合并、5个旧运行类型/测试退休，受限可回滚receipt `/tmp/pbac-avatar416-install-backup/receipt.json`；根安全链/filter/catalog/admission精准接线备份 `/tmp/pbac-avatar416-root-wiring-backup-20261009/receipt.json`。没有仅凭文档或独立manager宣称实际最终应用PEP已验收。

407 HTTP准备/提交前向协议（2026-10-09）：prepare信封完整请求+UUID+明确expectedActorId/expectedScopeType/expectedScopeId；commit仅opaque previewId/commandId，旧全量请求提交拒绝，不自动重取授权或续期。SUBMIT仍为同14个动作，HTTP新增prepare/commit点，不新增角色授予。11项真实standalone MVC/异步输出契约全部通过 `/tmp/pbac-export407-prepared-http-r3.log`；24项真实Vue页面测试通过 `/tmp/pbac-export407-prepared-ui-r2.log`，包含同permissionsVersion身份切换在prepare后阻断commit、卸载/迟到响应、返回身份和作用域匹配；Vue类型检查通过 `/tmp/pbac-export407-prepared-ui-types-r1.log`。HTTP/UI源暂在受限draft清单待407完整后端同批安装，未部署。首版明确10000总行/250000值单元格容量界限；dispatch owned实际10000行×9完整COMMITTED为19.376秒，414实际10000行生成/每CREATE审计/最终全范围校验COMMITTED为53.545秒；此为有界功能容量证据，不代替standard_cluster冷热p95/p99、风暴及多节点验收。

### 2026-10-09 407/414 精确主树装配及示例授权入口退休（非全量切换）

- 根对冻结 source/target SHA 核对后安装 407 的 8 个 HTTP/API/页面文件与 414 普通命令的 15 个文件；人员页仅导出片段另行精确 graft，原 13 项行为保留，新 5 项导出验证通过。受限安装回执：`/tmp/pbac-export407-root-install-20261009/receipt.json`、`/tmp/pbac-export414-ordinary-install-20261009/receipt.json`、`/tmp/pbac-export407-user-install/receipt.json`。
- 414 原生 list/read/生成状态及 prepare/commit 五类命令的精确路由已加入实际 SecurityFilterChain、入口元数据和测试预期；入口仅验证当前 REQUEST 身份/作用域/期限，最终业务 PEP 仍执行当前策略与原始来源。407 与 414 独立 HTTP 准入各 6 项通过，日志 `/tmp/pbac-export407-prepared-admission-r2.log`、`/tmp/pbac-export414-native-admission-r1-20261009.log`。这是独立准入验证，不能代替完整链或最终 App 验收。407 初次隔离测试因 private classpath 中旧 Snapshot 参数顺序失败，按当前源码编译复验通过；未放宽生产 Snapshot 约束。
- 默认关闭、可由 `tiny.oauth.sample-messages-enabled=true` 恢复的 MessagesController 三条示例路由已退休，同时删除直接字符串镜像测试；Index 保留。DDD 门禁改为禁止恢复该示例授权入口。备份 `/tmp/pbac-oauth-sample-retirement-20261009/receipt.json`，边界验证 `/tmp/pbac-forward-boundaries-r4-20261009.log` 通过。
- 407/414 后端技术终态、持久任务和最终配置仍须同批装配及验证；当前未发布新业务应用、未转换实际 tiny_web 的 417 条角色权限关系，未闭合全部 14 卡。


2026-10-09 最终组合回归补充（运行态仍未切换）：78模块真实 reactor testCompile 通过，日志 `/tmp/pbac-final-native-reactor-testcompile-r9-20261009.log`。真实应用授权回归 `/tmp/pbac-final-native-app-pep-r1-20261009.log` 中，核心数据库488项为482通过/6错误/0跳过；独立目录、HTTP控制器和真实SecurityFilterChain的39项通过。6项错误首先暴露单表DDL夹具提取误拼，修正后定向复跑又暴露旧 `export_task` 查询消费；不得以夹具修复代替该原生消费链的退役。

导出首版统一上限为4工作表、128字段、10000总行、250000值单元格；旧32/1024及8/256宽头部只保留为失败/限制证据。407/414/416预览容量改为只统计未过期、未消费的记录，保留原UUID墓碑，原授权、绝对期限和回执重试约束不变；5文件SHA核对安装收据 `/tmp/pbac-final-capacity-delta-install-20261009/receipt.json`。414实际10000行在组合回归中有64行批次超过1秒来源新鲜度而安全回滚，尚不能把旧独立容量通过当作当前组合通过，继续收紧批次后实测。

租户创建向导恢复基础信息、初始化策略、初始管理员、确认四步；仍使用真实原生6字段预览与opaque提交，审批提交后结果不自动关闭。37项相关UI测试通过 `/tmp/pbac-native-tenant-wizard-r3.log`，当前全量类型检查通过 `/tmp/pbac-final-native-ui-types-r3-20261009.log`。实际应用清单验证器改为每轮显式分配唯一0700 staging/scratch目录并清理，仅作用于该轮自有文件和随机库；尚未产生本轮实际应用403目录证据。


2026-10-09 真实应用组合启动：`/tmp/pbac-final-native-actual-app-inventory-r3-20261009.log` SUCCESS，工作流启用，实际Registry406操作、406属性Schema；Spring MVC及真实HTTP接线探针记录403入口。正式受限清单为 `.local/pbac/pbac-operation-catalog-actual-app-20261009-r3.json`、同轮schemas/http-entrypoints。下载路径 `{taskId}` 的清单物化仍需改为UUID后复跑，不能将当前403初始探针数外推为所有下载业务PEP已验收。失败轮r1为macOS临时目录非规范路径，r2为主配置仍使用旧200/1024行writer缓冲；已改唯一0700真实路径及64行缓冲，并移除旧闲置导出并发/100000行配置。

前端类型证据更正：默认 `vue-tsc --noEmit` 在根 `files=[]` 时不能证明app检查。真正 `vue-tsc --build` 已通过 `/tmp/pbac-final-native-ui-types-build-r1-20261009.log`，独立向导再验build通过。完整UI第二轮1053项为1050通过/3失败，唯一独立向导测试尚按单页预检操作；已按四步补真实交互，3项定向通过，仍须全量最终再验。

真实JPA补充：首轮407真实审计发现 `logNativeExportMutation` 向JSON列写非JSON字符串，已改为mapper编码的jobId/event/detail对象；不能用历史SQL consumer回调证据掩盖该失败。414真实JPA决策、变更、缺事务与故障回滚5项通过 `/tmp/pbac-final-native-forward-jpa-r2-20261009.log`；407四项、32行生成完整执行和其他最终门禁该轮仍在验证，主业务未切换。


### 2026-10-09 原生导出、生成和导航的实际复验

- 当前原生导出真实 JPA 审计 4 项全部通过，平台自有行 SQL/PDP 一致性与共享撤权各 1 项通过：`/tmp/pbac-final-native-forward-jpa-r3-20261009.log`。修复审计 JSON 列写入必须为对象，决策、变更、发布故障均回滚；未弱化事务或伪造技术主体为用户。
- 生成协议固定 `native-demo-generation-v2-32-row-batches`，32 行批次的 10000 行任务真实 COMMITTED，77481ms：`/tmp/pbac-final-native-forward-jpa-r2-20261009.log`。原始身份、来源、交互期限不续期；旧批次协议不兼容。该功能容量结果不代替集群性能预算验收。
- 前端 159 文件 / 1053 项全部通过：`/tmp/pbac-final-native-ui-all-r3-20261009.log`。真正 `vue-tsc --build` 和 Vite 生产构建通过：`/tmp/pbac-final-native-ui-types-build-r1-20261009.log`、`/tmp/pbac-final-native-ui-build-r2-20261009.log`。此前默认空 files 的 --noEmit 不能视为类型验收；构建 r1 缺 npm 是环境失败，r2 使用 Node24 和明确 npm 路径成功。
- 导航祖先目录使用服务器派生 STRUCTURAL_ANCESTOR，仅从当前真实允许业务子菜单闭包派生；保持原 requirements，官方 PDP 显式 DENY/未知事实/平台约束阻断，不新增目录业务许可和角色授权。3 项真实自有 MySQL 验证通过、零跳过：`/tmp/pbac-final-structural-mysql-r1-20261009.log`；涵盖撤权整支消失、显式拒绝、隐藏父节点及审计失败。尚须最终业务 HTTP 与集群验证。
- 正式实际应用 r5 通过完整 SpringLiquibase、Camunda、真实 SecurityFilterChain 准入矩阵：`/tmp/pbac-final-native-actual-app-inventory-r5-20261009.log`，406 动作/schema、403 MVC。每条路由新增 TENANT / PLATFORM 独立运行时 resolver + 原 REQUEST scope admission 绑定，错误作用域为 null；顶层默认 action 仅诊断，不作为转换依据。正式受限工件 `deploy/standard_cluster/.local/pbac/pbac-{operation-catalog,operation-schemas,http-entrypoints}-actual-app-20261009-r5.json`。
- 上述证据对应当前工作树与具体制品，不是已提交 HEAD 全绿声明；完整领域、载体转换、首次策略发布及 standard_cluster 主业务切换仍须闭合。


r5 库存准入夹具限制（2026-10-09，必须保留）：双作用域探针和已有安全链比较曾用字符串主体 `"7"`，而原生身份/头像/导出/生成 manager 必须解析稳定 SecurityUser/JWT 用户 ID，因此这些合法入口被双方一致拒绝，r5 原生入口 byScope=null 不能作为能力缺失、接口退休或授权转换依据。已改为具有稳定 userId 的 SecurityUser、精确原 REQUEST proof，并新增每个注册入口至少一个正向作用域断言；须以之后真实应用执行工件替代这些绑定。r5 完整启动/Liquibase及注册目录证据独立有效，不能外推为原生入口正向准入全覆盖。

完整领域回归已执行 488/488 通过、零失败/错误/跳过（`/tmp/pbac-final-native-full-business-r2-20261009.log`），包含专属平台 DRAIN 动作、跨作用域拒绝、修订冲突与撤权；同轮 414 生成 11/11 通过，但此时仍为 v2 单 JVM 格式，不能覆盖随后发现的 Map.of 跨 JVM哈希不确定性。v3 确定性格式和最终双节点证据须另外闭合。


### 2026-10-09 确定性生成与旧 HTTP 兜底退役复验

- 生成格式现为 `native-demo-generation-v3-canonical-32-row-batches`，递归稳定排序字符串对象键，保持列表顺序及数值类型；不兼容或重新盖章旧格式。完整当前 master（含 420）真实 Liquibase 生成回归 11/11 通过：`/tmp/pbac-final-native-v3-generation-r1-20261009.log`。两个独立本机 JVM 的来源撤权、强失效及哈希一致性通过；真实 standard_cluster 双节点验收仍在执行，不能用本机证据替代。
- 完整领域同轮原生导出另有 48/48 通过；该轮合计 547/547（488 领域、48 导出、11 当时 v2 生成），零失败、错误和跳过。v3 的后续 11 项独立记录，不混算历史格式证据。
- 实际应用 r6 使用稳定 SecurityUser 与逐注册入口正向准入断言，406 动作/schema、403 MVC：`/tmp/pbac-final-native-actual-app-inventory-r6-20261009.log`。受限 r6 JSON 替代 r5 的双作用域绑定；HTTP 准入不能替代最终对象 PEP。
- 正式退役旧 `ApiEndpointRequirementFilter`、其专用 ResourceService/Impl、CarrierPermissionRequirementEvaluator；未知业务默认 denyAll，认证基础设施严格匹配方法/路径，并使用官方 authenticated 排除匿名。正式 Maven 29/29 通过（14 认证矩阵、7 取消安全链、5 准入规则、3 协议）：`/tmp/pbac-final-native-http-retirement-maven-r2-20261009.log`。r1 的两个退役类无用测试 import 导致编译失败，修正后 r2 构建成功；不抹去失败记录。完整应用接线须以随后的 r7 实跑另证。
- 主业务数据库转换、五类工作负载注册、首次策略发布和集群主业务切换尚未执行；上述通过结果不代表 14 项全部闭环。

正式应用 r7 在旧 HTTP 兜底退役后通过完整 SpringLiquibase（含 420）、实际 Camunda 与逐 MVC 双作用域安全链矩阵，临时库清理通过：`/tmp/pbac-final-native-actual-app-inventory-r7-20261009.log`。403 MVC / 406 动作与 schema 的新受限工件保存为 `deploy/standard_cluster/.local/pbac/pbac-{http-entrypoints,operation-catalog,operation-schemas}-actual-app-20261009-r7.json`，权限 0600。此为实际接线证据，仍不代替主业务转换与最终对象/多节点验收。


离线工作负载维护入口已在工作树提供 `scripts/platform/pbac/workloads/register_workloads_maintenance.py`，使用单真实 JDBC 连接、仅审计实体的 EMF 和同一 JpaTransactionManager，不启动应用或 Worker。私有真实库 4 项通过（仅 081/279/389 小型初始化，尚不外推完整主库）；覆盖五主体/98 授权、JPA 审计触发器失败、第五项重复及提交围栏漂移整批回滚。真实运行身份 userId 为 null，策略 head0 不发布。完整 master、真实冻结及主业务注册仍须另外验收。安装审计在 `/tmp/pbac-workload-maintenance-cli-install-20261009/receipt.json`。

DDD 边界门禁修正已迁移模块的实际扫描目录，要求有效根目录存在，避免缺失路径空扫描后 PASS；真实工作树 r2 通过且无 missing-path 告警：`/tmp/pbac-final-native-http-retirement-ddd-r2-20261009.log`。文档契约 32 份通过。

上述工作负载注册随后已在完整当前 master（含 407/414/415/416/418/420）和正式 r7 schema 下重复执行同单连接 4 项，全部通过，owned 库清理完成：`/tmp/pbac-workload-maintenance-cli/fullmaster-owned-r3.log`。实际 469 changesets 执行、472 总计。维护运行包冻结 318 依赖 JAR 与 2405 主代码 class，每文件内容 SHA 和精确集合校验，排除测试 class 与配置资源；启动器不再仅绑定 classpath 路径字符串。真实 standard_cluster 注册/首策略发布仍未执行。


### 2026-10-09 standard_cluster 原生导出与生成双节点验收

真实两节点 407/414 执行链四场景全部通过，测试 Pod、两种 Secret、自有数据库及临时账号清理通过，脚本退出 0：`/tmp/pbac-final-native-export-generation-crossnode-r7-20261009.log`。测试负载 SHA256 `f861a64e36704e6402b68ae3bf2e915cc19613e02aa88a07bd07f48e86403008`；当前脚本 SHA256 `73c8a32823567335e21e373b910303f78f58c9d3893048f6bd013b6be7ca4ba7`。

A 保留原始提交认证；B 从共享数据库验证持久 Doc3 执行，不签发新 REQUEST 或重签原任务。A 读取 B 发布的产物；A 撤销来源或强制失效后，B 拒绝下一任务。生成另验证固定物理 epoch，跨 JVM 规范摘要一致。数据库由独立维护 Pod 按真实 master 初始化，A/B 保持受限账号，未改全局 binlog 或移除不可变审计触发器。

此前 r3 的触发器创建权限失败、r4 的文件属主校验失败、r5 的 OS 名称捕获重复输出、r6 的测试完成文件复用竞态均保留，修正测试初始化/镜像账户/脚本后 r7 通过。生产 Containerfile 已定义 UID/GID10001 的真实 tiny 账户，实际目标新镜像仍须重建验证；安全属主/0700/0600 校验未放宽。本证据限定持久 Worker 执行、产物读取及远程撤权，不外推完整业务 HTTP、JPA、多租户压力或主业务切换。


### 2026-10-09 载体写入归属与完整应用接线补强

载体 API 写入已接入必须提供的 `CarrierHttpBindingOwnership`，创建、更新前后身份、删除/批量删除与 requirements 修改均检查实际 MVC 方法/模板、当前作用域和代码拥有的业务绑定。认证协议、未知路径和错误作用域拒绝；元数据编辑者不需要取得目标业务最终执行权限。官方 59 组 resolver/manager 由生产 `PbacHttpBindingCatalog` 提供，验收引用同一目录。7 项真实自有库回归及 29 项认证/实际安全链测试全部通过，零失败、错误和跳过：`/tmp/pbac-final-carrier-ownership-maven-r1-20261009.log`。

完整应用 r10 暴露两个测试夹具嵌套 Controller 被扫描后与真实路由重复；这是定向测试无法发现的组合问题，r10 失败证据保留。移除夹具组件注解，仅在领域测试显式注册 mapping，完整应用重跑另行记账。上述 36 项通过不外推完整应用启动通过。

真实 UI 全量回归 160 文件/1056 测试通过：`/tmp/pbac-final-native-ui-all-r4-20261009.log`；真实 vue-tsc 与 Vite 构建通过：`/tmp/pbac-final-native-ui-build-r3-20261009.log`。修正 session boundary 脚本实际路径后门禁通过：`/tmp/pbac-final-session-boundary-r1-20261009.log`。

正式应用 r9 在实际启用 gRPC 下通过，验证 16 个生成方法、3 个原生 facade Bean、真实拦截器和监听服务器；未认证真实 TCP 请求拒绝且没有业务写入。完整 master、Camunda 与 HTTP 矩阵同步通过：`/tmp/pbac-final-native-actual-app-grpc-inventory-r9-20261009.log`。这份证据在本次载体补强之前，不能替代补强后启动复验。

旧 carrier 预览将 tenant_id=NULL 一律视为 PLATFORM 的推断已撤回；TENANT 模板必须按 resource_level 明确分类。更正后自有库 596 项为 525 原生、46 作用域不支持、24 无实际 handler、1 认证协议；实际 992 项另按其真实明细审查，不能用 596 项替代。多个来源条件合并保留独立来源 UNKNOWN 的拒绝优先语义，54,924 项官方 PDP/导航结果样本通过：`/tmp/pbac-actual417-source-aggregation-navigation-r3-20261009.log`。这属于语义验证，完整实际来源转换 SQL 和主业务切换仍需执行。


载体补强后的完整应用 r12 已通过真实当前 master（含 421）、Camunda、启用 gRPC 的实际 Bean/监听/TCP 拒绝验证、403 MVC/406 动作的安全链矩阵，以及实际 MVC Bean 下 TENANT/PLATFORM 载体归属正向和协议/未知/错误作用域拒绝断言。日志 `/tmp/pbac-final-native-carrier-actual-app-inventory-r12-20261009.log`；随机库清理通过。r11 发现 Actuator 和 MVC 两种 HandlerMapping 导致 ObjectProvider 歧义，生产配置精确限定 `requestMappingHandlerMapping` 后 r12 通过。五份正式工件保存到 `deploy/standard_cluster/.local/pbac/*-actual-app-20261009-r12.json`（0600），摘要清单独立保存。主业务转换与切换尚未执行。


### 2026-10-09 平台租户成员原生复合授权

存量两个成员读接口原公式不能仅由载体保存后假定运行安全。实际应用 PEP 现以一个当前来源围栏保留独立成员 action 和目标租户目录 LIST/VIEW 至少一个来源；对同一目标租户执行目录对象策略，再对成员执行原生 SQL/对象策略。不增加角色授权，不采用旧权限字符串运行桥接。目标租户启用、ACTIVE、未删除是成员数据硬边界，目录基本记录治理例外不外推。审计异常及来源过期仍拒绝。

8 项真实 MySQL 通过：`/tmp/pbac-final-platform-members-compound-r2-20261009.log`。覆盖仅剩一个目录替代权限时允许、全部撤回拒绝、成员自身权限缺失拒绝、停用/删除/冻结目标拒绝、目录约束拒绝、成员查询计数与明细分权；另以独立物理连接在事务已有 RR 视图后提交作用域资料修改，证明计数与输出当前读取一致。成员、共享身份与作用域资料共同加锁，SQL 计数和输出使用 FOR SHARE。此为应用 PEP 证据，主业务切换仍未执行。


完整应用 r13 在当前 422 master 下通过：`/tmp/pbac-final-native-carrier-actual-app-inventory-r13-20261009.log`，随机库清理通过。422 为两个平台成员读 API 写入完整 OR-of-AND 依赖，保留原 endpoint/全部 requirements 的一次性迁移审计，清空旧单主权限字段并触发 MENU_CONFIG，不增角色授权。真实 Liquibase 后逐组断言四条 requirement、两组各成员权限与租户 list/view，审计记录存在。参数载体归属另以真实 MVC Bean 验证数字 String/UUID String 路由，使用 resolvedFrom 精确 HandlerMethod 身份，不能借静态路径碰撞取得作用域许可。受限 r13 五工件保存，目录/schema 与 r9 语义相同。


### 2026-10-09 完整源转换与有限 SQL 编译

自有当前完整 master（含 422）r18 原子转换、最终回执故障整包回滚、UUID 重放和同 ID 再授后旧回执拒绝全部通过：`/tmp/pbac-whole417-owned-r18.log`。实际源为 417 关系/948 贡献/663 原生绑定、380 menu/158 ui_action/992 api_endpoint；1435 原条款包含 301 个仅单主权限菜单的显式离线归一化，不恢复运行时单主字段桥接。受限清单 `deploy/standard_cluster/.local/pbac/whole-actual417-carrier-owned-evidence-20261009.json`；正式主库尚未执行。

实际 8 个已分配主体作用域下 3072 菜单 SQL/PDP 样本通过，SQL 最大 30147 字符、545 参数，单次编译最高 17ms（该自有环境测量）：`/tmp/pbac-actual417-navigation-sql-budget-r3.log`。优化按官方三值语义折叠确定主体/环境分支，有限同类型相等条件使用绑定 IN，NULL/未知不变为 FALSE；完整原条件先校验类型、Unicode、解析器与复杂度。正式安装后 9 项真实 MySQL 回归通过：`/tmp/pbac-final-sql-partial-evaluation-r2-20261009.log`，包含 400 有限值和 200 无关主体规则的官方逐行决定/列表/计数/分页等价，以及确定不可达分支仍拒绝非法条件。100k SQL、10k 参数、512 节点上限均未放宽。

### 2026-10-09 磁盘运行副本治理

用户要求关注磁盘和清理非重要运行信息后，核实无活跃 Java 使用，清理 19 个 immutable 启动 JAR 副本（2761977795 字节）及三套过时冻结运行包的可重建 class/JAR（390451890 字节）。逐文件摘要/清理清单保存为受限 `disk-cleanup-*-20261009.json`，原 Maven 缓存、来源快照、七个旧编号类、失败诊断、验收日志和全部数据库备份保留。启动脚本默认在 JVM 退出后清理私有 JAR，保留摘要与退出记录；`KEEP_RUNTIME_JAR=1` 显式留存，活跃 JVM 不删。bash 语法和显式退出 shim 的成功/失败/保留三种文件生命周期验证通过，未启动业务应用。清理后磁盘可用约 5.8GiB，后续制品构建前继续检查。

### 2026-10-09 后续正式验收与维护发布围栏

- PBAC-14 原认证风险属性 32 文件及真实时钟 2 文件修正已按 SHA 安装。正式 Maven `NativeTrustedRiskMySqlIT`、编号 gRPC/规则 selector 共 7 项通过，零失败、零错误、零跳过；日志 `/tmp/pbac-final-risk14-numbering-maven-r1-20261009.log`。该批尚不代表全部异步入口、实际应用和集群风险场景通过。
- 独立编号服务真实启动失败：`NumberingRulePbacConfiguration` 的 `DelegationAuthority` 缺少实际 Bean，日志 `/tmp/pbac-final-risk14-standalone-numbering-r1-20261009.log`。该失败保留并修复，不使用空实现或测试替身替代正式组合根。
- 首次策略发布入口改为复用全写入入口停写、部署 UID、Pod 排空和外部数据库连接围栏；必须一次绑定同服务器的维护事务连接，提交前重复验证。首次发布与授权转换 ticket 类型不可互换。7 项 Python 契约检查通过；实际主业务首次策略发布仍未执行。
- 当前 SQL 优化阶段的 `standard_cluster` JDBC 冷启动两次 JVM 与撤权风暴完成实际负载验证：冷启动 p99 223.932/114.127 ms，风暴 p99 222.132 ms；25 次完成撤权后均在 1 秒内拒绝后续访问，另一租户持续仅返回自身数据。日志 `/tmp/pbac-runtime-acceptance-draft/target-jdbc-cold-r2.log`、`target-jdbc-storm-r1.log`。JVM 冷启动不等于数据库 buffer 冷启动；此批不能替代最终风险/调度恢复制品或 S01–S22 全部证据。

- 后续主应用 `clean test` 共 73 项通过，零失败、零错误、零跳过：真实 SecurityFilterChain 21、编号及链投影 7、调度持久委托图 30、风险 2、Quartz 恢复及投影 13；日志 `/tmp/pbac-final-risk-recovery-boot-clean-r2-20261009.log`。已移动的共用 Doc3 类清除旧模块编译残留。该结果不包含独立编号 TCP 正向重验或主集群最终切换。
- 独立编号第二次验收已实际启动，签名 TCP 调用被拒绝；已定位为测试 TOTP 材料缺少布尔 `activated=true`。仅修正真实材料测试夹具，保留签名、原凭据来源、强版本及撤销断言，生产校验未放宽。
- 保留全部迁移后原生载体的完整转换门禁仍未通过首轮：迁移后菜单 requirements 不能用来反推旧导航授权范围。正在使用摘要绑定的原有限范围及当前菜单 ID/作用域/路径/类型身份围栏修正；不得以旧载体全替换测试通过代替该最终保留门禁。

- 独立编号服务 TOTP 材料修正后的真实 `StandaloneNumberingApplicationMySqlIT` 已通过，启动、签名 TCP 正向操作及后续撤权均执行，零跳过；日志 `/tmp/pbac-final-standalone-native-totp-r2-20261009.log`。
- 新调度恢复组合根要求显式工作负载标识，实际 App r14 因验收配置缺失而启动失败。r15 显式传入 `--scheduling-workload-principal scheduling-worker` 后完整应用、真实 SpringLiquibase/Camunda/HTTP 风险接线和编号 gRPC 全通过；日志 `/tmp/pbac-final-risk-recovery-actual-app-r15-20261009.log`，随机库清理通过。未自动注册 principal 或授予业务能力。6 个正式工件摘要保存在受限 `actual-app-r15-artifacts-20261009.json`；新增4个风险属性，不能继续使用旧 r13 schema 作为最终转换/工作负载绑定。

### 2026-10-09 原生风险消费者与真实 HTTP 补充认证正式验证

- 根代理唯一 Maven 顺序批次日志：`/tmp/pbac-final-risk14-governed-stepup-maven-r1-20261009.log`，退出码 0、BUILD SUCCESS。应用层 PolicyPublicationTest 7 项；Boot 508 项（结构导航及继承业务回归 493、工作流平台准入 8、真实 HTTP 补充认证 5、可信风险 2），失败/错误/跳过均为 0。
- 补充认证测试使用真实口令/TOTP 验证、CSRF、Session 与原生业务执行点：补充认证后重新裁决同一业务；来源撤销、风险时效、提供者缺失及基础设施异常不通过补充认证恢复授权。此结果不代替完整集群网关验收。
- 536 条当前原生载体保留及存量转换已在自有库验证；当前主业务库尚未转换、首发策略尚未发布。撤权删除会话后的旧 Cookie 再访仍需修复租户过滤器提前返回 400 的缺陷并复验。14 项未据此宣称全闭环。

### 2026-10-09 无活动作用域的匿名业务认证顺序修复

- `TenantContextFilter` 仅对无认证主体、无 Authorization/tenant header、无 Session 作用域且非登录/授权服务器协议的业务请求交由真实 SecurityFilterChain 处理，不创建身份、作用域或授权。租户/平台前缀 OAuth 协议及已认证缺作用域仍执行原校验。
- 第一轮门禁暴露协议路径排除不完整，另有本机 JDBC 被网络沙箱拒绝；保留 `/tmp/pbac-final-anonymous-auth-order-maven-r1-20261009.log`，未放宽断言。独立已验证会话夹具在未知会话清除认证后显式重装原验证因子，不从未知会话认领身份。
- 修正后定向 Maven `/tmp/pbac-final-anonymous-auth-order-maven-r2-20261009.log` 退出码 0、BUILD SUCCESS：租户过滤器 59 项，实际工作流取消 SecurityFilterChain/真实事务 8 项，共 67 项，失败/错误/跳过均为 0。实际集群旧 Cookie 重放仍单独复验，不能以定向测试宣称 S16/S22 闭合。

### 2026-10-09 最终应用 r18、干净打包与独立维护 DDL

- 实际应用 r18：`/tmp/pbac-final-risk-session-actual-app-r18-20261009.log` 与 driver 日志退出码 0，完整 SpringLiquibase/Camunda、安全链及编号 gRPC 通过，自有库清理通过。6 份正式工件保存在 `deploy/standard_cluster/.local/pbac/*-actual-app-20261009-r18.json`，摘要清单 `actual-app-r18-artifacts-20261009.json`。风险探针验证缺原始证据时客户端 RECENT 被剥离、官方条件 UNKNOWN、即使存在显式 grant 仍非 ALLOW；直接 capture 拒绝。r16/r17 的陈旧异常预期和缺有限窗夹具失败保留。
- 唯一 Maven 干净打包 `/tmp/pbac-final-native-clean-package-r3-20261009.log` 退出码 0，78 模块 BUILD SUCCESS。尚未部署这一制品到主业务。
- 新离线 `ForwardDdlMaintenance` 仅运行 SpringLiquibase，不启动 Boot/Worker/Quartz；精确 operator/Deployment/server/全 writer/数据库会话围栏按 changeset 重验。备份内容、备份目标审查、全部冻结 class/JAR/迁移资源和操作脚本摘要必须绑定票据。DDL 不能承诺事务回滚，失败写 NOT_CONFIRMED，禁止自动重试。
- 实际冻结运行时验证 `/tmp/pbac-final-forward-ddl-r18-20261009/fullmaster-frozen-r3.log` 和 `partial-frozen-r2.log` 均通过：完整 422 master、同物理连接、head0、无注册、重放不改 changelog、过期初始拒绝；中途拒绝保留第一个隐式提交且不执行第二个，明确要求对账。Python 10 项包括资源修改、未审 SQL、符号链接逃逸拒绝通过。主库 DDL 尚未执行。
- 切换前识别 SELF 动作授权来源缺口：不能由418策略或技术服务授权伪造 human grant；独立本人/有效作用域/凭据realm来源治理正在实施，未据此宣称权限迁移完成。

### 2026-10-09 原生会话切换工具和非空导航闭包核验

- `SessionCutoverMaintenance` 仅作离线维护：同物理连接、真实 `TokenSecurityStateService`、`JdbcIndexedSessionRepository` 和 JPA 审计事务；不反序列化旧 Session 属性、不启动 Worker、不发布策略。424 迁移为回执增加 UPDATE/DELETE 拒绝触发器。
- 自有库完整 SpringLiquibase + 原生切换验证 `/tmp/pbac-session-cutover-owned-20261009/fullmaster-native-r4.log` 退出码 0：损坏的旧序列化属性无需读取即可删除，强失效版本更新；审计或提交前围栏失败均恢复会话/版本/回执，UUID 重放不重复更新，修改及删除回执被拒绝。该验证没有修改主集群会话或授权。
- 冻结运行时资源漂移、未审 SQL 和符号链接逃逸三个定向检查通过。新增 423/424 资源安装后，最终应用启动、工件与打包仍须重新绑定，r18 制品不能直接认作最终部署制品。
- 完整 HUMAN 有限策略的本机候选已通过实际发布，但完整18字段导航投影暴露一条启用非隐藏目录的空路径。其五个实际工作流子页面均属代码定义 `/process/*`；正在实施精确旧行绑定的结构分组修复与审计。纯 NAV 候选返回空树的历史性能不能替代非空页面依赖闭包或容量验证。

### 2026-10-10 策略原始证明、治理来源与整应用 r20

- 427 提案原始证明与业务提案同事务保存，仅含已验证身份/因子元数据和完整来源世代、条件及期限，不保存认证对象、token、口令或 TOTP 秘密。独立审批重新锁定并验证双方原始证明；来源撤销后重授、材料轮换、强失效或原 MFA 到期不能恢复旧提案。
- 根代理正式 Maven：`/tmp/pbac-policy427-formal-maven-r1-20261010.log`，BUILD SUCCESS；策略发布真实 MySQL 18 项、真实 HTTP 风险/补充认证 6 项、领域 7 项，零失败、错误和跳过。XML 保存在 `/tmp/pbac-final-validation-reports-20261010/policy427-r1/`，摘要回执为受限 `policy427-formal-maven-verification-20261010.json`。这一批完整 master 含 425/427；426 随后安装，并由以下整应用启动核验。
- 实际整应用 r20：`/tmp/pbac-final-policy-governance-actual-app-r20-20261010.log` 与 driver 日志均通过，自有库清理通过。完整 SpringLiquibase 包含 423–427，实际 Camunda、HTTP 安全链及编号 gRPC 接线通过；六份新工件与摘要保存在受限 `actual-app-r20-artifacts-20261010.json`。三个策略控制动作新增 `SUBJECT.id`，有限治理主体条件必须使用这一正式 schema，不能沿用旧目录摘要。
- 425 工作负载轮换、有限续期和永久撤销维护工具已安装；续期不扩大授权集合、不延长原用户委托。426 独立人类策略治理来源工具及 29 文件依赖闭包、Java 可执行文件摘要校验已安装；实际主库尚未授予新权益。角色删除后重授会清空到期时间，不能作为有限治理权益续期，独立有限生命周期入口仍在实施。
- 维护回归 `/tmp/pbac-offline-maintenance-regression-r3-20261010.log` 205 项通过，包含可执行文件替换、未审核文件和路径逃逸拒绝。所有写入口和数据库会话排空、数据源时区与目标绑定均需在正式停写窗口重新核验；已生成的八类模板 `approved=false`，不构成主库操作完成。
- S22 自有库补充证据 `/tmp/pbac-s22-governed-rollback/receipt.json`：旧策略内容以新 epoch 恢复后仍不能恢复已撤销原生来源；未知 schema 属性和 predicate 均拒绝写入。使用冻结 r19 加精确私有 427 补丁的真实 publisher/store，不外推为集群滚动升级或最终制品验收。
- `standard_cluster` 主业务仍未转换或切换。上述实现、整应用验证及匿名自有夹具结果均不记为全部 14 项闭环。
- 磁盘治理：历史 `/tmp/pbac-final-native-app-pep-r1-20261009.log` 已无损归档为同路径 `.gz`，解压内容 SHA 与原文一致，释放 229164497 字节；原文摘要、压缩文件摘要与恢复路径登记受限 `disk-log-lossless-archive-20261010.json`。引用这份历史日志时读取归档并验证原内容摘要，不把压缩文件摘要当作原日志摘要。备份、当前制品及运行中的验收文件未删除。


### 2026-10-10 最终整应用 r21、治理生命周期及两节点镜像预置

- 428 独立有限人类治理生命周期已安装并纳入 master；只允许原 426 回执中的主体/角色/关系按原动作与条件有限续期或永久撤销，不恢复已失效提案与用户委托。自有库和依赖闭包证据保留于受限安装回执及 `/tmp/pbac-policy-governance428-draft/owned-r7.log`，实际主库未执行。
- 实际整应用 r21 `/tmp/pbac-final-readiness-lifecycle-actual-app-r21-20261010.log` 通过：真实 SpringLiquibase 423–428、实际标准扩展 profile、安全链、Camunda 与编号 gRPC 接线，并生成七份绑定工件。最新工件摘要登记 `actual-app-r21-artifacts-20261010.json`。
- 当前策略 readiness 正式 Maven `/tmp/pbac-readiness428-formal-maven-r1-20261010.log` 两项通过：真实 HTTP 两节点共享库，当前 head/摘要/未知 schema 或数据库故障使 readiness 拒绝，liveness 保持独立；此证据不替代物理集群滚动升级或网络故障验收。
- 78 模块 clean package `/tmp/pbac-final-native-clean-package-r5-20261010.log` BUILD SUCCESS。最终 r21 维护运行包冻结于 `/tmp/pbac-final-maintenance-runtime-r21-r2-20261010/`，另编译正向 DDL/会话工具，绑定 Java 可执行摘要和完整依赖闭包；不能复用旧目录摘要作最终授权。
- 镜像 `tiny-platform-app:pbac-20261010-final-r21` 已预置两个实际节点并核对 OCI index `sha256:c8f4c5ccf7e8379e2e3089590a442e8e1114d7ecbbd46a5c31fa35e5dc636b87`；受限回执 `final-r21-image-two-node-verification-20261010.json`。主业务 Deployment 未改变，临时导出归档已在双节点摘要确认后删除。
- S07 补充自有库输出证据 `/tmp/pbac-s07-output-oracle/receipt.json`：实际 Doc3 到 Worker 的 XLSX 输出与精确租户 SQL 及持久 manifest 行数一致，外租户排除，未知聚合拒绝不产生任务。该证据不覆盖全部业务、字段义务、实际 EXPLAIN 或集群异步验收。
- 八份历史大日志经流式解压 SHA 校验后无损归档，释放 153397065 字节，受限回执 `disk-historical-log-archive-r2-20261010.json`；历史原路径改读同路径 `.gz`。授权快照、加密备份、当前运行包保留。
- 14 项仍未全范围闭环：主库转换、有限治理主体确认、真实租户身份及集群完整验收待完成，不能将镜像预置记为主业务切换。

- 最终冻结 r21 的完整 DDL 与中途失效两项自有库验证均通过，日志 `/tmp/pbac-final-forward-ddl-r21-20261010/ForwardDdlOwnedProbe.log`、`ForwardDdlPartialProbe.log`；最终会话工具实际验证也通过。全量依赖文件、Java 与日志摘要登记受限 `final-r21-frozen-maintenance-integrity-review-20261010.json`，主库未修改。
- 九类最新维护模板生成于 `/tmp/pbac-maintenance-window-parent-20261009/prepared-r21-nine-tickets-20261010/`，重新绑定实际数据源与 Asia/Shanghai，均未批准、未停写。主库有效平台主体的强状态汇总只读核验为 4 个中 2 个已有 GLOBAL/PLATFORM 记录；正式指定治理账号仍逐主体锁定验证，不放宽要求。


### 2026-10-10 r21 主业务切换准备继续收敛

- 5 个工作负载的 98 条有限授权重新绑定实际 r21 schema；只新增三个策略控制动作的 SUBJECT.id schema，工作负载动作、资源、作用域、条件和期限不变。官方冻结 Codec/schema 校验日志 `/tmp/pbac-workload-schema-rebind/official-r21-codec.log` 通过；独立原语义证据和补充 PIP 文件摘要再次一致。受限最终语义回执 `workload-final-r21-semantic-review-20261010.json` 与最终计划已生成；有限源资格仍须在真实维护事务重新锁定校验。
- 五个运行凭据及注册候选仅在本机 0700 目录/0600 文件生成，未上传 Secret、未注册主体、未新增主库授权。
- 主业务实际 UID 和两副本旧镜像再次只读核对。准备的 JSON Patch 对 UID/resourceVersion/旧镜像/replicas=0 作 CAS 校验；增加最终镜像、独立工作负载 configtree 和私有导出目录，不覆盖原数据源、TLS、健康探针或安全上下文。此补丁仍须停写后重新绑定 resourceVersion，并在首策略提交和五项原生注册回执核对后执行，当前未应用。
- 正式主库切换仍依赖明确指定的两个独立 PLATFORM 治理主体、有效租户验收身份；完整匿名来源夹具与测试包上传的自动审批拒绝仍待具体载荷/目的地专项授权。不能以一般继续指令推定新增主体授权或绕过上传拒绝。


### 2026-10-10 主业务切换统一只读门禁

- 新增 `scripts/platform/pbac/verify_cutover_preparation.py`：完整冻结运行时/JDK SHA、最终 schema 与语义审批、注册候选和五个真实凭据摘要、精确 JSON Patch 前置条件统一核验；不打印凭据、主体或来源关系，不授予操作权限、不写集群。参数见 `python3 scripts/platform/pbac/verify_cutover_preparation.py --help`。
- 七项安全检查通过，日志 `/tmp/pbac-cutover-preparation-security-tests-20261010.log`：凭据替换、宽文件权限、符号链接、同人提案/审批、无明确输入和越界上传目的地均拒绝。
- 实际最终准备文件检查通过，受限回执 `r21-cutover-preparation-check-20261010.json`；退出码 2 表示明确缺少三类人为输入（治理主体、有效租户验收身份、限定匿名上传授权），非代码失败或已经允许切换。即使补齐输入，仍需当前主体资格、全部写入口排空、备份及事务回执、停写后版本重新绑定。


### 2026-10-10 明确治理主体授权与真实身份前置

- 用户明确批准 e2e_admin 为有限提案人（propose/read），platform_admin 为独立审批人（approve/read），同时批准此前两个 SHA 固定的匿名夹具/测试包上传，仅自有 UUID 库临时 Pod、验收后清理。原始两条回复及边界记录受限 `explicit-governance-and-anonymous-upload-authorization-20261010.json`；此记录不产生主库写入。
- 两个实际主体已只读确认有效平台资格与 GLOBAL/PLATFORM 强状态；426 生成器准备于 `/tmp/pbac-governance-named-preparation-20261010/`。实际 408 初始化原生 scope profile，424 执行后必须重新采集，不能复用旧 Snapshot。
- 仓库本机 E2E 凭据配置从 0644 收紧至 0600，内容不变、不打印材料。实际旧集群 e2e_bind_user/default PW 登录 Cookie/current200，TOTP 尚未激活；证据 `/tmp/pbac-real-identity-preflight/receipt.json`。这解决有效成员身份查找，不记为最终原生 MFA 验收。platform_admin 真实凭据文件仍需提供，不猜用其他账号口令。
- 匿名临时集群验收首轮发现镜像摘要别名缺失，已恢复精确 r19 基底；随后发现包内两个 helper 的库命名契约互斥，各轮失败均清理临时资源，主 tiny_web 不变。新增单个纯代码迁移适配器上传因不在此前两个载荷授权内而被自动审批拒绝，已请求具体 SHA/目的地专项授权；尚无集群完整来源容量结果。
- 主库 420 条已执行 changelog 仅作只读捕获。正确 MySQL Scope 下离线官方 checksum 比对为 309 一致、109 历史 src/main/resources 别名（全部有已执行的当前路径 counterpart）、2 个差异。两个差异源已有 ANY validCheckSum；正在用官方既有规则及真实 schema-only 升级验证核对，未清除校验和、未修改主库、不能把初版缺少 DB Scope 的空 checksum 诊断当作真实升级错误。

- 真实升级 owned 第二轮通过：主库 schema-only、420 条原 DATABASECHANGELOG 和授权控制面元数据在本机自有 UUID 库恢复，最终冻结 SpringLiquibase 运行至 589 条历史记录；无 clearChecksum、MARK_RAN 或前置跳过，最后删除临时库。受控 DEFINER 调整仅作用于本机副本，必要 FK 身份占位均禁用，不包含材料/config/Session。证据 `/tmp/pbac-actual-upgrade-owned-20261010/review-r2.json`；不外推为主库授权转换成功或真实主体资格验收。
- 官方 checksum 规则复核 `/tmp/pbac-main-upgrade-checksum-preflight-20261010/result-r3.json` 确认两项差异都被仓库已存在规则接受；本次未添加 ANY 豁免，不以早期离线诊断作为主库执行失败。

### 2026-10-10 治理主体批准后的切换阻断核验

- 明确主体安排已批准并记录在 `deploy/standard_cluster/.local/pbac/explicit-governance-and-anonymous-upload-authorization-20261010.json`；不再把主体选择列为待批准事项。真实独立审批人的认证验证与有限来源写入仍分别验收，批准身份安排不产生认证证据。
- 发现普通平台角色变更可经删除并重新创建分配，将原有限治理角色的 `end_time` 写为 NULL。428 对永久撤销的保护不能覆盖尚未撤销的有限来源；在受管角色、分配及授权写入口完成保护及反向验证前，r21 不具备主业务切换条件。不得以来源世代变化能使旧提案失效，推断新提案仍保持原有限期限。
- 本轮只读准备工具七项测试和 S01–S22 静态绑定检查通过。静态检查输出仍为 `NOT_EXECUTED`，不能代替集群场景验收；主库和 Deployment 尚未转换或切换。

- 受管来源保护编译通过；角色分配 12 项单测与 2 项真实 MySQL 分配/当前读验证通过。后续定向门禁 `/tmp/pbac-governance-navigation-directed-tests-r2-20261010.log` 通过：3 项菜单新鲜度、3 项真实导航场景、8 项工作流修订及受管来源、1 项含七种写入尝试的真实管理入口矩阵，零失败、错误和跳过。独立 428 完整生命周期仍引用其原自有库证据，不把直接有限 SQL 回归冒称完整维护 CLI 验收。
- 原批准匿名包 hot r6 暴露菜单冷请求 500：授权窗口内逐对象重复编译完整策略，导致快照构造时已到期。修复仅复用本事务内已编译的不可变 bundle，到期明确拒绝；不跨事务缓存、不延长期限或放宽预算。hot 失败及清理证据 `/tmp/pbac-anonymous-target-draft/hot-r6-defect-and-cleanup-review.json`；cold 停止后清理，storm 未执行，不能计容量通过。修复后的完整制品和集群重验尚在推进。
- 用户明确批准额外迁移适配类的限定上传；记录 `anonymous-migration-adapter-explicit-authorization-20261010.json`，不再作为待批准事项。首次失败包内容保持原摘要，后续修复包必须重新绑定实际代码与摘要。
- 用户进一步明确授权代为登录 platform_admin；使用已有网关公开证书严格验证 HTTPS，真实密码登录 302 且无 error，当前接口 200/PLATFORM，随后进入 TOTP 绑定。状态回执 `platform-reviewer-validated-tls-login-20261010.json` 不保存口令、Cookie 或 CSRF；未修改系统信任库、认证材料或授权，MFA 及迁移后真实审批尚未验收。

- 修复后的 r23 整应用 `/tmp/pbac-final-managed-governance-navigation-actual-app-r23-20261010.log` 与 driver 通过，完整 SpringLiquibase、实际 HTTP/编号 gRPC/readiness 接线及自有库清理通过；七份新工件保存于受限 `actual-app-r23-artifacts-20261010.json`。实际 catalog/schema 与 r21 解析后内容相同，序列化字节差异仍需按实际新 SHA 绑定票据，不复用旧摘要。
- r23 78 模块干净打包通过；镜像已在两节点预置，OCI index `sha256:e71b0c017222a982315570d98f3d4b335bec7a338f7134a7ee58c18e119ef412`，受限回执 `final-r23-image-two-node-verification-20261010.json`。最终 Boot 的 2395 个生产类与冻结运行包一致；冻结维护运行包另外含 3 个官方离线 validator 和 1 个可选 Redis 类，不能把这一维护闭包附加范围写成 Boot 镜像内容。234 MB 临时镜像归档及构建上下文已清理，主 Deployment/Secret 未变。
- r23 新匿名验收候选包 `/tmp/pbac-anonymous-r23-candidate-r4-20261010/candidate-payload.tgz` 已在本机完整核验，SHA `a1d6e8cdbc6ac819e92781512ba08bad77a62171a032e626f8a8e48f58b222a6`。原夹具及预算不变，额外迁移适配类保持原批准字节且独立传送；新包上传授权仍待回复，不能以旧包批准代替。

### 2026-10-10 r23 匿名包专项授权与场景库存重绑定

用户已批准 SHA-256 `a1d6e8cdbc6ac819e92781512ba08bad77a62171a032e626f8a8e48f58b222a6` 的新包限定上传与验收；原夹具、预算、额外适配类及临时目标范围不变。批准记录为 `deploy/standard_cluster/.local/pbac/anonymous-r23-payload-explicit-authorization-20261010.json`（0600）。实际集群验收正在执行，尚无通过结论。

场景库存因两份测试源码更新产生 18 处摘要漂移，已同步当前摘要；原执行回执移入历史记录并明确不匹配当前源码。`verify_scenarios.py` 库存校验通过，输出 `/tmp/pbac-final-r23-scenario-inventory-20261010.json`；S01–S22 仍为 `NOT_EXECUTED`，不以库存校验替代执行。platform_admin 的新 TOTP 绑定由用户稍后完成，主业务尚未切换。

### 2026-10-10 r23 有限工作负载根复核与维护工具测试

根执行者逐对象确认 r23 与 r21 的五个工作负载完整授权正文（共98项）完全相同，五份 Secret 字节完全相同且0600；仅验证证据重绑定，未续期或新增授权。根复核回执为 `deploy/standard_cluster/.local/pbac/workload-final-r23-root-review-20261010.json`。正式 Codec 输出 `OFFICIAL_CODEC_AND_ACTUAL_SCHEMA_PASS grants=98 NO_DB_OR_DEPLOYMENT`，主库尚未注册。

维护准备与载荷安全工具分别7项测试通过，自有 loopback 生命周期4项测试通过（初次沙箱禁止 socket bind，提升执行后通过）。场景工具2项测试通过；这些工具级结果不替代真实主切换。

### 2026-10-10 r23 匿名集群复跑结果与采样器最小修复

已批准包的第一轮因包内资源缺少测试所需物理目录布局而停止；第二轮补齐既有资源布局后，8个上下文首次读取均200，登录/TOTP完成，原500未重现。随后测试类直接读取 `performance_schema` 被最小权限用户拒绝，正式负载尚未执行，不计容量通过。两轮自有临时目标均清理通过，主业务未修改。

仅修复测试采样器的候选包 SHA-256 为 `32c66234849ee9f3b8f87762d2d8349d4b3cdc9b2a8bf7bfaa56fc3ef8678300`；逐文件审核只有测试class和其摘要清单改变，2396生产class、318依赖JAR、452资源及原夹具字节不变。测试改读原自有UUID聚合视图，不新增全局权限或改变预算。差异审核 `/tmp/pbac-anonymous-r23-telemetry-candidate-20261010/candidate-closure-diff-review.json`，等待本次具体摘要上传授权。

### 2026-10-10 最终 r23 自有库业务执行

绑定最终冻结 r23 主类和当前测试fixture，顺序执行12项业务PEP矩阵、Doc3→Worker→XLSX精确集合/未知聚合拒绝，以及旧内容新epoch回滚仍拒绝已撤销来源/未知属性与谓词无提案。三份执行回执退出码均0，根执行者核实日志SHA，记录 `deploy/standard_cluster/.local/pbac/final-r23-owned-business-execution-root-review-20261010.json`。三条执行链共16个精确UUID库已由独立只读查询确认全部不存在，回执 `/tmp/pbac-final-r23-owned-business-matrix-20261010/all-three-exact-cleanup-review.json`。这些为自有库应用PEP证据，不是主业务HTTP或集群切换完成。

### 2026-10-10 r23 集群容量真实结果及继续优化

用户已批准采样器修复包 `32c66234849ee9f3b8f87762d2d8349d4b3cdc9b2a8bf7bfaa56fc3ef8678300` 限定上传。hot1000请求负载非预期403，未形成完整百分位；cold首读403，匿名审计确认 `AUTHORIZATION_SNAPSHOT_STALE`，第二JVM未执行；storm基线p95=762.287ms/p99=803.688ms，超原400/800ms预算。禁用/过期的原Session分别15.10/16.71ms内401且无数据，平台跨作用域结果不变。容量未通过，动态来源撤销验证通过，不改变安全窗口/期望状态/预算。结果 `/tmp/pbac-anonymous-target-draft/r23-three-phase-capacity-and-invalidation-review.json`；精确临时Pod/Secret/用户/库只读残留核验为空。后续仅优化重复编译与事务内导航索引，不允许缓存来源事实或扩大窗口。

并行r23自有库维护kernel注册8断言、有限生命周期，以及真实双loopbackHTTP readiness/source 6项均通过，根回执 `deploy/standard_cluster/.local/pbac/r23-workload-and-dual-http-root-review-20261010.json`。这些不是主集群切换或完整场景通过。主数据源及UID当前核对一致，2应用副本与1 SSH写入副本仍运行，未停写。

### 2026-10-10 r23 补充真实重场景执行

S09/S10测试夹具初次缺少Camunda根执行表，未计通过；修正为真实引擎、BPMN及根执行实例后，r2三条执行链均退出0。S09实际precheck→独立事务转派提交→原请求恢复后拒绝，任务保留且engineWrites=0；S10无法执行义务无callback/输出/引擎写，正规发布亦无proposal；S11同一Session原认证时间不续期，原证明独立审批发布改变原验证阈值，实际所选HTTP过滤器及SQL同步ALLOW/DENY/ALLOW，不冒称任意TOTP分钟在线配置或完整Boot链。回执目录 `/tmp/pbac-final-r23-heavy-scenarios-r2-20261010`，完整场景与主集群另验。

### 2026-10-10 r24 事务内导航性能修复验证中

因r23真实集群容量失败，实施最小事务内优化：动作索引、同一当前来源分桶及策略候选索引；锁定release编译结果在同一事务内复用。每次仍真实读取当前head、正文摘要并校验schema/executors，跨事务holder拒绝，不缓存授权来源事实，安全期限/预算/审计不变。3个生产文件与1个真实MySQL反向测试已封存，根唯一Maven正在定向验证；尚未产生最终r24运行制品或容量通过结论，r23证据不外推。

### 2026-10-10 r24 最终源码/整应用/运行制品验证

r24定向36次测试及补充typed两次全部通过（37个不同selector，非38唯一）；同动作仅收窄属性schema拒绝复用，跨事务holder/readOnly/不同数据源/digest与epoch污染均拒绝。真实整应用完整master、Camunda、编号gRPC、readiness与准入元数据验证通过；78模块干净打包通过。冻结运行时3171文件摘要 `21aeb4429281e19f9118f0e681870e5f449278fce345ebde1eb32b66c8372cd4`，主Boot JAR摘要 `2b1d0895167ef6acd81b012c13243e9ee6d8fcaeb6b9de6fdfcc10894c358a7b`，DDL/session工具重编译通过。根验证摘要 `deploy/standard_cluster/.local/pbac/final-r24-validation-summary-20261010.json`。

r24镜像预置两节点摘要一致，2397生产类逐字节匹配冻结代码；仅四个维护专用额外类不进入镜像，临时OCI及构建目录已清理。新有限工作负载98项Codec通过，根逐对象核实五个完整payload与五份Secret字节均与r23相同，不续期、不新增scope；主库未注册，主Deployment未切换。

### 2026-10-10 r24 本机完整容量复核仍未通过

相同冻结代码与候选包 `fdcba986ff80cdf5dd3be91a8c75b1c2d203848d1f595e71ea0a7876cd37fb73` 本机热态1000请求全部200且结果集合正确，p95/p99=257.104/349.083ms。冷态双独立JVM分别630.602/799.316ms与617.765/805.560ms，首JVM另有一次403；自有库聚合审计确认一次 `AUTHORIZATION_SNAPSHOT_STALE`。storm基线1031.748/1058.096ms，禁用及自然到期均约11–14ms拒绝且无数据。总体容量失败，热态通过不得覆盖冷态及storm失败。

独立JFR仅用于诊断，不计正式性能验收；热点为MySQL语句构造、协议读取及逐对象裁决，未发现超过10ms的monitor竞争。每次导航存在大量即时独立审计提交，尚未证明其因果占比；不得未经明确安全契约评审改成延迟审计。结果 `/tmp/pbac-anonymous-performance-diagnostics-20261010/local-r24-complete-capacity-review.json`。全部自有库、临时用户及提取目录清理且fresh absence通过，未上传r24候选包、未修改主业务。

本机配置等价性只读核验进一步发现：匿名测试基类动态数据库URL遗漏真实application.yaml已有的 cachePrepStmts=true、prepStmtCacheSize=250、prepStmtCacheSqlLimit=2048、useServerPrepStmts=true。独立审计池复制primary URL/properties，继承相同遗漏。证据 `/tmp/pbac-anonymous-performance-diagnostics-20261010/jdbc-prepare-configuration-equivalence-review.json`。下一步仅修复测试等价性并断言有效配置，原失败记录保留；未经复跑不得宣称已解决容量或快照超时，生产不可变IR缓存尚未实施。

### 2026-10-10 r24 JDBC 配置等价候选本机三阶段通过

仅private测试基类补齐应用四项prepare配置并断言Hikari及实际MySQL驱动PropertySet，全部生产字节、原夹具、安全窗口与预算不变。新包SHA `b7c19deb952f3affecf0138c5c54582d06b6dab6433545874514eb036c6c6aff`，manifest `6963d589534a44525cac0c2c459acdb30123102a8ebd32d5f9df6836ab6be3fd`。本机hot1000请求p95/p99=363.015/477.897ms，cold两个独立JVM=341.220/479.431及212.637/302.451ms；全部无失败且官方集合正确。storm32请求=241.471/248.342ms，禁用及到期约9ms拒绝且无数据。仍逐条即时审计，每1000请求90750条。原失败保留，SQL统计口径改变不能直接推断查询数量下降比例。

根复核 `deploy/standard_cluster/.local/pbac/r24-prepare-equivalent-local-root-review-20261010.json`；全部自有目标清理且fresh absence通过。这是本机验收，尚不等于集群通过或主业务切换，14项仍不得宣称闭环。

后续限定集群上传具体SHA被自动审批拒绝：先前明确授权仅覆盖其他摘要，新包含内部代码的载荷及目的地需专项批准。未启动进程或创建资源，拒绝记录 `deploy/standard_cluster/.local/pbac/r24-prepare-equivalent-cluster-upload-blocked-20261010.json`。用户授权问题已提出，待批准。

主切换具体未批准模板 `/private/tmp/pbac-maintenance-window-r24-candidates-20261010/r24-concrete-main-cutover-execution-plan.unapproved.json` 已准备13步真实工具顺序，不伪造冻结后来源及回执。离线首发无应用用户TOTP全局前置；其专用票据、实际操作人和精确候选review与后续在线双方真实认证验收分开。用户已有整体迁移授权覆盖原范围必要操作，生命周期延长/新增授权不自动推断。主服务尚未停止，主库未转换，online platform_admin 新TOTP仍待本人完成。

用户已专项批准新包 `b7c19deb952f3affecf0138c5c54582d06b6dab6433545874514eb036c6c6aff` 限定集群上传，自动审批放行，三阶段验收启动；当前尚无集群通过结论。canonical授权回执 `deploy/standard_cluster/.local/pbac/anonymous-r24-prepare-equivalent-explicit-authorization-20261010.json`。

集群实际URL四项prepare配置缺失且无其他生效渠道；冻结后部署候选采用精确大小写SPRING_APPLICATION_JSON的Hikari datasource properties。实际Boot Binder与Connector/J验证：独立环境变量map小写导致driver选项失效，JSON精确case四项均生效。完整server dry-run通过，actualDeployment UID/RV/spec前后一致；正式freshRV/replicas0守卫保留。证据 `deploy/standard_cluster/.local/pbac/r24-main-cutover-server-dryrun-review-20261010.json`。fresh只读维护目标与预期UUID/UID匹配，仍2+1副本、未停写。

### 2026-10-10 r24 配置等价包真实集群三阶段全部通过

exact b7c19包在standard_cluster hot1000请求p95/p99=194.099/310.805ms；cold同库不重播的两个JVM各1000请求=186.186/259.261及185.678/285.410ms；全部200且完整结果集合正确，无快照超时。storm32请求=303.285/308.014ms，原资格禁用与自然到期401无数据，分别7.416/13.319ms，平台跨作用域原结果不变。每1000请求仍保存90750条即时审计。预算未放宽，最终fresh检查6Pod/6Secret/3库/3用户全部不存在。完整回执 `/tmp/pbac-anonymous-r24-prepare-equivalent-candidate-20261010/standard-cluster-three-phase-acceptance-review.json`；根复核及真实namespace20入口分类位于 `deploy/standard_cluster/.local/pbac/main-cutover-r24-20261010`。这是匿名集群验收通过，不是主业务切换通过。

主切换前真实旧认证捕获已实际尝试，严格TLS下密码阶段拒绝或需绑定，未获得Cookie/Bearer准备回执，未自动重置口令/TOTP。正在核对原认证契约和既有验收凭据来源；主Deployment仍运行2+1、未正式停写。

真实旧认证诊断确认302登录error而非TOTP绑定，账号四项状态与平台资格正常、强失效记录完整；实际审计无认证failure reason，tenant_context_missing不证明平台scope错误。未自动重置口令/TOTP，也不把匿名夹具认证替代原账户认证。当前已请求e2e_admin现有标准集群凭据的0600文件路径，根回执 `deploy/standard_cluster/.local/pbac/main-cutover-r24-20261010/old-auth-capture-diagnostic-root-review.json`；为先获取旧真实句柄，主服务尚未停写，正式转换未执行。

用户对当前e2e_admin验收凭据路径请求回复“请自己提取”，已按该现有账号限定保存授权回执 `deploy/standard_cluster/.local/pbac/main-cutover-r24-20261010/current-e2e-credential-retrieval-user-authorization.json`。后续仅查既有受限本机配置或该账号当前认证材料并内存核验，不输出口令/TOTP/hash、不导出其他身份、不破解或重置，不用匿名夹具替代。当前还未得到成功认证句柄，正式停写未执行。

当前凭据受控核验进一步确定：本机E2E_PASSWORD与E2E_PLATFORM_PASSWORD是同一候选，该候选与当前真实tiny_web账号e2e_admin的BCrypt不匹配，目标UID/数据源/serverUUID均已核验。哈希仅内存核验、未输出或保存，未尝试未知口令；数据库不可逆哈希无法恢复明文。根回执 `deploy/standard_cluster/.local/pbac/main-cutover-r24-20261010/current-e2e-password-match-root-review.json`。仍核查明确实际执行的本机bootstrap凭据来源，不将匿名fixture默认口令用于真实账号。未重置/绑定、未停写。

## 2026-10-12：TOTP 收口为账号认证因子

纠正之前 GLOBAL→PLATFORM/TENANT 的绑定设计：LOCAL/TOTP 仅允许 GLOBAL 材料；该值表达账号归属，不是 PBAC 的访问作用域。绑定/读取/验证码验证、原始证明围栏、作用域切换和安全状态读取已同步修改。密码及业务授权作用域规则不变。待绑定流程按 subject 唯一，CAS 使用同一账号凭据；激活和解绑调用全账号强失效。二维码标签仅包含用户名，继续提供二维码与等效手动文本。解绑 DTO 改为显式 confirmAccountRevocation，不保留旧参数兼容。

真实 dev：IDEA DEBUG / npm run dev / 本机 tiny_web。SpringLiquibase 于 11:28 成功执行 434 两个 changeset。迁移前后 9 份凭据 ID、配置 SHA-256 和 activated 完全一致（受限本机 .local/pbac/account-totp-before.sha256.tsv 与 after 文件对账）；9 份现为 GLOBAL，TOTP scope policy 关联为 0。账号 3287 的原平台凭据保留材料，世代增加以使旧证明失效。旧 pending 基线与账号材料不匹配时取消；不重新生成或启用已有账号凭据。多材料冲突、已激活却无启用策略的异常数据会在迁移前停止，不任意选择密钥。

运行验证：platform_admin 密码登录进入 OPTIONAL 提示；页面 POST /self/identity/totp/enrollments 返回 200，credential generation 与 base generation 同为 1，realm=GLOBAL，标签 TinyPlatform:platform_admin，二维码及手动文本均出现，无页面告警。既有 24 条 TOTP 来源条件均包含 GLOBAL，无新增角色授权。旧 PlatformTotpRealmRepair 临时源工具已移除，已执行的历史回执及证据保留，不继续推广作用域派生方案。

验证：78 模块 compile 成功；NativeTotpLabelTest 2、UserAuthenticationMethodProfileServiceTest 7、SecurityServiceImplMfaDecisionTest 6、NativeTotpControllerTest 9，合计 24 测试通过；前端 TotpBind/Setting/securityBootstrap 26 测试通过；type-check、build-only、Session-only 边界与规则生成一致性验证通过。中间测试曾遭遇缺失编译类，停 IDEA 后完整生命周期顺序重跑成功，不能以失败的 surefire-only 重跑当最终证据。更新了隔离库 NativeTotpCommandsMySqlIT 的账号语义，但未在 dev 执行其建删库用例。

验证边界：未读取用户实际密钥或代填真实验证码，故本条不宣称 platform_admin 已完成真实激活、激活后重新登录或跨租户真实 MFA 验收，也不宣称 14 项全部闭环。

## 2026-10-12：绑定验证码失败被误报为 token_revoked

真实 dev 的 11:30、11:34、11:36 激活请求返回 401；只读核对显示 enrollment 7c057221-ac5f-48fe-a870-0908f0f79698 仍为 PENDING、failed_attempts=3，账号 1481 的 TOTP generation=1、activated=false。不能将这些响应解释为绑定成功后的正常失效。

根因是 JdbcNativeTotpCommands 将验证码不匹配/限流返回值包装成 VerifiedCredentialContext.Rejected，被全局处理器映射为 token_revoked。现改为专用 EnrollmentCodeRejected，Controller 返回 no-store 的 422/TOTP_ENROLLMENT_CODE_REJECTED。真正的原始凭据撤销仍为 401/token_revoked。失败计数和锁定窗口保持不变；没有读取真实密钥、代填验证码或重置失败计数。

前端仅对这一专用错误保留二维码与登录态、清空验证码输入并提示校对后重试；成功绑定显示“绑定成功，请重新登录”。验证：NativeTotpControllerTest 10 项通过（包含真实 MVC 错码 422 与真正撤销 401 的区分）；TotpBind/request 45 项通过（包括错误后保留 QR、重试成功以及真正 token_revoked 不能静默重试）；type-check、build-only、Session-only 边界通过。IDEA DEBUG 重启使用修复后的代码。真实用户验证码成功激活不包含在自动化结论内。

## 2026-10-13：个人设置路由 404

定位：HeaderBar/Profile/TotpBind 仍跳转 /profile/setting，但 identity-ui 的 layoutRoutes 缺少该页面；/profile/center 同样缺失。补齐两个静态懒加载自服务路由，标记 requiresAuth/selfService。动态菜单守卫仅免除这类已注册自服务页面的业务菜单可见性检查，仍保留认证与 bootstrap；后端 self API 的 PBAC 不变，无新增角色权限和数据库变更。

验证：router/index、lazy-routes、Setting 24 项测试通过，包含空业务菜单下自服务路由、未登录拦截及业务页面拒绝；type-check/build-only 通过。既有 IDEA DEBUG 9000 与 npm dev 5173 保持运行。真实浏览器 platform_admin 密码认证后要求 TOTP，未代填或绕过；因此不宣称完成 MFA 后的资料接口全链验收。

## 2026-10-13：platform_admin 自服务权限到期修复

trace e0a6ab6f250ae82f979283596bb9a679 对应已完成 PASSWORD+TOTP 的 platform_admin；旧 SELF 角色 4080 的分配 4202 于 2026-10-12 13:43 到期。不是菜单路由问题，也不是认证失效。用户明确批准六项本人自服务长期基线后，在本机 tiny_web 创建 role 4089 / assignment 4208，代码 SELF_ACCOUNT_1481_BASELINE，仅绑定主体 1481、PLATFORM，end_time=NULL。动作仅为 platform:self:profile:read、credential:read、totp:read/setup/activate/revoke，保留主体等于资源用户、ownedBySubject、平台作用域及 GLOBAL 凭据约束；不包含头像、其他用户管理、资料写入、改密或登录历史权限。TOTP 命令原认证/验证码校验不变。

执行脚本 .local/pbac/self-service-baseline/provision.sql 绑定服务器 UUID、原始六份条件摘要、发布策略 epoch/digest、账号及平台资格和旧分配到期时间。先完整事务写入再回滚核实新角色/审计均不存在，然后提交；新增来源、条件、分配与审计同事务。保留原 4202 到期状态，不续期旧临时来源；发布策略仍 epoch=3。SELF_SERVICE_BASELINE_PROVISION 审计记录真实操作人 bliu 和专项授权，无伪造认证因子。

真实浏览器通过既有 npm dev 5173 / IDEA dev 9000，以 platform_admin 的真实密码 Session 读取三个接口：/self/identity/profile、/self/identity/credential、/self/identity/totp 均 200，subjectId=1481，scope=PLATFORM，凭据/TOTP realm=GLOBAL。浏览器本身仍停留 TOTP 校验页，未代填验证码，不能据此声称完整 MFA 后页面交互已经验收。修改仅限本次已批准的开发库授权数据，无集群同步。

## 2026-10-13：侧栏个人页导航

真实平台菜单 317（个人页）下有 310（个人中心）和 315（个人设置），enabled=true/hidden=false，但中心仅依赖 platform:user:avatar:read，设置的必需依赖组也包含头像读取。头像是页面中失败可降级为默认图标的可选区域；其临时来源到期导致整个个人页面及结构父目录消失。不是静态路由注册即可解决。

新增正式迁移 435-self-service-menu-dependencies：个人中心要求本人资料读取；个人设置保留本人资料/密码凭据/TOTP 三项必需读取，移除可选头像的页面准入依赖。不新增头像来源，不改头像接口 PEP，保留分组、否定条件及其余 requirements。平台与租户同名载体分别按 tenant_id/permission namespace 匹配。更新 MENU_CONFIG 版本域，PLATFORM 39→40、TENANT:1 471→472。

真实 IDEA DEBUG SpringLiquibase 于 14:04:54 执行该迁移成功，应用启动成功。浏览器调用当前 /sys/menus/tree 返回 200，包含 317→[310,315]，标题为个人页→个人中心/个人设置，ETag 已更新。Sider 直接消费当前服务器菜单且没有二次 authority 过滤；目录显示来源为服务器 STRUCTURAL_ANCESTOR，未新增目录业务许可。完整 MFA 后原用户浏览器的视觉结果未代替用户认证进行验证。

### 2026-10-13 专用角色审批初始化与认证模型偏差（未完成业务批准）

按用户明确请求创建 platform_governance_reviewer（3289），密码仅存本机 0600 受限文件；未设置 TOTP。436/436b 经实际 IDEA DEBUG SpringLiquibase 执行，原 npm dev 服务保持。一次性审批初始化绑定申请人1481与配对3288:1050、3287:1040，专用角色4091/分配4210/11项来源，策略3→4；整事务回滚验证通过，重复初始化拒绝。12项条件检查通过，真实受管角色拒绝普通修改、不可变回执UPDATE/DELETE拒绝并回滚验证通过。

真实浏览器密码登录进入OPTIONAL TOTP设置，可暂缓后进入工作台；审批导航、队列和申请3详情可读取，仅展示详情，无近期TOTP直接批准403，申请3仍PENDING，两目标均无新增有效角色。用户选择先实现其余部分，实际申请/批准与目标权限生效未验收。

发现审批账号密码由既有 NativeAuthenticationBootstrap 写入PLATFORM，导致仅GLOBAL的本人credential读来源403。前向修正至本人GLOBAL/PLATFORM读取已提交，策略4→5，并有独立维护回执；**该次修正的先行回滚调用因连接未排空失败，不得记录为回滚通过**。用户随后强调统一认证模型，应停止将扩大realm谓词当作最终方案。当前规则91仅统一TOTP并明确保留密码作用域规则，平台/租户创建链仍生成作用域密码；这是需重新收敛的设计/实现偏差。原回执及变更保留，不能声称尚未提交或静默抹去。

### 2026-10-13：统一账号密码与本人基础能力（替代上述 realm 兼容方向）

用户明确要求密码与 TOTP 均归统一账号。平台创建、租户创建、租户初始身份及离线身份初始化改写 LOCAL/PASSWORD/GLOBAL；登录和凭据证明直接校验账号材料，不读取 PASSWORD/TOTP 作用域方法策略。本人改密只更新 GLOBAL 并使全账号旧会话失效。租户管理他人密码的两个旧接口及按钮退出；不得以租户管理权限修改统一账号密码。移除审批初始化工具刚增加的 GLOBAL/PLATFORM 兼容修正入口，历史不可变回执保留。

正式迁移437在实际本机tiny_web先做连接内临时回执表/完整事务回滚演练，再由IDEA DEBUG真实SpringLiquibase执行成功。材料配置摘要未变化；12份PASSWORD和9份TOTP均GLOBAL，PASSWORD/TOTP方法策略0行，当前来源/发布策略非GLOBAL凭据谓词0处，策略epoch5→6。新增PASSWORD数据库约束真实拒绝作用域材料插入，探针事务回滚。多材料或禁用策略冲突会停止迁移，不自动选择密码或放开禁用凭据。

真实npm dev浏览器验证：platform_admin、专用审批账号、default/admin三者账号密码均认证成功；前两者本人凭据接口200且realm=GLOBAL。default/admin随后因已到期角色的自服务来源收到403，不能将密码认证成功写成完整登录验收通过。

用户随后明确批准全部有效账号的六项本人基线：资料读取、密码状态读取、TOTP读取/绑定/激活/解绑。实现AccountSelfServiceBaseline v1与JdbcAccountSelfServiceFence：基础来源由当前持锁账号产生，校验已准入作用域资格、原始凭据和强失效状态；不读取角色分配。基线策略与当前发布策略合并执行，保留显式拒绝、平台约束和决策审计；本人目标及GLOBAL凭据条件仍必要。其他写入/审批必须有独立角色来源，不在基线内。TOTP近期原始密码及验证码校验保持。

定向Maven测试26项通过（基线5、统一迁移4、Controller12、方法投影5）；前端30项定向用例分别通过，type-check/build-only通过。完整账号基线真实浏览器验收结果续记；高权批准仍要求真实独立审批人近期TOTP，未伪造认证，也未宣称dongkang/totp角色已经生效。

账号基线实际运行验收：IDEA DEBUG于23:53启动成功；原npm run dev未替换。default/admin重新密码登录后进入正常OPTIONAL设置页，生成二维码按钮可用，暂不设置入口存在；本人profile/credential/totp三个接口均200，后两者realm=GLOBAL。专用审批账号重新密码登录后credential/totp均200，申请3详情200/PENDING；带真实Session与CSRF但未完成近期TOTP的批准请求403，申请保持PENDING。此负向结果证明本人基线未扩展成业务批准权限，不是审批成功证据。未代填真实账号TOTP、未改变dongkang/totp角色绑定。规则生成/校验与本地dev契约门禁通过。

### 2026-10-14：角色申请撤销语义与目标用户名

申请人不得通过/拒绝自己提交的申请，只可在现有PBAC允许时撤销；独立审批人不可撤销他人的申请。最终执行器、服务拒绝入口和allowedActions投影同步约束，未将拒绝接口改写为撤销，也未授予新的cancel权限。审批列表及详情在原授权行谓词内联查目标账号用户名，DTO/前端同步展示用户名及ID，不另行请求用户管理列表。历史审批结果未改写。

定向服务测试11项、页面测试19项通过，覆盖自拒绝阻断、不写审批结果、现有撤销与目标用户名展示。前端类型检查完成；真实IDEA DEBUG与npm dev运行核验续记。

IDEA DEBUG于2026-10-14 08:30:40启动成功。原npm dev浏览器使用专用审批账号密码认证，GET申请3返回200、targetUsername=dongkang、targetUserId=3288、PENDING；未完成当前会话TOTP，allowedActions为空。用户名SQL投影真实通过，不以此冒充MFA后审批生效验收。

### 2026-10-14：本人TOTP状态读取死锁修复

trace ad2537533ae9ceb93d824b6e0836c760。真实InnoDB死锁记录为账号3289的TOTP状态FOR UPDATE与密码状态FOR SHARE并发，凭据证明/材料在主键和唯一索引上的锁形成等待环。GET状态错误复用写命令锁模式。JdbcNativeTotpCommands.read改为材料及绑定记录FOR SHARE；setup/activate/revoke继续FOR UPDATE，PBAC和原始凭据锁不移除，无自动重试掩盖。

IDEA DEBUG于08:35:55启动修复代码，原npm dev浏览器真实Session执行10轮、每轮6个并发请求（profile/credential/totp各2个），共60次全部200，无失败。该测试Session仅PASSWORD，未声称已完成TOTP因素后的页面/审批闭环。账号TOTP GLOBAL generation=1及EXPIRED/ACTIVATED绑定记录revision=2前后相同；只保留必要读取审计，无新增测试账号/数据库。7项既有账号基线/标签定向测试通过；并发HTTP是本次锁修复的运行验证证据。

### 2026-10-14：本人资料修改账号基线

trace 93ad08da3bac0097f4bda3153cab1f5f实际为platform_governance_reviewer完成PASSWORD+TOTP后的PUT/self/identity/profile；此前六项基线不含写入。用户明确批准增加本人显示名/邮箱/电话修改后，AccountSelfServiceBaseline升级v2，平台和租户均增加本人profile:update，保留subject=target、ownedBySubject、scope与原始身份围栏。资料操作不要求并不存在的credentialRealm属性；密码修改、用户名及他人资料仍不在基线。既有CAS/命令回执/审计不变。规则91及AGENTS同步生成校验通过。

18项定向测试通过。IDEA DEBUG于08:46:25真实启动；原npm dev浏览器Session+CSRF提交本人显示名修改返回200，重新读取确认持久化；旧修订号返回409；使用业务接口恢复原资料返回200，重新读取与原资料完全一致。保留两次命令回执/审计和递增修订号，不新增测试库或账号。该浏览器验收Session仅PASSWORD，未代填TOTP或宣称审批业务已完成。

### 2026-10-14：platform_admin 初始治理角色替换

用户明确批准替换为 ROLE_SUPER_ADMIN 并迁移原受限治理能力。正式迁移438增加不可变 pbac_initial_role_transition 回执，IDEA DEBUG SpringLiquibase于22:32执行成功。PlatformInitialRoleTransition离线工具绑定显式主体、源/目标角色、操作人、服务器UUID、运行依赖摘要、状态摘要及策略版本；停写排空后先完整事务回滚验证，再提交。角色约束或状态漂移不自动放宽，重复初始化由唯一不可变回执阻断。

实际tiny_web于22:35提交：账号1481的ROLE_PLATFORM_ADMIN(1050)分配1077撤销；ROLE_SUPER_ADMIN(1040)新分配4212生效。176项原来源逐项保留原条件，并加SUBJECT.id=1481限制后与目标角色原条件合并；其他主体不获得新增分支。原来源及历史初始化回执保留，映射记录176项，发布策略epoch仍为6。未修改其他用户绑定或审批申请，不将超级管理员解释为绕过独立审批或本人近期认证。

条件组合定向测试32项通过，离线回滚演练通过，Maven compile通过，规则生成/校验通过，rollout脚本语法检查通过。提交后IDEA DEBUG于22:36:40启动成功；原npm run dev浏览器重新密码登录，/sys/users/current返回200、roleCodes为ROLE_SUPER_ADMIN及SELF_ACCOUNT_1481_BASELINE，不再含ROLE_PLATFORM_ADMIN。真实Session读取菜单树、分页平台用户及申请3详情均200。当前验证会话尚未完成近期TOTP，此记录不代表高权申请批准或全部14项验收完成。

### 2026-10-14：内置用户标识与保护

按用户要求采用与角色一致的布尔字段user.builtin，默认false、普通创建及更新DTO不接受该属性。迁移439仅根据已有不可变初始治理主体回执回填，不按用户名或角色推定。初始角色初始化工具后续在同一事务内建立回执并写入标识，回滚摘要纳入builtin。

平台列表/详情与身份定义响应增加builtin；列表、详情及身份编辑器展示是否内置，内置用户名只读。最终身份更新经原PBAC裁决后拒绝内置用户名变更；数据库触发器保护用户名、稳定编码、主键、删除及标识清除，普通账号不能无初始化回执提升标识。禁用/锁定/凭据失效仍走原安全流程，未新增业务授权或绕过MFA/审批。

后端定向测试24项、前端平台用户测试29项、vue-tsc及规则生成校验通过。IDEA DEBUG于22:49:54启动成功，SpringLiquibase真实执行439；实际tiny_web仍12用户，仅1481内置。回滚事务验证改名、清除标识、删除及3287无回执设置内置均被数据库拒绝；安全禁用在事务内可执行，回滚后1481仍启用。npm dev浏览器重新密码登录，平台列表及1481详情HTTP200，builtin=true；其他可见账号false。测试未新增账号/库或提交安全状态变化。页面视觉验证续记。

页面最终核验限制：实际浏览器进入/platform/users/governance后，被现有已绑定账号认证流程导向/self/security/totp-verify?redirect=/platform/users/governance；用户Chrome现有页也停留登录页，没有可复用的已完成认证会话。因此真实页面列及详情的视觉核验尚未完成，不能以HTTP200或组件测试代替。已请求用户在本地完成动态验证码验证，不读取密钥、不关闭认证要求。

身份编辑器定向测试5项通过，包含内置用户名输入禁用且写请求不携带builtin；本次前端定向测试合计34项。

用户随后完成platform_admin真实两步验证，补齐页面验收：原npm run dev浏览器已进入/platform/users/governance，列表“是否内置”列中platform_admin为“是”，dongkang、totp及其余可见账号为“否”。点击1481行详情后，真实详情抽屉显示“是否内置：是”，期间无HTTP失败或异常页跳转。自动化最初按精确可访问按钮名称定位超时，改按已观察到的行内按钮文字正常点击后通过；未修改业务逻辑或认证。此前页面视觉验证缺口现已关闭，本结论仅覆盖本次内置账号功能。

### 2026-10-14：正式平台治理审批员

440由IDEA DEBUG真实SpringLiquibase于23:09:26执行，应用23:09:46启动成功。回执指定角色4091从INITIAL_PLATFORM_ROLE_REVIEWER收敛为正式内置ROLE_PLATFORM_GOVERNANCE_REVIEWER/平台治理审批员；保留审批账号3289的分配4210、11项来源、条件及策略epoch6，不重建账号、不授超级管理员、不改变两组授权范围。首次初始化工具改为使用正式预置角色，要求无已有来源/分配，仍绑定显式人员和配对、排空、摘要、回滚检查及永久关闭回执。旧角色编码仅出现在前向迁移识别中，无运行时兼容分支。

12项初始化条件检查、11项审批服务测试及规则校验通过。实际dongkang申请3仍PENDING，totp历史1已拒绝、2已撤销；准备分别审批现有待办与重新申请。真实审批会话完成密码登录进入TOTP验证；申请账号近期验证须符合配置的5分钟窗口。两条APPLIED及实际绑定结果另行记录，不以正式角色建立代替业务验收。

真实业务闭环已于同日晚完成：用户分别完成申请人与审批人的TOTP。审批账号/sys/users/current返回ROLE_PLATFORM_GOVERNANCE_REVIEWER以及PASSWORD、TOTP；申请3详情200且allowedActions=[approve,reject]。platform_admin以本人真实Session/CSRF提交totp(3287)→ROLE_SUPER_ADMIN(1040)，HTTP200生成申请4/PENDING。审批账号通过npm dev实际页面，逐条核对弹窗目标及角色后点击确认：申请3于23:13:59 APPLIED，申请4于23:14:37 APPLIED，均requestedBy=1481、reviewedBy=3289。没有SQL改申请状态或直接插入目标绑定。

数据库核验：dongkang→1050的唯一有效分配4213，totp→1040的唯一有效分配4214；审批账号仍仅4210→4091。重新刷新实际审批页面两条均APPLIED，仅剩详情操作；platform_admin真实会话GET/platform/users/3288/roles和/3287/roles均200，分别返回ROLE_PLATFORM_ADMIN和ROLE_SUPER_ADMIN。授权审计67022/67027均PBAC_MUTATION、actor3289、SUCCESS、role-approval.approve，与目标及角色匹配。未使用目标账号口令登录，当前角色读取证据来自已授权的平台管理接口，不冒充目标自身完整登录/业务矩阵验收。

补充：在运行中的dev尝试旧初始化verify-rollback被停写排空围栏阻断，无变更；不将其记为新工具完整回滚演练通过。既有安装的回执与来源保留，正式化只执行440元数据迁移，未重跑首次授权。新增安装初始化分支已编译及条件验证，未为此新建数据库或额外审批账号。


### 2026-10-14：通用治理审批与多角色申请

441 于 23:38:03 由本地 IDEA DEBUG 的真实 SpringLiquibase 执行，应用于 23:38:23 启动成功，数据库为实际 tiny_web。策略 epoch 6→7，正式审批角色4091来源11→12，增加 delegation:revoke；保留原来源ID并替换其条件，旧初始化回执不修改，新增不可变升级回执。审批条件不再包含固定申请人、受益人或角色ID，依赖当前平台来源、有效目标/角色（授予）、独立申请/受益关系、近期TOTP及最终执行器的作用域和受管角色限制。队列可读不等于审批允许；其他显式拒绝策略保留。

首次初始化工具同步改为显式审批主体+通用条件，不再接收目标—角色配对；既有安装不得重开入口。新安装工具编译及条件检查通过，但没有创建新数据库或声称已完成其实际首次提交演练。

申请HTTP契约改为roleIds数组，1至20个不重复正整数；服务按稳定顺序逐角色预检，在同一事务提交多条独立申请，后续写入或提交前授权失败将整体回滚。每条申请独立审批/撤销，不支持申请人自批。前端用户名/用户ID分列、角色多选；本人待审批申请可以撤销，已生效授权需要另发REVOKE申请。

后端17项定向测试、前端原24项定向测试、vue-tsc及规则构建/校验通过。真实DB核对5项治理来源均无3287/3288固定目标条件，升级回执base_epoch=6/result_epoch=7。原申请3/4及目标绑定保持APPLIED/ACTIVE。多角色新增真实提交和撤销、通用范围的独立审批页面验收等待两位操作账号本人完成本轮TOTP；不能将条件测试或迁移成功记为这些业务操作已通过。


用户随后完成两位账号真实TOTP，本轮实际验收：向totp提交[1050,1040]，因已持有1040整批400且未生成部分申请；单项1050生成申请5/PENDING，独立审批账号详情200并投影approve/reject，申请人仅cancel；申请人强行POST approve返回403。npm dev表格实际显示“目标用户名”“目标用户 ID”两列及totp/3287，点击本人申请撤销得到204，申请5=CANCELED。

进一步使用原名单以外的既有测试账号e2e_admin_b(1304)，申请1040生成6/PENDING；独立审批账号3289读取approve/reject并实际拒绝，HTTP200、REJECTED、reviewedBy=3289。该操作验证通用范围的真实审批写入，没有为测试增加有效高权角色。现有dongkang1050、totp1040绑定保持ACTIVE，1304角色基线不变；本轮仅新增两条已终结申请及必要审计，没有待清理有效授权或新账号。实际多选表单展示20项上限和逐角色处理说明；新增多角色前端用例通过，前端定向合计25项，后端17项。未宣称本轮已实际提交两个均有效的角色并逐项批准；批量正向载荷由组件/服务契约测试覆盖，真实整批拒绝由HTTP验收覆盖。


2026-10-14 预检403修复：受管治理角色普通分配仍由ManagedGovernanceRoles拒绝。前端仅对显式opt-in的POST /platform/role-assignment-requests/precheck将403交给表单处理，保留拒绝和提交禁用，不跳整页异常；其他写入403不受影响。真实IDEA DEBUG + npm dev选择3288/治理审批员，预检403且URL保持审批页，表单展示明确原因、提交禁用，无授权写入。56项前端定向测试通过。此项不代表已实现治理审批人员交接/增补入口，亦未解除初始化回执保护。

2026-10-14 预检400修复：将审批预检的显式局部错误选项统一为roleApprovalPrecheckErrorsLocally，仅精确POST预检的400/403留给表单；missing_tenant仍优先清理上下文并登录，其他接口/方法错误路由不变。IDEA DEBUG + npm dev真实选择3288/1050，返回400“目标用户已持有该角色，无需申请授予”，URL保持审批页，输入保留、提交禁用，无写入。60项前端定向测试通过。

### 2026-10-15：目标用户搜索及 PBAC 角色穿梭选择

审批表单改为用户名/展示名搜索，标签展示用户名及稳定用户ID；从用户页面进入时按ID读取受控详情并带入。复用现有GET /platform/users分页查询和详情，不新增读取权限。先选择授予/撤销，再以穿梭框整理本次roleIds；切换用户、操作或关闭表单立即清空，异步候选按请求世代和认证上下文校验，旧响应不能覆盖新目标。

GET /platform/roles/options新增成对targetUserId/actionType查询参数；普通目录消费者不受影响。候选服务先执行原目录PBAC，再对ONE_STEP角色逐项调用正式申请预检，各项使用独立事务；已持有/未持有、受管来源、无权限、认证不满足及冲突申请均不能作为可申请候选，基础设施错误仍向上失败。响应仅供展示，不形成权限租约；最终提交继续完整PBAC、来源和角色状态重验。

真实IDEA DEBUG(dev/tiny_web)于12:46:36启动，npm dev实际浏览器中用户完成本人TOTP：dongkang(3288)自动以用户名带入；授予候选仅1040，撤销候选仅1050。把1040移至右侧后切换撤销，右侧立即清空；再选1050移至右侧，按用户名搜索totp返回200并选中3287，右侧再次清空，撤销候选更新为1040。受管治理审批员不在候选中。取消表单结束，无提交；DB核对原申请状态及3287→1040、3288→1050有效绑定未改变。

前端表单21项、请求与预检40项、候选API契约2项通过，vue-tsc通过。此验收覆盖搜索、服务器候选、穿梭选择和清空；没有提交或撤销用户实际角色，不将其冒称新的角色审批生效验收。治理审批人员交接入口仍属独立缺口，本次未放开初始化回执保护。

补充最终版本：候选中的RESOURCE_CONFLICT单项排除，其他非预期业务错误/数据库错误继续失败；后端18项定向测试及全依赖编译通过，最终IDEA DEBUG于12:51:51启动成功。实际页面核心流程验收在此前版本完成；最后变动仅增加冲突候选排除分支，由定向测试验证，未重复提交业务写入。

### 2026-10-15：资源管理统一展示入口

/system/resource新增“目录与页面”“页面按钮与操作”“后端 API 接口”页签。目录和页面共同保留菜单树层级，直接复用Menu.vue、MenuForm和MenuRequirementsEditor；按钮/API逻辑抽为CarrierManagement并通过显式kind隔离，切换页签销毁旧编辑态、丢弃迟到查询及旧删除确认。菜单仍使用/sys/menus，其他两类分别使用/sys/ui-actions和/sys/api-endpoints，不新增聚合接口、不合并主键命名空间、不改变PBAC策略或数据库。

修正旧菜单测试主体夹具为当前permissions字段（不恢复authorities兼容）。24项定向测试及vue-tsc通过。原/system/menu继续复用同一菜单编辑组件，本次没有修改导航数据库或删除已有菜单入口。实际IDEA DEBUG后台保持运行，npm dev已热更新；真实页面验证等待本轮浏览器TOTP，后续另记结果。

用户完成TOTP后，真实本地浏览器验证三个页签分别请求/sys/menus、/sys/ui-actions、/sys/api-endpoints，均返回200并渲染实际数据。个人页目录的原菜单编辑抽屉正确回填名称、路径、重定向及显隐配置，取消退出未提交。实测发现按钮空pagePath被显示为undefined undefined，已按载体类型改为“—”占位并热更新验证。未改变业务数据或授权。另观察到现有头像读取/sys/users/current/avatar返回403，属于独立问题，本轮资源入口验证未修复该接口。

### 2026-10-15：本人头像读取接入账号自服务基线

根因：NativeAvatarAuthority原先对本人读取也强制要求角色来源，账号自服务基线仅覆盖资料/凭据/TOTP，导致platform_admin头部头像GET /sys/users/current/avatar返回403。本次将本人头像读取加入account-self-service:v3，使用JdbcAccountSelfServiceFence核验有效账号、当前准入资格、原始凭据和强失效，再以本人对象条件合成来源及ALLOW策略，与发布的DENY和平台约束共同执行最终PDP。头像存储仍保留当前作用域；不把跨作用域图片合并为全局公开头像。

仅readOwn启用该来源；readScoped、上传、删除保持独立授权。输出租约记录账号基线来源类型，每次checkpoint重新执行账号fence、当前发布策略与图片修订校验，不以空角色证明冒充角色授权。原角色来源撤销测试改用readScoped(7)保持其测试语义，未运行创建独立库的MySQL IT。

7项后端基线测试通过（含双作用域本人读取、他人拒绝、发布DENY及头像写入不获基线）；依赖模块编译通过；HeaderBar 9项前端测试通过；规则构建与一致性校验通过。IDEA DEBUG dev后端于13:20:14启动成功，端口9000，前端沿用npm run dev。重启使原内存会话失效，已重新密码登录；真实页面与接口最终验收等待用户完成本轮TOTP。没有改动授权或头像业务数据。

本轮真实验证补充：用户完成TOTP后，platform_admin(1481)的GET /sys/users/current/avatar返回204，X-Avatar-User-Id=1481、X-Avatar-Scope=PLATFORM:PLATFORM、revision=0；页面重载再次返回204，头部显示默认头像且工作台正常。GET /sys/users/3287/avatar仅检查状态/头部，返回403，未读取图片内容。当前账号没有已设置头像，因此本轮实测覆盖无头像分支，未声称已实测200图片流及输出期撤权。自动审批拒绝最初包含他人响应体读取的验证脚本，改为状态/头部检查后获准且完成。

个人设置页实际加载正常：/self/identity/profile、/self/identity/credential、/self/identity/totp均200，本人头像两次204；页面显示基本信息、头像区域和资料表单，无403跳转。此次只读验收未提交任何头像/资料写入。

### 2026-10-15：本人头像上传与删除自服务扩展（本地真实闭环通过）

按用户明确授权，账号基线升级为account-self-service:v4，覆盖本人头像读取/上传/删除。NativeAvatarAuthority仅对显式本人命令使用账号fence及对应作用域头像动作集合，仍执行当前发布DENY、平台约束、原始凭据和强失效校验。租户写入先锁租户再锁账号/头像，保持配额锁顺序。预检摘要绑定原始认证、账号基线版本、主体、作用域和动作集合，不包含每次求值时间；提交仍重验摘要、发布epoch、图片/资料修订、输入摘要、幂等回执及审计，未修改他人头像授权。

个人设置新增“删除头像”确认操作，走delete-prepare再DELETE；上传与删除期间禁用重复操作，成功后重读并通知头部/个人中心刷新。新增前端删除契约测试覆盖预检拒绝不提交、主体漂移不提交和正确命令绑定。

7项后端基线测试（头像断言覆盖两个作用域的读/写/删）、18项前端测试及vue-tsc通过，规则构建校验通过。旧MySQL IT中角色撤销不能再取消本人账号基线，改为验证角色撤销后本人幂等重试仍成立、账号禁用后拒绝；显式策略限制夹具改为DENY，未执行建库型IT。IDEA DEBUG于14:03:57启动成功。真实本地tiny_web服务器UUID=dc67ad14-9914-11f0-8286-9863279b9310；验收前1481头像行和命令回执均0。计划使用纯色临时PNG上传，经业务删除恢复无头像，保留审计及修订记录。当前密码登录已完成，窗口停在TOTP验证页，尚未执行写入，不声明完整闭环已通过。

真实写入复验补充：用户已完成TOTP。17:19及17:26的真实页面上传预检均200，提交403（Original avatar confirmation changed or expired），未写入头像。根因是确认摘要包含Session每次请求滑动的authorityUntil；已从本人基线的原始认证摘要中排除此字段，预检持久有效期及当前账号fence仍校验期限，原始认证时间、凭据世代和动作仍绑定。新增NativeAvatarPreviewEvidenceTest两项通过，连同7项基线测试及依赖编译通过。运行中IDEA尚未确认加载此修复，不声明上传/删除闭环通过。IDEA线程诊断显示MemoryDiskConflictResolver.askReloadFromDisk模态对话框；自动化仅能读取主窗口，无法取得该对话框或有效执行热加载，需要先关闭文件冲突对话框后继续真实验收。

用户解除IDEA磁盘冲突后再次真实复验：18:15:23预检200，18:15:24上传仍403（traceId=c782286771008c07b2fd9777cc89d641）。IDEA自动化点击HotSwap及动作菜单没有确认重载成功，已请求手工Reload Changed Classes，未重启替代服务或绕过校验。只读核验tiny_web中user1481的user_scope_avatar行数=0、pbac_avatar_command_receipt行数=0，未留下测试图片。9项后端定向测试通过。完整上传/展示/删除验证仍待确认新类载入，不能视为通过。

18:20用户明确确认已执行类重载后，实际上传仍403（ff8f618a9bbbabe8bc9ccdee6fcae240）。因此此前“实际请求仍执行旧摘要校验”的断言证据不足，撤回该归因；当前真实缺陷仍待定位。已将NativeAvatarPreviewStore的摘要、策略版本、到期分支区分为不同拒绝原因，保留全部拒绝条件且不输出认证材料。18:21:33依赖编译与9项定向测试通过，等待将本次诊断版本热加载到IDEA后继续实际请求验证。

最终运行验证（18:43—18:49）：修复 IDEA clean 后 protobuf/gRPC 生成链并完成 clean compile 后，原 IDEA DEBUG 配置启动 TinyPlatformBootApplication（PID 37871，18:43:06 启动成功），使用既有 npm run dev 和本机 tiny_web。用户完成本人 TOTP 后，platform_admin 在个人设置实际上传测试图片成功，GET /sys/users/current/avatar 返回 200；头部及设置页两处图片均解码为 200×200，数据库 revision=1、present=1、图片 592 字节。18:49:01 经页面确认删除，DELETE 同路径返回 200（traceId=db64dfd110d699349165570a0f3cace1），后续读取 204，两处图片及删除按钮消失。数据库 revision=2、present=0、size_bytes=0、content_bytes=NULL，测试图片已通过业务接口清除，本机 /tmp/pbac-avatar-fixture.png 已删除；保留修订记录、命令回执及必要审计。全过程未绕过 PBAC、认证和预检校验。

验证边界：9 项后端定向测试、18 项前端定向测试及类型检查通过。IDEA 构建期间另外发现平台用户控制器集成测试预期 200/204 实际 403，后续修复见下节；本次头像闭环不能外推为全量 PBAC 验收完成。

### 2026-10-15：平台用户控制器 403 测试夹具修复

20:43 原测试 9 项中 6 项失败可重复复现。根因是夹具混用 PLATFORM 与租户 ID 1，被 PlatformRoleApprovalAuthorizationManager 正确拒绝。改为每例清空上下文后设置 PLATFORM，未修改生产准入和最终 PBAC。删除未被实际安全链接入的旧载体仓库 mock，测试恢复 CSRF，未知路径 denyAll。新增污染上下文、匿名、缺失 CSRF、最终角色授权拒绝断言，并验证应用拒绝场景确实调用了服务，避免入口 403 冒充最终拒绝。最终整个 tiny-identity-access-web 默认测试共 50 项通过、零失败、零跳过；IDEA skipTests=false。

真实验收复用 IDEA DEBUG PID37871、npm run dev PID8159、本机 dev tiny_web；未启动替代服务。用户在本轮唯一自动化窗口完成 platform_admin TOTP。20:46—20:50 平台用户列表、totp（3287）详情及角色明细、审批列表和 /platform/roles/options 均 200；页面展示 totp 的 ROLE_SUPER_ADMIN，申请表单正确显示用户名及 ID、后端筛选出的 ROLE_PLATFORM_ADMIN 授予候选。表单取消，未提交申请或修改账号状态/角色，不产生待清理业务数据。

范围：真实浏览器确认读取、候选及申请入口；状态修改和角色 PATCH 的允许/拒绝在真实控制器 MockMvc 层验证，应用服务为 mock，不能当成真实数据库写入验收。当前管理员页面仍提示直接角色变更能力受限，本轮未为测试增加权限。全仓库构建、任意角色的完整审批写入不在本次通过结论内。
