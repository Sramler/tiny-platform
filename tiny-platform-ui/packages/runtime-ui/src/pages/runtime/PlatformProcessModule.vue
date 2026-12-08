<template>
  <div class="content-container">
    <div class="content-card platform-runtime-module">
      <div v-if="!isPlatformScope" class="platform-runtime-guard">
        <div class="platform-runtime-kicker">Platform Scope Required</div>
        <h3>当前页面只支持 PLATFORM 作用域</h3>
        <p>平台流程管理需要平台登录态。当前会话不是 PLATFORM 作用域，已阻止加载。</p>
      </div>

      <div v-else-if="!canAccessWorkflow && presentation.loading.value" class="workflow-loading" role="status">
        <a-spin />正在加载平台流程管理…
      </div>

      <div v-else-if="!canAccessWorkflow" class="platform-runtime-guard">
        <template v-if="presentation.failed.value">
          <p role="alert">平台流程管理加载失败，请重试。</p>
          <a-button @click="presentation.refresh()">重试</a-button>
        </template>
        <p v-else role="status">当前没有可用的流程页签。</p>
      </div>

      <template v-else>
        <RoutePageTabBar :active-path="route.path" :tabs="tabs" @change="handleTabChange" />
        <div v-if="activeTab" class="platform-runtime-panel">
          <component
            :is="activeTab.component"
            :key="activeTab.path"
            v-bind="activeTab.key === 'modeling' ? { visibleTabs: modelingTabs } : activeTab.key === 'task' ? { inbox: inboxOnly } : {}"
          />
        </div>
        <p v-else-if="route.path !== processRoot" class="platform-runtime-guard" role="status">
          当前流程页签不可用，请选择其他页签。
        </p>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watchEffect } from 'vue'
import { useUiActionProjection } from '@tiny-platform/access-control-ui/composables/useUiActionProjection'
import RoutePageTabBar from '@tiny-platform/ui-infrastructure/components/RoutePageTabBar.vue'
import { useRoute, useRouter } from 'vue-router'
import { usePlatformScope } from '@tiny-platform/ui-infrastructure/composables/usePlatformScope'
import {
  buildPlatformProcessRouteQuery,
  buildPlatformProcessTabPath,
} from '@tiny-platform/ui-infrastructure/utils/platformRuntime'
import ProcessDefinition from '@tiny-platform/workflow-ui/pages/definition'
import ProcessDeployment from '@tiny-platform/workflow-ui/pages/deployment'
import ProcessInstance from '@tiny-platform/workflow-ui/pages/instance'
import ProcessModeling from '@tiny-platform/workflow-ui/pages/modeling'
import ProcessTask from '@tiny-platform/workflow-ui/pages/task'

const route = useRoute()
const router = useRouter()
const { isPlatformScope } = usePlatformScope()

const processRoot = '/platform/process'
const presentation = useUiActionProjection(ref(processRoot), isPlatformScope)
const definitions = [
  { key: 'modeling', title: '流程建模', component: ProcessModeling },
  { key: 'deployment', title: '流程部署', component: ProcessDeployment },
  { key: 'definition', title: '流程定义', component: ProcessDefinition },
  { key: 'instance', title: '流程实例', component: ProcessInstance },
  { key: 'task', title: '任务管理', component: ProcessTask },
].map(tab => ({ ...tab, path: buildPlatformProcessTabPath(tab.key) }))
const visibleTabs = computed(() => definitions.filter(tab => presentation.visible('process-' + tab.key)))
const inboxOnly = computed(() => visibleTabs.value.length === 1 && visibleTabs.value[0]?.key === 'task')
const tabs = computed(() => visibleTabs.value.map(tab => inboxOnly.value ? { ...tab, title: '我的待办' } : tab))
const modelingTabs = computed(() => ({
  drafts: presentation.visible('process-model-drafts'),
  design: presentation.visible('process-model-design'),
}))
const canAccessWorkflow = computed(() => tabs.value.length > 0)
const activeTab = computed(() => tabs.value.find(tab => tab.path === route.path))

watchEffect(() => {
  if (!isPlatformScope.value || route.path !== processRoot) return
  const defaultTab = tabs.value.find(tab => tab.key === 'definition') ?? tabs.value[0]
  if (defaultTab) {
    void router.replace({ path: defaultTab.path, query: buildPlatformProcessRouteQuery(route.query) })
  }
})

function handleTabChange(path: string | number) {
  const nextTab = tabs.value.find(tab => tab.path === path)
  if (nextTab) void router.push(nextTab.path)
}
</script>

<style scoped>
.platform-runtime-module,
.platform-runtime-panel {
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

.workflow-loading {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12px;
  min-height: 240px;
  color: #666;
}

.platform-runtime-panel :deep(.ant-table-thead > tr > th),
.platform-runtime-panel :deep(.ant-table-tbody > tr > td) {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.platform-runtime-panel :deep(.ant-table-cell .ant-typography) {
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

</style>
