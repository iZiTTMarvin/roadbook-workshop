<template>
  <el-dialog
    v-model="visible"
    title="版本差异对比"
    width="min(760px, 92vw)"
    class="clean-dialog diff-dialog"
    append-to-body
  >
    <div v-if="versions.length" class="diff-dialog-body">
      <div class="diff-toolbar">
        <label>
          <span>基准版本</span>
          <el-select v-model="store.diff.base" size="small" style="width: 96px">
            <el-option v-for="v in versions" :key="v.versionNo" :label="'v' + v.versionNo" :value="v.versionNo" />
          </el-select>
        </label>
        <span class="diff-arrow">→</span>
        <label>
          <span>目标版本</span>
          <el-select v-model="store.diff.target" size="small" style="width: 96px">
            <el-option v-for="v in versions" :key="v.versionNo" :label="'v' + v.versionNo" :value="v.versionNo" />
          </el-select>
        </label>
      </div>

      <div v-if="diffSummary" class="diff-body">
        <div class="diff-budget-bar">
          <span>总预算：¥{{ diffSummary.baseTotal.toLocaleString() }} → <b>¥{{ diffSummary.targetTotal.toLocaleString() }}</b></span>
          <span class="delta-pill" :class="{ up: diffSummary.budgetDelta > 0 }">
            {{ diffSummary.budgetDelta >= 0 ? '+' : '-' }}¥{{ Math.abs(diffSummary.budgetDelta).toLocaleString() }}
          </span>
          <span class="changed-count">{{ changedDaysCount }} 天有变化</span>
        </div>

        <div v-for="day in diffSummary.days" :key="day.dayIndex" class="diff-day" :class="{ changed: day.changed }">
          <div class="diff-day-hd">
            <b>第 {{ day.dayIndex }} 天</b>
            <span class="diff-status-tag" :class="day.changed ? 'changed' : 'same'">
              {{ day.changed ? '已调整' : '未受影响' }}
            </span>
          </div>
          <div v-if="day.changed" class="diff-items">
            <div v-for="r in day.removed" :key="'r' + r" class="diff-rem">− 移除 {{ r.replace(':', ' · ') }}</div>
            <div v-for="a in day.added" :key="'a' + a" class="diff-add">+ 新增 {{ a.replace(':', ' · ') }}</div>
            <div v-if="!day.removed.length && !day.added.length" class="diff-muted">仅调整顺序或当日主题</div>
          </div>
          <div v-else class="diff-muted">{{ day.kept.map((s: string) => s.split(':')[1] || s).join(' → ') }}</div>
        </div>
      </div>
    </div>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useWorkspaceStore } from '../../stores/workspace'
import { safeParseJson } from '../../utils/format'

const store = useWorkspaceStore()

const visible = computed({
  get: () => store.diff.open,
  set: (v: boolean) => { store.diff.open = v },
})

const versions = computed(() => {
  const sess = store.sessions[store.diff.taskId]
  return [...(sess?.detail?.versions || [])].sort((a: any, b: any) => a.versionNo - b.versionNo)
})

function namesOf(draft: any, d: number): string[] {
  const day = draft?.days?.find((x: any) => x.dayIndex === d)
  return (day?.items || []).map((i: any) => `${i.timeSlot || ''}:${i.name || ''}`)
}

const diffSummary = computed(() => {
  const bv = versions.value.find((v: any) => v.versionNo === store.diff.base)
  const tv = versions.value.find((v: any) => v.versionNo === store.diff.target)
  if (!bv || !tv) return null
  const bd = safeParseJson(bv.itineraryJson)
  const td = safeParseJson(tv.itineraryJson)
  const bb = safeParseJson(bv.budgetJson)
  const tb = safeParseJson(tv.budgetJson)
  const maxDays = Math.max(bd?.days?.length || 0, td?.days?.length || 0)
  const days = []
  for (let d = 1; d <= maxDays; d++) {
    const bNames = namesOf(bd, d)
    const tNames = namesOf(td, d)
    const bSet = new Set(bNames)
    const tSet = new Set(tNames)
    const removed = bNames.filter((n) => !tSet.has(n))
    const added = tNames.filter((n) => !bSet.has(n))
    days.push({
      dayIndex: d,
      changed: removed.length > 0 || added.length > 0 || bd?.days?.find((x: any) => x.dayIndex === d)?.theme !== td?.days?.find((x: any) => x.dayIndex === d)?.theme,
      removed,
      added,
      kept: tNames,
    })
  }
  const baseTotal = Number(bb?.total || 0)
  const targetTotal = Number(tb?.total || 0)
  return { baseTotal, targetTotal, budgetDelta: targetTotal - baseTotal, days }
})

const changedDaysCount = computed(() => diffSummary.value?.days.filter((d) => d.changed).length || 0)
</script>

<style scoped>
.diff-dialog-body {
  color: var(--text-primary);
}
.diff-toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
}
.diff-toolbar label {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--text-secondary);
}
.diff-arrow {
  color: var(--text-muted);
}
.diff-budget-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--surface-shell);
  border: 1px solid var(--border);
  font-size: 13.5px;
  margin-bottom: 12px;
}
.delta-pill {
  font-size: 12px;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: 99px;
  background: rgba(15, 118, 110, 0.1);
  color: var(--accent);
  font-variant-numeric: tabular-nums;
}
.delta-pill.up {
  background: rgba(217, 119, 6, 0.12);
  color: #b45309;
}
.changed-count {
  margin-left: auto;
  font-size: 12px;
  color: var(--text-muted);
}
.diff-day {
  border: 1px solid var(--border);
  border-radius: 10px;
  padding: 12px 14px;
  margin-bottom: 10px;
  background: #fff;
}
.diff-day.changed {
  border-color: rgba(15, 118, 110, 0.25);
  background: rgba(15, 118, 110, 0.02);
}
.diff-day-hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13.5px;
  margin-bottom: 6px;
}
.diff-status-tag {
  font-size: 11.5px;
  padding: 2px 8px;
  border-radius: 99px;
}
.diff-status-tag.changed {
  background: rgba(15, 118, 110, 0.1);
  color: var(--accent);
}
.diff-status-tag.same {
  background: var(--surface-shell);
  color: var(--text-muted);
}
.diff-items {
  font-size: 13px;
  line-height: 1.8;
}
.diff-add { color: #0f766e; }
.diff-rem { color: #dc2626; text-decoration: line-through; }
.diff-muted {
  font-size: 12.5px;
  color: var(--text-muted);
}
</style>
