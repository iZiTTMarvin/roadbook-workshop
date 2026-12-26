<template>
  <div class="canvas-panel">
    <div class="canvas-hd">
      <div class="canvas-hd-left">
        <span class="canvas-title">{{ headerTitle }}</span>
      </div>
      <div class="canvas-hd-right">
        <el-select
          v-if="versions.length"
          v-model="selectedVersion"
          size="small"
          class="ver-select"
          style="width: 84px"
          title="切换路书版本"
        >
          <el-option v-for="v in versions" :key="v.versionNo" :label="'v' + v.versionNo" :value="v.versionNo" />
        </el-select>
        <button v-if="versions.length > 1" class="icon-btn sm" type="button" title="版本对比" @click="store.openDiff(taskId)">
          <AppIcon name="git-compare" :size="15" />
        </button>
        <el-dropdown trigger="click" placement="bottom-end" @command="onExport">
          <button class="icon-btn sm" type="button" :disabled="!selectedVersion || exportingPdf" title="导出" @click.stop>
            <AppIcon v-if="exportingPdf" name="loader" :size="15" class="spin-icon" />
            <AppIcon v-else name="download" :size="15" />
          </button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="md">导出 Markdown (.md)</el-dropdown-item>
              <el-dropdown-item command="html">导出网页路书 (.html)</el-dropdown-item>
              <el-dropdown-item command="pdf">导出 PDF (.pdf)</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <button class="icon-btn sm close-canvas" type="button" title="关闭画布" @click="store.closeCanvas()">
          <AppIcon name="x" :size="17" />
        </button>
      </div>
    </div>

    <div class="canvas-tabs-row">
      <div class="seg-tabs" role="tablist">
        <button
          type="button"
          role="tab"
          class="seg-btn"
          :class="{ on: store.canvas.tab === 'plan' }"
          :aria-selected="store.canvas.tab === 'plan'"
          @click="store.canvas.tab = 'plan'"
        >
          <AppIcon name="calendar" :size="14" />日程
        </button>
        <button
          type="button"
          role="tab"
          class="seg-btn"
          :class="{ on: store.canvas.tab === 'map' }"
          :aria-selected="store.canvas.tab === 'map'"
          @click="store.canvas.tab = 'map'"
        >
          <AppIcon name="map" :size="14" />地图
        </button>
      </div>

      <div v-if="dayIndexes.length" class="day-filter-strip">
        <button
          class="day-pill"
          type="button"
          :class="{ on: store.canvas.activeDay == null }"
          @click="store.canvas.activeDay = null"
        >全程</button>
        <button
          v-for="d in dayIndexes"
          :key="d"
          class="day-pill"
          type="button"
          :title="`第 ${d} 天`"
          :class="{ on: store.canvas.activeDay === d }"
          @click="store.canvas.activeDay = store.canvas.activeDay === d ? null : d"
        >
          <i class="day-dot" :style="{ background: colorForDay(d) }"></i>{{ d }}
        </button>
      </div>
    </div>

    <div class="canvas-body">
      <div v-show="store.canvas.tab === 'plan'" class="plan-scroll">
        <PlanBoard
          :draft="draft"
          :budget="budget"
          :packing="packing"
          :critique="critique"
          :active-day="store.canvas.activeDay"
          :selected-key="store.canvas.selectedKey"
          :favorite-keys="store.favoriteSet"
          @select="onSelectStop"
          @fav-item="onFav"
        />
      </div>

      <div v-if="store.canvas.tab === 'map'" class="map-pane">
        <TripMap
          :items="versionItems"
          :active-day="store.canvas.activeDay"
          :selected-key="store.canvas.selectedKey"
          @select="onSelectStop"
        />
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import AppIcon from '../AppIcon.vue'
import PlanBoard from '../PlanBoard.vue'
import TripMap from '../TripMap.vue'
import { useWorkspaceStore } from '../../stores/workspace'
import { safeParseJson } from '../../utils/format'
import { exportRoadbookFile, exportRoadbookPdf } from '../../utils/export'

const DAY_COLORS = ['#0f766e', '#d97706', '#2563eb', '#7c3aed', '#dc2626', '#0891b2']

const store = useWorkspaceStore()
const exportingPdf = ref(false)

const taskId = computed(() => store.canvas.taskId || store.activeTaskId)
const session = computed(() => store.sessions[taskId.value] || null)
const versions = computed(() => {
  const vs = session.value?.detail?.versions || []
  return [...vs].sort((a: any, b: any) => a.versionNo - b.versionNo)
})

const selectedVersion = computed({
  get: () => store.canvas.version || versions.value[versions.value.length - 1]?.versionNo || 0,
  set: (v: number) => {
    store.canvas.version = Number(v)
    store.canvas.activeDay = null
    store.canvas.selectedKey = null
    if (taskId.value && v) store.loadVersionItems(taskId.value, Number(v))
  },
})

const versionObj = computed(() => versions.value.find((v: any) => v.versionNo === selectedVersion.value))
const draft = computed(() => safeParseJson(versionObj.value?.itineraryJson))
const budget = computed(() => safeParseJson(versionObj.value?.budgetJson))
const packing = computed(() => safeParseJson(versionObj.value?.packingJson))
const critique = computed(() => safeParseJson(versionObj.value?.critiqueJson))
const headerTitle = computed(() => {
  const city = draft.value?.destination || session.value?.detail?.session?.destination
  return city ? `${city}路书` : '路书画布'
})

const versionItems = computed(() => session.value?.itemsByVersion?.[selectedVersion.value] || [])
const dayIndexes = computed(() => (draft.value?.days || []).map((d: any) => Number(d.dayIndex)).filter(Boolean))

watch(
  [taskId, selectedVersion],
  ([id, ver]) => {
    if (id && ver) store.loadVersionItems(id, ver)
  },
  { immediate: true },
)

function colorForDay(day: number) {
  return DAY_COLORS[Math.max(0, (day || 1) - 1) % DAY_COLORS.length]
}

function onSelectStop(item: any) {
  if (!item) {
    store.canvas.selectedKey = null
    return
  }
  store.canvas.selectedKey = `${item.dayIndex || 1}-${item.seq || 0}-${item.name || ''}`
  if (item.dayIndex) store.canvas.activeDay = Number(item.dayIndex)
}

function onFav(item: any) {
  store.addFav(item, session.value, draft.value?.destination || undefined)
}

async function onExport(kind: string) {
  if (!taskId.value || !selectedVersion.value) return
  const ver = Number(selectedVersion.value)
  if (kind === 'pdf') {
    exportingPdf.value = true
    try {
      await exportRoadbookPdf(taskId.value, ver)
    } catch (e: any) {
      ElMessage.error(e?.message || 'PDF 导出失败，请尝试导出 HTML 后打印')
    } finally {
      exportingPdf.value = false
    }
    return
  }
  await exportRoadbookFile(taskId.value, kind as 'md' | 'html', ver)
}
</script>

<style scoped>
.canvas-panel {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  background: var(--surface-shell);
  overflow: hidden;
}
.canvas-hd {
  min-height: 54px;
  padding: 0 16px;
  background: #fff;
  border-bottom: 1px solid var(--border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
  flex-shrink: 0;
}
.canvas-hd-left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.canvas-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--text-primary);
}
.canvas-hd-right {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-left: auto;
}
.close-canvas {
  margin-left: 2px;
}

.canvas-tabs-row {
  background: #fff;
  border-bottom: 1px solid var(--border);
  padding: 10px 16px;
  display: flex;
  flex-direction: column;
  gap: 9px;
  flex-shrink: 0;
}
.seg-tabs {
  display: inline-flex;
  align-self: flex-start;
  background: var(--surface-sunken);
  padding: 3px;
  border-radius: 10px;
  gap: 2px;
}
.seg-btn {
  height: 30px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0 14px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--text-secondary);
  font-size: 12.5px;
  font-weight: 500;
  font-family: inherit;
  cursor: pointer;
  transition: all 180ms cubic-bezier(0.16, 1, 0.3, 1);
}
.seg-btn:hover {
  color: var(--text-primary);
}
.seg-btn.on {
  background: #fff;
  color: var(--accent);
  box-shadow: 0 1px 4px rgba(0, 0, 0, 0.08);
}

.day-filter-strip {
  display: flex;
  align-items: center;
  gap: 6px;
  overflow-x: auto;
  scrollbar-width: none;
  padding-bottom: 1px;
}
.day-filter-strip::-webkit-scrollbar { display: none; }
.day-pill {
  height: 27px;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 0 10px;
  border-radius: 99px;
  border: 1px solid var(--border);
  background: #fff;
  color: var(--text-secondary);
  font-size: 12px;
  font-family: inherit;
  white-space: nowrap;
  cursor: pointer;
  transition: all 150ms ease;
}
.day-pill:hover {
  border-color: rgba(15, 118, 110, 0.35);
}
.day-pill.on {
  background: var(--accent-soft);
  border-color: rgba(15, 118, 110, 0.25);
  color: var(--accent);
  font-weight: 500;
}
.day-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  display: inline-block;
}

.canvas-body {
  flex: 1;
  min-height: 0;
  position: relative;
}
.plan-scroll {
  height: 100%;
  overflow-y: auto;
  scrollbar-width: thin;
}
.map-pane {
  height: 100%;
  position: relative;
  background: #eef5f3;
}
.spin-icon { animation: spin 1.1s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }
</style>
