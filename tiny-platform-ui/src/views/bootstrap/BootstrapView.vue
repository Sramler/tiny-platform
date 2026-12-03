<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useBootState } from '@/bootstrap/bootState'
import { cancelAppBootstrap, runAppBootstrap } from '@/bootstrap/appBootstrap'
import { normalizeBootstrapRedirect } from '@/router/routePolicy'
import { logout, useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import TenantInvitationDialog from '@/layouts/TenantInvitationDialog.vue'

const route = useRoute()
const router = useRouter()
const boot = useBootState()
const running = ref(false)
const switchingAccount = ref(false)
const accountSwitchError = ref('')
const invitationOpen = ref(false)
const { user } = useAuth()
let localRunSerial = 0

const redirectTarget = computed(() => normalizeBootstrapRedirect(route.query.redirect, '/'))
const showLoading = computed(() => running.value && !['redirecting', 'ready', 'error'].includes(boot.status))
const canRetry = computed(() => boot.status === 'error' && !running.value && !switchingAccount.value)
const noBusinessMenus = computed(() => boot.error?.code === 'empty_menu')
const canSwitchAccount = computed(() => noBusinessMenus.value || boot.error?.code === 'menu_forbidden')
const canAcceptInvitation = computed(() =>
  noBusinessMenus.value && user.value?.activeScopeType === 'TENANT',
)

const stageLabels: Record<string, string> = {
  idle: '准备启动',
  checking_auth: '检查登录状态',
  restoring_session: '恢复登录态',
  checking_security: '检查安全状态',
  loading_permission: '加载菜单权限',
  registering_routes: '注册动态路由',
  redirecting: '进入目标页面',
  ready: '启动完成',
  error: '启动失败',
}

function formatStageLabel(status: string) {
  return stageLabels[status] || status
}

async function startBootstrap() {
  const serial = ++localRunSerial
  running.value = true
  try {
    await runAppBootstrap(router, redirectTarget.value)
  } finally {
    if (serial === localRunSerial) {
      running.value = false
    }
  }
}

function retry() {
  cancelAppBootstrap()
  startBootstrap()
}

async function goLogin() {
  cancelAppBootstrap()
  if (canSwitchAccount.value) {
    if (switchingAccount.value) return
    switchingAccount.value = true
    accountSwitchError.value = ''
    try { await logout() }
    catch { accountSwitchError.value = '退出当前账号失败，请重试切换账号。' }
    finally { switchingAccount.value = false }
    return
  }
  router.replace({
    path: '/login',
    query: { redirect: redirectTarget.value },
  })
}

onMounted(() => {
  startBootstrap()
})

watch(
  () => route.query.redirect,
  () => {
    startBootstrap()
  },
)
</script>

<template>
  <main class="bootstrap-page">
    <section class="bootstrap-card" aria-labelledby="bootstrap-title">
      <div v-if="showLoading" class="bootstrap-orbit" aria-hidden="true">
        <span />
        <span />
      </div>
      <div role="status" aria-live="polite" aria-atomic="true">
        <h1 id="bootstrap-title">{{ noBusinessMenus ? '当前没有可用的业务入口' : boot.message }}</h1>
        <p v-if="boot.detail" class="bootstrap-detail">{{ boot.detail }}</p>
      </div>
      <details v-if="boot.error && !noBusinessMenus" class="bootstrap-error">
        <summary>诊断信息</summary>
        <p>错误代码 {{ boot.error.code }}</p>
        <p class="bootstrap-meta">启动批次 #{{ boot.runId }} · 目标 {{ redirectTarget }}</p>
        <div v-if="boot.stages.length" class="bootstrap-progress">
          <div
            v-for="stage in boot.stages"
            :key="`${stage.status}-${stage.startedAt}`"
            class="bootstrap-progress__item"
          >
            <span>{{ formatStageLabel(stage.status) }}</span>
            <em v-if="stage.durationMs != null">{{ stage.durationMs }}ms</em>
          </div>
        </div>
      </details>

      <div v-if="boot.error" class="bootstrap-actions">
        <button type="button" class="bootstrap-button" :disabled="!canRetry" @click="retry">
          {{ canSwitchAccount ? '重新检查授权' : '重新尝试' }}
        </button>
        <button type="button" class="bootstrap-button bootstrap-button--ghost" :disabled="switchingAccount" @click="goLogin">
          {{ canSwitchAccount ? '切换账号' : '返回登录' }}
        </button>
      </div>
      <button v-if="canAcceptInvitation" type="button" class="bootstrap-button bootstrap-invitation"
        @click="invitationOpen = true">
        接受租户邀请
      </button>
      <TenantInvitationDialog v-if="canAcceptInvitation" v-model:open="invitationOpen" />
      <p v-if="accountSwitchError" role="alert">{{ accountSwitchError }}</p>
    </section>
  </main>
</template>

<style scoped>
.bootstrap-page {
  min-height: 100vh;
  display: grid;
  place-items: center;
  padding: 24px;
  background:
    radial-gradient(circle at 18% 20%, rgba(24, 119, 242, 0.18), transparent 30%),
    radial-gradient(circle at 82% 80%, rgba(0, 168, 132, 0.16), transparent 32%),
    linear-gradient(135deg, #f7fbff 0%, #eef6f2 100%);
  color: #17324d;
}

.bootstrap-card {
  width: min(520px, 100%);
  padding: 42px 38px;
  border: 1px solid rgba(23, 50, 77, 0.08);
  border-radius: 28px;
  background: rgba(255, 255, 255, 0.9);
  box-shadow: 0 28px 80px rgba(26, 55, 84, 0.16);
  text-align: center;
  backdrop-filter: blur(18px);
}

.bootstrap-orbit {
  position: relative;
  width: 74px;
  height: 74px;
  margin: 0 auto 22px;
  border-radius: 999px;
  background: linear-gradient(135deg, #1877f2, #00a884);
  box-shadow: 0 18px 34px rgba(24, 119, 242, 0.22);
}

.bootstrap-orbit::before {
  content: '';
  position: absolute;
  inset: 14px;
  border-radius: inherit;
  background: #fff;
}

.bootstrap-orbit span {
  position: absolute;
  inset: -7px;
  border: 2px solid rgba(24, 119, 242, 0.35);
  border-left-color: transparent;
  border-radius: inherit;
  animation: bootstrap-spin 1.35s linear infinite;
}

.bootstrap-orbit span + span {
  inset: 8px;
  border-color: rgba(0, 168, 132, 0.35);
  border-right-color: transparent;
  animation-duration: 1.8s;
  animation-direction: reverse;
}

.bootstrap-card h1 {
  margin: 0;
  font-size: 24px;
  font-weight: 750;
  color: #14314f;
}

.bootstrap-detail {
  margin: 12px 0 0;
  font-size: 14px;
  line-height: 1.8;
  color: #637487;
}

.bootstrap-meta {
  margin: 8px 0 0;
  color: #8a98a8;
  font-size: 12px;
  word-break: break-all;
}

.bootstrap-progress {
  display: grid;
  gap: 8px;
  margin-top: 26px;
  text-align: left;
}

.bootstrap-progress__item {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #6a7a8c;
  font-size: 13px;
}

.bootstrap-progress__item em {
  margin-left: auto;
  font-style: normal;
  color: #90a0af;
}

.bootstrap-error {
  margin-top: 22px;
  padding: 14px 16px;
  border: 1px solid #ffd7d7;
  border-radius: 14px;
  background: #fff5f5;
  color: #9f2a2a;
  text-align: left;
}

.bootstrap-error p {
  margin: 6px 0 0;
}

.bootstrap-actions {
  display: flex;
  justify-content: center;
  gap: 12px;
  margin-top: 20px;
}

.bootstrap-button {
  border: 0;
  border-radius: 999px;
  padding: 9px 18px;
  background: #1877f2;
  color: #fff;
  cursor: pointer;
}

.bootstrap-button:disabled {
  cursor: not-allowed;
  opacity: 0.55;
}

.bootstrap-button--ghost {
  background: #edf3f9;
  color: #17324d;
}

.bootstrap-invitation {
  margin-top: 12px;
}

@keyframes bootstrap-spin {
  to {
    transform: rotate(360deg);
  }
}

@media (prefers-reduced-motion: reduce) {
  .bootstrap-orbit span {
    animation: none;
  }
}
</style>
