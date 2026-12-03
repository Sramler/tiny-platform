# 前端依赖升级记录（2026-08-26）

适用分支：`sb4`。基于 `b7b781d5e8830370cc43f9e4f3c5f1d2cad4dd0b` 的未提交工作区；不代表该 HEAD 或 CI 已通过升级验证。

## 范围与策略

按 npm 官方 registry 的同主版本稳定更新调整 `package.json`，保持业务 UI、认证、权限和租户契约不变。

- Vue：3.5.33 → 3.5.41；Vue Router：5.0.6 → 5.2.0。
- Axios：1.15.2 → 1.19.0；bpmn-js：18.15.0 → 18.25.1。
- bpmn-js-i18n：2.3.0 → 2.4.0；diagram-js-minimap：5.3.0 → 5.4.1。
- Vite：8.0.10 → 8.2.2；Vitest/coverage-v8：4.1.5 → 4.1.11；其余工具更新见 `package.json` diff。
- Ant Design Vue 4.2.6、图标 7.0.1 保持不变。
- 不迁移 Pinia 4、TypeScript 7 或 Node 类型 26，不将 Vue 3 的 vuedraggable 4 降为 npm `latest` 标签指向的 2.x。
- 第一阶段保持两个 Sramler BPMN 属性面板 fork 不变，仅展开完整 SHA；随后按确认的顺序同步官方稳定版，最终固定提交见下文。
- 延续仓库忽略 `package-lock.json` 的现状；本记录不是完整传递依赖锁定清单。

版本来源：[Vue 更新记录](https://github.com/vuejs/core/blob/main/CHANGELOG.md)、[Ant Design Vue 发布记录](https://github.com/vueComponent/ant-design-vue/releases)，以及 `npm outdated --json --registry=https://registry.npmjs.org`。

## Vite DevTools 兼容约束

DevTools 8.2.1 的 `vite-plugin-inspect: ^11.3.3` 在已有安装树中可能复用不支持 Vite 8 的 11.3.3，以及旧版 RPC/hot-client。为其添加局部 override 到 11.4.1：仍属 inspect 11 系列，peer 明确包含 Vite 8，且使用新版 RPC。

该 override 仅针对 DevTools，不改变业务依赖。上游将最低版本提升到支持 Vite 8 的版本后，可移除 override，并重新验证依赖树、开发服务器、构建和浏览器用例。

## 传递依赖安全修复

首次安装审计发现 5 个受影响包（4 high、1 critical），按 `npm audit fix --dry-run` 的同主版本修复计划设置 override，避免已有安装树继续复用漏洞版本：

| 依赖 | 修复版本 |
| --- | --- |
| brace-expansion 2.x / 5.x | 2.1.4 / 5.0.9 |
| fast-uri | 3.1.6 |
| glob 10.x | 10.5.0 |
| js-cookie | 3.0.8 |
| shell-quote | 1.10.0 |

修复后 npm 安装审计为 **0 漏洞**，`npm ls --all` exit 0。该结论针对当前主项目依赖树，不覆盖 Git fork prepare 阶段临时安装的开发依赖。glob 10.5.0 仍有上游弃用提示；未来由上游 js-beautify 升级依赖后再移除约束，不在本轮强制跨 glob 主版本。

## 安装环境问题与复现

Git fork 的 prepare 会安装自身开发依赖。此次遇到 Puppeteer 的本机 Chrome 缓存缺可执行文件，以及 npm 对 GitHub shorthand 使用 SSH 时缺公钥权限。

可在 webapp 目录执行以下命令，仅在当前进程临时使用 HTTPS 拉取公开的同一 fork，并跳过 fork 构建不需要的 Puppeteer 浏览器下载；不关闭安装脚本，不修改全局 Git 配置，不跳过项目浏览器测试：

```bash
PUPPETEER_SKIP_DOWNLOAD=true \
GIT_CONFIG_COUNT=1 \
GIT_CONFIG_KEY_0=url.https://github.com/.insteadOf \
GIT_CONFIG_VALUE_0=ssh://git@github.com/ \
npm install --registry=https://registry.npmjs.org --fetch-retries=0 --fetch-timeout=30000
```

如环境已有 `GIT_CONFIG_COUNT` 配置，应合并条目而不是覆盖。升级验证使用 Node 22.19.0 / npm 10.9.3。

## 第一阶段验证状态（同步 fork 前）

- 升级前：类型检查通过；116 个单元/组件测试文件、621 条用例通过。
- Session-only 静态边界通过。
- dev-stack 首次在沙箱内因 MySQL 不可达 exit 2；沙箱外复查数据库模板和登录 Tier1 通过，但未运行前后端服务，整体未通过（exit 1）。不代表 real-link E2E 通过。
- 新版安装成功，两个 Git fork 的实际解析 commit 与声明一致；Vue/server-renderer 均为 3.5.41；inspect 11.4.1 / vite-dev-rpc 2.0.0 / vite-hot-client 2.2.0。
- 安全修复后的 `npm run build`（含 type-check）通过；无 mixed-import 警告。Vite 提示 `vite.config.ts` 的无扩展名 import 不兼容未来 native 配置加载默认值，当前打包加载器正常，本轮未扩大到未来主版本迁移。
- 安全修复后的 `npm run test:unit -- --maxWorkers=2`：116 个文件、621 条用例通过。
- 本地开发服务器启动成功；浏览器检查登录页及租户/平台模式切换通过。后端未启动，因此 CSRF 502 与“认证服务异常”提示是环境缺口，不是成功登录证据。
- 浏览器回归：仓库既有 `auth-flow.spec.ts`、`export-task.spec.ts`、`idempotent-ops.spec.ts` 共 **15 条 mock-assisted 用例通过**（20.3 秒）。仅通过临时 `.mts` 配置选择本机 Chrome，没有修改用例断言。测试自行管理 4173 前端服务并在结束后清理。
- Playwright 配套 Chromium 下载未完成并已停止；不得将 Chrome 结果记为配套 Chromium 或 real-link 结果。真实后端联动、真实登录及 BPMN 编辑器完整浏览器操作本轮未验收。

本轮日志位于临时目录的 `tiny-webapp-upgrade-final-build.log`、`tiny-webapp-upgrade-final-tests.log`、`tiny-webapp-upgrade-e2e.log` 和 `tiny-webapp-upgrade-dependency-tree.log`，会随系统临时文件清理而失效；正式交付 CI 仍应针对提交后的 SHA 重新运行。

## 回退

仅反向应用本次 `package.json` diff（包括局部 override），重新安装并运行前端门禁。不要重置整个工作区，以免覆盖其它尚未提交的 BFF 等改动。由于仓库未跟踪锁文件，重新安装旧版本范围不能保证恢复完全相同的传递依赖树。

## 第二阶段：按顺序同步 BPMN fork

在 `/tmp/tiny-bpmn-sync.ANQJhu` 的隔离克隆内操作，未修改 `~/code/sourceCode` 的原始工作区。经用户明确授权，仅向两个 Sramler fork 新建 `codex/upstream-sync-20260826` 分支；未覆盖原分支、未 force-push、未创建 PR。

| fork | 官方稳定基线 | 主项目最终固定提交 |
| --- | --- | --- |
| @bpmn-io/properties-panel | v3.52.0 | [f446bd677bf044af4734f79e2066be03a67b6d18](https://github.com/Sramler/properties-panel/commit/f446bd677bf044af4734f79e2066be03a67b6d18) |
| bpmn-js-properties-panel | v5.65.0 | [178e948972d2513b378c19e7890b270ef8ed7213](https://github.com/Sramler/bpmn-js-properties-panel/commit/178e948972d2513b378c19e7890b270ef8ed7213) |

保留 Panel → Group → List → Collapsible → 子 entry 的翻译透传和 Camunda 嵌套属性翻译。上层冲突合并保留官方 `getListEntryId` 与多实例 `getEventLabel` 逻辑；新增断言验证 Before all / Before each / After each 的翻译，同时保留原始 eventType 写入行为。延续原 fork 的顺序 clean/bundle 构建，避免清理与打包竞争。

- 底层 lint/build 通过；Chrome Headless 151：710 passed、0 failed、2 个上游既有 skipped；发布包测试 1 passed。新增真实嵌套组件的翻译回归。
- 上层 lint/build 通过；Chrome Headless 151：1,991 passed、0 failed、8 个既有 skipped；发布包测试 1 passed。未新增 skip/only。
- 上游既有 circular dependency、React lint 配置与 FakeTimers 警告仍存在；未为消除警告引入无关重构。官方 CHANGELOG 的 CRLF 保持原样，fork 相对官方基线的 `git diff --check` 通过。
- fork 自身完整开发依赖树安装报告 21 项漏洞，不能把主项目审计结论扩展为 fork 开发工具链安全结论；本轮没有执行 `npm audit fix --force`。
- 上层 fork 另行执行 `npm audit --omit=dev --registry=https://registry.npmjs.org`，生产依赖审计为 0 漏洞。镜像站不支持 audit，不能将其 404 当作安全通过。

### 主项目同步后验证（初始合并提交 0f5f29d0）

- 从 GitHub 已发布提交安装成功；本地锁文件解析为底层 `f446bd67`、上层初始合并提交 `0f5f29d0` 的完整 SHA，版本分别为 3.52.0 / 5.65.0；安装审计 0 漏洞，`npm ls --all` exit 0。
- `npm run build`（含类型检查）通过。
- `npm run test:unit -- --maxWorkers=2`：116 个文件、621 条用例通过。
- 本机 Chrome 重跑既有 `auth-flow.spec.ts`、`export-task.spec.ts`、`idempotent-ops.spec.ts`：15 passed（17.2 秒）。由本次验证服务统一持有 4173 端口，Playwright 复用该服务，验证结束后停止。
- `npm run verify:session-boundary` 通过。
- 使用 Browser 技能操作独立本地验证页，直接调用项目真实 `createModeler`，没有 mock BPMN 模块：中文任务名称和 Camunda 执行监听器/字段注入标签正常；名称与嵌套字符串字段失焦后写入；名称撤销恢复原值、重做恢复新值；导出 XML 包含中文名称、字段及原始 Camunda 扩展，重新导入后页面读回相同值，浏览器 error 日志为空。
- 独立验证页位于忽略目录 `output/playwright/bpmn-sync.html`，仅是本机验证产物，不进入生产路由或构建入口。上述交互结果不是新增自动化回归用例，也不代表真实后端登录、模型保存 API 或流程部署通过。
- 日志：`/tmp/tiny-webapp-bpmn-{install,tree,build,tests,e2e}.log`；fork 日志为 `/tmp/tiny-bpmn-bottom-*.log`、`/tmp/tiny-bpmn-upper-*.log`。本项目改动尚未提交；验证仅针对当前工作区，不是交付 SHA 的 CI 证明。

若仅回退第二阶段，将两项 Git 依赖分别恢复为 `a11a15fe9532a97f3e2661eb33937d6df2f644ad` 和 `92d1e94bf143d01c500262625ea3075db3ec445d`，重新安装并运行门禁。远程新分支保留，不需要删除。

### 后续修正：恢复官方执行监听器整句翻译契约

用户复核后，将 Zeebe `ExecutionListenersProps` 恢复为官方的 `Start: {type}` 等整句模板调用。本地词典补齐 Start / End / Cancel / Before all / Before each / After each 六种完整模板及多实例下拉标签。通用翻译器仍只替换参数，不递归翻译业务值。

相对官方仅保留 `listener.get('type') || translate('<no type>')`，避免真实 job type 恰好命中词典而被误译。其他嵌套翻译补丁不变；本次不调整 `TaskListenersProps` 的另一套官方模板契约。

上层修正提交 `6af5eef6883716086edb8f188d38638c784cb587` 已追加推送至同一授权分支，未改写历史。fork lint、完整浏览器测试（1,991 passed / 8 个既有 skipped）和发布包测试（1 passed）通过；测试词典故意给真实 job type 设置翻译，断言页面仍显示原值。本地翻译定向测试 10 passed，覆盖六种模板、中文参数、命中词典的业务值及空类型占位符。

仅回退本次修正时，将上层 SHA 恢复为 `0f5f29d003431d4d6871eeb4582ea383cee1907b`；词典新增项可保留，不影响旧调用。

修正后的 consumer 最终验证：远程安装成功，锁文件解析到完整 `6af5eef6` 提交；安装审计 0 漏洞，`npm ls --all`、`npm run build`（含类型检查）均通过；全量单元/组件测试 116 个文件、627 条用例通过。新增词典和测试的 ESLint/格式检查通过。日志为 `/tmp/tiny-bpmn-template-{install,tree,build,consumer-tests}.log`。本次未重跑上一节的 15 条 E2E 与人工编辑器往返；不能将旧提交的交互验证记为新提交结果。主项目仍未提交。

### 后续修正：任务监听器业务类型与补丁台账

`178e948972d2513b378c19e7890b270ef8ed7213` 修复 Zeebe `TaskListenersProps`：保留官方 `'{eventType}: {type}'`，保留事件 UI 标签翻译，只在 type 为空时翻译 `<no type>`；非空业务 type 原样传入。反例词典同时覆盖正常和 legacy 任务监听器类型，页面必须显示原值，并断言模型 type 不变；原有空类型翻译测试继续保留。

fork lint、完整 Chrome 测试（1,991 passed / 8 个既有 skipped）、构建及发布包检查（1 passed）通过。提交已追加推送至同一授权分支，没有改写历史。完整剩余补丁、测试缺口与退出条件见 [BPMN fork 补丁台账](./BPMN_FORK_PATCH_LEDGER.md)。本轮未删嵌套翻译透传、未改 Camunda 7 标题拼接、未创建上游 PR。

仅回退本次任务监听器修正时，将上层 SHA 恢复为 `6af5eef6883716086edb8f188d38638c784cb587`，重新安装和验证；底层 SHA 不变。

任务监听器修正后的 consumer 验证：远程安装和锁文件解析确认完整 `178e9489` SHA；安装审计 0 漏洞，`npm ls --all`、构建及类型检查通过；116 个测试文件、627 条单元/组件用例全部通过。日志为 `/tmp/tiny-bpmn-task-{install,tree,build,consumer-tests}.log`，fork 日志为 `/tmp/tiny-bpmn-task-{lint,tests,distro}.log`。本轮未重跑 E2E 或真实后端链路，主项目改动仍未提交。
