<template>
    <div class="examples-container">
        <a-typography-title :level="5" class="title">导出任务使用说明</a-typography-title>
        <a-typography-paragraph class="desc">
            导出任务应在各业务页面发起，例如用户列表导出、订单明细导出、用量账单导出等。
            本页作为“导出任务中心”，主要用于统一查看各类导出任务的进度、状态和下载结果，
            下方示例以 <code>demo_export_usage</code>（用量/账单型数据）作为演示数据源。
        </a-typography-paragraph>

        <a-typography-title :level="5" class="section">典型流程</a-typography-title>
        <ol class="steps">
            <li>在业务页面选择过滤条件并点击“导出”。</li>
            <li>前端调用后端导出接口：
                <ul>
                    <li><code>POST /export/sync</code>（小数据量，同步返回文件）。</li>
                    <li><code>POST /export/async</code>（范围内的后台任务，返回 taskId）。</li>
                </ul>
            </li>
            <li>异步任务提交后，返回的 <code>taskId</code> 可在本页面查询、等待完成并下载。</li>
        </ol>

        <a-typography-title :level="5" class="section">接口示例（基于 demo_export_usage）</a-typography-title>
        <div class="api-layout">
            <div class="api-card">
                <div class="api-header">
                    <span class="api-title">同步导出（小数据量）</span>
                    <a-tag color="blue">POST /export/sync</a-tag>
                </div>
                <a-typography-paragraph class="api-desc">
                    适合记录量较少、可以在一次请求中直接生成并返回文件的场景，例如几十条到几百条账单明细。
                </a-typography-paragraph>
                <a-descriptions size="small" :column="1" bordered>
                    <a-descriptions-item label="fileName">demo_export_usage</a-descriptions-item>
                    <a-descriptions-item label="columns">
                        recordTenantId、usageDate、productCode、productName、amount、currency、status
                    </a-descriptions-item>
                    <a-descriptions-item label="filters">
                        {"{"} "is_billable": true {"}"}（仅导出可计费记录）
                    </a-descriptions-item>
                </a-descriptions>
                <div class="card-actions">
                    <a-space>
                        <a-button type="primary" size="small" :loading="submittingSync" @click="triggerSyncExport">
                            发起同步导出（demo_export_usage）
                        </a-button>
                        <a-button type="link" size="small" @click="showSyncDemo">
                            查看请求示例
                        </a-button>
                    </a-space>
                </div>
            </div>

            <div class="api-card">
                <div class="api-header">
                    <span class="api-title">异步导出（大数据量）</span>
                    <a-tag color="green">POST /export/async</a-tag>
                </div>
                <a-typography-paragraph class="api-desc">
                    适合在服务端配置的总行数上限内进行异步导出，后端会创建 ExportTask 任务并在后台生成文件，完成后在本页查看状态并下载。
                </a-typography-paragraph>
                <a-descriptions size="small" :column="1" bordered>
                    <a-descriptions-item label="fileName">demo_export_usage</a-descriptions-item>
                    <a-descriptions-item label="columns">
                        与同步导出相同，保持列定义一致，便于统一报表。
                    </a-descriptions-item>
                    <a-descriptions-item label="filters">
                        {"{"} "is_billable": true {"}"} 或按日期区间、记录所属租户ID等条件构造查询。
                    </a-descriptions-item>
                </a-descriptions>
                <div class="card-actions">
                    <a-space>
                        <a-button type="primary" size="small" :loading="submittingAsync" @click="triggerAsyncExport">
                            发起异步导出任务（demo_export_usage）
                        </a-button>
                        <a-button type="link" size="small" @click="showAsyncDemo">
                            查看请求示例
                        </a-button>
                    </a-space>
                </div>
            </div>
        </div>

        <a-alert class="hint" message="提示" type="info" show-icon
            description="提交后请在本页通过 taskId 查看进度，状态为 PUBLISHED 后，具有独立下载权限才可下载。" />
    </div>
</template>

<script setup lang="ts">
import { h, onBeforeUnmount, ref, watch } from 'vue'
import { Modal, message } from 'ant-design-vue'
import { exportSync, exportAsync, exportExpected } from '@tiny-platform/export-ui/api/export'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
const { user } = useAuth()
let disposed = false, contextGeneration = 0
const submittingSync = ref(false), submittingAsync = ref(false)
let syncAbort: AbortController | undefined, asyncAbort: AbortController | undefined
watch(user, () => { contextGeneration++; syncAbort?.abort(); asyncAbort?.abort(); submittingSync.value = false; submittingAsync.value = false }, { deep: true, flush: 'sync' })
onBeforeUnmount(() => { disposed = true; syncAbort?.abort(); asyncAbort?.abort() })

function buildDemoExportRequest() {
    return {
        fileName: 'demo_export_usage',
        pageSize: 5000,
        sheets: [
            {
                name: '用量明细',
                dataset: 'demo_export_usage',
                filters: {
                    billable: true,
                },
                // 简化的列定义：字段名需与原生数据集字段契约一致
                columns: [
                    { title: '记录所属租户ID', field: 'recordTenantId' },
                    { title: '用量日期', field: 'usageDate' },
                    { title: '产品编码', field: 'productCode' },
                    { title: '产品名称', field: 'productName' },
                    { title: '套餐档位', field: 'planTier' },
                    { title: '区域', field: 'region' },
                    { title: '用量', field: 'usageQty' },
                    { title: '单位', field: 'unit' },
                    { title: '单价', field: 'unitPrice' },
                    { title: '金额', field: 'amount' },
                    { title: '币种', field: 'currency' },
                    { title: '税率', field: 'taxRate' },
                    { title: '是否计费', field: 'billable' },
                    { title: '状态', field: 'status' },
                ].map(column => ({ ...column, children: [], metadata: {} })),
                aggregate: null, options: {},
            },
        ],
    }
}

function showSyncDemo() {
    const demoExportRequest = buildDemoExportRequest()
    Modal.info({
        title: '同步导出示例（demo_export_usage）',
        width: 520,
        content: () =>
            h('pre', { class: 'modal-code' }, [
                `POST /export/prepare/sync\n`,
                `Content-Type: application/json\n\n`,
                JSON.stringify({ commandId: crypto.randomUUID(), request: demoExportRequest, ...exportExpected(user.value) }, null, 2) + '\n\n然后 POST /export/sync，仅提交返回的 previewId 与 commandId。',
                `\n仅提交返回的 previewId 与 commandId；身份或作用域变化后必须重新发起。\n总行数上限 10,000，总单元格上限 250,000，超限请求会拒绝。`
            ].join('')),
        onOk: () => message.success('示例仅供参考，请在业务页触发实际导出')
    })
}

function showAsyncDemo() {
    const demoExportRequest = buildDemoExportRequest()
    Modal.info({
        title: '异步导出示例（demo_export_usage）',
        width: 520,
        content: () =>
            h('pre', { class: 'modal-code' }, [
                `POST /export/prepare/async\n`,
                `Content-Type: application/json\n\n`,
                JSON.stringify(
                    {
                        commandId: crypto.randomUUID(), request: demoExportRequest, ...exportExpected(user.value),
                    },
                    null,
                    2,
                ),
                `\n仅提交返回的 previewId 与 commandId；身份或作用域变化后必须重新发起。\n总行数上限 10,000，总单元格上限 250,000，超限请求会拒绝。`
            ].join('')),
        onOk: () => message.success('示例仅供参考，请在业务页触发实际导出')
    })
}

async function triggerSyncExport() {
    if (submittingSync.value) return
    submittingSync.value = true; const controller = new AbortController(); syncAbort = controller
    const principal = user.value;const generation = contextGeneration;const live = () => !disposed && contextGeneration === generation && user.value === principal
    try {
        const demoExportRequest = buildDemoExportRequest()
        const blob = await exportSync({ commandId: crypto.randomUUID(), request: demoExportRequest }, principal, live, controller.signal)
        if (!live()) return
        const url = window.URL.createObjectURL(blob)
        const a = document.createElement('a')
        a.href = url
        a.download = 'demo_export_usage.xlsx'
        a.click()
        window.URL.revokeObjectURL(url)
        message.success('已发起同步导出（demo_export_usage），请查看下载的文件')
    } catch (error: any) {
        if (live()) message.error('同步导出示例调用失败：' + (error?.message || '未知错误'))
    } finally { if (live()) submittingSync.value = false }
}

async function triggerAsyncExport() {
    if (submittingAsync.value) return
    submittingAsync.value = true; const controller = new AbortController(); asyncAbort = controller
    const principal = user.value;const generation = contextGeneration;const live = () => !disposed && contextGeneration === generation && user.value === principal
    try {
        const demoExportRequest = buildDemoExportRequest()
        const res = await exportAsync({ commandId: crypto.randomUUID(), request: demoExportRequest }, principal, live, controller.signal)
        if (!live()) return
        if (res.subjectId !== String(principal?.userId ?? principal?.id ?? '') || res.scopeType !== principal?.activeScopeType || res.scopeId !== (principal?.activeScopeId == null ? null : String(principal.activeScopeId))) throw new Error('导出回执与当前身份或作用域不一致')
        const taskId = res.taskId
        if (taskId) {
            message.success(`异步导出任务已创建，taskId=${taskId}，可在列表中刷新查看`)
        } else {
            message.success('异步导出任务已提交，请在列表中刷新查看')
        }
    } catch (error: any) {
        if (live()) message.error('异步导出示例调用失败：' + (error?.message || '未知错误'))
    } finally { if (live()) submittingAsync.value = false }
}
</script>

<style scoped>
.examples-container {
    padding: 24px;
}

.title {
    margin-bottom: 12px;
}

.desc {
    color: #595959;
    margin-bottom: 16px;
}

.section {
    margin-top: 16px;
    margin-bottom: 8px;
}

.steps {
    margin: 0 0 12px 16px;
    padding: 0;
}

.steps li {
    margin-bottom: 6px;
    color: #595959;
}

.steps code {
    background: #f5f5f5;
    padding: 0 4px;
    border-radius: 2px;
}

.api-layout {
    display: flex;
    flex-direction: column;
    gap: 12px;
}

.api-card {
    border: 1px solid #f0f0f0;
    border-radius: 4px;
    padding: 12px 16px;
    background: #fafafa;
}

.api-header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: 8px;
}

.api-title {
    font-weight: 500;
    color: #262626;
}

.api-desc {
    color: #595959;
    margin-bottom: 8px;
}

.card-actions {
    margin-top: 8px;
    text-align: right;
}

.modal-code {
    background: #f5f5f5;
    padding: 12px;
    border-radius: 4px;
    font-family: Menlo, Monaco, Consolas, "Courier New", monospace;
    font-size: 12px;
    line-height: 1.6;
    white-space: pre-wrap;
    margin: 0;
}

.hint {
    margin-top: 16px;
}
</style>
