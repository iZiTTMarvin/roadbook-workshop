<template>
  <div class="page">
    <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:12px;margin-bottom:16px">
      <h2 style="font-family:var(--font-serif);margin:0">历史行程</h2>
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <el-input v-model="keyword" placeholder="搜索目的地或需求" clearable style="width:200px" />
        <el-select v-model="modeFilter" placeholder="全部模式" clearable style="width:130px">
          <el-option label="多智能体 MULTI" value="MULTI" />
          <el-option label="单智能体 SINGLE" value="SINGLE" />
        </el-select>
        <el-button @click="load">刷新</el-button>
      </div>
    </div>
    <el-table :data="filtered" style="width:100%;background:transparent">
      <el-table-column prop="destination" label="目的地" width="120">
        <template #default="{ row }">{{ row.destination || '待澄清' }}</template>
      </el-table-column>
      <el-table-column prop="days" label="天数" width="80">
        <template #default="{ row }">{{ row.days ? row.days + ' 天' : '-' }}</template>
      </el-table-column>
      <el-table-column prop="planMode" label="模式" width="110">
        <template #default="{ row }">
          <el-tag :type="row.planMode === 'MULTI' ? 'success' : 'info'" size="small">{{ row.planMode }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="status" label="状态" width="110">
        <template #default="{ row }">
          <el-tag :type="statusTag(row.status)" size="small">{{ row.status }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="latestVersion" label="版本" width="80">
        <template #default="{ row }">{{ row.latestVersion ? 'v' + row.latestVersion : '-' }}</template>
      </el-table-column>
      <el-table-column prop="rawInput" label="需求摘要" min-width="200" show-overflow-tooltip />
      <el-table-column prop="createdAt" label="创建时间" width="175" />
      <el-table-column label="操作" width="140">
        <template #default="{ row }">
          <el-button text type="primary" @click="open(row)">打开</el-button>
          <el-button text type="danger" :disabled="row.status === 'PLANNING'" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../api'

const rows = ref<any[]>([])
const keyword = ref('')
const modeFilter = ref('')
const router = useRouter()

const filtered = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return rows.value.filter((r) => {
    if (modeFilter.value && r.planMode !== modeFilter.value) return false
    if (!kw) return true
    return (
      String(r.destination || '').toLowerCase().includes(kw) ||
      String(r.rawInput || '').toLowerCase().includes(kw)
    )
  })
})

function statusTag(st: string) {
  if (st === 'READY') return 'success'
  if (st === 'WARN' || st === 'CLARIFY') return 'warning'
  if (st === 'FAILED') return 'danger'
  return 'info'
}

onMounted(load)
async function load() {
  rows.value = (await api.myTrips()) as any
}
function open(row: any) {
  router.push({ path: '/', query: { taskId: row.taskId } })
}
async function remove(row: any) {
  try {
    await ElMessageBox.confirm(`确认删除「${row.destination || String(row.rawInput || '').slice(0, 18) || '该行程'}」及其所有历史版本？`, '删除确认', {
      type: 'warning',
    })
  } catch {
    return
  }
  await api.deleteTrip(row.taskId)
  ElMessage.success('历史行程已删除')
  await load()
}
</script>
