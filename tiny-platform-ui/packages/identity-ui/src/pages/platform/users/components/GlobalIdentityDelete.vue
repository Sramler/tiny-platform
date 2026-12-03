<template>
  <a-card title="删除统一账号">
    <a-alert type="warning" show-icon message="删除后所有作用域均无法登录，已有会话失效。账号名和历史关联保留，不能通过启用账号恢复。" />
    <a-button :loading="loading" @click="load">读取删除目标</a-button>
    <template v-if="view">
      <p>账号：{{ view.definition.username }}（{{ view.userId }}）</p>
      <p>请输入上述完整账号名以确认删除。</p>
      <a-input v-model:value="confirmation" :disabled="saving" autocomplete="off" />
      <a-button danger :disabled="saving || !ready" :loading="saving" @click="remove">确认删除统一账号</a-button>
    </template>
  </a-card>
</template>
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeUserId } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { usePlatformUserPresentation } from '../usePlatformUserPresentation'
import { readGlobalIdentity, deleteGlobalIdentity, identityContext, requireIdentityContext, type GlobalIdentityView } from '@tiny-platform/identity-ui/api/nativeIdentity'
const props = defineProps<{ userId: string }>()
const emit = defineEmits<{ deleted: [] }>()
const { user } = useAuth()
const presentation = usePlatformUserPresentation()
const view = ref<GlobalIdentityView | null>(null)
const confirmation = ref('')
const loading = ref(false)
const saving = ref(false)
const allowed = computed(() => user.value?.activeScopeType === 'PLATFORM' && user.value?.activeTenantId == null && user.value?.activeScopeId == null && presentation.visible('identity-delete') && String(runtimeUserId(user.value)) !== props.userId)
const context = computed(() => JSON.stringify([props.userId, user.value?.id, user.value?.userId, user.value?.activeScopeType, user.value?.activeTenantId, user.value?.activeScopeId, user.value?.permissionsVersion, allowed.value]))
const ready = computed(() => allowed.value && view.value && !view.value.builtin && !view.value.deleted && confirmation.value === view.value.definition.username)
watch(context, () => { view.value = null; confirmation.value = '' }, { flush: 'sync' })
async function load() {
  if (!allowed.value) return
  const captured = context.value
  const started = identityContext(user.value)
  loading.value = true; view.value = null; confirmation.value = ''
  try {
    const result = await readGlobalIdentity(props.userId)
    if (captured !== context.value) return
    requireIdentityContext(result, started)
    requireIdentityContext(result, identityContext(user.value))
    if (result.userId !== props.userId || result.builtin || result.deleted) throw new Error('不可删除')
    view.value = result
  } catch { message.error('无法读取可删除的账号') }
  finally { loading.value = false }
}
async function remove() {
  if (!ready.value || !view.value || saving.value) return
  const captured = context.value
  const target = props.userId
  const started = identityContext(user.value)
  const revision = requireIdentityContext(view.value, started).revision
  saving.value = true
  try {
    const result = await deleteGlobalIdentity(target, { commandId: crypto.randomUUID(), expectedRevision: revision })
    if (captured !== context.value) return
    requireIdentityContext(result, started)
    requireIdentityContext(result, identityContext(user.value))
    if (result.userId !== target || result.deleted !== true) throw new Error('删除结果不匹配')
    view.value = null; confirmation.value = ''
    message.success('统一账号已删除'); emit('deleted')
  } catch (error: unknown) {
    if (captured !== context.value) return
    if (isOperationVerificationRequired(error)) {
      message.info('删除目标与确认内容已保留。完成二次验证后，请再次确认删除。')
    } else {
      view.value = null; confirmation.value = ''
      message.error('删除结果未确认，请重新读取目标；不会自动重试。')
    }
  } finally { saving.value = false }
}
onBeforeUnmount(() => { view.value = null; confirmation.value = '' })
</script>
