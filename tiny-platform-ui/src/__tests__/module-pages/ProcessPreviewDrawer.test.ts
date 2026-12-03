import { mount, flushPromises, enableAutoUnmount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ProcessDefinition } from '@tiny-platform/workflow-ui/api'

const mocks = vi.hoisted(() => ({ xml: vi.fn(), create: vi.fn(), importXML: vi.fn(), destroy: vi.fn() }))
vi.mock('@tiny-platform/workflow-ui/api', () => ({ processApi: { getProcessDefinitionXml: mocks.xml } }))
vi.mock('bpmn-js/lib/Viewer', () => ({ default: vi.fn(function () {
  mocks.create()
  return {importXML:mocks.importXML,destroy:mocks.destroy,get:()=>({zoom:vi.fn()})}
}) }))
import Preview from '../../../node_modules/@tiny-platform/workflow-ui/src/components/ProcessPreviewDrawer.vue'

enableAutoUnmount(afterEach)
const Pass = defineComponent({template:'<div><slot /><slot name="footer" /></div>'})
const Drawer = defineComponent({name:'PreviewDrawerStub',props:['open'],emits:['afterOpenChange'],template:'<div><slot /><slot name="footer" /></div>'})
const record = (actions: ProcessDefinition['allowedActions']): ProcessDefinition => ({id:'definition',key:'key',name:'Name',version:1,deploymentId:'deployment',allowedActions:actions})
function mounted(actions: ProcessDefinition['allowedActions']) {
  return mount(Preview,{props:{open:true,record:record(actions)},global:{stubs:{
    'a-drawer':Drawer,'a-card':Pass,'a-descriptions':Pass,'a-descriptions-item':Pass,
    'a-typography-text':Pass,'a-tag':Pass,'a-space':Pass,'a-button':defineComponent({props:['disabled'],emits:['click'],template:'<button :disabled="disabled" @click="$emit(\'click\')"><slot /></button>'}),
  }}})
}
async function opened(wrapper: ReturnType<typeof mounted>) {
  wrapper.findComponent(Drawer).vm.$emit('afterOpenChange',true)
  await flushPromises()
}

describe('authorized workflow XML preview',()=>{
  beforeEach(()=>{vi.clearAllMocks();mocks.xml.mockReset();mocks.importXML.mockResolvedValue(undefined)})
  it('does not fetch XML or offer start from summary-read alone',async()=>{
    const wrapper=mounted(['view'])
    await opened(wrapper)
    expect(mocks.xml).not.toHaveBeenCalled()
    expect(mocks.create).not.toHaveBeenCalled()
    expect(wrapper.findAll('button').find(button=>button.text()==='启动最新版')!.attributes('disabled')).toBeDefined()
  })
  it('does not restore a late XML response after the drawer closes',async()=>{
    let resolve!: (value: {bpmnXml:string})=>void
    mocks.xml.mockReturnValue(new Promise(done=>{resolve=done}))
    const wrapper=mounted(['view','read-xml'])
    await opened(wrapper)
    expect(mocks.xml).toHaveBeenCalledWith('definition')
    await wrapper.setProps({open:false,record:null})
    resolve({bpmnXml:'<definitions/>'})
    await flushPromises()
    expect(mocks.create).not.toHaveBeenCalled()
  })
  it('renders authorized XML while keeping independent start disabled',async()=>{
    mocks.xml.mockResolvedValue({bpmnXml:'<definitions/>'})
    const wrapper=mounted(['view','read-xml'])
    await opened(wrapper)
    expect(mocks.importXML).toHaveBeenCalledExactlyOnceWith('<definitions/>')
    expect(wrapper.findAll('button').find(button=>button.text()==='启动最新版')!.attributes('disabled')).toBeDefined()
    await wrapper.setProps({record:record(['view'])})
    await flushPromises()
    expect(mocks.destroy).toHaveBeenCalled()
    expect(mocks.xml).toHaveBeenCalledTimes(1)
  })
})
