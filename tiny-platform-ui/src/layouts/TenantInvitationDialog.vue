<script setup lang="ts">
import { ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { identityContext, requireIdentityContext } from '@tiny-platform/identity-ui/api/nativeIdentity'
import { acceptTenantMembershipInvitation } from '@tiny-platform/identity-ui/api/tenantMembership'

const open = defineModel<boolean>('open', { required: true })
const { user } = useAuth()
const invitationId = ref('')
const pending = ref(false)
const errorMessage = ref('')

watch(open, (visible) => {
  if (visible) {
    invitationId.value = ''
    errorMessage.value = ''
  }
})

async function accept() {
  if (!open.value || pending.value || user.value?.activeScopeType !== 'TENANT') return
  pending.value = true
  errorMessage.value = ''
  let context: ReturnType<typeof identityContext> | undefined
  try {
    context = identityContext(user.value)
    await acceptTenantMembershipInvitation(invitationId.value.trim())
    requireIdentityContext(context, identityContext(user.value))
    open.value = false
    message.success('已接受租户邀请')
  } catch (error) {
    try {
      if (context) requireIdentityContext(context, identityContext(user.value))
    } catch {
      open.value = false
      return
    }
    errorMessage.value = error instanceof Error ? error.message : '接受租户邀请失败'
  } finally {
    pending.value = false
  }
}
</script>

<template>
  <a-modal v-model:open="open" title="接受租户邀请" ok-text="接受" cancel-text="取消"
    :confirm-loading="pending" :closable="!pending" :mask-closable="false"
    :cancel-button-props="{ disabled: pending }" :keyboard="!pending" @ok="accept">
    <a-form layout="vertical" @submit.prevent="accept">
      <a-form-item label="邀请编号" html-for="tenant-invitation-code">
        <a-input id="tenant-invitation-code" v-model:value="invitationId" :maxlength="36" :disabled="pending" />
      </a-form-item>
      <a-alert v-if="errorMessage" type="error" :message="errorMessage" show-icon />
    </a-form>
  </a-modal>
</template>
