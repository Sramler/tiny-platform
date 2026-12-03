# 局部资源读取与平台授权来源锁范围修复

日期：2026-10-31（上海时间）。对应评审第4项，不修改角色授权、账号或策略版本；仅新增一项继承查询索引。

## 原因与修复

1. `PbacCarrierAdministration.detail` 和访问权限详情读取在目标记录锁之前调用 `CarrierRows.lock`，先锁本作用域全部载体，且载体超过10000条时拒绝。因此单条详情会受无关资源数量及事务影响。现移除这两条读取路径的整域锁，继续由 `CarrierRows.row/requirements` 锁定目标及其权限明细，保留租户归属、权限明细归属漂移、明细预算、逐对象最终鉴权和访问权限修订号读取。
2. `JdbcPlatformRoleGrantFence` 原先锁全部平台角色、继承边、角色权限和权限定义。现先发现当前主体的候选角色与祖先，再按角色ID顺序锁主记录，按相关角色锁继承边、权限绑定、条件和激活记录，最后锁实际引用的权限定义。保留非索引字段读取以取得角色主记录锁，避免退回此前的覆盖索引锁升级死锁。
3. 初步发现结果不作为授权证明。继承边加锁后如出现未计划祖先，或主体资格/凭据加锁后发现角色分配指向未计划角色，当前操作拒绝并要求重试。空范围也执行锁定读取。当前授权仍由独立连接重新读取、原始凭据验证、最终对象PDP及提交前来源有效期检查决定。
4. 正式迁移481新增 `idx_role_hierarchy_tenant_child(tenant_id,child_role_id,parent_role_id)`。真实库原来只有父角色方向的索引；仅按子角色加WHERE不足以保证锁范围局部化。运行查询显式选择该索引，角色权限范围查询显式选择现有 `uk_role_permission_tenant`。`mysql-plan-and-receipt.tsv` 显示两者分别按作用域/子角色及作用域/角色执行索引查找，481由原IDEA DEBUG的SpringLiquibase执行成功。
5. 一万条限制保留在当前主体相关分配、候选图边和权限绑定上，不再用于统计全平台无关授权来源；没有通过调高预算解决问题。

## 自动化证据

`test-results.json`：8个测试类，共20项，失败0、错误0、跳过0；Maven reactor BUILD SUCCESS。执行日志 `/tmp/local-lock-scope-final.log`。

- 单条API及按钮/页签详情：只访问目标记录及目标权限明细，最终对象显式拒绝继续生效。
- 平台来源：仅锁当前主体候选继承闭包及引用权限；无角色主体不锁其他人的角色；发现后新增祖先拒绝；相关分配超预算仍拒绝。
- 原有分页筛选、展示投影、事务截止时间和授权到期回归继续通过。
- 真实 `tiny_web` 的3项验证仅使用SELECT加锁并回滚，无DDL/DML：平台/租户角色主记录锁先于后续来源锁；API目标锁阻止另一事务取得同一记录锁，无关API的主键锁可独立取得，目标事务回滚后等待方继续。未把这类锁验证称为真实授权撤销写入验收。

复现命令（使用现有白名单DB环境变量，不输出密码）：

```sh
DB_NAME=tiny_web JAVA_HOME=/Users/bliu/software/java/jdk-21.0.5.jdk/Contents/Home \
PATH=/Users/bliu/software/java/jdk-21.0.5.jdk/Contents/Home/bin:$PATH \
mvn -pl tiny-platform-boot -am \
-Dtest=PlatformSourceLockScopeTest,CarrierDetailLockScopeTest,CarrierDependencyQueryTest,CarrierRowsPresentationTest,CarrierTransactionFreshnessTest,LockedRoleGrantLifetimeTest,RoleGraphLockReadOnlyMySqlIT,CarrierDetailLockReadOnlyMySqlIT \
-Dsurefire.failIfNoSpecifiedTests=false test
```

## 实际运行与页面验收

最终原IDEA dev DEBUG：PID95904，`dev`，数据库 `tiny_web`，服务器UUID `dc67ad14-9914-11f0-8286-9863279b9310`，策略版本14。见 `actual-startup.json`。481由真实SpringLiquibase在00:32:18执行，回执 `EXECUTED`；未使用另建数据库或替代服务。

管理员按现有认证流程登录，通过实际“查看”按钮分别打开API及按钮资源详情：

- API11：`GET /sys/api-endpoints/11` 和 `/sys/api-endpoints/11/requirements` 均200，访问权限表格可见，修订号0、1条条件。见 `api-http-read.txt`、`api-detail.png`。
- 按钮330：`GET /sys/ui-actions/330` 返回200，实际查看表单可见。见 `ui-action-http-read.txt`、`ui-action-detail.png`。
- 按钮330的访问权限详情返回403，原因 `Current carrier source required`。当前主体相关权限有 `access:ui-action:view` 和 `access:ui-action:requirements:change`，没有 `access:ui-action:requirements:view`；见 `ui-action-requirements-denial.txt`，traceId `206d1c55dd096c7d943a8bedb6ffda00`。这是未补权情况下保留的来源门禁，**不能记为该接口允许读取已通过**；本轮不增加读取来源或放宽判断。

授权及账号数据基线/回读一致：角色分配43、权限绑定934、生效来源869、账号17，策略版本14。见 `database-baseline.tsv`、`mysql-plan-and-receipt.tsv`。没有绑定TOTP、修改认证因子或实际资源数据，截图已经目视核对。

`source-digests.json`绑定最终源文件和正式迁移；最终20项回归在481迁移后再次通过。

## 保留边界

本轮处理单条详情/访问权限读取及平台来源围栏。资源分页列表仍使用整域一致性锁，创建/编辑仍保留唯一性、层级和关联检查所需的集合锁，二次验证配置修改仍检查同动作的API别名集合。未把这些路径声明为已完成局部锁改造，也未直接删除集合检查或调整预算。后续如收敛这些写路径，应分别证明重名、路径模板冲突、关联插入及共享业务动作别名的并发安全。

测试未新增业务数据，不存在测试数据补偿；没有激活历史来源或修改正式授权。真实授权变更并发写入、完整页面最终验收不能由SELECT锁测试替代。

## 回退约束

该实现显式依赖481索引。回退时须先停止原后端并回退相关代码，再通过正式迁移回退索引；不能在新代码仍运行时单独删除索引。未实际执行回退。
