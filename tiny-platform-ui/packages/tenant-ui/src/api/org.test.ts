import { beforeEach, expect, it, vi } from 'vitest'
const http = vi.hoisted(() => ({ get: vi.fn() }))
vi.mock('@tiny-platform/ui-infrastructure/utils/request', () => ({ default: http }))
import { getOrgById, getOrgList, getOrgTree } from './org'
beforeEach(() => vi.clearAllMocks())
it('keeps exact large IDs in the read endpoint', () => { getOrgById('9007199254740993'); expect(http.get).toHaveBeenCalledWith('/sys/org/9007199254740993') })
it.each(['0', '-1', '01', '1/units', '9223372036854775808', 9007199254740992])('rejects invalid or rounded read ID %s before sending', id => { expect(() => getOrgById(id as string)).toThrow(); expect(http.get).not.toHaveBeenCalled() })
it('uses the independent tree and flat projections', () => { getOrgList(); getOrgTree(); expect(http.get.mock.calls).toEqual([['/sys/org/list'], ['/sys/org/tree']]) })
