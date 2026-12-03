import type { TinyUiModule } from '@tiny-platform/ui-contracts'
import { createTinyUiCapability } from '@tiny-platform/ui-contracts'
import type { WorkflowUiHost } from './host'
import { configureWorkflowUi } from './host'
import { createWorkflowRoutes } from './routes'

const pages = [
  ['process/Modeling.vue', () => import('./pages/Modeling.vue')],
  ['process/Deployment.vue', () => import('./pages/Deployment.vue')],
  ['process/Definition.vue', () => import('./pages/Definition.vue')],
  ['process/Instance.vue', () => import('./pages/Instance.vue')],
  ['process/task.vue', () => import('./pages/Task.vue')],
  ['process/modeling/ProcessDesigner.vue', () => import('./pages/modeling/ProcessDesigner.vue')],
  ['process/modeling/ProcessDraftList.vue', () => import('./pages/modeling/ProcessDraftList.vue')],
] as const

export const workflowHostCapability = createTinyUiCapability<WorkflowUiHost>('@tiny-platform/workflow-ui/host')

export const workflowUiModule: TinyUiModule = {
  id: 'workflow',
  apiVersion: '1.0.0',
  configure: (host) => configureWorkflowUi(host.capabilities.require(workflowHostCapability)),
  routes: createWorkflowRoutes(),
  pages: pages.map(([key, load]) => ({ key, load })),
}
