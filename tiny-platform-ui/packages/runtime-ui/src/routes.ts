import type { RouteRecordRaw } from 'vue-router'

export const loadPlatformScheduling = () => import('@tiny-platform/runtime-ui/pages/runtime/PlatformSchedulingModule.vue')
export const platformSchedulingTabMeta = {
  requiresAuth: true,
  navigationTabGroup: 'platform-scheduling',
  navigationTabTitle: '平台调度管理',
  reusePageShell: true,
}

const loadPlatformProcess = () => import('@tiny-platform/runtime-ui/pages/runtime/PlatformProcessModule.vue')
const platformProcessTabMeta = {
  requiresAuth: true,
  navigationTabGroup: 'platform-process',
  navigationTabTitle: '平台流程管理',
  reusePageShell: true,
}

export const rootRoutes: RouteRecordRaw[] = [

]
export const layoutRoutes: RouteRecordRaw[] = [
{
        path: 'platform/scheduling',
        name: 'PlatformSchedulingModule',
        component: loadPlatformScheduling,
        meta: { ...platformSchedulingTabMeta, title: '平台调度管理' },
      },
{
        path: 'platform/scheduling/chain',
        name: 'PlatformSchedulingChain',
        component: loadPlatformScheduling,
        meta: { ...platformSchedulingTabMeta, title: '平台任务链管理' },
      },
{
        path: 'platform/scheduling/task',
        name: 'PlatformSchedulingTask',
        component: loadPlatformScheduling,
        meta: { ...platformSchedulingTabMeta, title: '平台任务管理' },
      },
{
        path: 'platform/scheduling/task-type',
        name: 'PlatformSchedulingTaskType',
        component: loadPlatformScheduling,
        meta: { ...platformSchedulingTabMeta, title: '平台任务类型' },
      },
{
        path: 'platform/scheduling/logs',
        name: 'PlatformSchedulingLogs',
        component: loadPlatformScheduling,
        meta: { ...platformSchedulingTabMeta, title: '平台任务日志' },
      },
{
        path: 'platform/scheduling/history',
        name: 'PlatformSchedulingHistory',
        component: loadPlatformScheduling,
        meta: { ...platformSchedulingTabMeta, title: '平台运行历史' },
      },
{
        path: 'platform/scheduling/cluster',
        name: 'PlatformSchedulingCluster',
        component: loadPlatformScheduling,
        meta: { ...platformSchedulingTabMeta, title: '平台集群监控' },
      },
{
        path: 'platform/process',
        name: 'PlatformProcessModule',
        component: loadPlatformProcess,
        meta: { ...platformProcessTabMeta, title: '平台流程管理' },
      },
{
        path: 'platform/process/modeling',
        name: 'PlatformProcessModeling',
        component: loadPlatformProcess,
        meta: { ...platformProcessTabMeta, title: '平台流程建模' },
      },
{
        path: 'platform/process/deployment',
        name: 'PlatformProcessDeployment',
        component: loadPlatformProcess,
        meta: { ...platformProcessTabMeta, title: '平台流程部署' },
      },
{
        path: 'platform/process/definition',
        name: 'PlatformProcessDefinition',
        component: loadPlatformProcess,
        meta: { ...platformProcessTabMeta, title: '平台流程定义' },
      },
{
        path: 'platform/process/instance',
        name: 'PlatformProcessInstance',
        component: loadPlatformProcess,
        meta: { ...platformProcessTabMeta, title: '平台流程实例' },
      },
{
        path: 'platform/process/task',
        name: 'PlatformProcessTask',
        component: loadPlatformProcess,
        meta: { ...platformProcessTabMeta, title: '平台流程任务管理' },
      },
{
        path: 'platform/scheduling/chain/detail',
        name: 'PlatformChainDetail',
        component: () => import('@tiny-platform/scheduling-ui/pages/ChainDetail.vue'),
        meta: { ...platformSchedulingTabMeta, title: '平台任务链编排' },
      },
{
        path: 'platform/scheduling/chain/history',
        name: 'PlatformChainHistory',
        component: () => import('@tiny-platform/scheduling-ui/pages/ChainHistory.vue'),
        meta: { ...platformSchedulingTabMeta, title: '平台任务链运行历史' },
      }
]
