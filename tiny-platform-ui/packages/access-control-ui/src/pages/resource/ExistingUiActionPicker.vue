<template>
  <a-alert type="info" message="选择需要迁移到当前页面的既有页签或按钮。迁移会改变原页面归属；跨模块参照应另行配置。" />
  <a-space style="margin:16px 0">
    <a-input v-model:value="keyword" placeholder="按名称、资源标识或操作标识查询" @press-enter="load(0)" />
    <a-button :disabled="loading || !canRead" @click="load(0)">查询资源</a-button>
  </a-space>
  <a-alert v-if="error" type="error" :message="error" />
  <a-table size="small" :columns="columns" :data-source="items" row-key="id" :pagination="false" :loading="loading" :row-selection="{type:'radio',selectedRowKeys:chosen,onChange:(ids:(string|number)[])=>chosen=ids.map(Number),getCheckboxProps:(row:Record<string,any>)=>({disabled:row.parentMenuId===pageId || !canRead})}">
    <template #bodyCell="{column,record}">
      <template v-if="column.key==='type'">{{ record.presentationKind==='TAB'?'页内页签':'按钮' }}</template>
      <template v-if="column.key==='select'"><a-button :disabled="record.parentMenuId===pageId || !canRead" @click="select(record.id)">{{ record.parentMenuId===pageId?'已属于当前页面':'选择迁移资源' }}</a-button></template>
    </template>
  </a-table>
  <a-space><a-button :disabled="offset===0 || loading" @click="load(offset-50)">上一页</a-button><a-button :disabled="!hasNext || loading" @click="load(offset+50)">下一页</a-button></a-space>
  <div style="display:flex;justify-content:flex-end;margin-top:12px"><a-button type="primary" :disabled="chosen.length!==1 || !canRead" @click="select(chosen[0] ?? 0)">选择迁移资源</a-button></div>
</template>
<script setup lang="ts">
import {computed,onBeforeUnmount,ref,watch} from 'vue'
import {listCarriers,type CarrierItem} from '../../api/carrier'
import {useCarrierAuthorization} from '../../composables/useCarrierAuthorization'
const props=defineProps<{pageId:number;initialKeyword?:string}>(),emit=defineEmits<{select:[CarrierItem]}>()
const auth=useCarrierAuthorization(),canRead=computed(()=>auth.allows('UI_ACTION','list'))
const chosen=ref<number[]>([])
const keyword=ref(props.initialKeyword??''),items=ref<CarrierItem[]>([]),loading=ref(false),error=ref(''),offset=ref(0),hasNext=ref(false)
const columns=[{title:'资源名称',dataIndex:'title'},{title:'资源标识',dataIndex:'name'},{title:'类型',key:'type'},{title:'当前页面路由',dataIndex:'pagePath'}]
let generation=0
function select(id:number){const item=items.value.find(row=>row.id===id);if(canRead.value&&item&&item.parentMenuId!==props.pageId)emit('select',item)}
async function load(next=0){
  const attempt=++generation,valid=auth.capture('UI_ACTION','list');error.value='';loading.value=false
  if(!valid()){items.value=[];return}loading.value=true
  try{const rows=await listCarriers('UI_ACTION',{keyword:keyword.value.trim()||undefined,limit:50,offset:next});if(attempt===generation&&valid()){items.value=rows;offset.value=next;hasNext.value=rows.length===50}}
  catch{if(attempt===generation)error.value='候选资源读取失败，请重试；不会将失败视为空集合。'}finally{if(attempt===generation)loading.value=false}
}
watch([()=>props.pageId,auth.context],()=>{items.value=[];void load(0)},{immediate:true,flush:'sync'})
onBeforeUnmount(()=>generation++)
</script>
