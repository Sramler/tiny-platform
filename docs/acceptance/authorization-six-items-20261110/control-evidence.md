# 控制节点拒绝收敛：冻结证据

当前调度回归去重 **64 项通过，0 失败/错误/跳过**。20:48:07 组合门禁 106 项中调度为 58 项；20:54:52 最后受影响门禁 35 项重复其中 29 项，新增取消 3 项与正文当前读 3 项。精确报告、用例及冻结源码 SHA-256 见 [control-evidence.json](control-evidence.json)，精简日志见 [组合门禁](control-tests-combined.log)、[最终门禁](control-tests-final.log)。工作区含未提交修改，不能以记录中的 Git HEAD 代替逐文件摘要。实例详情 UI 7 项通过，type-check exit 0。

关键行为：节点事务完整回滚后独立记录精确技术诊断；其他分支继续推进，扫描游标避免前页占满。父运行状态世代区分普通推进与已有子链清理，正常 BLOCKED 不被清理流程复活。取消只涉及精确 child run 下未开始、无物理占用、无 handler、无 childRun 的固定控制节点，先逐对象重验原委托；任一子对象或父最终校验拒绝均完整回滚。已完成历史保持。正文在当前对象 PEP 后按相同精确 ID 当前锁定读取。

**组件证据不等于实库验收。** Spring 事务生命周期为真实实现，SQL、repository、工作负载和部分授权边界为测试替身。迁移测试验证 DDL 契约，尚不能证明 MySQL trigger 执行。真实新运行 BLOCKED/恢复/CAS 的有效工作负载及有限授权前置仍见 [dispatch-plan.md](dispatch-plan.md)。原委托失效或 run 已取消时继续强拒绝，不通过技术诊断代替行政处置，更不据此宣称释放物理占用。

## 原 dev 启动后的最小只读核验

以下清单由主任务执行；本证据归档未连接数据库。先确认原 dev 的数据库、服务器 UUID 与本轮已记录部署一致，随后核对原应用 SpringLiquibase 日志成功加载 517、518，不使用替代服务或建删库。

```sql
SELECT DATABASE() AS database_name, @@server_uuid AS server_uuid, @@version AS server_version;
SELECT ID, AUTHOR, FILENAME, DATEEXECUTED, ORDEREXECUTED, EXECTYPE
FROM DATABASECHANGELOG
WHERE ID = '518-scheduling-control-cleanup-diagnostics';
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'scheduling_chain_run'
  AND COLUMN_NAME = 'control_state_revision';
SHOW CREATE TABLE scheduling_control_cleanup_diagnostic;
SELECT TRIGGER_NAME, EVENT_MANIPULATION, ACTION_TIMING, ACTION_STATEMENT
FROM information_schema.TRIGGERS
WHERE TRIGGER_SCHEMA = DATABASE()
  AND EVENT_OBJECT_TABLE = 'scheduling_chain_run'
  AND TRIGGER_NAME = 'scheduling_run_control_state_revision_bu';
```

预期：518 仅一条 EXECUTED 记录；世代列 BIGINT NOT NULL DEFAULT 0；清理表主键为 `(instance_id,parent_state_revision)`，限定 READY/RETRY/BLOCKED/DONE；BEFORE UPDATE trigger 仅当 `OLD.status` 与 `NEW.status` 不同才加一，同状态保留旧值，不写 `lock_version`、dispatch、结果、占用或授权。DDL 本身无业务更新、诊断重置或启动操作。

只读元数据可证明部署结构，不能证明实际触发行为。若需行为验证，必须另用新专用对象及明确事务回滚验证“同状态元数据更新不变、状态变更加一、旧清理世代 CAS 为 0”，保留审计基线；不可更新历史运行，不向 tiny_web 注入故障。本次归档未执行这些写入。启动后页面/API 可读性和新后台运行结果另归档，不外推自上述组件测试。
