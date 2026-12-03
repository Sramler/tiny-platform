import { mount, flushPromises } from '@vue/test-utils'
import { defineComponent, ref } from 'vue'
import { describe, it, expect, vi, beforeEach } from 'vitest'
import Antd from 'ant-design-vue'
import ChainEditor from '@tiny-platform/scheduling-ui/components/ChainEditor.vue'
import {configureSchedulingUi} from '@tiny-platform/scheduling-ui/host'
const api=vi.hoisted(()=>({listChainVersions:vi.fn(),getChainVersion:vi.fn(),getChain:vi.fn(),taskList:vi.fn(),chainList:vi.fn(),createChainVersion:vi.fn(),updateChainVersion:vi.fn(),publishChainVersion:vi.fn(),archiveChainVersion:vi.fn(),deleteChainVersion:vi.fn(),updateChainViewport:vi.fn()}))
vi.mock('@tiny-platform/scheduling-ui/api',async()=>({...await vi.importActual('@tiny-platform/scheduling-ui/api'),...api}))
vi.mock('vue-router',()=>({onBeforeRouteLeave:vi.fn(),onBeforeRouteUpdate:vi.fn()}))
const user=ref<Record<string,unknown>>({})
const authorities=()=>user.value.authorities as string[]
const flow={version:1,start:{x:10,y:20},end:{x:800,y:20},edges:[{fromNodeCode:'__chain_start__',toNodeCode:'a'},{fromNodeCode:'a',toNodeCode:'__chain_end__'}]}
const detail=()=>({id:'8',status:'DRAFT',revision:'3',chainRevision:'9007199254740993',definition:JSON.stringify({editor:'diagram-js',controlFlow:flow}),viewport:null,viewportRevision:'0',nodes:[{nodeCode:'a',nodeType:'TASK',taskId:'9007199254740993',childVersionId:null,name:'原节点',overrideParams:'{}',meta:'{}',controlConfig:null}],edges:[]})
const Diagram = defineComponent({
  props: ['nodes', 'edges', 'readonly'], emits: ['select', 'change', 'add','viewport'],
  setup(props, { emit, expose }) {
    const node = ref({ ...props.nodes[0] })
    function updateNode(_id: string, patch: Record<string, unknown>) {
      if (props.readonly) return
      node.value = { ...node.value, ...patch }
      emit('select', { ...node.value }); emit('change')
    }
    expose({ addNode: (value: typeof node.value) => { node.value = value; emit('select', value); emit('change') }, updateNode, updateNodeParams: (id: string, value: string) => updateNode(id, { overrideParams: value }), exportGraph: () => ({ viewport:{x:125,y:-30,scale:0.8}, controlFlow: {version:1,start:{x:10,y:20},end:{x:800,y:20},edges:[{fromNodeCode:'__chain_start__',toNodeCode:'a'},{fromNodeCode:'a',toNodeCode:'__chain_end__'}]}, nodes: [node.value], edges: props.edges }) })
    return { node }
  },
  template: '<div><button data-test="append" :disabled="readonly" @click="$emit(\'add\', {x:300,y:200})">添加任务</button><button data-test="node" @click="$emit(\'select\', { ...node })">{{node.name}}</button></div>',
})
beforeEach(()=>{
  vi.clearAllMocks();user.value={id:'7',activeScopeType:'PLATFORM',activeScopeId:null,activeTenantId:null,permissionsVersion:'1',authorities:['list','read','create','edit','publish'].map(verb=>`platform:scheduling:chain-version:${verb}`)}
  configureSchedulingUi({request:{get:vi.fn(),post:vi.fn(),put:vi.fn(),delete:vi.fn()},getCurrentUser:()=>user.value,getAuthorities:authorities,getActiveTenantId:()=>null,resolveActiveTenantQueryValue:()=>null,withActiveTenantQuery:q=>q,isPlatformRuntimePath:()=>true,buildPlatformSchedulingPath:(_,p)=>p,buildPlatformSchedulingQuery:q=>q,activeScopeChangedEvent:'active-scope-changed',extractError:(_,f)=>f})
  api.listChainVersions.mockResolvedValue([{id:'8',status:'DRAFT'}]);api.getChain.mockResolvedValue({revision:'9007199254740993'});api.getChainVersion.mockResolvedValue(detail());api.taskList.mockResolvedValue({records:[{id:'9007199254740993',name:'任务一'}]});api.chainList.mockResolvedValue({records:[]});api.updateChainVersion.mockResolvedValue({id:'8',revision:'4'});api.publishChainVersion.mockResolvedValue({id:'8',revision:'4'});api.createChainVersion.mockResolvedValue({id:'9',revision:'0'})
})
async function editor(){const wrapper=mount(ChainEditor,{attachTo:document.body,props:{chainId:'9007199254740993'},global:{plugins:[Antd],stubs:{ChainDiagram:Diagram}}});await flushPromises();await wrapper.get('[data-test="node"]').trigger('click');return wrapper}
describe('完整图原生 PBAC 编辑',()=>{
  it('独立读取正文并无损发送完整命令，不携带 status 或 viewport',async()=>{const wrapper=await editor();await wrapper.get('input[aria-label="节点名称"]').setValue('修改后的节点');await wrapper.get('textarea').setValue('{"date":"2026-09-11"}');await wrapper.get('button[aria-label="保存编排"]').trigger('click');await flushPromises();expect(api.getChainVersion).toHaveBeenCalledWith('9007199254740993','8');const [chain,id,command]=api.updateChainVersion.mock.calls[0]!;expect([chain,id]).toEqual(['9007199254740993','8']);expect(command).toMatchObject({expectedChainRevision:'9007199254740993',expectedRevision:'3',graph:{definition:{editor:'diagram-js',controlFlow:flow},nodes:[{taskId:'9007199254740993',name:'修改后的节点',overrideParams:{date:'2026-09-11'}}],edges:[]}});expect(command.commandId).toMatch(/^[a-f0-9-]{36}$/);expect(command).not.toHaveProperty('status');expect(command).not.toHaveProperty('viewport');wrapper.unmount()})
  it('删除草稿独立授权且失败重试保留 UUID，不发送图或状态',async()=>{
    const confirm=vi.spyOn(window,'confirm').mockReturnValue(true);user.value.authorities=[...authorities(),'platform:scheduling:chain-version:delete'];api.deleteChainVersion.mockRejectedValueOnce(new Error('reply lost')).mockResolvedValue({id:'8',status:'DELETED'});
    const wrapper=await editor();await wrapper.get('button[aria-label="删除草稿"]').trigger('click');await flushPromises();const first=api.deleteChainVersion.mock.calls[0]![2];expect(first).toMatchObject({expectedChainRevision:'9007199254740993',expectedRevision:'3'});expect(first).not.toHaveProperty('graph');expect(first).not.toHaveProperty('status');await wrapper.get('button[aria-label="删除草稿"]').trigger('click');await flushPromises();expect(api.deleteChainVersion.mock.calls[1]![2]).toEqual(first);wrapper.unmount();confirm.mockRestore();
  })
  it('个人视口独立 CAS 保存，清理身份变化后的定时写入',async()=>{
    vi.useFakeTimers();user.value.authorities=[...authorities(),'platform:scheduling:chain-viewport:edit'];api.updateChainViewport.mockResolvedValue({versionId:'8',viewportRevision:'1'});
    const wrapper=await editor();wrapper.getComponent(Diagram).vm.$emit('viewport',{x:12,y:24,scale:0.8});await vi.advanceTimersByTimeAsync(600);await flushPromises();
    expect(api.updateChainViewport).toHaveBeenCalledWith('9007199254740993','8',expect.objectContaining({expectedVersionRevision:'3',expectedViewportRevision:'0',viewport:{x:12,y:24,scale:0.8}}));expect(api.updateChainVersion).not.toHaveBeenCalled();
    wrapper.getComponent(Diagram).vm.$emit('viewport',{x:25,y:50,scale:1});user.value={...user.value,id:'other',permissionsVersion:'2'};await flushPromises();await vi.advanceTimersByTimeAsync(600);expect(api.updateChainViewport).toHaveBeenCalledTimes(1);wrapper.unmount();vi.useRealTimers();
  })
  it('未完整返回受控正文前不挂载画布',async()=>{let finish!:(value:unknown)=>void;api.getChainVersion.mockImplementation(()=>new Promise(resolve=>{finish=resolve}));const wrapper=mount(ChainEditor,{props:{chainId:'80'},global:{plugins:[Antd],stubs:{ChainDiagram:Diagram}}});await flushPromises();expect(wrapper.findComponent(Diagram).exists()).toBe(false);finish(detail());await flushPromises();expect(wrapper.get('[data-test="node"]').text()).toBe('原节点');wrapper.unmount()})
  it('失败重试保留同一命令 UUID 和修订号',async()=>{api.updateChainVersion.mockRejectedValueOnce(new Error('response unavailable'));const wrapper=await editor();await wrapper.get('input[aria-label="节点名称"]').setValue('Edited');await wrapper.get('button[aria-label="保存编排"]').trigger('click');await flushPromises();const first=api.updateChainVersion.mock.calls[0]![2];await wrapper.get('button[aria-label="保存编排"]').trigger('click');await flushPromises();expect(api.updateChainVersion.mock.calls[1]![2]).toEqual(first);wrapper.unmount()})
  it('版本更新权不投影为发布权，旧通配不投影为编辑权',async()=>{user.value.authorities=['platform:scheduling:chain-version:read','platform:scheduling:chain-version:list','platform:scheduling:chain-version:edit'];const wrapper=await editor();expect(wrapper.get('button[aria-label="保存并发布"]').attributes('disabled')).toBeDefined();wrapper.unmount();user.value.authorities=['scheduling:*','scheduling:console:config'];const denied=await editor();expect(denied.get('input[aria-label="节点名称"]').attributes('disabled')).toBeDefined();denied.unmount()})
  it('添加未绑定任务的节点不能提交',async()=>{const wrapper=await editor();await wrapper.get('[data-test="append"]').trigger('click');await wrapper.get('button[aria-label="保存编排"]').trigger('click');expect(api.updateChainVersion).not.toHaveBeenCalled();expect(wrapper.text()).toContain('请先为所有任务节点绑定任务');wrapper.unmount()})
  it('错误 JSON 保留修改并阻止请求',async()=>{const wrapper=await editor();await wrapper.get('textarea').setValue('{invalid');await wrapper.get('button[aria-label="保存编排"]').trigger('click');expect(api.updateChainVersion).not.toHaveBeenCalled();expect(wrapper.text()).toContain('请先修正节点参数');wrapper.unmount()})
  it('新授权上下文清空旧正文并丢弃旧加载响应',async()=>{let finish!:(value:unknown)=>void;api.getChainVersion.mockImplementationOnce(()=>new Promise(resolve=>{finish=resolve})).mockResolvedValue({...detail(),nodes:[]});const wrapper=mount(ChainEditor,{props:{chainId:'80'},global:{plugins:[Antd],stubs:{ChainDiagram:Diagram}}});await flushPromises();user.value={...user.value,id:'other',permissionsVersion:'2'};await flushPromises();finish(detail());await flushPromises();expect(wrapper.text()).not.toContain('原节点');wrapper.unmount()})
})
