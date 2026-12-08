<template>
  <div class="navigation-editor">
    <Teleport :to="toolbarTarget || 'body'" :disabled="!toolbarTarget">
        <a-tooltip v-if="expandableKeys.length" :title="expansionLabel" :open="expansionTooltipSide === 'all'"
          @open-change="open => expansionTooltipSide = open ? 'all' : undefined">
          <a-button size="small" type="text" :aria-label="expansionLabel" @click="toggleAllExpansion">
            <template #icon><MinusSquareOutlined v-if="displayExpanded" /><PlusSquareOutlined v-else /></template>
          </a-button>
        </a-tooltip>
    </Teleport>
  <a-space v-show="section === 'navigation'" wrap style="margin: 12px 0">
    <a-input-search v-model:value="search" placeholder="查询目录、页面、页签或按钮" />
  </a-space>
  <a-space v-if="businessConditions.length" wrap style="margin-bottom: 8px">
    <span>待保存业务条件：</span><a-tag v-for="item in businessConditions" :key="item.permissionId"  :closable="!isFixedPrerequisite(String(item.permissionId))" @close.prevent="businessConditions = businessConditions.filter(value => value.permissionId !== item.permissionId)">{{ isFixedPrerequisite(String(item.permissionId)) ? '固定前置授权' : permissionTitle(String(item.permissionId)) }}</a-tag>
  </a-space>
  <a-space v-if="businessRemovals.length" wrap style="margin-bottom: 8px">
    <span>待撤销业务权限：</span><a-tag v-for="id in businessRemovals" :key="id" color="red" closable @close.prevent="businessRemovals = businessRemovals.filter(value => value !== id)">{{ permissionTitle(id) }}</a-tag>
  </a-space>
  <a-modal :open="!!revokeNode" title="撤销业务功能" ok-text="加入撤销草稿" cancel-text="保留授权" :confirm-loading="revokeLoading" @ok="stageRevoke" @cancel="revokeNode = undefined">
    <p>明确选择要从本角色撤销的业务权限。保存时同时取消此功能入口；共享这些权限的其他入口也会受到影响。</p>
    <a-checkbox-group v-model:value="revokeIds" :options="revokeOptions" />
    <a-alert v-if="revokeError" type="error" :message="revokeError" />
  </a-modal>
  <div v-show="section === 'navigation'" ref="transfer" class="navigation-transfer" @scroll.capture="syncScroll">
    <section v-for="side in ['current', 'draft']" :key="side">
      <header class="panel-header">
        <h4>{{ side === 'current' ? '当前授权' : '本次配置' }}</h4>

      </header>
      <a-table size="small" table-layout="fixed" row-key="key" :aria-busy="pendingExpansion !== undefined" :indent-size="12" :columns="columns" :data-source="resourceTree"
        :expanded-row-keys="expandedKeys"
        @expand="onExpand"
        :scroll="tableScroll" :pagination="false" :row-selection="selectionFor(side)">
        <template #headerCell="{ column }">
          <a-tooltip :title="column.title">
            <span style="display: block; white-space: nowrap; line-height: 20px">{{ column.title }}</span>
          </a-tooltip>
        </template>
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'title'">
            <span class="navigation-name" :title="record.title">{{ record.title }}</span>
            <a-tag v-if="side === 'draft' && dependencies.has(record.key)" color="blue">依赖选中</a-tag>
            <div v-if="record.workloadDependencies?.length && !refreshing && !recheckFailed && !versionConflict">
              <a-popover trigger="click" :title="`${record.title}的后台服务`">
                <template #content><WorkloadDependencies :dependencies="record.workloadDependencies" /></template>
                <a-button type="link" size="small" :aria-label="`查看${record.title}的后台服务依赖`">后台服务依赖</a-button>
              </a-popover>
            </div>
          </template>
          <template v-else-if="column.key === 'change'">
            <a-tooltip v-if="side === 'draft' && delta.addKeys.includes(record.key)" title="新增授权">
              <PlusCircleOutlined aria-label="新增授权" role="img" class="authorization-change-icon authorization-change-add" />
            </a-tooltip>
            <a-tooltip v-else-if="side === 'draft' && delta.removeKeys.includes(record.key)" title="仅取消展示入口">
              <MinusCircleOutlined aria-label="仅取消展示入口" role="img" class="authorization-change-icon authorization-change-remove" />
            </a-tooltip>
            <span v-else>—</span>
          </template>
          <template v-else-if="column.key === 'path'">
            <span :title="record.path">{{ record.path || '—' }}</span>
          </template>
          <template v-else-if="column.key === 'actionKey'">
            <span :title="record.actionKey">{{ record.actionKey || '—' }}</span>
          </template>
          <template v-else-if="column.key === 'enabled'">
            {{ record.enabled === undefined ? '未知' : record.enabled ? '启用' : '停用' }}
          </template>
          <template v-else-if="column.key === 'reason'">
            <span :title="reasonText(record, side) + '；最终由 PBAC 校验来源、条件和数据范围。'" :class="{ 'requirement-warning': reasonFor(record, side) && !record.accountBaseline }">{{ reasonText(record, side) }}</span>
            <a-button v-if="side === 'draft' && !record.accountBaseline && record.kindLabel !== '目录'" type="link" size="small" @click="configureFunction(record.key)">配置数据权限</a-button>
            <a-button v-if="side === 'draft' && !record.accountBaseline && selected.includes(record.key) && record.kindLabel !== '目录'" type="link" danger size="small" @click="openRevoke(record.key)">撤销业务功能</a-button>
          </template>
        </template>
      </a-table>
    </section>
  </div>
  <section v-show="section === 'data'" class="authorization-detail-section">
    <a-empty v-if="!scopePermissionIds.length" description="请先选择需要授权的功能" />
    <a-select v-else :value="scopeSelection || undefined" show-search option-filter-prop="label" placeholder="选择需要配置数据权限的功能" style="width:100%;margin-bottom:16px" :options="dataScopeOptions" @change="value => selectScope(String(value))" />
    <a-button v-if="scopeReadRetry" :disabled="saving" :loading="scopeLoading" @click="scopeReadRetry">重试读取数据权限</a-button>
    <a-spin :spinning="scopeLoading">
      <template v-if="activeSharedScope">
        <h3>{{ activeSharedScope.title }}</h3>
        <a-alert v-if="sharedIssue" type="error" :message="sharedIssue" />
        <template v-else-if="separateFunctionScopes">
          <p>此功能涉及不同业务对象，请分别配置范围。各对象的范围不会相互复制，保存时一起提交。</p>
          <section v-for="id in activeSharedScope.permissionIds" :key="id" class="function-object-scope" :data-scope-permission="id">
            <h4>{{ permissionTitle(id) }}</h4>
            <PolicyConditionEditor data-scope :model-value="scopeDrafts[id] || ''" :draft-value="scopeRawDrafts[id]" @draft-change="value => scopeRawDrafts[id] = value" :attributes="grantViews[id]?.attributes || []"
              :disabled="saving || !writable" @update:model-value="value => updateScope(id, value)" />
            <FunctionFieldPermissions :permission-ids="[id]" :views="grantViews" :drafts="fieldDrafts" :disabled="saving || !writable"
              @change="value => updateObjectFields(id, value)" />
            <a-alert v-if="scopeErrors[id]" type="error" :message="scopeErrors[id]" />
          </section>
        </template>
        <template v-else>
          <PolicyConditionEditor data-scope :key="activeSharedScopeKey" :model-value="sharedDocument" :draft-value="sharedDrafts[activeSharedScopeKey]?.raw" @draft-change="rememberSharedRaw" :attributes="grantViews[activeSharedScope.permissionIds[0]!]?.attributes || []" :disabled="saving || !writable" @update:model-value="updateSharedScope" />
          <section v-if="sharedExistingDifferent" class="shared-range-preview">
            <h4>现有范围不同，请核对统一修改的影响</h4>
            <div v-for="id in activeSharedScope.permissionIds" :key="id"><strong>{{ permissionTitle(id) }}</strong><PolicyConditionEditor data-scope v-if="grantViews[id]?.conditionDocument" :model-value="grantViews[id].conditionDocument!" :attributes="grantViews[id].attributes" disabled /><span v-else>尚未授权</span></div>
            <a-checkbox :checked="sharedMergeConfirmed" :disabled="saving || !writable" @change="event => confirmSharedMerge(event.target.checked)">确认将以上现有范围统一为本次配置</a-checkbox>
          </section>
          <FunctionFieldPermissions :permission-ids="activeSharedScope.permissionIds" :views="grantViews" :drafts="fieldDrafts" :disabled="saving || !writable" @change="updateFunctionFields" />
          <a-alert v-if="scopeErrors[activeSharedScopeKey]" type="error" :message="scopeErrors[activeSharedScopeKey]" />
        </template>
      </template>
      <template v-else-if="scopePermissionId && grantViews[scopePermissionId]">
        <h3>{{ permissionTitle(scopePermissionId) }}</h3>
        <p v-if="scopeEntries(scopePermissionId).length">关联功能：{{ scopeEntries(scopePermissionId).join('、') }}</p>
        <a-alert v-if="isFixedPrerequisite(scopePermissionId)" type="info" message="此项为功能定义中的固定前置范围，已有授权条件保持不变。" />
        <PolicyConditionEditor data-scope :key="scopePermissionId" :model-value="scopeDrafts[scopePermissionId] ?? ''" :draft-value="scopeRawDrafts[scopePermissionId]" @draft-change="value => scopeRawDrafts[scopePermissionId] = value" :attributes="grantViews[scopePermissionId].attributes" :disabled="saving || !writable || isFixedPrerequisite(scopePermissionId)" @update:model-value="value => updateScope(scopePermissionId, value)" />
        <section v-if="(grantViews[scopePermissionId].readableFields?.length || 0) + (grantViews[scopePermissionId].writableFields?.length || 0)" class="field-capabilities">
          <h4>字段权限</h4>
          <template v-if="grantViews[scopePermissionId].readableFields?.length"><p>可读取字段</p><a-checkbox-group :value="fieldDrafts[scopePermissionId]?.readable || []" :options="fieldOptions(grantViews[scopePermissionId], 'readableFields')" :disabled="saving || !writable" @change="value => updateFields(scopePermissionId, 'readable', value)" /></template>
          <template v-if="grantViews[scopePermissionId].writableFields?.length"><p>可修改字段</p><a-checkbox-group :value="fieldDrafts[scopePermissionId]?.writable || []" :options="fieldOptions(grantViews[scopePermissionId], 'writableFields')" :disabled="saving || !writable" @change="value => updateFields(scopePermissionId, 'writable', value)" /></template>
          <a-button v-if="!fieldDrafts[scopePermissionId]" :disabled="saving || !writable" @click="updateFields(scopePermissionId, 'readable', [])">明确不允许任何字段</a-button>
        </section>
        <a-alert v-if="scopeErrors[scopePermissionId]" type="error" :message="scopeErrors[scopePermissionId]" />
      </template>
      <KeepAlive :key="context + editorEpoch">
        <GrantAuthorityLimitsEditor v-if="!activeSharedScope && scopePermissionId && grantViews[scopePermissionId] && isGrantAuthority(scopePermissionId)" :key="scopePermissionId" :value="limitDrafts[scopePermissionId]" :role-id="roleId" :permissions="permissionCatalog" :disabled="saving || !writable" v-on="limitHandlers(scopePermissionId)" />
      </KeepAlive>
    </a-spin>
  </section>
  <a-alert v-if="error" type="error" :message="error" style="margin: 12px 0">
    <template v-if="recheckFailed" #action>
      <a-button size="small" :loading="refreshing" @click="recheckAuthorization">重试授权复核</a-button>
    </template>
  </a-alert>
  <NavigationBusinessLinks :role-id="roleId" :node="businessNode" :staged="businessConditions" :writable="writable" :effective-permission-ids="effectivePermissionIds" :selected="!!businessNode && selected.includes(businessNode.key)" @close="businessNode = undefined" @stage="stageBusiness" @scope-group="openSharedScope" @prerequisite="openScope" />
  </div>
</template>
<script setup lang="ts">
import FunctionFieldPermissions from './FunctionFieldPermissions.vue'
import { fieldOptions } from './fieldOptions'
import { computed, ref, watch, onBeforeUnmount, onMounted } from 'vue'
import { Modal, message } from 'ant-design-vue'
import { MinusSquareOutlined, PlusSquareOutlined, MinusCircleOutlined, PlusCircleOutlined } from '@ant-design/icons-vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import NavigationBusinessLinks from './NavigationBusinessLinks.vue'
import WorkloadDependencies from '../resource/WorkloadDependencies.vue'
import PolicyConditionEditor from './PolicyConditionEditor.vue'
import GrantAuthorityLimitsEditor from './GrantAuthorityLimitsEditor.vue'
import { parseGrantLimits } from './grantAuthorityLimits'
import type { NavigationGrantNode, GrantConditionAddition, GrantConditionView, SharedScope } from '../../api/role'
import { getPermissionList, type PermissionListItem } from '../../api/permission'
import { getRoleNavigationGrants, writeRoleNavigationGrants, getRolePermissions, getGrantCondition, type NavigationGrantSnapshot } from '../../api/role'
import { navigationIndex, navigationRemoval, navigationRequirementsMet, navigationRequirementReason, selectNavigation } from './navigationGrantTree'
import { functionRequirements, independentRequirements } from './navigationBusinessRequirements'
function accountCapability(node: { accountBaseline?: boolean; kind: string; path?: string }) {
  return node.accountBaseline === true || (node.kind === 'DIRECTORY' && node.path === '/profile') || (node.kind === 'MENU' && ['/profile/center', '/profile/setting'].includes(node.path || ''))
}
const props = withDefaults(defineProps<{ roleId: string | number; writable?: boolean; toolbarTarget?: HTMLElement; section?: 'navigation' | 'data' }>(), { writable: true, section: 'navigation' })
const emit = defineEmits<{ section: ['navigation' | 'data'] }>()
const businessNode = ref<NavigationGrantNode>()
const businessConditions = ref<GrantConditionAddition[]>([])
const businessRemovals = ref<string[]>([])
const revokeNode = ref<NavigationGrantNode>()
const revokeIds = ref<string[]>([])
const revokeLoading = ref(false), revokeError = ref('')
const permissionCatalog = ref<PermissionListItem[]>([])
const permissionTitle = (id: string) => {
  const permission = permissionCatalog.value.find(item => String(item.id) === id)
  return permission?.permissionName || permission?.permissionCode || `权限 ${id}`
}
const explicitBusinessPermissionIds = ref<string[]>([])
const grantViews = ref<Record<string, GrantConditionView>>({})
const scopeDrafts = ref<Record<string, string>>({}), limitDrafts = ref<Record<string, string>>({}), scopeErrors = ref<Record<string, string>>({})
const fieldDrafts = ref<Record<string, { readable: string[]; writable: string[] }>>({})
const scopeRawDrafts = ref<Record<string, string>>({})
const sharedDrafts = ref<Record<string, { document: string; raw?: string; confirmed: boolean }>>({})
const sharedKey = (scope: { nodeKey: string; group: number }) => `shared:${scope.nodeKey}:${scope.group}`
const activeSharedScopeKey = computed(() => activeSharedScope.value ? sharedKey(activeSharedScope.value) : '')
const editorEpoch = ref(0)
let scopeReadAttempt = 0
const scopeSelection = ref('')
const activeSharedScope = ref<(SharedScope & { title: string })>()
const sharedScopes = ref<SharedScope[]>([])
const sharedDocument = ref(''), sharedIssue = ref(''), sharedMergeConfirmed = ref(false)
const scopePermissionId = ref(''), scopeLoading = ref(false)
const scopeReadRetry = ref<() => void>()
const effectivePermissionIds = computed(() => [...new Set([...permissions.value, ...explicitBusinessPermissionIds.value, ...businessConditions.value.map(item => String(item.permissionId))])].filter(id => !businessRemovals.value.includes(id)))
const scopePermissionIds = computed(() => [...new Set([...effectivePermissionIds.value, ...(snapshot.value?.nodes || []).filter(node => selected.value.includes(node.key)).flatMap(node => node.requirements.filter(r => !r.negated).map(r => String(r.permissionId)))])].filter(id => !businessRemovals.value.includes(id)))
function scopeEntries(id: string) { return (snapshot.value?.nodes || []).filter(node => selected.value.includes(node.key) && node.requirements.some(r => String(r.permissionId) === id)).map(node => node.title) }
function isGrantAuthority(id: string) { return grantViews.value[id]?.grantLimitsRequired === true }
async function openScope(id: string) {
  const attempt = ++scopeReadAttempt
  if (scopeReadRetry.value) error.value = ''
  scopeReadRetry.value = undefined
  scopeLoading.value = false
  emit('section', 'data'); activeSharedScope.value = undefined; sharedIssue.value = ''; scopeSelection.value = 'permission:' + id; scopePermissionId.value = id
  if (grantViews.value[id]) return
  const current = generation; scopeLoading.value = true
  try {
    const view = await getGrantCondition(props.roleId, id, true)
    if (current !== generation || attempt !== scopeReadAttempt) return
    grantViews.value[id] = view
    delete scopeErrors.value[`read:permission:${id}`]
    const staged = businessConditions.value.find(item => item.permissionId === id)
    scopeDrafts.value[id] ??= staged?.conditionDocument ?? view.conditionDocument ?? ''
    limitDrafts.value[id] = staged?.grantLimitsDocument ?? view.grantLimitsDocument ?? ''
    const fields = staged?.fieldRulesDocument ?? view.fieldRulesDocument
    if (fields) fieldDrafts.value[id] = JSON.parse(fields)
  } catch {
    if (current === generation && attempt === scopeReadAttempt) {
      scopeErrors.value[`read:permission:${id}`] = '数据范围读取失败，请重试。'
      error.value = '数据范围读取失败，草稿已保留。'
      scopeReadRetry.value = () => { void openScope(id) }
    }
  }
  finally { if (current === generation && attempt === scopeReadAttempt) scopeLoading.value = false }
}
function canonical(value: unknown): string {
  if (Array.isArray(value)) return '[' + value.map(canonical).join(',') + ']'
  if (value && typeof value === 'object') return '{' + Object.entries(value).sort(([a], [b]) => a.localeCompare(b)).map(([key, item]) => JSON.stringify(key) + ':' + canonical(item)).join(',') + '}'
  return JSON.stringify(value)
}
function normalized(document: string | null | undefined): string {
  try { return canonical(JSON.parse(document || 'null')) } catch { return document || '' }
}
const dataScopeOptions = computed(() => {
  const nodes = (snapshot.value?.nodes || []).filter(node => selected.value.includes(node.key) && functionRequirements(node).some(r => !r.fixedGrantCondition))
  const attached = new Set(nodes.flatMap(node => functionRequirements(node).map(r => String(r.permissionId))))
  const shared = new Map<string, { value: string; titles: string[] }>()
  for (const node of nodes) {
    // Multiple buttons for one action share one role source and one data-range editor.
    // Keep distinct alternative branches distinct, even when their union of IDs is equal.
    const signature = canonical(functionRequirements(node).map(r => [r.group, String(r.permissionId), r.fixedGrantCondition || '']).sort())
    const entry = shared.get(signature)
    if (entry) entry.titles.push(node.title)
    else shared.set(signature, { value: 'function:' + node.key, titles: [node.title] })
  }
  return [...[...shared.values()].map(entry => ({ value: entry.value, label: [...new Set(entry.titles)].join(' / ') })), ...scopePermissionIds.value.filter(id => !attached.has(id) && !isFixedPrerequisite(id)).map(id => ({ value: 'permission:' + id, label: permissionTitle(id) }))]
})
function selectScope(value: string) {
  if (value.startsWith('permission:')) { void openScope(value.slice(11)); return }
  configureFunction(value.slice(9))
}
function configureFunction(key: string) {
  const node = snapshot.value?.nodes.find(item => item.key === key)
  if (!node) return
  const groups = [...new Set(node.requirements.map(r => r.group))]
  // A unique positive function definition already specifies its required steps.
  // Alternative/negative requirements remain explicit; never choose an allow branch.
  if (selected.value.includes(key) && !node.businessIssue && groups.length === 1
      && functionRequirements(node).some(r => !r.fixedGrantCondition)
      && !independentRequirements(node).length
      && !node.requirements.some(r => r.negated)) {
    businessNode.value = undefined
    void openSharedScope({ nodeKey: node.key, group: groups[0]! })
  } else businessNode.value = node
}
const sharedExistingDifferent = computed(() => new Set((activeSharedScope.value?.permissionIds || []).map(id => grantViews.value[id]?.conditionDocument).filter(Boolean).map(normalized)).size > 1)
const scopeSchema = (view: GrantConditionView) => canonical({ resourceType: view.resourceType, attributes: [...view.attributes].sort((a,b) => canonical(a).localeCompare(canonical(b))) })
const separateFunctionScopes = computed(() => {
  const views = (activeSharedScope.value?.permissionIds || []).map(id => grantViews.value[id]).filter((view): view is GrantConditionView => !!view)
  return new Set(views.map(scopeSchema)).size > 1
})
async function openSharedScope(selection: { nodeKey: string; group: number }) {
  const node = snapshot.value?.nodes.find(item => item.key === selection.nodeKey)
  if (!node || !selected.value.includes(node.key)) return
  const ids = [...new Set(functionRequirements(node, selection.group).filter(r => !r.fixedGrantCondition).map(r => String(r.permissionId)))].sort()
  if (!ids.length) return
  const attempt = ++scopeReadAttempt, key = sharedKey(selection)
  if (scopeReadRetry.value) error.value = ''
  scopeReadRetry.value = undefined
  emit('section', 'data'); scopeSelection.value = 'function:' + node.key; scopePermissionId.value = ''; activeSharedScope.value = undefined; sharedIssue.value = ''; scopeLoading.value = true
  const current = generation
  try {
    const views = await Promise.all(ids.map(id => grantViews.value[id] || getGrantCondition(props.roleId, id, true)))
    if (current !== generation || attempt !== scopeReadAttempt) return
    delete scopeErrors.value[`read:${key}`]
    views.forEach((view, index) => {
      const id = ids[index]!; grantViews.value[id] = view
      const staged = businessConditions.value.find(item => item.permissionId === id)
      scopeDrafts.value[id] ??= staged?.conditionDocument ?? view.conditionDocument ?? ''
      const fields = staged?.fieldRulesDocument ?? view.fieldRulesDocument
      if (fields && !fieldDrafts.value[id]) fieldDrafts.value[id] = JSON.parse(fields)
    })
    activeSharedScope.value = { ...selection, permissionIds: ids, title: node.title, replaceDifferentConditions: false }
    if (views.some(view => !view.resourceType)) sharedIssue.value = '功能的业务对象定义缺失，请核对功能配置。'
    else if (new Set(views.map(scopeSchema)).size > 1) {
      // Independent object conditions use the existing atomic command, never a fabricated shared proof.
      sharedScopes.value = sharedScopes.value.filter(scope => !scope.permissionIds.some(id => ids.includes(id)))
      delete scopeErrors.value[key]
    }
    sharedMergeConfirmed.value = sharedDrafts.value[key]?.confirmed ?? sharedScopes.value.find(item => item.nodeKey === selection.nodeKey && item.group === selection.group)?.replaceDifferentConditions ?? false
    const documents = ids.map(id => scopeDrafts.value[id] || '')
    sharedDocument.value = sharedDrafts.value[key]?.document ?? (new Set(documents.map(normalized)).size === 1 ? documents[0]! : '')
  } catch {
    if (current === generation && attempt === scopeReadAttempt) {
      scopeErrors.value[`read:${key}`] = '功能范围读取失败，请重试。'
      error.value = '功能范围读取失败，草稿已保留。'
      scopeReadRetry.value = () => { void openSharedScope(selection) }
    }
  }
  finally { if (current === generation && attempt === scopeReadAttempt) scopeLoading.value = false }
}
function rememberSharedRaw(raw: string) {
  const key = activeSharedScopeKey.value
  if (key) sharedDrafts.value[key] = { document: sharedDocument.value, confirmed: sharedMergeConfirmed.value, raw }
}
function rememberSharedDraft() {
  const key = activeSharedScopeKey.value
  if (key) sharedDrafts.value[key] = { ...sharedDrafts.value[key], document: sharedDocument.value, confirmed: sharedMergeConfirmed.value }
}
function updateSharedScope(document: string) { sharedDocument.value = document; sharedMergeConfirmed.value = false; rememberSharedDraft(); stageSharedScope() }
function confirmSharedMerge(value: boolean) { sharedMergeConfirmed.value = value; rememberSharedDraft(); stageSharedScope() }
function stageSharedScope() {
  const scope = activeSharedScope.value
  if (!scope || sharedIssue.value || separateFunctionScopes.value || saving.value || !props.writable) return
  try {
    const parsed = JSON.parse(sharedDocument.value)
    if (!parsed || typeof parsed.kind !== 'string') throw new Error('请完整配置本功能的数据范围。')
    if (sharedExistingDifferent.value && !sharedMergeConfirmed.value) throw new Error('请核对现有范围与本次配置，并明确确认统一修改。')
    const additions = scope.permissionIds.map(id => {
      const view = grantViews.value[id]!
      if (isGrantAuthority(id)) throw new Error('授予上限须单独配置。')
      const supportsFields = (view.readableFields?.length || 0) + (view.writableFields?.length || 0)
      if (supportsFields && !fieldDrafts.value[id]) throw new Error('请明确配置各业务动作的字段权限。')
      return { permissionId: id, expectedRevision: view.revision, conditionDocument: sharedDocument.value, ...(supportsFields ? { fieldRulesDocument: JSON.stringify(fieldDrafts.value[id]) } : {}) }
    })
    businessConditions.value = [...businessConditions.value.filter(item => !scope.permissionIds.includes(item.permissionId)), ...additions]
    businessRemovals.value = businessRemovals.value.filter(id => !scope.permissionIds.includes(id))
    scope.permissionIds.forEach(id => { scopeDrafts.value[id] = sharedDocument.value; delete scopeErrors.value[id] })
    sharedScopes.value = [...sharedScopes.value.filter(item => !item.permissionIds.some(id => scope.permissionIds.includes(id))), ...(scope.permissionIds.length > 1 ? [{ nodeKey: scope.nodeKey, group: scope.group, permissionIds: [...scope.permissionIds], replaceDifferentConditions: sharedMergeConfirmed.value }] : [])]
    delete scopeErrors.value[sharedKey(scope)]
  } catch (failure: any) { scopeErrors.value[sharedKey(scope)] = failure?.message || '请完整配置功能范围。' }
}
function updateFunctionFields(fields: Record<string, { readable: string[]; writable: string[] }>) {
  if (saving.value || !props.writable || !activeSharedScope.value || sharedIssue.value) return
  for (const id of activeSharedScope.value.permissionIds) if (fields[id]) fieldDrafts.value[id] = fields[id]
  stageSharedScope()
}
function updateObjectFields(id: string, fields: Record<string, { readable: string[]; writable: string[] }>) {
  if (saving.value || !props.writable || !separateFunctionScopes.value || !fields[id]) return
  fieldDrafts.value[id] = fields[id]
  stageScope(id)
}
function updateScope(id: string, document: string) { scopeDrafts.value[id] = document; stageScope(id) }
function updateLimits(id: string, document: string) { limitDrafts.value[id] = document; stageScope(id) }
function limitHandlers(id: string) {
  return { 'update:value': (value: string) => updateLimits(id, value), validity: (valid: boolean) => validateLimits(id, valid) }
}
function validateLimits(id: string, valid: boolean) {
  const key = `limits:${id}`
  if (valid) delete scopeErrors.value[key]
  else scopeErrors.value[key] = '请完成授予上限的业务操作、范围及字段配置，属性读取失败时不能保存。'
}
function updateFields(id: string, kind: 'readable' | 'writable', values: unknown) {
  if (!Array.isArray(values) || !values.every(value => typeof value === 'string')) return
  fieldDrafts.value[id] = { readable: fieldDrafts.value[id]?.readable || [], writable: fieldDrafts.value[id]?.writable || [], [kind]: values }
  if (activeSharedScope.value?.permissionIds.includes(id) && !separateFunctionScopes.value) stageSharedScope()
  else stageScope(id)
}
function stageScope(id: string) {
  const view = grantViews.value[id]
  sharedScopes.value = sharedScopes.value.filter(scope => !scope.permissionIds.includes(id))
  if (!view || saving.value || props.writable === false || isFixedPrerequisite(id)) return
  const document = scopeDrafts.value[id]
  let limits: string | undefined
  let fieldRulesDocument: string | undefined
  try {
    const parsed = JSON.parse(document)
    if (!parsed || typeof parsed.kind !== 'string') throw new Error('请完整配置授权条件。')
    if ((view.readableFields?.length || 0) + (view.writableFields?.length || 0)) {
      if (!fieldDrafts.value[id]) throw new Error('请明确选择可读取和可修改字段。')
      fieldRulesDocument = JSON.stringify(fieldDrafts.value[id])
    }
    if (isGrantAuthority(id)) limits = JSON.stringify(parseGrantLimits(limitDrafts.value[id] || ''))
  } catch (failure: any) { scopeErrors.value[id] = failure?.message || '请完整配置授权条件和授予上限。'; return }
  delete scopeErrors.value[id]
  if (document === view.conditionDocument && (limits === undefined || limits === view.grantLimitsDocument) && (fieldRulesDocument === undefined || fieldRulesDocument === view.fieldRulesDocument)) { businessConditions.value = businessConditions.value.filter(item => item.permissionId !== id); return }
  if (!scopeEntries(id).length && !explicitBusinessPermissionIds.value.includes(id)) explicitBusinessPermissionIds.value.push(id)
  stageBusiness({ permissionId: id, expectedRevision: view.revision, conditionDocument: document, ...(limits === undefined ? {} : { grantLimitsDocument: limits }), ...(fieldRulesDocument === undefined ? {} : { fieldRulesDocument }) })
}
const revokeOptions = computed(() => [...new Set((revokeNode.value ? functionRequirements(revokeNode.value) : []).filter(item => permissions.value.has(String(item.permissionId))).map(item => String(item.permissionId)))]
  .map(value => ({ value, label: permissionTitle(value) })))
async function openRevoke(key: string) {
  const node = snapshot.value?.nodes.find(item => item.key === key)
  if (!node || saving.value || loading.value || props.writable === false) return
  const attempt = generation
  revokeNode.value = node; revokeIds.value = []; revokeError.value = ''; revokeLoading.value = true
  try { const result = await getPermissionList(); if (attempt === generation) permissionCatalog.value = result }
  catch { if (attempt === generation) revokeError.value = '业务权限名称读取失败，请重新打开。' }
  finally { if (attempt === generation) revokeLoading.value = false }
}
function stageRevoke() {
  if (!revokeNode.value || revokeLoading.value || revokeError.value === '业务权限名称读取失败，请重新打开。' || !snapshot.value || props.writable === false || saving.value) return
  const allowed = new Set(revokeOptions.value.map(item => item.value))
  if (!revokeIds.value.length || revokeIds.value.some(id => !allowed.has(id))) { revokeError.value = '请选择需要撤销的业务权限。'; return }
  revokeError.value = ''
  businessRemovals.value = [...new Set([...businessRemovals.value, ...revokeIds.value])]
  businessConditions.value = businessConditions.value.filter(item => !businessRemovals.value.includes(String(item.permissionId)))
  const removed = navigationRemoval(snapshot.value.nodes, selected.value, revokeNode.value.key)
  selected.value = selected.value.filter(key => !removed.includes(key))
  dependencies.value = new Set([...dependencies.value].filter(key => !removed.includes(key)))
  pruneBusinessConditions()
  revokeNode.value = undefined; businessNode.value = undefined
}
function stageBusiness(value: GrantConditionAddition) {
  if (!props.writable || saving.value) return
  applyBusinessDraft(value)
}
function applyBusinessDraft(value: GrantConditionAddition) {
  scopeDrafts.value[value.permissionId] = value.conditionDocument
  delete scopeErrors.value[value.permissionId]
  businessRemovals.value = businessRemovals.value.filter(id => id !== String(value.permissionId))
  businessConditions.value = [...businessConditions.value.filter(item => item.permissionId !== value.permissionId), value]
  pruneBusinessConditions()
  error.value = ''
}
function pruneBusinessConditions() {
  const referenced = new Set([...explicitBusinessPermissionIds.value, ...permissions.value, ...(snapshot.value?.nodes || []).filter(node => selected.value.includes(node.key)).flatMap(node => node.requirements.filter(r => !r.negated).map(r => String(r.permissionId)))])
  businessConditions.value = businessConditions.value.filter(item => referenced.has(String(item.permissionId)))
  sharedScopes.value = sharedScopes.value.filter(scope => selected.value.includes(scope.nodeKey) && scope.permissionIds.every(id => businessConditions.value.some(item => item.permissionId === id)))
}
function isFixedPrerequisite(id: string): boolean {
  return !!snapshot.value?.nodes.some(node => selected.value.includes(node.key) && node.requirements.some(requirement =>
    String(requirement.permissionId) === id && !!requirement.fixedGrantCondition))
}
async function prepareFixedPrerequisites(saveIsCurrent?: () => boolean): Promise<boolean> {
  if (!snapshot.value) return false
  const attempt = generation
  const selection = JSON.stringify(selected.value)
  const stillCurrent = saveIsCurrent ?? (() => attempt === generation && !saving.value
    && selection === JSON.stringify(selected.value))
  const pending = new Map<string,string>()
  for (const node of snapshot.value.nodes.filter(node => delta.value.addKeys.includes(node.key))) {
    // An alternative group remains an explicit choice; never pick an allow branch automatically.
    if (new Set(node.requirements.map(item => item.group)).size !== 1) continue
    for (const requirement of functionRequirements(node)) {
      const id = String(requirement.permissionId)
      if (requirement.negated || !requirement.fixedGrantCondition || permissions.value.has(id) || businessConditions.value.some(item => String(item.permissionId) === id)) continue
      if (pending.has(id) && pending.get(id) !== requirement.fixedGrantCondition) { error.value = '功能前置条件存在冲突，请先核对资源配置。'; return false }
      pending.set(id,requirement.fixedGrantCondition)
    }
  }
  try {
    const additions: GrantConditionAddition[] = []
    for (const [permissionId,conditionDocument] of pending) {
      const current = await getGrantCondition(props.roleId, permissionId, true)
      if (!stillCurrent()) return false
      // Existing native conditions belong to their explicit source and are never overwritten.
      if (current.conditionDocument) continue
      additions.push({ permissionId, expectedRevision: current.revision, conditionDocument })
    }
    if (!stillCurrent()) return false
    for (const addition of additions) applyBusinessDraft(addition)
    return true
  } catch { if (attempt === generation) error.value = '固定前置授权读取失败，草稿已保留。'; return false }
}
function requireBusinessConfiguration(): boolean {
  const effective = new Set([...[...permissions.value].filter(id => !businessRemovals.value.includes(id)), ...businessConditions.value.map(item => String(item.permissionId))])
  const missing = snapshot.value?.nodes.find(node => delta.value.addKeys.includes(node.key) && !accountCapability(node) && (node.businessIssue || node.requirements.length > 0) && !navigationRequirementsMet(node, effective))
  if (!missing) return true
  emit('section', 'navigation'); search.value = ''; collapsed.value = []; configureFunction(missing.key)
  error.value = `「${missing.title}」需要配置功能授权与范围：${navigationRequirementReason(missing, effective)}。本次配置已保留，请补齐后保存。`
  return false
}
const snapshot = ref<NavigationGrantSnapshot>(); const selected = ref<string[]>([])
const permissions = ref(new Set<string>()); const dependencies = ref(new Set<string>())
const draftReasons = computed(() => {
  const effective = new Set([...[...permissions.value].filter(id => !businessRemovals.value.includes(id)), ...businessConditions.value.map(item => String(item.permissionId))])
  return new Map((snapshot.value?.nodes || []).map(node => [node.key, accountCapability(node) ? '—' : navigationRequirementReason(node, effective)]))
})
function reasonFor(record: Record<string, unknown>, side: string) {
  return side === 'draft' ? draftReasons.value.get(String(record.key)) ?? String(record.reason || '') : String(record.reason || '')
}
function reasonText(record: Record<string, unknown>, side: string) {
  return reasonFor(record, side) || (side === 'draft' ? '配置完整，保存时复核' : '授权配置完整（执行时仍校验对象范围）')
}

const loading = ref(false); const saving = ref(false); const error = ref(''); const search = ref('')
const versionConflict = ref(false)
const collapsed = ref<string[]>([])
const transfer = ref<HTMLElement>()
const tableBodyHeight = ref(320)
let tableResizeObserver: ResizeObserver | undefined
onMounted(() => {
  tableResizeObserver = new ResizeObserver(() => {
    const panel = transfer.value?.querySelector('section')
    if (!panel) return
    const heading = panel.querySelector('.panel-header')?.getBoundingClientRect().height || 24
    const columns = panel.querySelector('.ant-table-thead')?.getBoundingClientRect().height || 48
    tableBodyHeight.value = Math.max(80, panel.clientHeight - 24 - heading - 12 - columns - 16)
  })
  if (transfer.value) tableResizeObserver.observe(transfer.value)
})
function syncScroll(event: Event) {
  const source = event.target
  if (!(source instanceof HTMLElement) || !source.classList.contains('ant-table-body')) return
  transfer.value?.querySelectorAll<HTMLElement>('.ant-table-body').forEach(target => {
    if (target === source) return
    if (Math.abs(target.scrollLeft - source.scrollLeft) > 1) target.scrollLeft = source.scrollLeft
    if (Math.abs(target.scrollTop - source.scrollTop) > 1) target.scrollTop = source.scrollTop
  })
}
function branchKeys(): string[] {
  const collect = (nodes: TreeNode[]): string[] => nodes.flatMap(node => node.children?.length ? [node.key, ...collect(node.children)] : [])
  return collect(resourceTree.value)
}
const expandableKeys = computed(branchKeys)
const collapsedKeys = computed(() => new Set(collapsed.value))
const expandedKeys = computed(() => expandableKeys.value.filter(key => !collapsedKeys.value.has(key)))
const tableScroll = computed(() => ({ x: 994, y: tableBodyHeight.value }))
const expansionTooltipSide = ref<string>()
const allExpanded = computed(() => expandableKeys.value.length > 0 && expandedKeys.value.length === expandableKeys.value.length)
const pendingExpansion = ref<boolean>()
let expansionFrame: number | undefined
const displayExpanded = computed(() => pendingExpansion.value ?? allExpanded.value)
const expansionLabel = computed(() => displayExpanded.value ? '全部收起' : '全部展开')
function toggleAllExpansion() {
  expansionTooltipSide.value = undefined
  pendingExpansion.value = !displayExpanded.value
  if (expansionFrame !== undefined) cancelAnimationFrame(expansionFrame)
  // Paint the accepted toggle before updating both large tables. Rapid clicks
  // replace this pending local expansion intent; no authorization is changed.
  expansionFrame = requestAnimationFrame(() => {
    expansionFrame = requestAnimationFrame(() => {
      collapsed.value = pendingExpansion.value ? [] : [...expandableKeys.value]
      pendingExpansion.value = undefined
      expansionFrame = undefined
    })
  })
}
function onExpand(expanded: boolean, record: TreeNode) { toggleExpansion(record.key, expanded) }
function cancelPendingExpansion() {
  if (expansionFrame !== undefined) cancelAnimationFrame(expansionFrame)
  expansionFrame = undefined
  pendingExpansion.value = undefined
}
function toggleExpansion(key: string, expanded: boolean) {
  cancelPendingExpansion()
  collapsed.value = expanded ? collapsed.value.filter(value => value !== key) : [...new Set([...collapsed.value, key])]
}
let generation = 0; let intent: { fingerprint: string; commandId: string } | undefined
const { user } = useAuth()
const context = computed(() => JSON.stringify([props.roleId,user.value?.userId ?? user.value?.id,user.value?.activeScopeType,user.value?.activeTenantId,user.value?.activeScopeId]))
const delta = computed(() => ({ addKeys: selected.value.filter(key => !snapshot.value?.selectedKeys.includes(key)), removeKeys: (snapshot.value?.selectedKeys || []).filter(key => !selected.value.includes(key)) }))
const changed = computed(() => !!(Object.keys(scopeErrors.value).length || explicitBusinessPermissionIds.value.some(id => !permissions.value.has(id)) || delta.value.addKeys.length || delta.value.removeKeys.length || businessConditions.value.length || businessRemovals.value.length))
const saveBlockedReason = computed(() => {
  if (props.writable === false) return '当前授权仅可查看。'
  if (loading.value) return '正在读取当前授权，请稍候。'
  if (refreshing.value) return '正在复核当前授权，请稍候。'
  if (recheckFailed.value) return '请重试授权复核后再保存。'
  if (saving.value) return '正在保存本次授权。'
  if (!snapshot.value) return '请重新读取当前授权后再保存。'
  if (versionConflict.value) return '当前授权版本已变化，请核对草稿并重新读取后再保存。'
  if (scopeLoading.value) return '正在读取数据范围，请等待完成后保存。'
  const scopeError = Object.values(scopeErrors.value)[0]
  if (scopeError) return scopeError
  if (explicitBusinessPermissionIds.value.some(id => !permissions.value.has(id) && !businessConditions.value.some(item => item.permissionId === id))) return '请为新增业务权限明确配置授权条件。'
  if (!changed.value) return '尚无待保存的授权变更。'
  return ''
})
const saveReady = computed(() => !saveBlockedReason.value)
async function load() {
  versionConflict.value = false
  recheckFailed.value = false
  editorEpoch.value++; scopeReadAttempt++; scopeReadRetry.value = undefined
  cancelPendingExpansion()
  scopeLoading.value = false
  refreshing.value = false; refreshGeneration++
  collapsed.value = []
  businessNode.value = undefined; businessConditions.value = []; businessRemovals.value = []; revokeNode.value = undefined; revokeIds.value = []
  explicitBusinessPermissionIds.value = []; grantViews.value = {}; scopeDrafts.value = {}; limitDrafts.value = {}; scopeErrors.value = {}; scopeRawDrafts.value = {}; sharedDrafts.value = {}; fieldDrafts.value = {}; scopePermissionId.value = ''; activeSharedScope.value = undefined; sharedScopes.value = []; sharedDocument.value = ''; sharedIssue.value = ''; sharedMergeConfirmed.value = false; scopeSelection.value = ''
  const current = ++generation; loading.value = true; snapshot.value = undefined; selected.value = []; dependencies.value = new Set(); error.value = ''; intent = undefined
  try {
    const [view, catalog] = await Promise.all([getRoleNavigationGrants(props.roleId), getPermissionList()])
    if (current !== generation) return
    navigationIndex(view.nodes); snapshot.value = view; selected.value = [...view.selectedKeys]; permissions.value = new Set(view.businessPermissionIds.map(String)); permissionCatalog.value = catalog
  } catch (failure: any) { if (current === generation) error.value = failure?.message || '导航授权读取失败' }
  finally { if (current === generation) loading.value = false }
}
type TreeNode = { accountBaseline?: boolean; key: string; title: string; path?: string; actionKey?: string; enabled?: boolean; requirementsMet: boolean; reason: string; kindLabel: string; children?: TreeNode[]; workloadDependencies?: NavigationGrantNode['workloadDependencies'] }
const columns = [
  { title: '名称', dataIndex: 'title', key: 'title', width: 220, ellipsis: true, align: 'left' as const },
  { title: '变更', key: 'change', width: 80, ellipsis: true, align: 'center' as const },
  { title: '类型', dataIndex: 'kindLabel', key: 'kindLabel', width: 56, ellipsis: true },
  { title: '页面路径', key: 'path', width: 160, ellipsis: true },
  { title: '操作标识', key: 'actionKey', width: 130, ellipsis: true },
  { title: '资源状态', key: 'enabled', width: 88, ellipsis: true },
  { title: '授权检查', key: 'reason', width: 180, ellipsis: true },
]
const rowSelection = computed(() => ({
  selectedRowKeys: selected.value,
  checkStrictly: true,
  hideSelectAll: true,
  columnWidth: 32,
  getCheckboxProps: (record: TreeNode) => ({ disabled: props.writable === false || record.enabled === false || loading.value || saving.value || !snapshot.value }),
  onSelect: (record: TreeNode, checked: boolean) => onCheck(null, { node: record, checked }),
}))
const currentSelection = computed(() => ({ ...rowSelection.value, selectedRowKeys: snapshot.value?.selectedKeys || [], getCheckboxProps: () => ({ disabled: true }), onSelect: () => {} }))
function selectionFor(side: string) {
  return side === 'current' ? currentSelection.value : rowSelection.value
}
const resourceTree = computed<TreeNode[]>(() => {
  const nodes = snapshot.value?.nodes || []
  const byParent = new Map<string | null, NavigationGrantNode[]>()
  for (const node of nodes) {
    const parent = node.parentKey ?? null
    const siblings = byParent.get(parent) || []; siblings.push(node); byParent.set(parent, siblings)
  }
  const keyword = search.value.trim().toLowerCase()
  function children(parent: string | null): TreeNode[] {
    return (byParent.get(parent) || []).flatMap(node => {
      const descendants = children(node.key)
      if (!descendants.length && keyword && !node.title.toLowerCase().includes(keyword)) return []
      return [{ accountBaseline: accountCapability(node), key: node.key, title: node.title, path: node.path, actionKey: node.actionKey, enabled: node.enabled, workloadDependencies: node.workloadDependencies, requirementsMet: navigationRequirementsMet(node, permissions.value), reason: accountCapability(node) ? '—' : navigationRequirementReason(node, permissions.value), kindLabel: ({ DIRECTORY: '目录', MENU: '页面', TAB: '页签', UI_ACTION: '按钮' })[node.kind], children: descendants.length ? descendants : undefined }]
    })
  }
  return children(null)
})
function tree(): TreeNode[] { return resourceTree.value }
async function onCheck(_: unknown, event: any) {
  if (props.writable === false || !snapshot.value || loading.value || saving.value) return
  const key = String(event.node.eventKey ?? event.node.key); const nodes = snapshot.value.nodes
  if (event.checked) {
    const after = selectNavigation(nodes, selected.value, key)
    dependencies.value = new Set([...dependencies.value, ...after.filter(value => value !== key && !selected.value.includes(value))])
    dependencies.value.delete(key); selected.value = after; if(await prepareFixedPrerequisites())requireBusinessConfiguration(); return
  }
  const removed = navigationRemoval(nodes, selected.value, key); const current = generation
  const apply = () => { if (current !== generation || saving.value) return; selected.value = selected.value.filter(value => !removed.includes(value)); dependencies.value = new Set([...dependencies.value].filter(value => !removed.includes(value))); pruneBusinessConditions(); if (businessNode.value && removed.includes(businessNode.value.key)) businessNode.value = undefined }
  if (removed.length > 1) Modal.confirm({ title: '取消展示入口', content: `保留业务权限，将同时取消 ${removed.length - 1} 个依赖子项：${nodes.filter(node => removed.includes(node.key) && node.key !== key).map(node => node.title).join('、')}`, okText: '确认取消', cancelText: '保留', onOk: apply })
  else apply()
}
async function save() {
  if (props.writable === false || refreshing.value || recheckFailed.value || versionConflict.value || !snapshot.value || !changed.value || saving.value || scopeLoading.value) return
  pruneBusinessConditions()
  if (Object.keys(scopeErrors.value).length) { emit('section', 'data'); error.value = '请完成数据范围和授予上限配置后保存。'; return }
  if (explicitBusinessPermissionIds.value.some(id => !permissions.value.has(id) && !businessConditions.value.some(item => item.permissionId === id))) { emit('section', 'data'); error.value = '请为新增业务权限明确配置授权条件。'; return }
  const current = generation
  const baseline = snapshot.value
  const authority = refreshGeneration
  const saveContext = context.value
  const draftFingerprint = () => JSON.stringify([selected.value, explicitBusinessPermissionIds.value,
    businessConditions.value, businessRemovals.value, sharedScopes.value, scopeErrors.value])
  const originalDraft = draftFingerprint()
  const sameContext = () => current === generation && saveContext === context.value && baseline === snapshot.value
    && authority === refreshGeneration && !refreshing.value && props.writable !== false
  saving.value = true; error.value = ''
  try {
    if (!await prepareFixedPrerequisites(() => sameContext() && originalDraft === draftFingerprint())
        || !sameContext()) return
    saving.value = false
    if (!requireBusinessConfiguration()) return
    saving.value = true
    const body = { expectedRevision: baseline.revision, catalogRevision: baseline.catalogRevision, expectedBusinessRevision: baseline.businessRevision, sharedScopes: sharedScopes.value, explicitBusinessPermissionIds: explicitBusinessPermissionIds.value, ...delta.value, ...(businessConditions.value.length ? { businessConditions: businessConditions.value } : {}), ...(businessRemovals.value.length ? { removeBusinessPermissionIds: businessRemovals.value } : {}) }
    const fingerprint = JSON.stringify(body)
    if (intent?.fingerprint !== fingerprint) intent = { fingerprint, commandId: crypto.randomUUID() }
    const result = await writeRoleNavigationGrants(props.roleId, { ...body, commandId: intent.commandId })
    if (current !== generation || saveContext !== context.value) return
    if (!sameContext()) {
      versionConflict.value = true
      error.value = '保存期间授权上下文已变化，草稿已保留。请重新读取当前授权，核对本次保存结果。'
      return
    }
    editorEpoch.value++; scopeReadAttempt++; scopeReadRetry.value = undefined
    navigationIndex(result.nodes); snapshot.value = result; selected.value = [...result.selectedKeys]; dependencies.value = new Set(); intent = undefined
    businessConditions.value = []; businessRemovals.value = []; revokeNode.value = undefined; businessNode.value = undefined
    permissions.value = new Set(result.businessPermissionIds.map(String))
    explicitBusinessPermissionIds.value = []; grantViews.value = {}; scopeDrafts.value = {}; limitDrafts.value = {}; scopeErrors.value = {}; scopeRawDrafts.value = {}; sharedDrafts.value = {}; fieldDrafts.value = {}; scopePermissionId.value = ''; activeSharedScope.value = undefined; sharedScopes.value = []; sharedDocument.value = ''; sharedIssue.value = ''; sharedMergeConfirmed.value = false; scopeSelection.value = ''
    message.success('本次功能授权及明确选择的范围已保存')
  } catch (failure: any) {
    if (current !== generation || saveContext !== context.value) return
    if (isOperationVerificationRequired(failure)) {
      error.value = '本次功能选择和范围已保留。请完成本次操作要求的二次验证，再次手动保存；不会自动提交。'
    } else if (failure?.response?.status === 409) {
      const payload = failure.response.data
      const code = payload?.errorCode ?? payload?.code ?? payload?.error
      if (code === 'ROLE_AUTHORIZATION_VERSION_CONFLICT') {
        versionConflict.value = true
        error.value = '授权版本已变化。本次功能选择、范围和字段草稿已保留，请核对后重新读取当前授权。'
      } else {
        error.value = failure?.message || '授权保存冲突，草稿已保留，请核对服务端结果。'
      }
    } else if (failure?.response?.status === 403) {
      const payload = failure?.response?.data
      const reason = typeof payload?.detail === 'string' ? payload.detail
        : typeof payload?.message === 'string' ? payload.message : ''
      error.value = `功能授权保存被拒绝，本次功能选择和范围已保留。${reason || '服务端未提供具体原因，请核对当前操作人的可授予范围。'}`
    } else error.value = failure?.message || '保存失败，请核对权限或重新读取当前版本'
  }
  finally { if (current === generation) saving.value = false }
}
const refreshing = ref(false)
const recheckFailed = ref(false)
let refreshGeneration = 0
const recheckError = '暂时无法复核当前授权，草稿已保留。请重试授权复核后再保存。'
async function recheckAuthorization() {
  const current = generation, attempt = ++refreshGeneration
  const recheckContext = context.value
  refreshing.value = true
  const read = <T,>(pending: Promise<T>) => pending.then(
    value => ({ ok: true as const, value }),
    reason => {
      if ([401, 403].includes(reason?.response?.status)) throw reason
      return { ok: false as const, reason }
    },
  )
  try {
    // Only a denial ends the recheck immediately; a transient failure cannot hide one.
    const [navigation, permissions] = await Promise.all([
      read(getRoleNavigationGrants(props.roleId, true)), read(getRolePermissions(props.roleId, true)),
    ])
    if (current !== generation || attempt !== refreshGeneration || recheckContext !== context.value) return
    if (!navigation.ok) throw navigation.reason
    if (!permissions.ok) throw permissions.reason
    const view = navigation.value
    recheckFailed.value = false
    const baseline = snapshot.value
    if (baseline && (view.revision !== baseline.revision || view.businessRevision !== baseline.businessRevision
      || view.catalogRevision !== baseline.catalogRevision)) {
      versionConflict.value = true
      error.value = '当前授权或资源目录版本已变化，草稿已保留。请重新读取并核对变更后再保存。'
      return
    }
    if (baseline) snapshot.value = view
    if (error.value === recheckError) error.value = ''
  } catch (failure: any) {
    if (current !== generation || attempt !== refreshGeneration || recheckContext !== context.value) return
    if ([401, 403].includes(failure?.response?.status)) {
      editorEpoch.value++; scopeReadAttempt++; scopeReadRetry.value = undefined; scopeRawDrafts.value = {}; sharedDrafts.value = {}; grantViews.value = {}; scopeDrafts.value = {}; limitDrafts.value = {}; fieldDrafts.value = {}; activeSharedScope.value = undefined; scopePermissionId.value = ''
      generation++; snapshot.value = undefined; selected.value = []; permissions.value = new Set()
      businessConditions.value = []; businessRemovals.value = []; revokeNode.value = undefined; businessNode.value = undefined; intent = undefined
      explicitBusinessPermissionIds.value = []; sharedScopes.value = []; scopeErrors.value = {}; scopeSelection.value = ''
      sharedDocument.value = ''; sharedIssue.value = ''; sharedMergeConfirmed.value = false; revokeIds.value = []
      permissionCatalog.value = []; dependencies.value = new Set()
      scopeLoading.value = false; revokeLoading.value = false
      saving.value = false
      refreshing.value = false
      recheckFailed.value = false
      error.value = '当前授权读取未通过，暂不能保存，请重新读取。'
    } else {
      recheckFailed.value = true
      error.value = recheckError
    }
  } finally {
    if (current === generation && attempt === refreshGeneration) refreshing.value = false
  }
}
watch(() => user.value?.permissionsVersion, recheckAuthorization, { flush: 'sync' })
watch(context, () => { saving.value = false; void load() }, { immediate: true })
defineExpose({ load, save, loading, refreshing, saving, changed, snapshot, saveReady, saveBlockedReason, editorEpoch })
onBeforeUnmount(() => { generation++; tableResizeObserver?.disconnect(); if (expansionFrame !== undefined) cancelAnimationFrame(expansionFrame) })
</script>
<style scoped>
.authorization-detail-section { overflow: auto; min-height: 0; flex: 1; padding: 12px 0; }
.navigation-editor { display: flex; flex-direction: column; flex: 1; min-height: 0; }
.navigation-editor > :not(.navigation-transfer) { flex-shrink: 0; }
.navigation-transfer { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 16px; flex: 1; min-height: 0; }
.navigation-transfer section { border: 1px solid #d9d9d9; border-radius: 6px; padding: 12px; min-height: 0; overflow: hidden; }
.navigation-transfer :deep(.ant-table-tbody > tr > td) { height: 40px; white-space: nowrap; }
.requirement-warning { color: var(--color-warning-text, #874d00); }
.account-baseline-mark { color: #1677ff; font-size: 18px; font-weight: 600; }
.authorization-change-icon { font-size: 16px; vertical-align: middle; }
.authorization-change-add { color: var(--color-success-text, #237804); }
.authorization-change-remove { color: #cf1322; }
.panel-header { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 12px; }
.panel-header h4 { margin: 0; }
</style>
