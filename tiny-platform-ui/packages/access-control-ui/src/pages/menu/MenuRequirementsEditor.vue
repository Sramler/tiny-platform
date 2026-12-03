<template>
  <a-spin :spinning="loading">
    <a-alert v-if="error" type="error" :message="error" />
    <a-button v-if="error && canRead" @click="validateRead">重新校验读取</a-button>
    <a-button v-if="conflict && canRead" @click="load">放弃草稿并读取最新要求</a-button>
    <template v-if="loaded">
      <p>同组条件全部满足，不同组满足任一组即可。关联权限不会自动授予角色，也不会修改业务权限标识。</p>
      <div class="requirements-list">
        <table class="requirements-table" :aria-label="readonly ? '访问权限详情' : '访问权限编辑列表'">
          <thead><tr><th v-if="embedded && canEdit" scope="col" class="selection-column">选择</th><th scope="col">业务权限</th><th scope="col" class="group-column">条件组</th><th scope="col" class="negated-column">取反</th><th scope="col">固定前置条件</th></tr></thead>
          <tbody>
            <tr v-for="(row, index) in values" :key="index" class="requirement-row">
              <td v-if="embedded && canEdit"><input type="checkbox" :aria-label="`选择第 ${index + 1} 行`" :checked="selectedIndices.includes(index)" @change="toggleSelection(index)" /></td>
              <td v-if="readonly">{{ options.find(option => option.value === row.requiredPermissionId)?.label || `权限 ID ${row.requiredPermissionId}` }}</td>
              <td v-else><a-select :value="row.requiredPermissionId || undefined" @update:value="row.requiredPermissionId = Number($event)" :options="options" show-search :filter-option="false"
                @search="search" placeholder="选择已有业务权限" aria-label="业务权限" :disabled="!canEdit || (embedded && editingIndex !== index)" /></td>
              <td v-if="readonly">{{ row.group }}</td>
              <td v-else><a-input-number v-model:value="row.group" aria-label="条件组" :min="0" :max="15" :disabled="!canEdit || (embedded && editingIndex !== index)" /></td>
              <td v-if="readonly">{{ row.negated ? '是' : '否' }}</td>
              <td v-else><a-checkbox v-model:checked="row.negated" aria-label="取反" :disabled="!canEdit || (embedded && editingIndex !== index)" /></td>
              <td v-if="readonly">{{ row.fixedGrantCondition || '由角色配置范围' }}</td>
              <td v-else><a-textarea :value="row.fixedGrantCondition ?? undefined" @update:value="value => row.fixedGrantCondition = String(value ?? '')" placeholder="未配置时由角色选择数据范围" aria-label="固定前置授权条件" :maxlength="65536" :auto-size="{minRows:1,maxRows:4}" :disabled="!canEdit || row.negated || (embedded && editingIndex !== index)" /></td>
            </tr>
            <tr v-if="!values.length"><td :colspan="canEdit ? 5 : 4" class="empty-requirements">未配置访问要求；现有展示授权、身份与作用域校验仍然生效。</td></tr>
          </tbody>
        </table>
      </div>
    </template>
  </a-spin>
</template>
<script setup lang="ts">
import { useResourcePresentation } from '../../composables/resourcePresentation'
const presentation = useResourcePresentation()
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { getMenuRequirements, type MenuRequirement } from '@tiny-platform/access-control-ui/api/menu'
import { getPermissionOptions } from '@tiny-platform/access-control-ui/api/permission'
import { useMenuAuthorization } from '../../composables/useMenuAuthorization'
const props = defineProps<{ menuId?: number; embedded?: boolean; readonly?: boolean }>()
const authorization = useMenuAuthorization()
const canRead = computed(() => (props.embedded || presentation.visible('menu' + '-requirements-read')) && authorization.allows(props.menuId ? 'requirements:view' : 'requirements:change'))
const canEdit = computed(() => props.embedded && !props.readonly && (props.embedded || presentation.visible('menu' + '-requirements-change')) && authorization.allows('requirements:change'))
const values = ref<MenuRequirement[]>([])
const selectedIndices = ref<number[]>([])
const selectedCount = computed(() => selectedIndices.value.length)
function toggleSelection(index: number) {
  selectedIndices.value = selectedIndices.value.includes(index) ? selectedIndices.value.filter(value => value !== index) : [...selectedIndices.value, index]
  editingIndex.value = null
}
const editingIndex = ref<number | null>(null)
const canAddRow = computed(() => canEdit.value && loaded.value && readReady.value && !conflict.value && values.value.length < 64)
const canChangeRow = computed(() => canEdit.value && loaded.value && readReady.value && !conflict.value && selectedCount.value > 0 && selectedIndices.value.every(index => !!values.value[index]))
function addRow() {
  if (!canAddRow.value) return
  values.value.push({ requiredPermissionId: 0, group: 0, negated: false })
  editingIndex.value = values.value.length - 1
  selectedIndices.value = [editingIndex.value]
}
function removeRow() {
  if (!canChangeRow.value) return
  values.value = values.value.filter((_, index) => !selectedIndices.value.includes(index))
  selectedIndices.value = []; editingIndex.value = null
}
function editRow() { if (canChangeRow.value && selectedCount.value === 1) editingIndex.value = selectedIndices.value[0]! }
const options = ref<{ value: number; label: string }[]>([])
const selectedOptions = () => options.value.filter(option => values.value.some(row => row.requiredPermissionId === option.value))
const readReady = ref(false)
const revision = ref<string>()
const baseline = ref('')
const normalized = () => values.value.map(({ requiredPermissionId, group, negated, fixedGrantCondition }) => ({ requiredPermissionId, group, negated, ...(fixedGrantCondition ? { fixedGrantCondition } : {}) }))
const dirty = computed(() => loaded.value && JSON.stringify(normalized()) !== baseline.value)
function change() {
  if (!loaded.value || JSON.stringify(normalized()) === baseline.value) return undefined
  if (!canEdit.value || !canRead.value || !readReady.value || conflict.value || revision.value == null) throw new Error('访问要求未完成读取校验，请保留草稿并重新校验。')
  if (values.value.some(v => !Number.isSafeInteger(v.requiredPermissionId) || v.requiredPermissionId <= 0 || !Number.isInteger(v.group) || v.group < 0 || v.group > 15)) throw new Error('请选择有效业务权限并填写 0–15 的条件组。')
  if (values.value.some(value => value.fixedGrantCondition && value.negated)) throw new Error('取反条件不能配置固定前置授权。')
  if (values.value.some(value => value.fixedGrantCondition) && new Set(values.value.map(value => value.group)).size !== 1) throw new Error('固定前置条件仅支持一个明确的条件组。')
  for (const value of values.value) if (value.fixedGrantCondition) { try { const condition = JSON.parse(value.fixedGrantCondition); if (!condition || typeof condition !== 'object' || Array.isArray(condition)) throw new Error() } catch { throw new Error('固定前置条件必须是有效的条件对象。') } }
  if (new Set(values.value.map(v => `${v.requiredPermissionId}:${v.group}:${v.negated}`)).size !== values.value.length) throw new Error('访问要求存在重复条件。')
  return { expectedRevision: revision.value, values: normalized() }
}
function rejectConflict() { conflict.value = true; readReady.value = false; error.value = '访问要求版本冲突，草稿已保留。请核对后读取最新要求，再重新编辑确认。' }
defineExpose({ dirty, change, rejectConflict, addRow, removeRow, editRow, canAddRow, canChangeRow, selectedCount, canRead, canEdit, readReady, load, validateRead })
const conflict = ref(false)
const label = (value: { requiredPermissionId: number; permissionCode?: string; permissionName?: string }) => value.permissionCode ? `${value.permissionName || value.permissionCode} (${value.permissionCode})` : `权限 ID ${value.requiredPermissionId}`
const loaded = ref(false), loading = ref(false), error = ref('')
let generation = 0, searchGeneration = 0
async function load() {
  const attempt = ++generation, id = props.menuId, current = authorization.capture('requirements:view')
  ++searchGeneration
  selectedIndices.value = []; editingIndex.value = null
  revision.value = undefined; conflict.value = false; values.value = []; options.value = []; loaded.value = false; readReady.value = false; error.value = ''; loading.value = false
  if (!canRead.value || (id && !current())) return
  loading.value = true
  try {
    const result = id ? await getMenuRequirements(id) : { revision: '0', values: [] }
    if (attempt !== generation || id !== props.menuId || (id && !current())) return
    revision.value = result.revision
    values.value = result.values.map(value => ({ ...value }))
    baseline.value = JSON.stringify(normalized())
    options.value = values.value.map(value => ({ value: value.requiredPermissionId, label: label(value) }))
    loaded.value = true; readReady.value = true
  } catch { if (attempt === generation && current()) error.value = '无法读取完整权限要求，禁止修改。' }
  finally { if (attempt === generation) loading.value = false }
}
async function search(keyword: string) {
  const attempt = ++searchGeneration, id = props.menuId, current = authorization.capture('requirements:change')
  if (!canEdit.value || !canRead.value || !current()) return
  try {
    const result = await getPermissionOptions(keyword)
    if (attempt !== searchGeneration || id !== props.menuId || !current()) return
    const retained = selectedOptions(), retainedIds = new Set(retained.map(option => option.value))
    options.value = [...retained, ...result.filter(value => !retainedIds.has(value.id))
      .map(value => ({ value: value.id, label: `${value.permissionName || value.permissionCode} (${value.permissionCode})` }))]
  } catch { if (attempt === searchGeneration && current()) error.value = '无法读取权限候选。' }
}
watch([() => props.menuId, authorization.identityScopeKey, canRead], load, { immediate: true, flush: 'sync' })
async function validateRead() {
  const attempt = ++generation, current = authorization.capture('requirements:view')
  searchGeneration++; loading.value = false; readReady.value = false
  options.value = selectedOptions()
  if (!canRead.value) return
  if (!props.menuId) { readReady.value = true; return }
  if (!loaded.value) { await load(); return }
  try {
    const result = await getMenuRequirements(props.menuId)
    if (attempt === generation && current()) {
      if (result.revision !== revision.value || conflict.value) { conflict.value = true; error.value = '访问要求已变更，草稿保留。请读取最新要求后重新编辑确认。'; return }
      readReady.value = true; error.value = ''
    }
  } catch (failure) {
    if (attempt !== generation || !current()) return
    const status = (failure as { response?: { status?: number }; status?: number })?.response?.status ?? (failure as { status?: number })?.status
    if (status === 401 || status === 403 || status === 404) {
      values.value = []; options.value = []; loaded.value = false
      error.value = '当前完整要求读取被拒绝，已清除草稿。'
    } else error.value = '当前读取校验失败，草稿保留；重新读取成功后才能提交。'
  }
}
watch(authorization.context, validateRead, { flush: 'sync' })
onBeforeUnmount(() => { generation++; searchGeneration++ })
</script>
<style scoped>
.requirements-list { overflow-x: auto; margin-bottom: 12px; }
.requirements-table { width: 100%; min-width: 520px; border-collapse: collapse; table-layout: fixed; }
.requirements-table th, .requirements-table td { padding: 8px 12px; text-align: left; border-bottom: 1px solid #f0f0f0; }
.requirements-table th { background: #fafafa; font-weight: 500; }
.selection-column { width: 56px; }
.group-column { width: 104px; }
.negated-column { width: 64px; }
.action-column { width: 72px; }
.requirement-row .ant-select { width: 100%; }
.requirement-row .ant-input-number { width: 100%; }
.requirements-table .empty-requirements { color: var(--color-text-secondary, #595959); text-align: center; padding: 24px 12px; }
</style>
