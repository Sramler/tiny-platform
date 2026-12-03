<template>
  <div class="content-container"><div class="content-card">
    <a-alert v-if="projection.failed.value" type="error" message="资源展示权限读取失败，请重试。" />
    <a-button v-if="projection.failed.value" @click="projection.refresh()">重新读取展示权限</a-button>
    <template v-else-if="pages.visible(route.path)">
      <ResourceHierarchy v-if="section === 'TREE'" />
      <MenuManagement v-else-if="section === 'MENU'" data-area-scroll />
      <CarrierManagement v-else-if="section === 'UI_ACTION' || section === 'API_ENDPOINT'" :kind="section" />
    </template>
    <a-alert v-else type="info" message="当前角色未配置可见的资源管理页面，请联系角色授权负责人。" />
  </div></div>
</template>
<script setup lang="ts">
import { computed, provide, ref } from 'vue'
import { onBeforeRouteLeave, useRoute } from 'vue-router'
import { confirmVerificationDraftLeave } from '../../composables/operationVerificationDrafts'
import { useUiActionProjection } from '../../composables/useUiActionProjection'
import { usePageNavigation } from '../../composables/pageNavigation'
import { resourcePresentationKey } from '../../composables/resourcePresentation'
import ResourceHierarchy from './ResourceHierarchy.vue'
import MenuManagement from '../menu/Menu.vue'
import CarrierManagement from './CarrierManagement.vue'
onBeforeRouteLeave(() => confirmVerificationDraftLeave())
const route = useRoute(), pages = usePageNavigation()
const projection = useUiActionProjection(computed(() => route.path), ref(true))
provide(resourcePresentationKey, projection.visible)
const section = computed(() => ({
  '/system/resource/tree': 'TREE', '/system/resource/menus': 'MENU',
  '/system/resource/ui-actions': 'UI_ACTION', '/system/resource/api-endpoints': 'API_ENDPOINT',
} as const)[route.path as '/system/resource/tree'])
</script>
<style scoped>
.content-container {
  height: 100%;
  min-height: 0;
  overflow: hidden;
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
  overflow: hidden;
}

.boundary-tabs {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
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

:deep(.boundary-tabs > .ant-tabs-content-holder > .ant-tabs-content),
:deep(.boundary-tabs > .ant-tabs-content-holder > .ant-tabs-content > .ant-tabs-tabpane) {
  height: 100%;
  min-height: 0;
  overflow: hidden;
}

:deep(.resource-data-region) { flex: 1; min-height: 0; overflow: hidden; }
:deep(.resource-data-region .ant-table-wrapper),
:deep(.resource-data-region .ant-spin-nested-loading),
:deep(.resource-data-region .ant-spin-container),
:deep(.resource-data-region .ant-table),
:deep(.resource-data-region .ant-table-container) { height: 100%; min-height: 0; display: flex; flex-direction: column; }
:deep(.resource-data-region .ant-table-header) { flex: none; }
:deep(.resource-data-region .ant-table-body) { flex: 1; min-height: 0; overflow: auto !important; }

@media (max-width: 960px) {
  :deep(.boundary-tabs > .ant-tabs-nav) {
    padding: 0 16px;
  }
}
</style>
