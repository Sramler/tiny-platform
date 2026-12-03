<template>
 <div class="field-hint-control">
  <div class="field-hint-value"><slot /></div>
  <a-tooltip :title="text" :trigger="['hover','focus']" placement="topRight" :arrow-point-at-center="true" :auto-adjust-overflow="true" overlay-class-name="field-hint-tooltip">
   <button type="button" class="field-hint-icon" :aria-label="`${label}说明`"><InfoCircleOutlined /></button>
  </a-tooltip>
 </div>
</template>
<script setup lang="ts">
import {InfoCircleOutlined} from '@ant-design/icons-vue'
defineProps<{text:string;label:string}>()
</script>
<style scoped>
.field-hint-control{display:grid;grid-template-columns:minmax(0,1fr) 20px;gap:8px;align-items:center;width:100%}
.field-hint-value{min-width:0}.field-hint-value :deep(.ant-select),.field-hint-value :deep(.ant-input-number){width:100%}
.field-hint-icon{display:inline-flex;align-items:center;justify-content:center;width:20px;height:24px;padding:0;border:0;background:transparent;color:#8c8c8c;cursor:help}
.field-hint-icon:focus-visible{outline:2px solid #1677ff;outline-offset:2px;border-radius:3px}
</style>
<style>
/* Center the 16px arrow box on Tooltip's 20px target offset. */
.field-hint-tooltip.ant-tooltip-placement-topRight .ant-tooltip-arrow,
.field-hint-tooltip.ant-tooltip-placement-bottomRight .ant-tooltip-arrow {
  right: 12px;
}
</style>
