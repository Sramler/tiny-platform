import type { RouteRecordRaw, RouteLocation } from 'vue-router'

export function createSchedulingDetailRoutes(): RouteRecordRaw[] {
  return [
    {
      path: 'scheduling/chain/detail',
      name: 'ChainDetail',
      component: () => import('./pages/ChainDetail.vue'),
      meta: { requiresAuth: true, title: '任务链编排' },
    },
    {
      path: 'scheduling/chain/history',
      name: 'ChainHistory',
      component: () => import('./pages/ChainHistory.vue'),
      meta: { requiresAuth: true, title: '任务链运行记录' },
    },
  ]
}

export function createSchedulingRoutes(): RouteRecordRaw[] {
  return [
    { path:'scheduling/log',name:'SchedulingExecutionLog',component:()=>import('./pages/ExecutionLog.vue'),meta:{requiresAuth:true,title:'任务日志'} },
    { path: 'scheduling/chain', name: 'SchedulingChain', component: () => import('./pages/Chain.vue'), meta: { requiresAuth: true, title: '任务链管理' } },
    { path: 'scheduling/task', name: 'SchedulingTask', component: () => import('./pages/Task.vue'), meta: { requiresAuth: true, title: '任务管理' } },
    { path: 'scheduling/task-type', name: 'SchedulingTaskType', redirect: '/scheduling/task', meta: { requiresAuth: true, title: '任务管理' } },
    { path: 'scheduling/audit', name: 'SchedulingAudit', component: () => import('./pages/Audit.vue'), meta: { requiresAuth: true, title: '调度审计' } },
    ...createSchedulingDetailRoutes(),
  ]
}
