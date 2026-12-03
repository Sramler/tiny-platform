# 页签与按钮编辑入口验收（2026-10-28）

## 范围与当前状态

用户确认给角色1040补齐 `access:ui-action:view`（权限20679，当前 PLATFORM 作用域内符合策略的所有页签/按钮定义）和编辑展示入口 `UI_ACTION:9654`。已有编辑权限20691保持不变；不修改账号或其他操作权。

**两项正式授权均已保存，按钮与页签两类资源的编辑读取、原值保存回读及草稿保护已通过。**

## 根因

- 资源列表和编辑抽屉、详情接口、保存接口已有实现。当前1040缺少20679以及9654的显式展示授权，操作列按既有规则隐藏编辑按钮。
- 首次准备新增读取权后，明确选择的恒真条件与 ABSENT 来源返回的占位条件相同，`ResourceTransfer` 将新增绑定误判为无变化，没有发出请求。修复：ABSENT 不预填条件，新增项在明确选择后即使条件等于占位值也必须提交；已有绑定未修改仍不提交。
- 修复表单后，真实 `PUT /sys/roles/1040/permission-grants` 返回500，trace `27cbee6fff78b0d3e6e078cb0bc9a6f7`，MySQL 1317/70100，约5763ms后回滚。`JdbcRolePermissionChanges.bindings` 对清单使用 FOR UPDATE，阻塞独立连接读取本人角色的授予权证明。改用 FOR SHARE 读取清单，目标角色 FOR UPDATE 与实际移除时的排他锁仍保留，业务/授予权 PEP 不变。

## 已通过检查

- `ResourceTransfer.test.ts` 与 `CarrierManagement.test.ts`：46项通过，含新增恒真条件显式选择回归、既有草稿与拒绝保护。
- `npm --prefix tiny-platform-ui run type-check` 通过。
- 后端5项通过：`GrantConditionSourceActivationTest` 3项、`GrantConditionVerificationBindingTest` 1项、`RolePermissionInventoryLockReadOnlyMySqlIT` 1项。
- 真实 tiny_web 双连接锁回归仅 SELECT/锁/回滚：持有目标角色排他锁并通过实际 bindings 方法读取清单后，独立连接可读取1481的 `access:permission:grant` 生效证明。绑定总数前后相同，无测试DML。
- 原IDEA dev DEBUG由44769重启为53116，端口9000已监听；未启动替代服务。

日志：`/tmp/ui-action-edit-ui-regression.log`、`/tmp/ui-action-edit-types.log`、`/tmp/ui-action-edit-backend-tests.log`。

## 正式保存与实际页面验收

浏览器恢复登录后，仅保存已确认两项，未改认证因子或账号信息：

- 读取权：role_permission=52153，permission=20679，条件修订0；生效回执 `grant:dd2d6646-8ae4-3a98-9b31-e2f73c7157ce`，activated_epoch=14。
- 展示入口：role1040 / UI_ACTION9654；导航回执 `520b012f-68e6-49bb-b972-4196c2a011d6`，actor1481，result_revision=21。
- 绑定933→934，生效证明868→869；未激活来源仍65，发布版本仍14。未再发布重复ALLOW策略。
- 列表可见编辑按钮。按钮330（字典类型新增）和页签9435（字典类型）均可打开资源表单，原值保存成功并重新打开回读一致。名称、资源标识、操作标识、路由、父关系、排序、启用状态、requirements_revision=0及dependency_revision=1保持不变；不声称完成了新的业务字段变更测试。
- 按钮330仅本地修改名称为“字典类型新增（未保存草稿）”，关闭出现放弃确认，选择取消后草稿仍保留；恢复原值后退出，没有提交该草稿。
- 访问权限读取/修改不在本次新增范围，不绕过相应独立门禁；本轮没有补齐 requirements:view。

HTTP审计（tiny_web的 http_request_log，只提取路径/状态/trace，不提取请求体）：

- PUT /sys/roles/1040/permission-grants →200，827ms，trace `5419e7232dd4913c7e51736d3790cf65`。
- PUT /sys/roles/1040/navigation-grants →200，792ms，trace `030051d344917814ffcb186001fad852`；GET回读200，trace `d4a0872c242077d78b702fe65128725b`。
- 按钮330：GET200 `21d17553dc36e17c47a8169c222d02df`；PUT204 `7981e575d3c00dc20971de852c20f9ea`；GET200 `6ace702d8d46ec7fbed5b71c32ebc8b1`。
- 页签9435：GET200 `f66cfdbc9d57d0ccc434f50bef6aecdf`；PUT204 `4ba76591c1bc1718002bc45741249fb0`；GET200 `c9127219de674e4c212860f517ed8baf`。

## 额外观察与限制

保存读取权期间并发角色读取出现一次死锁，trace `b773fb15fc697556efa067a68a07f104`，错误SQL为角色清单FOR SHARE。InnoDB报告证明读取事务先持有role_permission共享锁再等待role1040，而写事务持有role1040排他锁并等待绑定插入间隙锁。该并发读取缺陷当时未修复，与bindings排他锁阻塞独立授予权读取是两个问题；后续本次修复见下节。真实写事务返回200并已提交，因此先对账再继续，未重复提交读取权。后续导航保存与两类编辑读取/保存均成功。原始只读诊断留在 `/tmp/ui-action-edit-innodb-status.txt`，后续收敛应统一读取入口锁顺序，不移除最终授权检查。

## 截图

- `authorization-draft.png`：历史提交前草稿，不代表保存成功。
- `navigation-saved.png`：导航保存后勾选回读。
- `edit-buttons-visible.png`：实际资源列表编辑入口。
- `draft-preserved.png`：取消关闭后的本地草稿保留。
- `tab-edit-readback.png`：页签原值保存后的详情回读。

## 并发角色读取死锁修复（2026-10-28 后续）

根因进一步定位到实际索引锁，而非仅Java调用顺序：平台/租户来源fence原来以 `SELECT id FROM role WHERE tenant_id ... FOR SHARE` 锁角色，真实MySQL查询计划为覆盖索引。该查询只锁二级索引，不先锁PRIMARY记录；另一个按主键读取FOR UPDATE的事务仍可取得角色主键排他锁。来源fence随后锁住绑定范围后，角色投影回读PRIMARY就形成反向等待。

平台和租户fence均将角色锚点读取改为 `SELECT id,description ... FOR SHARE`，明确包含非索引字段，强制取得对应主键记录的共享锁；保留原作用域索引范围、平台10001预算、来源范围锁、独立当前证明读取、最终PDP、事务时效和写入排他锁。没有用自动重试掩盖死锁，也没有改隔离级别或授权数据。

真实tiny_web的 `RoleGraphLockReadOnlyMySqlIT` 使用实际fence锁方法，平台角色1040及租户7角色1397分别运行双连接：读取事务先锁角色锚点；写侧仅SELECT PRIMARY FOR UPDATE必须等待；读取继续锁绑定范围并再次读取角色主键，回滚后写侧完成。没有执行INSERT/UPDATE/DELETE或故障注入。修复前两个参数用例均失败（写侧可立即拿到主键）；修复后两个均通过。EXPLAIN确认最终为作用域索引回表查询，不是覆盖查询，也不是强制全表主键扫描。

完整定向回归10项通过：RoleGraphLockReadOnlyMySqlIT(2)、RolePermissionInventoryLockReadOnlyMySqlIT(1)、LockedRoleGrantLifetimeTest(3)、GrantConditionSourceActivationTest(3)、GrantConditionVerificationBindingTest(1)。日志 `/tmp/role-read-deadlock-before.log` 与 `/tmp/role-read-deadlock-after.log`。不代表执行了新的授权变更或HTTP并发写入。

只读对账仍为绑定934、生效证明869、角色分配43、策略版本14；未修改账号或扩大权限。

原IDEA dev DEBUG已重启为57259。真实启动日志23:14:05显示Liquibase无待执行变更，23:14:24端口9000就绪，23:14:25启动完成。正常登录恢复后，真实页面角色列表、1040展示授权回显成功；本轮未点击任何授权保存按钮。

- GET /sys/roles →200，86ms，trace `963a9ec06211b83bc1350af575324144`（23:16:19）。
- GET /sys/roles/1040/navigation-grants →200，155ms，trace `98253cd6ab66208bb2bd88a413ecb43a`（23:16:01）。
- 截图 `role-read-after-deadlock-fix.png`。

结论：上述覆盖索引造成的角色主键锚点锁缺口已修复，平台/租户只读并发回归有修复前失败及修复后通过证据。页面正常读取验收与并发数据库锁回归分别记账，不将其外推为所有授权命令或生产并发场景均已验收。
