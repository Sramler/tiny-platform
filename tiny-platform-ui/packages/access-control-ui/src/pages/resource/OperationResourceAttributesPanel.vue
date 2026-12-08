<template>
  <section :aria-label="`${label}业务操作属性`">
    <strong>{{ label }}业务操作</strong>
    <template v-if="operation?.status === 'REGISTERED'">
      <dl>
        <dt>权限标识</dt><dd>{{ operation.action }}</dd>
        <dt>资源类型</dt><dd>{{ operation.resourceType }}</dd>
      </dl>
      <WorkloadDependencies v-if="showWorkloadDependencies" :dependencies="operation.workloadDependencies" />
      <OperationVerificationEditor v-if="showVerification && apiEndpointId && operation.action && scope" :api-endpoint-id="apiEndpointId" :action="operation.action" :scope="scope" />
      <details>
        <summary>可用于策略条件的属性（{{ operation.attributes.length }}）</summary>
        <table>
          <thead><tr><th>属性来源</th><th>属性名</th><th>类型</th></tr></thead>
          <tbody><tr v-for="attribute in operation.attributes" :key="`${attribute.namespace}:${attribute.name}`">
            <td>{{ namespaceLabel(attribute.namespace) }}</td><td>{{ attribute.name }}</td><td>{{ typeLabel(attribute.type) }}</td>
          </tr></tbody>
        </table>
      </details>
      <p>这里只展示入口关联的操作；执行时还会校验目标对象及关联业务。属性值由服务端取得，不能在此填写。</p>
    </template>
    <p v-else-if="operation?.status === 'NOT_APPLICABLE'">此作用域不适用。</p>
    <p v-else>入口未关联单一业务操作，不能据此推定没有权限或二次验证要求。</p>
  </section>
</template>
<script setup lang="ts">
import OperationVerificationEditor from './OperationVerificationEditor.vue'
import WorkloadDependencies from './WorkloadDependencies.vue'
import type { OperationResourceAttributes } from '../../api/carrier'
withDefaults(defineProps<{ label: string; operation?: OperationResourceAttributes | null; apiEndpointId?: number; scope?: string; showVerification?: boolean; showWorkloadDependencies?: boolean }>(), { showVerification: true, showWorkloadDependencies: true })
const namespaceLabel = (value: string) => ({ SUBJECT: '主体', RESOURCE: '目标资源', ENVIRONMENT: '可信环境' })[value as 'SUBJECT'] || value
const typeLabel = (value: string) => ({ TEXT: '文本', FLAG: '布尔', INTEGER: '整数' })[value as 'TEXT'] || value
</script>
<style scoped>
section { margin: 12px 0; color: var(--text-color, #262626); }
dl { display: grid; grid-template-columns: 100px minmax(0, 1fr); gap: 4px 12px; }
dd { margin: 0; overflow-wrap: anywhere; }
table { width: 100%; margin-top: 8px; border-collapse: collapse; }
th, td { padding: 4px 8px; text-align: left; border-bottom: 1px solid #ddd; overflow-wrap: anywhere; }
summary { cursor: pointer; }
p { color: #595959; margin: 8px 0; }
</style>
