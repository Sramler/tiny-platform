# 四模式调度授权验收示例

本示例验证调度任务、实例和日志的业务权限及对象数据范围，不宣称验证客户订单、财务单据等业务数据行权限。后者必须由实际业务 Handler 继续执行对象鉴权。

## 示例内容

`src/main/resources/scheduling-demo/authorization-cases.json` 提供 BEAN、HTTP、GRPC、SHELL 各同步/异步两种任务定义。所有任务输入17和25，最终结果必须为42；异步先受理再回调，不把HTTP 200或ACCEPTED当SUCCESS。

- BEAN：本进程固定计算。
- HTTP：127.0.0.1固定任务服务，随机端口和服务凭据。
- GRPC：真实回环HTTP/2与Protobuf任务协议。
- SHELL：本机固定白名单sum.sh进程，不接受用户命令。这是Shell模式示例，**不是远程SSH部署验收**；生产SSH适配另需真实受控目标。

现有示例仅允许PLATFORM。跨租户拒绝是负向测试，不把它改成租户开放来让测试通过。普通Handler声明查询/取消，不声明暂停/恢复/强制终止；这些按钮应不可用，不能借普通cancel声称三项控制已验证。

## 准备可审阅任务草稿

在仓库根运行：

```sh
python3 examples/scheduling-handler/prepare-authorization-cases.py \
  --run-id review20261105 --output /private/tmp/scheduling-auth-review20261105
```

生成A/B两组共16份正式`POST /platform/scheduling/tasks`命令，附清单。脚本不登录、不发请求、不授予权限。所有任务默认禁用，NONE、自动调度关闭、无执行期限、无重试；目录必须不存在，防止覆盖上轮回执。正式接口创建后记录返回ID/修订，再按需手动启用；修改和删除须读取当前修订，不能复用模板伪造修订。

## 业务权限与对象范围验收

使用专用测试角色/主体，全部经正式授权与必要独立审批，不修改管理员授权。先选功能，再配置对象范围；不要将Handler模式当权限或把任务参数owner当可信主体。

|场景|期望与必须保存的证据|
|---|---|
|仅查看A组|列表/详情只返回获准任务；不能执行或修改；直接调用写接口也拒绝|
|编辑A组|读取和保存使用该功能定义；B组拒绝；把A的code改为B组编码也拒绝，原修订不变|
|执行A组|A组四模式执行后结果42，实例/账本/日志一致；B组不产生实例、派发或远端作业|
|直接替换任务/实例ID|请求者无法读取或控制B组实例及日志，不靠隐藏按钮作为证明|
|撤销执行权|保留旧Cookie和旧准备请求，再提交拒绝；独立查看仍正常。已受理异步执行按原始委托和当前来源重新校验，不刷新认证时间|
|跨作用域|同ID切换TENANT不得访问PLATFORM测试任务，不伪造租户成员或替换tenant_id|
|明确配置二次验证|428后草稿保留；验证后仍需手动提交；关闭配置后不附加隐式TOTP期限|
|重复提交/过期修订|重复commandId不新增副作用；过期修订拒绝且不部分修改|
|不支持的控制|普通示例不显示可用暂停/恢复/终止；直接调用仍拒绝，不冒充完整控制协议|

数据条件必须按真实动作事实配置：任务读取暴露id/code/executor等；定义写入提供currentCode/proposedCode等前后值；实例/日志使用实际taskId/instance对象事实。不能把一份RESOURCE.code表达式机械复制到所有动作，也不能把不知道的属性按true处理。不同动作关联同一A组实际ID集合，由正式功能定义与授予范围裁决，不合并不同来源扩大范围。

运行证据至少包含当前主体/作用域、任务与实例ID、动作、授权来源版本、请求/trace、HTTP状态、前后修订、最终结果、拒绝后无新派发、清理回读。模板不是授权策略，不会自动保存角色权限。

## 构建、启用与回收边界

已有四模式实现由Maven `scheduling-handler-examples` profile进入制品，运行还需`dev,job-handler-demo`和`tiny.scheduling.demo.enabled=true`，prod/production排除。应集成到原dev后端，不能另起替代平台服务；原运行方式不受模板生成影响。

传输验证（不连接数据库、不代表PBAC完整验收）：

```sh
JOB_HANDLER_DEMO_TEST=1 mvn -o -Pscheduling-handler-examples \
  -pl examples/scheduling-handler -am \
  -Dtest=JobHandlerDemoRuntimeTest,JobHandlerDemoConfigurationTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

正式任务删除当前拒绝已有实例、历史或图引用的任务。本轮用户已明确批准：`review20261105` 的A/B两组共16个专用任务，验收后通过正式更新接口停用，保留执行历史供复核；不再要求删除有历史引用的任务。必须逐项记录任务ID、最终禁用状态和实例ID，不能将保留历史记为零残留。 不运行历史`verify-job-handler-demo.mjs`的直接SQL删除路径，不删除审计/账本来释放执行互斥。未执行的草稿可通过正式DELETE清理；已执行的任务只允许按批准的保留/归档方案停用并保留历史，关闭示例前先确认有限作业全部终结。

## 当前验证状态

2026-11-05：真实回环/固定进程与示例开关4项测试通过，覆盖8种组合、异步最终结果、失败、取消和错误服务凭据。日志`/private/tmp/scheduling-four-mode-example-tests.log`。没有因此给角色加权、启用宿主示例profile或派发任务。宿主正式授权、数据范围、撤权及回收仍须按上表完成，不能称整体交付验收通过。

`SchedulingAuthorizationExamplesTest` 已通过实际 `SchedulingTaskDefinition.parse` 校验8份模板及禁用/无自动调度/无期限约束；对应reactor BUILD SUCCESS，日志`/private/tmp/scheduling-auth-example-contract-test.log`。生成器已产出 `/private/tmp/scheduling-auth-review20261105` 的16份A/B命令，无HTTP写入、无角色授权变更。

## 本轮真实执行更新

16任务已创建并最终停用，历史保留。六种组合已获得SUCCESS/42的正式回读；两种异步组合存在早停验收后的收尾缺口，不能宣称全部通过。详见[当前真实验收状态](../../docs/acceptance/authorization-product-review-20261105/all-actions/scheduling-four-mode-status.md)。上述“未派发”为准备阶段历史状态，以本段及验收记录为准。
