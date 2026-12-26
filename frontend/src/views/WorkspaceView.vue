<template>
  <section class="workspace-page">
    <header class="ws-topbar">
      <div class="ws-topbar-left">
        <button class="icon-btn" type="button" :title="collapsed ? '展开侧边栏' : '收起侧边栏'" @click="toggleCollapsed">
          <AppIcon name="sidebar" :size="17" />
        </button>
        <div class="ws-title-wrap">
          <span class="ws-title">{{ headerTitle }}</span>
          <span v-if="headerSummary" class="ws-subtitle" :title="rawInputFull">{{ headerSummary }}</span>
          <span
            v-if="busy"
            class="busy-dot"
            title="正在编排中…"
          ></span>
          <span
            v-else-if="clarifyMode"
            class="busy-dot clarify"
            title="待补充信息"
          ></span>
        </div>
      </div>

      <div class="ws-topbar-right">
        <button
          v-if="activeVersions.length"
          class="icon-btn"
          :class="{ 'is-active': store.canvas.open && store.canvas.taskId === currentTaskId }"
          type="button"
          :title="store.canvas.open ? '收起路书画布' : '打开路书画布'"
          @click="toggleCanvas"
        >
          <AppIcon name="panel-right" :size="17" />
        </button>
        <AccountControl v-if="collapsed" compact />
      </div>
    </header>

    <div class="ws-body">
      <div class="chat-col">
        <div class="thread-scroll-wrap">
          <div ref="scrollEl" class="thread-scroll" @scroll.passive="onScroll">
            <div class="thread-inner">
              <div v-if="!turns.length && !sessionLoading" class="empty-state">
                <div class="empty-mark"><AppIcon name="route" :size="22" :stroke-width="2" /></div>
                <h1 class="empty-title">今天想去哪里走走？</h1>
                <p class="empty-lead">
                  告诉我目的地、天数和预算。多智能体会查天气、排路线、算预算，再帮你复核一遍细节。
                </p>

                <div class="example-grid">
                  <button
                    v-for="ex in examples"
                    :key="ex.title"
                    class="example-card"
                    type="button"
                    @click="quickStart(ex)"
                  >
                    <span class="ex-icon"><AppIcon :name="ex.icon" :size="16" /></span>
                    <span class="ex-text">
                      <span class="ex-title">{{ ex.title }}</span>
                      <span class="ex-sub">{{ ex.sub }}</span>
                    </span>
                    <AppIcon name="arrow-right" :size="14" class="ex-arrow" />
                  </button>
                </div>
              </div>

              <div v-else-if="sessionLoading && !turns.length" class="loading-state">
                <AppIcon name="loader" :size="18" class="spin-icon" />
                <span>正在载入行程与对话记录…</span>
              </div>

              <template v-else>
                <ChatTurn
                  v-for="(t, idx) in turns"
                  :key="t.runId"
                  :turn="t"
                  :task-id="currentTaskId"
                  :versions="activeVersions"
                  :is-latest-turn="idx === turns.length - 1"
                  :any-busy="busy"
                  :city="sessionCity"
                  @fill-composer="onFillComposer"
                  @focus-composer="focusComposer"
                />
              </template>
            </div>
          </div>

          <Transition name="jump-fade">
            <button
              v-if="showJumpBottom"
              class="jump-bottom-btn"
              type="button"
              @click="scrollToBottom(true)"
            >
              <AppIcon name="arrow-down" :size="14" />
              <span>回到底部</span>
            </button>
          </Transition>
        </div>

        <div class="composer-dock">
          <ChatComposer
            ref="composerRef"
            :model-value="draftText"
            :plan-mode="planMode"
            :form-fields="formFields"
            :busy="busy"
            :mode-locked="!!currentTaskId"
            :can-edit-form="!currentTaskId"
            :clarify-mode="clarifyMode"
            :queue="session.queued"
            :runtime-meta="store.runtimeMeta"
            @update:model-value="onDraftUpdate"
            @update:plan-mode="onPlanModeUpdate"
            @update:form-fields="onFormUpdate"
            @send="handleSend"
            @remove-queued="removeQueued"
          />
        </div>
      </div>

      <template v-if="isWide">
        <div class="canvas-dock" :class="{ open: dockedCanvasOpen, resizing: canvasResizing }" :style="{ width: dockedCanvasOpen ? canvasWidth + 'px' : '0px' }">
          <div class="canvas-fixed-width" :style="{ width: canvasWidth + 'px' }">
            <div
              v-if="dockedCanvasOpen"
              class="canvas-resize-sash"
              title="拖动调整画布宽度 · 双击恢复默认"
              @pointerdown="startCanvasResize"
              @dblclick="resetCanvasWidth"
            ></div>
            <RoadbookCanvas v-if="canvasMounted" />
          </div>
        </div>
      </template>

      <Transition name="drawer-fade">
        <div v-if="!isWide && store.canvas.open" class="canvas-drawer-backdrop" @click="store.closeCanvas()"></div>
      </Transition>
      <div v-if="!isWide" class="canvas-drawer-host" :class="{ open: store.canvas.open }">
        <RoadbookCanvas v-if="store.canvas.open" />
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import AppIcon from '../components/AppIcon.vue'
import AccountControl from '../components/AccountControl.vue'
import ChatComposer from '../components/chat/ChatComposer.vue'
import ChatTurn from '../components/chat/ChatTurn.vue'
import RoadbookCanvas from '../components/canvas/RoadbookCanvas.vue'
import { useWorkspaceStore } from '../stores/workspace'
import { useSidebar } from '../composables/useSidebar'
import { createEmptyForm, type FormFields } from '../types/chat'

const examples = [
  { title: '成都 3 天看熊猫', sub: '慢节奏 · 不要太累', icon: 'heart', text: '去成都玩 3 天，想看大熊猫，慢节奏不要太累，预算 2800' },
  { title: '西安 2 天访古', sub: '必去兵马俑 · 预算 ¥3000', icon: 'globe', text: '西安两日游，必须去兵马俑，预算 3000' },
  { title: '厦门 3 天看海', sub: '预算 ¥3200 · 轻松看海', icon: 'map', text: '厦门玩 3 天，想看海，节奏适中，预算 3200' },
  { title: '北京 3 天经典游', sub: '故宫中轴线 · 预算 ¥4500', icon: 'sparkles', text: '北京 3 天，想去故宫，预算 4500' },
]

const route = useRoute()
const store = useWorkspaceStore()
const { collapsed, toggleCollapsed } = useSidebar()

const formFields = reactive<FormFields>(createEmptyForm())
const planMode = ref('MULTI')
const composerRef = ref<InstanceType<typeof ChatComposer> | null>(null)
const scrollEl = ref<HTMLElement | null>(null)

const draftText = computed({
  get: () => store.activeSession.composerDraft,
  set: (v: string) => { store.activeSession.composerDraft = v },
})
function onDraftUpdate(v: string) { draftText.value = v }

const session = computed(() => store.activeSession)
const turns = computed(() => store.activeTurns)
const activeVersions = computed(() => store.activeVersions)
const latestVersionNo = computed(() => store.latestVersionNo)
const busy = computed(() => store.activeBusy)
const currentTaskId = computed(() => store.activeTaskId || '')
const sessionLoading = computed(() => session.value.loading)
const sessionCity = computed(() => session.value.detail?.session?.destination || '')

const clarifyMode = computed(() => {
  if (!currentTaskId.value) return false
  if (session.value.detail?.session?.status === 'CLARIFY') return true
  const last = turns.value[turns.value.length - 1]
  return last?.status === 'clarify'
})

const headerTitle = computed(() => {
  const s = session.value.detail?.session
  if (s?.destination) return `${s.destination}${s.days ? ` ${s.days} 天` : ''}`
  if (!turns.value.length) return '新行程'
  return '行程对话'
})

const rawInputFull = computed(() => {
  const raw = session.value.detail?.session?.rawInput || turns.value[0]?.userText || ''
  return String(raw).trim().replace(/\s+/g, ' ')
})

const headerSummary = computed(() => {
  const raw = rawInputFull.value
  if (!raw) return ''
  const main = headerTitle.value
  if (raw === main || raw === '新行程') return ''
  return raw.length > 28 ? raw.slice(0, 28) + '…' : raw
})

const isWide = ref(window.innerWidth >= 1200)
const canvasWidth = ref(Math.min(760, Math.max(420, Math.round(window.innerWidth * 0.45))))
const canvasResizing = ref(false)
const canvasMounted = ref(false)

const dockedCanvasOpen = computed(() =>
  store.canvas.open && !!store.canvas.taskId && store.canvas.taskId === currentTaskId.value,
)

watch(dockedCanvasOpen, (v) => {
  if (v) canvasMounted.value = true
}, { immediate: true })

const stickToBottom = ref(true)
const showJumpBottom = ref(false)
let lastTurnCount = 0

watch(
  () => [store.activeTaskId, store.activeTurns.length, store.streamTick],
  () => {
    const count = turns.value.length
    const newTurn = count > lastTurnCount
    lastTurnCount = count
    if (stickToBottom.value || newTurn) {
      scrollToBottom(newTurn)
    }
  },
  { flush: 'post' },
)

watch(
  () => store.activeTaskId,
  (id, prev) => {
    if (id !== prev) {
      Object.assign(formFields, createEmptyForm())
      planMode.value = session.value.planMode || 'MULTI'
      stickToBottom.value = true
      nextTick(() => scrollToBottom(false))
    }
  },
)

watch(
  () => session.value.detail?.session?.planMode,
  (m) => {
    if (currentTaskId.value && m) planMode.value = m
  },
)

watch(
  () => route.query.taskId,
  (q) => {
    if (typeof q === 'string' && q) {
      if (q !== store.activeTaskId) store.openTask(q)
    } else if (route.path === '/' && store.activeTaskId) {
      store.activeTaskId = ''
      Object.assign(formFields, createEmptyForm())
    }
  },
)

function onScroll() {
  const el = scrollEl.value
  if (!el) return
  const distance = el.scrollHeight - el.scrollTop - el.clientHeight
  stickToBottom.value = distance < 120
  showJumpBottom.value = distance > 240
}

function scrollToBottom(smooth: boolean) {
  nextTick(() => {
    const el = scrollEl.value
    if (!el) return
    el.scrollTo({ top: el.scrollHeight, behavior: smooth ? 'smooth' : 'auto' })
    stickToBottom.value = true
    showJumpBottom.value = false
  })
}

function focusComposer() {
  composerRef.value?.focus()
}

function onFillComposer(text: string) {
  draftText.value = text
  composerRef.value?.focus()
}

function handleSend(text: string) {
  const canSend = !!text.trim() || (!currentTaskId.value && !!formFields.destination.trim())
  if (!canSend) return
  store.sendFromComposer(text, { ...formFields }, planMode.value)
}

function quickStart(ex: (typeof examples)[number]) {
  store.sendFromComposer(ex.text, { ...createEmptyForm() }, planMode.value)
}

function onPlanModeUpdate(v: string) {
  planMode.value = v
  session.value.planMode = v
}

function onFormUpdate(v: FormFields) {
  Object.assign(formFields, v)
}

function removeQueued(i: number) {
  session.value.queued.splice(i, 1)
  store.bumpStream()
}

function toggleCanvas() {
  if (store.canvas.open && store.canvas.taskId === currentTaskId.value) {
    store.closeCanvas()
  } else {
    store.openCanvas(currentTaskId.value, latestVersionNo.value || null, store.canvas.tab || 'plan')
  }
}

function startCanvasResize(e: PointerEvent) {
  if (e.button !== 0) return
  e.preventDefault()
  canvasResizing.value = true
  document.body.classList.add('sidebar-col-resizing')
  const startX = e.clientX
  const startW = canvasWidth.value
  const el = e.currentTarget as HTMLElement
  el.setPointerCapture(e.pointerId)

  const onMove = (ev: PointerEvent) => {
    const maxW = Math.min(960, Math.round(window.innerWidth * 0.75))
    const minW = Math.min(380, Math.round(window.innerWidth * 0.3))
    canvasWidth.value = Math.round(Math.min(maxW, Math.max(minW, startW - (ev.clientX - startX))))
  }
  const onUp = () => {
    canvasResizing.value = false
    document.body.classList.remove('sidebar-col-resizing')
    el.removeEventListener('pointermove', onMove)
    el.removeEventListener('pointerup', onUp)
    el.removeEventListener('pointercancel', onUp)
  }
  el.addEventListener('pointermove', onMove)
  el.addEventListener('pointerup', onUp)
  el.addEventListener('pointercancel', onUp)
}

function resetCanvasWidth() {
  canvasWidth.value = Math.min(760, Math.max(420, Math.round(window.innerWidth * 0.45)))
}

function onWindowResize() {
  isWide.value = window.innerWidth >= 1200
}

onMounted(async () => {
  window.addEventListener('resize', onWindowResize)
  store.loadTrips()
  store.loadRuntimeMeta()
  store.loadFavorites()

  const q = route.query.taskId
  if (typeof q === 'string' && q) {
    await store.openTask(q)
    nextTick(() => scrollToBottom(false))
    return
  }
  const city = route.query.city
  const poi = route.query.poi
  if (typeof city === 'string' && city) {
    store.newChat()
    formFields.destination = city
    formFields.days = 3
    if (typeof poi === 'string' && poi) {
      formFields.mustSeeText = poi
      draftText.value = `想去${city}玩 3 天，必须去${poi}，慢节奏`
    } else {
      draftText.value = `想去${city}玩 3 天，慢节奏`
    }
    focusComposer()
  } else {
    focusComposer()
  }
})

onUnmounted(() => {
  window.removeEventListener('resize', onWindowResize)
})
</script>

<style scoped>
.workspace-page {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  background: #fff;
}

.ws-topbar {
  height: 52px;
  padding: 0 18px;
  border-bottom: 1px solid var(--border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  background: rgba(255, 255, 255, 0.92);
  backdrop-filter: blur(10px);
  flex-shrink: 0;
  z-index: 10;
}
.ws-topbar-left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.ws-title-wrap {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.ws-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
  flex-shrink: 0;
}
.ws-subtitle {
  font-size: 12px;
  color: var(--text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}
.busy-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--accent);
  flex-shrink: 0;
  animation: pulseDot 1.4s ease-in-out infinite;
}
.busy-dot.clarify {
  background: #d97706;
  animation: none;
}
.ws-topbar-right {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}
.ws-topbar-right .icon-btn.is-active {
  background: var(--accent-soft);
  color: var(--accent);
}

.ws-body {
  flex: 1;
  min-height: 0;
  display: flex;
  position: relative;
  overflow: hidden;
}
.chat-col {
  flex: 1;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: #fff;
}
.thread-scroll-wrap {
  position: relative;
  flex: 1;
  min-height: 0;
  display: flex;
}
.thread-scroll {
  flex: 1;
  overflow-y: auto;
  overflow-x: hidden;
  scrollbar-width: thin;
  scrollbar-color: rgba(15, 23, 20, 0.14) transparent;
}
.thread-inner {
  max-width: 768px;
  margin: 0 auto;
  padding: 28px 24px 12px;
}

.empty-state {
  padding: 36px 0 20px;
  text-align: center;
  animation: fadeUp 320ms cubic-bezier(0.16, 1, 0.3, 1);
}
.empty-mark {
  width: 46px;
  height: 46px;
  margin: 0 auto 16px;
  border-radius: 14px;
  background: var(--accent-soft);
  color: var(--accent);
  display: flex;
  align-items: center;
  justify-content: center;
}
.empty-title {
  margin: 0;
  font-size: 26px;
  font-weight: 600;
  color: var(--text-primary);
  letter-spacing: -0.01em;
}
.empty-lead {
  margin: 10px auto 26px;
  max-width: 34em;
  font-size: 14px;
  line-height: 1.7;
  color: var(--text-secondary);
}
.example-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  text-align: left;
}
.example-card {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 13px 14px;
  border-radius: 14px;
  border: 1px solid var(--border);
  background: #fff;
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  transition: border-color 160ms ease, background-color 160ms ease, transform 180ms cubic-bezier(0.16, 1, 0.3, 1), box-shadow 180ms ease;
}
.example-card:hover {
  border-color: rgba(15, 118, 110, 0.28);
  background: #fbfdfc;
  transform: translateY(-2px);
  box-shadow: 0 6px 16px rgba(15, 118, 110, 0.06);
}
.example-card:active {
  transform: translateY(0) scale(0.99);
}
.ex-icon {
  width: 32px;
  height: 32px;
  border-radius: 9px;
  background: var(--surface-shell);
  color: var(--accent);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  transition: background-color 160ms ease;
}
.example-card:hover .ex-icon {
  background: var(--accent-soft);
}
.ex-text {
  display: flex;
  flex-direction: column;
  gap: 3px;
  flex: 1;
  min-width: 0;
}
.ex-title {
  font-size: 13.5px;
  font-weight: 550;
  color: var(--text-primary);
}
.ex-sub {
  font-size: 12px;
  color: var(--text-muted);
}
.ex-arrow {
  color: var(--text-muted);
  opacity: 0;
  transform: translateX(-4px);
  transition: opacity 160ms ease, transform 160ms ease;
  flex-shrink: 0;
}
.example-card:hover .ex-arrow {
  opacity: 1;
  transform: translateX(0);
}

.loading-state {
  padding: 64px 0;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  color: var(--text-muted);
  font-size: 13px;
}

.composer-dock {
  padding: 8px 24px 12px;
  background: linear-gradient(to top, #fff 85%, rgba(255, 255, 255, 0));
  flex-shrink: 0;
}

.jump-bottom-btn {
  position: absolute;
  left: 50%;
  bottom: 14px;
  transform: translateX(-50%);
  height: 32px;
  padding: 0 12px;
  border-radius: 99px;
  border: 1px solid var(--border-strong);
  background: #fff;
  color: var(--text-secondary);
  font-size: 12px;
  font-family: inherit;
  box-shadow: 0 4px 14px rgba(15, 23, 20, 0.1);
  display: inline-flex;
  align-items: center;
  gap: 5px;
  cursor: pointer;
  transition: background-color 150ms ease, color 150ms ease;
}
.jump-bottom-btn:hover {
  color: var(--accent);
  background: var(--accent-soft);
}

.canvas-dock {
  position: relative;
  flex: 0 0 auto;
  border-left: 1px solid transparent;
  overflow: hidden;
  transition: width 280ms cubic-bezier(0.16, 1, 0.3, 1);
  background: var(--surface-shell);
}
.canvas-dock.open {
  border-left-color: var(--border-strong);
}
.canvas-dock.resizing {
  transition: none;
}
.canvas-fixed-width {
  height: 100%;
  position: relative;
}
.canvas-resize-sash {
  position: absolute;
  left: -4px;
  top: 0;
  bottom: 0;
  width: 8px;
  cursor: col-resize;
  z-index: 30;
}
.canvas-resize-sash::after {
  content: '';
  position: absolute;
  top: 0;
  bottom: 0;
  left: 3px;
  width: 2px;
  background: transparent;
  transition: background-color 150ms ease;
}
.canvas-resize-sash:hover::after,
.canvas-dock.resizing .canvas-resize-sash::after {
  background: var(--accent);
}

.canvas-drawer-backdrop {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 20, 0.22);
  backdrop-filter: blur(2px);
  z-index: 65;
}
.canvas-drawer-host {
  position: fixed;
  top: 0;
  right: 0;
  bottom: 0;
  width: min(560px, 94vw);
  background: #fff;
  box-shadow: -12px 0 40px rgba(15, 23, 20, 0.12);
  z-index: 66;
  transform: translateX(105%);
  visibility: hidden;
  transition: transform 280ms cubic-bezier(0.16, 1, 0.3, 1), visibility 0s linear 280ms;
}
.canvas-drawer-host.open {
  transform: translateX(0);
  visibility: visible;
  transition: transform 280ms cubic-bezier(0.16, 1, 0.3, 1), visibility 0s;
}

.jump-fade-enter-active,
.jump-fade-leave-active {
  transition: opacity 160ms ease, transform 160ms ease;
}
.jump-fade-enter-from,
.jump-fade-leave-to {
  opacity: 0;
  transform: translate(-50%, 6px);
}
.drawer-fade-enter-active,
.drawer-fade-leave-active {
  transition: opacity 220ms ease;
}
.drawer-fade-enter-from,
.drawer-fade-leave-to {
  opacity: 0;
}

.spin-icon { animation: spin 1.1s linear infinite; }
@keyframes spin { to { transform: rotate(360deg); } }
@keyframes pulseDot {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.35; }
}
@keyframes fadeUp {
  from { opacity: 0; transform: translateY(10px); }
  to { opacity: 1; transform: translateY(0); }
}

@media (max-width: 760px) {
  .thread-inner { padding: 18px 14px 8px; }
  .composer-dock { padding: 6px 12px 10px; }
  .example-grid { grid-template-columns: 1fr; }
  .empty-state { padding: 20px 0 12px; }
  .empty-title { font-size: 22px; }
}
</style>
