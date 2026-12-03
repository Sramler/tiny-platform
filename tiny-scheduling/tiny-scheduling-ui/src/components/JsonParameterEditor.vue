<template>
  <a-form-item-rest>
  <div class="json-parameter-editor">
    <a-space style="margin-bottom: 8px">
      <a-button :type="mode === 'source' ? 'primary' : 'default'" @click="switchMode('source')">JSON 源码</a-button>
      <a-button :type="mode === 'fields' ? 'primary' : 'default'" @click="switchMode('fields')">字段编辑</a-button>
      <a-button v-if="mode === 'source'" @click="formatSource">整理格式</a-button>
    </a-space>
    <a-textarea v-if="mode === 'source'" :value="value" :rows="7" aria-label="JSON 参数源码"
      placeholder='JSON 参数，例如：{"message":"hello"}' @update:value="updateSource" />
    <template v-else>
      <div v-for="(field, index) in fields" :key="index" class="json-field">
        <a-input v-model:value="field.key" :aria-label="`字段 ${index + 1} 名称`" placeholder="字段名" @change="updateFields" />
        <a-select v-model:value="field.type" :aria-label="`字段 ${index + 1} 类型`" @change="updateFields">
          <a-select-option v-for="type in jsonTypes" :key="type" :value="type">{{ type }}</a-select-option>
        </a-select>
        <a-textarea v-model:value="field.value" :aria-label="`字段 ${index + 1} 值`" :auto-size="{ minRows: 1, maxRows: 5 }" @change="updateFields" />
        <a-button danger :aria-label="`删除字段 ${index + 1}`" @click="removeField(index)">删除</a-button>
      </div>
      <a-button @click="addField">添加字段</a-button>
      <div class="json-hint">字符串无需引号；其他类型填写 JSON 值。对象和数组保留嵌套 JSON，不会自动转换日期或大整数。</div>
    </template>
    <a-alert v-if="error" type="error" show-icon :message="error" style="margin-top: 8px" />
  </div>
  </a-form-item-rest>
</template>

<script setup lang="ts">
import { ref, watch, nextTick } from 'vue'
import { Form } from 'ant-design-vue'
import Ajv from 'ajv'
import { inspectJson, fieldsToJson, jsonTypes, type JsonField } from './jsonParameters'
const props = defineProps<{ value: string; schema?: string }>()
const formItem = Form.useInjectFormItemContext()
const emit = defineEmits<{ 'update:value': [value: string] }>()
const mode = ref<'source' | 'fields'>('source')
const fields = ref<JsonField[]>([])
const error = ref('')
let lastEmitted: string | undefined
function validateSource(source: string) {
  inspectJson(source)
  if (props.schema?.trim()) {
    const ajv = new Ajv({ allErrors: true })
    if (!ajv.validate(JSON.parse(props.schema), JSON.parse(source.trim() || '{}'))) {
      throw new Error(ajv.errorsText(ajv.errors, { separator: '；' }))
    }
  }
}
function validate(): boolean {
  try {
    validateSource(mode.value === 'fields' ? fieldsToJson(fields.value) : props.value)
    error.value = ''
    return true
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : 'JSON 参数无效'
    return false
  }
}
function publish(value: string) {
  lastEmitted = value
  emit('update:value', value)
  void nextTick(() => formItem.onFieldChange())
}
function updateSource(value: string) {
  publish(value)
  try { validateSource(value); error.value = '' } catch (cause) { error.value = (cause as Error).message }
}
function updateFields() {
  if (validate()) publish(fieldsToJson(fields.value))
}
function formatSource() {
  try { publish(fieldsToJson(inspectJson(props.value))); error.value = ''; validateSource(props.value) }
  catch (cause) { error.value = (cause as Error).message }
}
function switchMode(next: 'source' | 'fields') {
  if (next === mode.value) return
  try {
    // Schema mismatch must not prevent switching to another editor to fix it.
    if (next === 'fields') fields.value = inspectJson(props.value)
    else publish(fieldsToJson(fields.value))
    mode.value = next
    validate()
  } catch (cause) { error.value = (cause as Error).message }
}
function addField() { fields.value.push({ key: '', type: 'string', value: '' }); updateFields() }
function removeField(index: number) { fields.value.splice(index, 1); updateFields() }
watch(() => props.value, value => {
  if (value === lastEmitted) { lastEmitted = undefined; return }
  mode.value = 'source'
  error.value = ''
})
watch(() => props.schema, () => validate())
defineExpose({ validate })
</script>

<style scoped>
.json-field { display: grid; grid-template-columns: minmax(80px, 1fr) 100px minmax(100px, 2fr) 60px; gap: 6px; margin-bottom: 8px; }
.json-hint { color: #666; margin-top: 8px; font-size: 12px; }
@media (max-width: 600px) { .json-field { grid-template-columns: 1fr 1fr; } }
</style>
