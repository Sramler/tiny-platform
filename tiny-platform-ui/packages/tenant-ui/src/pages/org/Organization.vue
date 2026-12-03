<template>
  <div class="content-container" style="position: relative;">
    <div v-if="!canRead" class="content-card">
      <div class="platform-guard-card">
        <div class="platform-guard-kicker">Permission Required</div>
        <h3>组织管理需要额外授权</h3>
        <p>
          需要 <code>workforce:organization:list</code> 权限才能读取当前租户的组织。
        </p>
      </div>
    </div>
    <div v-else class="content-card org-layout">
      <div class="org-tree-panel">
        <div class="panel-header">
          <span class="panel-title">组织架构</span>
          <div class="panel-actions">
            <a-tooltip title="刷新">
              <span class="action-icon" @click="handleRefresh">
                <ReloadOutlined :spin="refreshing" />
              </span>
            </a-tooltip>
            <a-button v-if="canCreate" type="link" size="small" @click="handleCreate(null)">
              <template #icon><PlusOutlined /></template>
              新建
            </a-button>
          </div>
        </div>
        <div class="tree-container">
          <a-spin :spinning="treeLoading">
            <a-tree
              v-if="treeData.length > 0"
              :tree-data="treeData as any"
              :field-names="{ title: 'name', key: 'id', children: 'children' }"
              :selected-keys="selectedKeys"
              default-expand-all
              block-node
              @select="onTreeSelect"
            >
              <template #title="{ name, status }">
                <span>{{ name }}</span>
                <a-tag v-if="status === 'INACTIVE'" color="red" style="margin-left: 6px; font-size: 11px;">禁用</a-tag>
              </template>
            </a-tree>
            <a-empty v-else description="暂无组织数据" />
          </a-spin>
        </div>
      </div>

      <div class="org-detail-panel">
        <template v-if="selectedOrg">
          <div class="detail-header">
            <div class="detail-title">
              <span>{{ selectedOrg.name }}</span>
              <a-tag :color="selectedOrg.status === 'ACTIVE' ? 'green' : 'red'" style="margin-left: 8px;">
                {{ selectedOrg.status === 'ACTIVE' ? '启用' : '禁用' }}
              </a-tag>
            </div>
            <div class="detail-actions">
              <a-button v-if="canCreate" type="link" size="small" @click="handleCreate(selectedOrg)">
                <template #icon><PlusOutlined /></template>
                新建子组织
              </a-button>
              <a-button v-if="canUpdate" type="link" size="small" @click="handleEdit">
                <template #icon><EditOutlined /></template>
                编辑
              </a-button>
              <a-button v-if="canDelete" type="link" size="small" danger @click="handleDelete">
                <template #icon><DeleteOutlined /></template>
                删除
              </a-button>
            </div>
          </div>

          <a-descriptions bordered :column="2" size="small" style="margin-bottom: 16px;">
            <a-descriptions-item label="组织编码">{{ selectedOrg.code }}</a-descriptions-item>
            <a-descriptions-item label="组织类型">{{ formatUnitType(selectedOrg.unitType) }}</a-descriptions-item>
            <a-descriptions-item label="排序">{{ selectedOrg.sortOrder ?? '-' }}</a-descriptions-item>
            <a-descriptions-item label="创建时间">{{ formatDateTime(selectedOrg.createdAt) }}</a-descriptions-item>
          </a-descriptions>

          <div v-if="canReadMembers" class="member-section">
            <div class="member-header">
              <span class="member-title">成员列表</span>
              <a-button v-if="canAssignUser" type="link" size="small" @click="showAddMember = true">
                <template #icon><UserAddOutlined /></template>
                添加成员
              </a-button>
            </div>
            <a-table
              :columns="memberColumns"
              :data-source="members"
              :pagination="false"
              :loading="membersLoading"
              :row-key="(record: any) => String(record.userId + ':' + record.unitId)"
              bordered
              size="small"
            >
              <template #bodyCell="{ column, record }">
                <template v-if="column.dataIndex === 'administrativePrimary'">
                  <a-tag :color="record.administrativePrimary ? 'blue' : 'default'">
                    {{ record.administrativePrimary ? '是' : '否' }}
                  </a-tag>
                </template>
                <template v-else-if="column.dataIndex === 'createdAt'">
                  {{ formatDateTime(record.createdAt) }}
                </template>
                <template v-else-if="column.dataIndex === 'action'">
                  <a-button
                    v-if="canRemoveUser"
                    type="link"
                    size="small"
                    danger
                    @click="handleRemoveMember(record)"
                  >
                    <template #icon><DeleteOutlined /></template>
                    移除
                  </a-button>
                </template>
              </template>
            </a-table>
          </div>
        </template>
        <template v-else>
          <div class="empty-detail">
            <a-empty description="请在左侧选择一个组织节点" />
          </div>
        </template>
      </div>
    </div>

    <OrgForm
      v-if="formVisible"
      :open="formVisible"
      :mode="formMode"
      :org-data="formOrgData"
      :tree-data="treeData"
      @update:open="formVisible = $event"
      @success="onFormSuccess"
    />

    <a-modal
      v-model:open="showAddMember"
      title="添加成员"
      @ok="handleAddMemberSubmit"
      :confirm-loading="addMemberLoading"
      :destroy-on-close="true"
    >
      <a-form layout="vertical" style="margin-top: 16px;">
        <a-form-item label="用户 ID">
          <a-input v-model:value="addMemberUserId" placeholder="请输入账号 ID" style="width: 100%;" />
        </a-form-item>
        <a-form-item label="设为主组织">
          <a-switch v-model:checked="addMemberPrimary" />
        </a-form-item>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onBeforeUnmount, watch } from 'vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { getOrgTree, listUnitAffiliations, deleteOrg, getOrganizationDefinition, writeOrganizationAffiliation } from '@tiny-platform/tenant-ui/api/org'
import type { OrgUnit, OrganizationAffiliation } from '@tiny-platform/tenant-ui/api/org'
import { message, Modal } from 'ant-design-vue'
import { ReloadOutlined, PlusOutlined, EditOutlined, DeleteOutlined, UserAddOutlined } from '@ant-design/icons-vue'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import OrgForm from './OrgForm.vue'

const { user } = useAuth()
const authorities = computed(() => new Set(runtimeAuthorities(user.value)))



function hasAnyAuthority(requiredAuthorities: string[]) {
  return requiredAuthorities.some((a) => authorities.value.has(a))
}

const exactTenant = computed(() => user.value?.activeScopeType === 'TENANT' && Number(user.value?.activeTenantId) > 0 && String(user.value?.activeScopeId) === String(user.value?.activeTenantId))
const canRead = computed(() => exactTenant.value && authorities.value.has('workforce:organization:list'))
const canReadMembers = computed(() => canRead.value && hasAnyAuthority(['workforce:affiliation:read']))
const context = computed(() => JSON.stringify([user.value?.userId ?? user.value?.id, user.value?.activeTenantId, user.value?.activeScopeType, user.value?.activeScopeId, user.value?.permissionsVersion, [...authorities.value].sort()]))
let contextGeneration = 0, treeRequest = 0, memberRequest = 0, disposed = false
const confirmations = new Set<ReturnType<typeof Modal.confirm>>()
const contextStamp = () => JSON.stringify([context.value, contextGeneration])
const isCurrent = (captured: string) => !disposed && captured === contextStamp()
const canCreate = computed(() => exactTenant.value && hasAnyAuthority(['workforce:organization:create']))
const canUpdate = computed(() => exactTenant.value && hasAnyAuthority(['workforce:organization:edit']) && hasAnyAuthority(['workforce:organization-definition:read']))
const canDelete = computed(() => exactTenant.value && hasAnyAuthority(['workforce:organization:delete']) && hasAnyAuthority(['workforce:organization-definition:read']))
const canAssignUser = computed(() => hasAnyAuthority(['workforce:affiliation:write']))
const canRemoveUser = computed(() => hasAnyAuthority(['workforce:affiliation:write']))

const treeData = ref<OrgUnit[]>([])
const treeLoading = ref(false)
const refreshing = ref(false)
const selectedKeys = ref<(string | number)[]>([])
const selectedOrg = ref<OrgUnit | null>(null)

const members = ref<OrganizationAffiliation[]>([])
const membersLoading = ref(false)

const memberColumns = [
  { title: '用户 ID', dataIndex: 'userId', width: 100 },
  { title: '组织编码', dataIndex: 'unitCode', width: 120 },
  { title: '组织名称', dataIndex: 'unitName', width: 150 },
  { title: '主组织', dataIndex: 'administrativePrimary', width: 80, align: 'center' as const },
  { title: '加入时间', dataIndex: 'createdAt', width: 160 },
  { title: '操作', dataIndex: 'action', width: 80, align: 'center' as const },
]

const formVisible = ref(false)
const formMode = ref<'create' | 'edit'>('create')
const formOrgData = ref<Partial<OrgUnit> | null>(null)

const showAddMember = ref(false)
const addMemberUserId = ref<string | undefined>(undefined)
let affiliationIntent: {payload: string; commandId: string} | null = null
const addMemberPrimary = ref(false)
const addMemberLoading = ref(false)

async function loadTree() {
  if (!canRead.value) {
    treeData.value = []
    return
  }
  const captured = contextStamp(), request = ++treeRequest
  treeLoading.value = true
  try {
    const data = await getOrgTree()
    if (isCurrent(captured) && request === treeRequest) treeData.value = Array.isArray(data) ? data : []
  } catch {
    if (isCurrent(captured) && request === treeRequest) treeData.value = []
  } finally {
    if (isCurrent(captured) && request === treeRequest) treeLoading.value = false
  }
}

async function loadMembers(unitId: string) {
  if (!canReadMembers.value) return
  const captured = contextStamp(), request = ++memberRequest
  members.value = []
  membersLoading.value = true
  try {
    const data = await listUnitAffiliations(unitId)
    if (isCurrent(captured) && request === memberRequest && selectedOrg.value?.id === unitId) members.value = Array.isArray(data) ? data : []
  } catch {
    if (isCurrent(captured) && request === memberRequest) members.value = []
  } finally {
    if (isCurrent(captured) && request === memberRequest) membersLoading.value = false
  }
}

function findOrgById(nodes: OrgUnit[], id: string): OrgUnit | null {
  for (const node of nodes) {
    if (node.id === id) {
      return node
    }
    if (node.children) {
      const found = findOrgById(node.children, id)
      if (found) {
        return found
      }
    }
  }
  return null
}

function onTreeSelect(keys: Array<string | number>) {
  if (keys.length === 0) {
    selectedKeys.value = []
    selectedOrg.value = null
    members.value = []
    return
  }
  const rawId = keys[0]
  const id = String(rawId)
  if (typeof rawId !== 'string' || !/^[1-9][0-9]*$/.test(id)) {
    return
  }
  selectedKeys.value = [id]
  selectedOrg.value = findOrgById(treeData.value, id)
  loadMembers(id)
}

async function handleRefresh() {
  const captured = contextStamp()
  refreshing.value = true
  await loadTree().finally(() => {
    if (isCurrent(captured)) refreshing.value = false
  })
  if (!isCurrent(captured)) return
  if (selectedOrg.value) {
    const stillExists = findOrgById(treeData.value, selectedOrg.value.id)
    if (stillExists) {
      selectedOrg.value = stillExists
      loadMembers(stillExists.id)
    } else {
      selectedKeys.value = []
      selectedOrg.value = null
      members.value = []
    }
  }
}

function handleCreate(parentOrg: OrgUnit | null) {
  if (!canCreate.value) {
    message.warning('缺少组织创建权限')
    return
  }
  formMode.value = 'create'
  formOrgData.value = parentOrg ? { parentId: parentOrg.id } : null
  formVisible.value = true
}

function handleEdit() {
  if (!canUpdate.value) {
    message.warning('缺少组织编辑权限')
    return
  }
  if (!selectedOrg.value) {
    return
  }
  formMode.value = 'edit'
  formOrgData.value = { ...selectedOrg.value }
  formVisible.value = true
}

async function handleDelete() {
  if (!canDelete.value) {
    message.warning('缺少组织删除权限')
    return
  }
  if (!selectedOrg.value) {
    return
  }
  const org = selectedOrg.value
  const captured = contextStamp()
  let definition
  try { definition = await getOrganizationDefinition(org.id) } catch (error: any) { if (isCurrent(captured)) message.error(error?.message ?? '读取失败'); return }
  if (!isCurrent(captured) || !canDelete.value) return
  const command = { commandId: crypto.randomUUID(), expectedRevision: definition.revision }
  const confirmation = Modal.confirm({
    title: '确认删除',
    content: `确定要删除组织 "${org.name}" 吗？`,
    okText: '确认',
    cancelText: '取消',
    onOk: () => {
      if (!isCurrent(captured) || !canDelete.value) return
      return deleteOrg(org.id, command).then(() => {
        if (!isCurrent(captured)) return
        message.success('删除成功')
        selectedKeys.value = []
        selectedOrg.value = null
        members.value = []
        loadTree()
      }).catch((error: any) => {
        const errorMessage = error?.errorInfo?.message || error?.message || '未知错误'
        message.error('删除失败: ' + errorMessage)
        return Promise.reject(error)
      })
    },
  })
  confirmations.add(confirmation)
}

function onFormSuccess() {
  loadTree().then(() => {
    if (selectedOrg.value) {
      const updated = findOrgById(treeData.value, selectedOrg.value.id)
      if (updated) {
        selectedOrg.value = updated
      }
    }
  })
}

function handleRemoveMember(record: OrganizationAffiliation | Record<string, any>) {
  if (!canRemoveUser.value) {
    message.warning('缺少成员移除权限')
    return
  }
  if (!selectedOrg.value) {
    return
  }
  const unitId = selectedOrg.value.id
  const captured = contextStamp(), removalCommandId = crypto.randomUUID()
  const confirmation = Modal.confirm({
    title: '确认移除',
    content: `确定要将用户 ${record.userId} 从组织中移除吗？`,
    okText: '确认',
    cancelText: '取消',
    onOk: () => {
      if (!isCurrent(captured) || !canRemoveUser.value) return
      return writeOrganizationAffiliation(unitId, String(record.userId), { commandId: removalCommandId, expectedRevision: String(record.revision), administrativePrimary: false, status: 'INACTIVE' }).then(() => {
        if (!isCurrent(captured)) return
        message.success('移除成功')
        loadMembers(unitId)
      }).catch((error: any) => {
        const errorMessage = error?.errorInfo?.message || error?.message || '未知错误'
        message.error('移除失败: ' + errorMessage)
        return Promise.reject(error)
      })
    },
  })
  confirmations.add(confirmation)
}

async function handleAddMemberSubmit() {
  if (!canAssignUser.value || !selectedOrg.value || !addMemberUserId.value) {
    message.warning('请输入用户 ID')
    return
  }
  const captured = contextStamp(), unitId = selectedOrg.value.id
  addMemberLoading.value = true
  try {
    const existing = members.value.find(row => row.userId === addMemberUserId.value)
    const expectedRevision = existing?.revision ?? 'ABSENT'
    const payload = JSON.stringify([captured,unitId,addMemberUserId.value,expectedRevision,addMemberPrimary.value])
    if (affiliationIntent?.payload !== payload) affiliationIntent = {payload, commandId: crypto.randomUUID()}
    await writeOrganizationAffiliation(unitId, addMemberUserId.value, { commandId: affiliationIntent.commandId, expectedRevision, administrativePrimary: addMemberPrimary.value, status: 'ACTIVE' })
    if (!isCurrent(captured) || selectedOrg.value?.id !== unitId) return
    affiliationIntent=null
    message.success('添加成功')
    showAddMember.value = false
    addMemberUserId.value = undefined
    addMemberPrimary.value = false
    loadMembers(unitId)
  } catch (error: any) {
    const errorMessage = error?.errorInfo?.message || error?.message || '未知错误'
    message.error('添加失败: ' + errorMessage)
  } finally {
    if (isCurrent(captured)) addMemberLoading.value = false
  }
}

function formatDateTime(dateTime: string | null | undefined): string {
  if (!dateTime) {
    return '-'
  }
  try {
    const date = new Date(dateTime)
    return date.toLocaleString('zh-CN', {
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
    })
  } catch {
    return '-'
  }
}

function formatUnitType(unitType: string | undefined): string {
  const map: Record<string, string> = {
    ORG: '组织',
    DEPT: '部门',
  }
  return map[unitType ?? ''] ?? unitType ?? '-'
}

watch(context, () => {
  contextGeneration++; treeRequest++; memberRequest++
  treeData.value = []; selectedKeys.value = []; selectedOrg.value = null; members.value = []
  treeLoading.value = false; membersLoading.value = false; refreshing.value = false
  formVisible.value = false; formOrgData.value = null; showAddMember.value = false
  affiliationIntent=null
  addMemberUserId.value = undefined; addMemberPrimary.value = false; addMemberLoading.value = false
  confirmations.forEach(confirmation => confirmation.destroy()); confirmations.clear()
  if (canRead.value) void loadTree()
}, { immediate: true, flush: 'sync' })
onBeforeUnmount(() => { disposed = true; confirmations.forEach(confirmation => confirmation.destroy()); confirmations.clear() })
</script>

<style scoped>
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

.org-layout {
  flex-direction: row;
}

.org-tree-panel {
  width: 320px;
  min-width: 260px;
  border-right: 1px solid #f0f0f0;
  display: flex;
  flex-direction: column;
}

.panel-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 16px;
  border-bottom: 1px solid #f0f0f0;
}

.panel-title {
  font-size: 15px;
  font-weight: 600;
  color: #222;
}

.panel-actions {
  display: flex;
  align-items: center;
  gap: 4px;
}

.tree-container {
  flex: 1;
  overflow: auto;
  padding: 12px 8px;
  scrollbar-width: none;
  -ms-overflow-style: none;
}

.tree-container::-webkit-scrollbar {
  display: none;
}

.org-detail-panel {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
  overflow: auto;
  padding: 16px 24px;
}

.detail-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
}

.detail-title {
  font-size: 16px;
  font-weight: 600;
  color: #222;
  display: flex;
  align-items: center;
}

.detail-actions {
  display: flex;
  align-items: center;
  gap: 4px;
}

.member-section {
  margin-top: 8px;
}

.member-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.member-title {
  font-size: 15px;
  font-weight: 600;
  color: #222;
}

.empty-detail {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
}

.action-icon {
  font-size: 16px;
  cursor: pointer;
  color: #595959;
  border-radius: 4px;
  padding: 6px;
  transition: color 0.2s, background 0.2s;
  display: flex;
  align-items: center;
  justify-content: center;
}

.action-icon:hover {
  color: #1890ff;
  background: #f5f5f5;
}

:deep(.ant-tree .ant-tree-node-content-wrapper) {
  display: flex;
  align-items: center;
}

:deep(.ant-descriptions-item-label) {
  white-space: nowrap;
}
</style>
