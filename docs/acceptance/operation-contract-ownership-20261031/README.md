# 业务执行契约唯一归属收敛（2026-10-31）

## 范围与原因

此前 `CodeOwnedMetadataCatalog` 集中枚举业务声明，同时业务配置再次贡献相同动作，运行时允许相同声明重复存在。集中兜底使模块漏注册可能被掩盖，也让 HTTP 绑定测试无法证明实际安装模块具备最终执行点。

本轮由各业务模块通过 `OperationContractProvider` 提供唯一执行契约，`OperationContracts` 使用 ServiceLoader 聚合实际安装贡献。模块、动作和执行点冲突均拒绝，不接受“内容相同所以重复可忽略”。不更改授权来源、权限、账号或对象条件。

## 必须保留

执行点、动作/资源映射、类型化对象事实、最终对象鉴权、展示投影与业务执行的区别，以及无 HTTP 入口的内部和异步执行契约。`totpRecency`、`recentTotp`、`trustedTotpRecency` 不合并。资源管理仍只读投影最终 OperationRegistry，不增加可编辑执行点。

## 验证结果

- 核心测试覆盖无 provider、重复模块、重复动作（包括相同定义）、重复执行点及属性类型保留。
- 原 HTTP 全量关联测试移至完整 boot 宿主，使用实际安装贡献，移除“16 个调度执行点允许缺失”的旧例外。
- 既有真实库测试夹具同步使用新聚合入口；独立模块不假装安装完整宿主。
- 最终顺序 Maven 回归 **75项通过，0失败/错误/跳过**，覆盖完整契约、缺失与重复贡献、HTTP真实处理器归属、属性类型、对象条件、显式拒绝和最终 PEP。详见 `tests.json`。
- 独立编号宿主仅增加纯 API 类型依赖，实际加载411动作测试通过；未启动第二个服务或执行独立库测试。
- 原 IDEA dev DEBUG（PID93651）于21:07:48.660启动完成，真实SpringLiquibase确认数据库已是最新；详见 `runtime-startup.txt`。
- 资源管理API列表、只读详情及部署属性实际可用；菜单树、按钮列表/详情、API列表/详情、合法pagePath展示投影均200；接口11映射access:permission:read、10个类型化属性、REGISTERED。见 `online-readback.json` 和两张页面截图。
- 登录后的验证器建议页提供正常“暂不设置”入口，使用该入口继续；未绑定或修改因子。
- 一次探测遗漏展示投影必填pagePath返回500；日志确认为MissingServletRequestParameterException，补齐参数返回200。这是既有缺参错误映射问题，未作为本轮契约回归通过证据，也未顺带改动全局异常处理。

## 数据与安全边界

本轮不新增授权、不启用旧来源、不修改账号；只读验收不写业务数据，正常登录、请求与授权审计保留。历史验收快照按原样保留，不回写旧证据。

## 变更前完整契约证据

从本轮编译前已有 target/classes 实际运行旧目录捕获 `before-operation-contracts.tsv`（395动作），再按旧运行态 compose 加入 Workflow/Scheduling 贡献捕获 `before-runtime-operation-contracts.tsv`（411动作）。宿主测试逐条核对 action、资源类型、执行点和属性类型，并要求动作总数完全一致，不能以新注册结果覆盖旧基线。

## 独立交叉检查

- 使用 `javac` 将本轮 10 个业务 provider 及 loader 编译到专用临时目录，以真实 ServiceLoader 加载；输出 411 条契约，与变更前完整运行集合逐条相同，未发现动作、资源、执行点或属性类型变化。此项不代替 Maven 回归或应用启动验收。
- 业务契约可位于纯 API 模块，安装契约不代表 HTTP handler 已安装。`CodeOwnedCarrierHttpBindingOwnership.resolveOwnership` 继续读取当前 MVC 注册表；缺失及歧义处理器仍拒绝。现有控制器撤登记测试应继续运行。
- 修复两处测试对已移除配置方法 `SchedulingDelegationConfiguration.schedulingExecutionMetadata()` 的调用，改从唯一 Scheduling provider 读取对应模块，不复制执行点清单。

## 清理与边界

删除集中目录源码和空Workflow配置类，并清除对应增量编译残留；退休守卫通过。10个provider清单见 `provider-manifest.tsv`。必要的79份Metadata仍承担独立执行契约，不为消除命名而删除或改名；本轮消除的是集中兜底和80个重复Spring注册入口。

本机实际tiny_web服务器标识前后相同，角色权限940条、账号18条保持不变，发布epoch仍15；见before/after-database.tsv。没有新增测试资源，无业务补偿清理项。

实际验收覆盖资源管理只读链路，不宣称已重跑全部内部/异步业务；其对象鉴权与显式拒绝通过本轮自动化回归。独立编号完整类型加载已测，独立服务真实启动不在本次验收范围。规则构建与校验、退休守卫、定向diff格式检查均通过。
