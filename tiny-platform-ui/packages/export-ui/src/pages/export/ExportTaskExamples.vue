<template>
  <div class="examples-container">
    <a-typography-title :level="5">导出用量明细</a-typography-title>
    <a-typography-paragraph>
      本示例导出当前作用域内允许访问的可计费用量记录。文件可以直接下载时会自动开始下载；后台生成时，可凭任务编号在列表中查看进度。
    </a-typography-paragraph>
    <a-space>
      <a-button type="primary" size="small" :loading="submitting" @click="exportExample">导出示例数据</a-button>
      <a-button type="link" size="small" @click="showRequest">查看请求内容</a-button>
    </a-space>
  </div>
</template>

<script setup lang="ts">
import { h } from 'vue'
import { Modal, message } from 'ant-design-vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { useExportAction } from './useExportAction'

const { user } = useAuth()
const { submitting, submit } = useExportAction(user, () => !!user.value)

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

function showRequest() {
  Modal.info({
    title: '用量明细导出请求',
    width: 520,
    content: () => h('pre', { class: 'modal-code' }, JSON.stringify(buildDemoExportRequest(), null, 2)),
  })
}

function exportExample() {
  return submit(buildDemoExportRequest, 'demo_export_usage.xlsx', taskId => {
    message.success(`导出任务已创建，任务编号 ${taskId}，可在列表中查看进度。`)
  })
}
</script>

<style scoped>
.examples-container {
  padding: 24px;
}

.modal-code {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
</style>
