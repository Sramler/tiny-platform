# 916 / 920 有限处置来源：正式 HTTP 契约只读复查

2026-11-10。只读代码与既有证据复核；未创建角色、申请、来源或回执，未开始计时，未执行 Maven 或写数据库。

结论：**当前正式 HTTP 流程不足以执行已批准的 ≤30 分钟有限来源，应停在写入之前。** 存在两个独立阻断：

1. 普通平台角色申请 DTO 只有 `targetUserId/roleIds/actionType/reason/activationReviewDigest`，不接受有效期；审批最终 `RoleAssignmentSyncService.savePlatformAssignments` 固定 `startTime=now,endTime=null`。普通角色定义也没有有效期。原生条件 DSL 不含时间窗，handler 可用事实没有当前时间；`trustedOriginalVerificationEpochSecond` 是原始认证时间，不能充当不断推进的现在。客户端计时撤销不能构成服务端硬期限。
2. [现有来源只读证据](scheduling-disposition-source-check.json) 中，1481 通过 assignment 4212 / role 1040 / binding 51976 持有同动作来源；其原生条件和激活允许约束都需要 `chainId`，916/920 的真实值为 null。`PolicyDecisionPoint` 对所有当前同动作来源及其激活约束累积 UNKNOWN，最后拒绝；增加一个精确为 TRUE 的来源不会消除原来源的 UNKNOWN。新来源的 `allowPolicies` 虽然为空，也不能改变这一点。不得过滤原来源、伪造 chainId、改 UNKNOWN 语义或复活旧来源。

以下是已经存在的正式契约清单，**不是可立即执行的有限授权方案**。

## 已有最短正式顺序

1. 管理员 1481 的有效 PLATFORM 会话读取本人、角色/权限及实例状态；审批人 3289 使用独立有效 PLATFORM 会话。保持现有 Cookie/CSRF、资格、原始凭据、当前 PBAC 和显式配置的附加验证。
2. `POST /sys/roles` → 201 `{id}`。定义字段：`name,code,description,builtin:false,enabled:true,riskLevel,approvalMode:"ONE_STEP"`。使用新唯一角色，不添加成员、继承或导航；回读为空。风险等级须按实际治理选择，不能为了审批便利降级。
3. `GET /sys/roles/{roleId}/permission-grants/21461`，确认 `revision:"ABSENT"`。21461 当前对应 `platform:scheduling:execution:terminate` / `scheduling-handler-control`；执行前重新确认真实权限及作用域。
4. `PUT /sys/roles/{roleId}/permission-grants/21461`，请求 `{commandId:"UUID",expectedRevision:"ABSENT",conditionDocument:"<序列化 JSON>"}`。该命令原子保存 role_permission、原生条件、来源激活和不可变回执；不要先 PATCH 裸权限再补条件。这个业务动作不支持 `grantLimitsDocument`，也没有 field capability；不要给它传治理上限或字段规则。
5. `POST /platform/role-assignment-requests/precheck`：`{targetUserId:1481,roleIds:[roleId],actionType:"GRANT",reason:"精确对象、处置和期限说明"}` → 204。若 409 带 `roleAssignmentReview`，核对 `canConfirm=true`、目标/角色完全相等、仅预期动作、所有条目 AVAILABLE/CONDITIONAL；读取并确认报告后用原请求加 `activationReviewDigest` 重提。报告不能代替最终对象授权；变化须重新审核。
6. 管理员用同一意图 `POST /platform/role-assignment-requests` → 200 单条申请。审批人 3289 读取该申请后 `POST /platform/role-assignment-requests/{id}/approve`，请求 `{comment:"...",activationReviewDigest?:"..."}`；如再次返回报告，同样重新核对并确认。必须回读 `status:"APPLIED"`、`reviewedBy:3289`。不能使用普通平台角色直写绕过 ONE_STEP。
7. 只有期限和 UNKNOWN 阻断均经正式方案解决后，才可读取两个实例各自最新控制状态，并逐个提交结果放弃。
8. 完成或中止时，先取消本次尚在 PENDING 的申请（`POST /{id}/cancel`）；为已授角色提交 `actionType:"REVOKE"` 申请并由 3289 批准 APPLIED。核实 1481 不再持有该角色，再清空该角色本次 permission source，最后 `PUT /sys/roles/{roleId}` 保存相同定义并 `enabled:false`。保留审计角色与回执，不删除账号或角色、不改不相关来源。

## 对象条件与授予上限

精确业务条件应为下面的原生 JSON（HTTP 字段 `conditionDocument` 是这个对象的 JSON **字符串**）。它只解决主体/对象/处置范围，**并不提供期限**：

```json
{"kind":"all","conditions":[{"kind":"equal","attribute":{"namespace":"SUBJECT","name":"id"},"expected":{"kind":"text","value":"1481"}},{"kind":"any","conditions":[{"kind":"equal","attribute":{"namespace":"RESOURCE","name":"instanceId"},"expected":{"kind":"text","value":"916"}},{"kind":"equal","attribute":{"namespace":"RESOURCE","name":"instanceId"},"expected":{"kind":"text","value":"920"}}]},{"kind":"equal","attribute":{"namespace":"RESOURCE","name":"attemptNo"},"expected":{"kind":"text","value":"1"}},{"kind":"equal","attribute":{"namespace":"RESOURCE","name":"executionEpoch"},"expected":{"kind":"text","value":"1"}},{"kind":"equal","attribute":{"namespace":"RESOURCE","name":"proposedState"},"expected":{"kind":"text","value":"RESULT_DISCARDED_ISOLATED"}}]}
```

全部五个事实键由实际 handler schema 支持，ID/attempt/epoch 是 TEXT，不是整数。不能用 `resource.id` 限实例，因为它是新建 control ID。`proposedState` 必须精确限制，不能仅授宽泛 TERMINATE。

`grantLimitsDocument` 属于独立**授予治理权限**的上限，不是业务使用有效期。`JdbcGrantConditionCommands` 只允许给独立治理动作配置它；新治理来源必须显式选择上限，不能默认 ALL。本次应由现有正式治理来源证明能授予上述精确业务范围，不新增治理权。写入会依次核对独立条件治理、目标角色、逐权限 grant 和上限证明。

清空来源可以使用 `PUT /sys/roles/{roleId}/permission-grants`：`{commandId:"UUID",additions:[],removePermissionIds:["21461"]}`。permissionId/removal ID 必须是规范十进制**字符串**。这里与单权限 PUT 一样走独立正式守卫；不写数据库补偿。若从未增加导航，无需触碰导航配置。

## 处置 HTTP 快照

`GET /scheduling/execution-log/{916|920}/control` 取得新鲜 `version/attemptNo/executionEpoch`、`pendingResult.resultDigest/reconcileRevision/eligible`；两个对象分别用独立 UUID 提交：

```json
{"commandId":"UUID","action":"TERMINATE","expectedVersion":"当前控制版本","reason":"本次明确处置原因","resultDisposition":"DISCARD_AND_ISOLATE","expectedAttempt":"1","expectedExecutionEpoch":"1","expectedReconcileRevision":"最新值","expectedResultDigest":"最新64位sha256"}
```

`POST /scheduling/execution-log/{id}/control` 的以上九个字段必须完整且全为文本。服务端锁定原始结果/实例/租约、校验结果摘要和代次，在执行及提交前重验当前来源/PDP。只保存 `RESULT_DISCARDED_ISOLATED` 回执并阻断后续结果接纳；不消费原结果、不确认物理退出、不释放 execution_active。已有 source 检查里的 reconcileRevision 只是历史观察，不能复用到实际提交。

## 复用入口与定位

- `docs/acceptance/configured-action-authorization-20261109/verify-restricted-carrier.py` 的 `role_definition`、`grant_addition`、`reviewed`、`assignment` 和清理流程可作 DTO/独立审批示例；**不可整体运行**：脚本会创建、登录和清理专用账号，不适用于共享管理员1481。
- `tiny-access-control-web/src/main/java/com/tiny/platform/application/controller/role/` 下的 `RoleController.java`、`GrantConditionController.java`、`PlatformRoleAssignmentRequestController.java`：HTTP 契约。
- `tiny-identity-access-management/src/main/java/com/tiny/platform/infrastructure/auth/role/pbac/JdbcGrantConditionCommands.java:89`：原子来源、CAS、治理上限和回执。
- `tiny-access-control-spring/src/main/java/com/tiny/platform/infrastructure/auth/role/service/RoleAssignmentSyncService.java:234`：普通审批分配固定无结束时间；专用受管治理来源的离线生命周期入口不能转用于本次普通业务授权。
- `tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/domain/pbac/PolicyDecisionPoint.java:69`：UNKNOWN 累积，113行统一拒绝。
- `tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/service/HandlerResultDispositionService.java:220`：实际对象事实与最终 PEP；`tiny-scheduling/tiny-scheduling-runtime/src/main/java/com/tiny/platform/infrastructure/scheduling/controller/HandlerControlController.java:27`：精确请求分支。

本复查不声称有限授权、独立审批、结果处置或撤销已执行。实际两项阻断已向主代理报告，并与独立锁/安全复核一致。
