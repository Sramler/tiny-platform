<template>
  <a-drawer :open="open" :title="title" placement="right" width="100%" :closable="!busy" :mask-closable="!busy" :keyboard="!busy"
    :get-container="false" :root-style="{ position: 'absolute' }" :body-style="{ display: 'flex', flexDirection: 'column', minHeight: 0, overflow: 'hidden' }" @close="requestClose">
    <div class="authorization-section-bar">
      <a-radio-group v-model:value="section" :disabled="busy">
        <a-radio-button value="navigation">功能权限</a-radio-button>
        <a-radio-button value="data">数据权限</a-radio-button>
      </a-radio-group>
      <div v-show="section === 'navigation'" ref="toolbar" />
    </div>
    <NavigationGrantEditor v-if="open" ref="editor" :role-id="roleId" :writable="writable" :section="section" :toolbar-target="toolbar" @section="section = $event" />
    <template #footer>
      <a-space>
        <a-button :disabled="busy || editor?.loading" @click="requestReload">重新读取</a-button>
        <a-button type="primary" :loading="busy" :disabled="!editor?.saveReady" @click="editor?.save()">保存本次授权</a-button>
        <span v-if="editor?.saveBlockedReason" role="status">{{ editor.saveBlockedReason }}</span>
      </a-space>
    </template>
  </a-drawer>
</template>
<script setup lang="ts">
import { computed, ref } from 'vue'
import { Modal } from 'ant-design-vue'
import NavigationGrantEditor from './NavigationGrantEditor.vue'
const props = withDefaults(defineProps<{ open: boolean; roleId: string | number; writable?: boolean; title?: string }>(), { writable: true, title: '角色授权' })
const emit = defineEmits<{ 'update:open': [boolean] }>()
const editor = ref<InstanceType<typeof NavigationGrantEditor>>()
const toolbar = ref<HTMLElement>()
const section = ref<'navigation' | 'data'>('navigation')
const busy = computed(() => !!editor.value?.saving)
function confirmDiscard(action: () => void) {
  if (busy.value || !props.open) return
  const current = editor.value
  if (!current?.changed) { action(); return }
  const roleId = props.roleId
  const epoch = current.editorEpoch
  Modal.confirm({
    title: '放弃尚未保存的授权变更？',
    content: '本次功能授权与数据范围的草稿将一并放弃。',
    okText: '放弃更改',
    cancelText: '继续编辑',
    onOk: () => {
      if (props.open && props.roleId === roleId && editor.value === current
        && current.editorEpoch === epoch && !busy.value) action()
    },
  })
}
function requestClose() { confirmDiscard(() => emit('update:open', false)) }
function requestReload() { confirmDiscard(() => { void editor.value?.load() }) }
</script>
<style scoped>
.authorization-section-bar { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 12px; flex-shrink: 0; }
</style>
