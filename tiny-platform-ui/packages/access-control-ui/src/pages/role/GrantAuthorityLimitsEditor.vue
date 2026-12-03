<template>
  <section class="grant-limits-editor">
    <h4>授予上限</h4>
    <a-form-item label="授予方式">
      <a-select aria-label="授予上限方式" :value="mode" :disabled="disabled" placeholder="请明确选择授予方式" @change="chooseMode"
        :options="[{ value: 'UNRESTRICTED', label: '允许全部范围（仍受治理策略限制）' }, { value: 'BOUNDED', label: '仅允许指定业务操作及范围' }]" />
    </a-form-item>
    <template v-if="mode === 'BOUNDED'">
      <div class="grant-limits-toolbar"><a-button :disabled="disabled || rows.length >= 64" @click="add">增行</a-button></div>
      <a-table :data-source="rows" :pagination="false" :row-key="(row: Row) => row.key" size="small" table-layout="fixed" :columns="columns">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'action'">
            <a-select aria-label="上限业务操作" :value="record.action || undefined" :disabled="disabled || record.loading" show-search option-filter-prop="label" style="width: 100%"
              :options="options" @change="(action: unknown) => chooseAction(record.key, action)" />
            <small>{{ record.resourceType || '选择业务操作后读取资源类型及属性' }}</small>
          </template>
          <template v-else-if="column.key === 'condition'">
            <a-spin :spinning="record.loading">
              <template v-if="record.view">
                <PolicyConditionEditor data-scope :model-value="record.draft" :draft-value="record.rawDraft" :attributes="record.attributes" :disabled="disabled || record.loading"
                  @draft-change="value => record.rawDraft = value"
                  @update:model-value="value => updateCondition(record.key, value)" />
                <FunctionFieldPermissions :permission-ids="[record.view.permissionId]" :views="{ [record.view.permissionId]: record.view }"
                  :drafts="record.fields ? { [record.view.permissionId]: record.fields } : {}" :disabled="disabled || record.loading"
                  title="允许授予的字段" @change="value => updateFields(record.key, value)" />
              </template>
              <span v-else-if="!record.action">请先选择业务操作</span>
              <a-alert v-if="record.error" type="error" :message="record.error" />
              <a-button v-if="record.error" :disabled="disabled || record.loading" @click="reloadRow(record.key)">重新读取属性</a-button>
            </a-spin>
          </template>
          <a-button v-else-if="column.key === 'remove'" :disabled="disabled" danger @click="remove(record.key)">删行</a-button>
        </template>
      </a-table>
      <a-empty v-if="!rows.length" description="当前不允许授予任何业务能力；撤销仍按现有治理规则处理" />
    </template>
    <a-alert v-if="error" type="error" :message="error" />
  </section>
</template>
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { getGrantCondition, type GrantConditionAttribute, type GrantConditionView } from '@tiny-platform/access-control-ui/api/role'
import type { PermissionListItem } from '@tiny-platform/access-control-ui/api/permission'
import { parseGrantLimits, type GrantLimitFields } from './grantAuthorityLimits'
import { conditionError } from './conditionDocument'
import PolicyConditionEditor from './PolicyConditionEditor.vue'
import FunctionFieldPermissions from './FunctionFieldPermissions.vue'
const props = defineProps<{ value?: string; roleId: string | number; permissions: PermissionListItem[]; disabled?: boolean }>()
const emit = defineEmits<{ 'update:value': [value: string]; validity: [valid: boolean] }>()
type Row = { key: string; action: string; resourceType: string; draft: string; rawDraft?: string; fields?: GrantLimitFields; view?: GrantConditionView; attributes: GrantConditionAttribute[]; loading: boolean; request: number; error: string }
const rows = ref<Row[]>([]), mode = ref<'UNRESTRICTED' | 'BOUNDED'>(), error = ref('')
const columns = [{ title: '业务操作 / 资源类型', key: 'action', width: '36%' }, { title: '允许授予的条件上限', key: 'condition' }, { title: '操作', key: 'remove', width: 72 }]
const options = computed(() => props.permissions.filter(p => p.enabled && p.permissionCode !== 'access:grant-condition:write').map(p => ({ value: p.permissionCode, label: `${p.permissionName} (${p.permissionCode})` })))
let generation = 0, published: string | undefined, loadedRole: string | undefined
watch([() => props.value, () => String(props.roleId)], () => {
  const role = String(props.roleId)
  if (role === loadedRole && props.value === published) return
  loadedRole = role; published = undefined
  ++generation; rows.value = []; mode.value = undefined; error.value = ''
  if (!props.value) return
  try {
    const value = parseGrantLimits(props.value); mode.value = value.mode
    rows.value = value.limits.map(e => ({ key: crypto.randomUUID(), action: e.action, resourceType: e.resourceType, draft: JSON.stringify(e.condition), fields: e.fieldRules, attributes: [], loading: false, request: 0, error: '' }))
    if (mode.value === 'BOUNDED') rows.value.forEach(row => { void loadRow(row) })
  } catch { error.value = '当前授予上限读取失败，请重新读取后再编辑' }
}, { immediate: true })
function rowCondition(row: Row) {
  if (row.loading || row.error || !row.view || !row.resourceType) return null
  try {
    const condition = JSON.parse(row.draft)
    if (conditionError(condition, row.attributes)) return null
    if (row.fields && (!row.fields.readable.every(name => row.view?.readableFields?.includes(name))
      || !row.fields.writable.every(name => row.view?.writableFields?.includes(name)))) return null
    return condition
  } catch { return null }
}
watch([mode, rows, error], () => emit('validity', !error.value && (mode.value === 'UNRESTRICTED'
  || mode.value === 'BOUNDED' && rows.value.every(row => rowCondition(row) !== null))), { deep: true, immediate: true })
function publish() {
  if (!mode.value) return
  published = JSON.stringify({ mode: mode.value, limits: mode.value === 'UNRESTRICTED' ? [] : rows.value.map(r => {
    return { action: r.action, resourceType: r.resourceType, condition: rowCondition(r), ...(r.fields ? { fieldRules: r.fields } : {}) }
  }) })
  emit('update:value', published)
}
function chooseMode(value: unknown) { if (props.disabled || (value !== 'UNRESTRICTED' && value !== 'BOUNDED')) return; mode.value = value; error.value = ''; if (value === 'BOUNDED') rows.value.filter(row => row.action && !row.view && !row.loading).forEach(row => { void loadRow(row) }); publish() }
function add() { if (props.disabled || rows.value.length >= 64) return; rows.value.push({ key: crypto.randomUUID(), action: '', resourceType: '', draft: '', attributes: [], loading: false, request: 0, error: '' }); publish() }
function remove(key: string) { if (props.disabled) return; rows.value = rows.value.filter(r => r.key !== key); publish() }
function updateCondition(key: string, document: string) { const row = rows.value.find(row => row.key === key); if (!row || props.disabled) return; row.draft = document; publish() }
function updateFields(key: string, fields: Record<string, GrantLimitFields>) { const row = rows.value.find(row => row.key === key); if (!row?.view || props.disabled) return; row.fields = fields[row.view.permissionId]; publish() }
function reloadRow(key: string) { const row = rows.value.find(row => row.key === key); if (row && !props.disabled && !row.loading) void loadRow(row) }
async function chooseAction(key: unknown, action: unknown) {
  if (props.disabled || typeof action !== 'string') return
  const row = rows.value.find(row => row.key === key)
  if (!row) return
  const permission = props.permissions.find(p => p.permissionCode === action && p.enabled)
  if (!permission) return
  if (row.action !== action) { row.draft = ''; row.rawDraft = undefined; row.fields = undefined; row.resourceType = '' }
  row.action = action; row.attributes = []; row.view = undefined
  await loadRow(row, true)
}
async function loadRow(row: Row, changed = false) {
  const permission = props.permissions.find(p => p.permissionCode === row.action)
  if (!permission) { row.error = '业务操作不在当前可读取目录内，原条件已保留'; return }
  row.loading = true; row.error = ''; const current = generation, request = ++row.request
  if (changed) publish()
  try {
    const view = await getGrantCondition(props.roleId, permission.id)
    if (current !== generation || request !== row.request || !rows.value.includes(row)) return
    if (view.roleId !== String(props.roleId) || view.permissionId !== String(permission.id) || !view.resourceType) throw new Error('范围属性目标不匹配')
    if (row.resourceType && row.resourceType !== view.resourceType) throw new Error('业务对象类型已变更')
    row.resourceType = view.resourceType; row.attributes = view.attributes.filter(a => a.namespace !== 'SUBJECT' || a.name === 'id'); row.view = view
  } catch { if (current === generation && request === row.request && rows.value.includes(row)) row.error = '业务操作属性读取失败或发生变化，原条件已保留，请核对后重新读取' }
  finally { if (current === generation && request === row.request && rows.value.includes(row)) { row.loading = false; if (changed) publish() } }
}
onBeforeUnmount(() => { ++generation })
</script>
<style scoped>
.grant-limits-editor { margin-top: 16px; padding: 12px; border: 1px solid #eee; min-width: 0; max-width: 100%; overflow-wrap: anywhere; }
.grant-limits-toolbar { display: flex; justify-content: flex-end; margin-bottom: 8px; }
small { display: block; color: var(--color-text-secondary, #595959); white-space: normal; overflow-wrap: anywhere; }
</style>
