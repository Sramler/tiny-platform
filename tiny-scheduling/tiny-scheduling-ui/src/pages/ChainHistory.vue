<template>
  <div class="content-container" style="position: relative">
    <div v-show="!nodesVisible" class="content-card">
      <div class="form-container">
        <a-form layout="inline" :model="query">
          <a-form-item label="任务链">
            <a-select
              v-model:value="query.chainId"
              placeholder="请选择任务链"
              allow-clear
              show-search
              :filter-option="filterChainOption"
              style="width: 280px"
            >
              <a-select-option v-for="d in chainOptions" :key="d.id" :value="d.id">
                {{ d.name || d.code || d.id }} {{ d.code ? `(${d.code})` : '' }}
              </a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item label="状态">
            <a-select
              v-model:value="query.status"
              placeholder="全部"
              allow-clear
              style="width: 120px"
            >
              <a-select-option v-for="s in statusOptions" :key="s.value" :value="s.value">
                {{ s.label }}
              </a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item label="触发类型">
            <a-select
              v-model:value="query.triggerType"
              placeholder="全部"
              allow-clear
              style="width: 120px"
            >
              <a-select-option v-for="t in triggerTypeOptions" :key="t.value" :value="t.value">
                {{ t.label }}
              </a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item label="运行编号">
            <a-input
              v-model:value="query.runNo"
              placeholder="运行编号"
              allow-clear
              style="width: 160px"
            />
          </a-form-item>
          <a-form-item label="开始时间">
            <a-range-picker
              v-model:value="query.startTimeRange"
              :placeholder="['开始日期', '结束日期']"
              value-format="YYYY-MM-DD"
              style="width: 240px"
            />
          </a-form-item>
          <a-form-item>
            <a-button type="primary" @click="handleSearch">搜索</a-button>
            <a-button class="ml-2" @click="handleReset">重置</a-button>
          </a-form-item>
        </a-form>
      </div>

      <div class="toolbar-container">
        <div class="table-title">任务链运行历史列表</div>
        <div class="table-actions">
          <a-tooltip title="刷新">
            <span class="action-icon" @click="handleRefresh">
              <ReloadOutlined :spin="refreshing" />
            </span>
          </a-tooltip>
        </div>
      </div>

      <div class="table-container">
        <div class="table-scroll-container">
          <a-table
            class="bottom-pagination-table"
            :columns="columns"
            :data-source="dataSource"
            :loading="loading"
            :pagination="false"
            :scroll="{ x: 'max-content' }"
            row-key="id"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'status'">
                <a-tag :color="getStatusColor(record.status)">
                  {{ record.status }}
                </a-tag>
              </template>
              <template v-if="column.key === 'triggerType'">
                <a-tag>{{ record.triggerType }}</a-tag>
              </template>
              <template v-if="column.key === 'operability'">
                <a-space size="small">
                  <a-tag v-if="canStopRun(record)" color="processing">可停止</a-tag>
                  <a-tag v-if="canRetryRun(record)" color="orange">可重试</a-tag>
                  <a-tag v-if="supportsNodeOperations(record)" color="blue">可看节点控制</a-tag>
                  <span
                    v-if="
                      !canStopRun(record) &&
                      !canRetryRun(record) &&
                      !supportsNodeOperations(record)
                    "
                    style="color: #999"
                  >
                    -
                  </span>
                </a-space>
              </template>
              <template v-if="column.key === 'action'">
                <a-space>
                  <a-button v-if="canReadRunControl" type="link" size="small" :disabled="runControlBusy" @click="openRunControl(record)">暂停／恢复</a-button>
                  <a-button v-if="visible('scheduling-run-read')" type="link" size="small" @click="handleView(record)">查看详情</a-button>
                  <a-button v-if="visible('scheduling-run-nodes')" type="link" size="small" @click="handleViewNodes(record)"
                    >节点运行状态</a-button
                  >
                  <a-tooltip v-if="visible('scheduling-run-stop')" :title="getStopRunDisabledReason(record)">
                    <span>
                      <a-popconfirm
                        title="确认停止当前这条运行吗？仅会取消本次 Run 及其未终态节点。"
                        ok-text="确认停止"
                        cancel-text="取消"
                        :disabled="!canStopRun(record)"
                        @confirm="handleStopRun(record)"
                      >
                        <a-button type="link" size="small" :disabled="!canStopRun(record)">
                          停止本次
                        </a-button>
                      </a-popconfirm>
                    </span>
                  </a-tooltip>
                  <a-tooltip v-if="visible('scheduling-run-retry')" :title="getRetryRunDisabledReason(record)">
                    <span>
                      <a-popconfirm
                        title="确认重试当前这条失败运行吗？系统会创建新的 Run。"
                        ok-text="确认重试"
                        cancel-text="取消"
                        :disabled="!canRetryRun(record)"
                        @confirm="handleRetryRun(record)"
                      >
                        <a-button type="link" size="small" :disabled="!canRetryRun(record)">
                          重试本次
                        </a-button>
                      </a-popconfirm>
                    </span>
                  </a-tooltip>
                </a-space>
              </template>
            </template>
          </a-table>
        </div>
        <div class="pagination-container">
          <a-pagination
            v-model:current="pagination.current"
            :page-size="pagination.pageSize"
            :total="pagination.total"
            :show-size-changer="pagination.showSizeChanger"
            :page-size-options="pagination.pageSizeOptions"
            :show-total="pagination.showTotal"
            :locale="{ items_per_page: '条/页' }"
            @change="handlePageChange"
            @showSizeChange="handlePageSizeChange"
          />
        </div>
      </div>
    </div>

    <!-- 运行详情弹窗 -->
    <a-modal v-model:open="detailVisible" title="运行详情" :width="900" :footer="null">
      <a-descriptions :column="2" bordered v-if="currentRecord">
        <a-descriptions-item label="运行ID">{{ currentRecord.id }}</a-descriptions-item>
        <a-descriptions-item label="运行编号">{{ currentRecord.runNo }}</a-descriptions-item>
        <a-descriptions-item label="任务链 ID">{{ currentRecord.chainId }}</a-descriptions-item>
        <a-descriptions-item label="业务日期">{{ currentRecord.batchDate || '-' }}</a-descriptions-item>
        <a-descriptions-item label="批次参数快照" :span="2"><pre>{{ currentRecord.chainParamsSnapshot || '{}' }}</pre></a-descriptions-item>
        <a-descriptions-item label="版本ID">{{ currentRecord.chainVersionId }}</a-descriptions-item>
        <a-descriptions-item label="状态">
          <a-tag :color="getStatusColor(currentRecord.status)">
            {{ currentRecord.status }}
          </a-tag>
        </a-descriptions-item>
        <a-descriptions-item label="触发类型">{{ currentRecord.triggerType }}</a-descriptions-item>
        <a-descriptions-item label="触发人">{{
          currentRecord.triggeredBy || '-'
        }}</a-descriptions-item>
        <a-descriptions-item label="开始时间">{{
          currentRecord.startTime || '-'
        }}</a-descriptions-item>
        <a-descriptions-item label="结束时间">{{
          currentRecord.endTime || '-'
        }}</a-descriptions-item>
        <a-descriptions-item label="指标" :span="2">
          <pre style="max-height: 200px; overflow: auto">{{
            formatJson(currentRecord.metrics)
          }}</pre>
        </a-descriptions-item>
      </a-descriptions>
    </a-modal>

    <section v-if="nodesVisible" class="run-workspace" aria-label="节点运行状态">
      <a-button class="run-close" aria-label="关闭节点运行状态" title="返回运行历史" @click="nodesVisible=false">×</a-button>
      <ChainDiagram v-if="runGraphNodes.length" :key="String(currentRunIdForNodes)" :nodes="runGraphNodes" :edges="runGraphEdges" :control-flow="runControlFlow" :readonly="true" :states="runStates" :edge-states="runEdgeStates" :durations="runDurations" @select="selectRuntimeNode" />
      <aside v-if="selectedRuntimeNode" class="run-inspector" aria-label="节点运行详情">
        <a-button size="small" style="float:right" @click="selectedRuntimeCode=undefined">收起</a-button>
        <h3>{{selectedRuntimeNode.nodeCode}}</h3>
        <p>状态：{{selectedRuntimeNode.status}}</p>
        <p>实例 ID：{{selectedRuntimeNode.id}} · 尝试：{{selectedRuntimeNode.attemptNo}}</p>
        <p>执行 Trace ID：<a-typography-text v-if="selectedExecutionTraceId" copyable code>{{selectedExecutionTraceId}}</a-typography-text><span v-else>{{traceLoading ? '读取中…' : '未记录（历史执行无法补生成）'}}</span></p>
        <p v-if="selectedCompletionTraceId">完成确认 Trace ID：<a-typography-text copyable code>{{selectedCompletionTraceId}}</a-typography-text></p>
        <p>实例历时（含等待）：{{instanceElapsed(selectedRuntimeNode)}}</p>
        <h4>参数快照</h4><pre>{{formatJson(selectedRuntimeNode.params)}}</pre>
        <h4>执行结果</h4><pre>{{formatJson(selectedRuntimeNode.result)}}</pre>
        <h4>错误信息</h4><pre>{{selectedRuntimeNode.errorMessage||'—'}}</pre>
        <a-button @click="handleViewLog(selectedRuntimeNode)">查看日志</a-button>
        <a-button v-if="selectedRuntimeNode.childRunId && selectedRuntimeNode.childChainId" @click="openChildRun(selectedRuntimeNode)">子链运行 {{selectedRuntimeNode.childRunId}}</a-button>
      </aside>
      <details class="run-node-list"><summary>节点列表与运行控制</summary>
      <a-table
        :columns="nodeColumns"
        :data-source="nodeRecords"
        :loading="nodesLoading"
        :pagination="false"
        row-key="id"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'status'">
            <a-tag :color="getStatusColor(record.status)">
              {{ record.status }}
            </a-tag>
          </template>
          <template v-if="column.key === 'operability'">
            <a-space size="small">
              <a-tag v-if="canTriggerNode(record)" color="cyan">可触发</a-tag>
              <a-tag v-if="canPauseNode(record)" color="warning">可暂停</a-tag>
              <a-tag v-if="canResumeNode(record)" color="purple">可恢复</a-tag>
              <a-tag v-if="canRetryNode(record)" color="orange">可重试</a-tag>
              <span
                v-if="
                  !canTriggerNode(record) &&
                  !canPauseNode(record) &&
                  !canResumeNode(record) &&
                  !canRetryNode(record)
                "
                style="color: #999"
              >
                -
              </span>
            </a-space>
          </template>
          <template v-if="column.key === 'action'">
            <a-space>
              <a-button v-if="visible('scheduling-node-detail')" type="link" size="small" @click="handleViewNodeDetail(record)"
                >查看详情</a-button
              >
              <a-button type="link" size="small" @click="handleViewLog(record)">查看日志</a-button>
              <a-button v-if="record.childRunId && record.childChainId" type="link" size="small" @click="openChildRun(record)">子链运行 {{record.childRunId}}</a-button>
              <a-tooltip v-if="visible('scheduling-node-trigger')" :title="getTriggerNodeDisabledReason(record)">
                <span>
                  <a-popconfirm
                    title="确认在当前这次运行里重新触发本节点吗？系统会直接重置当前节点实例并重新调度。"
                    ok-text="确认触发"
                    cancel-text="取消"
                    :disabled="!canTriggerNode(record)"
                    @confirm="handleTriggerNode(record)"
                  >
                    <a-button type="link" size="small" :disabled="!canTriggerNode(record)"
                      >触发本节点</a-button
                    >
                  </a-popconfirm>
                </span>
              </a-tooltip>
              <a-tooltip v-if="visible('scheduling-node-pause')" :title="getPauseNodeDisabledReason(record)">
                <span>
                  <a-popconfirm
                    title="确认暂停当前这次运行里的本节点吗？仅影响当前 Run。"
                    ok-text="确认暂停"
                    cancel-text="取消"
                    :disabled="!canPauseNode(record)"
                    @confirm="handlePauseNode(record)"
                  >
                    <a-button type="link" size="small" :disabled="!canPauseNode(record)"
                      >暂停本节点</a-button
                    >
                  </a-popconfirm>
                </span>
              </a-tooltip>
              <a-tooltip v-if="visible('scheduling-node-resume')" :title="getResumeNodeDisabledReason(record)">
                <span>
                  <a-popconfirm
                    title="确认恢复当前这次运行里的本节点吗？仅影响当前 Run。"
                    ok-text="确认恢复"
                    cancel-text="取消"
                    :disabled="!canResumeNode(record)"
                    @confirm="handleResumeNode(record)"
                  >
                    <a-button type="link" size="small" :disabled="!canResumeNode(record)"
                      >恢复本节点</a-button
                    >
                  </a-popconfirm>
                </span>
              </a-tooltip>
              <a-tooltip v-if="visible('scheduling-node-retry')" :title="getRetryNodeDisabledReason(record)">
                <span>
                  <a-popconfirm
                    title="确认重试当前这次运行里的失败节点吗？系统会在当前 Run 内创建新的节点实例。"
                    ok-text="确认重试"
                    cancel-text="取消"
                    :disabled="!canRetryNode(record)"
                    @confirm="handleRetryNode(record)"
                  >
                    <a-button type="link" size="small" :disabled="!canRetryNode(record)"
                      >重试本节点</a-button
                    >
                  </a-popconfirm>
                </span>
              </a-tooltip>
            </a-space>
          </template>
        </template>
      </a-table>
      </details>
    </section>

    <!-- 节点详情弹窗 -->
    <a-modal v-model:open="nodeDetailVisible" title="节点执行详情" :width="900" :footer="null">
      <a-descriptions :column="2" bordered v-if="currentNodeRecord">
        <a-descriptions-item label="实例ID">{{ currentNodeRecord.id }}</a-descriptions-item>
        <a-descriptions-item label="节点编码">{{ currentNodeRecord.nodeCode }}</a-descriptions-item>
        <a-descriptions-item label="任务ID">{{ currentNodeRecord.taskId }}</a-descriptions-item>
        <a-descriptions-item label="尝试次数">{{
          currentNodeRecord.attemptNo
        }}</a-descriptions-item>
        <a-descriptions-item label="状态">
          <a-tag :color="getStatusColor(currentNodeRecord.status)">
            {{ currentNodeRecord.status }}
          </a-tag>
        </a-descriptions-item>
        <a-descriptions-item label="调度时间">{{
          currentNodeRecord.scheduledAt || '-'
        }}</a-descriptions-item>
        <a-descriptions-item label="下一次重试时间">{{
          currentNodeRecord.nextRetryAt || '-'
        }}</a-descriptions-item>
        <a-descriptions-item label="锁定者">{{
          currentNodeRecord.lockedBy || '-'
        }}</a-descriptions-item>
        <a-descriptions-item label="锁定时间">{{
          currentNodeRecord.lockTime || '-'
        }}</a-descriptions-item>
        <a-descriptions-item label="参数" :span="2">
          <pre style="max-height: 200px; overflow: auto">{{
            formatJson(currentNodeRecord.params)
          }}</pre>
        </a-descriptions-item>
        <a-descriptions-item label="结果" :span="2">
          <pre style="max-height: 200px; overflow: auto">{{
            formatJson(currentNodeRecord.result)
          }}</pre>
        </a-descriptions-item>
        <a-descriptions-item label="错误原因" :span="2">
          <pre style="max-height: 200px; overflow: auto">{{
            currentNodeRecord.errorMessage || '-'
          }}</pre>
        </a-descriptions-item>
      </a-descriptions>
    </a-modal>

    <a-modal v-if="runControlVisible" v-model:open="runControlVisible" title="本次运行：优雅排空" :footer="null">
      <p>停止派发后续节点，等待已启动任务完成。不改变自动调度开关，不强行中断业务。</p>
      <a-spin :spinning="runControlBusy">
        <template v-if="runControlStatus">
          <p>状态：{{ controlLabels[runControlStatus.phase] }}；活动执行：{{ runControlStatus.activeExecutions }}</p>
          <a-alert v-if="runControlStatus.inheritedPause" type="warning" message="父任务链仍在暂停，当前运行不能单独恢复" />
          <a-input v-model:value="runControlReason" placeholder="请输入操作原因" :maxlength="512" />
          <a-space style="margin-top: 16px">
            <a-button @click="refreshRunControl">刷新状态</a-button>
            <a-button :disabled="runControlStatus.runStatus !== 'RUNNING' || !canPauseRunControl || !runControlReason.trim() || runControlStatus.phase === 'PAUSING' || runControlStatus.phase === 'PAUSED'" @click="sendRunControl('PAUSE')">请求暂停</a-button>
            <a-button type="primary" :disabled="runControlStatus.runStatus !== 'RUNNING' || !canResumeRunControl || !runControlReason.trim() || runControlStatus.phase !== 'PAUSED' || runControlStatus.inheritedPause || runControlStatus.activeExecutions !== 0" @click="sendRunControl('RESUME')">恢复推进</a-button>
          </a-space>
        </template>
      </a-spin>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import ChainDiagram from '../components/ChainDiagram.vue'
import { latestNodeRecords, runtimeEdges, instanceElapsed } from '../components/runDiagram'
import type { ChainControlFlow } from '../components/chainFlow'
import { ref, reactive, onMounted, computed, watch } from 'vue'
import { message } from 'ant-design-vue'
import type { ColumnsType } from 'ant-design-vue/es/table'
import { useRouter, useRoute, type LocationQueryRaw } from 'vue-router'
import { ReloadOutlined } from '@ant-design/icons-vue'
import { throttle } from '../utils'
import {
  getActiveTenantId,
  resolveActiveTenantQueryValue,
  withActiveTenantQuery,
} from '../host'
import {
  chainList,
  getChainRuns,
  getChainRun,
  getChainRunNodes,
  getChainVersion,
  getChainRunNode,
  getExecutionLog,
  stopChainRun,
  getChainRunControl,
  submitChainRunControl,
  type ChainRunControlStatus,
  retryChainRun,
  triggerChainRunNode,
  retryChainRunNode,
  pauseChainRunNode,
  resumeChainRunNode,
} from '@tiny-platform/scheduling-ui/api'
import { useSchedulingHost } from '../host'
import {
  buildPlatformSchedulingQuery,
  isPlatformRuntimePath,
} from '../host'

const router = useRouter()
const route = useRoute()
const schedulingHost = useSchedulingHost()
const visible = schedulingHost.usePresentation?.(() => schedulingHost.getCurrentUser()?.activeScopeType === 'PLATFORM' ? '/platform/scheduling' : '/scheduling/chain/history') ?? (() => false)
const presentationKeys = ['scheduling-run-read','scheduling-run-nodes','scheduling-run-stop','scheduling-run-retry','scheduling-node-detail','scheduling-node-trigger','scheduling-node-retry','scheduling-node-pause','scheduling-node-resume','scheduling-run-control-read','scheduling-run-control-pause','scheduling-run-control-resume']

const runControlVisible = ref(false)
const runControlBusy = ref(false)
const runControlReason = ref('')
const runControlStatus = ref<ChainRunControlStatus>()
const runControlTarget = ref<{ chainId: string; runId: string }>()
const controlLabels = { NONE: '未暂停', PAUSING: '排空中', PAUSED: '已暂停', RESUMED: '已恢复' }
const controlContext = computed(() => {
  const user = schedulingHost.getCurrentUser()
  return JSON.stringify([user?.id, user?.activeScopeType, user?.activeScopeId, schedulingHost.getActiveTenantId(), user?.permissionsVersion, [...schedulingHost.getAuthorities()].sort(), presentationKeys.map(visible)])
})
const runControlScope = computed<'PLATFORM' | 'TENANT'>(() => schedulingHost.getCurrentUser()?.activeScopeType === 'PLATFORM' ? 'PLATFORM' : 'TENANT')
const runControlAction = (verb: string) => `${runControlScope.value === 'PLATFORM' ? 'platform:' : ''}scheduling:run-control:${verb}`
const canReadRunControl = computed(() => visible('scheduling-run-control-read') && schedulingHost.getAuthorities().includes(runControlAction('read')))
const canPauseRunControl = computed(() => visible('scheduling-run-control-pause') && schedulingHost.getAuthorities().includes(runControlAction('pause')))
const canResumeRunControl = computed(() => visible('scheduling-run-control-resume') && schedulingHost.getAuthorities().includes(runControlAction('resume')))
let controlGeneration = 0
let chainOptionsGeneration = 0
watch(controlContext, () => {
  chainOptionsGeneration++
  controlGeneration++; traceRequest++; dataSource.value=[];detailVisible.value=false;currentRecord.value=null;chainOptions.value=[]; nodesVisible.value=false;nodeRecords.value=[];runGraphNodes.value=[];runGraphEdges.value=[];runControlFlow.value=undefined;chainNodeIdMap.value={}; runControlVisible.value = false; runControlStatus.value = undefined
  runControlTarget.value = undefined; runControlReason.value = ''; runControlBusy.value = false
}, { flush: 'sync' })
async function refreshRunControl() {
  const target = runControlTarget.value
  if (!target || runControlBusy.value || !canReadRunControl.value) return
  const context = controlContext.value, generation = ++controlGeneration
  runControlBusy.value = true
  try { const result = await getChainRunControl(target.chainId, target.runId, runControlScope.value); if (context === controlContext.value && generation === controlGeneration) runControlStatus.value = result }
  catch (error: any) { if (context === controlContext.value && generation === controlGeneration) { runControlStatus.value = undefined; message.error(error.message || '读取控制状态失败') } }
  finally { if (context === controlContext.value && generation === controlGeneration) runControlBusy.value = false }
}
async function openRunControl(record: Record<string, any>) {
  if (!canReadRunControl.value) return
  controlGeneration++; runControlBusy.value = false
  const selectedChain = record.chainId ?? route.query.chainId ?? effectiveChainId.value
  if ((typeof selectedChain === 'number' && !Number.isSafeInteger(selectedChain)) || (typeof record.id === 'number' && !Number.isSafeInteger(record.id))) { message.error('运行标识精度无效，请刷新'); return }
  runControlTarget.value = { chainId: String(selectedChain), runId: String(record.id) }
  runControlStatus.value = undefined; runControlReason.value = ''; runControlVisible.value = true
  await refreshRunControl()
}
async function sendRunControl(action: 'PAUSE' | 'RESUME') {
  const target = runControlTarget.value, state = runControlStatus.value
  if (!target || !state || runControlBusy.value || !(action === 'PAUSE' ? canPauseRunControl.value : canResumeRunControl.value) || !runControlReason.value.trim()) return
  const context = controlContext.value, generation = ++controlGeneration
  runControlBusy.value = true
  try {
    const result = await submitChainRunControl(target.chainId, target.runId, { commandId: crypto.randomUUID(), action, expectedVersion: state.version, reason: runControlReason.value.trim() }, runControlScope.value)
    if (context !== controlContext.value || generation !== controlGeneration) return
    runControlStatus.value = result
    message.success(action === 'PAUSE' ? '暂停请求已受理，请刷新确认排空结果' : '已恢复推进')
  } catch (error: any) { if (context === controlContext.value && generation === controlGeneration) message.error(error.message || '运行控制失败，请刷新确认状态') }
  finally { if (context === controlContext.value && generation === controlGeneration) runControlBusy.value = false }
}

const runtimeAction = (kind: 'chain'|'node', verb: string) => visible(`scheduling-${kind === 'chain' ? 'run' : 'node'}-${verb}`) && schedulingHost.getAuthorities().includes(`${schedulingHost.getCurrentUser()?.activeScopeType === 'PLATFORM' ? 'platform:' : ''}scheduling:${kind}:${verb}`)

function resolveNavigationTenantId() {
  return resolveActiveTenantQueryValue(route.query) ?? getActiveTenantId()
}

function buildNavigationQuery(query: Record<string, unknown>): LocationQueryRaw {
  if (isPlatformRuntimePath(route.path, 'scheduling')) {
    return buildPlatformSchedulingQuery(query) as LocationQueryRaw
  }
  return withActiveTenantQuery(query, resolveNavigationTenantId()) as LocationQueryRaw
}

const query = reactive<{
  chainId: string|number | undefined
  status?: string
  triggerType?: string
  runNo?: string
  startTimeRange?: [string, string]
}>({
  chainId: undefined,
  status: undefined,
  triggerType: undefined,
  runNo: undefined,
  startTimeRange: undefined,
})

const statusOptions = [
  { value: 'SCHEDULED', label: '已调度' },
  { value: 'RUNNING', label: '运行中' },
  { value: 'SUCCESS', label: '成功' },
  { value: 'FAILED', label: '失败' },
  { value: 'PARTIAL_FAILED', label: '部分失败' },
  { value: 'CANCELLED', label: '已取消' },
  { value: 'PENDING', label: '待执行' },
  { value: 'SKIPPED', label: '已跳过' },
  { value: 'PAUSED', label: '已暂停' },
]
const triggerTypeOptions = [
  { value: 'MANUAL', label: '手动' },
  { value: 'SCHEDULE', label: '定时' },
  { value: 'RETRY', label: '重试' },
]
const chainOptions = ref<any[]>([])
const selectedChainId = ref<string|number | undefined>(undefined)
const loading = ref(false)
const refreshing = ref(false)
const dataSource = ref<any[]>([])
const detailVisible = ref(false)
const currentRecord = ref<any>(null)
const nodesVisible = ref(false)
const selectedRuntimeCode = ref<string>()
const selectedExecutionTraceId = ref<string>()
const selectedCompletionTraceId = ref<string>()
const traceLoading = ref(false)
let traceRequest = 0
const latestRuntimeNodes = computed(() => latestNodeRecords(nodeRecords.value))
const selectedRuntimeNode = computed(() => latestRuntimeNodes.value.find(n=>n.nodeCode===selectedRuntimeCode.value))
const runStates = computed(() => Object.fromEntries(latestRuntimeNodes.value.map(n=>[n.nodeCode,n.status])))
const runDurations = computed(() => Object.fromEntries(latestRuntimeNodes.value.map(n=>[n.nodeCode,instanceElapsed(n)])))
const runEdgeStates = computed(() => runtimeEdges([...runGraphEdges.value,...(runControlFlow.value?.edges||[])], latestRuntimeNodes.value))
async function selectRuntimeNode(node:any) {
  selectedRuntimeCode.value = node?.nodeCode
  selectedExecutionTraceId.value = undefined
  selectedCompletionTraceId.value = undefined
  const record = latestRuntimeNodes.value.find(n => n.nodeCode === node?.nodeCode)
  const version = ++traceRequest
  if (!record?.id) return
  traceLoading.value = true
  try {
    const detail = await getExecutionLog(String(record.id), Number(record.attemptNo) || 1)
    if (version === traceRequest) {
      // 完成确认可能发生在另一条异步 trace，不能冒充真正的执行/远端提交 trace。
      selectedExecutionTraceId.value = detail.events.find(event => event.traceId &&
        ['EXECUTION_STARTED', 'SUBMITTING', 'OUTPUT', 'RESULT', 'ACCEPTED', 'RUNNING', 'SUCCESS', 'FAILED'].includes(event.event))?.traceId
      selectedCompletionTraceId.value = detail.events.find(event => event.traceId && event.event === 'COMPLETED')?.traceId
    }
  } catch {
    // 节点状态仍可查看；日志读取失败不应伪造或推断 trace ID。
  } finally {
    if (version === traceRequest) traceLoading.value = false
  }
}
const nodeRecords = ref<any[]>([])
const runGraphNodes = ref<any[]>([])
const runGraphEdges = ref<any[]>([])
const runControlFlow = ref<ChainControlFlow>()
const nodesLoading = ref(false)
const currentRunChainId = ref<string|number | undefined>(undefined)
const currentRunIdForNodes = ref<string|number | null>(null)
const currentRunStatusForNodes = ref<string | null>(null)
const chainNodeIdMap = ref<Record<string, string|number>>({})
const nodeDetailVisible = ref(false)
const currentNodeRecord = ref<any>(null)

const effectiveChainId = computed(() => {
  const fromSelect = selectedChainId.value
  return fromSelect && !Number.isNaN(fromSelect) ? fromSelect : undefined
})

const pagination = reactive({
  current: 1,
  pageSize: 10,
  total: 0,
  showSizeChanger: true,
  pageSizeOptions: ['10', '20', '50', '100'],
  showTotal: (total: number) => `共 ${total} 条`,
})

const columns: ColumnsType<any> = [
  { title: '运行ID', dataIndex: 'id', key: 'id', width: 100 },
  { title: '运行编号', dataIndex: 'runNo', key: 'runNo', width: 200 },
  { title: '任务链 ID', dataIndex: 'chainId', key: 'chainId', width: 110 },
  { title: '版本ID', dataIndex: 'chainVersionId', key: 'chainVersionId', width: 100 },
  { title: '状态', key: 'status', width: 120 },
  { title: '可操作', key: 'operability', width: 200 },
  { title: '触发类型', key: 'triggerType', width: 120 },
  { title: '触发人', dataIndex: 'triggeredBy', key: 'triggeredBy', width: 120 },
  { title: '开始时间', dataIndex: 'startTime', key: 'startTime', width: 180 },
  { title: '结束时间', dataIndex: 'endTime', key: 'endTime', width: 180 },
  { title: '操作', key: 'action', width: 260, fixed: 'right' as const },
]

const nodeColumns: ColumnsType<any> = [
  { title: '实例ID', dataIndex: 'id', key: 'id', width: 100 },
  { title: '节点编码', dataIndex: 'nodeCode', key: 'nodeCode', width: 150 },
  { title: '任务ID', dataIndex: 'taskId', key: 'taskId', width: 100 },
  { title: '尝试次数', dataIndex: 'attemptNo', key: 'attemptNo', width: 100 },
  { title: '状态', key: 'status', width: 120 },
  { title: '可操作', key: 'operability', width: 220 },
  { title: '调度时间', dataIndex: 'scheduledAt', key: 'scheduledAt', width: 180 },
  { title: '下一次重试', dataIndex: 'nextRetryAt', key: 'nextRetryAt', width: 180 },
  { title: '错误原因', dataIndex: 'errorMessage', key: 'errorMessage', width: 200, ellipsis: true },
  { title: '操作', key: 'action', width: 470, fixed: 'right' as const },
]

const getStatusColor = (status: string) => {
  const map: Record<string, string> = {
    // 任务链运行状态
    SCHEDULED: 'blue',
    RUNNING: 'processing',
    SUCCESS: 'success',
    FAILED: 'error',
    PARTIAL_FAILED: 'orange',
    CANCELLED: 'default',
    // Task Instance 状态
    PENDING: 'default',
    RESERVED: 'warning',
    SKIPPED: 'warning',
    PAUSED: 'purple',
  }
  return map[status] || 'default'
}

const canStopRun = (record: { status?: string }) => runtimeAction('chain','stop') && record.status === 'RUNNING'

const getStopRunDisabledReason = (record: { status?: string }) => {
  if (canStopRun(record)) return undefined
  return '仅 RUNNING 的运行实例支持停止'
}

const canRetryRun = (record: { status?: string }) => {
  if (!runtimeAction('chain','retry')) return false
  return record.status === 'FAILED' || record.status === 'PARTIAL_FAILED'
}

const getRetryRunDisabledReason = (record: { status?: string }) => {
  if (canRetryRun(record)) return undefined
  return '仅失败或部分失败的运行实例支持重试'
}

const supportsNodeOperations = (record: { status?: string }) => {
  return record.status === 'RUNNING' || canRetryRun(record)
}

const formatJson = (str: string | null | undefined) => {
  if (!str) return '-'
  try {
    return JSON.stringify(JSON.parse(str), null, 2)
  } catch {
    return str
  }
}

const loadChainOptions = async () => {
  const generation = ++chainOptionsGeneration
  const pageSize = 200
  const optionLimit = 500
  const options: typeof chainOptions.value = []
  try {
    for (let current = 1; options.length < optionLimit; current++) {
      const { records = [] } = await chainList({ current, pageSize })
      if (generation !== chainOptionsGeneration) return
      options.push(...records)
      if (records.length < pageSize) break
    }
    chainOptions.value = options.slice(0, optionLimit)
  } catch (_) {
    if (generation === chainOptionsGeneration) chainOptions.value = []
  }
}

const filterChainOption = (input: string, option: any) => {
  const d = chainOptions.value.find((x) => x.id === option.value)
  if (!d) return false
  const text = `${d.name || ''} ${d.code || ''}`.toLowerCase()
  return text.includes(input.toLowerCase())
}

const chainNodeCacheKey = (chainVersionId: number, nodeCode: string) => `${chainVersionId}:${nodeCode}`

const resolveChainNodeId = (record: { chainVersionId?: number; nodeCode?: string }) => {
  if (!record.chainVersionId || !record.nodeCode) return undefined
  return chainNodeIdMap.value[chainNodeCacheKey(record.chainVersionId, record.nodeCode)]
}

const canTriggerNode = (record: { status?: string; chainVersionId?: number; nodeCode?: string; nodeType?:string }) => {
  if (!runtimeAction('node','trigger')) return false
  return (
    (!record.nodeType || record.nodeType==='TASK') &&
    currentRunStatusForNodes.value === 'RUNNING' &&
    ['PENDING', 'FAILED'].includes(record.status || '') &&
    resolveChainNodeId(record) != null
  )
}

const canPauseNode = (record: { status?: string; chainVersionId?: number; nodeCode?: string }) => {
  if (!runtimeAction('node','pause')) return false
  return ['PENDING', 'RESERVED'].includes(record.status || '') && resolveChainNodeId(record) != null
}

const canResumeNode = (record: { status?: string; chainVersionId?: number; nodeCode?: string }) => {
  if (!runtimeAction('node','resume')) return false
  return record.status === 'PAUSED' && resolveChainNodeId(record) != null
}

const canRetryNode = (record: { status?: string; chainVersionId?: number; nodeCode?: string; nodeType?:string }) => {
  if (!runtimeAction('node','retry')) return false
  return (!record.nodeType || record.nodeType==='TASK') && record.status === 'FAILED' && resolveChainNodeId(record) != null
}

const getTriggerNodeDisabledReason = (record: {
  status?: string
  chainVersionId?: number
  nodeCode?: string
}) => {
  if (resolveChainNodeId(record) == null) {
    return '未找到对应任务链节点定义，请刷新后重试'
  }
  if (currentRunStatusForNodes.value !== 'RUNNING') {
    return '仅 RUNNING 的运行实例支持手动触发节点'
  }
  if (canTriggerNode(record)) {
    return undefined
  }
  return '仅 PENDING 或 FAILED 的节点实例支持手动触发'
}

const getPauseNodeDisabledReason = (record: {
  status?: string
  chainVersionId?: number
  nodeCode?: string
}) => {
  if (resolveChainNodeId(record) == null) {
    return '未找到对应任务链节点定义，请刷新后重试'
  }
  if (canPauseNode(record)) {
    return undefined
  }
  return '仅 PENDING 或 RESERVED 的节点实例支持暂停'
}

const getResumeNodeDisabledReason = (record: {
  status?: string
  chainVersionId?: number
  nodeCode?: string
}) => {
  if (resolveChainNodeId(record) == null) {
    return '未找到对应任务链节点定义，请刷新后重试'
  }
  if (canResumeNode(record)) {
    return undefined
  }
  return '仅 PAUSED 的节点实例支持恢复'
}

const getRetryNodeDisabledReason = (record: {
  status?: string
  chainVersionId?: number
  nodeCode?: string
}) => {
  if (resolveChainNodeId(record) == null) {
    return '未找到对应任务链节点定义，请刷新后重试'
  }
  if (canRetryNode(record)) {
    return undefined
  }
  return '仅 FAILED 的节点实例支持重试'
}

const ensureChainNodeMappings = async (
  records: Array<{ chainVersionId?: number; nodeCode?: string }>,
) => {
  if (!currentRunChainId.value) return
  const missingVersionIds = Array.from(
    new Set(
      records
        .map((record) => record.chainVersionId)
        .filter((versionId): versionId is number => Boolean(versionId))
        .filter((versionId) =>
          records.some(
            (record) =>
              record.chainVersionId === versionId &&
              record.nodeCode &&
              chainNodeIdMap.value[chainNodeCacheKey(versionId, record.nodeCode)] == null,
          ),
        ),
    ),
  )
  if (!missingVersionIds.length) return

  const context=controlContext.value,target=currentRunChainId.value
  const nodeGroups = await Promise.all(
    missingVersionIds.map((versionId) => getChainVersion(currentRunChainId.value!, versionId).then(version=>version.nodes)),
  )
  if(context!==controlContext.value||target!==currentRunChainId.value)return
  const nextMap = { ...chainNodeIdMap.value }
  missingVersionIds.forEach((versionId, index) => {
    for (const node of nodeGroups[index] || []) {
      if (node?.nodeCode != null && node?.id != null) {
        nextMap[chainNodeCacheKey(versionId, node.nodeCode)] = node.id
      }
    }
  })
  chainNodeIdMap.value = nextMap
}

const loadData = async () => {
  loading.value = true
  try {
    const [startTimeFrom, startTimeTo] = query.startTimeRange || []
    const params = {
      current: pagination.current,
      pageSize: pagination.pageSize,
      status: query.status,
      triggerType: query.triggerType,
      runNo: query.runNo,
      startTimeFrom: startTimeFrom || undefined,
      startTimeTo: startTimeTo || undefined,
    }
    const res = await getChainRuns(effectiveChainId.value, params)
    dataSource.value = res.records
    if (currentRunIdForNodes.value != null) {
      currentRunStatusForNodes.value =
        res.records.find((record: any) => record.id === currentRunIdForNodes.value)?.status ?? null
    }
    pagination.total = Number(res.total) || 0
  } catch (error: any) {
    message.error(error.message || '加载数据失败')
  } finally {
    loading.value = false
  }
}

const handleSearch = throttle(() => {
  const id = query.chainId
  selectedChainId.value = id
  router.replace({
    path: route.path,
    query: buildNavigationQuery({ ...route.query, id: undefined, runId: undefined, chainId: id == null ? undefined : String(id) }),
  })
  pagination.current = 1
  loadData()
}, 500)

const handleReset = throttle(() => {
  query.chainId = undefined
  query.status = undefined
  query.triggerType = undefined
  query.runNo = undefined
  query.startTimeRange = undefined
  selectedChainId.value = undefined
  router.replace({
    path: route.path,
    query: buildNavigationQuery({}),
  })
  dataSource.value = []
  pagination.current = 1
  pagination.total = 0
  void loadData()
}, 500)

const handleRefresh = throttle(() => {
  refreshing.value = true
  loadData().finally(() => {
    refreshing.value = false
  })
}, 500)

const handlePageChange = (page: number) => {
  pagination.current = page || 1
  loadData()
}

const handlePageSizeChange = (_current: number, size: number) => {
  pagination.pageSize = size || 10
  pagination.current = 1
  loadData()
}

const handleStopRun = async (
  record: { id: number; chainId?: string|number; runNo?: string; status?: string } | Record<string, any>,
) => {
  const chainId = record.chainId || effectiveChainId.value
  if (!chainId) return
  if (!canStopRun(record)) {
    message.warning(getStopRunDisabledReason(record) || '当前运行不可停止')
    return
  }
  if (!runtimeAction('chain','stop')) {
    message.warning('当前账户没有调度运行操作权限')
    return
  }
  try {
    await stopChainRun(chainId, record.id)
    message.success(`已停止运行${record.runNo ? `: ${record.runNo}` : ''}`)
    loadData()
  } catch (error: any) {
    message.error(error.message || '停止运行失败')
  }
}

const handleRetryRun = async (
  record: { id: number; chainId?: string|number; runNo?: string; status?: string } | Record<string, any>,
) => {
  const chainId = record.chainId || effectiveChainId.value
  if (!chainId) return
  if (!canRetryRun(record)) {
    message.warning(getRetryRunDisabledReason(record) || '当前运行不可重试')
    return
  }
  if (!runtimeAction('chain','retry')) {
    message.warning('当前账户没有调度运行操作权限')
    return
  }
  try {
    await retryChainRun(chainId, record.id)
    message.success(`已提交运行重试${record.runNo ? `: ${record.runNo}` : ''}`)
    loadData()
  } catch (error: any) {
    message.error(error.message || '运行重试失败')
  }
}

const handleView = async (record: any) => {
  if (!visible('scheduling-run-read')) return
  const chainId = record.chainId || effectiveChainId.value
  if (!chainId) return
  try {
    const context = controlContext.value
    const detail = await getChainRun(chainId, record.id)
    if (context !== controlContext.value) return
    currentRecord.value = detail
    detailVisible.value = true
  } catch (error: any) {
    message.error(error.message || '获取详情失败')
  }
}

const handleViewNodes = async (record: any) => {
  if (!visible('scheduling-run-nodes')) return
  const chainId = record.chainId || effectiveChainId.value
  if (!chainId) return
  currentRunChainId.value = chainId
  selectedRuntimeCode.value = undefined
  currentRunIdForNodes.value = record.id
  currentRunStatusForNodes.value = record.status ?? null
  nodesLoading.value = true
  try {
    const context=controlContext.value,runId=record.id
    const records = await getChainRunNodes(chainId, runId)
    if(context!==controlContext.value||currentRunIdForNodes.value!==runId)return
    await ensureChainNodeMappings(records)
    if(context!==controlContext.value||currentRunIdForNodes.value!==runId)return
    nodeRecords.value = records
    runGraphNodes.value=[];runGraphEdges.value=[];runControlFlow.value=undefined
    if(record.chainVersionId) {
      const version=await getChainVersion(chainId,record.chainVersionId)
      if(context!==controlContext.value||currentRunIdForNodes.value!==runId)return
      runGraphNodes.value=version.nodes;runGraphEdges.value=version.edges
      runControlFlow.value=JSON.parse(version.definition||'{}').controlFlow
    }
    nodesVisible.value = true
  } catch (error: any) {
    message.error(error.message || '获取节点运行状态失败')
  } finally {
    nodesLoading.value = false
  }
}

const refreshCurrentRunNodes = async () => {
  if (!currentRunChainId.value || currentRunIdForNodes.value == null) return
  const records = await getChainRunNodes(currentRunChainId.value, currentRunIdForNodes.value)
  await ensureChainNodeMappings(records)
  nodeRecords.value = records
}

const handleViewNodeDetail = async (record: any) => {
  if (!visible('scheduling-node-detail')) return
  if (!currentRunChainId.value || currentRunIdForNodes.value == null) return
  try {
    const context = controlContext.value
    const detail = await getChainRunNode(
      currentRunChainId.value,
      currentRunIdForNodes.value,
      record.id,
    )
    if (context !== controlContext.value) return
    currentNodeRecord.value = detail
    nodeDetailVisible.value = true
  } catch (error: any) {
    message.error(error.message || '获取节点详情失败')
  }
}

const handleViewLog = async (record: any) => {
  try {
    const platform = isPlatformRuntimePath(route.path, 'scheduling')
    await router.push({
      path: platform ? '/platform/scheduling/task' : '/scheduling/log',
      query: buildNavigationQuery({
        ...(platform ? { panel: 'logs' } : {}),
        chainId: currentRunChainId.value,
        instanceId: String(record.id),
        attempt: record.attemptNo,
      }),
    })
  } catch (error: any) {
    message.error(error.message || '打开任务日志失败')
  }
}

const requireChainNodeId = (record: { chainVersionId?: number; nodeCode?: string }) => {
  const nodeId = resolveChainNodeId(record)
  if (nodeId == null) {
    throw new Error('未找到对应的任务链节点定义，请刷新后重试')
  }
  return nodeId
}

const handleTriggerNode = async (record: { chainVersionId?: number; nodeCode?: string }) => {
  if (!currentRunChainId.value || currentRunIdForNodes.value == null) return
  if (!canTriggerNode(record)) {
    message.warning(getTriggerNodeDisabledReason(record) || '当前节点不可触发')
    return
  }
  try {
    await triggerChainRunNode(
      currentRunChainId.value,
      currentRunIdForNodes.value,
      requireChainNodeId(record),
    )
    message.success(`已触发节点${record.nodeCode ? `: ${record.nodeCode}` : ''}`)
    await Promise.all([refreshCurrentRunNodes(), loadData()])
  } catch (error: any) {
    message.error(error.message || '触发节点失败')
  }
}

const handlePauseNode = async (record: { chainVersionId?: number; nodeCode?: string }) => {
  if (!currentRunChainId.value || currentRunIdForNodes.value == null) return
  if (!canPauseNode(record)) {
    message.warning(getPauseNodeDisabledReason(record) || '当前节点不可暂停')
    return
  }
  try {
    await pauseChainRunNode(
      currentRunChainId.value,
      currentRunIdForNodes.value,
      requireChainNodeId(record),
    )
    message.success(`已暂停节点${record.nodeCode ? `: ${record.nodeCode}` : ''}`)
    await Promise.all([refreshCurrentRunNodes(), loadData()])
  } catch (error: any) {
    message.error(error.message || '暂停节点失败')
  }
}

const handleResumeNode = async (record: { chainVersionId?: number; nodeCode?: string }) => {
  if (!currentRunChainId.value || currentRunIdForNodes.value == null) return
  if (!canResumeNode(record)) {
    message.warning(getResumeNodeDisabledReason(record) || '当前节点不可恢复')
    return
  }
  try {
    await resumeChainRunNode(
      currentRunChainId.value,
      currentRunIdForNodes.value,
      requireChainNodeId(record),
    )
    message.success(`已恢复节点${record.nodeCode ? `: ${record.nodeCode}` : ''}`)
    await Promise.all([refreshCurrentRunNodes(), loadData()])
  } catch (error: any) {
    message.error(error.message || '恢复节点失败')
  }
}

const handleRetryNode = async (record: { chainVersionId?: number; nodeCode?: string }) => {
  if (!currentRunChainId.value || currentRunIdForNodes.value == null) return
  if (!canRetryNode(record)) {
    message.warning(getRetryNodeDisabledReason(record) || '当前节点不可重试')
    return
  }
  try {
    await retryChainRunNode(
      currentRunChainId.value,
      currentRunIdForNodes.value,
      requireChainNodeId(record),
    )
    message.success(`已提交节点重试${record.nodeCode ? `: ${record.nodeCode}` : ''}`)
    await Promise.all([refreshCurrentRunNodes(), loadData()])
  } catch (error: any) {
    message.error(error.message || '节点重试失败')
  }
}

function openChildRun(record:any) {
  return router.push({path:isPlatformRuntimePath(route.path,'scheduling')?'/platform/scheduling/chain/history':'/scheduling/chain/history',query:buildNavigationQuery({chainId:record.childChainId,runId:record.childRunId})})
}
onMounted(() => { void loadChainOptions() })
watch(() => [route.query.chainId,route.query.id,route.query.runId],async () => {
  const rawQuery = route.query.chainId || route.query.id
  const fromQuery = typeof rawQuery === 'string' && /^[1-9][0-9]{0,18}$/.test(rawQuery) && BigInt(rawQuery)<=9223372036854775807n ? rawQuery : undefined
  query.chainId = fromQuery || undefined
  selectedChainId.value = query.chainId
  await loadData()
  if (fromQuery) {
    if(route.query.runId) {
      try { await handleViewNodes(await getChainRun(fromQuery,String(route.query.runId))) }
      catch { message.error('读取子链运行失败') }
    }
  }
},{immediate:true})
</script>

<style scoped>
.run-workspace{position:absolute;inset:0;min-height:540px;overflow:hidden;background:#fff}
.run-workspace :deep(.chain-designer),.run-workspace :deep(.canvas-shell),.run-workspace :deep(.diagram-canvas){position:absolute;inset:0;height:100%;min-height:0}
.run-close{position:absolute;top:0;right:0;z-index:13;width:32px;height:32px;margin:0;padding:0;font-size:24px;line-height:1;background:#fff;border:0;border-radius:0;box-shadow:none}
.run-inspector{position:absolute;right:16px;top:80px;bottom:80px;width:320px;max-width:45%;overflow:auto;z-index:10;background:white;padding:16px;border:1px solid #ddd;border-radius:8px}
.run-inspector pre{white-space:pre-wrap;overflow-wrap:anywhere;max-height:180px;overflow:auto}
.run-node-list{position:absolute;left:16px;bottom:16px;max-width:calc(100% - 90px);max-height:45%;overflow:auto;z-index:11;background:white;border:1px solid #ddd;border-radius:6px;padding:10px}
.run-node-list summary{cursor:pointer}

.content-container {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: #fff;
}

.content-card {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
  background: #fff;
}

.form-container {
  padding: 24px;
  border-bottom: 1px solid #f0f0f0;
}

.toolbar-container {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 24px;
  border-bottom: 1px solid #f0f0f0;
}

.table-container {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.table-scroll-container {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding-bottom: 12px;
}

:deep(.bottom-pagination-table) {
  min-width: 0;
  width: 100%;
}

:deep(.bottom-pagination-table .ant-table-thead > tr > th),
:deep(.bottom-pagination-table .ant-table-tbody > tr > td) {
  white-space: nowrap;
}

.pagination-container {
  position: sticky;
  bottom: 0;
  z-index: 2;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  min-height: 56px;
  padding: 12px 24px;
  border-top: 1px solid #f0f0f0;
  background: #fff;
}

.table-title {
  font-size: 16px;
  font-weight: 500;
}

.table-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.action-icon {
  cursor: pointer;
  font-size: 16px;
  color: #666;
  transition: color 0.3s;
}

.action-icon:hover {
  color: #1677ff;
}

.ml-2 {
  margin-left: 8px;
}
</style>
