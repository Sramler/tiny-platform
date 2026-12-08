import type { TinyUiModule } from '@tiny-platform/ui-contracts'
import { createTinyUiCapability } from '@tiny-platform/ui-contracts'
import type { SchedulingUiHost } from './host'
import { configureSchedulingUi } from './host'
import { createSchedulingRoutes } from './routes'

const pages = [
  ['scheduling/Chain.vue', () => import('./pages/Chain.vue')],
  ['scheduling/ChainDetail.vue', () => import('./pages/ChainDetail.vue')],
  ['scheduling/ChainHistory.vue', () => import('./pages/ChainHistory.vue')],
  ['scheduling/Task.vue', () => import('./pages/Task.vue')],
  ['scheduling/ExecutionLog.vue', () => import('./pages/ExecutionLog.vue')],
  ['scheduling/Cluster.vue', () => import('./pages/Cluster.vue')],
  ['scheduling/TaskType.vue', () => import('./pages/LegacyTaskManagement.vue')],
  ['scheduling/Audit.vue', () => import('./pages/Audit.vue')],
] as const

export const schedulingHostCapability = createTinyUiCapability<SchedulingUiHost>('@tiny-platform/scheduling-ui/host')

export const schedulingUiModule: TinyUiModule = {
  id: 'scheduling',
  apiVersion: '1.0.0',
  configure: (host) => configureSchedulingUi(host.capabilities.require(schedulingHostCapability)),
  routes: createSchedulingRoutes(),
  pages: pages.map(([key, load]) => ({ key, load })),
}
