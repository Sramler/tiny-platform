<template>
 <a-descriptions title="资源详情" bordered size="small" :column="2" class="owner-details">
  <a-descriptions-item label="资源名称">{{resource?.title || '—'}}</a-descriptions-item><a-descriptions-item label="资源标识">{{resource?.name || '—'}}</a-descriptions-item>
  <a-descriptions-item label="资源类型">{{resource?.presentationKind==='TAB'?'页内页签':'按钮'}}</a-descriptions-item><a-descriptions-item label="状态">{{resource?.enabled?'启用':'停用'}}</a-descriptions-item>
  <a-descriptions-item label="所属页面路由">{{detail?.pagePath || resource?.pagePath || '—'}}</a-descriptions-item><a-descriptions-item label="所属页签">{{resource?.parentUiActionId ? `#${resource.parentUiActionId}` : '直接属于页面'}}</a-descriptions-item>
 </a-descriptions>
 <a-alert v-if="error" type="error" :message="error" />
 <a-tabs :active-key="section" @update:active-key="changeSection">
  <template #rightExtra><a-space v-if="section==='api' && editor?.canEdit"><a-button :disabled="editor.saving || !editor.readReady || !editor.canList" @click="editor.addRow()">增行</a-button><a-button v-if="editor.rowCount" :disabled="editor.saving || !editor.readReady || !editor.checkedRows.length" @click="editor.removeRows()">删行</a-button><a-button v-if="editor.checkedRows.length===1" :disabled="editor.saving || !editor.readReady || !editor.canList" @click="editor.editChecked()">修改</a-button></a-space></template>
  <a-tab-pane key="page" tab="关联页面">
    <a-table v-if="currentResource?.parentMenuId" size="small" :data-source="pageRows" :columns="pageColumns" row-key="id" :pagination="false" table-layout="fixed" />
    <a-spin v-else :spinning="reading"><ResourceForm ref="pageForm" v-if="detail && canBind" kind="UI_ACTION" :value="detail" relation-only :read-ready="ready" :saving="saving" @save="stage" /><a-alert v-else-if="!reading" type="warning" message="当前无法维护页面归属，请核对资源详情读取和编辑权限。" /></a-spin></a-tab-pane>
  <a-tab-pane key="api" tab="调用的 API"><ApiDependencyEditor ref="editor" owner="UI_ACTION" :owner-id="ownerId" :presentation-check="presentationCheck" hide-toolbar hide-footer /></a-tab-pane>
  <a-tab-pane key="references" tab="功能引用"><UiActionFunctionReferences v-if="section === 'references'" :owner-id="ownerId" /></a-tab-pane>
  <a-tab-pane key="business" tab="业务权限"><ResourceBusinessPermissions ref="businessEditor" kind="UI_ACTION" :resource-id="ownerId" hide-footer /></a-tab-pane>
 </a-tabs>
</template>
<script setup lang="ts">
import {computed,ref,watch,onBeforeUnmount} from 'vue'
import {getCarrierForEdit,editCarrier,type CarrierItem,type CarrierDefinition} from '../../api/carrier'
import ApiDependencyEditor from './ApiDependencyEditor.vue'
import UiActionFunctionReferences from './UiActionFunctionReferences.vue'
import ResourceForm from './ResourceForm.vue'
import ResourceBusinessPermissions from './ResourceBusinessPermissions.vue'
const businessEditor=ref<InstanceType<typeof ResourceBusinessPermissions>>()
import {useCarrierAuthorization} from '../../composables/useCarrierAuthorization'
import {useResourcePresentation} from '../../composables/resourcePresentation'
import {confirmVerificationDraftLeave,registerResourceDraftGuard} from '../../composables/operationVerificationDrafts'
const props=defineProps<{ownerId:number;resource?:CarrierItem;presentationCheck?:(key:string)=>boolean}>()
const pageForm=ref<InstanceType<typeof ResourceForm>>()
const editor=ref<InstanceType<typeof ApiDependencyEditor>>(),section=ref('api'),detail=ref<CarrierItem>(),draft=ref<CarrierDefinition>(),error=ref(''),reading=ref(false),saving=ref(false),ready=ref(false)
const auth=useCarrierAuthorization(),presentation=useResourcePresentation()
const currentResource=computed(()=>detail.value??props.resource)
const pageColumns=[{title:'所属页面',dataIndex:'page',width:180},{title:'页面路由',dataIndex:'path',width:240,ellipsis:true},{title:'所属页签',dataIndex:'tab',width:180},{title:'关联状态',dataIndex:'state',width:100}]
const pageRows=computed(()=>currentResource.value?.parentMenuId?[{id:currentResource.value.parentMenuId,page:`#${currentResource.value.parentMenuId}`,path:currentResource.value.pagePath||'—',tab:currentResource.value.parentUiActionId?`#${currentResource.value.parentUiActionId}`:'直接属于页面',state:'已关联'}]:[])
const unbound=computed(()=>!!currentResource.value && !currentResource.value.parentMenuId)
const canBind=computed(()=>unbound.value && (props.presentationCheck??presentation.visible)('ui-action-edit')&&auth.allows('UI_ACTION','edit'))
function changeSection(next:string|number){if(confirmVerificationDraftLeave())section.value=String(next)}
let generation=0
async function read(){const attempt=++generation,valid=auth.capture('UI_ACTION','edit');ready.value=false;error.value='';if(!valid()){detail.value=undefined;return}if(!unbound.value&&!detail.value)return;reading.value=true;try{const value=await getCarrierForEdit('UI_ACTION',props.ownerId);if(attempt===generation&&valid()){detail.value=value;ready.value=true}}catch{if(attempt===generation)error.value='无法读取当前资源归属，请重试'}finally{if(attempt===generation)reading.value=false}}
function stage(value:CarrierDefinition){if(canBind.value&&ready.value){draft.value=value;error.value='归属草稿已确认，请点击底部保存关联。'}}
async function save(){if(!draft.value||!canBind.value||!ready.value||saving.value)return;const valid=auth.capture('UI_ACTION','edit'),attempt=generation;saving.value=true;try{await editCarrier('UI_ACTION',props.ownerId,draft.value);if(attempt===generation&&valid()){draft.value=undefined;await read()}}catch{if(attempt===generation)error.value='保存未成功，归属草稿保留；完成验证或核对引用后请手动重试。'}finally{saving.value=false}}
function reload(){if(!confirmVerificationDraftLeave())return;draft.value=undefined;void read()}
const unregister=registerResourceDraftGuard(()=>!!draft.value || !!pageForm.value?.dirty)
watch([()=>props.ownerId,auth.identityScopeKey],()=>{draft.value=undefined;detail.value=undefined;section.value=unbound.value?'page':'api';void read()},{immediate:true})
watch(auth.context,()=>{ready.value=false;void read()})
onBeforeUnmount(()=>{generation++;unregister()})
defineExpose({footerEditor:computed(()=>section.value==='business'?businessEditor.value?.footerEditor:section.value==='page'?{canEdit:canBind.value,saving:saving.value,readReady:ready.value&&!!draft.value,reload,save}:section.value==='api'?editor.value:undefined)})
</script>
<style scoped>.owner-details{margin-bottom:20px}</style>
