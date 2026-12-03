<template>
  <!-- 使用单个根节点包装所有内容，并继承所有属性 -->
  <div v-bind="$attrs" class="header-bar-container">
    <!-- 顶部栏容器 -->
    <div class="header-bar">
      <!-- 左侧占位（可放面包屑等） -->
      <div class="left"></div>
      <!-- 右侧用户信息区域 -->
      <div class="right">
        <a-dropdown trigger="hover" placement="bottomRight">
          <div class="dropdown" @click.stop>
            <div class="user-info">
              <!-- 用户头像 -->
              <img v-if="avatarUrl" class="avatar" :src="avatarUrl" alt="avatar" @error="handleAvatarError" />
              <!-- 默认头像图标（当没有头像时显示） -->
              <div
                v-else
                class="avatar-icon"
                :class="{ 'avatar-icon--loading': !userInfoReady }"
                :style="userInfoReady ? avatarStyle : undefined"
                :aria-label="userInfoReady ? '默认头像' : '用户信息加载中'"
              >
                <UserOutlined v-if="userInfoReady" />
              </div>
              <!-- 用户名和下拉箭头 -->
              <span v-if="userInfoReady" class="username">{{ username }}</span>
              <span v-else class="username username--loading" aria-label="用户信息加载中">用户信息加载中</span>
              <DownOutlined class="dropdown-icon" />
            </div>
          </div>
          <template #overlay>
            <a-menu class="dropdown-menu" @click="handleMenuSelect">
              <a-menu-item :key="MENU_KEYS.PROFILE">
                <UserOutlined class="menu-icon" />
                个人中心
              </a-menu-item>
              <a-menu-item :key="MENU_KEYS.SETTINGS">
                <SettingOutlined class="menu-icon" />
                个人设置
              </a-menu-item>
              <a-menu-item v-if="userInfoReady && canSwitchScopeEntry" :key="MENU_KEYS.SCOPE">
                <SettingOutlined class="menu-icon" />
                切换作用域
              </a-menu-item>
              <a-menu-item v-if="userInfoReady && activeScopeType === 'TENANT'" :key="MENU_KEYS.INVITATION">
                接受租户邀请
              </a-menu-item>
              <a-menu-item :key="MENU_KEYS.LOGOUT">
                <LogoutOutlined class="menu-icon" />
                退出登录
              </a-menu-item>
            </a-menu>
          </template>
        </a-dropdown>
        <a-tag v-if="userInfoReady && activeScopeLabel" class="scope-tag" color="blue">{{ activeScopeLabel }}</a-tag>
      </div>
    </div>
    <!-- 标签页导航插槽 -->
    <slot name="tags"></slot>

    <a-modal
      v-model:open="scopeModalOpen"
      title="切换作用域"
      ok-text="切换"
      cancel-text="取消"
      :confirm-loading="scopeSwitching"
      :closable="!scopeSwitching"
      :keyboard="!scopeSwitching"
      :mask-closable="!scopeSwitching"
      :cancel-button-props="{ disabled: scopeSwitching }"
      @ok="confirmSwitchScope"
    >
      <a-space direction="vertical" style="width: 100%">
        <a-radio-group v-model:value="nextScopeType" :disabled="scopeSwitching">
          <a-radio-button value="PLATFORM">PLATFORM</a-radio-button>
          <a-radio-button value="TENANT">TENANT</a-radio-button>
        </a-radio-group>
        <a-input v-if="nextScopeType === 'TENANT'" v-model:value="nextScopeId" :disabled="scopeSwitching" placeholder="目标租户 ID" />
        <a-alert v-if="scopeSwitchError" :message="scopeSwitchError" type="error" show-icon />
        <a-alert v-if="targetReauthenticationRequired" message="目标作用域需要重新认证" type="info" />
        <a-input-password v-if="targetReauthenticationRequired" v-model:value="targetPassword" :disabled="scopeSwitching" placeholder="目标作用域密码" />
      </a-space>
    </a-modal>
    <TenantInvitationDialog v-model:open="invitationOpen" />
  </div>
</template>

<script setup lang="ts">
import { UserOutlined, SettingOutlined, LogoutOutlined, DownOutlined } from '@ant-design/icons-vue'
import { ref, computed, onMounted, onUnmounted, watch } from 'vue'
import { useRouter } from 'vue-router'
import { runtimeAuthorities } from '@tiny-platform/ui-infrastructure/auth/runtimeIdentity'
import { useAuth } from '@tiny-platform/ui-infrastructure/auth/auth'
import TenantInvitationDialog from './TenantInvitationDialog.vue'
import { readOwnAvatar } from '@tiny-platform/identity-ui/api/scopedAvatar'
import { switchActiveScope, type ActiveScopeSwitchResult, type ActiveScopeType } from '@tiny-platform/identity-ui/api/user'
import { reauthenticateTargetScope, identityContext, requireIdentityContext } from '@tiny-platform/identity-ui/api/nativeIdentity'
import { notifyActiveScopeChanged } from '@tiny-platform/ui-infrastructure/utils/activeScopeEvents'
import { generateAvatarStyleObject } from '@tiny-platform/ui-infrastructure/utils/avatar'
import {
  clearActiveTenantId,
  clearTenantCode,
  getActiveTenantId,
  setActiveTenantId,
  setLoginMode,
} from '@tiny-platform/ui-infrastructure/utils/tenant'
import { message } from 'ant-design-vue'
import type { MenuProps } from 'ant-design-vue'

/**
 * 常量定义
 */

/**
 * 菜单键值常量
 */
const MENU_KEYS = {
  PROFILE: 'profile', // 个人中心
  SETTINGS: 'settings', // 个人设置
  INVITATION: 'invitation',
  SCOPE: 'scope', // 切换作用域
  LOGOUT: 'logout' // 退出登录
} as const

/**
 * 路由路径常量
 */
const ROUTES = {
  PROFILE_CENTER: '/profile/center', // 个人中心路由
  PROFILE_SETTING: '/profile/setting' // 个人设置路由
} as const

const FALLBACK_USERNAME = '用户' // 加载失败时的备用用户名

/**
 * 类型定义
 */

/**
 * 头像上传事件详情
 */
interface AvatarUploadedEventDetail {
  userId?: string | number // 用户ID（可选）
}

/**
 * 头像上传事件类型
 */
type AvatarUploadedEvent = CustomEvent<AvatarUploadedEventDetail>

/**
 * 组件配置
 */
defineOptions({
  name: 'HeaderBar',
  inheritAttrs: false // 禁用自动属性继承，手动控制属性绑定
})

/**
 * 路由和认证
 */
const router = useRouter()
const { user, logout, refreshSessionPrincipal } = useAuth()

/**
 * 响应式状态
 */
// 用户名
const username = computed(() => user.value?.nickname || user.value?.username || FALLBACK_USERNAME)
// 头像 URL
const avatarUrl = ref<string>('')
// 用户 ID
const userId = computed(() => String(user.value?.userId ?? user.value?.id ?? ''))
const activeScopeType = computed(() => user.value?.activeScopeType)
const activeScopeId = computed(() => user.value?.activeScopeId)
const userInfoReady = computed(() => Boolean(user.value))

const scopeModalOpen = ref(false)
const scopeSwitching = ref(false)
const nextScopeType = ref<ActiveScopeType>('TENANT')
const nextScopeId = ref<string>(String(getActiveTenantId() ?? ''))
const targetPassword = ref('')
const targetReauthenticationRequired = ref(false)
const scopeSwitchError = ref('')
let scopeDraftVersion = 0
let avatarLoadVersion = 0
let avatarObjectUrl: string | null = null

/** 平台态（activeScopeType=PLATFORM）且本地没有 activeTenantId 时，不允许打开作用域切换入口。 */
const canSwitchScopeEntry = computed(() => {
  if (!userInfoReady.value) return false
  if (activeScopeType.value !== 'PLATFORM') return true
  return Boolean(getActiveTenantId())
})

const organizationContext = computed(() => JSON.stringify([user?.value?.userId ?? user?.value?.id, user?.value?.activeTenantId, user?.value?.activeScopeType, user?.value?.activeScopeId, user?.value?.permissionsVersion, runtimeAuthorities(user?.value).sort()]))

watch([scopeModalOpen, nextScopeType, nextScopeId, organizationContext], () => {
  ++scopeDraftVersion
  targetPassword.value = ''
  targetReauthenticationRequired.value = false
  scopeSwitchError.value = ''
}, { flush: 'sync' })
watch(organizationContext, () => { scopeModalOpen.value = false }, { flush: 'sync' })
watch([organizationContext, () => user.value?.hasAvatar], () => {
  if (user.value && user.value.hasAvatar !== false) {
    void loadCurrentUserAvatar()
  } else {
    ++avatarLoadVersion
    revokeAvatarObjectUrl()
    avatarUrl.value = ''
  }
}, { immediate: true, flush: 'sync' })

function syncLocalScopeSwitchContext(switchResult: ActiveScopeSwitchResult) {
  const nextType = switchResult.newActiveScopeType ?? switchResult.activeScopeType
  if (nextType === 'PLATFORM') {
    setLoginMode('PLATFORM')
    clearTenantCode()
    clearActiveTenantId()
    return
  }
  if (nextType === 'TENANT') {
    setLoginMode('TENANT')
    const nextTenantId = switchResult.activeTenantId
    if (nextTenantId != null) {
      setActiveTenantId(nextTenantId)
    }
  }
}

const activeScopeLabel = computed(() => {
  if (!userInfoReady.value) return ''
  if (!activeScopeType.value) return ''
  if (activeScopeType.value === 'TENANT') return 'TENANT'
  if (!activeScopeId.value) return activeScopeType.value
  return `${activeScopeType.value}:${activeScopeId.value}`
})

/**
 * 工具函数
 */

/**
 * 释放上一轮头像 Blob URL，避免作用域切换或组件卸载后泄漏。
 */
function revokeAvatarObjectUrl() {
  if (avatarObjectUrl) {
    URL.revokeObjectURL(avatarObjectUrl)
    avatarObjectUrl = null
  }
}

/**
 * 鉴权拉取当前用户头像，成功后转成本地 object URL。
 * 不再把受保护接口直接塞进 <img src>，避免 401/JSON/404 被浏览器按图片资源拦截成 ORB。
 */
async function loadCurrentUserAvatar() {
  const version = ++avatarLoadVersion
  revokeAvatarObjectUrl(); avatarUrl.value = ''
  try {
    const value = await readOwnAvatar(() => user.value)
    if (version !== avatarLoadVersion) return
    if (!value.blob) return
    const url = URL.createObjectURL(value.blob)
    if (version !== avatarLoadVersion) { URL.revokeObjectURL(url); return }
    avatarObjectUrl = url; avatarUrl.value = url
  } catch { if (version === avatarLoadVersion) avatarUrl.value = '' }
}

/**
 * 业务逻辑函数
 */

/**
 * 处理菜单项点击
 * 根据不同的菜单项执行相应的操作
 * @param action 菜单操作类型
 */
const invitationOpen = ref(false)
async function handleMenuClick(action: string) {
  switch (action) {
    case MENU_KEYS.PROFILE:
      // 跳转到个人中心页面
      router.push(ROUTES.PROFILE_CENTER)
      break
    case MENU_KEYS.SETTINGS:
      // 跳转到个人设置页面
      router.push(ROUTES.PROFILE_SETTING)
      break
    case MENU_KEYS.SCOPE:
      if (!canSwitchScopeEntry.value) {
        message.warning('当前平台态不支持在此处切换作用域')
        return
      }
      scopeModalOpen.value = true
      nextScopeType.value = (activeScopeType.value as ActiveScopeType) || 'TENANT'
      nextScopeId.value = String(getActiveTenantId() ?? '')
      break
    case MENU_KEYS.INVITATION:
      if (activeScopeType.value === 'TENANT') invitationOpen.value = true
      break
    case MENU_KEYS.LOGOUT:
      // 执行退出登录逻辑
      try {
        await logout()
      } catch (error) {
        const errorMessage = error instanceof Error ? error.message : '未知错误'
        message.error(`退出登录失败：${errorMessage}`)
      }
      break
    default:
      // 忽略未知操作
      break
  }
}

async function confirmSwitchScope() {
  if (scopeSwitching.value) return
  if (!canSwitchScopeEntry.value) {
    message.warning('当前平台态不支持在此处切换作用域')
    scopeModalOpen.value = false
    return
  }
  const scopeType = nextScopeType.value
  const scopeId = scopeType === 'PLATFORM' ? null : nextScopeId.value
  if (scopeType === 'TENANT' && !/^[1-9]\d{0,18}$/.test(scopeId ?? '')) {
    scopeSwitchError.value = '请输入有效的目标租户 ID'
    return
  }
  if (targetReauthenticationRequired.value && !targetPassword.value) {
    scopeSwitchError.value = '请输入目标作用域密码'
    return
  }
  let accepted = false
  const version = scopeDraftVersion
  scopeSwitchError.value = ''
  try {
    scopeSwitching.value = true
    const originalContext = identityContext(user.value)
    const switchResult = targetReauthenticationRequired.value
      ? await reauthenticateTargetScope({ scopeType, scopeId, password: targetPassword.value }) as ActiveScopeSwitchResult
      : await switchActiveScope({ scopeType, scopeId })
    accepted = true
    if (version !== scopeDraftVersion) throw new Error('Scope selection changed during the request')
    requireIdentityContext(originalContext, identityContext(user.value))
    targetPassword.value = ''
    syncLocalScopeSwitchContext(switchResult)

    if (!await refreshSessionPrincipal()) {
      throw new Error('Current session identity unavailable')
    }
    notifyActiveScopeChanged()
    message.success('作用域已切换')
    scopeModalOpen.value = false
  } catch (error: any) {
    targetPassword.value = ''
    const status = error?.response?.status
    const code = error?.response?.data?.code
    if (accepted || status >= 500 || (!error?.response && error?.request)) {
      // Lost responses can follow a committed switch. Bootstrap from the server before further business requests.
      window.location.replace('/bootstrap?redirect=%2F')
      return
    }
    if (version !== scopeDraftVersion) return
    if (status === 409 && code === 'TARGET_REAUTHENTICATION_REQUIRED') {
      targetReauthenticationRequired.value = true
    } else if (status === 403 && code === 'TARGET_SCOPE_UNAVAILABLE') {
      targetReauthenticationRequired.value = false
      scopeSwitchError.value = scopeType === 'TENANT' ? '无法进入目标租户，当前作用域仍可使用。' : '无法进入平台，当前作用域仍可使用。'
    } else if (status === 403 && code === 'TARGET_VERIFICATION_FAILED') {
      scopeSwitchError.value = '验证未通过，请检查密码后重试。'
    } else if (!status) scopeSwitchError.value = '切换作用域失败，请重试。'
  } finally {
    scopeSwitching.value = false
  }
}

/**
 * 菜单选择处理函数
 * 适配 Ant Design Vue Menu 组件的点击事件
 */
const handleMenuSelect: MenuProps['onClick'] = (info) => {
  handleMenuClick(info.key as string)
}

/**
 * 处理头像加载错误
 * 当头像图片加载失败时，使用默认图标和随机颜色
 */
function handleAvatarError() {
  avatarUrl.value = ''
  revokeAvatarObjectUrl()
}

/**
 * 计算头像样式（当没有头像时使用随机颜色）
 * 使用计算属性，根据用户ID和用户名生成随机颜色
 */
const avatarStyle = computed(() => {
  if (avatarUrl.value) {
    // 有头像时不使用样式
    return {}
  }
  // 没有头像时使用基于用户ID的随机颜色
  return generateAvatarStyleObject(userId.value, username.value)
})

/**
 * 监听头像上传成功事件
 * 当其他组件上传头像成功后，通过自定义事件通知更新头像
 * @param event 自定义事件
 */
function handleAvatarUploaded(event: Event) {
  const customEvent = event as AvatarUploadedEvent
  // 如果事件中包含 userId，且与当前用户ID匹配，则更新头像
  // 如果没有 userId，则默认更新（可能是当前用户上传的）
  if (user.value && (!customEvent.detail?.userId || String(customEvent.detail.userId) === userId.value)) {
    void loadCurrentUserAvatar()
  }
}

/**
 * 生命周期
 */

onMounted(() => {
  // 监听全局头像上传成功事件
  window.addEventListener('avatar-uploaded', handleAvatarUploaded)
})

// 组件卸载时移除事件监听
onUnmounted(() => {
  ++scopeDraftVersion
  window.removeEventListener('avatar-uploaded', handleAvatarUploaded)
  avatarLoadVersion += 1
  revokeAvatarObjectUrl()
})

/** 供单元测试直接编排 `confirmSwitchScope`，勿在生产业务代码中依赖。 */
defineExpose({
  confirmSwitchScope,
  nextScopeType,
  nextScopeId,
  targetPassword,
  targetReauthenticationRequired,
  scopeSwitchError,
})
</script>

<style scoped>
/* 根容器样式 */
.header-bar-container {
  width: 100%;
  display: flex;
  flex-direction: column;
}

/* 顶部栏主容器 */
.header-bar {
  /* 使用 CSS 变量定义高度，便于主题定制 */
  height: var(--header-height);
  background: #fff;
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 1px solid #eee;
  padding: 0;
  position: relative;
  z-index: 100;
  /* 使用与系统UI一致的字体 */
  font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, 'Helvetica Neue', Arial,
    'Noto Sans', sans-serif, 'Apple Color Emoji', 'Segoe UI Emoji', 'Segoe UI Symbol',
    'Noto Color Emoji';
  font-size: 14px;
  line-height: 1.5715;
  /* 确保布局正确 */
  width: 100%;
  box-sizing: border-box;
}

.scope-tag {
  margin-left: 12px;
}

/* 左侧占位区域 */
.left {
  flex: 1;
  min-width: 0;
  /* 确保左侧区域不会挤压右侧 */
  overflow: hidden;
}

/* 右侧用户信息区域 */
.right {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  flex-shrink: 0;
  margin-left: auto;
  /* 确保右侧区域始终显示在最右侧 */
  position: relative;
  z-index: 1;
  /* 确保不被其他元素影响 */
  min-width: fit-content;
}

/* 下拉菜单容器 */
.dropdown {
  position: relative;
  cursor: pointer;
  /* 确保下拉菜单有正确的定位上下文 */
  z-index: 1000;
}

/* 用户信息区域样式 */
.user-info {
  display: flex;
  align-items: center;
  padding: 0 8px;
  border-radius: 6px;
  transition: background-color 0.3s;
  height: 32px;
}

/* 用户信息悬浮效果 */
.user-info:hover {
  background-color: rgba(0, 0, 0, 0.025);
}

/* 用户头像图片 */
.avatar {
  width: 24px;
  height: 24px;
  border-radius: 50%;
  margin-right: 8px;
  flex-shrink: 0;
  object-fit: cover;
}

/* 默认头像图标容器 */
.avatar-icon {
  width: 24px;
  height: 24px;
  border-radius: 50%;
  margin-right: 8px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  font-size: 14px;
  /* 背景色由 avatarStyle 动态设置 */
}

.avatar-icon--loading,
.username--loading {
  color: transparent;
  background: linear-gradient(90deg, #f2f4f7 0%, #e6ebf2 50%, #f2f4f7 100%);
  background-size: 200% 100%;
  animation: header-skeleton 1.2s ease-in-out infinite;
}

.avatar-icon--loading {
  background-color: #edf1f7;
}

/* 用户名文字 */
.username {
  margin-right: 4px;
  font-weight: 400;
  color: rgba(0, 0, 0, 0.85);
  font-size: 14px;
  line-height: 1.5715;
  white-space: nowrap;
}

.username--loading {
  width: 86px;
  height: 16px;
  border-radius: 999px;
  overflow: hidden;
}

@keyframes header-skeleton {
  0% {
    background-position: 100% 0;
  }
  100% {
    background-position: -100% 0;
  }
}

/* 下拉箭头图标 */
.dropdown-icon {
  font-size: 12px;
  color: rgba(0, 0, 0, 0.45);
  transition: transform 0.3s;
  flex-shrink: 0;
}

/* 下拉菜单显示时箭头旋转（未使用，保留以备将来扩展） */
.dropdown-icon.rotated {
  transform: rotate(180deg);
}

/* 下拉菜单容器 */
.dropdown-menu {
  padding: 4px 0;
}

/* 菜单项样式 */
.dropdown-menu :deep(.ant-dropdown-menu-item) {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
  color: rgba(0, 0, 0, 0.85);
  transition: background-color 0.3s, color 0.3s;
}

/* 菜单项悬浮和激活状态 */
.dropdown-menu :deep(.ant-dropdown-menu-item:hover),
.dropdown-menu :deep(.ant-dropdown-menu-item-active) {
  color: var(--color-link);
  background: #f0f5ff;
}

/* 菜单项图标 */
.menu-icon {
  font-size: 14px;
  color: rgba(0, 0, 0, 0.45);
  flex-shrink: 0;
}

/* 菜单项悬浮时图标颜色 */
.dropdown-menu :deep(.ant-dropdown-menu-item:hover .menu-icon) {
  color: var(--color-link);
}
</style>
