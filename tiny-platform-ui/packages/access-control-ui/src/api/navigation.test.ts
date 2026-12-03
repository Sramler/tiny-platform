import { expect, it, vi } from 'vitest'

const request = vi.hoisted(() => ({ get: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({ default: request }))
import { getUiActionProjection } from './navigation'

it('delegates an optional projection denial to the caller without masking rejection', async () => {
  const error = { response: { status: 403 } }
  request.get.mockRejectedValueOnce(error)
  await expect(getUiActionProjection('/system/user')).rejects.toBe(error)
  expect(request.get).toHaveBeenCalledWith('/sys/navigation/ui-actions', {
    params: { pagePath: '/system/user' }, timeout: 30_000, uiProjectionForbiddenLocally: true,
  })
})
