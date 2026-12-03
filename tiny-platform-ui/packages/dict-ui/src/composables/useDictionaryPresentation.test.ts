import { mount } from '@vue/test-utils'
import { defineComponent, h, ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
const state = vi.hoisted(() => ({ platform: false, keys: new Set<string>(), calls: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/composables/usePlatformScope', () => ({usePlatformScope: () => ({isPlatformScope:{get value(){return state.platform}}})}))
vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({useUiActionProjection:(path:any,active:any) => {
  state.calls(path.value,active.value)
  return {visible:(key:string) => state.keys.has(key),loading:ref(false),failed:ref(false),refresh:vi.fn(),clear:vi.fn()}
}}))
import { useDictionaryPresentation } from './useDictionaryPresentation'
describe('dictionary presentation', () => {
  beforeEach(() => {state.calls.mockClear();state.platform=false;state.keys=new Set()})
  it('shares the page projection across nested tabs and uses exact registered operation keys', () => {
    let parent:any,child:any
    const Child=defineComponent({setup(){child=useDictionaryPresentation();return()=>h('div')}})
    const Parent=defineComponent({setup(){parent=useDictionaryPresentation();return()=>h(Child)}})
    const wrapper=mount(Parent)
    expect(state.calls).toHaveBeenCalledTimes(1)
    expect(state.calls).toHaveBeenCalledWith('/system/dict',true)
    expect(parent.allowsMutation('item','read')).toBe(false)
    expect(child.allowsMutation('item','edit')).toBe(false)
    state.keys.add('dict-item-update')
    expect(child.allowsMutation('item','edit')).toBe(true)
    expect(child.allowsMutation('overlay','edit')).toBe(true)
    expect(child.allowsMutation('overlay','create')).toBe(false)
    state.keys.add('dict-overlay-create')
    expect(child.allowsMutation('overlay','create')).toBe(true)
    state.keys.clear()
    expect(child.allowsMutation('item','edit')).toBe(false)
    wrapper.unmount()
  })
  it('keeps platform and tenant page identities separate', () => {
    state.platform=true
    const wrapper=mount(defineComponent({setup(){useDictionaryPresentation(true);return()=>h('div')}}))
    expect(state.calls).toHaveBeenCalledWith('/platform/dicts',true)
    wrapper.unmount()
  })
})
