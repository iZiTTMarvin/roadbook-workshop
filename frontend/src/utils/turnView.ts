import type { AgentEvent, ConversationTurn, StepGroup, ToolCallItem } from '../types/chat'
import { parseTimeMs, safeParseJson } from './format'

export const AGENT_META: Record<string, { title: string; running: string }> = {
  IntentRouter: { title: '意图解析', running: '正在理解需求并梳理约束' },
  GeoWeatherCollector: { title: '地理与气象检索', running: '正在检索景点、天气与攻略' },
  ItineraryPlanner: { title: '行程编排', running: '正在按片区编排每日路线' },
  BudgetAccountant: { title: '预算与清单核算', running: '正在核算分档预算与行前清单' },
  Critic: { title: '自反思审查', running: '正在审查预算、天气与节奏约束' },
  LocalPatch: { title: '局部修订定位', running: '正在定位受影响的天数与约束' },
  SingleAgent: { title: '单智能体基线生成', running: '正在一次性生成对照方案' },
  Persist: { title: '版本落库', running: '正在写入新版本路书' },
}

const TOOL_LABELS: Record<string, string> = {
  searchPoi: '搜索 POI',
  weather: '查询天气',
  direction: '接驳路线',
}

export function toolLabel(tool: string | null | undefined): string {
  if (!tool) return '工具调用'
  return TOOL_LABELS[tool] || tool
}

export function buildStepGroups(events: AgentEvent[], turnStatus: string): StepGroup[] {
  const groups: StepGroup[] = []
  const openByAgent = new Map<string, StepGroup>()
  const toolQueues = new Map<StepGroup, Map<string, ToolCallItem[]>>()
  let plannerStarts = 0

  const enqueueTool = (g: StepGroup, t: ToolCallItem) => {
    g.tools.push(t)
    let m = toolQueues.get(g)
    if (!m) {
      m = new Map()
      toolQueues.set(g, m)
    }
    const arr = m.get(t.tool) || []
    arr.push(t)
    m.set(t.tool, arr)
  }

  const closeOpenForAgent = (agent: string, e: AgentEvent, status: StepGroup['status']) => {
    const g = openByAgent.get(agent)
    if (g) {
      g.status = status
      g.message = e.message || g.message
      const end = parseTimeMs(e.ts) || Date.now()
      if (g.startedAtMs) g.durationMs = Math.max(0, end - g.startedAtMs)
      openByAgent.delete(agent)
    }
  }

  for (const e of events) {
    const ts = parseTimeMs(e.ts) || Date.now()
    if (e.type === 'agent.started' && e.agent) {
      const meta = AGENT_META[e.agent] || { title: e.agent, running: e.agent }
      let replan = false
      let round = 0
      if (e.agent === 'ItineraryPlanner') {
        plannerStarts += 1
        replan = plannerStarts > 1
        round = plannerStarts
      }
      const g: StepGroup = {
        key: `g-${e.runId || ''}-${e.seq ?? groups.length}`,
        agent: e.agent,
        title: meta.title,
        subtitle: e.message || '',
        status: 'running',
        message: '',
        startedAtMs: ts,
        durationMs: null,
        tools: [],
        detailChips: [],
        round,
        replan,
      }
      groups.push(g)
      openByAgent.set(e.agent, g)
    } else if (e.type === 'tool.called' && e.tool) {
      let g = (e.agent && openByAgent.get(e.agent)) || groups[groups.length - 1]
      if (!g) {
        const meta = AGENT_META[e.agent || ''] || { title: e.agent || '工具调用', running: '' }
        g = {
          key: `g-tool-${e.seq ?? groups.length}`,
          agent: e.agent || '',
          title: meta.title,
          subtitle: '',
          status: 'running',
          message: '',
          startedAtMs: ts,
          durationMs: null,
          tools: [],
          detailChips: [],
          round: 0,
          replan: false,
        }
        groups.push(g)
        if (e.agent) openByAgent.set(e.agent, g)
      }
      enqueueTool(g, {
        key: `t-${e.seq ?? ts}`,
        tool: e.tool,
        label: toolLabel(e.tool),
        params: (e.message || '').trim(),
        status: 'running',
        tsMs: ts,
      })
    } else if (e.type === 'tool.finished' && e.tool) {
      const candidates = groups
        .filter((g) => !e.agent || g.agent === e.agent)
        .reverse()
      let matched: ToolCallItem | undefined
      for (const g of candidates) {
        const arr = toolQueues.get(g)?.get(e.tool)
        matched = arr?.find((t) => t.status === 'running')
        if (matched) break
      }
      if (!matched) {
        for (const g of candidates) {
          matched = [...g.tools].reverse().find((t) => t.tool === e.tool)
          if (matched) break
        }
      }
      if (matched) {
        matched.status = 'done'
        matched.summary = e.message || ''
        if (matched.tool === 'direction' || /^-?\d+\.\d+,-?\d+\.\d+$/.test(matched.params)) {
          matched.params = ''
        } else if (typeof e.payload?.params === 'string' && e.payload.params.trim()) {
          matched.params = e.payload.params.trim()
        }
        const lat = Number(e.payload?.latencyMs)
        matched.latencyMs = Number.isFinite(lat) && lat >= 0 ? lat : Math.max(0, ts - matched.tsMs)
      }
    } else if (e.type === 'agent.finished' && e.agent) {
      closeOpenForAgent(e.agent, e, 'done')
      const g = [...groups].reverse().find((x) => x.agent === e.agent)
      if (g && e.payload) {
        if (e.agent === 'IntentRouter') {
          const p = e.payload
          g.detailChips = [
            p.destination,
            p.days ? `${p.days} 天` : '',
            p.budgetLimit ? `预算 ¥${p.budgetLimit}` : '',
            p.pace,
            p.lodgingTier,
          ].filter(Boolean).map(String)
        } else if (e.agent === 'Critic') {
          const p = e.payload
          const chips: string[] = []
          if (p.verified != null && p.total != null) chips.push(`POI 回验 ${p.verified}/${p.total}`)
          if (p.route === 'replan') chips.push('回流重排')
          g.detailChips = chips
        }
      }
    } else if (e.type === 'need.clarify') {
      const runningIntent = [...groups].reverse().find((g) => g.status === 'running')
      if (runningIntent) {
        runningIntent.status = 'clarify'
        runningIntent.message = '等待补充信息'
        openByAgent.delete(runningIntent.agent)
      }
    } else if (e.type === 'plan.failed') {
      for (const g of groups) {
        if (g.status === 'running') {
          g.status = 'error'
          if (!g.message) g.message = e.message || '执行中断'
        }
      }
    }
  }

  if (turnStatus !== 'running') {
    for (const g of groups) {
      if (g.status === 'running') {
        g.status = turnStatus === 'failed' ? 'error' : 'done'
      }
      for (const t of g.tools) {
        if (t.status === 'running') t.status = 'done'
      }
    }
  }

  return groups
}

export function liveHeadline(turn: ConversationTurn, groups?: StepGroup[]): string {
  const list = groups || buildStepGroups(turn.events, turn.status)
  for (let i = list.length - 1; i >= 0; i--) {
    const g = list[i]
    if (g.status !== 'running') continue
    const runningTool = [...g.tools].reverse().find((t) => t.status === 'running')
    if (runningTool) {
      return `${runningTool.label}中…`
    }
    if (g.agent === 'ItineraryPlanner' && g.replan) return '正在根据审查意见重排行程'
    return (AGENT_META[g.agent]?.running || g.subtitle || '正在处理') + '…'
  }
  if (!turn.events.length) return '正在理解需求…'
  return '正在整理结果…'
}

export function countToolCalls(events: AgentEvent[]): number {
  return events.filter((e) => e.type === 'tool.called').length
}

export function countReplans(events: AgentEvent[]): number {
  return events.filter(
    (e) => e.agent === 'Critic' && e.type === 'agent.finished' &&
      (e.payload?.route === 'replan' || /触发回流/.test(String(e.message || ''))),
  ).length
}

export function buildAssistantMarkdown(turn: ConversationTurn, versions: any[]): string {
  if (turn.status === 'clarify') return '补充下面几项后，我就接着为你规划：'
  if (turn.status === 'failed') return turn.errorMessage || '这次没有规划成功。'

  const ver = versions.find((v) => v.versionNo === turn.versionNo)
  if (!ver) return `路书已更新到 v${turn.versionNo || ''}。`

  const draft = safeParseJson(ver.itineraryJson)
  const budget = safeParseJson(ver.budgetJson)
  const days = draft?.days || []
  const dest = draft?.destination || '目的地'
  const dayCount = days.length

  if (turn.events.some((e) => e.agent === 'SingleAgent')) {
    return `已生成 **${dest} ${dayCount} 天**对照方案（v${turn.versionNo}），未调用高德工具。`
  }

  let lead = ''
  if (turn.kind === 'patch' && turn.versionNo !== versions[0]?.versionNo) {
    const sorted = [...versions].sort((a, b) => a.versionNo - b.versionNo)
    const pos = sorted.findIndex((v) => v.versionNo === turn.versionNo)
    const prevDraft = safeParseJson(pos > 0 ? sorted[pos - 1]?.itineraryJson : null)
    const changed: number[] = []
    if (prevDraft?.days) {
      for (const d of days) {
        const pd = prevDraft.days.find((x: any) => x.dayIndex === d.dayIndex)
        const bn = (pd?.items || []).map((i: any) => i.name).join('|')
        const tn = (d.items || []).map((i: any) => i.name).join('|')
        if (bn !== tn || pd?.theme !== d.theme) changed.push(d.dayIndex)
      }
    }
    const unchanged = days.map((d: any) => d.dayIndex).filter((n: number) => !changed.includes(n))
    if (changed.length) {
      lead = `已更新为 **v${turn.versionNo}**，主要改了第 ${changed.join('、')} 天${unchanged.length ? '，其余不变' : ''}。`
    } else {
      const patchMsg = [...turn.events].reverse().find((e) => e.agent === 'LocalPatch' && e.type === 'agent.finished')?.message
      const cleanPatch = patchMsg ? String(patchMsg).replace(/\[\s*([\d,\s]+?)\s*\]/g, (_m: string, inner: string) => String(inner).split(/[,，、\s]+/).filter(Boolean).join('、')) : ''
      lead = cleanPatch ? `已${cleanPatch}并保存为 **v${turn.versionNo}**。` : `已重新核验并保存为 **v${turn.versionNo}**。`
    }
  } else {
    lead = `已为你排好 **${dest} ${dayCount} 天** 路书。`
  }

  if (budget?.overBudget || (budget?.limit != null && Number(budget.total) > Number(budget.limit))) {
    return lead + ' 目前预算略超上限，可以再让我压一压。'
  }
  const rainyDays = days.filter((d: any) => /雨|雪/.test(String(d.weather || ''))).map((d: any) => d.dayIndex)
  if (rainyDays.length) {
    return lead + ` 第 ${rainyDays.join('、')} 天有雨，已优先安排室内馆。`
  }
  return lead
}
