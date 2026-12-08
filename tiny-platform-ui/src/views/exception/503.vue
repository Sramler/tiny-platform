<template>
  <ExceptionLayout
    :code="code"
    :title="timedOut ? '请求超时' : '服务不可用'"
    :description="timedOut ? '未在规定时间内收到响应，可点击「重试」重新加载页面。' : '服务暂时不可用，请稍后重试。'"
    tone="warning"
    :error-info="errorInfo"
  >
    <template #icon><ThunderboltOutlined /></template>
    <template #actions>
      <a-button type="primary" size="large" :loading="retrying" :disabled="retrying" @click="retry">重试</a-button>
    </template>
    <template #feedback>
      <p v-if="retryMessage" role="alert">{{ retryMessage }}</p>
    </template>
  </ExceptionLayout>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { runAppBootstrap } from '@/bootstrap/appBootstrap'
import { normalizeRecoveryRedirect } from '@/router/routePolicy'
import { useRouter, useRoute } from 'vue-router'
import { ThunderboltOutlined } from '@ant-design/icons-vue'
import ExceptionLayout from './ExceptionLayout.vue'

const router = useRouter()
const route = useRoute()
const timedOut = computed(() => route.query.reason === 'timeout')
const code = computed(() => {
  if (timedOut.value || route.query.reason === 'connection') return undefined
  const status = route.query.status
  return status === '502' || status === '504' ? status : '503'
})

const errorInfo = computed(() => {
  const query = route.query
  return {
    from: (query.redirect as string) || (query.from as string) || null,
    path: (query.path as string) || null,
    message: (query.message as string) || null,
    traceId: (query.traceId as string) || null,
  }
})

const retrying = ref(false)
const retryMessage = ref('')
async function retry() {
  if (retrying.value) return
  retrying.value = true
  retryMessage.value = ''
  try {
    const result = await runAppBootstrap(router, normalizeRecoveryRedirect(route.query.redirect ?? route.query.from))
    if (result.status !== 'ready' && result.status !== 'redirecting' && result.status !== 'stale') {
      retryMessage.value = result.status === 'permission_error' ? (result.message || '页面权限检查失败，请联系管理员。') : '服务仍不可用，请稍后重试。'
    }
  } catch {
    retryMessage.value = '服务仍不可用，请稍后重试。'
  } finally {
    retrying.value = false
  }
}
</script>
