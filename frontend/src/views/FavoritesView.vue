<template>
  <div class="page">
    <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:12px;margin-bottom:16px">
      <h2 style="font-family:var(--font-serif);margin:0">景点收藏</h2>
      <el-input v-model="keyword" placeholder="按城市或景点名筛选" clearable style="width:240px" />
    </div>
    <el-empty v-if="!filtered.length" description="还没有匹配的收藏景点" />
    <div class="panel" v-for="row in filtered" :key="row.id" style="margin-bottom:12px">
      <div class="panel-hd">
        <h2>
          {{ row.title }}
          <small style="margin-left:8px">{{ row.city }}</small>
        </h2>
        <div style="display:flex;gap:8px">
          <el-button text type="primary" @click="planCity(row)">去规划此城</el-button>
          <el-button text type="danger" @click="remove(row.id)">移除</el-button>
        </div>
      </div>
      <div style="padding:12px 16px;color:var(--ink-soft);font-size:13px;line-height:1.6">
        <div>{{ row.content || '暂无备注' }}</div>
        <div v-if="row.poiId || row.lng" style="margin-top:4px;font-size:12px">
          <span v-if="row.poiId">高德 POI：{{ row.poiId }}</span>
          <span v-if="row.lng && row.lat" style="margin-left:12px">坐标：{{ row.lng }}, {{ row.lat }}</span>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { api } from '../api'

const router = useRouter()
const rows = ref<any[]>([])
const keyword = ref('')

const filtered = computed(() => {
  const kw = keyword.value.trim()
  if (!kw) return rows.value
  return rows.value.filter(
    (r) => String(r.city || '').includes(kw) || String(r.title || '').includes(kw) || String(r.content || '').includes(kw),
  )
})

onMounted(load)
async function load() {
  rows.value = (await api.favorites()) as any
}
async function remove(id: number) {
  await api.removeFavorite(id)
  ElMessage.success('已移出收藏夹')
  await load()
}
function planCity(row: any) {
  router.push({ path: '/', query: { city: row.city, poi: row.title } })
}
</script>
