import { defineStore } from 'pinia'
import { ElMessage } from 'element-plus'
import { api } from '../api'
import router from '../router'
import { useAuthStore } from './auth'
import type { AgentEvent, ConversationTurn, FormFields, SessionState, TurnStatus } from '../types/chat'
import { parseTimeMs, safeParseJson } from '../utils/format'

const DRAFT_KEY = '__draft__'

function makeSession(taskId: string): SessionState {
  return {
    taskId,
    loaded: taskId === DRAFT_KEY,
    loading: false,
    detail: null,
    itemsByVersion: {},
    turns: [],
    planMode: 'MULTI',
    queued: [],
    composerDraft: '',
  }
}

const sockets = new Map<string, WebSocket>()
const seenEventKeys = new Map<string, Set<string>>()
const pollTimers = new Map<string, number>()
const pollInFlight = new Set<string>()
const reconnectTimers = new Map<string, number>()
const reconnectCount = new Map<string, number>()
const settleTimers = new Map<string, number>()

function mapRowStatus(st: string): TurnStatus {
  if (st === 'READY') return 'ready'
  if (st === 'WARN') return 'warn'
  if (st === 'CLARIFY') return 'clarify'
  if (st === 'FAILED') return 'failed'
  return 'running'
}

function parseVersionFromMsg(msg: unknown): number | null {
  const m = /^v(\d+)$/.exec(String(msg || '').trim())
  return m ? Number(m[1]) : null
}

function sortEvents(events: AgentEvent[]): AgentEvent[] {
  return [...events].sort((a, b) => {
    const sa = a.seq ?? Number.MAX_SAFE_INTEGER
    const sb = b.seq ?? Number.MAX_SAFE_INTEGER
    if (sa !== sb) return sa - sb
    return parseTimeMs(a.ts) - parseTimeMs(b.ts)
  })
}

function mergeEvents(local: AgentEvent[], server: AgentEvent[]): AgentEvent[] {
  const map = new Map<string, AgentEvent>()
  for (const e of server) {
    const k = e.seq != null ? `seq:${e.seq}` : `raw:${e.type}:${e.ts}:${e.message}`
    map.set(k, e)
  }
  for (const e of local) {
    const k = e.seq != null ? `seq:${e.seq}` : `raw:${e.type}:${e.ts}:${e.message}`
    if (!map.has(k)) map.set(k, e)
  }
  return sortEvents([...map.values()])
}

function clarifyQuestionsFrom(row: any, events: AgentEvent[]): string[] {
  const parsed = safeParseJson(row?.clarifyJson)
  if (Array.isArray(parsed)) return parsed.map(String)
  const ev = [...events].reverse().find((e) => e.type === 'need.clarify')
  if (Array.isArray(ev?.payload)) return ev!.payload.map(String)
  if (typeof ev?.message === 'string' && ev.message && ev.message !== '需要补充信息') return [ev.message]
  return []
}

export const useWorkspaceStore = defineStore('workspace', {
  state: () => ({
    trips: [] as any[],
    tripsLoading: false,
    sessions: { [DRAFT_KEY]: makeSession(DRAFT_KEY) } as Record<string, SessionState>,
    activeTaskId: '',
    streamTick: 0,
    runtimeMeta: null as any,
    favoriteKeys: [] as string[],
    canvas: {
      open: false,
      taskId: '',
      version: null as number | null,
      tab: 'plan' as 'plan' | 'map',
      activeDay: null as number | null,
      selectedKey: null as string | null,
    },
    diff: {
      open: false,
      taskId: '',
      base: 1,
      target: 2,
    },
  }),

  getters: {
    activeSession(s): SessionState {
      return s.sessions[s.activeTaskId || DRAFT_KEY] || s.sessions[DRAFT_KEY]
    },
    activeTurns(s): ConversationTurn[] {
      const sess = s.sessions[s.activeTaskId || DRAFT_KEY]
      return sess ? sess.turns : []
    },
    activeVersions(s): any[] {
      const sess = s.sessions[s.activeTaskId || DRAFT_KEY]
      const list = sess?.detail?.versions || []
      return [...list].sort((a: any, b: any) => a.versionNo - b.versionNo)
    },
    activeBusy(s): boolean {
      const sess = s.sessions[s.activeTaskId || DRAFT_KEY]
      if (!sess) return false
      if (sess.turns.some((t) => t.status === 'running')) return true
      return sess.detail?.session?.status === 'PLANNING'
    },
    latestVersionNo(s): number {
      const sess = s.sessions[s.activeTaskId || DRAFT_KEY]
      const vs = sess?.detail?.versions || []
      const fromSession = sess?.detail?.session?.latestVersion
      if (fromSession) return Number(fromSession)
      return vs.length ? Number(vs[vs.length - 1].versionNo) : 0
    },
    favoriteSet(s): Set<string> {
      return new Set(s.favoriteKeys)
    },
  },

  actions: {
    bumpStream() {
      this.streamTick += 1
    },

    ensureSession(taskId: string): SessionState {
      if (!this.sessions[taskId]) this.sessions[taskId] = makeSession(taskId)
      return this.sessions[taskId]
    },

    async loadRuntimeMeta() {
      try {
        this.runtimeMeta = await api.metaAmap()
      } catch {
        /* 保留空元信息 */
      }
    },

    async loadTrips() {
      this.tripsLoading = true
      try {
        this.trips = (await api.myTrips()) as unknown as any[]
      } catch {
        /* 拦截器已提示 */
      } finally {
        this.tripsLoading = false
      }
    },

    async loadFavorites() {
      try {
        const list: any[] = (await api.favorites()) as any
        const keys: string[] = []
        for (const f of list) {
          if (f.poiId) keys.push(f.poiId)
          if (f.title) keys.push(f.title)
        }
        this.favoriteKeys = [...new Set(keys)]
      } catch {
        /* 忽略收藏列表预加载失败 */
      }
    },

    async addFav(target?: any, session?: SessionState | null, cityHint?: string) {
      const p = target
      if (!p) return
      const city = cityHint || session?.detail?.session?.destination || '未知'
      await api.addFavorite({
        city,
        title: p.name,
        poiId: p.poiId,
        lng: p.lng,
        lat: p.lat,
        content: p.notes,
        indoor: typeof p.indoor === 'boolean' ? (p.indoor ? 1 : 0) : (p.indoor === 1 ? 1 : 0),
      })
      const next = new Set(this.favoriteKeys)
      if (p.poiId) next.add(p.poiId)
      if (p.name) next.add(p.name)
      this.favoriteKeys = [...next]
      ElMessage.success(`已收藏「${p.name}」`)
    },

    applyDetail(sess: SessionState, detail: any) {
      sess.detail = detail
      const latest = Number(detail?.session?.latestVersion) || (detail?.versions?.length ? Number(detail.versions[detail.versions.length - 1].versionNo) : 0)
      if (latest && Array.isArray(detail.items)) {
        sess.itemsByVersion[latest] = detail.items
      }
      if (detail?.session?.planMode) sess.planMode = detail.session.planMode
    },

    mergeTurnRows(sess: SessionState, rows: any[]) {
      const sortedRows = [...rows].sort((a, b) => (a.turnNo || 0) - (b.turnNo || 0) || (a.id || 0) - (b.id || 0))
      const matchedLocalIds = new Set<string>()
      const nextTurns: ConversationTurn[] = []

      for (const row of sortedRows) {
        const local = sess.turns.find((t) => t.runId === row.runId)
        if (local) matchedLocalIds.add(local.runId)
        const serverEvents: AgentEvent[] = safeParseJson(row.eventsJson) || []
        const events = mergeEvents(local?.events || [], Array.isArray(serverEvents) ? serverEvents : [])
        const status = mapRowStatus(row.status)
        const questions = clarifyQuestionsFrom(row, events)
        const failEvent = [...events].reverse().find((e) => e.type === 'plan.failed')
        const errObj = safeParseJson(row.clarifyJson)
        nextTurns.push({
          runId: row.runId,
          turnNo: row.turnNo || nextTurns.length + 1,
          kind: row.kind || local?.kind || 'patch',
          userText: row.userInput || local?.userText || '',
          status,
          events,
          versionNo: row.versionNo ?? local?.versionNo ?? null,
          clarifyQuestions: questions.length ? questions : (status === 'clarify' ? (local?.clarifyQuestions || []) : []),
          errorMessage: status === 'failed'
            ? (errObj?.error || failEvent?.message || local?.errorMessage || '上次规划未完成')
            : undefined,
          startedAtMs: parseTimeMs(row.startedAt) || local?.startedAtMs || Date.now(),
          durationMs: row.durationMs ?? (status !== 'running' ? (local?.durationMs ?? null) : null),
        })
      }

      // 保留刚乐观插入、尚未拿到真实 runId 的本地轮次（20 秒保护窗）
      const now = Date.now()
      for (const local of sess.turns) {
        if (matchedLocalIds.has(local.runId)) continue
        const claimedByText = sortedRows.some(
          (r) => r.userInput === local.userText && Math.abs(parseTimeMs(r.startedAt) - local.startedAtMs) < 60000,
        )
        if (local.optimistic && now - local.startedAtMs < 20000 && !claimedByText) {
          nextTurns.push(local)
        }
      }

      // 兼容该功能上线前创建的历史任务：无轮次行时用会话快照合成首轮
      if (!nextTurns.length && sess.detail?.session && sess.detail.session.latestVersion > 0) {
        const s = sess.detail.session
        nextTurns.push({
          runId: `legacy-${sess.taskId}`,
          turnNo: 1,
          kind: 'create',
          userText: s.rawInput || `${s.destination || '旅行'} ${s.days || ''} 天`,
          status: s.status === 'WARN' ? 'warn' : s.status === 'CLARIFY' ? 'clarify' : s.status === 'FAILED' ? 'failed' : 'ready',
          events: [],
          versionNo: s.latestVersion || null,
          clarifyQuestions: Array.isArray(safeParseJson(s.clarifyJson)) ? safeParseJson(s.clarifyJson).map(String) : [],
          startedAtMs: parseTimeMs(s.createdAt) || Date.now(),
          durationMs: null,
        })
      }

      sess.turns = nextTurns
      this.bumpStream()
    },

    async refreshTurns(taskId: string) {
      const sess = this.ensureSession(taskId)
      try {
        const rows = (await api.turns(taskId)) as unknown as any[]
        this.mergeTurnRows(sess, rows || [])
      } catch {
        /* 网络抖动时保留本地轮次 */
      }
    },

    async openTask(taskId: string) {
      if (!taskId) return
      const sess = this.ensureSession(taskId)
      this.activeTaskId = taskId
      if (!sess.loaded && !sess.loading) {
        sess.loading = true
        try {
          const detail = (await api.tripDetail(taskId)) as any
          this.applyDetail(sess, detail)
          this.mergeTurnRows(sess, detail.turns || [])
          sess.loaded = true
        } catch {
          return
        } finally {
          sess.loading = false
        }
      }
      this.connectWs(taskId)
      if (sess.turns.some((t) => t.status === 'running') || sess.detail?.session?.status === 'PLANNING') {
        this.startPoll(taskId)
      }
    },

    newChat() {
      this.activeTaskId = ''
      const draft = this.ensureSession(DRAFT_KEY)
      draft.turns = []
      draft.queued = []
      draft.composerDraft = ''
      draft.planMode = 'MULTI'
      this.canvas.open = false
      this.canvas.taskId = ''
      this.canvas.version = null
      this.bumpStream()
      if (router.currentRoute.value.path !== '/' || router.currentRoute.value.query.taskId) {
        router.push({ path: '/' })
      }
    },

    connectWs(taskId: string) {
      const existing = sockets.get(taskId)
      if (existing && (existing.readyState === WebSocket.OPEN || existing.readyState === WebSocket.CONNECTING)) {
        return
      }
      const token = useAuthStore().token || localStorage.getItem('token') || ''
      const proto = location.protocol === 'https:' ? 'wss' : 'ws'
      const socket = new WebSocket(`${proto}://${location.host}/ws/trip/${taskId}?token=${encodeURIComponent(token)}`)
      sockets.set(taskId, socket)

      socket.onopen = () => {
        reconnectCount.set(taskId, 0)
      }
      socket.onmessage = (ev) => {
        if (sockets.get(taskId) !== socket) return
        let data: AgentEvent
        try {
          data = JSON.parse(ev.data)
        } catch {
          return
        }
        this.handleWsEvent(taskId, data)
      }
      socket.onclose = () => {
        if (sockets.get(taskId) === socket) sockets.delete(taskId)
        const sess = this.sessions[taskId]
        const count = reconnectCount.get(taskId) || 0
        if (sess && count < 4 && (sess.turns.some((t) => t.status === 'running') || sess.detail?.session?.status === 'PLANNING')) {
          reconnectCount.set(taskId, count + 1)
          const timer = window.setTimeout(() => {
            reconnectTimers.delete(taskId)
            if (this.sessions[taskId]) this.connectWs(taskId)
          }, 1800 * (count + 1))
          reconnectTimers.set(taskId, timer)
          this.startPoll(taskId)
        }
      }
      socket.onerror = () => {
        if (this.sessions[taskId]) this.startPoll(taskId)
      }
    },

    handleWsEvent(taskId: string, ev: AgentEvent) {
      if (!ev || !ev.type) return
      const sess = this.ensureSession(taskId)

      if (ev.runId && ev.seq != null) {
        let set = seenEventKeys.get(taskId)
        if (!set) {
          set = new Set()
          seenEventKeys.set(taskId, set)
        }
        const k = `${ev.runId}:${ev.seq}`
        if (set.has(k)) return
        set.add(k)
        if (set.size > 4000) {
          let i = 0
          for (const key of set) {
            set.delete(key)
            if (++i > 1000) break
          }
        }
      }

      let turn = ev.runId ? sess.turns.find((t) => t.runId === ev.runId) : undefined
      if (!turn) {
        // 仅对非 plan.ready 的新轮次首事件建占位轮次；已完成轮次的 Redis 回放由 refreshTurns 对齐
        if (ev.type === 'plan.ready') {
          this.scheduleSettleRefresh(taskId)
          return
        }
        turn = {
          runId: ev.runId || `ws-${Date.now()}`,
          turnNo: sess.turns.length + 1,
          kind: ev.agent === 'LocalPatch' ? 'patch' : 'create',
          userText: '',
          status: 'running',
          events: [],
          versionNo: null,
          clarifyQuestions: [],
          startedAtMs: parseTimeMs(ev.ts) || Date.now(),
          durationMs: null,
        }
        sess.turns.push(turn)
        window.setTimeout(() => this.refreshTurns(taskId), 180)
      } else if (turn.status !== 'running' && turn.userText) {
        // 已完成轮次的 Redis 历史回放不重复追加
        return
      }

      if (ev.seq != null && turn.events.some((e) => e.seq === ev.seq)) return
      turn.events.push(ev)
      this.bumpStream()

      if (ev.type === 'plan.ready') {
        turn.status = 'ready'
        turn.versionNo = parseVersionFromMsg(ev.message) || turn.versionNo
        turn.durationMs = turn.startedAtMs ? Date.now() - turn.startedAtMs : turn.durationMs
        this.scheduleSettleRefresh(taskId)
      } else if (ev.type === 'need.clarify') {
        turn.status = 'clarify'
        turn.clarifyQuestions = Array.isArray(ev.payload)
          ? ev.payload.map(String)
          : [ev.message || '请补充目的地与天数']
        turn.durationMs = turn.startedAtMs ? Date.now() - turn.startedAtMs : turn.durationMs
        this.scheduleSettleRefresh(taskId)
      } else if (ev.type === 'plan.failed') {
        turn.status = 'failed'
        turn.errorMessage = ev.message || '规划失败'
        turn.durationMs = turn.startedAtMs ? Date.now() - turn.startedAtMs : turn.durationMs
        this.scheduleSettleRefresh(taskId)
      }
    },

    scheduleSettleRefresh(taskId: string) {
      if (settleTimers.has(taskId)) return
      const timer = window.setTimeout(async () => {
        settleTimers.delete(taskId)
        const sess = this.sessions[taskId]
        const prevLatest = Number(sess?.detail?.session?.latestVersion) || 0
        await this.refreshDetail(taskId)
        await this.refreshTurns(taskId)
        const newLatest = Number(this.sessions[taskId]?.detail?.session?.latestVersion) || 0
        if (
          this.canvas.open &&
          this.canvas.taskId === taskId &&
          newLatest > 0 &&
          (this.canvas.version == null || prevLatest === 0 || this.canvas.version === prevLatest)
        ) {
          this.canvas.version = newLatest
          this.canvas.selectedKey = null
          this.loadVersionItems(taskId, newLatest)
        }
        this.loadTrips()
        this.flushQueue(taskId)
      }, 260)
      settleTimers.set(taskId, timer)
    },

    startPoll(taskId: string) {
      if (pollTimers.has(taskId)) return
      const timer = window.setInterval(async () => {
        const sess = this.sessions[taskId]
        if (!sess) {
          this.stopPoll(taskId)
          return
        }
        const localRunning = sess.turns.some((t) => t.status === 'running')
        const serverRunning = sess.detail?.session?.status === 'PLANNING'
        if (!localRunning && !serverRunning) {
          this.stopPoll(taskId)
          return
        }
        if (pollInFlight.has(taskId)) return
        pollInFlight.add(taskId)
        try {
          const detail = (await api.tripDetail(taskId)) as any
          this.applyDetail(sess, detail)
          const st = detail?.session?.status
          if (st && st !== 'PLANNING') {
            await this.refreshTurns(taskId)
            this.loadTrips()
            this.stopPoll(taskId)
            this.flushQueue(taskId)
          }
        } catch {
          /* 轮询瞬时错误忽略 */
        } finally {
          pollInFlight.delete(taskId)
        }
      }, 2500)
      pollTimers.set(taskId, timer)
    },

    stopPoll(taskId: string) {
      const t = pollTimers.get(taskId)
      if (t != null) {
        window.clearInterval(t)
        pollTimers.delete(taskId)
      }
    },

    flushQueue(taskId: string) {
      const sess = this.sessions[taskId]
      if (!sess || !sess.queued.length) return
      if (sess.turns.some((t) => t.status === 'running') || sess.detail?.session?.status === 'PLANNING') return
      const next = sess.queued.shift()
      if (!next) return
      this.bumpStream()
      window.setTimeout(() => {
        this.sendPatch(taskId, next)
      }, 180)
    },

    async loadVersionItems(taskId: string, versionNo: number): Promise<any[]> {
      const sess = this.ensureSession(taskId)
      if (sess.itemsByVersion[versionNo]) return sess.itemsByVersion[versionNo]
      try {
        const items = (await api.items(taskId, versionNo)) as unknown as any[]
        sess.itemsByVersion[versionNo] = items || []
        return sess.itemsByVersion[versionNo]
      } catch {
        return []
      }
    },

    async refreshDetail(taskId: string) {
      const sess = this.ensureSession(taskId)
      try {
        const detail = (await api.tripDetail(taskId)) as any
        this.applyDetail(sess, detail)
      } catch {
        /* 忽略 */
      }
    },

    isSessionBusy(sess: SessionState): boolean {
      return sess.turns.some((t) => t.status === 'running') || sess.detail?.session?.status === 'PLANNING'
    },

    async sendFromComposer(text: string, form: FormFields, planMode: string) {
      const clean = text.trim()
      const taskId = this.activeTaskId
      const sess = this.activeSession
      sess.planMode = planMode

      if (taskId && this.isSessionBusy(sess)) {
        if (!clean) return
        sess.queued.push(clean)
        sess.composerDraft = ''
        this.bumpStream()
        return
      }

      const hasVersion = (sess.detail?.versions?.length || 0) > 0
        || ['READY', 'WARN'].includes(sess.detail?.session?.status)
      const canPatch = taskId && (hasVersion || ['CLARIFY', 'FAILED'].includes(sess.detail?.session?.status || ''))
      if (canPatch) {
        const content = clean || this.formSummary(form)
        if (!content) return
        await this.sendPatch(taskId, content)
        sess.composerDraft = ''
        return
      }

      await this.sendCreate(clean, form, planMode)
    },

    formSummary(form: FormFields): string {
      if (!form.destination.trim()) return ''
      const parts = [`${form.destination.trim()} ${form.days || ''}天`.trim()]
      if (typeof form.budgetLimit === 'number') parts.push(`预算 ¥${form.budgetLimit}`)
      if (form.pace) parts.push(form.pace)
      return parts.join(' · ')
    },

    async sendPatch(taskId: string, content: string) {
      const sess = this.ensureSession(taskId)
      const hasVersion = (sess.detail?.versions?.length || 0) > 0
      const optimistic: ConversationTurn = {
        runId: `local-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
        turnNo: sess.turns.length + 1,
        kind: hasVersion ? 'patch' : 'clarify',
        userText: content,
        status: 'running',
        events: [],
        versionNo: null,
        clarifyQuestions: [],
        startedAtMs: Date.now(),
        durationMs: null,
        optimistic: true,
      }
      sess.turns.push(optimistic)
      this.bumpStream()
      this.connectWs(taskId)
      this.startPoll(taskId)
      try {
        const res: any = await api.patchTrip(taskId, content)
        const runId = res?.runId
        if (runId) {
          optimistic.runId = runId
          optimistic.optimistic = false
        }
        this.connectWs(taskId)
        this.bumpStream()
      } catch {
        sess.turns = sess.turns.filter((t) => t !== optimistic)
        this.bumpStream()
      }
    },

    async sendCreate(text: string, form: FormFields, planMode: string) {
      const draft = this.ensureSession(DRAFT_KEY)
      const display = text || this.formSummary(form) || `${form.destination} 行程`
      const optimistic: ConversationTurn = {
        runId: `local-${Date.now()}`,
        turnNo: 1,
        kind: 'create',
        userText: display,
        status: 'running',
        events: [],
        versionNo: null,
        clarifyQuestions: [],
        startedAtMs: Date.now(),
        durationMs: null,
        optimistic: true,
      }
      draft.turns = [optimistic]
      draft.queued = []
      draft.composerDraft = ''
      this.bumpStream()

      const mustSee = form.mustSeeText
        .split(/[,，、\s]+/)
        .map((s) => s.trim())
        .filter(Boolean)
      const payload: Record<string, any> = {
        naturalLanguage: text || undefined,
        planMode,
      }
      if (form.destination.trim()) payload.destination = form.destination.trim()
      if (typeof form.days === 'number' && Number.isFinite(form.days) && form.days >= 1) payload.days = form.days
      if (typeof form.budgetLimit === 'number' && Number.isFinite(form.budgetLimit) && form.budgetLimit > 0) {
        payload.budgetLimit = form.budgetLimit
      }
      if (form.pace) payload.pace = form.pace
      if (form.lodgingTier) payload.lodgingTier = form.lodgingTier
      if (form.transport) payload.transport = form.transport
      if (mustSee.length) payload.mustSee = mustSee

      try {
        const created: any = await api.createTrip(payload)
        const newId = created.taskId
        const target = this.ensureSession(newId)
        target.planMode = planMode
        target.detail = { session: created, versions: [], items: [] }
        target.turns = [optimistic]
        this.activeTaskId = newId

        // 用后端已同步写入的轮次行替换本地临时 runId，再接入实时流
        try {
          const rows: any[] = (await api.turns(newId)) as any
          const row = (rows || []).find((r) => r.status === 'RUNNING') || (rows || [])[0]
          if (row?.runId) {
            optimistic.runId = row.runId
            optimistic.optimistic = false
          }
          this.mergeTurnRows(target, rows || [])
        } catch {
          /* 退化为纯 WS 事件流 */
        }
        draft.turns = []
        draft.composerDraft = ''
        this.connectWs(newId)
        this.startPoll(newId)
        this.loadTrips()
        router.replace({ path: '/', query: { taskId: newId } })
        this.bumpStream()
      } catch {
        draft.turns = []
        this.bumpStream()
      }
    },

    async deleteTrip(taskId: string) {
      await api.deleteTrip(taskId)
      const socket = sockets.get(taskId)
      if (socket) {
        socket.close()
        sockets.delete(taskId)
      }
      this.stopPoll(taskId)
      delete this.sessions[taskId]
      this.trips = this.trips.filter((t) => t.taskId !== taskId)
      if (this.activeTaskId === taskId) this.newChat()
    },

    openCanvas(taskId: string, version: number | null, tab: 'plan' | 'map' = 'plan') {
      this.canvas.open = true
      this.canvas.taskId = taskId
      if (version != null) this.canvas.version = version
      this.canvas.tab = tab
      this.canvas.activeDay = null
      this.loadVersionItems(taskId, version || this.versionFallback(taskId))
    },

    versionFallback(taskId: string): number {
      const sess = this.ensureSession(taskId)
      return Number(sess.detail?.session?.latestVersion) || 1
    },

    closeCanvas() {
      this.canvas.open = false
    },

    openDiff(taskId: string) {
      const sess = this.ensureSession(taskId)
      const vs = [...(sess.detail?.versions || [])].sort((a: any, b: any) => a.versionNo - b.versionNo)
      if (vs.length < 2) return
      this.diff.taskId = taskId
      this.diff.base = vs[vs.length - 2].versionNo
      this.diff.target = vs[vs.length - 1].versionNo
      this.diff.open = true
    },
  },
})
