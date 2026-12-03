# 角色分配生效检查验收（2026-10-28）

## 生效链与边界

正式角色权限授予命令建立带条件/世代/回执的生效来源；用户分配命令建立用户到角色的关系。运行时读取当前有效分配及继承闭包，消费已核验来源证明，继续执行对象条件、当前DENY、平台约束及凭据/作用域检查。新增分配不修改历史允许主体，不自动生成来源证明。

本轮65条历史未激活来源保持原状。角色存在、资源有引用、分配成功均不代表所有业务能力已获得执行许可。

## 实现

- 共享RoleAssignmentEffects/JdbcRoleAssignmentEffects读取当前接收者资格、目标角色继承闭包及来源条件/世代/证明/不可变回执。只锁相关闭包，检查环、深度和批量预算；摘要采用确定的类型/长度编码，并绑定目标、作用域、角色、当前策略版本和全部相关来源证据。
- 区分AVAILABLE、CONDITIONAL、UNACTIVATED、SUBJECT_EXCLUDED、DENIED、UNREGISTERED、INVALID_SOURCE。合法对象事实尚未知为CONDITIONAL；未知字段或类型错误不伪装成普通条件生效。AVAILABLE也不替代真实请求的最终裁决。
- 每个新增角色/接收者完全不可用时拒绝；部分受限时409返回roleAssignmentReview，核对后手动再次提交确认摘要。摘要变化重新确认，多角色支持有界摘要集合。撤销不受新增效果预检阻碍。
- 用户分配角色、角色添加成员、平台直分配、平台角色申请预检/提交/审批均接入。同一批新增在首次INSERT前完整检查；审批执行重新计算。候选查询须处理“部分可用需确认”，不得让单项review令整个目录返回409。
- 前端四链保留选择与草稿；确认仅保存摘要，不调用写接口；目标/选择/作用域变化清理摘要。成功文案说明保存的是角色关系，业务仍执行来源与对象策略。

## 当前证据

最终测试命令、实际页面预检、服务启动与终态核验由本轮完成后追加。只读库基线：head14、role_permission933、source_authorization868、未激活65、role_assignment43、platform_role_assignment_request10、user16。

实际页面初次发现GET /platform/roles/options返回409，trace 5c0e1bb990006c2e9f48585cd077db56；原因是PlatformRoleApplicationCandidates调用写入预检，未区分需要范围确认的候选。未点击提交申请、未新增关系。此失败作为组合接线问题保留，不计为验收通过。

## 最终验证结果

后端顺序反应堆定向测试66项通过（0失败/错误/跳过），覆盖核心分类12、JDBC10、租户写阶段5、平台写阶段2、Web异常/透传2、审批服务14、候选目录5、平台用户Controller9、原同步服务6、真实库只读1。命令：

```sh
mvn -q -pl tiny-platform-boot -am -Dtest=RoleAssignmentEffectsTest,JdbcRoleAssignmentEffectsTest,TenantRoleAssignmentEffectsTest,PlatformRoleAssignmentEffectsTest,RoleAssignmentEffectsExceptionHandlerTest,PlatformRoleAssignmentRequestServiceImplTest,PlatformRoleApplicationCandidatesTest,PlatformUserManagementControllerTest,RoleAssignmentSyncServiceTest,RoleAssignmentEffectsReadOnlyMySqlIT -Dsurefire.failIfNoSpecifiedTests=false test
```

前端6文件95项通过，vue-tsc --build通过。定向文件：role.test.ts、user.test.ts、PlatformUsers.test.ts、PlatformRoleApprovals.test.ts、useRoleAssignmentReview.test.ts、platform-role-approval.test.ts。日志/tmp/role-review-ui-tests.log、/tmp/role-review-ui-types.log；后端/tmp/role-assignment-effects-final-tests.log。规则build/validate均通过。

真实库只读测试没有创建账号/成员/角色关系：验证tenant7不具成员资格的接收人拒绝、role1040的8条工作流来源仍未激活、旧有限主体限制对新接收人仍拒绝、同状态摘要稳定、不同接收人旧摘要不能使用。测试只加载共享声明目录，8项动态调度操作在此测试目录显示UNREGISTERED；实际应用注入完整注册目录，不能把测试目录缺项宣称运行模块缺失。真实HTTP页面另验如下。

IDEA原dev DEBUG已由工具重启。最终进程44769，20:57:47启动成功，端口9000；真实SpringLiquibase报告无新changeset。本轮无DDL或授权迁移。

实际Chrome以platform_admin打开平台角色赋权审批，选既有用户1495和角色1040，仅操作申请草稿和预检：

1. 修复后可申请角色目录正常读取，展示3个候选，包含部分受限的ROLE_SUPER_ADMIN。
2. 选择后自动只读预检POST /platform/role-assignment-requests/precheck返回409，界面保留目标与角色，显示各来源状态。第一次trace 11ee99a7a84de39bf81a62ecaf2d2523；连续复验trace 199eb83cede83044c14feab6ac3aaadb，时间21:15:48。
3. 点击“确认范围”只记录本地摘要，提示手动再次提交；没有创建申请。连续复验确认后原选择仍在、提交按钮仍禁用。
4. 手动点击“重新核验申请”返回204，trace 76a3ee75f26bb104c1495d3cb83a7c79，21:15:59。提交按钮此时可用，未点击；随后取消并清理未提交草稿。

截图：partial-effects-review.png、manual-precheck-passed.png（本目录）。本次没有提交角色申请或批准实际分配，不以预检204冒充新增关系成功验收。真实关系写入的拒绝/回滚与确认后写阶段由定向测试覆盖；没有为验收制造账号或授权。

终态只读核验：role_assignment43、platform_role_assignment_request10、pbac_source_authorization868、role_permission933、user16、head14，与基线一致；65条历史来源保持未激活。必要的登录、授权决策和HTTP审计保留。

回归中修复了三个接线/测试问题：批量申请提交原先遗漏确认摘要，现逐项透传；预检业务验证须先于效果报告，避免已持有角色被误作候选；候选目录不应把可确认的单项409升级成整页失败。测试替身现通过真实ResultSetExtractor执行证明核验，避免返回值未被消费的假阳性。未放宽最终PDP或历史主体限制。
