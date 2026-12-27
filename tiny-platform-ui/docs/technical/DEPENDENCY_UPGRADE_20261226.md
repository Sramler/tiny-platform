# 前端组件升级（2026-12-26）

本次提交基于远端 `sb4` 的 `05d833ce`，更新主应用、10 个 workspace 包和编号、调度、工作流模块的依赖。保留原业务入口和外部模块的 Vue Router 兼容范围。

## 版本变化

| 依赖 | 升级前 | 升级后 |
| --- | --- | --- |
| Vue / Vue Router / Pinia | 3.5.43 / 5.3.1 / 4.0.3 | 3.5.48 / 5.7.7 / 4.1.1 |
| Axios | 1.20.0 | 1.23.0 |
| bpmn-js / bpmn-moddle / camunda-bpmn-moddle | 18.30.1 / 未直接声明 / 8.0.1 | 18.33.1 / 10.4.0 / 8.0.2 |
| diagram-js（调度 peer）/ diagram-js-minimap | 15.27.1 / 5.5.0 | 15.30.1 / 5.6.0 |
| Vite / plugin-vue / vue-tsc | 8.3.1 / 6.0.9 / 3.3.11 | 8.4.6 / 6.1.2 / 3.4.5 |
| Vitest 与 coverage-v8 / Vue Test Utils | 5.0.2 / 2.5.1 | 5.1.2 / 2.6.0 |
| Playwright / jsdom | 1.63.0 / 30.1.1 | 1.66.1 / 30.1.3 |
| ESLint / eslint-plugin-vue / Oxlint 与插件 | 10.11.0 / 10.11.1 / 1.86.0 | 10.17.0 / 10.14.0 / 1.99.0 |
| Prettier / npm-run-all2 / rollup-plugin-visualizer | 3.9.9 / 9.0.3 / 7.1.1 | 3.10.3 / 9.1.0 / 7.3.0 |
| @types/node / @tsconfig/node22 | 26.6.3 / 22.0.6 | 26.6.12 / 22.0.8 |

调度画布直接导入 `diagram-js`。主应用现在显式提供 `^15.30.1`，调度和 BPMN 使用同一份安装。保留外部 UI 模块的 Vue Router 4/5 兼容区间。

## 依赖覆盖

- 移除旧的 brace-expansion、glob 10 和 js-cookie 覆盖。fast-uri 更新到 3.1.9，shell-quote 更新到 1.12.0。保留 Vue DevTools 对 vite-plugin-inspect 11.4.1 的局部覆盖。
- Vue Test Utils 引入的 `js-beautify@2.0.3` 要求 editorconfig 3 和 glob 13，这条依赖链会引入受审计影响的版本。仅在 js-beautify 2 下覆盖为 editorconfig 4.0.3 和 glob 15.0.15。跨主版本覆盖已用带通配符及 EditorConfig 的 CLI 和组件测试检查。上游支持相应修复版本后，移除这两项并重新审计。

## BPMN 属性面板同步

[补丁台账](./BPMN_FORK_PATCH_LEDGER.md) 记录了两层 fork 与官方版本的差异。底层同步至 3.62.0，上层同步至 5.65.4。补充属性分组警告的中文词条和回归断言。

### Codecov 上传验证

两个 fork 使用独立 OIDC 上传任务，保留上传失败检查。默认分支 CI 见下文。

### macOS runner 验证

底层使用 macos-26-intel，保留三平台测试。CI 每条测试前清理先前通过的用例容器，避免无障碍检查反复扫描历史页面。云端 Intel 和本机 ARM64 各通过 857 条测试、2 条发布包测试，保留 2 条已有跳过。

### 默认分支合并与依赖更新

两个默认分支均采用快进合并，保留同步分支。上层的 `main` 未改动。主项目 [package.json](../../package.json) 固定以下完整 SHA。

| fork | 默认分支 | 合并前 | 最终提交 |
| --- | --- | --- | --- |
| properties-panel | `main` | `1eff2e14` | [`93f6432b572fc4ec0bd588d0b34ff1c05439865b`](https://github.com/Sramler/properties-panel/commit/93f6432b572fc4ec0bd588d0b34ff1c05439865b) |
| bpmn-js-properties-panel | `master` | `1ed8eb13` | [`de85f92ed65e8aa33a69d1967b55c71e9079c9b7`](https://github.com/Sramler/bpmn-js-properties-panel/commit/de85f92ed65e8aa33a69d1967b55c71e9079c9b7) |

上层仅更新底层开发依赖及锁文件中的三处 SHA。使用 Node 24.24.0 和 npm 11.9.0 从远端执行 `npm ci`，底层 ESM 与本地构建逐字节一致。上层 `npm run all` 通过，2,001 条测试通过，8 条既有跳过，CJS 测试 1 条通过。生产依赖审计为 0。

- 默认分支的 [底层 CI](https://github.com/Sramler/properties-panel/actions/runs/51980613615)、[底层代码扫描](https://github.com/Sramler/properties-panel/actions/runs/51980613603)、[上层 CI](https://github.com/Sramler/bpmn-js-properties-panel/actions/runs/51981120635)、[上层代码扫描](https://github.com/Sramler/bpmn-js-properties-panel/actions/runs/51981120765) 和 [上层同步分支 CI](https://github.com/Sramler/bpmn-js-properties-panel/actions/runs/51981118887) 均通过。

回退时恢复升级前的依赖清单并重新安装。项目按现有约定忽略 npm 本机锁文件。

## 隔离提交验证

基于 `05d833ce` 的独立工作树，主应用和编号模块安装审计均为 0。Session 边界、模块边界及包依赖检查通过。编号 5 条、建模与设计器 16 条、翻译 10 条定向测试通过。翻译测试使用临时 Vitest 配置。Vite 生产打包通过，完整构建在类型检查阶段失败。使用同一工具链检查未修改的远端源码，也能复现 `testData.vue` 第 805、808 行涉及 `findLastIndex` 的三条类型错误。本次未改动该业务页面。
