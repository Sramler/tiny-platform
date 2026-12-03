# @tiny-platform/numbering-ui

Tiny Platform 编号领域的 Vue 3 管理端模块。包只负责页面、API 契约与权限编码；认证、请求、Session、CSRF 和租户上下文由宿主注入。

```ts
import { configureNumberingUi, createNumberingRoute } from '@tiny-platform/numbering-ui'

configureNumberingUi({
  request,
  getCurrentUser: () => auth.user.value,
  getAuthorities: () => runtimeAuthorities(auth.user.value),
})

router.addRoute('mainLayout', createNumberingRoute())
```

## 构建与发布验证

```bash
npm install
npm run type-check
npm run build
npm run verify:package
```

发布制品只包含 `dist` 和本说明。宿主应引入主入口；如果自行控制样式加载，亦可显式
引入 `@tiny-platform/numbering-ui/style.css`。
