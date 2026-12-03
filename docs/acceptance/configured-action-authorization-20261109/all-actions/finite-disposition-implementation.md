# 916 / 920 独立行政处置与有限审批

更新：2026-11-10。513/514 已经真实 SpringLiquibase 执行，定向门禁通过。916/920 的正式有限处置及幂等重放已通过真实Session验收；两轮临时分配和来源均已撤销清空，专用角色均停用。恢复沿用原绝对截止 **2026-11-10 01:19:39 Asia/Shanghai（2026-11-09T17:19:39Z）**，于01:05:08完成清理，没有重启或延长30分钟窗口。原结果、租约及执行占用保留，不构成物理退出证明。

## 已实现的授权边界

独立行政动作是 `platform:scheduling:result:discard`（TENANT 对应独立动作），资源类型为 `scheduling-handler-control`，不复用物理 TERMINATE。用户批准的来源仅限主体1481、PLATFORM；独立审批人为3289。原生条件同时限定 `SUBJECT.id="1481"`、`RESOURCE.instanceId∈{"916","920"}`、`attemptNo="1"`、`executionEpoch="1"`、`proposedState="RESULT_DISCARDED_ISOLATED"`。这些事实均为 TEXT。

POST `/scheduling/execution-log/{instanceId}/control` 使用 `action="DISCARD_RESULT"`、`resultDisposition="DISCARD_AND_ISOLATE"`，并提交 commandId、原因及固定对象的版本、attempt、epoch、协调修订和结果摘要。服务端锁定原实例、结果和租约，执行当前原始凭据、独立来源、最终对象 PEP、CAS 与提交前有效期复核。重放也重新检查当前权限。

处置只保存不可变回执，并设置 `BLOCKED / RESULT_DISCARDED_OCCUPANCY_RETAINED`。原结果不被接受或消费，原实例状态不改为 SUCCESS/CANCELLED；不确认物理退出、不释放 `execution_active`、不推进下游或启用任务。PAUSE/RESUME/TERMINATE 仍走独立物理控制协议，旧无 chainId 来源的 UNKNOWN 语义不变。

本次未增加读取权限或导航，未修改既有角色1040的调度展示选择，不改账号或认证因子。展示定义存在不等于调度按钮可达；目前分别记录正式审批页面与处置 HTTP，**不宣称调度处置按钮已完成真实交互验收**。

## 513 / 514 与实际启动

[513迁移](../../../../tiny-platform-boot/src/main/resources/db/changelog/513-scheduling-result-discard-configuration.yaml)保留原409个定义和523个执行映射，增加两个独立动作及两个执行点，当前为411个定义、525个执行点。共享HTTP binding184增加 DISCARD_RESULT 分支；六份API载体保留原三组物理控制要求并增加独立行政组，原主引用、requirement ID、分组和否定不变。新展示定义为9895/9896，平台permission为22194；定义和载体迁移没有授予角色权限。

[514迁移](../../../../tiny-platform-boot/src/main/resources/db/changelog/514-platform-role-assignment-request-expiry.yaml)新增不可变 `requested_end_time`。正式申请使用带 offset/UTC 的 `requestedEndTime`，按存储时区持久化，预检摘要及审批报告绑定同一绝对期限。批准仅将原值写入 `role_assignment.end_time`，审批人不能改期；过去时间、REVOKE夹带期限、已有有限角色续期和提交前过期均拒绝。历史null保留原语义。既有授权来源版本触发器、期限读取及执行围栏继续生效。

[真实迁移回读](finite-migration-readback.json)：原 dev PID5335，于00:38:44执行513/514，00:39:03完成启动；Liquibase共595个变更集。操作配置 revision5→6，当前摘要 `72165a302e917ec45bc0ca1d8ccde681835f45e3adb8cdf130f266e84da38181`，策略epoch17不变。513不可变回执SHA为 `4b40209a4aea971ce602d198cd0669ad0bbaa58730c4a6230c1d35b1842dbbdf`。此PID是迁移执行截点，后续修复重启应引用各自回执。

[迁移后的只读契约扫描](full-entry-contract-after-513.json)：525个installed执行点、456个已审查执行点；1607条启用API行中，1585条REVIEWED、2条认证协议、20条非运行模板，invalid和unreviewed均0。登记和静态审查不代替全部真实生命周期验收。

## 已通过的验证

[最终定向测试回执](finite-final-test-receipt.json)记录后端114项、11个测试类，失败/错误/跳过均0；前端83项，包括审批页面29、审批API6、调度48，类型检查通过。前后批次存在重叠，不与历史154/108/423等结果累加。

另外，513真实MySQL回滚IT执行生产迁移DML后回滚，23张配置/载体/保护表行摘要回读相等；没有建库、DDL或真实库故障注入。该回滚验证与后续513/514真实Spring启动分开记账；不声称AUTO_INCREMENT号段回退。

Controller的7项测试采用明确MVC/安全依赖和真实TinyAuthorizationManager，业务服务为mock，验证HTTP准入与DTO；不能据此声称真实持久审计通过。实际独立审批、幂等和撤销证据由下面两份正式Session journal提供。首轮409缺陷是生产NON_NULL序列化省略可空字段后，重放比较误将缺省节点与null判为不同；修复只容许明确可空字段的缺省/null等价，必要字段缺失和任何非空漂移仍拒绝。修复重启后的真实重放通过；不将此前114项写成修复后的新增测试数量。

## 首轮正式操作与清理

[首轮journal](finite-disposition-20261110004937_A6F6CB58.json) SHA-256：`5443961e7b1300d14e5802cb52e51e5c1760206d3b9b49a92fd759e4c45967d6`。

- 00:49:39确定原截止01:19:39。新角色4201、来源绑定52214、分配4262；GRANT申请31经3289独立批准APPLIED，服务端分配结束时间与申请完全一致。前置无权调用916/920均403。
- 00:49:40，916以命令 `895febf7-06bb-46ee-a70f-66c3260331ac` 返回200，生成处置回执3，协调修订759→760；原结果摘要保持，执行占用仍为true。
- 相同完整请求立即重放返回409，首轮因此中止，`passed=false`。920未进入正向处置，不能写为两条完成或幂等已通过。
- REVOKE申请32于00:49:42由3289批准APPLIED；随后清空该来源并停用角色。00:49:44数据库与HTTP回读确认本轮分配、permission binding、source、导航及待审批申请均为0，角色enabled=false，既有保护记录保持；`cleanupComplete=true`。
- 同一管理员Session仍可GET本人200，但已不含处置动作；重放916原请求为403。撤销不依赖退出登录。原审计和处置回执保留。

## 固定原期限的恢复结果

[恢复journal](finite-disposition-20261110010459_7A8ABAB7.json) SHA-256：`1d4c5c4ea7bdfafe3ff0f0fa67e86e24afd959389358b501316d153358c171fe`，最终 `passed=true`、`cleanupComplete=true`。它绑定首轮journal原摘要、原截止和916原完整请求，`renewed=false`；所有写请求均在原截止前发出。

- 新角色4202、来源52215、分配4263；GRANT申请33由1481提出、3289独立批准APPLIED。来源条件与首轮JSON逐值相等，仍只有指定主体、两实例、固定attempt/epoch及行政处置动作；没有新增读取、导航、继承或账号变更。服务端开始时间01:05:03，结束时间仍为01:19:39，预检、申请、批准及数据库回读一致。
- 916仅重放命令 `895febf7-06bb-46ee-a70f-66c3260331ac` 的原完整payload：expectedVersion仍为`"0"`、expectedReconcileRevision仍为`"759"`，其余原因、模式、代次和结果摘要也完全相同。两次返回200，仍为回执3；没有916新命令，协调修订保持760，原回执摘要 `0bf46688ea6600e9a031e984c3a78cafc70b93b779a97e77bb8937c694596133` 不变。
- 920核对原结果后，以新命令 `b793b983-5c4f-4639-846f-2bb598d8a92c`、expectedVersion`"0"`、expectedReconcileRevision`"762"`执行，随后原请求重放；两次均200、同为回执4，协调修订762→763。每个实例的处置回执、control记录和RESULT_DISCARDED日志均恰好1条。
- 首轮基线、恢复前和恢复后逐值核对：实例916/920、任务860/864、attempt1、epoch1、实例RUNNING、执行phase SUCCESS、executionActive=1、consumed=0、localExited=1均不变；inputDigest、resultDigest、leaseDigest、callbackDigest均不变。原有localExited=1不是本次新确认的物理退出。最终协调状态均为 `BLOCKED / RESULT_DISCARDED_OCCUPANCY_RETAINED`，nextRetry为null。916结果摘要仍为 `de48dda6da82287eef686f19e0cf56c7a20b9a90e9527adb2f4f99b6652ed434`；920仍为 `2b5c08207b857a9db4d63d56293f726123b9713f0bac628102eecf251fbd1da6`。
- REVOKE申请34由3289独立批准APPLIED，随后清空来源52215并停用4202。01:05:08服务端回读确认分配、permission binding、source、导航、继承和待审批申请均0，角色enabled=false；本轮1544条既有保护记录核验不变。旧4201/52214在恢复前后均保持停用及清空，未复活旧分配4262。两轮审批与不可变业务回执保留。
- 清理后同一1481 Session读取本人仍200、已无处置动作，重放916和920各返回403。最终无pending申请、无inflight请求、无cleanupErrors；撤销生效不依赖退出登录。

[执行脚本](execute-finite-disposition.py)恢复入口要求同时提供 `--resume-journal`、`--original-deadline`、`--original-journal-sha256`，CLI拒绝裸 `--execute` 重开窗口；新增角色、来源、GRANT申请/批准及处置写入口再次检查原期限。撤销、取消、清空和停用不被过期阻断；清理后的拒绝证明仅允许原已尝试请求并强制期待403。脚本24项离线回归与上述真实Session运行分开记账。

本次已在截止前完成正式撤销，没有扩展role-only REVOKE语义，也没有等待自然到期作为撤销证明。上述完成结论限于指定两实例的行政处置、当前权限重放和来源清理，不扩展为物理终止、占用释放或全部调度生命周期完成。

最终独立只读复查见[9项检查](finite-disposition-final-readback.json)，审批页面[最终截图](../../../../output/playwright/finite-approval-final-cleanup-20261110.png)。一次性执行入口已永久退休：无论CLI或直接Run，确认完成journal原SHA后均拒绝再次执行；完成文件缺失或漂移也拒绝，保留离线prepare。退休版29项离线回归通过，[回执](finite-disposition-final-evidence.json)记录执行版与退休版脚本摘要。
