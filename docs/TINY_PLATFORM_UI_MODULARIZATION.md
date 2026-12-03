# Tiny Platform UI 模块化基线

## 当前结构

`tiny-platform-ui` 是唯一前端组合根，负责 Vite、应用启动、布局、全局守卫和模块装配；`tiny-oauth-server` 不再拥有前端源码。

- `tiny-ui-contracts`：框架级 `TinyUiModule`、`TinyUiHostContext`、页面贡献协议。
- `tiny-numbering/tiny-numbering-ui`：编号 UI 模块；同时提供 Vite library、声明文件和 npm `dist` 制品，可通过 `npm pack` 独立验收。
- `tiny-scheduling/tiny-scheduling-ui`：调度 UI 模块及其页面、API、组件。
- `tiny-workflow/tiny-workflow-ui`：流程 UI 模块及其页面、API、BPMN 组件。
- `tiny-platform-ui/packages/identity-ui`：身份 UI workspace package。
- `tiny-platform-ui/packages/tenant-ui`：租户 UI workspace package。
- `tiny-platform-ui/packages/access-control-ui`：角色、权限、菜单和数据权限 UI workspace package。
- `tiny-platform-ui/packages/{dict,audit,export,idempotent}-ui`：可选扩展 UI workspace packages。
- `tiny-platform-ui/packages/ui-infrastructure`：Session 请求、身份上下文、运行时适配和通用 composable。
- `tiny-platform-ui/packages/ui-kit`：共享视觉组件。

## 依赖规则

功能模块通过 package 名依赖 `ui-kit`、`ui-infrastructure`、Vue 和 `ui-contracts`，不得导入组合根的任何 `@/` 路径。模块导航使用 `vue-router` 的 `useRouter`，页面和路由通过 `TinyUiModule` contribution 暴露。宿主能力使用强类型 capability token 注册和解析。

`TinyUiModule` 支持 root/layout routes、pages、permissions、navigation、featureFlags、setup/dispose，并以 `apiVersion`、`requires`、`optionalDependencies`、`incompatibleWith` 描述模块契约。组合根在产生任何 setup 副作用前统一检查模块/page/路由唯一性、缺失依赖、API major 兼容、冲突和循环依赖；通过后按拓扑顺序 setup、逆序 dispose。

`VITE_TINY_UI_MODULES` 可用逗号分隔的模块 ID 控制 `dict`、`audit`、`export`、`idempotent` 等可选扩展；未设置时启用全部内置模块。该清单由 Vite 虚拟模块在构建期生成，未选中的可选扩展不会进入模块 import 图或生产 bundle；Identity、Tenant、Access Control、Runtime、Numbering、Scheduling、Workflow 属于平台核心能力，不受该变量裁剪。

动态菜单的 `component` 字段是稳定页面 key（例如 `tenant/Tenant.vue`），不是宿主文件路径。组合根先从模块 page registry 解析，只有组合根自身的启动页和异常页才使用宿主 `views` fallback。

## 门禁

```bash
npm --prefix tiny-platform-ui run verify:module-boundaries
npm --prefix tiny-platform-ui run verify:optional-module-bundle
npm --prefix tiny-platform-ui run verify:package-dependencies
npm --prefix tiny-platform-ui run type-check
npm --prefix tiny-platform-ui run build-only
```

CI 的 `verify-webapp-auth` job 强制执行模块边界和可选扩展构建裁剪门禁。

浏览器门禁 `e2e/module-routes.spec.ts` 覆盖模块静态深链在 Session、Security、Menu bootstrap 后的首次访问与刷新。第一方 workspace SFC 必须参与 Ant Design 自动组件解析；第三方 `node_modules` 继续排除。

## 制品与发布策略

编号模块的生产 exports 指向 dist。宿主 Vite 在任何 build 模式（包括直接 `vite build`）解析模块图前，先执行编号包的 build、声明生成和真实组件渲染验证；失败立即终止宿主构建，不复用旧 dist。开发服务仍使用源码入口。

宿主 `npm run build` 按构建、类型检查顺序执行，避免编号包重建清理 dist 时并发类型检查读到缺失的声明文件。

当前采用 **All-in-One 源码 workspace**：平台内部 packages 保持 `private: true`，由组合根统一锁定依赖、类型检查和构建，不单独发布。模块只声明实际使用的 peer dependency，`verify:package-dependencies` 阻止通过宿主依赖偶然获得未声明库。

若未来需要向仓库外发布模块，必须先为目标 package 增加独立 `tsconfig.build.json`、生成 `dist` 与声明文件、将 `exports` 切换到 `dist`、去除 `private`，并引入公开 API/破坏性版本检查。在这些条件满足前，不把源码 workspace package 宣称为可独立发布插件。

## 体积边界

Workflow/BPMN 页面保持路由级懒加载；`vendor-bpmn` 会作为独立异步 chunk 生成，但不得出现在 `index.html` 的 modulepreload 中。Ant Design Vue 由组合根按需解析并形成共享 vendor chunk。构建体积变化通过 `build-only`/bundle analyzer 审计，不能用提高 warning limit 代替拆包。
