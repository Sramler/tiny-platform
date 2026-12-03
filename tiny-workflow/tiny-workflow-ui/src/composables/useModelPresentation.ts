import { inject, provide, type InjectionKey } from 'vue'
import { useWorkflowHost } from '../host'

type Presentation = { visible: (key: string) => boolean }
const key: InjectionKey<Presentation> = Symbol('workflow-model-presentation')
export function useModelPresentation(): Presentation {
  const inherited = inject(key, null)
  if (inherited) return inherited
  const host = useWorkflowHost()
  const presentation = host.usePresentation?.(() => host.getCurrentPrincipal()?.activeScopeType === 'PLATFORM'
    ? '/platform/process' : '/process/modeling') ?? { visible: () => false }
  provide(key, presentation)
  return presentation
}
