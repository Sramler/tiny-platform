import { describe, expect, it } from 'vitest'
import type { StructuredRuleDraft } from './api/numbering'
import { validateStructuredRuleDraft } from './ruleEditor'

const draft = (): StructuredRuleDraft => ({
  ruleCode: 'ORDER', encodingMode: 'AUTO', duplicatePolicy: 'REJECT',
  gapPolicy: 'ALLOW_WITH_AUDIT', synchronizationPolicy: 'SNAPSHOT_ON_GENERATE',
  identifier: true, resetCycle: 'NEVER', timezone: 'Asia/Shanghai', initialValue: 1,
  step: 1, elements: [{ elementId: 'e_1', order: 0, type: 'SEQUENCE', length: 6, includedInSequencePartition: false }],
})

describe('numbering rule editor validation', () => {
  it('accepts a valid automatic rule', () => expect(validateStructuredRuleDraft(draft())).toEqual([]))

  it('rejects automatic rules without elements', () => {
    const value = draft(); value.elements = []
    expect(validateStructuredRuleDraft(value)).toContain('自动编码至少需要一个编号元素')
  })

  it('rejects multiple generators', () => {
    const value = draft(); value.elements.push({ elementId: 'e_2', order: 1, type: 'CHAR_SEQUENCE', length: 4, literal: 'A', format: 'UPPER', includedInSequencePartition: false })
    expect(validateStructuredRuleDraft(value)).toContain('数字流水、字符流水和通用标识最多只能存在一个')
  })

  it('rejects invalid custom character sequences', () => {
    const value = draft(); value.elements = [{ elementId: 'e_1', order: 0, type: 'CHAR_SEQUENCE', length: 2, literal: 'Z', format: 'CUSTOM', sourceRef: 'AAB', includedInSequencePartition: false }]
    expect(validateStructuredRuleDraft(value).some(error => error.includes('字符集'))).toBe(true)
  })

  it('accepts manual numbering without elements', () => {
    const value = draft(); value.encodingMode = 'MANUAL'; value.elements = []
    expect(validateStructuredRuleDraft(value)).toEqual([])
  })
})
