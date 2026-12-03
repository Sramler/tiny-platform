<template>
  <a-modal
    :open="open"
    :title="mode === 'create' ? '新建组织' : '编辑组织'"
    :confirm-loading="submitting"
    @ok="onSubmit"
    @cancel="onCancel"
    :destroy-on-close="true"
    width="560px"
  >
    <a-form
      :model="form"
      :rules="rules"
      ref="formRef"
      layout="horizontal"
      :label-col="{ span: 6 }"
      :wrapper-col="{ span: 16 }"
      style="margin-top: 16px;"
    >
      <a-form-item label="上级组织" name="parentId">
        <a-tree-select
          v-model:value="form.parentId"
          :tree-data="treeData"
          :field-names="{ label: 'name', value: 'id', children: 'children' }"
          placeholder="请选择上级组织（留空为顶级）"
          allow-clear
          tree-default-expand-all
        />
      </a-form-item>
      <a-form-item label="组织编码" name="code">
        <a-input v-model:value="form.code" placeholder="请输入组织编码" :disabled="mode === 'edit'" />
      </a-form-item>
      <a-form-item label="组织名称" name="name">
        <a-input v-model:value="form.name" placeholder="请输入组织名称" />
      </a-form-item>
      <a-form-item label="组织类型" name="unitType">
        <a-select :disabled="mode === 'edit'" v-model:value="form.unitType" placeholder="请选择组织类型">
          <a-select-option value="ORG">组织</a-select-option>
          <a-select-option value="DEPT">部门</a-select-option>
        </a-select>
      </a-form-item>
      <a-form-item label="排序" name="sortOrder">
        <a-input-number v-model:value="form.sortOrder" :min="0" placeholder="排序号" style="width: 100%;" />
      </a-form-item>
      <a-form-item v-if="mode === 'edit'" label="状态" name="status">
        <a-select v-model:value="form.status" placeholder="请选择状态">
          <a-select-option value="ACTIVE">启用</a-select-option>
          <a-select-option value="DISABLED">禁用</a-select-option>
        </a-select>
      </a-form-item>
    </a-form>
  </a-modal>
</template>

<script setup lang="ts">
import { ref, computed, watch, onBeforeUnmount } from 'vue'
import { message } from 'ant-design-vue'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { getOrganizationDefinition, createOrg, updateOrg, type OrgUnit, type OrganizationDefinition } from '@tiny-platform/tenant-ui/api/org'
interface Props { open: boolean; mode: 'create'|'edit'; orgData?: Partial<OrgUnit>|null; treeData: OrgUnit[] }
const props=withDefaults(defineProps<Props>(),{orgData:null})
const emit=defineEmits<{(e:'update:open',value:boolean):void;(e:'success'):void}>()
const { user }=useAuth()
const context=computed(()=>JSON.stringify([user.value?.userId,user.value?.id,user.value?.activeScopeType,user.value?.activeScopeId,user.value?.permissionsVersion,runtimeAuthorities(user.value)]))
const formRef=ref(),submitting=ref(false),ready=ref(false)
const form=ref<OrganizationDefinition>({parentId:null,code:'',name:'',unitType:'DEPT',sortOrder:0,status:'ACTIVE'})
const rules={code:[{required:true,message:'组织编码不能为空'}],name:[{required:true,message:'组织名称不能为空'}],unitType:[{required:true,message:'请选择组织类型'}]}
let generation=0,disposed=false,revision='ABSENT',intent:{payload:string;commandId:string}|null=null
onBeforeUnmount(()=>{disposed=true;generation++})
watch([()=>props.open,()=>props.orgData?.id,()=>props.mode,context],async()=>{
  const request=++generation; ready.value=false; submitting.value=false; intent=null; revision='ABSENT'
  if(!props.open)return
  if(props.mode==='create'){form.value={parentId:props.orgData?.parentId??null,code:'',name:'',unitType:'DEPT',sortOrder:0,status:'ACTIVE'};ready.value=true;return}
  if(!props.orgData?.id || !runtimeAuthorities(user.value).includes('workforce:organization-definition:read'))return
  try{const view=await getOrganizationDefinition(props.orgData.id);if(disposed||request!==generation)return;form.value={...view.definition};revision=view.revision;ready.value=true}
  catch(error:any){if(request===generation)message.error(error?.message??'读取组织定义失败')}
},{immediate:true})
function onCancel(){emit('update:open',false)}
async function onSubmit(){
  if(!ready.value||submitting.value||disposed||!props.open)return
  try{await formRef.value?.validate()}catch{message.warning('请检查表单');return}
  if(disposed||!props.open||!ready.value)return
  const captured=context.value,request=generation,id=props.orgData?.id,mode=props.mode
  const action=mode==='edit'?'workforce:organization:edit':'workforce:organization:create'
  if(user.value?.activeScopeType!=='TENANT'||!runtimeAuthorities(user.value).includes(action))return
  const definition:OrganizationDefinition={...form.value,parentId:form.value.parentId??null,sortOrder:form.value.sortOrder??0}
  const payload=JSON.stringify([mode,id,revision,definition]);if(intent?.payload!==payload)intent={payload,commandId:crypto.randomUUID()}
  submitting.value=true
  try{const command={commandId:intent.commandId,expectedRevision:revision,definition};if(mode==='edit'&&id)await updateOrg(id,command);else await createOrg(command)
    if(disposed||request!==generation||captured!==context.value)return;message.success('保存成功');emit('update:open',false);emit('success')
  }catch(error:any){if(request===generation)message.error(error?.message??'保存失败')}
  finally{if(request===generation)submitting.value=false}
}
</script>
