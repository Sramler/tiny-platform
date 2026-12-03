<template>
  <a-drawer :open="!!node" title="功能授权" width="640" @close="$emit('close')">
    <template v-if="node">
      <h3>{{ node.title }}</h3>
      <a-alert v-if="!selected" type="warning" message="请先选择此功能及必要父项。" />
      <a-alert v-if="node.businessIssue" type="error" :message="node.businessIssue" />
      <a-select v-if="groups.length > 1" v-model:value="selectedGroup" :options="groups.map(value => ({ value, label: `授权方案 ${value + 1}` }))" placeholder="选择完整授权方案" style="width:100%;margin-bottom:12px" />
      <a-spin :spinning="loading">
        <h4 v-if="ownRequirements.length">本功能业务动作</h4>
        <section v-for="requirement in ownRequirements" :key="requirement.permissionId" class="requirement-row">
          <strong>{{ title(requirement.permissionId) }}</strong>
          <p v-if="requirement.fixedGrantCondition">功能定义的固定前置范围</p>
          <a-button v-if="requirement.fixedGrantCondition" type="link" :disabled="writable===false || !selected || loading || !!node.businessIssue" @click="stageFixed(requirement.permissionId, requirement.fixedGrantCondition)">加入前置授权</a-button>
        </section>
        <a-button v-if="ownRequirements.some(row => !row.fixedGrantCondition)" type="primary" :disabled="!selected || loading || !!node.businessIssue" @click="configure">配置此功能的数据范围</a-button>
        <h4 v-if="prerequisites.length">独立业务前置</h4>
        <section v-for="requirement in prerequisites" :key="`independent:${requirement.permissionId}`" class="requirement-row">
          <strong>{{ title(requirement.permissionId) }}</strong>
          <a-tag>{{ effectiveIds.has(String(requirement.permissionId)) ? '已有授权或草稿' : '待配置' }}</a-tag>
          <a-button v-if="requirement.fixedGrantCondition" type="link" :disabled="writable===false || !selected || loading || !!node.businessIssue" @click="stageFixed(requirement.permissionId, requirement.fixedGrantCondition)">加入前置授权</a-button>
          <a-button v-else type="link" :disabled="!selected || loading || !!node.businessIssue" @click="configurePrerequisite(requirement.permissionId)">配置前置数据范围</a-button>
        </section>
        <section v-for="requirement in requirements.filter(row=>row.negated)" :key="`negative:${requirement.permissionId}`" class="requirement-row">
          <strong>{{ title(requirement.permissionId) }}</strong><p>此方案要求不持有该权限。</p>
        </section>
        <a-alert v-if="error" type="error" :message="error" />
      </a-spin>
    </template>
  </a-drawer>
</template>
<script setup lang="ts">
import { computed, ref, watch, onBeforeUnmount } from 'vue'
import { getPermissionList, type PermissionListItem } from '../../api/permission'
import { getGrantCondition, type GrantConditionAddition, type NavigationGrantNode } from '../../api/role'
import { functionRequirements, independentRequirements, uniqueBusinessRequirements } from './navigationBusinessRequirements'
const props = defineProps<{ roleId: string | number; node?: NavigationGrantNode; selected: boolean; writable?: boolean; staged?: GrantConditionAddition[]; effectivePermissionIds?: string[] }>()
const emit = defineEmits<{ close: []; stage: [GrantConditionAddition]; scopeGroup: [{ nodeKey: string; group: number }]; prerequisite: [string] }>()
const catalog = ref<PermissionListItem[]>([]), loading = ref(false), error = ref(''), selectedGroup = ref<number>()
const groups = computed(() => [...new Set(props.node?.requirements.map(row => row.group) || [])].sort((a,b) => a-b))
const requirements = computed(() => props.node?.requirements.filter(row => row.group === selectedGroup.value) || [])
const ownRequirements = computed(() => props.node && selectedGroup.value !== undefined ? uniqueBusinessRequirements(functionRequirements(props.node, selectedGroup.value)) : [])
const prerequisites = computed(() => props.node && selectedGroup.value !== undefined ? uniqueBusinessRequirements(independentRequirements(props.node, selectedGroup.value)) : [])
const effectiveIds = computed(() => new Set([...(props.effectivePermissionIds || []), ...(props.staged || []).map(row=>String(row.permissionId))]))
let generation = 0
function title(id: string) { const row = catalog.value.find(item => String(item.id) === String(id)); return row?.permissionName || row?.permissionCode || `业务能力 ${id}` }
function configure() { if (!props.selected || loading.value || props.node?.businessIssue || selectedGroup.value === undefined || !props.node) return; emit('scopeGroup', { nodeKey: props.node.key, group: selectedGroup.value }); emit('close') }
function configurePrerequisite(permissionId: string) { if (!props.selected || loading.value || props.node?.businessIssue) return; emit('prerequisite', String(permissionId)); emit('close') }
async function stageFixed(permissionId: string, conditionDocument: string) {
  if (props.writable===false || !props.selected || loading.value || props.node?.businessIssue) return
  const current = generation; loading.value = true
  try {
    const view = await getGrantCondition(props.roleId, permissionId)
    if (current !== generation) return
    if (!view.conditionDocument) emit('stage', { permissionId: String(permissionId), expectedRevision: view.revision, conditionDocument })
  } catch (failure: any) { if (current === generation) error.value = failure?.message || '前置授权读取失败' }
  finally { if (current === generation) loading.value = false }
}
watch(() => [props.roleId, props.node?.key], async () => {
  const current = ++generation; error.value = ''; selectedGroup.value = groups.value.length === 1 ? groups.value[0] : undefined
  if (!props.node) return
  loading.value = true
  try { const rows = await getPermissionList(); if (current === generation) catalog.value = rows }
  catch { if (current === generation) error.value = '业务能力名称读取失败' }
  finally { if (current === generation) loading.value = false }
}, { immediate: true })
onBeforeUnmount(() => { generation++ })
</script>
<style scoped>.requirement-row { padding:16px 0; border-bottom:1px solid #f0f0f0; }</style>
