# 策略发布与 HTTP 跨模块依赖收敛（2026-10-24）

## 本轮实现

本轮承接 `TINY_PLATFORM_ACCESS_IDENTITY_BOUNDARY_CONSOLIDATION_20261024.md`。两个实现 worker 分别处理发布与 Web 依赖，第三个 worker 按真实源码所属模块交叉检查，主任务负责门禁、统一构建与本地验收。未新增授权或修改账号。

1. Access Spring `publication` 拥有发布事务编排、原提案证明持久化、恢复票据约束、发布审计和配置。Identity Management 不再注册发布 Bean，也不再保留这四个实现。
2. Identity 的 `OriginalAuthenticationProof` 端口提供原凭据事务锁定与近期 TOTP 检查。`NativeOriginalAuthenticationProof` 保留原始验证时间、GLOBAL 因子与主体匹配、未来/过期拒绝；Access 发布实现不解析认证因子，也不直接构造凭据接受实现。
3. 发布用例将持久层版本冲突转换为 `PolicyPublicationUseCase.PublicationConflict`；Web Advice 不再引用 JPA 异常，HTTP 409 契约不变。
4. `AuthenticationResponseContext` 一次返回响应主体、作用域、权限版本。保留 Session 快照、Bearer claim、缺 claim 权威重载三种语义，不跨请求缓存；菜单仍先执行 PBAC，再计算 ETag。
5. `RoleNavigationGrantUseCase` 定义导航命令与快照，HTTP 不再依赖 `RoleNavigationGrants` 及 JDBC DTO。显式增删、父链、修订号、受管来源保护、业务条件同事务、审计保持原位。
6. 删除 Access Web 对 Identity Management 的 Maven 直接依赖。按 FQCN 对应的真实源码模块检查，Access Spring/Web 已无对 Management 生产类的直接 import，避免根据历史包名误判。
7. Management `generate-sources` 精确清理退休四个生产类、三个测试类及其嵌套 `.class`，避免增量构建残留。DDD 门禁约束新归属、禁止 HTTP 恢复具体发布/导航/版本实现依赖。

## 保留的安全边界

- 审批权限仍先于提案与版本详情暴露验证。
- 双方独立身份、原始凭据和来源世代、提案摘要/epoch/状态/期限、提交前重验保留。
- 来源读取的用户行锁保持 FOR UPDATE；未弱化为共享锁。
- 只将相同职责收敛，HTTP 准入、凭据锁定与最终 PEP 不互相替代。

## 仍存在但明确的依赖

角色展示授权的跨域组合实现仍在 Management，通过 Access 用例端口暴露。导航复合命令复用 Identity core 的纯条件 DTO，保留现有条件原子性；这不是 Management 实现依赖。Access Spring 配置仍组装 Identity JPA 原凭据/来源读取适配器，发布事务主体只消费端口。Boot HTTP ownership 未在本轮搬迁。

## 验收进度

- `scripts/verify-ddd-module-boundaries.sh`：PASS。
- 统一 Maven 和真实重启后验收：结果见后续段落；不得把旧服务页面或 MockMvc 当成新代码真实写事务验收。
- 授权基线：`docs/acceptance/access-publication-boundary-20261024/authorization-before.json`。

### 回归过程说明

首次 reactor testCompile 发现两个 MySQL IT 的菜单构造调用遗漏，已改用实际 `DefaultAuthenticationResponseContext`。随后数据库版 `MenuRuntimeVersionBehaviorE2eTest` 因沙箱本地 JDBC 连接被拒而失败（环境前置，不是断言失败），失败发生在首个读取，无数据库写入；见 `maven-db-precondition.log`。该测试不计入最终无数据库测试通过数，不通过扩大权限或切换数据库来规避限制。真实菜单验证单独记录。

### 最终自动化结果

Java 21、offline Maven `-pl tiny-platform-boot -am` 最终执行 14 个无数据库测试类、55 项，失败 0、错误 0、跳过 0；全 reactor 测试源码编译通过。覆盖发布领域独立审批/期限、审批前授权顺序、恢复票据围栏、近期认证锁委托、HTTP 403/428/409、导航复合命令与菜单版本、Session/Bearer响应上下文。见 `test-results.json` 和 `maven-tests.log`。精确退休类检查无残留，见 `retired-class-check.json`。

### 真实 dev 重启与只读页面验收

2026-10-24 11:25:59 通过现有 IDEA DEBUG 启动 PID 44044，11:26:49 启动成功，Tomcat 9000，未启动替代服务。见 `startup.log`。使用实际 Vite 5173、tiny_web 与 platform_admin 的正常登录会话；账号当前允许暂不绑定验证器，按已有页面继续访问，未更改 MFA 配置。

- `/platform/policies` 显示策略版本 13、4 份既有已发布提案；提案列表 GET 200。截图 `policies.png`。
- `/system/menu` 正常展示菜单列表；`/sys/menus` GET 200，`/sys/menus/tree` 有 200/304 成功请求，新的响应上下文接线有效。
- 打开工作台“页面关联”，展示“已声明无需接口”；页面 API 依赖查询和 `/sys/ui-actions` GET 200。截图 `menu-associations.png`。
- `/system/role` 正常展示 32 个角色的分页列表。当前页面未显示展示授权入口，因此本轮未将角色导航用例真实读写宣称为已在线验收；其契约与安全边界由上述定向测试覆盖。
- `/system/resource` 可进入，但仍显示“当前没有可见的资源管理页签”。这是本轮保留的展示授权限制，不能宣称四个页签全部可用；未补授，截图 `resource-navigation-limit.png`。

请求回执见 `runtime-requests.log`。本轮只读验收，未实际提交/批准策略、保存导航或修改账号；HTTP 403/428/409 与写事务安全结论来自自动化测试，不冒充本轮真实写接口验证。

数据库复核：策略 epoch=13，提案数=4，发布数=13；角色权限 930、分配 43、导航授权 385、条件 930，四表摘要与前置基线完全相同。见 `policy-after.json`、`authorization-after.json`。正式授权保持不变。

范围外现状：启动后调度实例 871 仍周期性报告 reconciliation SecurityException，未因本轮调整其权限或执行状态。数据库版菜单 E2E 环境前置缺口仍按上文保留。

### 后续展示验收闭环

资源管理四页签与角色配置入口在后续任务已完成修复和正式导航保存回读。详见 [展示授权最终验收](TINY_PLATFORM_RESOURCE_NAVIGATION_COMPLETION_20261024.md)。本记录早期限制保留其当时事实，不代表当前仍缺失；策略版本仍13。
