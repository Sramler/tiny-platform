import { computed, inject, provide, type InjectionKey } from 'vue'
import { useRoute } from 'vue-router'
import { usePageNavigation } from '@tiny-platform/access-control-ui/composables/pageNavigation'
import { usePlatformScope } from '@tiny-platform/ui-infrastructure/composables/usePlatformScope'
import { useUiActionProjection } from '@tiny-platform/access-control-ui/composables/useUiActionProjection'

type Presentation = ReturnType<typeof useUiActionProjection>
const platformUserPresentation: InjectionKey<Presentation> = Symbol('platform-user-presentation')

/** One current, server-filtered projection for the page and all its controls.
 * No authority-list fallback: an absent carrier grant remains invisible.
 */
export function usePlatformUserPresentation(owner = false): Presentation {
  const inherited = inject(platformUserPresentation, undefined)
  if (inherited && !owner) return inherited
  const { isPlatformScope } = usePlatformScope()
  const route = useRoute(), pages = usePageNavigation()
  const controls = useUiActionProjection(computed(() => route.path), isPlatformScope)
  const presentation = { ...controls, visible: (key: string) => key === 'list'
    ? pages.visible('/platform/users/governance') : key === 'tenant-list'
      ? pages.visible('/platform/users/tenant-stewardship') : controls.visible(key) }
  provide(platformUserPresentation, presentation)
  return presentation
}
