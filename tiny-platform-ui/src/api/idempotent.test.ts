import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  get: vi.fn(),
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({
  default: {
    get: mocks.get,
  },
}))

const emptyWindow = {
  windowMinutes: 60,
  windowStartEpochMillis: 1741431600000,
  windowEndEpochMillis: 1741435200000,
  passCount: 0,
  hitCount: 0,
  successCount: 0,
  failureCount: 0,
  storeErrorCount: 0,
  validationRejectCount: 0,
  rejectCount: 0,
  totalCheckCount: 0,
  conflictRate: 0,
  storageErrorRate: 0,
}

describe('idempotent API', () => {
  beforeEach(() => {
    vi.resetModules()
    mocks.get.mockReset()
  })

  it('opts only the workbench summary and top keys into local recovery and a 15 second deadline', async () => {
    const { getIdempotentMetrics, getIdempotentTopKeys } = await import('@tiny-platform/idempotent-ui/api/idempotent')
    mocks.get.mockResolvedValueOnce({ ...emptyWindow, passCount: '0', success: true, activeTenantId: null })
      .mockResolvedValueOnce({ topKeys: [] })
    await expect(getIdempotentMetrics(undefined, true)).resolves.toEqual(emptyWindow)
    await expect(getIdempotentTopKeys(5, undefined, true)).resolves.toEqual([])
    const dashboard = { dashboardMetricsErrorsLocally: true, timeout: 15_000 }
    expect(mocks.get).toHaveBeenNthCalledWith(1, '/metrics/idempotent', dashboard)
    expect(mocks.get).toHaveBeenNthCalledWith(2, '/metrics/idempotent/top-keys', { ...dashboard, params: { limit: 5 } })
  })

  it('rejects malformed dashboard summaries even when the transport succeeded', async () => {
    const { getIdempotentMetrics } = await import('@tiny-platform/idempotent-ui/api/idempotent')
    for (const response of [
      null, { passCount: 0 }, { ...emptyWindow, hitCount: false }, { ...emptyWindow, storeErrorCount: -1 },
      { ...emptyWindow, storageErrorRate: '' }, { ...emptyWindow, conflictRate: 'invalid' },
      { ...emptyWindow, success: false }, { ...emptyWindow, activeTenantId: 3 },
    ]) {
      mocks.get.mockResolvedValueOnce(response)
      await expect(getIdempotentMetrics(undefined, true)).rejects.toMatchObject({ code: 'bad_response' })
    }
  })

  it('rejects missing dashboard rankings and malformed entries and preserves numeric counts', async () => {
    const { getIdempotentTopKeys } = await import('@tiny-platform/idempotent-ui/api/idempotent')
    for (const response of [
      {}, { topKeys: null }, { topKeys: [null] }, { topKeys: [{ key: ' ', count: 0 }] },
      { topKeys: [{ key: 'orders' }] }, { topKeys: [{ key: 'orders', count: null }] },
    ]) {
      mocks.get.mockResolvedValueOnce(response)
      await expect(getIdempotentTopKeys(5, undefined, true)).rejects.toMatchObject({ code: 'bad_response' })
    }
    mocks.get.mockResolvedValueOnce({ topKeys: [{ key: 'orders', count: '2' }] })
    await expect(getIdempotentTopKeys(5, undefined, true)).resolves.toEqual([{ key: 'orders', count: 2 }])
  })

  it('should normalize metrics and top key payloads', async () => {
    const { getIdempotentMetrics, getIdempotentMqMetrics, getIdempotentTopKeys } =
      await import('@tiny-platform/idempotent-ui/api/idempotent')

    mocks.get
      .mockResolvedValueOnce({
        windowMinutes: '60',
        windowStartEpochMillis: '1741431600000',
        windowEndEpochMillis: '1741435200000',
        passCount: '12',
        hitCount: 3,
        successCount: '10',
        failureCount: 2,
        storeErrorCount: '1',
        validationRejectCount: '4',
        rejectCount: '7',
        totalCheckCount: '20',
        conflictRate: '0.15',
        storageErrorRate: 0.05,
      })
      .mockResolvedValueOnce({
        topKeys: [
          { key: 'POST /sys/users', count: '8' },
          { key: 'POST /process/start', count: 3 },
        ],
      })
      .mockResolvedValueOnce({
        windowMinutes: '60',
        windowStartEpochMillis: '1741431600000',
        windowEndEpochMillis: '1741435200000',
        successCount: '18',
        failureCount: 2,
        duplicateRate: '0.08',
      })

    await expect(getIdempotentMetrics()).resolves.toEqual({
      windowMinutes: 60,
      windowStartEpochMillis: 1741431600000,
      windowEndEpochMillis: 1741435200000,
      passCount: 12,
      hitCount: 3,
      successCount: 10,
      failureCount: 2,
      storeErrorCount: 1,
      validationRejectCount: 4,
      rejectCount: 7,
      totalCheckCount: 20,
      conflictRate: 0.15,
      storageErrorRate: 0.05,
    })

    await expect(getIdempotentTopKeys(6)).resolves.toEqual([
      { key: 'POST /sys/users', count: 8 },
      { key: 'POST /process/start', count: 3 },
    ])

    await expect(getIdempotentMqMetrics()).resolves.toEqual({
      windowMinutes: 60,
      windowStartEpochMillis: 1741431600000,
      windowEndEpochMillis: 1741435200000,
      successCount: 18,
      failureCount: 2,
      duplicateRate: 0.08,
    })

    expect(mocks.get).toHaveBeenNthCalledWith(1, '/metrics/idempotent')
    expect(mocks.get).toHaveBeenNthCalledWith(2, '/metrics/idempotent/top-keys', {
      params: { limit: 6 },
    })
    expect(mocks.get).toHaveBeenNthCalledWith(3, '/metrics/idempotent/mq')
  })

  it('should pass activeTenantId query params when requested', async () => {
    const { getIdempotentMetrics, getIdempotentMqMetrics, getIdempotentTopKeys } =
      await import('@tiny-platform/idempotent-ui/api/idempotent')

    mocks.get
      .mockResolvedValueOnce({})
      .mockResolvedValueOnce({ topKeys: [] })
      .mockResolvedValueOnce({})

    await getIdempotentMetrics(8)
    await getIdempotentTopKeys(10, 8)
    await getIdempotentMqMetrics(8)

    expect(mocks.get).toHaveBeenNthCalledWith(1, '/metrics/idempotent', {
      params: { activeTenantId: 8 },
    })
    expect(mocks.get).toHaveBeenNthCalledWith(2, '/metrics/idempotent/top-keys', {
      params: { limit: 10, activeTenantId: 8 },
    })
    expect(mocks.get).toHaveBeenNthCalledWith(3, '/metrics/idempotent/mq', {
      params: { activeTenantId: 8 },
    })
  })
})
