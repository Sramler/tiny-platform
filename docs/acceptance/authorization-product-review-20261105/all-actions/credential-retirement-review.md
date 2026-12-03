# 两项旧租户凭据动作退役前置证据

只读实际 tiny_web，2026-11-05 16:04，数据库 UUID 见 `credential-retirement-inventory.json`；未写库、未修改账号、未运行 Maven。

## 当前引用

- `system:user:credential:read`、`system:user:credential:replace` 各有 6 条启用 permission 定义（平台模板与租户 1、3、5、6、7），合计 12 条。
- 两项角色绑定、当前正式来源、不可变来源回执均为 0。
- menu/ui_action/api_endpoint requirements 引用为 0。
- 当前发布版本 17 与全部存量发布文档/提案文档均无两项字符串引用；工作流治理资产 payload/result、租户基线快照及账号自服务基线均无引用。
- 当前 OperationRegistry 数据配置与 IdentityAccessOperationContracts 仍登记两个旧执行点，实际生产调用未找到。其余 operation 配置历史快照应保留为历史，不直接改历史迁移回执。

## 语义与替代边界

`AccountPasswordMigration.java:40` 把两项旧动作列入账号密码条件转换，证明其属于历史租户凭据授权配置，而非当前执行调用。

当前 `NativeIdentityController.java:49–59` 的凭据入口分为本人凭据读取/改密与平台全局账号重置。`JdbcNativeIdentityPasswords.java:30–60` 实际调用 `identity.self.password.read/change`、`identity.platform.self.password.read/change`、`identity.global.password.read/reset`。这是边界拆分，不是两个旧租户动作到平台重置权的一对一授权替换：租户成员治理不能据旧租户权限获得全局密码重置权。

## 最小正式退役方案

1. 正式前向迁移在同一事务重新检查以上零引用条件、真实源标识及 operation 配置版本摘要；任何新引用都阻断，不能自动迁移为平台重置权限。
2. 对 12 条未绑定的旧 permission 定义归档停用并保存前后清单回执；不激活/补授任何替代权。
3. 从当前 operation_definition/operation_execution_binding 移除两个无调用执行点，推进配置 revision/digest 并保存正式迁移回执；同步删除业务执行契约中的两个声明，启动时通过 registry 完整性校验。
4. 历史迁移输入、发布历史、不可变回执保留。重新读取当前接口映射与角色绑定，验证现有本人凭据和平台重置入口不变、旧动作不可选择/执行。

当前只完成退役前置调查，尚未实施退役。跨数据库客户部署必须重新执行零引用预检，不能外推本机结论。
