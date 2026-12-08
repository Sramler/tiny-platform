<template>
  <a-form :model="form" layout="horizontal" :label-col="{ span: 6 }" :wrapper-col="{ span: 18 }" label-wrap :disabled="readonly" @finish="submit">
    <a-divider v-if="!relationOnly">基本信息</a-divider>
    <a-form-item v-if="!relationOnly" label="资源名称" required><a-input :readonly="readonly" v-model:value="form.title" placeholder="例如：重置账号密码，供用户识别" :maxlength="100" /></a-form-item>
    <a-form-item v-if="!relationOnly" label="资源标识" required><FieldHint label="资源标识" text="使用小写英文、数字和短横线，例如 identity-password-reset；不是权限标识。"><a-input :readonly="readonly || bindingFixed" v-model:value="form.name" placeholder="例如：identity-password-reset" :maxlength="100" /></FieldHint></a-form-item>
    <a-form-item v-if="!relationOnly" label="业务权限标识"><BusinessPermissionSummary :kind="kind" :resource-id="value?.id" /></a-form-item>
    <template v-if="kind === 'UI_ACTION'">
      <a-form-item v-if="!relationOnly" label="资源类型" required><a-select v-model:value="form.presentationKind" :options="[{ value: 'TAB', label: '页内页签（无独立路由）' }, { value: 'UI_ACTION', label: '按钮' }]" :disabled="readonly || !!value" /></a-form-item>
      <template v-if="!relationOnly && canRead">
        <a-form-item label="入口类型">{{ entryLabel }}</a-form-item>
        <a-form-item v-if="mayShowReference && value?.functionReference" label="引用的功能">{{ uiActionTargetLabel(value.referenceTarget) }}</a-form-item>
        <p v-if="bindingFixed && !readonly && mayShowReference" class="fixed-reference-hint">此功能引用已固定，可修改资源名称、排序和启用状态。</p>
      </template>
      <a-form-item v-if="!relationOnly" label="界面操作标识" required><FieldHint label="界面操作标识" text="使用小写英文、数字和短横线，在所属页面内唯一；不直接授予业务权限。"><a-input :readonly="readonly || bindingFixed" v-model:value="form.actionKey" placeholder="例如 create、view-history" :maxlength="100" /></FieldHint></a-form-item>
      <a-form-item label="所属页面" required>
        <a-select v-model:value="form.parentMenuId" allow-clear show-search :options="menuOptions" :disabled="readonly || bindingFixed || !canReadMenus" option-filter-prop="label" @change="selectMenu" />
      </a-form-item>
      <a-form-item label="所属页面路由"><FieldHint label="所属页面路由" text="继承所属页面的路由，仅用于归属校验，不是页签或按钮的独立路由。"><a-input :value="form.pagePath" placeholder="选择所属页面后自动显示" readonly :maxlength="200" /></FieldHint></a-form-item>
      <a-form-item v-if="form.presentationKind === 'UI_ACTION'" label="所属页签（可选）"><a-select v-model:value="form.parentUiActionId" allow-clear show-search :options="actionOptions" :loading="actionsLoading" :disabled="readonly || bindingFixed || !authorization.allows('UI_ACTION', 'list') || !form.parentMenuId" option-filter-prop="label" placeholder="直接属于页面时留空" /></a-form-item>
      <a-alert v-if="actionError" type="warning" :message="actionError" />
      <a-form-item v-if="!relationOnly" label="排序"><a-input-number :disabled="readonly" v-model:value="form.sort" :min="0" :max="9999" /></a-form-item>
    </template>
    <template v-else>
      <a-form-item label="接口路径" required><FieldHint label="接口路径" text="填写后端真实映射模板；与请求方法共同确定接口。"><a-input :readonly="readonly" v-model:value="form.uri" placeholder="/sys/example/{id}" :maxlength="200" /></FieldHint></a-form-item>
      <a-form-item label="请求方法" required><a-select :disabled="readonly" v-model:value="form.method" :options="methods" /></a-form-item>
    </template>
    <a-form-item v-if="!relationOnly" label="启用"><a-switch :disabled="readonly" v-model:checked="form.enabled" /></a-form-item>
    <a-alert v-if="identifierError" type="error" :message="identifierError" />
    <a-tabs v-if="!relationOnly && kind === 'API_ENDPOINT' && value" type="card">
      <a-tab-pane key="deployment" tab="部署属性"><HttpResourceAttributesPanel :attributes="value.httpResource" :resource-tenant-id="value.tenantId" /></a-tab-pane>
    </a-tabs>


    <div v-if="!readonly" class="form-actions"><a-button type="primary" html-type="submit" :loading="saving" :disabled="readReady === false || !canRead || !authorization.allows(kind, value ? 'edit' : 'create')">保存</a-button></div>
  </a-form>
</template>
<script setup lang="ts">
import FieldHint from './FieldHint.vue'
import BusinessPermissionSummary from './BusinessPermissionSummary.vue'
import HttpResourceAttributesPanel from './HttpResourceAttributesPanel.vue'
import { isResourceIdentifier, RESOURCE_IDENTIFIER_MESSAGE } from './resourceIdentifier'
import { uiActionEntryLabel, uiActionTargetLabel } from './uiActionEntry'
import { computed, reactive, ref, watch, onBeforeUnmount } from 'vue'
import { listCarriers, type CarrierKind, type CarrierItem, type CarrierDefinition } from '../../api/carrier'
import { resourceId } from '../../api/resourceId'
import { ownsPageContent } from '../menu/menuFunctionEntry'
import { menuTreeAll, type MenuItem } from '../../api/menu'
import { useCarrierAuthorization } from '../../composables/useCarrierAuthorization'
import { useMenuAuthorization } from '../../composables/useMenuAuthorization'
const props = withDefaults(defineProps<{ kind: CarrierKind; value?: CarrierItem; saving?: boolean; readReady?: boolean; relationOnly?: boolean; readonly?: boolean; initialPage?: { id: number; path: string } }>(), { readReady: true, readonly: false })
defineExpose({ dirty: computed(() => JSON.stringify(form) !== formBaseline.value) })
const emit = defineEmits<{ save: [definition: CarrierDefinition] }>()
const authorization = useCarrierAuthorization(), menuAuthorization = useMenuAuthorization()
const canReadMenus = computed(() => menuAuthorization.allows('list'))
const menuOptions = ref<{ value: number; label: string; path: string }[]>([])
const methods = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'HEAD', 'OPTIONS'].map(value => ({ value, label: value }))
const form = reactive({ presentationKind: 'UI_ACTION' as 'TAB' | 'UI_ACTION', name: '', title: '', actionKey: '', pagePath: '', parentMenuId: undefined as number | undefined, parentUiActionId: undefined as number | undefined, sort: 0, uri: '', method: 'GET', enabled: true })
const identifierError = ref('')
const formBaseline = ref('')
let generation = 0
const canRead = computed(() => authorization.allows(props.kind, props.readonly ? 'list' : props.value ? 'edit' : 'list'))
const mayShowReference = computed(() => canRead.value && (props.readonly || props.readReady))
const bindingFixed = computed(() => props.kind === 'UI_ACTION' && props.value?.functionReferenceFixed === true)
const entryLabel = computed(() => {
  if (!props.value) return '直接入口'
  return mayShowReference.value ? uiActionEntryLabel(props.value.functionReference) : '读取中'
})
watch([() => props.kind, () => props.value, authorization.identityScopeKey, canRead], (_values, previous) => {
  const sameIdentity = !previous?.length || _values[2] === previous[2]
  const value = canRead.value && sameIdentity ? props.value : undefined
  Object.assign(form, { presentationKind: value?.presentationKind ?? 'UI_ACTION', name: value?.name ?? '', title: value?.title ?? '', actionKey: value?.actionKey ?? '', pagePath: value?.pagePath ?? (canRead.value && sameIdentity ? props.initialPage?.path : undefined) ?? '', parentMenuId: value?.parentMenuId ?? (canRead.value && sameIdentity ? props.initialPage?.id : undefined) ?? undefined, parentUiActionId: value?.parentUiActionId ?? undefined, sort: value?.sort ?? 0, uri: value?.uri ?? '', method: value?.method ?? 'GET', enabled: value?.enabled ?? true })
  formBaseline.value = JSON.stringify(form)
}, { immediate: true })
watch([() => props.kind, authorization.context, canRead], async () => {
  const attempt = ++generation
  menuOptions.value = []
  const current = menuAuthorization.capture('list')
  if (props.kind !== 'UI_ACTION' || !canRead.value || !current()) return
  try {
    const menus = await menuTreeAll()
    if (attempt !== generation || !current()) return
    const options: typeof menuOptions.value = []
    const append = (items: MenuItem[]) => items.forEach(item => {
      if (item.id != null && item.url && ownsPageContent(item)) options.push({ value: resourceId(item.id), label: `${item.title || item.name} (${item.url})`, path: item.url })
      if (item.children) append(item.children)
    })
    append(menus); menuOptions.value = options
  } catch { if (attempt === generation) menuOptions.value = [] }
}, { immediate: true })

const actionOptions = ref<{ value: number; label: string }[]>([])
const actionsLoading = ref(false), actionError = ref('')
let actionGeneration = 0
watch([() => form.parentMenuId, () => form.pagePath, () => props.kind, () => form.presentationKind, authorization.context, canRead], async (values, previous) => {
  const attempt = ++actionGeneration
  actionOptions.value = []; actionError.value = ''; actionsLoading.value = false
  if (previous && (values[0] !== previous[0] || values[1] !== previous[1]) && !(form.parentMenuId === props.value?.parentMenuId && form.pagePath === props.value?.pagePath)) form.parentUiActionId = undefined
  if (form.presentationKind === 'TAB') { form.parentUiActionId = undefined; return }
  if (props.kind !== 'UI_ACTION' || !canRead.value || !form.parentMenuId || !authorization.allows('UI_ACTION', 'list')) return
  actionsLoading.value = true
  try {
    const rows: CarrierItem[] = []
    for (let offset = 0; offset <= 10000; offset += 100) {
      const batch = await listCarriers('UI_ACTION', { parentMenuId: form.parentMenuId, limit: 100, offset })
      if (attempt !== actionGeneration) return
      rows.push(...batch)
      if (batch.length < 100) break
      if (offset === 10000) throw new Error('候选超过读取上限，请缩小页面操作目录')
    }
    const descendants = new Set<number>(props.value ? [props.value.id] : [])
    let grew = true
    while (grew) { grew = false; for (const row of rows) if (row.parentUiActionId != null && descendants.has(row.parentUiActionId) && !descendants.has(row.id)) { descendants.add(row.id); grew = true } }
    actionOptions.value = rows.filter(row => row.presentationKind === 'TAB' && row.parentUiActionId == null && row.pagePath === form.pagePath && row.parentMenuId === form.parentMenuId && row.enabled && !descendants.has(row.id)).map(row => ({ value: row.id, label: `${row.title || row.name} (${row.actionKey})` }))
    if (form.parentUiActionId != null && !actionOptions.value.some(row => row.value === form.parentUiActionId)) {
      actionOptions.value.push({ value: form.parentUiActionId, label: `当前关联 #${form.parentUiActionId}（不可用或不可见）` })
      actionError.value = '当前父页签不可用或不可见；保留关系，不自动清除，请核对后修改。'
    }
  } catch { if (attempt === actionGeneration) actionError.value = '父页签候选读取失败，已有关系保留，请重新读取。' }
  finally { if (attempt === actionGeneration) actionsLoading.value = false }
}, { immediate: true })
onBeforeUnmount(() => { generation++; actionGeneration++ })

function selectMenu(id: unknown) {
  const option = menuOptions.value.find(item => item.value === id)
  form.pagePath = option?.path ?? ''
  form.parentUiActionId = undefined
}
function submit() {
  if (props.readonly || props.readReady === false || !canRead.value || !authorization.allows(props.kind, props.value ? 'edit' : 'create') || !form.name.trim() || !form.title.trim()) return
  identifierError.value = ''
  if (!isResourceIdentifier(form.name) || (props.kind === 'UI_ACTION' && !isResourceIdentifier(form.actionKey))) { identifierError.value = RESOURCE_IDENTIFIER_MESSAGE; return }
  if (props.kind === 'UI_ACTION') {
    if (!form.parentMenuId) { identifierError.value = '请选择所属页面；页签和按钮不能独立于页面。'; return }
    if (!form.actionKey || !form.pagePath || !Number.isInteger(form.sort)) return
    emit('save', { presentationKind: form.presentationKind, name: form.name, title: form.title, actionKey: form.actionKey, pagePath: form.pagePath, parentMenuId: form.parentMenuId ?? null, parentUiActionId: form.parentUiActionId ?? null, sort: form.sort, enabled: form.enabled })
  } else {
    if (!form.uri || !form.method) return
    emit('save', { name: form.name, title: form.title, uri: form.uri, method: form.method, enabled: form.enabled })
  }
}
</script>

<style scoped>
:deep(.ant-form-item-label > label) { font-weight:500; height:auto; min-height:32px; display:inline-flex; align-items:center; line-height:22px; white-space:normal; overflow-wrap:anywhere; }
:deep(.ant-divider) { margin:24px 0 16px; font-weight:500; color:var(--color-link, #0958d9); }
:deep(.ant-input-number), :deep(.ant-select) { width:100%; }
.form-actions { display:flex; justify-content:flex-end; margin-top:24px; padding-top:16px; border-top:1px solid #f0f0f0; }
.fixed-reference-hint { margin:0 0 16px 25%; }
</style>
