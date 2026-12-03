import { describe, it, expect } from 'vitest'
import { isResourceIdentifier } from './resourceIdentifier'
describe('resource identifier syntax', () => {
  it.each(['menu', 'dict-item-create', '1-resource', 'a'.repeat(100)])('accepts %s', value => expect(isResourceIdentifier(value)).toBe(true))
  it.each(['', 'platformUsers', 'identity.global.read', 'user_name', 'access:user:read', 'double--dash', '-leading', 'trailing-', 'space name', 'name\n', 'a'.repeat(101)])('rejects %s without silently rewriting input', value => expect(isResourceIdentifier(value)).toBe(false))
})
