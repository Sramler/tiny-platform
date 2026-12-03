# 角色分配与来源生效状态断点（只读审查）

## 四条正式写链

|范围/入口|控制器/执行器|最终写入|
|---|---|---|
|TENANT：PATCH `/sys/users/{id}/role-assignments`|UserRoleAssignmentController → JdbcUserRoleAssignments.change|直接插入/删除role_assignment|
|TENANT：PATCH `/sys/roles/{id}/members`|RoleMemberController → JdbcRoleMemberChanges.change|直接插入/删除role_assignment|
|PLATFORM直接：PATCH `/platform/users/{id}/roles`，POST `.../roles/precheck`|PlatformUserManagementServiceImpl → JdbcPlatformRoleChanges.execute|RoleAssignmentSyncService.applyUserPlatformRoleChanges，仅NONE模式|
|PLATFORM审批：POST `/platform/role-assignment-requests[/precheck]`、POST `/{id}/approve`|PlatformRoleAssignmentRequestServiceImpl + JdbcPlatformRoleApprovalExecutor|RoleAssignmentSyncService.applyUserPlatformRoleChange，独立审批|

这些链均保留当前操作者授权、精确作用域、目标身份/角色状态、角色约束及独立审批要求。操作者来源读取已用activation证明，**不等于**检查拟分配角色中每一个role_permission的activation状态。上述目标角色校验没有使用pbac_source_authorization完整性清单。

## 实际断点

runtime NativeGrantConditions只返回具有当前有效证明的来源，无证明来源被排除。角色分配写入则只证明“用户与角色关系已建立”，不会把未激活的role_permission补成有效来源。这是权限安全的正确默认，但返回结果没有表达差异：

- UserRoleAssignments.change返回void，Controller返回204。
- UserRoleAssignments.Candidate仅roleId、roleName；Assignment仅关系/角色/状态/期限。
- role.vue保存后只提示“成员变更成功”；user.vue只提示“角色分配已更新”。
- 平台审批APPLIED表示关系应用，不证明角色的每项能力有效。

因此用户会把关系保存成功误读成全部能力可用。role1397当前41条未激活来源，即使日后合法建立分配，也不会自动获得这些能力；此时不应自动激活，更不应再补普遍ALLOW。

## 最小修复方案

1. 共享一个只读的目标角色来源状态查询，按有效继承闭包返回每个动作的来源状态：有当前证明、无证明、证明已失配；并返回role/source版本摘要。不能仅检查activation表行存在，要复用世代、修订、摘要、scope/action与不可变回执检查。
2. 候选/预检界面展示“角色关系将生效；其中N项来源未激活”，可展开原因。全部未激活与部分未激活明确区分。对象条件和当前对象事实仍可能拒绝，所以“有有效来源”不能命名成“所有业务操作可用”。
3. 保存/审批在同事务重新读取状态并返回实际分配回执及来源摘要；若用户确认的摘要已变更，拒绝并保留草稿要求重新预检。撤销关系无需要求角色所有来源有效，否则会阻碍撤权。
4. 若产品要求禁止分配含未激活能力的角色，应作为明确的分配规则设计；不能私自把“告知状态”升级成全面禁止。默认不在分配链激活来源。
5. 新增/修改角色能力仍走正式来源授权命令；历史65项只报告，不隐式处理。平台独立审批、RBAC约束、凭据和对象条件不变。

## 验收标准

- 覆盖四条链和继承角色，预检与保存状态一致；前端区分关系成功和来源未生效。
- 合法分配后有效来源可参与最终PDP，未激活来源仍拒绝，显式DENY仍优先。
- 预检后source revision/generation变化导致冲突，零关系写入、草稿保留。
- 任意未激活/损坏来源不影响合法撤权。
- 不创建/激活额外来源，不增加权限；不修改管理员与审批人账号。

本记录仅代码调用链审查，未执行分配写接口，未改应用代码。
