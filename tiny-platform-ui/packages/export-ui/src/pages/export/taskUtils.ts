import type { ExportTask } from '@tiny-platform/export-ui/api/export'

export interface ExportTaskQuery {
  taskId: string
  requester: string
  status?: string
}

export function filterTasks(tasks: ExportTask[], query: ExportTaskQuery): ExportTask[] {
  const taskId = (query.taskId || '').trim().toLowerCase()
  const requester = (query.requester || '').trim().toLowerCase()
  const status = query.status
  return tasks.filter((task) => {
    const matchTask = taskId ? (task.taskId || '').toLowerCase().includes(taskId) : true
    const matchUser = requester
      ? (task.recordedRequester || '').toLowerCase().includes(requester)
      : true
    const matchStatus = status ? task.status === status : true
    return matchTask && matchUser && matchStatus
  })
}

export function paginateTasks(tasks: ExportTask[], current: number, pageSize: number): ExportTask[] {
  const safeCurrent = Number(current) || 1
  const safePageSize = Number(pageSize) || 10
  const start = (safeCurrent - 1) * safePageSize
  return tasks.slice(start, start + safePageSize)
}

export function exportTaskRowKey(record: ExportTask & { id?: string }): string {
  return String(record.taskId || record.id)
}

export function statusLabel(status?: string): string {
  switch (status) {
    case 'PREPARING':
      return '准备中'
    case 'PENDING':
      return '排队中'
    case 'RUNNING':
      return '运行中'
    case 'PUBLISHED':
      return '已发布'
    case 'DELIVERED':
      return '已下载'
    case 'FAILED':
      return '失败'
    case 'EXPIRED':
      return '已过期'
    default:
      return status || '-'
  }
}

export function taskProgressStatus(status: string): 'exception' | 'success' | 'active' {
  if (status === 'FAILED') return 'exception'
  return status === 'PUBLISHED' || status === 'DELIVERED' ? 'success' : 'active'
}

export function formatDateTime(val?: string | null): string {
  if (!val) return '-'
  const date = new Date(val)
  if (Number.isNaN(date.getTime())) return '-'
  return date.toLocaleString('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false,
  })
}
