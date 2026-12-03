<template>
  <span v-if="!resourceId">保存资源后配置业务权限</span>
  <span v-else-if="!allowed">无权读取</span>
  <span v-else-if="loading">读取中</span>
  <span v-else-if="failed">读取失败</span>
  <a-tooltip v-else :title="summary"><span>{{ summary }}</span></a-tooltip>
</template>
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { getCarrierRequirements } from '../../api/carrier'
import { getMenuRequirements } from '../../api/menu'
import { useCarrierAuthorization } from '../../composables/useCarrierAuthorization'
import { useMenuAuthorization } from '../../composables/useMenuAuthorization'
const props = defineProps<{ kind: 'MENU' | 'UI_ACTION' | 'API_ENDPOINT'; resourceId?: number }>()
const carrier = useCarrierAuthorization(), menu = useMenuAuthorization()
const allowed = computed(() => props.kind === 'MENU' ? menu.allows('requirements:view') : carrier.allows(props.kind, 'requirements:view'))
const loading = ref(false), failed = ref(false), summary = ref('—')
let generation = 0
watch([() => props.kind, () => props.resourceId, allowed, carrier.identityScopeKey], async () => {
  const attempt = ++generation
  summary.value = '—'; failed.value = false; loading.value = false
  if (!props.resourceId || !allowed.value) return
  loading.value = true
  try {
    const result = props.kind === 'MENU' ? await getMenuRequirements(props.resourceId) : await getCarrierRequirements(props.kind, props.resourceId)
    if (attempt !== generation) return
    const groups = new Map<number, string[]>()
    for (const row of result.values) {
      const values = groups.get(row.group) || []
      values.push(`${row.negated ? '非 ' : ''}${row.permissionCode || `权限 ID ${row.requiredPermissionId}`}`)
      groups.set(row.group, values)
    }
    summary.value = [...groups.values()].map(values => values.join(' 且 ')).join(' 或 ') || '—'
  } catch { if (attempt === generation) failed.value = true }
  finally { if (attempt === generation) loading.value = false }
}, { immediate: true })
</script>
