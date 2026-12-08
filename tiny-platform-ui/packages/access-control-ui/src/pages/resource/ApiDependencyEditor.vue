<template>
  <a-space direction="vertical" style="width:100%" :size="16">
    <a-alert v-if="error" type="error" :message="error" />
    <a-button v-if="error && canRead" @click="validateRead">重新校验读取</a-button>
    <a-spin :spinning="loading">
      <template v-if="snapshot">
        <span>执行作用域：{{ snapshot.scope === 'PLATFORM' ? '平台' : '租户' }}</span>
        <span v-if="snapshot.executionProvidedByReference">业务执行接口由引用目标维护。</span>
        <a-tag v-else-if="!snapshot.declared" color="orange">关联缺失：尚未维护</a-tag>
        <div class="association-table">
          <div v-if="!hideToolbar" class="association-toolbar"><a-space v-if="canEdit">
            <a-button :disabled="saving || !readReady || !authorization.allows('API_ENDPOINT','list')" @click="addRow">增行</a-button>
            <a-button v-if="editableRows.length" :disabled="saving || !readReady || !checkedRows.length" @click="removeRows">删行</a-button>
            <a-button v-if="checkedRows.length===1" :disabled="saving || !readReady || !authorization.allows('API_ENDPOINT','list')" @click="editChecked">修改</a-button>
          </a-space></div>

            <a-table size="small" table-layout="fixed" :scroll="{x:1760}" :data-source="editableRows" :columns="relationColumns" row-key="id" :pagination="false" :row-selection="canEdit ? {selectedRowKeys:checkedRows,getCheckboxProps:(row:{id:number}) => ({disabled:isManagedGesture(row.id)}),onChange:(keys:(string|number)[])=>checkedRows=keys.map(Number)} : undefined">
              <template #expandedRowRender="{record}">
                <WorkloadDependencies v-if="record.id > 0" :dependencies="linkedWorkloads(record as CarrierItem)" />
                <HttpResourceAttributesPanel :attributes="record.httpResource" />
              </template>
              <template #bodyCell="{column,record}"><template v-if="column.dataIndex==='title' && (record.id&lt;0 || referencing===Number(record.id))"><a-popover :open="pickerOpen && referencing===Number(record.id)" placement="bottomLeft" trigger="click" :overlay-style="{maxWidth:'calc(100vw - 48px)'}">
                <template #content><div class="inline-api-reference">            <a-space class="dependency-search">
              <a-input v-model:value="query" placeholder="按名称、资源标识或接口路径查询" @press-enter="search(0)" />
              <a-select v-model:value="method" allow-clear placeholder="全部请求方法" style="width:150px" :options="['GET','POST','PUT','PATCH','DELETE','HEAD','OPTIONS'].map(value=>({value,label:value}))" />
              <a-button :disabled="searching" @click="search(0)">查询接口</a-button>
            </a-space>
            <a-alert v-if="candidateError" type="warning" :message="candidateError" />
            <a-table size="small" :scroll="{x:900,y:420}" :loading="searching" :data-source="candidates" :columns="pickerColumns" row-key="id" :pagination="false" :row-selection="{type:pickerMode==='edit'?'radio':'checkbox',selectedRowKeys:pickerIds,preserveSelectedRowKeys:true,onChange:choose}">
              <template #bodyCell="{column,record}"><template v-if="column.key==='action'">{{ actions(record as CarrierItem) }}</template><template v-else-if="column.key==='state'">{{record.id<0?'待选择':record.enabled?'启用':'停用'}}</template></template>
            </a-table>
            <a-space><a-button :disabled="offset===0 || searching" @click="search(offset-50)">上一页接口</a-button><span>第 {{offset/50+1}} 页 · 已选 {{pickerIds.length}} 项</span><a-button :disabled="!hasNext || searching" @click="search(offset+50)">下一页接口</a-button></a-space>
            <a-divider>已选接口</a-divider>
            <a-tag v-for="row in pickerRows" :key="row.id" closable @close.prevent="choose(pickerIds.filter(id=>id!==row.id))">{{row.method}} {{row.uri}}</a-tag>
            <div class="reference-footer"><a-space><a-button @click="pickerOpen=false">取消</a-button><a-button type="primary" :disabled="saving || !readReady || !canEdit" @click="confirmPicker">确认选择</a-button></a-space></div>
          </div></template>
                <a-input-search v-model:value="rowQueries[Number(record.id)]" placeholder="输入资源名称搜索接口" :disabled="saving || !readReady" @change="referenceRow(Number(record.id))" @search="referenceRow(Number(record.id))" @press-esc="pickerOpen=false" />
              </a-popover></template>
              <template v-else-if="column.key==='purpose'">
                <a-select v-if="record.id>0 && canEdit && !isManagedGesture(record.id)" :value="linkDrafts[record.id]?.purpose === 'LEGACY' && !originalLink(record.id) ? undefined : linkDrafts[record.id]?.purpose" placeholder="选择调用用途" :options="purposeOptions(record.id)" :disabled="saving || !readReady" aria-label="调用用途" style="width:100%" @update:value="value=>changeLink(record.id,{purpose:value as DependencyPurpose})" />
                <template v-else>{{ purposeLabel(linkDrafts[record.id]?.purpose) }}</template>
              </template>
              <template v-else-if="column.key==='authorizationRelation'">
                <a-select v-if="record.id>0 && canEdit && !isManagedGesture(record.id)" :value="linkDrafts[record.id]?.authorizationRelation" :options="relationOptions" :disabled="saving || !readReady" aria-label="授权关系" style="width:100%" @update:value="value=>changeLink(record.id,{authorizationRelation:value as DependencyAuthorizationRelation})" />
                <template v-else>{{ relationOptions.find(option=>option.value===linkDrafts[record.id]?.authorizationRelation)?.label || '—' }}</template>
              </template>
              <template v-else-if="column.key==='action'"><span :title="actions(record as CarrierItem)">{{record.id<0?'—':actions(record as CarrierItem)}}</span></template>
              <template v-else-if="column.key==='businessAction'">{{linkDrafts[record.id]?.businessAction || '—'}}</template>
              <template v-else-if="column.key==='executionPoint'">
                <a-select v-if="canEdit && !isManagedGesture(record.id) && hasExecutionCommands(record as CarrierItem)" :value="linkDrafts[record.id]?.executionPoint || undefined" :options="executionChoices(record as CarrierItem)" placeholder="选择实际执行动作" :disabled="saving || !readReady" aria-label="实际执行动作" style="width:100%" @update:value="value=>changeExecution(record as CarrierItem,String(value))" />
                <span v-else :title="executionPoint(record as CarrierItem)">{{ record.id<0?'—':executionPoint(record as CarrierItem) }}</span>
              </template>
              <template v-else-if="column.key==='validation'"><a-tag v-if="isManagedGesture(record.id)">受管，只读</a-tag><span :title="validation(record.id)">{{ validation(record.id) }}</span></template><template v-else-if="column.key==='state'">{{record.id<0?'待选择':record.enabled?'启用':'停用'}}</template></template>
            </a-table>
        </div>
        <template v-if="canEdit">

          <div v-if="!hideFooter" class="association-footer"><a-space><a-button :disabled="saving" @click="reload">重新加载</a-button><a-button type="primary" :loading="saving" :disabled="!readReady" @click="save">保存关联</a-button></a-space></div>
        </template>
      </template>
    </a-spin>
  </a-space>
</template>
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import HttpResourceAttributesPanel from './HttpResourceAttributesPanel.vue'
import WorkloadDependencies from './WorkloadDependencies.vue'
import { resourceWriteError } from './resourceWriteError'
import { useResourcePresentation } from '../../composables/resourcePresentation'
import { message, Modal } from 'ant-design-vue'
import { registerResourceDraftGuard } from '../../composables/operationVerificationDrafts'
import { getApiDependencies, saveApiDependencies, type DependencyOwner, type DependencyView, type DependencyLink, type DependencyPurpose, type DependencyAuthorizationRelation } from '../../api/apiDependencies'
import { listCarriers, type CarrierItem } from '../../api/carrier'
import { useCarrierAuthorization } from '../../composables/useCarrierAuthorization'
import { useMenuAuthorization } from '../../composables/useMenuAuthorization'
const props = defineProps<{ owner: DependencyOwner; ownerId: number; presentationCheck?: (key:string)=>boolean; hideToolbar?:boolean; hideFooter?:boolean; suggestedEndpoint?:CarrierItem; removeEndpointId?:number }>()
const emit = defineEmits<{ saved: [] }>()
const authorization = useCarrierAuthorization(), menu = useMenuAuthorization()
const snapshot = ref<DependencyView>(), selected = ref<number[]>([]), declared = ref(false), error = ref('')
const linkDrafts = ref<Record<number, DependencyLink>>({})
const readReady = ref(false)
const loading = ref(false), saving = ref(false), searching = ref(false), query = ref(''), offset = ref(0), hasNext = ref(false)
const candidates = ref<CarrierItem[]>([])
const selectedCandidates = ref<CarrierItem[]>([])
const method = ref<string>()
const candidateError = ref('')
const rowQueries=ref<Record<number,string>>({})
const pendingRows=ref<number[]>([]), pendingSequence=ref(0), referencing=ref<number>()
const normalizedLink = ({apiEndpointId,purpose,authorizationRelation,businessAction,executionPoint}:DependencyLink):DependencyLink => ({apiEndpointId,purpose,authorizationRelation,businessAction,...(executionPoint ? {executionPoint} : {})})
const fingerprint = (links: DependencyLink[], value: boolean) => JSON.stringify([value,links.map(normalizedLink).sort((a,b)=>a.apiEndpointId-b.apiEndpointId)])
const draftLinks = computed(() => selected.value.map(id=>linkDrafts.value[id]).filter((row):row is DependencyLink=>!!row))
const dirty = computed(() => !!snapshot.value && fingerprint(draftLinks.value,declared.value) !== fingerprint(snapshot.value.links,snapshot.value.declared))
const unregisterDraft = registerResourceDraftGuard(()=>dirty.value || pendingRows.value.length>0)
function reload() { if (!dirty.value && !pendingRows.value.length) { void load(); return }; const attempt=generation; Modal.confirm({title:'重新加载并放弃未保存的接口关联？',onOk:()=>{if(attempt===generation&&!saving.value)return load()}}) }
const presentation = useResourcePresentation()
const visible = (key:string)=>(props.presentationCheck ?? presentation.visible)(key)
const canRead = computed(() => visible(`${props.owner === 'MENU' ? 'menu' : 'ui-action'}-api-dependencies-read`) && (props.owner === 'MENU' ? menu.allows('view') : authorization.allows('UI_ACTION', 'list')))
const canEdit = computed(() => visible(`${props.owner === 'MENU' ? 'menu' : 'ui-action'}-api-dependencies-change`) && (props.owner === 'MENU' ? menu.allows('edit') : authorization.allows('UI_ACTION', 'edit')))
const columns = [{title:'资源名称',dataIndex:'title'},{title:'资源标识',dataIndex:'name'},{title:'请求方法',dataIndex:'method'},{title:'接口路径',dataIndex:'uri'},{title:'状态',key:'state'}]
const pickerOpen=ref(false), pickerIds=ref<number[]>([]), checkedRows=ref<number[]>([]), pickerMode=ref<'all'|'add'|'edit'>('all'), replacing=ref<number>()
const pickerColumns=[{title:'资源名称',dataIndex:'title',width:210,ellipsis:true},{title:'请求方法',dataIndex:'method',width:90},{title:'接口路径',dataIndex:'uri',width:220,ellipsis:true},{title:'业务动作',key:'action',width:210,ellipsis:true},{title:'状态',key:'state',width:90}]
const relationColumns = [...pickerColumns.filter(column=>column.key!=='state').map(column=>column.key==='action'?{...column,title:'实际业务动作'}:column), {title:'关联业务动作',key:'businessAction',width:210,ellipsis:true}, {title:'调用用途',key:'purpose',width:165}, {title:'授权关系',key:'authorizationRelation',width:165}, {title:'实际执行点',key:'executionPoint',width:220,ellipsis:true}, {title:'一致性',key:'validation',width:220,ellipsis:true}]
const purposes: {value:DependencyPurpose;label:string}[]=[{value:'EXECUTE',label:'业务执行'},{value:'AUXILIARY_READ',label:'辅助读取'},{value:'REFERENCE_QUERY',label:'参照查询'},{value:'VALIDATION',label:'业务校验'},{value:'REFRESH',label:'完成后刷新'}]
const relationOptions: {value:DependencyAuthorizationRelation;label:string}[]=[{value:'CURRENT_ACTION',label:'当前资源业务动作'},{value:'INDEPENDENT_ACTION',label:'独立业务动作'}]
const originalLink=(id:number)=>snapshot.value?.links.find(row=>row.apiEndpointId===id)
const isManagedGesture = (id: number) => originalLink(id)?.managed === true || snapshot.value?.optionalGestureEndpointIds?.includes(id) === true
function purposeOptions(id: number) {
  const original = originalLink(id)?.purpose
  const available = snapshot.value?.executionProvidedByReference && original !== 'EXECUTE'
    ? purposes.filter(option => option.value !== 'EXECUTE') : purposes
  return original === 'LEGACY' ? [{ value: 'LEGACY', label: '历史未分类', disabled: true }, ...available] : available
}
const purposeLabel=(value?:DependencyPurpose)=>purposes.find(option=>option.value===value)?.label || (value==='LEGACY'?'历史未分类':'待选择')
const knownRows=computed(()=>[...new Map([...(snapshot.value?.endpoints??[]),...selectedCandidates.value,...candidates.value].map(row=>[row.id,row])).values()])
const draftRows=computed(()=>knownRows.value.filter(row=>selected.value.includes(row.id)))
const editableRows=computed(()=>[...draftRows.value,...pendingRows.value.map(id=>({id,title:'',method:'—',uri:'—',enabled:false}))])
function addRow(){if(!canEdit.value||!readReady.value||saving.value)return;pendingRows.value.push(--pendingSequence.value)}
function editChecked(){const id=checkedRows.value[0];if(id===undefined)return;referenceRow(id)}
function referenceRow(id:number){if(!canEdit.value||!readReady.value||saving.value||isManagedGesture(id))return;if(referencing.value!==id || !pickerOpen.value){openPicker(id<0?'add':'edit',rowQueries.value[id]?.trim()||'');referencing.value=id;replacing.value=id>0?id:undefined}else{query.value=rowQueries.value[id]?.trim()||'';void search(0)}}
const pickerRows=computed(()=>knownRows.value.filter(row=>pickerIds.value.includes(row.id)))
function scopedOperations(row:CarrierItem){
  if(row.httpResource?.status!=='REGISTERED'||!snapshot.value?.scope)return []
  const variants=(row.httpResource.variants??[]).filter(variant=>variant.scope===snapshot.value!.scope||variant.scope==='PLATFORM_OR_TENANT')
  if(variants.length!==1)return []
  const variant=variants[0]!, key=snapshot.value.scope==='PLATFORM'?'platformOperation':'tenantOperation'
  const commands=variant.executionCommands??[]
  return (commands.length?commands.map(command=>command[key]):[variant[key]])
    .filter((operation):operation is NonNullable<typeof operation>=>operation?.status==='REGISTERED'&&!!operation.action&&!!operation.executionPoint)
}
function hasExecutionCommands(row:CarrierItem){return !!row.httpResource?.variants?.some(variant=>(variant.scope===snapshot.value?.scope || variant.scope==='PLATFORM_OR_TENANT') && !!variant.executionCommands?.length)}
function executionChoices(row:CarrierItem){return scopedOperations(row).map(operation=>({value:operation.executionPoint,label:operation.action+' · '+operation.executionPoint}))}
function scopedOperation(row:CarrierItem){
  const operations=scopedOperations(row), point=linkDrafts.value[row.id]?.executionPoint
  return point?operations.find(operation=>operation.executionPoint===point)??null:operations.length===1?operations[0]!:null
}
function actualAction(row:CarrierItem){return scopedOperation(row)?.action || null}
function linkedWorkloads(row: CarrierItem) {
  const link = originalLink(row.id)
  const draft = linkDrafts.value[row.id]
  if (!readReady.value || !row.enabled || link?.validationStatus !== 'VALID' || !draft
    || JSON.stringify(normalizedLink(link)) !== JSON.stringify(normalizedLink(draft))) return
  if (hasExecutionCommands(row) && !link.executionPoint) return
  const operations = scopedOperations(row).filter(operation => !link.executionPoint || operation.executionPoint === link.executionPoint)
  if (operations.length !== 1) return
  const [operation] = operations
  if (!operation || operation.action !== link.actualAction || operation.action !== link.businessAction) return
  return operation.workloadDependencies
}
function actions(row:CarrierItem){return scopedOperations(row).map(operation=>operation.action).join(' / ')||'当前作用域未登记动作'}
function executionPoint(row:CarrierItem){return scopedOperation(row)?.executionPoint || '请选择实际执行动作'}
function changeExecution(row:CarrierItem,point:string){
  if(!canEdit.value||!readReady.value||saving.value||isManagedGesture(row.id)||!linkDrafts.value[row.id])return
  const operation=scopedOperations(row).find(value=>value.executionPoint===point);if(!operation)return
  linkDrafts.value[row.id]={...linkDrafts.value[row.id]!,executionPoint:point,businessAction:operation.action};declared.value=true
}
function changeLink(id:number,patch:{purpose?:DependencyPurpose;authorizationRelation?:DependencyAuthorizationRelation}){if(!canEdit.value||!readReady.value||saving.value||isManagedGesture(id)||!linkDrafts.value[id])return;const row=knownRows.value.find(value=>value.id===id);linkDrafts.value[id]={...linkDrafts.value[id]!,...patch,businessAction:row?actualAction(row):null};declared.value=true}
function validation(id:number){if(id<0)return '待选择接口';const original=originalLink(id),draft=linkDrafts.value[id];if(!draft)return '关联配置缺失';if(!original || JSON.stringify(normalizedLink(original))!==JSON.stringify(normalizedLink(draft)))return draft.purpose==='LEGACY'?'请选择调用用途':!draft.businessAction?'当前作用域执行动作不明确':'待保存校验';return original.validationStatus==='VALID'?'执行映射一致':original.issue || (original.validationStatus==='UNRESOLVED'?'历史关系待分类':'关联不一致')}
function initializeLinks(ids:number[]){for(const id of ids)if(!linkDrafts.value[id]){const row=knownRows.value.find(value=>value.id===id);linkDrafts.value[id]={apiEndpointId:id,purpose:'LEGACY',authorizationRelation:'INDEPENDENT_ACTION',businessAction:row?actualAction(row):null}}}
function choose(keys:(string|number)[]){pickerIds.value=keys.map(Number);selectedCandidates.value=[...new Map([...selectedCandidates.value,...candidates.value].map(row=>[row.id,row])).values()]}
function openPicker(mode:'all'|'add'|'edit'='all',keyword?:string){if(keyword!==undefined)query.value=keyword;referencing.value=undefined;pickerMode.value=mode;replacing.value=mode==='edit'?checkedRows.value[0]:undefined;pickerIds.value=mode==='all'?[...selected.value]:[];pickerOpen.value=true;void search(0)}
function removeRows(){if(!canEdit.value||!readReady.value||saving.value)return;pendingRows.value=pendingRows.value.filter(id=>!checkedRows.value.includes(id));selected.value=selected.value.filter(id=>isManagedGesture(id)||!checkedRows.value.includes(id));checkedRows.value=[];declared.value=true}
function confirmPicker(){if(saving.value||!readReady.value||!canEdit.value)return;if(pickerMode.value==='edit'&&pickerIds.value.length!==1)return;if(referencing.value!==undefined&&!pickerIds.value.length)return;if(referencing.value!==undefined)pendingRows.value=pendingRows.value.filter(id=>id!==referencing.value);selected.value=pickerMode.value==='all'?[...pickerIds.value]:[...new Set([...selected.value.filter(id=>pickerMode.value!=='edit'||id!==replacing.value),...pickerIds.value])];declared.value=true;checkedRows.value=[];pickerOpen.value=false}
watch(selected, ids => {
  initializeLinks(ids)
  selectedCandidates.value = [...new Map([...selectedCandidates.value, ...candidates.value].filter(item => ids.includes(item.id)).map(item => [item.id, item])).values()]
}, { flush: 'sync' })
let generation = 0, searchGeneration = 0
function capture(write = false) { const valid = props.owner === 'MENU' ? menu.capture(write ? 'edit' : 'view') : authorization.capture('UI_ACTION', write ? 'edit' : 'list'); return () => valid() && canRead.value && (!write || canEdit.value) }
async function load() {
  const attempt = ++generation, valid = capture(); pickerOpen.value=false; rowQueries.value={}; pendingRows.value=[]; checkedRows.value=[]; snapshot.value = undefined; selected.value = []; linkDrafts.value={}; candidates.value = []; selectedCandidates.value = []; declared.value = false; query.value = ''; method.value = undefined; candidateError.value = ''; offset.value = 0; hasNext.value = false; error.value = ''; loading.value = true; readReady.value = false
  if (!valid()) { error.value = '无权读取关联；不将不可见数据标为缺失。'; loading.value = false; return }
  try { const value = await getApiDependencies(props.owner, props.ownerId); if (attempt !== generation || !valid()) return; readReady.value = true; snapshot.value = value; linkDrafts.value=Object.fromEntries(value.links.map(row=>[row.apiEndpointId,normalizedLink(row)])); selected.value = value.endpoints.map(item=>item.id); declared.value = value.declared; if(canEdit.value && props.suggestedEndpoint){selectedCandidates.value=[props.suggestedEndpoint];selected.value=[...new Set([...selected.value,props.suggestedEndpoint.id])];declared.value=true}if(canEdit.value && props.removeEndpointId && !isManagedGesture(props.removeEndpointId))selected.value=selected.value.filter(id=>id!==props.removeEndpointId); if(canEdit.value && authorization.allows('API_ENDPOINT','list')) void search(0) }
  catch { if (attempt === generation) error.value = '关联读取失败或关联接口不可访问，请核验权限后重试。' }
  finally { if (attempt === generation) loading.value = false }
}
async function search(next: number) {
  const attempt = ++searchGeneration, original = generation, valid = authorization.capture('API_ENDPOINT','list'); if (!valid() || next > 10000) return
  searching.value = true
  candidateError.value = ''
  try { const values = await listCarriers('API_ENDPOINT',{keyword:query.value.trim() || undefined,method:method.value,limit:50,offset:next}); if (attempt !== searchGeneration || original !== generation || !valid()) return; candidates.value = values; offset.value = next; hasNext.value = values.length === 50 }
  catch { if (attempt === searchGeneration) candidateError.value = '接口候选读取失败，请重新查询；已选接口保持不变。' }
  finally { if (attempt === searchGeneration) searching.value = false }
}
async function save() {
  if(pendingRows.value.length){error.value='请先选择新增行的资源名称，或删除空白行。';return}
  if (!readReady.value || !snapshot.value || saving.value || !canRead.value || !canEdit.value) return
  if(draftLinks.value.length!==selected.value.length){error.value='关联配置不完整，请重新读取后核对。';return}
  for(const link of draftLinks.value){const original=originalLink(link.apiEndpointId);const unchanged=original && JSON.stringify(normalizedLink(original))===JSON.stringify(normalizedLink(link));if(!unchanged && (link.purpose==='LEGACY'||!link.businessAction)){error.value='请为新增或修改的接口明确调用用途及当前作用域已登记的业务动作。';return}}
  const attempt = generation, valid = capture(true); saving.value = true; error.value = '' 
  try { await saveApiDependencies(props.owner,props.ownerId,{expectedRevision:snapshot.value.revision,declared:true,links:draftLinks.value.map(normalizedLink)}); if (attempt !== generation || !valid()) return; message.success('关联已保存'); emit('saved'); await load() }
  catch (failure) { if (attempt === generation) { const status=(failure as {response?:{status?:number}})?.response?.status; if(status===409)readReady.value=false; error.value = status===428 ? '关联草稿已保留，请完成二次验证后再次手动点击保存关联。' : status===409 ? '关联版本已变化，草稿已保留。请核对当前关联，确认放弃草稿后重新加载；不会自动覆盖。' : resourceWriteError(failure,'保存未成功，关联草稿已保留；请核对关联配置后手动重试。') } }
  finally { saving.value = false }
}
watch([()=>props.owner,()=>props.ownerId,authorization.identityScopeKey,canRead], load, {immediate:true, flush:'sync'})
async function validateRead() {
  const attempt = ++generation, valid = capture()
  searchGeneration++; loading.value = false; searching.value = false; readReady.value = false
  candidates.value = []
  if (!canRead.value) return
  if (!snapshot.value) { await load(); return }
  try {
    const latest = await getApiDependencies(props.owner, props.ownerId)
    if (attempt === generation && valid()) { readReady.value = latest.revision === snapshot.value?.revision; error.value = readReady.value ? '' : '关联版本已变化，草稿已保留；请确认后重新加载。' }
  } catch (failure) {
    if (attempt !== generation || !valid()) return
    const status = (failure as { response?: { status?: number }; status?: number })?.response?.status ?? (failure as { status?: number })?.status
    if (status === 401 || status === 403 || status === 404) {
      snapshot.value = undefined; selected.value = []; linkDrafts.value={}; selectedCandidates.value=[]; declared.value = false; query.value = ''
      error.value = '当前关联读取被拒绝，已清除草稿。'
    } else error.value = '当前读取校验失败，草稿保留；重新加载成功后才能提交。'
  }
}
watch(authorization.context, validateRead, { flush: 'sync' })
watch(canEdit, editable=>{if(!editable)pickerOpen.value=false;if(editable&&snapshot.value&&authorization.allows('API_ENDPOINT','list'))void search(0)})
function verificationCompleted(){void validateRead()}
window.addEventListener('tiny:operation-verification-completed',verificationCompleted)
defineExpose({dirty,rowCount:computed(()=>editableRows.value.length),save,reload,canEdit,readReady,saving,checkedRows,addRow,removeRows,editChecked,canList:computed(()=>authorization.allows('API_ENDPOINT','list'))})
onBeforeUnmount(()=>{generation++;searchGeneration++;unregisterDraft();window.removeEventListener('tiny:operation-verification-completed',verificationCompleted)})
</script>
<style scoped>.association-toolbar { display:flex; justify-content:flex-end; margin-bottom:12px; }.dependency-search { margin: 12px 0; }.inline-api-reference { width: 860px; max-width: calc(100vw - 72px); }.reference-footer { display:flex; justify-content:flex-end; margin-top:12px; }</style>
