# 平台治理审批员与本地首次授权初始化

该离线 Java 工具处理已有平台账号的首次审批授权，不是正常审批接口，不授予超级管理员角色，不写申请状态或目标用户角色，也不签发认证因子。

当前安装范围：本机 `tiny_web`，显式审批人。当前有效角色分配提供审批资格，不限定申请人、新用户或角色ID名单。审批人与申请人及受益人必须不同。授予来源包含近期 TOTP、当前角色/目标启用条件，回收保留近期 TOTP 与独立性；审批仍由原业务 PEP 和独立审批约束执行。

专用账号在初始化前须已存在且具有有效平台资格、没有角色分配。创建账号使用正常平台创建入口；安装阶段明确授权时，可使用现有 NativeAuthenticationBootstrap 只初始化密码与平台身份，不设置 TOTP。口令保存在本机 0600 文件，不提交仓库。

## 执行

先通过 IDEA DEBUG 正常启动执行 436、440、441 迁移，再停止全部 tiny_web 写入并排空连接。使用实际应用依赖 classpath 编译以下三个源文件到受限目录：

- `PlatformUserCreateInitialization.java`（复用摘要、数据库围栏和策略编解码工具）
- `PlatformRoleApprovalInitialization.java`
- `PlatformRoleApprovalInitializationTest.java`

```sh
java -cp '<编译输出>:<实际应用classpath>' PlatformRoleApprovalInitializationTest
java -cp '<编译输出>:<实际应用classpath>' PlatformRoleApprovalInitialization prepare <新0600计划> <审批人ID> <真实操作人> <变更票据>
java -cp '<编译输出>:<实际应用classpath>' PlatformRoleApprovalInitialization verify-rollback <计划>
java -cp '<编译输出>:<实际应用classpath>' PlatformRoleApprovalInitialization apply <计划>
```

计划绑定服务器 UUID、策略 epoch/摘要、主体和角色快照、Java 与依赖及工具摘要，30 分钟过期。正式内置角色 ROLE_PLATFORM_GOVERNANCE_REVIEWER 由迁移建立；初始化复用该角色，并要求其没有已有来源或分配。分配、逐动作来源条件、追加策略和初始化回执同事务提交。保留原有策略与平台约束。原子回滚验证后才 apply；不可变回执永久关闭初始化，撤权不重开。受管角色禁止普通角色、条件、绑定及工作流入口修改；停止账号或平台资格会阻断其使用。

授予动作仅为审批队列读取、批准、拒绝、平台角色授予/回收、限定菜单导航及六项本人自服务。无申请、用户管理、策略发布或任意角色分配能力。本地个人页菜单 ID 为当前安装的 310/315/317，审批菜单按路径解析；此工具目前限定本机安装，不得直接复制至不同数据库。

恢复 IDEA DEBUG 后，以 npm run dev 的真实会话验证密码登录、菜单与队列。近期 TOTP 未完成时，实际批准应拒绝，不能用测试认证替代。真实审批成功必须核查申请 APPLIED、对应唯一有效 role_assignment、审批审计及目标账号重新登录后的权限；这些结果应分别记账。

## 统一账号认证

本人密码与 TOTP 仅接受 GLOBAL。先前 OWNER_CREDENTIAL_REALM 维护已被 437 统一账号认证迁移收敛，旧维护命令已删除；维护回执保留作历史证据，不作为兼容入口。

## 正式角色与闭环验收

440 保留已有初始化角色的稳定 ID、分配、逐项条件、策略及不可变回执，仅统一为正式名称与编码；不重开已使用的初始化入口，441另以授权范围升级回执及新策略版本，将现有精确配对前向改为通用审批条件。角色存在本身不产生审批权限。初始化计划必须明确真实独立审批人，范围固定为通用平台角色审批，账号不得依赖名称自动获得角色。

平台管理员提交申请 → 专用审批账号在 `/login` 平台登录并于 `/self/security/totp-verify` 完成本人验证（首次绑定 `/self/security/totp-bind`）→ 审批页 `/platform/role-assignment-requests` 批准 → 核验 APPLIED、独立 reviewedBy、唯一有效绑定及目标账号当前授权快照。没有真实独立审批人或尚未完成认证，不得报告治理业务闭环完成。审批账号无需内置账号标识，角色是内置角色。

当前范围支持后续平台用户的角色授予和回收，不再包含 dongkang/totp 配对条件。最终执行器仍拒绝租户角色、受管治理角色、无当前来源、显式拒绝、过期认证以及自批/本人受益。审批人员交接不能重跑初始化，须走受控授权变更。
