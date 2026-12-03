<template>
  <a-alert type="warning" message="重置统一账号密码将影响其所有作用域，目标账号现有登录将失效。如配置要求二次验证，验证后需再次手动确认提交。" />
  <a-alert v-if="error" type="error" :message="error" />
  <a-alert v-if="success" type="success" message="密码已重置，目标账号需要重新登录。" />
  <a-button v-if="!view && canRead" :loading="loading" @click="load">重新读取凭据状态</a-button>
  <a-form v-if="view && canRead" :model="form" layout="vertical" @finish="submit">
    <a-form-item label="新密码" required><a-input-password v-model:value="form.password" autocomplete="new-password" :maxlength="1024" :disabled="!canWrite || saving" /></a-form-item>
    <a-form-item label="确认新密码" required><a-input-password v-model:value="form.confirm" autocomplete="new-password" :maxlength="1024" :disabled="!canWrite || saving" /></a-form-item>
    <a-checkbox v-model:checked="form.confirmed" :disabled="!canWrite || saving">确认重置该统一账号的密码，并使其现有登录失效</a-checkbox>
    <a-button type="primary" danger html-type="submit" :loading="saving" :disabled="!canWrite || saving">确认重置密码</a-button>
  </a-form>
</template>
<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { usePlatformUserPresentation } from '../usePlatformUserPresentation'
import { readPlatformPasswordReset, resetPlatformPassword, identityContext, requireIdentityContext, requireCredentialView, type CredentialView } from '@tiny-platform/identity-ui/api/nativeIdentity'
const props = defineProps<{ userId: string }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const { user } = useAuth(), presentation = usePlatformUserPresentation()
const form = reactive({ password: '', confirm: '', confirmed: false })
const view = ref<CredentialView>(), loading = ref(false), saving = ref(false), error = ref(''), success = ref(false)
let generation = 0
const exactScope = computed(() => user.value?.activeScopeType === 'PLATFORM' && user.value.activeTenantId == null && user.value.activeScopeId == null)
const canRead = computed(() => exactScope.value && String(user.value?.userId ?? user.value?.id) !== props.userId && presentation.visible('identity-password-reset') && runtimeAuthorities(user.value).includes('platform:identity:password:read'))
const canWrite = computed(() => canRead.value && runtimeAuthorities(user.value).includes('platform:identity:password:reset'))
const boundary = computed(() => JSON.stringify([props.userId, user.value?.userId ?? user.value?.id, user.value?.activeScopeType, user.value?.activeTenantId, user.value?.activeScopeId]))
const version = computed(() => user.value?.permissionsVersion)
function clear() { generation++; view.value = undefined; form.password = ''; form.confirm = ''; form.confirmed = false }
async function load() {
  clear(); error.value = ''; success.value = false
  if (!canRead.value) return
  const attempt = generation, started = identityContext(user.value); loading.value = true
  try {
    const result = await readPlatformPasswordReset(props.userId)
    if (attempt !== generation || !canRead.value) return
    requireIdentityContext(result, started); requireIdentityContext(result, identityContext(user.value)); requireCredentialView(result)
    if (result.userId !== props.userId) throw new Error('Target mismatch')
    view.value = result
  } catch { if (attempt === generation) error.value = '无法读取当前凭据状态，请核对权限后重试。' }
  finally { if (attempt === generation) loading.value = false }
}
async function submit() {
  if (!view.value || !canWrite.value || saving.value) return
  if (!form.confirmed || form.password !== form.confirm || form.password.length < 12 || form.password.length > 1024 || /[\u0000-\u001f\u007f]/.test(form.password)) { error.value = '请输入至少12位新密码、匹配的确认密码，并确认账号影响。'; return }
  const attempt = generation, target = props.userId, started = identityContext(user.value)
  try {
    requireIdentityContext(view.value, started); saving.value = true; error.value = ''
    const result = await resetPlatformPassword(target, { commandId: crypto.randomUUID(), expectedCredentialId: view.value.credentialId, expectedGeneration: view.value.generation, newPassword: form.password, confirmAccountChange: true })
    if (attempt !== generation || !canRead.value) return
    requireIdentityContext(result, identityContext(user.value))
    if (result.targetUserId !== target || result.affectedRealm !== 'GLOBAL' || result.targetRequiresRelogin !== true) throw new Error('Invalid reset receipt')
    clear(); success.value = true; emit('saved')
  } catch (failure) {
    if (attempt !== generation) return
    if (isOperationVerificationRequired(failure)) {
      error.value = '新密码和确认草稿仅保留在当前表单。完成二次验证后，请再次确认重置；不会自动提交。'
    } else {
      const status = (failure as { response?: { status?: number } }).response?.status
      clear()
      error.value = status === 403 ? '重置未确认：请核对独立重置权限并重新读取凭据状态。' : '重置结果未确认，请重新读取凭据状态；不会自动重试密码命令。'
    }
  } finally { saving.value = false }
}
watch(boundary, () => { clear(); emit('close') }, { flush: 'sync' })
watch(canRead, allowed => { if (!allowed) { clear(); emit('close') } }, { flush: 'sync' })
watch(canWrite, allowed => { if (!allowed) { form.password = ''; form.confirm = ''; form.confirmed = false } }, { flush: 'sync' })
watch(version, () => { if (canRead.value) void load() }, { flush: 'sync' })
onBeforeUnmount(clear)
void load()
</script>
