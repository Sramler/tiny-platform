# 任务链控制节点（2026-09-13）

## 使用入口

任务链管理 → 节点编排 → 新建草稿。左侧工具栏可点击或拖入普通任务、子任务链、排他网关、分支汇合；双击节点在右侧配置，保存并发布后执行。已发布版本不可编辑。

- 普通任务：绑定现有 BEAN / Shell / HTTP / GRPC 任务，沿用对应执行器和结果协议。
- 子任务链：选择同一作用域任务链及其已发布版本。绑定的是固定版本，子链后来发布新版本不会自动改变父链。
- 排他网关：等待唯一上游最终结果，按优先级选择一条出线，未命中走默认分支，其余分支标记 SKIPPED。
- 分支汇合：等待所有入线结束；允许 SUCCESS 与未选中分支 SKIPPED 汇合。全跳过或有失败/取消时不会放行后续业务。

运行历史中的子链节点提供“子链运行”入口，跳转到对应子运行的节点记录。

## 网关规则示例

节点编码为 source → gateway → child / review / incident → join → finish。网关右侧填写：

```json
{
  "defaultTarget": "review",
  "branches": [
    {"target": "child", "priority": 1, "status": "SUCCESS", "path": ["sum"], "operator": "EQ", "value": 42},
    {"target": "incident", "priority": 2, "status": "FAILED"}
  ]
}
```

target 必须是实际节点编码，不是显示名称。条件和默认分支必须覆盖全部出线；每个网关必须有一个上游任务/子链。规则只读取上游状态和结构化结果字段，不执行 JavaScript、Groovy 或 Shell。优先级及条件错误会阻止发布。

例：上游成功且 sum=42 调用付款子链；成功但不满足条件走复核任务；上游失败走异常处理子链。失败被分支接住后可以继续收尾，但父运行保留 PARTIAL_FAILED，不把发生过的业务失败伪装成全成功。

## 运行与安全约束

- 控制节点由协调器推进，不作为普通任务交给 Worker。父运行行锁和同一事务保存子运行关联，防止重复创建子运行。
- 子链的参数使用运行参数及节点覆盖；结果包含 childRunId 和 nodes（按子节点编码保存结果）。尚无可视化输入/输出字段映射器。
- 异步未完成、未知结果以及 execution_active 尚未退出，不视为子链完成。
- 子链超时会请求取消，确认子执行退出后将父节点置为 FAILED。主动停止沿用已有逻辑取消语义：父运行可立即显示 CANCELLED，物理执行退出需要单独确认，不允许继续推进后续任务。
- 禁止跨作用域引用、未发布版本和递归引用（即使同一任务链的不同版本）。限制嵌套深度 8、引用图 256 个版本及展开访问预算 10000。
- 被子链节点引用的任务链不可直接删除。已被网关消费的上游结果和子运行不允许单节点重跑；请发起新的父运行，避免重放已产生的业务副作用。
- 发布校验沿用租户、权限、环路、开始/结束连通性约束。迁移 274 扩展控制节点及父子运行字段；不新增独立授权接口。

## 可重复验收

先运行默认环境门禁 `bash scripts/platform/verify-platform-local-dev-stack.sh`。真实业务验收要求本地启动 demo profile、真实平台 Session 登录态和 E2E_DB_PASSWORD，不使用请求 mock：

```sh
node scripts/verify-chain-controls.mjs tiny-platform-ui/e2e/.auth/platform-admin-user.json
```

脚本验证命中子链、默认分支、失败分支、异步子链取消、超时退出，以及实际画布编辑/保存/刷新和父子运行跳转。所有演示任务、版本、运行及相关日志使用 UUID 自有数据，结束后精确清理；有活跃执行时拒绝清理。

定向后端测试：ChainStorageRealIntegrationTest、ChainControlTransitionTest、ExclusiveGatewayPolicyTest、SubChainReferencePolicyTest。前端测试：ChainEditor、chainGraph、DagHistory、PlatformSchedulingModule。

### 本次验收结果

- 最新 boot 制品已启动，真实 SpringLiquibase 274 为 EXECUTED。
- 后端定向测试 23 项通过（含真实 MySQL 回滚集成测试 9 项）；前端定向测试 24 项通过。
- 真实业务：622 命中付款子链、624 默认复核、625 失败异常子链、627/628 父子取消、629/630 父子超时退出，均达到预期终态。
- 浏览器定向复验：631 失败分支运行；修改网关优先级、保存、刷新后 JSON 内容一致；父节点跳转子运行通过。截图：`output/playwright/chain-controls/runtime-editor.png`。MySQL JSON 会规范化空格及字段顺序，验收比较 JSON 内容而非原始字符串。
- `verify-platform-local-dev-stack.sh` 通过。上述运行均为临时验收数据，已精确清理，不能再通过运行 ID 打开；脚本可重新生成。
- 全量 Vue 类型检查未通过：仍有 Task.vue:121 的 SelectValue 回调类型和 Sider.vue:360 的 url/never 两处错误，不能将定向测试通过表述为全量类型检查通过。

## 当前边界

这不是完整 BPMN 引擎：不包含包容网关、事件网关或补偿事务；网关条件暂以 JSON 编辑，控制节点仍沿用现有任务卡片外形。生产多节点并发及大规模公平调度仍需专项验收，不能用本地单节点场景替代。
