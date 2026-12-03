<template>
 <a-descriptions title="资源详情" bordered size="small" :column="2">
  <a-descriptions-item label="资源名称">{{resource.title || '—'}}</a-descriptions-item><a-descriptions-item label="资源标识">{{resource.name || '—'}}</a-descriptions-item>
  <a-descriptions-item label="资源类型">{{kind==='MENU' ? resource.type===0?'目录':'页面' : resource.presentationKind==='TAB'?'页内页签':'按钮'}}</a-descriptions-item><a-descriptions-item label="状态">{{resource.enabled?'启用':'停用'}}</a-descriptions-item>
  <a-descriptions-item :label="kind==='MENU'?'导航路由':'所属页面路由'" :span="2">{{resource.url || resource.pagePath || '—'}}</a-descriptions-item>
  <template v-if="kind==='MENU'"><a-descriptions-item label="组件">{{resource.component || '—'}}</a-descriptions-item><a-descriptions-item label="父资源">{{resource.parentId ? `#${resource.parentId}` : '无'}}</a-descriptions-item><a-descriptions-item label="导航显示">{{resource.hidden?'隐藏':'显示'}}</a-descriptions-item><a-descriptions-item label="页面缓存">{{resource.type===0?'不适用':resource.keepAlive?'缓存':'不缓存'}}</a-descriptions-item></template>
  <template v-else><a-descriptions-item label="界面操作标识">{{resource.actionKey || '—'}}</a-descriptions-item><a-descriptions-item label="所属页面">{{pageLabel || (resource.parentMenuId?`#${resource.parentMenuId}`:'未关联')}}</a-descriptions-item><a-descriptions-item label="所属页签">{{tabLabel || (resource.parentUiActionId?`#${resource.parentUiActionId}`:'直接属于页面')}}</a-descriptions-item></template>
  <a-descriptions-item label="排序">{{resource.sort ?? '—'}}</a-descriptions-item>
 </a-descriptions>
</template>
<script setup lang="ts">
defineProps<{kind:'MENU'|'UI_ACTION';pageLabel?:string;tabLabel?:string;resource:{name?:string;title?:string;type?:number;presentationKind?:string;enabled?:boolean;url?:string;pagePath?:string;component?:string;parentId?:number|null;hidden?:boolean;keepAlive?:boolean;actionKey?:string;parentMenuId?:number|null;parentUiActionId?:number|null;sort?:number}}>()
</script>
