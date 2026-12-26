<template>
  <aside
    class="app-sidebar"
    :class="{ 'floating-sidebar': floating }"
    :style="asideStyle"
  >
    <div
      class="sb-header"
      :class="{ 'drag-handle': floating }"
      :title="floating ? '按住标题栏可拖动面板位置' : undefined"
      @pointerdown="onHeaderPointerDown"
    >
      <div class="sb-brand" :title="floating ? undefined : '回到路书工坊'" @click="!floating && emit('go-home')">
        <span class="brand-mark"><AppIcon name="route" :size="17" :stroke-width="2.1" /></span>
        <span class="brand-name">路书工坊</span>
      </div>
      <div class="sb-header-actions" @pointerdown.stop>
        <button
          class="icon-btn sm"
          type="button"
          :title="floating ? '重新停靠到左侧' : '弹出为浮动面板（按住标题栏可拖动位置）'"
          @click="emit('toggle-floating')"
        >
          <AppIcon :name="floating ? 'pin' : 'float-panel'" :size="15" />
        </button>
      </div>
    </div>

    <div class="sb-new-wrap">
      <button class="new-chat-btn" type="button" title="新行程（Alt+N）" @click="emit('new-chat')">
        <AppIcon name="plus" :size="16" />
        <span>新行程</span>
      </button>
    </div>

    <div class="sb-search-wrap">
      <div class="sb-search">
        <AppIcon name="search" :size="14" />
        <input
          :value="keyword"
          type="text"
          placeholder="搜索目的地或原话…"
          @input="onKeywordInput"
        />
        <button v-if="keyword" class="clear-btn" type="button" aria-label="清空搜索" @click="emit('update:keyword', '')">
          <AppIcon name="x" :size="12" />
        </button>
      </div>
    </div>

    <div class="sb-list">
      <div v-if="store.tripsLoading && !store.trips.length" class="sb-hint">正在加载行程…</div>
      <div v-else-if="!grouped.length" class="sb-hint">{{ keyword ? '没有匹配的行程' : '还没有行程，从一句话开始吧' }}</div>

      <div v-for="group in grouped" :key="group.label" class="sb-group">
        <div class="sb-group-label">{{ group.label }}</div>
        <div
          v-for="item in group.items"
          :key="item.taskId"
          class="sb-item"
          :class="{
            active: isActive(item.taskId),
            'drag-over': dragOverId === item.taskId && dragId !== item.taskId,
            dragging: dragId === item.taskId,
          }"
          draggable="true"
          :title="itemTitle(item)"
          @dragstart="(e) => emit('drag-start', e, item.taskId)"
          @dragend="emit('drag-end')"
          @dragover.prevent="(e) => emit('drag-over', e, item.taskId)"
          @drop.prevent="emit('drop', item.taskId)"
          @click="emit('open-trip', item.taskId)"
        >
          <template v-if="confirmDeleteId !== item.taskId">
            <div class="sb-item-main">
              <div class="sb-item-title">
                <span v-if="isTripRunning(item)" class="live-dot" title="正在编排中"></span>
                <span v-else-if="item.status === 'CLARIFY'" class="clarify-dot" title="待补充信息"></span>
                <span class="title-text">{{ tripTitle(item) }}</span>
              </div>
              <div class="sb-item-sub">{{ subLineFor(item) }}</div>
            </div>
            <div class="sb-item-actions" @click.stop>
              <button
                class="icon-btn xs danger-hover"
                type="button"
                :disabled="isTripRunning(item)"
                :title="isTripRunning(item) ? '编排中不可删除' : '删除行程'"
                @click="emit('ask-delete', item.taskId)"
              >
                <AppIcon name="trash" :size="13" />
              </button>
            </div>
          </template>
          <div v-else class="sb-confirm" @click.stop>
            <span>删除这条行程？</span>
            <button class="mini-confirm danger" type="button" @click="emit('do-delete', item.taskId)">删除</button>
            <button class="mini-confirm" type="button" @click="emit('cancel-delete')">取消</button>
          </div>
        </div>
      </div>
    </div>

    <div class="sb-footer">
      <button class="sb-nav-item" type="button" :class="{ active: route.path === '/favorites' }" @click="emit('go-path', '/favorites')">
        <AppIcon name="heart" :size="16" />
        <span>收藏景点</span>
      </button>
      <button class="sb-nav-item" type="button" :class="{ active: route.path === '/preference' }" @click="emit('go-path', '/preference')">
        <AppIcon name="sliders" :size="16" />
        <span>出行画像</span>
      </button>
      <button
        v-if="auth.isAdmin"
        class="sb-nav-item"
        type="button"
        :class="{ active: route.path === '/admin' }"
        @click="emit('go-path', '/admin')"
      >
        <AppIcon name="shield" :size="16" />
        <span>运维后台</span>
      </button>

      <AccountControl v-if="!collapsed" />
    </div>

    <div
      v-if="!narrow"
      class="sidebar-sash"
      :class="{ 'in-float': floating, 'is-resizing': resizing }"
      title="拖动调整宽度 · 双击恢复默认"
      @pointerdown="(e) => emit('start-resize', e)"
      @dblclick="emit('reset-width')"
    ></div>
  </aside>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import AppIcon from './AppIcon.vue'
import AccountControl from './AccountControl.vue'
import { useAuthStore } from '../stores/auth'
import { useWorkspaceStore } from '../stores/workspace'
import { useSidebar } from '../composables/useSidebar'
import { parseTimeMs, tripTitle } from '../utils/format'

const props = defineProps<{
  floating: boolean
  width: number
  floatPos?: { x: number; y: number } | null
  narrow: boolean
  resizing?: boolean
  keyword: string
  grouped: { label: string; items: any[] }[]
  confirmDeleteId: string
  dragId: string
  dragOverId: string
}>()

const emit = defineEmits<{
  'update:keyword': [v: string]
  'go-home': []
  'new-chat': []
  'go-path': [path: string]
  'open-trip': [taskId: string]
  'toggle-floating': []
  'start-resize': [e: PointerEvent]
  'reset-width': []
  'start-float-move': [e: PointerEvent]
  'drag-start': [e: DragEvent, id: string]
  'drag-over': [e: DragEvent, id: string]
  drop: [targetId: string]
  'drag-end': []
  'ask-delete': [id: string]
  'cancel-delete': []
  'do-delete': [id: string]
}>()

const route = useRoute()
const auth = useAuthStore()
const store = useWorkspaceStore()
const { collapsed } = useSidebar()

const asideStyle = computed(() => {
  const base: Record<string, string> = { width: props.width + 'px' }
  if (props.floating && props.floatPos) {
    base.left = props.floatPos.x + 'px'
    base.top = props.floatPos.y + 'px'
  }
  return base
})

const duplicateTitles = computed(() => {
  const counts = new Map<string, number>()
  for (const t of store.trips) {
    const k = tripTitle(t)
    counts.set(k, (counts.get(k) || 0) + 1)
  }
  return new Set([...counts.entries()].filter(([, n]) => n > 1).map(([k]) => k))
})

function onKeywordInput(e: Event) {
  emit('update:keyword', (e.target as HTMLInputElement).value)
}

function onHeaderPointerDown(e: PointerEvent) {
  if (props.floating) emit('start-float-move', e)
}

function isActive(taskId: string) {
  return route.path === '/' && (store.activeTaskId === taskId || route.query.taskId === taskId)
}

function isTripRunning(t: any) {
  const s = store.sessions[t.taskId]
  if (s?.turns?.some((tn) => tn.status === 'running')) return true
  return t.status === 'PLANNING'
}

function shortTime(raw: string | undefined) {
  const ms = parseTimeMs(raw)
  if (!ms) return ''
  const d = new Date(ms)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

function subLineFor(t: any) {
  const meta: string[] = []
  if (isTripRunning(t)) meta.push('编排中')
  else if (t.status === 'CLARIFY') meta.push('待补充')
  else if (t.status === 'FAILED') meta.push('未完成')
  if (t.budgetLimit != null && Number(t.budgetLimit) > 0) meta.push(`¥${Math.round(Number(t.budgetLimit))}`)
  if (t.latestVersion) meta.push('v' + t.latestVersion)
  if (t.planMode === 'SINGLE') meta.push('单智能体')
  if (duplicateTitles.value.has(tripTitle(t))) {
    const st = shortTime(t.createdAt)
    if (st) meta.push(st)
  }
  const raw = String(t.rawInput || '').trim().replace(/\s+/g, ' ')
  const excerpt = raw.length > 14 ? raw.slice(0, 14) + '…' : raw
  return [...meta, excerpt].filter(Boolean).join(' · ')
}

function itemTitle(t: any) {
  const raw = String(t.rawInput || '').trim()
  return (raw ? raw + '\n' : '') + '拖动可调整顺序'
}
</script>

<style scoped>
.app-sidebar {
  position: relative;
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--surface-shell);
  border-right: 1px solid var(--border);
  color: var(--text-primary);
  user-select: none;
  transition: transform 240ms cubic-bezier(0.16, 1, 0.3, 1), opacity 200ms ease;
}

.floating-sidebar {
  position: fixed;
  z-index: 90;
  height: min(680px, calc(100vh - 48px));
  border: 1px solid var(--border-strong);
  border-radius: 16px;
  box-shadow: var(--shadow-float);
  overflow: hidden;
  background: var(--surface-shell);
  animation: floatIn 220ms cubic-bezier(0.16, 1, 0.3, 1);
}
.drag-handle {
  cursor: grab;
}
.drag-handle:active {
  cursor: grabbing;
}

.sb-header {
  height: 54px;
  padding: 0 12px 0 14px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-shrink: 0;
}
.sb-brand {
  display: flex;
  align-items: center;
  gap: 9px;
  min-width: 0;
}
.sb-brand[title] {
  cursor: pointer;
}
.brand-mark {
  width: 28px;
  height: 28px;
  border-radius: 8px;
  background: var(--accent);
  color: #fff;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 2px 6px rgba(15, 118, 110, 0.22);
  flex-shrink: 0;
}
.brand-name {
  font-size: 15px;
  font-weight: 600;
  letter-spacing: 0.02em;
  color: var(--text-primary);
  white-space: nowrap;
}
.sb-header-actions {
  display: flex;
  align-items: center;
  gap: 2px;
}

.sb-new-wrap {
  padding: 4px 12px 8px;
  flex-shrink: 0;
}
.new-chat-btn {
  width: 100%;
  height: 36px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 12px;
  border-radius: 10px;
  border: 1px solid var(--border-strong);
  background: var(--surface-elevated);
  color: var(--text-primary);
  font-size: 13.5px;
  font-weight: 500;
  cursor: pointer;
  transition: background-color 150ms ease, border-color 150ms ease, transform 150ms ease, box-shadow 150ms ease;
}
.new-chat-btn:hover {
  background: var(--surface-hover);
  border-color: rgba(15, 118, 110, 0.35);
}
.new-chat-btn:active {
  transform: scale(0.985);
}

.sb-search-wrap {
  padding: 0 12px 10px;
  display: flex;
  align-items: center;
  flex-shrink: 0;
}
.sb-search {
  flex: 1;
  min-width: 0;
  height: 32px;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 0 8px;
  border-radius: 8px;
  background: var(--surface-sunken);
  color: var(--text-muted);
  transition: background-color 150ms ease, box-shadow 150ms ease;
}
.sb-search:focus-within {
  background: var(--surface-elevated);
  box-shadow: 0 0 0 1px rgba(15, 118, 110, 0.35);
}
.sb-search input {
  flex: 1;
  min-width: 0;
  border: 0;
  background: transparent;
  outline: none;
  font-size: 12.5px;
  color: var(--text-primary);
  font-family: inherit;
}
.sb-search input::placeholder {
  color: var(--text-muted);
}
.clear-btn {
  border: 0;
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
  display: inline-flex;
  padding: 2px;
  border-radius: 4px;
}
.clear-btn:hover {
  color: var(--text-primary);
}

.sb-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 2px 8px 12px;
  scrollbar-width: thin;
  scrollbar-color: rgba(0, 0, 0, 0.12) transparent;
}
.sb-hint {
  padding: 24px 12px;
  font-size: 12.5px;
  color: var(--text-muted);
  text-align: center;
}
.sb-group {
  margin-bottom: 10px;
}
.sb-group-label {
  padding: 8px 8px 4px;
  font-size: 11.5px;
  font-weight: 500;
  color: var(--text-muted);
}

.sb-item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 6px 10px;
  margin-bottom: 1px;
  border-radius: 8px;
  cursor: pointer;
  transition: background-color 140ms ease, opacity 140ms ease;
}
.sb-item:hover {
  background: var(--surface-hover);
}
.sb-item.active {
  background: var(--surface-selected);
}
.sb-item.dragging {
  opacity: 0.4;
}
.sb-item.drag-over::before {
  content: '';
  position: absolute;
  left: 10px;
  right: 10px;
  top: -1px;
  height: 2px;
  border-radius: 2px;
  background: var(--accent);
}
.sb-item-main {
  flex: 1;
  min-width: 0;
}
.sb-item-title {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.title-text {
  font-size: 13.5px;
  font-weight: 450;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sb-item.active .title-text {
  font-weight: 550;
}
.sb-item-sub {
  margin-top: 2px;
  font-size: 11px;
  color: var(--text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.sb-item-actions {
  display: flex;
  align-items: center;
  flex-shrink: 0;
  opacity: 0;
  transition: opacity 150ms ease;
}
.sb-item:hover .sb-item-actions,
.sb-item:focus-within .sb-item-actions {
  opacity: 1;
}
@media (hover: none) {
  .sb-item-actions {
    opacity: 1;
  }
}
.sb-confirm {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--text-primary);
}
.mini-confirm {
  margin-left: auto;
  border: 1px solid var(--border-strong);
  background: var(--surface-elevated);
  border-radius: 6px;
  padding: 2px 8px;
  font-size: 11.5px;
  cursor: pointer;
}
.mini-confirm + .mini-confirm {
  margin-left: 0;
}
.mini-confirm.danger {
  background: var(--danger);
  color: #fff;
  border-color: var(--danger);
}
.mini-confirm.danger:hover {
  filter: brightness(1.08);
}

.live-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--accent);
  flex-shrink: 0;
  animation: pulseDot 1.6s ease-in-out infinite;
}
.clarify-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #d97706;
  flex-shrink: 0;
}

.sb-footer {
  padding: 8px 10px 12px;
  border-top: 1px solid var(--border);
  flex-shrink: 0;
}
.sb-nav-item {
  width: 100%;
  height: 34px;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--text-secondary);
  font-size: 13px;
  font-family: inherit;
  cursor: pointer;
  transition: background-color 140ms ease, color 140ms ease;
}
.sb-nav-item:hover {
  background: var(--surface-hover);
  color: var(--text-primary);
}
.sb-nav-item.active {
  background: var(--surface-selected);
  color: var(--accent);
  font-weight: 500;
}

.sidebar-sash {
  position: absolute;
  top: 0;
  bottom: 0;
  right: -4px;
  width: 8px;
  cursor: col-resize;
  z-index: 40;
}
.sidebar-sash.in-float {
  right: 0;
  border-top-right-radius: 16px;
  border-bottom-right-radius: 16px;
}
.sidebar-sash::after {
  content: '';
  position: absolute;
  top: 0;
  bottom: 0;
  left: 3px;
  width: 2px;
  background: transparent;
  transition: background-color 150ms ease;
}
.sidebar-sash:hover::after,
.sidebar-sash.is-resizing::after {
  background: var(--accent);
}

@keyframes pulseDot {
  0%, 100% { box-shadow: 0 0 0 0 rgba(15, 118, 110, 0.3); }
  50% { box-shadow: 0 0 0 4px rgba(15, 118, 110, 0); }
}
@keyframes floatIn {
  from { opacity: 0; transform: translateY(8px) scale(0.98); }
  to { opacity: 1; transform: translateY(0) scale(1); }
}
</style>
