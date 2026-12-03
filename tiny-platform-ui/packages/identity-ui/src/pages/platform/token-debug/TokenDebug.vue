<template>
  <div class="token-debug-page">
    <a-card v-if="!isPlatformScope" title="平台作用域限制">
      当前会话不是 PLATFORM 作用域，已阻止加载 token debug 控制面。请切换到平台作用域后重试。
    </a-card>
    <a-card v-else-if="!canInspect" title="无权使用 Token 排障">当前会话缺少独立 Token 排障权限。</a-card>
    <template v-else>
    <div class="token-debug-header">
      <h2>平台 Token Decode 工具</h2>
      <p>验证签名后展示签发时的诊断快照；这些字段不代表当前有效授权。</p>
    </div>
    <div class="token-debug-card">
      <a-form layout="vertical">
        <a-form-item label="Token">
          <a-textarea
            v-model:value="token"
            :rows="6"
            placeholder="粘贴 access token（仅 decode 展示）"
          />
        </a-form-item>
        <a-space>
          <a-button type="primary" :loading="loading" @click="handleDecode">Decode</a-button>
          <a-button @click="handleReset">清空</a-button>
        </a-space>
      </a-form>
    </div>

    <div v-if="decoded" class="token-debug-card">
      <h3>关键字段</h3>
      <a-descriptions :column="2" bordered size="small">
        <a-descriptions-item label="权限版本">{{ decoded.permissionsVersion || '-' }}</a-descriptions-item>
        <a-descriptions-item label="作用域类型">{{ decoded.activeScopeType || '-' }}</a-descriptions-item>
        <a-descriptions-item label="活动租户 ID">{{ decoded.activeTenantId ?? '-' }}</a-descriptions-item>
      </a-descriptions>

      <div class="claim-section">
        <h4>业务权限</h4>
        <a-tag v-for="item in decoded.authorities" :key="`a-${item}`">{{ item }}</a-tag>
        <span v-if="decoded.authorities.length === 0">-</span>
      </div>
      <div class="claim-section">
        <h4>令牌签发时使用的认证方式</h4>
        <a-tag color="green" v-for="item in decoded.authenticationMethods" :key="`p-${item}`">{{ item }}</a-tag>
        <span v-if="decoded.authenticationMethods.length === 0">-</span>
      </div>
      <div class="claim-section">
        <h4>角色标识</h4>
        <a-tag color="blue" v-for="item in decoded.roles" :key="`r-${item}`">{{ item }}</a-tag>
        <span v-if="decoded.roles.length === 0">-</span>
      </div>

      <h4>诊断字段</h4>
      <pre class="claims-json">{{ JSON.stringify(decoded.claims, null, 2) }}</pre>
    </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import { decodePlatformToken } from '@tiny-platform/identity-ui/api/tokenDebug'
import type { TokenDebugDecodeResponse } from '@tiny-platform/identity-ui/api/tokenDebug'
import { usePlatformScope } from '@tiny-platform/ui-infrastructure/composables/usePlatformScope'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { PLATFORM_TOKEN_INSPECT } from '@tiny-platform/ui-infrastructure/constants/permission'

const token = ref('')
const loading = ref(false)
const decoded = ref<TokenDebugDecodeResponse | null>(null)
const { isPlatformScope } = usePlatformScope()

const { user } = useAuth()
const canInspect = computed(() => isPlatformScope.value && runtimeAuthorities(user.value).includes(PLATFORM_TOKEN_INSPECT))
const authorizationContext = computed(() => JSON.stringify([user.value?.userId ?? user.value?.id,user.value?.activeScopeType,user.value?.activeTenantId,user.value?.activeScopeId,user.value?.permissionsVersion]))
let generation = 0
let disposed = false
watch(token, () => { generation++; decoded.value = null; loading.value = false }, { flush: 'sync' })
watch([canInspect, authorizationContext], () => handleReset(), { flush: 'sync' })
onBeforeUnmount(() => { disposed = true; handleReset() })

async function handleDecode() {
  if (!canInspect.value || disposed) return
  const submitted = token.value.trim()
  if (!submitted) { message.warning('请输入 token'); return }
  const own = ++generation
  const context = authorizationContext.value
  const current = () => !disposed && own === generation && context === authorizationContext.value && canInspect.value
  loading.value = true
  decoded.value = null
  try {
    const result = await decodePlatformToken(submitted)
    if (current()) decoded.value = result
  } catch (error: any) {
    if (current()) { decoded.value = null; message.error(error?.message || 'token decode 失败') }
  } finally {
    if (current()) loading.value = false
  }
}

function handleReset() {
  generation++
  token.value = ''
  decoded.value = null
  loading.value = false
}
</script>

<style scoped>
.token-debug-page {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.token-debug-header,
.token-debug-card {
  border: 1px solid #f0f0f0;
  border-radius: 8px;
  background: #fff;
  padding: 16px 20px;
}

.token-debug-header h2 {
  margin: 0;
}

.token-debug-header p {
  margin: 8px 0 0;
  color: #595959;
}

.claim-section {
  margin-top: 16px;
}

.claim-section h4 {
  margin: 0 0 8px;
}

.claims-json {
  margin-top: 8px;
  background: #0f172a;
  color: #e2e8f0;
  padding: 12px;
  border-radius: 6px;
  max-height: 320px;
  overflow: auto;
}
</style>
