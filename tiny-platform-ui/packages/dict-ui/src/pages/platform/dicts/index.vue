<template>
  <div class="content-container">
    <div class="content-card platform-dict-page">
      <div v-if="!availableTabs.length" role="status">{{ presentation.loading.value ? '正在读取字典页签' : '当前没有可用的字典页签。' }}</div>
      <a-tabs v-else
        :active-key="activeTab"
        class="platform-dict-tabs"
        destroy-inactive-tab-pane
        @change="handleTabChange"
      >
        <a-tab-pane v-if="availableTabs.includes('type')" key="type" tab="平台字典类型">
          <DictType v-if="activeTab === 'type'" @view-items="handleViewItems" :platform-mode="true" />
        </a-tab-pane>
        <a-tab-pane v-if="availableTabs.includes('item')" key="item" tab="平台字典项">
          <DictItem v-if="activeTab === 'item'" ref="dictItemRef" :platform-mode="true" />
        </a-tab-pane>
        <a-tab-pane v-if="availableTabs.includes('overrides')" key="overrides" tab="租户覆盖关系">
          <div v-if="activeTab === 'overrides'" class="overrides-panel">
            <a-form layout="inline">
              <a-form-item label="平台字典类型">
                <a-select
                  v-if="canTypeRead"
                  v-model:value="selectedDictTypeId"
                  placeholder="请选择平台字典类型"
                  style="width: 320px"
                  allow-clear
                  @change="handleTypeChanged"
                >
                  <a-select-option v-for="item in dictTypeOptions" :key="item.id" :value="item.id">
                    {{ item.dictName }} ({{ item.dictCode }})
                  </a-select-option>
                </a-select>
                <a-input-number v-else v-model:value="selectedDictTypeId" :min="1" :precision="0" placeholder="平台字典类型 ID" @change="handleTypeChanged" />
              </a-form-item>
              <a-form-item>
                <a-button :disabled="!canSummary" type="primary" @click="loadOverrideSummary">刷新</a-button>
              </a-form-item>
            </a-form>

            <a-alert
              class="hint"
              type="info"
              show-icon
              message="摘要中覆盖项数仅统计命中平台基线的 override；孤儿覆盖单独计数。明细状态：INHERITED / OVERRIDDEN / ORPHAN_OVERLAY。"
            />

            <a-table
              :columns="summaryColumns"
              :data-source="overrideSummaries"
              :pagination="false"
              row-key="tenantId"
              :loading="summaryLoading"
              size="small"
            >
              <template #bodyCell="{ column, record }">
                <template v-if="column.dataIndex === 'action'">
                  <a v-if="canDetail" @click.prevent="selectTenant(record)">查看差异</a>
                </template>
              </template>
            </a-table>

            <a-divider />

            <div v-if="selectedTenantId != null">
              <div class="detail-title">租户 {{ selectedTenantLabel }} 覆盖明细</div>
              <a-table
                :columns="detailColumns"
                :data-source="overrideDetails"
                :pagination="false"
                row-key="value"
                :loading="detailLoading"
                size="small"
              >
                <template #bodyCell="{ column, record }">
                  <template v-if="column.dataIndex === 'status'">
                    <a-tag :color="statusColor(record.status)">{{ record.status }}</a-tag>
                  </template>
                  <template v-else-if="column.dataIndex === 'labelChanged'">
                    <a-tag :color="record.labelChanged ? 'orange' : 'default'">
                      {{ record.labelChanged ? '已变化' : '无变化' }}
                    </a-tag>
                  </template>
                </template>
              </a-table>
            </div>
          </div>
        </a-tab-pane>
      </a-tabs>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { useDictionaryPresentation } from '../../../composables/useDictionaryPresentation'
import { usePlatformDictionaryAuthorization } from '../../../composables/usePlatformDictionaryAuthorization'
import { useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import DictType from '@tiny-platform/dict-ui/pages/dict/dictType.vue'
import DictItem from '@tiny-platform/dict-ui/pages/dict/dictItem.vue'
import {
  buildPlatformDictRouteQuery,
  buildPlatformDictTabPath,
  isPlatformDictTab,
  resolvePlatformDictTabFromPath,
  type PlatformDictTab,
} from '@tiny-platform/ui-infrastructure/utils/platformRuntime'
import {
  getPlatformVisibleDictTypes,
  getPlatformDictOverrides,
  getPlatformDictOverrideDetails,
  type DictTypeItem,
  type PlatformDictOverrideSummary,
  type PlatformDictOverrideDetail,
} from '@tiny-platform/dict-ui/api/dict'

const authorization = usePlatformDictionaryAuthorization()
const canSummary = computed(() => authorization.allows('override', 'summary'))
const canDetail = computed(() => authorization.allows('override', 'read'))
const canTypeRead = computed(() => authorization.allows('type', 'read'))
let summaryGeneration = 0
let detailGeneration = 0
let optionsGeneration = 0

const route = useRoute()
const router = useRouter()

const presentation = useDictionaryPresentation(true)
const availableTabs = computed(() => (['type', 'item', 'overrides'] as const).filter(key =>
  presentation.visible(key) && (key === 'overrides' ? canSummary.value : authorization.allows(key, 'read'))))
const activeTab = computed(() => {
  const requested = resolvePlatformDictTabFromPath(route.path)
  return requested ? availableTabs.value.find(tab => tab === requested) : availableTabs.value[0]
})
const dictItemRef = ref<InstanceType<typeof DictItem> | null>(null)
const dictTypeOptions = ref<DictTypeItem[]>([])
const selectedDictTypeId = ref<number | undefined>(undefined)
const selectedTenantId = ref<number | undefined>(undefined)
const selectedTenantLabel = ref('')
const summaryLoading = ref(false)
const detailLoading = ref(false)
const overrideSummaries = ref<PlatformDictOverrideSummary[]>([])
const overrideDetails = ref<PlatformDictOverrideDetail[]>([])

const summaryColumns = [
  { title: '租户ID', dataIndex: 'tenantId' },
  { title: '租户编码', dataIndex: 'tenantCode' },
  { title: '租户名称', dataIndex: 'tenantName' },
  { title: '平台基线项数', dataIndex: 'baselineCount' },
  { title: '覆盖项数', dataIndex: 'overriddenCount' },
  { title: '继承项数', dataIndex: 'inheritedCount' },
  { title: '孤儿覆盖项数', dataIndex: 'orphanOverlayCount' },
  { title: '操作', dataIndex: 'action' },
]

const detailColumns = [
  { title: '字典值', dataIndex: 'value' },
  { title: '状态', dataIndex: 'status' },
  { title: '平台标签', dataIndex: 'baselineLabel' },
  { title: '租户标签', dataIndex: 'overlayLabel' },
  { title: '生效标签', dataIndex: 'effectiveLabel' },
  { title: '差异', dataIndex: 'labelChanged' },
]

function replaceTabRoute(tab: PlatformDictTab) {
  return router.replace({
    path: buildPlatformDictTabPath(tab),
    query: buildPlatformDictRouteQuery(route.query),
  })
}

function handleTabChange(key: string | number) {
  const nextTab = String(key)
  if (!isPlatformDictTab(nextTab) || !availableTabs.value.includes(nextTab)) {
    return
  }
  void replaceTabRoute(nextTab)
}

async function handleViewItems(dictTypeId: number) {
  if (!availableTabs.value.includes('item')) return
  await replaceTabRoute('item')
  await nextTick()
  dictItemRef.value?.setDictTypeId(dictTypeId)
}

async function loadTypeOptions() {
  const own = ++optionsGeneration
  const valid = authorization.capture('type', 'read')
  if (activeTab.value !== 'overrides' || !valid()) { dictTypeOptions.value = []; return }
  const rows = await getPlatformVisibleDictTypes()
  if (own === optionsGeneration && valid()) dictTypeOptions.value = rows
}

async function loadOverrideSummary() {
  const own = ++summaryGeneration
  const valid = authorization.capture('override', 'summary')
  if (activeTab.value !== 'overrides' || !valid()) { overrideSummaries.value = []; return }
  if (!selectedDictTypeId.value) {
    overrideSummaries.value = []
    return
  }
  summaryLoading.value = true
  try {
    const rows = await getPlatformDictOverrides(selectedDictTypeId.value)
    if (own !== summaryGeneration || !valid()) return
    overrideSummaries.value = rows
  } catch (error: any) {
    if (own !== summaryGeneration || !valid()) return
    message.error('加载租户覆盖摘要失败: ' + (error?.message || '未知错误'))
  } finally {
    if (own !== summaryGeneration || !valid()) return
    summaryLoading.value = false
  }
}

async function selectTenant(record: PlatformDictOverrideSummary | Record<string, any>) {
  const own = ++detailGeneration
  const valid = authorization.capture('override', 'read')
  if (activeTab.value !== 'overrides' || !valid()) return
  if (!selectedDictTypeId.value) {
    return
  }
  const tenantId = Number(record.tenantId)
  if (!Number.isFinite(tenantId)) {
    message.warning('租户覆盖摘要数据异常，缺少 tenantId')
    return
  }
  selectedTenantId.value = tenantId
  selectedTenantLabel.value = String(record.tenantName || record.tenantCode || tenantId)
  detailLoading.value = true
  try {
    const rows = await getPlatformDictOverrideDetails(selectedDictTypeId.value, tenantId)
    if (own !== detailGeneration || !valid()) return
    overrideDetails.value = rows
  } catch (error: any) {
    if (own !== detailGeneration || !valid()) return
    message.error('加载租户覆盖明细失败: ' + (error?.message || '未知错误'))
  } finally {
    if (own !== detailGeneration || !valid()) return
    detailLoading.value = false
  }
}

function handleTypeChanged() {
  detailGeneration++; detailLoading.value = false; overrideSummaries.value = []
  selectedTenantId.value = undefined
  selectedTenantLabel.value = ''
  overrideDetails.value = []
  void loadOverrideSummary()
}

function statusColor(status: string) {
  if (status === 'OVERRIDDEN') return 'orange'
  if (status === 'INHERITED') return 'green'
  return 'red'
}

watch([authorization.context, activeTab], async () => {
  optionsGeneration++; summaryGeneration++; detailGeneration++
  dictTypeOptions.value = []; overrideSummaries.value = []; overrideDetails.value = []
  selectedDictTypeId.value = undefined; selectedTenantId.value = undefined; selectedTenantLabel.value = ''
  summaryLoading.value = false; detailLoading.value = false
  if (activeTab.value !== 'overrides') return
  const generation = optionsGeneration + 1
  await loadTypeOptions()
  if (generation !== optionsGeneration) return
  selectedDictTypeId.value = dictTypeOptions.value[0]?.id
  if (selectedDictTypeId.value != null) await loadOverrideSummary()
}, { immediate: true, flush: 'sync' })
onBeforeUnmount(() => { optionsGeneration++; summaryGeneration++; detailGeneration++ })

defineExpose({
  loadOverrideSummary,
  selectTenant,
})
</script>

<style scoped>
.content-container {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: #fff;
}

.content-card,
.platform-dict-page {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  background: #fff;
}

:deep(.platform-dict-tabs) {
  display: flex;
  flex: 1;
  flex-direction: column;
  height: 100%;
  min-height: 0;
}

:deep(.platform-dict-tabs > .ant-tabs-nav) {
  margin-bottom: 0;
  padding: 0 24px;
}

:deep(.platform-dict-tabs > .ant-tabs-nav::before) {
  border-bottom-color: #e5e7eb;
}

:deep(.platform-dict-tabs > .ant-tabs-nav .ant-tabs-tab) {
  padding: 10px 4px 14px;
  font-weight: 600;
}

:deep(.platform-dict-tabs > .ant-tabs-content-holder) {
  flex: 1;
  min-height: 0;
  overflow: hidden;
}

:deep(.platform-dict-tabs .ant-tabs-content),
:deep(.platform-dict-tabs .ant-tabs-tabpane),
:deep(.platform-dict-tabs .ant-tabs-tabpane-active) {
  height: 100%;
  min-height: 0;
}

:deep(.platform-dict-tabs .ant-tabs-tabpane-active) {
  display: flex;
  flex-direction: column;
}

:deep(.platform-dict-tabs .ant-tabs-tabpane-hidden) {
  display: none !important;
}

:deep(.platform-dict-tabs .dict-type-container),
:deep(.platform-dict-tabs .dict-item-container) {
  flex: 1;
  min-height: 0;
  width: 100%;
}

.overrides-panel {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding: 24px;
}
.hint {
  margin: 12px 0;
}
.detail-title {
  margin-bottom: 8px;
  font-weight: 600;
}

@media (max-width: 960px) {
  :deep(.platform-dict-tabs > .ant-tabs-nav) {
    padding: 0 16px;
  }
}
</style>
