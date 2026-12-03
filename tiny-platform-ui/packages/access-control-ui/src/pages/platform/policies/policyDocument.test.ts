import { describe, expect, it } from 'vitest'
import { baseEpoch, candidateForSubmit, conditionError, defaultCondition, readDocument, type Attribute } from './policyDocument'
const attrs: Attribute[] = [{ namespace: 'RESOURCE', name: 'owner', type: 'TEXT' }, { namespace: 'RESOURCE', name: 'revision', type: 'INTEGER' }]
const document = () => ({ schemaVersion: 2, release: { epoch: 18, policies: [], platformConstraints: [], configurationChanges: { operations: [{ baseRevision: 3, baseDigest: 'op', definitions: [], bindings: [] }], baselines: [{ family: 'SELF_SERVICE', scopeType: 'PLATFORM', baseRevision: 2, baseDigest: 'baseline', enabled: true, rules: [] }] } } })
describe('structured policy draft', () => {
  it('keeps the original draft base when the background list advances', () => { expect(baseEpoch(JSON.stringify(document()), '19')).toBe('17') })
  it('omits unchanged catalogue and baselines without modifying the editor draft', () => {
    const draft = JSON.stringify(document()), sent = readDocument(candidateForSubmit(draft, draft))!
    expect(sent.schemaVersion).toBe(1); expect(sent.release.configurationChanges).toBeUndefined()
    expect(readDocument(draft)!.release.configurationChanges!.operations).toHaveLength(1)
  })
  it('retains only changed baseline groups and their concurrency evidence', () => {
    const base = JSON.stringify(document()), draft = document(); draft.release.configurationChanges.baselines[0].enabled = false
    const changes = readDocument(candidateForSubmit(JSON.stringify(draft), base))!.release.configurationChanges!
    expect(changes.operations).toEqual([]); expect(changes.baselines).toEqual(draft.release.configurationChanges.baselines)
    expect(changes.baselines[0].baseDigest).toBe('baseline')
  })
  it('does not render malformed advanced collection shapes as structured rows', () => {
    const d = document(); (d.release.policies as unknown[]).push(null)
    expect(readDocument(JSON.stringify(d))).toBeNull()
    const bad = document(); (bad.release.configurationChanges.baselines[0] as unknown as Record<string, unknown>).rules = 'invalid'
    expect(readDocument(JSON.stringify(bad))).toBeNull()
  })
  it('preserves advanced malformed documents for controlled server validation', () => { expect(candidateForSubmit('advanced', '{}')).toBe('advanced') })
  it('new rules start with a false condition rather than an implicit allow', () => { expect(defaultCondition('constant', attrs)).toEqual({ kind: 'constant', value: false }) })
  it('checks registered attribute types and keeps signed 64 bit literals exact', () => {
    const c = { kind: 'compare', attribute: { namespace: 'RESOURCE', name: 'revision' }, operator: 'LTE', expected: { kind: 'integer', value: '9223372036854775807' } }
    expect(conditionError(c, attrs)).toBe('')
    expect(conditionError({ ...c, expected: { kind: 'integer', value: '9223372036854775808' } }, attrs)).toContain('64')
    expect(conditionError({ ...c, attribute: { namespace: 'RESOURCE', name: 'owner' } }, attrs)).not.toBe('')
    expect(conditionError({ ...c, attribute: { namespace: 'RESOURCE', name: 'unknown' } }, attrs)).not.toBe('')
  })
  it('rejects empty and overly nested groups and never drops unknown conditions', () => {
    expect(conditionError({ kind: 'all', conditions: [] }, attrs)).not.toBe('')
    expect(conditionError({ kind: 'future' }, attrs)).toContain('原配置')
    let c: Record<string, unknown> = { kind: 'constant', value: true }; for (let n = 0; n < 26; n++) c = { kind: 'not', condition: c }
    expect(conditionError(c, attrs)).toContain('层级')
  })
})
