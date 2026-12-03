import request from '@tiny-platform/ui-infrastructure/utils/request'
export interface UiActionProjection {
  actorId: number
  tenantId: number | null
  policyEpoch: number
  validUntil: string
  items: { id: number; actionKey: string; title: string; conditional: boolean }[]
}
export function getUiActionProjection(pagePath: string): Promise<UiActionProjection> {
  return request.get('/sys/navigation/ui-actions', {
    params: { pagePath },
    timeout: 30_000,
    uiProjectionForbiddenLocally: true,
  })
}
