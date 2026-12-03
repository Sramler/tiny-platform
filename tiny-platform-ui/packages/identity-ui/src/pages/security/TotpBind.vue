<template>
  <main class="page">
    <section class="card">
      <div class="eyebrow">账号安全</div><h1>设置两步验证</h1>
      <p>为当前账号添加验证器，登录时使用动态验证码保护账号。</p>
      <p v-if="canSkip" class="hint">建议开启两步验证。当前允许暂不设置，之后可在安全设置中开启。</p>
      <button v-if="canSkip" data-testid="skip" :disabled="busy" @click="skipOptional">暂不设置，继续访问</button>
      <p class="hint">两步验证保护此账号，在平台和各租户中使用同一个验证器；业务权限仍按当前身份和作用域判断。</p>
      <p v-if="view" data-testid="credential-state">{{ credentialLabel }} · {{ enrollmentLabel }}</p>
      <p v-if="errorText" class="error-message" role="alert">{{ errorText }}</p>
      <p v-if="loading">正在读取当前设置…</p>
      <div class="actions"><button class="primary" data-testid="setup" :disabled="busy || !view || !!otpauthUri" @click="setup">{{ writing ? '正在处理…' : view?.enrollment.state === 'PENDING' ? '继续绑定，显示二维码' : '生成绑定二维码' }}</button><button data-testid="refresh" :disabled="busy" @click="loadView">刷新状态</button></div>
      <p v-if="!otpauthUri" class="hint">点击生成二维码，然后用验证器应用扫码，输入 6 位验证码完成绑定。</p>
      <div v-if="otpauthUri" class="enrollment" data-testid="enrollment">
        <p>绑定账号：{{ user?.username }}</p>
        <a-qrcode :value="otpauthUri" :size="192" />
        <div v-if="manualSetup" class="manual-setup" data-testid="manual-setup">
          <p><strong>无法扫码？手动输入以下信息</strong></p>
          <dl>
            <dt>服务名称</dt><dd>{{ manualSetup.issuer }}</dd>
            <dt>账号标识</dt><dd>{{ manualSetup.account }}</dd>
            <dt>设置密钥</dt><dd><code data-testid="setup-secret">{{ manualSetup.secret }}</code></dd>
            <dt>类型</dt><dd>基于时间（TOTP），{{ manualSetup.digits }} 位，每 {{ manualSetup.period }} 秒更新</dd>
          </dl>
          <button type="button" data-testid="copy-secret" @click="copySecret">复制设置密钥</button>
          <p role="status" aria-live="polite">{{ copyStatus }}</p>
          <p class="hint">设置密钥与二维码等效，请勿分享。填入验证器后，将生成的验证码输入下方。</p>
        </div>
        <p class="hint">iPhone：使用相机扫码后，在“密码”App 中选择或新建对应网站的账号，将验证码关联到该账号。扫码不会自动填写网站用户名；完成后将 App 中的 6 位验证码填在下方。</p>
        <p>请在 {{ expiryLabel }} 前完成验证。绑定成功后需重新登录。</p>
        <form @submit.prevent="activate">
          <label for="totp-code">验证器中的 6 位验证码</label>
          <input id="totp-code" v-model="totpCode" inputmode="numeric" autocomplete="one-time-code" maxlength="6" />
          <button class="primary" data-testid="activate" type="submit" :disabled="busy || !/^\d{6}$/.test(totpCode)">验证并完成绑定</button>
        </form>
      </div>
      <div class="footer"><button class="link" @click="router.replace('/profile/setting')">返回安全设置</button><button class="link" data-testid="login" :disabled="busy" @click="relogin">重新登录</button></div>
    </section>
  </main>
</template>

<script setup lang="ts">
import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { QRCode as AQrcode, message } from 'ant-design-vue'
import { useRouter, useRoute } from 'vue-router'
import { getSecurityStatus } from '@tiny-platform/identity-ui/api/security'
import { dismissOptionalMfaReminder } from '@tiny-platform/identity-ui/api/optionalMfaReminder'
import { sanitizeInternalRedirect } from '@tiny-platform/ui-infrastructure/utils/redirect'
import { useAuth, resetSessionPrincipal, ensureAuthInitialized } from '@tiny-platform/ui-infrastructure/auth/auth'
import { readSelfTotp, setupSelfTotp, activateSelfTotp, identityContext, requireIdentityContext,
  type IdentityContext, type TotpView } from '@tiny-platform/identity-ui/api/nativeIdentity'

const { user } = useAuth()
const router = useRouter()
const route = useRoute()
const canSkip = ref(false)
async function refreshMode() {
  canSkip.value = false
  const captured = context.value
  if (!captured) return
  try {
    const status = await getSecurityStatus()
    if (JSON.stringify(captured) !== JSON.stringify(context.value)) return
    canSkip.value = status.forceMfa === false && status.disableMfa === false && status.totpActivated === false && status.requireTotp === false
  } catch { /* Unknown security state never enables skipping. */ }
}
async function skipOptional() {
  await refreshMode()
  if (!canSkip.value) return
  clearPending()
  dismissOptionalMfaReminder()
  const target = sanitizeInternalRedirect(typeof route.query.redirect === 'string' ? route.query.redirect : '/', '/')
  await router.replace({ path: '/bootstrap', query: { redirect: target.startsWith('/self/security/') || target.startsWith('/bootstrap') ? '/' : target } })
}
const view = ref<TotpView | null>(null)
const otpauthUri = ref('')
const copyStatus = ref('')
const manualSetup = computed(() => {
  if (!otpauthUri.value) return null
  const uri = new URL(otpauthUri.value)
  const label = decodeURIComponent(uri.pathname.slice(1))
  return { issuer: uri.searchParams.get('issuer') ?? 'TinyPlatform',
    account: label.includes(':') ? label.slice(label.indexOf(':') + 1) : label,
    secret: uri.searchParams.get('secret') ?? '',
    digits: uri.searchParams.get('digits') ?? '6', period: uri.searchParams.get('period') ?? '30' }
})
async function copySecret() {
  const original = otpauthUri.value
  if (!manualSetup.value) return
  try {
    await navigator.clipboard.writeText(manualSetup.value.secret)
    if (original === otpauthUri.value) copyStatus.value = '设置密钥已复制'
  } catch {
    if (original === otpauthUri.value) copyStatus.value = '复制失败，请手动选择密钥复制'
  }
}
const totpCode = ref('')
const errorText = ref('')
const loading = ref(false)
const writing = ref(false)
const busy = computed(() => loading.value || writing.value)
const credentialLabel = computed(() => ({ ABSENT: '尚未绑定验证器', ACTIVE: '验证器已启用', DISABLED: '验证器尚未启用', EXPIRED: '验证器已过期' }[view.value?.credential.state ?? 'ABSENT']))
const enrollmentLabel = computed(() => ({ ABSENT: '尚未开始设置', PENDING: '等待扫码验证', EXPIRED: '二维码已过期，请重新生成', ACTIVATED: '绑定已完成', CANCELLED: '本次设置已取消' }[view.value?.enrollment.state ?? 'ABSENT']))
const expiryLabel = computed(() => view.value?.enrollment.expiresAt ? new Date(view.value.enrollment.expiresAt).toLocaleString('zh-CN', { hour12: false }) : '')
let epoch = 0
let expiryTimer: ReturnType<typeof setTimeout> | undefined
let setupIntent: { key: string; commandId: string } | null = null
let activationIntent: { key: string; commandId: string } | null = null
const context = computed(() => {
  try { return identityContext(user.value) } catch { return null }
})

function clearPending() {
  copyStatus.value = ''
  otpauthUri.value = ''
  totpCode.value = ''
  if (expiryTimer !== undefined) clearTimeout(expiryTimer)
  expiryTimer = undefined
}
function current(): IdentityContext {
  if (!context.value) throw new Error('请重新登录验证当前身份')
  return context.value
}
function admitted<T extends IdentityContext>(result: T, captured: IdentityContext) {
  requireIdentityContext(result, captured)
  return requireIdentityContext(result, current())
}
function commandId(intent: { key: string; commandId: string } | null, key: string) {
  return intent?.key === key ? intent : { key, commandId: crypto.randomUUID() }
}
async function loadView() {
  canSkip.value = false
  const operation = ++epoch
  clearPending()
  view.value = null
  setupIntent = null
  activationIntent = null
  errorText.value = ''
  if (!context.value) { errorText.value = '请重新登录验证当前身份'; return }
  const captured = current()
  loading.value = true
  try {
    const result = admitted(await readSelfTotp(), captured)
    if (operation !== epoch) return
    view.value = result
    await refreshMode()
  } catch {
    if (operation === epoch) errorText.value = '无法读取当前 TOTP 设置，请重新读取或重新登录验证身份'
  } finally { if (operation === epoch) loading.value = false }
}
async function setup() {
  if (busy.value || !view.value) return
  const captured = current(), original = admitted(view.value, captured), operation = epoch
  const closure = { expectedCredentialGeneration: original.credential.generation,
    expectedEnrollmentId: original.enrollment.enrollmentId,
    expectedEnrollmentRevision: original.enrollment.revision }
  setupIntent = commandId(setupIntent, JSON.stringify({ captured, closure }))
  writing.value = true
  errorText.value = ''
  try {
    const result = admitted(await setupSelfTotp({ commandId: setupIntent.commandId, ...closure }), captured)
    if (operation !== epoch) return
    const uri = new URL(result.otpauthUri)
    const expiresAt = Date.parse(result.view.enrollment.expiresAt ?? '')
    if (uri.protocol !== 'otpauth:' || uri.hostname !== 'totp' || !uri.searchParams.get('secret')
      || result.view.enrollment.state !== 'PENDING' || !Number.isFinite(expiresAt) || expiresAt <= Date.now()) {
      throw new Error('Invalid pending native enrollment')
    }
    view.value = { ...captured, ...result.view }
    otpauthUri.value = result.otpauthUri
    expiryTimer = setTimeout(() => {
      clearPending()
      errorText.value = '二维码设置已过期，请重新读取后设置'
    }, Math.min(expiresAt - Date.now(), 2_147_483_647))
  } catch (error: any) {
    if (operation === epoch) {
      if (isOperationVerificationRequired(error)) {
        errorText.value = '请完成二次验证后，再次点击生成绑定二维码。'
      } else {
        clearPending()
        errorText.value = error?.response?.status === 409 ? '绑定状态已变化，请刷新状态后继续绑定。'
          : '无法设置两步验证，请刷新状态后重试'
      }
    }
  } finally { if (operation === epoch) writing.value = false }
}
async function activate() {
  if (busy.value || !view.value || !otpauthUri.value || !/^\d{6}$/.test(totpCode.value)) return
  const captured = current(), original = admitted(view.value, captured), operation = epoch
  if (!original.enrollment.enrollmentId) return
  const closure = { expectedEnrollmentRevision: original.enrollment.revision,
    expectedCredentialGeneration: original.enrollment.baseCredentialGeneration, totpCode: totpCode.value }
  activationIntent = commandId(activationIntent, JSON.stringify({ captured, enrollment: original.enrollment.enrollmentId, closure }))
  writing.value = true
  errorText.value = ''
  try {
    const result = admitted(await activateSelfTotp(original.enrollment.enrollmentId,
      { commandId: activationIntent.commandId, ...closure }), captured)
    if (operation !== epoch) return
    if (result.requiresRelogin !== true) throw new Error('Native activation relogin required')
    clearPending()
    view.value = null
    message.success('两步验证绑定成功，请重新登录')
    resetSessionPrincipal()
    await returnToLogin()
  } catch (error: any) {
    if (operation === epoch) {
      if (isOperationVerificationRequired(error)) {
        errorText.value = '请完成二次验证后，再次确认激活；当前二维码及输入已保留。'
      } else if (error?.response?.status === 422 && error?.response?.data?.code === 'TOTP_ENROLLMENT_CODE_REJECTED') {
        totpCode.value = ''
        errorText.value = '验证码未通过或尝试次数受限。请使用当前二维码对应的验证器，核对手机时间后输入新的验证码；多次失败请稍后重试。'
      } else { clearPending(); errorText.value = '激活未确认，请重新读取当前设置；不要重复使用旧二维码' }
    }
  } finally { if (operation === epoch) writing.value = false }
}
async function relogin() {
  ++epoch
  clearPending()
  view.value = null
  resetSessionPrincipal()
  await returnToLogin()
}
async function returnToLogin() {
  const target = sanitizeInternalRedirect(typeof route.query.redirect === 'string' ? route.query.redirect : '/', '/')
  await router.replace({ path: '/login', query: {
    redirect: target.startsWith('/self/security/') || target.startsWith('/bootstrap') ? '/' : target,
  } })
}
watch(() => JSON.stringify(context.value), () => {
  ++epoch
  loading.value = false
  writing.value = false
  void loadView()
}, { immediate: true })
onMounted(() => { if (!context.value) void ensureAuthInitialized() })
onBeforeUnmount(() => { ++epoch; clearPending() })
</script>

<style scoped>
.page{min-height:100vh;box-sizing:border-box;display:flex;justify-content:center;align-items:center;padding:32px 20px;background:#f5f7fa;font-family:inherit}
.card{width:100%;max-width:480px;box-sizing:border-box;background:#fff;padding:36px;border:1px solid #e8edf3;border-radius:16px;color:#1f2937;box-shadow:0 8px 32px #1d355708}
.eyebrow{font-size:13px;color:#1677ff;font-weight:600;margin-bottom:10px}
h1{font-size:26px;line-height:1.4;margin:0 0 14px;font-weight:600}
p{font-size:14px;line-height:1.75;color:#596579;margin:12px 0}
.actions{display:flex;gap:12px;margin-top:24px;flex-wrap:wrap}
button{font:inherit;font-size:14px;border:1px solid #d9dfe7;background:#fff;color:#344054;border-radius:6px;padding:9px 16px;cursor:pointer;transition:background .15s}
button:hover:not(:disabled){border-color:#1677ff;color:#1677ff}
button.primary{background:#1677ff;border-color:#1677ff;color:#fff}
button.primary:hover:not(:disabled){background:#4096ff;color:#fff}
button:disabled{opacity:.5;cursor:not-allowed}
button:focus-visible,input:focus-visible{outline:2px solid #1677ff;outline-offset:3px}
input{display:block;box-sizing:border-box;margin:8px 0 16px;padding:10px 12px;width:100%;border:1px solid #d9dfe7;border-radius:6px;font:inherit;letter-spacing:6px}
label{font-size:14px}.hint{font-size:13px;color:#7b8493}
.warning{background:#fffbe6;border:1px solid #ffe58f;border-radius:8px;padding:12px;color:#805c16}
.error-message{background:#fff2f0;border:1px solid #ffccc7;border-radius:8px;padding:12px;color:#a32121}
.enrollment{margin-top:24px;padding-top:20px;border-top:1px solid #edf0f5}
.manual-setup{margin-top:16px;padding:14px;background:#f7f9fc;border-radius:8px;font-size:13px}
dl{margin:12px 0}dt{color:#596579;margin-top:10px}dd{margin:4px 0;overflow-wrap:anywhere}code{font-family:monospace;user-select:all;letter-spacing:1px}
.footer{display:flex;justify-content:space-between;gap:12px;margin-top:24px;padding-top:16px;border-top:1px solid #edf0f5}
button.link{padding:4px 0;border:0;background:none;color:#1677ff;font-size:13px}
@media(max-width:480px){.page{padding:16px}.card{padding:24px}.actions{gap:8px}}
</style>
