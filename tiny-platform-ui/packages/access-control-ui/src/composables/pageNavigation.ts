import { computed, inject, type ComputedRef, type InjectionKey } from 'vue'
import type { MenuItem } from '../api/menu'

// Consume the same current server projection as route registration, never the management catalogue.
export const pageNavigationKey: InjectionKey<ComputedRef<readonly MenuItem[]>> = Symbol('pageNavigation')
export function usePageNavigation() {
  const menus = inject(pageNavigationKey, computed(() => []))
  const pages = computed(() => {
    const result: MenuItem[] = []
    const visit = (items: readonly MenuItem[]) => { for (const item of items) {
      if (item.enabled === false) continue
      if (item.type === 1) result.push(item)
      visit(item.children ?? [])
    } }
    visit(menus.value); return result
  })
  return { visible: (path: string) => pages.value.some(page => page.url === path) }
}
