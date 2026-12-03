# 审批型租户角色撤销与创建用户403修复（2026-10-30）

2026-10-30原验收：功能修复及三项真实验证通过，当时账号清理未闭环，3296因现有权限及历史TOTP条件保留。**2026-10-31后续收尾已完成：3296通过正式接口停用并软删除，revision3，测试角色/分配/来源无残留。** 详见 [历史认证收敛与清理回执](../legacy-totp-resource-security-20261031/README.md)。下文保留原验收时点事实，不将历史未完成状态作为当前结论。

## 原因与修复

1. **配额语义漂移**：020迁移创建默认租户时没有用户配额字段，021迁移新增可空的`max_users`，schema/seed也允许NULL。规则94第60行原本就明确`maxUsers=null`为无限制，用户本轮再次确认该语义。原生创建、成员恢复和配额服务却把NULL判为无效。上一轮“NULL是未配置、不能视为无限”的判断不准确，本记录予以纠正。
   - `TenantUserQuota`统一人数容量判断：NULL不限人数，有限值使用防溢出的`当前+增量`判断，负数/非法用量仍拒绝。存储配额和其他领域配额不随之放宽。
   - 创建和恢复仍在原事务中锁定租户、成员及授权来源，保留扫描预算、原始凭据、对象鉴权、角色约束与提交前检查。
   - 原生创建把人数配额错误混用`AccessDeniedException`，造成误导性403；有限配额不足或非法现在使用既有`RESOURCE_STATE_INVALID`业务错误契约（409），有限边界由自动化测试验证。
   - 租户编辑提示“留空表示不限人数”，列表及详情将NULL显示为“不限人数”。未修改配额值、schema、seed或权限。
2. **审批门禁混用**：`JdbcUserRoleAssignments`和`JdbcRoleMemberChanges`将新增分配审批套到纯撤销。现仅新增项检查审批模式；撤销继续独立命令/逐关系REVOKE鉴权。混合变更包含需审批新增时整体拒绝，不先撤销旧关系。
3. **真实页面传输缺陷**：角色关系读取返回字符串BIGINT，前端原样提交给严格整数命令，实际得到400。用户侧与角色侧API现显式转换安全整数，越界、不规范ID拒绝，不通过放宽后端解析解决。
4. **角色穿梭框递归更新**：`RoleTransfer`克隆数组的双向watch不断向父组件回传，实际出现`Maximum recursive updates exceeded`。现由父组件单一持有草稿，使用受控computed模型；选择不自动提交，仍需手动确定。新增带真实父组件v-model反馈的回归。

## 实际环境与夹具

原IDEA dev DEBUG重启后PID47052；项目正常Vite localhost:5173；真实tiny_web/3306，服务器UUID `dc67ad14-9914-11f0-8286-9863279b9310`。

操作人使用已有专用E2E身份`e2e_bind_user`（1302）及default租户（1）。清理全局账号时使用已有管理员1481的原正式授权，未修改管理员账号或添加授权。测试账号3296 / `rbac3_dryrun_user_rv`，用户编码`RV20261030ABCFED`，成员资格3715。测试角色4184/4185仅配置权限21514（`system:self:profile:read`），条件限定SUBJECT.id=3296；该动作属于账号已有本人读取基线，未增加角色管理、撤销或他人业务访问能力。准备和清理走正式业务接口，没有直接SQL写入。

`max_users`全过程保持NULL，profile_revision仍0；策略发布版本全过程14。未复活历史来源，未发布新策略。

## 真实结果

### 创建用户403

修复前同一正式表单POST `/sys/user-provisions`返回403，traceId `c285630fb538dc32ce5d2ee7cef23f46`。修复后同一操作者和租户、NULL配额原值不变，表单提交返回201，traceId `426a1b84f46f058607049a084f58bc62`，正式列表回读3296及ACTIVE成员资格。该对照确认NULL配额判断是本次创建拒绝的实际阻断，不是靠补角色权限解决。

### 1. 无撤销权限拒绝：通过

独立Chromium使用本轮测试用户真实密码登录。GET `/sys/users/current`为200，主体3296、TENANT，无撤销权限。PATCH `/sys/users/3296/role-assignments`提交`addRoleIds=[] / removeAssignmentIds=[4250]`，得到403：`Current user role source required`，traceId `f6b498a94bfcdcaf3af39b37cd4d1414`。后续有权主体回读原关系仍在。

这是实际浏览器会话的写接口拒绝；没有通过伪造凭据、放开按钮或临时补命令写权来深入另一层对象拒绝。角色关系已知的独立对象拒绝分支另由命令单测覆盖。

### 2. 混合变更不部分生效：通过

在实际用户页面打开角色分配，移出旧角色4184、移入新角色4185。在草稿已经形成后，通过正式角色属性接口将4185改为ONE_STEP，随后在原弹窗手动点击确定，验证提交时重新检查审批属性。

真实请求：`{"addRoleIds":[4185],"removeAssignmentIds":[4251]}`，返回403：`Role requires its exact tenant approval workflow`，traceId `98ca6d5998690a5559308ae028370c37`。正式回读仍为原关系4251→4184，4185未分配。精确载荷保存在`mixed-request-body.json`。

早期400属于字符串ID缺陷，修复后才重验通过。早期一次204的精确载荷仅为纯撤销4250，不能算混合测试通过；已据请求载荷区分，没有把它描述为混合部分生效。

### 3. 审批型角色纯撤销：通过

正式将4184设为ONE_STEP后，在实际页面将该角色移出并手动确定。真实请求`{"addRoleIds":[],"removeAssignmentIds":[4251]}`，返回204，traceId `b32aeb238fbc68fdf1f2db73cb931960`。GET关系接口200，结果`[]`。载荷见`pure-revoke-request-body.json`。

## 清理结果与剩余项

- 正式撤销4184/4185的21514来源分别200，正式删除两个测试角色分别204。最终角色、关系、权限绑定、条件及生效来源均0；必要不可变授权回执和操作审计保留。
- POST `/sys/tenant-memberships/3715/remove`为200，成员资格LEFT、revision1，有效成员数恢复4。测试用户没有PLATFORM资料或其他有效资格。
- 原测试会话GET current返回401 / `token_revoked`。同一测试密码再次登录default被拒，回到`/login?redirect=%2F&error=true`。没有将登录失败解释为密码被修改。
- **账号3296的全局身份/凭据/资料记录未删除**：管理员当前权限中没有`platform:identity:delete`，正式删除返回403；管理员虽有`platform:identity:update`动作，针对3296的停用仍返回403 / `NO_COMPLETE_AUTHORIZATION`。因此最终`enabled=1 / deleted_at=NULL`，不能写成已停用。未补权、放宽对象策略或直接改库清理。下一步须由现有合法账号删除流程处理该精确残留；本轮不自行扩大范围。
- 本轮浏览器已关闭，随机测试口令文件已删除；必要审计保留。没有改管理员/审批人账号、租户配额或发布策略。

只读核验：`final-cleanup-state.tsv`、`source-cleanup.tsv`；结构化汇总：`real-page-results.json`。首次尝试的角色4183已在上一轮正式删除，历史证据保留在`real-page-cleanup.tsv`。

## 自动化与范围

Java21顺序Maven reactor：

```sh
mvn -pl tiny-platform-boot -am \
  -Dtest=TenantUserQuotaTest,TenantQuotaServiceTest,NativeTenantProvisionQuotaTest,TenantRoleRevocationApprovalTest,TenantRoleAssignmentEffectsTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

5类22项测试通过，79模块BUILD SUCCESS，日志`/tmp/tenant-quota-revocation-regression.log`。租户配额NULL/负值/0/上限/溢出、两个命令的撤销/审批路径及新增生效预检均覆盖。真实MySQL破坏性IT仅同步语义并编译，未指向tiny_web运行。

前端7个文件50项测试通过，日志`/tmp/tenant-role-final-ui-tests.log`；最终`npm --prefix tiny-platform-ui run type-check`通过，日志`/tmp/tenant-role-final-typecheck.log`。定向diff检查通过。真实页面期间观察到间歇性503/事务超时，未把这些失败当业务拒绝；关键路径重新进入页面完成，未宣称全平台性能问题已修复。末尾恢复4人列表的截图等待也超时，未产生该截图；4人基线以最终只读数据库核验为准。

## 截图

位于`/Users/bliu/code/tiny-platform/output/playwright/tenant-role-revocation-20261030/`：

- `provision-rejected-403.png`：修复前真实403。
- `user-created-after-quota-fix.png`：修复后用户列表。
- `mixed-change-draft-fixed.png`：修复后完整混合草稿。
- `mixed-rejected-403.png`：实际审批拒绝。
- `pure-revoke-draft.png`：纯撤销提交前草稿。
- `pure-revoke-empty-readback.png`：纯撤销后返回列表的画面，**不是空关系弹窗证据**；空集合以实际GET结果为准。
- `left-user-login-rejected.png`：退出成员资格后密码登录被拒。

## 2026-10-31：管理员补权前复核

用户请求补齐管理员相关权限。只读核查确认：角色1040尚无 `platform:identity:delete`（权限21942）绑定；`platform:identity:update`（权限21512）已有绑定52094，原生条件为true，但生效证明 `migration:source-authorization:13:52094` 保留历史ALLOW条件：SUBJECT.id=1481、RESOURCE.scopeType=PLATFORM、ENVIRONMENT.totpRecency=RECENT。因此此前停用403不能简单解释为3296对象范围未覆盖；还须满足这项明确存在的认证条件。普通条件编辑会保留原生效证明，不能靠重复保存或新增旁路来源清除该条件。

当前已向用户澄清补权范围（仅1481管理测试账号3296，或常态普通账号治理）。本次复核尚未写入任何授权，也未取消TOTP条件或修改账号。后续须走正式授权/治理入口，并分别验收新增删除能力和既有更新能力，不直接改库激活来源。

## 2026-10-31后续收尾结果

已按用户明确授权补齐管理员普通账号治理来源，将历史近期TOTP约束前向迁移到资源安全配置的职责边界，未配置不生效。测试账号3296已通过正式停用200及软删除200完成清理；revision3、deleted_at非空、GLOBAL token_version3；测试角色/有效分配/来源为0。管理员及审批人账号未修改。详细证据和边界见 [最新验收记录](../legacy-totp-resource-security-20261031/README.md)。
