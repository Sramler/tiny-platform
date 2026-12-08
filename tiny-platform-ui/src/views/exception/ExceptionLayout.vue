<template>
  <div class="error-page" :class="{ 'error-page--warning': tone === 'warning' }">
    <a-card class="error-card" :bordered="false">
      <div class="error-content">
        <div class="error-icon-wrapper" aria-hidden="true">
          <slot name="icon" />
        </div>
        <div class="error-code-space">
          <h1 v-if="code" class="error-code">{{ code }}</h1>
        </div>
        <h2 class="error-title">{{ title }}</h2>
        <p class="error-description">{{ description }}</p>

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
          <slot name="actions" />
        </div>
        <slot name="feedback" />
      </div>
    </a-card>
  </div>
</template>

<script setup lang="ts">
import { InfoCircleOutlined } from '@ant-design/icons-vue'

defineProps<{
  code?: string
  title: string
  description: string
  tone: 'danger' | 'warning'
  errorInfo: {
    from: string | null
    path: string | null
    message: string | null
    traceId: string | null
  }
}>()
</script>

<style scoped>
.error-page {
  --error-accent: #ff4d4f;
  --error-highlight: #ff7875;
  --error-shadow: 255, 77, 79;
  --error-code-size: 72px;
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: calc(100vh - 200px);
  padding: 24px;
  background: #f0f2f5;
}

.error-page--warning {
  --error-accent: #d48806;
  --error-highlight: #ffc53d;
  --error-shadow: 212, 136, 6;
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

.error-icon-wrapper :deep(.anticon) {
  font-size: 80px;
  color: var(--error-accent);
  animation: float 3s ease-in-out infinite;
}

@keyframes float {
  0%,
  100% {
    transform: translateY(0px);
  }

  50% {
    transform: translateY(-10px);
  }
}

.error-code-space {
  min-height: var(--error-code-size);
  margin-bottom: 16px;
}

.error-code {
  font-size: var(--error-code-size);
  font-weight: 700;
  line-height: 1;
  margin: 0;
  background: linear-gradient(135deg, var(--error-accent) 0%, var(--error-highlight) 100%);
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
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 24px;
}

:deep(.ant-btn-primary) {
  height: 44px;
  padding: 0 32px;
  font-size: 16px;
  border-radius: 6px;
  box-shadow: 0 2px 4px rgba(var(--error-shadow), 0.2);
}

.error-page--warning :deep(.ant-btn-primary) {
  background: linear-gradient(135deg, var(--error-accent) 0%, var(--error-highlight) 100%);
  border: none;
}

:deep(.ant-btn-primary:hover) {
  box-shadow: 0 4px 8px rgba(var(--error-shadow), 0.3);
  transform: translateY(-1px);
  transition: all 0.3s ease;
}

@media (max-width: 768px) {
  .error-page {
    --error-code-size: 64px;
  }

  .error-icon-wrapper :deep(.anticon) {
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

@media (prefers-reduced-motion: reduce) {
  .error-icon-wrapper :deep(.anticon) {
    animation: none;
  }
}
</style>
