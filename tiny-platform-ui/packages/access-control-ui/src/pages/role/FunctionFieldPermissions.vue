<template>
  <section v-if="rows.length" class="field-capabilities">
    <h4>{{ title }}</h4>
    <a-table size="small" row-key="name" :columns="columns" :data-source="rows" :pagination="false">
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'name'">{{ record.label }}</template>
        <template v-else-if="column.key === 'readable' || column.key === 'writable'">
          <a-checkbox v-if="record[column.key].length" :aria-label="`${record.label}：${column.key === 'readable' ? '读取' : '修改'}`"
            :disabled="disabled" :checked="state(record.name, column.key, record[column.key]).all"
            :indeterminate="state(record.name, column.key, record[column.key]).partial"
            @change="event => changeRecord(record, column.key, event.target.checked)" />
          <span v-else>—</span>
        </template>
      </template>
    </a-table>
    <a-button v-if="permissionIds.some(id => !drafts[id])" :disabled="disabled" @click="initialize">未配置字段均不授予</a-button>
  </section>
</template>
<script setup lang="ts">
import { computed } from 'vue'
import type { GrantConditionView } from '../../api/role'
type Fields = { readable: string[]; writable: string[] }
type Kind = keyof Fields
const props = withDefaults(defineProps<{ permissionIds: string[]; views: Record<string, GrantConditionView>; drafts: Record<string, Fields>; disabled?: boolean; title?: string }>(), { title: '字段权限' })
const emit = defineEmits<{ change: [Record<string, Fields>] }>()
const columns = [{ title: '字段', key: 'name' }, { title: '可读取', key: 'readable', width: 100 }, { title: '可修改', key: 'writable', width: 100 }]
const rows = computed(() => {
  const fields = new Map<string, { name: string; label: string; readable: string[]; writable: string[] }>()
  for (const id of props.permissionIds) {
    const view = props.views[id]
    if (!view) continue
    for (const kind of ['readable', 'writable'] as const) {
      for (const name of view[kind === 'readable' ? 'readableFields' : 'writableFields'] || []) {
        const row = fields.get(name) || { name, label: view.fieldLabels?.[name] || name, readable: [], writable: [] }
        row[kind].push(id); fields.set(name, row)
      }
    }
  }
  return [...fields.values()]
})
function state(name: string, kind: Kind, ids: string[]) {
  const count = ids.filter(id => props.drafts[id]?.[kind].includes(name)).length
  return { all: count === ids.length, partial: count > 0 && count < ids.length }
}
function initial() {
  return Object.fromEntries(props.permissionIds.map(id => [id, { readable: [...(props.drafts[id]?.readable || [])], writable: [...(props.drafts[id]?.writable || [])] }]))
}
function initialize() { if (!props.disabled) emit('change', initial()) }
function changeRecord(record: Record<string, unknown>, key: unknown, checked: boolean) {
  if (key !== 'readable' && key !== 'writable') return
  const row = rows.value.find(row => row.name === record.name)
  if (!row) return
  const kind = key, name = row.name, ids = row[kind]
  if (props.disabled) return
  const next = initial()
  for (const id of ids) next[id]![kind] = checked ? [...new Set([...next[id]![kind], name])] : next[id]![kind].filter(value => value !== name)
  emit('change', next)
}
</script>
