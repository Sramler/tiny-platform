import { shallowMount } from '@vue/test-utils'
import { computed } from 'vue'
import { describe, expect, it, vi } from 'vitest'
vi.mock('vue-router',()=>({useRoute:()=>({path:'/platform/process/deployment',query:{}}),useRouter:()=>({replace:vi.fn()})}))
vi.mock('@tiny-platform/ui-infrastructure/auth/auth',()=>({useAuth:()=>({user:{value:{activeScopeType:'PLATFORM',authorities:['workflow:console:view']}}})}))
vi.mock('@tiny-platform/ui-infrastructure/composables/usePlatformScope',()=>({usePlatformScope:()=>({isPlatformScope:computed(()=>true)})}))
vi.mock('@tiny-platform/workflow-ui/pages/definition',()=>({default:{template:'<div>definitions</div>'}}))
vi.mock('@tiny-platform/workflow-ui/pages/modeling',()=>({default:{template:'<div>models</div>'}}))
vi.mock('@tiny-platform/workflow-ui/pages/instance',()=>({default:{template:'<div>instances</div>'}}))
vi.mock('@tiny-platform/workflow-ui/pages/task',()=>({default:{template:'<div>tasks</div>'}}))
import PlatformProcessModule from '../../../packages/runtime-ui/src/pages/runtime/PlatformProcessModule.vue'
describe('platform process scope boundary',()=>{
 it('excludes tenant deployment content and falls back from a deployment deep link',()=>{
  const wrapper=shallowMount(PlatformProcessModule)
  const state=wrapper.vm.$.setupState as any
  expect(state.tabs.map((tab:any)=>tab.key)).toEqual(['modeling','definition','instance','task'])
  expect(state.activeTab).toBe('definition')
  wrapper.unmount()
 })
})
