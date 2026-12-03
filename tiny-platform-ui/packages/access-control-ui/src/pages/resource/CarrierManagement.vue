<template>
  <section class="carrier-management">
    <div class="form-container">
      <a-form layout="inline" :model="{ identifier, enabled }">
        <a-form-item :label="canSearchBusinessPermission ? '资源或业务权限标识' : '资源标识'">
          <a-input class="resource-filter" v-model:value="identifier" :placeholder="canSearchBusinessPermission ? '输入完整资源标识或业务权限标识' : '请输入资源标识（精确匹配）'" allow-clear @press-enter="search" />
        </a-form-item>
        <a-form-item label="资源状态">
          <a-select v-model:value="enabled" placeholder="全部状态" allow-clear class="status-filter"
            :options="[{ label: '启用', value: 'true' }, { label: '停用', value: 'false' }]" />
        </a-form-item>
        <a-form-item>
          <a-button type="primary" :disabled="!authorization.allows(kind, 'list')" @click="search" aria-label="查询" title="查询"><SearchOutlined /></a-button>
          <a-button class="ml-2" :disabled="!authorization.allows(kind, 'list')" @click="resetSearch" aria-label="重置" title="重置"><ReloadOutlined /></a-button>
        </a-form-item>
      </a-form>
    </div>
    <div class="toolbar-container">
      <div class="table-title">{{ kind === 'UI_ACTION' ? '页签与按钮列表' : '后端 API 接口列表' }}</div>
      <a-space>
        <a-tooltip :title="!authorization.allows(kind, 'create') ? '当前未获新增权限或展示授权，请联系授权负责人' : !listReadReady ? '请等待列表读取完成后新增' : '新增'">
          <span><a-button aria-label="新增" title="新增" type="link" :disabled="!authorization.allows(kind, 'create') || !listReadReady" @click="create"><template #icon><PlusOutlined /></template></a-button></span>
        </a-tooltip>
      </a-space>
    </div>
    <a-alert v-if="error" type="error" :message="error" />
    <div class="resource-data-region">
    <a-table bordered class="resource-table" :scroll="{ x: kind === 'API_ENDPOINT' ? 1200 : 1704, y: '100%' }" table-layout="fixed" :data-source="items" :columns="columns" :loading="loading" :pagination="false" :row-key="rowKey">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'businessPermissions'"><BusinessPermissionSummary :kind="kind" :resource-id="Number(record.id)" /></template>
        <template v-if="column.dataIndex === 'title'">{{ record.title || record.name || '—' }}</template>
        <template v-else-if="column.key === 'functionReference'">
          <template v-if="record.functionReference === true">
            <a-button type="link" size="small" class="reference-link"
              :aria-label="`引用入口，查看${record.title || record.name}的功能引用`" @click="details(record, true)">引用入口</a-button>
            <span class="reference-target" :title="uiActionTargetLabel(record.referenceTarget)">{{ uiActionTargetLabel(record.referenceTarget) }}</span>
          </template>
          <span v-else>{{ uiActionEntryLabel(record.functionReference) }}</span>
        </template>
        <template v-else-if="column.key === 'location'"><span :title="kind === 'UI_ACTION' ? record.pagePath : `${record.method || '—'} ${record.uri || '—'}`">{{ kind === 'UI_ACTION' ? (record.pagePath || '—') : `${record.method || '—'} ${record.uri || '—'}` }}</span><a-tag v-if="kind === 'UI_ACTION' && !record.parentMenuId" color="orange">关联缺失：未绑定页面</a-tag></template>
        <template v-else-if="column.key === 'resourceType'">{{ record.presentationKind === 'TAB' ? '页内页签' : '按钮' }}</template>
        <template v-else-if="column.key === 'parentPage'"><span :title="parentPageLabel(record)">{{ parentPageLabel(record) }}</span></template>
        <template v-else-if="column.key === 'parentAction'"><span :title="parentActionLabel(record)">{{ parentActionLabel(record) }}</span></template>
        <template v-else-if="column.key === 'enabled'">{{ record.enabled ? '启用' : '停用' }}</template>
        <template v-else-if="column.key === 'actions'">
          <a-space v-if="kind === 'API_ENDPOINT'" :size="4" class="resource-row-actions">
            <a-tooltip title="查看" :trigger="['hover', 'focus']">
              <a-button v-if="authorization.allows(kind, 'list')" type="link" size="small" aria-label="查看" @click="details(record)"><EyeOutlined /></a-button>
            </a-tooltip>
            <a-tooltip title="编辑" :trigger="['hover', 'focus']"><a-button v-if="canEditApi" type="link" size="small" aria-label="编辑" title="编辑" @click="edit(record)"><EditOutlined /></a-button></a-tooltip>
            <a-tooltip title="删除" :trigger="['hover', 'focus']"><a-button v-if="canDeleteApi" type="link" size="small" danger :disabled="deleting || !listReadReady" aria-label="删除" title="删除" @click="remove([record.id])"><DeleteOutlined /></a-button></a-tooltip>
            <MoreAction v-if="hasApiMoreActions">
              <template #overlay>
                <a-menu>
                  <a-menu-item v-if="canConfigureVerification" key="verification" @click="configureVerification(record)">二次验证配置</a-menu-item>
                  <a-menu-item v-if="canReadDependents" key="dependents" @click="dependents(record)">关联资源</a-menu-item>
                  <a-menu-item v-if="canReadApiRequirements" key="requirements" @click="requirements(record)">访问权限详情</a-menu-item>
                </a-menu>
              </template>
            </MoreAction>
          </a-space>
          <a-space v-else :size="4" class="resource-row-actions">
            <a-tooltip title="查看" :trigger="['hover','focus']"><a-button v-if="authorization.allows(kind,'list')" type="link" size="small" aria-label="查看" @click="details(record)"><EyeOutlined /></a-button></a-tooltip>
            <a-tooltip title="编辑" :trigger="['hover', 'focus']"><a-button v-if="authorization.allows(kind, 'edit')" type="link" size="small" @click="edit(record)" aria-label="编辑" title="编辑"><EditOutlined /></a-button></a-tooltip>
            <a-tooltip title="删除" :trigger="['hover', 'focus']"><a-button v-if="canDelete" type="link" size="small" danger :disabled="deleting || !listReadReady" aria-label="删除" title="删除" @click="remove([record.id])"><DeleteOutlined /></a-button></a-tooltip>
            <MoreAction v-if="(presentation.visible('ui-action-api-dependencies-read') && authorization.allows(kind,'list')) || authorization.allows(kind,'requirements:view')"><template #overlay><a-menu><a-menu-item key="dependencies" v-if="kind === 'UI_ACTION' && presentation.visible('ui-action-api-dependencies-read') && authorization.allows(kind, 'list')" @click="dependencyTarget = Number(record.id)">资源关联</a-menu-item><a-menu-item v-if="authorization.allows(kind,'requirements:view')" key="requirements" @click="requirements(record)">访问权限详情</a-menu-item></a-menu></template></MoreAction>
          </a-space>
        </template>
      </template>
    </a-table>
    </div>
    <div class="pagination-container">
      <a-pagination :current="offset / limit + 1" :page-size="limit" :total="total"
        show-size-changer :page-size-options="['10', '20', '30', '40', '50']"
        :show-total="(count: number) => `共 ${count} 条`" :locale="{ items_per_page: '条/页' }"
        :disabled="loading || !listReadReady" @change="changePage" />
    </div>
    <a-drawer :open="editing" @close="closeResourceForm" :title="readonlyMode ? '查看资源' : current ? '编辑资源' : '新增资源'" width="600px" :get-container="false" :style="{ position: 'absolute' }">
      <template #extra><a-tooltip v-if="readonlyMode && canEditCurrent" title="编辑" :trigger="['hover','focus']"><a-button type="link" aria-label="切换到编辑" :loading="switchingEdit" @click="switchToEdit"><EditOutlined /></a-button></a-tooltip></template>
      <a-alert v-if="error" type="error" :message="error" />
      <a-collapse v-if="editing && readonlyMode && current && kind === 'UI_ACTION'" :key="current.id"
        :default-active-key="openWithReferences ? 'references' : []" class="function-references">
        <a-collapse-panel key="references" header="功能引用">
          <UiActionFunctionReferences :owner-id="current.id" />
        </a-collapse-panel>
      </a-collapse>
      <ResourceForm ref="resourceForm" v-if="editing" :key="`${kind}:${current?.id || 'new'}`" :kind="kind" :value="current" :readonly="readonlyMode" :saving="saving" :read-ready="draftReadReady" @save="save" />
    </a-drawer>
    <a-drawer v-model:open="requirementsOpen" title="访问权限详情（只读）" width="800" destroy-on-close>
      <CarrierRequirementsEditor v-if="requirementsOpen && requirementTarget" :kind="kind" :carrier-id="requirementTarget.id" readonly />
    </a-drawer>
    <a-drawer :open="dependencyTarget !== null" title="资源关联" width="960" @close="closeVerificationDrawer" destroy-on-close>
      <UiActionRelations ref="dependencyEditor" v-if="dependencyTarget !== null" :owner-id="dependencyTarget" :resource="dependencyResource" />
      <template #footer><DependencyFooter :editor="dependencyEditor?.footerEditor" /></template>
    </a-drawer>
    <a-drawer :open="verificationTarget !== null" title="二次验证配置" width="min(760px, 100vw)" @close="closeVerificationConfiguration" destroy-on-close>
      <HttpOperationVerificationPanel v-if="verificationTarget" :key="verificationTarget.id" :endpoint="verificationTarget" />
    </a-drawer>
    <a-drawer :open="dependentTarget !== null" title="资源关联" width="960" @close="closeDependent" destroy-on-close>
      <ApiDependents ref="dependentsEditor" v-if="dependentTarget" :endpoint="dependentTarget" hide-footer />
      <template #footer><DependencyFooter v-if="dependentsEditor?.businessActive" :editor="dependentsEditor?.footerEditor" /><div v-else-if="dependentTarget" style="display:flex;justify-content:flex-end"><a-button :loading="dependentsEditor?.loading" @click="dependentsEditor?.load()">重新加载</a-button></div></template>
    </a-drawer>
  </section>
</template>
<script setup lang="ts">
import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import { confirmVerificationDraftLeave } from '../../composables/operationVerificationDrafts'
import { confirmVerificationDraftLeaveInApp } from '../../composables/operationVerificationDraftLeave'
function closeVerificationDrawer() { if (confirmVerificationDraftLeave()) dependencyTarget.value = null }

import { useResourcePresentation } from '../../composables/resourcePresentation'
const presentation = useResourcePresentation()
import { computed, ref, watch, onBeforeUnmount } from 'vue'
import { Modal, message } from 'ant-design-vue'
import { EyeOutlined, EllipsisOutlined, PlusOutlined, EditOutlined, DeleteOutlined, SearchOutlined, ReloadOutlined } from '@ant-design/icons-vue'
import { listCarriers, listCarrierPage, getCarrierForEdit, createCarrier, editCarrier, deleteCarrier, type CarrierKind, type CarrierItem, type CarrierDefinition } from '../../api/carrier'
import { menuTreeAll, type MenuItem } from '../../api/menu'
import { useMenuAuthorization } from '../../composables/useMenuAuthorization'
import { useCarrierAuthorization } from '../../composables/useCarrierAuthorization'
import ResourceForm from './ResourceForm.vue'
import UiActionFunctionReferences from './UiActionFunctionReferences.vue'
import { uiActionEntryLabel, uiActionTargetLabel } from './uiActionEntry'
import BusinessPermissionSummary from './BusinessPermissionSummary.vue'
import { resourceWriteError } from './resourceWriteError'
import HttpOperationVerificationPanel from './HttpOperationVerificationPanel.vue'
import ApiDependencyEditor from './ApiDependencyEditor.vue'
import UiActionRelations from './UiActionRelations.vue'
import DependencyFooter from './DependencyFooter.vue'
const dependencyEditor=ref<InstanceType<typeof UiActionRelations>>()
const dependencyResource=computed(()=>items.value.find(row=>row.id===dependencyTarget.value))
import ApiDependents from './ApiDependents.vue'
import MoreAction from '@tiny-platform/ui-kit/components/MoreAction.vue'
const dependentsEditor=ref<InstanceType<typeof ApiDependents>>()
function closeDependent(){if(confirmVerificationDraftLeave())dependentTarget.value=null}
const dependentTarget = ref<CarrierItem|null>(null)
const readonlyMode = ref(false), switchingEdit = ref(false)
const canEditCurrent = computed(() => authorization.allows(kind.value, 'edit'))
async function switchToEdit() {
  if (!readonlyMode.value || !current.value || !canEditCurrent.value || switchingEdit.value) return
  switchingEdit.value = true
  try { await edit({ ...current.value }) } finally { switchingEdit.value = false }
}
const verificationTarget = ref<CarrierItem|null>(null)
let verificationGeneration = 0, confirmationPending = false
async function closeVerificationConfiguration() {
  if (!verificationTarget.value || confirmationPending) return
  const revision = verificationGeneration, target = verificationTarget.value
  confirmationPending = true
  try {
    const accepted = await confirmVerificationDraftLeaveInApp()
    if (accepted && active && revision === verificationGeneration && verificationTarget.value === target && canConfigureVerification.value) { ++verificationGeneration; verificationTarget.value = null }
  } finally { confirmationPending = false }
}
const dependencyTarget = ref<number|null>(null)
import CarrierRequirementsEditor from './CarrierRequirementsEditor.vue'
const businessAuthorization = useCarrierAuthorization()
const authorization = { ...businessAuthorization, allows: (kind: CarrierKind, verb: string) => businessAuthorization.allows(kind, verb) && (verb === 'list' || presentation.visible(`${kind === 'UI_ACTION' ? 'ui-action' : 'api-endpoint'}-${verb === 'view' ? 'edit' : verb === 'requirements:view' ? 'requirements-read' : verb.replace(':', '-')}`)), capture: (kind: CarrierKind, verb: string) => { const valid = businessAuthorization.capture(kind, verb); return () => valid() && authorization.allows(kind, verb) } }
const menuAuthorization = useMenuAuthorization()
const pageNames = ref(new Map<number, string>())
const parentActions = ref(new Map<number, CarrierItem>())
const parentErrors = ref(new Map<number, string>())
const pageReadState = ref('读取中')
const props = defineProps<{ kind: CarrierKind }>()
const kind = computed(() => props.kind)
const canSearchBusinessPermission = computed(() => kind.value === 'UI_ACTION' && businessAuthorization.allows('UI_ACTION', 'requirements:view'))
const canConfigureVerification = computed(() => kind.value === 'API_ENDPOINT' && presentation.visible('api-endpoint-operation-verification-change') && businessAuthorization.allows('API_ENDPOINT', 'list') && businessAuthorization.allows('API_ENDPOINT', 'requirements:change'))
const canReadDependents = computed(() => presentation.visible('api-endpoint-dependents') && authorization.allows('API_ENDPOINT', 'list'))
const canEditApi = computed(() => authorization.allows('API_ENDPOINT', 'edit'))
const canReadApiRequirements = computed(() => authorization.allows('API_ENDPOINT', 'requirements:view'))
const canDelete=computed(()=>authorization.allows(kind.value,'delete')&&presentation.visible(`${kind.value==='UI_ACTION'?'ui-action':'api-endpoint'}-delete`))
const deleting=ref(false)
const canDeleteApi = computed(() => kind.value==='API_ENDPOINT'&&canDelete.value)
const hasApiNonDestructiveActions = computed(() => canConfigureVerification.value || canReadDependents.value || canReadApiRequirements.value)
const hasApiMoreActions = computed(() => hasApiNonDestructiveActions.value)
const items = ref<CarrierItem[]>([]), selected = ref<number[]>([])
const enabled = ref<string | undefined>(undefined)
const identifier = ref(''), offset = ref(0), limit = ref(20), total = ref(0)
const loading = ref(false), saving = ref(false), editing = ref(false), requirementsOpen = ref(false), error = ref('')
const current = ref<CarrierItem>(), requirementTarget = ref<CarrierItem>()
const openWithReferences = ref(false)
const listReadReady = ref(false), draftReadReady = ref(false)
let generation = 0, editGeneration = 0, active = true
onBeforeUnmount(() => { active = false; ++generation; ++editGeneration })
const columns = computed(() => kind.value === 'API_ENDPOINT' ? [
  { title: '资源名称', dataIndex: 'title', width: 200, ellipsis: true },
  { title: '资源标识', dataIndex: 'name', width: 230, ellipsis: true },
  { title: '业务权限标识', key: 'businessPermissions', width: 250, ellipsis: true },
  { title: '请求方法', dataIndex: 'method', width: 100, ellipsis: true },
  { title: '接口路径', dataIndex: 'uri', width: 350, ellipsis: true },
  { title: '状态', key: 'enabled', width: 80 },
  { title: '操作', key: 'actions', width: 160, align:'center' as const },
] : [
  {title:'资源名称',dataIndex:'title',width:180,ellipsis:true},
  {title:'入口类型',key:'functionReference',width:214},
  {title:'资源标识',dataIndex:'name',width:210,ellipsis:true},
  {title:'业务权限标识',key:'businessPermissions',width:250,ellipsis:true},
  {title:'所属页面路由',key:'location',width:220,ellipsis:true},
  {title:'资源类型',key:'resourceType',width:90},
  {title:'所属页面',key:'parentPage',width:150,ellipsis:true},
  {title:'所属页签',key:'parentAction',width:150,ellipsis:true},
  {title:'状态',key:'enabled',width:80},
  {title:'操作',key:'actions',width:160,align:'center' as const},
])
function details(record: Record<string, unknown>, showReferences = false) {
  if (!authorization.allows(kind.value, 'list')) return
  const row = items.value.find(item => item.kind === kind.value && String(item.id) === String(record.id))
  if (!row) return
  openWithReferences.value = showReferences && row.functionReference === true
  ++editGeneration; current.value = row; readonlyMode.value = true; draftReadReady.value = false; editing.value = true
}
async function configureVerification(record: Record<string, unknown>) {
  if (!canConfigureVerification.value || confirmationPending) return
  const row = items.value.find(item => item.kind === 'API_ENDPOINT' && String(item.id) === String(record.id))
  if (!row) return
  const revision = verificationGeneration, previous = verificationTarget.value
  if (previous && String(previous.id) !== String(row.id)) {
    confirmationPending = true
    let accepted = false
    try { accepted = await confirmVerificationDraftLeaveInApp() } finally { confirmationPending = false }
    if (!accepted || !active || revision !== verificationGeneration || previous !== verificationTarget.value || !canConfigureVerification.value) return
    if (!items.value.some(item => item.kind === 'API_ENDPOINT' && String(item.id) === String(row.id))) return
  }
  ++verificationGeneration; verificationTarget.value = row
}
function dependents(record: Record<string, unknown>) {
  if (kind.value !== 'API_ENDPOINT' || !authorization.allows('API_ENDPOINT', 'list')) return
  const row = items.value.find(item => item.kind === 'API_ENDPOINT' && String(item.id) === String(record.id))
  if (row) dependentTarget.value = row
}
function parentPageLabel(row: Record<string, unknown>) {
  if (!row.parentMenuId) return '未绑定页面'
  return pageNames.value.get(Number(row.parentMenuId)) || (pageReadState.value === '已读取' ? '未找到或不可见' : pageReadState.value)
}
function parentActionLabel(row: Record<string, unknown>) {
  if (!row.parentUiActionId) return '—'
  const id = Number(row.parentUiActionId), parent = parentActions.value.get(id)
  if (!parent) return parentErrors.value.get(id) || '读取中'
  if (parent.presentationKind !== 'TAB') return '关联类型异常'
  if (Number(parent.parentMenuId) !== Number(row.parentMenuId)) return '页面关联不一致'
  return parent.title || parent.name
}
function readFailure(error: unknown) {
  const status = (error as { response?: { status?: number }; status?: number })?.response?.status ?? (error as {status?:number})?.status
  return status === 403 ? '无权读取' : status === 404 ? '关联不存在' : '读取失败'
}
async function loadOwners(rows: CarrierItem[], attempt: number, valid: () => boolean) {
  const current = () => active && attempt === generation && kind.value === 'UI_ACTION' && valid()
  const pageValid = menuAuthorization.capture('list')
  const pages = async () => {
    if (!pageValid()) { if (current()) pageReadState.value = '无权读取'; return }
    try {
      const result = await menuTreeAll()
      if (!current() || !pageValid()) return
      const names = new Map<number, string>()
      const visit = (values: MenuItem[]) => values.forEach(row => { if (Number(row.type) === 1 && row.id) names.set(Number(row.id), row.title || row.name); if (row.children) visit(row.children) })
      visit(result); pageNames.value = names; pageReadState.value = '已读取'
    } catch (error) { if (current() && pageValid()) pageReadState.value = readFailure(error) }
  }
  const parents = async () => {
    const missing = new Map<number, Set<number>>()
    for (const row of rows) {
      const id = Number(row.parentUiActionId)
      if (!Number.isSafeInteger(id) || id <= 0) continue
      const local = rows.find(parent => Number(parent.id) === id)
      if (local) { if (current()) parentActions.value.set(id, local); continue }
      const pageId = Number(row.parentMenuId)
      if (!Number.isSafeInteger(pageId) || pageId <= 0) { if (current()) parentErrors.value.set(id, '未绑定页面'); continue }
      if (!missing.has(pageId)) missing.set(pageId, new Set())
      missing.get(pageId)!.add(id)
    }
    await Promise.all([...missing].map(async ([pageId, ids]) => {
      try {
        for (let parentOffset = 0; parentOffset <= 10000 && current(); parentOffset += 100) {
          const pageRows = await listCarriers('UI_ACTION', { parentMenuId: pageId, limit: 100, offset: parentOffset })
          if (!current()) return
          for (const parent of pageRows) {
            const id = Number(parent.id)
            if (ids.has(id) && parent.kind === 'UI_ACTION') parentActions.value.set(id, parent)
          }
          if ([...ids].every(id => parentActions.value.has(id))) return
          if (pageRows.length < 100) {
            for (const id of ids) if (!parentActions.value.has(id)) parentErrors.value.set(id, '未找到或不可见')
            return
          }
        }
        if (current()) for (const id of ids) if (!parentActions.value.has(id)) parentErrors.value.set(id, '超出读取范围')
      } catch (error) { if (current()) for (const id of ids) if (!parentActions.value.has(id)) parentErrors.value.set(id, readFailure(error)) }
    }))
  }
  await Promise.all([pages(), parents()])
}
const rowKey = (row: CarrierItem) => row.id
async function load() {
  const attempt = ++generation, scope = kind.value, valid = authorization.capture(scope, 'list')
  listReadReady.value = false; total.value = 0; items.value = []; selected.value = []; loading.value = false; error.value = ''
  pageNames.value = new Map(); parentActions.value = new Map(); parentErrors.value = new Map(); pageReadState.value = '读取中'
  if (!valid()) { error.value = '当前无此类载体的查询权限。'; return }
  loading.value = true
  try {
    const filterValue = (scope === 'UI_ACTION' ? identifier.value.trim() : identifier.value) || undefined
    const result = await listCarrierPage(scope, {
      ...(canSearchBusinessPermission.value ? { identifier: filterValue } : { name: filterValue }),
      enabled: enabled.value === undefined ? undefined : enabled.value === 'true',
      limit: limit.value,
      offset: offset.value,
    })
    if (attempt === generation && scope === kind.value && valid()) {
      items.value = result.content
      total.value = result.totalElements
      listReadReady.value = true
      if (scope === 'UI_ACTION') await loadOwners(result.content, attempt, valid)
    }
  }
  catch (failure) { if (attempt === generation && valid()) error.value = isOperationVerificationRequired(failure) ? '查询条件已保留，请完成二次验证后再次点击搜索；不会自动重放查询。' : '查询失败，请重试。' }
  finally { if (attempt === generation) loading.value = false }
}
function search() { offset.value = 0; void refreshAuthorization() }
function resetSearch() { identifier.value = ''; enabled.value = undefined; search() }
function changePage(current: number, pageSize: number) {
  if (loading.value || !listReadReady.value) return
  const resized = pageSize !== limit.value
  limit.value = pageSize
  offset.value = resized ? 0 : (current - 1) * pageSize
  void refreshAuthorization()
}
function create() { if (!authorization.allows(kind.value, 'create') || !authorization.allows(kind.value, 'list') || !listReadReady.value) return; draftReadReady.value = true; ++editGeneration; current.value = undefined; readonlyMode.value = false; editing.value = true }
async function edit(record: Record<string, unknown>) {
  const row = items.value.find(item => item.id === record.id && item.kind === kind.value)
  if (!row) return
  const attempt = ++editGeneration, scope = kind.value, valid = authorization.capture(scope, 'edit')
  if (!valid() || !authorization.allows(scope, 'edit') || row.kind !== scope) return
  try { const result = await getCarrierForEdit(scope, row.id); if (attempt === editGeneration && scope === kind.value && valid() && authorization.allows(scope, 'edit')) { current.value = result; readonlyMode.value = false; draftReadReady.value = true; editing.value = true } }
  catch { if (attempt === editGeneration && valid()) error.value = '无法读取当前载体。' }
}
function requirements(record: Record<string, unknown>) { const row = items.value.find(item => item.id === record.id && item.kind === kind.value); if (!row) return; if (row.kind !== kind.value || !authorization.allows(kind.value, 'requirements:view')) return; requirementTarget.value = row; requirementsOpen.value = true }
const resourceForm = ref<InstanceType<typeof ResourceForm>>()
function closeResourceForm() {
  if (saving.value) return
  if (readonlyMode.value || !resourceForm.value?.dirty) { ++editGeneration; editing.value = false; return }
  const attempt = editGeneration
  Modal.confirm({ title: '放弃未保存的资源信息？', onOk: () => { if (attempt === editGeneration && !saving.value) { ++editGeneration; editing.value = false } } })
}
async function save(definition: CarrierDefinition) {
  const attempt = editGeneration, scope = kind.value, id = current.value?.id, valid = authorization.capture(scope, id ? 'edit' : 'create')
  if (readonlyMode.value || !editing.value || !draftReadReady.value || !valid()) return
  saving.value = true
  try {
    if (id) await editCarrier(scope, id, definition); else await createCarrier(scope, definition)
    if (attempt !== editGeneration || scope !== kind.value || !valid()) return
    editing.value = false; message.success('资源信息已保存'); await load()
  } catch (failure) { if (attempt === editGeneration && valid()) {
    const response = (failure as { response?: { status?: number; data?: { detail?: string } } }).response
    error.value = resourceWriteError(failure)
  } }
  finally { if (attempt === editGeneration) saving.value = false }
}
function remove(ids: number[]) {
  const scope=kind.value,targets=[...new Set(ids)],valid=authorization.capture(scope,'delete')
  if(!canDelete.value||!listReadReady.value||loading.value||deleting.value||!valid()||targets.length!==1||targets.some(id=>!items.value.some(row=>row.id===id&&row.kind===scope)))return
  Modal.confirm({title:`确认删除 ${targets.length} 项资源？`,content:'删除该资源定义，不是移除关联。子资源、展示授权或接口关联等有效引用会阻止删除。',onOk:async()=>{
    if(!active||scope!==kind.value||!canDelete.value||!valid()||deleting.value)return
    deleting.value=true;error.value=''
    try{await deleteCarrier(scope,targets[0]!);if(scope===kind.value&&valid()){message.success('已删除');await load()}}
    catch(failure){if(scope===kind.value&&valid()){const problem=failure as {response?:{status?:number;data?:{detail?:unknown}}};const detail=problem.response?.data?.detail;error.value=problem.response?.status===409&&typeof detail==='string'&&detail.length<=500?`${detail}；未删除，当前选择已保留。`:problem.response?.status===403?'删除被拒绝，请核对独立删除权限；当前选择已保留。':problem.response?.status===428?'请完成二次验证后再次手动确认删除；当前选择已保留。':'删除未成功，请重新核对；当前选择已保留。'}}
    finally{deleting.value=false}
  }})
}

watch(authorization.context,()=>{if(readonlyMode.value){current.value=undefined;editing.value=false}},{flush:'sync'})
watch(canConfigureVerification, allowed => { if (!allowed) { ++verificationGeneration; verificationTarget.value = null } }, { flush: 'sync' })
watch(() => presentation.visible('api-endpoint-dependents'), visible => { if (!visible) dependentTarget.value = null }, { flush: 'sync' })
watch(() => presentation.visible('ui-action-api-dependencies-read'), visible => { if (!visible) dependencyTarget.value = null }, { flush: 'sync' })
function clearDrafts() {
  draftReadReady.value = false; ++editGeneration; ++verificationGeneration; readonlyMode.value = false; verificationTarget.value = null; dependentTarget.value = null; dependencyTarget.value = null; editing.value = false; requirementsOpen.value = false; saving.value = false; current.value = undefined; requirementTarget.value = undefined
}
watch([kind, authorization.identityScopeKey], () => {
  clearDrafts(); identifier.value = ''; enabled.value = undefined; offset.value = 0
}, { flush: 'sync' })
watch([() => authorization.allows(kind.value, 'list'), () => authorization.allows(kind.value, 'edit'), () => authorization.allows(kind.value, 'requirements:view')], ([list, edit, requirementsRead]) => {
  if (!list) { clearDrafts(); return }
  if (current.value && !readonlyMode.value && !edit) { ++editGeneration; current.value = undefined; editing.value = false; saving.value = false }
  if (!requirementsRead) { requirementsOpen.value = false; requirementTarget.value = undefined }
}, { flush: 'sync' })
async function refreshAuthorization() {
  draftReadReady.value = false
  const target = current.value, draft = editGeneration, scope = kind.value
  const valid = authorization.capture(scope, target && !readonlyMode.value ? 'edit' : 'list')
  await load()
  if (!editing.value || draft !== editGeneration || scope !== kind.value || !valid()) return
  try {
    if (target && !readonlyMode.value) {
      const fresh = await getCarrierForEdit(scope, target.id)
      if (draft !== editGeneration || !valid()) return
      if (scope === 'UI_ACTION') {
        target.functionReference = fresh.functionReference
        target.functionReferenceFixed = fresh.functionReferenceFixed
        target.referenceTarget = fresh.referenceTarget
      }
    }
    else if (error.value) return
    if (draft === editGeneration && valid()) draftReadReady.value = true
  } catch (failure) {
    if (draft !== editGeneration || !valid()) return
    const status = (failure as { response?: { status?: number }; status?: number })?.response?.status ?? (failure as { status?: number })?.status
    if (status === 403 || status === 401 || status === 404) { ++editGeneration; current.value = undefined; editing.value = false }
    else error.value = '无法确认当前资源读取权限，请重试后再保存。'
  }
}
watch([kind, authorization.context], () => { draftReadReady.value = false; void refreshAuthorization() }, { immediate: true, flush: 'sync' })
</script>
<style scoped>
.carrier-management { position:relative; height:100%; min-height:0; display:flex; flex-direction:column; overflow:hidden; box-sizing:border-box; }
.resource-row-actions :deep(.ant-btn) { width:28px; min-width:28px; padding-inline:0; }
.resource-filter { width:260px; }
.reference-link { padding-inline:0; }
.reference-target { display:block; overflow:hidden; text-overflow:ellipsis; }
.status-filter { min-width:140px; }
.function-references { margin-bottom:16px; }
.resource-data-region { padding-bottom:12px; box-sizing:border-box; }
.carrier-management :deep(.ant-table-thead > tr > th) { white-space:nowrap; line-height:1.2; padding:12px 8px; height:48px; box-sizing:border-box; }
.resource-table :deep(.ant-table-cell) { white-space: nowrap; }
.resource-table :deep(.ant-table-cell-ellipsis > span) { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
</style>

<style scoped src="../../styles/management-list-layout.css"></style>
