# tiny-access 后端资源与执行模型收敛验收（2026-10-24）

## 范围与结论

本轮按用户要求优先收敛后端，暂停 platform_admin 导航补齐。三个 worker 分别检查 HTTP 属性目录、访问要求和最终执行安全链，并交叉复核。不是移动包或批量改名，也没有以删除 Metadata 文件数量作为完成标准。

没有修改账号、业务权限、角色分配、导航授权或授权条件；没有数据库结构迁移。前端 JSON 契约不变。代码与定向测试已收敛；本轮未重启 IDEA DEBUG、未将测试结果冒充新运行进程下的页面端到端验收。

## 实际调用链与变更

1. **HTTP 资源属性**：`api_resource_binding → JdbcHttpResourceBindingSource → HttpResourceAttributes / PbacHttpBindingCatalog → HttpResourceAdmission → Controller`。持久目录仍是唯一 HTTP 属性运行源。入口检查认证、作用域与原始凭据，不替代对象 PEP。这段没有发现需要重新抽象的重复业务声明。
2. **执行属性展示**：`CodeOwnedCarrierHttpBindingOwnership` 必须显式注入最终 `OperationRegistry`。删除二参数构造器中的静态 `CodeOwnedMetadataCatalog` 回退；生产原本已经注入运行目录，本轮消除的是测试便利入口及未来误用可能，不宣称修复了线上静态回退漏洞。三个 IT fixture 同步传入显式 registry。
3. **访问要求命令**：菜单、按钮、API 的独立重复 `Requirement/Requirements` 类型删除，三个 Controller 和两个 Administration 直接使用 `ResourceRequirements`。保留 `expectedRevision/values/requiredPermissionId/group/negated`、严格字符串修订号、精确整数、显式布尔、组范围 0..15、最多 64 项及同组同权限去重。菜单 Mutation 内嵌 requirements 也使用同一类型，无旧类型兼容壳。
4. **访问要求事实**：`MenuController → PbacMenuAdministration` 与 `UiActionController / ApiEndpointController → PbacCarrierAdministration` 共用 `RequirementPermissionFacts`。同作用域 permission 的名称、编码和启用状态在同一次 `FOR SHARE` 读取中取得，删除重复查询与事实构造。仍逐 atom 执行读/变更 PEP 后才输出。新增引用要求 enabled+registered；读取/移除已停用要求的原有语义保留。
5. **导航要求解析**：菜单与按钮投影共用 `NavigationRequirementRows`，严格解析 owner、权限 ID、group、negated、enabled、注册动作、重复项及预算。菜单按本次已选菜单 ID 读取 requirements，能识别原先 tenant 过滤可能掩盖的跨 owner 坏行。分组裁决仍在各自调用方；菜单空集语义与按钮空集隐藏没有合并。
6. **最终执行**：`CarrierTransaction → JdbcPolicyReleaseStore.readValidatedActiveForExecution → Context.bundle → PbacExecutionService`。同事务已验证并编译的 bundle 被逐对象复用，移除丢弃的首次编译及每对象重复编译。`withAction` 保留当前来源重新读取；逐对象请求、PDP、审计、到期检查及提交前 freshness 保留。没有跨事务允许缓存。

## 保留的安全边界

- 未知/歧义 HTTP、空/坏目录拒绝；读取失败不得使用旧允许结果。
- `SCOPE_ONLY`、`FINAL_PEP`、`HTTP_AND_FINAL_PEP` 的认证契约未合并。
- 当前账号/作用域、原始凭据、来源围栏、最终对象 PEP、近期 TOTP 均保留。
- requirements 分组与否定没有扁平化，CONDITIONAL 展示不成为业务允许。
- CAS、资源关联保护、MENU_CONFIG、审计与提交时效没有抽成不受事务保护的普通 CRUD。
- 同一 bundle 下对象 12 允许，对象 13 无匹配策略仍由执行服务拒绝；两次决策分别审计。后者 PDP 原因是 NOT_APPLICABLE，不伪称显式 DENY。

## 验证与证据

证据目录：`docs/acceptance/access-backend-consolidation-20261024/`。

- 最终 25 个测试类、106 项测试通过，0 failures/errors/skipped。Java 21，顺序 Maven reactor `-pl tiny-platform-boot -am` 编译及指定测试；类名、数量与结果见 `tests.json`，构建日志 `targeted-tests.log`、`final-regression.log`。未运行会建删库的 MySQL IT。
- 契约测试覆盖三个 Controller 使用共享 DTO、JSON 往返、字段注入、隐式布尔、分数/字符串 ID、非法修订号、重复与预算。
- 安全回归覆盖来源到期、对象差异、策略 epoch/bundle 隔离、HTTP 未知/歧义拒绝、目录失败、引用保护、CAS、跨域、停用/未注册动作、导航父链以及 TOTP 的展示/执行分离。
- 真实 `tiny_web` 只读 JDBC 探针复用本轮编译的解析器，连接 readOnly、事务最终 rollback，写入 0。实际字段为 Boolean、Long、Integer，与严格解析兼容。探针源码 `AccessRequirementsReadProbe.java`，结果 `database-read-probe.log`。
- 探针检查 85 条菜单要求（72 正常、13 引用停用权限而拒绝）和 522 条按钮要求（全部正常）。这只是逐条 JDBC 解码/拒绝验证；注册动作集合由独立目录测试验证，不宣称完整用户导航许可或所有对象访问通过。
- 13 条存量菜单要求保留原样，例如菜单 312 引用停用的 `system:tenant:list`。这些在旧 enabled 校验下也应拒绝，本轮未启用或替换它们。逐条清单在探针日志中；后续若治理，需单独确认正确资源与权限语义。
- 现有真实库资源/API 关联门禁：528 mapped、0 unmapped、0 errors、20 excluded；106 menu、602 action、1832 endpoint、904 edge。见 `dependency-gate.log`、`dependency-report.json`。此门禁不替代登录后业务调用。
- 授权摘要见 `authorization-baseline.json`，与上一轮 `resource-management-review-fix-20261024/authorization-after.json` 完全一致：930 role_permission、43 role_assignment、385 role_navigation_grant、930 pbac_grant_condition。

## 复现

使用 Java 21 与仓库 Maven，指定 `tests.json` 中测试类执行 `mvn -pl tiny-platform-boot -am -Dtest=<逗号分隔类名> -Dsurefire.failIfNoSpecifiedTests=false test`，不要并发编译同模块。

资源关联只读门禁：`bash scripts/platform/verify-resource-api-dependencies.sh tiny_web /tmp/access-backend-consolidation-dependencies`。

JDBC 探针使用当前 boot 测试 classpath（Surefire XML 的 `java.class.path`）运行所附 Java 源文件，只读取 login shell 白名单 `DB_HOST/DB_PORT/DB_USER/DB_PASSWORD`；不打印凭据、不改变数据。不能将该探针当成完整 PBAC HTTP 验收。

## 后续边界

本轮没有补授四页签展示权限。运行中的 IDEA 进程是否已加载本轮类未验证，因此实际页面、关联接口及正常写入回读仍不能标为本轮已通过。需要后续在现有 dev DEBUG 重启后进行；任何展示补齐仍限已正式授权业务能力。存量停用权限引用、业务模块必要执行声明和其他未触及用例不属于本轮“全部已清理”的声明。

## 后续复核纠正（2026-10-24）

上述“13 条停用权限拒绝”是旧探针对 type=0 结构目录套用页面解析规则的结果，不是已确认的运行故障。现已核对 11 个 STRUCTURAL_DIRECTORY 转换回执，当前 13 条元组均与原始回执一致；运行链仅对 type=1 页面解析业务要求。修正探针后，72 条页面与 522 条按钮要求均正常解码。保留历史数据和拒绝策略事实，不启用或替换旧权限。详见 [运行验收与历史目录复核](TINY_PLATFORM_ACCESS_RUNTIME_ACCEPTANCE_20261024.md)，其中独立记录重启/UI 尚未完成的阻塞。
