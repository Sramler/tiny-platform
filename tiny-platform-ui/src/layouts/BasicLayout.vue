<template>
  <div v-if="!menuState.loaded || menuState.loading" class="layout-loading">
    <a-spin v-if="menuState.loading" size="large" tip="正在加载页面..." />
    <template v-else>
      <p role="alert">页面加载失败，请重试。</p>
      <a-button type="primary" @click="retry">重试</a-button>
    </template>
  </div>
  <div v-else class="layout">
    <Sider class="sider" />
    <div class="main">
      <HeaderBar class="header-bar" />
      <TagTabs class="tag-tabs" />
      <div class="content">
        <RoutePageTabs><router-view :key="routerViewKey" /></RoutePageTabs>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, provide, ref, watch } from 'vue'
import { pageNavigationKey } from '@tiny-platform/access-control-ui/composables/pageNavigation'
import { useRoute, useRouter } from 'vue-router'
import { runAppBootstrap } from '@/bootstrap/appBootstrap'
import Sider from './Sider.vue'
import RoutePageTabs from './RoutePageTabs.vue'
import HeaderBar from './HeaderBar.vue'
import TagTabs from './TagTabs.vue'
import { useMenuRouteState } from '@/router/menuState'

/**
 * 组件配置
 */
defineOptions({
  name: 'BasicLayout'
})

/**
 * 路由实例
 */
const route = useRoute()
const router = useRouter()
const menuState = useMenuRouteState()
provide(pageNavigationKey, computed(() => menuState.menus as readonly import('@tiny-platform/access-control-ui/api/menu').MenuItem[]))
const retry = () => runAppBootstrap(router, route.fullPath)

const pageShell = computed(() => route.meta.reusePageShell ? route.meta.navigationTabGroup : undefined)
const pageShellRefresh = ref(route.query._refresh)

// 同一路由的新刷新标记会重挂页壳，切换子路由时继续使用当前页壳。
watch(() => [route.path, route.query._refresh] as const, ([path, refresh], [previousPath]) => {
  if (pageShell.value && path === previousPath && refresh) pageShellRefresh.value = refresh
}, { flush: 'sync' })

const routerViewKey = computed(() => {
  const refresh = pageShell.value ? pageShellRefresh.value : route.query._refresh
  return `${pageShell.value ?? route.path}-${refresh || 'default'}`
})

</script>

<style scoped>
/**
 * 基础布局样式
 * 
 * 布局结构：
 * - layout: 最外层容器，使用 flex 横向布局
 *   - sider: 侧边栏，固定宽度
 *   - main: 主内容区，自适应宽度
 *     - header-bar: 顶部导航栏
 *     - tag-tabs: 标签页导航
 *     - content: 主内容区域（router-view）
 */

/* 布局容器 */
.layout {
  display: flex;
  min-height: 100vh;
  height: 100vh;
  background: #f0f2f5;
  /* 整体背景色 */
}

/* 侧边栏 */
.sider {
  flex-shrink: 0;
  /* 不允许收缩 */
  width: var(--sider-width-expanded);
  /* 使用 CSS 变量定义宽度 */
  transition: width 0.2s;
  /* 宽度变化动画 */
}

/* 主内容区 */
.main {
  flex: 1;
  /* 占据剩余空间 */
  min-width: 0;
  /* 允许 flex 子元素收缩到内容宽度以下 */
  display: flex;
  flex-direction: column;
  /* 纵向布局 */
  transition: width 0.2s;
  /* 宽度变化动画（侧边栏折叠/展开时） */
}

/* 顶部导航栏 */
.header-bar {
  flex-shrink: 0;
  /* 不允许收缩 */
  margin-bottom: 0;
  padding-bottom: 0;
}

/* 标签页导航 */
.tag-tabs {
  flex-shrink: 0;
  /* 不允许收缩 */
  margin-bottom: 0;
  padding-bottom: 0;
}

/* 主内容区域 */
.content {
  flex: 1;
  /* 占据剩余空间 */
  padding: var(--content-padding);
  /* 使用 CSS 变量定义内边距 */
  overflow: auto;
  /* 内容溢出时显示滚动条 */
  background: #f0f2f5;
  /* 内容区域背景色 */
  box-sizing: border-box;
  /* 确保 padding 包含在高度内 */
}

.layout-loading {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  background: #f0f2f5;
  gap: 12px;
}

.layout-loading__error {
  color: var(--color-danger-text);
  font-size: 14px;
}
</style>
