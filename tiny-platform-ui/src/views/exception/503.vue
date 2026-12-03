<template>
  <div class="error-page">
    <a-card class="error-card" :bordered="false">
      <div class="error-content">
        <div class="error-icon-wrapper">
          <ThunderboltOutlined class="error-icon" />
        </div>
        <h1 v-if="!timedOut && route.query.reason !== 'connection'" class="error-code">{{ ['502', '504'].includes(String(route.query.status)) ? route.query.status : '503' }}</h1>
        <h2 class="error-title">{{ timedOut ? '请求超时' : '服务不可用' }}</h2>
        <p class="error-description">
          {{ timedOut ? '未在规定时间内收到响应，可点击「重试」重新加载页面。' : '服务暂时不可用，请稍后重试。' }}
        </p>

        <div
          v-if="errorInfo.from || errorInfo.path || errorInfo.message || errorInfo.traceId"
          class="error-details"
        >
          <a-divider>错误详情</a-divider>
          <a-descriptions :column="1" bordered size="small">
            <a-descriptions-item v-if="errorInfo.from" label="来源页面">
              <a-typography-text copyable>{{ errorInfo.from }}</a-typography-text>
            </a-descriptions-item>
            <a-descriptions-item v-if="errorInfo.path" label="访问路径">
              <a-typography-text copyable>{{ errorInfo.path }}</a-typography-text>
            </a-descriptions-item>
            <a-descriptions-item v-if="errorInfo.message" label="错误信息">
              <a-typography-text type="danger" copyable>{{ errorInfo.message }}</a-typography-text>
            </a-descriptions-item>
            <a-descriptions-item v-if="errorInfo.traceId" label="追踪ID">
              <a-typography-text copyable code>{{ errorInfo.traceId }}</a-typography-text>
              <a-tooltip title="用于追踪本次请求的日志，便于排查问题">
                <InfoCircleOutlined style="margin-left: 8px; color: #1890ff; cursor: help" />
              </a-tooltip>
            </a-descriptions-item>
          </a-descriptions>
        </div>

<div class="error-actions">
  <a-button type="primary" size="large" :loading="retrying" :disabled="retrying" @click="retry">重试</a-button>
</div>
<p v-if="retryMessage" role="alert">{{ retryMessage }}</p>

      </div>
    </a-card>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { runAppBootstrap } from '@/bootstrap/appBootstrap'
import { normalizeRecoveryRedirect } from '@/router/routePolicy'
import { useRouter, useRoute } from 'vue-router'
import {
  ThunderboltOutlined,
  InfoCircleOutlined,
} from '@ant-design/icons-vue'

const router = useRouter()
const route = useRoute()
const timedOut = computed(() => route.query.reason === 'timeout')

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

<style scoped>
.error-page {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: calc(100vh - 200px);
  padding: 24px;
  background: #f0f2f5;
}

.error-card {
  max-width: 600px;
  width: 100%;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
  border-radius: 8px;
}

.error-content {
  text-align: center;
  padding: 40px 24px;
}

.error-icon-wrapper {
  margin-bottom: 24px;
  display: flex;
  justify-content: center;
}

.error-icon {
  font-size: 80px;
  color: #d48806;
  animation: shake 2s ease-in-out infinite;
}

@keyframes shake {
  0%,
  100% {
    transform: rotate(0deg);
  }
  10%,
  30%,
  50%,
  70%,
  90% {
    transform: rotate(-5deg);
  }
  20%,
  40%,
  60%,
  80% {
    transform: rotate(5deg);
  }
}

.error-code {
  font-size: 96px;
  font-weight: 700;
  line-height: 1;
  margin: 0 0 16px;
  background: linear-gradient(135deg, #d48806 0%, #ffc53d 100%);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
  background-clip: text;
}

.error-title {
  font-size: 24px;
  font-weight: 600;
  color: rgba(0, 0, 0, 0.85);
  margin: 0 0 16px;
}

.error-description {
  font-size: 16px;
  color: rgba(0, 0, 0, 0.65);
  line-height: 1.6;
  margin: 0 0 32px;
}

.error-details {
  margin: 24px 0;
  text-align: left;
}

.error-actions {
  display: flex;
  justify-content: center;
  gap: 12px;
  margin-top: 24px;
}

:deep(.ant-btn-primary) {
  height: 44px;
  padding: 0 32px;
  font-size: 16px;
  border-radius: 6px;
  box-shadow: 0 2px 4px rgba(212, 136, 6, 0.2);
  background: linear-gradient(135deg, #d48806 0%, #ffc53d 100%);
  border: none;
}

:deep(.ant-btn-primary:hover) {
  box-shadow: 0 4px 8px rgba(212, 136, 6, 0.3);
  transform: translateY(-1px);
  transition: all 0.3s ease;
}

@media (max-width: 768px) {
  .error-code {
    font-size: 64px;
  }

  .error-icon {
    font-size: 60px;
  }

  .error-title {
    font-size: 20px;
  }

  .error-description {
    font-size: 14px;
  }

  .error-content {
    padding: 32px 16px;
  }
}
</style>
