<template>
  <div v-if="mobileOpenBackdrop" class="sidebar-backdrop" @click="setCollapsed(true)"></div>

  <div
    v-if="!floating"
    class="sidebar-dock"
    :class="{ 'is-collapsed': collapsed, 'is-overlay': isNarrow, 'is-resizing': resizing }"
    :style="dockStyle"
  >
    <SidebarBody
      :floating="false"
      :width="effectiveWidth"
      :narrow="isNarrow"
      :resizing="resizing"
      v-model:keyword="keyword"
      :grouped="grouped"
      :confirm-delete-id="confirmDeleteId"
      :drag-id="dragId"
      :drag-over-id="dragOverId"
      v-bind="bodyListeners"
    />
  </div>

  <Teleport v-else to="body">
    <SidebarBody
      v-if="!collapsed"
      :floating="true"
      :width="effectiveWidth"
      :float-pos="floatPos"
      :narrow="isNarrow"
      :resizing="resizing"
      v-model:keyword="keyword"
      :grouped="grouped"
      :confirm-delete-id="confirmDeleteId"
      :drag-id="dragId"
      :drag-over-id="dragOverId"
      v-bind="bodyListeners"
    />
  </Teleport>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import SidebarBody from './SidebarBody.vue'
import { useAuthStore } from '../stores/auth'
import { useWorkspaceStore } from '../stores/workspace'
import { useSidebar } from '../composables/useSidebar'
import { dayBucket, parseTimeMs } from '../utils/format'

const MIN_W = 220
const MAX_W = 420
const DEFAULT_W = 256

const WIDTH_KEY = 'luoshu.sidebar.width'
const FLOAT_KEY = 'luoshu.sidebar.floating'
const POS_KEY = 'luoshu.sidebar.floatPos'
const ORDER_KEY = 'luoshu.sidebar.groupOrder'

function loadNum(key: string, fallback: number) {
  const n = Number(localStorage.getItem(key))
  return Number.isFinite(n) && n > 0 ? n : fallback
}
function loadJson<T>(key: string, fallback: T): T {
  try {
    const s = localStorage.getItem(key)
    return s ? (JSON.parse(s) as T) : fallback
  } catch {
    return fallback
  }
}

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const store = useWorkspaceStore()
const { collapsed, setCollapsed } = useSidebar()

const width = ref(Math.min(MAX_W, Math.max(MIN_W, loadNum(WIDTH_KEY, DEFAULT_W))))
const floating = ref(localStorage.getItem(FLOAT_KEY) === '1' && window.innerWidth >= 960)
const initialPos = loadJson<{ x: number; y: number }>(POS_KEY, { x: 24, y: 24 })
const floatPos = ref({ x: initialPos.x, y: initialPos.y })
const keyword = ref('')
const windowWidth = ref(window.innerWidth)
const windowHeight = ref(window.innerHeight)
const resizing = ref(false)

const dragId = ref('')
const dragOverId = ref('')
const groupOrder = ref<Record<string, number>>(loadJson<Record<string, number>>(ORDER_KEY, {}))
const confirmDeleteId = ref('')
let deleteTimer: number | null = null

const isNarrow = computed(() => windowWidth.value < 960)
const effectiveWidth = computed(() => (isNarrow.value ? Math.min(width.value, 320) : width.value))
const mobileOpenBackdrop = computed(() => isNarrow.value && !floating.value && !collapsed.value)

const dockStyle = computed(() => {
  if (isNarrow.value) return { width: '0px' }
  return {
    width: collapsed.value ? '0px' : width.value + 'px',
    flexBasis: collapsed.value ? '0px' : width.value + 'px',
  }
})

const orderedTrips = computed(() => {
  const list = [...store.trips]
  return list.sort((a, b) => {
    const oa = groupOrder.value[a.taskId]
    const ob = groupOrder.value[b.taskId]
    if (oa !== undefined && ob !== undefined) return oa - ob
    return parseTimeMs(b.createdAt) - parseTimeMs(a.createdAt)
  })
})

const grouped = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  const buckets = new Map<string, any[]>()
  const order = ['今天', '昨天', '近 7 天', '更早']
  for (const t of orderedTrips.value) {
    if (kw) {
      const text = `${t.destination || ''} ${t.rawInput || ''} ${t.taskId || ''}`.toLowerCase()
      if (!text.includes(kw)) continue
    }
    const b = dayBucket(t.updatedAt || t.createdAt)
    if (!buckets.has(b)) buckets.set(b, [])
    buckets.get(b)!.push(t)
  }
  return order.filter((k) => buckets.has(k)).map((k) => ({ label: k, items: buckets.get(k)! }))
})

const bodyListeners = {
  onGoHome: goHome,
  onNewChat: handleNewChat,
  onGoPath: goPath,
  onOpenTrip: openTrip,
  onToggleFloating: toggleFloating,
  onStartResize: startResize,
  onResetWidth: resetWidth,
  onStartFloatMove: startFloatMove,
  onDragStart,
  onDragOver,
  onDrop,
  onDragEnd,
  onAskDelete: askDelete,
  onCancelDelete: cancelDelete,
  onDoDelete: doDelete,
}

function goHome() {
  if (auth.isAdmin && route.path === '/admin') return
  handleNewChat()
}

function handleNewChat() {
  store.newChat()
  if (isNarrow.value) setCollapsed(true)
}

function goPath(path: string) {
  router.push(path)
  if (isNarrow.value) setCollapsed(true)
}

function openTrip(taskId: string) {
  router.push({ path: '/', query: { taskId } })
  store.openTask(taskId)
  if (isNarrow.value) setCollapsed(true)
}

function toggleFloating() {
  if (isNarrow.value) return
  floating.value = !floating.value
  localStorage.setItem(FLOAT_KEY, floating.value ? '1' : '0')
  if (floating.value) {
    setCollapsed(false)
    if (floatPos.value.x > windowWidth.value - width.value - 16 || floatPos.value.y > windowHeight.value - 120) {
      floatPos.value = { x: 24, y: 24 }
    }
  }
}

function startResize(e: PointerEvent) {
  if (e.button !== 0) return
  e.preventDefault()
  resizing.value = true
  document.body.classList.add('sidebar-col-resizing')
  const startX = e.clientX
  const startW = width.value
  const el = e.currentTarget as HTMLElement
  el.setPointerCapture(e.pointerId)

  const onMove = (ev: PointerEvent) => {
    const next = Math.min(MAX_W, Math.max(MIN_W, startW + (ev.clientX - startX)))
    width.value = Math.round(next)
  }
  const onUp = () => {
    resizing.value = false
    document.body.classList.remove('sidebar-col-resizing')
    localStorage.setItem(WIDTH_KEY, String(width.value))
    el.removeEventListener('pointermove', onMove)
    el.removeEventListener('pointerup', onUp)
    el.removeEventListener('pointercancel', onUp)
  }
  el.addEventListener('pointermove', onMove)
  el.addEventListener('pointerup', onUp)
  el.addEventListener('pointercancel', onUp)
}

function resetWidth() {
  width.value = DEFAULT_W
  localStorage.setItem(WIDTH_KEY, String(DEFAULT_W))
}

function startFloatMove(e: PointerEvent) {
  if (e.button !== 0 || (e.target as HTMLElement).closest('button')) return
  e.preventDefault()
  const sx = e.clientX - floatPos.value.x
  const sy = e.clientY - floatPos.value.y
  const el = e.currentTarget as HTMLElement
  el.setPointerCapture(e.pointerId)
  const onMove = (ev: PointerEvent) => {
    const maxX = Math.max(0, windowWidth.value - width.value)
    const maxY = Math.max(0, windowHeight.value - 64)
    floatPos.value = {
      x: Math.round(Math.min(maxX, Math.max(0, ev.clientX - sx))),
      y: Math.round(Math.min(maxY, Math.max(0, ev.clientY - sy))),
    }
  }
  const onUp = () => {
    localStorage.setItem(POS_KEY, JSON.stringify(floatPos.value))
    el.removeEventListener('pointermove', onMove)
    el.removeEventListener('pointerup', onUp)
  }
  el.addEventListener('pointermove', onMove)
  el.addEventListener('pointerup', onUp)
}

function onDragStart(e: DragEvent, id: string) {
  dragId.value = id
  if (e.dataTransfer) {
    e.dataTransfer.effectAllowed = 'move'
    e.dataTransfer.setData('text/plain', id)
  }
}

function onDragOver(_e: DragEvent, id: string) {
  if (!dragId.value || dragId.value === id) return
  const dragged = store.trips.find((t) => t.taskId === dragId.value)
  const target = store.trips.find((t) => t.taskId === id)
  if (!dragged || !target) return
  dragOverId.value = id
}

function onDrop(targetId: string) {
  const sourceId = dragId.value
  if (!sourceId || sourceId === targetId) {
    onDragEnd()
    return
  }
  const source = store.trips.find((t) => t.taskId === sourceId)
  const target = store.trips.find((t) => t.taskId === targetId)
  if (source && target && dayBucket(source.updatedAt || source.createdAt) === dayBucket(target.updatedAt || target.createdAt)) {
    const bucket = dayBucket(target.updatedAt || target.createdAt)
    const items = grouped.value.find((g) => g.label === bucket)?.items.map((t) => t.taskId) || []
    const fromIdx = items.indexOf(sourceId)
    if (fromIdx >= 0) {
      items.splice(fromIdx, 1)
      const toIdx = items.indexOf(targetId)
      items.splice(toIdx < 0 ? items.length : toIdx, 0, sourceId)
      const next = { ...groupOrder.value }
      items.forEach((id, idx) => {
        next[id] = idx
      })
      groupOrder.value = next
      localStorage.setItem(ORDER_KEY, JSON.stringify(next))
    }
  }
  onDragEnd()
}

function onDragEnd() {
  dragId.value = ''
  dragOverId.value = ''
}

function askDelete(id: string) {
  if (deleteTimer != null) window.clearTimeout(deleteTimer)
  confirmDeleteId.value = id
  deleteTimer = window.setTimeout(() => {
    confirmDeleteId.value = ''
  }, 4500)
}

function cancelDelete() {
  if (deleteTimer != null) window.clearTimeout(deleteTimer)
  confirmDeleteId.value = ''
}

async function doDelete(id: string) {
  cancelDelete()
  await store.deleteTrip(id)
}

function onWindowResize() {
  windowWidth.value = window.innerWidth
  windowHeight.value = window.innerHeight
  if (isNarrow.value && floating.value) floating.value = false
  const maxX = Math.max(0, window.innerWidth - width.value)
  const maxY = Math.max(0, window.innerHeight - 64)
  floatPos.value = {
    x: Math.min(maxX, Math.max(0, floatPos.value.x)),
    y: Math.min(maxY, Math.max(0, floatPos.value.y)),
  }
}

function onKeydown(e: KeyboardEvent) {
  if (e.altKey && (e.key === 'n' || e.key === 'N')) {
    e.preventDefault()
    handleNewChat()
  }
}

onMounted(() => {
  window.addEventListener('resize', onWindowResize)
  window.addEventListener('keydown', onKeydown)
  if (window.innerWidth < 960) setCollapsed(true)
})

onUnmounted(() => {
  window.removeEventListener('resize', onWindowResize)
  window.removeEventListener('keydown', onKeydown)
  document.body.classList.remove('sidebar-col-resizing')
  if (deleteTimer != null) window.clearTimeout(deleteTimer)
})
</script>

<style scoped>
.sidebar-dock {
  position: relative;
  flex: 0 0 auto;
  height: 100%;
  min-height: 0;
  overflow: visible;
  transition: width 240ms cubic-bezier(0.16, 1, 0.3, 1), flex-basis 240ms cubic-bezier(0.16, 1, 0.3, 1);
  z-index: 30;
}
.sidebar-dock.is-resizing {
  transition: none;
}
.sidebar-dock.is-overlay {
  position: fixed;
  left: 0;
  top: 0;
  bottom: 0;
  z-index: 80;
  transition: none;
}
.sidebar-backdrop {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 20, 0.24);
  backdrop-filter: blur(2px);
  z-index: 75;
  animation: fadeIn 180ms ease-out;
}

.sidebar-dock.is-collapsed:not(.is-overlay) .app-sidebar {
  transform: translateX(-24px);
  opacity: 0;
  pointer-events: none;
  border-right-color: transparent;
}
.sidebar-dock.is-overlay .app-sidebar {
  box-shadow: 8px 0 32px rgba(0, 0, 0, 0.08);
}
.sidebar-dock.is-overlay.is-collapsed .app-sidebar {
  transform: translateX(-100%);
  opacity: 1;
}

@keyframes fadeIn {
  from { opacity: 0; }
  to { opacity: 1; }
}
</style>
