import request from '@tiny-platform/ui-infrastructure/utils/request'
import { ServiceRequestError } from '@tiny-platform/ui-infrastructure/utils/serviceRequestError'

export interface IdempotentMetricsSnapshot {
  windowMinutes: number
  windowStartEpochMillis: number
  windowEndEpochMillis: number
  passCount: number
  hitCount: number
  successCount: number
  failureCount: number
  storeErrorCount: number
  validationRejectCount: number
  rejectCount: number
  totalCheckCount: number
  conflictRate: number
  storageErrorRate: number
}

export interface IdempotentTopKey {
  key: string
  count: number
}

export interface IdempotentMqMetricsSnapshot {
  windowMinutes: number
  windowStartEpochMillis: number
  windowEndEpochMillis: number
  successCount: number
  failureCount: number
  duplicateRate: number
}

function buildActiveTenantParams(activeTenantId?: number) {
  if (typeof activeTenantId === 'number' && activeTenantId > 0) {
    return { params: { activeTenantId } }
  }
  return undefined
}

const dashboardMetricsRequest = { dashboardMetricsErrorsLocally: true, timeout: 15_000 }

function invalidDashboardMetrics() {
  return new ServiceRequestError('bad_response', '工作台指标响应格式错误')
}

function checkDashboardPayload(response: unknown): asserts response is Record<string, unknown> {
  if (!response || typeof response !== 'object' || Array.isArray(response)
    || ('success' in response && response.success !== true)
    || ('activeTenantId' in response && response.activeTenantId !== null)) {
    throw invalidDashboardMetrics()
  }
}

function dashboardNumber(value: unknown, rate = false): number {
  if (typeof value !== 'number' && (typeof value !== 'string' || !value.trim())) throw invalidDashboardMetrics()
  const numeric = Number(value)
  if (!Number.isFinite(numeric) || numeric < 0 || (rate ? numeric > 1 : !Number.isInteger(numeric))) {
    throw invalidDashboardMetrics()
  }
  return numeric
}

export async function getIdempotentMetrics(activeTenantId?: number, dashboard = false): Promise<IdempotentMetricsSnapshot> {
  const activeTenantParams = buildActiveTenantParams(activeTenantId)
  const response = activeTenantParams
    ? await request.get<any>('/metrics/idempotent', activeTenantParams)
    : dashboard
      ? await request.get<any>('/metrics/idempotent', dashboardMetricsRequest)
      : await request.get<any>('/metrics/idempotent')
  const dashboardRead = dashboard && !activeTenantParams
  if (dashboardRead) checkDashboardPayload(response)
  function field(name: keyof IdempotentMetricsSnapshot, fallback = 0) {
    const value = response?.[name]
    return dashboardRead
      ? dashboardNumber(value, name === 'conflictRate' || name === 'storageErrorRate')
      : Number(value ?? fallback)
  }
  const snapshot = {
    windowMinutes: field('windowMinutes', 60),
    windowStartEpochMillis: field('windowStartEpochMillis'),
    windowEndEpochMillis: field('windowEndEpochMillis'),
    passCount: field('passCount'),
    hitCount: field('hitCount'),
    successCount: field('successCount'),
    failureCount: field('failureCount'),
    storeErrorCount: field('storeErrorCount'),
    validationRejectCount: field('validationRejectCount'),
    rejectCount: field('rejectCount'),
    totalCheckCount: field('totalCheckCount'),
    conflictRate: field('conflictRate'),
    storageErrorRate: field('storageErrorRate'),
  }
  if (dashboardRead && (!snapshot.windowMinutes || snapshot.windowEndEpochMillis < snapshot.windowStartEpochMillis)) {
    throw invalidDashboardMetrics()
  }
  return snapshot
}

export async function getIdempotentTopKeys(limit = 5, activeTenantId?: number, dashboard = false): Promise<IdempotentTopKey[]> {
  const query = buildActiveTenantParams(activeTenantId)
  const response = await request.get<any>('/metrics/idempotent/top-keys', {
    ...(dashboard && !query ? dashboardMetricsRequest : {}),
    params: {
      limit,
      ...(query?.params ?? {}),
    },
  })
  if (dashboard && !query) {
    checkDashboardPayload(response)
    if (!Array.isArray(response.topKeys)) throw invalidDashboardMetrics()
    return response.topKeys.map(item => {
      if (typeof item?.key !== 'string' || !item.key.trim()) throw invalidDashboardMetrics()
      return { key: item.key, count: dashboardNumber(item.count) }
    })
  }
  const topKeys = Array.isArray(response?.topKeys) ? response.topKeys : []
  return topKeys.map((item: any) => ({
    key: String(item?.key ?? ''),
    count: Number(item?.count ?? 0),
  }))
}

export async function getIdempotentMqMetrics(activeTenantId?: number): Promise<IdempotentMqMetricsSnapshot> {
  const activeTenantParams = buildActiveTenantParams(activeTenantId)
  const response = activeTenantParams
    ? await request.get<any>('/metrics/idempotent/mq', activeTenantParams)
    : await request.get<any>('/metrics/idempotent/mq')
  return {
    windowMinutes: Number(response?.windowMinutes ?? 60),
    windowStartEpochMillis: Number(response?.windowStartEpochMillis ?? 0),
    windowEndEpochMillis: Number(response?.windowEndEpochMillis ?? 0),
    successCount: Number(response?.successCount ?? 0),
    failureCount: Number(response?.failureCount ?? 0),
    duplicateRate: Number(response?.duplicateRate ?? 0),
  }
}
