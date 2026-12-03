<template>
  <div class="setting-page">
    <a-card title="个人设置" :bordered="false">
      <a-tabs v-model:activeKey="activeKey" destroy-inactive-tab-pane>
        <!-- 基本信息 -->
        <a-tab-pane key="basic" tab="基本信息">
          <a-form
            :model="basicForm"
            :rules="basicRules"
            :label-col="{ span: 4 }"
            :wrapper-col="{ span: 16 }"
            @finish="handleBasicSubmit"
          >
            <a-form-item label="头像" name="avatar">
              <div class="avatar-upload-section">
                <a-upload
                  :disabled="avatarLoading || !controlledAvatar"
                  :before-upload="beforeAvatarUpload"
                  :custom-request="handleAvatarUpload"
                  :show-upload-list="false"
                  accept="image/png,image/jpeg,image/jpg,image/webp"
                >
                  <a-avatar 
                    :size="80" 
                    class="user-avatar" 
                    :src="avatarUrl" 
                    :style="avatarStyle"
                    @error="handleAvatarError"
                  >
                    <template #icon>
                      <UserOutlined />
                    </template>
                  </a-avatar>
                </a-upload>
                <div class="avatar-upload-tips">
                  <div class="upload-tip">点击头像上传</div>
                  <div class="upload-hint">支持 PNG、JPEG、WebP 格式，文件大小不超过 1MB</div>
                  <a-popconfirm v-if="controlledAvatar?.present" title="确认删除本人头像？" :disabled="avatarLoading" @confirm="handleAvatarDelete">
                    <a-button danger :loading="avatarLoading">删除头像</a-button>
                  </a-popconfirm>
                </div>
              </div>
            </a-form-item>
            <a-form-item label="用户名" name="username">
              <a-input v-model:value="basicForm.username" disabled />
              <div class="form-help-text">用户名不可修改</div>
            </a-form-item>
            <a-form-item label="昵称" name="nickname">
              <a-input v-model:value="basicForm.nickname" placeholder="请输入昵称" />
            </a-form-item>
            <a-form-item label="邮箱" name="email">
              <a-input v-model:value="basicForm.email" placeholder="请输入邮箱" />
            </a-form-item>
            <a-form-item label="手机号" name="phone">
              <a-input v-model:value="basicForm.phone" placeholder="请输入手机号" />
            </a-form-item>
            <a-form-item :wrapper-col="{ offset: 4, span: 16 }">
              <a-button type="primary" html-type="submit" :loading="basicLoading">
                保存
              </a-button>
              <a-button style="margin-left: 8px" @click="resetBasicForm">
                重置
              </a-button>
            </a-form-item>
          </a-form>
        </a-tab-pane>

        <!-- 修改密码 -->
        <a-tab-pane key="password" tab="修改密码">
          <a-spin v-if="passwordStateLoading" tip="正在读取改密权限" />
          <a-space v-else-if="!controlledCredential" direction="vertical">
            <a-alert type="warning" show-icon :message="passwordStateError" />
            <a-button @click="loadPasswordState">重新读取</a-button>
          </a-space>
          <a-alert v-else-if="!controlledCredential.canChangePassword" type="info" show-icon
            message="当前身份在此作用域无法修改账号密码" />
          <a-form v-else
            :model="passwordForm"
            :rules="passwordRules"
            :label-col="{ span: 4 }"
            :wrapper-col="{ span: 16 }"
            @finish="handlePasswordSubmit"
          >
            <a-form-item label="原密码" name="oldPassword">
              <a-input-password v-model:value="passwordForm.oldPassword" placeholder="请输入原密码" />
            </a-form-item>
            <a-form-item label="新密码" name="newPassword" :extra="passwordRequirements">
              <a-input-password v-model:value="passwordForm.newPassword" placeholder="请输入新密码" />
            </a-form-item>
            <a-form-item label="确认密码" name="confirmPassword">
              <a-input-password v-model:value="passwordForm.confirmPassword" placeholder="请再次输入新密码" />
            </a-form-item>
            <a-form-item v-if="controlledCredential?.sharedAcrossScopes" :wrapper-col="{ offset: 4, span: 16 }">
              <a-checkbox v-model:checked="passwordForm.confirmAccountChange">确认修改账号密码，并使该账号的所有会话失效</a-checkbox>
            </a-form-item>
            <a-form-item :wrapper-col="{ offset: 4, span: 16 }">
              <a-button type="primary" html-type="submit" :disabled="!passwordForm.confirmAccountChange" :loading="passwordLoading">
                修改密码
              </a-button>
              <a-button style="margin-left: 8px" @click="resetPasswordForm">
                重置
              </a-button>
            </a-form-item>
          </a-form>
        </a-tab-pane>

        <!-- 安全设置 -->
        <a-tab-pane key="security" tab="安全设置">
          <a-space direction="vertical" size="large" style="width: 100%">
            <a-card title="两步验证" size="small">
              <a-space direction="vertical" style="width: 100%">
                <div v-if="securityLoading">
                  <a-spin tip="加载中..." />
                </div>
                <div v-else-if="!controlledTotp">
                  <a-alert type="warning" show-icon :message="securityError || '尚未读取两步验证状态'" description="读取成功后才会显示绑定或解绑操作。" />
                  <a-button style="margin-top: 16px" @click="loadSecurityStatus">重新读取状态</a-button>
                </div>
                <div v-else-if="totpActivated">
                  <a-alert
                    message="两步验证已开启"
                    description="您的账户已启用两步验证，可以提供额外的安全保障。"
                    type="success"
                    show-icon
                    style="margin-bottom: 16px"
                  />
                  <a-space>
                    <a-button type="primary" danger @click="showUnbindModal">
                      解绑两步验证
                    </a-button>
                  </a-space>
                </div>
                <div v-else-if="totpPendingActivation">
                  <a-alert
                    message="两步验证待完成激活"
                    description="系统已生成验证器配置，请继续完成验证后正式启用两步验证。"
                    type="warning"
                    show-icon
                    style="margin-bottom: 16px"
                  />
                  <a-space>
                    <a-button type="primary" @click="handleBindTotp">
                      继续绑定两步验证
                    </a-button>
                  </a-space>
                </div>
                <div v-else>
                  <p>两步验证可以为您的账户提供额外的安全保护。</p>
                  <a-button type="primary" @click="handleBindTotp" style="margin-top: 16px">
                    绑定两步验证
                  </a-button>
                </div>
              </a-space>
            </a-card>

            <a-card title="活跃会话" size="small">
              <a-space direction="vertical" style="width: 100%">
                <div class="session-toolbar">
                  <span class="session-toolbar-text">查看当前账号在当前作用域内的服务端活跃会话，并可强制下线其他设备。</span>
                  <a-button
                    danger
                    :disabled="!hasOtherSessions"
                    :loading="revokeOthersLoading"
                    @click="handleRevokeOtherSessions"
                  >
                    下线其他会话
                  </a-button>
                </div>

                <div v-if="sessionLoading">
                  <a-spin tip="加载活跃会话中..." />
                </div>
                <a-alert v-else-if="sessionError" type="warning" :message="sessionError" show-icon />
                <a-empty v-else-if="activeSessions.length === 0" description="暂无活跃会话" />
                <div v-else class="session-list">
                  <div
                    v-for="session in activeSessions"
                    :key="session.sessionId"
                    class="session-item"
                  >
                    <div class="session-main">
                      <div class="session-title-row">
                        <span class="session-title">{{ session.current ? '当前会话' : '活跃会话' }}</span>
                        <a-tag v-if="session.current" color="blue">当前</a-tag>
                        <a-tag v-if="session.authenticationFactor" color="green">{{ session.authenticationFactor }}</a-tag>
                      </div>
                      <div class="session-meta">IP：{{ session.ipAddress || '-' }}</div>
                      <div class="session-meta">设备：{{ session.userAgent || '-' }}</div>
                      <div class="session-meta">最近活动：{{ formatDateTime(session.lastSeenAt) }}</div>
                      <div class="session-meta">预计过期：{{ formatDateTime(session.expiresAt) }}</div>
                    </div>
                    <div class="session-actions">
                      <a-tag v-if="session.current" color="green">当前设备</a-tag>
                      <a-button
                        v-else
                        danger
                        size="small"
                        :loading="sessionRevokingId === session.sessionId"
                        @click="handleRevokeSession(session.sessionId)"
                      >
                        强制下线
                      </a-button>
                    </div>
                  </div>
                </div>
              </a-space>
            </a-card>
          </a-space>
        </a-tab-pane>
      </a-tabs>
    </a-card>

    <!-- 解绑两步验证模态框 -->
    <a-modal
      v-model:open="unbindModalVisible"
      title="解绑两步验证"
      :confirm-loading="unbindLoading"
      @ok="handleUnbindSubmit"
      @cancel="resetUnbindForm"
    >
      <a-alert v-if="unbindError" :message="unbindError" type="error" show-icon style="margin-bottom: 16px" />
      <a-alert
        message="警告"
        description="解绑两步验证会降低账户安全性，请确认此操作。"
        type="warning"
        show-icon
        style="margin-bottom: 16px"
      />
      <a-form
        :model="unbindForm"
        :rules="unbindRules"
        :label-col="{ span: 6 }"
        :wrapper-col="{ span: 18 }"
        ref="unbindFormRef"
      >
        <p>此操作需要近期真实密码与动态验证码认证；凭据撤销后须重新登录。</p>
        <a-checkbox v-model:checked="unbindForm.confirmAccountRevocation">
          确认关闭此账号的两步验证，并退出此账号的所有登录会话
        </a-checkbox>
      </a-form>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
import { isOperationVerificationRequired } from '@tiny-platform/ui-infrastructure/utils/operationVerification'
import { ref, reactive, onMounted, onBeforeUnmount, computed, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { UserOutlined } from '@ant-design/icons-vue'
import type { Rule } from 'ant-design-vue/es/form'
import type { FormInstance } from 'ant-design-vue'
import type { UploadRequestOption } from 'ant-design-vue/es/vc-upload/interface'
import { message } from 'ant-design-vue'
import {
  getSecuritySessions,
  revokeOtherSecuritySessions,
  revokeSecuritySession,
  type UserSessionRecord,
} from '@tiny-platform/identity-ui/api/security'
import { readOwnAvatar, uploadOwnAvatar, deleteOwnAvatar, type ScopedAvatar } from '@tiny-platform/identity-ui/api/scopedAvatar'
import { getCurrentUser } from '@tiny-platform/identity-ui/api/user'
import { readSelfProfile, writeSelfProfile, readSelfCredential, changeSelfPassword, identityContext, requireIdentityContext, type ProfileView, type SelfPasswordView, readSelfTotp, revokeSelfTotp, type TotpView } from '@tiny-platform/identity-ui/api/nativeIdentity'
import { useAuth, resetSessionPrincipal } from '@tiny-platform/ui-infrastructure/auth/auth'
import { generateAvatarStyleObject } from '@tiny-platform/ui-infrastructure/utils/avatar'
import { getActiveTenantId, resolveActiveTenantQueryValue, withActiveTenantQuery } from '@tiny-platform/ui-infrastructure/utils/tenant'
import { fetchWithCorrelationId } from '@tiny-platform/ui-infrastructure/utils/correlationId'

// 路由
const route = useRoute()
const router = useRouter()
const auth = useAuth()
const controlledProfile = ref<ProfileView | null>(null)
const controlledCredential = ref<SelfPasswordView | null>(null)
const passwordStateLoading = ref(false)
const passwordStateError = ref('')
let passwordReadGeneration = 0
const controlledTotp = ref<TotpView | null>(null)

const buildNavigationQuery = () =>
  withActiveTenantQuery({}, resolveActiveTenantQueryValue(route.query) ?? getActiveTenantId())

// 当前激活的标签页
const activeKey = ref('basic')

// 基本信息表单
const basicForm = reactive({
  id: '',
  username: '',
  nickname: '',
  email: '',
  phone: ''
})

// 基本信息表单验证规则
const basicRules: Record<string, Rule[]> = {
  nickname: [
    { required: true, message: '请输入昵称' },
    { max: 50, message: '昵称长度不能超过50个字符' }
  ],
  email: [
    {
      validator: (_rule: unknown, value: string) => {
        if (!value || value.trim() === '') {
          return Promise.resolve() // 允许为空
        }
        const emailRegex = /^[^\s@]+@[^\s@]+\.[^\s@]+$/
        if (!emailRegex.test(value)) {
          return Promise.reject('请输入正确的邮箱地址')
        }
        if (value.length > 100) {
          return Promise.reject('邮箱长度不能超过100个字符')
        }
        return Promise.resolve()
      }
    }
  ],
  phone: [
    {
      validator: (_rule: unknown, value: string) => {
        if (!value || value.trim() === '') {
          return Promise.resolve() // 允许为空
        }
        const phoneRegex = /^1[3-9]\d{9}$/
        if (!phoneRegex.test(value)) {
          return Promise.reject('请输入正确的手机号（11位数字，以1开头）')
        }
        if (value.length > 20) {
          return Promise.reject('手机号长度不能超过20个字符')
        }
        return Promise.resolve()
      }
    }
  ]
}

// 基本信息加载状态
const basicLoading = ref(false)

// 头像相关
const avatarUrl = ref<string>('')
const avatarLoading = ref(false)

// 密码表单
const passwordForm = reactive({
  oldPassword: '',
  newPassword: '',
  confirmPassword: '',
  confirmAccountChange: false
})

const passwordRequirements = computed(() => {
  const rules = controlledCredential.value?.newPasswordRules
  return rules ? `至少 ${rules.minLength} 个字符，UTF-8 编码最多 ${rules.maxUtf8Bytes} 字节，不能包含控制字符。` : ''
})
function validOldPassword(value: string) {
  return typeof value === 'string' && value.length > 0 && value.length <= 1024 && !/\p{Cc}/u.test(value)
}
function validNewPassword(value: string) {
  const rules = controlledCredential.value?.newPasswordRules
  return !!rules && typeof value === 'string' && value.length >= rules.minLength
    && new TextEncoder().encode(value).length <= rules.maxUtf8Bytes && !/\p{Cc}/u.test(value)
}

// 密码表单验证规则
const passwordRules: Record<string, Rule[]> = {
  oldPassword: [
    { required: true, message: '请输入原密码' },
    { validator: async (_rule, value) => { if (value && !validOldPassword(value)) throw new Error('原密码包含无效字符或过长') } }
  ],
  newPassword: [
    { required: true, message: '请输入新密码' },
    { validator: async (_rule, value) => { if (value && !validNewPassword(value)) throw new Error(passwordRequirements.value) } }
  ],
  confirmPassword: [
    { required: true, message: '请确认新密码' },
    {
      validator: (_rule: unknown, value: string) => {
        if (!value) {
          return Promise.reject('请确认新密码')
        }
        if (value !== passwordForm.newPassword) {
          return Promise.reject('两次输入的密码不一致')
        }
        return Promise.resolve()
      }
    }
  ]
}

// 密码修改加载状态
const passwordLoading = ref(false)

// TOTP 安全状态
const totpBound = ref(false)
const totpActivated = ref(false)
const securityLoading = ref(false)
const securityError = ref('')
let securityReadGeneration = 0
const sessionLoading = ref(false)
const sessionError = ref('')
let sessionReadGeneration = 0
const revokeOthersLoading = ref(false)
const sessionRevokingId = ref<string | null>(null)
const activeSessions = ref<UserSessionRecord[]>([])

// 解绑模态框状态
const unbindModalVisible = ref(false)
const unbindLoading = ref(false)
const unbindError = ref('')
const unbindFormRef = ref<FormInstance>()

// 解绑表单
const unbindForm = reactive({ confirmAccountRevocation: false })
const unbindRules: Record<string, Rule[]> = {}

const hasOtherSessions = computed(() => activeSessions.value.some((session) => !session.current))
const totpPendingActivation = computed(() => totpBound.value && !totpActivated.value)

// 加载安全状态
const loadSecurityStatus = async () => {
  const generation = ++securityReadGeneration
  securityLoading.value = true
  securityError.value = ''
  try {
    const context = identityContext(auth.user.value)
    const response = await readSelfTotp()
    if (generation !== securityReadGeneration) return
    const data = requireIdentityContext(response, identityContext(auth.user.value))
    requireIdentityContext(data, context)
    controlledTotp.value = data
    totpActivated.value = data.credential.state === 'ACTIVE'
    totpBound.value = totpActivated.value || data.enrollment.state === 'PENDING'
    return data
  } catch (error: any) {
    if (generation !== securityReadGeneration) return
    controlledTotp.value = null; totpBound.value = false; totpActivated.value = false
    securityError.value = '无法确认两步验证状态，请重新读取'
    console.error('加载安全状态失败:', error)
    // fetchWithCorrelationId 已经统一处理了 401 和网络错误，会自动跳转到登录页
    // 这里只需要显示错误提示（如果还没有跳转）
    if (!error.message?.includes('未授权') && !error.message?.includes('超时') && !error.message?.includes('网络错误')) {
    message.error('加载安全状态失败')
    }
  } finally {
    if (generation === securityReadGeneration) securityLoading.value = false
  }
}

const loadSecuritySessions = async () => {
  const generation = ++sessionReadGeneration, context = securityContext.value
  if (!context) return
  const current = () => generation === sessionReadGeneration && context === securityContext.value
  sessionLoading.value = true
  sessionError.value = ''
  activeSessions.value = []
  try {
    const data = await getSecuritySessions()
    if (!current()) return
    activeSessions.value = Array.isArray(data.content) ? data.content : []
  } catch (error: any) {
    if (!current()) return
    activeSessions.value = []
    sessionError.value = error.message || '活跃会话暂时无法读取，请稍后重试'
  } finally {
    if (current()) sessionLoading.value = false
  }
}

const formatDateTime = (value?: string | null) => {
  if (!value) {
    return '-'
  }
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) {
    return value
  }
  return date.toLocaleString('zh-CN', { hour12: false })
}

const handleRevokeSession = async (sessionId: string) => {
  sessionRevokingId.value = sessionId
  try {
    const result = await revokeSecuritySession(sessionId)
    message.success(result.message || '会话已强制下线')
    await loadSecuritySessions()
  } catch (error: any) {
    console.error('强制下线会话失败:', error)
    message.error(error.message || '强制下线会话失败')
  } finally {
    sessionRevokingId.value = null
  }
}

const handleRevokeOtherSessions = async () => {
  revokeOthersLoading.value = true
  try {
    const result = await revokeOtherSecuritySessions()
    message.success(result.message || '其他会话已强制下线')
    await loadSecuritySessions()
  } catch (error: any) {
    console.error('下线其他会话失败:', error)
    message.error(error.message || '下线其他会话失败')
  } finally {
    revokeOthersLoading.value = false
  }
}

// 显示解绑模态框
const showUnbindModal = async () => {
  controlledTotp.value = null
  const view = await loadSecurityStatus()
  if (!view || view.credential.state !== 'ACTIVE') return
  resetUnbindForm()
  unbindModalVisible.value = true
}
const resetUnbindForm = () => { unbindForm.confirmAccountRevocation = false; unbindError.value = '' }
const handleUnbindSubmit = async () => {
  unbindError.value = ''
  const original = controlledTotp.value
  if (!original || !original.credential.credentialId) return
  try {
    const context = identityContext(auth.user.value)
    requireIdentityContext(original, context)
    if (!unbindForm.confirmAccountRevocation) {
      message.error('请确认关闭账号两步验证'); return
    }
    unbindLoading.value = true
    const result = await revokeSelfTotp({ commandId: crypto.randomUUID(),
      expectedCredentialId: original.credential.credentialId,
      expectedCredentialGeneration: original.credential.generation,
      confirmAccountRevocation: unbindForm.confirmAccountRevocation })
    requireIdentityContext(result, identityContext(auth.user.value))
    requireIdentityContext(result, context)
    if (result.requiresRelogin !== true) throw new Error('撤销响应缺少重新认证要求')
    controlledTotp.value = null; unbindModalVisible.value = false; resetUnbindForm()
    resetSessionPrincipal(); message.success('两步验证已撤销，请重新登录')
    await router.replace('/login')
  } catch (error: any) {
    unbindError.value = isOperationVerificationRequired(error)
      ? '请完成二次验证后，再次确认解绑；当前确认内容已保留。'
      : (error?.response?.data?.message || error.message || '解绑未完成，请重新读取当前凭据后重试')
    message.error(unbindError.value)
  }
  finally { unbindLoading.value = false }
}
const securityContext = computed(() => {
  try { return JSON.stringify(identityContext(auth.user.value)) }
  catch { return '' }
})
watch([securityContext, activeKey], ([context, tab]) => {
  ++passwordReadGeneration
  resetPasswordForm()
  controlledCredential.value = null
  passwordStateError.value = ''
  passwordStateLoading.value = false
  if (context && tab === 'password') void loadPasswordState()
})
watch(securityContext, key => {
  ++securityReadGeneration
  ++sessionReadGeneration; activeSessions.value = []; sessionError.value = ''; sessionLoading.value = false
  controlledTotp.value = null; totpBound.value = false; totpActivated.value = false
  securityError.value = ''; securityLoading.value = false
  unbindModalVisible.value = false; resetUnbindForm()
  if (key) { void loadSecurityStatus(); void loadSecuritySessions() }
})

const controlledAvatar = ref<ScopedAvatar | null>(null)
const clearAvatar = () => { if (avatarUrl.value.startsWith('blob:')) URL.revokeObjectURL(avatarUrl.value); avatarUrl.value = ''; controlledAvatar.value = null }
const updateAvatarUrl = async () => {
  clearAvatar()
  try { const value = await readOwnAvatar(() => auth.user.value); controlledAvatar.value = value; if (value.blob) avatarUrl.value = URL.createObjectURL(value.blob) }
  catch { clearAvatar() }
}
watch(() => [auth.user.value?.id, auth.user.value?.activeScopeType, auth.user.value?.activeTenantId, auth.user.value?.permissionsVersion], () => { clearAvatar(); void updateAvatarUrl() })
onBeforeUnmount(() => { ++passwordReadGeneration; resetPasswordForm(); ++securityReadGeneration; ++sessionReadGeneration; clearAvatar() })

// 计算头像样式（当没有头像时使用随机颜色）
const avatarStyle = computed(() => {
  if (avatarUrl.value) {
    // 有头像时不使用样式，让图片显示
    return {}
  }
  // 没有头像时使用基于用户ID的随机颜色
  // 确保 id 和 username 存在才生成样式
  if (basicForm.id && basicForm.username) {
    return generateAvatarStyleObject(basicForm.id, basicForm.username)
  }
  return {}
})

// 处理头像加载错误
const handleAvatarError = () => {
  // 头像加载失败时，使用默认图标
  avatarUrl.value = ''
}

// 头像上传前的验证
const beforeAvatarUpload = (file: File) => {
  const isImage = file.type.startsWith('image/')
  const allowedTypes = ['image/png', 'image/jpeg', 'image/webp']
  const isValidType = allowedTypes.includes(file.type.toLowerCase())
  const isLt1M = file.size <= 1024 * 1024

  if (!isImage || !isValidType) {
    message.error('只能上传 PNG、JPEG、WebP 格式的图片!')
    return false
  }
  if (!isLt1M) {
    message.error('图片大小不能超过 1MB!')
    return false
  }
  return true
}

// 处理头像上传：必须先取得当前作用域的受控修订号。
const handleAvatarUpload = (options: UploadRequestOption) => {
  void (async () => {
    avatarLoading.value = true
    try {
      if (!(options.file instanceof File)) throw new Error('头像文件无效')
      const preview = controlledAvatar.value
      if (!preview) throw new Error('请先加载当前作用域头像状态')
      await uploadOwnAvatar(options.file, preview, () => auth.user.value)
      await updateAvatarUrl()
      message.success('头像上传成功')
      window.dispatchEvent(new CustomEvent('avatar-uploaded', { detail: { userId: basicForm.id, scopeType: preview.scopeType, tenantId: preview.tenantId } }))
    } catch (error: any) { message.error(error.message || '头像上传失败'); clearAvatar() }
    finally { avatarLoading.value = false }
  })()
}

// 加载用户信息
const handleAvatarDelete = async () => {
  const preview = controlledAvatar.value
  if (!preview?.present || avatarLoading.value) return
  avatarLoading.value = true
  try {
    await deleteOwnAvatar(preview, () => auth.user.value)
    await updateAvatarUrl()
    message.success('头像已删除')
    window.dispatchEvent(new CustomEvent('avatar-uploaded', { detail: { userId: basicForm.id, scopeType: preview.scopeType, tenantId: preview.tenantId } }))
  } catch (error: any) { message.error(error.message || '头像删除失败'); clearAvatar() }
  finally { avatarLoading.value = false }
}

async function loadPasswordState() {
  const generation = ++passwordReadGeneration
  controlledCredential.value = null
  passwordStateLoading.value = true
  passwordStateError.value = ''
  try {
    const started = identityContext(auth.user.value)
    const credential = requireIdentityContext(await readSelfCredential(), started)
    if (generation !== passwordReadGeneration) return
    controlledCredential.value = requireIdentityContext(credential, identityContext(auth.user.value))
  } catch {
    if (generation === passwordReadGeneration) passwordStateError.value = '无法读取当前凭据的改密权限'
  } finally {
    if (generation === passwordReadGeneration) passwordStateLoading.value = false
  }
}

const loadUserInfo = async () => {
  try {
    controlledProfile.value = null
    const started = identityContext(auth.user.value)
    const [data, profile] = await Promise.all([getCurrentUser(), readSelfProfile()])
    requireIdentityContext(profile, started)
    requireIdentityContext(profile, identityContext(auth.user.value))
    controlledProfile.value = profile
    basicForm.id = profile.userId
    basicForm.username = data.username
    basicForm.nickname = profile.profile.displayName ?? ''
    basicForm.email = profile.profile.email ?? ''
    basicForm.phone = profile.profile.phone ?? ''
    // 更新头像URL
    updateAvatarUrl()
  } catch (error) {
    console.error('加载用户信息失败:', error)
    message.error('加载用户信息失败')
  }
}

// 提交基本信息
const handleBasicSubmit = async () => {
  basicLoading.value = true
  try {
    const original = controlledProfile.value
    if (!original) throw new Error('请先读取受控档案')
    requireIdentityContext(original, identityContext(auth.user.value))
    const updated = await writeSelfProfile({ commandId: crypto.randomUUID(), expectedRevision: original.revision,
      profile: { displayName: basicForm.nickname, email: basicForm.email.trim(), phone: basicForm.phone.trim() } })
    requireIdentityContext(updated, identityContext(auth.user.value))
    controlledProfile.value = updated
    message.success('基本信息更新成功')
    await loadUserInfo()
  } catch (error) {
    controlledProfile.value = null
    message.error('更新基本信息失败')
  } finally {
    basicLoading.value = false
  }
}

// 重置基本信息表单
const resetBasicForm = async () => {
  await loadUserInfo()
}

// 提交密码修改
const handlePasswordSubmit = async () => {
  const original = controlledCredential.value
  if (passwordLoading.value || !original?.canChangePassword || !original.credentialId) return
  if (!validOldPassword(passwordForm.oldPassword) || !validNewPassword(passwordForm.newPassword)
    || passwordForm.confirmPassword !== passwordForm.newPassword || !passwordForm.confirmAccountChange) return
  const generation = passwordReadGeneration
  passwordLoading.value = true
  try {
    requireIdentityContext(original, identityContext(auth.user.value))
    const result = await changeSelfPassword({ commandId: crypto.randomUUID(), expectedCredentialId: original.credentialId,
      expectedGeneration: original.generation, oldPassword: passwordForm.oldPassword,
      newPassword: passwordForm.newPassword, confirmAccountChange: passwordForm.confirmAccountChange })
    requireIdentityContext(result, identityContext(auth.user.value))
    if (result.requiresRelogin !== true || result.affectedRealm !== original.realmKey) throw new Error('账号改密回执不完整')
    resetPasswordForm()
    controlledCredential.value = null
    controlledProfile.value = null
    resetSessionPrincipal()
    message.success('密码修改成功，请重新登录')
    await router.replace('/login')
  } catch (error) {
    if (generation !== passwordReadGeneration) return
    if (isOperationVerificationRequired(error)) {
      message.warning('完成二次验证后，请再次确认修改密码')
      return
    }
    resetPasswordForm()
    message.error('改密未确认，请核对原密码和当前改密权限')
    await loadPasswordState()
  } finally {
    passwordLoading.value = false
  }
}

// 重置密码表单
const resetPasswordForm = () => {
  passwordForm.oldPassword = ''
  passwordForm.newPassword = ''
  passwordForm.confirmPassword = ''
  passwordForm.confirmAccountChange = false
}

// 绑定两步验证
const handleBindTotp = () => {
  router.push({
    path: '/self/security/totp-bind',
    query: buildNavigationQuery(),
  })
}

// 组件挂载时加载数据
onMounted(() => {
  loadUserInfo()
  loadSecurityStatus()
  loadSecuritySessions()
})
</script>

<style scoped>
.setting-page {
  padding: 24px;
  background: #f0f2f5;
  min-height: calc(100vh - 64px);
}

.form-help-text {
  font-size: 12px;
  color: rgba(0, 0, 0, 0.45);
  margin-top: 4px;
}

.avatar-upload-section {
  display: flex;
  align-items: center;
  gap: 16px;
}

.user-avatar {
  cursor: pointer;
  transition: opacity 0.3s;
}

.user-avatar:hover {
  opacity: 0.8;
}

.avatar-upload-tips {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.upload-tip {
  font-size: 14px;
  color: rgba(0, 0, 0, 0.85);
}

.upload-hint {
  font-size: 12px;
  color: rgba(0, 0, 0, 0.45);
}

.session-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.session-toolbar-text {
  color: rgba(0, 0, 0, 0.65);
}

.session-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.session-item {
  display: flex;
  justify-content: space-between;
  gap: 16px;
  padding: 16px;
  border: 1px solid #f0f0f0;
  border-radius: 8px;
  background: #fafafa;
}

.session-main {
  min-width: 0;
}

.session-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.session-title {
  font-weight: 600;
  color: rgba(0, 0, 0, 0.88);
}

.session-meta {
  color: rgba(0, 0, 0, 0.65);
  font-size: 13px;
  line-height: 1.7;
  word-break: break-all;
}

.session-actions {
  display: flex;
  align-items: center;
  flex-shrink: 0;
}
</style>
