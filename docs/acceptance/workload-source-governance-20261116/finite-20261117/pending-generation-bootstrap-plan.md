# 原用户生成权前置方案（待补充许可，不可执行）

状态：用户尚未答复补充原用户 generate 及调整计时起点。原 Console 默认许可不变，不启用新能力。已创建空角色4254/4255；首个prepare事务回滚，不据此制造第二个已提交任务。

若且仅若补充许可明确通过，新增独立确认文件及显式脚本模式，不修改既有默认 `start(prepared)` 的授权范围：

1. 只读采纳4254/4255，校验角色code/name属于本轮、PLATFORM、非内置、未绑定、空权限、空导航；不得再次创建角色或覆盖journal。
2. 验证新增许可限定1481、4254、`platform:demo:usage:generate`、产品码`RV20261031DEMOAUTH`、`resource.selectedCount <= 2`、本轮仅一个成功准备命令。已有create使用原来源，不能复制create或扩大字段。选定命令UUID并持久记录一次性命令守卫。
3. 从首次保存该generate授权前确定总截止T+30分钟，所有后续角色分配和服务来源统一同一截止，不能在prepare后重置计时。将generate保存到4254，正式独立审批分配给1481。新增“开始计时但job尚未固定”状态只允许这一generate授权及其精确分配，禁止workload提案。
4. 同一用户会话通过正式prepare生成唯一job。public Prepared仅提供previewId/commandId/hash/sourceHash/releaseEpoch/expiresAt；通过只读数据库绑定这些ID，读取内部jobId/firstRowId/lastRowId/inputHash。不得改表或宣称public DTO有这些字段。
5. 固定job和最多两行后，追加原已批准的workload治理条件和same-source ceilings到4254；给4255保存read+approve并按同一截止独立审批分配。不得更新4254原generate条件、原分配期限或角色状态。
6. 原始prepare最长300秒，还受原认证/来源期限限制。全部payload先准备好，然后流水执行；若超时，停止并清理，不自动重新prepare、不延长协议、不新建job。仅经明确新确认才能改变一次性命令计划。
7. 保存新服务来源→独立批准→等待startsAt→复核prepare与原generate/create来源→手动commit。
8. 清理包含新服务source、两新role所有展示及治理授权、4254新增generate与精确分配。过期后仅精确清理，禁止续期。

## prepare.sourceHash证据

- `NativeDemoUsageAuthority.captureSourceHash`按本次Context中的generate/create动作分别读取并序列化当前证明；包含当前原始认证，不把所有账号权限合并进hash。
- `JdbcAuthorizationSourceProofReader`的每动作证明包括关联的ASSIGNMENT、ROLE路径、ROLE_PERMISSION、PERMISSION、CONDITION版本。
- `386-pbac-durable-delegation-source-proof.yaml`：role_permission新增仅创建该关系自己的ROLE_PERMISSION版本；ROLE版本只因角色身份/作用域/启用状态变化推进。
- `JdbcGrantConditionCommands`和`JdbcRolePermissionChanges`新增权限关系不UPDATE role。仅新增无关workload治理permission及导航，不改变generate/create谱系。
- `JdbcNativeDemoPreparedCommands.load`最终仍比较完整sourceHash和releaseEpoch。因此不得改generate条件/授权回执、角色enabled、原分配/到期时间、原认证、当前策略版本，或给用户新增另一generate/create来源。

静态链路支持“后加独立治理权限不应改变prepare来源hash”，仍必须在真实commit前只读对比原generate/create证明及prepare行；不能关闭该比较或伪造原证明。
