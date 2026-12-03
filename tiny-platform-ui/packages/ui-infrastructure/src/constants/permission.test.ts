import { expect, it } from 'vitest'
import * as identifiers from './permission'

it('loads all retained aggregate identifiers without dangling definitions', () => {
  for (const value of Object.values(identifiers)) {
    for (const action of Array.isArray(value) ? value : [value]) {
      expect(typeof action).toBe('string')
      expect(action.length).toBeGreaterThan(0)
    }
  }
})
