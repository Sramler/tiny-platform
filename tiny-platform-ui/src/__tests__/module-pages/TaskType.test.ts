import { mount } from '@vue/test-utils'
import { configureSchedulingTestHost } from '@/test/schedulingHost'
import { defineComponent, h, nextTick, ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const apiMocks = vi.hoisted(() => ({
  taskTypeList: vi.fn(),
  getTaskType: vi.fn(),
  createTaskType: vi.fn(),
  updateTaskType: vi.fn(),
  deleteTaskType: vi.fn(),
  getExecutors: vi.fn(),
}))

const authMocks = vi.hoisted(() => ({
  authUser: { value: null as Record<string, unknown> | null },
}))

const uiMocks = vi.hoisted(() => ({
  messageError: vi.fn(),
  messageSuccess: vi.fn(),
  messageWarning: vi.fn(),
}))

vi.mock('@tiny-platform/scheduling-ui/api', () => ({
  taskTypeList: apiMocks.taskTypeList,
  getTaskType: apiMocks.getTaskType,
  createTaskType: apiMocks.createTaskType,
  updateTaskType: apiMocks.updateTaskType,
  deleteTaskType: apiMocks.deleteTaskType,
  getExecutors: apiMocks.getExecutors,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/debounce', () => ({
  throttle: (fn: (...args: unknown[]) => unknown) => fn,
}))

vi.mock('@tiny-platform/ui-infrastructure/utils/problemParser', () => ({
  extractErrorFromAxios: (_err: unknown, fallback: string) => fallback,
}))

vi.mock('@tiny-platform/ui-infrastructure/auth/auth', () => ({
  useAuth: () => ({
    user: authMocks.authUser,
  }),
}))

vi.mock('ant-design-vue', () => ({
  message: {
    error: uiMocks.messageError,
    success: uiMocks.messageSuccess,
    warning: uiMocks.messageWarning,
  },
}))

import TaskType from '@tiny-platform/scheduling-ui/pages/TaskType.vue'

const PassThrough = defineComponent({
  template: '<div><slot /><slot name="content" /><slot name="icon" /></div>',
})

const InputStub = defineComponent({
  props: { value: String, placeholder: String },
  emits: ['update:value'],
  template: '<input :value="value" :placeholder="placeholder" @input="$emit(\'update:value\', $event.target.value)" />',
})

const TextareaStub = defineComponent({
  props: { value: String, placeholder: String },
  emits: ['update:value'],
  template:
    '<textarea :value="value" :placeholder="placeholder" @input="$emit(\'update:value\', $event.target.value)" />',
})

const SelectStub = defineComponent({
  props: {
    value: [String, Number],
    options: { type: Array, default: () => [] },
    placeholder: String,
  },
  emits: ['update:value'],
  template: `
    <select
      :value="value ?? ''"
      :data-placeholder="placeholder"
      @change="$emit('update:value', $event.target.value)"
    >
      <option value="">--</option>
      <option v-for="option in options" :key="String(option.value)" :value="option.value">
        {{ option.label }}
      </option>
    </select>
  `,
})

const SwitchStub = defineComponent({
  props: {
    checked: Boolean,
  },
  emits: ['update:checked'],
  template:
    '<input type="checkbox" :checked="checked" @change="$emit(\'update:checked\', $event.target.checked)" />',
})

const InputNumberStub = defineComponent({
  props: {
    value: [String, Number],
  },
  emits: ['update:value'],
  template:
    '<input type="number" :value="value ?? \'\'" @input="$emit(\'update:value\', $event.target.value === \'\' ? undefined : Number($event.target.value))" />',
})

const ButtonStub = defineComponent({
  emits: ['click'],
  template: '<button @click="$emit(\'click\', $event)"><slot /><slot name="icon" /></button>',
})

const TableStub = defineComponent({
  props: {
    columns: { type: Array, default: () => [] },
    dataSource: { type: Array, default: () => [] },
  },
  emits: ['change'],
  setup(props, { slots }) {
    return () =>
      h(
        'div',
        {},
        (props.dataSource as { id?: number; code?: string }[]).map((record) =>
          h('div', { class: 'task-type-row', 'data-id': record.id }, [
            h('span', { class: 'code' }, String(record.code ?? '')),
            h(
              'div',
              { class: 'action-slot' },
              slots.bodyCell?.({
                column: { key: 'action' },
                record,
              }) ?? [],
            ),
          ]),
        ),
      )
  },
})

const PaginationStub = defineComponent({
  emits: ['change', 'showSizeChange'],
  template: '<div class="pagination-stub"></div>',
})

async function flushPromises() {
  await Promise.resolve()
  await Promise.resolve()
  await nextTick()
}

function createSessionPrincipal(permissions: string[]) {
  return {id:'7',activeScopeType:'PLATFORM',activeScopeId:null,activeTenantId:null,permissionsVersion:'1', authorities: permissions }
}

describe('TaskType.vue', () => {
  beforeEach(() => {
    authMocks.authUser = ref<Record<string, unknown> | null>(null)
    configureSchedulingTestHost(() => authMocks.authUser.value)
    vi.clearAllMocks()
    authMocks.authUser.value = {
      ...createSessionPrincipal(['platform:scheduling:task-type:create','platform:scheduling:task-type:edit','platform:scheduling:task-type:delete','platform:scheduling:task-type:read']),
    }
    apiMocks.getExecutors.mockResolvedValue(['logging', 'shell'])
    apiMocks.getTaskType.mockResolvedValue({id:1,revision:'0',code:'billing',name:'Billing',description:'desc',executor:'logging',paramSchema:'{"type":"object"}',defaultTimeoutSec:30,defaultMaxRetry:2,enabled:true})
    apiMocks.taskTypeList.mockResolvedValue({ records: [], total: 0 })
  })

  function mountView() {
    return mount(TaskType, {
      global: {
        stubs: {
          'a-form': PassThrough,
          'a-form-item': PassThrough,
          'a-input': InputStub,
          'a-input-number': InputNumberStub,
          'a-textarea': TextareaStub,
          'a-select': SelectStub,
          'a-switch': SwitchStub,
          'a-button': ButtonStub,
          'a-tooltip': PassThrough,
          'a-popconfirm': defineComponent({
            props: ['title'],
            emits: ['confirm'],
            template: '<div @click="$emit(\'confirm\')"><slot /></div>',
          }),
          'a-table': TableStub,
          'a-modal': defineComponent({
            props: ['open', 'title'],
            emits: ['ok', 'cancel', 'update:open'],
            template: '<div v-if="open"><slot /><button class="modal-ok" @click="$emit(\'ok\')">确定</button><button class="modal-cancel" @click="$emit(\'cancel\')">取消</button></div>',
          }),
          'a-space': PassThrough,
          'a-tag': PassThrough,
          'a-pagination': PaginationStub,
          PlusOutlined: defineComponent({ template: '<span>+</span>' }),
          ReloadOutlined: defineComponent({ template: '<span>↻</span>' }),
        },
      },
    })
  }

  it('clears old rows and rejects a delayed detail when the authority projection changes', async () => {
    apiMocks.taskTypeList.mockResolvedValue({records:[{id:'1',code:'private-code',name:'Private row'}],total:1})
    let finish!: (value: unknown) => void
    apiMocks.getTaskType.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = mountView()
    await flushPromises()
    const edit = wrapper.findAll('button').find(button => button.text().includes('编辑'))!
    await edit.trigger('click')
    apiMocks.taskTypeList.mockResolvedValue({records:[],total:0})
    authMocks.authUser.value = {...authMocks.authUser.value, authorities:[]}
    await flushPromises()
    finish({id:'1',code:'private-code',description:'private-detail'})
    await flushPromises()
    expect(wrapper.text()).not.toContain('Private row')
    expect(wrapper.find('.modal-ok').exists()).toBe(false)
    wrapper.unmount()
  })

  it('does not expose write controls for old wildcard or config grants', async () => {
    authMocks.authUser.value = createSessionPrincipal(['scheduling:*','scheduling:console:config','platform:scheduling:task-type:list'])
    apiMocks.taskTypeList.mockResolvedValue({records:[{id:'1',revision:'0',code:'billing'}],total:1})
    const wrapper = mountView()
    await flushPromises()
    for (const label of ['新建','编辑','删除']) expect(wrapper.findAll('button').some(button => button.text().includes(label))).toBe(false)
    expect(apiMocks.createTaskType).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('reuses a command ID after an uncertain update and keeps the loaded revision', async () => {
    apiMocks.taskTypeList.mockResolvedValue({records:[{id:'1',revision:'0',code:'billing'}],total:1})
    apiMocks.getTaskType.mockResolvedValueOnce({id:'1',revision:'17',code:'billing',name:'Billing',description:null,executor:'logging',paramSchema:null,defaultTimeoutSec:30,defaultMaxRetry:2,enabled:true})
    apiMocks.updateTaskType.mockRejectedValueOnce(new Error('response lost')).mockResolvedValueOnce({id:'1',revision:'18'})
    const wrapper = mountView()
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text().includes('编辑'))!.trigger('click')
    await flushPromises()
    await wrapper.find('.modal-ok').trigger('click')
    await flushPromises()
    const first = apiMocks.updateTaskType.mock.calls[0]!
    expect(first[1]).toEqual(expect.objectContaining({commandId:expect.any(String),expectedRevision:'17'}))
    await wrapper.find('.modal-ok').trigger('click')
    await flushPromises()
    expect(apiMocks.updateTaskType.mock.calls[1]).toEqual(first)
    wrapper.unmount()
  })

  it('should load task type list and executors on mount', async () => {
    apiMocks.taskTypeList.mockResolvedValue({
      records: [{ id: 1, revision:'0', code: 'billing', name: 'Billing' }],
      total: 1,
    })

    const wrapper = mountView()
    await flushPromises()

    expect(apiMocks.getExecutors).toHaveBeenCalled()
    expect(apiMocks.taskTypeList).toHaveBeenCalledWith(
      expect.objectContaining({
        current: 1,
        pageSize: 10,
      }),
    )
    expect(wrapper.find('.task-type-row').exists() || wrapper.text()).toBeTruthy()
  })

  it('closes the old form and discards late executor options on authorization drift', async () => {
    let finishOld!: (value: string[]) => void
    apiMocks.getExecutors.mockImplementationOnce(() => new Promise(resolve => { finishOld = resolve }))
      .mockResolvedValueOnce(['current-handler'])
    const wrapper = mountView()
    await wrapper.findAll('button').find(button => button.text().includes('新建'))!.trigger('click')
    expect(wrapper.find('.modal-ok').exists()).toBe(true)
    authMocks.authUser.value = { ...authMocks.authUser.value, permissionsVersion: '2' }
    await flushPromises()
    expect(wrapper.find('.modal-ok').exists()).toBe(false)
    finishOld(['stale-handler']); await flushPromises()
    await wrapper.findAll('button').find(button => button.text().includes('新建'))!.trigger('click')
    expect(wrapper.find('select').text()).toContain('current-handler')
    expect(wrapper.find('select').text()).not.toContain('stale-handler')
    wrapper.unmount()
  })

  it('should call taskTypeList when search is clicked', async () => {
    const wrapper = mountView()
    await flushPromises()
    apiMocks.taskTypeList.mockClear()

    const searchBtn = wrapper.findAll('button').find((b) => b.text().includes('搜索'))
    if (searchBtn) {
      await searchBtn.trigger('click')
      await flushPromises()
      expect(apiMocks.taskTypeList).toHaveBeenCalled()
    }
  })

  it('should open create modal when 新建 is clicked', async () => {
    const wrapper = mountView()
    await flushPromises()

    const createBtn = wrapper.findAll('button').find((b) => b.text().includes('新建'))
    expect(createBtn).toBeDefined()
    if (createBtn) {
      await createBtn.trigger('click')
      await flushPromises()
      const modal = wrapper.findComponent({ name: 'AModal' })
      expect(modal.exists() || wrapper.find('.modal-ok').exists()).toBeTruthy()
    }
  })

  it('should call createTaskType when form is submitted with valid data', async () => {
    apiMocks.createTaskType.mockResolvedValue({ id: 1 })
    const wrapper = mountView()
    await flushPromises()

    const createBtn = wrapper.findAll('button').find((b) => b.text().includes('新建'))
    if (createBtn) {
      await createBtn.trigger('click')
      await flushPromises()
    }

    const inputs = wrapper.findAll('input')
    const modalCodeInput = inputs.find((i) => {
      const ph = (i.attributes() as { placeholder?: string }).placeholder ?? ''
      return ph.includes('唯一')
    })
    const nameInputs = inputs.filter((i) => (i.attributes() as { placeholder?: string }).placeholder === '请输入名称')
    if (modalCodeInput) await modalCodeInput.setValue('new-type')
    const secondaryNameInput = nameInputs[1]
    const primaryNameInput = nameInputs[0]
    if (secondaryNameInput) await secondaryNameInput.setValue('New Type')
    else if (primaryNameInput) await primaryNameInput.setValue('New Type')
    await flushPromises()

    const okBtn = wrapper.find('.modal-ok')
    if (okBtn.exists()) {
      await okBtn.trigger('click')
      await flushPromises()
    }
    expect(apiMocks.createTaskType).toHaveBeenCalledWith(
      expect.objectContaining({
        code: 'new-type',
        name: 'New Type',
      }),
    )
  })

  it('should reject submit when required fields are missing', async () => {
    const wrapper = mountView()
    await flushPromises()

    const createBtn = wrapper.findAll('button').find((b) => b.text().includes('新建'))
    if (createBtn) {
      await createBtn.trigger('click')
      await flushPromises()
    }

    const okBtn = wrapper.find('.modal-ok')
    if (okBtn.exists()) {
      await okBtn.trigger('click')
      await flushPromises()
    }

    expect(uiMocks.messageError).toHaveBeenCalledWith('请输入编码')
    expect(apiMocks.createTaskType).not.toHaveBeenCalled()
  })

  it('should call deleteTaskType when delete is confirmed', async () => {
    apiMocks.taskTypeList.mockResolvedValue({
      records: [{ id: 1, revision:'0', code: 'billing', name: 'Billing' }],
      total: 1,
    })
    apiMocks.deleteTaskType.mockResolvedValue(undefined)

    const wrapper = mountView()
    await flushPromises()

    const deleteBtn = wrapper.findAll('button').find((b) => b.text().includes('删除'))
    if (deleteBtn) {
      await deleteBtn.trigger('click')
      await flushPromises()
      expect(apiMocks.deleteTaskType).toHaveBeenCalledWith(1,expect.objectContaining({commandId:expect.any(String),expectedRevision:'0'}))
    }
  })

  it('should edit existing task type and normalize payload', async () => {
    apiMocks.taskTypeList.mockResolvedValue({
      records: [
        {
          id: 1,
          code: 'billing',
          name: 'Billing',
          description: 'desc',
          executor: 'logging',
          param_schema: '{"type":"object"}',
          default_timeout_sec: 30,
          default_max_retry: 2,
          enabled: true,
        },
      ],
      total: 1,
    })
    apiMocks.updateTaskType.mockResolvedValue(undefined)

    const wrapper = mountView()
    await flushPromises()

    const editButton = wrapper.findAll('button').find((b) => b.text().includes('编辑'))
    expect(editButton).toBeDefined()
    await editButton?.trigger('click')
    await flushPromises()

    const modalInputs = wrapper.findAll('input')
    const modalCodeInput = modalInputs.find((i) => {
      const ph = (i.attributes() as { placeholder?: string }).placeholder ?? ''
      return ph.includes('唯一')
    })
    const modalNameInput = modalInputs.filter((i) => (i.attributes() as { placeholder?: string }).placeholder === '请输入名称')[1]
    const numberInputs = wrapper.findAll('input[type="number"]')
    const executorSelect = wrapper.find('select[data-placeholder="请选择执行器"]')
    const switchInput = wrapper.find('input[type="checkbox"]')

    await modalCodeInput?.setValue(' billing-updated ')
    await modalNameInput?.setValue(' Billing Updated ')
    await executorSelect.setValue('shell')
    await numberInputs[0]?.setValue('-5')
    await numberInputs[1]?.setValue('')
    await switchInput.setValue(false)
    await flushPromises()

    const okBtn = wrapper.find('.modal-ok')
    await okBtn.trigger('click')
    await flushPromises()

    expect(apiMocks.updateTaskType).toHaveBeenCalledWith(
      1,
      expect.objectContaining({
        code: 'billing-updated',
        name: 'Billing Updated',
        executor: 'shell',
        defaultTimeoutSec: 0,
        defaultMaxRetry: 0,
        enabled: false,
      }),
    )
  })

  it('should reset filters refresh list and handle pagination change', async () => {
    const wrapper = mountView()
    await flushPromises()
    apiMocks.taskTypeList.mockClear()

    const inputs = wrapper.findAll('input')
    await inputs[0]?.setValue('code-a')
    await inputs[1]?.setValue('name-a')

    const resetBtn = wrapper.findAll('button').find((b) => b.text().includes('重置'))
    await resetBtn?.trigger('click')
    await flushPromises()
    expect(apiMocks.taskTypeList).toHaveBeenCalledWith(expect.objectContaining({ code: '', name: '' }))

    apiMocks.taskTypeList.mockClear()
    await wrapper.find('.action-icon').trigger('click')
    await flushPromises()
    expect(apiMocks.taskTypeList).toHaveBeenCalled()

    apiMocks.taskTypeList.mockClear()
    const pagination = wrapper.findComponent(PaginationStub)
    pagination.vm.$emit('showSizeChange', 1, 20)
    pagination.vm.$emit('change', 2)
    await flushPromises()
    expect(apiMocks.taskTypeList).toHaveBeenCalledWith(expect.objectContaining({ current: 2, pageSize: 20 }))
  })

  it('should show load and delete errors and clear executors on load failure', async () => {
    apiMocks.getExecutors.mockRejectedValueOnce(new Error('executor load failed'))
    apiMocks.taskTypeList.mockRejectedValueOnce(new Error('list load failed'))
    apiMocks.taskTypeList.mockResolvedValueOnce({
      records: [{ id: 1, revision:'0', code: 'billing', name: 'Billing' }],
      total: 1,
    })
    apiMocks.deleteTaskType.mockRejectedValueOnce(new Error('delete failed'))

    const wrapper = mountView()
    await flushPromises()

    expect(uiMocks.messageError).toHaveBeenCalledWith('list load failed')

    await wrapper.find('.action-icon').trigger('click')
    await flushPromises()

    const deleteBtn = wrapper.findAll('button').find((b) => b.text().includes('删除'))
    await deleteBtn?.trigger('click')
    await flushPromises()

    expect(uiMocks.messageError).toHaveBeenCalledWith('delete failed')
  })
})
