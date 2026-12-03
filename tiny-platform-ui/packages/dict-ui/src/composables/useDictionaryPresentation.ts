import { computed, inject, provide, ref, type InjectionKey } from 'vue'
import { useUiActionProjection } from '@tiny-platform/access-control-ui/composables/useUiActionProjection'
import { usePlatformScope } from '@tiny-platform/ui-infrastructure/composables/usePlatformScope'

type Projection = ReturnType<typeof useUiActionProjection>
const tenantKey: InjectionKey<Projection> = Symbol('tenant-dictionary-presentation')
const platformKey: InjectionKey<Projection> = Symbol('platform-dictionary-presentation')

/** One current page projection is shared by its tabs and forms; it never grants business access. */
export function useDictionaryPresentation(platformMode = false) {
  const key = platformMode ? platformKey : tenantKey
  const inherited = inject(key, undefined)
  const { isPlatformScope } = usePlatformScope()
  const projection = inherited ?? useUiActionProjection(ref(platformMode ? '/platform/dicts' : '/system/dict'),
    computed(() => platformMode === isPlatformScope.value))
  if (!inherited) provide(key, projection)
  const allowsMutation = (kind: 'type' | 'item' | 'overlay', verb: string) => {
    if (!['create', 'edit', 'delete'].includes(verb)) return false
    const carrierKind = kind === 'overlay' && verb === 'edit' ? 'item' : kind
    return projection.visible(`dict-${carrierKind}-${verb === 'edit' ? 'update' : verb}`)
  }
  return { ...projection, allowsMutation }
}
