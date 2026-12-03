<template>
  <section v-if="inScope" class="verification-editor" aria-label="业务操作二次验证配置">
    <p v-if="autoLoad && loading" role="status">正在加载二次验证配置…</p>
    <a-button v-if="!autoLoad || error" size="small" :loading="loading" :disabled="loading || !canRead" @click="refresh">{{ autoLoad ? '重试加载配置' : '读取二次验证配置' }}</a-button>
    <a-alert v-if="error" type="error" :message="error" />
    <a-alert v-if="notice" type="info" :message="notice" />
    <a-alert v-if="restored" type="info" message="已恢复本次页面会话中的未保存草稿；请核对服务端最新配置后再提交。" />
    <section v-if="canRead && conflict" aria-label="配置版本冲突">
      <p>{{ restored ? '未保存草稿已恢复，保存前需要核对当前服务端配置。' : '配置版本或权限上下文已变化，当前草稿保留。' }}{{ latest ? '已读取最新配置，请比较并明确确认后再提交。' : '请先读取最新配置并对比。' }}</p>
      <a-button v-if="!latest" :disabled="loading" @click="readLatest">读取最新配置并对比</a-button>
      <template v-if="latest"><pre>{{ latest }}</pre><a-button :disabled="loading" @click="rebase">保留草稿，使用最新修订号</a-button></template>
    </section>
    <form v-if="canRead && draft" @submit.prevent="save">
      <p>配置属于当前作用域的 {{ action }}，所有关联按钮和接口共享。验证完成后仍按当前业务权限和目标状态执行操作。</p>
      <aside v-if="draft.mandatoryChecks?.length" aria-label="操作协议说明"><strong>操作执行时还会检查</strong><ul><li v-for="check in draft.mandatoryChecks" :key="check">{{ check }}</li></ul><p>这些是操作本身的权限、凭据或数据一致性校验，与是否启用二次验证分别处理。</p></aside>
      <label><input v-model="draft.required" type="checkbox" :disabled="!canChange || loading" role="switch" />启用二次验证</label>
      <p role="status">当前配置状态：{{ draft.required ? '已启用' : '未启用' }}</p>
      <p v-if="!draft.required">验证方式和有效期尚不生效；未配置的项目保持为空，系统不会预选。保存关闭状态时将清空验证方式和有效期。</p>
        <fieldset><legend>可接受方式（满足任一项）</legend><label><input v-model="draft.methods" type="checkbox" :disabled="!canChange || loading" value="PASSWORD" />账号密码</label><label><input v-model="draft.methods" type="checkbox" :disabled="!canChange || loading" value="TOTP" />已绑定 TOTP</label></fieldset>
        <label>有效期（秒，30–1800）<input v-model="maxAgeInput" type="number" :disabled="!canChange || loading" :min="draft.required ? 30 : undefined" max="1800" :required="draft.required" placeholder="未配置" /></label>
        <p>执行时结合用户认证类型及已绑定因子选择；没有可用方式时拒绝操作。</p>
      <div class="verification-actions"><a-button v-if="canChange" html-type="submit" type="primary" :loading="loading" :disabled="loading || conflict || !readReady">确认保存二次验证配置</a-button></div>
      <p v-if="!canChange">当前仅可读取配置；保存沿用已有 API 访问要求变更的展示与业务授权，不会自动增加入口。</p>
      <p>保存需现有 API 访问要求变更权限；验证完成后需再次手动保存，草稿不会自动提交。</p>
    </form>
  </section>
</template>
<script setup lang="ts">
import { computed, inject, onBeforeUnmount, onMounted, ref, toRaw, watch } from 'vue'
import { rememberVerificationDraft, recallVerificationDraft, registerVerificationDraftGuard } from '../../composables/operationVerificationDrafts'
import { message } from 'ant-design-vue'
import { resourcePresentationKey } from '../../composables/resourcePresentation'
import { useCarrierAuthorization } from '../../composables/useCarrierAuthorization'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { getOperationVerification, saveOperationVerification, type OperationVerificationRequirement } from '../../api/carrier'
const props = defineProps<{ apiEndpointId: number; action: string; scope: string; autoLoad?: boolean }>()
const { user } = useAuth()
const inScope = computed(() => user.value?.activeScopeType === props.scope)
const authorization = useCarrierAuthorization()
const visible = inject(resourcePresentationKey, () => false)
const canRead = computed(() => { void authorization.context.value; return inScope.value && authorization.allows('API_ENDPOINT', 'list') })
const canChange = computed(() => inScope.value && visible('api-endpoint-operation-verification-change') && authorization.allows('API_ENDPOINT', 'requirements:change'))
const notice = ref('')
const loading = ref(false), error = ref(''), draft = ref<OperationVerificationRequirement>()
const maxAgeInput = computed({ get: () => draft.value?.maxAgeSeconds || '', set: (value: string | number) => { if (draft.value) draft.value.maxAgeSeconds = Number(value) } })
const baseline = ref(''), latest = ref<OperationVerificationRequirement>(), conflict = ref(false), restored = ref(false), readReady = ref(false)
const serialize = (value?: OperationVerificationRequirement) => JSON.stringify(value && { required: value.required, methods: [...value.methods].sort(), maxAgeSeconds: value.maxAgeSeconds })
const dirty = computed(() => !!draft.value && serialize(draft.value) !== baseline.value)
const identity = computed(() => JSON.stringify([user.value?.userId ?? user.value?.id, user.value?.activeScopeType, user.value?.activeTenantId, user.value?.activeScopeId]))
const draftKey = computed(() => JSON.stringify([identity.value, props.apiEndpointId, props.action]))
let generation = 0, previousKey = draftKey.value
function retain(key = draftKey.value) { rememberVerificationDraft(key, dirty.value && draft.value ? { draft: toRaw(draft.value), baseline: baseline.value } : undefined) }
function reset() {
  generation++; loading.value = false; error.value = ''; notice.value = ''; latest.value = undefined; conflict.value = false; readReady.value = false
  const saved = recallVerificationDraft(draftKey.value)
  draft.value = saved?.draft; baseline.value = saved?.baseline ?? ''; restored.value = !!saved
  if (saved) conflict.value = true
}
watch(draftKey, () => { retain(previousKey); previousKey = draftKey.value; reset(); if (props.autoLoad) void refresh() }, { flush: 'sync' })
// Authorization version changes invalidate pending responses and require a fresh read.
watch(authorization.context, () => { generation++; loading.value = false; readReady.value = false; if (draft.value) { conflict.value = true; latest.value = undefined; error.value = '权限上下文已变化，请读取最新配置后重新确认。' } }, { flush: 'sync' })
const validRead = () => authorization.capture('API_ENDPOINT', 'list')
function copy(value: OperationVerificationRequirement) { return { ...value, methods: [...value.methods] } }
async function refresh() {
  if (props.autoLoad && draft.value && (dirty.value || conflict.value)) return readLatest()
  return load()
}
async function load() {
  if (loading.value || !canRead.value) return
  if (dirty.value && !window.confirm('重新读取会替换当前草稿，是否继续？')) return
  const current = generation, valid = validRead()
  if (!valid()) return
  loading.value = true; error.value = ''; notice.value = ''
  try { const result = await getOperationVerification(props.apiEndpointId, props.action); if (current !== generation || !valid()) return; draft.value = copy(result); baseline.value = serialize(result); conflict.value = false; latest.value = undefined; restored.value = false; readReady.value = true; rememberVerificationDraft(draftKey.value) }
  catch (failure) { if (current !== generation || !valid()) return; error.value = (failure as Error).message || '读取失败' }
  finally { if (current === generation) loading.value = false }
}
async function readLatest() {
  if (loading.value || !canRead.value) return
  const current = generation, valid = validRead(); if (!valid()) return
  loading.value = true; error.value = ''; notice.value = ''
  try { const result = await getOperationVerification(props.apiEndpointId, props.action); if (current !== generation || !valid()) return; latest.value = copy(result); readReady.value = true }
  catch (failure) { if (current === generation && valid()) error.value = (failure as Error).message || '读取最新配置失败；草稿已保留' }
  finally { if (current === generation) loading.value = false }
}
function rebase() {
  if (!canRead.value || !latest.value || !draft.value || !readReady.value || loading.value) return
  draft.value.revision = latest.value.revision; draft.value.mandatoryChecks = latest.value.mandatoryChecks
  baseline.value = serialize(latest.value); conflict.value = false; latest.value = undefined; restored.value = false; error.value = ''; notice.value = '已更新修订号，尚未保存；请核对草稿后手动确认提交。'
}
async function save() {
  if (!canRead.value || !canChange.value || !draft.value || loading.value || conflict.value || !readReady.value) return
  const desired = { ...draft.value, methods: draft.value.required ? [...draft.value.methods] : [], maxAgeSeconds: draft.value.required ? draft.value.maxAgeSeconds : 0 }
  if (desired.required && (!desired.methods.length || !Number.isInteger(desired.maxAgeSeconds) || desired.maxAgeSeconds < 30 || desired.maxAgeSeconds > 1800)) { error.value = '请选择验证方式及 30–1800 秒有效期'; return }
  const current = generation, valid = authorization.capture('API_ENDPOINT', 'requirements:change')
  if (!valid()) return
  loading.value = true; error.value = ''; notice.value = ''
  try { const result = await saveOperationVerification(props.apiEndpointId, desired); if (current !== generation || !valid() || !canChange.value) return; draft.value = { ...copy(result), mandatoryChecks: draft.value?.mandatoryChecks }; baseline.value = serialize(draft.value); rememberVerificationDraft(draftKey.value); message.success('二次验证配置已保存') }
  catch (failure) {
    if (current !== generation || !valid()) return
    const status = (failure as { response?: { status?: number }; status?: number }).response?.status ?? (failure as { status?: number }).status
    if (status === 409) { conflict.value = true; latest.value = undefined; error.value = '配置版本冲突；草稿已保留，请读取最新配置并对比。' }
    else error.value = `${(failure as Error).message || '保存失败'}；草稿已保留，请处理后再次确认保存`
  } finally { if (current === generation) loading.value = false }
}
function beforeUnload(event: BeforeUnloadEvent) { if (dirty.value || loading.value) { event.preventDefault(); event.returnValue = '' } }
const unregister = registerVerificationDraftGuard(() => dirty.value || loading.value)
onMounted(() => { window.addEventListener('beforeunload', beforeUnload); if (props.autoLoad) void refresh() })
onBeforeUnmount(() => { retain(); generation++; unregister(); window.removeEventListener('beforeunload', beforeUnload) })
reset()
</script>
<style scoped>
.verification-editor { color: var(--text-color, #262626); }
.verification-editor input { color: var(--text-color, #262626); }
.verification-editor form { display: flex; flex-direction: column; gap: 12px; }
.verification-editor form > label, fieldset label { display: flex; align-items: center; gap: 8px; }
.verification-editor form > label:has(input[type="number"]) { flex-direction: column; align-items: flex-start; }
input[type="number"] { width: 180px; max-width: 100%; padding: 6px 10px; border: 1px solid #d9d9d9; border-radius: 6px; }
fieldset { padding: 12px; border: 1px solid #d9d9d9; border-radius: 6px; }
fieldset label + label { margin-top: 10px; }
.verification-actions { position: sticky; bottom: 0; padding: 12px 0; background: #fff; z-index: 1; }
pre { white-space: pre-wrap; overflow-wrap: anywhere; }
section[aria-label="配置版本冲突"] { padding: 12px; border: 1px solid #d48806; margin: 12px 0; }
</style>
