# 标准版访问架构说明

> 2026-09-20 后续更新：`standard_cluster` 已实施，两节点分别运行一个应用，跨节点网络为 VXLAN。下方 SVG 是实施前的方案图，图中“当前/拟议”标签为历史口径；最新运行态和故障边界以 [两节点验收记录](../../deploy/standard_cluster/ACCEPTANCE-20260920.md) 为准。

![单实例、当前双实例与拟议多节点访问架构](standard-access.svg)

## 如何查看

将同目录的 `standard-access.svg` 拖入 Chrome 或 Safari 即可查看，无需安装插件或编译。Markdown 查看器是否内嵌显示 SVG 取决于查看器支持；如果只显示源码，直接用浏览器打开 SVG。

## 当前与拟议方案

- **standard（基础版，当前未启用）**：一个节点、一个应用实例、一个 MySQL。基础清单为 `replicas: 1`、`strategy: Recreate`，更新时会先停旧实例，存在服务中断。
- **standard_extend（已验收）**：一个 tiny-aio 节点，两个同时服务的应用实例，共用 MySQL。
- **standard_cluster（拟议）**：保留原节点并新增一个 Worker，应用 A、B 分别运行在不同节点；数据库和网关暂留原节点。
- 本图基于 2026-09-20 的配置与验收记录，不是实时状态查询；尚未实施多节点部署。

## standard 的基础访问路径

浏览器 `https://localhost:9443` → 宿主 `kubectl port-forward` → 唯一应用 Pod 的 9443 → MySQL Service 的 3306 → MySQL Pod。

这对应 `deploy/standard/access.sh` 的本地开发访问方式。port-forward 在宿主运行，不是节点内的反向代理；它绑定一个 Pod，Pod 替换后连接可能中断，需要重新建立。图中省略 port-forward 的 Kubernetes API server/kubelet 管理隧道细节，不能把它当作生产网关。

standard 也可以另行接入 Envoy，此时入口路径与扩展版相同，只是后端只有一个应用实例。**网关选择、应用副本数、节点数是三个独立维度**，不是必须一起切换。不要为查看架构图运行 standard/deploy.sh：它可能将当前双实例退回单实例。

## standard_extend / 拟议 standard_cluster 的浏览器请求

1. 浏览器访问 `https://192.168.64.2:30443`，UI 和 API 同源，不直接选择 Pod。
2. 当前 NodePort Service 将请求交给节点上的 Envoy 数据面，映射至 HTTPS 443。Envoy 终止客户端 TLS，清除不可信转发头并设置可信代理信息。
3. HTTPRoute 匹配 `/`，使用 Service `tiny-platform:443` 所关联的 Ready Pod 作为后端。Envoy 通常直接连接选定的 Pod；图中的 Service 是逻辑发现与路由对象，不表示再增加一层代理进程。
4. Envoy 通过经 BackendTLSPolicy 校验的 HTTPS 连接应用 Pod 的 9443 端口。拟议方案中，到实例 B 的这段路径跨节点，依赖 Calico 网络。
5. 应用按请求类型执行 Session、CSRF、权限和租户校验；静态前端资源也由应用提供，无独立 Nginx。需要数据库时通过 MySQL Service 的 3306 端口访问共享数据库。
6. 响应沿原连接返回。后续请求可以落到另一个应用实例；共享 Session 支持认证状态延续，但不等于所有内存状态天然共享。

Envoy Gateway 控制器与 Gateway API 负责管理和下发配置，不是每个业务请求必经的数据代理。在这里的 NodePort / Envoy 访问路径中，Kubernetes API server、etcd 也不转发应用业务请求；不要与前述 port-forward 管理隧道混淆。

## 后台任务的路径

调度 Worker 与浏览器请求独立运行，不经过 Envoy。多个 Worker 通过已有调度状态、幂等和互斥机制协调，共用数据库。此前验收的是正常竞争下无重复执行，不代表外部副作用 exactly-once、节点宕机恢复与重试补偿已通过。

## 多节点前必须补齐

- **加入地址**：现有控制面使用节点上的 `10.255.255.1` loopback 地址。它不能未经路由设计就当作新 Worker 的可达加入地址；必须核对 controlPlaneEndpoint、路由和证书 SAN。
- **网络**：实测跨节点 Pod、Service、DNS、Calico IPIP / MTU 和 NetworkPolicy。
- **调度**：明确副本分散规则、滚动更新 surge 空间，以及节点故障时是否允许两个实例暂时同节点；不能把严格反亲和与自动恢复能力混为一谈。
- **节点身份**：新 Worker 使用独立 MAC、主机名和节点身份，不能复制原 MAC 或控制面的 etcd/证书根盘。
- **数据库**：当前本地 PV 绑定原节点。不能把挂载同一个宿主卷当作 MySQL 多节点高可用方案。

## 仍然存在的单点

- 当前 Envoy 为单副本；`externalTrafficPolicy=Local` 意味着没有本地 Envoy Pod 的 Worker 不自动成为另一个可用 NodePort 入口。多节点时应显式约束网关位置，或另行设计冗余入口。
- Worker B 故障时，A 可能继续服务，但在途请求、任务恢复和恢复时间需要实测。
- 原节点 A 故障时，入口、数据库及控制面同时受影响，B 存活也不代表整个平台可用。
- 两个 Linux 节点在同一台 Mac 上，仍共享宿主与物理磁盘故障风险。

## 依据

- [网关配置](../../deploy/gateway/gateway.yaml)
- [可信代理配置](../../deploy/gateway/app-patch.yaml)
- [应用与 Service 配置](../../deploy/standard/workload.yaml)
- [基础版宿主访问转发](../../deploy/standard/access.sh)
- [双实例验收记录](../../deploy/standard/ACCEPTANCE-20260920.md)

本次仅转换展示格式并补充说明，没有改变任何部署配置。
