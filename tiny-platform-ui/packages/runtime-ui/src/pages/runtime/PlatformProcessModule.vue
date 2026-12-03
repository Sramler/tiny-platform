<template>
  <div class="content-container">
    <div class="content-card platform-runtime-module">
      <div v-if="!isPlatformScope" class="platform-runtime-guard">
        <div class="platform-runtime-kicker">Platform Scope Required</div>
        <h3>当前页面只支持 PLATFORM 作用域</h3>
        <p>平台流程管理需要平台登录态。当前会话不是 PLATFORM 作用域，已阻止加载。</p>
      </div>

      <div v-else-if="!canAccessWorkflow" class="platform-runtime-guard">
        <p role="status">{{ presentation.loading.value ? '正在读取流程页签' : '当前没有可用的流程页签。' }}</p>
      </div>

      <template v-else>
        <a-tabs
          :active-key="activeTab"
          class="platform-runtime-tabs"
          destroy-inactive-tab-pane
          @change="handleTabChange"
        >
          <a-tab-pane v-for="tab in tabs" :key="tab.key" :tab="tab.title">
            <component v-if="tab.key === activeTab" :is="tab.component" :key="tab.key" v-bind="tab.key === 'modeling' ? { visibleTabs: modelingTabs } : {}" />
          </a-tab-pane>
        </a-tabs>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useUiActionProjection } from '@tiny-platform/access-control-ui/composables/useUiActionProjection'
import { useRoute, useRouter } from 'vue-router'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { usePlatformScope } from '@tiny-platform/ui-infrastructure/composables/usePlatformScope'
import {
  buildPlatformProcessRouteQuery,
  buildPlatformProcessTabPath,
  resolvePlatformProcessTabFromPath,
} from '@tiny-platform/ui-infrastructure/utils/platformRuntime'
import ProcessDefinition from '@tiny-platform/workflow-ui/pages/definition'
import ProcessInstance from '@tiny-platform/workflow-ui/pages/instance'
import ProcessModeling from '@tiny-platform/workflow-ui/pages/modeling'
import ProcessTask from '@tiny-platform/workflow-ui/pages/task'

const route = useRoute()
const router = useRouter()
const { user } = useAuth()
const { isPlatformScope } = usePlatformScope()

const presentation = useUiActionProjection(ref('/platform/process'), isPlatformScope)
const definitions = [
  { key: 'modeling', title: '流程建模', action: 'workflow:model:read', component: ProcessModeling },
  { key: 'definition', title: '流程定义', action: 'workflow:definition:list', component: ProcessDefinition },
  { key: 'instance', title: '流程实例', action: 'workflow:instance:list', component: ProcessInstance },
  { key: 'task', title: '任务管理', action: 'workflow:task:list', component: ProcessTask },
]
const tabs = computed(() => definitions.filter(tab =>
  presentation.visible('process-' + tab.key) && runtimeAuthorities(user.value).includes(tab.action)))
const modelingTabs = computed(() => ({
  drafts: presentation.visible('process-model-drafts'),
  design: presentation.visible('process-model-design'),
}))
const canAccessWorkflow = computed(() => tabs.value.length > 0)
function resolveActiveTab() {
  const requested = resolvePlatformProcessTabFromPath(route.path)
  if (!requested) return tabs.value.find(tab => tab.key === 'definition')?.key ?? tabs.value[0]?.key
  return tabs.value.find(tab => tab.key === requested)?.key
}

const activeTab = computed(resolveActiveTab)

function handleTabChange(key: string | number) {
  const nextTab = String(key)
  if (!tabs.value.some((tab) => tab.key === nextTab)) {
    return
  }
  router.replace({
    path: buildPlatformProcessTabPath(nextTab),
    query: buildPlatformProcessRouteQuery(route.query),
  })
}
</script>

<style scoped>
.platform-runtime-module {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
}

.content-container,
.content-card {
  height: 100%;
}

.content-container {
  display: flex;
  flex-direction: column;
  background: #fff;
}

.content-card {
  background: #fff;
}

:deep(.platform-runtime-tabs) {
  display: flex;
  flex: 1;
  flex-direction: column;
  height: 100%;
  min-height: 0;
}

:deep(.platform-runtime-tabs > .ant-tabs-content-holder) {
  flex: 1;
  min-height: 0;
}

:deep(.platform-runtime-tabs > .ant-tabs-nav) {
  margin-bottom: 0;
  padding: 0 24px;
}

:deep(.platform-runtime-tabs > .ant-tabs-nav::before) {
  border-bottom-color: #e5e7eb;
}

:deep(.platform-runtime-tabs > .ant-tabs-nav .ant-tabs-tab) {
  padding: 10px 4px 14px;
  font-weight: 600;
}

:deep(.platform-runtime-tabs .ant-tabs-content),
:deep(.platform-runtime-tabs .ant-tabs-tabpane),
:deep(.platform-runtime-tabs .ant-tabs-tabpane-active) {
  height: 100%;
  min-height: 0;
}

:deep(.platform-runtime-tabs .ant-tabs-tabpane-active) {
  display: flex;
  flex-direction: column;
}

:deep(.platform-runtime-tabs .ant-tabs-tabpane-hidden) {
  display: none !important;
}

:deep(.platform-runtime-tabs .ant-table-thead > tr > th),
:deep(.platform-runtime-tabs .ant-table-tbody > tr > td) {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

:deep(.platform-runtime-tabs .ant-table-cell .ant-typography) {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  vertical-align: bottom;
}

.platform-runtime-guard h3 {
  margin: 4px 0 8px;
}

.platform-runtime-kicker {
  color: #1677ff;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.08em;
  text-transform: uppercase;
}

.platform-runtime-guard {
  border: 1px solid #e6f4ff;
  border-radius: 12px;
  background: linear-gradient(135deg, #f8fbff 0%, #ffffff 100%);
  padding: 24px;
}

@media (max-width: 960px) {
  :deep(.platform-runtime-tabs > .ant-tabs-nav) {
    padding: 0 16px;
  }
}
</style>
