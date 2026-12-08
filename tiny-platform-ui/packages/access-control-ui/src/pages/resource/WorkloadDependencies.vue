<template>
  <div aria-label="后台服务依赖">
    <dl v-for="dependency in dependencies" :key="`${dependency.executionPoint}:${dependency.workloadCode}:${dependency.phase}`" class="workload-details">
      <dt>后台服务</dt>
      <dd>{{ dependency.displayName }}（<code>{{ dependency.workloadCode }}</code>）</dd>
      <dt>使用阶段</dt>
      <dd>{{ dependency.phase === 'SUBMIT' ? '提交任务时' : dependency.phase }}</dd>
      <dt>执行点</dt>
      <dd><code>{{ dependency.executionPoint }}</code></dd>
    </dl>
    <p v-if="!dependencies">后台服务依赖声明未提供</p>
    <p v-else-if="!dependencies.length">此执行点未声明后台服务依赖</p>
  </div>
</template>

<script setup lang="ts">
import type { WorkloadDependency } from '../../api/carrier'

defineProps<{ dependencies?: WorkloadDependency[] }>()
</script>

<style scoped>
.workload-details { display: grid; grid-template-columns: max-content minmax(0, 1fr); gap: 4px 12px; margin: 8px 0; }
.workload-details dd { margin: 0; overflow-wrap: anywhere; }
</style>
