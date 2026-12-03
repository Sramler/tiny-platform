# 集群只读面板 Headlamp

独立部署到 `headlamp` 命名空间，standard / standard_extend 共用。不修改业务应用、数据库或 Session；不需要 Helm。

```sh
sh deploy/headlamp/headlamp.sh deploy
sh deploy/headlamp/headlamp.sh status
sh deploy/headlamp/headlamp.sh access
```

访问 http://localhost:18080 。访问命令需保持运行，Ctrl+C 停止转发；节点重启后必要时重新运行。

另开终端获取短期登录令牌，复制到面板登录框：

```sh
sh deploy/headlamp/headlamp.sh token
```

令牌请求有效期 1 小时，过期后重新生成。令牌是凭证，不提交 Git、不粘贴到聊天、不存入文档；不创建长期 Secret token。

## 权限与网络边界

- 只读节点、Pod、日志、工作负载、Service、事件、存储及网络资源。
- 不允许读取 Secret/ConfigMap，不允许写资源、容器 exec、删除 Pod 或修改 RBAC。
- 部分页面显示权限不足是刻意限制，不应通过 cluster-admin 消除。
- 运行 ServiceAccount 不绑定业务读取权限，viewer 专供登录。
- ClusterIP 无外网端口；NetworkPolicy 拒绝普通 Pod 入站，仅使用回环地址的 kubectl port-forward。HTTP 仅用于本机回环，不适用于远程开放；若需远程访问须另行配置可信 TLS 和认证。
- 日志及 Pod 配置仍可能包含业务敏感信息，只读令牌也应妥善保管。
- 未安装 metrics-server；资源实时用量面板是否可用取决于已有 Metrics API。

镜像固定为 `ghcr.io/headlamp-k8s/headlamp:v0.45.0`，单副本，CPU 请求 50m/上限 500m，内存请求 128Mi/上限 512Mi。不安装额外插件或遥测采集器。

参考：https://headlamp.dev/docs/latest/installation/in-cluster/
