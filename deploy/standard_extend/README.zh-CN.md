# 平台标准版扩展：双应用实例，共享一个数据库

> 当前入口已增加 Envoy Gateway，使用 `deploy/gateway/release.sh` 发布以保留代理配置。见 [Gateway 部署与验证](../gateway/README.zh-CN.md)。以下“稳定网关尚未实现”描述为早期阶段记录；登录态、长任务及跨版本兼容仍未完成验收。

## 本次落地结果（2026-09-08）

已部署镜像 `local-20260908-standard-extend-1`，Deployment 为 2/2，MySQL 仍为 1/1。
两 Pod 数据库连接实测来自 10.244.113.36 与 10.244.113.37，均使用 tiny_clone 连接 tiny_web；IP 会随重建变化。
Service EndpointSlice 有两个 ready=true 后端。逐 Pod 的 livez/readyz 均返回 200，POST readyz 返回 403，未认证 sys/users/current 返回 401。
应用、探针和登录处理定向测试及 Maven 打包通过，滚动部署成功。真实授权 Session 跨 Pod、长任务交接及端到端无感升级未验收，不等同于已完成生产高可用。

此目录把现有 `tiny-platform` Deployment 升级为两个副本，而不是另起一套并行应用。
共用集群 `tiny_web`、`tiny_clone` 账号、JDBC `SPRING_SESSION` 表及相同 JWT/TLS Secret。
UI 仍打入后端 JAR，不新增前端服务、Redis 或数据库。`deploy/standard` 保留单实例入口。

## 使用

```sh
# 镜像须包含 standard-extend profile 和状态探针；先独立完成兼容性迁移。
sh deploy/standard/prepare.sh
sh deploy/standard/build.sh local-20260908-standard-extend-1
sh deploy/standard_extend/deploy.sh local-20260908-standard-extend-1
sh deploy/standard_extend/verify.sh
```

不要在双实例运行期间调用 standard/deploy.sh，除非明确要退回单实例。
回退入口：`sh deploy/standard/deploy.sh local-20260908-static-root-1 standard`。
该操作不回滚数据库，且单实例 Recreate 不保证更新连续性。

## 探针和更新

- `standard-extend` 使用 Spring Boot ApplicationAvailability，经业务 HTTPS 9443 提供 `/readyz` 和 `/livez`；只允许 GET/HEAD 读取 UP/DOWN，不返回依赖、配置或凭据详情。其他请求继续经过原安全链。
- startup 等待 readiness；readiness 决定接流量；liveness 只反映应用自身状态。不把共享 MySQL 故障作为所有实例重启的条件。
- 两副本，maxUnavailable=0、maxSurge=1、minReadySeconds=10。每实例请求 768 MiB、上限 1536 MiB，滚动期最多三个非终止中的副本；终止中的 Pod 可能使短时资源占用进一步增加，须监控实际容量。
- preStop 等待 10 秒让路由传播，之后 SIGTERM 进入优雅关闭；每阶段 30 秒、Pod 总宽限 90 秒，不保证任意长任务无限等待。
- PDB 最少保留一个实例，约束自愿驱逐；不替代 Deployment 更新策略，也无法抵御单节点故障。
- 关闭应用启动时 Liquibase 自动执行。发布前须单独检查并执行兼容迁移，不能直接用历史 tiny_platform 的 migrate-once.sh 迁移 tiny_web；现有运行账号只有 DML 权限。

## 边界：目前不是完整“用户无感更新”

两个 Pod 仍位于同一 Mac 的同一 Linux 节点，MySQL 仍是单实例。共享 Session 的配置不等于跨版本序列化已经兼容；不同版本必须单独验收。

`standard/access.sh` 的 kubectl port-forward 会绑定一个 Pod，不能自动在两个 Pod 之间负载均衡或故障切换。Pod 更新后该入口可能断开。这一入口不作为无感更新证据；稳定网关/负载均衡入口尚未在此阶段实现。

未来版本升级还需：旧哈希前端资源保留窗口、新旧 API/Session 兼容、受控数据库迁移、任务幂等及退出交接验证。Quartz 的数据库集群锁、Camunda 的 Job 锁和自研 Worker 的任务竞争逻辑仍需业务级并发验收，不能承诺所有外部副作用恰好一次。

verify.sh 只验证两个实例各自的 HTTP 健康及拒绝边界，不修改业务数据；真实授权登录跨实例、持续写入、长任务和浏览器页面在滚动期间的验收应使用专用测试身份，不读取个人登录凭据。
