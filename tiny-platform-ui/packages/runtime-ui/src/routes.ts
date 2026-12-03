import type { RouteRecordRaw } from 'vue-router'
import { buildPlatformSchedulingTabPath, buildPlatformProcessTabPath } from '@tiny-platform/ui-infrastructure/utils/platformRuntime'
export const rootRoutes: RouteRecordRaw[] = [

]
export const layoutRoutes: RouteRecordRaw[] = [
{
        path: 'platform/scheduling',
        name: 'PlatformSchedulingModule',
        redirect: () => ({
          path: buildPlatformSchedulingTabPath('chain'),
          query: {},
        }),
        meta: { requiresAuth: true, title: '平台调度管理' },
      },
{
        path: 'platform/scheduling/chain',
        name: 'PlatformSchedulingChain',
        component: () => import('@tiny-platform/runtime-ui/pages/runtime/PlatformSchedulingModule.vue'),
        meta: { requiresAuth: true, title: '平台任务链管理' },
      },
{
        path: 'platform/scheduling/task',
        name: 'PlatformSchedulingTask',
        component: () => import('@tiny-platform/runtime-ui/pages/runtime/PlatformSchedulingModule.vue'),
        meta: { requiresAuth: true, title: '平台任务管理' },
      },
{
        path: 'platform/scheduling/task-type',
        name: 'PlatformSchedulingTaskType',
        component: () => import('@tiny-platform/runtime-ui/pages/runtime/PlatformSchedulingModule.vue'),
        meta: { requiresAuth: true, title: '平台任务类型' },
      },
{
        path: 'platform/scheduling/history',
        name: 'PlatformSchedulingHistory',
        component: () => import('@tiny-platform/runtime-ui/pages/runtime/PlatformSchedulingModule.vue'),
        meta: { requiresAuth: true, title: '平台运行历史' },
      },
{
        path: 'platform/process',
        name: 'PlatformProcessModule',
        redirect: () => ({
          path: buildPlatformProcessTabPath('definition'),
          query: {},
        }),
        meta: { requiresAuth: true, title: '平台流程管理' },
      },
{
        path: 'platform/process/modeling',
        name: 'PlatformProcessModeling',
        component: () => import('@tiny-platform/runtime-ui/pages/runtime/PlatformProcessModule.vue'),
        meta: { requiresAuth: true, title: '平台流程建模' },
      },
{
        path: 'platform/process/deployment',
        name: 'PlatformProcessDeployment',
        component: () => import('@tiny-platform/runtime-ui/pages/runtime/PlatformProcessModule.vue'),
        meta: { requiresAuth: true, title: '平台流程部署' },
      },
{
        path: 'platform/process/definition',
        name: 'PlatformProcessDefinition',
        component: () => import('@tiny-platform/runtime-ui/pages/runtime/PlatformProcessModule.vue'),
        meta: { requiresAuth: true, title: '平台流程定义' },
      },
{
        path: 'platform/process/instance',
        name: 'PlatformProcessInstance',
        component: () => import('@tiny-platform/runtime-ui/pages/runtime/PlatformProcessModule.vue'),
        meta: { requiresAuth: true, title: '平台流程实例' },
      },
{
        path: 'platform/process/task',
        name: 'PlatformProcessTask',
        component: () => import('@tiny-platform/runtime-ui/pages/runtime/PlatformProcessModule.vue'),
        meta: { requiresAuth: true, title: '平台流程任务管理' },
      },
{
        path: 'platform/scheduling/chain/detail',
        name: 'PlatformChainDetail',
        component: () => import('@tiny-platform/scheduling-ui/pages/ChainDetail.vue'),
        meta: { requiresAuth: true, title: '平台任务链编排' },
      },
{
        path: 'platform/scheduling/chain/history',
        name: 'PlatformChainHistory',
        component: () => import('@tiny-platform/scheduling-ui/pages/ChainHistory.vue'),
        meta: { requiresAuth: true, title: '平台任务链运行历史' },
      }
]
