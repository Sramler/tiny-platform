<template>
  <section class="resource-business-permissions">
    <a-alert v-if="error" type="error" :message="error" />
    <a-alert v-if="!canRead" type="warning" message="当前无权读取此资源的业务权限配置。" />
    <template v-else>
      <HttpResourceAttributesPanel v-if="kind === 'API_ENDPOINT' && endpoint" :attributes="endpoint.httpResource" :resource-tenant-id="endpoint.tenantId" />
      <div v-if="canEdit" class="business-toolbar"><a-space>
        <a-button :disabled="saving || !editor?.canAddRow" @click="editor?.addRow()">增行</a-button>
        <a-button v-if="editor?.selectedCount" danger :disabled="saving || !editor?.canChangeRow" @click="editor?.removeRow()">删行</a-button>
        <a-button v-if="editor?.selectedCount === 1" :disabled="saving || !editor?.canChangeRow" @click="editor?.editRow()">修改</a-button>
      </a-space></div>
      <MenuRequirementsEditor v-if="kind === 'MENU'" ref="menuEditor" :menu-id="resourceId" embedded :readonly="!canEdit || saving" />
      <CarrierRequirementsEditor v-else ref="carrierEditor" :kind="kind" :carrier-id="resourceId" embedded :readonly="!canEdit || saving" />
      <DependencyFooter v-if="!hideFooter" :editor="footerEditor" />
    </template>
  </section>
</template>
<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { message, Modal } from 'ant-design-vue'
import MenuRequirementsEditor from '../menu/MenuRequirementsEditor.vue'
import CarrierRequirementsEditor from './CarrierRequirementsEditor.vue'
import HttpResourceAttributesPanel from './HttpResourceAttributesPanel.vue'
import DependencyFooter from './DependencyFooter.vue'
import { replaceMenuRequirements } from '../../api/menu'
import { replaceCarrierRequirements, type CarrierItem } from '../../api/carrier'
import { useMenuAuthorization } from '../../composables/useMenuAuthorization'
import { useCarrierAuthorization } from '../../composables/useCarrierAuthorization'
import { registerResourceDraftGuard } from '../../composables/operationVerificationDrafts'

const props = defineProps<{ kind: 'MENU' | 'UI_ACTION' | 'API_ENDPOINT'; resourceId: number; endpoint?: CarrierItem; hideFooter?: boolean }>()
const emit = defineEmits<{ saved: [] }>()
const menu = useMenuAuthorization(), carrier = useCarrierAuthorization()
const menuEditor = ref<InstanceType<typeof MenuRequirementsEditor>>()
const carrierEditor = ref<InstanceType<typeof CarrierRequirementsEditor>>()
const editor = computed(() => props.kind === 'MENU' ? menuEditor.value : carrierEditor.value)
const canRead = computed(() => props.kind === 'MENU' ? menu.allows('requirements:view') : carrier.allows(props.kind, 'requirements:view'))
const canEdit = computed(() => canRead.value && (props.kind === 'MENU' ? menu.allows('requirements:change') : carrier.allows(props.kind, 'requirements:change')))
const saving = ref(false), error = ref('')
const unregister = registerResourceDraftGuard(() => !!editor.value?.dirty)
let generation = 0
watch([() => props.kind, () => props.resourceId, carrier.identityScopeKey], () => { generation++; error.value = ''; saving.value = false })
function reload() {
  const attempt = generation
  const load = () => { if (attempt === generation && !saving.value) { error.value = ''; return editor.value?.load() } }
  if (!editor.value?.dirty) { void load(); return }
  Modal.confirm({ title: '重新加载并放弃未保存的业务权限配置？', onOk: load })
}
async function save() {
  if (!canEdit.value || saving.value || !editor.value?.readReady) return
  const attempt = generation, kind = props.kind, id = props.resourceId
  const current = kind === 'MENU' ? menu.capture('requirements:change') : carrier.capture(kind, 'requirements:change')
  error.value = ''
  try {
    const command = editor.value.change()
    if (!command) return
    saving.value = true
    if (kind === 'MENU') await replaceMenuRequirements(id, command)
    else await replaceCarrierRequirements(kind, id, command)
    if (attempt !== generation || !current() || !canRead.value) return
    await editor.value?.load()
    message.success('业务权限配置已保存'); emit('saved')
  } catch (failure) {
    if (attempt !== generation) return
    const status = (failure as { response?: { status?: number } })?.response?.status
    if (status === 409) editor.value?.rejectConflict()
    error.value = status === 428 ? '业务权限草稿已保留；完成二次验证后请再次手动保存。' : status === 409 ? '业务权限配置已变化，草稿已保留；请核对后重新加载。' : failure instanceof Error ? failure.message : '保存未成功，业务权限草稿已保留。'
  } finally { if (attempt === generation) saving.value = false }
}
function verificationCompleted() { void editor.value?.validateRead() }
window.addEventListener('tiny:operation-verification-completed', verificationCompleted)
const footerEditor = computed(() => ({ canEdit: canEdit.value, readReady: !!editor.value?.readReady && !!editor.value?.dirty, saving: saving.value, saveLabel: '保存业务权限', reload, save }))
defineExpose({ footerEditor })
onBeforeUnmount(() => { generation++; unregister(); window.removeEventListener('tiny:operation-verification-completed', verificationCompleted) })
</script>
<style scoped>.resource-business-permissions { display:flex; flex-direction:column; gap:16px; }.business-toolbar { display:flex; justify-content:flex-end; }</style>
