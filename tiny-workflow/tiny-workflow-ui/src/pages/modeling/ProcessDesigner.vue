<template>
  <div
    class="workflow-design"
    :data-dirty="isModelDirty ? 'true' : 'false'"
    :data-selected-element-id="selectedElementContext.elementId || ''"
    :data-process-model-id="currentModelId || ''"
  >
    <div class="main-content">
      <div ref="bpmnContainer" class="canvas">
        <!-- 浮动工具栏 -->
        <div class="floating-toolbar">
          <a-button type="primary" size="small" @click="createNewBpmn">
            <template #icon>
              <PlusOutlined />
            </template>
            创建BPMN
          </a-button>

          <a-button type="primary" size="small" @click="openLocalFile">
            <template #icon>
              <FolderOpenOutlined />
            </template>
            打开BPMN
          </a-button>

          <a-button
            size="small"
            v-if="shows('save')"
            @click="saveDraft"
            :disabled="!modeler || !!deployedBase || revisionLoading"
            :loading="draftSaving"
          >
            <template #icon>
              <SaveOutlined />
            </template>
            保存草稿
          </a-button>

          <a-button v-if="deployedBase && shows('create')" size="small" :loading="revisionLoading" @click="reviseDeployment">
            {{ deployedBase.version ? `从运行 v${deployedBase.version} 创建修订稿` : '从已部署版本创建修订稿' }}
          </a-button>
          <span v-if="revisionBaseVersion" role="status">修订基线为运行 v{{ revisionBaseVersion }}</span>

          <a-button v-if="shows('design-deploy')" type="primary" size="small" @click="showSaveDialog" :disabled="!modeler">
            <template #icon>
              <RocketOutlined />
            </template>
            部署流程
          </a-button>

          <a-button type="primary" size="small" @click="exportBpmn">
            <template #icon>
              <DownloadOutlined />
            </template>
            导出BPMN
          </a-button>

          <a-button type="primary" size="small" @click="exportSvg">
            <template #icon>
              <FileImageOutlined />
            </template>
            导出SVG
          </a-button>
        </div>
      </div>
      <div ref="propertiesPanel" class="properties-panel" :data-placeholder="propertiesPlaceholder"></div>
    </div>

    <!-- 部署流程对话框 -->
    <a-modal
      v-model:open="saveDialogVisible"
      title="部署流程"
      :width="600"
      @ok="handleSaveProcess"
      @cancel="handleCancelSave"
      :confirm-loading="saveLoading"
      :zIndex="20001"
      :centered="true"
      :draggable="true"
    >
      <a-form
        :model="saveFormData"
        :label-col="{ span: 6 }"
        :wrapper-col="{ span: 18 }"
        :rules="saveFormRules"
        ref="saveFormRef"
      >
        <a-form-item label="部署名称" name="deploymentName">
          <a-input
            v-model:value="saveFormData.deploymentName"
            placeholder="请输入部署名称"
            :maxlength="100"
            show-count
          />
        </a-form-item>
      </a-form>
    </a-modal>
    <!-- 部署结果弹窗（本页展示，让用户选择跳转） -->
    <ProcessDeployResultModal
      v-model:open="saveResultOpen"
      :result="{
        deploymentId: lastSaveResult.deploymentId,
        deploymentName: lastSaveResult.deploymentName,
        description: lastSaveResult.description,
      }"
      :actions="nextActions"
      @run-action="onRunAction"
      @go-deployment="goToDeployment"
      @go-definition="goToDefinition"
    />
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount, reactive, watch } from 'vue'
import { message } from 'ant-design-vue'
import { useModelPresentation } from '../../composables/useModelPresentation'
import { useWorkflowHost, workflowRequest } from '../../host'
import type { Rule } from 'ant-design-vue/es/form'
import { useRoute, useRouter } from 'vue-router'
import {
  RocketOutlined,
  DownloadOutlined,
  FileImageOutlined,
  FolderOpenOutlined,
  PlusOutlined,
  SaveOutlined,
} from '@ant-design/icons-vue'
import {
  createModeler,
  DEFAULT_LEAVE_PROCESS_XML,
  EMPTY_PROCESS_XML,
  type TinyBpmnModelerHandle,
  type TinyBpmnSelectionContext,
} from '../../bpmn/modeler'
import type { ProcessModel } from '../../api/process'
import ProcessDeployResultModal from '../../components/ProcessDeployResultModal.vue'
import {
  getActiveTenantId,
  resolveActiveTenantQueryValue,
  withActiveTenantQuery,
} from '../../utils/tenant'
import {
  buildPlatformProcessRouteQuery,
  buildPlatformProcessTabPath,
  isPlatformRuntimePath,
} from '../../utils/platformRuntime'

const presentation = useModelPresentation()
const shows = (action: string) => presentation.visible(`process-model-${action}`)

let authorityGeneration=0
let disposed=false
watch(() => [shows('design'), shows('save'), shows('design-deploy')], (next, previous) => {
  if (previous.some((selected, index) => selected && !next[index])) {
    authorityGeneration += 1
    saveDialogVisible.value = false
  }
}, { flush: 'sync' })

function requireCurrentIntent(generation: number) {
  if(disposed || generation!==authorityGeneration) throw new Error('授权上下文已变化，请重新打开模型')
}

// 定义组件事件
type ProcessInfoInput = {
  deploymentName: string
  description?: string
  key?: string
  deploymentId?: string
}


const emit = defineEmits<{
  (e: 'save', bpmnXml: string, processInfo: ProcessInfoInput): void
  (e: 'cancel'): void
  (e: 'dirty-change', dirty: boolean): void
  (e: 'saved', model: ProcessModel): void
}>()

const props = defineProps<{
  initialDraft?: {
    modelKey: string
    name: string
    description?: string
    bpmnXml: string
  } | null
}>()

const bpmnContainer = ref<HTMLDivElement | null>(null)
const propertiesPanel = ref<HTMLDivElement | null>(null)
const propertiesPlaceholder = ref('属性面板加载中...')
const modeler = ref<TinyBpmnModelerHandle | null>(null)
const isModelDirty = ref(false)
const selectedElementContext = ref<TinyBpmnSelectionContext>({})
const draftSaving = ref(false)
const revisionLoading = ref(false)
const deployedBase = ref<{ deploymentId: string; modelKey: string; definitionId?: string; version?: number }>()
const revisionBaseVersion = ref<number>()
const currentModelId = ref<number | null>(null)
const currentModelLockVersion = ref<number | undefined>()
const currentModelVersion = ref<number | undefined>()

// 初始化路由
const route = useRoute()
const router = useRouter()

function resolveNavigationTenantId() {
  return resolveActiveTenantQueryValue(route.query) ?? getActiveTenantId()
}

function buildNavigationQuery() {
  if (isPlatformRuntimePath(route.path, 'process')) {
    return buildPlatformProcessRouteQuery(route.query)
  }
  return withActiveTenantQuery({}, resolveNavigationTenantId())
}

function goToDeployment() {
  router.push({
    path: isPlatformRuntimePath(route.path, 'process')
      ? buildPlatformProcessTabPath('deployment')
      : '/deployment',
    query: isPlatformRuntimePath(route.path, 'process')
      ? buildPlatformProcessRouteQuery(route.query)
      : buildNavigationQuery(),
  })
}

function goToDefinition() {
  router.push({
    path: isPlatformRuntimePath(route.path, 'process')
      ? buildPlatformProcessTabPath('definition')
      : '/process/definition',
    query: isPlatformRuntimePath(route.path, 'process')
      ? buildPlatformProcessRouteQuery(route.query)
      : buildNavigationQuery(),
  })
}

// 保存对话框相关
const saveDialogVisible = ref(false)
const saveLoading = ref(false)
const saveFormRef = ref()

// 部署结果弹窗相关
const saveResultOpen = ref(false)
const lastSaveResult = reactive({ deploymentId: '', deploymentName: '', description: '' })

// 部署结果后的后续操作（按你原先定义）
const nextActions = ref([
  {
    icon: '🚀',
    color: '#52c41a',
    title: '启动流程实例',
    description: '立即启动一个流程实例进行测试',
    action: () => startProcessInstance(),
  },
  {
    icon: '👥',
    color: '#1890ff',
    title: '分配任务处理人',
    description: '为流程中的用户任务分配具体的处理人',
    action: () => assignTaskUsers(),
  },
  {
    icon: '📊',
    color: '#722ed1',
    title: '查看流程监控',
    description: '监控流程实例的执行状态和性能指标',
    action: () => viewProcessMonitoring(),
  },
  {
    icon: '⚙️',
    color: '#fa8c16',
    title: '配置流程参数',
    description: '设置流程的全局参数和业务规则',
    action: () => configureProcessParams(),
  },
])

const onRunAction = (index: number) => {
  const item = (nextActions.value || [])[index]
  if (item && typeof item.action === 'function') {
    item.action()
  }
}

// 占位实现：在建模页仅提示，实际功能可在对应页面完善
function startProcessInstance() {
  goToDefinition()
  message.info('请在流程定义页确认具体版本和业务输入后启动')
}

function assignTaskUsers() {
  message.info('请在任务管理页进行任务分配')
}
function viewProcessMonitoring() {
  message.info('请前往监控页查看流程指标')
}
function configureProcessParams() {
  message.info('请在流程参数配置页进行设置')
}

// 保存表单数据
const saveFormData = reactive({
  deploymentName: '',
  description: '',
})
const currentProcessKey = ref('')

function parseProcessModelId(value: unknown): number | null {
  const rawValue = Array.isArray(value) ? value[0] : value
  const modelId = typeof rawValue === 'string' || typeof rawValue === 'number'
    ? Number(rawValue)
    : NaN
  return Number.isSafeInteger(modelId) && modelId > 0 ? modelId : null
}

function applyProcessModelSnapshot(processModel: ProcessModel) {
  currentModelId.value = processModel.id
  currentModelLockVersion.value = processModel.lockVersion
  currentModelVersion.value = processModel.version
  currentProcessKey.value = processModel.modelKey
  deployedBase.value = processModel.deploymentId
    ? { deploymentId: processModel.deploymentId, modelKey: processModel.modelKey,
        definitionId: processModel.processDefinitionId, version: processModel.processDefinitionVersion }
    : undefined
  revisionBaseVersion.value = undefined
  saveFormData.deploymentName = processModel.name || processModel.modelKey || '新建部署'
  saveFormData.description = processModel.description || ''
  modeler.value?.markClean()
  isModelDirty.value = false
  emit('dirty-change', false)
}

async function applyUnsavedDraftSnapshot(draft: NonNullable<typeof props.initialDraft>) {
  if (!modeler.value) {
    return
  }
  await modeler.value.importXml(draft.bpmnXml)
  currentModelId.value = null
  currentModelLockVersion.value = undefined
  currentModelVersion.value = undefined
  currentProcessKey.value = draft.modelKey
  saveFormData.deploymentName = draft.name || draft.modelKey || '新建流程草稿'
  saveFormData.description = draft.description || ''
  isModelDirty.value = true
  emit('dirty-change', true)
}

async function loadProcessModel(modelId: number) {
  const generation=authorityGeneration
  if (!modeler.value) {
    return
  }
  const { processModelApi } = await import('../../api/process')
  requireCurrentIntent(generation)
  const processModel = await processModelApi.getModel(modelId)
  requireCurrentIntent(generation)
  await modeler.value.importXml(processModel.bpmnXml)
  requireCurrentIntent(generation)
  applyProcessModelSnapshot(processModel)
  message.success(`已打开草稿：${processModel.name}`)
}

async function saveDraft() {
  if (!shows('save') || deployedBase.value || revisionLoading.value) return
  const generation=authorityGeneration
  if (!modeler.value) {
    message.error('流程设计器未初始化')
    return
  }

  try {
    draftSaving.value = true
    const xml = await modeler.value.saveXml({ format: true })
    let svg: string | undefined
    try {
      svg = await modeler.value.saveSvg()
    } catch (error) {
      console.warn('保存 SVG 快照失败，继续保存 BPMN XML:', error)
    }

    const { processModelApi } = await import('../../api/process')
    requireCurrentIntent(generation)
    if (currentModelId.value && currentModelLockVersion.value == null) throw new Error('模型版本缺失，请重新加载')
    const name = saveFormData.deploymentName?.trim() || '新建流程模型'
    const processModel = currentModelId.value
      ? await processModelApi.saveModel(currentModelId.value, {
        name,
        description: saveFormData.description,
        bpmnXml: xml,
        svg,
        lockVersion: currentModelLockVersion.value!,
      })
      : await processModelApi.createModel({
        modelKey: currentProcessKey.value || undefined,
        name,
        description: saveFormData.description,
        bpmnXml: xml,
        svg,
      })

    requireCurrentIntent(generation)
    applyProcessModelSnapshot(processModel)
    emit('saved', processModel)
    message.success('流程草稿已保存')
  } catch (error) {
    console.error('保存流程草稿失败:', error)
    message.error('保存草稿失败：' + (error as Error).message)
  } finally {
    draftSaving.value = false
  }
}

async function reviseDeployment() {
  const base = deployedBase.value
  const designer = modeler.value
  if (!base || !designer || !shows('create') || revisionLoading.value) return
  const generation = authorityGeneration
  revisionLoading.value = true
  try {
    const { processApi } = await import('../../api/process')
    let definitionId = base.definitionId
    let version = base.version
    if (!definitionId || !version) {
      for (let page = 0; ; page++) {
        const result = await processApi.getProcessDefinitions({ processKey: base.modelKey, page, size: 20 })
        requireCurrentIntent(generation)
        const match = result.content.find(definition => definition.deploymentId === base.deploymentId && definition.key === base.modelKey)
        if (match) {
          definitionId = match.id
          version = match.version
          break
        }
        if (!result.content.length || (result.number + 1) * result.size >= result.totalElements) {
          throw new Error('找不到该模型对应的已部署流程定义')
        }
      }
    }
    const deployed = await processApi.getProcessDefinitionXml(definitionId)
    requireCurrentIntent(generation)
    if (!shows('create')) return
    await designer.importXml(deployed.bpmnXml)
    requireCurrentIntent(generation)
    currentModelId.value = null
    currentModelLockVersion.value = undefined
    currentModelVersion.value = undefined
    deployedBase.value = undefined
    revisionBaseVersion.value = version
    isModelDirty.value = true
    emit('dirty-change', true)
  } catch (error) {
    if (!disposed && generation === authorityGeneration) {
      message.error('无法从运行版本创建修订稿：' + (error as Error).message)
    }
  } finally {
    revisionLoading.value = false
  }
}

// 表单验证规则
const saveFormRules: Record<string, Rule[]> = {
  deploymentName: [
    { required: true, message: '请输入部署名称', trigger: 'blur' },
    { min: 2, max: 100, message: '部署名称长度应在2-100个字符之间', trigger: 'blur' },
  ],
  description: [{ max: 500, message: '流程描述不能超过500个字符', trigger: 'blur' }],
}

// 部署：只走设计态治理轨（§17.7 / 设计文档 §12.1.1）
// createModel/saveModel → validateModel → deployModel，禁止再直传 /process/deploy。
const handleSaveXML = async (err: Error | null, xml: string, processInfo: ProcessInfoInput, generation: number) => {
  requireCurrentIntent(generation)
  if (processInfo?.key) {
    currentProcessKey.value = processInfo.key
  }

  if (err) {
    message.error('保存失败：' + err.message)
    return
  }
  if (!processInfo.deploymentName?.trim()) {
    message.error('请输入部署名称')
    return
  }

  const name = processInfo.deploymentName.trim()
  const description = processInfo.description || ''
  const { processModelApi } = await import('../../api/process')
  const loadingMessage = message.loading('正在校验并部署流程...')

  try {
    requireCurrentIntent(generation)
    let svg: string | undefined
    try {
      svg = await modeler.value?.saveSvg()
    } catch (error) {
      console.warn('保存 SVG 快照失败，继续部署 BPMN XML:', error)
    }

    // 1) 设计态草稿：已有草稿则更新，否则创建
    let modelId: number
    let modelKey = currentProcessKey.value
    if (currentModelId.value) {
      if (currentModelLockVersion.value == null) throw new Error('模型版本缺失，请重新加载')
      const saved = await processModelApi.saveModel(currentModelId.value, {
        name, description, bpmnXml: xml, svg, lockVersion: currentModelLockVersion.value,
      })
      requireCurrentIntent(generation)
      modelId = saved.id
      modelKey = saved.modelKey
      currentModelLockVersion.value = saved.lockVersion
      currentModelVersion.value = saved.version
    } else {
      const created = await processModelApi.createModel({
        modelKey: modelKey || undefined, name, description, bpmnXml: xml, svg,
      })
      requireCurrentIntent(generation)
      modelId = created.id
      modelKey = created.modelKey
      currentModelId.value = created.id
      currentModelLockVersion.value = created.lockVersion
      currentModelVersion.value = created.version
    }
    currentProcessKey.value = modelKey

    // 2) 骨架门禁：校验失败时中止，不进入引擎
    const validation = await processModelApi.validateModel(modelId)
    requireCurrentIntent(generation)
    if (!validation.valid) {
      throw new Error(validation.message || '流程校验未通过，请修正后重新部署')
    }

    // 3) 授权部署：回执含 deploymentId 与 procdef 三列
    const deployed = await processModelApi.deployModel(modelId)
    requireCurrentIntent(generation)

    deployedBase.value = {
      deploymentId: deployed.deploymentId,
      modelKey: deployed.processDefinitionKey || modelKey,
      definitionId: deployed.processDefinitionId ?? undefined,
      version: deployed.processDefinitionVersion ?? undefined,
    }
    revisionBaseVersion.value = undefined
    currentModelId.value = null
    currentModelLockVersion.value = undefined
    currentModelVersion.value = undefined
    modeler.value?.markClean()
    isModelDirty.value = false
    emit('dirty-change', false)

    loadingMessage()
    message.success(`流程部署成功！部署ID: ${deployed.deploymentId}`)
    lastSaveResult.deploymentId = deployed.deploymentId
    lastSaveResult.deploymentName = name
    lastSaveResult.description = description
    saveResultOpen.value = true
    emit('save', xml, { ...processInfo, deploymentId: deployed.deploymentId })
  } catch (apiError: any) {
    loadingMessage()
    console.error('治理轨部署流程失败:', apiError)
    const errorMessage = apiError.response?.data?.error || apiError.message || '部署失败'
    message.error('部署到后端失败：' + errorMessage)
    // 即使后端部署失败，也触发保存事件（用于本地保存）
    emit('save', xml, { ...processInfo })
  }
}

// 显示部署对话框
const showSaveDialog = () => {
  if (!shows('design-deploy')) return
  console.log('🔍 显示部署对话框')

  if (!modeler.value) {
    console.error('❌ 流程设计器未初始化')
    message.error('流程设计器未初始化')
    return
  }

  // 初始化表单数据
  saveFormData.deploymentName = '新建部署'
  saveFormData.description = ''

  saveDialogVisible.value = true
}

// 处理部署流程
const handleSaveProcess = async () => {
  if (!shows('design-deploy')) return
  const generation=authorityGeneration
  console.log('🔍 处理部署流程')

  try {
    // 验证表单
    await saveFormRef.value.validate()

    saveLoading.value = true

    // 获取 BPMN XML
    await getBpmnXmlAndSave(saveFormData,generation)
  } catch (error) {
    console.error('❌ 表单验证失败:', error)
    // 表单验证失败，不关闭对话框
  } finally {
    saveLoading.value = false
  }
}

// 取消部署
const handleCancelSave = () => {
  console.log('🔍 取消部署')
  saveDialogVisible.value = false
  // 重置表单
  saveFormRef.value?.resetFields()
}

// 获取 BPMN XML 并部署

const getBpmnXmlAndSave = async (processInfo: ProcessInfoInput,generation: number) => {
  requireCurrentIntent(generation)
  console.log('🔍 开始获取 BPMN XML 并部署')
  console.log('🔍 processInfo:', processInfo)

  if (!modeler.value) {
    console.error('❌ 流程设计器未初始化')
    message.error('流程设计器未初始化')
    return
  }

  try {
    const xml = await modeler.value.saveXml({ format: true })
    await handleSaveXML(null, xml, processInfo,generation)
    saveDialogVisible.value = false // 部署成功后关闭对话框
  } catch (error) {
    message.error('保存失败：' + (error as Error).message)
  }
}

// 导出BPMN文件
const exportBpmn = async () => {
  if (!modeler.value) {
    message.error('流程设计器未初始化')
    return
  }

  try {
    console.log('🔍 开始导出BPMN文件...')

    const xml = await modeler.value.saveXml({ format: true })
    console.log('✅ BPMN XML获取成功，长度:', xml.length)

    // 创建下载链接
    const blob = new Blob([xml], { type: 'application/xml' })
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = `${saveFormData.deploymentName || 'process'}.bpmn`
    document.body.appendChild(a)
    a.click()
    document.body.removeChild(a)
    URL.revokeObjectURL(url)

    message.success('BPMN文件导出成功')
    console.log('✅ BPMN文件导出完成')
  } catch (error) {
    console.error('❌ BPMN导出失败:', error)
    message.error('BPMN导出失败：' + (error as Error).message)
  }
}

// 导出SVG文件
const exportSvg = async () => {
  if (!modeler.value) {
    message.error('流程设计器未初始化')
    return
  }

  try {
    console.log('🔍 开始导出SVG文件...')

    const svg = await modeler.value.saveSvg()
    console.log('✅ SVG获取成功，长度:', svg.length)

    // 创建下载链接
    const blob = new Blob([svg], { type: 'image/svg+xml' })
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = `${saveFormData.deploymentName || 'process'}.svg`
    document.body.appendChild(a)
    a.click()
    document.body.removeChild(a)
    URL.revokeObjectURL(url)

    message.success('SVG文件导出成功')
    console.log('✅ SVG文件导出完成')
  } catch (error) {
    console.error('❌ SVG导出失败:', error)
    message.error('SVG导出失败：' + (error as Error).message)
  }
}

// 打开本地BPMN文件
const openLocalFile = () => {
  if (!modeler.value) {
    message.error('流程设计器未初始化')
    return
  }

  try {
    console.log('🔍 开始打开本地文件...')

    // 创建文件输入元素
    const input = document.createElement('input')
    input.type = 'file'
    input.accept = '.bpmn,.xml'
    input.style.display = 'none'

    // 添加文件选择事件监听器
    input.addEventListener('change', async (event) => {
      const target = event.target as HTMLInputElement
      const file = target.files?.[0]

      if (!file) {
        console.log('❌ 未选择文件')
        return
      }

      console.log('🔍 选择的文件:', file.name, '大小:', file.size, 'bytes')

      try {
        // 读取文件内容
        const fileContent = await readFileAsText(file)
        console.log('✅ 文件读取成功，内容长度:', fileContent.length)

        // 验证是否为有效的BPMN XML
        if (!fileContent.includes('<bpmn:definitions') && !fileContent.includes('<definitions')) {
          message.error('选择的文件不是有效的BPMN文件')
          return
        }

        // 导入BPMN XML到设计器
        await modeler.value!.importXml(fileContent)
        console.log('✅ BPMN文件导入成功')

        message.success(`文件 "${file.name}" 导入成功`)

        // 更新表单数据中的流程名称（从文件名推断）
        const fileName = file.name.replace(/\.(bpmn|xml)$/i, '')
        if (!revisionBaseVersion.value) saveFormData.deploymentName = fileName
        currentModelId.value = null
        currentModelLockVersion.value = undefined
        currentModelVersion.value = undefined
        if (!revisionBaseVersion.value) currentProcessKey.value = ''
        isModelDirty.value = true
        emit('dirty-change', true)
      } catch (error) {
        console.error('❌ 文件导入失败:', error)
        message.error('文件导入失败：' + (error as Error).message)
      } finally {
        // 清理文件输入元素
        document.body.removeChild(input)
      }
    })

    // 添加到DOM并触发点击
    document.body.appendChild(input)
    input.click()
  } catch (error) {
    console.error('❌ 打开文件失败:', error)
    message.error('打开文件失败：' + (error as Error).message)
  }
}

// 读取文件为文本内容
const readFileAsText = (file: File): Promise<string> => {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()

    reader.onload = (event) => {
      const result = event.target?.result
      if (typeof result === 'string') {
        resolve(result)
      } else {
        reject(new Error('文件读取结果不是字符串'))
      }
    }

    reader.onerror = () => {
      reject(new Error('文件读取失败'))
    }

    reader.readAsText(file, 'UTF-8')
  })
}

// 创建新的BPMN流程
const createNewBpmn = async () => {
  if (!modeler.value) {
    message.error('流程设计器未初始化')
    return
  }

  try {
    console.log('🔍 开始创建新的BPMN流程...')

    // 导入新的BPMN XML到设计器
    await modeler.value.importXml(EMPTY_PROCESS_XML)
    console.log('✅ 新BPMN流程创建成功')

    // 重置表单数据
    saveFormData.deploymentName = '新建部署'
    saveFormData.description = ''
    currentModelId.value = null
    currentModelLockVersion.value = undefined
    currentModelVersion.value = undefined
    currentProcessKey.value = ''
    isModelDirty.value = true
    emit('dirty-change', true)

    message.success('新BPMN流程创建成功')
    console.log('✅ 画布已重置，可以开始设计新流程')
  } catch (error) {
    console.error('❌ 创建新BPMN流程失败:', error)
    message.error('创建新流程失败：' + (error as Error).message)
  }
}

onMounted(async () => {
  const generation=authorityGeneration
  console.log('🔍 开始初始化工作流设计器...')
  console.log('🔍 当前 modeler 状态:', modeler.value)

  // 等待 DOM 完全渲染
  await new Promise((resolve) => setTimeout(resolve, 100))
  if(disposed || generation!==authorityGeneration) return

  console.log('🔍 DOM 渲染等待完成')
  console.log('🔍 bpmnContainer.value:', bpmnContainer.value)
  console.log('🔍 propertiesPanel.value:', propertiesPanel.value)

  if (!bpmnContainer.value || !propertiesPanel.value) {
    console.error('❌ Container elements not found')
    console.error('❌ bpmnContainer.value:', bpmnContainer.value)
    console.error('❌ propertiesPanel.value:', propertiesPanel.value)
    message.error('容器元素未找到，请刷新页面重试')
    propertiesPlaceholder.value = '属性面板初始化失败，请重新打开草稿'
    return
  }

  console.log('✅ 容器元素检查通过')

  try {
    const created = await createModeler({
      container: bpmnContainer.value,
      propertiesPanel: propertiesPanel.value,
      // 「候选组」下拉只列出当前范围下已启用的角色，值统一写成 platform-role:<角色ID>，
      // 与后端 readReviewerDeclaration / 部署期校验使用的格式一致。
      loadApprovalRoles: async () => {
        const roles = await workflowRequest.get<
          Array<{ id: number | string; name?: string; code?: string; enabled?: boolean }>
        >('/sys/roles/all')
        return (roles ?? [])
          .filter((role) => role.enabled !== false)
          .map((role) => ({
            label: role.name
              ? `${role.name}${role.code ? `（${role.code}）` : ''}`
              : `${role.code ?? role.id}`,
            value: `platform-role:${role.id}`,
          }))
      },
      // 「处理用户」旁的搜索选择器：后端 GET /platform/users/reference-options 要求
      // 非空 keyword、最多 20 条，因此做成按需搜索而非全量下拉。选中项最终写入
      // camunda:assignee 的仍是纯数字 ID；接口不可用时搜索框降级提示，手填 ID 不受影响。
      searchApprovalUsers: async (keyword: string) => {
        const trimmed = keyword.trim()
        if (!trimmed) return []
        const users = await workflowRequest.get<
          Array<{ userId: string | number; username?: string; displayName?: string }>
        >('/platform/users/reference-options', { params: { keyword: trimmed } })
        return (users ?? [])
          .filter((user) => /^[1-9][0-9]{0,18}$/.test(String(user.userId)))
          .map((user) => {
            const id = String(user.userId)
            const name = user.displayName || user.username || id
            const account = user.username && user.username !== name ? `（${user.username}）` : ''
            return { label: `${name}${account} · ID ${id}`, value: id }
          })
      },
      onDirtyChange: (dirty) => {
        if(disposed || generation!==authorityGeneration) return
        isModelDirty.value = dirty
        emit('dirty-change', dirty)
      },
      onSelectionChange: (context) => {
        if(disposed || generation!==authorityGeneration) return
        selectedElementContext.value = context
      },
    })

    if(disposed || generation!==authorityGeneration) { created.destroy();return }
    modeler.value=created
    console.log('✅ BPMN Modeler 初始化成功')
    console.log('🔍 创建后的 modeler 对象:', modeler.value)

    const routeModelId = parseProcessModelId(route.query.modelId)
    if (routeModelId) {
      console.log('Loading process model draft...', routeModelId)
      await loadProcessModel(routeModelId)
    } else if (props.initialDraft) {
      console.log('Loading unsaved process draft...', props.initialDraft.modelKey)
      await applyUnsavedDraftSnapshot(props.initialDraft)
    } else {
      // 加载一个简化的请假审批流程
      console.log('Loading BPMN XML...')
      await modeler.value.importXml(DEFAULT_LEAVE_PROCESS_XML)
      modeler.value.markClean()
      console.log('✅ BPMN XML imported successfully - 简单请假流程已加载')
    }
  } catch (error) {
    if (disposed || generation !== authorityGeneration) return
    console.error('❌ BPMN Modeler 初始化失败:', error)
    message.error('BPMN Modeler 初始化失败：' + (error as Error).message)
    modeler.value?.destroy()
    modeler.value = null
    propertiesPlaceholder.value = '属性面板初始化失败，请重新打开草稿'
  }
})

onBeforeUnmount(() => {
  disposed=true;authorityGeneration++
  if (modeler.value) {
    modeler.value.destroy()
    modeler.value = null
  }
})
watch(()=>{
  const principal=useWorkflowHost().getCurrentPrincipal()
  return [principal?.id,principal?.userId,principal?.activeScopeType,principal?.activeTenantId,principal?.permissionsVersion]
}, (current, previous) => {
  if (current.every((value, index) => value === previous[index])) return
  authorityGeneration++
  modeler.value?.destroy();modeler.value=null
  propertiesPlaceholder.value = '授权上下文已变化，请重新打开草稿'
  currentModelId.value=null;currentModelLockVersion.value=undefined;currentModelVersion.value=undefined
  deployedBase.value=undefined;revisionBaseVersion.value=undefined
  currentProcessKey.value='';selectedElementContext.value={}
  saveDialogVisible.value=false;saveResultOpen.value=false
  saveFormData.deploymentName='';saveFormData.description=''
  isModelDirty.value=false
  emit('dirty-change',false)
})
</script>

<style scoped>
.workflow-design {
  display: flex;
  flex-direction: column;
  height: 100%;
  background: #fafafa;
  position: relative;
}

.floating-toolbar {
  position: absolute;
  bottom: 20px;
  left: 20px;
  background: transparent;
  border: none;
  border-radius: 0;
  box-shadow: none;
  padding: 0;
  backdrop-filter: none;
  z-index: 1000;
  display: flex;
  gap: 12px;
}

/* 调整按钮内图标和文本的间距 */
.floating-toolbar :deep(.ant-btn) {
  display: flex;
  align-items: center;
  gap: 0;
}

.floating-toolbar :deep(.ant-btn .anticon) {
  margin-right: 0;
}

.main-content {
  flex: 1;
  display: flex;
  height: 100%;
  min-height: 0;
}

.canvas {
  flex: 1;
  border: 1px solid #ccc;
  min-width: 0;
  background: white;
  position: relative;
  overflow: hidden;
}

.properties-panel {
  width: 350px;
  border-left: 1px solid #ccc;
  background: white;
  overflow: hidden;
  position: relative;
  display: flex;
  flex-direction: column;
  flex-shrink: 0;
}

/* 确保属性面板内容正确显示 */
.properties-panel :deep(.bio-properties-panel) {
  height: 100%;
  overflow: auto;
  flex: 1;
}

.properties-panel :deep(.bio-properties-panel__group) {
  margin-bottom: 10px;
}

.properties-panel :deep(.bio-properties-panel__group-header) {
  font-weight: bold;
  padding: 8px 12px;
  background: #f5f5f5;
  border-bottom: 1px solid #e8e8e8;
}

.properties-panel :deep(.bio-properties-panel__entry) {
  padding: 8px 12px;
  border-bottom: 1px solid #f0f0f0;
}

.properties-panel :deep(.bio-properties-panel__entry-label) {
  font-size: 12px;
  color: #666;
  margin-bottom: 4px;
}

.properties-panel :deep(.bio-properties-panel__entry-field) {
  width: 100%;
}

.properties-panel :deep(input),
.properties-panel :deep(select),
.properties-panel :deep(textarea) {
  width: 100%;
  padding: 4px 8px;
  border: 1px solid #d9d9d9;
  border-radius: 4px;
  font-size: 12px;
}

.properties-panel:empty::after {
  content: attr(data-placeholder);
  display: flex;
  align-items: center;
  justify-content: center;
  height: 100%;
  color: #999;
  font-size: 14px;
}

/* 确保 BPMN 编辑器正确显示 */
.canvas :deep(.djs-container) {
  height: 100%;
}

.canvas :deep(.djs-palette) {
  position: absolute;
  left: 20px;
  top: 20px;
}

/* minimap 样式 - 与官方示例保持一致 */
.canvas :deep(.djs-minimap) {
  position: absolute;
  right: 20px;
  top: 20px;
  z-index: 1000;
  background: rgba(255, 255, 255, 0.95);
  border: 1px solid #ccc;
  border-radius: 4px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.15);
  max-height: 300px;
  max-width: 300px;
  overflow: hidden;
  transition: all 0.3s ease;
}

.canvas :deep(.djs-minimap.closed) {
  max-height: 32px;
  max-width: 85px;
  min-height: 32px;
  min-width: 85px;
  width: 85px !important;
  height: 32px !important;
}

.canvas :deep(.djs-minimap .djs-minimap-canvas) {
  display: block;
  width: 100%;
  height: 100%;
}

.canvas :deep(.djs-minimap .viewport-dom) {
  border: 2px solid #1890ff;
  background: rgba(24, 144, 255, 0.1);
}

.canvas :deep(.djs-minimap .djs-minimap-toggle) {
  background: #f5f5f5 !important;
  border-bottom: 1px solid #e8e8e8 !important;
  padding: 4px 8px !important;
  cursor: pointer !important;
  font-size: 11px !important;
  text-align: center !important;
  font-weight: 500 !important;
  color: #333 !important;
  transition: background-color 0.2s ease !important;
  line-height: 1.2 !important;
  height: 32px !important;
  display: flex !important;
  align-items: center !important;
  justify-content: center !important;
}

.canvas :deep(.djs-minimap .djs-minimap-toggle:hover) {
  background: #e6f7ff !important;
  color: #1890ff !important;
}

.canvas :deep(.djs-minimap .djs-minimap-toggle::before) {
  content: '🗺️';
  margin-right: 3px;
  font-size: 12px;
}

/* 确保 minimap 文字颜色正确 */
.canvas :deep(.djs-minimap .djs-minimap-toggle),
.canvas :deep(.djs-minimap .djs-minimap-toggle span),
.canvas :deep(.djs-minimap .djs-minimap-toggle div),
.canvas :deep(.djs-minimap .djs-minimap-toggle *),
.canvas :deep(.djs-minimap .djs-minimap-toggle) * {
  color: #333 !important;
  font-weight: 500 !important;
}

/* 强制覆盖所有可能的文字颜色 */
.canvas :deep(.djs-minimap) * {
  color: #333 !important;
}

.canvas :deep(.djs-minimap .djs-minimap-toggle) {
  color: #333 !important;
}

.canvas :deep(.djs-direct-editing-parent) {
  z-index: 1000;
}

/* 确保 BPMN 弹窗和配置选项正确显示 */
.canvas :deep(.djs-popup),
.canvas :deep(.djs-context-pad),
.canvas :deep(.djs-overlay-context-pad),
.canvas :deep(.djs-overlay),
.canvas :deep(.djs-popup-container),
.canvas :deep(.djs-popup-wrapper) {
  background: #ffffff !important;
  color: #262626 !important;
  border: 1px solid #d9d9d9 !important;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.15) !important;
  z-index: 10000 !important;
  /* 确保不透明 */
  opacity: 1 !important;
  backdrop-filter: none !important;
}

/* 确保弹窗内容不透明 */
.canvas :deep(.djs-popup .djs-popup-body),
.canvas :deep(.djs-context-pad .djs-context-pad-body),
.canvas :deep(.djs-overlay-context-pad .djs-overlay-context-pad-body) {
  background: #ffffff !important;
  color: #262626 !important;
}

/* 确保搜索框和选项正确显示 */
.canvas :deep(.djs-popup input),
.canvas :deep(.djs-popup select),
.canvas :deep(.djs-popup textarea) {
  background: #ffffff !important;
  color: #262626 !important;
  border: 1px solid #d9d9d9 !important;
}

/* 确保选项列表正确显示 */
.canvas :deep(.djs-popup .djs-popup-options),
.canvas :deep(.djs-popup .djs-popup-option) {
  background: #ffffff !important;
  color: #262626 !important;
}

.canvas :deep(.djs-popup .djs-popup-option:hover) {
  background: #f5f5f5 !important;
}

/* 特别针对"更改元素"弹窗的样式 */
.canvas :deep(.djs-popup[data-action='replace']) {
  background: #ffffff !important;
  color: #262626 !important;
  border: 1px solid #d9d9d9 !important;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.15) !important;
  z-index: 10001 !important;
  opacity: 1 !important;
  backdrop-filter: none !important;
}

/* 确保搜索框正确显示 */
.canvas :deep(.djs-popup .djs-popup-search) {
  background: #ffffff !important;
  color: #262626 !important;
  border: 1px solid #d9d9d9 !important;
}

/* 确保选项列表正确显示 */
.canvas :deep(.djs-popup .djs-popup-options) {
  background: #ffffff !important;
  color: #262626 !important;
  max-height: 200px !important;
  overflow-y: auto !important;
}

/* 调试面板样式已移至 DebugI18nPanel 组件中 */
/* 保证 bio-properties-panel-checkbox 内部内容一行展示并居中 */
:deep(.bio-properties-panel-checkbox) {
  display: flex !important;
  align-items: center !important;
  gap: 8px;
  max-width: 100%;
  white-space: nowrap;
}

:deep(.bio-properties-panel-checkbox input[type='checkbox']) {
  flex: 0 0 auto;
  width: 16px;
  min-width: 16px;
  max-width: 20px;
}

:deep(.bio-properties-panel-checkbox label) {
  flex: 0 1 auto;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
</style>
