<template>
  <section v-for="group in groups" :key="group.title" :aria-label="group.title" class="reference-group">
    <h4>{{ group.title }}</h4>
    <span v-if="group.loading" role="status">读取中</span>
    <a-alert v-else-if="group.failed" type="error" message="功能引用读取失败">
      <template #action><a-button size="small" @click="group.load(group.page)">重试</a-button></template>
    </a-alert>
    <template v-else-if="group.rows.length">
      <p v-if="group.anchorParam === 'referenceSourceId'">所引功能的接口由目标资源维护。</p>
      <ul class="reference-list">
        <li v-for="row in group.rows" :key="row.id">
          <strong>{{ row.title || row.name }}</strong>
          <span>资源标识 {{ row.name }}</span>
          <span>所属页面路由 {{ row.pagePath || '—' }}</span>
        </li>
      </ul>
    </template>
    <span v-else>暂无可见记录</span>
    <a-pagination v-if="group.total > pageSize" size="small" :current="group.page"
      :page-size="pageSize" :total="group.total" :show-size-changer="false" @change="group.load" />
  </section>
</template>

<script setup lang="ts">
import { reactive, watch } from 'vue'
import { listCarrierPage, type CarrierItem } from '../../api/carrier'
import { useCarrierAuthorization } from '../../composables/useCarrierAuthorization'

const props = defineProps<{ ownerId: number }>()
const authorization = useCarrierAuthorization()
const pageSize = 10

function referenceGroup(title: string, anchorParam: 'referenceSourceId' | 'referenceTargetId') {
  const state = reactive({ title, anchorParam, rows: [] as CarrierItem[], total: 0, page: 1, loading: false, failed: false, load })
  let generation = 0
  async function load(page: number): Promise<void> {
    const request = ++generation
    const valid = authorization.capture('UI_ACTION', 'list')
    state.page = page
    state.rows = []
    state.failed = false
    state.loading = valid()
    if (!state.loading) return
    try {
      const result = await listCarrierPage('UI_ACTION', {
        [anchorParam]: props.ownerId, limit: pageSize, offset: (page - 1) * pageSize,
      })
      if (request !== generation || !valid()) return
      state.total = result.totalElements
      const lastPage = Math.max(1, Math.ceil(result.totalElements / pageSize))
      if (page > lastPage && result.totalElements) return load(lastPage)
      state.page = Math.min(page, lastPage)
      state.rows = result.content
    } catch {
      if (request === generation && valid()) state.failed = true
    } finally {
      if (request === generation) state.loading = false
    }
  }
  watch([() => props.ownerId, authorization.context], () => {
    state.total = 0
    void load(1)
  }, { immediate: true, flush: 'sync' })
  return state
}

const groups = [
  referenceGroup('引用的功能', 'referenceSourceId'),
  referenceGroup('引用此功能的入口', 'referenceTargetId'),
]
</script>

<style scoped>
.reference-group + .reference-group { margin-top: 16px; }
.reference-group h4 { margin: 0 0 8px; }
.reference-list { list-style: none; margin: 0; padding: 0; }
.reference-list li { display: grid; gap: 2px; padding: 6px 0; overflow-wrap: anywhere; }
.reference-list span { color: var(--ant-color-text-secondary, #595959); }
</style>
