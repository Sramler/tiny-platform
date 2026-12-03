<script setup lang="ts">
import { useRoute } from 'vue-router'
import { usePlatformScope } from '@tiny-platform/ui-infrastructure/composables/usePlatformScope'
import { usePlatformUserPresentation } from './usePlatformUserPresentation'
import PlatformTenantStewardshipTab from './components/PlatformTenantStewardshipTab.vue'
import PlatformUserGovernanceTab from './components/PlatformUserGovernanceTab.vue'
const route = useRoute(), { isPlatformScope } = usePlatformScope()
const presentation = usePlatformUserPresentation(true)
</script>
<template>
  <div class="content-container"><div class="content-card platform-page-shell">
    <a-alert v-if="!isPlatformScope" type="warning" message="当前页面只支持 PLATFORM 作用域" />
    <div v-else-if="presentation.loading.value" class="permission-loading"><a-spin />正在加载用户治理…</div>
    <a-result v-else-if="presentation.failed.value" status="warning" title="暂时无法加载" sub-title="请稍后重试。">
      <template #extra><a-button @click="presentation.refresh()">重试</a-button></template>
    </a-result>
    <PlatformUserGovernanceTab v-else-if="route.path === '/platform/users/governance' && presentation.visible('list')" />
    <PlatformTenantStewardshipTab v-else-if="route.path === '/platform/users/tenant-stewardship' && presentation.visible('tenant-list')" />
    <a-alert v-else type="info" message="暂无可访问的用户页面" />
  </div></div>
</template>
<style scoped>
.permission-loading {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12px;
  min-height: 240px;
  color: #666;
}

.content-container {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: #fff;
}

.content-card {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  background: #fff;
}

.platform-page-shell {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
}

.platform-guard-card {
  margin: 24px;
  min-height: 420px;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 12px;
  padding: 40px 32px;
  border: 1px dashed #d0d7e2;
  border-radius: 18px;
  background:
    radial-gradient(circle at top left, rgba(22, 119, 255, 0.08), transparent 45%),
    linear-gradient(180deg, #fafcff 0%, #f5f7fb 100%);
}

.platform-guard-kicker {
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.08em;
  text-transform: uppercase;
  color: #1677ff;
}

.platform-guard-card h3 {
  margin: 0;
  font-size: 24px;
  color: #1f2937;
}

.platform-guard-card p {
  margin: 0;
  font-size: 14px;
  line-height: 1.75;
  color: #4b5563;
}

.boundary-tabs {
  display: flex;
  flex: 1;
  flex-direction: column;
}

:deep(.boundary-tabs > .ant-tabs-nav) {
  margin-bottom: 0;
  padding: 0 24px;
}

:deep(.boundary-tabs > .ant-tabs-nav::before) {
  border-bottom-color: #e5e7eb;
}

:deep(.boundary-tabs > .ant-tabs-nav .ant-tabs-tab) {
  padding: 10px 4px 14px;
  font-weight: 600;
}

:deep(.boundary-tabs > .ant-tabs-content-holder) {
  flex: 1;
  min-height: 0;
}

:deep(.boundary-tabs .ant-tabs-content) {
  height: 100%;
  min-height: 0;
}

:deep(.boundary-tabs .ant-tabs-tabpane) {
  height: 100%;
  min-height: 0;
}

:deep(.boundary-tabs .ant-tabs-tabpane-active) {
  display: flex;
  flex-direction: column;
}

:deep(.boundary-tabs .ant-tabs-tabpane-hidden) {
  display: none !important;
}

@media (max-width: 960px) {
  :deep(.boundary-tabs > .ant-tabs-nav) {
    padding: 0 16px;
  }

  .platform-guard-card {
    margin: 16px;
    min-height: 320px;
    padding: 28px 20px;
  }
}
</style>
