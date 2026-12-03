<template>
  <a-modal v-model:open="visible" title="分配角色" @ok="handleOk" @cancel="handleCancel">
    <p>仅变更当前租户的直接角色分配；未显示的分配保持不变。</p>
    <a-input-search placeholder="输入完整角色编码查询候选" @search="value => emit('search', String(value))" />
    <a-transfer
      v-model:target-keys="localRoleIds"
      :data-source="allRoles"
      :titles="['可选角色', '已分配角色']"
      :render="renderRoleItem"
      :list-style="{ width: '200px', height: '300px' }"
    />
  </a-modal>
</template>

<script setup lang="ts">
import { computed } from 'vue'
const props = defineProps({
  modelValue: { type: Array as () => string[], default: () => [] },
  allRoles: { type: Array as () => { key: string, name: string, code: string }[], default: () => [] },
  open: Boolean,

})
const emit = defineEmits(['update:modelValue', 'update:open', 'search', 'submit'])

// The parent owns the draft. Mirrored cloning watches recursively re-emitted every update.
const visible = computed({ get: () => props.open, set: value => emit('update:open', value) })
const localRoleIds = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })

function renderRoleItem(item: Record<string, unknown>) {
  return `${String(item.name ?? '')}（${String(item.code ?? '')}）`
}

function handleOk() {
  emit('submit', localRoleIds.value)
}
function handleCancel() {
  visible.value = false
}
</script>

<style scoped>
.scope-form {
  margin-bottom: 12px;
}
</style>
