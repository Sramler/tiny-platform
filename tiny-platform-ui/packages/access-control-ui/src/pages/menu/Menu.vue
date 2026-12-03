<template>
  <!-- 外层内容容器，统一风格 -->
  <div class="content-container" style="position: relative;">
    <div class="content-card">
      <div v-if="!canReadMenuManagement" class="platform-guard-card">
        <div class="platform-guard-kicker">Permission Required</div>
        <h3>菜单管理需要额外授权</h3>
        <p>
          当前账号没有菜单管理读取权限，请联系管理员。
        </p>
      </div>

      <div v-if="canReadMenuManagement" :class="{ 'embedded-menu-content': dataAreaScroll }">
      <!-- 查询表单，风格与用户管理一致 -->
      <div class="form-container">
        <a-form layout="inline" :model="query">
          <a-form-item label="资源标识">
            <a-input v-model:value="query.name" placeholder="请输入资源标识" />
          </a-form-item>
          <a-form-item label="资源名称">
            <a-input v-model:value="query.title" placeholder="请输入资源名称" />
          </a-form-item>
          <a-form-item label="是否启用">
            <a-select v-model:value="query.enabled" allow-clear placeholder="全部">
              <a-select-option value="true">启用</a-select-option>
              <a-select-option value="false">禁用</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item>
            <a-button type="primary" @click="throttledSearch" aria-label="查询" title="查询"><SearchOutlined /></a-button>
            <a-button class="ml-2" @click="throttledReset" aria-label="重置" title="重置"><ReloadOutlined /></a-button>
          </a-form-item>
        </a-form>
      </div>

      <!-- 工具栏，包含批量操作、新建、刷新、列设置等 -->
      <div class="toolbar-container">
        <div class="table-title">菜单列表</div>
        <div class="table-actions">
          <div v-if="!dataAreaScroll && canDeleteMenuManagement && selectedRowKeys.length > 0" class="batch-actions">
            <a-button type="primary" danger :disabled="!canDeleteMenuManagement || !selectedRowKeys.length || !listReadReady" :title="!canDeleteMenuManagement ? '当前未获删除权限或展示授权' : undefined" @click="throttledBatchDelete" class="toolbar-btn">
              批量删除 ({{ selectedRowKeys.length }})
            </a-button>
            <a-button v-if="selectedRowKeys.length" @click="clearSelection" class="toolbar-btn">取消选择</a-button>
          </div>
          <a-tooltip :title="!canCreateMenuManagement ? '当前未获新增权限或展示授权，请联系授权负责人' : !listReadReady ? '请等待列表读取完成后新增' : undefined">
            <span v-if="dataAreaScroll || canCreateMenuManagement"><a-button type="link" :disabled="!canCreateMenuManagement || !listReadReady" @click="throttledCreate" aria-label="新增" title="新增" class="toolbar-btn">
              <template #icon><PlusOutlined /></template>
              
            </a-button></span>
          </a-tooltip>
          <a-tooltip title="刷新">
            <span class="action-icon" @click="throttledRefresh">
              <ReloadOutlined :spin="refreshing" />
            </span>
          </a-tooltip>
          <a-popover placement="bottomRight" trigger="click">
            <template #content>
              <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px;">
                <div style="display: flex; align-items: center;">
                  <a-checkbox :checked="showColumnKeys.length === allColumns.length"
                    :indeterminate="showColumnKeys.length > 0 && showColumnKeys.length < allColumns.length"
                    @change="onCheckAllChange" />
                  <span style="font-weight: bold; margin-left: 8px;">列展示/排序</span>
                </div>
                <span style="font-weight: bold; color: var(--color-link, #0958d9); cursor: pointer;" @click="resetColumnOrder">
                  重置
                </span>
              </div>
              <VueDraggable v-model="draggableColumns"
                :item-key="(item: any) => item?.dataIndex || ('col_' + Math.random())" handle=".drag-handle"
                @end="onDragEnd" class="draggable-columns" ghost-class="sortable-ghost" chosen-class="sortable-chosen"
                tag="div">
                <template #item="{ element }">
                  <div class="draggable-column-item">
                    <HolderOutlined class="drag-handle" />
                    <a-checkbox :checked="showColumnKeys.includes(element.dataIndex)"
                      @change="onColumnCheckboxChange(element.dataIndex, $event)">
                      {{ element.title }}
                    </a-checkbox>
                  </div>
                </template>
              </VueDraggable>
            </template>
            <a-tooltip title="列设置">
              <SettingOutlined class="action-icon" />
            </a-tooltip>
          </a-popover>
        </div>
      </div>

      <!-- 表格区域，支持多选、动态列 -->
      <div class="table-container">
        <div class="table-scroll-container" :class="{ 'resource-data-region embedded-data-scroll': dataAreaScroll }">
          <a-table :columns="columns" :data-source="tableData" :row-key="(record: any) => String(record.id)" bordered
            :loading="loading" :row-selection="rowSelection" :custom-row="onCustomRow" :row-class-name="getRowClassName"
            :scroll="tableScroll" :expanded-row-keys="expandedRowKeys" :expand-icon-column-index="expandIconColumnIndex"
            :expand-icon="renderTreeExpandIcon" :row-expandable="isTreeRowExpandable"
            :children-column-name="MENU_TREE_CHILDREN_COLUMN" :indent-size="MENU_TREE_INDENT_SIZE" :pagination="false"
            @expand="handleTableExpand" @expandedRowsChange="handleExpandedRowsChange">
            <template #bodyCell="{ column, record }">
              <template v-if="column.dataIndex === 'icon'">
                <div class="icon-cell">
                  <Icon v-if="record.icon && record.showIcon" :icon="record.icon" className="menu-icon" />
                  <span v-else class="no-icon">-</span>
                </div>
              </template>
              <template v-else-if="column.dataIndex === 'hidden'">
                <a-tag :color="record.hidden ? 'red' : 'green'">
                  {{ record.hidden ? '隐藏' : '显示' }}
                </a-tag>
              </template>
              <template v-else-if="column.dataIndex === 'keepAlive'">
                <a-tag :color="Number(record.type) === 1 && record.keepAlive ? 'blue' : 'default'">
                  {{ Number(record.type) === 1 ? (record.keepAlive ? '缓存' : '不缓存') : '不适用' }}
                </a-tag>
              </template>
              <template v-else-if="column.dataIndex === 'presentation'">{{ record.type === 1 ? (record.presentation === 'TAB' ? '路由页签' : '独立页面') : '导航分组' }}</template>
              <template v-else-if="column.dataIndex === 'type'">
                <a-tag :color="getTypeColor(record.type)">
                  {{ getTypeText(record.type) }}
                </a-tag>
              </template>
              <template v-else-if="column.dataIndex === 'enabled'">
                <a-tag :color="record.enabled ? 'green' : 'red'">
                  {{ record.enabled ? '启用' : '禁用' }}
                </a-tag>
              </template>
              <template v-else-if="column.dataIndex === 'title'">
                {{ record.title || record.name || '—' }}
              </template>
              <template v-else-if="column.dataIndex === 'entryType'">
                {{ menuEntryType(record) }}
                <div v-if="record.contentPage" class="menu-content-page">{{ contentPageLabel(record.contentPage) }}</div>
              </template>
              <template v-else-if="column.dataIndex === 'functionModule'">
                <span class="function-module-name" :title="menuFunctionModule(record)?.name">{{ menuFunctionModule(record)?.name || '—' }}</span>
              </template>
              <template v-else-if="column.dataIndex === 'permission'"><span :title="'完整条件以访问要求为准'">{{ record.permission || '请查看访问要求' }}</span></template>
              <template v-else-if="column.dataIndex === 'url'"><span :title="record.url">{{ record.url || '—' }}</span></template>
              <template v-else-if="column.dataIndex === 'action'">
                <div class="action-buttons">
                  <a-tooltip title="查看" :trigger="['hover','focus']"><a-button v-if="canViewMenu" type="link" size="small" aria-label="查看" @click.stop="viewMenu(record as MenuItem)"><EyeOutlined /></a-button></a-tooltip>
                  <a-button v-if="!canUpdateMenuManagement && presentation.visible('menu-requirements-read') && authorization.allows('requirements:view')" type="link" size="small" @click.stop="requirementsMenu = Number(record.id)">查看访问权限</a-button>
                  <a-tooltip title="编辑" :trigger="['hover', 'focus']"><a-button v-if="canUpdateMenuManagement" type="link" size="small" @click.stop="throttledEdit(record)" aria-label="编辑" title="编辑" class="action-btn">
                    <template #icon>
                      <EditOutlined />
                    </template>
                  </a-button></a-tooltip>
                  <a-tooltip v-if="canCreateMenuManagement && (record.projectionKind === 'STRUCTURAL_ANCESTOR' || (record.leaf && record.type !== 0 && !canHostRouteTabs(record)))" title="当前入口不可添加子资源">
                    <a-button type="link" size="small" :disabled="true" aria-label="新增子资源" title="新增子资源" class="action-btn">
                      <template #icon>
                        <PlusOutlined />
                      </template>
                    </a-button>
                  </a-tooltip>
                  <a-button v-else-if="canCreateMenuManagement" type="link" size="small" @click.stop="throttledAddChild(record)" aria-label="新增子资源" title="新增子资源" class="action-btn">
                    <template #icon>
                      <PlusOutlined />
                    </template>
                  </a-button>
                  <a-tooltip title="删除" :trigger="['hover', 'focus']"><a-button v-if="canDeleteMenuManagement" type="link" size="small" danger aria-label="删除" title="删除" @click.stop="throttledDelete(record)"><DeleteOutlined /></a-button></a-tooltip>
                  <MoreAction :width="48" v-if="record.projectionKind !== 'STRUCTURAL_ANCESTOR' && [0,1].includes(Number(record.type)) && presentation.visible('menu-api-dependencies-read')"><template #overlay><a-menu><a-menu-item v-if="[0,1].includes(Number(record.type)) && presentation.visible('menu-api-dependencies-read')" @click.stop="openResourceRelations(record as MenuItem)">资源关联</a-menu-item></a-menu></template></MoreAction>
                  <span v-else class="more-action-placeholder" aria-hidden="true"></span>
</div>
              </template>
            </template>
          </a-table>
        </div>
      </div>
    </div>

    <!-- 抽屉表单，编辑/新建菜单 -->
		    <a-drawer v-model:open="drawerVisible" :title="readonlyMode ? '查看资源' : drawerMode === 'create' ? '新增资源' : '编辑资源'" width="600px"
		      :get-container="false" :style="{position:'absolute'}" @close="handleDrawerClose">
            <template #extra><a-tooltip v-if="readonlyMode && canUpdateMenuManagement" title="编辑" :trigger="['hover','focus']"><a-button type="link" aria-label="切换到编辑" :loading="switchingView" @click="switchViewToEdit"><EditOutlined /></a-button></a-tooltip></template>
		      <MenuForm ref="menuForm" v-if="drawerVisible" :mode="drawerMode" :readonly="readonlyMode" :menu-data="currentMenu" :parent-menu="parentMenu" :read-ready="draftReadReady"
		        @submit="handleFormSubmit" @cancel="handleDrawerClose" />
		    </a-drawer>

	      </div>
	    </div>

<a-drawer :open="requirementsMenu !== null" title="访问权限详情（只读）" width="760px" @close="requirementsMenu = null">
      <MenuRequirementsEditor v-if="requirementsMenu !== null" :menu-id="requirementsMenu" readonly />
    </a-drawer>
<a-drawer :open="relationsPage !== null" title="资源关联" width="1000px" @close="closeRelationsPage" destroy-on-close>
      <PageRelations ref="relationsView" v-if="relationsPage" :page-id="relationsPage.id" :page-path="relationsPage.path" :page-info="relationsPage" />
      <template #footer><DependencyFooter :editor="relationsView?.footerEditor" /></template>
    </a-drawer>
</template>

<script setup lang="ts">
import { resourceWriteError } from '../resource/resourceWriteError'
import { confirmVerificationDraftLeave } from '../../composables/operationVerificationDrafts'
function closeRelationsPage() { if (confirmVerificationDraftLeave()) relationsPage.value = null }

import { useMenuPagePresentation } from '../../composables/resourcePresentation'
const props = defineProps<{ dataAreaScroll?: boolean; presentationPagePath?: string }>()
const presentation = useMenuPagePresentation(computed(() => props.presentationPagePath ?? '/system/menu'))
import PageRelations from '../resource/PageRelations.vue'
import { canHostRouteTabs, contentPageLabel, menuEntryType, menuFunctionModule, type MenuEntry } from './menuFunctionEntry'
const viewTarget=ref<MenuItem|null>(null),switchingView=ref(false),readonlyMode=ref(false)
async function switchViewToEdit(){
  const target=viewTarget.value,valid=authorization.capture('edit')
  if(!target?.id||!canUpdateMenuManagement.value||!valid()||switchingView.value)return
  switchingView.value=true
  try{await handleEdit(target);if(valid()&&drawerVisible.value&&!readonlyMode.value)viewTarget.value=null
  }catch{message.error('无法核验当前资源，请重试后再编辑')}finally{switchingView.value=false}
}
async function viewMenu(record:MenuItem){
  const current = authorization.capture('view')
  if (!record.id || !current()) return
  const attempt = ++draftGeneration
  try {
    const detail = await getMenuDetail(Number(record.id))
    if (attempt !== draftGeneration || !current()) return
    viewTarget.value = detail
    readonlyMode.value = true
    drawerMode.value = 'edit'
    currentMenu.value = detail
    parentMenu.value = null
    draftReadReady.value = true
    drawerVisible.value = true
  } catch {
    if (attempt === draftGeneration && current()) message.error('读取资源详情失败')
  }
}
import MoreAction from '@tiny-platform/ui-kit/components/MoreAction.vue'
import DependencyFooter from "../resource/DependencyFooter.vue"
const relationsView=ref<InstanceType<typeof PageRelations>>()
const relationsPage = ref<(MenuEntry & Pick<MenuItem, 'name' | 'title' | 'enabled'> & { id: number; path: string }) | null>(null)
function openResourceRelations(record: MenuItem) {
  if (!record.id || record.projectionKind === 'STRUCTURAL_ANCESTOR' || !presentation.visible('menu-api-dependencies-read')) return
  relationsPage.value = {
    id: record.id, path: record.url ?? '', name: record.name, title: record.title, enabled: record.enabled,
    type: record.type, presentation: record.presentation, projectionKind: record.projectionKind,
    contentPage: record.contentPage, functionModule: menuFunctionModule(record),
  }
}
// 引入Vue相关API
import { h, ref, computed, onMounted, watch, onBeforeUnmount } from 'vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import type { ColumnsType } from 'ant-design-vue/es/table'
import type { CheckboxChangeEvent } from 'ant-design-vue/es/checkbox/interface'
// 引入菜单API
import { getMenusByParentId, createMenu, updateMenu, deleteMenu, batchDeleteMenus, type MenuItem, menuList, menuTreeAll, getMenuForEdit, getMenuDetail } from '@tiny-platform/access-control-ui/api/menu'
// 引入Antd组件和图标
import { message, Modal } from 'ant-design-vue'
import {
  ReloadOutlined,
  SearchOutlined,
  EyeOutlined,
  EllipsisOutlined,
  PlusOutlined,
  EditOutlined,
  DeleteOutlined,
  SettingOutlined,
  HolderOutlined
} from '@ant-design/icons-vue'
import VueDraggable from 'vuedraggable'
import MenuForm from './MenuForm.vue'
const menuForm = ref<InstanceType<typeof MenuForm>>()
import MenuRequirementsEditor from './MenuRequirementsEditor.vue'
const requirementsMenu = ref<number | null>(null)
import { useMenuAuthorization } from '../../composables/useMenuAuthorization'
const authorization = useMenuAuthorization()
import Icon from '@tiny-platform/ui-kit/components/Icon.vue' // 通用图标回显组件
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import {
  MENU_MANAGEMENT_READ_AUTHORITIES,
} from '@tiny-platform/ui-infrastructure/constants/permission'
import { ACTIVE_SCOPE_CHANGED_EVENT } from '@tiny-platform/ui-infrastructure/utils/activeScopeEvents'

// MenuItem 类型补充 expanded 和 _childrenLoaded 字段，消除TS报错
type MenuItemEx = MenuItem & {
  expanded?: boolean;
  _childrenLoaded?: boolean;
  leaf?: boolean | number; // 添加 leaf 属性，支持 boolean 或 number 类型
  _loading?: boolean; // 添加加载状态属性
  children?: MenuItemEx[];
}
type MenuColumnConfig = { title: string; dataIndex: string; align?: 'left' | 'center' | 'right'; width?: number; fixed?: 'left' | 'right' }
type MenuQueryState = {
  name: string
  title: string
  enabled: string | undefined
  parentId: number | null
}

// 查询条件，包含parentId用于按层级查询
const query = ref<MenuQueryState>({
  name: '',
  title: '',
  enabled: undefined as string | undefined,
  parentId: null // 默认查询顶级菜单，允许 null
})

// 表格数据
const tableData = ref<MenuItemEx[]>([])
const { user } = useAuth()
const menuAuthorities = computed(() => new Set(runtimeAuthorities(user.value)))

function hasAnyMenuAuthority(requiredAuthorities: string[]) {
  return requiredAuthorities.some((authority) => menuAuthorities.value.has(authority))
}

const canViewMenu = computed(() => authorization.allows('view'))
const canReadMenuManagement = computed(() => authorization.allows('list'))

const canCreateMenuManagement = computed(() => presentation.visible('menu-create') && authorization.allows('create'))
const canUpdateMenuManagement = computed(() => presentation.visible('menu-edit') && authorization.allows('edit'))
const canDeleteMenuManagement = computed(() => presentation.visible('menu-delete') && authorization.allows('delete'))

// 加载状态
const loading = ref(false)

// 选中行key
const selectedRowKeys = ref<string[]>([])
const MENU_TREE_CHILDREN_COLUMN = 'children'
const MENU_TREE_INDENT_SIZE = 24
const TREE_EXPAND_ICON_SELECTION_OFFSET = 2

// 所有列定义
const INITIAL_COLUMNS: MenuColumnConfig[] = [
  { title: '资源名称', dataIndex: 'title' },
  { title: '入口类型', dataIndex: 'entryType', width: 160 },
  { title: '所属功能', dataIndex: 'functionModule', width: 168 },
  { title: '资源标识', dataIndex: 'name' },
  { title: '图标', dataIndex: 'icon', align: 'center' },
  { title: '导航路由', dataIndex: 'url' },
  { title: '访问要求摘要', dataIndex: 'permission' },
  { title: '排序', dataIndex: 'sort', align: 'center' },
  { title: '呈现方式', dataIndex: 'presentation', align: 'center' },
  { title: '资源类型', dataIndex: 'type', align: 'center' },
  { title: '是否启用', dataIndex: 'enabled', align: 'center' },
  { title: '导航显示', dataIndex: 'hidden', align: 'center' },
  { title: '页面缓存', dataIndex: 'keepAlive', align: 'center' },
  { title: '操作', dataIndex: 'action', width: 200, fixed: 'right', align: 'center' }
]

const allColumns = ref([...INITIAL_COLUMNS])
const draggableColumns = ref([...INITIAL_COLUMNS])
const DEFAULT_COLUMN_KEYS = INITIAL_COLUMNS.map(col => col.dataIndex)
  .filter(key => key !== 'type' && key !== 'presentation')
const showColumnKeys = ref([...DEFAULT_COLUMN_KEYS])

watch(allColumns, (val) => {
  try {
    showColumnKeys.value = showColumnKeys.value.filter(key => val.some(col => col.dataIndex === key))
  } catch (error) {
    console.warn('watch allColumns error:', error)
  }
})

watch(draggableColumns, (val) => {
  try {
    allColumns.value = val.filter(col => typeof col.dataIndex === 'string')
    showColumnKeys.value = showColumnKeys.value.filter(key => allColumns.value.some(col => col.dataIndex === key))
  } catch (error) {
    console.warn('watch draggableColumns error:', error)
  }
})

// 列复选框变化
function onCheckboxChange(dataIndex: string, checked: boolean) {
  try {
    if (!dataIndex) return
    if (checked) {
      if (!showColumnKeys.value.includes(dataIndex)) showColumnKeys.value.push(dataIndex)
    } else {
      showColumnKeys.value = showColumnKeys.value.filter(key => key !== dataIndex)
    }
  } catch (error) {
    console.warn('onCheckboxChange error:', error)
  }
}

// 列全选
function onCheckAllChange(e: CheckboxChangeEvent) {
  try {
    if (e.target.checked) {
      showColumnKeys.value = INITIAL_COLUMNS.map(col => col.dataIndex)
    } else {
      showColumnKeys.value = []
    }
  } catch (error) {
    console.warn('onCheckAllChange error:', error)
  }
}

function onColumnCheckboxChange(dataIndex: string, e: CheckboxChangeEvent) {
  onCheckboxChange(dataIndex, Boolean(e.target?.checked))
}

function resetColumnOrder() {
  try {
    allColumns.value = [...INITIAL_COLUMNS]
    draggableColumns.value = [...INITIAL_COLUMNS]
    showColumnKeys.value = [...DEFAULT_COLUMN_KEYS]
  } catch (error) {
    console.warn('resetColumnOrder error:', error)
  }
}

// 拖拽结束
function onDragEnd() {
  try {
    // 拖拽结束后的处理逻辑
  } catch (error) {
    console.warn('onDragEnd error:', error)
  }
}

// 计算最终表格列
const columns = computed<ColumnsType<MenuItemEx>>(() => {
  try {
    return [
      {
        title: '序号',
        dataIndex: 'index',
        width: 80,
        align: 'left',
        fixed: 'left',
        customRender: ({ index }: { index?: number }) => {
          try {
            return (typeof index === 'number' ? index : 0) + 1
          } catch (error) {
            console.warn('columns customRender error:', error)
            return 0
          }
        }
      },
      ...INITIAL_COLUMNS.filter(col => showColumnKeys.value.includes(col.dataIndex))
    ]
  } catch (error) {
    console.warn('columns computed error:', error)
    return []
  }
})

// 多选配置
const rowSelection = computed(() => {
  if (props.dataAreaScroll) return undefined
  try {
    return {
      selectedRowKeys: selectedRowKeys.value,
      onChange: (selectedKeys: (string | number)[]) => {
        try {
          selectedRowKeys.value = selectedKeys.map(String)
        } catch (error) {
          console.warn('rowSelection onChange error:', error)
        }
      },
      checkStrictly: false,
      preserveSelectedRowKeys: true,
      fixed: true
    }
  } catch (error) {
    console.warn('rowSelection computed error:', error)
    return {}
  }
})

// 展开的节点keys
const expandedRowKeys = ref<string[]>([])

// 计算资源名称列的索引
const expandIconColumnIndex = computed(() => {
  const preferredColumnIndexes = [
    columns.value.findIndex((col) => 'dataIndex' in col && col.dataIndex === 'title'),
    columns.value.findIndex((col) => 'dataIndex' in col && col.dataIndex === 'name'),
  ]
  const targetColumnIndex = preferredColumnIndexes.find((index) => index >= 0)
  if (targetColumnIndex === undefined) {
    return undefined
  }
  // Ant Design Vue inserts a selection column and subtracts one from a positive explicit index.
  return targetColumnIndex + (rowSelection.value ? TREE_EXPAND_ICON_SELECTION_OFFSET : 0)
})

function normalizeMenuItem(item: MenuItem): MenuItemEx {
  const serverChildren = Array.isArray(item.children) ? item.children : []
  const hasChildrenFromServer = serverChildren.length > 0
  const isNonLeafNode = item.leaf === false || item.leaf === 0
  const normalizedChildren = hasChildrenFromServer
    ? serverChildren.map((child) => normalizeMenuItem(child))
    : undefined

  return {
    ...item,
    enabled: item.enabled !== undefined ? item.enabled : true,
    expanded: false,
    _loading: false,
    _childrenLoaded: hasChildrenFromServer || !isNonLeafNode,
    children: hasChildrenFromServer ? normalizedChildren : (isNonLeafNode ? [] : undefined),
  }
}

function isExpandableMenuNode(node: MenuItemEx) {
  return node.leaf === false || node.leaf === 0
}

function updateMenuTree(
  nodes: MenuItemEx[],
  targetKey: string,
  updater: (node: MenuItemEx) => MenuItemEx,
): MenuItemEx[] {
  return nodes.map((node) => {
    if (String(node.id) === targetKey) {
      return updater(node)
    }
    if (node.children?.length) {
      return {
        ...node,
        children: updateMenuTree(node.children, targetKey, updater),
      }
    }
    return node
  })
}

async function handleTreeExpand(expanded: boolean, record: MenuItemEx) {
  const current = authorization.capture('list')
  if (!current()) return
  const recordKey = String(record.id ?? '')
  const recordId = Number(record.id)
  if (!recordKey || !Number.isFinite(recordId) || recordId <= 0) {
    return
  }

  if (!expanded) {
    expandedRowKeys.value = expandedRowKeys.value.filter((key) => key !== recordKey)
    return
  }

  if (!expandedRowKeys.value.includes(recordKey)) {
    expandedRowKeys.value = [...expandedRowKeys.value, recordKey]
  }

  if (!isExpandableMenuNode(record) || record._childrenLoaded || record._loading) {
    return
  }

  tableData.value = updateMenuTree(tableData.value, recordKey, (node) => ({
    ...node,
    _loading: true,
  }))

  try {
    const childMenus = await getMenusByParentId(recordId)
    if (!current()) return
    const normalizedChildren = (childMenus || []).map((item) => normalizeMenuItem(item))
    tableData.value = updateMenuTree(tableData.value, recordKey, (node) => ({
      ...node,
      _loading: false,
      _childrenLoaded: true,
      children: normalizedChildren.length > 0 ? normalizedChildren : undefined,
      leaf: normalizedChildren.length === 0 ? true : node.leaf,
    }))
    if (normalizedChildren.length === 0) {
      expandedRowKeys.value = expandedRowKeys.value.filter((key) => key !== recordKey)
    } else if (!expandedRowKeys.value.includes(recordKey)) {
      // 懒加载场景下，表格可能在 children 挂载前回写空 expandedKeys，这里补一次展开状态。
      expandedRowKeys.value = [...expandedRowKeys.value, recordKey]
    }
  } catch (error) {
    console.error('[菜单调试] getMenusByParentId 请求异常', error)
    tableData.value = updateMenuTree(tableData.value, recordKey, (node) => ({
      ...node,
      _loading: false,
    }))
  }
}

// 展开配置（树形结构专用）
function renderTreeExpandIcon({ prefixCls, expanded, expandable, record, onExpand }: {
  prefixCls: string
  expanded: boolean
  expandable: boolean
  record: MenuItemEx
  onExpand: (record: MenuItemEx, event: MouseEvent) => void
}) {
  const iconPrefix = `${prefixCls}-row-expand-icon`
  if (!expandable) return h('span', { class: [iconPrefix, `${iconPrefix}-spaced`], 'aria-hidden': 'true' })
  return h('button', {
    type: 'button',
    class: [iconPrefix, `${iconPrefix}-${expanded ? 'expanded' : 'collapsed'}`, 'menu-tree-expand-icon'],
    'aria-expanded': expanded,
    'aria-label': expanded ? '收起子菜单' : '展开子菜单',
    onClick: (event: MouseEvent) => {
      event.stopPropagation()
      onExpand(record, event)
    },
  })
}

function isTreeRowExpandable(record: MenuItemEx) {
  return (record.leaf === false || record.leaf === 0) && (!record._childrenLoaded || Boolean(record.children?.length))
}

function handleTableExpand(expanded: boolean, record: MenuItemEx) {
  void handleTreeExpand(expanded, record)
}

function handleExpandedRowsChange(expandedKeys: (string | number)[]) {
  try {
    expandedRowKeys.value = expandedKeys.map(String)
  } catch (error) {
    console.warn('expandedRowsChange error:', error)
  }
}

const tableScroll = computed(() => ({ x: 'max-content', ...(props.dataAreaScroll ? { y: '100%' } : {}) }))

// 加载数据 - 使用list结构加载
let loadGeneration = 0
async function loadData() {
  const attempt = ++loadGeneration
  listReadReady.value = false
  const current = authorization.capture('list')
  if (!canReadMenuManagement.value) {
    tableData.value = []
    loading.value = false
    expandedRowKeys.value = []
    return
  }
  try {
    loading.value = true
    if (!current()) return
    const params: any = {
      name: query.value.name?.trim() || '',
      title: query.value.title?.trim() || '',
      enabled: query.value.enabled === undefined ? undefined : query.value.enabled === 'true'
    }
    if (query.value.parentId !== undefined && query.value.parentId !== null) {
      params.parentId = query.value.parentId
    }
    const res = await menuList(params)
    if (!current() || attempt !== loadGeneration) return
    // 验证响应数据
    if (res && Array.isArray(res)) {
      tableData.value = res.map((item) => normalizeMenuItem(item))
      listReadReady.value = true
    } else {
      tableData.value = []
    }
    // 数据刷新后重置展开状态，避免图标错乱
    expandedRowKeys.value = []
  } catch (error) {
    if (!current() || attempt !== loadGeneration) return
    console.error('加载菜单数据失败:', error)
    tableData.value = []
    message.error('加载菜单数据失败')
  } finally {
    if (attempt === loadGeneration) loading.value = false
  }
}

// 查询
function handleSearch() {
  try {
    if (!canReadMenuManagement.value) return
    void loadData().then(revalidateDraft)
  } catch (error) {
    console.warn('handleSearch error:', error)
  }
}
const throttledSearch = handleSearch

// 重置
function handleReset() {
  try {
    if (!canReadMenuManagement.value) return
    query.value = { name: '', title: '', enabled: undefined, parentId: null }
    loadData()
  } catch (error) {
    console.warn('handleReset error:', error)
  }
}
const throttledReset = handleReset

// 新建
function handleCreate() {
  try {
    if (!canCreateMenuManagement.value || !listReadReady.value) {
      message.warning('缺少菜单创建权限')
      return
    }
    readonlyMode.value=false
    drawerMode.value = 'create'
    currentMenu.value = {
      name: '',
      title: '',
      sort: 0,
      showIcon: true,
      hidden: false,
      keepAlive: false,
      icon: '',
      url: '',
      component: '',
      redirect: '',
      permission: '',
      requiredPermissionId: undefined,
      parentId: null
    }
    parentMenu.value = null
    drawerVisible.value = true
    void revalidateDraft()
  } catch (error) {
    console.warn('handleCreate error:', error)
  }
}
const throttledCreate = handleCreate

// 刷新动画状态
const refreshing = ref(false)
async function handleRefresh() {
  try {
    if (!canReadMenuManagement.value) return
    refreshing.value = true
    loading.value = true
    await loadData().catch((error) => {
      console.error('刷新数据失败:', error)
    }).finally(() => {
      setTimeout(() => {
        refreshing.value = false
      }, 1000)
      loading.value = false
    })
  } catch (error) {
    console.warn('handleRefresh error:', error)
    refreshing.value = false
    loading.value = false
  }
}
const throttledRefresh = handleRefresh

// 清除选择
function clearSelection() {
  try {
    selectedRowKeys.value = []
  } catch (error) {
    console.warn('clearSelection error:', error)
  }
}

// 批量删除
function handleBatchDelete() {
  const current = authorization.capture('delete')
  const ids = [...selectedRowKeys.value]
  try {
    if (!canDeleteMenuManagement.value) {
      message.warning('缺少菜单删除权限')
      return
    }
    if (selectedRowKeys.value.length === 0) {
      message.warning('请先选择要删除的菜单')
      return
    }
    Modal.confirm({
      title: '确认批量删除',
      content: `确定要删除选中的 ${selectedRowKeys.value.length} 个菜单吗？`,
      okText: '确认',
      cancelText: '取消',
      onOk: () => {
        if (!current()) return Promise.resolve()
        return batchDeleteMenus(ids)
          .then(() => {
            if (!current()) return
            message.success('批量删除成功')
            selectedRowKeys.value = []
            loadData()
          })
          .catch((error: any) => {
            // 优先使用 Problem 格式的 detail，否则使用 error.message
            const errorMessage = (error as any)?.errorInfo?.message || error?.message || '未知错误'
            message.error('批量删除失败: ' + errorMessage)
            return Promise.reject(error)
          })
      }
    })
  } catch (error) {
    console.warn('handleBatchDelete error:', error)
  }
}
const throttledBatchDelete = handleBatchDelete

// 单条删除
function handleDelete(record: any) {
  const current = authorization.capture('delete')
  const id = record?.id
  try {
    if (!canDeleteMenuManagement.value) {
      message.warning('缺少菜单删除权限')
      return
    }
    if (!record || !record.title) {
      message.warning('无效的菜单数据')
      return
    }

    Modal.confirm({
      title: '确认删除',
      content: `确定要删除菜单 ${record.title} 吗？`,
      okText: '确认',
      cancelText: '取消',
      onOk: () => {
        if (!current()) return Promise.resolve()
        return deleteMenu(id).then(() => {
          if (!current()) return
          message.success('删除成功')
          loadData()
        }).catch((error: any) => {
          message.error('删除菜单失败: ' + (error.message || '未知错误'))
          return Promise.reject(error)
        })
      }
    })
  } catch (error) {
    console.warn('handleDelete error:', error)
  }
}
const throttledDelete = handleDelete

// 编辑
async function handleEdit(record: any) {
  const attempt=++draftGeneration, valid=authorization.capture('edit')
  try {
    if (!canUpdateMenuManagement.value) {
      message.warning('缺少菜单更新权限')
      return
    }
    if (!record || !record.id) {
      message.warning('无效的菜单数据')
      return
    }

    const latest = await getMenuForEdit(Number(record.id))
    if (attempt !== draftGeneration || !valid() || !canUpdateMenuManagement.value) return
    readonlyMode.value=false
    drawerMode.value = 'edit'
    currentMenu.value = latest
    parentMenu.value = null
    drawerVisible.value = true
    draftReadReady.value = true
  } catch (error) {
    console.error('编辑菜单失败:', error)
    if (attempt === draftGeneration && valid()) message.error('无法读取可编辑资源，请重新核对当前权限')
  }
}
const throttledEdit = handleEdit

// 添加子菜单
function handleAddChild(record: any) {
  try {
    if (!canCreateMenuManagement.value || !listReadReady.value) {
      message.warning('缺少菜单创建权限')
      return
    }
    if (!record || !record.id) {
      message.warning('无效的父级菜单数据')
      return
    }

    readonlyMode.value=false
    drawerMode.value = 'create'
    currentMenu.value = {
      name: '',
      title: '',
      sort: 0,
      showIcon: true,
      hidden: false,
      keepAlive: false,
      icon: '',
      url: '',
      component: '',
      redirect: '',
      permission: '',
      requiredPermissionId: undefined,
      parentId: null
    }
    if (canHostRouteTabs(record)) {
      currentMenu.value.type = 1
      currentMenu.value.presentation = 'TAB'
    }
    parentMenu.value = { ...record, id: Number(record.id) }
    drawerVisible.value = true
    void revalidateDraft()
  } catch (error) {
    console.error('添加子资源失败:', error)
    message.error('添加子资源失败')
  }
}
const throttledAddChild = handleAddChild

// 抽屉关闭
function handleDrawerClose() {
  try {
    drawerVisible.value = false
    readonlyMode.value=false;viewTarget.value=null
    ++draftGeneration
    draftReadReady.value = false
    currentMenu.value = null
    parentMenu.value = null
  } catch (error) {
    console.warn('抽屉关闭错误:', error)
  }
}

// 保存（新建/编辑）
async function handleFormSubmit(formData: any) {
  if(readonlyMode.value)return
  try {
    // 验证表单数据
    if (!formData || typeof formData !== 'object') {
      message.error('无效的表单数据')
      return
    }

    if (!draftReadReady.value || !formData.definition?.name || !formData.definition?.title) return
    const current = authorization.capture(drawerMode.value === 'edit' ? 'edit' : 'create')
    if (!current()) return
    const submitData = { definition: formData.definition }

    if (drawerMode.value === 'edit' && formData.id) {
      if (!canUpdateMenuManagement.value) {
        message.warning('缺少菜单更新权限')
        return
      }
      await updateMenu(formData.id, submitData)
      if (!current()) return
      message.success('更新成功')
    } else {
      if (!canCreateMenuManagement.value || !listReadReady.value) {
        message.warning('缺少菜单创建权限')
        return
      }
      await createMenu(submitData)
      if (!current()) return
      message.success('创建成功')
    }

    handleDrawerClose()
    await loadData() // 等待数据加载完成
    // 通知侧边栏刷新菜单树，实现局部重载
    if (typeof window !== 'undefined') {
      window.dispatchEvent(new CustomEvent('reload-menu-tree'))
    }
  } catch (error: any) {
    console.error('保存菜单失败:', error)
    message.error(resourceWriteError(error, '保存失败: ' + (error.message || '未知错误')))
  }
}

function clearDrafts() {
  ++draftGeneration; draftReadReady.value = false
  viewTarget.value=null; requirementsMenu.value = null; relationsPage.value = null
  drawerVisible.value = false; currentMenu.value = null; parentMenu.value = null
}
async function revalidateDraft() {
  const attempt = ++draftGeneration, current = authorization.capture(readonlyMode.value ? 'view' : drawerMode.value === 'edit' ? 'edit' : 'list')
  const id = drawerMode.value === 'edit' ? currentMenu.value?.id : null
  draftReadReady.value = false
  if (!drawerVisible.value || !current()) return
  try {
    if (id != null) {
      const latest = readonlyMode.value ? await getMenuDetail(id) : await getMenuForEdit(id)
      if (attempt !== draftGeneration || !current() || !currentMenu.value || !drawerVisible.value) return
      if (readonlyMode.value) currentMenu.value = latest
      else {
        const previous = currentMenu.value.contentPage
        if (Boolean(previous) !== Boolean(latest.contentPage) || previous?.id !== latest.contentPage?.id) {
          clearDrafts()
          message.warning('页面引用或其可见范围已变化，请重新打开编辑。')
          return
        }
        Object.assign(currentMenu.value, { contentPage: latest.contentPage, referencedBy: latest.referencedBy, functionModule: latest.functionModule })
      }
    } else if (!listReadReady.value) return
    if (attempt === draftGeneration && current() && drawerVisible.value) draftReadReady.value = true
  } catch (failure) {
    if (attempt !== draftGeneration || !current()) return
    const status = (failure as { response?: { status?: number }; status?: number })?.response?.status ?? (failure as { status?: number })?.status
    if (status === 403 || status === 401 || status === 404) clearDrafts()
    else message.error('无法确认当前菜单读取权限，请重新查询后再保存。')
  }
}
watch(presentation.context, () => { if (drawerVisible.value && !readonlyMode.value && !presentation.visible(drawerMode.value === 'edit' ? 'menu-edit' : 'menu-create')) clearDrafts() }, { flush: 'sync' })
watch(authorization.identityScopeKey, () => {
  clearDrafts(); tableData.value = []; selectedRowKeys.value = []; expandedRowKeys.value = []
}, { flush: 'sync' })
watch(() => authorization.allows('list'), read => { if (!read) { clearDrafts(); tableData.value = []; selectedRowKeys.value = [] } }, { flush: 'sync' })
watch(() => presentation.visible('menu-api-dependencies-read'), visible => { if (!visible) relationsPage.value = null }, { flush: 'sync' })
watch(() => presentation.visible('menu-requirements-read') && authorization.allows('requirements:view'), read => { if (!read) requirementsMenu.value = null }, { flush: 'sync' })
watch(authorization.context, () => {
  viewTarget.value=null
  ++draftGeneration; draftReadReady.value = false
  tableData.value = []; selectedRowKeys.value = []
  void loadData().then(revalidateDraft)
}, { flush: 'sync' })

// 生命周期钩子
function handleActiveScopeChanged() {
  if (canReadMenuManagement.value) {
    loadData()
  }
}

onMounted(() => {
  try {
    loadData()
    window.addEventListener(ACTIVE_SCOPE_CHANGED_EVENT, handleActiveScopeChanged)
  } catch (error) {
    console.warn('Menu onMounted error:', error)
  }
})

onBeforeUnmount(() => {
  try {
    // 清理事件监听器
    window.removeEventListener(ACTIVE_SCOPE_CHANGED_EVENT, handleActiveScopeChanged)

    // 清理响应式数据，避免卸载时访问已销毁的数据
    selectedRowKeys.value = []
    expandedRowKeys.value = []
    tableData.value = []

    // 清理抽屉相关数据
    drawerVisible.value = false
    currentMenu.value = null
    parentMenu.value = null

    // 清理加载状态
    loading.value = false
    refreshing.value = false
  } catch (error) {
    console.warn('Menu onBeforeUnmount error:', error)
  }
})

// 抽屉相关
const listReadReady = ref(false), draftReadReady = ref(false)
let draftGeneration = 0
const drawerVisible = ref(false)
const drawerMode = ref<'create' | 'edit'>('edit')
const currentMenu = ref<MenuItemEx | null>(null)
const parentMenu = ref<MenuItemEx | null>(null)

// 行点击事件
function onCustomRow(record: any) {
  return {
    onClick: (event: MouseEvent) => {
      try {
        if ((event.target as HTMLElement).closest('.ant-checkbox-wrapper')) return
        const recordId = String(record.id)
        const isSelected = selectedRowKeys.value.includes(recordId)
        if (isSelected && selectedRowKeys.value.length === 1) {
          selectedRowKeys.value = []
        } else {
          selectedRowKeys.value = [recordId]
        }
      } catch (error) {
        console.warn('onCustomRow onClick error:', error)
      }
    }
  }
}

function getRowClassName(record: any) {
  try {
    if (selectedRowKeys.value.includes(String(record.id))) {
      return 'checkbox-selected-row'
    }
    return ''
  } catch (error) {
    console.warn('getRowClassName error:', error)
    return ''
  }
}

// 获取类型颜色
function getTypeColor(type: number) {
  try {
    const colorMap: Record<number, string> = {
      0: 'blue',    // 目录
      1: 'green',   // 菜单
      2: 'orange'   // 按钮
    }
    return colorMap[type] || 'default'
  } catch (error) {
    console.warn('getTypeColor error:', error)
    return 'default'
  }
}

// 获取类型文本
function getTypeText(type: number) {
  try {
    const textMap: Record<number, string> = {
      0: '目录',
      1: '页面',
      2: '按钮'
    }
    return textMap[type] || '未知'
  } catch (error) {
    console.warn('getTypeText error:', error)
    return '未知'
  }
}

</script>

<style scoped>
.menu-content-page { font-size: 0.9em; color: var(--ant-color-text-secondary, #595959); overflow-wrap: anywhere; }
.function-module-name { display: block; max-width: 168px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

/* 复用用户管理页面样式，保证风格一致 */
.content-container {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: #fff;
}

.content-card {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.form-container {
  padding: 24px;
  border-bottom: 1px solid #f0f0f0;
  background: transparent;
  border-radius: 0;
  box-shadow: none;
}

.toolbar-container {
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 1px solid #f0f0f0;
  background: transparent;
  border-radius: 0;
  box-shadow: none;
  padding: 8px 24px 8px 24px;
}

.table-container {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
}

.table-scroll-container {
  flex: 1;
  min-height: 0;
  box-sizing: border-box;
  overflow: auto;
  padding: 12px 0;
}

.embedded-menu-content { display: flex; flex-direction: column; flex: 1; min-height: 0; overflow: hidden; }
.embedded-menu-content > .form-container,
.embedded-menu-content > .toolbar-container { flex: none; }
.embedded-data-scroll { overflow: hidden; padding: 0; }
.embedded-data-scroll :deep(.ant-table-wrapper),
.embedded-data-scroll :deep(.ant-spin-nested-loading),
.embedded-data-scroll :deep(.ant-spin-container),
.embedded-data-scroll :deep(.ant-table),
.embedded-data-scroll :deep(.ant-table-container) { height: 100%; min-height: 0; display: flex; flex-direction: column; }
.embedded-data-scroll :deep(.ant-table-header) { flex: none; }
.embedded-data-scroll :deep(.ant-table-body) { flex: 1; min-height: 0; overflow: auto !important; }

.ml-2 {
  margin-left: 8px;
}

.table-title {
  font-size: 16px;
  font-weight: bold;
  color: #222;
}

.table-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.batch-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  background: none;
  border: none;
  border-radius: 0;
  padding: 0;
  margin-right: 0;
}

.toolbar-btn {
  border-radius: 4px;
  height: 32px;
  padding: 0 16px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
}

.action-icon {
  font-size: 18px;
  cursor: pointer;
  color: #595959;
  border-radius: 4px;
  padding: 8px;
  transition: color 0.2s, background 0.2s;
  display: flex;
  align-items: center;
  justify-content: center;
  min-width: 32px;
  min-height: 32px;
}

.action-icon:hover {
  color: #1890ff;
  background: #f5f5f5;
}

.action-icon.active {
  color: #1890ff;
  background: #e6f7ff;
}

.draggable-columns {
  max-height: 300px;
  overflow-y: auto;
  scrollbar-width: none;
  -ms-overflow-style: none;
}

.draggable-columns::-webkit-scrollbar {
  display: none;
}

.draggable-column-item {
  display: flex;
  align-items: center;
  padding: 4px 2px;
  margin-bottom: 4px;
  background: transparent;
  border-radius: 4px;
  transition: background-color 0.2s ease;
  cursor: default;
}

.draggable-column-item:hover {
  background-color: #f5f5f5;
}

.draggable-column-item.sortable-ghost {
  opacity: 0.5;
  background: #e6f7ff;
}

.draggable-column-item.sortable-chosen {
  background: #e6f7ff;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
}

.drag-handle {
  margin-right: 8px;
  color: var(--color-text-secondary, #595959);
  font-size: 16px;
  cursor: move;
  transition: color 0.2s;
}

.drag-handle:hover {
  color: #1890ff;
}

.sortable-ghost .drag-handle {
  color: #1890ff;
}

.action-buttons {
  display: flex;
  align-items: center;
  gap: 4px;
  justify-content: flex-end;
}

.more-action, .more-action-placeholder { width:48px; min-width:48px; flex-shrink:0; }
.more-action-placeholder { display:inline-block; }

.action-btn {
  padding: 2px 4px;
  height: auto;
  line-height: 1.2;
  font-size: 12px;
}

.action-btn:hover {
  background-color: #f5f5f5;
  border-radius: 4px;
}

:deep(.menu-tree-expand-icon) {
  color: #1677ff;
}

.icon-cell {
  display: flex;
  align-items: center;
  justify-content: center;
}

.menu-icon {
  font-size: 16px;
  color: #1890ff;
}

.no-icon {
  color: #bfbfbf;
}

/* 复用user/index.vue的隔行换色和高亮样式 */
:deep(.ant-table-tbody > tr:nth-child(odd)) {
  background-color: #fafbfc;
}

:deep(.ant-table-tbody > tr:nth-child(even)) {
  background-color: #fff;
}

:deep(.ant-table-tbody > tr.checkbox-selected-row) {
  background-color: #e6f7ff !important;
}

:deep(.ant-table-tbody > tr.checkbox-selected-row:hover) {
  background-color: #bae7ff !important;
}

:deep(.ant-table-thead th) {
  white-space: nowrap;
}

:deep(.ant-table-cell) {
  white-space: nowrap;
  /* overflow: hidden; */
  /* text-overflow: ellipsis; */
}
</style>
