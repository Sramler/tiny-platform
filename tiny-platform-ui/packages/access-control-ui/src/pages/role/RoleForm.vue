<template>
  <a-form
    :model="form"
    :rules="rules"
    ref="formRef"
    layout="horizontal"
    :label-col="{ span: 6 }"
    :wrapper-col="{ span: 16 }"
  >
    <a-alert v-if="mode === 'create'" type="info" show-icon message="新角色不包含展示入口、业务权限或成员。创建后请通过“展示与业务授权”配置。" style="margin-bottom: 16px" />
    <a-form-item label="角色名" name="name" required>
      <a-input v-model:value="form.name" placeholder="请输入角色名" />
    </a-form-item>
    <a-form-item label="角色标识" name="code" required>
      <a-input v-model:value="form.code" :disabled="!!form.id" placeholder="请输入角色标识，如：ROLE_ADMIN" />
    </a-form-item>
    <a-form-item label="描述" name="description">
      <a-input v-model:value="form.description" placeholder="请输入描述" />
    </a-form-item>
    <a-form-item label="是否内置" name="builtin">
      <a-switch v-model:checked="form.builtin" />
    </a-form-item>
    <a-form-item label="是否启用" name="enabled">
      <a-switch v-model:checked="form.enabled" />
    </a-form-item>
    <a-form-item :wrapper-col="{ offset: 6, span: 16 }">
      <a-button @click="onCancel">取消</a-button>
      <a-button type="primary" style="margin-left:8px;" @click="onSubmit">保存</a-button>
    </a-form-item>
  </a-form>
</template>
<script setup lang="ts">
import { ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import type { FormInstance } from 'ant-design-vue'
import type { Rule } from 'ant-design-vue/es/form'

interface RoleFormModel {
  id: string
  name: string
  code: string
  description: string
  builtin: boolean
  enabled: boolean
}

// 定义props
const props = defineProps<{
  mode: 'create' | 'edit', // 表单模式
  roleData?: Partial<RoleFormModel> | null // 角色数据
}>()
// 定义emit
const emit = defineEmits(['submit', 'cancel'])
// 表单数据
const form = ref<RoleFormModel>({
  id: '',
  name: '',
  code: '',
  description: '',
  builtin: false,
  enabled: true
})
// 校验规则
const rules: Record<string, Rule[]> = {
  name: [
    { required: true, message: '角色名不能为空', trigger: 'blur' },
    { min: 2, max: 50, message: '长度2-50字符', trigger: 'blur' }
  ],
  code: [
    { required: true, message: '角色标识不能为空', trigger: 'blur' },
    { min: 2, max: 50, message: '长度2-50字符', trigger: 'blur' },
    { pattern: /^[A-Z][A-Z0-9_]{1,49}$/, message: '角色标识须以大写字母开头，后续可使用大写字母、数字和下划线', trigger: 'blur' }
  ],
  description: [
    { max: 100, message: '描述最多100字符', trigger: 'blur' }
  ]
}
// 表单ref
const formRef = ref<FormInstance>()
// 监听props变化，回填数据
watch(() => props.roleData, (val) => {
  if (val) {
    form.value = {
      id: val.id ?? '',
      name: val.name ?? '',
      code: val.code ?? '',
      description: val.description ?? '',
      builtin: Boolean(val.builtin),
      enabled: val.enabled ?? true,
    }
  } else {
    form.value = { id: '', name: '', code: '', description: '', builtin: false, enabled: true }
  }
}, { immediate: true })

function onSubmit() {

  if (!formRef.value) {
    message.error('表单实例未准备好，请稍后重试');
    console.error('formRef.value is null or undefined. Cannot validate form.');
    return;
  }

  formRef.value.validate()
    .then(() => {
      const submitData = {
        ...form.value,
      }
      emit('submit', submitData)
    })
    .catch((errorInfo: any) => {
      console.error('表单验证失败:', errorInfo); // 日志4: 验证失败
      message.warning('请检查表单，有必填项未填写或格式不正确');
    });
}

function onCancel() { emit('cancel') }
</script>
