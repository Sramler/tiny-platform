<template>
  <div class="content-container">
    <div class="content-card platform-runtime-module">
      <div v-if="!isPlatformScope" class="platform-runtime-guard">
        <div class="platform-runtime-kicker">Platform Scope Required</div>
        <h3>当前页面只支持 PLATFORM 作用域</h3>
        <p>平台调度管理需要平台登录态。当前会话不是 PLATFORM 作用域，已阻止加载。</p>
      </div>

      <div v-else-if="!tabs.length && presentation.loading.value" class="scheduling-loading" role="status">
        <a-spin />正在加载平台调度管理…
      </div>

      <div v-else-if="!tabs.length" class="platform-runtime-guard">
        <template v-if="presentation.failed.value">
          <p role="alert">平台调度管理加载失败，请重试。</p>
          <a-button @click="presentation.refresh()">重试</a-button>
        </template>
        <template v-else>
          <p role="status">当前没有可用的调度页签。</p>
          <p v-if="!hasSchedulingListAuthority">当前会话没有平台调度列表权限，请检查角色业务授权。</p>
          <p v-else>请检查角色导航中是否显式选择了调度页签，以及页签的权限和接口依赖是否满足。</p>
        </template>
      </div>

      <template v-else>
        <RoutePageTabBar :active-path="activeTab?.path ?? route.path" :tabs="tabs" @change="handleTabChange" />
        <div v-if="activeTab && !legacyPanel" class="platform-runtime-panel">
          <component
            v-show="!editingChain"
            :is="activeTab.component"
            :key="activeTab.key === 'history' || activeTab.key === 'logs' ? route.fullPath : route.path"
          />
          <SchedulingChainDetail v-if="editingChain" :key="String(route.query.id)" workspace />
        </div>
        <p v-else-if="!activeTab && route.path !== schedulingRoot" class="platform-runtime-guard" role="status">
          当前调度页签不可用，请选择其他页签。
        </p>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watchEffect } from 'vue'
import { useUiActionProjection } from '@tiny-platform/access-control-ui/composables/useUiActionProjection'
import { useRoute, useRouter } from 'vue-router'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import RoutePageTabBar from '@tiny-platform/ui-infrastructure/components/RoutePageTabBar.vue'
import { usePlatformScope } from '@tiny-platform/ui-infrastructure/composables/usePlatformScope'
import {
  buildPlatformSchedulingQuery,
  buildPlatformSchedulingTabPath,
  resolvePlatformSchedulingTabFromPath,
} from '@tiny-platform/ui-infrastructure/utils/platformRuntime'
import {
  SchedulingAudit,
  SchedulingCluster,
  SchedulingChain,
  SchedulingChainDetail,
  SchedulingChainHistory,
  SchedulingTask,
  SchedulingExecutionLog,
} from '@tiny-platform/scheduling-ui'

const route = useRoute()
const router = useRouter()
const { user } = useAuth()
const { isPlatformScope } = usePlatformScope()

const schedulingRoot = '/platform/scheduling'
const presentation = useUiActionProjection(ref(schedulingRoot), isPlatformScope)
const schedulingAuthorities = computed(() => runtimeAuthorities(user.value))
const definitions = [
  { key: 'chain', title: '任务链管理', action: 'platform:scheduling:chain:list', component: SchedulingChain },
  { key: 'task', title: '任务管理', action: 'platform:scheduling:task:list', component: SchedulingTask },
  { key: 'logs', title: '任务日志', action: 'platform:scheduling:instance:list', component: SchedulingExecutionLog },
  { key: 'history', title: '任务链运行历史', action: 'platform:scheduling:run:list', component: SchedulingChainHistory },
  { key: 'audit', title: '审计日志', action: 'platform:scheduling:audit:list', component: SchedulingAudit },
  { key: 'cluster', title: '集群监控', action: 'platform:scheduling:cluster:read', component: SchedulingCluster },
].map(tab => ({ ...tab, path: buildPlatformSchedulingTabPath(tab.key) }))
const authorizedTabs = computed(() => definitions.filter(tab => schedulingAuthorities.value.includes(tab.action)))
const hasSchedulingListAuthority = computed(() => authorizedTabs.value.length > 0)
const tabs = computed(() => authorizedTabs.value.filter(tab => presentation.visible('scheduling-' + tab.key)))
const routeTab = computed(() => resolvePlatformSchedulingTabFromPath(route.path))
const legacyPanel = computed(() => {
  if (routeTab.value === 'task' && route.query.panel === 'logs') return 'logs'
  if (routeTab.value === 'chain' && route.query.panel === 'cluster') return 'cluster'
})
const activeTab = computed(() => {
  const selected = legacyPanel.value ?? (routeTab.value === 'taskType' ? 'task' : routeTab.value)
  return tabs.value.find(tab => tab.key === selected)
})
const editingChain = computed(() => activeTab.value?.key === 'chain' && route.query.editor === '1' && !!route.query.id)

watchEffect(() => {
  if (!isPlatformScope.value) return
  if (route.path === schedulingRoot) {
    const defaultTab = tabs.value[0]
    if (defaultTab) void router.replace(defaultTab.path)
    return
  }
  if (legacyPanel.value && activeTab.value) {
    const query = buildPlatformSchedulingQuery(route.query)
    delete query.panel
    void router.replace({ path: activeTab.value.path, query })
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

.platform-runtime-panel {
  overflow: hidden;
}

.scheduling-loading {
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
