# 角色授权包六项收敛验收

任务始于2026-10-31，收尾跨至2026-11-01。使用原IDEA dev DEBUG、前端5173及实际tiny_web。

## 六项实现

1. 删除空WorkflowAccessOperationsConfiguration。
2. 删除无生产调用的NavigationGrantAuthenticationCondition及仅测试该死代码的单测。
3. 删除审批执行器、决策审计及变更审计9处重复重建的执行点集合，直接使用当前配置注册表。修复资源类型role-assignment-request误混入执行点导致完整组拒绝的问题；审批协议仍独立限制可执行入口。
4. TenantRoleAssignments统一逐对象授权、来源/期限校验、约束围栏、分配效果确认、插入、带角色/用户双目标约束的撤销及审计快照查询；保留角色视角与用户视角的命令PEP、目标资格、审批新增规则及原事务。纯撤销不触发新增审批，新增前整批确认，混合失败不部分生效。不激活旧来源。并修复角色视角INSERT多一个绑定参数的遗留。
5. TenantRoleAssignmentQueries统一列映射、关系SQL、来源转换、近期事实/期限处理和审计；两个原查询类仅负责入口模型映射。两种视角分别锁定目标、保留独立执行点及查询条件；候选人与现有关系各保留原资格限制和对象策略。
6. 6个装配类（含空类）收敛为RoleAuthorizationConfiguration；11个原Bean及命名保持，时钟/时区/期限配置及普通决策审计适配统一。审批特有证据审计与变更审计保持独立。

ManagedGovernanceRoles来源保护、对象PEP、显式拒绝、授予范围、撤权及事务提交检查保留。RoleInitialNavigation硬编码属于此前另提的配置问题，不在本轮六项范围，未擅自改变默认导航。

## 验证

78项定向回归通过（tests.json、tests.log），包含审批执行/审计目录回归、两方向查询条件、审批型纯撤销、无权拒绝、混合变更、效果摘要确认、插入绑定参数及并发撤销行消失。Maven源码和测试编译通过。POM限定清理已退休配置/辅助类的增量class，结构测试确认旧类无法加载。

## 真实运行结果

原IDEA dev DEBUG PID32034启动成功，真实SpringLiquibase确认数据库已是最新；未新增结构/授权迁移。角色管理和平台角色赋权审批页面实际打开并截图。角色列表200（直接查询20条），审批队列200（12条），审批详情12返回200；该详情此前的错误执行点展开已移除。当前主体1481，发布版本17、待发布提案0。

运行证据见runtime-startup.txt、runtime-acceptance.json与两张PNG。before/after-fingerprints八项完全相同，账号、权限、来源及配置不变，没有创建测试资源或账号。纯撤销/混合失败/拒绝写入以定向测试证明；本轮没有新增实际授权或在真实账号上执行关系写入，不能把只读页面验收当成真实写入验收。

原包26个类收敛到22个，删除清单见retired-classes.json，新增的是实际复用的关系查询/写入实现及单一装配类，没有逐类改名。

最终package通过；项目JAR及可执行制品内嵌tiny模块中，7个退休配置/辅助类残留0，见artifact-retirement.json。
