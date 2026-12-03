import { describe, expect, it } from 'vitest'
import { parseGrantLimits } from './grantAuthorityLimits'
describe('grant authority ceiling shape', () => {
  it('requires explicit mode and keeps empty bounded distinct from wide', () => {
    expect(() => parseGrantLimits('')).toThrow()
    expect(parseGrantLimits('{"mode":"BOUNDED","limits":[]}').mode).toBe('BOUNDED')
    expect(parseGrantLimits('{"mode":"UNRESTRICTED","limits":[]}').mode).toBe('UNRESTRICTED')
  })
  it.each([
    '{}', '{"mode":"UNRESTRICTED","limits":[],"owner":"7"}',
    '{"mode":"BOUNDED","limits":[{"action":"","resourceType":"item","condition":null}]}',
    '{"mode":"BOUNDED","limits":[{"action":"business:item:read","resourceType":"item","condition":"ALL"}]}',
  ])('rejects incomplete or unsupported configuration %s', json => expect(() => parseGrantLimits(json)).toThrow())
  it('rejects duplicate actions and implicit ceilings on wide mode', () => {
    const row = { action: 'business:item:read', resourceType: 'item', condition: { kind: 'constant', value: false } }
    expect(() => parseGrantLimits(JSON.stringify({ mode: 'BOUNDED', limits: [row, row] }))).toThrow()
    expect(() => parseGrantLimits(JSON.stringify({ mode: 'UNRESTRICTED', limits: [row] }))).toThrow()
  })
  it('round trips field ceilings without dropping them or accepting malformed fields', () => {
    const row = { action: 'business:item:read', resourceType: 'item', condition: { kind: 'constant', value: false }, fieldRules: { readable: ['title'], writable: [] } }
    expect(parseGrantLimits(JSON.stringify({ mode: 'BOUNDED', limits: [row] })).limits[0]).toEqual(row)
    for (const fieldRules of [null, {}, { readable: ['title', 'title'], writable: [] }, { readable: ['title'], writable: ['*'] }]) {
      expect(() => parseGrantLimits(JSON.stringify({ mode: 'BOUNDED', limits: [{ ...row, fieldRules }] }))).toThrow()
    }
  })
})
