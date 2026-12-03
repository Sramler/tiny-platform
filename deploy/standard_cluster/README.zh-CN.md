# standard_cluster：两节点验证版

## 当前进度（2026-09-20）

- A：`tiny-aio`，192.168.64.2，4 CPU / 6 GiB，保留控制平面、MySQL、Envoy 和一个应用副本。
- B：`tiny-worker-01`，当前 192.168.64.7（DHCP可能变化），2 CPU / 4 GiB，一个应用副本；已通过 kubeadm 加入，节点 Ready。
- 两节点均为 Linux 7.2.6、Kubernetes 1.37.0、containerd 2.3.4。
- Worker 使用独立 MAC、独立 12 GiB 运行时卷；未复制控制平面 rootfs 或私钥。
- 现有镜像通过 ctr 流式导入，没有重新构建应用或迁移数据库。
- Worker 通过 `10.255.255.1/32 via 192.168.64.2` 访问控制平面，保留 CA 校验。A 的 IP 变化时必须同步维护路由。

**已运行两节点双应用副本，基础场景验收见 [验收记录](ACCEPTANCE-20260920.md)。不等同于生产高可用或所有故障场景通过。**

## 网络问题及处理

BGP 邻接建立，跨节点路由存在，但 B 的 tunl0 有发送而 A 没有接收，A 的 IPIP ACCEPT/DROP 规则计数均为 0。Worker 上临时 Pod 的 DNS 请求超时。

首次网络失败时未迁移应用，DNS 失败后进行的拒绝访问测试不计为通过。

用户明确批准后，已切换至内核内置 VXLAN：底层 MTU 1280、隧道 MTU 1230。Calico、跨节点 DNS/MySQL、授权标签移除后的 IP 直连拒绝均通过。应用按发布版本独立计算拓扑分布，避免旧副本都在 A 时新副本全落 B；允许滚动期间 2+1 临时分布。

Worker 故障恢复时，MAC 未变但 DHCP 从 `.3` 变为 `.4`。不能把固定 MAC 当作静态 IP。Calico/节点地址自动恢复；metrics-server 的静态 hostAliases 需要刷新，已纳入 `worker.sh start`。绕过该脚本直接 `container start` 后，应执行 `metrics.sh`。A 地址变化还必须更新控制面路由和入口证书配置，不能自动外推为可无感恢复。

## 文件

- `cluster.conf`：节点资源、固定 MAC、内核位置。
- `worker.sh`：新增 Worker 的 up/start/stop/status/exec；不提供删除数据命令。
- `tiny-worker-network.service`：Worker 共享挂载、控制平面路由和 TCP MSS 配置。
- `90-tiny-k8s.conf`：Worker 转发配置。
- `network.sh apply|rollback`：VXLAN 变更及恢复原 IPIP。rollback 前必须先将应用回迁 A，不能用于维持跨节点服务。
- `app-patch.yaml`：已应用的跨节点调度补丁，保留网关与数据库配置，maxSkew=1、maxSurge=1、按 pod-template-hash 分组。
- `network-check.yaml`：专用非 root 测试 Pod，测试后删除；无凭证、无数据库写入。
- `gateway-patch.yaml`：Envoy 固定 A，保留 externalTrafficPolicy=Local 的原入口。
- `metrics.sh`：验证两个 kubelet 公开证书链、更新 CA bundle 和实时节点地址，将指标服务固定 A；不使用 insecure TLS。
- `deploy.sh`：在已配置的 standard_extend 上启用集群调度，不做镜像构建或数据库迁移。
- `verify.sh`：只读检查内核、节点、每节点一个 Ready 副本、MySQL、指标与入口证书。
- `rollback-app.yaml`：仅回迁应用至 A，保留两副本与滚动策略；不删除 Worker/卷/数据库。
- `backend-traffic-policy.yaml`、`gateway-failover.sh`：已启用的网关健康检查与连接超时策略，不增加自动重试；已接入deploy.sh。
- `observe-failover.sh`、`browser-probe.js`、`summarize-failover.sh`：脱敏故障证据采集与汇总，详见 [网关优化复测](FAILOVER-20260920.md)。

## 日常操作

在仓库根目录执行：

```sh
sh deploy/standard_cluster/verify.sh
sh deploy/standard_cluster/worker.sh status
# 仅在 Worker 已停止时执行；会在节点 Ready 后刷新指标配置
sh deploy/standard_cluster/worker.sh start
```

`worker.sh up` 只创建 Linux VM，不自动加入 Kubernetes。新建节点仍须应用网络/sysctl 配置、设置 containerd SystemdCgroup、导入锁定版本镜像，并通过短时 kubeadm token + CA 公钥校验加入。禁止把当前已加入节点重新 init 或复制 A 的根盘。

回迁应用（会进行滚动更新，不是无操作命令）：

```sh
kubectl --kubeconfig deploy/standard/.local/kubeconfig -n tiny-platform patch deployment tiny-platform --type strategic --patch-file deploy/standard_cluster/rollback-app.yaml
kubectl --kubeconfig deploy/standard/.local/kubeconfig -n tiny-platform rollout status deployment/tiny-platform --timeout=600s
```

确认两个应用均在 A 后，才可停止 Worker；不必回退 VXLAN。不要直接运行 standard/deploy.sh，那会切回单实例及基础配置。

## 场景范围与后续

已验收网络允许/拒绝、两节点副本、真实平台登录、同镜像登录态滚动、正常任务竞争与 Worker 停止/恢复。首次突发故障约49秒；后续网关优化两轮恢复持续成功约3.1/1.9秒，仍有2/3次503，不能称故障零失败。详见 [完整复测](FAILOVER-20260920.md)。

尚未覆盖：执行中任务节点故障/租约与补偿、长时间 Worker 不恢复后的自动重调度、新旧应用版本兼容、完整租户 bootstrap UI、A/数据库/宿主故障。数据库、控制面、入口和 Mac 仍有单点。

这次只扩展基础设施，不启动本地开发服务、不改应用源码、不做数据库迁移。

参考：[kubeadm 安全加入](https://kubernetes.io/docs/reference/setup-tools/kubeadm/kubeadm-join/)、[Calico 封装模式及切换风险](https://docs.tigera.io/calico/latest/networking/configuring/vxlan-ipip)。

## PBAC 独立组件验证

`python3 deploy/standard_cluster/verify-pbac-components.py` 只创建本次唯一命名的两节点测试 Pod、临时 Secret、独立 MySQL 库和仅该库权限的账号，退出时清理；不修改现有应用 Deployment 或业务数据库。前置为当前完整 reactor 的 test-compile 产物及 `tiny-platform-boot` 可执行 JAR。脚本递归根 POM 的模块清单，使用当前一方 classes 并拒绝重复类；JAR 仅提供第三方依赖，全部 `tiny-*` 内置模块排除，避免混入旧一方实现。脚本不编译源码，载荷 SHA 会写入日志。MFA 跨 JVM 检查只证明原证明时间与序列化保真，合成 fixture 不提交到业务认证或 PEP，不构成登录、HTTP 或主业务切换验收。

覆盖策略发布/撤权、自审拒绝、数据库失联与恢复、MFA 时间跨节点序列化保真。它是组件级证据，不能替代 PBAC 全入口替换、真实用户 PIP、浏览器闭包、迁移或容量验收。当前实施范围和结果只维护于 [权限任务清单](../../docs/TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md) 与 [实施证据](../../docs/TINY_PLATFORM_PBAC_IMPLEMENTATION_EVIDENCE.md)。

### PBAC 转换前来源证据（只读，不能直接切换）

不含主体明细的汇总：`python3 deploy/standard_cluster/inventory-pbac-authority.py`。

需要敏感关系明细时，确认数据导出授权和本地文件保管范围后执行：

```bash
set -euo pipefail
pbac_authority_first=$(python3 deploy/standard_cluster/snapshot-pbac-authority.py | python3 -c 'import json,sys; print(json.load(sys.stdin)["output"])')
python3 deploy/standard_cluster/snapshot-pbac-authority.py --compare "$pbac_authority_first"
```

文件包含主体/角色等关系 ID，权限为 0600，拒绝覆盖已有文件，不应提交版本库。工具不打印明细、不改变业务库；同一次采集使用只读一致快照，第二次与第一次关系变化时 exit 1。快照只覆盖明确列出的 9 张来源表；不覆盖身份安全状态、租户生命周期、RBAC3、入口/队列和策略等价，不能用于宣布全量备份或发布就绪。转换时必须在正式停写后重采，不允许用在线快照绕过停写或忽略撤权漂移。输出 `cutoverReady=false` 为固定边界。

不涉及集群业务数据的工具自测：

默认快照保存在 `deploy/standard_cluster/.local/pbac/`，该目录不入 Git，权限为0700；文件为0600，写入后执行文件及目录同步。显式 `--output` 的父目录同样必须由当前用户持有且权限0700，禁止目录符号链接和覆盖已有文件。转换映射输出遵循相同规则。不要把正式转换依赖的唯一证据存放在会被清理的临时目录。

使用已验证的快照和当前实际注册的动作目录生成一份关联摘要绑定的映射/缺口证据：

```bash
python3 scripts/platform/pbac/draft_action_mapping.py \
  --snapshot "$pbac_authority_first" \
  --catalog tiny-platform-boot/target/pbac-operation-catalog-workflow.json \
  --rules scripts/platform/pbac/reviewed_action_rules.json \
  --output "${pbac_authority_first%.json}-mapping-bundle.json"
```

目录工件来自启用工作流的真实漂移门禁；不得拿未启用工作流的测试目录替代发布范围。缺映射时退出1并保留0600缺口证据；输入不合法或目标已存在时拒绝，不覆盖已有文件。映射与评估在同一文件内同步保存，CLI仅输出数量及保存路径。此工具不执行数据转换；即使动作映射全部齐备，`cutoverReady`仍为false，数据条件、来源/有效期、不扩权、停写和恢复门禁还须通过。

```bash
python3 -m unittest discover -s scripts/platform/pbac -p 'test_*.py'
python3 scripts/platform/pbac/verify_authority_snapshot_mysql.py
```

第二条使用白名单 DB 环境变量，在本机 MySQL 创建并清理自有随机库，只包含合成数据；缺少 `DB_PASSWORD` 时 exit 2。

PBAC 业务探针打包前要求最近的本地 fixture 报告覆盖该 fixture 全部 `@Test` 用例，定向测试报告不能作为完整集群用例数。临时探针在 768Mi 容器限额内使用 384Mi JVM 堆，失败时尝试输出有界 cgroup `memory.events`；测试资源预算不构成生产容量结论。

监管编号夹具执行原始 243 迁移时，MySQL 开启 binlog 会限制受限账号创建触发器。业务探针仅为本轮随机数据库提供两个固定审计触发器的 DDL 代建：Java 夹具确认原始 SQL 精确匹配后登记 UPDATE/DELETE 请求；宿主验收脚本通过既有管理连接创建不可修改触发器，夹具验证真实触发器后才允许 Liquibase 记录执行成功。普通建表、迁移记录及业务断言仍由临时受限账号执行，不授予全局权限、不修改 MySQL 全局开关、不向探针提供管理口令、不修改历史迁移或伪造执行标记。后台代建仅接受本轮前缀加 32 位十六进制的数据库名和两个固定事件，随验收结束停止并清理；异常不能记通过。`python3 deploy/standard_cluster/test_pbac_trigger_provisioner.py` 验证数据库边界及固定 DDL，真实业务夹具另验审计 UPDATE/DELETE 均被数据库拒绝。这属于隔离验收设施，不是生产迁移账号或主业务切换的验收。
