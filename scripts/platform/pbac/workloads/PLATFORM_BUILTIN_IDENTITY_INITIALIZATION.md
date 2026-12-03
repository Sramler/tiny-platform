# 平台角色授权申请人

产品定义由 `platform_builtin_identity_definition` 维护。`platform-role-requester` 对应角色 `ROLE_PLATFORM_ROLE_REQUESTER` 和默认账号 `platform_role_requester`。安装时选定账号负责人和唯一稳定编码。负责人通过现有 `POST /platform/user-provisions` 的正常流程设定初始凭据，保留该命令的 ID 及返回的用户 ID。制品没有默认密码。

当前本机维护适配器为 `PlatformBuiltinIdentityInitializationCli`。构建冻结运行时须包含现有清理维护 CLI 的表与触发器回滚校验实现。连接地址固定为无附加参数的 `jdbc:mysql://127.0.0.1:<port>/tiny_web`。传入九个参数，依次为仓库、票据、写入冻结、原 DEBUG 命令、运行摘要、数据库连接文件、计划文件、回滚证据文件及输出文件。文件权限与现有维护工具一致，全部绑定精确摘要。数据库凭据仅从运行时 `DB_PASSWORD` 读取。票据类型是 `PLATFORM_BUILTIN_IDENTITY_INITIALIZATION`，模式依次为 `VERIFY_INITIALIZATION`、`APPLY_INITIALIZATION`。第二步必须引用同一计划、运行、环境、票据及完整回滚证据。

计划仅包含 `commandId`、`purpose`、`definitionRevision`、`provisionCommandId`、`subjectId`、`username`、`userCode`。修订及用户 ID 使用十进制字符串。账号须已正式创建、平台资格有效且没有角色分配历史。初始化在一个事务登记不可变回执并设置 `builtin`。同一用途或账号只能初始化一次。如果应用阶段输出文件为空或写入失败，按原 `command_id`、`plan_sha256` 和 `subject_id` 回读 `platform_builtin_identity_receipt`，核对用户标识及 `builtin` 后确认原提交结果。

再由管理员配置角色授权及导航，以实际对象条件约束发起人、目标用户、目标角色及授予和撤销动作。列表、取消限本人申请。通过平台角色赋权审批将该角色分配给正式账号，始终保留申请人、受益人与审批人的逐笔互斥。最后以该账号实际登录验证提交和状态读取，再验证独立审批、拒绝及撤销各自的正式回执。
