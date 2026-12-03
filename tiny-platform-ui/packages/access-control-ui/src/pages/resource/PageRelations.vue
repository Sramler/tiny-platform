<template>
  <a-descriptions :title="isDirectory ? '目录详情' : '页面详情'" bordered size="small" :column="2" class="relation-details">
    <a-descriptions-item label="资源名称">{{ pageInfo?.title || '—' }}</a-descriptions-item>
    <a-descriptions-item label="资源标识">{{ pageInfo?.name || '—' }}</a-descriptions-item>
    <a-descriptions-item label="资源类型">{{ isDirectory ? '目录' : '页面' }}</a-descriptions-item>
    <a-descriptions-item label="入口类型">{{ menuEntryType(pageInfo) }}</a-descriptions-item>
    <a-descriptions-item v-if="pageInfo?.contentPage" label="引用页面">{{ contentPageLabel(pageInfo.contentPage) }} <code v-if="pageInfo.contentPage.url">{{ pageInfo.contentPage.url }}</code></a-descriptions-item>
    <a-descriptions-item v-if="moduleInfo" label="所属功能">{{ moduleInfo.name }}</a-descriptions-item>
    <a-descriptions-item v-if="moduleInfo" label="功能标识"><code>{{ moduleInfo.code }}</code></a-descriptions-item>
    <a-descriptions-item label="状态">{{ pageInfo?.enabled === undefined ? '—' : pageInfo.enabled ? '启用' : '停用' }}</a-descriptions-item>
    <a-descriptions-item label="页面路由" :span="2">{{ pagePath }}</a-descriptions-item>
  </a-descriptions>
  <p v-if="pageInfo?.contentPage">按钮、接口和跨模块使用在引用页面维护，此处可配置页签自身的访问要求。</p>
  <a-tabs :active-key="relationSection" @update:active-key="changeRelationSection">
    <template #rightExtra><a-space v-if="relationSection==='direct' && directEditor?.canEdit">
      <a-button :disabled="directEditor.saving || !directEditor.readReady || !directEditor.canList" @click="directEditor.addRow()">增行</a-button>
      <a-button v-if="directEditor.rowCount" :disabled="directEditor.saving || !directEditor.readReady || !directEditor.checkedRows.length" @click="directEditor.removeRows()">删行</a-button>
      <a-button v-if="directEditor.checkedRows.length===1" :disabled="directEditor.saving || !directEditor.readReady || !directEditor.canList" @click="directEditor.editChecked()">修改</a-button>
    </a-space><a-space v-else-if="relationSection==='actions' && canEdit">
      <a-button :disabled="saving" @click="addActionRow">迁入已有资源</a-button>
      <a-button v-if="actionRows.length" :disabled="saving || !actionSelection.some(id=>id<0 || drafts.has(id))" @click="removeActionRows">移除草稿行</a-button>
      <a-button v-if="actionSelection.length===1 && actionSelection[0]>0" :disabled="saving" @click="edit(actionSelection[0])">修改</a-button>
    </a-space></template>
    <a-tab-pane v-if="ownsContent" key="direct" tab="页面直接依赖的 API"><ApiDependencyEditor ref="directEditor" owner="MENU" :owner-id="pageId" hide-toolbar hide-footer /></a-tab-pane>
    <a-tab-pane v-if="ownsContent" key="usage" tab="跨模块使用"><MenuUsageReferences v-if="relationSection==='usage'" ref="usageEditor" :page-id="pageId" /></a-tab-pane>
    <a-tab-pane v-if="ownsContent" key="actions" tab="页内页签与按钮">

      <a-alert v-if="error" type="warning" :message="error" />

      <a-table :data-source="actionRows" :columns="columns" :row-selection="canEdit ? {selectedRowKeys:actionSelection,onChange:(ids:(string|number)[])=>actionSelection=ids.map(Number)} : undefined" row-key="id" :loading="loading" :pagination="false">
        <template #bodyCell="{column,record}">
          <template v-if="column.dataIndex==='title' && record.id&lt;0"><a-popover :open="referenceId===record.id" placement="bottomLeft"><template #content><div style="width:800px;max-width:80vw"><ExistingUiActionPicker :key="actionQuery[record.id]" :page-id="pageId" :initial-keyword="actionQuery[record.id]" @select="stageExisting" /><a-button @click="referenceId=null">取消</a-button></div></template><a-input-search v-model:value="actionQuery[record.id]" placeholder="搜索需要迁入的资源" @change="referenceId=record.id" @search="referenceId=record.id" /></a-popover></template>
          <template v-if="column.key === 'type'">{{ record.id<0?'—':record.presentationKind === 'TAB' ? '页内页签' : '按钮' }}</template>
          <template v-if="column.key === 'migrationSource'">{{ record.migrationFrom || '—' }}</template>
          <template v-if="column.key === 'parentAction'">{{ parentActionLabel(record.parentUiActionId) }}</template>
          <template v-if="column.key === 'state'"><a-tag :color="record.pagePath !== pagePath ? 'red' : !record.enabled ? 'orange' : 'green'">{{ record.id<0?'待选择':drafts.has(Number(record.id))?'待保存':record.pagePath !== pagePath ? '关联异常：页面路径不一致' : !record.enabled ? '停用' : '已关联页面' }}</a-tag></template>
          <template v-if="column.key === 'operations'"><a-space><a-button v-if="presentation.visible('ui-action-api-dependencies-read')" :disabled="record.id<0 || !authorization.allows('UI_ACTION','list')" @click="selected = Number(record.id)">资源关联</a-button></a-space></template>
        </template>
      </a-table>
    </a-tab-pane>
    <a-tab-pane key="business" :tab="pageInfo?.contentPage ? '入口访问要求' : '业务权限'"><ResourceBusinessPermissions ref="businessEditor" kind="MENU" :resource-id="pageId" hide-footer /></a-tab-pane>
  </a-tabs>
  <a-drawer :open="selected !== null" title="按钮调用的 API" width="820" @close="closeVerificationDrawer" destroy-on-close>
    <UiActionRelations ref="buttonEditor" v-if="selected!==null" :owner-id="selected" :resource="selectedAction" :presentation-check="presentation.visible" />
    <template #footer><DependencyFooter :editor="buttonEditor?.footerEditor" /></template>
  </a-drawer>
  <a-drawer :open="editing !== undefined" title="资源信息与页面归属" width="800" @close="closeEditing" destroy-on-close>
    <a-alert v-if="error" type="error" :message="error" />
    <ResourceForm ref="editForm" relation-only v-if="editing" kind="UI_ACTION" :value="editing" :saving="saving" :read-ready="draftReadReady" @save="save" />
  </a-drawer>

</template>
<script setup lang="ts">
import { confirmVerificationDraftLeave } from '../../composables/operationVerificationDrafts'
function closeVerificationDrawer() { if (confirmVerificationDraftLeave()) selected.value = null }

import { useUiActionProjection } from '../../composables/useUiActionProjection'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { Modal } from 'ant-design-vue'
import { registerResourceDraftGuard } from '../../composables/operationVerificationDrafts'
import ExistingUiActionPicker from './ExistingUiActionPicker.vue'
import { resourceWriteError } from './resourceWriteError'
import { editCarrier, getCarrierForEdit, listCarriers, type CarrierItem, type CarrierDefinition } from '../../api/carrier'
import { useCarrierAuthorization } from '../../composables/useCarrierAuthorization'
import ApiDependencyEditor from './ApiDependencyEditor.vue'
import ResourceBusinessPermissions from './ResourceBusinessPermissions.vue'
import DependencyFooter from './DependencyFooter.vue'
import UiActionRelations from './UiActionRelations.vue'
import ResourceForm from './ResourceForm.vue'
import MenuUsageReferences from './MenuUsageReferences.vue'
import type { MenuItem } from '../../api/menu'
import { contentPageLabel, menuEntryType, menuFunctionModule, type MenuEntry } from '../menu/menuFunctionEntry'

const props = defineProps<{ pageId: number; pagePath: string; pageInfo?: MenuEntry & Pick<MenuItem, 'name' | 'title' | 'enabled'> }>()
const moduleInfo = computed(() => menuFunctionModule(props.pageInfo))
const isDirectory=computed(()=>props.pageInfo?.type===0)
const ownsContent = computed(() => !isDirectory.value && !props.pageInfo?.contentPage)
const authorization = useCarrierAuthorization()
// Nested button controls belong to the UI-action resource page, not the menu page.
// Read that page's actual display grants rather than inheriting unrelated action keys.
const uiProjection=useUiActionProjection(computed(()=>'/system/resource/ui-actions'),ownsContent)
const presentation={visible:uiProjection.visible,context:computed(()=>['ui-action-edit','ui-action-api-dependencies-read','ui-action-api-dependencies-change'].filter(uiProjection.visible).join('|'))}
const buttonEditor=ref<InstanceType<typeof UiActionRelations>>()
const directEditor=ref<InstanceType<typeof ApiDependencyEditor>>()
const usageEditor=ref<InstanceType<typeof MenuUsageReferences>>()
const businessEditor=ref<InstanceType<typeof ResourceBusinessPermissions>>()
const relationSection=ref(ownsContent.value?'direct':'business')
function changeRelationSection(next: string | number) { if (confirmVerificationDraftLeave()) relationSection.value = String(next) }
const editForm=ref<InstanceType<typeof ResourceForm>>()
const canEdit=computed(()=>ownsContent.value && presentation.visible('ui-action-edit') && authorization.allows('UI_ACTION','edit') && authorization.allows('UI_ACTION','list'))
const unregisterDraft=registerResourceDraftGuard(()=>pendingActionRows.value.length>0 || drafts.value.size>0 || !!editing.value && !!editForm.value?.dirty)
function closeEditing(){if(saving.value)return;if(!editForm.value?.dirty){editing.value=undefined;return}const target=editing.value;Modal.confirm({title:'放弃未保存的资源信息与页面归属？',onOk:()=>{if(!saving.value && editing.value===target)editing.value=undefined}})}

const actions=ref<CarrierItem[]>([]), selected=ref<number|null>(null), editing=ref<CarrierItem>(), loading=ref(false), saving=ref(false), error=ref(''), offset=ref(0)
const pendingActionRows=ref<number[]>([]),actionSelection=ref<number[]>([]),actionQuery=ref<Record<number,string>>({}),referenceId=ref<number|null>(null),drafts=ref(new Map<number,CarrierItem & {migrationFrom?:string}>()),rowSequence=ref(0)
const actionRows=computed(()=>[...actions.value.filter(row=>!drafts.value.has(row.id)),...drafts.value.values(),...pendingActionRows.value.map(id=>({id,title:'',name:'',pagePath:props.pagePath}))])
function addActionRow(){pendingActionRows.value.push(--rowSequence.value)}
function removeActionRows(){pendingActionRows.value=pendingActionRows.value.filter(id=>!actionSelection.value.includes(id));for(const id of actionSelection.value)drafts.value.delete(id);actionSelection.value=[]}
async function stageExisting(row:CarrierItem){
  const valid=authorization.capture('UI_ACTION','edit'),attempt=generation
  const targetPage=props.pageId,targetPath=props.pagePath,draftRow=referenceId.value
  if(draftRow===null || !pendingActionRows.value.includes(draftRow))return
  try{
    const detail=await getCarrierForEdit('UI_ACTION',row.id)
    if(!valid()||attempt!==generation||!canEdit.value||detail.parentMenuId===targetPage)return
    const source=detail.pagePath || `页面 #${detail.parentMenuId}`
    Modal.confirm({
      title:'确认迁移资源所属页面',
      content:`将“${detail.title}”从 ${source} 迁移到 ${targetPath}。${detail.parentUiActionId ? '原所属页签将清除。' : ''}原页面将不再包含此入口，已有展示授权或子资源可能阻止保存。确认后加入草稿，仍需手动保存。`,
      okText:'加入迁移草稿',
      onOk:()=>{
        if(!valid()||attempt!==generation||!canEdit.value||props.pageId!==targetPage||props.pagePath!==targetPath||!pendingActionRows.value.includes(draftRow))return
        drafts.value.set(row.id,{...detail,parentMenuId:targetPage,pagePath:targetPath,parentUiActionId:null,migrationFrom:source})
        pendingActionRows.value=pendingActionRows.value.filter(id=>id!==draftRow)
        referenceId.value=null
      }
    })
  }catch{error.value='资源读取失败，草稿保留'}
}
async function saveRelations(){if(!canEdit.value||saving.value)return;if(pendingActionRows.value.length){error.value='请先选择新增行的资源或删除空行';return}const valid=authorization.capture('UI_ACTION','edit');saving.value=true;try{for(const [id,row] of [...drafts.value]){if(!valid())throw new Error();await editCarrier('UI_ACTION',id,{presentationKind:row.presentationKind!,name:row.name,title:row.title,actionKey:row.actionKey!,pagePath:row.pagePath!,parentMenuId:row.parentMenuId!,parentUiActionId:row.parentUiActionId??null,sort:row.sort!,enabled:row.enabled});if(!valid())return;drafts.value.delete(id)}await load(offset.value)}catch(failure){error.value=resourceWriteError(failure,'部分页面归属未保存；已完成项已移出草稿，剩余草稿保留，请核对后手动重试。')}finally{saving.value=false}}
function reloadRelations(){if(!drafts.value.size&&!pendingActionRows.value.length){void refreshAuthorization();return}Modal.confirm({title:'重新加载并放弃未保存的页面归属草稿？',onOk:()=>{drafts.value.clear();pendingActionRows.value=[];void refreshAuthorization()}})}
const selectedAction=computed(()=>actions.value.find(row=>row.id===selected.value))
const columns=[{title:'资源名称',dataIndex:'title',width:210},{title:'类型',key:'type'},{title:'界面操作标识',dataIndex:'actionKey'},{title:'迁移前页面',key:'migrationSource'},{title:'所属页签',key:'parentAction'},{title:'关联状态',key:'state'},{title:'操作',key:'operations'}]
function parentActionLabel(id?: number | null) { if (!id) return '直接属于页面'; const parent = actions.value.find(item => item.id === id); return parent ? `${parent.title || parent.name} (#${id})` : `#${id}（当前页未加载）` }
const draftReadReady=ref(false)
let generation=0
async function load(next=0) {
  const attempt=++generation,valid=authorization.capture('UI_ACTION','list');actions.value=[];error.value='';offset.value=next
  if(!ownsContent.value)return
  if(!valid()){error.value='无按钮读取权限，无法判定关联完整性。';return} loading.value=true
  try {const values:CarrierItem[]=[];for(let page=0;page<=10000;page+=50){const batch=await listCarriers('UI_ACTION',{parentMenuId:props.pageId,limit:50,offset:page});if(attempt!==generation||!valid())return;values.push(...batch);if(batch.length<50){actions.value=values;return}if(page===10000)throw new Error('Too many associated resources')} }
  catch {if(attempt===generation)error.value='按钮关联读取失败'} finally{if(attempt===generation)loading.value=false}
}
async function edit(id:number){const attempt=generation,valid=authorization.capture('UI_ACTION','edit');if(!valid() || !canEdit.value)return;try{const value=await getCarrierForEdit('UI_ACTION',id);if(attempt===generation&&valid()){draftReadReady.value=true;editing.value=value;return value}}catch{error.value='按钮详情读取失败'}}
async function save(value:CarrierDefinition){if(!canEdit.value||!editing.value||saving.value||!draftReadReady.value)return;drafts.value.set(editing.value.id,{...editing.value,...value} as CarrierItem);editing.value=undefined}

watch(presentation.context, () => { if (!presentation.visible('ui-action-edit')) editing.value = undefined;  if (!presentation.visible('ui-action-api-dependencies-read')) selected.value = null }, {flush:'sync'})
function clearDrafts(){drafts.value.clear();pendingActionRows.value=[];referenceId.value=null;actionSelection.value=[];draftReadReady.value=false;selected.value=null;editing.value=undefined;saving.value=false}
watch([()=>props.pageId,authorization.identityScopeKey,ownsContent],()=>{clearDrafts();offset.value=0;relationSection.value=ownsContent.value?'direct':'business'},{flush:'sync'})
watch([()=>authorization.allows('UI_ACTION','list'),()=>authorization.allows('UI_ACTION','edit')],([list,edit])=>{if(!list)clearDrafts();else if(!edit)editing.value=undefined},{flush:'sync'})
async function refreshAuthorization(){
  draftReadReady.value=false;const row=editing.value,valid=authorization.capture('UI_ACTION',row?'edit':'list')
  await load(offset.value);const attempt=generation
  if(!valid())return
  try{if(row)await getCarrierForEdit('UI_ACTION',row.id);else if(error.value)return;if(attempt===generation&&valid()&&editing.value===row)draftReadReady.value=true}
  catch(failure){if(attempt!==generation||!valid())return;const status=(failure as {response?:{status?:number};status?:number})?.response?.status??(failure as {status?:number})?.status;if(status===403||status===401||status===404)editing.value=undefined;else error.value='无法确认当前资源读取权限，请重试后再保存。'}
}
watch([()=>props.pageId,authorization.context,ownsContent],()=>{draftReadReady.value=false;void refreshAuthorization()},{immediate:true,flush:'sync'})
defineExpose({footerEditor:computed(()=>relationSection.value==='business'?businessEditor.value?.footerEditor:relationSection.value==='direct'?directEditor.value:relationSection.value==='usage'?usageEditor.value:{canEdit:canEdit.value,saving:saving.value,readReady:!loading.value,reload:reloadRelations,save:saveRelations})})
onBeforeUnmount(()=>{generation++;unregisterDraft()})
</script>

<style scoped>.relation-details { margin-bottom: 20px; }</style>
