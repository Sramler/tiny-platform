<script setup lang="ts">
import OperationVerificationHost from '@tiny-platform/ui-infrastructure/components/OperationVerificationHost.vue'
import { ConfigProvider } from 'ant-design-vue'
import { appTheme } from '@/config/theme'
import zhCN from 'ant-design-vue/es/locale/zh_CN'
import { RouterView, useRouter } from 'vue-router' // App 入口文件，主布局由路由嵌套控制
import { onMounted, onUnmounted, watch } from 'vue'
import { cancelAppBootstrap, runAppBootstrap } from '@/bootstrap/appBootstrap'
import { normalizeBootstrapRedirect, normalizeRecoveryRedirect, isBootstrapBypassPath, isBootstrapPath } from '@/router/routePolicy'
import { isBootReady } from '@/bootstrap/bootState'
import { resetPermissionBootstrapState, reloadPermissionRoutes, hasVerifiedMenuChanges } from '@/permission/permissionBootstrap'
import { resetSessionPrincipal, invalidateSessionAuthorization, refreshSessionPrincipal, useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { startAuthorizationRevalidation } from '@tiny-platform/ui-infrastructure/runtime/authorizationRevalidation'
import { startAuthorizationEvents } from '@tiny-platform/ui-infrastructure/runtime/authorizationEvents'
import {
  AUTHORIZATION_RUNTIME_RESET_EVENT,
  AUTHORIZATION_RUNTIME_RESET_STORAGE_KEY,
  parseAuthorizationRuntimeResetEvent,
  type AuthorizationRuntimeResetEventDetail,
} from '@tiny-platform/ui-infrastructure/runtime/authorizationRuntimeEvents'

const router = useRouter()
const { user } = useAuth()
let stopRevalidation: (() => void) | undefined
let stopEvents: (() => void) | undefined
watch(() => user.value ? JSON.stringify([user.value.userId ?? user.value.id, user.value.activeTenantId,
  user.value.activeScopeType, user.value.activeScopeId]) : null, context => {
  stopEvents?.(); stopEvents = undefined
  if (context) stopEvents = startAuthorizationEvents(isBootReady)
}, { immediate: true })
const handledRuntimeResetEvents = new Set<string>()

function resetAuthorizationRuntime(detail?: AuthorizationRuntimeResetEventDetail | null) {
  if (detail?.eventId) {
    if (handledRuntimeResetEvents.has(detail.eventId)) {
      return
    }
    handledRuntimeResetEvents.add(detail.eventId)
  }
  cancelAppBootstrap()
  resetSessionPrincipal()
  resetPermissionBootstrapState()
}

function handleRuntimeResetEvent(event: Event) {
  resetAuthorizationRuntime((event as CustomEvent<AuthorizationRuntimeResetEventDetail>).detail)
}

function handleStorageEvent(event: StorageEvent) {
  if (event.key !== AUTHORIZATION_RUNTIME_RESET_STORAGE_KEY) {
    return
  }
  resetAuthorizationRuntime(parseAuthorizationRuntimeResetEvent(event.newValue))
}

onMounted(() => {
  stopRevalidation = startAuthorizationRevalidation({
    snapshot: () => user.value ? JSON.stringify([user.value.userId ?? user.value.id, user.value.activeTenantId,
      user.value.activeScopeType, user.value.activeScopeId, user.value.permissionsVersion]) : null,
    refresh: signal => refreshSessionPrincipal({ signal }),
    changed: async () => {
      // A reconnect or another user’s mutation only requests a background check.
      if (user.value && !isBootstrapPath(router.currentRoute.value.path) && !(await hasVerifiedMenuChanges(router))) return
      const current = router.currentRoute.value
      if (user.value && isBootstrapPath(current.path)) {
        // Reuse the pending bootstrap, or restart a completed denial for the very same destination.
        await runAppBootstrap(router, normalizeBootstrapRedirect(current.query.redirect))
        return
      }
      cancelAppBootstrap()
      resetPermissionBootstrapState()
      if (user.value) {
        await reloadPermissionRoutes(router)
      }
      else await router.replace('/login')
    },
    unavailable: (reason = 'connection') => {
      const current = router.currentRoute.value
      const target = normalizeRecoveryRedirect(current.fullPath)
      invalidateSessionAuthorization()
      cancelAppBootstrap()
      resetPermissionBootstrapState()
      if (!isBootstrapBypassPath(current.path)) {
        void router.replace({ path: '/exception/503', query: { redirect: target, reason } })
      }
    },
  })
  window.addEventListener(AUTHORIZATION_RUNTIME_RESET_EVENT, handleRuntimeResetEvent)
  window.addEventListener('storage', handleStorageEvent)
})

onUnmounted(() => {
  stopEvents?.()
  stopRevalidation?.()
  window.removeEventListener(AUTHORIZATION_RUNTIME_RESET_EVENT, handleRuntimeResetEvent)
  window.removeEventListener('storage', handleStorageEvent)
})
</script>
<template>
  <ConfigProvider :locale="zhCN" :theme="appTheme">
    <!-- 路由视图，主布局由路由配置决定 -->
    <RouterView />
    <OperationVerificationHost />
  </ConfigProvider>
</template>
