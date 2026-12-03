<template>
  <div>
    <label v-if="dataScope && attributes.some(attribute => attribute.namespace === 'ENVIRONMENT')">
      <input type="checkbox" aria-label="显示高级条件" :checked="advanced || hasEnvironment" :disabled="disabled || hasEnvironment" @change="advanced = ($event.target as HTMLInputElement).checked" />
      显示高级条件
    </label>
    <p v-if="dataScope && (advanced || hasEnvironment)">环境条件用于高级治理，不是数据范围；业务操作二次验证请在资源安全配置中维护。已有条件保持不变。</p>
    <a-alert v-if="unrecognized" type="warning" message="现有条件无法按当前属性目录编辑，原配置已保留。请先核对配置版本。" />
    <PolicyConditionNode v-else :node="draft" :attributes="visibleAttributes" :disabled="disabled" @update:node="change" />
    <a-alert v-if="error" type="error" :message="error" role="alert" />
  </div>
</template>
<script setup lang="ts">
import {computed,ref,watch} from 'vue'
import type {GrantConditionAttribute} from '../../api/role'
import PolicyConditionNode from './PolicyConditionNode.vue'
import {emptyCondition,conditionError,type ConditionNode} from './conditionDocument'
const props=defineProps<{modelValue:string;draftValue?:string;attributes:GrantConditionAttribute[];disabled?:boolean;dataScope?:boolean}>()
const emit=defineEmits<{'update:modelValue':[string];'draft-change':[string];validity:[boolean];dirty:[]}>()
const draft=ref<ConditionNode>(emptyCondition('equal')),error=ref(''),unrecognized=ref(false)
const advanced=ref(false)
const hasEnvironment=computed(()=>JSON.stringify(draft.value).includes('"namespace":"ENVIRONMENT"'))
const visibleAttributes=computed(()=>!props.dataScope || advanced.value || hasEnvironment.value ? props.attributes : props.attributes.filter(attribute=>attribute.namespace!=='ENVIRONMENT'))
let lastEmitted:string|undefined
let lastDraft:string|undefined
let lastAttributes = ''
watch(()=>[props.modelValue,props.draftValue,props.attributes] as const,()=>{
  const attributeKey = JSON.stringify(props.attributes)
  const attributesChanged = attributeKey !== lastAttributes
  lastAttributes = attributeKey
  if(props.modelValue===lastEmitted && (props.draftValue===undefined || props.draftValue===lastDraft) && !attributesChanged)return
  // Optional local drafts retain incomplete input across editor changes; only modelValue is saveable.
  if(props.draftValue!==undefined){
    try{
      const value=JSON.parse(props.draftValue)
      if(!value || typeof value.kind!=='string')throw new Error('Invalid local draft')
      draft.value=value;error.value=conditionError(value,props.attributes);unrecognized.value=false
      emit('validity',!error.value)
      if(error.value && props.modelValue){lastEmitted='';emit('update:modelValue','')}
      return
    }catch{unrecognized.value=true;emit('validity',false);return}
  }
  if(props.modelValue===lastEmitted && attributesChanged) {
    error.value=conditionError(draft.value,props.attributes);unrecognized.value=!!error.value;emit('validity',!error.value);
    if(error.value){lastEmitted='';emit('update:modelValue','')}
    return
  }
  unrecognized.value=false;error.value=''
  if(!props.modelValue){draft.value=emptyCondition('equal');emit('validity',false);return}
  try{const value=JSON.parse(props.modelValue);if(conditionError(value,props.attributes))unrecognized.value=true;else draft.value=value}catch{unrecognized.value=true}
  emit('validity',!unrecognized.value)
},{immediate:true,deep:true})
function change(value:ConditionNode){draft.value=value;error.value=conditionError(value,props.attributes);lastDraft=JSON.stringify(value);lastEmitted=error.value?'':lastDraft;emit('dirty');emit('draft-change',lastDraft);emit('validity',!error.value);emit('update:modelValue',lastEmitted)}
</script>
