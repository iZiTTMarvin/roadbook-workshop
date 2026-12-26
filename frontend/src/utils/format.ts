export function parseTimeMs(value: string | number | undefined | null): number {
  if (value == null) return 0
  if (typeof value === 'number') return value
  const s = value.trim()
  if (!s) return 0
  const normalized = s.includes('T') ? s : s.replace(' ', 'T')
  const ms = Date.parse(normalized)
  return Number.isFinite(ms) ? ms : 0
}

export function formatDuration(ms: number | null | undefined): string {
  if (ms == null || !Number.isFinite(ms) || ms < 0) return ''
  if (ms < 1000) return `${Math.max(1, Math.round(ms))}ms`
  if (ms < 60000) return `${(ms / 1000).toFixed(ms < 10000 ? 1 : 0)}s`
  const min = Math.floor(ms / 60000)
  const sec = Math.round((ms % 60000) / 1000)
  return sec ? `${min}m ${sec}s` : `${min}m`
}

export function dayBucket(isoOrDate: string | undefined | null): string {
  const ms = parseTimeMs(isoOrDate)
  if (!ms) return '更早'
  const now = new Date()
  const startToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime()
  const diff = startToday - ms
  if (ms >= startToday) return '今天'
  if (ms >= startToday - 86400000) return '昨天'
  if (ms >= startToday - 7 * 86400000) return '近 7 天'
  return '更早'
}

export function tripTitle(t: any): string {
  if (t?.destination) {
    return `${t.destination}${t.days ? ` ${t.days} 天` : ''}`
  }
  const raw = String(t?.rawInput || '').trim()
  if (raw) return raw.length > 18 ? raw.slice(0, 18) + '…' : raw
  return '新旅行计划'
}

export function safeParseJson(s: any): any {
  if (!s) return null
  if (typeof s === 'object') return s
  try {
    return JSON.parse(s)
  } catch {
    return null
  }
}
