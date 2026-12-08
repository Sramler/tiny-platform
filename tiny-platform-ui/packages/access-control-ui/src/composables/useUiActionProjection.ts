import { computed, onActivated, onDeactivated, onBeforeUnmount, ref, watch, type Ref } from 'vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { AUTHORIZATION_RECHECK_EVENT } from '@tiny-platform/ui-infrastructure/runtime/authorizationRevalidation'
import { getUiActionProjection } from '../api/navigation'

/** Presentation only; the target command must still run its final server-side PEP. */
export function useUiActionProjection(pagePath: Ref<string>, active: Ref<boolean>) {
  const { user } = useAuth()
  const keys = ref(new Set<string>())
  const loading = ref(true)
  const failed = ref(false)
  let deactivated = false, dirty = false, pending: { context: string; generation: number } | undefined
  let validUntil = 0
  const eligible = () => !disposed && !deactivated && !document.hidden && navigator.onLine && active.value
  let expires: ReturnType<typeof setTimeout> | undefined
  let generation = 0, disposed = false
  const context = computed(() => JSON.stringify([user.value?.userId ?? user.value?.id,
    user.value?.activeScopeType, user.value?.activeTenantId, user.value?.activeScopeId,
    user.value?.permissionsVersion, [...runtimeAuthorities(user.value)].sort(), pagePath.value, active.value]))
  function clear() { ++generation; keys.value = new Set(); validUntil = 0; if (expires) clearTimeout(expires) }
  async function refresh(preserveValid = false) {
    if (!eligible()) { dirty = true; loading.value = false; return }
    if (pending?.context === context.value && pending.generation === generation) { dirty = true; return }
    if (preserveValid) { ++generation } else clear()
    const attempt = generation, original = context.value, actor = user.value
    const exact = actor?.activeScopeType === 'PLATFORM' && actor.activeTenantId == null && actor.activeScopeId == null
      || actor?.activeScopeType === 'TENANT' && Number(actor.activeTenantId) > 0 && String(actor.activeTenantId) === String(actor.activeScopeId)
    if (disposed || !active.value || !exact) { loading.value = false; return }
    const request = { context: original, generation: attempt }
    pending = request; dirty = false
    loading.value = !preserveValid || validUntil <= Date.now()
    failed.value = false
    try {
      const result = await getUiActionProjection(pagePath.value)
      if (disposed || attempt !== generation || original !== context.value) return
      if (String(result.actorId) !== String(actor?.userId ?? actor?.id) || String(result.tenantId ?? '') !== String(actor?.activeTenantId ?? '')) { keys.value = new Set(); failed.value = true; return }
      const deadline = Date.parse(result.validUntil)
      const remaining = deadline - Date.now()
      if (!Number.isFinite(remaining) || remaining <= 0) { keys.value = new Set(); return }
      validUntil = deadline
      keys.value = new Set(result.items.map(item => item.actionKey))
      if (expires) clearTimeout(expires)
      expires = setTimeout(() => {
        loading.value = true
        keys.value = new Set()
        validUntil = 0
        void refresh()
      }, Math.min(remaining, 2147483647))
    } catch { if (attempt === generation) { keys.value = new Set(); failed.value = true } }
    finally {
      if (pending === request) pending = undefined
      if (attempt === generation) loading.value = false
      if (!pending && dirty && eligible()) { dirty = false; void refresh(true) }
    }
  }
  const focus = () => { if (eligible() && !pending) void refresh(true) }
  const hint = (event: Event) => {
    if ((event as CustomEvent<{ projections?: boolean }>).detail?.projections) { dirty = true; if (eligible()) void refresh(true) }
  }
  onDeactivated(() => { deactivated = true; clear(); dirty = true })
  onActivated(() => { deactivated = false; if (dirty || validUntil <= Date.now()) focus() })
  watch(context, () => { clear(); void refresh(true) }, { immediate: true, flush: 'sync' })
  window.addEventListener('focus', focus)
  window.addEventListener('online', focus)
  window.addEventListener(AUTHORIZATION_RECHECK_EVENT, hint)
  document.addEventListener('visibilitychange', focus)
  onBeforeUnmount(() => { disposed = true; clear(); window.removeEventListener('focus', focus); window.removeEventListener('online', focus); window.removeEventListener(AUTHORIZATION_RECHECK_EVENT, hint); document.removeEventListener('visibilitychange', focus) })
  return { visible: (actionKey: string) => keys.value.has(actionKey), refresh, clear, loading, failed }
}
