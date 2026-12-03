<template>
  <div class="edit-user-page">
    <a-card :title="props.mode === 'create' ? '新建用户' : props.mode === 'edit' ? '编辑用户' : '查看用户'" bordered>
      <p v-if="loadError" role="alert">{{ loadError }} <a-button type="link" @click="reload">重新读取</a-button></p>
      <p v-if="saveError" role="alert">{{ saveError }} <a-button type="link" @click="reload">放弃草稿并重新读取</a-button></p>
      <a-form v-if="props.mode === 'create' || controlledProfile" :model="form" :rules="rules" :label-col="{ span: 6 }" :wrapper-col="{ span: 16 }" @finish="throttledSubmit">
        <a-form-item v-if="form.id" label="ID">
          <a-input v-model:value="form.id" disabled />
        </a-form-item>
        <a-form-item label="用户名" :name="props.mode === 'create' ? 'username' : undefined" :required="props.mode === 'create'">
          <a-input v-model:value="form.username" :maxlength="50" :disabled="props.mode !== 'create'" />
        </a-form-item>
        <a-form-item label="用户编码" :name="props.mode === 'create' ? 'userCode' : undefined" :required="props.mode === 'create'">
          <a-input v-model:value="form.userCode" :maxlength="64" :disabled="props.mode !== 'create'" placeholder="用于编号规则等稳定业务标识" />
        </a-form-item>
        <a-form-item v-if="props.mode === 'create'" label="密码" name="password" :required="props.mode === 'create'">
          <a-input
            v-model:value="form.password"
            type="password"
            placeholder="请输入初始密码"
          />
        </a-form-item>
        <a-form-item
          v-if="showConfirmPassword"
          label="确认密码"
          name="confirmPassword"
          :required="props.mode === 'create' || (props.mode === 'edit' && Boolean(form.password))"
        >
          <a-input
            v-model:value="form.confirmPassword"
            type="password"
            :disabled="props.mode === 'view'"
            :placeholder="props.mode === 'edit' ? '请再次输入密码' : '请再次输入密码'"
          />
        </a-form-item>
        <a-form-item label="昵称" name="displayName" required>
          <a-input v-model:value="form.displayName" :disabled="props.mode === 'view'" />
        </a-form-item>
        <a-form-item label="邮箱" name="email">
          <a-input v-model:value="form.email" :disabled="props.mode === 'view'" placeholder="请输入邮箱" />
        </a-form-item>
        <a-form-item label="手机号" name="phone">
          <a-input v-model:value="form.phone" :disabled="props.mode === 'view'" placeholder="请输入手机号" />
        </a-form-item>
        <a-form-item v-if="canListOrganizations" label="组织/部门" name="unitIds">
          <a-select
            v-model:value="form.unitIds"
            mode="multiple"
            disabled
            :options="unitOptions"
            placeholder="请选择组织/部门归属"
            option-filter-prop="label"
            allow-clear
          />
        </a-form-item>
        <a-form-item v-if="canListOrganizations" label="主组织/部门" name="primaryUnitId">
          <a-select
            v-model:value="form.primaryUnitId"
            disabled
            :options="selectedUnitOptions"
            placeholder="请选择主组织/部门"
            allow-clear
          />
        </a-form-item>
        <a-form-item :wrapper-col="{ offset: 6, span: 16 }">
          <a-button v-if="props.mode !== 'view'" :disabled="Boolean(saveError)" :loading="props.saving" type="primary" html-type="submit">保存</a-button>
          <a-button style="margin-left: 8px" @click="throttledCancel">返回</a-button>
        </a-form-item>
      </a-form>
      <a-spin v-else-if="!loadError" />
    </a-card>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { Rule } from 'ant-design-vue/es/form'
import { getUserById } from '@tiny-platform/identity-ui/api/user'
import { readUserProfile, readUserProfileForEdit, identityContext, requireIdentityContext, type ProfileView } from '@tiny-platform/identity-ui/api/nativeIdentity'
import { getOrgList, listAccountAffiliations, type OrgUnit } from '@tiny-platform/tenant-ui/api/org'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { useThrottle } from '@tiny-platform/ui-infrastructure/utils/debounce'

type UserFormData = {
  id: string
  username: string
  userCode: string
  password: string
  confirmPassword: string
  displayName: string
  email: string
  phone: string
  unitIds: string[]
  primaryUnitId: string | undefined
}

type SelectOption = {
  label: string
  value: string
}

const props = defineProps({
  mode: {
    type: String as () => 'create' | 'edit' | 'view',
    default: 'view',
  },
  saving: Boolean,
  userData: {
    type: Object as () => Record<string, any> | null,
    default: () => null,
  },
})

const emit = defineEmits(['submit', 'cancel'])

function createDefaultForm(): UserFormData {
  return {
    id: '',
    username: '',
    userCode: '',
    password: '',
    confirmPassword: '',
    displayName: '',
    email: '',
    phone: '',
    unitIds: [],
    primaryUnitId: undefined,
  }
}

function normalizeUnitIds(unitIds: unknown): string[] {
  if (!Array.isArray(unitIds)) {
    return []
  }
  return Array.from(
    new Set(
      unitIds
        .map((unitId) => String(unitId))
        .filter((unitId) => /^[1-9][0-9]{0,18}$/.test(unitId) && BigInt(unitId) <= 9223372036854775807n),
    ),
  )
}

const { user } = useAuth()
const canListOrganizations = computed(() => props.mode !== 'edit' && user.value?.activeScopeType === 'TENANT' && runtimeAuthorities(user.value).includes('workforce:organization:list'))
const organizationContext = computed(() => JSON.stringify([user.value?.userId ?? user.value?.id, user.value?.activeTenantId, user.value?.activeScopeType, user.value?.activeScopeId, user.value?.permissionsVersion, runtimeAuthorities(user.value).sort()]))
const form = ref<UserFormData>(createDefaultForm())
const controlledProfile = ref<ProfileView | null>(null)
const loadError = ref('')
const saveError = ref('')
let loadGeneration = 0
const unitOptions = ref<SelectOption[]>([])

const selectedUnitOptions = computed(() =>
  unitOptions.value.filter((option) => form.value.unitIds.includes(option.value)),
)

const showConfirmPassword = computed(() => {
  if (props.mode === 'create') {
    return true
  }
  if (props.mode === 'edit') {
    return form.value.password.trim() !== ''
  }
  return false
})

const rules: Record<string, Rule[]> = {
  username: [
    { required: true, message: '请输入用户名' },
    { min: 3, max: 20, message: '用户名长度为3-20个字符' },
  ],
  userCode: [
    { required: true, message: '请输入用户编码' },
    { max: 64, message: '用户编码不能超过64个字符' },
    { pattern: /^[a-zA-Z0-9._-]+$/, message: '只能包含字母、数字、点、下划线和横线' },
  ],
  password: [
    {
      required: props.mode === 'create',
      message: '请输入密码',
    },
    {
      validator: (_rule: Rule, value: string) => {
        if (props.mode === 'edit' && !value) {
          return Promise.resolve()
        }
        if (props.mode === 'create' && !value) {
          return Promise.reject('请输入密码')
        }
        if (value && (value.length < 6 || value.length > 20)) {
          return Promise.reject('密码长度为6-20个字符')
        }
        return Promise.resolve()
      },
    },
  ],
  confirmPassword: [
    {
      validator: (_rule: Rule, value: string) => {
        if (!showConfirmPassword.value) {
          return Promise.resolve()
        }
        if (!value) {
          return Promise.reject('请确认密码')
        }
        if (value !== form.value.password) {
          return Promise.reject('两次输入的密码不一致')
        }
        return Promise.resolve()
      },
    },
  ],
  displayName: [{ required: true, message: '请输入昵称' }],
  email: [{ type: 'email', message: '邮箱格式不正确' }],
  phone: [{ pattern: /^(1[3-9]\d{9})?$/, message: '手机号格式不正确' }],
  primaryUnitId: [
    {
      validator: (_rule: Rule, value: number | undefined) => {
        if (form.value.unitIds.length === 0) {
          return Promise.resolve()
        }
        if (!value) {
          return Promise.reject('请选择主组织/部门')
        }
        if (!form.value.unitIds.includes(String(value))) {
          return Promise.reject('主组织/部门必须属于已选归属')
        }
        return Promise.resolve()
      },
    },
  ],
}

function resetForm() {
  Object.assign(form.value, createDefaultForm())
}

function applyBaseUserData(userData: Record<string, any> | null) {
  resetForm()
  if (!userData) {
    return
  }
  Object.assign(form.value, {
    id: userData.id ? String(userData.id) : '',
    username: userData.username ?? '',
    userCode: userData.userCode ?? (props.mode === 'create' ? userData.username : '') ?? '',
    displayName: userData.displayName ?? '',
    email: userData.email ?? '',
    phone: userData.phone ?? '',
    unitIds: normalizeUnitIds(userData.unitIds),
    primaryUnitId: userData.primaryUnitId ? String(userData.primaryUnitId) : undefined,
  })
}

async function loadUnitOptions() {
  if (!canListOrganizations.value) return
  const captured = organizationContext.value
  const units = await getOrgList()
  if (captured !== organizationContext.value) return
  unitOptions.value = (units || [])
    .filter((unit: OrgUnit) => unit.status === 'ACTIVE')
    .map((unit: OrgUnit) => ({
      label: `${unit.name} (${unit.unitType})`,
      value: unit.id,
    }))
}

async function loadUserDetail(userId: string, generation: number) {
  const captured = identityContext(user.value)
  const edit = props.mode === 'edit'
  const [detail, profile] = edit
    ? [null, await readUserProfileForEdit(userId)] as const
    : await Promise.all([getUserById(userId), readUserProfile(userId)])
  if (generation !== loadGeneration) return
  requireIdentityContext(profile, captured)
  requireIdentityContext(profile, identityContext(user.value))
  if (profile.userId !== userId) throw new Error('用户资料与当前用户不匹配')
  if (detail) Object.assign(form.value, { username: detail.username, userCode: detail.userCode })
  Object.assign(form.value, { displayName: profile.profile.displayName ?? '',
    email: profile.profile.email ?? '', phone: profile.profile.phone ?? '' })
  controlledProfile.value = profile
}

async function loadUserUnits(userId: string, generation: number) {
  if (!canListOrganizations.value || !runtimeAuthorities(user.value).includes('workforce:affiliation:read')) return
  const memberships = await listAccountAffiliations(userId)
  if (generation !== loadGeneration) return
  const active = memberships.filter(membership => membership.status === 'ACTIVE')
  form.value.unitIds = normalizeUnitIds(active.map(membership => membership.unitId))
  form.value.primaryUnitId = active.find(membership => membership.administrativePrimary)?.unitId
}

async function reload() {
  const generation = ++loadGeneration
  controlledProfile.value = null
  loadError.value = ''
  saveError.value = ''
  applyBaseUserData(props.userData)
  if (props.mode === 'create') return
  const userId = String(props.userData?.id ?? '')
  try {
    if (!/^[1-9]\d*$/.test(userId)) throw new Error('用户标识无效')
    await loadUserDetail(userId, generation)
    if (generation === loadGeneration && props.mode === 'view') await loadUserUnits(userId, generation)
  } catch (error) {
    if (generation !== loadGeneration) return
    controlledProfile.value = null
    loadError.value = (error as Error)?.message || '读取用户资料失败'
  }
}

watch([() => props.userData, () => props.mode, organizationContext], reload, { immediate: true, flush: 'sync' })

watch(
  () => form.value.unitIds,
  (unitIds) => {
    const normalized = normalizeUnitIds(unitIds)
    if (normalized.length !== unitIds.length || normalized.some((unitId, index) => unitId !== unitIds[index])) {
      form.value.unitIds = normalized
      return
    }
    if (form.value.primaryUnitId && !normalized.includes(form.value.primaryUnitId)) {
      form.value.primaryUnitId = undefined
    }
  },
  { deep: true },
)

watch(organizationContext, () => { unitOptions.value = []; void loadUnitOptions().catch(() => { unitOptions.value = [] }) }, { immediate: true })

function rejectSave(status?: number) {
  if (status === 403) saveError.value = '当前无权保存该用户资料。'
  if (status === 409) saveError.value = '资料或授权已变更，当前草稿已保留。'
}
defineExpose({ rejectSave })

async function onSubmit() {
  if (props.saving || saveError.value) return
  const context = identityContext(user.value)
  const profile = { displayName: form.value.displayName, email: form.value.email, phone: form.value.phone }
  if (props.mode === 'create') {
    emit('submit', { context, command: { commandId: crypto.randomUUID(), username: form.value.username,
      userCode: form.value.userCode, profile, initialPassword: form.value.password } })
  } else if (props.mode === 'edit') {
    const original = controlledProfile.value
    if (!original) return
    requireIdentityContext(original, context)
    emit('submit', { id: original.userId, context, command: { commandId: crypto.randomUUID(),
      expectedRevision: original.revision, profile } })
  }
}

function onCancel() {
  emit('cancel')
}

const throttledSubmit = useThrottle(onSubmit, 1000)
const throttledCancel = useThrottle(onCancel, 500)

</script>

<style scoped>
.edit-user-page {
  padding: 0;
  height: 100%;
  background: #fff;
}
</style>
