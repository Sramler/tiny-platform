<template>
  <section class="http-operation-verification" aria-label="接口业务操作二次验证配置">
    <p>配置按当前作用域的业务操作生效，所有关联该动作的按钮和接口共享；不改变业务权限。</p>
    <dl><dt>接口</dt><dd>{{ endpoint.title || endpoint.name }} · {{ endpoint.method }} {{ endpoint.uri }}</dd></dl>
    <p v-if="!entries.length" role="status">当前接口没有当前作用域可配置的已登记业务操作。</p>
    <label v-else-if="entries.length > 1">选择业务操作
      <select :value="selectedAction" @change="choose"><option v-for="entry in entries" :key="entry.action" :value="entry.action">{{ entry.action }}</option></select>
    </label>
    <p v-if="selected">{{ selected.scope === 'PLATFORM' ? '平台' : '租户' }} · {{ selected.action }}</p>
    <OperationVerificationEditor v-if="selected" :key="`${endpoint.id}:${selected.scope}:${selected.action}`" :api-endpoint-id="Number(endpoint.id)" :action="selected.action" :scope="selected.scope" :auto-load="true" />
  </section>
</template>
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import type { CarrierItem, OperationResourceAttributes } from '../../api/carrier'
import { confirmVerificationDraftLeaveInApp } from '../../composables/operationVerificationDraftLeave'
import OperationVerificationEditor from './OperationVerificationEditor.vue'
const props = defineProps<{ endpoint: CarrierItem }>()
const { user } = useAuth()
const entries = computed(() => {
  const attributes = props.endpoint.httpResource
  if (attributes?.status !== 'REGISTERED' || !attributes.attributesAvailable) return []
  const result = new Map<string, { scope: string; action: string }>()
  const append = (scope: string, operation?: OperationResourceAttributes | null) => {
    if (scope !== user.value?.activeScopeType || operation?.status !== 'REGISTERED' || !operation.action) return
    result.set(operation.action, { scope, action: operation.action })
  }
  for (const variant of attributes.variants || []) {
    for (const operations of variant.executionCommands?.length ? variant.executionCommands : [variant]) {
      if (variant.scope !== 'PLATFORM') append('TENANT', operations.tenantOperation)
      if (variant.scope !== 'TENANT') append('PLATFORM', operations.platformOperation)
    }
  }
  return [...result.values()]
})
const selectedAction = ref('')
const selected = computed(() => entries.value.find(entry => entry.action === selectedAction.value))
watch(() => JSON.stringify([props.endpoint.id, user.value?.activeScopeType, entries.value.map(entry => entry.action)]), () => {
  if (!entries.value.some(entry => entry.action === selectedAction.value)) selectedAction.value = entries.value[0]?.action || ''
}, { immediate: true })
const selectionContext = computed(() => JSON.stringify([props.endpoint.id, user.value, entries.value]))
let selectionAttempt = 0, active = true
watch(selectionContext, () => { selectionAttempt++ }, { flush: 'sync' })
onBeforeUnmount(() => { active = false; selectionAttempt++ })
async function choose(event: Event) {
  const element = event.target as HTMLSelectElement
  const desired = element.value, previous = selectedAction.value, context = selectionContext.value, attempt = ++selectionAttempt
  element.value = previous
  if (desired === previous || !entries.value.some(entry => entry.action === desired)) return
  const confirmed = await confirmVerificationDraftLeaveInApp()
  if (!active || attempt !== selectionAttempt || context !== selectionContext.value || previous !== selectedAction.value) return
  if (confirmed && entries.value.some(entry => entry.action === desired)) selectedAction.value = desired
  element.value = selectedAction.value
}

</script>
<style scoped>
.http-operation-verification { color: var(--text-color, #262626); }
p { line-height: 1.6; overflow-wrap: anywhere; }
dt { color: #595959; } dd { margin: 6px 0 20px; overflow-wrap: anywhere; }
label { display: flex; flex-direction: column; gap: 8px; margin: 16px 0; }
select { width: 100%; padding: 8px; color: var(--text-color, #262626); background: #fff; border: 1px solid #d9d9d9; border-radius: 6px; }
</style>
