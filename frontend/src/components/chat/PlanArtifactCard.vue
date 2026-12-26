<template>
  <div class="artifact-card" :class="{ latest: isCurrent }" @click="open('plan')">
    <div class="ac-icon"><AppIcon name="map" :size="19" /></div>

    <div class="ac-info">
      <div class="ac-title-row">
        <span class="ac-title">{{ title }}</span>
        <span class="ver-chip">v{{ versionObj.versionNo }}</span>
      </div>
      <div class="ac-meta">
        <span v-if="budget?.total != null" class="meta-budget">¥{{ Number(budget.total).toLocaleString() }}</span>
        <span
          v-if="budgetPercent != null"
          class="budget-mini-bar"
          :class="{ over: isOverBudget }"
          :title="budgetTooltip"
        >
          <i :style="{ width: budgetPercent + '%' }"></i>
        </span>
        <span
          v-if="poiVerified"
          class="verified-icon"
          :class="{ warn: !poiPassed }"
          :title="poiTooltip"
        >
          <AppIcon :name="poiPassed ? 'check-circle' : 'alert-circle'" :size="13" />
        </span>
      </div>
    </div>

    <div class="ac-tail">
      <AppIcon name="chevron-right" :size="16" class="ac-chevron" />
      <div class="ac-hover-actions" @click.stop>
        <button class="act-icon-btn" type="button" title="查看日程路书" @click="open('plan')">
          <AppIcon name="calendar" :size="15" />
        </button>
        <button class="act-icon-btn" type="button" title="地图路线" @click="open('map')">
          <AppIcon name="map" :size="15" />
        </button>
        <button v-if="versionsCount > 1" class="act-icon-btn" type="button" title="版本对比" @click="store.openDiff(taskId)">
          <AppIcon name="git-compare" :size="15" />
        </button>
        <el-dropdown trigger="click" placement="bottom-end" @command="onExport">
          <button class="act-icon-btn" type="button" :disabled="exportingPdf" title="导出" @click.stop>
            <AppIcon v-if="exportingPdf" name="loader" :size="15" class="spin-icon" />
            <AppIcon v-else name="download" :size="15" />
          </button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="md">Markdown (.md)</el-dropdown-item>
              <el-dropdown-item command="html">网页路书 (.html)</el-dropdown-item>
              <el-dropdown-item command="pdf">PDF (.pdf)</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import AppIcon from '../AppIcon.vue'
import { useWorkspaceStore } from '../../stores/workspace'
import { safeParseJson } from '../../utils/format'
import { exportRoadbookFile, exportRoadbookPdf } from '../../utils/export'

const props = defineProps<{
  versionObj: any
  taskId: string
  isCurrent: boolean
  versionsCount: number
  fallbackCity?: string
}>()

const store = useWorkspaceStore()
const exportingPdf = ref(false)

const draft = computed(() => safeParseJson(props.versionObj?.itineraryJson))
const budget = computed(() => safeParseJson(props.versionObj?.budgetJson))
const critique = computed(() => safeParseJson(props.versionObj?.critiqueJson))

const title = computed(() => {
  const city = draft.value?.destination || props.fallbackCity || '目的地'
  const days = draft.value?.days?.length || 0
  return `${city}${days ? ` · ${days} 天` : ''}路书`
})

const isOverBudget = computed(() => !!budget.value?.overBudget)
const budgetPercent = computed(() => {
  const b = budget.value
  if (!b || b.limit == null || Number(b.limit) <= 0) return null
  return Math.min(100, Math.max(6, Math.round((Number(b.total || 0) / Number(b.limit)) * 100)))
})

const budgetTooltip = computed(() => {
  const b = budget.value
  if (!b) return ''
  if (b.limit == null || Number(b.limit) <= 0) return `预计 ¥${b.total}`
  const diff = Number(b.limit) - Number(b.total || 0)
  return `预计 ¥${b.total} / 上限 ¥${b.limit}（${diff >= 0 ? `结余 ¥${Math.round(diff)}` : `超支 ¥${Math.abs(Math.round(diff))}`}）`
})

const poiVerified = computed(() => !!critique.value && Number(critique.value.poiTotal) > 0)
const poiPassed = computed(() => !!critique.value?.passed)
const poiTooltip = computed(() => {
  const c = critique.value
  if (!c) return ''
  return `POI 回验 ${c.poiVerified ?? 0}/${c.poiTotal} · ${c.passed ? '约束检查通过' : '部分偏好带提示保留'}`
})

function open(tab: 'plan' | 'map') {
  store.openCanvas(props.taskId, props.versionObj.versionNo, tab)
}

async function onExport(kind: string) {
  const ver = props.versionObj.versionNo
  if (kind === 'pdf') {
    exportingPdf.value = true
    try {
      await exportRoadbookPdf(props.taskId, ver)
    } catch (e: any) {
      ElMessage.error(e?.message || 'PDF 导出失败，请尝试导出 HTML 后打印')
    } finally {
      exportingPdf.value = false
    }
    return
  }
  await exportRoadbookFile(props.taskId, kind as 'md' | 'html', ver)
}
</script>

<style scoped>
.artifact-card {
  position: relative;
  margin-top: 12px;
  max-width: 420px;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 11px 14px;
  border: 1px solid var(--border-strong);
  border-radius: 14px;
  background: #fff;
  cursor: pointer;
  transition: border-color 170ms ease, background-color 170ms ease, box-shadow 170ms ease;
}
.artifact-card:hover {
  border-color: rgba(15, 118, 110, 0.32);
  background: #fdfefe;
  box-shadow: 0 4px 14px rgba(15, 118, 110, 0.06);
}
.ac-icon {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  background: var(--accent-soft);
  color: var(--accent);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.ac-info {
  flex: 1;
  min-width: 0;
}
.ac-title-row {
  display: flex;
  align-items: center;
  gap: 7px;
}
.ac-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ver-chip {
  font-size: 11px;
  font-weight: 500;
  color: var(--text-muted);
  background: var(--surface-shell);
  border-radius: 5px;
  padding: 1px 5px;
  font-variant-numeric: tabular-nums;
  flex-shrink: 0;
}
.ac-meta {
  margin-top: 5px;
  display: flex;
  align-items: center;
  gap: 7px;
}
.meta-budget {
  font-size: 12px;
  color: var(--text-secondary);
  font-variant-numeric: tabular-nums;
}
.budget-mini-bar {
  width: 42px;
  height: 4px;
  border-radius: 99px;
  background: var(--surface-sunken);
  overflow: hidden;
  display: inline-block;
}
.budget-mini-bar i {
  display: block;
  height: 100%;
  background: var(--accent);
  border-radius: 99px;
}
.budget-mini-bar.over i { background: #d97706; }
.verified-icon {
  display: inline-flex;
  color: var(--accent);
  opacity: 0.75;
}
.verified-icon.warn { color: #d97706; }

.ac-tail {
  position: relative;
  display: flex;
  align-items: center;
  min-height: 28px;
  flex-shrink: 0;
}
.ac-chevron {
  color: var(--text-muted);
  transition: opacity 140ms ease;
}
.ac-hover-actions {
  position: absolute;
  right: -6px;
  top: 50%;
  transform: translateY(-50%);
  display: flex;
  align-items: center;
  gap: 2px;
  padding: 3px;
  border-radius: 10px;
  background: #fff;
  border: 1px solid var(--border);
  box-shadow: 0 4px 12px rgba(15, 23, 20, 0.07);
  opacity: 0;
  pointer-events: none;
  transition: opacity 160ms ease;
}
.artifact-card:hover .ac-hover-actions,
.artifact-card:focus-within .ac-hover-actions {
  opacity: 1;
  pointer-events: auto;
}
.artifact-card:hover .ac-chevron {
  opacity: 0;
}
.act-icon-btn {
  width: 28px;
  height: 28px;
  border: 0;
  border-radius: 7px;
  background: transparent;
  color: var(--text-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: background-color 130ms ease, color 130ms ease;
}
.act-icon-btn:hover {
  background: var(--accent-soft);
  color: var(--accent);
}
.spin-icon { animation: spin 1.1s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }

@media (hover: none) {
  .ac-chevron { display: none; }
  .ac-hover-actions {
    position: static;
    transform: none;
    opacity: 1;
    pointer-events: auto;
    box-shadow: none;
    border-color: transparent;
    padding: 0;
    background: transparent;
  }
}
</style>
