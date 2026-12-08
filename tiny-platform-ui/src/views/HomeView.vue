<script setup lang="ts">
import { ReloadOutlined } from '@ant-design/icons-vue'
import { computed, defineAsyncComponent, onBeforeUnmount, ref, shallowReactive, watch, type Component } from 'vue'
import { useRouter } from 'vue-router'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { usePlatformScope } from '@tiny-platform/ui-infrastructure/composables/usePlatformScope'
import {
  getIdempotentMetrics,
  getIdempotentTopKeys,
  type IdempotentMetricsSnapshot,
  type IdempotentTopKey,
} from '@tiny-platform/idempotent-ui/api/idempotent'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { IDEMPOTENT_METRICS_READ } from '@tiny-platform/ui-infrastructure/constants/permission'
import { classifyServiceThrownError } from '@tiny-platform/ui-infrastructure/utils/serviceRequestError'
import { getActiveTenantId, withActiveTenantQuery } from '@tiny-platform/ui-infrastructure/utils/tenant'
import { resolveTinyUiPage } from '@/modules/registry'

const taskPage = resolveTinyUiPage('process/task.vue')
const MyTaskInbox = taskPage ? defineAsyncComponent(async () => (await taskPage() as { default: Component }).default) : undefined
const router = useRouter()
const { user } = useAuth()
const canViewTaskInbox = computed(() => Boolean(user.value?.userId ?? user.value?.id)
  && (user.value?.activeScopeType === 'PLATFORM' || user.value?.activeScopeType === 'TENANT'))
const authorizationContext = computed(() => JSON.stringify([
  user.value?.userId ?? user.value?.id,
  user.value?.activeTenantId,
  user.value?.activeScopeType,
  user.value?.activeScopeId,
  user.value?.permissionsVersion,
]))
let generation = 0
let disposed = false
onBeforeUnmount(() => {
  disposed = true
  generation++
})
const { isPlatformScope } = usePlatformScope()
const deniedMetricsContext = ref<string>()
const canViewIdempotentOps = computed(() =>
  isPlatformScope.value
    && deniedMetricsContext.value !== authorizationContext.value
    && runtimeAuthorities(user.value).includes(IDEMPOTENT_METRICS_READ),
)

function createMetricPanel<T>(title: string, read: () => Promise<T>) {
  const panel = shallowReactive<{ data: T | null; loading: boolean; error: string }>({
    data: null, loading: false, error: '',
  })
  async function load() {
    if (panel.loading || !canViewIdempotentOps.value) return
    const requestGeneration = generation
    const context = authorizationContext.value
    const isCurrent = () => !disposed
      && requestGeneration === generation
      && context === authorizationContext.value
      && canViewIdempotentOps.value
    panel.loading = true
    panel.error = ''
    panel.data = null
    try {
      const value = await read()
      if (isCurrent()) panel.data = value
    } catch (error) {
      if (!isCurrent()) return
      const failure = classifyServiceThrownError(error).code
      if (failure === 'forbidden') {
        deniedMetricsContext.value = context
      } else {
        panel.error = failure === 'timeout' ? `${title}加载超时。` : `${title}暂时无法加载。`
      }
    } finally {
      if (isCurrent()) panel.loading = false
    }
  }
  return { panel, load }
}

const { panel: summary, load: loadSummary } = createMetricPanel<IdempotentMetricsSnapshot>(
  '指标汇总', () => getIdempotentMetrics(undefined, true),
)
const { panel: hotspots, load: loadHotspots } = createMetricPanel<IdempotentTopKey[]>(
  '热点排行', () => getIdempotentTopKeys(5, undefined, true),
)
const metrics = computed(() => summary.data)
const successRate = computed(() => metrics.value && metrics.value.passCount > 0 ? metrics.value.successCount / metrics.value.passCount : 0)

const healthTone = computed(() => {
  if (!metrics.value) return undefined
  if (metrics.value.storeErrorCount > 0 || metrics.value.validationRejectCount > 0) {
    return 'warning'
  }
  if (metrics.value.hitCount > 0) {
    return 'processing'
  }
  return 'success'
})

function formatPercent(value: number): string {
  return `${(value * 100).toFixed(value < 0.1 ? 1 : 0)}%`
}

function openIdempotentOps() {
  if (!canViewIdempotentOps.value) {
    return
  }
  const activeTenantId = getActiveTenantId()
  if (activeTenantId) {
    void router.push({
      path: '/ops/idempotent',
      query: withActiveTenantQuery({}, activeTenantId),
    })
    return
  }
  void router.push('/ops/idempotent')
}

function loadIdempotentOverview() {
  if (summary.loading || hotspots.loading) return
  void loadSummary()
  void loadHotspots()
}

watch([canViewIdempotentOps, authorizationContext], ([enabled]) => {
  generation++
  for (const panel of [summary, hotspots]) {
    panel.data = null
    panel.loading = false
    panel.error = ''
  }
  if (enabled) loadIdempotentOverview()
}, { immediate: true })
</script>

<template>
  <div class="workbench-shell">
    <section class="hero-panel">
      <div class="hero-copy">
        <p class="hero-kicker">Control Tower</p>
        <h2>工作台</h2>
        <p class="hero-summary">
          {{
            canViewIdempotentOps
              ? '这里直接展示幂等链路的实时健康度，方便判断重复提交拦截、非法 key 拒绝和存储异常是否在上升。'
              : '幂等治理指标仅对平台作用域下具备平台级幂等治理权限的用户开放，普通租户管理员和业务用户不会在首页拉取这些平台级统计。'
          }}
        </p>
      </div>
      <a-space wrap class="hero-actions">
        <a-tag v-if="!canViewIdempotentOps" color="default">平台治理权限可见</a-tag>
        <a-button v-if="canViewIdempotentOps" @click="openIdempotentOps">进入治理页</a-button>
        <a-button v-if="canViewIdempotentOps" type="primary" :loading="summary.loading || hotspots.loading" @click="loadIdempotentOverview">
          <template #icon>
            <ReloadOutlined />
          </template>
          刷新指标
        </a-button>
      </a-space>
    </section>

    <section v-if="MyTaskInbox && canViewTaskInbox" aria-label="我的待办">
      <MyTaskInbox :key="authorizationContext" :inbox="true" />
    </section>

    <a-row v-if="canViewIdempotentOps && metrics" :gutter="[16, 16]">
      <a-col :xs="24" :md="12" :xl="6">
        <a-card class="stat-card stat-card--pass" :bordered="false">
          <a-statistic title="通过请求" :value="metrics.passCount" />
          <p class="stat-footnote">成功进入幂等保护的首个请求</p>
        </a-card>
      </a-col>
      <a-col :xs="24" :md="12" :xl="6">
        <a-card class="stat-card stat-card--hit" :bordered="false">
          <a-statistic title="重复命中" :value="metrics.hitCount" />
          <p class="stat-footnote">被判定为重复提交的次数</p>
        </a-card>
      </a-col>
      <a-col :xs="24" :md="12" :xl="6">
        <a-card class="stat-card stat-card--warning" :bordered="false">
          <a-statistic title="非法 Key 拒绝" :value="metrics.validationRejectCount" />
          <p class="stat-footnote">服务端直接拦截的脏幂等键</p>
        </a-card>
      </a-col>
      <a-col :xs="24" :md="12" :xl="6">
        <a-card class="stat-card stat-card--danger" :bordered="false">
          <a-statistic title="存储异常" :value="metrics.storeErrorCount" />
          <p class="stat-footnote">仓储不可用或读写失败次数</p>
        </a-card>
      </a-col>
    </a-row>

    <a-row v-if="canViewIdempotentOps" :gutter="[16, 16]" class="detail-grid">
      <a-col :xs="24" :xl="14">
        <a-card class="insight-card" :bordered="false" :aria-busy="summary.loading">
          <template #title>
            <div class="section-title">
              <span>链路概览</span>
              <a-tag v-if="metrics" :color="healthTone">
                {{ healthTone === 'success' ? '稳定' : healthTone === 'processing' ? '有拦截流量' : '需关注' }}
              </a-tag>
            </div>
          </template>

          <p v-if="summary.loading" role="status">正在加载指标汇总…</p>
          <template v-else-if="summary.error">
            <p role="alert">{{ summary.error }}</p>
            <a-button @click="loadSummary">重试指标汇总</a-button>
          </template>
          <div v-else-if="metrics" class="insight-grid">
            <div class="insight-item">
              <span class="insight-label">执行成功率</span>
              <strong>{{ formatPercent(successRate) }}</strong>
            </div>
            <div class="insight-item">
              <span class="insight-label">冲突率</span>
              <strong>{{ formatPercent(metrics.conflictRate) }}</strong>
            </div>
            <div class="insight-item">
              <span class="insight-label">存储异常率</span>
              <strong>{{ formatPercent(metrics.storageErrorRate) }}</strong>
            </div>
            <div class="insight-item">
              <span class="insight-label">窗口校验量</span>
              <strong>{{ metrics.totalCheckCount }}</strong>
            </div>
            <div class="insight-item">
              <span class="insight-label">统计窗口</span>
              <strong>最近 {{ metrics.windowMinutes || 60 }} 分钟</strong>
            </div>
          </div>
        </a-card>
      </a-col>

      <a-col :xs="24" :xl="10">
        <a-card class="hot-card" :bordered="false" title="热点 Scope" :aria-busy="hotspots.loading">
          <p v-if="hotspots.loading" role="status">正在加载热点排行…</p>
          <template v-else-if="hotspots.error">
            <p role="alert">{{ hotspots.error }}</p>
            <a-button @click="loadHotspots">重试热点排行</a-button>
          </template>
          <a-list
            v-else-if="hotspots.data"
            :data-source="hotspots.data"
            size="small"
            :locale="{ emptyText: '暂无热点 scope' }"
          >
            <template #renderItem="{ item, index }">
              <a-list-item>
                <div class="hot-key-line">
                  <span class="hot-key-rank">#{{ index + 1 }}</span>
                  <code class="hot-key-value">{{ item.key }}</code>
                </div>
                <a-tag color="blue">{{ item.count }}</a-tag>
              </a-list-item>
            </template>
          </a-list>
        </a-card>
      </a-col>
    </a-row>

    <a-card v-else class="restricted-card" :bordered="false">
      <p class="restricted-title">指标已按权限收口</p>
      <p class="restricted-copy">
        你当前不处于平台作用域，或缺少平台级幂等治理权限，因此工作台不会主动请求 `/metrics/idempotent`。如需查看，请切换到平台作用域并使用具备 `platform:idempotent:metrics:read` 权限的管理员账号。
      </p>
    </a-card>
  </div>
</template>

<style scoped>
.workbench-shell {
  min-height: 100%;
  padding: 24px;
  background:
    radial-gradient(circle at top left, rgba(27, 106, 195, 0.14), transparent 32%),
    linear-gradient(180deg, #f5f8fc 0%, #eef3f8 100%);
}

.hero-panel {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding: 24px 28px;
  margin-bottom: 16px;
  border: 1px solid rgba(16, 40, 72, 0.08);
  border-radius: 20px;
  background: linear-gradient(135deg, rgba(255, 255, 255, 0.98), rgba(238, 245, 252, 0.92));
  box-shadow: 0 20px 48px rgba(20, 40, 80, 0.08);
}

.hero-copy h2 {
  margin: 0;
  font-size: 30px;
  line-height: 1.1;
  color: #102848;
}

.hero-kicker {
  margin: 0 0 8px;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.18em;
  text-transform: uppercase;
  color: #1b6ac3;
}

.hero-summary {
  max-width: 720px;
  margin: 12px 0 0;
  color: #52637a;
  line-height: 1.7;
}

.hero-actions {
  display: inline-flex;
  align-items: center;
}

.stat-card,
.insight-card,
.hot-card {
  border-radius: 18px;
  box-shadow: 0 18px 40px rgba(17, 38, 68, 0.08);
}

.stat-card--pass {
  background: linear-gradient(160deg, rgba(12, 157, 112, 0.12), rgba(255, 255, 255, 0.95));
}

.stat-card--hit {
  background: linear-gradient(160deg, rgba(27, 106, 195, 0.12), rgba(255, 255, 255, 0.95));
}

.stat-card--warning {
  background: linear-gradient(160deg, rgba(214, 141, 18, 0.14), rgba(255, 255, 255, 0.95));
}

.stat-card--danger {
  background: linear-gradient(160deg, rgba(193, 51, 45, 0.14), rgba(255, 255, 255, 0.95));
}

.stat-footnote {
  margin: 10px 0 0;
  color: #61748e;
}

.detail-grid {
  margin-top: 4px;
}

.restricted-card {
  margin-top: 8px;
  border-radius: 18px;
  box-shadow: 0 18px 40px rgba(17, 38, 68, 0.08);
  background: linear-gradient(160deg, rgba(244, 248, 252, 0.96), rgba(255, 255, 255, 0.98));
}

.restricted-title {
  margin: 0 0 8px;
  font-size: 18px;
  font-weight: 700;
  color: #102848;
}

.restricted-copy {
  margin: 0;
  color: #5c6f87;
  line-height: 1.75;
}

.section-title {
  display: flex;
  align-items: center;
  gap: 10px;
}

.insight-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.insight-item {
  padding: 16px;
  border-radius: 14px;
  background: rgba(242, 247, 252, 0.9);
}

.insight-item strong {
  display: block;
  margin-top: 6px;
  font-size: 28px;
  color: #0f2745;
}

.insight-label {
  color: #60748b;
}

.hot-key-line {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.hot-key-rank {
  width: 28px;
  font-weight: 700;
  color: #1b6ac3;
}

.hot-key-value {
  overflow: hidden;
  color: #0f2745;
  white-space: nowrap;
  text-overflow: ellipsis;
}

@media (max-width: 768px) {
  .workbench-shell {
    padding: 16px;
  }

  .hero-panel {
    flex-direction: column;
    padding: 20px;
  }

  .hero-actions {
    width: 100%;
  }

  .hero-copy h2 {
    font-size: 26px;
  }

  .insight-grid {
    grid-template-columns: 1fr;
  }
}
</style>
