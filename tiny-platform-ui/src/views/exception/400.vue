<template>
  <div class="error-page">
    <a-card class="error-card" :bordered="false">
      <div class="error-content">
        <div class="error-icon-wrapper">
          <CloseCircleOutlined class="error-icon" />
        </div>
        <h1 class="error-code">400</h1>
        <h2 class="error-title">请求错误</h2>
        <p class="error-description">抱歉，您的请求格式不正确或参数有误。请检查输入信息后重试。</p>

        <!-- 错误详情信息 -->
        <div v-if="errorInfo.from || errorInfo.path || errorInfo.message || errorInfo.traceId" class="error-details">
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
                <InfoCircleOutlined style="margin-left: 8px; color: #1890ff; cursor: help;" />
              </a-tooltip>
            </a-descriptions-item>
          </a-descriptions>
        </div>

        <div class="error-actions">
          <a-button type="primary" size="large" @click="goHome">
            <template #icon>
              <HomeOutlined />
            </template>
            返回首页
          </a-button>
          <a-button size="large" @click="goBack">
            <template #icon>
              <ArrowLeftOutlined />
            </template>
            返回上一页
          </a-button>
        </div>
      </div>
    </a-card>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { CloseCircleOutlined, HomeOutlined, ArrowLeftOutlined, InfoCircleOutlined } from '@ant-design/icons-vue'
import { getActiveTenantId, resolveActiveTenantQueryValue, withActiveTenantQuery } from '@tiny-platform/ui-infrastructure/utils/tenant'

const router = useRouter()
const route = useRoute()

// 从路由参数中获取错误信息
const errorInfo = computed(() => {
  const query = route.query
  return {
    from: (query.from as string) || document.referrer || null,
    path: (query.path as string) || route.path || null,
    message: (query.message as string) || null,
    traceId: (query.traceId as string) || null,
  }
})

const resolveNavigationTenantQuery = () =>
  withActiveTenantQuery({}, resolveActiveTenantQueryValue(route.query) ?? getActiveTenantId())

const goHome = () => {
  // 触发关闭当前标签页事件
  window.dispatchEvent(new CustomEvent('close-current-tab'))
  // 跳转到首页
  router.push({ path: '/', query: resolveNavigationTenantQuery() })
}

/** 返回上一页：仅 CHAIN 相关错误时返回列表页，其余走浏览器后退或首页 */
const goBack = () => {
  const failedPath = (errorInfo.value.path as string) || ''
  if (failedPath.includes('scheduling/chain')) {
    router
      .push({ path: '/scheduling/chain', query: resolveNavigationTenantQuery() })
      .catch(() => router.push({ path: '/', query: resolveNavigationTenantQuery() }))
    return
  }
  if (window.history.length > 1) {
    router.go(-1)
  } else {
    router.push({ path: '/', query: resolveNavigationTenantQuery() })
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
  color: #ff9800;
  animation: pulse 2s ease-in-out infinite;
}

@keyframes pulse {

  0%,
  100% {
    transform: scale(1);
    opacity: 1;
  }

  50% {
    transform: scale(1.1);
    opacity: 0.8;
  }
}

.error-code {
  font-size: 96px;
  font-weight: 700;
  line-height: 1;
  margin: 0 0 16px;
  background: linear-gradient(135deg, #ff9800 0%, #ffb74d 100%);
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
  box-shadow: 0 2px 4px rgba(255, 152, 0, 0.2);
  background: linear-gradient(135deg, #ff9800 0%, #ffb74d 100%);
  border: none;
}

:deep(.ant-btn-primary:hover) {
  box-shadow: 0 4px 8px rgba(255, 152, 0, 0.3);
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
