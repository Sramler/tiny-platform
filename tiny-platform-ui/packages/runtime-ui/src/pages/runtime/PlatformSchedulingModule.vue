<template>
  <div class="content-container">
    <div class="content-card platform-runtime-module">
      <div v-if="!isPlatformScope" class="platform-runtime-guard">
        <div class="platform-runtime-kicker">Platform Scope Required</div>
        <h3>当前页面只支持 PLATFORM 作用域</h3>
        <p>平台调度管理需要平台登录态。当前会话不是 PLATFORM 作用域，已阻止加载。</p>
      </div>

      <div v-else-if="!canAccessScheduling" class="platform-runtime-guard">
        <p role="status">{{ presentation.loading.value ? '正在读取调度页签' : '当前没有可用的调度页签。' }}</p>
      </div>

      <template v-else>
        <a-tabs
          :active-key="activeTab"
          class="platform-runtime-tabs"
          destroy-inactive-tab-pane
          @change="handleTabChange"
        >
          <a-tab-pane v-for="tab in tabs" :key="tab.key" :tab="tab.title">
            <component v-if="tab.key === activeTab" v-show="!editingChain" :is="tab.component" :key="['history','logs'].includes(tab.key)?route.fullPath:route.path" />
            <SchedulingChainDetail v-if="tab.key === 'chain' && editingChain" :key="String(route.query.id)" workspace />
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

const presentation = useUiActionProjection(ref('/platform/scheduling'), isPlatformScope)
const schedulingAuthorities = computed(() => runtimeAuthorities(user.value))
const tabs = computed(() => {
  const has = (action: string) => schedulingAuthorities.value.includes(action)
  return [
    ...(has('platform:scheduling:chain:list') ? [{ key: 'chain', title: '任务链管理', component: SchedulingChain }] : []),
    ...(has('platform:scheduling:task:list') ? [{ key: 'task', title: '任务管理', component: SchedulingTask }] : []),
    ...(has('platform:scheduling:instance:list') ? [{ key: 'logs', title: '任务日志', component: SchedulingExecutionLog }] : []),
    ...(has('platform:scheduling:run:list') ? [{ key: 'history', title: '任务链运行历史', component: SchedulingChainHistory }] : []),
    ...(has('platform:scheduling:audit:list') ? [{ key: 'audit', title: '审计日志', component: SchedulingAudit }] : []),
    ...(has('platform:scheduling:cluster:read') ? [{ key: 'cluster', title: '集群监控', component: SchedulingCluster }] : []),
  ].filter(tab => presentation.visible('scheduling-' + tab.key))
})

const canAccessScheduling = computed(() => tabs.value.length > 0)

function resolveActiveTab() {
  const selected = route.query.panel === 'logs' ? 'logs'
    : route.query.panel === 'cluster' ? 'cluster'
    : resolvePlatformSchedulingTabFromPath(route.path) ?? tabs.value[0]?.key
  const tab = selected === 'taskType' ? 'task' : selected
  return tabs.value.some(candidate => candidate.key === tab) ? tab : undefined
}

const activeTab = computed(resolveActiveTab)
const editingChain = computed(() => activeTab.value === 'chain' && route.query.editor === '1' && !!route.query.id)

function handleTabChange(key: string | number) {
  const nextTab = key === 'taskType' ? 'task' : String(key)
  if (!tabs.value.some((tab) => tab.key === nextTab)) {
    return
  }
  const query = buildPlatformSchedulingQuery(route.query)
  delete query.editor
  delete query.id
  delete query.panel
  delete query.taskId
  delete query.chainId
  delete query.instanceId
  delete query.attempt
  if (nextTab === 'logs') query.panel = 'logs'
  if (nextTab === 'cluster') query.panel = 'cluster'
  router.replace({
    path: buildPlatformSchedulingTabPath(nextTab === 'cluster' ? 'chain' : nextTab === 'logs' ? 'task' : nextTab),
    query,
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
  overflow: hidden;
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
  overflow: hidden;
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
