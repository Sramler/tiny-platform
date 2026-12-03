# 单次平台用户删除策略治理恢复

本工具仅用于已明确批准的 `PLATFORM_USER_DELETE_8_9` 工作负载。它不延长或修改旧角色分配，不发布策略，不签发密码、TOTP 或会话证明。旧 426 初始化与 428 续期工具保持原语义。

## 前置条件

- 原 IDEA dev 数据库 `tiny_web`，455 SpringLiquibase 已执行；停止所有后端和其他数据库写入方，连接排空。工具逐次检查 PROCESSLIST，同一 RR 事务提交前再次检查。
- 两个明确主体对应原 426 回执中的 PROPOSER / REVIEWER，且为不同有效平台账号。账号统一使用 `LOCAL/PASSWORD/GLOBAL` 与已激活 `LOCAL/TOTP/GLOBAL` 材料；本工具只锁定并摘要记录材料，不验证或制造近期 TOTP。
- 当前策略 epoch 必须为 8；候选经官方 Codec 规范化为 epoch 9，不能改变策略治理动作自身的策略或约束。
- Plan 明确绑定存量业务存储时区 `Asia/Shanghai`。平台分配 start_time/end_time 及凭据 expires_at 按该区的 LocalDateTime 比较；专用 recovery receipt.expires_at 刻意存 UTC LocalDateTime，与运行时恢复 gate 的 UTC 解析一致。两个时间模型不可混用。
- 显式人工指定开始和结束时间（UTC ISO Instant、整秒、不超过 30 分钟），没有自动默认期限。
- 原始 Java 可执行文件、完整 classpath 文件集、初始化 helper 源码及本工具源码进入 `runtimeDigest`。源码、运行时或数据库身份变化即拒绝应用。

## 编译和纯测试

使用已核对的应用 runtime classpath，将以下三个文件编译到独立工具目录：

- `PlatformUserCreateInitialization.java`（复用的 SQL、真实目标、排空与 runtime 摘要 helper）
- `PolicyGovernanceRecovery.java`
- `PolicyGovernanceRecoveryTest.java`

运行 `PolicyGovernanceRecoveryTest`。该测试不访问数据库、不读取认证材料。

## 操作

CLI 参数中的 PLAN 必须是新的绝对文件路径；prepare 创建 0600 文件。后续操作只接受普通、非软链接、大小有界的 0600 文件。

```text
PolicyGovernanceRecovery prepare PLAN PROPOSER_ID REVIEWER_ID 8 CANDIDATE_JSON START_ISO END_ISO OPERATOR TICKET ORIGINAL_426_COMMAND_UUID
PolicyGovernanceRecovery verify-rollback PLAN
PolicyGovernanceRecovery apply PLAN
PolicyGovernanceRecovery revoke PLAN
```

`DB_PASSWORD` 必须通过环境提供，`DB_USER` 可显式指定；固定连接本机 `127.0.0.1:3306/tiny_web`，不接受任意 JDBC URL。

prepare 只读并回滚。verify-rollback 实际执行新角色、关系、条件、分配、审计及回执写入后全量回滚，并校验相关表计数恢复。apply 使用相同审核 Plan 原子建立两个新有限角色，分别只有 propose/read、approve/read，条件精确绑定原主体；权限定义必须已经存在。不可变回执写入前后均从数据库回读新角色、唯一分配、精确两项动作、显式主体条件、起止期限及来源世代：ROLE / ASSIGNMENT / ROLE_PERMISSION / CONDITION 必须为 1，PERMISSION 必须等于审核时捕获值；任何缺失或漂移使整个事务回滚。新角色被 426 形状不可变回执识别，普通角色编辑、分配、条件写入均受 `ManagedGovernanceRoles` 阻断。

新专用 recovery receipt 将这两个来源额外绑定到 base epoch 8、精确候选摘要和有限期限，运行时 `PolicyRecoveryPublicationFence` 在提案和审批时核验。申请人与审批人仍必须各自完成真实登录及近期 TOTP；独立审批、原始凭据、源世代、来源撤销及最终 PBAC 保持执行。

发布完成或窗口不再使用后，先停写排空，再执行 revoke。revoke 即使期限已过仍可运行：仅撤销本 Plan 创建的两份分配并停用两角色，写入 428 表永久 REVOKE 墓碑和审计。它不修改恢复回执，也不触及旧来源。重复 revoke 验证相同永久墓碑及当前停用状态，不重做写入。其 `result_document` 明确是恢复工具撤销格式，不伪装为 Python 428 的 before/after 快照。撤销前也可以用原 428 工具对新 426 来源执行独立审核的 REVOKE；不能混用两个工具的操作 UUID 或回执重放。

成功后保留新旧审计和不可变回执。不能删除角色身份/墓碑来重新打开入口。真实提交前必须先由操作者核对 Plan 摘要及目标、候选、两主体和时段；本说明不是对任何未来恢复的授权。
