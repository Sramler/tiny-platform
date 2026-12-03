<script setup lang="ts">
import { computed } from 'vue'
import { copy, defaultCondition, literal, conditionError, type Attribute, type Rule } from './policyDocument'
const props = withDefaults(defineProps<{ value: Rule; attributes: Attribute[]; disabled?: boolean; depth?: number }>(), { depth: 0 })
const emit = defineEmits<{ 'update:value': [value: Rule] }>()
const kinds = [{ value: 'constant', label: '固定结果' }, { value: 'equal', label: '属性等于指定值' }, { value: 'same', label: '两个属性相等' }, { value: 'compare', label: '整数与指定值比较' }, { value: 'compareAttributes', label: '两个整数属性比较' }, { value: 'all', label: '全部条件满足' }, { value: 'any', label: '任一条件满足' }, { value: 'not', label: '条件取反' }]
const options = computed(() => props.attributes.filter(a => !['compare', 'compareAttributes'].includes(String(props.value.kind)) || a.type === 'INTEGER').map(a => ({ value: `${a.namespace}:${a.name}`, label: `${{ SUBJECT: '操作者', RESOURCE: '目标对象', ENVIRONMENT: '环境' }[a.namespace]} · ${a.name}` })))
const children = computed(() => Array.isArray(props.value.conditions) ? props.value.conditions as Rule[] : [])
const expected = computed(() => props.value.expected as Rule | undefined)
const error = computed(() => conditionError(props.value, props.attributes))
const attrKey = (key: string) => { const a = props.value[key] as Rule | undefined; return a?.name ? `${a.namespace}:${a.name}` : undefined }
function update(key: string, value: unknown) { emit('update:value', { ...copy(props.value), [key]: value }) }
function selectAttribute(key: string, value: unknown) {
  const attr = props.attributes.find(a => `${a.namespace}:${a.name}` === value); if (!attr) return
  const next = { ...copy(props.value), [key]: { namespace: attr.namespace, name: attr.name } }
  if (key === 'attribute') next.expected = literal(attr.type)
  emit('update:value', next)
}
function child(index: number, value?: Rule) { const values = copy(children.value); if (value) values[index] = value; else values.splice(index, 1); update('conditions', values) }
</script>
<template>
  <div class="condition" :class="{ nested: depth > 0 }">
    <a-select aria-label="条件类型" :value="String(value.kind)" :options="kinds" :disabled="disabled || depth >= 24" style="width: 200px" @change="kind => emit('update:value', defaultCondition(String(kind), attributes))" />
    <template v-if="value.kind === 'constant'">
      <a-select aria-label="条件结果" :value="String(value.value)" :options="[{ value: 'true', label: '始终满足' }, { value: 'false', label: '始终不满足' }]" :disabled="disabled" style="width: 160px" @change="v => update('value', v === 'true')" />
    </template>
    <template v-else-if="['equal', 'compare'].includes(String(value.kind))">
      <a-select aria-label="条件属性" :value="attrKey('attribute')" :options="options" :disabled="disabled" show-search option-filter-prop="label" style="min-width: 240px" @change="v => selectAttribute('attribute', v)" />
      <a-select v-if="value.kind === 'compare'" aria-label="比较方式" :value="String(value.operator ?? '')" :disabled="disabled" :options="[{ value: 'LT', label: '小于' }, { value: 'LTE', label: '小于等于' }, { value: 'GT', label: '大于' }, { value: 'GTE', label: '大于等于' }]" @change="v => update('operator', v)" />
      <a-select v-if="expected?.kind === 'flag'" aria-label="比较值" :value="String(expected.value)" :disabled="disabled" :options="[{ value: 'true', label: '是' }, { value: 'false', label: '否' }]" @change="v => update('expected', { kind: 'flag', value: v === 'true' })" />
      <a-input v-else aria-label="比较值" :value="String(expected?.value ?? '')" :disabled="disabled" style="width: 220px" @update:value="v => update('expected', { kind: expected?.kind ?? 'text', value: v })" />
    </template>
    <template v-else-if="['same', 'compareAttributes'].includes(String(value.kind))">
      <a-select aria-label="左侧属性" :value="attrKey('left')" :options="options" :disabled="disabled" show-search option-filter-prop="label" style="min-width: 220px" @change="v => selectAttribute('left', v)" />
      <a-select v-if="value.kind === 'compareAttributes'" aria-label="比较方式" :value="String(value.operator ?? '')" :disabled="disabled" :options="[{ value: 'LT', label: '小于' }, { value: 'LTE', label: '小于等于' }, { value: 'GT', label: '大于' }, { value: 'GTE', label: '大于等于' }]" @change="v => update('operator', v)" />
      <span v-else>等于</span>
      <a-select aria-label="右侧属性" :value="attrKey('right')" :options="options" :disabled="disabled" show-search option-filter-prop="label" style="min-width: 220px" @change="v => selectAttribute('right', v)" />
    </template>
    <div v-else-if="value.kind === 'all' || value.kind === 'any'" class="children">
      <div v-for="(item, index) in children" :key="index" class="child">
        <PolicyConditionEditor :value="item" :attributes="attributes" :disabled="disabled" :depth="depth + 1" @update:value="v => child(index, v)" />
        <a-button v-if="!disabled" danger @click="child(index)">删行</a-button>
      </div>
      <a-button v-if="!disabled" :disabled="depth >= 23 || children.length >= 64" @click="update('conditions', [...copy(children), { kind: 'constant', value: false }])">增加条件</a-button>
    </div>
    <PolicyConditionEditor v-else-if="value.kind === 'not' && depth < 24" :value="value.condition as Rule" :attributes="attributes" :disabled="disabled" :depth="depth + 1" @update:value="v => update('condition', v)" />
    <small v-if="error && !disabled" class="error">{{ error }}</small>
  </div>
</template>
<style scoped>
.condition { display: flex; gap: 8px; align-items: center; flex-wrap: wrap; }
.nested { padding: 12px; border-left: 2px solid #e8e8e8; }
.children { flex-basis: 100%; display: grid; gap: 12px; }
.child { display: flex; align-items: flex-start; gap: 8px; }
.error { width: 100%; color: #cf1322; }
</style>
