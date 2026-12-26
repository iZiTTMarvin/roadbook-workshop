export interface AgentEvent {
  type: string
  taskId?: string
  agent?: string
  tool?: string | null
  message?: string
  payload?: any
  ts?: string
  runId?: string
  seq?: number
}

export type TurnStatus = 'running' | 'ready' | 'warn' | 'clarify' | 'failed'

export interface ConversationTurn {
  runId: string
  turnNo: number
  kind: 'create' | 'clarify' | 'patch' | string
  userText: string
  status: TurnStatus
  events: AgentEvent[]
  versionNo: number | null
  clarifyQuestions: string[]
  errorMessage?: string
  startedAtMs: number
  durationMs: number | null
  optimistic?: boolean
}

export interface ToolCallItem {
  key: string
  tool: string
  label: string
  params: string
  status: 'running' | 'done'
  latencyMs?: number
  summary?: string
  tsMs: number
}

export interface StepGroup {
  key: string
  agent: string
  title: string
  subtitle: string
  status: 'running' | 'done' | 'error' | 'clarify'
  message: string
  startedAtMs: number
  durationMs: number | null
  tools: ToolCallItem[]
  detailChips: string[]
  round: number
  replan: boolean
}

export interface FormFields {
  destination: string
  days?: number
  budgetLimit?: number
  pace: string
  lodgingTier: string
  transport: string
  mustSeeText: string
}

export interface SessionState {
  taskId: string
  loaded: boolean
  loading: boolean
  detail: any | null
  itemsByVersion: Record<number, any[]>
  turns: ConversationTurn[]
  planMode: string
  queued: string[]
  composerDraft: string
}

export function createEmptyForm(): FormFields {
  return {
    destination: '',
    days: undefined,
    budgetLimit: undefined,
    pace: '',
    lodgingTier: '',
    transport: '公共交通',
    mustSeeText: '',
  }
}
