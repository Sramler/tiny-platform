# 前端依赖升级记录（2026-09-29）

适用分支：`sb4`，基于已有模块迁移中的未提交工作区。本文证据不代表最终提交 SHA 或 CI 已通过。

## 范围

覆盖主应用 `tiny-platform-ui`、其 10 个 workspace UI 包，以及 numbering、scheduling、workflow 独立 UI 包。`tiny-ui-contracts` 只有兼容范围内的 Vue Router peer，无需调整。内部 `file:` 引用、模块版本与业务契约保持原样。

升级前检查 npm registry 元数据，并使用官方 `https://registry.npmjs.org` 的 `npm outdated` 和 `npm audit` 复核。

- Vue 3.5.41 → 3.5.43，Vue Router 5.2.0 → 5.3.1，Pinia 3.0.4 → 4.0.3。
- Axios 1.19.0 → 1.20.0，dayjs peer 下限统一为 1.11.23。
- bpmn-js 18.25.1 → 18.30.1，camunda-bpmn-moddle 7.0.1 → 8.0.1，diagram-js-minimap 5.4.1 → 5.5.0，scheduling 的 diagram-js peer 下限升至 15.27.1。
- Vite 8.2.2 → 8.3.1，plugin-vue 6.0.8 → 6.0.9，Vitest/coverage-v8 4.1.11 → 5.0.2，Vue Test Utils 2.4.11 → 2.5.1。
- Playwright 1.62.1 → 1.63.0，jsdom 29.1.1 → 30.1.1，npm-run-all2 8.0.4 → 9.0.3，Node 类型 25.x → 26.6.3。
- ESLint 10.9.1 → 10.11.0，eslint-plugin-vue 10.10.0 → 10.11.1，oxlint/plugin 1.80.0 → 1.86.0，Prettier 3.9.6 → 3.9.9，Less 4.9.0 → 4.9.1。
- 独立 UI 包使用相同工具版本基线，已有 peer 兼容区间不无故收窄。
- `fast-uri` override 从 3.1.6 升至 3.1.8，修复官方审计报告的 GHSA-qw65-cvwx-89v3 与 GHSA-58mr-gqgx-xq4g。

## 兼容限制

- TypeScript 7.0.2 已实际尝试：最新版 vue-tsc 3.3.11 报 `ERR_PACKAGE_PATH_NOT_EXPORTED: typescript/lib/tsc`；当前 typescript-eslint parser 也要求 `<6.1.0`。所有工具包统一使用 `~6.0.3`，防止未验证的 6.1 自动进入。等待 Vue 类型检查与 ESLint 工具链同时支持后再迁移 7。
- Ant Design Vue 4.2.6、图标 7.0.1 等已是稳定最新版，保持不变。
- vuedraggable 保留 Vue 3 对应的 4.1.0；npm 的 `latest` 为 Vue 2 系列 2.24.3，不能据此降级。
- 两个 Sramler 属性面板 fork 的完整 SHA 保留，未替换为官方包，也未宣称已同步最新上游。补丁依赖见 [BPMN fork 台账](./BPMN_FORK_PATCH_LEDGER.md)。
- jsdom 30 / npm-run-all2 9 要求 Node `^22.22.2 || ^24.15.0 || >=26.0.0`，四个可独立使用工具链的 UI 包已声明 engines，npm 要求 >=10。验证使用临时安装的 Node 24.21.0 / npm 11.9.0，未修改系统 Node。CI 现有 `node-version: 22` 应解析到符合此下限的最新补丁。
- 仓库仍忽略 package-lock.json；本地已通过 npm 更新主 UI 与 numbering 的现有锁文件，没有手工编辑锁文件，也没有改变仓库锁文件治理策略。

## 验证

- 主应用 `npm run build`（含完整类型检查）通过；安全 override 更新后再次通过。
- `npm run test:unit -- --maxWorkers=2`：126 文件、746 用例通过。
- fast-uri 更新后定向 TaskType/SchedulingTask 回归：2 文件、26 用例通过。
- `verify:package-dependencies`、`verify:module-boundaries`、`verify:optional-module-bundle` 通过。
- numbering 独立 `npm run build` 通过，包含真实 AntDV 产物渲染检查；`npm test -- --maxWorkers=2`：5 用例通过。
- 主 UI 官方 `npm audit`：0 漏洞。此结论不外推到 fork 自身开发依赖。
- 新版 Chromium 下，auth-flow、export-task、idempotent-ops、module-routes 共 16 条 mock-assisted 浏览器用例通过，含 deep-link 刷新。
- camunda-bpmn-moddle 8 与当前 bpmn-moddle 的 XML 往返冒烟通过：`camunda:class`、`camunda:asyncBefore` 解析正常，序列化保留扩展属性。
- `verify-platform-local-dev-stack.sh`：Session-only 边界通过；MySQL 127.0.0.1:3306 不可达，返回 exit 2（环境缺口）。未完成真实后端联动 / real-link E2E。
- 默认 `test:e2e` 还收集了 `e2e/cluster/session-cluster.spec.ts`；该真实集群用例缺租户/凭证环境变量而失败，不纳入 UI 通过数。未修改其断言或默认配置。
- 单包检查未全绿：scheduling 当前没有 Vite 库构建配置或 index.html，`build` 报入口缺失；其 standalone type-check 报 AntDV 声明、CSS 类型及外部 contracts peer 解析错误。workflow 的 standalone type-check 缺 `vite/client` 类型依赖。两包的集成类型检查与构建已由主应用验证，但不能据此宣称独立脚本可用；本轮未扩大到源码包发布配置重构。
- 独立检查为 scheduling/workflow/contracts 临时安装的 node_modules 已移出工作区，避免遮蔽主应用提供的 peer，尤其固定 SHA 的 BPMN fork。主应用随后重新构建通过。`npm ls --all` 会沿外部 file 包检查这些独立安装树，不能作为当前源码包消费结构的全绿证据。

复现时使用满足 engines 的 Node，主 UI 运行 `npm install`、`npm run build`、`npm run test:unit -- --maxWorkers=2`。Playwright 升级后需执行 `npx playwright install chromium` 获取匹配浏览器，再运行 `npm run test:e2e -- e2e/auth-flow.spec.ts e2e/export-task.spec.ts e2e/idempotent-ops.spec.ts e2e/module-routes.spec.ts`。独立 numbering 在其目录执行 `npm install && npm run build && npm test`。

回退应恢复本次涉及的 manifest 版本后重新安装；不要用仓库级 reset 覆盖已有模块迁移和其他未提交改动。
