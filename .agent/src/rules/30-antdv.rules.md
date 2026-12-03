# 30 Ant Design Vue 规范

## 适用范围

- 适用于：前端 UI（`**/*.vue`、`src/components/**`）、Ant Design Vue 组件使用
- 不适用于：第三方组件库内部代码（但使用时应遵循其 API 规范）

## 总体策略

1. **版本统一**：统一使用 Ant Design Vue 4.x，避免版本混用。
2. **类型安全**：所有组件 Props/Emits 必须有 TypeScript 类型定义。
3. **二次封装**：封装组件必须透传 attrs，保持 API 一致性。

---

## 禁止（Must Not）

### 1) 过时写法

- ❌ 继续使用过时写法（如 `.sync` 修饰符）导致风格混乱。
- ❌ 使用已废弃的 API（如 `v-model:value` 应使用 `v-model`）。

### 2) 类型与封装

- ❌ 二次封装组件缺少 Props/Emits 类型定义。
- ❌ 二次封装组件不透传 `$attrs`（导致样式和事件丢失）。
- ❌ 直接修改 Ant Design Vue 组件内部样式（应使用 CSS 变量或主题定制）。
- ❌ 按照通用记忆、其他版本示例或失真的测试替身去接入 Ant Design Vue 高阶能力（如 `Table` 树形展开、懒加载、受控展开、`expandIcon`、`rowExpandable`、表单提交语义），而不先核对仓库当前安装版本的真实 prop / event 契约。

### 3) 性能与使用

- ❌ 大数据表格不使用虚拟滚动（导致渲染性能问题）。
- ❌ 表单校验规则硬编码在模板中（应集中管理）。

---

## 必须（Must）

### 1) 版本与样式

- ✅ 版本：Ant Design Vue 4.x；样式使用 `ant-design-vue/dist/reset.css`。

#### 系统外观与可读性

- 当前产品在系统浅色、深色偏好下均使用浅色界面。应用入口和文档根节点统一声明 `color-scheme: light`，平台、租户和插件页面继承。业务页面不要通过 `prefers-color-scheme: dark` 单独反转文字或背景。以后启用整套深色主题时，同步更新根节点、Ant Design Vue 主题、原生控件及弹出层。
- 自定义表面成对使用背景与前景，子元素可以继承。例如卡片使用 `background: var(--color-background)` 和 `color: var(--color-text)`，说明文字使用 `--color-text-secondary`。这些变量在文档根节点定义，挂到 `body` 的抽屉、弹窗和下拉菜单也能读取。[公共样式变量](../../../tiny-platform-ui/src/assets/theme.css)
- 链接、危险操作、成功和警示状态使用对应语义色。Ant 组件通过根 `ConfigProvider` 的主题配置统一调整，覆盖实际使用的状态标签和预设颜色标签。禁用色留给真正不可操作的控件。“暂无数据”、可用筛选框的占位文字和只读详情仍须清晰可读。[Ant 组件主题](../../../tiny-platform-ui/src/config/theme.ts)
- 以浏览器渲染后的前景和实际背景计算对比度，计入透明度。常规文字至少 4.5:1，大号文字至少 3:1；识别可用控件或其状态所必需的图标与相邻颜色至少 3:1。例如 16px 的审批标题按常规文字验收。[文字对比度](https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html) · [非文字对比度](https://www.w3.org/WAI/WCAG22/Understanding/non-text-contrast.html)
- 调整主题或共享组件配色时，在浏览器中分别模拟浅色和深色系统偏好，检查受影响的文字和操作。涉及浮层应打开后测量，涉及交互色应核对相应的默认、悬停和键盘焦点状态。

公共主题的定向回归在 `tiny-platform-ui` 下运行 `npm run test:e2e -- e2e/theme-readability.spec.ts`。业务页额外覆盖颜色时，按同一标准复核所改位置。[浏览器回归用例](../../../tiny-platform-ui/e2e/theme-readability.spec.ts)

### 2) 表单规范

- ✅ 表单：统一 v-model 使用方式；校验规则集中管理。
- ✅ 表单校验：使用 `rules` 属性或 `Form.useForm()` API。
- ✅ 表单提交：使用 `@finish` 事件，不使用 `@submit`。

### 3) 表格规范

- ✅ 表格：选中行用 `v-model:selectedRowKeys`；大数据考虑 scroll/virtual。
- ✅ 表格列：使用 `columns` 配置，避免在模板中硬编码列定义。
- ✅ 表格分页：使用 `v-model:current` 和 `v-model:pageSize`。
- ✅ 涉及 `a-table` 树形数据、懒加载子节点、受控展开、`expand-icon`、`expanded-row-keys`、`row-expandable`、`@expand`、`@expandedRowsChange` 等高阶行为时，必须先以**当前仓库安装的 ant-design-vue 版本**源码 / 类型定义 / 真实运行时为准核对接法，再落代码；不得直接照搬其他版本文档或历史写法。
- ✅ 如果第三方组件行为依赖运行时事件回调顺序或受控状态回写（如树表先回写 `expandedKeys` 再挂载 `children`），必须把状态恢复逻辑写在业务组件中，并补回归测试锁住。
- ✅ 对树表懒加载链路，如果后端用 `leaf=false` 表示“仍有子节点可加载”，即使本次响应里的 `children` 是空数组，前端也不能把它当成终态叶子节点；必须保留可展开语义、在 `@expand` 时按需请求直子节点，并补浏览器/组件契约回归测试锁住该行为。

### 4) Tabs 规范

- ✅ `a-tabs` 的当前页签如果是页面级 / 路由级状态，默认使用 path 子路由表达，例如 `/platform/process/definition`、`/platform/dicts/type`；不要再用 `?tab=` 作为主导航状态。
- ✅ 路由驱动的 `a-tabs` 必须使用 `:active-key` + `@change` 更新路由，让路由成为唯一真相源；不要再额外维护一份本地 `ref + watch` 来同步同一个 tab 状态。
- ✅ 路由驱动的重型页签内容应使用 `destroy-inactive-tab-pane` 或等价按需挂载策略，避免隐藏页签提前发请求、注册定时器或污染当前页上下文。
- ✅ 不得通过上层 `router-view :key` 拼接业务 `tab` query 来修复页签切换问题；应在使用 `a-tabs` 的业务组件内处理受控状态、按需挂载和 path 子路由回写。
- ✅ 涉及 deep-link / 刷新进入的 tabs 页面，必须覆盖“子路由直开 / 刷新能渲染正确页签”和“点击页签会更新到对应 path 且清理不应透传的上下文参数”两类回归。
- ✅ 只有纯展示偏好、筛选条件或临时 UI 状态才可考虑 query 参数；若确需使用 `query.tab`，必须在同一变更中说明为什么不能建模为 path，并补路由回归测试锁住。

### 5) 类型定义

- ✅ 二次封装组件：props/emits 必须有 TS 类型；透传 attrs；事件统一命名。
- ✅ 组件 Props 必须使用 `PropType<T>` 或泛型定义类型。
- ✅ 自定义 `expandIcon`、`suffixIcon`、`prefixIcon`、render 函数或插槽里引用的图标 / 子组件，必须显式 import；不要依赖模板自动解析或历史全局注册。

---

## 应该（Should）

### 1) 组件封装

- ⚠️ 二次封装组件：props/emits 必须有 TS 类型；透传 attrs；事件统一命名。
- ⚠️ 封装组件命名：使用业务语义命名（如 `UserSelect` 而非 `SelectWrapper`）。
- ⚠️ 封装组件文档：提供 Props/Emits/Slots 文档和使用示例。

### 2) 主题与样式

- ⚠️ 主题使用集中变量管理（CSS variables / less 等）。
- ⚠️ 自定义样式使用 `:deep()` 或 CSS Modules，避免全局污染。

### 3) 性能优化

- ⚠️ 大数据表格使用虚拟滚动（`scroll={{ y: 400 }}` 或 `virtual` 属性）。
- ⚠️ 表格列使用 `customRender` 时避免复杂计算（使用 `computed` 预处理）。
- ⚠️ 遇到 Ant Design Vue 组件“单测能过、浏览器行为不对”的情况，优先怀疑 **运行时 API 接法与当前版本不一致** 或 **测试 stub 语义失真**，先看本地 `node_modules/ant-design-vue` 的类型 / 源码，再决定修法。

### 4) 表单最佳实践

- ⚠️ 表单校验规则集中管理（提取到单独文件或 composable）。
- ⚠️ 复杂表单拆分为多个子表单组件。

---

## 可以（May）

- 💡 使用 Ant Design Vue 的 `ConfigProvider` 统一配置主题、语言等。
- 💡 复杂业务场景封装为业务组件库（如 `UserPicker`、`DateRangePicker`）。

---

## 例外与裁决

- 第三方组件：直接使用 Ant Design Vue 组件时遵循其 API 规范。
- 自定义组件：二次封装组件必须符合本规范（props/emits 类型、事件命名）。
- 冲突时：平台特定规则（90+）优先于本规范。

---

## 示例

### ✅ 正例：表单使用 v-model 和集中校验规则

```vue
<script setup lang="ts">
import { ref } from 'vue'
import { Form, Input, Button } from 'ant-design-vue'
import { useForm } from '@ant-design-vue/use'
import { userFormRules } from '@/rules/userFormRules'

interface FormData {
  username: string
  email: string
}

const formData = ref<FormData>({
  username: '',
  email: ''
})

const { validate, validateInfos } = useForm(formData, userFormRules)

const handleSubmit = async () => {
  try {
    await validate()
    // 提交逻辑
  } catch (error) {
    console.error('Validation failed', error)
  }
}
</script>

<template>
  <a-form @finish="handleSubmit">
    <a-form-item label="用户名" v-bind="validateInfos.username">
      <a-input v-model:value="formData.username" />
    </a-form-item>
    <a-form-item label="邮箱" v-bind="validateInfos.email">
      <a-input v-model:value="formData.email" />
    </a-form-item>
    <a-form-item>
      <a-button type="primary" html-type="submit">提交</a-button>
    </a-form-item>
  </a-form>
</template>
```

### ❌ 反例：使用过时写法、缺少类型定义

```vue
<!-- 错误：使用过时写法、缺少类型定义 -->
<script setup>
const selectedKeys = ref([]) // ❌ 缺少类型

// ❌ 使用过时的 .sync 修饰符
<a-table :selectedRowKeys.sync="selectedKeys" />
</script>
```

### ✅ 正例：表格使用 v-model:selectedRowKeys

```vue
<script setup lang="ts">
import { ref } from 'vue'
import { Table } from 'ant-design-vue'

interface User {
  id: number
  name: string
}

const selectedRowKeys = ref<number[]>([])
const users = ref<User[]>([])

const handleSelectionChange = (keys: number[]) => {
  selectedRowKeys.value = keys
}
</script>

<template>
  <a-table
    :data-source="users"
    v-model:selectedRowKeys="selectedRowKeys"
    @selection-change="handleSelectionChange"
    :row-selection="{ type: 'checkbox' }"
  >
    <a-table-column title="ID" data-index="id" />
    <a-table-column title="姓名" data-index="name" />
  </a-table>
</template>
```

### ✅ 正例：二次封装组件（透传 attrs，类型定义）

```vue
<script setup lang="ts">
import { Select } from 'ant-design-vue'
import type { SelectProps } from 'ant-design-vue'

interface Props extends SelectProps {
  // 扩展业务属性
  loadOnMount?: boolean
}

const props = withDefaults(defineProps<Props>(), {
  loadOnMount: true
})

// 透传所有 attrs（包括 style、class、事件等）
</script>

<template>
  <a-select v-bind="$attrs" v-model:value="modelValue">
    <slot />
  </a-select>
</template>
```

### ✅ 正例：大数据表格使用虚拟滚动

```vue
<template>
  <a-table
    :columns="columns"
    :data-source="largeDataSet"
    :scroll="{ y: 400 }"
    :virtual="true"
    :pagination="false"
  />
</template>
```

### ✅ 正例：表单校验规则集中管理

```typescript
// rules/userFormRules.ts
import { Rule } from 'ant-design-vue/es/form'

export const userFormRules: Record<string, Rule[]> = {
  username: [
    { required: true, message: '请输入用户名' },
    { min: 3, max: 20, message: '用户名长度 3-20 字符' }
  ],
  email: [
    { required: true, message: '请输入邮箱' },
    { type: 'email', message: '邮箱格式不正确' }
  ]
}
```

### ✅ 正例：主题定制（CSS 变量）

```vue
<style scoped>
:deep(.ant-btn-primary) {
  background-color: var(--primary-color);
  border-color: var(--primary-color);
}
</style>
```

### ❌ 反例：直接修改组件样式

```vue
<style scoped>
/* ❌ 错误：直接覆盖组件内部样式，可能导致样式冲突 */
:deep(.ant-table-tbody > tr > td) {
  background-color: red !important;
}
</style>
```
