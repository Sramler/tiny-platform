# 标准扩展版 Gateway 入口与滚动验证

## 当前结果

Envoy Gateway v1.8.4 已安装，保留 Calico、原业务镜像、MySQL 和 JDBC Session。Gateway API 是配置标准，Envoy Gateway 控制器负责管理 Envoy 代理。

新入口：**https://192.168.64.2:30443**。Mac 直接访问 Linux 节点 NodePort，流量经过 Envoy 再到健康的应用后端，不经过 kubectl port-forward。网关单副本、应用双副本；这是单 Mac 开发部署，不是跨节点高可用。

新入口使用独立的 90 天本地自签名证书，不修改 macOS 信任库。证书在 `.local/tls.crt`，私钥不提交。浏览器需确认本地证书；正式生产需可信域名与证书。节点 IP 改变时须重新规划入口与证书；不能承诺节点重建后地址不变。

## 已验证（2026-09-08）

- 控制器及 Envoy 就绪，Gateway Accepted/Programmed=True、HTTPRoute Accepted/ResolvedRefs=True。
- 网关到应用通过 BackendTLSPolicy 校验原 TLS 证书和 localhost SAN，不使用跳过校验配置。
- Mac 到新入口的登录页面返回 200。
- 网关只允许 Mac 网桥地址 192.168.64.1；从节点自身请求新入口返回 403。
- 伪造 X-Forwarded-For/Proto 请求没有绕过认证，返回 401；应用审计记录真实客户端 192.168.64.1 而非伪造地址。
- 使用同一镜像 `local-20260908-login-audit-1` 滚动重启两个应用实例，真实 NodePort 连续请求 **588 次，失败 0 次**。检查 login=200、readyz=200、匿名 current-user=401，不重试失败请求。
- 证据：`.local/rollout.OsALHI/requests.log` 与 `rollout.log`。本次保留请求日志和关联 HTTP 审计作为运维验证证据，不改业务数据。
- 原 localhost:9443 回退转发已恢复，但它仍绑定单 Pod，不能作为连续发布入口。

## 补充验收：用户实际访问（2026-09-08）

用户自行访问新入口后，只读核对同一浏览器 correlationId `86b398aa54ac4d07843f131b75e30133` 的 HTTP 日志：

- `tiny-platform-bb546689d-c62nx` 处理 21 条请求。
- `tiny-platform-bb546689d-v7dnc` 处理 20 条请求。
- 合计 41 条已登录请求，没有 4xx/5xx；覆盖菜单、角色、资源、租户、字典及工作台指标接口。两个实例识别到平台管理员身份，客户端地址为 192.168.64.1。
- 两个 EndpointSlice 后端均 ready=true。
- 新入口匿名 current-user 返回 401；无 CSRF 的 active-scope POST 返回 403，未执行作用域写入；CSRF 端点返回既有 token/headerName/parameterName 契约。

上述证据说明用户登录态可以经 Gateway 访问两个实例，但 correlationId 只是业务关联标识，不是 Session 凭证或认证依据。未读取/复制用户 Cookie，也未自动操作人工身份进行写测试。

**仍未验证**：已登录会话在整个滚动窗口持续无失败、携带有效 CSRF 的受控写请求、长请求、后台任务交接、不同应用版本 API/Session/数据库兼容、旧前端哈希资源保留、网关自身滚动和节点故障。不能把同版本未登录连续探测与发布后登录态跨实例两项证据，合并宣称完整业务无感发布。

## 安全与运维

- 应用仅允许带有指定 Gateway 标签且来自 envoy-gateway-system 的 Pod 访问 9443。
- 网关清除客户端代理头并生成真实 XFF；显式设置 HTTPS 与外部端口 30443。
- 应用 native Tomcat 只信任 10.244.0.0/16 Pod 地址，必须与上述 NetworkPolicy 配套；没有信任所有地址。
- 默认 Envoy 访问日志可能包含完整查询串，因此本次关闭该默认日志；应用 HTTP 审计继续工作。后续如启用网关访问日志必须先配置字段脱敏。
- 不自动重试业务写请求；网关请求超时 60 秒，应用停机阶段 30 秒，不承诺任意长请求都能完成。
- 控制器包含集群范围 CRD/RBAC 和 Secret 读取能力，已按用户确认安装；Headlamp 只读权限不变。
- 不新增 Helm、服务网格、外部数据库或认证服务。

## 命令

在仓库根目录执行：

```sh
sh deploy/gateway/gateway.sh install
sh deploy/gateway/gateway.sh configure
sh deploy/gateway/gateway.sh status

# 已导入节点的镜像，通过此入口保留可信代理补丁；不要直接运行 standard_extend/deploy.sh 覆盖补丁。
sh deploy/gateway/release.sh local-20260908-login-audit-1

# 显式滚动重启应用，连续请求并断言；不会改镜像版本。
sh deploy/gateway/verify-rollout.sh
```

安装使用固定版本官方清单，缓存于 `.local/envoy-v1.8.4-install.yaml`。首次下载后应审查后再用于其他环境。脚本适用于当前 tiny-aio 节点和专用 kubeconfig，不是任意生产集群安装器。

## 回退

先运行 `sh deploy/standard/access.sh` 并确认 https://localhost:9443 可访问。恢复应用原代理配置可运行 `sh deploy/standard_extend/deploy.sh local-20260908-login-audit-1`，这会执行一次滚动更新，不改数据库。

需要停止新入口时，只删除本目录负责的 Gateway：

```sh
kubectl --kubeconfig deploy/standard/.local/kubeconfig -n tiny-platform delete gateway tiny-platform
```

不要直接删除全部 Gateway API CRD 或命名空间作为回退；控制器/CRD 清理由独立审查确认引用后处理。

参考：https://gateway.envoyproxy.io/v1.8/tasks/quickstart/
