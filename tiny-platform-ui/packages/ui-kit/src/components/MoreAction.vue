<template>
 <a-dropdown v-model:open="menuOpen" :trigger="['click']" @open-change="menuChanged">
  <a-tooltip title="更多操作" :open="hintOpen" :trigger="[]">
   <a-button type="link" size="small" aria-label="更多操作" :style="width ? {width:`${width}px`,minWidth:`${width}px`} : undefined" @mouseenter="hovered=true" @mouseleave="leave" @focus="focused=true" @blur="blur" @click="suppress"><EllipsisOutlined /></a-button>
  </a-tooltip>
  <template #overlay><div @click.capture="closeMenu"><slot name="overlay" /></div></template>
 </a-dropdown>
</template>
<script setup lang="ts">
import {computed,ref} from 'vue'
import {EllipsisOutlined} from '@ant-design/icons-vue'
defineProps<{width?:number}>()
const menuOpen=ref(false),hovered=ref(false),focused=ref(false),suppressed=ref(false)
const hintOpen=computed(()=>!menuOpen.value&&!suppressed.value&&(hovered.value||focused.value))
function suppress(){suppressed.value=true}
function closeMenu(){suppress();menuOpen.value=false}
function menuChanged(open:boolean){menuOpen.value=open;if(open)suppress();else reset()}
function reset(){if(!hovered.value&&!focused.value&&!menuOpen.value)suppressed.value=false}
function leave(){hovered.value=false;reset()}
function blur(){focused.value=false;reset()}
</script>
