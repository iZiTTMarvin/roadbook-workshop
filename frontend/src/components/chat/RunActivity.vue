<template>
  <div class="run-activity" :class="['status-' + turn.status, { open: expanded }]">
    <button
      class="ra-header"
      type="button"
      :aria-expanded="expanded"
      :title="summaryTooltip"
      @click="toggle"
    >
      <span class="ra-status-icon" :class="iconClass">
        <AppIcon v-if="isRunning" name="loader" :size="15" class="spin-icon" />
        <AppIcon v-else-if="turn.status === 'clarify'" name="clock" :size="15" />
        <AppIcon v-else-if="turn.status === 'failed'" name="alert-circle" :size="15" />
        <AppIcon v-else name="sparkles" :size="14" />
      </span>

      <span class="ra-title" :class="{ 'shimmer-text': isRunning }">{{ headerTitle }}</span>

      <span class="ra-meta">
        <AppIcon name="chevron-down" :size="14" class="ra-chevron" :class="{ rotated: expanded }" />
      </span>
    </button>

    <div class="collapse-wrap" :class="{ expanded }">
      <div class="collapse-inner">
        <div class="ra-body">
          <div v-if="!groups.length" class="ra-empty">正在准备…</div>

          <div v-for="g in groups" :key="g.key" class="ra-step">
            <div class="step-row" :title="g.durationMs != null ? `${g.title} · ${formatDuration(g.durationMs)}` : g.title">
              <span class="step-dot" :class="g.status">
                <AppIcon v-if="g.status === 'running'" name="loader" :size="12" class="spin-icon" />
                <AppIcon v-else-if="g.status === 'error'" name="alert-circle" :size="12" />
                <AppIcon v-else name="check" :size="11" :stroke-width="2.6" />
              </span>
              <div class="step-line">
                <span class="step-title">{{ g.title }}</span>
                <span v-if="g.replan" class="replan-badge">第 {{ g.round - 1 }} 轮修正</span>
                <span v-if="g.message" class="step-msg">{{ g.message }}</span>
              </div>
            </div>

            <div v-if="g.tools.length" class="tool-list">
              <div v-for="t in g.tools" :key="t.key" class="tool-row" :title="toolTooltip(t)">
                <AppIcon :name="toolIcon(t.tool)" :size="13" class="tool-kind-icon" />
                <span class="tool-label">{{ t.label }}</span>
                <span v-if="t.params" class="tool-params">{{ t.params }}</span>
                <AppIcon v-if="t.status === 'running'" name="loader" :size="11" class="spin-icon tool-spin" />
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import AppIcon from '../AppIcon.vue'
import type { ConversationTurn, ToolCallItem } from '../../types/chat'
import { buildStepGroups, countReplans, countToolCalls, liveHeadline } from '../../utils/turnView'
import { formatDuration, parseTimeMs } from '../../utils/format'

const props = defineProps<{ turn: ConversationTurn }>()

const isRunning = computed(() => props.turn.status === 'running')
const expanded = ref(isRunning.value)
const manualOverride = ref(false)
let collapseTimer: number | null = null

watch(isRunning, (running, prev) => {
  if (running) {
    if (!manualOverride.value) expanded.value = true
  } else if (prev) {
    if (collapseTimer != null) window.clearTimeout(collapseTimer)
    collapseTimer = window.setTimeout(() => {
      if (!manualOverride.value) expanded.value = false
    }, 260)
  }
})

onUnmounted(() => {
  if (collapseTimer != null) window.clearTimeout(collapseTimer)
  window.clearInterval(tickTimer)
})

function toggle() {
  manualOverride.value = true
  expanded.value = !expanded.value
}

const tickNow = ref(Date.now())
const tickTimer = window.setInterval(() => {
  if (props.turn.status === 'running') tickNow.value = Date.now()
}, 500)

const groups = computed(() => buildStepGroups(props.turn.events, props.turn.status))

const headerDuration = computed(() => {
  if (isRunning.value) {
    const s = Math.max(0, tickNow.value - props.turn.startedAtMs) / 1000
    return s < 10 ? `${s.toFixed(1)}s` : formatDuration(s * 1000)
  }
  const ms = props.turn.durationMs != null && props.turn.durationMs > 0
    ? props.turn.durationMs
    : (props.turn.events.length >= 2
        ? parseTimeMs(props.turn.events[props.turn.events.length - 1].ts) - parseTimeMs(props.turn.events[0].ts)
        : 0)
  if (ms <= 0) return ''
  const s = ms / 1000
  return s < 1 ? `${s.toFixed(1)}s` : s < 10 ? `${s.toFixed(1)}s` : formatDuration(ms)
})

const headerTitle = computed(() => {
  if (isRunning.value) return liveHeadline(props.turn, groups.value)
  if (props.turn.status === 'clarify') return '已梳理需求'
  if (props.turn.status === 'failed') return '执行未完成'
  return headerDuration.value ? `已思考 ${headerDuration.value}` : '已完成思考'
})

const summaryTooltip = computed(() => {
  if (isRunning.value) return '点击收起/展开实时过程'
  const tools = countToolCalls(props.turn.events)
  const replans = countReplans(props.turn.events)
  return [replans ? `${replans} 次自反思回流` : '', tools ? `${tools} 次工具调用` : '', '点击展开过程明细']
    .filter(Boolean).join(' · ')
})

const iconClass = computed(() => {
  if (props.turn.status === 'clarify') return 'warn'
  if (props.turn.status === 'failed') return 'error'
  return 'ok'
})

function toolIcon(tool: string) {
  if (tool === 'searchPoi') return 'search'
  if (tool === 'weather') return 'cloud'
  if (tool === 'direction') return 'route'
  return 'wrench'
}

function toolTooltip(t: ToolCallItem) {
  return [t.label, t.params, t.summary, t.latencyMs != null ? `${t.latencyMs}ms` : ''].filter(Boolean).join(' · ')
}
</script>

<style scoped>
.run-activity {
  margin: 0 0 10px;
  max-width: 100%;
}
.ra-header {
  display: flex;
  align-items: center;
  gap: 7px;
  width: 100%;
  min-height: 30px;
  padding: 4px 8px;
  margin-left: -8px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  color: var(--text-muted);
  transition: background-color 150ms ease, color 150ms ease;
}
.ra-header:hover {
  background: var(--surface-hover);
  color: var(--text-secondary);
}
.ra-status-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.ra-status-icon.ok { color: var(--accent); opacity: 0.8; }
.ra-status-icon.warn { color: #d97706; }
.ra-status-icon.error { color: #dc2626; }

.ra-title {
  font-size: 13px;
  font-weight: 450;
  color: var(--text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
  flex-shrink: 1;
  font-variant-numeric: tabular-nums;
}
.status-failed .ra-title { color: #b91c1c; }
.status-running .ra-title { color: var(--text-secondary); }

.ra-meta {
  margin-left: auto;
  display: flex;
  align-items: center;
  flex-shrink: 0;
  padding-left: 8px;
}
.ra-chevron {
  color: var(--text-muted);
  opacity: 0.6;
  transition: transform 200ms cubic-bezier(0.16, 1, 0.3, 1), opacity 150ms ease;
}
.ra-header:hover .ra-chevron { opacity: 1; }
.ra-chevron.rotated { transform: rotate(180deg); }

.collapse-wrap {
  display: grid;
  grid-template-rows: 0fr;
  opacity: 0;
  transition: grid-template-rows 240ms cubic-bezier(0.16, 1, 0.3, 1), opacity 180ms ease;
}
.collapse-wrap.expanded {
  grid-template-rows: 1fr;
  opacity: 1;
}
.collapse-inner {
  overflow: hidden;
  min-height: 0;
}
.ra-body {
  margin: 2px 0 8px 6px;
  padding: 4px 0 4px 13px;
  border-left: 1px solid var(--border);
  display: flex;
  flex-direction: column;
  gap: 9px;
}
.ra-empty {
  font-size: 12px;
  color: var(--text-muted);
}

.ra-step {
  display: flex;
  flex-direction: column;
  gap: 3px;
  animation: stepIn 200ms cubic-bezier(0.16, 1, 0.3, 1);
}
.step-row {
  display: flex;
  align-items: flex-start;
  gap: 9px;
}
.step-dot {
  margin-left: -20px;
  margin-top: 3px;
  width: 11px;
  height: 11px;
  border-radius: 50%;
  background: #fff;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  color: var(--text-muted);
}
.step-dot.done,
.step-dot.running { color: var(--accent); }
.step-dot.done { background: var(--accent-soft); }
.step-dot.error { color: #dc2626; }
.step-dot.clarify { color: #d97706; }

.step-line {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 4px 8px;
}
.step-title {
  font-size: 12.5px;
  font-weight: 500;
  color: var(--text-secondary);
}
.step-msg {
  font-size: 12px;
  color: var(--text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 100%;
}
.replan-badge {
  font-size: 11px;
  color: #b45309;
  background: rgba(217, 119, 6, 0.09);
  border-radius: 99px;
  padding: 0 7px;
}

.tool-list {
  margin-left: 14px;
  padding-left: 11px;
  border-left: 1px dashed var(--border);
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.tool-row {
  display: flex;
  align-items: center;
  gap: 7px;
  min-height: 24px;
  padding: 1px 6px;
  border-radius: 6px;
  font-size: 12px;
  transition: background-color 140ms ease;
}
.tool-row:hover {
  background: var(--surface-shell);
}
.tool-kind-icon {
  color: var(--text-muted);
  flex-shrink: 0;
}
.tool-label {
  color: var(--text-secondary);
  flex-shrink: 0;
}
.tool-params {
  font-family: var(--font-mono);
  font-size: 11.5px;
  color: var(--text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}
.tool-spin {
  color: var(--accent);
  margin-left: 2px;
  flex-shrink: 0;
}

.spin-icon { animation: spin 1.1s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }
@keyframes stepIn {
  from { opacity: 0; transform: translateY(-3px); }
  to { opacity: 1; transform: translateY(0); }
}
</style>
