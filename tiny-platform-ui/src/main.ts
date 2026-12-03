import './assets/main.css'
// 导入全局主题变量，确保在这里定义的 CSS 变量在整个应用的所有组件中都可用。
import './assets/theme.css'

import { computed, createApp, ref } from 'vue'
import { useUiActionProjection } from '@tiny-platform/access-control-ui/composables/useUiActionProjection'
import { TinyUiCapabilities } from '@tiny-platform/ui-contracts'
import { numberingHostCapability } from '@tiny-platform/numbering-ui/module'
import { schedulingHostCapability } from '@tiny-platform/scheduling-ui/module'
import { workflowHostCapability } from '@tiny-platform/workflow-ui/module'
import { createPinia } from 'pinia'
import 'ant-design-vue/dist/reset.css'

import App from './App.vue'
import router from './router'
import request from '@tiny-platform/ui-infrastructure/utils/request'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { getCurrentUser } from '@tiny-platform/identity-ui/api/user'
import { builtinTinyUiModules } from './modules/builtins'
import { registerTinyUiModules, disposeTinyUiModules } from './modules/registry'
import {
  getActiveTenantId,
  resolveActiveTenantQueryValue,
  syncTenantContextFromClaims,
  withActiveTenantQuery,
} from '@tiny-platform/ui-infrastructure/utils/tenant'
import {
  buildPlatformSchedulingPath,
  buildPlatformSchedulingQuery,
  isPlatformRuntimePath,
} from '@tiny-platform/ui-infrastructure/utils/platformRuntime'
import { ACTIVE_SCOPE_CHANGED_EVENT } from '@tiny-platform/ui-infrastructure/utils/activeScopeEvents'
import { extractErrorFromAxios } from '@tiny-platform/ui-infrastructure/utils/problemParser'

const auth = useAuth()
const numberingHost = {
  usePresentation: () => useUiActionProjection(ref('/system/numbering'),
    computed(() => auth.user.value?.activeScopeType === 'PLATFORM' || auth.user.value?.activeScopeType === 'TENANT')).visible,
  request,
  getCurrentUser: () => auth.user.value,
  getAuthorities: () => runtimeAuthorities(auth.user.value),
}
const schedulingHost = {
  usePresentation: (pagePath: () => string) => useUiActionProjection(computed(pagePath),
    computed(() => auth.user.value?.activeScopeType === 'PLATFORM' || auth.user.value?.activeScopeType === 'TENANT')).visible,
  request,
  getCurrentUser: () => auth.user.value,
  getAuthorities: () => runtimeAuthorities(auth.user.value),
  getActiveTenantId,
  resolveActiveTenantQueryValue,
  withActiveTenantQuery,
  isPlatformRuntimePath,
  buildPlatformSchedulingPath,
  buildPlatformSchedulingQuery,
  activeScopeChangedEvent: ACTIVE_SCOPE_CHANGED_EVENT,
  extractError: extractErrorFromAxios,
}
const workflowHost = {
  usePresentation: (pagePath: () => string) => useUiActionProjection(computed(pagePath),
    computed(() => auth.user.value?.activeScopeType === 'PLATFORM' || auth.user.value?.activeScopeType === 'TENANT')),
  request,
  getCurrentPrincipal: () => auth.user.value,
  getCurrentUser,
  syncTenantContextFromClaims,
}

const uiHostContext = {
  request,
  getCurrentPrincipal: () => auth.user.value,
  getAuthorities: () => runtimeAuthorities(auth.user.value),
  capabilities: new TinyUiCapabilities()
    .provide(numberingHostCapability, numberingHost)
    .provide(schedulingHostCapability, schedulingHost)
    .provide(workflowHostCapability, workflowHost),
}

registerTinyUiModules(builtinTinyUiModules, uiHostContext)

function bootstrap() {
  const app = createApp(App)
  app.use(createPinia())
  app.use(router)
  app.mount('#app')
  if (import.meta.hot) import.meta.hot.dispose(() => {
    app.unmount()
    disposeTinyUiModules()
  })
  ;(window as Window & { __TINY_APP_MOUNTED__?: boolean }).__TINY_APP_MOUNTED__ = true
}

bootstrap()
