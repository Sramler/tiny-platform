# 调度六项收口进度（2026-09-20）

本记录仅对应当前工作区的定向检查，不代表完整发布或生产高可用验收。

## 已实施并验证

1. `deploy/gateway/release.sh` 发布前和 rollout 后执行归属门禁；
   `deploy/standard_cluster/deploy.sh` 变更前执行同一门禁。
   `verify-chain-integrity.sh` 使用集群 MySQL Secret，不输出密码，未知布局、SQL失败、缺行或非零结果均阻断。
   只支持旧物理 DAG 布局和完成 278 的 Chain 布局；中间态不放行。
   这不是迁移锁：破坏性迁移仍必须在停止写入的维护窗口进行；其他部署入口尚未统一接入。
2. Chain 归属检查由 15 项扩展到 24 项，覆盖实例、历史、执行日志、异步执行记录。
   当前真实 `tiny_web` 全部为零异常。会话临时表回归 9 项通过；旧布局回归 3 项通过。
   临时表测试受 MySQL 重复打开临时表限制，不覆盖双别名的 edge_endpoints；该项已在真实库只读执行。
3. 请求体反序列化错误统一返回 400，不将输入值或反序列化异常正文回显。
   `SchedulingControllerMockMvcTest` 8 项通过，包括非法 routeStrategy 不调用业务服务。
   仅源码及测试完成，未发布到集群。

## 未完成的验收

4. Quartz 恢复、调度、Worker 取消及公平性定向测试 27 项通过。
   **尚未进行执行中杀 Worker、租约接管、重复回调及业务副作用的真实双节点验收**；单测不能替代该证据。
5. 租户登录、bootstrap、菜单、任务链页面完整浏览器流程尚未重验。
6. 尚未执行不同版本镜像升级；现有 Mac/控制节点/MySQL 单点仍然存在。
   双容器节点不能证明主机高可用，消除主机单点需要独立故障域，不能仅靠增加本机副本。

## 构建与发布边界

单模块顺序门禁最初因已安装的 tiny-access-control 制品缺少工作区 PBAC 类型而失败。
随后使用同一 reactor 包含依赖模块构建，两次定向测试均 BUILD SUCCESS，无跳过。
没有修改权限代码来绕过编译，也没有执行数据库清理、持久表 DDL、停止节点或集群发布。
当前镜像仍是 `local-20260914-chain-1`；发布新镜像前应隔离本次变更与其他进行中的权限重构，
并确定跨版本源/目标制品和恢复方案。不得将整个脏工作区自动升级为发布范围。

## 可复跑入口

```sh
bash deploy/standard_cluster/verify-chain-integrity.sh
mvn -pl tiny-oauth-server -am -Dtest=SchedulingControllerMockMvcTest -Dsurefire.failIfNoSpecifiedTests=false test
mvn -pl tiny-oauth-server -am -Dtest=QuartzCronRecoveryRunnerTest,QuartzSchedulerServiceTest,TaskWorkerServiceCancellationTest,TaskWorkerServiceFairnessTest -Dsurefire.failIfNoSpecifiedTests=false test
```

临时表 SQL 生成器：`scripts/platform/test-chain-tenant-integrity.sql.sh`、
`scripts/platform/test-chain-legacy-integrity.sql.sh`。执行器需分别断言 9/3 行结果且 failures 全为 0。
