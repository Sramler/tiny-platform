<template>
  <a-modal :open="open" title="敏感操作二次验证" :footer="null" :mask-closable="false" @cancel="close">
    <p>本次提交尚未执行，原表单草稿会保留。验证后请返回原表单，再次确认提交。</p>
    <p>操作：{{ action }}</p>
    <a-spin v-if="loading" />
    <a-alert v-if="error" type="error" :message="error" />
    <a-button :loading="loading" @click="refreshChallenge">重新获取验证请求</a-button>
    <template v-if="challenge">
      <p v-if="remaining > 0">本次验证请求剩余 {{ remaining }} 秒。</p>
      <a-alert v-else type="warning" message="验证请求已过期，请重新获取；原表单草稿仍保留。" />
      <a-alert v-if="!challenge.availableMethods.length" type="warning" :message="challenge.unavailableReason" />
      <form v-else @submit.prevent="verify">
        <label for="operation-verification-method">验证方式</label>
        <select id="operation-verification-method" v-model="method" @change="secret = ''"><option v-for="item in challenge.availableMethods" :key="item" :value="item">{{ item === 'PASSWORD' ? '当前账号密码' : '已绑定 TOTP 动态码' }}</option></select>
        <label for="operation-verification-secret">{{ method === 'PASSWORD' ? '账号密码' : '动态码' }}</label>
        <input id="operation-verification-secret" v-model="secret" type="password" :autocomplete="method === 'PASSWORD' ? 'current-password' : 'one-time-code'" maxlength="1024" />
        <p>验证有效期 {{ challenge.maxAgeSeconds }} 秒；账号、作用域或配置变化后需重新验证。</p>
        <a-button html-type="submit" type="primary" :loading="loading" :disabled="!secret || remaining <= 0">验证</a-button>
      </form>
    </template>
  </a-modal>
</template>
<script setup lang="ts">
import { computed, ref, onMounted, onUnmounted, watch } from 'vue'
import { message } from 'ant-design-vue'
import request from '../utils/request'
import { useAuth } from '../auth/auth'
import { OPERATION_VERIFICATION_EVENT } from '../utils/operationVerification'
type Method = 'PASSWORD' | 'TOTP'
type Challenge = { nonce: string; availableMethods: Method[]; maxAgeSeconds: number; expiresAt: string; unavailableReason: string }
const root = '/self/security/operation-verification'
const open = ref(false), loading = ref(false), error = ref(''), secret = ref(''), action = ref(''), method = ref<Method>('PASSWORD'), challenge = ref<Challenge>()
let generation = 0
let timer: ReturnType<typeof setInterval> | undefined
let lastNonce: string | undefined
const now = ref(Date.now())
const remaining = computed(() => {
  const deadline = Date.parse(challenge.value?.expiresAt || '')
  return Number.isFinite(deadline) ? Math.max(0, Math.ceil((deadline - now.value) / 1000)) : 0
})
const { user } = useAuth()
async function cancelChallenge(nonce?: string) {
  if (nonce && user.value) await request.delete(root, { params: { nonce }, operationVerificationErrorsLocally: true }).catch(() => {})
}
function close() {
  cancelChallenge(lastNonce); lastNonce = undefined; generation++
  open.value = false; secret.value = ''; challenge.value = undefined; loading.value = false
}
watch(() => JSON.stringify([user.value?.userId ?? user.value?.id, user.value?.activeScopeType, user.value?.activeScopeId]), close)
async function refreshChallenge() {
  if (loading.value) return
  const current = ++generation
  const previousNonce = lastNonce; lastNonce = undefined
  secret.value = ''; challenge.value = undefined; error.value = ''; loading.value = true
  try {
    await cancelChallenge(previousNonce)
    if (current !== generation) return
    const result = await request.get<Challenge>(root, { params: { action: action.value }, operationVerificationErrorsLocally: true })
    if (current !== generation) { cancelChallenge(result.nonce); return }
    challenge.value = result; lastNonce = result.nonce; now.value = Date.now(); method.value = result.availableMethods[0] || 'PASSWORD'
  } catch (failure) {
    if (current === generation) error.value = (failure as Error).message || '无法读取验证方式'
  } finally { if (current === generation) loading.value = false }
}
function begin(event: Event) {
  if (open.value) return
  action.value = (event as CustomEvent<{ action: string }>).detail.action
  open.value = true
  void refreshChallenge()
}
async function verify() {
  // A submit may occur between countdown ticks; never send a locally expired challenge.
  now.value = Date.now()
  if (remaining.value <= 0) secret.value = ''
  if (!challenge.value || loading.value || remaining.value <= 0) return
  const current = generation; loading.value = true; error.value = ''
  const value = secret.value; secret.value = ''
  try {
    await request.post(root, { nonce: challenge.value.nonce, method: method.value, secret: value }, { operationVerificationErrorsLocally: true })
    if (current === generation) { close(); message.success('验证已完成，请返回原表单再次确认提交') }
  } catch (failure) {
    if (current === generation) { challenge.value = undefined; error.value = `${(failure as Error).message || '验证失败'}。请重新获取验证请求；原表单草稿仍保留。` }
  } finally { if (current === generation) loading.value = false }
}
onMounted(() => { window.addEventListener(OPERATION_VERIFICATION_EVENT, begin); timer = setInterval(() => { now.value = Date.now(); if (challenge.value && remaining.value <= 0) secret.value = '' }, 1000) })
onUnmounted(() => { if (timer) clearInterval(timer); close(); window.removeEventListener(OPERATION_VERIFICATION_EVENT, begin) })
</script>
<style scoped>
label, select, input { display: block; width: 100%; margin: 8px 0; } input, select { padding: 8px; }
</style>
