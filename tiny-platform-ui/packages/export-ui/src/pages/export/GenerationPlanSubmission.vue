<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import type { GenerationReceipt } from '../../api/demoExportUsage'
import {
  commitGeneration, generationFinished, generationRowCount, prepareGeneration, readGenerationExecution,
  readGenerationReservation, reserveGeneration, type GenerationSubmission,
} from '../../api/demoGeneration'

const props = defineProps<{ session: GenerationSubmission; externalSubmit?: boolean }>()
const emit = defineEmits<{ submitted: [GenerationReceipt] }>()
const busy = ref(false)
const error = ref('')
const readBlocked = ref(false)
const editable = computed(() => props.session.phase === 'draft' && !busy.value)
const total = computed(() => generationRowCount(props.session.input))
const effectiveDays = computed(() => {
  const daily = props.session.input.rowsPerDay
  return daily > 0 && props.session.input.targetRows ? Math.ceil(total.value / daily) : undefined
})
const verificationRequired = computed(() => props.session.phase.endsWith('-verification'))
const canSubmit = computed(() => ['draft', 'reserved', 'prepared'].includes(props.session.phase) || verificationRequired.value)
const showSubmit = computed(() => canSubmit.value || busy.value && !props.session.receipt)
defineExpose({ submit: () => update(true), showSubmit, busy })
let timer: ReturnType<typeof setTimeout> | undefined
let generation = 0

function scheduleRead(delay: number) {
  clearTimeout(timer)
  timer = setTimeout(() => { void update(false) }, delay)
}

async function update(clicked: boolean) {
  if (busy.value || clicked && !canSubmit.value) return
  const session = props.session
  const current = generation
  busy.value = true
  error.value = ''
  readBlocked.value = false
  try {
    if (clicked) {
      if (session.phase === 'draft') {
        if (!session.input.targetRows) delete session.input.targetRows
      }
      session.continueSubmission = true
    }
    if (session.phase.endsWith('-unknown')) {
      // A lost reply is reconciled by GET only. No stage with an unknown outcome is replayed.
      await readGenerationReservation(session)
      if (current !== generation) return
      if (session.phase === 'commit-unknown' && session.reservation?.status === 'SUBMITTED') {
        const receipt = await readGenerationExecution(session)
        if (current !== generation) return
        emit('submitted', receipt)
      }
    } else if (session.phase === 'submitted') {
      const receipt = await readGenerationExecution(session)
      if (current !== generation) return
      emit('submitted', receipt)
    }
    if (current !== generation) return
    if (session.continueSubmission && (!verificationRequired.value || clicked)) {
      // Only older saved requests can still be awaiting a reservation challenge.
      if (session.phase === 'reserve-verification') await reserveGeneration(session)
      if (current !== generation) return
      if (['draft', 'reserved', 'prepare-verification'].includes(session.phase)) await prepareGeneration(session)
      if (current !== generation) return
      if (session.phase === 'prepared' || session.phase === 'commit-verification') {
        const receipt = await commitGeneration(session)
        if (current !== generation) return
        emit('submitted', receipt)
      }
    }
  } catch (cause: any) {
    if (current !== generation) return
    const lookingUp = !clicked && (session.phase.endsWith('-unknown') || session.phase === 'submitted')
    if (isOperationVerificationRequired(cause)) {
      error.value = '完成身份验证后，请再次点击生成测试数据。'
    } else if (lookingUp && [401, 403].includes(cause?.response?.status)) {
      readBlocked.value = true
      error.value = '当前无法查看本次生成状态，请核对登录和权限后刷新状态。'
    } else if (session.phase.endsWith('-unknown')) {
      error.value = '正在核对本次提交结果。'
    } else {
      const reason = cause?.response?.data?.detail ?? cause?.message
      error.value = typeof reason === 'string' && reason.includes('Original approved workload source is unavailable or changed')
        ? '后台生成服务当前没有有效授权，请联系管理员。'
        : reason || '生成请求未完成，请检查输入并重试。'
    }
  } finally {
    if (current === generation) {
      busy.value = false
      if (!readBlocked.value && !generationFinished(session) &&
          (session.phase.endsWith('-unknown') || session.phase === 'submitted' && session.receipt?.dispatchState !== 'BLOCKED')) {
        scheduleRead(3000)
      }
    }
  }
}

watch(() => props.session, session => {
  clearTimeout(timer)
  generation++
  busy.value = false
  error.value = ''
  readBlocked.value = false
  if (generationFinished(session)) return
  if (session.phase.endsWith('-unknown') || session.phase === 'submitted' ||
      session.continueSubmission && ['reserved', 'prepared'].includes(session.phase)) void update(false)
}, { immediate: true })
watch(() => props.session.receipt?.dispatchState, (state, previous) => {
  if (previous === 'BLOCKED' && state !== 'BLOCKED' &&
      props.session.phase === 'submitted' && !generationFinished(props.session)) scheduleRead(3000)
})
onBeforeUnmount(() => { generation++; clearTimeout(timer) })
</script>

<template>
  <a-form :model="session.input" layout="vertical" @finish="update(true)">
    <section class="generation-form-section">
      <h4>生成参数</h4>
      <div class="generation-form-grid">
        <a-form-item label="生成天数" name="days" required>
          <a-input-number v-model:value="session.input.days" aria-label="生成天数" :min="1" :max="366" :disabled="!editable" />
        </a-form-item>
        <a-form-item label="每天生成行数" name="rowsPerDay" required>
          <a-input-number v-model:value="session.input.rowsPerDay" aria-label="每天生成行数" :min="1" :max="10000" :disabled="!editable" />
        </a-form-item>
        <a-form-item label="目标总行数（可选）" name="targetRows" extra="留空或填 0 时，按生成天数 × 每天生成行数计算。">
          <a-input-number :value="session.input.targetRows ?? undefined" aria-label="目标总行数" :min="0" :max="100000" :disabled="!editable"
            @update:value="value => session.input.targetRows = value == null ? undefined : Number(value)" />
        </a-form-item>
        <a-form-item label="起始日期" name="firstDate" required>
          <input v-model="session.input.firstDate" aria-label="起始日期" type="date" :disabled="!editable" />
        </a-form-item>
      </div>
      <p v-if="Number.isSafeInteger(total) && total > 0">预计生成 {{ total.toLocaleString('zh-CN') }} 条<span v-if="effectiveDays">，分布在 {{ effectiveDays }} 天</span></p>
    </section>
    <section v-if="session.owner.scopeType === 'PLATFORM'" class="generation-form-section">
      <h4>历史数据</h4>
      <a-form-item name="clearExisting">
        <a-checkbox v-model:checked="session.input.clearExisting" :disabled="!editable">
          清除本人此前自动生成的测试数据
        </a-checkbox>
        <div v-if="session.input.clearExisting">新批次发布后清除已发布且未经编辑的历史样本。</div>
      </a-form-item>
    </section>
    <a-alert v-if="error" :type="session.phase.endsWith('-unknown') && !readBlocked ? 'info' : 'warning'" role="alert" :message="error" />
    <a-alert v-else-if="session.phase === 'cancelled' || session.phase === 'expired'" type="info" message="本次请求已结束，可以关闭后重新生成。" />
    <a-button v-if="!externalSubmit && showSubmit" type="primary" html-type="submit" :loading="busy">生成测试数据</a-button>
    <a-button v-if="readBlocked" @click="update(false)">刷新状态</a-button>
  </a-form>
</template>

<style scoped>
.generation-form-section {
  margin-bottom: 12px;
  padding: 16px;
  border: 1px solid var(--color-border-secondary, #f0f0f0);
  border-radius: 12px;
}
.generation-form-section h4 {
  margin: 0 0 16px;
  font-size: 16px;
  font-weight: 600;
}
.generation-form-section p { margin: 0; }
.generation-form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: 16px;
}
.generation-form-grid :deep(.ant-input-number), input[type='date'] { width: 100%; }
@media (max-width: 960px) {
  .generation-form-grid { grid-template-columns: 1fr; }
}
input[type='date'] { padding: 6px; border: 1px solid var(--color-border, #d9d9d9); border-radius: 6px; }
:deep(.ant-alert) { margin: 12px 0; }
</style>
