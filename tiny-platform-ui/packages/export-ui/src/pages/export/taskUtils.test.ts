import { describe, expect, it } from 'vitest'

import type { ExportTask } from '@tiny-platform/export-ui/api/export'
import {
  exportTaskRowKey,
  filterTasks,
  formatDateTime,
  paginateTasks,
  statusLabel,
} from '@tiny-platform/export-ui/pages/export/taskUtils'

describe('taskUtils', () => {
  const tasks: ExportTask[] = [
    { taskId: 'task-001', id: '1', tenantId: '21', recordedRequester: '1001', status: 'PUBLISHED' },
    { taskId: 'task-002', id: '2', tenantId: '21', recordedRequester: 'Bob', status: 'RUNNING' },
    { taskId: 'task-003', id: '3', tenantId: '21', recordedRequester: 'Carol', status: 'FAILED' },
  ]

  it('should filter tasks by taskId, user and status', () => {
    expect(filterTasks(tasks, { taskId: '002', requester: '', status: undefined })).toEqual([tasks[1]])
    expect(filterTasks(tasks, { taskId: '', requester: '1001', status: undefined })).toEqual([tasks[0]])
    expect(filterTasks(tasks, { taskId: '', requester: 'bob', status: 'RUNNING' })).toEqual([tasks[1]])
    expect(filterTasks(tasks, { taskId: '', requester: '', status: 'FAILED' })).toEqual([tasks[2]])
  })

  it('should paginate filtered tasks deterministically', () => {
    expect(paginateTasks(tasks, 1, 2)).toEqual(tasks.slice(0, 2))
    expect(paginateTasks(tasks, 2, 2)).toEqual(tasks.slice(2, 3))
  })

  it('should format status label and row key', () => {
    expect(statusLabel('PUBLISHED')).toBe('已发布')
    expect(statusLabel('PREPARING')).toBe('准备中')
    expect(statusLabel('EXPIRED')).toBe('已过期')
    expect(statusLabel('SUCCESS')).toBe('SUCCESS')
    expect(statusLabel('UNKNOWN')).toBe('UNKNOWN')
    expect(statusLabel(undefined)).toBe('-')
    expect(exportTaskRowKey({ id: '9', taskId: 'task-9', tenantId: '21', recordedRequester: '1', status: 'PUBLISHED' })).toBe('task-9')
    expect(exportTaskRowKey({ taskId: '', id: '12', tenantId: '21', recordedRequester: '1', status: 'PUBLISHED' })).toBe('12')
  })

  it('should format date time safely', () => {
    expect(formatDateTime(undefined)).toBe('-')
    expect(formatDateTime('bad-time')).toBe('-')
    expect(formatDateTime('2026-03-06T09:30:15')).toContain('2026')
  })
})
