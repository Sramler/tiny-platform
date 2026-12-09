import { describe, expect, it, vi } from 'vitest'

import { createUserSearchEntry } from './approvalUserSearchEntry'
import { selectApprovalUser, setModelProperty } from './approvalAssignmentWrite'

describe('approval assignment write primitives', () => {
  it('writes a selected user id into camunda:assignee through the commandStack', () => {
    const execute = vi.fn()
    const element = { businessObject: { get: vi.fn() } }

    expect(selectApprovalUser({ execute }, element, { label: '张三 · ID 4711', value: '4711' })).toBe(true)
    expect(execute).toHaveBeenCalledWith('element.updateModdleProperties', {
      element,
      moddleElement: element.businessObject,
      properties: { 'camunda:assignee': '4711' },
    })
  })

  it('trims a padded id before writing', () => {
    const execute = vi.fn()
    const element = { businessObject: {} }
    expect(selectApprovalUser({ execute }, element, { value: '  3513  ' })).toBe(true)
    expect(execute).toHaveBeenLastCalledWith('element.updateModdleProperties', {
      element,
      moddleElement: element.businessObject,
      properties: { 'camunda:assignee': '3513' },
    })
  })

  it.each(['${starter}', 'alice', '', '   ', '0', '01', '-1', '3513abc', '1'.repeat(20), undefined, null])(
    'refuses a non-numeric or unsafe id and leaves the model untouched (%s)',
    (value) => {
      const execute = vi.fn()
      const element = { businessObject: {} }
      expect(selectApprovalUser({ execute }, element, value == null ? null : { value })).toBe(false)
      expect(execute).not.toHaveBeenCalled()
    },
  )

  it('removes a model attribute when the value is empty', () => {
    const execute = vi.fn()
    const element = { businessObject: {} }
    setModelProperty({ execute }, element, 'camunda:assignee', '')
    expect(execute).toHaveBeenCalledWith('element.updateModdleProperties', {
      element,
      moddleElement: element.businessObject,
      properties: { 'camunda:assignee': undefined },
    })
  })
})

describe('approval user search entry', () => {
  it('registers a non-editing search entry with a stable id', () => {
    const entry = createUserSearchEntry({ commandStack: { execute: vi.fn() } })
    expect(entry.id).toBe('tinyApprovalUserSearch')
    // 搜索框不是模型字段，不能让分组误标成「已编辑」。
    expect(entry.isEdited({})).toBe(false)
    expect(typeof entry.component).toBe('function')
  })
})
