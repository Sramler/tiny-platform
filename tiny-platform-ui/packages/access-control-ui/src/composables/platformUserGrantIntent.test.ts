import { describe, expect, it } from 'vitest'
import { clearPlatformUserGrantIntent, preparePlatformUserGrantIntent, takePlatformUserGrantIntent } from './platformUserGrantIntent'

const target = { userId: '9223372036854775807', username: 'selected', displayName: '所选用户' }

describe('platform user role application navigation', () => {
  it('consumes the latest selection once, preserving the exact target ID', () => {
    const first = preparePlatformUserGrantIntent(17, { userId: 23, username: 'earlier' })!
    const last = preparePlatformUserGrantIntent(17, target)!
    clearPlatformUserGrantIntent(first)
    expect(takePlatformUserGrantIntent(first, 23, 17)).toBeUndefined()
    expect(takePlatformUserGrantIntent(last, target.userId, '17')).toEqual(target)
    expect(takePlatformUserGrantIntent(last, target.userId, 17)).toBeUndefined()
  })

  it.each([[23, 17], [target.userId, 18], [[target.userId], 17]])('discards a mismatched destination or actor', (id, actor) => {
    const key = preparePlatformUserGrantIntent(17, target)
    expect(takePlatformUserGrantIntent(key, id, actor)).toBeUndefined()
    expect(takePlatformUserGrantIntent(key, target.userId, 17)).toBeUndefined()
  })
})
