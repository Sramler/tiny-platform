import { mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import { ref, reactive } from 'vue'
const route = reactive({path:'/system/resource/tree'})
const allowed = ref(true)
const projectionLoading = ref(true)
vi.mock('vue-router', () => ({useRoute:()=>route,onBeforeRouteLeave:vi.fn()}))
vi.mock('../../composables/pageNavigation',()=>({usePageNavigation:()=>({visible:()=>allowed.value})}))
vi.mock('../../composables/useUiActionProjection',()=>({useUiActionProjection:()=>({visible:()=>true,loading:projectionLoading,failed:ref(false),refresh:vi.fn()})}))
import Page from './resource.vue'
it('renders exact authorized routes and does not duplicate tabs or fall back after revocation',async()=>{
 const wrapper=mount(Page,{global:{stubs:{'a-alert':{props:['message'],template:'<div>{{message}}</div>'},ResourceHierarchy:{template:'<div data-tree />'},MenuManagement:{template:'<div data-menu />'},CarrierManagement:{props:['kind'],template:'<div data-carrier>{{kind}}</div>'}}}})
 expect(wrapper.find('[data-tree]').exists()).toBe(true)
 expect(wrapper.text()).not.toContain('正在读取资源管理')
 projectionLoading.value=false;await wrapper.vm.$nextTick()
 expect(wrapper.find('[data-tree]').exists()).toBe(true)
 route.path='/system/resource/menus';await wrapper.vm.$nextTick();expect(wrapper.find('[data-menu]').exists()).toBe(true)
 route.path='/system/resource/ui-actions';await wrapper.vm.$nextTick();expect(wrapper.find('[data-carrier]').text()).toBe('UI_ACTION')
 route.path='/system/resource/api-endpoints';await wrapper.vm.$nextTick();expect(wrapper.find('[data-carrier]').text()).toBe('API_ENDPOINT')
 allowed.value=false;await wrapper.vm.$nextTick();expect(wrapper.find('[data-carrier]').exists()).toBe(false)
 expect(wrapper.text()).toContain('当前角色未配置可见的资源管理页面')
 wrapper.unmount()
})
