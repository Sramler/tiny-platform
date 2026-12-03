import { describe, it, expect } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'
import { createSchedulingRoutes } from '../../../tiny-scheduling/tiny-scheduling-ui/src/routes'
import { layoutRoutes } from '@tiny-platform/runtime-ui/routes'

describe('Chain canonical routes and legacy links', () => {
  it.each(['', '/detail', '/history'])('tenant and platform legacy %s preserve query/hash', async suffix => {
    const routes = [...createSchedulingRoutes(), ...layoutRoutes].map(route => ({...route, path:'/'+route.path, component:undefined}))
    const router=createRouter({history:createMemoryHistory(),routes})
    for(const prefix of ['', '/platform']) {
      await router.push(`${prefix}/scheduling/chain${suffix}?id=81&activeTenantId=1#node`)
      expect(router.currentRoute.value.path).toBe(`${prefix}/scheduling/chain${suffix}`)
      expect(router.currentRoute.value.query.id).toBe('81')
      expect(router.currentRoute.value.hash).toBe('#node')
    }
  })
})
