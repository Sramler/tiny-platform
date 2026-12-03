import { computed, inject, provide, ref, type InjectionKey, type Ref } from 'vue'
import { useUiActionProjection } from './useUiActionProjection'

/** Optional presentation boundary supplied only by the resource management workspace.
 * It never grants a business capability; backend authorization remains independent. */
export const resourcePresentationKey: InjectionKey<(key: string) => boolean> = Symbol('resourcePresentation')
const keys = ['menu-create', 'menu-edit', 'menu-delete', 'menu-requirements-read', 'menu-requirements-change',
  'menu-api-dependencies-read', 'menu-api-dependencies-change', 'ui-action-create', 'ui-action-edit',
  'ui-action-delete', 'ui-action-requirements-read', 'ui-action-requirements-change',
  'ui-action-api-dependencies-read', 'ui-action-api-dependencies-change', 'api-endpoint-create',
  'api-endpoint-edit', 'api-endpoint-delete', 'api-endpoint-requirements-read',
  'api-endpoint-requirements-change', 'api-endpoint-operation-verification-change', 'api-endpoint-dependents']
function boundary(visible: (key: string) => boolean) {
  return { visible, context: computed(() => keys.filter(visible).join('|')) }
}

export function useResourcePresentation() {
  return boundary(inject(resourcePresentationKey, () => true))
}

/** Menu management is also reachable as an independent page with its own action keys. */
export function useMenuPagePresentation(pagePath: Ref<string>) {
  const inherited = inject(resourcePresentationKey, null)
  if (inherited) return boundary(inherited)

  const projection = useUiActionProjection(pagePath, ref(true))
  const visible = (key: string) => key.startsWith('menu-') && projection.visible(key.slice('menu-'.length))
  provide(resourcePresentationKey, visible)
  return boundary(visible)
}
