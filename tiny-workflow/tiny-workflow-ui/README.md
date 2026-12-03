# @tiny-platform/workflow-ui

可复用的 Vue 3 BPMN 工作流管理 UI。模块拥有流程建模、部署、定义、实例、任务、
BPMN Modeler/Viewer、模板、翻译和 API 契约；认证、Session、CSRF 与当前用户由宿主注入。

## 模块边界

UI 包负责：

- 流程定义、部署记录、流程实例、任务和建模工作区页面；
- BPMN Modeler/Viewer、流程模板、国际化和预览 HTML；
- 工作流 HTTP API 的类型与调用封装；
- 工作流页面内部的租户查询参数传递。

宿主应用负责：

- 登录、HttpOnly Session/Cookie 与 CSRF；
- 当前用户和当前认证主体；
- 活动租户及作用域的权威校验；
- 路由注册、菜单权限和服务端授权。

UI 中的 `activeTenantId` 仅用于把宿主已解析的上下文传给工作流接口，不能作为授权真相源；
服务端仍必须执行权限校验和租户隔离。

## 模块贡献

包通过 `@tiny-platform/workflow-ui/module` 提供：

- `workflowUiModule`：`TinyUiModule` contribution，模块 ID 为 `workflow`；
- `workflowHostCapability`：强类型宿主 capability token；
- 流程路由贡献；
- 动态菜单使用的稳定 page key，例如 `process/Definition.vue`。

`tiny-platform-ui` 是唯一组合根，负责把 capability 注册到 `TinyUiCapabilities`，再统一注册
`workflowUiModule`。工作流模块不得导入组合根的 `@/` 路径，也不自行维护第二套路由表。

## 宿主接入

安装本地工作区包：

```json
{
  "dependencies": {
    "@tiny-platform/workflow-ui": "file:../tiny-workflow/tiny-workflow-ui"
  }
}
```

组合根在挂载 Vue 根组件前提供 capability 并注册模块：

```ts
import { TinyUiCapabilities } from '@tiny-platform/ui-contracts'
import {
  workflowHostCapability,
  workflowUiModule,
} from '@tiny-platform/workflow-ui/module'

const workflowHost = {
  request,
  getCurrentPrincipal: () => auth.user.value,
  getCurrentUser,
  syncTenantContextFromClaims,
}

const capabilities = new TinyUiCapabilities()
  .provide(workflowHostCapability, workflowHost)

registerTinyUiModule(workflowUiModule, {
  request,
  getCurrentPrincipal: () => auth.user.value,
  getAuthorities: () => runtimeAuthorities(auth.user.value),
  capabilities,
})
```

`request` 必须提供泛型 `get/post/put/delete` 方法，并沿用宿主现有的 Session、CSRF、
错误处理和关联 ID 逻辑。UI 包不会保存或发送 access/refresh token。

## 公开入口

- `@tiny-platform/workflow-ui/host`：宿主适配器；
- `@tiny-platform/workflow-ui/module`：模块贡献和 capability token；
- `@tiny-platform/workflow-ui/api`：工作流 API 与类型；
- `@tiny-platform/workflow-ui/bpmn`：BPMN 公共能力；
- `@tiny-platform/workflow-ui/modeler`：Modeler 创建与模板；
- `@tiny-platform/workflow-ui/process-preview-html`：流程预览 HTML；
- `@tiny-platform/workflow-ui/pages/definition`：流程定义页；
- `@tiny-platform/workflow-ui/pages/deployment`：部署记录页；
- `@tiny-platform/workflow-ui/pages/instance`：流程实例页；
- `@tiny-platform/workflow-ui/pages/task`：任务页；
- `@tiny-platform/workflow-ui/pages/modeling`：流程建模工作区；
- `@tiny-platform/workflow-ui/pages/process-designer`：流程设计器；
- `@tiny-platform/workflow-ui/pages/process-draft-list`：流程草稿列表。

All-in-One 直接注册模块贡献。动态菜单通过稳定 page key 从组合根 page registry 解析，
不依赖宿主中的工作流组件或 API 文件路径；宿主调用方直接使用 `@tiny-platform/workflow-ui/api`。
兼容层，不承载工作流实现。

## 验证

在 All-in-One 前端目录 `tiny-platform-ui` 执行：

```bash
npm run type-check
npm run build-only
npm run verify:module-boundaries
```

仓库级真实本地栈验证：

```bash
bash tiny-oauth-server/scripts/verify-platform-local-dev-stack.sh
```
