<template>
  <div class="page">
    <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px">
      <h2 style="font-family:var(--font-serif);margin:0">后台运维与实验监控</h2>
      <el-button @click="loadAll">刷新全部</el-button>
    </div>

    <el-tabs v-model="activeTab">
      <el-tab-pane label="用户账户" name="users">
        <el-table :data="users">
          <el-table-column prop="id" label="ID" width="70" />
          <el-table-column prop="username" label="账号" width="140" />
          <el-table-column prop="nickname" label="昵称" width="140" />
          <el-table-column prop="role" label="角色" width="100">
            <template #default="{ row }">
              <el-tag :type="row.role === 'ADMIN' ? 'danger' : 'info'" size="small">{{ row.role }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="status" label="状态" width="90">
            <template #default="{ row }">
              <el-tag :type="row.status === 1 ? 'success' : 'danger'" size="small">
                {{ row.status === 1 ? '正常' : '停用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="createdAt" label="注册时间" width="175" />
          <el-table-column label="操作" width="120">
            <template #default="{ row }">
              <el-button
                text
                :type="row.status === 1 ? 'danger' : 'primary'"
                :disabled="row.id === auth.profile?.userId"
                @click="toggle(row)"
              >
                {{ row.status === 1 ? '停用' : '启用' }}
              </el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane label="规划任务" name="tasks">
        <el-table :data="tasks">
          <el-table-column prop="taskId" label="任务号" width="180" show-overflow-tooltip />
          <el-table-column prop="destination" label="目的地" width="100" />
          <el-table-column prop="days" label="天数" width="70" />
          <el-table-column prop="planMode" label="模式" width="95">
            <template #default="{ row }">
              <el-tag :type="row.planMode === 'MULTI' ? 'success' : 'info'" size="small">{{ row.planMode }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="status" label="状态" width="100" />
          <el-table-column prop="latestVersion" label="版本" width="70" />
          <el-table-column prop="createdAt" label="创建时间" width="175" />
          <el-table-column label="操作" width="160">
            <template #default="{ row }">
              <el-button text type="primary" @click="inspectTraces(row.taskId)">查 Trace</el-button>
              <el-button text @click="openTask(row.taskId)">看路书</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane label="城市攻略库" name="guides">
        <div style="display:flex;gap:10px;flex-wrap:wrap;margin-bottom:12px">
          <el-button type="primary" @click="openGuideDialog()">新增攻略</el-button>
          <el-button @click="refresh">清理高德数据缓存</el-button>
          <el-input v-model="guideCityFilter" placeholder="按城市筛选" clearable style="width:160px" @change="loadGuides" />
        </div>
        <el-table :data="guides">
          <el-table-column prop="city" label="城市" width="90" />
          <el-table-column prop="title" label="标题 / 景点" width="180" />
          <el-table-column prop="indoor" label="室内" width="70">
            <template #default="{ row }">{{ row.indoor === 1 ? '是' : '否' }}</template>
          </el-table-column>
          <el-table-column prop="tags" label="标签" width="130" />
          <el-table-column prop="content" label="贴士内容" min-width="220" />
          <el-table-column label="操作" width="130">
            <template #default="{ row }">
              <el-button text type="primary" @click="openGuideDialog(row)">编辑</el-button>
              <el-button text type="danger" @click="removeGuide(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane label="运行日志与配额" name="traces">
        <div class="metric-grid">
          <div class="metric-card">
            <div class="m-label">高德接口模式</div>
            <div class="m-val">{{ quota.amapMock ? 'Mock 离线' : 'Live 实况' }}</div>
            <div class="m-sub">QPS 上限 {{ quota.amapQps ?? '-' }} · TTL {{ quota.amapCacheTtl ?? '-' }}s</div>
          </div>
          <div class="metric-card">
            <div class="m-label">大语言模型引擎</div>
            <div class="m-val">{{ quota.llmEnabled ? '已启用' : '规则兜底' }}</div>
            <div class="m-sub">{{ quota.llmModel || '-' }} · 累计 {{ quota.totalTokens ?? 0 }} tokens</div>
          </div>
          <div class="metric-card">
            <div class="m-label">Redis 实时探活</div>
            <div class="m-val" :style="{ color: quota.redisPing ? 'var(--celadon-deep)' : 'var(--seal)' }">
              {{ quota.redisPing ? 'PONG 正常' : '连接异常' }}
            </div>
            <div class="m-sub">JS 地图 Key：{{ quota.amapJsKeyConfigured ? '已配置' : '纸上投影' }}</div>
          </div>
          <div class="metric-card">
            <div class="m-label">任务与 Trace 总量</div>
            <div class="m-val">{{ quota.taskCount ?? 0 }} / {{ quota.traceCount ?? 0 }}</div>
            <div class="m-sub">今日 Trace：{{ quota.todayTraceCount ?? 0 }} · 用户：{{ quota.userCount ?? 0 }}</div>
          </div>
        </div>

        <div style="display:flex;gap:8px;flex-wrap:wrap;margin-bottom:12px">
          <el-input v-model="traceFilter.taskId" placeholder="按任务号 taskId 筛选" clearable style="width:240px" />
          <el-select v-model="traceFilter.agentName" placeholder="全部智能体" clearable style="width:170px">
            <el-option v-for="a in agentNames" :key="a" :label="a" :value="a" />
          </el-select>
          <el-select v-model="traceFilter.status" placeholder="全部状态" clearable style="width:120px">
            <el-option label="ok" value="ok" />
            <el-option label="reject" value="reject" />
            <el-option label="warn" value="warn" />
            <el-option label="clarify" value="clarify" />
          </el-select>
          <el-button type="primary" @click="loadTraces">查询 Trace</el-button>
        </div>

        <el-table :data="traces" max-height="420">
          <el-table-column prop="taskId" label="任务" width="160" show-overflow-tooltip />
          <el-table-column prop="agentName" label="智能体" width="150" />
          <el-table-column prop="toolName" label="工具" width="110" />
          <el-table-column prop="latencyMs" label="耗时ms" width="85" />
          <el-table-column prop="tokenUsage" label="Tokens" width="85">
            <template #default="{ row }">{{ row.tokenUsage ?? '-' }}</template>
          </el-table-column>
          <el-table-column prop="status" label="状态" width="85">
            <template #default="{ row }">
              <el-tag :type="row.status === 'ok' ? 'success' : 'warning'" size="small">{{ row.status }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="message" label="摘要" min-width="180" show-overflow-tooltip />
        </el-table>
      </el-tab-pane>

      <el-tab-pane label="MULTI / SINGLE 对比实验" name="metrics">
        <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;flex-wrap:wrap;gap:8px">
          <span style="font-size:13px;color:var(--ink-soft)">按最新单轮落库 Trace 自动统计，可直接复制 Markdown 表格写入论文第 6 章。</span>
          <el-button type="primary" @click="copyMarkdownTable" :disabled="!metricsRows.length">复制 Markdown 实验表</el-button>
        </div>
        <div class="metric-grid" v-if="metricsSummary">
          <div class="metric-card">
            <div class="m-label">多智能体 MULTI（{{ metricsSummary.MULTI?.count ?? 0 }} 次）</div>
            <div class="m-val">回验率 {{ metricsSummary.MULTI?.avgVerifyRate ?? 0 }}%</div>
            <div class="m-sub">
              均耗时 {{ metricsSummary.MULTI?.avgLatencyMs ?? 0 }}ms · 工具 {{ metricsSummary.MULTI?.avgToolCalls ?? 0 }} 次 ·
              回流 {{ metricsSummary.MULTI?.avgReplans ?? 0 }} 次 · 通过率 {{ metricsSummary.MULTI?.passRate ?? 0 }}%
            </div>
          </div>
          <div class="metric-card">
            <div class="m-label">单智能体基线 SINGLE（{{ metricsSummary.SINGLE?.count ?? 0 }} 次）</div>
            <div class="m-val">回验率 {{ metricsSummary.SINGLE?.avgVerifyRate ?? 0 }}%</div>
            <div class="m-sub">
              均耗时 {{ metricsSummary.SINGLE?.avgLatencyMs ?? 0 }}ms · 工具 {{ metricsSummary.SINGLE?.avgToolCalls ?? 0 }} 次 ·
              回流 {{ metricsSummary.SINGLE?.avgReplans ?? 0 }} 次 · 通过率 {{ metricsSummary.SINGLE?.passRate ?? 0 }}%
            </div>
          </div>
        </div>
        <el-table :data="metricsRows" max-height="420">
          <el-table-column prop="destination" label="城市" width="90" />
          <el-table-column prop="days" label="天数" width="65" />
          <el-table-column prop="planMode" label="模式" width="90" />
          <el-table-column prop="latencyMs" label="时延ms" width="85" />
          <el-table-column prop="toolCalls" label="工具次数" width="90" />
          <el-table-column prop="replans" label="回流次数" width="90" />
          <el-table-column label="可回验景点" width="120">
            <template #default="{ row }">{{ row.poiVerified }}/{{ row.poiTotal }} ({{ row.verifyRate }}%)</template>
          </el-table-column>
          <el-table-column prop="tokens" label="Tokens" width="85" />
          <el-table-column label="约束满足" width="95">
            <template #default="{ row }">
              <el-tag :type="row.passed ? 'success' : 'warning'" size="small">{{ row.passed ? '通过' : '未通过' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="createdAt" label="时间" width="170" />
        </el-table>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="guideDialogVisible" :title="guideForm.id ? '编辑城市攻略' : '新增城市攻略'" width="520px">
      <el-form label-position="top">
        <el-form-item label="城市（必填）">
          <el-input v-model="guideForm.city" placeholder="如：杭州" maxlength="64" />
        </el-form-item>
        <el-form-item label="标题 / 对应景点（必填）">
          <el-input v-model="guideForm.title" placeholder="如：中国茶叶博物馆" maxlength="128" />
        </el-form-item>
        <div style="display:grid;grid-template-columns:1fr 1fr;gap:10px">
          <el-form-item label="高德 POI ID（可选）">
            <el-input v-model="guideForm.poiId" placeholder="如：hz-tea-museum" />
          </el-form-item>
          <el-form-item label="标签（逗号分隔）">
            <el-input v-model="guideForm.tags" placeholder="如：室内,免费,雨天替补" />
          </el-form-item>
          <el-form-item label="经度 lng（-180 ~ 180）">
            <el-input v-model="guideForm.lng" placeholder="如：120.1180" />
          </el-form-item>
          <el-form-item label="纬度 lat（-90 ~ 90）">
            <el-input v-model="guideForm.lat" placeholder="如：30.2360" />
          </el-form-item>
        </div>
        <el-form-item label="是否为室内场所（雨天可用）">
          <el-switch v-model="guideForm.indoorBool" active-text="室内" inactive-text="户外" />
        </el-form-item>
        <el-form-item label="攻略贴士内容">
          <el-input v-model="guideForm.content" type="textarea" :rows="3" placeholder="开放时间、预约提醒、避坑建议等" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="guideDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingGuide" @click="submitGuide">保存攻略</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../api'
import { useAuthStore } from '../stores/auth'

const agentNames = ['IntentRouter', 'GeoWeatherCollector', 'ItineraryPlanner', 'BudgetAccountant', 'Critic', 'LocalPatch', 'SingleAgent']

const auth = useAuthStore()
const router = useRouter()
const activeTab = ref('users')
const users = ref<any[]>([])
const tasks = ref<any[]>([])
const guides = ref<any[]>([])
const traces = ref<any[]>([])
const quota = ref<any>({})
const metricsSummary = ref<any>(null)
const metricsRows = ref<any[]>([])

const guideCityFilter = ref('')
const traceFilter = reactive({ taskId: '', agentName: '', status: '' })

const guideDialogVisible = ref(false)
const savingGuide = ref(false)
const guideForm = reactive({
  id: null as number | null,
  city: '',
  title: '',
  poiId: '',
  lng: '',
  lat: '',
  tags: '',
  content: '',
  indoorBool: false,
})

onMounted(loadAll)

async function loadAll() {
  const results = await Promise.allSettled([
    api.adminUsers(),
    api.adminTasks(),
    api.adminGuides(guideCityFilter.value || undefined),
    api.traces(cleanTraceFilter()),
    api.quota(),
    api.adminMetrics(),
  ])
  if (results[0].status === 'fulfilled') users.value = (results[0].value as any) || []
  if (results[1].status === 'fulfilled') tasks.value = (results[1].value as any) || []
  if (results[2].status === 'fulfilled') guides.value = (results[2].value as any) || []
  if (results[3].status === 'fulfilled') traces.value = (results[3].value as any) || []
  if (results[4].status === 'fulfilled') quota.value = (results[4].value as any) || {}
  if (results[5].status === 'fulfilled') {
    const m: any = results[5].value
    metricsSummary.value = m?.summary || null
    metricsRows.value = m?.rows || []
  }
}

function cleanTraceFilter() {
  const p: Record<string, string> = {}
  if (traceFilter.taskId.trim()) p.taskId = traceFilter.taskId.trim()
  if (traceFilter.agentName) p.agentName = traceFilter.agentName
  if (traceFilter.status) p.status = traceFilter.status
  return p
}

async function loadGuides() {
  guides.value = ((await api.adminGuides(guideCityFilter.value.trim() || undefined)) as any) || []
}

async function loadTraces() {
  traces.value = ((await api.traces(cleanTraceFilter())) as any) || []
}

function inspectTraces(taskId: string) {
  traceFilter.taskId = taskId
  activeTab.value = 'traces'
  loadTraces()
}

function openTask(taskId: string) {
  router.push({ path: '/', query: { taskId } })
}

async function toggle(row: any) {
  const nextStatus = row.status === 1 ? 0 : 1
  try {
    await ElMessageBox.confirm(
      `确认${nextStatus === 0 ? '停用并强制下线' : '启用'}账号「${row.username}」？`,
      '账户状态变更',
      { type: 'warning' },
    )
  } catch {
    return
  }
  await api.toggleUser(row.id, nextStatus)
  ElMessage.success(nextStatus === 0 ? '已停用并下线该账号' : '账号已启用')
  await loadAll()
}

async function refresh() {
  const res: any = await api.refreshCache()
  ElMessage.success(`已清理高德数据缓存键 ${res?.removedKeys ?? 0} 条`)
  await loadAll()
}

function openGuideDialog(row?: any) {
  if (row) {
    guideForm.id = row.id
    guideForm.city = row.city || ''
    guideForm.title = row.title || ''
    guideForm.poiId = row.poiId || ''
    guideForm.lng = row.lng != null ? String(row.lng) : ''
    guideForm.lat = row.lat != null ? String(row.lat) : ''
    guideForm.tags = row.tags || ''
    guideForm.content = row.content || ''
    guideForm.indoorBool = row.indoor === 1
  } else {
    guideForm.id = null
    guideForm.city = ''
    guideForm.title = ''
    guideForm.poiId = ''
    guideForm.lng = ''
    guideForm.lat = ''
    guideForm.tags = ''
    guideForm.content = ''
    guideForm.indoorBool = false
  }
  guideDialogVisible.value = true
}

async function submitGuide() {
  if (!guideForm.city.trim() || !guideForm.title.trim()) {
    ElMessage.warning('请填写城市与标题')
    return
  }
  const rawLng = guideForm.lng.trim()
  const rawLat = guideForm.lat.trim()
  if ((rawLng === '') !== (rawLat === '')) {
    ElMessage.warning('经度与纬度必须同时填写或同时留空')
    return
  }
  let lngVal: number | null = null
  let latVal: number | null = null
  if (rawLng !== '') {
    lngVal = Number(rawLng)
    latVal = Number(rawLat)
    if (!Number.isFinite(lngVal) || lngVal < -180 || lngVal > 180) {
      ElMessage.warning('经度须为 -180 到 180 之间的合法数字')
      return
    }
    if (!Number.isFinite(latVal) || latVal < -90 || latVal > 90) {
      ElMessage.warning('纬度须为 -90 到 90 之间的合法数字')
      return
    }
  }

  savingGuide.value = true
  try {
    await api.saveGuide({
      id: guideForm.id,
      city: guideForm.city.trim(),
      title: guideForm.title.trim(),
      poiId: guideForm.poiId.trim() || null,
      lng: lngVal,
      lat: latVal,
      tags: guideForm.tags.trim() || null,
      content: guideForm.content.trim() || null,
      indoor: guideForm.indoorBool ? 1 : 0,
    })
    guideDialogVisible.value = false
    ElMessage.success(guideForm.id ? '攻略已更新' : '攻略已新增')
    await loadGuides()
  } finally {
    savingGuide.value = false
  }
}

async function removeGuide(row: any) {
  try {
    await ElMessageBox.confirm(`确认删除攻略「${row.city} · ${row.title}」？`, '删除确认', { type: 'warning' })
  } catch {
    return
  }
  await api.deleteGuide(row.id)
  ElMessage.success('攻略已删除')
  await loadGuides()
}

async function copyMarkdownTable() {
  const header = '| 用例 | 模式 | 时延ms | 工具次数 | 回流 | 可回验景点 | Tokens | 约束是否满足 |\n| --- | --- | --- | --- | --- | --- | --- | --- |'
  const lines = metricsRows.value.map(
    (r) =>
      `| ${r.destination || '-'}${r.days || ''}日 | ${r.planMode} | ${r.latencyMs} | ${r.toolCalls} | ${r.replans} | ${r.poiVerified}/${r.poiTotal} (${r.verifyRate}%) | ${r.tokens} | ${r.passed ? '是' : '否'} |`,
  )
  const text = [header, ...lines].join('\n')
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(text)
    } else {
      const ta = document.createElement('textarea')
      ta.value = text
      ta.style.position = 'fixed'
      ta.style.opacity = '0'
      document.body.appendChild(ta)
      ta.select()
      document.execCommand('copy')
      document.body.removeChild(ta)
    }
    ElMessage.success('已复制 Markdown 实验表格到剪贴板')
  } catch {
    ElMessage.error('复制失败，请手动选中表格内容')
  }
}
</script>
