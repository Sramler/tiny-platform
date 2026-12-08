<template>
  <section class="http-resource-attributes" aria-label="接口资源属性">
    <section aria-label="只读资源详情" class="readonly-details">
      <h3>只读资源详情</h3>
      <p>已部署接口的持久化资源属性（只读），不代表当前用户已有业务权限。业务权限在资源关联的“业务权限”页签维护；此处实际执行动作只读。</p>
      <dl v-if="endpoint" class="detail-grid" aria-label="接口基本信息">
        <div><dt>资源名称</dt><dd>{{ endpoint.title || endpoint.name || '—' }}</dd></div>
        <div><dt>资源标识</dt><dd>{{ endpoint.name }}</dd></div>
        <div><dt>请求方法</dt><dd>{{ endpoint.method || '—' }}</dd></div>
        <div><dt>资源状态</dt><dd>{{ endpoint.enabled ? '启用' : '停用' }}</dd></div>
        <div class="full-width"><dt>接口路径</dt><dd><code>{{ endpoint.uri || '—' }}</code></dd></div>
      </dl>
      <h4>部署与执行约束</h4>
      <dl class="detail-grid">
        <div><dt>登记状态</dt><dd>{{ status }}</dd></div>
        <template v-if="attributes?.status === 'REGISTERED' && (!attributes.variants || attributes.variants.length < 2)">
          <div><dt>声明标识</dt><dd>{{ attributes.bindingId || '未提供' }}</dd></div>
          <template v-if="attributes.attributesAvailable">
            <div><dt>作用域</dt><dd>{{ attributes.scope || '未声明' }}</dd></div>
            <div><dt>凭据检查位置</dt><dd>{{ credential }}</dd></div>
            <div class="full-width"><dt>租户执行检查点</dt><dd>{{ attributes.tenantExecutionPoint || '不适用' }}</dd></div>
            <div class="full-width"><dt>平台执行检查点</dt><dd>{{ attributes.platformExecutionPoint || '不适用' }}</dd></div>
            <div class="full-width"><dt>目标资源表达式</dt><dd><code>{{ attributes.resourceExpression || '未声明' }}</code></dd></div>
          </template>
          <div v-else class="full-width"><dd>此声明尚未提供结构化属性，不能据此推定没有安全限制。</dd></div>
        </template>
      </dl>
      <template v-if="attributes?.status === 'REGISTERED'">
        <section v-if="(attributes.variants?.length || 0) > 1" v-for="variant in attributes.variants" :key="`${variant.bindingId}:${variant.method}:${variant.template}`" class="variant-details">
          <h4>接口分支：{{ variant.method }} {{ variant.template }}</h4>
          <dl class="detail-grid">
            <div><dt>声明标识</dt><dd>{{ variant.bindingId }}</dd></div>
            <div><dt>作用域</dt><dd>{{ variant.scope }}</dd></div>
            <div class="full-width"><dt>租户执行检查点</dt><dd>{{ variant.tenantExecutionPoint }}</dd></div>
            <div class="full-width"><dt>平台执行检查点</dt><dd>{{ variant.platformExecutionPoint }}</dd></div>
            <div class="full-width"><dt>目标资源表达式</dt><dd><code>{{ variant.resourceExpression }}</code></dd></div>
            <div class="full-width"><dt>凭据检查位置</dt><dd>{{ credentialLabel(variant.credentialAdmission) }}</dd></div>
          </dl>
        </section>
      </template>
      <template v-if="attributes?.status === 'REGISTERED' && attributes.attributesAvailable">
        <h4>关联业务操作与属性</h4>
        <section v-for="variant in attributes.variants || []" :key="`operations:${variant.bindingId}:${variant.method}:${variant.template}`" class="operation-details">
          <p v-if="(attributes.variants?.length || 0) > 1">{{ variant.method }} {{ variant.template }}</p>
          <template v-if="variant.executionCommands?.length">
            <section v-for="command in variant.executionCommands" :key="command.commandKey" :aria-label="`执行命令 ${command.commandKey}`">
              <h4>{{ command.commandKey }}</h4>
              <OperationResourceAttributesPanel v-if="variant.scope !== 'PLATFORM'" label="租户" :operation="command.tenantOperation" :show-verification="false" :show-workload-dependencies="workloadScope === 'TENANT'" />
              <OperationResourceAttributesPanel v-if="variant.scope !== 'TENANT'" label="平台" :operation="command.platformOperation" :show-verification="false" :show-workload-dependencies="workloadScope === 'PLATFORM'" />
            </section>
          </template>
          <template v-else>
            <OperationResourceAttributesPanel v-if="variant.scope !== 'PLATFORM'" label="租户" :operation="variant.tenantOperation" :show-verification="false" :show-workload-dependencies="workloadScope === 'TENANT'" />
            <OperationResourceAttributesPanel v-if="variant.scope !== 'TENANT'" label="平台" :operation="variant.platformOperation" :show-verification="false" :show-workload-dependencies="workloadScope === 'PLATFORM'" />
          </template>
        </section>
      </template>
    </section>

  </section>
</template>
<script setup lang="ts">
import { computed } from 'vue'
import type { CarrierItem, HttpResourceAttributes } from '../../api/carrier'
import OperationResourceAttributesPanel from './OperationResourceAttributesPanel.vue'
const props = defineProps<{ attributes?: HttpResourceAttributes | null; endpoint?: CarrierItem; resourceTenantId?: number | null }>()
// A shared route describes both branches. Workload declarations are projected for this carrier only.
const workloadScope = computed(() => {
  const tenantId = props.resourceTenantId === undefined ? props.endpoint?.tenantId : props.resourceTenantId
  if (tenantId === undefined) return undefined
  return tenantId === null ? 'PLATFORM' : 'TENANT'
})
const status = computed(() => ({ REGISTERED: '已登记', UNREGISTERED: '未匹配资源登记', AMBIGUOUS: '声明存在歧义' })[props.attributes?.status || 'UNREGISTERED'])
const credentialLabel = (value: string | null | undefined) => ({ SCOPE_ONLY: 'HTTP 作用域准入', FINAL_PEP: '最终业务检查点', HTTP_AND_FINAL_PEP: 'HTTP 与最终业务检查点' })[value as 'SCOPE_ONLY'] || value || '未声明'
const credential = computed(() => credentialLabel(props.attributes?.credentialAdmission))

</script>
<style scoped>
.http-resource-attributes { white-space: normal; min-width: 0; color: var(--text-color, #262626); }
h3 { margin: 0 0 12px; font-size: 16px; } h4 { margin: 16px 0 10px; font-size: 14px; overflow-wrap: anywhere; }
p { color: #595959; margin: 8px 0 16px; line-height: 1.6; }
.detail-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px 24px; margin: 12px 0 20px; }
.detail-grid > div { min-width: 0; }.detail-grid .full-width { grid-column: 1 / -1; }
dt { color: #595959; margin-bottom: 4px; } dd { margin: 0; overflow-wrap: anywhere; } code { white-space: pre-wrap; }
.variant-details, .operation-details { padding: 0 16px; border-left: 2px solid #f0f0f0; }
.verification-settings { margin-top: 24px; padding-top: 24px; border-top: 1px solid #d9d9d9; }
.verification-operation { padding: 16px; border: 1px solid #d9d9d9; border-radius: 6px; margin: 12px 0; }
.verification-operation h4 { margin-top: 0; }
@media (max-width: 600px) { .detail-grid { grid-template-columns: minmax(0, 1fr); }.verification-operation { padding: 12px; } }
</style>
