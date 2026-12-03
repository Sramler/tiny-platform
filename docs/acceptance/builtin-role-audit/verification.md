# 本轮验证口径

本轮使用本机 tiny_web、原 IDEA dev DEBUG 与 Vite。只读全量盘点不等于每个角色都存在可登录主体，也不等于每笔业务对象必定允许。

## 当前代码回归

- `mvn -o -pl tiny-identity-access-management -am -Dtest=TenantRoleRevocationApprovalTest,PlatformRoleAssignmentEffectsTest,TenantRoleAssignmentEffectsTest,SourceAuthorizationWritesTest,RoleNavigationGrantsTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test`：31 项通过。
- `mvn -o -pl tiny-identity-access-jpa -am -Dtest=PbacExecutionServiceTest,LockedRoleGrantLifetimeTest,PlatformSourceLockScopeTest,TenantSourceLockScopeTest -Dsurefire.failIfNoSpecifiedTests=false -DforkCount=1 test`：29 项通过。
- `python3 -m unittest discover -s scripts/platform -p 'test_resource_api_dependencies.py'`：18 项通过。

上述覆盖纯撤销独立鉴权、拒绝无写入、混合变更不部分撤销、分配来源复核、展示父链、认证完成后撤权重新拒绝、来源期限及主体闭包围栏。均为自动化回归，不能冒充本轮真实会话撤权。逐类结果见 [backend-tests.txt](backend-tests.txt)。

## 全库关联检查

`bash scripts/platform/verify-resource-api-dependencies.sh tiny_web <报告目录>` 本轮实际执行通过：迁移前530项、迁移后531项活跃载体映射，缺映射、错误、无效项均为0。新增载体未授予任何角色。该检查比较正式关系与现行调用证据，不证明每个角色具备所有关联动作的业务授权。见[迁移前结果](global-closure-summary.json)及[最终结果](after-global-closure.json)。

## 撤权验收边界

本轮不撤销正式内置角色、不新增测试授权或修改账号。此前专用角色 4192 的真实撤权记录证明：撤销编辑后，旧会话的既有命令提交、新预检、编辑详情及可编辑列表均 403，独立查看仍 200；最终撤销分配、删除测试身份并核验旧会话 401。见 [此前真实验收](../resource-role-lifecycle-20261104/RESTRICTED_USER_ACCEPTANCE.md)。这是历史证据，不能记作本轮重新执行，也不能外推为全部内置角色已完成独立登录及撤权验收。

## 前端回归

字典39、编号23、建模32、调度与部署/定义69、流程实例/任务及租户约束32，共195项定向组件测试通过。针对展示撤销的测试使用响应式投影变化与真实可点击入口/确认回调，确认未调用写API；保留既有对象允许和业务权限反例。该结果不等于撤销真实正式角色。

代码涉及组件时维持草稿和手动确认：展示移除后禁用或隐藏提交，确认时再次核对；身份/作用域切换丢弃旧结果。未提交任何生产调度或流程命令。

最终 `npm run type-check` 通过。493/494真实启动执行完成；迁移后逐字段业务来源对账通过，见 [迁移后对账](migration-493-post-result.json)。
