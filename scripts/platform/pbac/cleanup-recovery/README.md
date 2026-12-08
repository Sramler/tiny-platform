# 本机后台清理诊断恢复

这是独立离线维护CLI，不注册HTTP，不启动应用，不新增授权，不执行物理清理，不恢复业务委托。只针对指定generation/revision/cleanupRevision/physicalOwner/epoch把当前BLOCKED清理诊断恢复READY；现有demo-generator凭据及当前技术来源PEP仍必须允许。

入口：`CleanupRecoveryMaintenanceCli`，九个参数与现有本机维护契约一致：

```
repo intent freeze original-command runtime-manifest transport plan rollback-evidence output
```

模式仅`VERIFY_RECOVERY`、`APPLY_RECOVERY`。intent kind为`NATIVE_DEMO_CLEANUP_RECOVERY_TICKET`，须approved、ticket、approvedPlanSha256、真实binding、runtimeSha256、registryVersion、originalCommandSha256、repositoryPath、storedTimeZone、transportSha256；另绑定`originalWorkingDirectory`、`devProfileSha256`、`devConfigurationSha256`。APPLY额外绑定rollbackEvidenceSha256。

plan只接受commandId、generationId、generationRevision、cleanupRevision、physicalOwner、physicalEpoch。不得包含principal或credential。

凭据固定从原dev命令唯一classpath的application-dev.yaml → `optional:file:./.local/dev/application.yaml`解析，后者必须0600且摘要匹配。原命令dev profile、原cwd、实际导入链、资源摘要全部绑定；拒绝额外配置位置、环境覆盖、占位符和任意secret。值不输出。 本机存在额外的 `config/application-dev.properties` 时，票据必须绑定其摘要，文件只允许编号 gRPC 和对应监听配置。文件新增、缺失、摘要漂移或出现其他键均拒绝。

沿用现有LocalHumanGovernanceFence与ReviewedHumanGovernanceRuntime：实际OS操作者/hostUUID、全写入入口与端口、全服务器连接排空、禁用DB events、真实库/serverUUID、完整classpath/Java摘要、当前策略版本及提交前复核。不得改冻结的人类治理工具。

真实适配器使用同一SingleConnectionDataSource、JpaTransactionManager、受管EntityManager及MANDATORY的CleanupRecoveryAudit。技术PEP与CAS、528不可变回执及审计共用事务。VERIFY执行完整body回滚，并独立核对涉及表的行内容摘要；APPLY仅接受相同计划、运行态、目标与未漂移数据的VERIFY回执。失败不自动重试；先读取原command回执核实。

本目录仅完成源码准备及纯检查，不代表真实维护VERIFY/APPLY通过。正式验证必须在停写排空、528真实迁移及明确审核范围满足后执行。没有有效技术来源时拒绝，不能用维护身份代替工作负载业务授权。

同步或异步导出任务的保留恢复使用同一维护入口，票据类型为 `NATIVE_EXPORT_RETENTION_RECOVERY_TICKET`。计划须绑定 `commandId`、`jobId`、当前 `status`、`delegationId`、`inputHash`、`leaseOwner`、`leaseToken` 和 `retentionRevision`。世代和修订用十进制字符串。实际凭据取自已冻结的 dev 配置中登记的 `export-worker`。

先执行 `VERIFY_RECOVERY` 并保留绑定本计划的完整回滚证据，再按既有审批票据执行 `APPLY_RECOVERY`。恢复复用当前获批工作负载对该任务及阶段的技术授权。成功仅解除保留阶段诊断并写不可变回执，后续物理处置仍走正式调度，不恢复导出派发或延长原委托。
