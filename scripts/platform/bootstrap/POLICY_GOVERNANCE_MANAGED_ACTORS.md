# 已批准治理主体交接与一次性删除策略发布

本独立工具仅处理明确批准的新主体：`platform_admin` (1481) 提案，`platform_governance_reviewer` (3289) 独立审批。固定工作负载 KEY 为 `PLATFORM_USER_DELETE_9_10_MANAGED_ACTORS`，不修改或复活旧恢复工具、旧来源和旧回执。

## 两阶段边界

1. **专用离线交接 8→9**：只改 `governance-proposer-propose`、`governance-proposer-read`、`governance-reviewer-approve`、`governance-reviewer-read` 四个固定 ID 的精确 SUBJECT 条件。原 PROPOSER 1301 变为 1481，原 REVIEWER 1481 变为 3289；作用域、动作、资源、effect、obligations 以及其余全部业务策略、全部 constraints 必须原样保留。
2. **正常独立发布 9→10**：只在第9版后追加 `platform-user-eligibility-delete`，动作为 `platform:user:delete`，资源 `platform-user`，条件精确为通用 `ENVIRONMENT.totpRecency=RECENT`，不含用户 ID；该策略不产生任何授权来源，实际授予仍只取已批准角色及其显式条件。运行时 `unchangedControl` 保持不变，双方必须真实登录及完成各自近期 TOTP。

工具先要求前一次 `PLATFORM_USER_DELETE_8_9` 回执存在，其两个角色已停用、对应分配为 REVOKED、428 永久撤销墓碑齐全。该旧回执仅证明前流程关闭，**不用于推导新主体授权**。

## CLI

```text
PolicyGovernanceManagedActors prepare PLAN 1481 3289 HANDOFF_POLICY_JSON CANDIDATE_POLICY_JSON START_ISO END_ISO OPERATOR TICKET PREVIOUS_RECOVERY_COMMAND_UUID
PolicyGovernanceManagedActors verify-rollback PLAN
PolicyGovernanceManagedActors apply PLAN
PolicyGovernanceManagedActors revoke PLAN
```

- 使用实际 IDEA dev `tiny_web`；455 迁移必须已由 SpringLiquibase 加载。
- 停止所有后端和写入方并排空连接，工具使用同连接 RR 事务，提交前再次检查 PROCESSLIST。
- `DB_PASSWORD` 通过环境传入，`DB_USER` 可显式指定；不接受任意 JDBC URL。
- 两个策略文件必须绝对路径、普通文件、非软链接且不超过 1 MiB。Plan 由 prepare 创建为普通 0600 文件，绑定服务器 UUID、当前8版摘要、交接9版官方 Codec 摘要、候选10版摘要、已关闭旧回执摘要、明确两主体原始身份/统一 GLOBAL 材料摘要、显式开始/结束时间及完整运行时摘要。
- 开始/结束使用 UTC ISO Instant 整秒，必须明确指定且不超过30分钟。业务 DATETIME 使用已绑定 `Asia/Shanghai`；455 回执 expires_at 明确使用 UTC civil time，匹配运行时候选 gate。

apply 在同一事务插入交接 release9、CAS head8→9、新有限角色来源、426形状回执、独立455恢复回执和技术审计。其455回执 base_epoch 为9，candidate_sha256绑定第10版。新来源仅 propose/read 和 approve/read，条件精确绑定主体；复用旧恢复工具的 source provisioning 和逐来源世代校验，不调用旧 main 或其旧主体限制逻辑。回执前后核验新 ROLE/ASSIGNMENT/RP/CONDITION 世代为1、PERMISSION世代未变、角色唯一归属、起止时间和精确动作条件。

verify-rollback 实际执行同样命令后全部回滚，核对策略 release 数量、head、各来源表、审计和两类回执计数恢复。apply 不发布业务删除候选；提交9版后必须由1481正常提案、3289正常审批发布10版，不能通过离线工具代替本人认证。

用后停写排空再 revoke，仅永久撤销新455回执中的两份来源，写428墓碑和审计。重复 revoke 校验原墓碑及已撤销状态，绝不重新赋权。交接9版及之后正常发布的10版、原旧角色/回执、审计均保留。

## 纯测试

编译 `PlatformUserCreateInitialization.java`、冻结的 `PolicyGovernanceRecovery.java`、新 `PolicyGovernanceManagedActors.java` 和 `PolicyGovernanceManagedActorsTest.java` 到独立工具目录，使用核验后的完整应用 classpath。测试覆盖精确主体映射、固定四条控制策略、业务策略与 constraints 保留、通用删除策略条件和拒绝逐用户策略、相同主体/摘要及期限边界；测试不连接数据库。
