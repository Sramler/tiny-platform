# API 访问要求与最终执行复核

2026-11-09；只读代码和本轮 `snapshot.json` 复核。没有修改生产代码、数据库、授权或账号；没有重跑共享 Maven。下述测试名称是覆盖范围引用，不是本次新增运行记录。

## 结论

本轮未发现共享多命令 API 又退回父级单动作、将“恢复”解释成“暂停”、或由关联配置替代最终业务鉴权的现存回归。507/508 后的点选择、角色闭包、界面投影和调度实际命令使用同一执行点映射。

`api_endpoint_permission_requirement` 当前是功能依赖组合及展示投影的补充声明，不是独立的 HTTP 业务授权执行器。最终业务许可仍由业务执行点、当前正式来源、对象事实和策略裁决。不能因为过滤链未再次查询该表，就判定绕过鉴权，也不能重新添加已退休的 API requirements 过滤器。

仍缺少的是：**任意新写入的 API 补充要求是否与最终复合业务检查一致，没有通用的配置校验契约及对应集成验收。** 这是配置一致性/表达边界，不是已证明的当前越权漏洞。不能把未逐项真实执行全部业务动作等同于这些动作存在漏洞。

## 已核对的调用链

| 环节 | 当前行为 | 代码证据 |
|---|---|---|
| 部署命令目录 | 每条命令分支与业务实际分派契约精确比较，所有适用执行点必须登记；整快照失败关闭 | `tiny-access-control-web/.../JdbcHttpResourceBindingSource.java:55–66` |
| 共享 API 关联 | 必须指定当前作用域的执行点；缺失、歧义或跨域不采用父级默认点 | `tiny-access-control-spring/.../ApiDependencyValidation.java:68–95` |
| 角色/展示闭包 | SQL 按选定点解析动作；有子分支时阻止无选点回退；完整保留补充要求分组与否定 | `tiny-access-control-jpa/.../JdbcNavigationBusinessRequirements.java:23–44,76–91` |
| 同一功能数据范围 | 共享范围只能覆盖本功能自身动作；独立 API 前置条件仍需独立来源，不随本功能隐式授予 | `tiny-identity-access-management/.../RoleNavigationGrants.java:121–141` |
| HTTP 标准入口 | `TinyAuthorizationManager` 进行身份、作用域和原始凭据检查，不用前端选点决定请求体业务动作 | `tiny-access-control-web/.../TinyAuthorizationManager.java:278–296` |
| 最终控制命令 | Controller 严格解析 `Action`；持久命令及委托按该枚举得到当前 Registry 动作，捕获与后续执行重新验证 | `tiny-scheduling-runtime/.../HandlerControlController.java:20–27`、`SchedulingHandlerControlAuthorization.java:46–54` |

相关测试已存在：

- `JdbcHttpResourceBindingSourceTest.commandBranchesMustEqualActualDispatchAndEveryBranchMustBeRegistered`：登记点与真实命令分派的一致性。
- `JdbcNavigationBusinessRequirementsTest.selectedResumeDoesNotRequireAlternativePauseOrTerminateGrants`：`resume AND (pause OR resume OR terminate)` 归约为 `resume`，不会额外授予其他控制动作。
- `selectedCommandPreservesRealPrerequisitesAndNegativeSupplementalRequirements`：归约不丢真实独立前置或否定要求。
- `independentActionRemainsARequiredCapabilityAndReadDoesNotBecomeEdit`：关联不能把独立读取冒充编辑动作。

## API requirements 的边界证据

规则源 93 第 182–184 行规定 REQUIRED 参与角色组合和运行时展示，展示条件不能充当最终业务 ALLOW，业务操作仍通过最终 PEP。当前授权基线第 33–35 行也将 API 关联定义为调用与展示关联。

`ApiEndpointControllerMappingDriftIT.java:154` 明确断言退休的 `ApiEndpointRequirementFilter` 不得注册；第 157–170 行同时验证租户成员查询载体保留正确的复合要求。这两者并不冲突：载体表达真实检查依赖，真正的对象检查发生在业务事务中。

当前 API requirement 保存链仍允许治理者配置注册的同域正向/否定权限：`PbacCarrierAdministration.java:195–214` 检查管理权、权限有效性、修订号并审计，只有 UI_ACTION 会额外调用现有关系一致性验证；API 的任意补充要求未与最终复合执行检查作通用比对。

因此，在一条只执行动作 A 的 API 上配置额外要求 B，会改变关联功能的组合/展示要求，但不会自动让最终业务代码执行 B。此反例由上述保存链、闭包消费和最终 PEP 分工直接推出；本轮没有在真实库制造此配置，也没有将它写成已复现越权。

## 当前存量差异逐项核对

对快照内启用的 PLATFORM API，比较 requirements 与当前登记主动作，有以下 8 条包含额外候选；它们不能按“不是主动作”直接删除。

| API | 差异 | 最终检查/闭包结论 |
|---|---|---|
| 29 `GET /platform/tenants/{tenantId}/users` | 成员列表 AND（租户列表 OR 租户详情） | `JdbcPlatformTenantUserQueries.java:51,66–74` 真实执行目标租户目录与成员查询复合检查 |
| 1057 上述路径加 `/{userId}` | 成员详情 AND（租户列表 OR 租户详情） | 同一复合检查，不能删目录前置 |
| 69 `GET /platform/role-assignment-requests` | list/submit/approve/reject/cancel 五个 OR 候选 | 真实入口执行 list；闭包同时添加实际 list，其他 OR 候选不成为替代实际 list 的授权。原始载体表达仍可另行简化，但本轮不改历史数据 |
| 21858 `PUT /self/identity/profile` | read AND update | `JdbcNativeIdentityProfiles.write` 在同一授权执行内先决定 read，再决定 update |
| 21860 `POST /self/identity/password` | credential read AND change | `JdbcNativeIdentityPasswords.java:33–38` 真实读取检查和旧密码/材料世代协议 |
| 21862 `POST /self/identity/totp/enrollments` | TOTP read AND setup | `JdbcNativeTotpCommands` 的 setup 真实复合检查 |
| 21863 上述 enrollment activate | TOTP read AND activate | 同类真实复合检查及新因子验证码协议 |
| 21864 `POST /self/identity/totp/revoke` | TOTP read AND revoke | 同类真实复合检查及凭据失效协议 |

## 最小正确收敛及下一批验收

1. 先明确 API 补充要求只是依赖表达；客户改变业务规则应走现有动作/策略正式配置，不应误以为编辑该表会新增运行时鉴权。不要增加第二个 API 授权管理器、硬编码客户权限或移除既有复合检查。
2. 如要限制配置漂移，复用既有业务执行契约补充“该入口还有哪些真实复合前置”的可校验描述，并由当前 Registry 解析动作后验证声明；不要把业务权限码再复制回 Java，也不要仅凭主动作自动删除额外要求。先补配置与真实执行不一致的拒绝测试，再决定正式迁移。
3. 共享控制 API 下一批应使用独立受限主体及专用可控实例：只授恢复且满足原执行委托的必要协议，证明恢复成功、暂停/终止拒绝；同 Cookie 撤销恢复来源后重新执行拒绝。另验错对象、错作用域以及关联点缺失/错配保存拒绝。若状态/修订号先返回 409，不能把它记成权限 403 证据。
4. 补充要求的专项集成验收应保持已发布策略不变，分别证明合法复合前置保留、独立前置不自动授予、不共享本功能数据范围，以及界面提示不等于最终业务允许。所有临时数据仍由正式流程清理。

受限 UI/API 编辑生命周期已完成的证据仍以[本轮验收记录](../README.md)为准；本文件没有把它外推到所有业务动作或所有共享控制命令。
