<script setup lang="ts">
import { useId } from 'vue'

defineProps<{
  operation: 'join' | 'remove'
  tenantLabel: string
  memberLabels?: string[]
  pending: boolean
  error?: string
}>()
const accountId = defineModel<string>('accountId', { default: '' })
const emit = defineEmits<{ confirm: []; cancel: [] }>()
const inputId = useId()
</script>

<template>
  <a-modal :open="true" :title="operation === 'join' ? '添加已有账号' : '移出成员'"
    :ok-text="operation === 'join' ? '添加' : '移出'" cancel-text="取消"
    :confirm-loading="pending" :ok-button-props="{ danger: operation === 'remove' }"
    :closable="!pending" :mask-closable="false" @cancel="emit('cancel')" @ok="emit('confirm')">
    <p>目标租户：{{ tenantLabel }}</p>
    <a-form v-if="operation === 'join'" layout="vertical" @submit.prevent="emit('confirm')">
      <a-form-item label="账号 ID" :html-for="inputId">
        <a-input :id="inputId" v-model:value="accountId" :maxlength="19" :disabled="pending" />
      </a-form-item>
    </a-form>
    <template v-else>
      <p>确认将以下成员移出此租户？</p>
      <ul><li v-for="label in memberLabels" :key="label">{{ label }}</li></ul>
    </template>
    <a-alert v-if="error" type="error" :message="error" show-icon />
  </a-modal>
</template>
