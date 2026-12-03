<template>
  <div class="content-container"><div class="content-card">
    <h3>授权条件</h3>
    <p>按角色和权限查看独立授权条件。读取与修改分别授权，每次保存校验当前条件版本。</p>
    <a-alert v-if="!canRead" type="warning" message="需要授权条件读取权限" />
    <a-form v-else layout="inline" @finish="readCondition">
      <a-form-item label="角色 ID"><a-input v-model:value="roleId" /></a-form-item>
      <a-form-item label="权限 ID"><a-input v-model:value="permissionId" /></a-form-item>
      <a-form-item><a-button html-type="submit" :loading="loading">读取</a-button></a-form-item>
    </a-form>
    <template v-if="current">
      <p>条件版本：{{ current.revision }}</p>
      <a-textarea v-model:value="document" :readonly="!canWrite" :rows="14" aria-label="授权条件文档" />
      <p>可用属性：{{ current.attributes.map(item => `${item.namespace}.${item.name} (${item.type})`).join('、') }}</p>
      <a-button v-if="canWrite" type="primary" :loading="saving" @click="saveCondition">保存条件</a-button>
    </template>
  </div></div>
</template>
<script setup lang="ts">
import { ref, computed, watch } from 'vue'
import { message } from 'ant-design-vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { getGrantCondition, writeGrantConditions, type GrantConditionView } from '@tiny-platform/access-control-ui/api/role'
const { user } = useAuth()
const canRead = computed(() => runtimeAuthorities(user.value).includes('access:grant-condition:view'))
const canWrite = computed(() => runtimeAuthorities(user.value).includes('access:grant-condition:write'))
const context = computed(() => JSON.stringify([user.value?.id,user.value?.userId,user.value?.activeScopeType,user.value?.activeScopeId,user.value?.permissionsVersion]))
const roleId = ref(''), permissionId = ref(''), document = ref(''), current = ref<GrantConditionView|null>(null), loading = ref(false), saving = ref(false)
let generation = 0, intent: { payload: string; commandId: string } | null = null
function invalidate() { generation++; current.value=null; document.value=''; intent=null; loading.value=false; saving.value=false }
watch([context,roleId,permissionId],invalidate)
async function readCondition() {
  if (!canRead.value) return
  const captured = context.value, role = roleId.value, permission = permissionId.value, request = ++generation
  loading.value = true; current.value = null
  try { const response = await getGrantCondition(role,permission); if (request !== generation || captured !== context.value || !canRead.value) return; current.value=response; document.value=response.conditionDocument ?? ''; intent=null }
  catch (error: any) { if (request===generation) message.error(error?.message ?? '读取失败') }
  finally { if (request===generation) loading.value=false }
}
async function saveCondition() {
  if (!current.value || !canWrite.value || saving.value) return
  const captured=context.value, request=generation, role=roleId.value, permission=permissionId.value, revision=current.value.revision
  try { const parsed = JSON.parse(document.value); if (!parsed || typeof parsed!=='object' || Array.isArray(parsed)) throw new Error('条件必须为对象'); const payload=JSON.stringify([role,permission,revision,document.value]); if (intent?.payload!==payload) intent={payload,commandId:crypto.randomUUID()}; saving.value=true
    await writeGrantConditions(role,{ commandId:intent.commandId,additions:[{permissionId:permission,expectedRevision:revision,conditionDocument:document.value}],removePermissionIds:[] })
    if (request!==generation || captured!==context.value) return; message.success('条件已保存'); await readCondition()
  } catch(error:any) { if(request===generation) message.error(error?.message ?? '保存失败') }
  finally { if(request===generation) saving.value=false }
}
</script>
