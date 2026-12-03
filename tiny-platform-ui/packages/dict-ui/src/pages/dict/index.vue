<template>
  <PlatformDictPage v-if="isPlatformScope" />
  <div v-else class="content-container" style="position: relative;">
    <div class="content-card">
      <!-- 阶段10: Tab 切换 -->
      <div v-if="!availableTabs.length" role="status">{{ presentation.loading.value ? '正在读取字典页签' : '当前没有可用的字典页签。' }}</div>
      <a-tabs v-else v-model:activeKey="activeTab" destroy-inactive-tab-pane @change="handleTabChange">
        <a-tab-pane v-if="availableTabs.includes('type')" key="type" tab="字典类型">
          <DictType v-if="activeTab === 'type'" ref="dictTypeRef" @view-items="handleViewItems" />
        </a-tab-pane>
        <a-tab-pane v-if="availableTabs.includes('item')" key="item" tab="字典项">
          <DictItem v-if="activeTab === 'item'" ref="dictItemRef" />
        </a-tab-pane>
      </a-tabs>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, nextTick, watch } from 'vue'
import { useDictionaryPresentation } from '../../composables/useDictionaryPresentation'
import { useTenantDictionaryAuthorization } from '../../composables/useTenantDictionaryAuthorization'
import DictType from './dictType.vue'
import DictItem from './dictItem.vue'
import PlatformDictPage from '@tiny-platform/dict-ui/pages/platform/dicts/index.vue'
import { usePlatformScope } from '@tiny-platform/ui-infrastructure/composables/usePlatformScope'
import type { Key } from 'ant-design-vue/es/_util/type'

// Tab 切换
const presentation = useDictionaryPresentation()
const tenantAuthorization = useTenantDictionaryAuthorization()
const availableTabs = computed(() => (['type', 'item'] as const).filter(key => presentation.visible(key) && tenantAuthorization.allows(key, 'read')))
const activeTab = ref<string>()
watch(availableTabs, tabs => { if (!tabs.some(tab => tab === activeTab.value)) activeTab.value = tabs[0] }, { immediate: true })
const dictTypeRef = ref<InstanceType<typeof DictType> | null>(null)
const dictItemRef = ref<InstanceType<typeof DictItem> | null>(null)
const { isPlatformScope } = usePlatformScope()

function handleTabChange(key: Key) {
  if (availableTabs.value.some(tab => tab === String(key))) activeTab.value = String(key)
}

// 处理从字典类型跳转到字典项
function handleViewItems(dictTypeId: number) {
  if (!availableTabs.value.includes('item')) return
  activeTab.value = 'item'
  nextTick(() => {
    if (dictItemRef.value && typeof dictItemRef.value.setDictTypeId === 'function') {
      dictItemRef.value.setDictTypeId(dictTypeId)
    }
  })
}
</script>

<style scoped>
/* 阶段10: 基础样式 */
.content-container {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: #fff;
}

.content-card {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

:deep(.ant-tabs) {
  height: 100%;
  display: flex;
  flex-direction: column;
}

:deep(.ant-tabs-content-holder) {
  flex: 1;
  min-height: 0;
  overflow: hidden;
}

:deep(.ant-tabs-tabpane) {
  height: 100%;
  display: flex;
  flex-direction: column;
}
</style>
