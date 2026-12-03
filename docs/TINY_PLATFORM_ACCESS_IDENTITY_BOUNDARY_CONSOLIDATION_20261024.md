# Access / Identity 后端职责收敛验收（2026-10-24）

## 本次范围与结论

按 HTTP 归属解析、近期认证配置、重复事务校验、授权发布依赖的顺序实施。三个 worker 分工后交叉复核。没有新增授权、启用历史权限、修改账号或移动包伪装重构。本记录是本次切片验收，不表示整个 Access/Identity 模块拆分已结束。

## 实际变化

| 链路 | 修改 | 保留边界 |
|---|---|---|
| HTTP 归属读写 | `CodeOwnedCarrierHttpBindingOwnership.describe/requireBusinessBinding` 共用实时 `resolveOwnership` | 实际 MVC 匹配、歧义拒绝、认证协议排除、当前身份/作用域及最终 PEP；无跨请求缓存 |
| 近期认证 | `AuthenticationFreshnessPolicy` 作为唯一类型化配置，接入原始认证风险、提案证据、委托、菜单/载体及调度等消费者 | 原始 verifiedAt 不刷新；未来时间、到期边界拒绝；期限仍取凭据、来源、认证约束交集 |
| 菜单/载体事务 | `CurrentResourceActor.require` 收敛重复当前主体和精确作用域检查 | 每次重新读取上下文；来源锁、对象权限、导航基线、显式拒绝、提交前期限复核原位保留 |
| 策略发布 | Controller 依赖 `PolicyPublicationUseCase`；原 JDBC 服务实现接口；DTO/近期认证异常统一契约 | 独立审批、双方原始证据、版本、审计不变；403/428/401/409 语义保留 |
| 防回流 | DDD 门禁禁止发布 Controller 回依赖具体 JDBC 发布实现 | 保留尚有真实消费者的依赖，不以删除 POM 制造编译假象 |

## 配置迁移

```yaml
security:
  authentication:
    freshness:
      authentication: PT30M
      sensitive-totp: PT5M
```

默认仍为认证 30 分钟、敏感 TOTP 5 分钟，不改变现有授权效果。null、零、负时长启动失败。旧 `tiny.pbac.platform-role-approval.recent-authentication-age` 存在时明确拒绝启动，要求迁移到 `security.authentication.freshness.sensitive-totp`，避免旧自定义时长被静默忽略。Boot、E2E、独立编号服务配置同步；Session、HTTP 超时、工作负载租约、提案存活期不属于这个配置。

生产消费者显式注入配置；测试和离线维护入口显式使用默认策略。配置不是授权来源，不能授予任何业务能力。

## 自动化验证

Java 21、Maven offline reactor，`-pl tiny-platform-boot -am`。18 个指定测试类实际执行 **90 项，失败 0，错误 0，跳过 0**；包含 HTTP 歧义与注销映射、主体作用域错配、事务到期、非默认 10 分钟/1 分钟认证边界、提案近期认证、HTTP 403/428、调度图/版本/任务命令回归。全 reactor testCompile 同步通过；MySQL IT 仅编译，未在真实业务库执行建删表测试。

证据：`docs/acceptance/access-identity-boundary-20261024/test-results.json`、`maven-tests.log`。`scripts/verify-ddd-module-boundaries.sh` PASS，见 `ddd-boundary.log`。

首次最终编译发现两处 MySQL IT factory 缺少新配置参数，修复后重新完整执行上述 90 项，统计以最后一轮为准。

## 安全与数据基线

只读核对 tiny_web：role_permission 930、role_assignment 43、role_navigation_grant 385、pbac_grant_condition 930；各表排序行摘要与此前基线完全一致。证据 `authorization-after.json`；前基线见 `TINY_PLATFORM_ACCESS_RUNTIME_ACCEPTANCE_20261024.md`。本次未提交策略、修改账号或增授展示/业务权限。

## 尚未完成的架构边界

- HTTP ownership 实现仍在 Boot；本次统一算法，未完成模块下沉。
- 发布 JDBC 实现仍在 Identity Management；本次先消除 HTTP 对具体实现的依赖。
- Access Web 仍有 `RoleNavigationGrants`、`CurrentActorResolver`、`PermissionVersionService` 的实际跨模块调用，不能删除对应依赖。后续应由授权应用端口提供角色展示授权与快照读口，再替换调用链。
- 发布 Advice 仍引用 JPA `PublicationConflictException`；应在下一切片形成稳定应用冲突契约并验证所有抛出点。
- 不将 HTTP 准入、原始凭据事务围栏、最终业务 PEP 合并为一次检查；三者检查时机和事实不同。

下一切片验收要求：先逐消费者替换并消除实现类型 import，再由门禁禁止回流；保持 401/403/428/409、来源撤销、修订号/提交前校验和独立审批测试。仅移动包或改名不作为验收结果。

## 真实启动与在线验收边界

通过现有 IDEA Restart Debug 启动 dev 后端，PID 39746；2026-10-24 11:13:29（上海时间）启动成功，端口 9000，耗时 32.398 秒；SpringLiquibase 报告数据库已最新、无迁移执行。见 `startup.log`。说明统一配置及发布接口 Bean 在真实组合根启动成功。

本轮浏览器工具无法重新连接原 Tiny app 标签页，页面停在登录页；没有执行新的已认证页面/写接口验收，不以之前页面截图替代本轮证据。HTTP 403/428 来自本轮 MockMvc 定向测试，不宣称是真实会话负向验收。本次也未执行数据库集成测试或修改真实策略版本。

## 后续收敛（2026-10-24）

策略发布实现归属、原始认证端口与 Access Web→Management 依赖已继续收敛，55 项定向测试和真实 DEBUG 启动、策略/菜单只读查询已验证。范围和现有展示授权限制见 [本轮验收记录](TINY_PLATFORM_POLICY_PUBLICATION_BOUNDARY_20261024.md)，不将历史缺口自动标记全部关闭。
