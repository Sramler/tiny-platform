import { mount } from '@vue/test-utils'
import { defineComponent, reactive, nextTick } from 'vue'
import { beforeEach, expect, it, vi } from 'vitest'
const state=vi.hoisted(()=>({menus:[] as any[]}))
const navigation=vi.hoisted(()=>({push:vi.fn(),replace:vi.fn()}))
const route = reactive({path:'/child',query:{}})
vi.mock('@/router/menuState',()=>({useMenuRouteState:()=>state}))
vi.mock('vue-router',()=>({useRoute:()=>route,useRouter:()=>navigation}))
import RoutePageTabs from './RoutePageTabs.vue'
const Tabs=defineComponent({emits:['change'],template:'<div><slot/><button @click="$emit(\'change\',\'/parent\')">parent</button><button @click="$emit(\'change\',\'/not-authorized\')">unknown</button></div>'})
const Pane=defineComponent({props:['tab'],template:'<span>{{tab}}</span>'})
beforeEach(()=>{navigation.push.mockReset();navigation.replace.mockReset();route.path='/child';state.menus=[]})
it('renders only server-projected child pages including sidebar-hidden tabs and switches route',async()=>{
 state.menus=[{id:1,type:1,title:'父页面',url:'/parent',children:[{id:2,type:1,title:'授权页签',url:'/child',parentId:1,presentation:'TAB',hidden:true},{id:3,type:1,title:'停用页签',url:'/disabled',parentId:1,presentation:'TAB',enabled:false}]}]
 const wrapper=mount(RoutePageTabs,{slots:{default:'页面内容'},global:{stubs:{'a-tabs':Tabs,'a-tab-pane':Pane}}})
 expect(wrapper.text()).toContain('授权页签');expect(wrapper.text()).not.toContain('停用页签');expect(wrapper.text()).toContain('页面内容')
 await wrapper.findAll('button')[0]!.trigger('click');expect(navigation.push).toHaveBeenCalledWith('/parent')
 await wrapper.findAll('button')[1]!.trigger('click');expect(navigation.push).toHaveBeenCalledTimes(1)
})
it('does not invent a missing parent or tabs',()=>{state.menus=[{id:2,type:1,url:'/child',parentId:1,presentation:'TAB'}];const wrapper=mount(RoutePageTabs,{slots:{default:'内容'}});expect(wrapper.text()).toBe('内容')})

it('routes a container only to its first projected child and omits the duplicate container tab',async()=>{
 route.path='/platform/users'
 state.menus=[{id:1,type:1,title:'用户治理',url:'/platform/users',children:[{id:2,type:1,title:'租户用户代管',url:'/platform/users/tenant-stewardship',parentId:1,presentation:'TAB',hidden:true}]}]
 const wrapper=mount(RoutePageTabs,{global:{stubs:{'a-tabs':Tabs,'a-tab-pane':Pane}}});await nextTick()
 expect(navigation.replace).toHaveBeenCalledWith({path:'/platform/users/tenant-stewardship',query:{}})
 expect(wrapper.text()).toContain('租户用户代管');expect(wrapper.text()).not.toContain('用户治理')
 wrapper.unmount()
})

it('explains an empty resource container without exposing an unprojected child', () => {
 route.path = '/system/resource'
 state.menus = [{ id: 1, type: 1, title: '资源管理', url: '/system/resource', children: [] }]
 const Alert = defineComponent({props: ['message'], template: '<p>{{message}}</p>'})
 const wrapper = mount(RoutePageTabs, {
  slots: {default: '页面内容'},
  global: {stubs: {'a-alert': Alert}},
 })
 expect(wrapper.text()).toBe('当前角色没有可访问的资源管理页签。')
 expect(navigation.replace).not.toHaveBeenCalled()
})
