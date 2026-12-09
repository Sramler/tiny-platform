import { beforeEach, describe, expect, it, vi } from 'vitest'

const eventHandlers = vi.hoisted(() => new Map<string, (event?: unknown) => void>())
const importXML = vi.hoisted(() => vi.fn(() => Promise.resolve()))
const saveXML = vi.hoisted(() => vi.fn(() => Promise.resolve({ xml: '<bpmn />' })))
const saveSVG = vi.hoisted(() => vi.fn(() => Promise.resolve({ svg: '<svg />' })))
const destroy = vi.hoisted(() => vi.fn())
const zoom = vi.hoisted(() => vi.fn())
const registerProvider = vi.hoisted(() => vi.fn())
const execute = vi.hoisted(() => vi.fn())
const propertiesPanel = vi.hoisted(() => ({ registerProvider }))
const commandStack = vi.hoisted(() => ({ execute }))
const eventBus = vi.hoisted(() => ({
  on: vi.fn((eventName: string, callback: (event?: unknown) => void) => {
    eventHandlers.set(eventName, callback)
  }),
  off: vi.fn((eventName: string) => {
    eventHandlers.delete(eventName)
  }),
}))
const MockModeler = vi.hoisted(() =>
  class {
    importXML = importXML
    saveXML = saveXML
    saveSVG = saveSVG
    destroy = destroy
    get = vi.fn((serviceName: string) => {
      if (serviceName === 'eventBus') return eventBus
      if (serviceName === 'canvas') return { zoom }
      if (serviceName === 'propertiesPanel') return propertiesPanel
      if (serviceName === 'commandStack') return commandStack
      return undefined
    })
  },
)

vi.mock('bpmn-js/lib/Modeler', () => ({
  default: MockModeler,
}))
vi.mock('bpmn-js-properties-panel', () => ({
  BpmnPropertiesPanelModule: {},
  BpmnPropertiesProviderModule: {},
  CamundaPlatformPropertiesProviderModule: {},
  useService: vi.fn(),
}))
vi.mock('@bpmn-io/properties-panel', () => ({
  Group: vi.fn(),
  TextFieldEntry: vi.fn(),
  SelectEntry: vi.fn(),
  isTextFieldEntryEdited: vi.fn(),
  isSelectEntryEdited: vi.fn(),
  useService: vi.fn(),
}))
vi.mock('diagram-js-minimap', () => ({ default: {} }))
vi.mock('camunda-bpmn-moddle/resources/camunda.json', () => ({ default: {} }))
vi.mock('@tiny-platform/workflow-ui/translate-utils', () => ({
  getTranslateModule: vi.fn(() => Promise.resolve({ translate: ['value', vi.fn()] })),
}))

import { TextFieldEntry } from '@bpmn-io/properties-panel'
import {
  APPROVAL_ASSIGNMENT_PROVIDER_PRIORITY,
  SAMPLE_ASSIGNEE,
  setModelProperty,
} from './approvalAssignmentProvider'
import { createModeler } from './createModeler'

describe('createModeler', () => {
  beforeEach(() => {
    eventHandlers.clear()
    vi.clearAllMocks()
  })

  it('imports XML, fits viewport, and marks the model clean', async () => {
    const onDirtyChange = vi.fn()
    const handle = await createModeler({
      container: document.createElement('div'),
      propertiesPanel: document.createElement('div'),
      onDirtyChange,
    })

    eventHandlers.get('commandStack.changed')?.()
    expect(handle.isDirty()).toBe(true)
    expect(onDirtyChange).toHaveBeenLastCalledWith(true)

    await handle.importXml('<xml />')

    expect(importXML).toHaveBeenCalledWith('<xml />')
    expect(zoom).toHaveBeenCalledWith('fit-viewport')
    expect(handle.isDirty()).toBe(false)
    expect(onDirtyChange).toHaveBeenLastCalledWith(false)
  })

  it('exposes save helpers', async () => {
    const handle = await createModeler({
      container: document.createElement('div'),
    })

    await expect(handle.saveXml()).resolves.toBe('<bpmn />')
    await expect(handle.saveSvg()).resolves.toBe('<svg />')
    expect(saveXML).toHaveBeenCalledWith({ format: true })
  })

  it('emits selection context and unregisters listeners on destroy', async () => {
    const onSelectionChange = vi.fn()
    const handle = await createModeler({
      container: document.createElement('div'),
      onSelectionChange,
    })

    eventHandlers.get('selection.changed')?.({
      newSelection: [
        {
          id: 'UserTask_1',
          type: 'bpmn:UserTask',
          businessObject: {
            id: 'UserTask_1',
            name: '审批',
            $type: 'bpmn:UserTask',
          },
        },
      ],
    })

    expect(onSelectionChange).toHaveBeenCalledWith(
      expect.objectContaining({
        elementId: 'UserTask_1',
        elementType: 'bpmn:UserTask',
        businessObjectId: 'UserTask_1',
        businessObjectName: '审批',
      }),
    )

    handle.destroy()
    handle.destroy()

    expect(eventBus.off).toHaveBeenCalledWith('commandStack.changed', expect.any(Function))
    expect(eventBus.off).toHaveBeenCalledWith('selection.changed', expect.any(Function))
    expect(destroy).toHaveBeenCalledTimes(1)
  })

  it('registers an approval-assignment provider that replaces the raw Camunda text fields', async () => {
    const roles = [{ label: '审批角色（REVIEWER）', value: 'platform-role:44' }]
    const loadApprovalRoles = vi.fn(() => Promise.resolve(roles))
    await createModeler({ container: document.createElement('div'), loadApprovalRoles })

    expect(registerProvider).toHaveBeenCalledTimes(1)
    const [priority, provider] = registerProvider.mock.calls[0] as [
      number,
      { getGroups: (element: unknown) => (groups: unknown[]) => Array<Record<string, unknown>> },
    ]
    expect(priority).toBe(APPROVAL_ASSIGNMENT_PROVIDER_PRIORITY)
    expect(priority).toBeLessThan(500)

    const updater = provider.getGroups({ type: 'bpmn:UserTask' })
    const result = updater([
      {
        id: 'CamundaPlatform__UserAssignment',
        label: '用户分配',
        entries: [
          { id: 'assignee' },
          { id: 'candidateGroups' },
          { id: 'candidateUsers' },
          { id: 'dueDate' },
        ],
      },
      { id: 'general', entries: [] },
    ]) as Array<{ label?: string; entries: Array<{ id: string }> }>

    expect(result[0].label).toBe('审批分配')
    expect(result[0].entries.map((entry) => entry.id)).toEqual([
      'tinyApprovalAssignee',
      'tinyApprovalUserSearch',
      'tinyApprovalCandidateGroup',
      'tinyApprovalCandidateUsers',
      'dueDate',
    ])
    expect(result[1]).toEqual({ id: 'general', entries: [] })
    expect(loadApprovalRoles).toHaveBeenCalledTimes(1)
  })

  it('flags the sample default approver so designers know to replace it', async () => {
    await createModeler({ container: document.createElement('div') })
    const [, provider] = registerProvider.mock.calls[0] as [
      number,
      { getGroups: (element: unknown) => (groups: unknown[]) => Array<Record<string, any>> },
    ]
    const groups = provider.getGroups({ type: 'bpmn:UserTask' })([
      { id: 'CamundaPlatform__UserAssignment', entries: [] },
    ])
    const entry = groups[0].entries.find(
      (candidate: { id: string }) => candidate.id === 'tinyApprovalAssignee',
    ) as { component: (props: { element: unknown }) => unknown }

    entry.component({
      element: {
        businessObject: { get: (key: string) => (key === 'camunda:assignee' ? SAMPLE_ASSIGNEE : undefined) },
      },
    })
    expect(TextFieldEntry).toHaveBeenLastCalledWith(
      expect.objectContaining({ description: expect.stringContaining('示例默认审批人') }),
    )

    entry.component({ element: { businessObject: { get: () => '4711' } } })
    expect(TextFieldEntry).toHaveBeenLastCalledWith(
      expect.objectContaining({ description: expect.not.stringContaining('示例默认审批人') }),
    )
  })

  it('leaves non-user-task elements untouched and writes through commandStack', async () => {
    await createModeler({ container: document.createElement('div') })
    const [, provider] = registerProvider.mock.calls[0] as [
      number,
      { getGroups: (element: unknown) => (groups: unknown[]) => unknown },
    ]
    const groups = [{ id: 'general', entries: [] }]
    expect(provider.getGroups({ type: 'bpmn:StartEvent' })(groups)).toBe(groups)

    const element = { businessObject: { get: vi.fn() } }
    setModelProperty({ execute }, element, 'camunda:assignee', ' 3513 ')
    expect(execute).toHaveBeenCalledWith('element.updateModdleProperties', {
      element,
      moddleElement: element.businessObject,
      properties: { 'camunda:assignee': '3513' },
    })

    setModelProperty({ execute }, element, 'camunda:candidateGroups', '')
    expect(execute).toHaveBeenLastCalledWith('element.updateModdleProperties', {
      element,
      moddleElement: element.businessObject,
      properties: { 'camunda:candidateGroups': undefined },
    })
  })
})
