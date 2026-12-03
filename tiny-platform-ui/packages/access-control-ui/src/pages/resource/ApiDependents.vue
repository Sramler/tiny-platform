<template>
  <section class="api-dependents">
    <a-descriptions title="接口详情" :column="2" size="small" bordered>
      <a-descriptions-item label="资源名称">{{endpoint.title}}</a-descriptions-item><a-descriptions-item label="资源标识">{{endpoint.name}}</a-descriptions-item><a-descriptions-item label="状态">{{endpoint.enabled?'启用':'停用'}}</a-descriptions-item><a-descriptions-item label="请求方法">{{ endpoint.method }}</a-descriptions-item>
      <a-descriptions-item label="接口路径"><span :title="endpoint.uri">{{ endpoint.uri }}</span></a-descriptions-item>
    </a-descriptions>

    <a-alert v-if="error" type="error" :message="error" />
    <a-alert v-if="snapshot?.restricted" type="warning" message="仅展示当前可读取的关联资源，部分关联读取受限。" />
    <a-tabs :active-key="section" @update:active-key="changeSection">
      <template #rightExtra><a-space v-if="section!=='business'"><a-button v-if="canMaintain" @click="picking=true;loadCandidates()">增行</a-button><a-button v-if="canMaintain && snapshot?.owners.length" :disabled="selectedKeys.length!==1" @click="maintain(true)">删行</a-button><a-button v-if="canMaintain && selectedKeys.length===1" @click="maintain(false)">修改</a-button></a-space></template>
      <a-tab-pane key="MENU" tab="关联页面"/><a-tab-pane key="UI_ACTION" tab="关联页签与按钮"/><a-tab-pane key="business" tab="业务权限"/>
    </a-tabs>
    <ResourceBusinessPermissions v-if="section==='business'" ref="businessEditor" kind="API_ENDPOINT" :resource-id="endpoint.id" :endpoint="endpoint" :hide-footer="hideFooter" />
    <a-table v-else size="small" :loading="loading" :data-source="(snapshot?.owners ?? []).filter(row=>row.kind===section)" :row-selection="{selectedRowKeys:selectedKeys,getCheckboxProps:(row:ApiDependentOwner)=>({disabled:row.dependencyUsage==='OPTIONAL_GESTURE'}),onChange:(keys:(string|number)[])=>selectedKeys=keys.map(String)}" :columns="columns" :row-key="rowKey" :pagination="false" :scroll="{ x: 820 }" table-layout="fixed">
      <template #emptyText>{{ error ? '关联读取未完成' : snapshot?.restricted ? '当前无可读取的关联资源' : '当前权限下未读取到关联' }}</template>
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'usage'">{{ record.dependencyUsage === 'OPTIONAL_GESTURE' ? '可选手势（受管）' : '必需' }}</template>
        <template v-else-if="column.key === 'type'">{{ resourceType(record) }}</template>
        <template v-else-if="column.key === 'page'"><span :title="pageLabel(record)">{{ pageLabel(record) }}</span></template>
        <template v-else-if="column.key === 'tab'"><span :title="tabLabel(record)">{{ tabLabel(record) }}</span></template>
        <template v-else-if="column.key === 'enabled'">{{ record.enabled ? '启用' : '停用' }}</template>
      </template>
    </a-table>
    <div v-if="!hideFooter && section!=='business'" style="display:flex;justify-content:flex-end"><a-button :loading="loading" @click="load">重新加载</a-button></div>
    <a-drawer :open="picking" title="选择已有资源" width="900" @close="picking=false">
      <a-input-search v-model:value="keyword" placeholder="按资源名称查询" @search="loadCandidates" />
      <a-alert v-if="candidateError" type="warning" :message="candidateError" />
      <a-table size="small" :data-source="candidates" :columns="[{title:'资源名称',dataIndex:'title'},{title:'资源标识',dataIndex:'name'},{title:'操作',key:'choose'}]" :pagination="{pageSize:20}" row-key="id"><template #bodyCell="{column,record}"><a-button v-if="column.key==='choose'" @click="chooseOwner(record)">选择</a-button></template></a-table>
    </a-drawer>
    <a-drawer :open="!!editing" title="资源详情与接口关联" width="960" @close="closeEditor" destroy-on-close>
      <a-descriptions v-if="editing" :column="2" bordered size="small"><a-descriptions-item label="资源名称">{{editing.title}}</a-descriptions-item><a-descriptions-item label="资源标识">{{editing.name}}</a-descriptions-item></a-descriptions>
      <OwnerDependencyEditor v-if="editing" ref="ownerEditor" :key="rowKey(editing)" :owner="editing" :endpoint="endpoint" :adding="adding" :removing="removing" @saved="load" />
      <template #footer><DependencyFooter :editor="ownerEditor?.footerEditor" /></template>
    </a-drawer>
  </section>
</template>
<script setup lang="ts">
import { computed,onBeforeUnmount, ref, watch } from 'vue'
import OwnerDependencyEditor from './OwnerDependencyEditor.vue'
import ResourceBusinessPermissions from './ResourceBusinessPermissions.vue'
const businessEditor=ref<InstanceType<typeof ResourceBusinessPermissions>>()
import DependencyFooter from './DependencyFooter.vue'
import {confirmVerificationDraftLeave} from '../../composables/operationVerificationDrafts'
import {listCarriers} from '../../api/carrier'
import { ownsPageContent } from '../menu/menuFunctionEntry'
import {menuTreeAll,type MenuItem} from '../../api/menu'
import {useMenuAuthorization} from '../../composables/useMenuAuthorization'
import { getApiDependents, type ApiDependentsView, type ApiDependentOwner } from '../../api/apiDependencies'
import type { CarrierItem } from '../../api/carrier'
import { useCarrierAuthorization } from '../../composables/useCarrierAuthorization'
const props = defineProps<{ endpoint: CarrierItem;hideFooter?:boolean }>()
const authorization = useCarrierAuthorization()
const snapshot = ref<ApiDependentsView>(), loading = ref(false), error = ref('')
const menuAuth=useMenuAuthorization()
const canMaintain=computed(()=>section.value==='MENU'?menuAuth.allows('edit'):section.value==='UI_ACTION'&&authorization.allows('UI_ACTION','edit'))
const section=ref<'MENU'|'UI_ACTION'|'business'>('MENU'),selectedKeys=ref<string[]>([]),editing=ref<ApiDependentOwner>(),adding=ref(false),removing=ref(false),picking=ref(false),keyword=ref(''),candidateError=ref(''),candidates=ref<ApiDependentOwner[]>([]),ownerEditor=ref<InstanceType<typeof OwnerDependencyEditor>>()
function closeEditor(){if(confirmVerificationDraftLeave())editing.value=undefined}
function maintain(remove:boolean){if(!canMaintain.value)return;const row=snapshot.value?.owners.find(row=>rowKey(row)===selectedKeys.value[0]);if(!row || row.dependencyUsage==='OPTIONAL_GESTURE')return;adding.value=false;removing.value=remove;editing.value=row}
function chooseOwner(row:Record<string,any>){if(!canMaintain.value)return;adding.value=true;removing.value=false;editing.value=row as ApiDependentOwner;picking.value=false}
async function loadCandidates(){if(section.value==='business')return;const attempt=generation,kind=section.value,valid=kind==='MENU'?menuAuth.capture('list'):authorization.capture('UI_ACTION','list');candidateError.value='';candidates.value=[];if(!valid())return;try{let rows:ApiDependentOwner[]=[];if(kind==='MENU'){const visit=(items:MenuItem[])=>{for(const item of items){if(ownsPageContent(item)&&item.id)rows.push({kind:'MENU',id:item.id,name:item.name,title:item.title,enabled:!!item.enabled,presentationKind:'PAGE',parentMenuId:null,parentUiActionId:null,pageTitle:null,tabTitle:null});if(item.children)visit(item.children)}};visit(await menuTreeAll());rows=rows.filter(row=>!keyword.value||`${row.title} ${row.name}`.includes(keyword.value))}else{for(let offset=0;offset<=10000;offset+=50){const batch=await listCarriers('UI_ACTION',{keyword:keyword.value||undefined,limit:50,offset});rows.push(...batch.map(row=>({...row,kind:'UI_ACTION' as const,presentationKind:row.presentationKind!,parentMenuId:row.parentMenuId??null,parentUiActionId:row.parentUiActionId??null,pageTitle:null,tabTitle:null})));if(batch.length<50)break;if(offset===10000)throw new Error('Too many resources')}}if(attempt===generation&&valid()&&kind===section.value)candidates.value=rows}catch{candidateError.value='候选读取失败，请重新查询'}}
function changeSection(next:string|number){if(confirmVerificationDraftLeave() && ['MENU','UI_ACTION','business'].includes(String(next)))section.value=String(next) as typeof section.value}
watch(section,()=>{selectedKeys.value=[];picking.value=false})
const columns = [
  { title: '调用用途', key: 'usage', width: 140 },
  { title: '资源名称', dataIndex: 'title', width: 240, ellipsis: true },
  { title: '资源类型', key: 'type', width: 90 },
  { title: '所属页面', key: 'page', width: 200, ellipsis: true },
  { title: '所属页签', key: 'tab', width: 200, ellipsis: true },
  { title: '状态', key: 'enabled', width: 80 },
]
const rowKey = (row: ApiDependentOwner) => `${row.kind}:${row.id}`
const resourceType = (row: Record<string, unknown>) => row.kind === 'MENU' ? '页面' : row.presentationKind === 'TAB' ? '页签' : '按钮'
const pageLabel = (row: Record<string, unknown>) => row.kind === 'MENU' ? '—' : !row.parentMenuId ? '未绑定页面' : typeof row.pageTitle === 'string' && row.pageTitle ? row.pageTitle : '未读取或不可见'
const tabLabel = (row: Record<string, unknown>) => !row.parentUiActionId ? '—' : typeof row.tabTitle === 'string' && row.tabTitle ? row.tabTitle : '未读取或不可见'
let generation = 0
async function load() {
  const attempt = ++generation, id = Number(props.endpoint.id), valid = authorization.capture('API_ENDPOINT', 'list')
  selectedKeys.value=[];snapshot.value = undefined; error.value = ''; loading.value = false
  if (!valid()) { error.value = '当前无权读取接口关联资源。'; return }
  loading.value = true
  try {
    const value = await getApiDependents(id)
    if (attempt === generation && valid()) snapshot.value = value
  } catch (failure) {
    if (attempt !== generation || !valid()) return
    const status = (failure as { response?: { status?: number } })?.response?.status
    error.value = status === 403 ? '无法读取关联资源，请检查接口、页面及页签按钮的读取权限。' : '关联资源读取失败，请重试。'
  } finally { if (attempt === generation) loading.value = false }
}
watch([() => props.endpoint.id, authorization.context],()=>{editing.value=undefined;picking.value=false;candidates.value=[];void load()}, { immediate: true })
defineExpose({load,loading, businessActive:computed(()=>section.value==='business'), footerEditor:computed(()=>businessEditor.value?.footerEditor)})
onBeforeUnmount(() => { ++generation })
</script>
<style scoped>
.api-dependents { display:flex; flex-direction:column; gap:16px; }
.api-dependents :deep(.ant-table-cell) { white-space:nowrap; }
.api-dependents :deep(.ant-table-cell-ellipsis > span) { display:block; overflow:hidden; text-overflow:ellipsis; }
</style>
