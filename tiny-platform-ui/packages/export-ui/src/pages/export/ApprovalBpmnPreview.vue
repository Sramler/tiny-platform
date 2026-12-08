<template>
  <a-alert v-if="error" type="error" show-icon :message="error" />
  <ul v-if="!error && legend.length" class="approval-bpmn-legend" aria-label="流程路径图例">
    <li v-for="item in legend" :key="item.key" :class="`approval-path-${item.key}`">
      <span aria-hidden="true"></span>{{ item.label }}
    </li>
    <li v-if="selectedTransition" class="approval-path-selected"><span aria-hidden="true"></span>当前选中</li>
    <li><span aria-hidden="true"></span>未走过</li>
  </ul>
  <div ref="container" class="approval-bpmn-canvas" aria-label="原始 BPMN 图"></div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import type { DocumentTransition } from '../../api/demoExportUsage'
import BpmnViewer from 'bpmn-js/lib/Viewer'
import 'bpmn-js/dist/assets/diagram-js.css'
import 'bpmn-js/dist/assets/bpmn-font/css/bpmn.css'
import 'bpmn-js/dist/assets/bpmn-font/css/bpmn-embedded.css'

const props = defineProps<{ xml: string; transitions: DocumentTransition[]; selectedTransition?: DocumentTransition; selectedAfterReturn?: boolean }>()
const emit = defineEmits<{ select: [transition: DocumentTransition, afterReturn?: boolean] }>()
const returnedWithdrawalNodes = ['withdrawReturned', 'withdrawReturnedFlow']
const eventNodes: Record<DocumentTransition, string[]> = {
  OPEN_DOCUMENT: ['opened', 'openToDraft', 'awaitSubmission'],
  SUBMIT: ['submitted', 'awaitReview', 'review'],
  WITHDRAW: ['withdrawRequested', 'withdrawnFlow', 'withdrawn', 'withdrawToDraft'],
  APPROVE: ['approvedFlow', 'approved'],
  RETURN: ['returnedFlow', 'returned', 'returnToApplicant', 'awaitResubmission'],
}

const legend = computed(() => [
  { key: 'visited', label: '已走过' },
  ...(props.transitions.includes('APPROVE') ? [{ key: 'approved', label: '批准' }] : []),
  ...(props.transitions.includes('RETURN') ? [{ key: 'returned', label: '驳回' }] : []),
  ...(props.transitions.includes('WITHDRAW') ? [{ key: 'withdrawn', label: '撤回' }] : []),
].filter(() => props.transitions.length > 0))
const container = ref<HTMLDivElement>()
const error = ref('')
let viewer: BpmnViewer | undefined
let applySelection: (() => void) | undefined
watch(() => [props.selectedTransition, props.selectedAfterReturn], () => applySelection?.())

onMounted(async () => {
  if (!container.value) return
  const current = new BpmnViewer({ container: container.value })
  viewer = current
  try {
    await current.importXML(withLegacyDiagram(props.xml))
    if (viewer !== current) return
    const canvas = current.get<{ zoom(value: 'fit-viewport'): void; addMarker(id: string, marker: string): void; removeMarker(id: string, marker: string): void }>('canvas')
    const registry = current.get<{ get(id: string): unknown }>('elementRegistry')
    const lifecycle = Boolean(registry.get('awaitSubmission'))
    const mark = (color: string, ...ids: string[]) => {
      for (const id of ids) {
        if (!registry.get(id)) continue
        canvas.addMarker(id, `approval-path-${color}`)
      }
    }
    if (props.transitions.includes('OPEN_DOCUMENT') || props.transitions.includes('SUBMIT')) {
      if (lifecycle) mark('visited', 'opened', 'openToDraft', 'awaitSubmission')
    }
    if (props.transitions.includes('SUBMIT')) {
      if (lifecycle) mark('visited', 'draftAction', 'draftDecision')
      else mark('visited', 'submitted')
      mark('visited', 'awaitReview', 'review')
    }
    if (props.transitions.some(event => event === 'APPROVE' || event === 'RETURN' || event === 'WITHDRAW' && !lifecycle)) {
      mark('visited', 'reviewResult', 'decision')
    }
    if (props.transitions.includes('APPROVE')) mark('approved', 'approvedFlow', 'approved')
    if (props.transitions.includes('RETURN')) {
      mark('returned', ...eventNodes.RETURN)
      if (!registry.get('returnToApplicant')) mark('returned', 'returnToDraft')
    }
    props.transitions.forEach((transition, index) => {
      if (transition === 'SUBMIT' && props.transitions[index - 1] === 'RETURN' && registry.get('returnToApplicant')) {
        mark('visited', 'returnToDraft')
      }
      if (transition === 'WITHDRAW') {
        mark('withdrawn', ...(props.transitions[index - 1] === 'RETURN' ? returnedWithdrawalNodes : eventNodes.WITHDRAW))
      }
    })
    let selected: string[] = []
    applySelection = () => {
      for (const id of selected) canvas.removeMarker(id, 'approval-path-selected')
      const nodes = props.selectedTransition === 'WITHDRAW' && props.selectedAfterReturn
        ? returnedWithdrawalNodes : props.selectedTransition ? eventNodes[props.selectedTransition] : []
      selected = nodes.filter(id => registry.get(id))
      for (const id of selected) canvas.addMarker(id, 'approval-path-selected')
    }
    applySelection()
    for (const ids of [...Object.values(eventNodes), returnedWithdrawalNodes]) for (const id of ids) {
      if (registry.get(id)) canvas.addMarker(id, 'approval-node-selectable')
    }
    current.on('element.click', (event: { element: { id: string } }) => {
      const id = event.element.id.replace(/_label$/, '')
      if (returnedWithdrawalNodes.includes(id)) {
        emit('select', 'WITHDRAW', true)
        return
      }
      const transition = (Object.keys(eventNodes) as DocumentTransition[]).find(key => eventNodes[key].includes(id))
      if (transition) emit('select', transition, transition === 'WITHDRAW' ? false : undefined)
    })
    canvas.zoom('fit-viewport')
  } catch {
    if (viewer === current) error.value = '无法绘制该版本的 BPMN 图'
  }
})

onBeforeUnmount(() => {
  viewer?.destroy()
  viewer = undefined
  applySelection = undefined
})

// Older demo models are missing diagram coordinates and display names. Enrich only the rendering copy.
function withLegacyDiagram(xml: string) {
  const document = new DOMParser().parseFromString(xml, 'application/xml')
  const model = 'http://www.omg.org/spec/BPMN/20100524/MODEL'
  const di = 'http://www.omg.org/spec/BPMN/20100524/DI'
  if (document.getElementsByTagNameNS(di, 'BPMNDiagram').length) return xml
  const processes = document.getElementsByTagNameNS(model, 'process')
  const process = processes[0]
  if (processes.length !== 1 || process?.getAttribute('id') !== 'tiny_demo_usage_approval') return xml
  const bounds = new Map([
    ['submitted', [16, 119, 36, 36]], ['review', [100, 107, 128, 60]], ['decision', [280, 112, 50, 50]],
    ['approved', [436, 27, 36, 36]], ['returned', [436, 119, 36, 36]], ['withdrawn', [436, 211, 36, 36]],
  ])
  const nodes = Array.from(process.children).filter(element => ['startEvent', 'userTask', 'exclusiveGateway', 'endEvent'].includes(element.localName))
  if (nodes.length !== bounds.size || nodes.some(node => !bounds.has(node.id))) return xml
  const labels: Record<string, string> = {
    submitted: '申请人提交审核',
    decision: '办理结果',
    approvedFlow: '批准',
    returnedFlow: '驳回',
    withdrawnFlow: '申请人撤回',
    approved: '审核通过',
    returned: '退回申请人',
    withdrawn: '撤回至开立',
  }
  for (const element of process.children) {
    const label = labels[element.id]
    if (label && !element.getAttribute('name')) element.setAttribute('name', label)
  }
  const diagram = document.createElementNS(di, 'bpmndi:BPMNDiagram')
  diagram.setAttribute('id', 'LegacyApprovalDiagram')
  const plane = document.createElementNS(di, 'bpmndi:BPMNPlane')
  plane.setAttribute('id', 'LegacyApprovalPlane')
  plane.setAttribute('bpmnElement', process.id)
  diagram.append(plane)
  const append = (name: string, namespace: string, parent: Element, attributes: Record<string, string | number>) => {
    const element = document.createElementNS(namespace, name)
    for (const [attribute, value] of Object.entries(attributes)) element.setAttribute(attribute, String(value))
    parent.append(element)
    return element
  }
  for (const [id, [x, y, width, height]] of bounds) {
    const shape = append('bpmndi:BPMNShape', di, plane, { id: id + '_di', bpmnElement: id })
    append('dc:Bounds', 'http://www.omg.org/spec/DD/20100524/DC', shape, { x, y, width, height })
  }
  for (const flow of process.getElementsByTagNameNS(model, 'sequenceFlow')) {
    const source = bounds.get(flow.getAttribute('sourceRef') ?? '')
    const target = bounds.get(flow.getAttribute('targetRef') ?? '')
    if (!source || !target) return xml
    const start = [source[0] + source[2], source[1] + source[3] / 2]
    const end = [target[0], target[1] + target[3] / 2]
    const middle = (start[0] + end[0]) / 2
    const points = start[1] === end[1] ? [start, end] : [start, [middle, start[1]], [middle, end[1]], end]
    const edge = append('bpmndi:BPMNEdge', di, plane, { id: flow.id + '_di', bpmnElement: flow.id })
    for (const [x, y] of points) append('di:waypoint', 'http://www.omg.org/spec/DD/20100524/DI', edge, { x, y })
  }
  document.documentElement.append(diagram)
  return new XMLSerializer().serializeToString(document)
}
</script>

<style scoped>
.approval-bpmn-canvas {
  height: min(420px, 55vh);
}
.approval-bpmn-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 16px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.approval-bpmn-legend li span {
  display: inline-block;
  width: 12px;
  margin-inline-end: 5px;
  border-top: 3px solid var(--approval-path-color, #8c8c8c);
  vertical-align: middle;
}

.approval-path-visited, .approval-bpmn-canvas :deep(.approval-path-visited) {
  --approval-path-color: #0958d9;
  --approval-path-fill: #e6f4ff;
}

.approval-path-approved, .approval-bpmn-canvas :deep(.approval-path-approved) {
  --approval-path-color: #237804;
  --approval-path-fill: #f6ffed;
}

.approval-path-returned, .approval-bpmn-canvas :deep(.approval-path-returned) {
  --approval-path-color: #a8071a;
  --approval-path-fill: #fff1f0;
}

.approval-path-withdrawn, .approval-bpmn-canvas :deep(.approval-path-withdrawn) {
  --approval-path-color: #ad5300;
  --approval-path-fill: #fff7e6;
}

.approval-path-selected {
  --approval-path-color: #531dab;
}

.approval-bpmn-canvas :deep(.approval-node-selectable) {
  cursor: pointer;
}

.approval-bpmn-canvas :deep(.djs-element[class*='approval-path-'] > .djs-visual > :first-child) {
  stroke: var(--approval-path-color) !important;
  stroke-width: 3px !important;
}

.approval-bpmn-canvas :deep(.djs-shape[class*='approval-path-'] > .djs-visual > :first-child) {
  fill: var(--approval-path-fill) !important;
}
.approval-bpmn-canvas :deep(.djs-element.approval-path-selected > .djs-visual > :first-child) {
  stroke: #531dab !important;
  stroke-width: 5px !important;
}

</style>
