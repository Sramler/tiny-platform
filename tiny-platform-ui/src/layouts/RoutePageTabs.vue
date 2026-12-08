<template>
  <div v-if="group" class="route-page-tabs">
    <RoutePageTabBar :active-path="route.path" :tabs="tabLinks" @change="open" />
    <slot />
  </div>
  <a-alert
    v-else-if="emptyResourceContainer"
    type="info"
    message="当前角色没有可访问的资源管理页签。"
    class="route-page-empty"
  />
  <slot v-else />
</template>
<script setup lang="ts">
import { computed, watchEffect } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useMenuRouteState } from '@/router/menuState'
import type { MenuItem } from '@tiny-platform/access-control-ui/api/menu'
import RoutePageTabBar from '@tiny-platform/ui-infrastructure/components/RoutePageTabBar.vue'
const route = useRoute(), router = useRouter(), state = useMenuRouteState()
const pages = computed(() => {
  const result: MenuItem[] = []
  const visit = (items: readonly MenuItem[]) => { for (const item of items) { if (item.enabled === false) continue; result.push(item); visit(item.children ?? []) } }
  visit(state.menus as MenuItem[]); return result
})
const currentPage = computed(() => pages.value.find(item => item.url === route.path && item.type === 1))
const group = computed(() => {
  const current = currentPage.value
  if (!current) return undefined
  const parent = current.presentation === 'TAB' ? pages.value.find(item => String(item.id) === String(current.parentId) && item.type === 1 && item.presentation !== 'TAB') : current
  return parent?.children?.some(item => item.type === 1 && item.presentation === 'TAB' && item.enabled !== false) ? parent : undefined
})
const tabs = computed(() => group.value?.children?.filter(item => item.type === 1 && item.presentation === 'TAB' && item.enabled !== false) ?? [])
const containerOnly = computed(() => ['/platform/users', '/system/resource'].includes(group.value?.url ?? ''))
const tabLinks = computed(() => (containerOnly.value ? tabs.value : [group.value, ...tabs.value])
  .flatMap(item => item?.url ? [{ path: item.url, title: item.title }] : []))
const emptyResourceContainer = computed(() => currentPage.value?.url === '/system/resource' && !group.value)
watchEffect(() => {
  if (containerOnly.value && route.path === group.value?.url && tabs.value[0]?.url)
    void router.replace({ path: tabs.value[0].url, query: route.query })
})
function open(path: string | number) {
  const tab = tabLinks.value.find(item => item.path === path)
  if (tab) void router.push(tab.path)
}
</script>
<style scoped>
.route-page-tabs { min-height: 0; height: 100%; display: flex; flex-direction: column; background: #fff; }
.route-page-empty { margin: 16px; }
</style>
