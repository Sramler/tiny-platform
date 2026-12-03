<template>
  <a-alert v-if="error" type="error" :message="error" />
  <a-spin :spinning="loading">
    <a-table :columns="columns" :data-source="rows" :pagination="false" :row-selection="canEdit ? { selectedRowKeys: checked, onChange: selectRows } : undefined" :row-key="rowKey" size="small">
      <template #bodyCell="{column,record}">
        <template v-if="column.key==='target'">{{ targetLabel(record.targetMenuId) }}</template>
        <template v-else-if="column.key==='usage'">参照选择</template>
        <template v-else-if="column.key==='api'">{{ endpointLabel(record.apiEndpointId) }}</template>
      </template>
    </a-table>
    <a-space v-if="canEdit" class="usage-controls">
      <a-button :disabled="saving || !readReady || !snapshot?.candidates.length" @click="pickerOpen=true">添加使用登记</a-button>
      <a-button v-if="rows.length" :disabled="saving || !readReady || !checked.length" @click="removeChecked">移除登记</a-button>
    </a-space>
    <template v-if="snapshot?.incoming.length">
      <h4>被其他页面使用</h4>
      <a-table :columns="incomingColumns" :data-source="snapshot.incoming" :pagination="false" :row-key="row=>row.sourceMenuId+':'+rowKey(row)" size="small">
        <template #bodyCell="{column,record}">
          <template v-if="column.key==='source'">{{ targetLabel(record.sourceMenuId) }}</template>
          <template v-else-if="column.key==='usage'">参照选择</template>
          <template v-else-if="column.key==='api'">{{ endpointLabel(record.apiEndpointId) }}</template>
        </template>
      </a-table>
    </template>
    <a-modal :open="pickerOpen" title="选择参照使用的页面与接口" :footer="null" width="900px" @cancel="pickerOpen=false">
      <a-form layout="vertical">
        <a-form-item label="目标页面">
          <a-select v-model:value="targetId" show-search option-filter-prop="label" :options="pageOptions" placeholder="选择已登记的目标页面" />
        </a-form-item>
      </a-form>
      <a-space class="usage-search"><a-input v-model:value="query" placeholder="查询接口名称或路径" @press-enter="search(0)" /><a-button :disabled="searching" @click="search(0)">查询接口</a-button></a-space>
      <a-alert v-if="candidateError" type="warning" :message="candidateError" />
      <a-table :columns="apiColumns" :data-source="candidates" :loading="searching" :pagination="false" row-key="id" :row-selection="{type:'radio',selectedRowKeys:chosenApi,onChange:selectApi}" size="small" />
      <a-space class="usage-search"><a-button :disabled="offset===0 || searching" @click="search(offset-50)">上一页</a-button><a-button :disabled="!hasNext || searching" @click="search(offset+50)">下一页</a-button></a-space>
      <div class="usage-footer"><a-button type="primary" :disabled="!targetId || chosenApi.length!==1 || !readReady || !canEdit" @click="stage">加入草稿</a-button></div>
    </a-modal>
  </a-spin>
</template>
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { Modal, message } from 'ant-design-vue'
import { ownsPageContent } from '../menu/menuFunctionEntry'
import { getMenuUsageReferences, saveMenuUsageReferences, type MenuUsageReference, type MenuUsageReferencesView } from '../../api/menuUsageReferences'
import type { CarrierItem } from '../../api/carrier'
import type { MenuItem } from '../../api/menu'
import { useMenuAuthorization } from '../../composables/useMenuAuthorization'
import { useResourcePresentation } from '../../composables/resourcePresentation'
import { registerResourceDraftGuard } from '../../composables/operationVerificationDrafts'
import { resourceWriteError } from './resourceWriteError'
const props=defineProps<{pageId:number}>()
const menu=useMenuAuthorization(),presentation=useResourcePresentation()
const canRead=computed(()=>menu.allows('view') && presentation.visible('menu-api-dependencies-read'))
const canEdit=computed(()=>menu.allows('edit') && presentation.visible('menu-api-dependencies-change'))
const snapshot=ref<MenuUsageReferencesView>(),rows=ref<MenuUsageReference[]>([]),checked=ref<string[]>([])
const loading=ref(false),saving=ref(false),readReady=ref(false),error=ref('')
const pickerOpen=ref(false),targetId=ref<string>(),chosenApi=ref<number[]>([]),query=ref(''),candidates=ref<CarrierItem[]>([]),candidateError=ref('')
const pages=ref<MenuItem[]>([]),selectedEndpoints=ref<CarrierItem[]>([]),searching=ref(false),offset=ref(0),hasNext=ref(false)
const columns=[{title:'目标页面',key:'target'},{title:'使用方式',key:'usage'},{title:'参照接口',key:'api'}]
const incomingColumns=[{title:'来源页面',key:'source'},{title:'使用方式',key:'usage'},{title:'参照接口',key:'api'}]
const apiColumns=[{title:'接口名称',dataIndex:'title'},{title:'方法',dataIndex:'method',width:90},{title:'接口路径',dataIndex:'uri'}]
const rowKey=(row:MenuUsageReference)=>`${row.targetMenuId}:${row.apiEndpointId}:${row.usage}`
const fingerprint=(value:MenuUsageReference[])=>JSON.stringify(value.map(rowKey).sort())
const dirty=computed(()=>!!snapshot.value && fingerprint(rows.value)!==fingerprint(snapshot.value.references))
const unregister=registerResourceDraftGuard(()=>dirty.value)
const pageOptions=computed(()=>pages.value.filter(p=>p.id!==props.pageId&&ownsPageContent(p)&&p.enabled!==false&&snapshot.value?.candidates.some(reference=>reference.targetMenuId===String(p.id))).map(p=>({value:String(p.id),label:`${p.title} · ${p.url || ''}`})))
function targetLabel(id:string){const page=pages.value.find(p=>String(p.id)===id);return page ? `${page.title} · ${page.url || ''}` : `页面 #${id}`}
function endpointLabel(id:string){const endpoint=selectedEndpoints.value.find(e=>String(e.id)===id);return endpoint ? `${endpoint.method} ${endpoint.uri}` : `接口 #${id}`}
function selectRows(keys:(string|number)[]){checked.value=keys.map(String)}
function selectApi(keys:(string|number)[]){chosenApi.value=keys.map(Number)}
function removeChecked(){if(!canEdit.value||!readReady.value||saving.value)return;rows.value=rows.value.filter(row=>!checked.value.includes(rowKey(row)));checked.value=[]}
let generation=0
async function load(preserve=false){
  const current=++generation,valid=menu.capture('view')
  loading.value=true;readReady.value=false;error.value=''
  if(!canRead.value){loading.value=false;error.value='无权读取跨模块使用登记。';return}
  try{
    const value=await getMenuUsageReferences(props.pageId)
    if(current!==generation||!valid())return
    if(preserve&&snapshot.value&&snapshot.value.revision!==value.revision){error.value='使用登记已发生变更，请核对原草稿后重新加载。';return}
    snapshot.value=value;pages.value=[...new Map([...value.targets,...value.sources].map(page=>[page.id,page])).values()];selectedEndpoints.value=value.endpoints
    if(!preserve){rows.value=value.references.map(row=>({...row}));checked.value=[]}
    readReady.value=true
  }catch(failure){if(current===generation)error.value=resourceWriteError(failure,'使用登记读取失败，已有草稿保留。')}
  finally{if(current===generation)loading.value=false}
}
async function search(next:number){
  if(!canEdit.value||!readReady.value||!snapshot.value||next>10000)return
  const term=query.value.trim().toLowerCase()
  const ids=new Set(snapshot.value.candidates.filter(reference=>!targetId.value||reference.targetMenuId===targetId.value).map(reference=>reference.apiEndpointId))
  const filtered=snapshot.value.endpoints.filter(api=>ids.has(String(api.id))&&(!term||[api.title,api.name,api.uri].some(value=>value?.toLowerCase().includes(term))))
  candidates.value=filtered.slice(next,next+50);offset.value=next;hasNext.value=next+50<filtered.length;candidateError.value=''
}
function stage(){
  if(!canEdit.value||!readReady.value||!targetId.value||chosenApi.value.length!==1||!pageOptions.value.some(page=>page.value===targetId.value))return
  const api=candidates.value.find(row=>row.id===chosenApi.value[0])
  if(!api||api.method!=='GET'||!api.enabled||!snapshot.value?.candidates.some(reference=>reference.targetMenuId===targetId.value&&reference.apiEndpointId===String(api.id)))return
  const reference:MenuUsageReference={targetMenuId:targetId.value,apiEndpointId:String(api.id),usage:'REFERENCE_PICKER'}
  if(rows.value.some(row=>rowKey(row)===rowKey(reference))){candidateError.value='该参照使用已在草稿中。';return}
  rows.value=[...rows.value,reference];selectedEndpoints.value=[...selectedEndpoints.value.filter(row=>row.id!==api.id),api];pickerOpen.value=false;targetId.value=undefined;chosenApi.value=[]
}
async function save(){
  if(!canEdit.value||!readReady.value||!snapshot.value||saving.value)return
  const current=generation,valid=menu.capture('edit')
  const submitted=rows.value.map(row=>({...row}))
  saving.value=true
  try{
    await saveMenuUsageReferences(props.pageId,snapshot.value.revision,submitted)
    if(current!==generation||!valid())return
    snapshot.value={...snapshot.value,references:submitted}
    await load();if(readReady.value)message.success('跨模块使用登记已保存')
  }catch(failure){if(current===generation)error.value=resourceWriteError(failure,'使用登记保存失败，草稿保留，请核对后手动重试。')}
  finally{saving.value=false}
}
function reload(){
  if(saving.value)return
  if(!dirty.value){void load();return}
  const current=generation
  Modal.confirm({title:'重新加载并放弃未保存的使用登记？',onOk:()=>{if(current===generation&&!saving.value)return load()}})
}
watch(pickerOpen,open=>{if(open&&canEdit.value)void search(0)})
watch(targetId,()=>{chosenApi.value=[];if(pickerOpen.value)void search(0)})
watch([()=>props.pageId,menu.identityScopeKey],()=>{snapshot.value=undefined;rows.value=[];checked.value=[];pickerOpen.value=false;void load()},{immediate:true,flush:'sync'})
watch(menu.context,()=>{readReady.value=false;pickerOpen.value=false;void load(true)},{flush:'sync'})
onBeforeUnmount(()=>{generation++;unregister()})
defineExpose({canEdit,saving,readReady,reload,save})
</script>
<style scoped>
.usage-controls,.usage-search { margin:16px 0; }
.usage-footer { display:flex;justify-content:flex-end;margin-top:16px; }
</style>
