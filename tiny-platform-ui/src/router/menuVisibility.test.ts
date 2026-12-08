import { expect, it } from 'vitest'
import type { MenuItem } from '@tiny-platform/access-control-ui/api/menu'
import { visibleBusinessRoute } from './menuVisibility'
const menus = (items: unknown[]) => items as MenuItem[]
it('requires the current exact visible business page', () => {
 expect(visibleBusinessRoute('/platform/policies',menus([{url:'/system/user'}]))).toBe(false)
 expect(visibleBusinessRoute('/system/user',menus([{url:'/system/user'}]))).toBe(true)
 expect(visibleBusinessRoute('/system/user',menus([{url:'/system/user',enabled:false}]))).toBe(false)
 expect(visibleBusinessRoute('/system/user',menus([{hidden:true,children:[{url:'/system/user'}]}]))).toBe(true)
})
it('only derives explicitly related detail pages, never arbitrary prefixes or another scope', () => {
 expect(visibleBusinessRoute('/scheduling/chain/detail',menus([{url:'/scheduling/chain'}]))).toBe(true)
 expect(visibleBusinessRoute('/platform/scheduling/chain/detail',menus([{url:'/scheduling/chain'}]))).toBe(false)
 expect(visibleBusinessRoute('/platform/tenants/21',menus([{url:'/platform/tenants'}]))).toBe(true)
 expect(visibleBusinessRoute('/platform/tenants-extra',menus([{url:'/platform/tenants'}]))).toBe(false)
 expect(visibleBusinessRoute('/scheduling/chain/detail',[])).toBe(false)
})
it('maps only the existing platform tabs and detail chain to exact server parent pages', () => {
 for (const [parent, child] of [
  ['/platform/dicts','/platform/dicts/item'],
  ['/platform/process','/platform/process/task'],
  ['/platform/role-constraints','/platform/role-constraints/violations'],
  ['/platform/scheduling','/platform/scheduling/chain/detail'],
 ]) expect(visibleBusinessRoute(child!,menus([{url:parent}]))).toBe(true)
 expect(visibleBusinessRoute('/platform/users/new-unregistered-tab',menus([{url:'/platform/users'}]))).toBe(false)
 expect(visibleBusinessRoute('/platform/process/task/arbitrary',menus([{url:'/platform/process'}]))).toBe(false)
 expect(visibleBusinessRoute('/platform/users/governance',menus([{url:'/platform/users',hidden:true}]))).toBe(false)
 expect(visibleBusinessRoute('/platform/users/governance',menus([{url:'/platform/users',children:[{url:'/platform/users/governance',hidden:true}]}]))).toBe(true)
})
it('admits only registered scheduling tabs under the visible platform scheduling menu', () => {
 const platform = menus([{url:'/platform/scheduling'}])
 const tenant = menus([{url:'/scheduling/task'}])
 for (const segment of ['chain', 'task', 'task-type', 'logs', 'history', 'audit', 'cluster', 'chain/detail', 'chain/history']) {
  const path = `/platform/scheduling/${segment}`
  expect(visibleBusinessRoute(path, platform)).toBe(true)
  expect(visibleBusinessRoute(path, tenant)).toBe(false)
 }
 expect(visibleBusinessRoute('/platform/scheduling/logs/other', platform)).toBe(false)
 expect(visibleBusinessRoute('/platform/scheduling/cluster-other', platform)).toBe(false)
 expect(visibleBusinessRoute('/platform/scheduling/cluster', menus([{url:'/platform/scheduling',enabled:false}]))).toBe(false)
})
it('preserves the registered tenant-list alias and its detail relationship', () => {
 const visible = menus([{url:'/system/tenant'}])
 expect(visibleBusinessRoute('/platform/tenants',visible)).toBe(true)
 expect(visibleBusinessRoute('/platform/tenants/21',visible)).toBe(true)
 expect(visibleBusinessRoute('/platform/tenants/21/other',visible)).toBe(false)
 expect(visibleBusinessRoute('/platform/tenants-unrelated',visible)).toBe(false)
 expect(visibleBusinessRoute('/platform/tenants/21',[])).toBe(false)
})

it('allows the membership workflow only under its existing user page without making arbitrary sibling routes visible',()=>{
 expect(visibleBusinessRoute('/tenant/memberships',menus([{url:'/system/user'}]))).toBe(true)
 expect(visibleBusinessRoute('/tenant/memberships',menus([{url:'/system/role'}]))).toBe(false)
 expect(visibleBusinessRoute('/tenant/other',menus([{url:'/system/user'}]))).toBe(false)
})
