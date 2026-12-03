# 角色展示授权读取死锁

2026-11-02，用户报告 `/sys/roles/1040/permissions` 返回 500，trace `3bae1ee0cc41f0d5012c83be741c7fcf`。

本机 tiny_web 最近死锁报告时间 18:56:34：事务 91662484 等待账号 1481 排他锁，事务 91662490 持该账号共享锁并等待角色 1040 排他锁，事务 281998409294464 持角色共享锁并等待账号共享锁，形成三方循环。报告不是缺权限证据，也不需要补权。

修复：`JdbcRoleNavigationStore.snapshot` 使用角色共享锁，写入仍使用排他锁；`JdbcCredentialAuthenticationAcceptance.lockOriginalWithinTransaction` 对既有认证证明的账号复核使用共享锁，首次认证及刷新原入口保持原锁模式。账号有效性、原始凭据与强失效状态、当前授权来源、最终对象裁决、提交时期限检查均保留，不增加重试。

验证：`JdbcVerifiedCredentialFenceTest` 六项通过（包含失效、凭据世代、提交时过期、共享复核拒绝停用账号）；`RoleNavigationSnapshotLockReadOnlyMySqlIT` 一项通过，在真实 tiny_web 两个并发事务中先持角色共享锁，再读取导航快照并在事务结束前会合，证明没有读取锁升级。仅 SELECT，事务回滚，无测试数据写入。

命令：`DB_NAME=tiny_web mvn -pl tiny-access-control-jpa -am -Dtest=RoleNavigationSnapshotLockReadOnlyMySqlIT,JdbcVerifiedCredentialFenceTest -Dsurefire.failIfNoSpecifiedTests=false -DfailIfNoTests=false test -q`。

运行态：IDEA 原 dev DEBUG 已重启，PID 12287，端口 9000；启动日志确认实际 tiny_web，Liquibase 本次执行 0 项。服务器 UUID 为 dc67ad14-9914-11f0-8286-9863279b9310。

管理员重新登录后实际打开角色 1040 的弹窗并重复读取。19:03:07–19:04:12 请求日志中，`/sys/roles/1040/navigation-grants` 共 5 次、`/sys/roles/1040/permissions` 共 6 次，全部 GET 200，耗时 188–449ms。最后一次权限读取 trace 为 `762dfaecf11916c3cac9301a3fa36b7a`，导航读取 trace 为 `ca192f43c49ae7d2a3baadc8dd10673b`。页面两侧图标及数据正常，保存按钮禁用，未提交任何授权或账号变更。[实际页面](role-navigation-after.png)。

浏览器快速连续操作期间出现一次 CDP 读取超时；后续页面和上述服务端请求日志正常，该工具超时未记为接口失败。验收覆盖此次并发读取循环，范围不包括所有写操作的锁顺序治理。
