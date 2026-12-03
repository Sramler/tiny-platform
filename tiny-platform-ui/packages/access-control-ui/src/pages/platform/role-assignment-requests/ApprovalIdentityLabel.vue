<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{
  name?: string | null
  identifier?: string | null
  fallback?: string | number | null
}>()

const name = computed(() => props.name?.trim())
const identifier = computed(() => props.identifier?.trim())
</script>

<template>
  <span class="approval-identity">
    <span>{{ name || identifier || fallback || '—' }}</span>
    <span v-if="name && identifier && identifier !== name" class="approval-identifier">{{ identifier }}</span>
  </span>
</template>

<style scoped>
.approval-identity {
  display: block;
  overflow-wrap: anywhere;
}

.approval-identifier {
  display: block;
  font-size: 0.9em;
  color: var(--color-text-secondary, #595959);
}
</style>
