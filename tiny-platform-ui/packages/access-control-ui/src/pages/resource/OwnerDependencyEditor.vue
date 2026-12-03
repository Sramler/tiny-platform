<template><ApiDependencyEditor ref="editor" :owner="owner.kind" :owner-id="owner.id" :suggested-endpoint="adding ? endpoint : undefined" :remove-endpoint-id="removing ? endpoint.id : undefined" :presentation-check="projection.visible" hide-footer @saved="$emit('saved')" /></template>
<script setup lang="ts">
import {computed,ref} from 'vue'
import ApiDependencyEditor from './ApiDependencyEditor.vue'
import {useUiActionProjection} from '../../composables/useUiActionProjection'
import type {CarrierItem} from '../../api/carrier'
import type {DependencyOwner} from '../../api/apiDependencies'
const props=defineProps<{owner:{kind:DependencyOwner;id:number};endpoint:CarrierItem;adding?:boolean;removing?:boolean}>()
defineEmits<{saved:[]}>()
const editor=ref<InstanceType<typeof ApiDependencyEditor>>()
const projection=useUiActionProjection(computed(()=>props.owner.kind==='MENU'?'/system/resource/menus':'/system/resource/ui-actions'),ref(true))
defineExpose({footerEditor:computed(()=>editor.value)})
</script>
