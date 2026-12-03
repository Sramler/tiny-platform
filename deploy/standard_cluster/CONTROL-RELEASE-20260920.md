# 调度执行控制实际发布记录

## 交付范围与未完成项

本次实际发布当前工作区完整运行时及前端，不再仅为临时组件 Pod。
仅 DRAIN 控制已编码并进入新业务镜像；检查点恢复、强制终止、增强失败重试及四模式完整业务验收仍未完成。
不得将下面的部署成功写成用户要求 1–4 全部验收通过。

## 制品

- 镜像：`tiny-platform-app:local-20260920-control-1`。
- 镜像 manifest list：`sha256:4a52dcb523a60e6c2d5aed95aaa2261ac4326b174311ca5ad6805d8bd6a60035`。
- ARM64 manifest：`sha256:06f8034e0b7849c38053fea32b034a21900d9706d4870b63a3fbb037c4129282`。
- JAR SHA-256：`fa50323eeb79146c1edc806f8431bf64a16bd68c59c878b6d474400a750cbaa2`。
- 镜像归档：`/private/tmp/tiny-platform-local-20260920-control-1`（临时目录，不作为永久备份）。
- 前端 type-check/build 及 boot `container,all-in-one` reactor package 通过；package 跳过测试，
  不替代已记录的定向测试或后续真实业务验收。

## 真实业务库与发布过程

1. 发布前 24 项归属门禁通过，活跃/预留实例数为 0。
2. 首次滚动发现 standard-extend 禁用自动 Liquibase：Pod Ready 但新增控制表不存在。
   已恢复旧镜像，未将该轮误记为成功。
3. 保留受限本地备份 `deploy/standard/.local/backups/before-control-20260920.sql`，不得提交或分享。
4. `verify-chain-control.py --migrate-business` 使用仅 tiny_web 库权限的临时账号，
   真实 SpringLiquibase 增量与重复迁移均通过；279、280 均记录 EXECUTED。
   没有为业务迁移授予 SUPER，没有执行测试夹具或清理业务数据。
5. 临时迁移账号、Secret、Pod 已清理，再重新部署新镜像；双实例 rollout 完成。
   应用继续保留 standard-extend 的自动迁移关闭策略，网络/网关/业务账号权限未改变。

## 认证验收阻塞

- 内置浏览器访问集群被不受信任证书阻断，已请求用户亲自确认，未绕过证书警告。
- API 探针用指定集群 CA 校验 HTTPS，使用既有专用 E2E 账号正常密码/MFA流程，
  密码阶段被拒绝，服务端记录 e2e_admin 密码错误。未重试猜测、重置密码或注入 Session。
- 尚无本次发布后的真实任务 runId/instanceId 验收证据；不能宣称页面暂停恢复或四模式已通过。

## 日志

- `/tmp/chain-control-release-ui.log`
- `/tmp/chain-control-release-build.log`
- `/tmp/chain-control-image.log`
- `/tmp/chain-control-business-migration.log`
- `/tmp/chain-control-release-health.log`
- `/tmp/chain-control-release-integrity.log`
- `/tmp/chain-control-real-api.log`

以上为本机临时证据。后续需补真实业务数据断言和长期保留的验收报告，不能仅依据 HEAD
声称脏工作区制品可复现。

## 后续修复：菜单组件漂移（control-2）

- `route_register_error` 根因：菜单仍保存 Dag.vue / DagHistory.vue，而组件注册已改为 Chain。
- 新增 281 增量迁移，精确替换旧组件路径并更新 MENU_CONFIG 版本，不增加旧名称兼容或放宽路由守卫。
- 空库首次及重复 SpringLiquibase、业务库增量及重复迁移通过；临时 SUPER 已在隔离库运行验证前撤销，临时资源清理完成。业务库迁移未使用 SUPER。
- 发布 `tiny-platform-app:local-20260920-control-2`，manifest list `sha256:afe1009946b5977b5938e0bf9ecc2e034ca513131772a4d036ee57f7e438f4d4`，双节点滚动完成，健康和 24 项归属检查通过。
- 业务库旧菜单组件引用计数为 0；平台管理员真实 Session 登录及服务端允许的可选 MFA 跳过成功，菜单聚合入口、任务链列表及任务列表接口通过。平台菜单聚合为 PlatformSchedulingModule，并非直接暴露 Chain 子页。
- 组件注册/路由测试 62 项通过。浏览器页面交互未重验，不能由 API 结果推断所有业务场景通过。
- 真实 DRAIN 业务夹具创建了任务 756/757、任务链 460；版本创建返回 400，尚未产生验收运行，保留待排查，不宣称业务 DRAIN 已通过。
- 证据：`/tmp/chain-menu-fresh.log`、`/tmp/chain-menu-business.log`、`/tmp/chain-menu-ui-tests.log`、`/tmp/chain-menu-health.log`、`/tmp/chain-menu-integrity.log`、`/tmp/chain-menu-api.log`。
