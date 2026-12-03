# 租户 7 和内置角色 1397 生命周期复核

2026-11-18，本机 tiny_web，只读事务。服务器与 479 审定目标一致，策略版本 17。本次仅复核数据库中的直接引用及已知历史来源谱系。

## 保留与归档判定

### 2026-11-19 建档来源与处置建议

- **已证实的建档事实**。本机 `tiny_web` 中，租户 7 的代码为 `bench-1m2`，名称为 `E2E tenant (bench-1m2)`，租户与内置角色 1397 的创建时间均为 2026-03-25 23:22:48。租户仍启用且为 `ACTIVE`，未软删，备注、域名、套餐及到期时间为空，资料修订为 0。租户 3 是另一个代码为 `bench-1m` 的压测租户，本次处置范围固定为 7。
- **原始用途及证据边界**。名称、建档时间相同的派生管理员角色，以及与压测编码相近的命名，支持“历史 E2E 测试资产”的判断。未找到可归属到租户 7 的正式开通意图、原生基线回执或创建审计，具体创建命令、创建者、测试场景及是否实际用于百万级压测均待确认。现行 real-link 自动治理识别 `E2E租户(<tenantCode>)`，与其历史名称不同。精确代码在所查本地 E2E 租户变量、仓库测试配置、CI 和部署文件中未命中。 [测试派生资产规则](../../TINY_PLATFORM_TEST_ACCOUNT_NAMING_AND_CLEANUP_RULES.md#53-real-link-派生资产审计非-rbac3-临时账号)
- **当前使用**。再次只读确认成员、角色分配、租户当前授权来源、开通意图、基线回执、工作流业务申请和相关授权审计均为 0。252 个接口配置以及 44 条授权转换谱系仍在。结合前次 134 张租户关联表复核，目前没有发现必须继续保持 `ACTIVE` 的本地业务需求。其他测试环境、外部任务及历史记录保留窗口未在本次核查范围内。
- **建议处置**。目前保留现状，列为可停用候选。由维护人确认该租户无现行测试或外部依赖后，优先走正式租户生命周期流程冻结为 `FROZEN`，以便在发现依赖时可正式恢复。确认无需复用后，再按正式下线流程评估归档。归档前明确保留期限和保管位置，盘点并保留必要的迁移谱系、配置回执和历史证据，核对资源及外部依赖，保留可验证的处置回执。现有记录没有给出该租户专属保留期限。 [租户治理与下线要求](../../TINY_PLATFORM_TENANT_GOVERNANCE.md)

本轮仅查询并更新记录，未冻结、下线或归档租户，未修改账号及授权。

### 2026-11-19 冻结前的任务和环境依赖复核

- **本机任务**。11:18 上海时间在审定服务器的 `tiny_web` 只读复核。租户 7 仍为启用且未软删的 `ACTIVE`，资料修订 0，成员、角色分配、有效来源表行数均为 0。按租户 ID 或代码查询 49 张带租户标识的调度、工作流、编号、导出及异步相关表，无命中。本库 Quartz 作业、触发器、已触发记录各为 0。本机当前用户无 crontab，可读取的 LaunchAgent／LaunchDaemon 配置未命中精确代码。
- **本地测试配置**。已查的四个租户代码配置均未取 `bench-1m2`，11 份可读取的 LaunchAgent／LaunchDaemon 无精确租户代码、项目路径或本机 JDBC 目标字串。此范围仅覆盖可读取的直接配置。
- **冻结准入**。本机预检已通过，仓库外任务及其他测试环境的运行目标仍待核实。冻结、解冻执行点均已登记，各查到 2 条平台来源记录。执行前按本机审定服务器和租户 7／`bench-1m2` 复核状态、修订与操作者的冻结和回退对象授权，并记录维护责任人及恢复窗口。 [生命周期入口](../../../tiny-tenant-management-web/src/main/java/com/tiny/platform/tenantmanagement/adapter/web/TenantLifecycleController.java)

#### 10 月 7 日 CI 历史样本

11 月 19 日先读取四个历史作业的步骤与日志。均初始化 MySQL 8.4 服务容器，数据库配置为 runner 回环地址及 `tiny_web`。seed/reset 完成后端启动和种子步骤，另外三轮在 Web 依赖安装阶段失败。日志遮蔽了租户代码。 [Web](https://github.com/Sramler/tiny-platform/actions/runs/37593557948) · [调度](https://github.com/Sramler/tiny-platform/actions/runs/37599139453) · [跨租户调度](https://github.com/Sramler/tiny-platform/actions/runs/37600217897) · [seed/reset](https://github.com/Sramler/tiny-platform/actions/runs/37597352561)

#### 四条工作流最新定时运行复核

2026-11-19 11:28（上海时间）重新只读核对本机 `tiny_web`。服务器 UUID 与 479 审定实例一致，租户 7／`bench-1m2` 为 `ACTIVE`、启用、资料修订 0。通过公开 GitHub Actions API 按工作流筛选 `event=schedule` 查询首条，再通过 GitHub 连接器读取作业步骤及日志。平台返回的四条最新定时运行均为 2026-10-25，提交 `b7b781d`。

- [Web real-link #279](https://github.com/Sramler/tiny-platform/actions/runs/40172842794) 初始化 MySQL 容器后，Web 依赖安装失败，后端未启动。
- [调度 real-link #293](https://github.com/Sramler/tiny-platform/actions/runs/40174138132) 初始化 MySQL 容器后，Web 依赖安装失败，后端及 E2E 均跳过。
- [跨租户调度 real-link #258](https://github.com/Sramler/tiny-platform/actions/runs/40174235402) 初始化 MySQL 容器后，Web 依赖安装失败，后端未启动。
- [调度 seed/reset #208](https://github.com/Sramler/tiny-platform/actions/runs/40173736645) 初始化 MySQL 容器后，后端启动和种子／重置步骤均成功。

四份作业日志均核得托管 runner 的 `mysql:8.4` 服务及回环目标 `127.0.0.1:3306/tiny_web`。这是独立数据库部署的正向证据，排除该四轮针对本机租户 7 的依赖。四份日志均没有可用的实例 UUID 和所选租户 ID，租户代码被遮蔽。前三轮未到应用选租户阶段；seed/reset 的隔离库实际租户 ID／代码无法由现有日志逐值复核。如需补足该轮精确对账，应取其隔离库的既有脱敏回执或历史运行证据。未重跑作业。

**外部前置仍未满足。** 本机当前用户无 crontab，11 份可读的 LaunchAgent／LaunchDaemon 仍无直连命中。系统级 cron／at 目录不可读，且未取得其他主机的任务清单、执行配置或最近运行回执，因此无法核对仓库外任务的数据库 UUID、实际租户 ID／代码。未取得其他测试环境的可用连接或运行上下文，仍缺环境清单及各环境的有效数据库实例和实际租户选择回读。维护方确认无其他执行环境，或按环境提供目标实例及租户选择的脱敏匹配结果后，方可关闭该前置。正式冻结前还须复核本机状态与修订，并核对操作者对租户 7 的冻结与解冻权限。

本次仅做只读核查，未触发 CI、冻结或归档，未修改账号或授权。

#### 冻结后验收、恢复及留存

1. 通过正式 `POST /sys/tenants/7/freeze` 执行时记录响应和审计。独立读回 `FROZEN`、资料修订递增、`deleted_at` 仍为空，明确冻结是生命周期状态变化。核对平台授权范围内的治理只读仍可用、租户登录及作用域访问受阻、后台无派发、其他租户及 CI 仍正常。当前租户无成员，若没有既有可用会话，租户 7 的登录／旧会话拒绝实测单独记录为不可实测，保留现有隔离用例作为行为证据。
2. 若发现真实依赖，先复核冻结目标、当前修订与依赖原因。由有独立解冻权的主体通过 `POST /sys/tenants/7/unfreeze` 恢复，读回 `ACTIVE` 与新修订，核对解冻审计及受影响任务的可用性。依现有实现，`DECOMMISSIONED` 是终态，恢复只适用于冻结阶段。
3. 保留冻结前基线、依赖核对及正式冻结／解冻审计，保留角色 1397 的四条展示及回填历史和 41 条绑定关联的 44 条转换谱系。保留既有载体迁移、归档、依赖裁剪与资源谱系修复回执。后续归档另行确定保留范围、保存位置和期限，避免影响共享入口或破坏历史引用。

本轮未冻结、下线或归档租户，未修改账号或授权。

- **租户 7 保留，列入生命周期复审。** bench-1m2 仍为 ACTIVE、enabled=1。tenant_user 各状态合计 0；租户直接角色分配 0、角色继承边 0、原生租户基线回执 0。成员为空和名称带 bench 都不足以认定租户已退役。归档前需先确认租户用途及生命周期处置，核对保留要求。
- **角色 1397 保留。** 这是租户 7 的启用内置租户管理员角色，无任何直接分配或继承边。仍有 41 条业务权限绑定、1 条展示修订、4 条启用的个人页及工作台展示选择，以及对应的 4 条 450 回填历史。展示节点为 4450（/profile）、4451（/）、4459（/profile/center）、4463（/profile/setting）。
- **41 条来源全部保留未激活，可直接归档 0 条。** 22 条编号、16 条调度、3 条人员组织动作均有执行点，合计命中 54 个启用正向 API 引用。同动作的租户 7 正式来源为 0。这 41 条均无当前来源、不可变来源回执或正式授予命令回执；每条均有转换谱系。
- **历史证据保留。** 转换批次 `a133fd2b-9874-440b-b5a4-b30bde92b959` 有 44 条谱系行、覆盖全部 41 个绑定。其中 51285–51287 各有两条，其他各一条。授权审计按租户字段、TENANT 作用域或角色栏检索为 0。零审计与存在迁移证据是两项不同观测。

## 业务与配置引用范围

在 134 张包含租户标识列的基础表中核对本地数据，并检查包含作用域类型及 ID 的表，以及 24 张含角色引用列的基础表。未命中租户 7 的编号、调度、人员组织、工作流、导出或会话业务记录。命中均为配置或治理证据：权限 221、角色 1、角色权限 41、菜单 6、页面需求 1、按钮 22、按钮需求 21、接口 252、接口需求 278、运行版本信号 1、载体转换回执 248、授权转换谱系 44、载体历史归档 17、依赖裁剪回执 8、资源谱系修复回执 2。作用域扫描只命中上述版本信号。该扫描覆盖所列关系型租户键及直接角色引用，未对外部存储或任意历史 JSON 做全面证明。

## 逐条对账

每条均归属租户 7／角色 1397，处置为保留未激活。API 路径和执行点详见[此前的当前载体逐项记录](inactive-479-source-current-review.md)。

- **50300** `numbering:rule:publish`，启用 API 引用 2，历史转换谱系 1。
- **50301** `numbering:rule:preview`，启用 API 引用 2，历史转换谱系 1。
- **50302** `numbering:rule:create`，启用 API 引用 3，历史转换谱系 1。
- **50309** `numbering:rule:read`，启用 API 引用 3，历史转换谱系 1。
- **50316** `numbering:rule:update`，启用 API 引用 1，历史转换谱系 1。
- **50348** `numbering:rule:retire`，启用 API 引用 1，历史转换谱系 1。
- **50349** `numbering:rule:delete`，启用 API 引用 1，历史转换谱系 1。
- **50405** `numbering:regulatory:post`，启用 API 引用 1，历史转换谱系 1。
- **50413** `numbering:regulatory:request`，启用 API 引用 1，历史转换谱系 1。
- **51285** `workforce:organization:list`，启用 API 引用 2，历史转换谱系 2。
- **51286** `workforce:organization:read`，启用 API 引用 1，历史转换谱系 2。
- **51287** `workforce:affiliation:read`，启用 API 引用 2，历史转换谱系 2。
- **51566** `scheduling:chain-version:list`，启用 API 引用 1，历史转换谱系 1。
- **51567** `scheduling:chain-version:read`，启用 API 引用 1，历史转换谱系 1。
- **51568** `scheduling:chain:list`，启用 API 引用 1，历史转换谱系 1。
- **51569** `scheduling:chain:read`，启用 API 引用 1，历史转换谱系 1。
- **51570** `scheduling:executor:list`，启用 API 引用 1，历史转换谱系 1。
- **51571** `scheduling:instance:list`，启用 API 引用 3，历史转换谱系 1。
- **51572** `scheduling:instance:read`，启用 API 引用 1，历史转换谱系 1。
- **51573** `scheduling:log:read`，启用 API 引用 3，历史转换谱系 1。
- **51574** `scheduling:run-control:read`，启用 API 引用 1，历史转换谱系 1。
- **51575** `scheduling:run:list`，启用 API 引用 2，历史转换谱系 1。
- **51576** `scheduling:run:read`，启用 API 引用 1，历史转换谱系 1。
- **51577** `scheduling:stats:read`，启用 API 引用 1，历史转换谱系 1。
- **51578** `scheduling:task-type:list`，启用 API 引用 1，历史转换谱系 1。
- **51579** `scheduling:task-type:read`，启用 API 引用 1，历史转换谱系 1。
- **51580** `scheduling:task:list`，启用 API 引用 1，历史转换谱系 1。
- **51581** `scheduling:task:read`，启用 API 引用 1，历史转换谱系 1。
- **51643** `numbering:rule:audit:read`，启用 API 引用 1，历史转换谱系 1。
- **51652** `numbering:allocation:export`，启用 API 引用 1，历史转换谱系 1。
- **51653** `numbering:allocation:history:read`，启用 API 引用 1，历史转换谱系 1。
- **51654** `numbering:allocation:list`，启用 API 引用 1，历史转换谱系 1。
- **51655** `numbering:sequence:read`，启用 API 引用 1，历史转换谱系 1。
- **51658** `numbering:governance:template:derive`，启用 API 引用 1，历史转换谱系 1。
- **51663** `numbering:governance:quota:read`，启用 API 引用 1，历史转换谱系 1。
- **51664** `numbering:governance:template:diff`，启用 API 引用 1，历史转换谱系 1。
- **51669** `numbering:flow:external:list`，启用 API 引用 1，历史转换谱系 1。
- **51670** `numbering:flow:relation:list`，启用 API 引用 1，历史转换谱系 1。
- **51675** `numbering:flow:external:register`，启用 API 引用 1，历史转换谱系 1。
- **51676** `numbering:flow:relation:link`，启用 API 引用 1，历史转换谱系 1。
- **51679** `numbering:regulatory:list`，启用 API 引用 1，历史转换谱系 1。

本次未执行归档、重跑迁移、激活旧来源或修改账号及授权。
