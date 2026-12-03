import { resourcePresentationKey } from './resourcePresentation'
import { mount } from '@vue/test-utils'
import { defineComponent, ref } from 'vue'
import { expect, it, vi } from 'vitest'
const principal = ref<Record<string, unknown>>({ userId: 7, activeScopeType: 'PLATFORM', activeTenantId: null, activeScopeId: null, permissionsVersion: 'v1', authorities: ['access:ui-action:delete', 'access:menu:delete'] })
vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({ useAuth: () => ({ user: principal }) }))
vi.mock('@tiny-platform/ui-infrastructure/auth/runtimeIdentity', () => ({ runtimeAuthorities: (actor: Record<string, unknown>) => actor?.authorities ?? [] }))
import { useCarrierAuthorization } from './useCarrierAuthorization'
import { useMenuAuthorization } from './useMenuAuthorization'
it('invalidates captured intents even when the principal switches away and back', () => {
  let carrier!: () => boolean, menu!: () => boolean
  const harness = defineComponent({ setup() {
    carrier = useCarrierAuthorization().capture('UI_ACTION', 'delete')
    menu = useMenuAuthorization().capture('delete')
    return () => null
  } })
  const wrapper = mount(harness)
  expect(carrier()).toBe(true); expect(menu()).toBe(true)
  const original = principal.value
  principal.value = { ...original, permissionsVersion: 'v2' }
  principal.value = original
  expect(carrier()).toBe(false); expect(menu()).toBe(false)
  wrapper.unmount()
})

it('separates stable account and precise scope from authorization snapshot freshness', () => {
  let carrier!: ReturnType<typeof useCarrierAuthorization>, menu!: ReturnType<typeof useMenuAuthorization>
  const wrapper=mount(defineComponent({setup(){carrier=useCarrierAuthorization();menu=useMenuAuthorization();return()=>null}}))
  const key=carrier.identityScopeKey.value, original=principal.value
  const intent=carrier.capture('UI_ACTION','delete')
  principal.value={...original,permissionsVersion:'next'}
  expect(carrier.identityScopeKey.value).toBe(key);expect(menu.identityScopeKey.value).toBe(key);expect(intent()).toBe(false)
  principal.value={...original,activeScopeType:'TENANT',activeTenantId:8,activeScopeId:8}
  expect(carrier.identityScopeKey.value).not.toBe(key)
  principal.value={...original,userId:9};expect(carrier.identityScopeKey.value).not.toBe(key)
  wrapper.unmount();principal.value=original
})

it('invalidates captured intents on presentation withdrawal without changing business capability semantics', () => {
  const visible = ref(new Set(['ui-action-delete', 'menu-delete']))
  let carrier!: ReturnType<typeof useCarrierAuthorization>, menu!: ReturnType<typeof useMenuAuthorization>
  const wrapper = mount(defineComponent({setup(){carrier=useCarrierAuthorization();menu=useMenuAuthorization();return()=>null}}), {
    global: { provide: { [resourcePresentationKey as symbol]: (key: string) => visible.value.has(key) } },
  })
  const click=carrier.capture('UI_ACTION','delete')
  expect(click()).toBe(true); expect(menu.allows('delete')).toBe(true)
  visible.value = new Set(['menu-delete'])
  expect(carrier.allows('UI_ACTION','delete')).toBe(true); expect(menu.allows('delete')).toBe(true)
  visible.value = new Set(['ui-action-delete','menu-delete'])
  expect(click()).toBe(false)
  expect(carrier.allows('UI_ACTION','create')).toBe(false)
  wrapper.unmount()
})
