<template>
  <div class="condition-node">
    <a-select aria-label="条件类型" :value="node.kind" :options="conditionKinds" :disabled="disabled" @update:value="kind => update(emptyCondition(String(kind)))" />
    <a-select v-if="node.kind === 'constant'" aria-label="固定范围" :value="String(node.value)" :options="[{value:'false',label:'不允许任何对象'},{value:'true',label:'全部符合策略的对象'}]" :disabled="disabled" @update:value="value => patch({value:value === 'true'})" />
    <template v-else-if="node.kind === 'all' || node.kind === 'any'">
      <div v-for="(child,index) in node.conditions" :key="index" class="condition-child">
        <PolicyConditionNode :node="child" :attributes="attributes" :disabled="disabled" :depth="depth+1" @update:node="value => replaceChild(Number(index),value)" />
        <a-button :disabled="disabled" aria-label="删除条件" @click="removeChild(Number(index))">删除条件</a-button>
      </div>
      <a-button :disabled="disabled || depth >= 15 || node.conditions.length >= 64" @click="patch({conditions:[...node.conditions,emptyCondition('equal')]})">增加条件</a-button>
    </template>
    <PolicyConditionNode v-else-if="node.kind === 'not'" :node="node.condition" :attributes="attributes" :disabled="disabled" :depth="depth+1" @update:node="condition => patch({condition})" />
    <template v-else>
      <a-select aria-label="条件属性" :value="key(node.attribute || node.left)" :options="options" :disabled="disabled" show-search @update:value="chooseLeft" />
      <a-select v-if="node.kind==='compare' || node.kind==='compareAttributes'" aria-label="比较方式" :value="node.operator" :options="operators" :disabled="disabled" @update:value="operator => patch({operator})" />
      <a-select v-if="node.kind==='same' || node.kind==='compareAttributes'" aria-label="对比属性" :value="key(node.right)" :options="rightOptions" :disabled="disabled" @update:value="v => patch({right:find(v)})" />
      <a-select v-else-if="leftType==='FLAG'" aria-label="条件值" :value="String(node.expected?.value)" :options="[{value:'true',label:'是'},{value:'false',label:'否'}]" :disabled="disabled" @update:value="value => patch({expected:{kind:'flag',value:value === 'true'}})" />
      <a-input v-else aria-label="条件值" :value="node.expected?.value" :disabled="disabled" :placeholder="leftType==='INTEGER'?'输入整数':'输入匹配值'" @update:value="value => patch({expected:{kind:leftType==='INTEGER'?'integer':'text',value}})" />
    </template>
  </div>
</template>
<script setup lang="ts">
import {computed} from 'vue'
import type {GrantConditionAttribute} from '../../api/role'
import {conditionKinds,emptyCondition,type ConditionNode} from './conditionDocument'
const props=withDefaults(defineProps<{node:ConditionNode;attributes:GrantConditionAttribute[];disabled?:boolean;depth?:number}>(),{depth:0})
const emit=defineEmits<{ 'update:node':[ConditionNode] }>()
const key=(a:any)=>a?`${a.namespace}.${a.name}`:undefined
const find=(value:any)=>{const a=props.attributes.find(a=>key(a)===value);return a?{namespace:a.namespace,name:a.name}:null}
const leftType=computed(()=>props.attributes.find(a=>key(a)===key(props.node.attribute||props.node.left))?.type)
const options=computed(()=>props.attributes.filter(a=>!props.node.kind.startsWith('compare')||a.type==='INTEGER').map(a=>({value:key(a),label:`${a.namespace==='RESOURCE'?'对象':a.namespace==='SUBJECT'?'主体':'环境'} · ${a.name} (${a.type})`})))
const rightOptions=computed(()=>options.value.filter(a=>props.attributes.find(b=>key(b)===a.value)?.type===leftType.value))
const operators=[{value:'LT',label:'小于'},{value:'LTE',label:'小于等于'},{value:'GT',label:'大于'},{value:'GTE',label:'大于等于'}]
function update(n:ConditionNode){emit('update:node',n)}
function patch(p:Record<string,unknown>){update({...props.node,...p})}
function chooseLeft(v:any){const a=find(v),type=props.attributes.find(x=>key(x)===v)?.type;if(props.node.kind==='same'||props.node.kind==='compareAttributes')patch({left:a,right:null});else patch({attribute:a,expected:{kind:type==='FLAG'?'flag':type==='INTEGER'?'integer':'text',value:type==='FLAG'?false:''}})}
function replaceChild(index:number,value:ConditionNode){patch({conditions:props.node.conditions.map((c:ConditionNode,i:number)=>i===index?value:c)})}
function removeChild(index:number){patch({conditions:props.node.conditions.filter((_:unknown,i:number)=>i!==index)})}
</script>
<style scoped>
.condition-node{display:flex;flex-direction:column;gap:8px;min-width:0}.condition-child{padding:12px;border-left:2px solid var(--ant-color-border,#d9d9d9)}
</style>
