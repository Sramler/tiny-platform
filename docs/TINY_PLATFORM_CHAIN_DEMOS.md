# 平台任务链 Demo

在「平台调度管理 → 任务链管理」按名称搜索 `Demo`。本批示例明确保留供查看和执行，不属于临时 E2E 残留。所有示例均关闭自动调度，仅手动执行；BEAN Demo 只计算模拟数据，不付款、不发通知、不调用真实业务系统。

## 五个主场景

1. **Demo 01｜条件命中调用子链**：校验结果为 42，网关选择异步子链；子链完成后汇合、收尾。预期 SUCCESS，另外两条分支 SKIPPED。
2. **Demo 02｜默认分支复核**：结果为 26，不满足条件，选择默认复核任务。预期 SUCCESS，没有子运行。
3. **Demo 03｜失败分支处理**：上游故意失败，网关转入异常处理子链，仍能汇合、收尾。预期 PARTIAL_FAILED，这不是示例损坏，而是保留原始失败事实。
4. **Demo 04｜取消父子运行**：执行一次后，在运行历史中停止父运行。观察子运行取消及实际退出；已保留一次 CANCELLED 验收记录。不手动停止则会正常完成。
5. **Demo 05｜子链等待超时**：父节点等待上限 2 秒，而子任务异步结果约 10 秒返回；超时请求取消并确认退出。预期 FAILED。

两条独立子链分别为「异步结果计算」与「慢速异步计算」，展示固定版本引用和复用。每条主链的描述也包含操作及预期状态。

### 本地已创建批次

2026-09-13 批次 `demo_chain_e9f330ff`：子链 674、678；主链 675～677、679～680。验收运行 633、635、636、638、640 分别达到 SUCCESS、SUCCESS、PARTIAL_FAILED、CANCELLED、FAILED，运行记录保留。

直接打开 [条件命中示例](http://localhost:5173/platform/scheduling/chain?editor=1&id=675) 或 [平台任务链列表](http://localhost:5173/platform/scheduling/chain)。这些 ID 属于当前本地数据库，不是跨环境固定种子 ID。

## 如何操作

- 点击「节点编排」查看结构；已发布版本只读，修改请先新建草稿。
- 双击网关查看 JSON 条件；target 对应节点编码，priority 数值小的优先。
- 点击「执行一次」，进入任务链运行历史查看网关 selectedTarget、SKIPPED 分支和最终状态。
- 子链节点的「子链运行」链接可以打开对应子运行。任务详情/任务日志可查看普通任务的执行过程。
- 若子链版本被其他 Demo 引用，删除时先删除父链引用，不能强删被引用版本。

## 生成和验证

本地后端需启用 `dev,job-handler-demo` profile 和 `tiny.scheduling.demo.enabled=true`。使用真实平台专用登录态及既有本地 E2E 环境配置：

```sh
node scripts/verify-chain-controls.mjs tiny-platform-ui/e2e/.auth/platform-admin-user.json --keep-examples
```

该模式会创建**新的一批** `demo_chain_<随机批次>_*` 数据，不覆盖已有示例。脚本执行五个场景并断言最终业务状态；保留任务链、任务、发布版本、运行和日志。即使中途失败也保留该批进度供诊断，不自动删除用户要求保留的数据。

本批 ID、页面链接、预期说明和验收运行 ID 记录在 `output/demo/chain-scenarios.json`。重新运行会覆盖这份本地清单，但不会覆盖数据库中的旧批次。不要把 `CHAIN_CONTROL_UI_ONLY=1` 的定向页面复验模式用于完整 Demo 生成。
