# 双实例真实登录与滚动重启验收（2026-09-20）

## 范围与环境

- 已启动 Apple container 服务、`tiny-aio` 节点及原有集群，没有重建数据库或发布新镜像。
- 入口：`https://192.168.64.2:30443`，Envoy Gateway；不使用固定 Pod 的 port-forward 验收负载均衡。
- 运行镜像：`tiny-platform-app:local-20260914-chain-1`。仓库当时 HEAD 为 `b7b781d`，工作区有既有修改；本次结果不代表这些未部署源码通过验收。
- 单 Kubernetes 节点，两个应用 Pod，共用 MySQL；不是多节点高可用。
- 最终 Pod：`tiny-platform-54449fc94c-2cs5g`、`tiny-platform-54449fc94c-prvkw`，均 1/1 Ready、0 次重启；MySQL 1/1 Ready。

## 真实登录与会话共享

通过 Playwright CLI 驱动真实 Chrome，使用已有专用测试账号，不注入登录 Cookie、不绕过认证、不新增角色或权限。

- 平台账号 `e2e_admin`：密码登录 → TOTP 验证 → `/` 工作台；`/sys/users/current` 返回 200，用户 ID 1301，作用域 PLATFORM。
- JSESSIONID：Secure=true、HttpOnly=true、SameSite=Strict。XSRF-TOKEN：Secure=true、HttpOnly=false、SameSite=Lax；没有保存或输出 Cookie 值。
- 两个新 Pod 都接收到同一浏览器会话的认证请求：
  - `2cs5g`：`/sys/users/current`，traceId `65262408e921317a8adc04af3107e25f`，200。
  - `prvkw`：`/sys/users/current`，traceId `6b234fd64ebbe5cd1d66c2a2de40d65e`，200。
- 租户测试账号 `e2e_bind_user`：密码登录成功，按应用允许的可选 TOTP 跳过流程进入 bootstrap；当前身份为用户 1302、租户 1、TENANT。调度真实 API 的 CSRF 写操作通过。**未把该账号的完整前端 bootstrap 流程记为通过**。

## 带登录态滚动重启

登录后从浏览器循环请求 `/sys/users/current`、`/sys/menus/tree`、`/self/security/status`，每轮间隔 500ms，单请求超时 5s，不自动重试。

采样期间执行：

```sh
KUBECONFIG=deploy/standard/.local/kubeconfig kubectl -n tiny-platform rollout restart deployment/tiny-platform
KUBECONFIG=deploy/standard/.local/kubeconfig kubectl -n tiny-platform rollout status deployment/tiny-platform --timeout=300s
```

- 两个旧 Pod 均替换完成，rollout 成功。
- 共 1,302 次采样（包括重启前基线、重启期间与重启后），全部 200，最高 341ms。
- 不需要重新登录；最终仍在 `/`，原用户 ID 1301、PLATFORM。
- 这是**同镜像滚动重启**，不是新旧版本会话/数据库兼容验收，也没有覆盖写请求在重启瞬间的重试语义。

## 任务防重复与双 Worker 互斥

专用临时标识 `acceptance-20260920-0a00b7cf`；租户 1；任务 704；类型 571。执行器 `delayTaskExecutor`，延时 1500ms，无外部业务副作用；`WAIT` 阻塞策略、`ROUND` 路由、关闭自动调度。

1. 同一幂等键并发发送 8 次触发请求：1 次 200、7 次 409“请勿重复提交”；仅产生实例 753，SUCCESS，attempt=1。
2. 服务端日志证实这些请求跨两个 Pod：成功 traceId `8eaa71bcce18f55b546073463724460c` 在 `prvkw`；409 traceId `44c24df7744cb2d1ca20a06565fcb2b7` 在 `2cs5g`。
3. 再以不同幂等键并发触发 6 次：产生实例 754–759，全部 SUCCESS、attempt=1。
4. 7 个实例各有且仅有一次执行历史及 DISPATCHED、EXECUTION_STARTED、RESULT、COMPLETED 事件；执行耗时 1510–1526ms。
5. `worker-8048bfee` 执行 753/755/757/759，`worker-867daeca` 执行 754/756/758；执行时间区间重叠对数为 0。
6. 数据库心跳显示两个运行节点、两个 Worker 和两个 Quartz scheduler 实例均活跃。

结论限于本次正常双实例竞争场景，不承诺外部副作用的 exactly-once；未覆盖强制 kill、执行中节点故障、租约过期、回调重复、重试补偿或定时任务 misfire。

## 清理与验收中发现的事项

- 7 个已完成临时实例及历史、执行日志、handler、路由统计精确清理；任务与类型通过正常 API 删除，返回 200。
- 仅本次任务/类型关联的 11 条调度审计记录清理。任务、类型、参数、实例、历史、日志、handler、route、调度审计的残留查询均为 0。
- 不删除已有用户/角色、业务任务、业务数据。登录及 HTTP 安全审计保留；幂等设施的通用指标/到期令牌遵循原有生命周期，不全表清理。
- 启动初期曾有一次前端资源请求失败，刷新后未复现；旧应用启动时存在等待 MySQL 的重试。这些不计入稳定后滚动重启采样，不能宣称整个冷启动无失败。
- 诊断初期误用了 GET `/scheduling/task`，其 403 的 URI_TEMPLATE_NOT_MATCHED 是诊断路径错误；正确 GET `/scheduling/task/list` 返回 200，不需要修改授权。
- 旧 E2E 示例的 PARALLEL 配置不再被接受；最终按当前接口使用独立 executor、WAIT、ROUND。无效路由枚举输入返回 500 而非 400，作为接口错误分类待改进项，本次未修改业务代码。
- 平台测试账号没有租户 membership，不能把平台登录通过外推为该账号租户登录通过。

## 后续尚需的独立验收

- 新旧版本同时运行时的数据库迁移、Session 序列化、前端静态资源兼容。
- 滚动期间的幂等写请求和长任务，以及强制退出后的任务恢复。
- 租户完整 UI 导航链路（本次仅完成租户认证和真实调度 API）。
- 多节点/宿主故障、MySQL 单点恢复；当前双副本不解决这些风险。
