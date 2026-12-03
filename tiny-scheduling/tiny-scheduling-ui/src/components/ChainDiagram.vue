<template>
  <div class="chain-designer djs-parent">
    <div v-if="!readonly" class="diagram-toolbar" role="group" aria-label="布局工具栏">
      <template v-if="!readonly">
        <button :title="layoutExpanded?'收起布局工具栏':'展开布局工具栏'" :aria-label="layoutExpanded?'收起布局工具栏':'展开布局工具栏'" :aria-expanded="layoutExpanded" @click="layoutExpanded=!layoutExpanded"><AppstoreOutlined /></button>
        <template v-if="layoutExpanded">
        <button title="全选" aria-label="全选" @click="selectAll"><SelectOutlined /></button><button title="删除选中" aria-label="删除选中" @click="remove"><DeleteOutlined /></button>
        <select aria-label="节点对齐" @change="align($event)"><option value="">节点对齐</option><option v-for="(label,key) in alignments" :key="key" :value="key">{{label}}</option></select>
        <button title="水平等距" aria-label="水平等距" @click="distribute('horizontal')"><ColumnWidthOutlined /></button><button title="垂直等距" aria-label="垂直等距" @click="distribute('vertical')"><ColumnHeightOutlined /></button>
        <button title="自动布局" aria-label="自动布局" @click="autoLayout"><ApartmentOutlined /></button>
        </template>
      </template>
    </div>
    <div class="canvas-shell" @dragover.prevent @drop.prevent="dropElement">
      <div ref="container" class="diagram-canvas" />
      <aside v-if="selectedBranch" class="branch-details" aria-label="连线条件详情">
        <button style="float:right" aria-label="关闭连线详情" @click="selectedBranch=undefined">×</button>
        <strong>分支条件</strong>
        <p>{{ selectedBranch.source }} → {{ selectedBranch.target }}</p>
        <p>{{ selectedBranch.label }}</p>
        <p>条件按优先级数值从小到大判断，首个命中生效；均未命中才走默认分支。</p>
        <p v-if="selectedBranch.state">运行判定：{{ selectedBranch.state }}</p>
      </aside>
      <nav v-if="!readonly" class="element-palette" aria-label="元素工具箱">
        <button title="撤销" aria-label="撤销" :disabled="!canUndo" @click="undo"><UndoOutlined /></button>
        <button title="重做" aria-label="重做" :disabled="!canRedo" @click="redo"><RedoOutlined /></button>
        <hr />
        <button title="平移画布" aria-label="平移画布" @click="service('handTool').activateHand($event)" v-html="chainIcon('hand')" />
        <button title="框选节点" aria-label="框选节点" @click="service('lassoTool').activateSelection($event)" v-html="chainIcon('select')" />
        <button title="连接节点" aria-label="连接节点" @click="service('globalConnect').start($event)" v-html="chainIcon('connect')" />
        <hr />
        <button title="开始（唯一，可拖动定位）" aria-label="开始节点" draggable="true" @dragstart="dragElement($event,'start')" @click="selectBoundary('start')"><span class="palette-start" /></button>
        <button title="添加任务（点击或拖到画布）" aria-label="添加任务节点" draggable="true" @dragstart="dragElement($event,'task')" @click="emit('add')"><span class="palette-task" /></button>
        <button title="子任务链" aria-label="添加子任务链" draggable="true" @dragstart="dragElement($event,'subchain')" @click="emit('add',undefined,undefined,'SUBCHAIN')"><svg class="palette-control-icon" aria-hidden="true" viewBox="0 0 32 32"><rect x="3" y="5" width="26" height="22" rx="4"/><rect x="12" y="18" width="8" height="8" rx="1"/><path d="M16 20v4m-2-2h4"/></svg></button>
        <button title="排他网关" aria-label="添加排他网关" draggable="true" @dragstart="dragElement($event,'gateway')" @click="emit('add',undefined,undefined,'GATEWAY')"><svg class="palette-control-icon" aria-hidden="true" viewBox="0 0 32 32"><path d="M16 2 30 16 16 30 2 16Z"/><path d="m12 12 8 8m0-8-8 8"/></svg></button>
        <button title="分支汇合：等待上游结束，忽略跳过分支；失败或取消则不继续" aria-label="添加分支汇合" draggable="true" @dragstart="dragElement($event,'join')" @click="emit('add',undefined,undefined,'JOIN')"><svg class="palette-control-icon" aria-hidden="true" viewBox="0 0 32 32"><path d="M16 2 30 16 16 30 2 16Z"/></svg></button>
        <button title="添加或选择结束" aria-label="结束节点" draggable="true" @dragstart="dragElement($event,'end')" @click="appendEnd()"><span class="palette-end" /></button>
      </nav>
      <div class="canvas-zoom" role="group" aria-label="画布缩放">
        <button type="button" title="适应屏幕" aria-label="适应屏幕" @click="fit"><svg aria-hidden="true" viewBox="0 0 24 24"><circle cx="12" cy="12" r="8"/><path d="M12 4v4m0 8v4M4 12h4m8 0h4"/></svg></button>
        <button type="button" title="放大" aria-label="放大" @click="zoom(1.2)"><svg aria-hidden="true" viewBox="0 0 24 24"><path d="M12 6v12M6 12h12"/></svg></button>
        <button type="button" title="缩小" aria-label="缩小" @click="zoom(1/1.2)"><svg aria-hidden="true" viewBox="0 0 24 24"><path d="M6 12h12"/></svg></button>
      </div>
    </div>
  </div>
</template>
<script setup lang="ts">
import { onMounted,onBeforeUnmount,ref,watch } from 'vue'
import { chainIcon } from './chainIcons'
import {UndoOutlined,RedoOutlined,AppstoreOutlined,SelectOutlined,DeleteOutlined,ColumnWidthOutlined,ColumnHeightOutlined,ApartmentOutlined} from '@ant-design/icons-vue'
import { branchLabel } from './chainBranchLabel'
const selectedBranch=ref<{source:string;target:string;label:string;state?:string}>()
const layoutExpanded=ref(false)
const canUndo=ref(false),canRedo=ref(false)
import Diagram from 'diagram-js'
import BaseRenderer from 'diagram-js/lib/draw/BaseRenderer'
import Modeling from 'diagram-js/lib/features/modeling'
import Move from 'diagram-js/lib/features/move'
import Selection from 'diagram-js/lib/features/selection'
import Lasso from 'diagram-js/lib/features/lasso-tool'
import MoveCanvas from 'diagram-js/lib/navigation/movecanvas'
import ZoomScroll from 'diagram-js/lib/navigation/zoomscroll'
import Align from 'diagram-js/lib/features/align-elements'
import Distribute from 'diagram-js/lib/features/distribute-elements'
import Snapping from 'diagram-js/lib/features/snapping'
import GridSnapping from 'diagram-js/lib/features/grid-snapping'
import Connect from 'diagram-js/lib/features/connect'
import ContextPad from 'diagram-js/lib/features/context-pad'
import Bendpoints from 'diagram-js/lib/features/bendpoints'
import HandTool from 'diagram-js/lib/features/hand-tool'
import GlobalConnect from 'diagram-js/lib/features/global-connect'
import 'diagram-js/assets/diagram-js.css'
import { canConnect,layoutGraph,type ChainNode,type ChainEdge } from './chainGraph'
import { START_ID,END_ID,initialControlFlow,type ChainControlFlow } from './chainFlow'
type Point={x:number;y:number}
const props=defineProps<{viewport?:{x:number;y:number;scale:number};nodes:ChainNode[];edges:ChainEdge[];readonly?:boolean;tasks?:any[];states?:Record<string,string>;edgeStates?:Record<string,string>;durations?:Record<string,string>;boundaries?:{start?:Point;end?:Point};controlFlow?:ChainControlFlow}>()
const emit=defineEmits<{viewport:[value:{x:number;y:number;scale:number}];change:[];select:[node:ChainNode|undefined];edit:[node:ChainNode];add:[point?:Point,sourceId?:string,nodeType?:ChainNode['nodeType']];error:[text:string]}>()
const container=ref<HTMLElement>(); let diagram:any
const alignments={left:'左对齐',center:'水平居中',right:'右对齐',top:'顶部对齐',middle:'垂直居中',bottom:'底部对齐'}
const service=(name:string):any=>diagram.get(name)
const shapes=()=>service('elementRegistry').filter((e:any)=>e.type==='chain:Task')
const connections=()=>service('elementRegistry').filter((e:any)=>e.type==='chain:Edge')
const flowShapes=()=>service('elementRegistry').filter((e:any)=>['chain:Task','chain:Start','chain:End'].includes(e.type))
const canLink=(source:any,target:any,exclude?:any)=>!props.readonly&&source&&target&&source.type!=='chain:End'&&target.type!=='chain:Start'&&flowShapes().includes(source)&&flowShapes().includes(target)&&canConnect(flowShapes().map((e:any)=>e.id),connections().filter((e:any)=>e!==exclude).map((e:any)=>({fromNodeCode:e.source.id,toNodeCode:e.target.id})),source.id,target.id)
function svg(parent:SVGElement,tag:string,attrs:Record<string,string>,text?:string) {
  const el=document.createElementNS('http://www.w3.org/2000/svg',tag)
  Object.entries(attrs).forEach(([k,v])=>el.setAttribute(k,v)); if(text) el.textContent=text
  parent.appendChild(el); return el
}
class Renderer extends BaseRenderer {
  static $inject=['eventBus']
  constructor(eventBus:any){super(eventBus,2000)}
  canRender(e:any){return e.type?.startsWith('chain:')}
  getShapePath(e:any){
    if(['GATEWAY','JOIN'].includes(e.data?.nodeType))return `M${e.x+e.width/2},${e.y}L${e.x+e.width},${e.y+e.height/2}L${e.x+e.width/2},${e.y+e.height}L${e.x},${e.y+e.height/2}Z`
    return `M${e.x},${e.y}h${e.width}v${e.height}h${-e.width}z`
  }
  getConnectionPath(e:any){return e.waypoints.map((p:any,i:number)=>`${i?'L':'M'}${p.x},${p.y}`).join(' ')}
  drawShape(parent:any,e:any){
    if(e.type==='chain:Start'||e.type==='chain:End'){
      const circle=svg(parent,'circle',{cx:'22',cy:'22',r:'20',fill:'#fff',stroke:'#595959','stroke-width':e.type==='chain:End'?'4':'2'})
      svg(parent,'text',{x:'22',y:'66','text-anchor':'middle','font-size':'13',fill:'#262626'},e.type==='chain:End'?'结束':'开始')
      return circle
    }
    const state=props.states?.[e.data.nodeCode], color=state==='SUCCESS'?'#389e0d':state==='FAILED'?'#cf1322':state==='RUNNING'?'#1677ff':'#8c8c8c'
    const task=props.tasks?.find(t=>String(t.id)===String(e.data.taskId))
    const kind=e.data.nodeType||'TASK'
    if(kind==='GATEWAY'||kind==='JOIN') {
      const w=e.width,h=e.height
      const diamond=svg(parent,'path',{d:`M${w/2},0L${w},${h/2}L${w/2},${h}L0,${h/2}Z`,fill:'#fff',stroke:color,'stroke-width':'2','data-gateway-shape':kind})
      if(kind==='GATEWAY')svg(parent,'path',{d:`M${w/2-12},${h/2-12}l24,24m0,-24l-24,24`,fill:'none',stroke:color,'stroke-width':'5'})
      else svg(parent,'text',{x:String(w/2),y:String(h/2+5),'text-anchor':'middle','font-size':'14',fill:color},'汇合')
      svg(parent,'text',{x:String(w/2),y:String(h+22),'text-anchor':'middle','font-size':'14',fill:'#262626'},String(e.data.name||e.data.nodeCode).slice(0,24))
      const label=state?({SUCCESS:kind==='GATEWAY'?'已分流':'已汇合',RUNNING:kind==='GATEWAY'?'评估中':'汇合中',PENDING:'等待上游',FAILED:'异常',SKIPPED:'已跳过',CANCELLED:'已取消'} as Record<string,string>)[state]||state:kind==='GATEWAY'?'排他网关':'分支汇合'
      svg(parent,'text',{x:String(w/2),y:String(h+42),'text-anchor':'middle','font-size':'12',fill:color},label)
      return diamond
    }
    const rect=svg(parent,'rect',{width:String(e.width),height:String(e.height),rx:'8',fill:'#fff',stroke:color,'stroke-width':'2'})
    if(kind==='SUBCHAIN') svg(parent,'text',{x:'18',y:'24','font-size':'20',fill:color},'⊞')
    const lines=[e.data.name||task?.name||e.data.nodeCode,state||(kind==='SUBCHAIN'?`子链版本 ${e.data.childVersionId||'待选择'}`:kind==='GATEWAY'?'排他网关':kind==='JOIN'?'分支汇合':e.data.taskId?'任务':'尚未绑定任务')]
    lines.forEach((line,i)=>svg(parent,'text',{x:String(e.width/2),y:String(48+i*24),'text-anchor':'middle','font-size':i===0?'14':'12',fill:i===0?'#262626':'#8c8c8c'},String(line).slice(0,24)))
    if(props.durations?.[e.data.nodeCode]) svg(parent,'text',{x:String(e.width/2),y:'96','text-anchor':'middle','font-size':'11',fill:'#8c8c8c'},`历时 ${props.durations[e.data.nodeCode]}（含等待）`)
    return rect
  }
  drawConnection(parent:any,e:any){
    const pts=e.waypoints,p=pts.at(-1),q=pts.at(-2),angle=Math.atan2(p.y-q.y,p.x-q.x)
    const state=props.edgeStates?.[`${e.source.id}->${e.target.id}`]
    const color=props.edgeStates?(state==='ACTIVE'?'#389e0d':'#bfbfbf'):'#1677ff'
    const path=svg(parent,'path',{d:pts.map((p:any,i:number)=>`${i?'L':'M'}${p.x},${p.y}`).join(' '),fill:'none',stroke:color,'stroke-width':state==='ACTIVE'?'3':'2','stroke-dasharray':state==='SKIPPED'?'6 4':'none'})
    svg(parent,'path',{d:`M${p.x-10*Math.cos(angle-.4)},${p.y-10*Math.sin(angle-.4)} L${p.x},${p.y} L${p.x-10*Math.cos(angle+.4)},${p.y-10*Math.sin(angle+.4)}`,fill:'none',stroke:color,'stroke-width':'2'})
    const label=branchLabel(e.source.data||{},e.target.id)
    if(label){
      const evidence=props.edgeStates?state==='ACTIVE'?'本次命中':state==='SKIPPED'?'未命中／已跳过':'尚无判定证据':''
      const text=svg(parent,'text',{x:String((p.x+q.x)/2),y:String(p.y-12),'text-anchor':'middle','font-size':'12',fill:color,stroke:'#fff','stroke-width':'5','paint-order':'stroke','stroke-linejoin':'round'},`${label.length>36?label.slice(0,36)+'…':label}${evidence?' · '+evidence:''}`)
      svg(text,'title',{},label)
    }
    return path
  }
}
function waypoints(source:any,target:any){const x=source.x+source.width,y=source.y+source.height/2,tx=target.x,ty=target.y+target.height/2;return [{x,y},{x:(x+tx)/2,y},{x:(x+tx)/2,y:ty},{x:tx,y:ty}]}
class Layouter { layoutConnection(c:any){return waypoints(c.source,c.target)} }
class LayoutCommand {
  execute(ctx:any){ctx.old=ctx.items.map((e:any)=>({e,x:e.x,y:e.y}));ctx.items.forEach((e:any)=>Object.assign(e,ctx.positions[e.id]));ctx.lines=connections().map((e:any)=>({e,points:e.waypoints}));connections().forEach((e:any)=>e.waypoints=waypoints(e.source,e.target));return [...ctx.items,...connections()]}
  revert(ctx:any){ctx.old.forEach(({e,x,y}:any)=>Object.assign(e,{x,y}));ctx.lines.forEach(({e,points}:any)=>e.waypoints=points);return [...ctx.items,...ctx.lines.map((l:any)=>l.e)]}
}
class ParamsCommand {
  execute(ctx:any){ctx.old=ctx.element.data;ctx.element.data={...ctx.old,...ctx.patch};return this.resize(ctx.element)}
  revert(ctx:any){ctx.element.data=ctx.old;return this.resize(ctx.element)}
  resize(element:any){element.width=['GATEWAY','JOIN'].includes(element.data.nodeType)?108:230;const lines=connections().filter((c:any)=>c.source===element||c.target===element);lines.forEach((c:any)=>c.waypoints=waypoints(c.source,c.target));return [element,...lines]}
}
class AppendCommand {
  preExecute(ctx:any){
    ctx.shape=ctx.existing||service('modeling').createShape(ctx.attrs,ctx.point,service('canvas').getRootElement())
    if(ctx.source)link(ctx.source,ctx.shape)
  }
  execute(){return []}
  revert(){return []}
}
class ChainCommands {
  static $inject=['commandStack']
  constructor(commandStack:any){
    commandStack.registerHandler('chain.layout',LayoutCommand)
    commandStack.registerHandler('chain.params',ParamsCommand)
    commandStack.registerHandler('chain.append',AppendCommand)
  }
}
onMounted(()=>{
  diagram=new Diagram({canvas:{container:container.value},modules:[Modeling,Selection,MoveCanvas,ZoomScroll,...(props.readonly?[]:[Move,Lasso,Align,Distribute,Snapping,GridSnapping,Connect,ContextPad,Bendpoints,HandTool,GlobalConnect]),{__init__:['chainRenderer','chainCommands'],chainRenderer:['type',Renderer],chainCommands:['type',ChainCommands],layouter:['type',Layouter]}]})
  if(!props.readonly)service('contextPad').registerProvider({getContextPadEntries(element:any){
    if(!['chain:Task','chain:Edge','chain:Start','chain:End'].includes(element.type))return {}
    const entries:Record<string,unknown>={delete:{group:'edit',title:'删除',html:`<button class="entry" type="button" aria-label="删除选中元素">${chainIcon('delete')}</button>`,action:{click:()=>service('modeling').removeElements([element])}}}
    if(element.type==='chain:Start')delete entries.delete
    if(element.type==='chain:Task'||element.type==='chain:Start'){
      entries.connect={group:'edit',title:'连接到其他节点',html:`<button class="entry" type="button" aria-label="从此节点连线">${chainIcon('connect')}</button>`,action:{click:(event:MouseEvent)=>service('connect').start(event,element),dragstart:(event:MouseEvent)=>service('connect').start(event,element)}}
      entries.append={group:'append',title:'添加后续任务',html:`<button class="entry" type="button" aria-label="添加后续任务">${chainIcon('task')}</button>`,action:{click:()=>emit('add',appendPosition(element),element.id)}}
    }
    if(element.type==='chain:Task'){
      entries.end={group:'append',title:'添加结束',html:`<button class="entry" type="button" aria-label="添加后续结束">${chainIcon('end')}</button>`,action:{click:()=>appendEnd(element.id)}}
      entries.edit={group:'edit',title:'编辑节点',html:`<button class="entry" type="button" aria-label="编辑此节点">${chainIcon('edit')}</button>`,action:{click:()=>emit('edit',{...element.data})}}
    }
    return entries
  }})
  const canvas=service('canvas'),factory=service('elementFactory'),root=factory.createRoot({id:'chain-root'});canvas.setRootElement(root)
  const positions=layoutGraph(props.nodes.map(n=>n.nodeCode),props.edges)
  props.nodes.forEach(n=>{let meta:any={};try{meta=JSON.parse(n.meta||'{}')}catch{};const p=meta.diagram||positions[n.nodeCode];canvas.addShape(factory.createShape({id:n.nodeCode,type:'chain:Task',data:{...n},width:['GATEWAY','JOIN'].includes(n.nodeType||'')?108:230,height:108,x:Number.isFinite(p?.x)?p.x:60,y:Number.isFinite(p?.y)?p.y:60}),root)})
  const flow=initialControlFlow(props.nodes,props.edges,props.controlFlow,props.boundaries)
  canvas.addShape(factory.createShape({id:START_ID,type:'chain:Start',width:44,height:44,...flow.start}),root)
  if(flow.end)canvas.addShape(factory.createShape({id:END_ID,type:'chain:End',width:44,height:44,...flow.end}),root)
  ;[...props.edges,...flow.edges].forEach((e,i)=>{const source=service('elementRegistry').get(e.fromNodeCode),target=service('elementRegistry').get(e.toNodeCode);canvas.addConnection(factory.createConnection({id:`edge-${i}`,type:'chain:Edge',data:{...e},source,target,waypoints:waypoints(source,target)}),root)})
  const taskOnly=(event:any)=>{const e=event.context.shape||event.context.element;return !props.readonly&&['chain:Task','chain:Start','chain:End'].includes(e?.type)}
  service('eventBus').on('commandStack.shape.move.canExecute',2000,taskOnly)
  service('eventBus').on('commandStack.connection.reconnect.canExecute',2000,(event:any)=>{
    const {source,target,connection}=event.context
    return !!canLink(source,target,connection)
  })
  service('eventBus').on('element.dblclick',(event:any)=>{if(event.element.type==='chain:Task')emit('edit',{...event.element.data})})
  service('eventBus').on('commandStack.connection.create.canExecute',2000,(event:any)=>{
    const {source,target}=event.context
    return canLink(source,target)
      ? {type:'chain:Edge',data:{fromNodeCode:source.id,toNodeCode:target.id}} : false
  })
  service('eventBus').on('element.mousedown',2000,(event:any)=>{
    const e=event.element,original=event.originalEvent
    if(!props.readonly&&e.type==='chain:Task'&&original.altKey){service('connect').start(original,e);return false}
  })
  const syncSelection=()=>{const selected=service('selection').get();emit('select',selected.length===1&&selected[0].type==='chain:Task'?{...selected[0].data}:undefined)}
  service('eventBus').on('selection.changed',()=>{if(!props.readonly)syncSelection()})
  service('eventBus').on('canvas.viewbox.changed',()=>{const v=service('canvas').viewbox();emit('viewport',{x:v.x,y:v.y,scale:v.scale})})
  service('eventBus').on('commandStack.changed',()=>{canUndo.value=service('commandStack').canUndo();canRedo.value=service('commandStack').canRedo();selectedBranch.value=undefined;emit('change');syncSelection()})
  service('eventBus').on('element.click',(event:any)=>{
    const e=event.element
    const label=e.type==='chain:Edge'?branchLabel(e.source.data||{},e.target.id):undefined
    selectedBranch.value=label?{source:e.source.data?.name||e.source.id,target:e.target.data?.name||e.target.id,label,state:props.edgeStates?({ACTIVE:'本次命中',SKIPPED:'未命中／已跳过'} as Record<string,string>)[props.edgeStates[`${e.source.id}->${e.target.id}`]||'']||'尚无判定证据':undefined}:undefined
    if(e.type!=='chain:Task')return
    if(props.readonly)emit('select',{...e.data})
  })
  const view=props.viewport
  if(view && Number.isFinite(view.x) && Number.isFinite(view.y) && Number.isFinite(view.scale) && view.scale>0){canvas.viewbox({x:view.x,y:view.y,width:container.value!.clientWidth/view.scale,height:container.value!.clientHeight/view.scale})}else fit()
})
onBeforeUnmount(()=>diagram?.destroy())
watch(()=>[props.tasks,props.states,props.edgeStates,props.durations],()=>{if(diagram)service('eventBus').fire('elements.changed',{elements:[...shapes(),...connections()]})},{deep:true})
function fit(){const items=flowShapes();if(!items.length)return;
  if(props.readonly && container.value){
    const w=container.value.clientWidth,h=container.value.clientHeight
    const left=Math.min(...items.map((e:any)=>e.x)),top=Math.min(...items.map((e:any)=>e.y))
    const right=Math.max(...items.map((e:any)=>e.x+e.width)),bottom=Math.max(...items.map((e:any)=>e.y+e.height))+30
    const scale=Math.max(.05,Math.min(1,Math.max(1,w-100)/Math.max(1,right-left),Math.max(1,h-200)/Math.max(1,bottom-top)))
    service('canvas').viewbox({x:left-40/scale,y:top-100/scale,width:w/scale,height:h/scale});return
  }
  const x=Math.min(...items.map((e:any)=>e.x))-110,y=Math.min(...items.map((e:any)=>e.y))-40;service('canvas').viewbox({x,y,width:Math.max(container.value?.clientWidth||0,Math.max(...items.map((e:any)=>e.x+e.width))-x+70),height:Math.max(container.value?.clientHeight||0,Math.max(...items.map((e:any)=>e.y+e.height))-y+90)})}
function zoom(f:number){const c=service('canvas');c.zoom(Math.max(.2,Math.min(2,c.zoom()*f)))}
function undo(){if(!props.readonly&&canUndo.value)service('commandStack').undo()}
function redo(){if(!props.readonly&&canRedo.value)service('commandStack').redo()}
function selectAll(){service('selection').select(shapes())}
function remove(){if(!props.readonly)service('modeling').removeElements(service('selection').get().filter((e:any)=>['chain:Task','chain:Edge','chain:End'].includes(e.type)))}
function align(event:Event){const el=event.target as HTMLSelectElement;if(el.value)service('alignElements').trigger(service('selection').get().filter((e:any)=>e.type==='chain:Task'),el.value);el.value=''}
function distribute(axis:string){service('distributeElements').trigger(service('selection').get().filter((e:any)=>e.type==='chain:Task'),axis)}
function autoLayout(){if(props.readonly)return;service('commandStack').execute('chain.layout',{items:flowShapes(),positions:layoutGraph(flowShapes().map((s:any)=>s.id),connections().map((e:any)=>({fromNodeCode:e.source.id,toNodeCode:e.target.id})))});fit()}
function appendPosition(source:any){return {x:source.x+source.width+190,y:source.y+source.height/2+(source.outgoing?.length||0)*160}}
function link(source:any,target:any){if(canLink(source,target))service('modeling').connect(source,target,{type:'chain:Edge',data:{fromNodeCode:source.id,toNodeCode:target.id}})}
function addNode(node:ChainNode,point?:Point,sourceId?:string){if(props.readonly)return;const source=sourceId?service('elementRegistry').get(sourceId):undefined;if(sourceId&&!source){emit('error','起点已删除，请重新选择');return};const ctx:any={attrs:{id:node.nodeCode,type:'chain:Task',data:node,width:['GATEWAY','JOIN'].includes(node.nodeType||'')?108:230,height:108},point:point||{x:220+shapes().length*30,y:180+shapes().length*30},source};service('commandStack').execute('chain.append',ctx);service('selection').select(ctx.shape)}
function appendEnd(sourceId?:string,point?:Point){if(props.readonly)return;const source=sourceId?service('elementRegistry').get(sourceId):undefined;const ctx:any={existing:boundaryShape('end'),attrs:{id:END_ID,type:'chain:End',width:44,height:44},point:point||(source?appendPosition(source):{x:680,y:120}),source};service('commandStack').execute('chain.append',ctx);service('selection').select(ctx.shape)}
function boundaryShape(kind:string){return service('elementRegistry').filter((e:any)=>e.type===(kind==='start'?'chain:Start':'chain:End'))[0]}
function selectBoundary(kind:string){service('selection').select(boundaryShape(kind))}
function dragElement(event:DragEvent,kind:string){if(props.readonly){event.preventDefault();return}if(event.dataTransfer){event.dataTransfer.effectAllowed='copy';event.dataTransfer.setData('application/x-chain-element',kind)}}
function dropElement(event:DragEvent){
  if(props.readonly||!container.value)return
  const kind=event.dataTransfer?.getData('application/x-chain-element');if(!['start','task','end','subchain','gateway','join'].includes(kind||''))return
  const rect=container.value.getBoundingClientRect(),view=service('canvas').viewbox(),point={x:view.x+(event.clientX-rect.left)/view.scale,y:view.y+(event.clientY-rect.top)/view.scale}
  if(['task','subchain','gateway','join'].includes(kind!)){emit('add',point,undefined,kind!.toUpperCase() as ChainNode['nodeType']);return}
  const shape=boundaryShape(kind!);if(!shape&&kind==='end'){appendEnd(undefined,point);return};service('modeling').moveShape(shape,{x:point.x-shape.x-shape.width/2,y:point.y-shape.y-shape.height/2});service('selection').select(shape)
}
function exportGraph(){const start=boundaryShape('start'),end=boundaryShape('end'),all=connections().map((e:any)=>({...e.data,fromNodeCode:e.source.id,toNodeCode:e.target.id}));const view=service('canvas').viewbox();return {viewport:{x:view.x,y:view.y,scale:view.scale},controlFlow:{version:1 as const,start:{x:start.x,y:start.y},end:end?{x:end.x,y:end.y}:null,edges:all.filter((e:ChainEdge)=>e.fromNodeCode===START_ID||e.toNodeCode===END_ID)},nodes:shapes().map((s:any)=>{let meta={};try{meta=JSON.parse(s.data.meta||'{}')}catch{};return {...s.data,meta:JSON.stringify({...meta,diagram:{x:s.x,y:s.y}})}}),edges:all.filter((e:ChainEdge)=>e.fromNodeCode!==START_ID&&e.toNodeCode!==END_ID)}}
function updateNode(id:string,patch:Partial<ChainNode>){const element=service('elementRegistry').get(id);if(!props.readonly&&element?.type==='chain:Task')service('commandStack').execute('chain.params',{element,patch})}
function updateNodeParams(id:string,value:string){updateNode(id,{overrideParams:value})}
function updatePredecessors(id:string,ids:string[]){
  if(props.readonly)return false
  const remaining=connections().filter((e:any)=>e.target.id!==id||e.source.id===START_ID).map((e:any)=>({fromNodeCode:e.source.id,toNodeCode:e.target.id}))
  for(const from of ids){if(!canConnect(flowShapes().map((s:any)=>s.id),remaining,from,id)){emit('error','前置节点不能形成环路');return false}remaining.push({fromNodeCode:from,toNodeCode:id})}
  connections().filter((e:any)=>e.target.id===id&&e.source.id!==START_ID&&!ids.includes(e.source.id)).forEach((e:any)=>service('modeling').removeConnection(e))
  for(const from of ids){if(!connections().some((e:any)=>e.source.id===from&&e.target.id===id))service('modeling').connect(service('elementRegistry').get(from),service('elementRegistry').get(id),{type:'chain:Edge',data:{fromNodeCode:from,toNodeCode:id}})}
  return true
}
defineExpose({addNode,exportGraph,updateNodeParams,updateNode,updatePredecessors})
</script>
<style scoped>
.element-palette button:disabled,.element-palette button:disabled:hover{color:#bfbfbf;background:transparent;cursor:not-allowed}
.chain-designer .element-palette{max-height:calc(100% - 120px);overflow-y:auto}
.branch-details{position:absolute;left:76px;top:70px;z-index:14;width:320px;max-width:calc(100% - 100px);max-height:50%;overflow:auto;background:#fff;border:1px solid #ddd;border-radius:6px;padding:14px;overflow-wrap:anywhere}
.palette-control-icon{width:30px;height:30px;fill:none;stroke:currentColor;stroke-width:2;stroke-linecap:round;stroke-linejoin:round;pointer-events:none;flex-shrink:0}
.chain-designer .diagram-toolbar{position:absolute;left:76px;top:12px;z-index:8;background:#ffffffed;border:1px solid #e8e8e8;border-radius:8px;max-width:calc(100% - 120px);box-shadow:0 2px 10px #0000000d}
.chain-designer .canvas-shell{position:absolute!important;inset:0;min-height:0!important}
.chain-designer .element-palette{top:12px}
.chain-designer{height:100%;display:flex;flex-direction:column;position:relative}
.chain-designer .canvas-shell{flex:1;min-height:420px}
.chain-designer .diagram-canvas{height:100%;position:absolute;inset:0;border:0;background-color:#fff}
.chain-designer .diagram-toolbar{padding:8px;border-bottom:1px solid #eee;gap:4px}
.diagram-canvas :deep(.djs-context-pad .entry){display:inline-flex;align-items:center;justify-content:center;width:32px;height:32px;border:0;border-radius:4px;background:#fff;color:#52565c;box-shadow:none;cursor:pointer}
.diagram-canvas :deep(.djs-context-pad .entry:hover){color:#1677ff;background:#e6f4ff}
.diagram-canvas :deep(.djs-context-pad .entry svg){pointer-events:none}
.canvas-shell{position:relative}.element-palette{position:absolute;left:12px;top:12px;display:flex;flex-direction:column;padding:6px;background:#fff;border:1px solid #d9d9d9;border-radius:8px;box-shadow:0 2px 8px #00000010;z-index:5}.element-palette button{display:grid;place-items:center;width:40px;height:42px;border:0;background:transparent;font-size:24px;cursor:pointer;border-radius:4px}.element-palette button:hover{background:#e6f4ff;color:#1677ff}.element-palette hr{width:32px;border:0;border-top:1px solid #ddd}.palette-start,.palette-end{width:25px;height:25px;border:2px solid currentColor;border-radius:50%}.palette-end{border-width:4px}.palette-task{width:28px;height:22px;border:2px solid currentColor;border-radius:5px}.canvas-zoom{position:absolute;bottom:12px;right:12px;display:flex;gap:1px;border:1px solid #ddd;border-radius:6px;overflow:hidden}.canvas-zoom button{background:white;border:0;padding:8px 12px;cursor:pointer}.diagram-canvas{background-image:radial-gradient(#cdd3dd 1px,transparent 1px)!important;background-size:20px 20px!important}
.chain-designer{min-width:0}.diagram-canvas :deep(svg:focus){outline:none}.diagram-canvas :deep(.djs-element.selected .djs-visual > rect){stroke:#1677ff;stroke-width:3px}
.diagram-toolbar{display:flex;gap:8px;flex-wrap:wrap}.diagram-toolbar button,.diagram-toolbar select{background:white;border:1px solid #d9d9d9;border-radius:4px;padding:5px 10px;cursor:pointer}.diagram-canvas{height:560px;min-height:360px;border:1px solid #e8e8e8;background:#fafcff}.diagram-canvas :deep(.djs-container){overflow:hidden!important}
</style>
<style scoped>
.chain-designer .canvas-zoom{flex-direction:column;gap:0;right:16px;bottom:16px;padding:3px;border-radius:2px;background:#fafafa;border:1px solid #d9d9d9;z-index:9}
.chain-designer .canvas-zoom button{position:relative;display:grid;place-items:center;width:38px;height:44px;padding:7px;background:transparent;color:#555}
.chain-designer .canvas-zoom button+button::before{content:'';position:absolute;top:0;left:9px;right:9px;border-top:1px solid #ddd}
.chain-designer .canvas-zoom button:hover{background:#e6f4ff;color:#1677ff}
.chain-designer .canvas-zoom button:focus-visible{outline:2px solid #1677ff;outline-offset:-2px}
.canvas-zoom svg{width:26px;height:26px;fill:none;stroke:currentColor;stroke-width:2.5;stroke-linecap:round;pointer-events:none}
</style>
