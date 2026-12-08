<template>
  <a-tabs class="route-page-tab-bar" type="card" :active-key="activePath" @change="emit('change', $event)">
    <a-tab-pane v-for="tab in tabs" :key="tab.path" :tab="tab.title" />
  </a-tabs>
</template>

<script setup lang="ts">
defineProps<{
  activePath: string
  tabs: readonly { path: string; title: string }[]
}>()

const emit = defineEmits<{ change: [path: string | number] }>()
</script>

<style scoped>
.route-page-tab-bar { flex: none; }
.route-page-tab-bar :deep(> .ant-tabs-nav) { margin: 0; }
.route-page-tab-bar :deep(> .ant-tabs-content-holder) { display: none; }
</style>
