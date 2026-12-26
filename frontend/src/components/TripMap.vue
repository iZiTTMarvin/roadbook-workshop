<template>
  <div class="map-wrap" ref="root">
    <div v-if="amapReady" ref="amapEl" class="amap-box"></div>
    <svg v-else class="map-fallback" viewBox="0 0 800 600">
      <rect x="16" y="554" width="420" height="30" rx="15" fill="rgba(255,255,255,0.92)" stroke="rgba(15,23,20,0.08)" />
      <text x="32" y="574" fill="#475569" font-size="12" font-family="system-ui, sans-serif">
        {{ points.length ? (hasJsKey ? '示意投影 · 高德地图加载失败已回退（实线：景点路线 · 虚线：餐住接驳）' : '示意投影 · 未配高德 JS Key（实线：景点路线 · 虚线：餐住接驳）') : '当前版本无经纬度锚点（单智能体基线不调用高德工具）' }}
      </text>
      <g v-for="(poly, i) in fallbackSegments" :key="'pl' + i">
        <polyline
          :points="poly.pointsAttr"
          fill="none"
          :stroke="poly.color"
          :stroke-width="poly.dashed ? 1.8 : 2.8"
          :stroke-dasharray="poly.dashed ? '5,5' : undefined"
          stroke-linecap="round"
          stroke-linejoin="round"
          :stroke-opacity="poly.dashed ? 0.55 : 0.88"
        />
      </g>
      <g
        v-for="p in projected"
        :key="'d' + p.uniqueKey"
        class="svg-pin"
        @click="$emit('select', p.raw)"
      >
        <circle
          :cx="p.x"
          :cy="p.y"
          :r="p.selected ? 16 : 13"
          :fill="p.color"
          stroke="#fffaf1"
          stroke-width="2"
        />
        <text :x="p.x" :y="p.y + 4" text-anchor="middle" fill="#fff" font-size="11" font-weight="700">{{ p.n }}</text>
        <text
          v-if="p.selected || activeDay != null || projected.length <= 10"
          :x="p.x + 18"
          :y="p.y + 4"
          fill="#1c1915"
          font-size="12"
        >{{ p.name }}</text>
      </g>
    </svg>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { api } from '../api'

const DAY_COLORS = ['#0f6e62', '#9a3412', '#1c1915', '#3d5a80', '#8a5a12', '#4a3f6b']

let amapScriptPromise: Promise<void> | null = null

const props = defineProps<{
  items: any[]
  activeDay?: number | null
  selectedKey?: string | null
}>()

const emit = defineEmits<{ select: [item: any] }>()

const amapReady = ref(false)
const hasJsKey = ref(false)
const root = ref<HTMLElement | null>(null)
const amapEl = ref<HTMLElement | null>(null)
let unmounted = false
let map: any = null
let markers: { uniqueKey: string; p: any; marker: any }[] = []
let polylines: any[] = []

function colorForDay(day: number) {
  return DAY_COLORS[Math.max(0, (day || 1) - 1) % DAY_COLORS.length]
}

function makeStopKey(item: any) {
  return `${item.dayIndex || 1}-${item.seq || 0}-${item.name || ''}`
}

function parsePolyline(raw: string | null | undefined): [number, number][] {
  if (!raw || typeof raw !== 'string') return []
  const out: [number, number][] = []
  for (const pair of raw.split(';')) {
    const parts = pair.split(',')
    if (parts.length !== 2) continue
    const lng = Number(parts[0])
    const lat = Number(parts[1])
    if (Number.isFinite(lng) && Number.isFinite(lat)) {
      out.push([lng, lat])
    }
  }
  return out
}

const visibleItems = computed(() => {
  const all = (props.items || []).filter((i) => {
    const lng = Number(i.lng)
    const lat = Number(i.lat)
    return i.lng != null && i.lat != null && Number.isFinite(lng) && Number.isFinite(lat)
  })
  if (props.activeDay == null) return all
  return all.filter((i) => Number(i.dayIndex) === Number(props.activeDay))
})

const points = computed(() => {
  const byDay: Record<number, number> = {}
  return visibleItems.value.map((i) => {
    const day = Number(i.dayIndex || 1)
    byDay[day] = (byDay[day] || 0) + 1
    const uniqueKey = makeStopKey(i)
    return {
      uniqueKey,
      name: i.name,
      itemType: i.itemType || i.type || 'attraction',
      lng: Number(i.lng),
      lat: Number(i.lat),
      day,
      n: byDay[day],
      color: colorForDay(day),
      selected: props.selectedKey === uniqueKey,
      polylineCoords: parsePolyline(i.polyline),
      raw: i,
    }
  })
})

const pointsSignature = computed(() =>
  points.value.map((p) => `${p.uniqueKey}:${p.lng},${p.lat}`).join('|'),
)

/**
 * 正确还原拓扑连线：
 * 1) 当日景点之间绘制高德驾车 polyline 实线（后端 polyline 挂在目标景点上，起点为上一个景点）；
 * 2) 餐饮/酒店用虚线接驳其前序站点，彻底消除「景点1->午餐」与「景点1->景点2」错连毛刺。
 */
const routeSegments = computed(() => {
  const segs: { coords: [number, number][]; color: string; dashed: boolean }[] = []
  const pts = points.value
  const lastAttractionByDay = new Map<number, (typeof pts)[number]>()
  const lastStopByDay = new Map<number, (typeof pts)[number]>()

  for (const p of pts) {
    if (p.itemType === 'attraction') {
      const prevAttr = lastAttractionByDay.get(p.day)
      if (prevAttr) {
        const coords: [number, number][] = p.polylineCoords.length >= 2
          ? p.polylineCoords
          : [[prevAttr.lng, prevAttr.lat], [p.lng, p.lat]]
        segs.push({ coords, color: p.color, dashed: false })
      }
      lastAttractionByDay.set(p.day, p)
    } else {
      const anchor = lastAttractionByDay.get(p.day) || lastStopByDay.get(p.day)
      if (anchor) {
        segs.push({ coords: [[anchor.lng, anchor.lat], [p.lng, p.lat]], color: p.color, dashed: true })
      }
    }
    lastStopByDay.set(p.day, p)
  }
  return segs
})

const bounds = computed(() => {
  const coords: [number, number][] = []
  points.value.forEach((p) => coords.push([p.lng, p.lat]))
  routeSegments.value.forEach((s) => s.coords.forEach((c) => coords.push(c)))
  if (!coords.length) return null
  const lngs = coords.map((c) => c[0])
  const lats = coords.map((c) => c[1])
  const minLng = Math.min(...lngs)
  const maxLng = Math.max(...lngs)
  const minLat = Math.min(...lats)
  const maxLat = Math.max(...lats)
  return {
    minLng,
    maxLat,
    dx: maxLng - minLng || 0.01,
    dy: maxLat - minLat || 0.01,
  }
})

function projectCoord(lng: number, lat: number) {
  const b = bounds.value
  if (!b) return { x: 400, y: 300 }
  return {
    x: 80 + ((lng - b.minLng) / b.dx) * 600,
    y: 90 + ((b.maxLat - lat) / b.dy) * 430,
  }
}

const projected = computed(() => {
  return points.value.map((p) => {
    const pos = projectCoord(p.lng, p.lat)
    return { ...p, x: pos.x, y: pos.y }
  })
})

const fallbackSegments = computed(() => {
  return routeSegments.value.map((seg) => ({
    color: seg.color,
    dashed: seg.dashed,
    pointsAttr: seg.coords
      .map(([lng, lat]) => {
        const pt = projectCoord(lng, lat)
        return `${pt.x.toFixed(1)},${pt.y.toFixed(1)}`
      })
      .join(' '),
  }))
})

onMounted(async () => {
  try {
    const meta: any = await api.metaAmap()
    if (unmounted) return
    hasJsKey.value = !!meta?.jsKey
    if (meta?.jsKey) {
      await loadAmap(meta.jsKey, meta.jsSecurityCode)
      if (unmounted) return
      amapReady.value = true
      await nextTick()
      if (!unmounted) renderAmap()
    }
  } catch {
    if (!unmounted) amapReady.value = false
  }
})

onUnmounted(() => {
  unmounted = true
  if (map) {
    map.destroy()
    map = null
  }
  markers = []
  polylines = []
})

watch(pointsSignature, () => {
  if (amapReady.value && !unmounted) renderAmap()
})

watch(
  () => props.selectedKey,
  (selKey) => {
    if (!amapReady.value || !map) return
    const AMap = (window as any).AMap
    if (!AMap) return
    markers.forEach((m) => {
      const sel = m.uniqueKey === selKey
      m.marker.setContent(pinHtml({ n: m.p.n, color: m.p.color, selected: sel }))
      m.marker.setOffset(new AMap.Pixel(sel ? -16 : -14, sel ? -16 : -14))
    })
    const hit = points.value.find((p) => p.uniqueKey === selKey)
    if (hit) map.setZoomAndCenter(14, [hit.lng, hit.lat])
  },
)

function loadAmap(key: string, securityCode?: string) {
  if ((window as any).AMap) {
    return Promise.resolve()
  }
  if (!amapScriptPromise) {
    if (securityCode) {
      (window as any)._AMapSecurityConfig = { securityJsCode: securityCode }
    }
    amapScriptPromise = new Promise<void>((resolve, reject) => {
      const s = document.createElement('script')
      s.src = `https://webapi.amap.com/maps?v=2.0&key=${encodeURIComponent(key)}`
      s.onload = () => resolve()
      s.onerror = () => {
        amapScriptPromise = null
        reject(new Error('AMap load failed'))
      }
      document.body.appendChild(s)
    })
  }
  return amapScriptPromise
}

function pinHtml(p: { n: number; color: string; selected: boolean }) {
  const size = p.selected ? 32 : 28
  return `<div style="width:${size}px;height:${size}px;border-radius:50%;background:${p.color};color:#fff;display:flex;align-items:center;justify-content:center;font:700 12px/1 'Noto Sans SC',sans-serif;border:2px solid #fffaf1;box-shadow:0 2px 8px rgba(28,25,21,.28)">${p.n}</div>`
}

function renderAmap() {
  const AMap = (window as any).AMap
  if (!AMap || !amapEl.value) return
  if (!map) {
    map = new AMap.Map(amapEl.value, { zoom: 12, viewMode: '2D' })
  }
  const allOverlays = [...markers.map((m) => m.marker), ...polylines]
  if (allOverlays.length) map.remove(allOverlays)
  markers = []
  polylines = []

  points.value.forEach((p) => {
    const marker = new AMap.Marker({
      position: [p.lng, p.lat],
      content: pinHtml(p),
      offset: new AMap.Pixel(p.selected ? -16 : -14, p.selected ? -16 : -14),
      title: `D${p.day} ${p.name}`,
    })
    marker.on('click', () => emit('select', p.raw))
    markers.push({ uniqueKey: p.uniqueKey, p, marker })
  })

  routeSegments.value.forEach((seg) => {
    polylines.push(
      new AMap.Polyline({
        path: seg.coords,
        strokeColor: seg.color,
        strokeWeight: seg.dashed ? 2 : 4,
        strokeOpacity: seg.dashed ? 0.6 : 0.88,
        strokeStyle: seg.dashed ? 'dashed' : 'solid',
      }),
    )
  })

  const nextOverlays = [...markers.map((m) => m.marker), ...polylines]
  if (nextOverlays.length) {
    map.add(nextOverlays)
    map.setFitView(nextOverlays)
  }
}
</script>

<style scoped>
.map-wrap, .amap-box, .map-fallback { width: 100%; height: 100%; min-height: 280px; }
.map-fallback {
  background: radial-gradient(circle at 30% 25%, rgba(15, 118, 110, 0.06), transparent 45%),
    linear-gradient(#dcebe7 1px, transparent 1px) 0 0 / 32px 32px,
    linear-gradient(90deg, #dcebe7 1px, transparent 1px) 0 0 / 32px 32px,
    #f2f8f6;
  border-radius: 0;
}
.svg-pin { cursor: pointer; transition: opacity 150ms ease; }
.svg-pin:hover { opacity: 0.82; }
</style>
