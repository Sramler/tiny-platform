import { shallowMount } from '@vue/test-utils'
import { computed } from 'vue'
import { describe, expect, it, vi } from 'vitest'
vi.mock('vue-router',()=>({useRoute:()=>({path:'/platform/process/deployment',query:{}}),useRouter:()=>({replace:vi.fn()})}))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth',()=>({useAuth:()=>({user:{value:{activeScopeType:'PLATFORM',authorities:['workflow:model:read','workflow:definition:read','workflow:instance:read','workflow:task:read']}}})}))
vi.mock('@tiny-platform/ui-infrastructure/composables/usePlatformScope',()=>({usePlatformScope:()=>({isPlatformScope:computed(()=>true)})}))
vi.mock('@tiny-platform/access-control-ui/composables/useUiActionProjection', () => ({
  useUiActionProjection: () => ({ loading: computed(() => false), visible: () => true }),
}))
vi.mock('@tiny-platform/workflow-ui/pages/definition',()=>({default:{template:'<div>definitions</div>'}}))
vi.mock('@tiny-platform/workflow-ui/pages/modeling',()=>({default:{template:'<div>models</div>'}}))
vi.mock('@tiny-platform/workflow-ui/pages/instance',()=>({default:{template:'<div>instances</div>'}}))
vi.mock('@tiny-platform/workflow-ui/pages/task',()=>({default:{template:'<div>tasks</div>'}}))
import PlatformProcessModule from '../../../packages/runtime-ui/src/pages/runtime/PlatformProcessModule.vue'
describe('platform process scope boundary',()=>{
 it('keeps the full lifecycle tab order and resolves the deployment deep link',()=>{
  // §17.11：modeling → deployment → definition → instance → task 与治理轨同向，保持不动。
  // 页签可见性由 useUiActionProjection 决定；本用例把投影 mock 为全可见，只校验顺序与深链解析。
  const wrapper=shallowMount(PlatformProcessModule)
  const state=wrapper.vm.$.setupState as any
  expect(state.tabs.map((tab:any)=>tab.key)).toEqual(['modeling','deployment','definition','instance','task'])
  expect(state.activeTab?.key).toBe('deployment')
  wrapper.unmount()
 })
})
