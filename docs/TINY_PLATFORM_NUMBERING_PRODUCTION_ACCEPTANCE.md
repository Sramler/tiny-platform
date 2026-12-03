# Tiny Numbering 生产验收门禁

## 自动门禁

执行 `tiny-numbering/scripts/verify-production-readiness.sh preprod`。门禁要求两个不同
gRPC 地址共享同一 MySQL，使用两个租户的真实 OAuth2 JWT，在 TLS 下验证匿名拒绝、
跨节点幂等、并发唯一性、租户隔离、30 秒超时、P95 和吞吐阈值，并检查两个节点均
暴露 `tiny_numbering_operational_items`。

默认执行 1000 次操作，P95 不高于 500ms，吞吐不低于 20 ops/s；容量评审应按目标
硬件和业务峰值覆盖这些环境变量，而不是把默认值当作生产 SLO。

## 告警基线

- `outbox_dead > 0`：立即告警；
- `outbox_pending` 连续 5 分钟增长：高优先级告警；
- `expired_reservation_leases > 0` 持续两个扫描周期：节点或数据库延迟告警；
- `regulatory_pending` 超过业务审批 SLA：治理告警；
- gRPC 错误率、P95/P99、连接池等待和 MySQL 锁等待须由平台标准指标联合告警。

## 必须由真实环境提供的证据

执行 `verify-production-readiness.sh production-evidence` 时还必须提供以下只读证据文件：

- `NUMBERING_DR_RESTORE_EVIDENCE`：最近一次备份恢复、哈希链复核、RPO/RTO；
- `NUMBERING_NODE_FAILOVER_EVIDENCE`：杀死一个节点后流量接管、幂等重试和恢复；
- `NUMBERING_ALERT_ROUTING_EVIDENCE`：告警触发、通知、确认和关闭记录；
- `NUMBERING_MTLS_EVIDENCE`：证书链、双向认证拒绝及轮换演练。

本地双节点或模拟测试不能替代生产网络隔离、证书、备份介质及故障演练。证据文件
只用于门禁存在性检查，内容必须进入组织的审计系统复核。
