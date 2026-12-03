import {mount} from '@vue/test-utils'
import {nextTick} from 'vue'
import {it,expect,vi} from 'vitest'
import MoreAction from './MoreAction.vue'
const stubs={'a-dropdown':{name:'Dropdown',props:['open'],template:'<div><slot/><div data-menu><slot name="overlay"/></div></div>'},'a-tooltip':{name:'Tooltip',props:['open'],template:'<div><slot/></div>'},'a-button':{template:'<button><slot/></button>'}}
it('hides the hint on click and throughout an open menu, then allows a new hover',async()=>{
 const wrapper=mount(MoreAction,{global:{stubs}}),button=wrapper.find('button'),hint=()=>wrapper.findComponent({name:'Tooltip'}).props('open')
 await button.trigger('mouseenter');expect(hint()).toBe(true)
 await button.trigger('click');expect(hint()).toBe(false)
 wrapper.findComponent({name:'Dropdown'}).vm.$emit('openChange',true);await nextTick();await button.trigger('mouseleave');expect(hint()).toBe(false)
 wrapper.findComponent({name:'Dropdown'}).vm.$emit('openChange',false);await nextTick();await button.trigger('mouseenter');expect(hint()).toBe(true);wrapper.unmount()
})
it('does not redisplay a hint after closing while focus is still on the trigger',async()=>{
 const wrapper=mount(MoreAction,{global:{stubs}}),button=wrapper.find('button'),hint=()=>wrapper.findComponent({name:'Tooltip'}).props('open')
 await button.trigger('focus');expect(hint()).toBe(true)
 wrapper.findComponent({name:'Dropdown'}).vm.$emit('openChange',true);await nextTick();expect(hint()).toBe(false)
 wrapper.findComponent({name:'Dropdown'}).vm.$emit('openChange',false);await nextTick();expect(hint()).toBe(false)
 await button.trigger('blur');await button.trigger('focus');expect(hint()).toBe(true);wrapper.unmount()
})

it('closes the controlled menu before dispatching a menu operation even when it stops bubbling',async()=>{
 const wrapper=mount(MoreAction,{global:{stubs},slots:{overlay:'<button data-operation @click.stop>资源关联</button>'}})
 const state=(wrapper.vm.$ as any).setupState;state.menuChanged(true);await nextTick()
 await wrapper.find('[data-operation]').trigger('click');expect(state.menuOpen).toBe(false);expect(state.hintOpen).toBe(false);wrapper.unmount()
})
