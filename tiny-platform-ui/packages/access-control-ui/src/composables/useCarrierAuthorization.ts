import { useResourcePresentation } from './resourcePresentation'
import { computed, onBeforeUnmount, watch } from 'vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import type { CarrierKind } from '../api/carrier'

export function useCarrierAuthorization() {
  const { user } = useAuth()
  const presentation = useResourcePresentation()
  let disposed = false
  onBeforeUnmount(() => { disposed = true })
  const identityScopeKey = computed(() => JSON.stringify([
    String(user.value?.userId ?? user.value?.id ?? ''), user.value?.activeScopeType ?? null,
    user.value?.activeTenantId == null ? null : String(user.value.activeTenantId),
    user.value?.activeScopeId == null ? null : String(user.value.activeScopeId),
  ]))
  const context = computed(() => JSON.stringify([user.value?.userId ?? user.value?.id,
    user.value?.activeScopeType, user.value?.activeTenantId, user.value?.activeScopeId,
    user.value?.permissionsVersion, [...runtimeAuthorities(user.value)].sort(), presentation.context.value]))
  let revision = 0
  watch(context, () => { revision++ }, { flush: 'sync' })
  const allows = (kind: CarrierKind, verb: string) => {
    const actor = user.value
    const exact = actor?.activeScopeType === 'PLATFORM' && actor.activeTenantId == null && actor.activeScopeId == null
      || actor?.activeScopeType === 'TENANT' && Number(actor.activeTenantId) > 0 && String(actor.activeTenantId) === String(actor.activeScopeId)
    return !disposed && exact && runtimeAuthorities(actor).includes(`access:${kind === 'UI_ACTION' ? 'ui-action' : 'api-endpoint'}:${verb}`)
  }
  const capture = (kind: CarrierKind, verb: string) => {
    const original = context.value, capturedRevision = revision
    return () => capturedRevision === revision && original === context.value && allows(kind, verb)
  }
  return { context, identityScopeKey, allows, capture }
}
