# 既有租户授权调度验收准备（只读完成，未派发）

真实正式登录default/admin，主体1 TENANT1，/sys/scheduling/executors=200 []，任务链和任务列表=200。证据tenant-scheduling-readiness.json。列表中的历史E2E任务不属于本轮专用资源，不能操作。生产代码没有已注册noop执行器证据；BeanJobHandler是通用适配，examples/scheduling-mysql具体执行器不能视为运行配置。worker在线也不能代替合法handler和原始委托。

当前可直接推进且无外部执行的批次：只建专用未启用任务链根，不创建版本、不发布、不执行、不写个人视口。

1. GET /sys/scheduling/chains?code=RV20261105CHAIN<唯一后缀>&page=0&size=10，记录0基线。
2. POST /sys/scheduling/chains：`{commandId:<UUID>,definition:{code:<专用编码>,name:<专用名称>,description:null,enabled:false,cronExpression:null,cronTimezone:"UTC",fixedRateSeconds:null,executionStrategy:"NEW",misfireStrategy:"DO_NOTHING",failureScheduleStrategy:"CONTINUE",chainParams:"{}",parameterStrategy:"MERGE",batchDateOffset:0,executionAuthorityUntil:null}}`。
3. GET /sys/scheduling/chains/{返回id}，核对record及description/chainParams和revision。只使用服务器返回修订，不猜测0/1。
4. PUT同路径：新commandId、expectedRevision、同完整definition，仅变更专用名称。再GET核对。
5. finally逐项清理：GET当前专用id核对code归属和最新revision；DELETE同路径携JSON `{commandId:<新UUID>,expectedRevision:<最新值>}`。保留失败信息，不改任何非专用对象。
6. GET返回受控不存在并按code列表结果0；必要审计/命令回执按设计保留。

创建失败时不得开始其他对象操作；写成功但客户端超时先按唯一code只读定位、核实后补偿；清理失败不得隐藏错误。403保留为权限/对象前置不足，不通过补权重试。运行、发布、暂停/恢复/终止仍需真实可用无副作用handler、固定工作负载及原始用户/工作负载委托，当前空执行器目录不能满足，不自行伪造或部署测试执行器。

## 已执行的专用链根闭环

2026-11-05 本批次通过：safe-chain-root-4cb0cc0522fc.json。专用chain562初始code查询0；POST200/revision0；GET200；仅修改名称PUT200/revision1并GET核对；finally DELETE200/revision2；删除后GET403（Chain record unavailable in current scope）；相同code列表totalElements=0。全程enabled=false、无cron/fixedRate、无版本和派发。保留审计/回执；未碰历史任务、管理员资料或个人视口。
