# HTTP登记执行点校验修复（2026-10-30）

## 问题与结果

已修复原评审第3项：持久化HTTP登记加载/刷新时只检查路由结构、没有及时核验业务执行点登记的问题。现在生产目录必须接入最终`OperationRegistry`；适用执行点不存在时整份快照拒绝，启动失败或请求不可用，不沿用旧允许缓存。

本轮未处理第4项的整域锁/一万条预算问题；没有修改授权来源、发布策略、账号、资源主键、路由或数据库登记。

## 实现

- `JdbcHttpResourceBindingSource`构造器必须提供`OperationRegistry`，无旧构造器或静态资源兜底。
- `TinyAuthorizationManager.validate(routes, operations)`复用原结构检查，并核验适用执行分支。PLATFORM只检查platform_execution_point，TENANT只检查tenant_execution_point，PLATFORM_OR_TENANT同时检查两边；非适用列保留存储占位语义，不误当作执行入口。
- 三种认证模式SCOPE_ONLY、FINAL_PEP、HTTP_AND_FINAL_PEP统一执行登记检查，不能因HTTP层只检查作用域就忽略执行点存在性。
- 错误包含bindingId、HTTP方法/路径、适用作用域和未知executionPoint，便于直接定位错误行。
- 生产`CarrierHttpOwnershipConfiguration`将现有完整业务注册表注入唯一持久目录，并继续在Bean创建时读取完整快照。因此坏引用在服务开始处理请求之前就会被发现；运行中坏刷新同样拒绝。

这只证明执行点存在于当前部署的注册表并检查正确的适用分支，不推断控制器实现最终调用了哪个对象PEP，也不增加一套认证方式/业务动作静态映射。实际MVC归属、认证/原始凭据、作用域检查与事务内对象权限仍按既有链路执行，登记本身不产生业务允许结论。

## 自动化验收

Java21，顺序执行：

```sh
mvn -pl tiny-platform-boot -am \
  -Dtest=JdbcHttpResourceBindingSourceTest,PersistentHttpAuthorizationTest,TinyAuthorizationManagerTest,CodeOwnedCarrierHttpBindingOwnershipTest,ResourceAttributeCatalogCoverageTest,HttpRouteResolutionTest,CarrierHttpOwnershipConfigurationTest,DefaultSecurityConfigUserEndpointIntegrationTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

8类74项测试通过，失败/错误/跳过均0，79模块BUILD SUCCESS。明细见`test-results.json`，日志`/tmp/http-execution-point-validation-tests-final.log`。

新增覆盖：适用的租户/平台执行点未知、所有认证模式均拒绝、混合好/坏行整体拒绝、非适用分支不误拒绝、生产Bean创建时拒绝坏登记、先有好缓存再遇坏刷新不回退、恢复有效登记后可重新读取。既有17项真实DefaultSecurityConfig/MockMvc认证链测试、路由解析与MVC归属回归保持通过；其身份/材料/数据端口为测试边界，不冒充真实业务数据操作。

规则93与AGENTS入口已同步，生成物通过`.agent/build/build.sh --target cursor`生成，`.agent/build/validate.sh --target cursor --cursor-format mdc`通过。定向diff检查通过。

## 原IDEA dev实际启动与HTTP检查

原TinyPlatformBootApplication在IDEA DEBUG重启成功，实际PID89404，dev，tiny_web，服务器UUID `dc67ad14-9914-11f0-8286-9863279b9310`，策略版本仍14。证据见`actual-startup.json`，来自实际应用已有的dev验收输出，不是替代服务或新数据库。

真实登记408条；与本次启动实际411个业务操作对照，554个适用执行点引用全部存在，缺失0。现有数据无需迁移、回填或改名。登记采集见`deployed-bindings.tsv`，逐引用核对见`registry-reconciliation.json`。

原DEBUG三个受保护读取接口（角色、API目录、当前用户）匿名访问均返回401，见`anonymous-http-smoke.json`。这些只证明原服务仍执行认证边界，不作为有权用户全部业务页面验收。本轮没有登录或修改账号、发布策略、创建测试资源，也没有对真实库注入错误登记；坏快照/恢复在受控JDBC端口测试中完成，不通过破坏tiny_web验证。
