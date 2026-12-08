<template>
  <ExceptionLayout
    code="403"
    title="访问被拒绝"
    description="抱歉，您没有权限访问该页面。如有疑问，请联系系统管理员。"
    tone="danger"
    :error-info="errorInfo"
  >
    <template #icon><StopOutlined /></template>
    <template #actions>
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
    </template>
  </ExceptionLayout>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import ExceptionLayout from './ExceptionLayout.vue'
import { useRouter, useRoute } from 'vue-router'
import { StopOutlined, HomeOutlined, ArrowLeftOutlined } from '@ant-design/icons-vue'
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
