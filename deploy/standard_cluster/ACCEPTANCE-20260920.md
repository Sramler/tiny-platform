# standard_cluster 两节点场景验收（2026-09-20）

> 本文保留初次验收事实。随后已实施网关健康策略优化，当前配置和复测结果见 [FAILOVER-20260920.md](FAILOVER-20260920.md)，不要将下文49秒窗口当作优化后的当前结果。

## 最终运行态

- A `tiny-aio`：192.168.64.2，4 CPU/6 GiB；B `tiny-worker-01`：192.168.64.4，2 CPU/4 GiB。
- 两节点 Ready，Linux 7.2.6、Kubernetes 1.37.0、containerd 2.3.4。
- Pod `tiny-platform-dffcf6df6-wzqdf` 在 A；`tiny-platform-dffcf6df6-99fpp` 在 B；各 1/1 Ready。
- 镜像均 `tiny-platform-app:local-20260914-chain-1`，运行 imageID 均 `sha256:c6703fab78993f1a0244063ec6dfbb600832d3616ae85f03aa583a4674330a4a`。本次未构建新镜像，未部署工作区业务源码修改。
- MySQL 仍在 A，数据未迁移/重建。Envoy 通过 EnvoyProxy nodeSelector 固定 A；入口仍为 `https://192.168.64.2:30443/`。
- metrics-server 固定 A，两节点指标可查；两段 TLS 校验保留。Worker kubelet 使用原公开 CA 链纳入信任，不复制私钥。

## 网络

1. 原 IPIP：BGP 邻接建立，但隧道接收为 0，Worker DNS 超时。首次失败阶段不计通过。
2. 用户批准后切 VXLAN Always、IPIP Never、MTU 1230；Calico DaemonSet rollout 通过。
3. B 上专用非 root Pod：DNS FQDN 解析 MySQL Service 为 10.102.41.228；TCP3306允许。
4. 移除 `access=mysql` 标签，等待策略传播后直接访问该 IP 的3306超时，拒绝通过；不以 DNS 故障替代拒绝断言。
5. 网关返回 8 次 8303 字节菜单 JSON 均200；应用在 B 正常通过共享数据库启动。Worker 重启后 VXLAN RX/TX 均增长、无接口错误丢包。
6. 临时网络 Pod 已删除，NetworkPolicy 未放宽。

## 登录与滚动

- Playwright CLI + 真实 Chrome，专用平台账号 e2e_admin，密码 → TOTP → `/`；用户1301。
- 同一浏览器连续请求 `/sys/users/current`，不注入会话、不自动重试请求。执行同镜像 rollout restart。
- 04:23:07Z 起共207次请求：全部200、身份漂移0、最高501ms。
- 两节点日志都记录该身份成功请求：B trace `661ffd3da720463ba46bc56d59bfe904`；A trace `28e962cb65d14c31b4f60381414e996a`。
- 这是同镜像重启，不是跨版本 Session/数据库兼容性结论。
- 租户 e2e_bind_user（1302，租户1）按允许的可选 TOTP 跳过进入 bootstrap，真实调度 API 正常；不宣称完整租户前端初始化完成。
- 缺 CSRF 的触发 POST 返回403；携带租户2上下文的查询返回403。

## 任务协调

专用任务706、标识 `cluster-20260920-54a79b91`，delayTaskExecutor/1000ms，WAIT、ROUND、maxRetry0、autoScheduleEnabled=false；没有外部业务副作用。

- 同幂等键并发8次：1次200、7次409；再以不同键触发3次，均200。
- 实例764–767均SUCCESS/attempt1；worker-3a708b27 与 worker-895ac8b6 各执行两次。
- 每个实例各一次 DISPATCHED/EXECUTION_STARTED/RESULT/COMPLETED；4条执行历史；执行区间重叠对数0。
- 执行耗时1032/1041/1026/1041ms。
- 精确清理实例、历史、日志、handler、route后，通过正常API删除任务200；本次审计2502–2507精确清理。任务/参数/实例/历史/日志/handler/route/调度审计残留均0。
- 登录/HTTP安全审计保留；没有删除既有业务任务或账号。以上不能证明任意外部副作用 exactly-once。

## Worker 停止/恢复

- 04:27:15Z 执行 `container stop --time 0 tiny-worker-01`，不是先 drain 的计划维护。
- 持续认证采样共211次，其中9次失败，其他202次200；无登录身份变化。
- 首个失败完成时间04:27:21.488Z，最后失败04:28:03.406Z；其后04:28:03.739Z恢复连续成功。相对停止命令约49秒。
- 失败包括5秒客户端超时和网关非JSON错误；初始采样器将JSON解析失败也记status0，因此不能据此给出精确HTTP状态码分布。
- 节点 NotReady/后端摘除后，A持续服务。04:28:22Z恢复B，节点与应用恢复Ready，Session不需要重新登录。
- 固定MAC仍为 f2:ce:0f:96:ee:b1，但DHCP由.3变为.4。Calico与kubelet恢复，原metrics hostAliases失效；执行metrics.sh刷新后两节点指标恢复。worker.sh start现已包含刷新步骤（组合脚本本身未再做第二次完整重启演练）。
- 未等待长时间驱逐/自动重调度；未在任务执行中杀节点。此次恢复不能外推到这两类场景。

## 证据与限制

本机忽略目录 `.local/authenticated-rollout.txt`、`.local/worker-fault.txt` 保存请求时间/状态/延迟，不含Cookie。脚本通过sh语法检查、补丁服务端dry-run；verify.sh通过。

结论：两节点部署及上述基础场景已完成，**不是突发故障无感，也不是完整生产高可用认证**。A上的MySQL、控制面、单入口以及共同Mac仍是单点。故障检测/网关快速剔除、执行中任务恢复、长期失联重调度、跨版本升级需要独立推进。
