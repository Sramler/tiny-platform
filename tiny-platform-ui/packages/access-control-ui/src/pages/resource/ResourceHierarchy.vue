<template>
  <section class="resource-hierarchy">
    <a-space class="toolbar"><a-input v-model:value="query" placeholder="查询资源名称、路由或界面操作标识" allow-clear /><a-button :disabled="expandableKeys.length === 0" @click="toggleExpanded">{{ allExpanded ? '全部收起' : '全部展开' }}</a-button></a-space>
    <a-alert v-if="error" type="warning" :message="error" />
    <div class="resource-data-region">
    <a-table :data-source="filtered" :columns="columns" row-key="key" :loading="loading" :pagination="false" :expanded-row-keys="expanded" :indent-size="14" :scroll="{x:810,y:'100%'}" @expandedRowsChange="expanded = $event.map(String)">
      <template #bodyCell="{column,record}">
        <template v-if="column.key === 'title'"><span :title="record.title">{{ record.title }}</span><a-tag v-if="record.issue" color="orange">{{ record.issue }}</a-tag></template>
        <template v-else-if="column.key === 'resourceType'">{{ record.resourceType }}</template>
        <template v-else-if="column.key === 'enabled'">{{ record.enabled ? '启用' : '停用' }}</template>
      </template>
    </a-table>
    </div>
  </section>
</template>
<script setup lang="ts">
import {computed, ref, watch, onBeforeUnmount} from 'vue'
import {menuTreeAll, type MenuItem} from '../../api/menu'
import {listCarriers, type CarrierItem} from '../../api/carrier'
import {useMenuAuthorization} from '../../composables/useMenuAuthorization'
import {useCarrierAuthorization} from '../../composables/useCarrierAuthorization'
import {resourceHierarchy, filterResourceHierarchy, type ResourceNode} from './resourceHierarchy'
const menuAuthorization = useMenuAuthorization(), carrierAuthorization = useCarrierAuthorization()
const menus = ref<MenuItem[]>([]), actions = ref<CarrierItem[]>([]), query = ref(''), expanded = ref<string[]>([]), loading = ref(false), error = ref('')
const tree = computed(()=>resourceHierarchy(menus.value, actions.value)), filtered = computed(()=>filterResourceHierarchy(tree.value, query.value))
const columns = [{title:'资源名称',key:'title',dataIndex:'title',width:300,ellipsis:true},{title:'资源类型',key:'resourceType',dataIndex:'resourceType',width:100},{title:'导航／所属页面路由',dataIndex:'path',width:180,ellipsis:true},{title:'界面操作标识',dataIndex:'actionKey',width:150,ellipsis:true},{title:'状态',key:'enabled',width:80}]
let generation = 0
const expandableKeys = computed(() => {
  const keys: string[] = []
  const walk = (nodes: ResourceNode[]) => nodes.forEach(node => {
    if (node.children?.length) { keys.push(node.key); walk(node.children) }
  })
  walk(filtered.value)
  return keys
})
const allExpanded = computed(() => expandableKeys.value.length > 0 && expandableKeys.value.every(key => expanded.value.includes(key)))
function expandAll() { expanded.value = [...expandableKeys.value] }
function toggleExpanded() { if (allExpanded.value) expanded.value = []; else expandAll() }
async function load(){const attempt=++generation, menuValid=menuAuthorization.capture('list'), actionValid=carrierAuthorization.capture('UI_ACTION','list');loading.value=false;error.value='';if(!menuValid()){menus.value=[];actions.value=[];error.value='当前无目录与页面读取权限。';return}loading.value=true
  try{const menuRows=await menuTreeAll();if(attempt!==generation||!menuValid())return;menus.value=menuRows
    if(!actionValid()){actions.value=[];error.value='当前无页签与按钮读取权限，资源树仅显示可读取的目录与页面。';return}
    const rows:CarrierItem[]=[];for(let offset=0;offset<=10000;offset+=100){const batch=await listCarriers('UI_ACTION',{limit:100,offset});if(attempt!==generation||!actionValid())return;rows.push(...batch);if(batch.length<100)break;if(offset===10000)throw Error('资源超出读取上限')};actions.value=rows;expandAll()
  }catch(failure){if(attempt===generation){menus.value=[];actions.value=[];error.value='资源读取失败，请使用顶部标签的刷新按钮重试；未将部分结果视为完整资源。'}}finally{if(attempt===generation)loading.value=false}}
function clearRows(){generation++;menus.value=[];actions.value=[];loading.value=false}
watch([menuAuthorization.identityScopeKey,carrierAuthorization.identityScopeKey],clearRows,{flush:'sync'})
watch([()=>menuAuthorization.allows('list'),()=>carrierAuthorization.allows('UI_ACTION','list')],([menuRead,actionRead])=>{
  if(!menuRead){clearRows();return}
  if(!actionRead)actions.value=[]
},{flush:'sync'})
async function refreshAuthorization(){await load()}
watch([menuAuthorization.context,carrierAuthorization.context],()=>{clearRows();void refreshAuthorization()},{immediate:true,flush:'sync'})
onBeforeUnmount(()=>generation++)
</script>
<style scoped>.resource-hierarchy{padding:16px 24px;height:100%;min-height:0;display:flex;flex-direction:column;overflow:hidden;box-sizing:border-box}.toolbar{margin-bottom:16px}.toolbar :deep(.ant-input-affix-wrapper){min-width:290px}.resource-hierarchy :deep(.ant-table-thead th){white-space:nowrap}.resource-hierarchy :deep(.ant-table-thead > tr > th),.resource-hierarchy :deep(.ant-table-tbody > tr > td){padding:16px 8px}</style>
