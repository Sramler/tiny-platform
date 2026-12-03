<template><div v-if="editor?.canEdit" class="dependency-footer"><a-space><a-button :disabled="editor.saving" @click="editor.reload()">重新加载</a-button><a-button type="primary" :loading="editor.saving" :disabled="!editor.readReady" @click="editor.save()">{{ editor.saveLabel || '保存关联' }}</a-button></a-space></div></template>
<script setup lang="ts">
defineProps<{editor?:{canEdit:boolean;saving:boolean;readReady:boolean;saveLabel?:string;reload:()=>void;save:()=>Promise<void>}}>()
</script>
<style scoped>.dependency-footer { display:flex; justify-content:flex-end; }</style>
