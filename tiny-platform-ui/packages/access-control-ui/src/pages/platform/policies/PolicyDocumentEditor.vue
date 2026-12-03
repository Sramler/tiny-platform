<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import PolicyConditionEditor from './PolicyConditionEditor.vue'
import { readDocument, definitions, attributesFor, copy, conditionSummary, conditionError, type Rule, type Document } from './policyDocument'
const props = defineProps<{ value: string; catalogue?: string; readonly?: boolean; disabled?: boolean }>()
const emit = defineEmits<{ 'update:value': [value: string]; validation: [error: string] }>()
const document = computed(() => readDocument(props.value)), catalogue = computed(() => definitions(props.catalogue || props.value))
const actions = computed(() => catalogue.value.map(d => ({ value: d.action, label: `${d.action} · ${d.resourceType}` })))
const active = ref('policies'), selected = ref<{ kind: 'policies' | 'platformConstraints' | 'baseline'; index: number; group?: number }>()
const rows = computed(() => document.value?.release[active.value === 'platformConstraints' ? 'platformConstraints' : 'policies'] ?? [])
const baselines = computed(() => document.value?.release.configurationChanges?.baselines ?? [])
const current = computed(() => { const s = selected.value; return !s || !document.value ? null : s.kind === 'baseline' ? baselines.value[s.group ?? 0]?.rules[s.index] : document.value.release[s.kind][s.index] })
const attributes = computed(() => attributesFor(current.value?.action, catalogue.value))
const columns = [{ title: '规则标识', dataIndex: 'id', key: 'id' }, { title: '业务能力', dataIndex: 'action', key: 'action' }, { title: '作用域', key: 'scope' }, { title: '结果', key: 'effect' }, { title: '条件', key: 'condition', ellipsis: true }, { title: '操作', key: 'operation', width: 130 }]
function change(apply: (d: Document) => void) { if (props.readonly || props.disabled || !document.value) return; const d = copy(document.value); apply(d); emit('update:value', JSON.stringify(d)) }
function update(key: string, value: unknown) { const s = selected.value; if (!s) return; change(d => { const r = s.kind === 'baseline' ? d.release.configurationChanges?.baselines[s.group ?? 0]?.rules[s.index] : d.release[s.kind][s.index]; if (r) r[key] = value }) }
function chooseAction(action: unknown) { const definition = catalogue.value.find(d => d.action === action); const s = selected.value; if (!definition || !s) return; change(d => { const r = s.kind === 'baseline' ? d.release.configurationChanges?.baselines[s.group ?? 0]?.rules[s.index] : d.release[s.kind][s.index]; if (r) { r.action = definition.action; r.resourceType = definition.resourceType } }) }
function add() { const kind = active.value === 'platformConstraints' ? 'platformConstraints' : 'policies'; const index = document.value?.release[kind].length ?? 0; change(d => d.release[kind].push({ id: `rule-${Date.now()}-${index}`, ...(kind === 'policies' ? { scope: { kind: 'PLATFORM', id: 'platform' }, effect: 'DENY', obligations: [] } : {}), action: '', resourceType: '', condition: { kind: 'constant', value: false } })); selected.value = { kind, index } }
function remove(index: number) { const kind = active.value === 'platformConstraints' ? 'platformConstraints' : 'policies'; change(d => d.release[kind].splice(index, 1)); selected.value = undefined }
const scope = computed(() => current.value?.scope as { kind: string; id: string } | undefined)
const errors = computed(() => {
  if (!document.value || props.readonly) return ''
  const ids = new Set<string>()
  for (const row of [...document.value.release.policies, ...document.value.release.platformConstraints]) {
    if (typeof row.id !== 'string' || !row.id.trim() || ids.has(String(row.id))) return '规则标识不能为空或重复'; ids.add(String(row.id))
    if (!catalogue.value.some(d => d.action === row.action && d.resourceType === row.resourceType)) return '请选择已登记的业务能力'
    if (row.scope && (!['PLATFORM', 'TENANT'].includes(String((row.scope as Rule).kind)) || !String((row.scope as Rule).id ?? '').trim())) return '请填写完整作用域'
    if (row.effect && !['ALLOW', 'DENY'].includes(String(row.effect))) return '请选择授权结果'
    const e = conditionError(row.condition, attributesFor(row.action, catalogue.value)); if (e) return e
  }
  for (const g of baselines.value) for (const r of g.rules) { const e = conditionError(r.condition, attributesFor(r.action, catalogue.value)); if (e) return e }
  return ''
})
watch(errors, e => emit('validation', e), { immediate: true })
</script>
<template>
  <section v-if="document" class="document-editor">
    <a-tabs v-model:active-key="active" type="card"><a-tab-pane key="policies" tab="权限规则" /><a-tab-pane key="platformConstraints" tab="平台限制" /><a-tab-pane key="baselines" tab="账号基础能力" /><a-tab-pane key="operations" tab="业务操作目录" /></a-tabs>
    <a-alert v-if="errors" type="warning" :message="errors" show-icon />
    <div v-if="!readonly && ['policies', 'platformConstraints'].includes(active)" class="toolbar"><a-button :disabled="disabled" @click="add">新增规则</a-button></div>
    <a-table v-if="active === 'policies' || active === 'platformConstraints'" :data-source="rows" :columns="columns" :pagination="{ pageSize: 10 }" row-key="id" size="small">
      <template #bodyCell="{ column, record, index }">
        <template v-if="column.key === 'scope'">{{ record.scope?.kind === 'TENANT' ? `租户 ${record.scope.id}` : record.scope ? '平台' : '适用作用域' }}</template>
        <a-tag v-else-if="column.key === 'effect'" :color="record.effect === 'ALLOW' ? 'green' : 'red'">{{ record.effect === 'ALLOW' ? '允许' : '拒绝' }}</a-tag>
        <span v-else-if="column.key === 'condition'" :title="conditionSummary(record.condition)">{{ conditionSummary(record.condition) }}</span>
        <a-space v-else-if="column.key === 'operation'"><a-button type="link" :disabled="disabled" @click="selected = { kind: active === 'policies' ? 'policies' : 'platformConstraints', index: rows.indexOf(record) }">{{ readonly ? '查看' : '编辑' }}</a-button><a-popconfirm v-if="!readonly" title="删除此草稿规则？" @confirm="remove(rows.indexOf(record))"><a-button type="link" danger :disabled="disabled">删除</a-button></a-popconfirm></a-space>
      </template>
    </a-table>
    <template v-else-if="active === 'baselines'">
      <a-card v-for="(group, groupIndex) in baselines" :key="`${group.family}:${group.scopeType}`" size="small" :title="`${group.family === 'SELF_SERVICE' ? '账号自服务' : '基础导航'} · ${group.scopeType === 'PLATFORM' ? '平台' : '租户'}`">
        <template #extra><a-switch :checked="group.enabled" :disabled="readonly || disabled" checked-children="启用" un-checked-children="关闭" @change="v => change(d => { d.release.configurationChanges!.baselines[groupIndex].enabled = Boolean(v) })" /></template>
        <a-table :data-source="group.rules" :pagination="{ pageSize: 5 }" row-key="action" size="small" :columns="[{ title: '业务能力', dataIndex: 'action' }, { title: '条件', key: 'condition' }, { title: '操作', key: 'operation', width: 80 }]">
          <template #bodyCell="{ column, record, index }"><span v-if="column.key === 'condition'">{{ conditionSummary(record.condition) }}</span><a-button v-else-if="column.key === 'operation'" type="link" :disabled="disabled" @click="selected = { kind: 'baseline', group: groupIndex, index: group.rules.indexOf(record) }">{{ readonly ? '查看' : '编辑' }}</a-button></template>
        </a-table>
      </a-card><a-empty v-if="!baselines.length" description="本提案未变更账号基础能力" />
    </template>
    <a-table v-else :data-source="catalogue" row-key="action" :pagination="{ pageSize: 10 }" size="small" :columns="[{ title: '业务能力', dataIndex: 'action' }, { title: '资源类型', dataIndex: 'resourceType' }, { title: '已登记属性', key: 'attributes' }]"><template #bodyCell="{ column, record }"><span v-if="column.key === 'attributes'">{{ record.attributes.length }} 项（实现能力，只读）</span></template></a-table>
    <a-drawer :open="!!current" :width="900" :title="readonly ? '规则详情' : '规则配置'" @close="selected = undefined">
      <a-form v-if="current" layout="vertical">
        <a-form-item v-if="selected?.kind !== 'baseline'" label="规则标识"><a-input :value="String(current.id ?? '')" :disabled="readonly || disabled" @update:value="v => update('id', v)" /></a-form-item>
        <a-form-item label="业务能力"><a-select :value="String(current.action ?? '')" :options="actions" show-search option-filter-prop="label" :disabled="readonly || disabled || selected?.kind === 'baseline'" @change="chooseAction" /></a-form-item>
        <a-form-item label="资源类型"><span>{{ current.resourceType }}</span></a-form-item>
        <template v-if="selected?.kind === 'policies'">
          <a-form-item label="作用域"><a-select :value="scope?.kind" :options="[{ value: 'PLATFORM', label: '平台' }, { value: 'TENANT', label: '指定租户' }]" :disabled="readonly || disabled" @change="v => update('scope', { kind: v, id: v === 'PLATFORM' ? 'platform' : '' })" /><a-input v-if="scope?.kind === 'TENANT'" aria-label="租户标识" :value="scope.id" :disabled="readonly || disabled" @update:value="v => update('scope', { kind: 'TENANT', id: v })" /></a-form-item>
          <a-form-item label="授权结果"><a-select :value="String(current.effect ?? '')" :disabled="readonly || disabled" :options="[{ value: 'ALLOW', label: '允许' }, { value: 'DENY', label: '拒绝' }]" @change="v => update('effect', v)" /></a-form-item>
          <a-form-item label="附加执行要求"><a-select mode="tags" :value="Array.isArray(current.obligations) ? current.obligations.map(String) : []" :disabled="readonly || disabled" @change="v => update('obligations', v)" /></a-form-item>
        </template>
        <a-form-item label="适用条件"><PolicyConditionEditor :value="current.condition as Rule" :attributes="attributes" :disabled="readonly || disabled" @update:value="v => update('condition', v)" /></a-form-item>
      </a-form>
      <template #footer><a-button @click="selected = undefined">{{ readonly ? '关闭' : '返回草稿' }}</a-button></template>
    </a-drawer>
  </section>
  <a-empty v-else description="载入当前配置后，可通过表格和条件表单编辑" />
</template>
<style scoped>.document-editor { min-width: 0; display: grid; gap: 12px; }.toolbar { display: flex; justify-content: flex-end; }</style>
