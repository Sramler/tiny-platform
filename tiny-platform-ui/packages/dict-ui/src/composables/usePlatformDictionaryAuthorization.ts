import { computed, onBeforeUnmount } from 'vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { usePlatformScope } from '@tiny-platform/ui-infrastructure/composables/usePlatformScope'

/** UI request fencing only; the backend always makes the final object decision. */
export function usePlatformDictionaryAuthorization() {
  const { user } = useAuth()
  const { isPlatformScope } = usePlatformScope()
  let disposed = false
  onBeforeUnmount(() => { disposed = true })
  const context = computed(() => JSON.stringify([user.value?.userId ?? user.value?.id, user.value?.activeScopeType,
    user.value?.activeTenantId, user.value?.activeScopeId, user.value?.permissionsVersion, [...runtimeAuthorities(user.value)].sort()]))
  const allows = (kind: 'type' | 'item' | 'override', verb: string) => !disposed && isPlatformScope.value
    && runtimeAuthorities(user.value).includes(`platform:dict:${kind}:${verb}`)
  const capture = (kind: 'type' | 'item' | 'override', verb: string) => {
    const original = context.value
    return () => original === context.value && allows(kind, verb)
  }
  return { context, allows, capture }
}
