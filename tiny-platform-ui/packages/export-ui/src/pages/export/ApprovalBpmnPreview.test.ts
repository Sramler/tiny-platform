import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, expect, it, vi } from 'vitest'
import ApprovalBpmnPreview from './ApprovalBpmnPreview.vue'

const diagram = vi.hoisted(() => ({
  addMarker: vi.fn(),
  removeMarker: vi.fn(),
  on: vi.fn(),
  registryGet: vi.fn(),
  importXML: vi.fn().mockResolvedValue({}),
}))

vi.mock('bpmn-js/lib/Viewer', () => ({
  default: class {
    importXML = diagram.importXML
    on = diagram.on
    destroy() {}
    get(name: string) {
      return name === 'canvas'
        ? { addMarker: diagram.addMarker, removeMarker: diagram.removeMarker, zoom: vi.fn() }
        : { get: diagram.registryGet }
    }
  },
}))

beforeEach(() => {
  diagram.addMarker.mockClear()
  diagram.on.mockClear()
  diagram.removeMarker.mockClear()
})

it('colors only the traversed branch in a historical single-round model', async () => {
  diagram.registryGet.mockImplementation(id => id !== 'awaitSubmission')
  const view = mount(ApprovalBpmnPreview, { props: { xml: '<definitions/>', transitions: ['SUBMIT', 'RETURN'] } })
  await flushPromises()
  expect(diagram.addMarker).toHaveBeenCalledWith('returnedFlow', 'approval-path-returned')
  expect(diagram.addMarker).toHaveBeenCalledWith('reviewResult', 'approval-path-visited')
  expect(diagram.addMarker.mock.calls.filter(([, marker]) => marker !== 'approval-node-selectable').map(([id]) => id)).not.toContain('approvedFlow')
  expect(diagram.addMarker.mock.calls.filter(([, marker]) => marker !== 'approval-node-selectable').map(([id]) => id)).not.toContain('withdrawnFlow')
  view.unmount()
})

it('colors the withdrawal boundary and return loop without marking an approval decision', async () => {
  diagram.registryGet.mockReturnValue(true)
  const view = mount(ApprovalBpmnPreview, { props: { xml: '<definitions/>', transitions: ['OPEN_DOCUMENT', 'SUBMIT', 'WITHDRAW'] } })
  await flushPromises()
  expect(diagram.addMarker).toHaveBeenCalledWith('withdrawRequested', 'approval-path-withdrawn')
  expect(diagram.addMarker).toHaveBeenCalledWith('withdrawToDraft', 'approval-path-withdrawn')
  expect(diagram.addMarker.mock.calls.filter(([, marker]) => marker !== 'approval-node-selectable').map(([id]) => id)).not.toContain('reviewResult')
  view.unmount()
})

it('switches the selection marker and emits the clicked BPMN transition', async () => {
  diagram.registryGet.mockReturnValue(true)
  const view = mount(ApprovalBpmnPreview, {
    props: { xml: '<definitions/>', transitions: ['SUBMIT', 'APPROVE'], selectedTransition: 'RETURN' },
  })
  await flushPromises()
  expect(diagram.addMarker).toHaveBeenCalledWith('returnedFlow', 'approval-path-selected')
  await view.setProps({ selectedTransition: 'APPROVE' })
  expect(diagram.removeMarker).toHaveBeenCalledWith('returnedFlow', 'approval-path-selected')
  expect(diagram.addMarker).toHaveBeenCalledWith('approvedFlow', 'approval-path-selected')
  diagram.on.mock.calls[0]?.[1]({ element: { id: 'withdrawnFlow_label' } })
  expect(view.emitted('select')).toEqual([['WITHDRAW', false]])
  view.unmount()
})

it('highlights withdrawal after return separately from withdrawal while pending', async () => {
  diagram.registryGet.mockReturnValue(true)
  const view = mount(ApprovalBpmnPreview, {
    props: {
      xml: '<definitions/>',
      transitions: ['OPEN_DOCUMENT', 'SUBMIT', 'RETURN', 'WITHDRAW'],
      selectedTransition: 'WITHDRAW',
      selectedAfterReturn: true,
    },
  })
  await flushPromises()
  expect(diagram.addMarker).toHaveBeenCalledWith('withdrawReturnedFlow', 'approval-path-withdrawn')
  expect(diagram.addMarker).toHaveBeenCalledWith('withdrawReturned', 'approval-path-selected')
  expect(diagram.addMarker).not.toHaveBeenCalledWith('withdrawnFlow', 'approval-path-withdrawn')
  diagram.on.mock.calls[0]?.[1]({ element: { id: 'withdrawReturnedFlow' } })
  expect(view.emitted('select')).toEqual([['WITHDRAW', true]])
  view.unmount()
})
