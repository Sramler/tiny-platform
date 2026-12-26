# BPMN fork 本地补丁台账

适用于 tiny-platform `sb4`。2026-12-26 按 [properties-panel v3.62.0](https://github.com/bpmn-io/properties-panel/tree/v3.62.0) 和 [bpmn-js-properties-panel v5.65.4](https://github.com/bpmn-io/bpmn-js-properties-panel/tree/v5.65.4) 复核。主项目实际使用的提交以 [package.json](../../package.json) 为准。见 [本次同步和验证记录](./DEPENDENCY_UPGRADE_20261226.md#bpmn-属性面板同步) 和 [上次发布记录](./DEPENDENCY_UPGRADE_20260826.md)。

## 来源与维护原则

- 底层官方：<https://github.com/bpmn-io/properties-panel>；fork：<https://github.com/Sramler/properties-panel>。
- 上层官方：<https://github.com/bpmn-io/bpmn-js-properties-panel>；fork：<https://github.com/Sramler/bpmn-js-properties-panel>。
- 两个 Sramler fork 已分别快进合并到默认分支，保留 `codex/upstream-sync-20261226`。主项目固定底层 `main` [93f6432b](https://github.com/Sramler/properties-panel/commit/93f6432b572fc4ec0bd588d0b34ff1c05439865b) 和上层 `master` [de85f92e](https://github.com/Sramler/bpmn-js-properties-panel/commit/de85f92ed65e8aa33a69d1967b55c71e9079c9b7) 的完整 SHA。
- 底层 [76ad20ff](https://github.com/Sramler/properties-panel/commit/76ad20ffc405e6b9bdeba082cc4834ca45da3412) 和上层 [8a904fa2](https://github.com/Sramler/bpmn-js-properties-panel/commit/8a904fa2d385eef032b70a4dcfc74da00300e12c) 修复 Codecov 上传。底层随后在 [33c2cbc8](https://github.com/Sramler/properties-panel/commit/33c2cbc8d00262a27ef47a477f0ec1e5cf620378) 调整 macOS runner，在 [93f6432b](https://github.com/Sramler/properties-panel/commit/93f6432b572fc4ec0bd588d0b34ff1c05439865b) 改善 CI 测试隔离。上层默认分支的开发依赖和锁文件已同步到底层 `93f6432b`。后续同步从各自的默认分支开始。
- 官方模型语义、事件值、属性 ID、模板和公开接口优先；本地词典应适配官方契约，不为复用旧词条改写上游模板。
- 仅翻译 UI 枚举标签与空值占位符；job type、字段名、变量名等业务值不递归翻译。
- 下表是仍需保留的补丁及退出条件，不表示已向官方提交 issue/PR。当前尚未创建上游 PR。

## 剩余差异清单

路径均相对于对应 fork 根目录。

| 编号 | 文件 / 本地补丁 | 官方缺口与保留理由 | 测试证据与缺口 | 移除条件 |
| --- | --- | --- | --- | --- |
| PP-01 | 底层 `src/PropertiesPanel.js`：接收 translate，传给 group，并加入面板 context | 官方顶层未提供这条翻译传递链；删除会影响分组按钮及下游组件的中文。context 字段属于本地扩展，不是官方 API | `PropertiesPanel.spec.js` 的 group 与真实嵌套翻译测试；context 字段本身未单独锁定消费者，不应声称必不可少 | 官方提供等价翻译入口并覆盖嵌套场景后移除；context 字段若确认无消费者，可独立裁剪，不连带删除 props 透传 |
| PP-02 | 底层 `Group.js`、`entries/List.js`、`entries/Collapsible.js`：向子 entry/item 传 translate | 官方组件自身可翻译，但不完整传给子组件 | `Group.spec.js`、`List.spec.js`、`PropertiesPanel.spec.js`；含 Panel → Group → List → Collapsible → Entry 的实际组件测试 | 官方完成等价传播且现有中文断言通过后逐项删除，不重复维护官方已实现的翻译调用 |
| BPMN-01 | 上层 `src/render/BpmnPropertiesPanel.js`：向底层传 translate | 连接 bpmn-js 注入的翻译服务与底层面板入口 | 上层 provider 翻译测试与主项目 Camunda 7 人工浏览器验证；后者的提交范围见升级记录 | 官方接入等价入口，且 PP-01/02 的退出方案验证完成 |
| BPMN-02 | Camunda `FormField.js`、`ListProps.js`、`MapProps.js`、`ListenerProps.js`；Zeebe `ExecutionListenerHeaderProps.js`：向 List/Collapsible 传 translate | 这些 provider 自行创建嵌套组件，需要显式传入已有翻译服务 | 上游功能测试及底层嵌套翻译测试；主项目人工覆盖 Camunda listener/field。表单、Map、header 的每条嵌套中文路径尚无专属断言，属于后续补测缺口 | 官方在各调用点传入翻译，或提供等价公共机制后，按路径验证并移除 |
| BPMN-03 | Camunda `FieldInjectionProps.js`、`ListenerProps.js`：翻译空字段占位符、将 translate 传给监听器标题 helper | 官方仍有未翻译的 `<empty>`，监听器调用未传 translate；不能为追随官方重新引入英文 | `FieldInjectionProps.spec.js`、`ListenerProps.spec.js` 的翻译断言；真实字段名走原值 | 官方补齐同一显示路径后删除；整句标题模板化属于另一个改进，不以本次补丁名义扩大范围 |
| BPMN-04 | Zeebe `ExecutionListenersProps.js`：仅在类型为空时 translate('<no type>') | 保留官方 `Start: {type}` 等整句模板；官方空类型参数没有经过翻译 | `ExecutionListenerProps.spec.js`：普通/多实例标题、空类型、词典命中业务类型不误译；consumer `translateUtils.test.ts`：六种整句模板 | 官方翻译空类型占位符且保持业务 type 原样后移除；本地整句词条仍属应用资源，不随补丁删除 |
| BPMN-05 | Zeebe `TaskListenersProps.js`：翻译事件枚举标签及空类型占位符，真实 type 原样传入 | 官方模板是 `'{eventType}: {type}'`，事件是参数，单补整句词条不能翻译该参数；不能机械改成执行监听器的另一套模板 | `TaskListenerProps.spec.js`：事件翻译、空类型、真实/legacy job type 命中词典仍保持原值；同时断言模型 type 不变 | 官方正确区分 UI 标签/占位符和业务值后移除；不把通用翻译器改成递归翻译参数 |
| BUILD-01 | 上层 `package.json`：`run-s clean bundle` | 官方并行 clean/bundle 存在删除正在生成制品的竞争可能；本地强制先清理再打包 | `npm run distro` 构建及 CJS 导出测试；并非并行竞争的压力复现证明 | 官方采用顺序构建或其他消除竞争的机制后移除 |
| DEP-01 | 上层 `package.json` 和锁文件将底层开发依赖固定到 Sramler SHA | 上层测试需使用含 PP-01/02 的底层实现，保留官方 peer 范围 | 上层 `npm ci` 从远端安装底层，ESM 和样式文件与本地构建一致，`npm run all` 通过 | 底层补丁全部被官方覆盖、切换官方发布包后，更新锁文件并重跑 consumer 门禁 |
| DEP-02 | 两层 `package-lock.json` 中的兼容更新 | 底层更新运行时 semver，上层更新 cross-spawn、shell-quote 等开发依赖，避免重新引入已修复的审计项 | 两层生产依赖审计均为 0，开发依赖仍有告警，详见本次记录 | 后续同步优先采用已包含修复的官方锁文件 |
| TEST-01 | 两层翻译测试及上层 `test/TestHelper.js` 的翻译模块工厂 | 保证本地差异可验证，不属于生产行为替代 | 覆盖范围按上述各行；既有 skip 不作为通过证据 | 对应补丁删除时优先保留行为回归；官方已有等价测试时再消除重复 |
| CI-01 | 两层 `.github/workflows/CI.yml` 单独下载并上传 Linux 的 `coverage/lcov.info` | fork 没有上游的 Codecov 密钥。仅上传任务授予 `id-token: write`，使用 GitHub OIDC，保留报告缺失及上传失败检查 | [分支推送验证](./DEPENDENCY_UPGRADE_20261226.md#codecov-上传验证)；未实跑跨仓 PR | 官方支持等价的无长期密钥上传和权限隔离后，验证两层报告再移除 |
| CI-02 | 底层 `.github/workflows/CI.yml` 使用 `macos-26-intel` | GitHub 托管 ARM64 任务连续未分配到 runner。保留 macOS 的 Node 24 和 ChromeHeadless 测试 | [macOS 验证](./DEPENDENCY_UPGRADE_20261226.md#macos-runner-验证) 在云端覆盖 x64，本机覆盖 ARM64 | ARM64 容量恢复或 Intel 镜像退役前，重新验证官方 runner 并切回 |
| TEST-02 | 底层 `karma.config.js`、`test/globals.js` 在 CI 每条用例前移除先前通过用例的可视化容器 | 旧容器使 axe 构建的页面树持续增大，Intel runner 上无障碍检查超时。保留失败容器和本地调试页面 | [清理前后对照及全量测试](./DEPENDENCY_UPGRADE_20261226.md#macos-runner-验证) | 上游或测试插件提供等价隔离后，核实原超时和断言下的完整测试再移除 |

## 每次同步的检查顺序

1. 先记录旧 consumer SHA 和官方目标 tag，检查工作区；禁止覆盖已有用户改动。
2. 分别查看 `git diff <官方目标tag> <fork提交> -- src package.json`；锁文件、测试、格式差异单独归类。
3. 对每行检查官方是否已补齐：能删除的删除，能转为本地词条的转为词条，仍缺公开能力的保留最小补丁。
4. 保留官方新增行为，测试同时覆盖中文显示与业务值/XML 原值；不通过删除断言或增加 skip 处理冲突。
5. 运行两层受影响测试、lint、发布包测试；发布授权分支后验证固定 SHA 远程可安装，再运行 consumer 类型检查、构建和测试。
6. 更新本台账及升级记录，明确当前提交已运行的门禁、未运行的交互/真实后端验证。只有 consumer 不再需要补丁，才切回官方包。

## 本轮边界

本轮采用官方渲染器的导入恢复和首次选中逻辑，保留原有嵌套翻译、监听器模板和业务值处理。底层测试使用官方支持的字符串错误值和结构化警告，主项目词典补充 `Section contains a warning`。没有新增生产代码分支或上游 PR。后续仍需单独覆盖 BPMN-02 的表单、Map、header 中文路径。
