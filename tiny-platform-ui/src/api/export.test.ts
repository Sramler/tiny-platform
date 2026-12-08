import { beforeEach, describe, expect, it, vi } from 'vitest'

const requestState = vi.hoisted(() => ({
  get: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({
  default: {
    get: requestState.get,
  },
}))

describe('exportApi', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('should request export task list', async () => {
    requestState.get.mockResolvedValue([{ taskId: 'task-1' }])
    const { exportApi } = await import('@tiny-platform/export-ui/api/export')

    const result = await exportApi.listTasks(false)

    expect(requestState.get).toHaveBeenCalledWith('/sys/export/tasks', { timeout: 30_000, readTimeoutLocally: true })
    expect(result).toEqual([{ taskId: 'task-1' }])
  })

  it('should request single export task detail', async () => {
    requestState.get.mockResolvedValue({ taskId: '12345678-1234-1234-1234-123456789abc' })
    const { exportApi } = await import('@tiny-platform/export-ui/api/export')

    const result = await exportApi.getTask(true, '12345678-1234-1234-1234-123456789abc')

    expect(requestState.get).toHaveBeenCalledWith('/platform/export/tasks/12345678-1234-1234-1234-123456789abc', { timeout: 30_000, readTimeoutLocally: true })
    expect(result).toEqual({ taskId: '12345678-1234-1234-1234-123456789abc' })
  })
  it('requires an explicit scope and rejects invalid task references before HTTP', async () => {
    const { exportApi } = await import('@tiny-platform/export-ui/api/export')
    expect(() => exportApi.listTasks(undefined as unknown as boolean)).toThrow()
    for (const task of ['../task', 'task?download=true', '', 123]) expect(() => exportApi.getTask(false, task as string)).toThrow()
    expect(requestState.get).not.toHaveBeenCalled()
  })

})
