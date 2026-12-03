# 固定计划生成验收编排

当前状态：准备工具，尚不能作为完整真实验收通过的证据。没有执行数据库、授权或 HTTP 写入。

`generation_run_plan.py` 默认仅向标准输出写计划及摘要，不生成许可：

```sh
python3 scripts/platform/pbac/workloads/generation_run_plan.py \
  --run-id '<新 UUID>' --starts-at '<含时区的固定开始时间>' --ends-at '<同一窗口截止时间>'
```

新许可须明确绑定该 planSha256；历史三个已执行窗口拒绝复用。计划总窗口最多30分钟，从普通执行授权开始，不从 reserve 或 prepare 重算。审批等待耗尽窗口时停止，不能刷新准备延长。

`generation_run_console.GenerationRun` 使用现有正式 `http_session.Session.call`，调用者注入管理员和独立审批人各自认证会话，不记录密码。构造无网络请求。明确调用一个方法只执行一个阶段，不自动执行下一阶段：

1. 正式普通角色创建/授权/独立审批完成，导入执行角色、分配和审批回执。
2. `reserve(first_date)` 固定一个命令、任务和两行ID，不建立执行预览。
3. 使用 `HumanWorkloadGovernanceMaintenanceCli` 的完整回滚验证和正式提交建立独立治理来源；正式提案/审批建立限定 reservation IDs 的服务来源。
4. 导入治理与服务回执；`first_prepare()` 按当前身份、来源和安全配置取得第一次预览。
5. 人工检查后 `commit()`；正常响应202。计划期限限制提交，不限制原有限执行委托期限。
6. `generation_status()` / `read_generated_row()` 回读；PUBLISHED 后逐行 `prepare_row_delete()`、手动 `commit_row_delete()`。
7. `revoke_source()` 精确 sourceId/generation/current revision，随后原执行分配正式撤销，最后离线治理精确撤销及角色清理。

每次写前先保存原请求和 UNKNOWN。超时或不匹配2xx不能重放；reserve/prepare未知仅 `read_reservation()` 查询原命令。`resume()`保留原窗口和请求。

## 尚未完成的执行边界

- 外部回执导入只校验结构，不代替独立读取真实回执、精确授予条件与角色空基线的核验。不得凭构造JSON认定治理完成。
- commit未知通过原reservation SUBMITTED及原任务GET恢复；source revoke只认原sourceId/世代的REVOKED回读，换头不作为证明。普通执行分配撤销及离线永久撤销仍使用现有正式工具。
- FAILED/EXPIRED只读等待正式技术清理。当前任务GET的privateRowsRemaining须为规范数字/十进制字符串0才核零；缺失、403、非零均停止并保留记录，不发伪造删除。
- 不应启动新的有限授权窗口，直到以上路径具备完整可执行检查。

纯测试：`python3 -m unittest discover -s scripts/platform/pbac/workloads -p test_generation_run_plan.py -v`（14项）。它们只证明本地固定窗口、许可摘要、未知禁止重放和无构造副作用，不证明真实授权或清理闭环。
