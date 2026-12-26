<template>
  <div class="plan-board">
    <div v-if="!draft" class="board-empty">选择版本后，路书详情会显示在这里。</div>
    <template v-else>
      <section v-if="critique" class="board-card verify-card">
        <div class="verify-head">
          <div class="verify-title">
            <AppIcon :name="critique.passed ? 'check-circle' : 'alert-circle'" :size="16" />
            <span>自反思与事实核验</span>
          </div>
          <span class="status-badge" :class="critique.passed ? 'ok' : 'warn'">
            {{ critique.passed ? '约束通过' : '带提示落库' }}
          </span>
        </div>
        <div class="verify-stats" v-if="Number(critique.poiTotal) > 0">
          <span class="muted">高德 POI 回验</span>
          <b>{{ critique.poiVerified ?? 0 }} / {{ critique.poiTotal }}（{{ verifyRate }}%）</b>
        </div>
        <div v-if="Number(critique.poiTotal) > 0" class="progress-track">
          <div class="progress-fill" :class="{ low: verifyRate < 80 }" :style="{ width: verifyRate + '%' }"></div>
        </div>
        <ul v-if="critique.issues?.length" class="issue-list">
          <li v-for="(iss, idx) in critique.issues" :key="idx">{{ iss }}</li>
        </ul>
      </section>

      <section
        v-for="day in visibleDays"
        :key="day.dayIndex"
        class="board-card day-card"
      >
        <div class="day-head">
          <div class="day-head-left">
            <span class="day-color-dot" :style="{ background: colorForDay(day.dayIndex) }"></span>
            <b>第 {{ day.dayIndex }} 天</b>
            <span class="day-theme">{{ day.theme }}</span>
          </div>
          <span class="day-date">{{ day.date }}</span>
        </div>
        <div class="day-weather">
          <AppIcon name="cloud" :size="13" />
          <span>{{ day.weather || '天气未知' }}</span>
        </div>

        <div class="stop-list">
          <div
            v-for="entry in indexedItems(day)"
            :key="entry.key"
            class="stop-item"
            :class="{ selected: selectedKey === entry.key }"
            @click="$emit('select', { ...entry.item, dayIndex: day.dayIndex, seq: entry.seq })"
          >
            <span class="stop-slot">{{ entry.item.timeSlot }}</span>
            <div class="stop-info">
              <div class="stop-name-row">
                <span class="stop-name">{{ entry.item.name }}</span>
                <span v-if="entry.item.indoor && entry.item.type === 'attraction'" class="indoor-tag">室内</span>
              </div>
              <div v-if="entry.item.notes && selectedKey === entry.key" class="stop-notes">{{ cleanNote(entry.item.notes) }}</div>
            </div>
            <div class="stop-right">
              <span class="stop-cost">{{ costLabel(entry.item) }}</span>
              <button
                v-if="entry.item.type === 'attraction'"
                type="button"
                class="fav-btn"
                :class="{ saved: isFavorited(entry.item) }"
                :title="isFavorited(entry.item) ? '已收藏' : '收藏景点'"
                @click.stop="$emit('fav-item', entry.item)"
              >
                <AppIcon name="heart" :size="14" />
              </button>
            </div>
          </div>
        </div>
      </section>

      <section v-if="budget" class="board-card budget-card">
        <div class="card-title-row">
          <h3>分档预算</h3>
          <span class="budget-total">¥{{ Number(budget.total || 0).toLocaleString() }}</span>
        </div>
        <div v-if="budget.limit != null && Number(budget.limit) > 0" class="budget-limit-wrap">
          <div class="progress-track">
            <div class="progress-fill" :class="{ low: budget.overBudget }" :style="{ width: budgetPercent + '%' }"></div>
          </div>
          <div class="budget-limit-text" :class="{ 'warn-text': budget.overBudget }">
            {{ budget.overBudget
              ? `超出硬预算 ¥${budget.limit}（超 ¥${Math.round(Number(budget.total) - Number(budget.limit))}）`
              : `预算上限 ¥${Number(budget.limit).toLocaleString()} · 结余 ¥${Math.max(0, Math.round(Number(budget.limit) - Number(budget.total)))}` }}
          </div>
        </div>
        <div class="budget-grid">
          <div class="budget-cell"><span>住宿</span><b>¥{{ budget.lodging }}</b></div>
          <div class="budget-cell"><span>餐饮</span><b>¥{{ budget.food }}</b></div>
          <div class="budget-cell"><span>交通</span><b>¥{{ budget.transport }}</b></div>
          <div class="budget-cell"><span>门票</span><b>¥{{ budget.ticket }}</b></div>
        </div>
      </section>

      <section v-if="draft.cityTips?.length" class="board-card">
        <div class="card-title-row"><h3>城市精选攻略</h3></div>
        <ul class="tip-list">
          <li v-for="(tip, idx) in draft.cityTips" :key="idx">{{ tip }}</li>
        </ul>
      </section>

      <section v-if="packing" class="board-card">
        <div class="card-title-row"><h3>行前清单</h3></div>
        <div class="packing-list">
          <div v-if="packing.clothes?.length" class="packing-row"><span>衣物</span><p>{{ packing.clothes.join(' · ') }}</p></div>
          <div v-if="packing.documents?.length" class="packing-row"><span>证件</span><p>{{ packing.documents.join(' · ') }}</p></div>
          <div v-if="packing.extras?.length" class="packing-row"><span>备品</span><p>{{ packing.extras.join(' · ') }}</p></div>
        </div>
      </section>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import AppIcon from './AppIcon.vue'

const DAY_COLORS = ['#0f766e', '#d97706', '#2563eb', '#7c3aed', '#dc2626', '#0891b2']

const props = defineProps<{
  draft: any
  budget: any
  packing: any
  critique?: any
  activeDay?: number | null
  selectedKey?: string | null
  favoriteKeys?: Set<string>
}>()

defineEmits<{
  day: [value: number | null]
  select: [item: any]
  'fav-item': [item: any]
}>()

function colorForDay(day: number) {
  return DAY_COLORS[Math.max(0, (day || 1) - 1) % DAY_COLORS.length]
}

function costLabel(item: any) {
  if (item.cost) return `¥${item.cost}`
  if (item.type === 'attraction') return '免费'
  return ''
}

function cleanNote(raw: string) {
  // 去掉数据源里“城市:室内:免费:”这类冒号标签前缀，只在选中景点时展示干净备注
  return raw.replace(/^(?:[^:：]{1,20}:){2,}/, '').replace(/^(?:[^:：]{1,20}：){2,}/, '')
}

function isFavorited(item: any) {
  if (!props.favoriteKeys) return false
  return (item.poiId && props.favoriteKeys.has(item.poiId)) || props.favoriteKeys.has(item.name)
}

const seqOffsetByDay = computed(() => {
  const map = new Map<number, number>()
  let offset = 0
  for (const d of props.draft?.days || []) {
    map.set(d.dayIndex, offset)
    offset += (d.items || []).length
  }
  return map
})

function indexedItems(day: any) {
  const base = seqOffsetByDay.value.get(day.dayIndex) || 0
  return (day.items || []).map((item: any, idx: number) => {
    const seq = base + idx + 1
    return { item, seq, key: `${day.dayIndex}-${seq}-${item.name || ''}` }
  })
}

const verifyRate = computed(() => {
  const total = Number(props.critique?.poiTotal || 0)
  const verified = Number(props.critique?.poiVerified || 0)
  if (!total) return 0
  return Math.round((verified / total) * 100)
})

const budgetPercent = computed(() => {
  const total = Number(props.budget?.total || 0)
  const limit = Number(props.budget?.limit || 0)
  if (!limit) return 0
  return Math.min(100, Math.round((total / limit) * 100))
})

const visibleDays = computed(() => {
  const days = props.draft?.days || []
  if (props.activeDay == null) return days
  return days.filter((d: any) => d.dayIndex === props.activeDay)
})
</script>

<style scoped>
.plan-board {
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.board-empty {
  padding: 32px 16px;
  text-align: center;
  font-size: 13px;
  color: var(--text-muted);
}
.board-card {
  background: #fff;
  border: 1px solid var(--border-strong);
  border-radius: 14px;
  padding: 14px 16px;
}
.verify-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.verify-title {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 13.5px;
  font-weight: 600;
  color: var(--text-primary);
}
.verify-title :deep(.app-icon) { color: var(--accent); }
.status-badge {
  font-size: 11.5px;
  padding: 2px 8px;
  border-radius: 99px;
}
.status-badge.ok { background: var(--accent-soft); color: var(--accent); }
.status-badge.warn { background: rgba(217, 119, 6, 0.12); color: #b45309; }
.verify-stats {
  margin-top: 10px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12.5px;
  font-variant-numeric: tabular-nums;
}
.muted { color: var(--text-muted); }
.progress-track {
  margin-top: 7px;
  height: 5px;
  border-radius: 99px;
  background: var(--surface-sunken);
  overflow: hidden;
}
.progress-fill {
  height: 100%;
  border-radius: 99px;
  background: var(--accent);
  transition: width 350ms cubic-bezier(0.16, 1, 0.3, 1);
}
.progress-fill.low { background: #d97706; }
.issue-list {
  margin: 10px 0 0;
  padding-left: 16px;
  font-size: 12px;
  color: #b45309;
  line-height: 1.6;
}

.day-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}
.day-head-left {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  min-width: 0;
}
.day-color-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex-shrink: 0;
}
.day-head b {
  font-size: 14px;
  font-weight: 600;
}
.day-theme {
  font-size: 12.5px;
  color: var(--text-secondary);
}
.day-date {
  font-size: 12px;
  color: var(--text-muted);
  font-variant-numeric: tabular-nums;
}
.day-weather {
  margin-top: 6px;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: var(--text-muted);
}

.stop-list {
  margin-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.stop-item {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 9px 8px;
  border-radius: 10px;
  cursor: pointer;
  transition: background-color 140ms ease;
}
.stop-item:hover {
  background: var(--surface-shell);
}
.stop-item.selected {
  background: var(--accent-soft);
}
.stop-slot {
  width: 38px;
  flex-shrink: 0;
  font-size: 12px;
  color: var(--text-muted);
  padding-top: 1px;
}
.stop-info {
  flex: 1;
  min-width: 0;
}
.stop-name-row {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.stop-name {
  font-size: 13.5px;
  font-weight: 500;
  color: var(--text-primary);
}
.indoor-tag {
  font-size: 10.5px;
  color: var(--accent);
  background: var(--accent-soft);
  border-radius: 4px;
  padding: 0 5px;
}
.stop-notes {
  margin-top: 3px;
  font-size: 12px;
  color: var(--text-muted);
  line-height: 1.5;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.stop-right {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}
.stop-cost {
  font-size: 12px;
  color: var(--text-secondary);
  font-variant-numeric: tabular-nums;
}
.fav-btn {
  border: 0;
  background: transparent;
  color: #cbd5e1;
  width: 24px;
  height: 24px;
  border-radius: 6px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: color 140ms ease, background-color 140ms ease, transform 140ms ease;
}
.fav-btn:hover {
  color: #e11d48;
  background: rgba(225, 29, 72, 0.06);
}
.fav-btn.saved {
  color: #e11d48;
}
.fav-btn.saved :deep(svg) {
  fill: currentColor;
}

.card-title-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.card-title-row h3 {
  margin: 0;
  font-size: 13.5px;
  font-weight: 600;
}
.budget-total {
  font-size: 18px;
  font-weight: 650;
  color: var(--text-primary);
  font-variant-numeric: tabular-nums;
}
.budget-limit-wrap {
  margin-top: 8px;
}
.budget-limit-text {
  margin-top: 6px;
  font-size: 12px;
  color: var(--text-secondary);
  font-variant-numeric: tabular-nums;
}
.budget-limit-text.warn-text { color: #d97706; }
.budget-grid {
  margin-top: 12px;
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 8px;
}
.budget-cell {
  background: var(--surface-shell);
  border-radius: 9px;
  padding: 8px 10px;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.budget-cell span {
  font-size: 11px;
  color: var(--text-muted);
}
.budget-cell b {
  font-size: 13px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.tip-list {
  margin: 10px 0 0;
  padding-left: 16px;
  font-size: 12.5px;
  color: var(--text-secondary);
  line-height: 1.7;
}
.tip-list li + li { margin-top: 4px; }
.packing-list {
  margin-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.packing-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  font-size: 12.5px;
}
.packing-row span {
  color: var(--text-muted);
  flex-shrink: 0;
  width: 30px;
}
.packing-row p {
  margin: 0;
  color: var(--text-secondary);
  line-height: 1.6;
}
</style>
