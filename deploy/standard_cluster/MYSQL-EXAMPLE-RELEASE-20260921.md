# MySQL 调度业务示例：双节点发布与接入验证

## 已验证的构建

- 当前工作区前端 `type-check` 与 Vite 构建通过，重新生成 `output/tiny-aio-ui`。
- Maven reactor `container,all-in-one,scheduling-mysql-examples` 的 boot package 通过；该打包使用 `-DskipTests`，不作为新一轮全量测试证据。
- JAR：`tiny-platform-boot/target/tiny-platform-boot-1.0.0.jar`。
- SHA-256：`f33bf53b133c59d8a7fd1dfd55d3639efe3f918a063918c1eafce3c93b9e0dde`。
- 已检查 JAR 包含新前端 index、示例模块、sshd-core/common 2.15.0。
- 这是包含未提交工作区变更的本地验收制品，不声明提交 SHA 可复现或生产发布就绪。

## 实际部署

两节点已滚动发布 `tiny-platform-app:local-20260921-mysql-1`，实际 profile 为
`prod,all-in-one,standard-extend,scheduling-mysql-acceptance`。
镜像索引摘要：`sha256:22f5ae0a963b23e195a53a97bc2957762075795ea0b56913f1d306cee41c1e75`。
健康检查、24 项任务链完整性检查通过。回滚基线为 Deployment revision 26。

经用户批准，仅对同时启用 standard-extend、scheduling-mysql-acceptance 和显式开关的
本地组合增加加载例外；production 始终禁止。装配组合测试通过，未删除 prod profile。

集群没有 StorageClass，现有 MySQL 使用静态 local PV/Retain。
SSH runner 后续需独立静态持久卷与固定节点约束，保持公钥/主机密钥、账本与制品跨 Pod 重建可用；
这不等于节点失效后的跨节点存储高可用。已创建独立示例库 tiny_scheduling_example、DML 专用账号、
长期 Secret、固定 B 节点的 Retain 持久卷及 SSH runner Deployment；示例库 SpringLiquibase 初始化通过。
业务库 tiny_web 未做新迁移。runner Pod 重建后的制品恢复仍待业务实例验证。

## 专用测试账号及真实认证验证

- 用户批准仅同步专用 e2e_admin；唯一身份为 1301，密码凭证为 43。
- 仅将该密码按 BCrypt 同步到已有 E2E 配置，并推进该账号 GLOBAL token 安全版本和失效时间。
- TOTP 凭证与配置一致，未修改；未修改角色、权限、MFA 策略或其他账号。
- 真实 HTTPS Session 登录进入 TOTP 校验并成功；当前用户接口返回 1301。
- 任务链列表、任务列表均 HTTP 200。
- 实际 Handler 接口已返回 7 个示例处理器：HTTP prepare/delivery poll/delivery callback、
  GRPC increment/full poll/full callback、SHELL full export poll。
- 以上只证明真实认证和应用处理器接入，不作为任务业务执行或 E4/E5 验收完成的证据。

## 下一步

1. 在独立示例库预置有明确作用域的专用验收数据集。
2. 经真实 Session/API 注册默认无定时的任务与任务链，逐模式验收，记录实例/运行 ID 与业务断言。
3. 验证 runner Pod 重建后同一作业和制品可查询。

应用镜像已替换，测试账号密码已按批准范围同步；尚未完成示例任务/任务链全链路及 E4/E5 验收。
