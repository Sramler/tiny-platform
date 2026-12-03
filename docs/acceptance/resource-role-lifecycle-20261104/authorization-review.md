# 资源与角色生命周期的授权复核

复核日期为2026-11-04，检查当前工作区源码及本轮定向测试。此文记录代码审查，不替代同目录的真实HTTP、页面和启动回执。业务操作的显式拒绝、原始凭据与来源围栏未被替换。

## 角色组合命令

[RoleNavigationGrants](../../../tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/role/pbac/RoleNavigationGrants.java)将业务条件新增、明确的业务撤销与展示增删置于同一REPEATABLE_READ事务。业务写仍调用GrantConditionCommands.writeBatchInTransaction，随后导航存储执行角色修订、目录修订、完整父链及动作委托校验。后续导航冲突导致整体回滚，新增测试覆盖这一结果。

业务撤销只消费命令中显式选择的removeBusinessPermissionIds，不从剩余导航引用推导其他权限的删除。独立查看未列入撤销列表时保持。复选框取消入口不产生业务撤销，界面另有“撤销业务功能”的明确选择及草稿。撤销草稿受到拒绝、二次验证和上下文失效保护，验证完成不自动提交。

[JdbcGrantConditionCommands](../../../tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/role/pbac/JdbcGrantConditionCommands.java)仍依次执行条件治理PDP、角色变更及逐权限grant/revoke决策；其授予上限、源条件、修订、来源世代及不可变回执校验仍生效。组合接口没有直接写入允许策略的捷径。

## 固定前置条件

固定条件保存在menu_permission_requirement.fixed_grant_condition，未配置时不产生默认ALL。资源修改受原requirements PEP、独立修订、引用保护及MENU_CONFIG更新约束；语法和属性类型依照真实OperationRegistry验证。

角色界面只在单一明确条件组中，从资源配置读取固定文档；只为没有既有条件的新增来源取得当前修订并加入草稿。已有来源保留，备选条件组不自动选择。模板仍必须经过原授予权及数据范围包含检查。

RoleNavigationGrants在任何业务写入前比较组合请求与当前资源固定条件。伪造请求把id=dataset条件改为constant true会拒绝。现有来源没有重新授予时不被模板覆盖。固定文档参与目录摘要，配置变更使旧目录草稿失效。前端一次范围的测试覆盖自动加入固定父页面前置条件后，仅打开编辑范围配置。

## 显式拒绝及原会话

[PolicyDecisionPoint](../../../tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyDecisionPoint.java)保留安全边界、平台约束、EXPLICIT_DENY优先及NO_COMPLETE_AUTHORIZATION。PbacExecutionService只执行ALLOW，并保持义务及资源安全配置检查。

演示数据编辑表单仍经[JdbcNativeDemoUsageRows.readForEdit](../../../tiny-export/tiny-export-spring/src/main/java/com/tiny/platform/infrastructure/export/demo/JdbcNativeDemoUsageRows.java)执行update对象决策，原详情执行read。写入仍检查修改前、拟修改后及实际对象。NativeDemoUsageAuthority每次请求读取当前发布、凭据及授权来源，保留提交围栏；角色界面状态不充当后端允许依据。源码表明原Cookie会话仍需经过当前来源检查，不能据浏览器登录状态复活被撤销权限。此处不将源码检查代替本轮旧会话真实403回执。

## 跨模块引用

MenuUsageReferenceStore只登记同作用域的使用关系，校验目标页、API及受支持的usage契约；该记录不改变menu/ui_action主归属，不写入角色授权。使用关系有独立CAS修订及有效引用删除保护。

平台账号参照端点复用原platformUserManagementService.list的服务端权限和分页过滤，并仅输出userId、username、displayName。它没有由宿主页面入口推导平台用户完整查看、修改或删除权。当前只提供有真实执行承接的REFERENCE_PICKER。跨对象业务保存仍须各自验证实际目标状态和关系，不能从这份引用登记外推通用业务关系授权。

## 迁移及重复执行

488创建使用登记表/修订及API契约、调用依赖和示例使用关系。489增加固定条件字段并仅配置演示页list的id=dataset条件，保留实际组号，提前拒绝多组歧义，并推进requirements_revision及MENU_CONFIG。检查两份SQL，未发现对role_permission、role_assignment、role_navigation_grant、授权来源证明或用户账号表的INSERT/UPDATE/DELETE。

迁移依赖SpringLiquibase的changeset执行账本保持一次执行。裸DDL不是可任意重跑的脚本；部分DDL失败须按项目规则对账，不自动重试。

角色组合命令将新增条件及显式撤销纳入命令指纹；同ID不同内容拒绝。原业务批量回执绑定操作人、作用域、角色、条件和来源世代；已撤销后重新建立的来源不能用旧撤销回执再次消费。导航回执仍检查目录及结果修订。跨模块使用保存采用CAS，旧修订重试返回冲突，避免重复或静默覆盖，未声称它返回幂等成功。

## 本轮定向验证

- 最终后端定向41项通过，覆盖固定条件依赖合并/摘要、资源变更保护、条件DTO、组合撤销事务回滚、伪造宽固定条件拒绝及独立既有来源保留。日志为/private/tmp/fixed-prereq-verified.log。
- 角色及菜单前端定向30项通过，TypeScript检查通过。日志为/private/tmp/fixed-prereq-ui-final.log及/private/tmp/fixed-prereq-typecheck.log。
- 没有在本复核任务中运行真实授权写入或启动另一后端；SpringLiquibase及页面/HTTP证据由主验收流程统一记录。
