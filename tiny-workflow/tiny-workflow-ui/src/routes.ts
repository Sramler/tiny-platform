import type { RouteRecordRaw } from 'vue-router'

export function createWorkflowRoutes(): RouteRecordRaw[] {
  return [
    { path: 'process/modeling', name: 'WorkflowModeling', component: () => import('./pages/Modeling.vue'), meta: { requiresAuth: true, title: '流程建模' } },
    { path: 'process/deployment', name: 'WorkflowDeployment', component: () => import('./pages/Deployment.vue'), meta: { requiresAuth: true, title: '流程部署' } },
    { path: 'process/definition', name: 'WorkflowDefinition', component: () => import('./pages/Definition.vue'), meta: { requiresAuth: true, title: '流程定义' } },
    { path: 'process/instance', name: 'WorkflowInstance', component: () => import('./pages/Instance.vue'), meta: { requiresAuth: true, title: '流程实例' } },
    { path: 'process/task', name: 'WorkflowTask', component: () => import('./pages/Task.vue'), meta: { requiresAuth: true, title: '流程任务' } },
  ]
}
