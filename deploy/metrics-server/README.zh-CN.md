# 集群资源指标

安装官方 metrics-server v0.9.0，单副本，提供节点和 Pod 的 CPU、内存指标。不安装 Helm、Prometheus，不启用 HPA，不修改应用与 MySQL。

## 使用

在仓库根目录执行：

```sh
sh deploy/metrics-server/metrics-server.sh install
sh deploy/metrics-server/metrics-server.sh status
```

Headlamp 现有 viewer 角色已有指标只读权限；刷新面板即可查看。此组件不存储长期历史，不等于监控告警系统。

## 本地适配与安全

- 官方清单固定版本下载并缓存在 `.local/components.yaml`，来源：https://github.com/kubernetes-sigs/metrics-server/releases/tag/v0.9.0 。
- 当前 kubelet 证书仅含 DNS `tiny-aio`，使用其现有公开证书链内的 CA，并以 Hostname 访问；hostAliases 从节点 InternalIP 生成。不使用 `--kubelet-insecure-tls`。
- 聚合 API 使用独立自签名服务证书与显式 `caBundle`，覆盖官方清单的 `insecureSkipTLSVerify: true`，保留证书校验。
- 服务私钥仅在 `.local/`（Git 忽略）及 Kubernetes Secret 中；不复制节点私钥。证书有效期一年，安装时检查至少还有一天有效期。尚未配置自动轮换；到期前需受控生成新证书并重新安装。
- 此脚本仅适配当前单节点 `tiny-aio`。节点 IP 或 kubelet CA 改变后重新运行 install；更换节点或扩为多节点时需重新设计节点证书信任与解析，不能直接照搬。
- 资源请求沿用官方 100m CPU / 200Mi 内存；并非实际固定占用。

## 验收记录（2026-09-08）

- Deployment 1/1 Ready；APIService Available=True。
- `kubectl top nodes`、`kubectl top pods -A` 已返回真实指标。
- 首次采样 metrics-server 自身约 11m CPU、17Mi 内存（瞬时值）。
- Headlamp viewer 指标读取权限已确认；不新增写权限或 Secret 读取权限。

## 卸载 / 回滚

以下命令只删除本目录安装的指标资源，不删除 namespace、节点、业务或数据库；指标与基于指标的功能会停止。

```sh
kubectl --kubeconfig deploy/standard/.local/kubeconfig delete -k deploy/metrics-server/.local
```

多次更换证书产生的旧哈希 ConfigMap/Secret 不会自动清理；确认无 Pod 引用后再按确切名称清理。
