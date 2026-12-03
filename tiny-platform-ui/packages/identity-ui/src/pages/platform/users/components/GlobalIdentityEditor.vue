<template>
  <a-card v-if="canRead" title="共享身份定义">
    <a-button v-if="effectiveId && canRead" :loading="loading" @click="load">查看账号</a-button>
    <a-alert v-if="view && !canUpdate" type="info" message="当前账号信息为只读，请按现有授权查看。" :show-icon="true" />
    <a-form v-if="view && canRead" :model="definition" @finish="save">
      <a-form-item label="是否内置"><a-tag>{{ view?.builtin ? '是' : '否' }}</a-tag></a-form-item>
      <a-form-item label="用户名"><a-input v-model:value="definition.username" :maxlength="50" :disabled="saving || !fieldEditable('username')" /></a-form-item>
      <a-form-item label="用户编码"><a-input v-model:value="definition.userCode" :maxlength="64" :disabled="saving || Boolean(effectiveId)" /></a-form-item>
      <a-form-item label="启用"><a-switch :disabled="saving || !fieldEditable('enabled')" v-model:checked="definition.enabled" /></a-form-item>
      <a-form-item label="账号未过期"><a-switch :disabled="saving || !fieldEditable('accountNonExpired')" v-model:checked="definition.accountNonExpired" /></a-form-item>
      <a-form-item label="账号未锁定"><a-switch :disabled="saving || !fieldEditable('accountNonLocked')" v-model:checked="definition.accountNonLocked" /></a-form-item>
      <a-form-item label="凭据未过期"><a-switch :disabled="saving || !fieldEditable('credentialsNonExpired')" v-model:checked="definition.credentialsNonExpired" /></a-form-item>
      <a-button v-if="canUpdate" html-type="submit" :loading="saving">保存账号</a-button>
    </a-form>
  </a-card>
</template>
<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { usePlatformUserPresentation } from '../usePlatformUserPresentation'
import { readGlobalIdentity, readGlobalIdentityForEdit, writeGlobalIdentity, identityContext, requireIdentityContext,
  type GlobalIdentityView, type GlobalIdentityDefinition } from '@tiny-platform/identity-ui/api/nativeIdentity'
const props = defineProps<{ userId: string; autoLoad?: boolean }>()
const emit = defineEmits<{ saved: [view: GlobalIdentityView] }>()
const { user } = useAuth()
const view = ref<GlobalIdentityView | null>(null)
const effectiveId = computed(() => props.userId)
const definition = reactive<GlobalIdentityDefinition>({ username: '', userCode: '', enabled: true,
  accountNonExpired: true, accountNonLocked: true, credentialsNonExpired: true })
const loading = ref(false)
const saving = ref(false)
const presentation = usePlatformUserPresentation()
const authority = (action: string) => user.value?.activeScopeType === 'PLATFORM' && user.value?.activeTenantId == null && user.value?.activeScopeId == null && presentation.visible(action)
const hasUpdateEntry = computed(() => authority('identity-edit'))
const canRead = computed(() => hasUpdateEntry.value || authority('identity-view'))
const mutableFields = ['username', 'enabled', 'accountNonExpired', 'accountNonLocked', 'credentialsNonExpired']
const canUpdate = computed(() => canRead.value && hasUpdateEntry.value && !view.value?.deleted
  && ['AVAILABLE', 'CONDITIONAL'].includes(view.value?.editPresentation?.state ?? '')
  && Array.isArray(view.value?.editPresentation?.editableFields)
  && view.value!.editPresentation!.editableFields.some(field => mutableFields.includes(field)))
function fieldEditable(field: string) {
  return canUpdate.value && mutableFields.includes(field)
    && !(field === 'username' && view.value?.builtin)
    && view.value?.editPresentation?.editableFields.includes(field) === true
}
const context = computed(() => JSON.stringify([props.userId, user.value?.id, user.value?.userId,
  user.value?.activeScopeType, user.value?.activeTenantId, user.value?.activeScopeId, user.value?.permissionsVersion]))
let readSequence = 0
function clearDraft() { ++readSequence; view.value = null; Object.assign(definition, { username: '', userCode: '', enabled: true,
  accountNonExpired: true, accountNonLocked: true, credentialsNonExpired: true }) }
watch([context, canRead, hasUpdateEntry], clearDraft, { flush: 'sync' })
watch([context, canRead, () => props.autoLoad], () => { if (props.autoLoad && canRead.value) void load() }, { immediate: true })
async function load() {
  if (!effectiveId.value || !canRead.value) return
  const captured = context.value
  const sequence = ++readSequence
  loading.value = true
  view.value = null
  try {
    const started = identityContext(user.value)
    const result = await (hasUpdateEntry.value ? readGlobalIdentityForEdit(effectiveId.value) : readGlobalIdentity(effectiveId.value))
    if (captured !== context.value || sequence !== readSequence || !canRead.value) return
    requireIdentityContext(result, started)
    requireIdentityContext(result, identityContext(user.value))
    if (result.userId !== effectiveId.value || result.scopeType !== 'PLATFORM') throw new Error('身份定义目标不匹配')
    view.value = result
    Object.assign(definition, result.definition)
  } catch { if (captured === context.value && sequence === readSequence) message.error('身份定义读取失败') }
  finally { if (sequence === readSequence) loading.value = false }
}
async function save() {
  if (!view.value || !canUpdate.value || saving.value) return
  const started = identityContext(user.value)
  if (started.scopeType !== 'PLATFORM') return
  const captured = context.value
  saving.value = true
  try {
    const commandId = crypto.randomUUID()
    const updatingId = effectiveId.value
    const result = await writeGlobalIdentity(updatingId, { commandId,
      expectedRevision: requireIdentityContext(view.value, started).revision, definition: { ...definition } })
    if (captured !== context.value) return
    requireIdentityContext(result, identityContext(user.value))
    emit('saved', result)
    view.value = null
    message.success('共享身份定义已保存')
  } catch (error) {
    if (captured !== context.value) return
    if (isOperationVerificationRequired(error)) {
      message.info('账号草稿已保留。完成二次验证后，请再次确认保存。')
    } else { clearDraft(); message.error('身份命令未确认，请重新读取后重试') }
  }
  finally { saving.value = false }
}
onBeforeUnmount(clearDraft)
</script>
